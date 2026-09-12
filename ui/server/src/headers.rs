//! Security headers on every response, asset or proxied.
//!
//! `img-src` omits `blob:` deliberately. The design's central image simplification is that no
//! object URL is ever created; omitting `blob:` makes the CSP *enforce* that rather than merely
//! document it, so a reintroduced `URL.createObjectURL` in an `<img>` fails visibly in
//! development instead of shipping a leak. `data:` stays: the upload preview is the data URL the
//! request body was built from.
//!
//! HSTS is deliberately absent. Traefik terminates TLS and owns `Strict-Transport-Security` for
//! the whole cluster; a second, differently configured header from an origin server is how a
//! wrong `max-age` reaches a browser that then cannot be told otherwise.

use axum::extract::Request;
use axum::http::{HeaderName, HeaderValue};
use axum::middleware::Next;
use axum::response::Response;

pub const CSP: &str = "default-src 'self'; script-src 'self'; style-src 'self'; \
img-src 'self' data:; connect-src 'self'; worker-src 'self' blob:; font-src 'self'; \
media-src 'none'; frame-ancestors 'none'; base-uri 'none'; object-src 'none'; form-action 'self'";

const HEADERS: [(HeaderName, &str); 5] = [
    (HeaderName::from_static("content-security-policy"), CSP),
    (HeaderName::from_static("x-content-type-options"), "nosniff"),
    (HeaderName::from_static("referrer-policy"), "no-referrer"),
    (
        HeaderName::from_static("permissions-policy"),
        "camera=(self), geolocation=(), microphone=(), payment=()",
    ),
    (
        HeaderName::from_static("cross-origin-opener-policy"),
        "same-origin",
    ),
];

pub async fn security_headers(req: Request, next: Next) -> Response {
    let mut res = next.run(req).await;
    let h = res.headers_mut();
    for (name, value) in HEADERS {
        // insert, not append: one of each, and an upstream copy never wins.
        if let Ok(v) = HeaderValue::from_str(value) {
            h.insert(name, v);
        }
    }
    res
}
