//! The walking skeleton's static half: one page and one script, held as constants. Task 2
//! replaces both with `rust_embed::Embed` over `../web/dist` and keeps these rules verbatim.
//!
//! No inline script, deliberately. The CSP task 2 adds is `script-src 'self'`, and a page that
//! works now and breaks then is a page whose breakage nobody attributes to the CSP.

use axum::http::{HeaderValue, StatusCode, Uri, header};
use axum::response::{IntoResponse, Response};

use crate::error::UiError;

pub const INDEX_HTML: &str = r#"<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>taldro</title>
<link rel="icon" href="data:,">
<link rel="stylesheet" href="/boot.css">
</head>
<body>
<main>
<h1>taldro</h1>
<p>This is the walking skeleton. The SPA arrives in task 2.</p>
<h2>GET /healthz</h2>
<pre id="health">&hellip;</pre>
<h2>GET /api/v1/me, through the proxy</h2>
<pre id="me">&hellip;</pre>
</main>
<script src="/boot.js"></script>
</body>
</html>
"#;

pub const BOOT_CSS: &str = r#":root { color-scheme: light dark }
body { font: 16px/1.5 system-ui, sans-serif; margin: 0; padding: 1.5rem }
main { max-width: 46rem; margin: 0 auto }
pre { padding: .75rem; border-radius: .375rem; overflow-x: auto;
      background: color-mix(in srgb, currentColor 8%, transparent) }
"#;

pub const BOOT_JS: &str = r#"const show = (id, text) => { document.getElementById(id).textContent = text };
fetch('/healthz')
  .then((r) => r.text())
  .then((t) => show('health', t))
  .catch((e) => show('health', 'network: ' + String(e)));
fetch('/api/v1/me', { headers: { accept: 'application/json' } })
  .then(async (r) => show('me', r.status + ' ' + (await r.text())))
  .catch((e) => show('me', 'network: ' + String(e)));
"#;

fn body(content: &'static str, content_type: &'static str, cache: &'static str) -> Response {
    let mut res = content.into_response();
    res.headers_mut()
        .insert(header::CONTENT_TYPE, HeaderValue::from_static(content_type));
    res.headers_mut()
        .insert(header::CACHE_CONTROL, HeaderValue::from_static(cache));
    res
}

pub fn index() -> Response {
    body(INDEX_HTML, "text/html; charset=utf-8", "no-cache")
}

/// The routing rules the SPA needs, and the two that keep a mistake legible:
///
/// - `/assets/*` is content-hashed by Vite, so it is immutable for a year (task 2).
/// - `index.html` is `no-cache`: it names the current asset hashes and must never be stale.
/// - A path with **no** file extension and no matching asset is a client-side route and falls
///   back to the shell, so a deep link works.
/// - A path **with** an extension and no matching asset is a 404. Answering HTML there makes a
///   mistyped script tag surface as a JavaScript syntax error instead of a missing file.
pub async fn serve(uri: Uri) -> Response {
    let path = uri.path();
    match path {
        "/" | "/index.html" => index(),
        "/boot.js" => body(BOOT_JS, "text/javascript; charset=utf-8", "no-cache"),
        "/boot.css" => body(BOOT_CSS, "text/css; charset=utf-8", "no-cache"),
        _ => {
            let last = path.rsplit('/').next().unwrap_or("");
            if last.contains('.') {
                UiError::not_found().into_response()
            } else {
                index()
            }
        }
    }
}

pub async fn healthz() -> Response {
    (
        StatusCode::OK,
        format!("ok taldro-ui {}\n", crate::version()),
    )
        .into_response()
}
