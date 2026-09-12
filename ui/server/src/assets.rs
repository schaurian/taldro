//! The static half: the Vite bundle, embedded at compile time by `rust-embed`, plus the routing
//! rules the SPA needs and the two that keep a mistake legible:
//!
//! - `/assets/*` is content-hashed by Vite, so it is immutable for a year.
//! - `index.html` is `no-cache`: it names the current asset hashes and must never be stale.
//! - A path with **no** file extension and no matching asset is a client-side route and falls
//!   back to the shell, so a deep link works.
//! - A path **with** an extension and no matching asset is a 404. Answering HTML there makes a
//!   mistyped script tag surface as a JavaScript syntax error instead of a missing file.

use std::borrow::Cow;

use axum::http::{HeaderValue, StatusCode, Uri, header};
use axum::response::{IntoResponse, Response};
use rust_embed::Embed;

use crate::error::UiError;

#[derive(Embed)]
#[folder = "../web/dist"]
pub struct Assets;

#[derive(Debug, PartialEq, Eq)]
pub enum Resolution {
    Asset(String),
    Shell,
    NotFound,
}

/// The whole routing rule, pure, so the tests need no bundle on disk.
pub fn resolve(path: &str, exists: impl Fn(&str) -> bool) -> Resolution {
    let p = path.trim_start_matches('/');
    let p = if p.is_empty() { "index.html" } else { p };
    if exists(p) {
        return Resolution::Asset(p.to_string());
    }
    let last = p.rsplit('/').next().unwrap_or("");
    // A path with an extension and no asset is a mistyped file. Answering the shell there makes
    // a mistyped <script src> surface as a JavaScript syntax error instead of a missing file.
    if last.contains('.') {
        Resolution::NotFound
    } else {
        Resolution::Shell
    }
}

pub fn cache_control(path: &str) -> &'static str {
    // Vite content-hashes everything under /assets, so those names never change meaning.
    // index.html names the current hashes and must never be stale.
    if path.starts_with("assets/") {
        "public, max-age=31536000, immutable"
    } else {
        "no-cache"
    }
}

fn respond(path: &str, bytes: Cow<'static, [u8]>, etag: String, inm: Option<&str>) -> Response {
    if inm.is_some_and(|v| v == etag) {
        let mut res = StatusCode::NOT_MODIFIED.into_response();
        res.headers_mut().insert(
            header::ETAG,
            HeaderValue::from_str(&etag).expect("ascii etag"),
        );
        return res;
    }
    let mime = mime_guess::from_path(path).first_or_octet_stream();
    let mut res = bytes.into_owned().into_response();
    let h = res.headers_mut();
    h.insert(
        header::CONTENT_TYPE,
        HeaderValue::from_str(mime.as_ref())
            .unwrap_or(HeaderValue::from_static("application/octet-stream")),
    );
    h.insert(
        header::CACHE_CONTROL,
        HeaderValue::from_static(cache_control(path)),
    );
    if let Ok(v) = HeaderValue::from_str(&etag) {
        h.insert(header::ETAG, v);
    }
    res
}

fn serve_path(path: &str, inm: Option<&str>) -> Option<Response> {
    let f = Assets::get(path)?;
    // A strong ETag, free: rust-embed already hashes every file at compile time.
    let etag = format!("\"{}\"", hex(&f.metadata.sha256_hash()[..16]));
    Some(respond(path, f.data, etag, inm))
}

fn hex(bytes: &[u8]) -> String {
    use std::fmt::Write as _;
    bytes.iter().fold(String::new(), |mut s, b| {
        let _ = write!(s, "{b:02x}");
        s
    })
}

pub async fn serve(uri: Uri, headers: axum::http::HeaderMap) -> Response {
    let inm = headers
        .get(header::IF_NONE_MATCH)
        .and_then(|v| v.to_str().ok());
    match resolve(uri.path(), |p| Assets::get(p).is_some()) {
        Resolution::Asset(p) => {
            serve_path(&p, inm).unwrap_or_else(|| UiError::not_found().into_response())
        }
        Resolution::Shell => {
            serve_path("index.html", inm).unwrap_or_else(|| bundle_missing().into_response())
        }
        Resolution::NotFound => UiError::not_found().into_response(),
    }
}

/// Only reachable when the crate was compiled without a bundle. Says what to do about it.
fn bundle_missing() -> UiError {
    UiError::new(
        StatusCode::INTERNAL_SERVER_ERROR,
        "internal",
        "no bundle is embedded: run `npm ci && npm run build` in ui/web and rebuild",
    )
}

pub async fn healthz() -> Response {
    (
        StatusCode::OK,
        format!("ok taldro-ui {}\n", crate::version()),
    )
        .into_response()
}
