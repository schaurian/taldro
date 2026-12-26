//! The whole proxy. No business logic lives here: it forwards bytes, and the browser's
//! credential stops here and leaves as one header of ours. Three properties are load-bearing and
//! are unit-tested in `tests/proxy.rs` and `tests/auth.rs`:
//!
//! 1. `path_and_query()` is forwarded byte-for-byte and never re-parsed. `http::Uri` stores the
//!    path as raw bytes and neither decodes nor normalises percent-encoding, so building the
//!    upstream URI by string concatenation preserves a tag containing `%2F`, `%23` or `%25`.
//! 2. `Authorization` is removed and then re-inserted, never merged, so a page script cannot
//!    smuggle a bearer of its own through the proxy. `authed` below unseals the session cookie
//!    into exactly that header, which is why the guard is a test and not a comment.
//! 3. `Cookie` is removed. The session is consumed at this boundary and the API has no use for
//!    it -- forwarding it would put the sealed blob in the API's access logs and tracing spans
//!    on every single request, for nothing.

use axum::body::Body;
use axum::extract::{Request, State};
use axum::http::{HeaderValue, Method, Uri, header};
use axum::response::Response;
use http_body_util::{BodyExt, Limited};
// The `http_body::Body` trait, re-exported by hyper, for `size_hint()`. Aliased because
// `axum::body::Body` above already owns the name.
use hyper::body::Body as HttpBody;
use hyper_util::client::legacy::Client;
use hyper_util::client::legacy::connect::HttpConnector;
use hyper_util::rt::TokioExecutor;

use crate::AppState;
use crate::config::Config;
use crate::error::UiError;

pub type HttpClient = Client<HttpConnector, Body>;

pub fn make_client() -> HttpClient {
    let mut connector = HttpConnector::new();
    connector.set_nodelay(true);
    connector.set_connect_timeout(Some(std::time::Duration::from_secs(5)));
    Client::builder(TokioExecutor::new())
        .pool_idle_timeout(std::time::Duration::from_secs(30))
        .build(connector)
}

/// RFC 9110 hop-by-hop headers. Lowercase, sorted, so the list reads as the spec does.
pub const HOP_BY_HOP: [&str; 8] = [
    "connection",
    "keep-alive",
    "proxy-authenticate",
    "proxy-authorization",
    "te",
    "trailer",
    "transfer-encoding",
    "upgrade",
];

/// The fixed list above plus whatever `Connection` names. RFC 9110 section 7.6.1 makes every
/// field named in `Connection` hop-by-hop for that message too, so a header is not safe to
/// forward just because it is absent from the constant; `Connection: x-foo` makes `x-foo`
/// single-hop. The names are read before the loop removes `Connection` itself.
///
/// Order matters at the one call site that re-inserts a header: `forward` strips first and sets
/// `Authorization` afterwards, so `Connection: authorization` cannot strip the bearer we chose.
///
/// `pub` for the same reason `upstream_uri` is: it runs in both directions and the response
/// direction is awkward to drive through wiremock, so it has a unit test of its own.
pub fn strip_hop_by_hop(headers: &mut axum::http::HeaderMap) {
    let named: Vec<axum::http::HeaderName> = headers
        .get_all(header::CONNECTION)
        .iter()
        .filter_map(|v| v.to_str().ok())
        .flat_map(|v| v.split(','))
        .filter_map(|token| axum::http::HeaderName::try_from(token.trim()).ok())
        .collect();
    for name in HOP_BY_HOP {
        headers.remove(name);
    }
    for name in named {
        headers.remove(name);
    }
}

/// True when anywhere in this error's source chain sits the `LengthLimitError` that `Limited`
/// raises. The chain is walked rather than downcast at one level because it is long and none of
/// its links is ours: hyper-util's client error wraps hyper's, which wraps the boxed `axum::Error`
/// that `Body::new` put around `Limited`'s own error.
fn length_limit_hit(err: &(dyn std::error::Error + 'static)) -> bool {
    let mut cur = Some(err);
    while let Some(e) = cur {
        if e.is::<http_body_util::LengthLimitError>() {
            return true;
        }
        cur = e.source();
    }
    false
}

/// The API's import route, spelled out. `ui/server` has no router for `/api/v1/**` -- everything
/// under it is one wildcard -- so this string is the only handle on "which request is this".
pub const IMPORT_PATH: &str = "/api/v1/inventories/import";

/// The CSV import (Homebox or a spreadsheet): the same rebuild behind a smaller body, so the same
/// deadline (spec 2026-12-25-homebox-csv-import).
pub const CSV_IMPORT_PATH: &str = "/api/v1/inventories/import/csv";

/// How long the import may take, upstream. Its body is small now -- `inventory.json` alone, at
/// most 12 MiB, under the ceiling every path has -- but the rebuild behind it is not: a
/// 25 000-item replay is database work that can outlast the ordinary deadline, and a proxy that
/// gives up before the API commits tells a person the import failed while the inventory exists,
/// so a retry makes a second one (import plan of 2026-09-21, decided question 16). Deliberately
/// *outside* the API's own 600 s, so a slow import is answered by the API's own `408` document,
/// with its code and its request id, rather than by this proxy's bare 504.
pub const IMPORT_UPSTREAM_TIMEOUT: std::time::Duration = std::time::Duration::from_secs(620);

/// What the proxy gives the three AI routes over TWICE `TALDRO_AI_TIMEOUT`. On a local
/// (`openai-compatible`) host the API retries the first call after idle once, so it gives them
/// 5 s (draft, ask) or 15 s (find) over twice the value (`api/src/lib.rs`, `deadline_for`,
/// `AiConfig::provider_budget`); this proxy does not know the provider, so it assumes the retry,
/// and 20 s keeps it the outer deadline: a slow model is the API's own 502, not this proxy's bare
/// 504. At the default 25 s it is 70 s.
pub const AI_PROXY_MARGIN: std::time::Duration = std::time::Duration::from_secs(20);

/// What the proxy gives `ai/receipt` over `TALDRO_AI_TIMEOUT` (#377). The API calls the provider
/// for a receipt with the AI timeout plus 35 s (a whole document is read, not one photograph) and
/// gives the route 10 s more (`api/src/lib.rs`, `RECEIPT_MARGIN`); 50 s keeps this one 5 s
/// outside it. At the default 25 s that is 75 s against the API's 70 s.
pub const RECEIPT_PROXY_MARGIN: std::time::Duration = std::time::Duration::from_secs(50);

/// The upstream deadline for one request: the import's for a `POST` to the import path, twice the
/// AI timeout plus [`AI_PROXY_MARGIN`] (never less than the configured one) for a `POST` to an
/// inventory's `ai/draft`, `ai/ask` or `ai/find`, the configured one for everything else. Keyed on
/// the exact method and path: 620 s on every route would let one wedged upstream hold a browser
/// connection for ten minutes, which is the thing the configured timeout exists to stop. The body
/// ceiling is no longer per path -- every request, the import included, has `max_body_bytes`.
pub fn deadline_for(method: &Method, path: &str, cfg: &Config) -> std::time::Duration {
    if method == Method::POST && (path == IMPORT_PATH || path == CSV_IMPORT_PATH) {
        IMPORT_UPSTREAM_TIMEOUT
    } else if method == Method::POST && is_ai_path(path) {
        cfg.upstream_timeout
            .max(cfg.ai_timeout * 2 + AI_PROXY_MARGIN)
    } else if method == Method::POST && is_inventory_route(path, "/ai/receipt") {
        cfg.upstream_timeout
            .max(cfg.ai_timeout + RECEIPT_PROXY_MARGIN)
    } else {
        cfg.upstream_timeout
    }
}

/// `/api/v1/inventories/<one segment>/ai/{draft,ask,find}`, and nothing longer or shorter.
fn is_ai_path(path: &str) -> bool {
    let Some(rest) = path.strip_prefix("/api/v1/inventories/") else {
        return false;
    };
    ["/ai/draft", "/ai/ask", "/ai/find"].iter().any(|tail| {
        rest.strip_suffix(tail)
            .is_some_and(|inv| !inv.is_empty() && !inv.contains('/'))
    })
}

/// `/api/v1/inventories/<one segment><tail>`, and nothing longer or shorter.
fn is_inventory_route(path: &str, tail: &str) -> bool {
    path.strip_prefix("/api/v1/inventories/")
        .and_then(|rest| rest.strip_suffix(tail))
        .is_some_and(|inv| !inv.is_empty() && !inv.contains('/'))
}

/// `api_url` + the request's path and query, concatenated. Never parsed apart, never re-encoded.
pub fn upstream_uri(api_url: &str, req_uri: &Uri) -> Result<Uri, UiError> {
    let pq = req_uri.path_and_query().map(|p| p.as_str()).unwrap_or("/");
    let raw = format!("{api_url}{pq}");
    raw.parse::<Uri>()
        .map_err(|e| UiError::bad_request(format!("unusable request path: {e}")))
}

/// Appends the address this request came from to `x-forwarded-for`, as every proxy does. The API
/// believes the header only from proxies it trusts and reads it from the right
/// (`TALDRO_TRUSTED_PROXIES`, security review 2026-12-25), so the entry that matters is the one
/// WE add: forwarded as received, the header was whatever the browser wrote, and an API that
/// trusts this container would have believed it. Without a peer -- a router driven in-process --
/// nothing is added.
pub fn append_forwarded_for(parts: &mut axum::http::request::Parts) {
    let Some(peer) = parts
        .extensions
        .get::<axum::extract::ConnectInfo<std::net::SocketAddr>>()
        .map(|c| c.0.ip().to_canonical())
    else {
        return;
    };
    let chain = match parts
        .headers
        .get_all("x-forwarded-for")
        .iter()
        .filter_map(|v| v.to_str().ok())
        .collect::<Vec<_>>()
        .join(", ")
    {
        prior if prior.trim().is_empty() => peer.to_string(),
        prior => format!("{prior}, {peer}"),
    };
    parts.headers.remove("x-forwarded-for");
    if let Ok(value) = HeaderValue::from_str(&chain) {
        parts.headers.insert("x-forwarded-for", value);
    }
}

/// Forwards one request upstream with an explicit bearer (`None` forwards none).
pub async fn forward(
    state: &AppState,
    req: Request,
    token: Option<&str>,
) -> Result<Response, UiError> {
    let (mut parts, body) = req.into_parts();
    let uri = upstream_uri(&state.cfg.api_url, &parts.uri)?;
    // Read off the INBOUND method and path, before `parts.uri` is replaced with the upstream one.
    // One import route keeps its own deadline; every path, that one included, has the one ceiling.
    let max_bytes = state.cfg.max_body_bytes;
    let wait = deadline_for(&parts.method, parts.uri.path(), &state.cfg);

    // A length known before a byte is read is refused right here, which is what keeps an
    // oversized upload from reaching the API at all. Two sources say so and either is enough:
    // the declared `Content-Length`, and the body's own lower size hint -- an already-buffered
    // body knows its exact size even when no header declares it. A streaming body of unknown
    // length is bounded by `Limited` instead and trips mid-flight, after the upstream connection
    // is already open; `length_limit_hit` below turns that into the same 413.
    let declared = parts
        .headers
        .get(header::CONTENT_LENGTH)
        .and_then(|v| v.to_str().ok())
        .and_then(|v| v.parse::<u64>().ok())
        .unwrap_or(0);
    if declared.max(body.size_hint().lower()) > max_bytes as u64 {
        return Err(UiError::payload_too_large());
    }

    strip_hop_by_hop(&mut parts.headers);
    // Hyper sets Host from the URI; a downstream Host would name the UI, not the API.
    parts.headers.remove(header::HOST);
    // The session cookie is ours and is spent right here, on the Authorization below. The API
    // never reads a cookie, so relaying it would only copy the sealed blob into upstream logs.
    parts.headers.remove(header::COOKIE);
    // Never merge: remove first, then insert only what we decided.
    parts.headers.remove(header::AUTHORIZATION);
    if let Some(t) = token {
        let value = HeaderValue::from_str(&format!("Bearer {t}"))
            .map_err(|_| UiError::forbidden("the stored session is unusable"))?;
        parts.headers.insert(header::AUTHORIZATION, value);
    }
    // We are the origin server's only client and we do not ask for compression: the API would
    // gzip a body we would immediately hand to a browser that asked for its own encoding.
    parts.headers.remove(header::ACCEPT_ENCODING);
    // `x-request-id` inbound is whatever the browser chose, and the API's `SetRequestIdLayer`
    // only mints one when the header is absent -- so forwarding it lets a page script pick the
    // id that appears in the API's logs, spans and error envelopes. It can then collide two
    // unrelated requests, or stamp a trail with the id of someone else's. We are the API's only
    // client, so nothing is lost by letting the API generate its own: the response carries it
    // back out unchanged, which is what actually ties a visible failure to a log line.
    parts.headers.remove("x-request-id");
    append_forwarded_for(&mut parts);

    parts.uri = uri;
    let limited = Limited::new(body, max_bytes);
    let out = Request::from_parts(parts, Body::new(limited));

    let res = match tokio::time::timeout(wait, state.client.request(out)).await {
        Err(_elapsed) => {
            tracing::warn!(
                timeout_secs = wait.as_secs(),
                "upstream did not answer within the timeout"
            );
            return Err(UiError::gateway_timeout());
        }
        Ok(r) => r.map_err(|e| {
            if length_limit_hit(&e) {
                // Our limit, not the upstream's failure. Answering 503 here would blame the API,
                // send an operator to read the NetworkPolicy, and -- through `Retry-After: 1` --
                // tell the SPA to retry in a second a request that can never succeed.
                tracing::info!(
                    limit = max_bytes,
                    "request body exceeded the limit mid-stream"
                );
                UiError::payload_too_large()
            } else {
                tracing::warn!(error = %e, "upstream request failed");
                UiError::bad_gateway()
            }
        })?,
    };

    let (mut rparts, rbody) = res.into_parts();
    strip_hop_by_hop(&mut rparts.headers);
    Ok(Response::from_parts(
        rparts,
        Body::new(rbody.map_err(axum::Error::new)),
    ))
}

/// The authenticated `/api/v1/**` handler: unseal, then forward with the bearer.
pub async fn authed(
    State(state): State<AppState>,
    jar: axum_extra::extract::cookie::PrivateCookieJar,
    req: Request,
) -> Result<Response, UiError> {
    let token = crate::session::unseal(&jar, crate::session::now_unix(), state.cfg.cookie_ttl_days)
        .map(|s| s.token);
    // No cookie means no Authorization at all, and the API answers its own 401 -- which is how
    // the SPA learns it is signed out. There is no /session endpoint.
    forward(&state, req, token.as_deref()).await
}
