use std::net::SocketAddr;
use std::time::Duration;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum LogFormat {
    Json,
    Text,
}

/// Who may create an account: anyone (`open`), or only a person holding an invite code (`invite`).
/// Serialised because `GET /server` reports it.
///
/// The binary's default is `Open`; the chart's is `invite`, so a deployment is private unless it
/// opts out. Either way the very first account of an empty instance is always allowed -- an
/// invite-only instance with nobody in it has nobody who could issue the first invite.
#[derive(Clone, Copy, Debug, PartialEq, Eq, serde::Serialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum Registration {
    Open,
    Invite,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SmtpTls {
    /// Plain connection upgraded with STARTTLS, and refused if the server cannot. Port 587.
    StartTls,
    /// TLS from the first byte. Port 465.
    Tls,
    /// No TLS at all: for the local sink and nothing else.
    None,
}

/// `n` mail-triggering requests per client address per `window`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct IpLimit {
    pub count: u32,
    pub window: Duration,
}

impl IpLimit {
    /// What the limiter is built with when mail is off: it is never consulted then, and a limiter
    /// that admits everything is the honest value for "not in use".
    pub const UNLIMITED: IpLimit = IpLimit {
        count: u32::MAX,
        window: Duration::from_secs(1),
    };

    /// `10/1h`, the documented default and what the tests that are not about the limiter run with.
    pub const DEFAULT: IpLimit = IpLimit {
        count: 10,
        window: Duration::from_secs(3600),
    };
}

/// Everything about outgoing mail. Present exactly when `TALDRO_SMTP_HOST` is set, which is what
/// "email disabled" means: `GET /server` reports `email: false`, registration sends nothing and
/// marks the account verified, and forgot, resend and email change answer 503 `email_disabled`.
#[derive(Clone, Debug)]
pub struct MailConfig {
    pub smtp_host: String,
    pub smtp_port: u16,
    pub smtp_tls: SmtpTls,
    /// User and password, both or neither.
    pub smtp_credentials: Option<(String, String)>,
    /// `Name <addr>`; validated as one at startup.
    pub from: String,
    /// The base of every link in a mail, without a trailing slash.
    ///
    /// A copy of [`Config::public_ui_url`], not a second setting: one environment variable, read
    /// and validated once, carried here so the mail code cannot be reached with mail on and no
    /// base to build a link from. `Config::public_ui_url` stays `Option`, because a printed
    /// label's QR is happy without one.
    pub public_ui_url: String,
    pub verify_ttl: Duration,
    pub reset_ttl: Duration,
    /// The smallest gap between two mails to one account, any kinds. Measured from the newest
    /// `mail_tokens` row, so it survives a restart.
    pub resend_cooldown: Duration,
    /// Attempts per client address on the four routes that can send a mail.
    pub ip_limit: IpLimit,
}

impl MailConfig {
    /// Mail as the tests run it. The host is one nothing dials: every test that uses this hands
    /// the state a `MailSink` (`App::with_mail`), and the one test that speaks SMTP builds its own
    /// transport from `MAILPIT_SMTP`.
    pub fn for_tests() -> MailConfig {
        MailConfig {
            smtp_host: "mailpit.invalid".to_owned(),
            smtp_port: 1025,
            smtp_tls: SmtpTls::None,
            smtp_credentials: None,
            from: "taldro <noreply@taldro.test>".to_owned(),
            public_ui_url: "https://ui.test".to_owned(),
            verify_ttl: Duration::from_secs(24 * 3600),
            reset_ttl: Duration::from_secs(3600),
            resend_cooldown: Duration::from_secs(60),
            ip_limit: IpLimit::DEFAULT,
        }
    }
}

#[derive(Clone, Debug)]
pub struct Config {
    pub database_url: String,
    pub bind: SocketAddr,
    pub db_max_connections: u32,
    pub max_image_bytes: usize,
    pub trash_retention_days: u32,
    pub docs: bool,
    pub log_format: LogFormat,
    /// How long a request may take before the timeout layer answers 408. Not configurable: it is
    /// a backstop against a handler that never returns, not a knob per deployment.
    pub request_timeout: Duration,
    /// How long a request waits for its share of the memory budget before answering 503. Not
    /// configurable: `capacity::BLOCKING_WAIT` in every real process; a field only so a test can
    /// see the 503 without waiting for it.
    pub blocking_wait: Duration,
    /// `SET LOCAL lock_timeout` wherever an inventory lock is taken. Not configurable.
    pub lock_timeout: Duration,
    /// `statement_timeout` on every pooled connection. Not configurable.
    pub statement_timeout: Duration,
    /// How long a handler waits for a pooled connection before answering 503. Not configurable:
    /// [`crate::db::ACQUIRE_TIMEOUT`] in every real process; a field only so a test can choose
    /// whether it means to meet that 503 or must never meet it.
    pub acquire_timeout: Duration,
    /// Mounts the routes that exist only to drive a layer from a test, such as `/__slow`. Never
    /// true outside the test configuration.
    pub test_routes: bool,
    /// Who may create an account. Reported by `GET /server` so the clients can hide "Register".
    pub registration: Registration,
    /// `TALDRO_PUBLIC_UI_URL` (#140): the origin a printed label's QR points at, and the base of
    /// every link in every mail. Absent means labels carry the bare tag, which still scans in the
    /// apps and opens nothing in a phone's camera; it is *required* whenever [`Config::mail`] is
    /// `Some`, because a link nobody can follow is not a link.
    pub public_ui_url: Option<String>,
    /// `Some` exactly when `TALDRO_SMTP_HOST` is set. See [`MailConfig`].
    pub mail: Option<MailConfig>,
}

/// The backstop against a handler that never returns: the timeout layer answers 408 after it.
pub const REQUEST_TIMEOUT: Duration = Duration::from_secs(30);

/// How long a writer waits for an inventory's lock before giving up with 503. Every handler that
/// takes one holds it for the few statements of one write -- images are decoded before the lock --
/// so a wait of seconds is already a pile-up, not a queue.
pub const LOCK_TIMEOUT: Duration = Duration::from_secs(5);

/// How long any one statement may run, lock waits included. Well under [`REQUEST_TIMEOUT`],
/// because that timeout drops the handler but not its query: Postgres goes on waiting on a lock
/// for a client that has left, and the pooled connection is unusable until it stops. This is what
/// makes it stop. A home inventory's longest statement, a purge cascade, runs in milliseconds.
pub const STATEMENT_TIMEOUT: Duration = Duration::from_secs(10);

/// Upper bound on `TALDRO_TRASH_RETENTION_DAYS`, a century.
///
/// The bound is what Postgres can subtract from `now()`, not what fits in the `i32`
/// `trash::purge_older_than` casts to: `now() - make_interval(days => 2147483647)` is `ERROR:
/// timestamp out of range`, so every value from roughly 2.4 million days upwards makes the hourly
/// sweep fail rather than delete anything. Values that large are configuration mistakes either
/// way, and rejecting them at startup is the only place that can still be loud about it.
pub const MAX_TRASH_RETENTION_DAYS: u32 = 36_500;

/// `<integer><unit>`: `45s`, `15m`, `24h`, `7d`. Whole numbers, one unit, nothing else.
///
/// Its own parser rather than a crate: those four units are every unit the design's configuration
/// table uses, the values are read once at startup, and a hand-written parser is what lets the
/// error name the units this API actually takes instead of a general grammar's.
pub fn parse_duration(raw: &str) -> Result<Duration, String> {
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
        .map(Duration::from_secs)
        .ok_or_else(|| format!("{raw:?} is too long to represent"))
}

/// `n/duration`: `10/1h`. Both halves have to be at least one.
pub fn parse_ip_limit(raw: &str) -> Result<IpLimit, String> {
    let (count, window) = raw
        .trim()
        .split_once('/')
        .ok_or_else(|| format!("expected n/duration such as 10/1h, got {raw:?}"))?;
    let count: u32 = count
        .trim()
        .parse()
        .map_err(|_| format!("expected a count before the slash, got {raw:?}"))?;
    if count == 0 {
        // Zero would refuse the first attempt with a `Retry-After` of the whole window, which is
        // not "no limit" and not a setting anyone means. Switching mail off is how mail is off.
        return Err("the count must be at least 1".to_owned());
    }
    let window = parse_duration(window)?;
    if window.is_zero() {
        return Err("the window must be longer than zero".to_owned());
    }
    Ok(IpLimit { count, window })
}

#[derive(Debug, thiserror::Error)]
pub enum ConfigError {
    #[error("{0} is required")]
    Missing(&'static str),
    #[error("{0} is invalid: {1}")]
    Invalid(&'static str, String),
}

/// One environment value parsed into `T`, or the default when it is unset. Module-level rather
/// than nested in `from_lookup`, because `mail_config` below needs it too.
fn parse<T>(
    get: &impl Fn(&str) -> Option<String>,
    key: &'static str,
    default: T,
) -> Result<T, ConfigError>
where
    T: std::str::FromStr,
    T::Err: std::fmt::Display,
{
    match get(key) {
        None => Ok(default),
        Some(raw) => raw
            .trim()
            .parse()
            .map_err(|e: T::Err| ConfigError::Invalid(key, e.to_string())),
    }
}

/// The `TALDRO_SMTP_*` and `TALDRO_MAIL_*` block. Every value is parsed whether or not the host is
/// set -- the design says the API refuses to start on a malformed value, and a value nobody reads
/// today is read the day the host is set -- but the two that have no default are only required
/// once there is a host to send through.
///
/// `public_ui_url` arrives already trimmed and scheme-checked from `from_lookup`: it is one
/// setting with two readers (a printed label's QR, and these links), so it is read and validated
/// in one place and copied here.
fn mail_config(
    get: &impl Fn(&str) -> Option<String>,
    public_ui_url: Option<&str>,
) -> Result<Option<MailConfig>, ConfigError> {
    fn duration(
        get: &impl Fn(&str) -> Option<String>,
        key: &'static str,
        default: &str,
        min_one_second: bool,
    ) -> Result<Duration, ConfigError> {
        let raw = get(key).unwrap_or_else(|| default.to_owned());
        let d = parse_duration(&raw).map_err(|e| ConfigError::Invalid(key, e))?;
        if min_one_second && d.is_zero() {
            return Err(ConfigError::Invalid(key, "must be at least 1s".to_owned()));
        }
        Ok(d)
    }
    let non_empty = |key: &str| {
        get(key)
            .map(|v| v.trim().to_owned())
            .filter(|v| !v.is_empty())
    };

    let smtp_port: u16 = parse(get, "TALDRO_SMTP_PORT", 587)?;
    if smtp_port == 0 {
        return Err(ConfigError::Invalid(
            "TALDRO_SMTP_PORT",
            "must be 1 to 65535".to_owned(),
        ));
    }
    let smtp_tls = match get("TALDRO_SMTP_TLS").as_deref().map(str::trim) {
        None | Some("starttls") => SmtpTls::StartTls,
        Some("tls") => SmtpTls::Tls,
        Some("none") => SmtpTls::None,
        Some(other) => {
            return Err(ConfigError::Invalid(
                "TALDRO_SMTP_TLS",
                format!("expected starttls, tls or none, got {other}"),
            ));
        }
    };
    let smtp_credentials = match (
        non_empty("TALDRO_SMTP_USER"),
        non_empty("TALDRO_SMTP_PASSWORD"),
    ) {
        (Some(user), Some(password)) => Some((user, password)),
        (None, None) => None,
        // A user with no password is a relay that refuses the connection at the first send rather
        // than at boot, which is the wrong place to find out.
        _ => {
            return Err(ConfigError::Invalid(
                "TALDRO_SMTP_USER",
                "TALDRO_SMTP_USER and TALDRO_SMTP_PASSWORD must be set together".to_owned(),
            ));
        }
    };
    let verify_ttl = duration(get, "TALDRO_MAIL_VERIFY_TTL", "24h", true)?;
    let reset_ttl = duration(get, "TALDRO_MAIL_RESET_TTL", "1h", true)?;
    let resend_cooldown = duration(get, "TALDRO_MAIL_RESEND_COOLDOWN", "60s", false)?;
    let ip_limit = match get("TALDRO_MAIL_IP_LIMIT") {
        None => IpLimit::DEFAULT,
        Some(raw) => {
            parse_ip_limit(&raw).map_err(|e| ConfigError::Invalid("TALDRO_MAIL_IP_LIMIT", e))?
        }
    };
    // Parsed on the way in, whether or not a host makes it matter: `lettre` is what will read it,
    // so it is parsed by the same code that will put it on an envelope.
    if let Some(from) = non_empty("TALDRO_SMTP_FROM") {
        from.parse::<lettre::message::Mailbox>().map_err(|e| {
            ConfigError::Invalid("TALDRO_SMTP_FROM", format!("expected `Name <addr>`: {e}"))
        })?;
    }

    let Some(smtp_host) = non_empty("TALDRO_SMTP_HOST") else {
        return Ok(None);
    };
    let from = non_empty("TALDRO_SMTP_FROM").ok_or(ConfigError::Missing("TALDRO_SMTP_FROM"))?;
    // A relay with no base URL would send mail whose every link points nowhere; refusing to start
    // is the only place that can still be loud about it.
    let public_ui_url = public_ui_url
        .map(str::to_owned)
        .ok_or(ConfigError::Missing("TALDRO_PUBLIC_UI_URL"))?;
    Ok(Some(MailConfig {
        smtp_host,
        smtp_port,
        smtp_tls,
        smtp_credentials,
        from,
        public_ui_url,
        verify_ttl,
        reset_ttl,
        resend_cooldown,
        ip_limit,
    }))
}

impl Config {
    pub fn from_env() -> Result<Config, ConfigError> {
        Self::from_lookup(|key| std::env::var(key).ok())
    }

    pub fn from_lookup(get: impl Fn(&str) -> Option<String>) -> Result<Config, ConfigError> {
        let database_url = get("DATABASE_URL")
            .filter(|v| !v.trim().is_empty())
            .ok_or(ConfigError::Missing("DATABASE_URL"))?;
        let log_format = match get("TALDRO_LOG_FORMAT").as_deref().map(str::trim) {
            None | Some("json") => LogFormat::Json,
            Some("text") => LogFormat::Text,
            Some(other) => {
                return Err(ConfigError::Invalid(
                    "TALDRO_LOG_FORMAT",
                    format!("expected json or text, got {other}"),
                ));
            }
        };
        let max_image_bytes = parse(&get, "TALDRO_MAX_IMAGE_BYTES", 10 * 1024 * 1024)?;
        let max_decode_mib = crate::images::decode::max_cost_mib(max_image_bytes);
        if max_decode_mib > crate::capacity::BLOCKING_BUDGET_MIB {
            // The decode of the largest image this would admit could never get its permits, so
            // every such upload would wait out the budget and answer 503 forever.
            return Err(ConfigError::Invalid(
                "TALDRO_MAX_IMAGE_BYTES",
                format!(
                    "the largest image decode would need {max_decode_mib} MiB of the {} MiB memory budget",
                    crate::capacity::BLOCKING_BUDGET_MIB
                ),
            ));
        }
        let trash_retention_days = parse(&get, "TALDRO_TRASH_RETENTION_DAYS", 30u32)?;
        if trash_retention_days > MAX_TRASH_RETENTION_DAYS {
            return Err(ConfigError::Invalid(
                "TALDRO_TRASH_RETENTION_DAYS",
                format!("must be at most {MAX_TRASH_RETENTION_DAYS}"),
            ));
        }
        let registration = match get("TALDRO_REGISTRATION").as_deref().map(str::trim) {
            None | Some("open") => Registration::Open,
            Some("invite") => Registration::Invite,
            Some(other) => {
                return Err(ConfigError::Invalid(
                    "TALDRO_REGISTRATION",
                    format!("expected open or invite, got {other}"),
                ));
            }
        };
        // One field, two readers: the QR on a printed label and the links in the mails. The
        // trailing slash comes off here rather than at each of them, so `{base}/verify?token=…`
        // never becomes `//verify`.
        let public_ui_url =
            match get("TALDRO_PUBLIC_UI_URL").map(|v| v.trim().trim_end_matches('/').to_owned()) {
                None => None,
                Some(v) if v.is_empty() => None,
                Some(v) if v.starts_with("http://") || v.starts_with("https://") => Some(v),
                Some(v) => {
                    return Err(ConfigError::Invalid(
                        "TALDRO_PUBLIC_UI_URL",
                        format!("expected an http(s) URL, got {v}"),
                    ));
                }
            };
        let mail = mail_config(&get, public_ui_url.as_deref())?;
        Ok(Config {
            database_url,
            bind: parse(
                &get,
                "TALDRO_BIND",
                "0.0.0.0:8080".parse().expect("valid default"),
            )?,
            db_max_connections: parse(&get, "TALDRO_DB_MAX_CONNECTIONS", 10)?,
            max_image_bytes,
            trash_retention_days,
            docs: parse(&get, "TALDRO_DOCS", true)?,
            log_format,
            request_timeout: REQUEST_TIMEOUT,
            blocking_wait: crate::capacity::BLOCKING_WAIT,
            lock_timeout: LOCK_TIMEOUT,
            statement_timeout: STATEMENT_TIMEOUT,
            acquire_timeout: crate::db::ACQUIRE_TIMEOUT,
            test_routes: false,
            registration,
            public_ui_url,
            mail,
        })
    }

    /// Configuration used by integration tests. The database is the one `#[sqlx::test]` made for
    /// the test -- the harness hands its connection details over, and `database_url` is never
    /// dialled. The image limit is small so a 413 is cheap to trigger.
    ///
    /// Every deadline this API answers 503 on is put where no honest test can reach it, for the
    /// reason spelled out on `request_timeout` below: a test that is not about capacity must not
    /// be able to read one back. They are wall-clock deadlines on a machine the suite does not
    /// own -- 188 tests, many at a time, one Postgres between them, and a CI node that also
    /// builds other things -- and when that machine stalls, the API refusing work it cannot do in
    /// time is correct behaviour and a test asserting `201` still fails. Measured on the CI host
    /// while this was written: 16 tests starting together, each dropping and creating a database,
    /// left Postgres inside a single checkpoint for 48 s, one `fsync` of it taking 32.6 s. The
    /// tests that want to see a 503 set the one deadline they are about, short, themselves.
    pub fn for_tests() -> Config {
        Config {
            database_url: "postgres://unused@localhost/unused".to_owned(),
            bind: "127.0.0.1:0".parse().expect("valid"),
            // What `#[sqlx::test]`'s own pool allows, so a test that fires several requests at
            // once behaves as it always has.
            db_max_connections: 5,
            max_image_bytes: 1024 * 1024,
            trash_retention_days: 30,
            docs: true,
            log_format: LogFormat::Text,
            // An hour, and absurd on purpose: under tests this layer must never fire by
            // accident, so the default is put where no honest request can reach it. The plan
            // asked for 1 s and that timed out nine auth tests -- one argon2id hash costs
            // ~0.4 s in an unoptimized build, and a registration under a parallel run costs
            // several times that. Any finite replacement is a calibration against one machine:
            // the slowest test observed here took 3.7 s, in a debug build, at 12-way
            // parallelism, on a shared CI runner, and a number a small multiple above that
            // turns a loaded runner into a confusing 408 in a test that is about something
            // else. Nothing needs the default to fire. A test that wants to *see* the layer
            // fire sets its own: `tests/middleware.rs` builds an app with a 100 ms timeout.
            request_timeout: Duration::from_secs(3600),
            // Minutes, for the same reason and by the same argument. These used to be the
            // production values -- two seconds on the budget, five on a lock, ten on a statement,
            // five on getting a pooled connection -- on the reasoning that no test waits on any of
            // them unless it means to. That reasoning holds only while the machine is healthy: on
            // a stalled one the wait happens anyway, and nine tests that are about the trash, a
            // NUL byte and the OpenAPI document read back `503 unavailable` from a `create item`
            // and a `lookup` that were doing nothing wrong. Nothing honest reaches these, and the
            // ordering the production values keep -- a lock wait gives up before the statement it
            // is part of, and that before the request -- is kept here too.
            blocking_wait: Duration::from_secs(600),
            lock_timeout: Duration::from_secs(600),
            statement_timeout: Duration::from_secs(1200),
            acquire_timeout: Duration::from_secs(600),
            test_routes: true,
            // The binary's own default, so a test that is not about the registration mode meets
            // the behaviour the API ships with.
            registration: Registration::Open,
            public_ui_url: None,
            // No relay: `App::new` is a server with mail switched off, which is what most of the
            // suite is about. `Config::for_tests_with_mail` is the other half.
            mail: None,
        }
    }

    /// `for_tests` with mail on. See [`MailConfig::for_tests`] for what "on" means here.
    pub fn for_tests_with_mail() -> Config {
        Config {
            public_ui_url: Some(MailConfig::for_tests().public_ui_url),
            mail: Some(MailConfig::for_tests()),
            ..Config::for_tests()
        }
    }

    /// The link a label's QR carries: `<TALDRO_PUBLIC_UI_URL>/t/<tag>`. A generated tag is `[a-z2-7-]`, so
    /// there is nothing here to percent-encode.
    pub fn tag_link(&self, tag: &str) -> Option<String> {
        self.public_ui_url
            .as_ref()
            .map(|base| format!("{base}/t/{tag}"))
    }

    /// JSON body limit for the two routes that carry an image: the largest image as base64 plus
    /// room for the rest of the document. Every other route gets [`SMALL_BODY_LIMIT`].
    pub fn body_limit(&self) -> usize {
        self.max_image_bytes * 4 / 3 + 65_536
    }
}

/// The JSON body limit for every route that does not carry an image. Login, registration, a
/// password change, an account deletion, an inventory or member or invite write: the largest of
/// them sends a few hundred bytes, so 16 KiB is generous and anything past it is a client bug or
/// an attempt to spend memory. Applying [`Config::body_limit`] -- the 13.4 MiB an image needs --
/// to these routes let a handful of concurrent large-body requests buffer past the pod's 256 MiB
/// limit and OOM the single replica before any handler, validation, or the memory budget ran, and
/// on the anonymous auth routes no credentials were needed to do it. Only item create and update
/// carry the large limit now; see `items::routes`.
pub const SMALL_BODY_LIMIT: usize = 16 * 1024;

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashMap;

    fn lookup(pairs: &[(&str, &str)]) -> impl Fn(&str) -> Option<String> {
        let map: HashMap<String, String> = pairs
            .iter()
            .map(|(k, v)| ((*k).to_owned(), (*v).to_owned()))
            .collect();
        move |key| map.get(key).cloned()
    }

    /// Mutation: drop `trim_end_matches('/')` and the link gains a double slash, failing the first
    /// assertion.
    #[test]
    fn the_public_ui_url_loses_its_trailing_slash_and_builds_a_tag_link() {
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_PUBLIC_UI_URL", "https://ui.taldro.com/"),
        ]))
        .unwrap();
        assert_eq!(
            c.tag_link("tt-abcdefghijklmn23").as_deref(),
            Some("https://ui.taldro.com/t/tt-abcdefghijklmn23")
        );
        let bare = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap();
        assert!(bare.tag_link("tt-abcdefghijklmn23").is_none());
        assert!(
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_PUBLIC_UI_URL", "ui.taldro.com"),
            ]))
            .is_err(),
            "an origin with no scheme is a configuration mistake, not a link"
        );
    }

    #[test]
    fn defaults_apply_when_only_database_url_is_set() {
        let c = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap();
        assert_eq!(c.bind.port(), 8080);
        assert_eq!(c.db_max_connections, 10);
        assert_eq!(c.max_image_bytes, 10 * 1024 * 1024);
        assert_eq!(c.trash_retention_days, 30);
        assert!(c.docs);
        assert_eq!(c.log_format, LogFormat::Json);
        assert_eq!(c.request_timeout, Duration::from_secs(30));
        assert_eq!(c.blocking_wait, crate::capacity::BLOCKING_WAIT);
        assert_eq!(c.lock_timeout, LOCK_TIMEOUT);
        assert_eq!(c.statement_timeout, STATEMENT_TIMEOUT);
        assert_eq!(c.acquire_timeout, crate::db::ACQUIRE_TIMEOUT);
        assert!(
            !c.test_routes,
            "the test-only routes never exist in a real process"
        );
    }

    /// A lock wait is one statement, so it has to give up before the statement does, and the
    /// statement before the request: each bound answers for the one outside it. Waiting on the
    /// memory budget and on a pooled connection comes before any of them and is shorter still.
    ///
    /// The test configuration keeps the same ordering with every value pushed out of reach, so
    /// this asserts it for both: the relation is what makes each 503 mean what it says, and a
    /// test configuration that inverted it would answer the wrong one.
    #[test]
    fn every_wait_is_bounded_inside_the_request_timeout() {
        for c in [
            Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap(),
            Config::for_tests(),
        ] {
            assert!(c.lock_timeout < c.statement_timeout);
            assert!(c.statement_timeout < c.request_timeout);
            assert!(c.blocking_wait < c.request_timeout);
            assert!(c.acquire_timeout < c.request_timeout);
        }
    }

    /// Nothing an honest test does can reach a capacity deadline, so no test that is not about
    /// capacity can read back a 503 because the machine it runs on was busy. Five minutes is two
    /// orders of magnitude past the slowest request this suite has been seen to make on a loaded
    /// runner, and six times the longest stall the CI host's Postgres has been caught in.
    #[test]
    fn the_test_configuration_puts_every_capacity_deadline_out_of_reach() {
        let c = Config::for_tests();
        for (what, wait) in [
            ("the memory budget", c.blocking_wait),
            ("a lock", c.lock_timeout),
            ("a statement", c.statement_timeout),
            ("a pooled connection", c.acquire_timeout),
            ("the request", c.request_timeout),
        ] {
            assert!(
                wait >= Duration::from_secs(300),
                "waiting for {what} gives up after {wait:?}, which a busy machine can reach"
            );
        }
    }

    /// The largest image the limit admits has to be decodable inside the memory budget; a limit
    /// past that would turn every large upload into a 503 that no retry can fix.
    #[test]
    fn an_image_limit_the_memory_budget_cannot_decode_is_rejected() {
        let err = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_MAX_IMAGE_BYTES", "104857600"),
        ]))
        .unwrap_err();
        assert!(matches!(
            err,
            ConfigError::Invalid("TALDRO_MAX_IMAGE_BYTES", _)
        ));
        // The documented ceiling, spec section 12: 12 780 544 bytes is accepted, one more is not.
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_MAX_IMAGE_BYTES", "12780544"),
        ]))
        .unwrap();
        assert_eq!(c.max_image_bytes, 12_780_544);
        assert!(
            Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_MAX_IMAGE_BYTES", "12780545"),
            ]))
            .is_err()
        );
    }

    #[test]
    fn missing_database_url_is_an_error() {
        let err = Config::from_lookup(lookup(&[])).unwrap_err();
        assert!(matches!(err, ConfigError::Missing("DATABASE_URL")));
    }

    #[test]
    fn invalid_number_names_the_variable() {
        let err = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_MAX_IMAGE_BYTES", "lots"),
        ]))
        .unwrap_err();
        assert!(matches!(
            err,
            ConfigError::Invalid("TALDRO_MAX_IMAGE_BYTES", _)
        ));
    }

    #[test]
    fn retention_past_the_interval_range_is_rejected() {
        let over = (u64::from(MAX_TRASH_RETENTION_DAYS) + 1).to_string();
        let err = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_TRASH_RETENTION_DAYS", &over),
        ]))
        .unwrap_err();
        assert!(matches!(
            err,
            ConfigError::Invalid("TALDRO_TRASH_RETENTION_DAYS", _)
        ));

        let at_limit = MAX_TRASH_RETENTION_DAYS.to_string();
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_TRASH_RETENTION_DAYS", &at_limit),
        ]))
        .unwrap();
        assert_eq!(c.trash_retention_days, MAX_TRASH_RETENTION_DAYS);
        // The accepted maximum has to be one the sweep can actually hand to Postgres; that it is
        // subtractable from `now()` is asserted against a real server in
        // `tests/trash.rs::the_largest_accepted_retention_is_one_postgres_can_subtract`.
        assert!(
            c.trash_retention_days < 2_400_000,
            "past roughly 2.4 million days `now() - make_interval(days => …)` is out of range"
        );
    }

    #[test]
    fn text_log_format_and_docs_off() {
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_LOG_FORMAT", "text"),
            ("TALDRO_DOCS", "false"),
        ]))
        .unwrap();
        assert_eq!(c.log_format, LogFormat::Text);
        assert!(!c.docs);
    }

    #[test]
    fn body_limit_covers_base64_growth() {
        let c = Config::for_tests();
        assert!(c.body_limit() > c.max_image_bytes * 4 / 3);
    }

    #[test]
    fn registration_defaults_to_open_and_takes_only_the_two_modes() {
        let c = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap();
        assert_eq!(c.registration, Registration::Open);
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_REGISTRATION", " invite "),
        ]))
        .unwrap();
        assert_eq!(c.registration, Registration::Invite);
        let err = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_REGISTRATION", "closed"),
        ]))
        .unwrap_err();
        assert!(matches!(
            err,
            ConfigError::Invalid("TALDRO_REGISTRATION", _)
        ));
    }

    /// No host, no mail -- and the other mail values still have to parse, because a malformed one
    /// is a mistake whether or not it is in use today.
    ///
    /// Mutation: return `Ok(None)` at the top of `mail_config` when the host is unset -> the
    /// second half reads `Ok`.
    #[test]
    fn mail_is_off_without_a_host_and_its_values_are_still_checked() {
        let c = Config::from_lookup(lookup(&[("DATABASE_URL", "postgres://x")])).unwrap();
        assert!(c.mail.is_none());
        let err = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_MAIL_VERIFY_TTL", "soon"),
        ]))
        .unwrap_err();
        assert!(matches!(
            err,
            ConfigError::Invalid("TALDRO_MAIL_VERIFY_TTL", _)
        ));
    }

    /// Mutation: default the cooldown to `600s` -> the `resend_cooldown` assertion fails.
    #[test]
    fn a_host_needs_a_sender_and_a_public_ui_url_and_takes_the_defaults_for_the_rest() {
        let base = [
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_SMTP_HOST", "smtp.example.com"),
        ];
        let err = Config::from_lookup(lookup(&base)).unwrap_err();
        assert!(
            matches!(err, ConfigError::Missing("TALDRO_SMTP_FROM")),
            "{err}"
        );
        let mut with_from = base.to_vec();
        with_from.push(("TALDRO_SMTP_FROM", "taldro <noreply@example.com>"));
        let err = Config::from_lookup(lookup(&with_from)).unwrap_err();
        assert!(
            matches!(err, ConfigError::Missing("TALDRO_PUBLIC_UI_URL")),
            "{err}"
        );
        let mut full = with_from.clone();
        full.push(("TALDRO_PUBLIC_UI_URL", "https://ui.example.com/"));
        let c = Config::from_lookup(lookup(&full)).unwrap();
        let mail = c.mail.unwrap();
        assert_eq!(mail.smtp_host, "smtp.example.com");
        assert_eq!(mail.smtp_port, 587);
        assert_eq!(mail.smtp_tls, SmtpTls::StartTls);
        assert!(mail.smtp_credentials.is_none());
        assert_eq!(mail.from, "taldro <noreply@example.com>");
        assert_eq!(
            mail.public_ui_url, "https://ui.example.com",
            "the trailing slash is dropped"
        );
        // One setting, two readers: the label QR reads it off `Config`, the links off `MailConfig`.
        assert_eq!(
            c.public_ui_url.as_deref(),
            Some(mail.public_ui_url.as_str())
        );
        assert_eq!(mail.verify_ttl, Duration::from_secs(24 * 3600));
        assert_eq!(mail.reset_ttl, Duration::from_secs(3600));
        assert_eq!(mail.resend_cooldown, Duration::from_secs(60));
        assert_eq!(
            mail.ip_limit,
            IpLimit {
                count: 10,
                window: Duration::from_secs(3600)
            }
        );
    }

    #[test]
    fn smtp_credentials_come_in_pairs() {
        let err = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_SMTP_USER", "u"),
        ]))
        .unwrap_err();
        assert!(
            matches!(err, ConfigError::Invalid("TALDRO_SMTP_USER", _)),
            "{err}"
        );
        let c = Config::from_lookup(lookup(&[
            ("DATABASE_URL", "postgres://x"),
            ("TALDRO_SMTP_HOST", "smtp.example.com"),
            ("TALDRO_SMTP_FROM", "noreply@example.com"),
            ("TALDRO_PUBLIC_UI_URL", "https://ui.example.com"),
            ("TALDRO_SMTP_USER", "u"),
            ("TALDRO_SMTP_PASSWORD", "p"),
            ("TALDRO_SMTP_TLS", "tls"),
            ("TALDRO_SMTP_PORT", "465"),
        ]))
        .unwrap();
        let mail = c.mail.unwrap();
        assert_eq!(
            mail.smtp_credentials,
            Some(("u".to_owned(), "p".to_owned()))
        );
        assert_eq!(mail.smtp_tls, SmtpTls::Tls);
        assert_eq!(mail.smtp_port, 465);
    }

    /// The design says the API refuses to start on a malformed value, and the message has to name
    /// the variable -- a process that dies saying "invalid" and nothing else is a deployment
    /// somebody bisects by hand.
    ///
    /// Mutation: drop the `TALDRO_SMTP_FROM` parse -> that row reads `Ok`.
    #[test]
    fn malformed_mail_values_are_named() {
        for (key, value) in [
            ("TALDRO_SMTP_PORT", "0"),
            ("TALDRO_SMTP_PORT", "70000"),
            ("TALDRO_SMTP_TLS", "ssl"),
            ("TALDRO_SMTP_FROM", "not an address"),
            ("TALDRO_PUBLIC_UI_URL", "ui.example.com"),
            ("TALDRO_MAIL_RESET_TTL", "0s"),
            ("TALDRO_MAIL_IP_LIMIT", "10"),
            ("TALDRO_MAIL_IP_LIMIT", "0/1h"),
        ] {
            let err = Config::from_lookup(lookup(&[
                ("DATABASE_URL", "postgres://x"),
                ("TALDRO_SMTP_HOST", "smtp.example.com"),
                ("TALDRO_SMTP_FROM", "noreply@example.com"),
                ("TALDRO_PUBLIC_UI_URL", "https://ui.example.com"),
                (key, value),
            ]))
            .unwrap_err();
            assert!(
                matches!(&err, ConfigError::Invalid(k, _) if *k == key),
                "{key}={value}: {err}"
            );
        }
    }

    /// Mutation: read `m` as hours -> `15m` parses to 54 000 s.
    #[test]
    fn durations_and_ip_limits_parse_their_units() {
        assert_eq!(parse_duration("45s"), Ok(Duration::from_secs(45)));
        assert_eq!(parse_duration("15m"), Ok(Duration::from_secs(900)));
        assert_eq!(parse_duration(" 24h "), Ok(Duration::from_secs(86_400)));
        assert_eq!(parse_duration("7d"), Ok(Duration::from_secs(604_800)));
        for bad in ["", "h", "1x", "1.5h", "-1h", "1 h", "99999999999999999999h"] {
            assert!(parse_duration(bad).is_err(), "{bad:?} parsed");
        }
        assert_eq!(
            parse_ip_limit("10/1h"),
            Ok(IpLimit {
                count: 10,
                window: Duration::from_secs(3600)
            })
        );
        for bad in ["10", "0/1h", "10/0s", "ten/1h", "/1h"] {
            assert!(parse_ip_limit(bad).is_err(), "{bad:?} parsed");
        }
    }

    #[test]
    fn the_test_configurations_differ_only_in_mail() {
        assert!(Config::for_tests().mail.is_none());
        assert_eq!(Config::for_tests().registration, Registration::Open);
        let with = Config::for_tests_with_mail();
        let mail = with.mail.as_ref().expect("mail on");
        assert_eq!(mail.public_ui_url, "https://ui.test");
        assert_eq!(mail.resend_cooldown, Duration::from_secs(60));
        assert_eq!(with.request_timeout, Config::for_tests().request_timeout);
        assert!(
            mail.from.parse::<lettre::message::Mailbox>().is_ok(),
            "the test sender is one the mailer could put on an envelope"
        );
    }
}
