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
//!
//! `style-src` carries `'unsafe-inline'`, and that is a measurement rather than a preference.
//! The SPA is built on Mantine, which applies the theme at runtime in TWO ways, and this policy
//! previously forbade both — which is what shipped an unstyled staging deployment:
//!
//!   1. a `<style>` element holding the theme's CSS custom properties (`--mantine-*` and this
//!      app's `--taldro-*`), rendered inside the React tree, and
//!   2. an inline `style` attribute on very nearly every component — the grid's column count,
//!      the shell's header and navbar offsets, and every spacing, width and colour prop.
//!
//! Neither of the two tighter options can cover (2), which is why neither was taken:
//!
//!   - A per-request **nonce** applies to `<style>` ELEMENTS only. `style-src-attr` has no nonce
//!     form at all; an attribute is allowed by `'unsafe-inline'`, or by `'unsafe-hashes'` plus a
//!     hash of every distinct attribute value — and those values are computed per render, so
//!     they cannot be enumerated at build time. A nonce would fix (1) and leave the layout
//!     broken. It would also mean templating the rust-embed `index.html` on every request.
//!   - Emitting the theme's variables **statically at build time** fixes (1) for the same
//!     reason and leaves (2) exactly as broken.
//!
//! `script-src` deliberately stays `'self'` and must not gain `'unsafe-inline'`. Nothing in this
//! app emits an inline script — there is no `ColorSchemeScript` in the shell, and
//! `tests/assets.rs` asserts the shell carries no `<script>` with a body. Mantine sets
//! `data-mantine-color-scheme` with `setAttribute` from the bundle, which no CSP directive
//! touches. Relaxing style-src while script-src, `object-src 'none'` and `base-uri 'none'` hold
//! is a far smaller concession than it looks: it permits styling, not execution.
//!
//! `tests/csp.rs` holds the consistency contract between this string and the bundle it is
//! served with, so a future library that stops injecting styles — or starts — fails there.

use axum::extract::Request;
use axum::http::{HeaderName, HeaderValue};
use axum::middleware::Next;
use axum::response::Response;

pub const CSP: &str = "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; \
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
