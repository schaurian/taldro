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

use axum::extract::State;
use axum::http::{HeaderValue, StatusCode, Uri, header};
use axum::response::{IntoResponse, Response};
use rust_embed::Embed;

use crate::AppState;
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

/// Apple's universal-link association document (iOS design, "Host app"). The OS fetches it over HTTPS
/// with no redirect and no credentials before it will open `https://production.taldro.com/t/<tag>` in the app;
/// `/t/*` and `/invite/*` are the only path patterns taldro claims, so every other route stays in Safari.
///
/// It must be `application/json`. Apple does not require the `.json` extension, but it ignores the
/// document — with no diagnostic anywhere — if it arrives as anything else, which is exactly what the
/// SPA fallback would serve it as.
pub async fn apple_app_site_association(State(state): State<AppState>) -> Response {
    let Some(app_id) = state.cfg.apple_app_id.as_deref() else {
        return UiError::not_found().into_response();
    };
    let body = serde_json::json!({
        "applinks": {
            "details": [{
                "appIDs": [app_id],
                "components": [
                    { "/": "/t/*", "comment": "a taldro tag" },
                    { "/": "/invite/*", "comment": "an invite to an inventory" },
                ],
            }],
        },
    });
    (
        [(header::CONTENT_TYPE, "application/json")],
        body.to_string(),
    )
        .into_response()
}

/// The production UI origin, whose association claims only the release-signed app.
pub const PROD_ORIGIN: &str = "https://production.taldro.com";
/// The staging UI origin. It also claims the debug build, which is what staging is driven with.
pub const STAGING_ORIGIN: &str = "https://staging.taldro.com";
/// The origins prod and staging had until 2026-12-07 (`ui.taldro.com`, `staging.ui.taldro.com`).
/// Those hosts now answer 301 to the ones above for every path except the two association files,
/// which the cluster still routes to this server: printed labels carry the old host for good, and the
/// OS fetches these files without following a redirect. So an instance configured with either origin,
/// old or new, makes the same claim -- the k8s rollout can flip `publicOrigin` independently of this
/// release.
pub const LEGACY_PROD_ORIGIN: &str = "https://ui.taldro.com";
/// See [`LEGACY_PROD_ORIGIN`].
pub const LEGACY_STAGING_ORIGIN: &str = "https://staging.ui.taldro.com";

fn is_prod(origin: &str) -> bool {
    origin == PROD_ORIGIN || origin == LEGACY_PROD_ORIGIN
}

fn is_staging(origin: &str) -> bool {
    origin == STAGING_ORIGIN || origin == LEGACY_STAGING_ORIGIN
}

/// The debug build's application id (`applicationIdSuffix = ".debug"` in `androidApp/build.gradle.kts`).
pub const DEBUG_PACKAGE: &str = "com.taldro.app.debug";
/// SHA-256 of the certificate the w0 build host signs debug APKs with (`~/.android/debug.keystore`,
/// alias `androiddebugkey`). Public: it is in every APK that key signed.
pub const DEBUG_CERT_SHA256: &str = "47:D1:EA:3D:C3:4F:54:57:6C:C3:76:C5:6B:17:C0:C3:CE:9C:1E:ED:64:11:C5:DB:D1:A6:3A:88:CF:9C:A9:51";

/// The release build's application id.
pub const RELEASE_PACKAGE: &str = "com.taldro.app";
/// SHA-256 fingerprints of the release certificate: the key generated 2026-12-07 (alias
/// `taldro-release`, Bitwarden "taldro Android release keystore (2026-12-07)", the `ANDROID_KEYSTORE_*`
/// Actions secrets `apk.yml` signs with). The old repository's key did not come over, so APKs it
/// signed no longer verify. When Play App Signing re-signs the app, add Play's certificate here too.
pub const RELEASE_CERT_SHA256: &[&str] = &[
    "C2:C0:66:EA:71:8E:25:85:86:2D:E5:14:22:91:0E:17:C5:C9:59:45:64:9D:A5:FC:F0:3E:E9:A4:62:5D:F1:A9",
];

/// Which `(package, fingerprints)` this origin's Digital Asset Links statement names: the release
/// app on prod and staging, the debug app on staging only, nothing anywhere else. Keyed on the
/// configured public origin rather than on a variable so that no deployment can claim the
/// official app by accident: a self-hosted instance answers 404 exactly like it does for the AASA.
fn asset_link_targets(origin: &str) -> Vec<(&'static str, Vec<&'static str>)> {
    let mut targets = Vec::new();
    if (is_prod(origin) || is_staging(origin)) && !RELEASE_CERT_SHA256.is_empty() {
        targets.push((RELEASE_PACKAGE, RELEASE_CERT_SHA256.to_vec()));
    }
    if is_staging(origin) {
        targets.push((DEBUG_PACKAGE, vec![DEBUG_CERT_SHA256]));
    }
    targets
}

/// Android's Digital Asset Links statement list: what an `android:autoVerify` filter on
/// `https://<origin>/t/…` and `/invite/…` is verified against before the OS opens those links in the
/// app instead of the browser. Same rules as the AASA above: `application/json`, no session, no
/// Origin check, no redirect, and a 404 rather than an empty list where this origin claims no app
/// (an empty list would be cached as "this domain has no app").
pub async fn asset_links(State(state): State<AppState>) -> Response {
    let targets = asset_link_targets(&state.cfg.public_origin);
    if targets.is_empty() {
        return UiError::not_found().into_response();
    }
    let body: Vec<serde_json::Value> = targets
        .into_iter()
        .map(|(package, fingerprints)| {
            serde_json::json!({
                "relation": ["delegate_permission/common.handle_all_urls"],
                "target": {
                    "namespace": "android_app",
                    "package_name": package,
                    "sha256_cert_fingerprints": fingerprints,
                },
            })
        })
        .collect();
    (
        [(header::CONTENT_TYPE, "application/json")],
        serde_json::Value::Array(body).to_string(),
    )
        .into_response()
}

/// `Disallow: /` for every crawler: the UI host serves a signed-in app, not pages to index.
pub async fn robots_txt() -> Response {
    (
        [(header::CONTENT_TYPE, "text/plain; charset=utf-8")],
        "User-agent: *\nDisallow: /\n",
    )
        .into_response()
}

pub async fn healthz() -> Response {
    (
        StatusCode::OK,
        format!("ok taldro-ui {}\n", crate::version()),
    )
        .into_response()
}
