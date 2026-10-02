//! Environment only, in the style of `api/src/config.rs`. Every value that could make the
//! container silently misbehave is refused at startup instead: a public origin carrying a path
//! can never equal an `Origin` header, so every mutating request would 403 with no clue why.

use std::net::SocketAddr;

/// `TALDRO_MAX_IMAGE_BYTES * 4 / 3 + 65536` for the API's default 10 MiB — the API's own body
/// limit on the two image routes (API spec section 12), so the API stays authoritative and this
/// proxy refuses only what the API would have refused.
///
/// It is the ceiling on **every** path, the import included: an import request is
/// `inventory.json` alone, at most the API's 12 MiB `MAX_IMPORT_BYTES`, which fits under this
/// (import plan of 2026-09-21, decided question 16). `tests/proxy.rs` pins both numbers.
pub const DEFAULT_MAX_BODY_BYTES: usize = 14_046_549;

pub const DEFAULT_BIND: &str = "0.0.0.0:8080";
pub const DEFAULT_COOKIE_TTL_DAYS: i64 = 30;

/// The API's own request timeout (`api/src/lib.rs`'s `REQUEST_TIMEOUT`). Stated here so the
/// relationship below is a compiled assertion rather than a comment two repositories apart.
pub const API_REQUEST_TIMEOUT: std::time::Duration = std::time::Duration::from_secs(30);

/// How long one upstream request may take before this proxy gives up on it.
///
/// It is **above** `API_REQUEST_TIMEOUT` on purpose, and the AI draft is what forced it there.
/// The API bounds every request at 30s and bounds its provider call strictly below that
/// (`TALDRO_AI_TIMEOUT`, 25s by default), so a hung provider is a `502 bad_gateway` the API
/// writes itself, with a reason in `details`. The proxy's budget also covers streaming the
/// request body upstream, and the draft body is a photograph: a few megabytes on a mobile uplink
/// is seconds before the provider is even called. At the API's own 30s this proxy would decide
/// the answer first, and a careful 502 would reach the browser as a 504 after the person's AI
/// allowance had already been spent.
///
/// 45s leaves the API fifteen seconds of headroom over its own ceiling, which is more than any
/// upload this proxy accepts can consume (its body limit is ~13.4 MiB), and stays under what a
/// person will sit through before reloading.
pub const DEFAULT_UPSTREAM_TIMEOUT: std::time::Duration = std::time::Duration::from_secs(45);

/// `TALDRO_AI_TIMEOUT` when unset: the API's own default (`api/src/config.rs`,
/// `DEFAULT_AI_TIMEOUT`).
pub const DEFAULT_AI_TIMEOUT: std::time::Duration = std::time::Duration::from_secs(25);

/// The longest `TALDRO_AI_TIMEOUT` either reader accepts (the API's `MAX_AI_TIMEOUT`).
pub const MAX_AI_TIMEOUT: std::time::Duration = std::time::Duration::from_secs(300);

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LogFormat {
    Json,
    Text,
}

#[derive(Debug, thiserror::Error)]
pub enum ConfigError {
    #[error("{0} is required")]
    Missing(&'static str),
    #[error("{var} is invalid: {why}")]
    Invalid { var: &'static str, why: String },
}

#[derive(Clone)]
pub struct Config {
    pub bind: SocketAddr,
    /// Origin only, no path, no trailing slash. The proxy concatenates this with the request's
    /// `path_and_query()` verbatim.
    pub api_url: String,
    /// The exact origin the browser sees. The CSRF layer compares `Origin` against it.
    pub public_origin: String,
    pub max_body_bytes: usize,
    /// `TALDRO_UI_UPSTREAM_TIMEOUT_SECS`, 1 to 120, default [`DEFAULT_UPSTREAM_TIMEOUT`]. The
    /// default is correct for both taldro environments, which is why no chart value sets it; a
    /// long `TALDRO_AI_TIMEOUT` no longer needs it, see `ai_timeout`.
    pub upstream_timeout: std::time::Duration,
    /// `TALDRO_AI_TIMEOUT`, the SAME variable the API reads, in the same grammar and range: the
    /// three AI routes' deadline here is derived from it (`proxy::deadline_for`), so a self-hoster
    /// who gives a slow local model a minute sets one variable and the proxy follows (#379).
    /// [`DEFAULT_AI_TIMEOUT`] when unset or blank.
    pub ai_timeout: std::time::Duration,
    pub log_format: LogFormat,
    /// `<TeamID>.<bundle id>`, e.g. `ABCDE12345.com.taldro.app`. `None` means this deployment serves
    /// no Apple app-site-association document at all, which is what an iPhone should conclude from a
    /// domain that has no app: a served document with an empty `appIDs` is cached by the OS and would
    /// teach every phone the opposite.
    pub apple_app_id: Option<String>,
    /// 64 bytes, base64-encoded in the environment.
    ///
    /// Rotating it makes every cookie in the world undecryptable, so the whole web surface signs
    /// out at once -- but it **revokes nothing**. The sealed payload is a raw `tal_` bearer and
    /// the API never expires one, so an attacker holding this key plus a captured cookie still
    /// has a working token the moment after the rotation. The only revocations that exist are
    /// `POST /api/v1/auth/logout`, which deletes the one token the call was made with, and
    /// `POST /api/v1/me/password`, which deletes every *other* token of that user.
    ///
    /// A key compromise therefore takes two steps, in this order: rotate the key, then have each
    /// user sign in again -- which issues a fresh token -- and change their password from that
    /// new session, which is what deletes the captured one. Rotation alone is not a containment.
    pub cookie_key: Vec<u8>,
    pub cookie_ttl_days: i64,
}

/// Hand-written rather than derived so `cookie_key` can never reach a log. One
/// `tracing::debug!(?cfg)` added later would otherwise print all 64 bytes of the master key into
/// a JSON line that ships straight to the cluster's log aggregator.
impl std::fmt::Debug for Config {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("Config")
            .field("bind", &self.bind)
            .field("api_url", &self.api_url)
            .field("public_origin", &self.public_origin)
            .field("apple_app_id", &self.apple_app_id)
            .field("max_body_bytes", &self.max_body_bytes)
            .field("upstream_timeout", &self.upstream_timeout)
            .field("ai_timeout", &self.ai_timeout)
            .field("log_format", &self.log_format)
            .field("cookie_key", &"<redacted>")
            .field("cookie_ttl_days", &self.cookie_ttl_days)
            .finish()
    }
}

impl Config {
    pub fn from_env() -> Result<Self, ConfigError> {
        Self::from_source(|k| std::env::var(k).ok())
    }

    /// The whole of `from_env`, over an injectable source so the tests need no process
    /// environment (which is global and racy across parallel tests).
    pub fn from_source(get: impl Fn(&str) -> Option<String>) -> Result<Self, ConfigError> {
        let bind_raw = get("TALDRO_UI_BIND").unwrap_or_else(|| DEFAULT_BIND.to_string());
        let bind = bind_raw
            .parse::<SocketAddr>()
            .map_err(|e| ConfigError::Invalid {
                var: "TALDRO_UI_BIND",
                why: format!("{bind_raw:?} is not a socket address: {e}"),
            })?;

        let api_url = normalise_origin(
            "TALDRO_UI_API_URL",
            &get("TALDRO_UI_API_URL").ok_or(ConfigError::Missing("TALDRO_UI_API_URL"))?,
        )?;
        let public_origin = normalise_origin(
            "TALDRO_UI_PUBLIC_ORIGIN",
            &get("TALDRO_UI_PUBLIC_ORIGIN")
                .ok_or(ConfigError::Missing("TALDRO_UI_PUBLIC_ORIGIN"))?,
        )?;

        // Optional, and blank counts as absent: a Helm value that defaults to "" reaches the container
        // as an empty string rather than as an unset variable.
        let apple_app_id = get("TALDRO_UI_APPLE_APP_ID")
            .map(|v| v.trim().to_string())
            .filter(|v| !v.is_empty());

        let max_body_bytes = match get("TALDRO_UI_MAX_BODY_BYTES") {
            None => DEFAULT_MAX_BODY_BYTES,
            Some(raw) => raw.parse::<usize>().map_err(|e| ConfigError::Invalid {
                var: "TALDRO_UI_MAX_BODY_BYTES",
                why: format!("{raw:?} is not a byte count: {e}"),
            })?,
        };

        // Absent is the default; present and unparseable, zero, or over two minutes is a refusal
        // at startup rather than a proxy that quietly gives up on every AI draft.
        let upstream_timeout = match get("TALDRO_UI_UPSTREAM_TIMEOUT_SECS") {
            None => DEFAULT_UPSTREAM_TIMEOUT,
            Some(raw) => {
                let secs: u64 = raw.trim().parse().map_err(|_| ConfigError::Invalid {
                    var: "TALDRO_UI_UPSTREAM_TIMEOUT_SECS",
                    why: format!("not a whole number of seconds: {raw}"),
                })?;
                if !(1..=120).contains(&secs) {
                    return Err(ConfigError::Invalid {
                        var: "TALDRO_UI_UPSTREAM_TIMEOUT_SECS",
                        why: format!("must be 1 to 120 seconds, got {secs}"),
                    });
                }
                std::time::Duration::from_secs(secs)
            }
        };

        let ai_timeout = match get("TALDRO_AI_TIMEOUT").filter(|v| !v.trim().is_empty()) {
            None => DEFAULT_AI_TIMEOUT,
            Some(raw) => {
                let d = parse_duration(&raw).map_err(|why| ConfigError::Invalid {
                    var: "TALDRO_AI_TIMEOUT",
                    why,
                })?;
                if d.is_zero() || d > MAX_AI_TIMEOUT {
                    return Err(ConfigError::Invalid {
                        var: "TALDRO_AI_TIMEOUT",
                        why: format!("must be 1s to {}s, got {raw}", MAX_AI_TIMEOUT.as_secs()),
                    });
                }
                d
            }
        };

        let log_format = match get("TALDRO_UI_LOG_FORMAT").as_deref() {
            None | Some("json") => LogFormat::Json,
            Some("text") => LogFormat::Text,
            Some(other) => {
                return Err(ConfigError::Invalid {
                    var: "TALDRO_UI_LOG_FORMAT",
                    why: format!("{other:?} is neither \"json\" nor \"text\""),
                });
            }
        };

        let cookie_key = {
            use base64::Engine as _;
            let raw =
                get("TALDRO_UI_COOKIE_KEY").ok_or(ConfigError::Missing("TALDRO_UI_COOKIE_KEY"))?;
            let bytes = base64::engine::general_purpose::STANDARD
                .decode(raw.trim())
                .map_err(|e| ConfigError::Invalid {
                    var: "TALDRO_UI_COOKIE_KEY",
                    why: format!("not standard base64: {e}"),
                })?;
            // cookie::Key::from panics below 64 bytes, and a short key is a real weakening
            // rather than a convenience. Refuse it here, where the message can say so.
            if bytes.len() != 64 {
                return Err(ConfigError::Invalid {
                    var: "TALDRO_UI_COOKIE_KEY",
                    why: format!("decodes to {} bytes; exactly 64 are required", bytes.len()),
                });
            }
            bytes
        };

        let cookie_ttl_days = match get("TALDRO_UI_COOKIE_TTL_DAYS") {
            None => DEFAULT_COOKIE_TTL_DAYS,
            Some(raw) => {
                let n = raw.parse::<i64>().map_err(|e| ConfigError::Invalid {
                    var: "TALDRO_UI_COOKIE_TTL_DAYS",
                    why: format!("{raw:?} is not a day count: {e}"),
                })?;
                if !(1..=365).contains(&n) {
                    return Err(ConfigError::Invalid {
                        var: "TALDRO_UI_COOKIE_TTL_DAYS",
                        why: format!("{n} is outside 1..=365"),
                    });
                }
                n
            }
        };

        Ok(Self {
            bind,
            api_url,
            public_origin,
            apple_app_id,
            max_body_bytes,
            upstream_timeout,
            ai_timeout,
            log_format,
            cookie_key,
            cookie_ttl_days,
        })
    }
}

/// `25s`, `2m`: whole seconds, minutes, hours or days -- the API's `parse_duration`, so one value
/// means the same to both readers of `TALDRO_AI_TIMEOUT`.
pub fn parse_duration(raw: &str) -> Result<std::time::Duration, String> {
    let raw = raw.trim();
    let split = raw
        .find(|c: char| !c.is_ascii_digit())
        .ok_or_else(|| format!("expected a number with a unit (s, m, h, d), got {raw:?}"))?;
    let (digits, unit) = raw.split_at(split);
    let n: u64 = digits
        .parse()
        .map_err(|_| format!("expected a number before the unit, got {raw:?}"))?;
    let per_unit = match unit {
        "s" => 1,
        "m" => 60,
        "h" => 3600,
        "d" => 86_400,
        other => return Err(format!("unknown unit {other:?}; use s, m, h or d")),
    };
    n.checked_mul(per_unit)
        .map(std::time::Duration::from_secs)
        .ok_or_else(|| format!("{raw:?} is too long to represent"))
}

/// Accepts `http://host[:port]` and `https://host[:port]`, with at most a trailing slash.
/// Returns it without the trailing slash. Anything with a path, query or fragment is refused.
pub fn normalise_origin(var: &'static str, raw: &str) -> Result<String, ConfigError> {
    let trimmed = raw.trim().trim_end_matches('/');
    let invalid = |why: String| ConfigError::Invalid { var, why };

    let uri = trimmed
        .parse::<axum::http::Uri>()
        .map_err(|e| invalid(format!("{trimmed:?} is not a URI: {e}")))?;

    match uri.scheme_str() {
        Some("http") | Some("https") => {}
        other => return Err(invalid(format!("scheme {other:?} is not http or https"))),
    }
    let authority = uri
        .authority()
        .ok_or_else(|| invalid(format!("{trimmed:?} has no host")))?
        .as_str();
    if !uri.path().is_empty() && uri.path() != "/" {
        return Err(invalid(format!(
            "{trimmed:?} carries a path; an origin must not"
        )));
    }
    if uri.query().is_some() {
        return Err(invalid(format!(
            "{trimmed:?} carries a query; an origin must not"
        )));
    }

    Ok(format!(
        "{}://{}",
        uri.scheme_str().unwrap_or("http"),
        authority
    ))
}
