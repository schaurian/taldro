pub mod assets;
pub mod auth;
pub mod config;
pub mod csrf;
pub mod error;
pub mod headers;
pub mod health_probe;
pub mod proxy;
pub mod session;

use std::sync::Arc;

use axum::extract::FromRef;
use axum::routing::{any, get, post};
use axum::{Router, middleware};
use axum_extra::extract::cookie::Key;
use tower_http::compression::CompressionLayer;
use tower_http::trace::TraceLayer;

use crate::config::Config;
use crate::proxy::HttpClient;

/// The version baked in at build time, the way `api/` does it: the Dockerfile sets
/// `TALDRO_VERSION` to the exact image tag, so `--version` names the image it came from.
pub fn version() -> &'static str {
    option_env!("TALDRO_VERSION").unwrap_or("0.0.0")
}

#[derive(Clone)]
pub struct AppState {
    pub cfg: Arc<Config>,
    pub client: HttpClient,
    pub key: Key,
}

/// What `PrivateCookieJar` extracts its key from.
impl FromRef<AppState> for Key {
    fn from_ref(state: &AppState) -> Self {
        state.key.clone()
    }
}

pub fn router(state: AppState) -> Router {
    // The auth routes (and the demo's session start) are static and therefore match ahead of the wildcard (matchit
    // prefers a literal segment). A GET to one of them is a 405 rather than falling through,
    // which is what the API answers for it too.
    //
    // `/api/v1` and `/api/v1/` each need their own route: matchit's `{*rest}` requires at least
    // one character, so neither matches the wildcard and without these two a mutating request to
    // either would render the SPA shell and skip the Origin check entirely.
    let api = Router::new()
        .route("/api/v1/auth/login", post(auth::auth_exchange))
        .route("/api/v1/auth/register", post(auth::auth_exchange))
        // A demo instance's only way in (spec D13): the guest's session token is sealed into the
        // cookie exactly as login's is, so it never reaches JavaScript. Off demo the API answers
        // 404 here and `auth_exchange` passes that through untouched.
        .route("/api/v1/demo/session", post(auth::auth_exchange))
        .route("/api/v1/auth/logout", post(auth::logout))
        .route("/api/v1", any(proxy::authed))
        .route("/api/v1/", any(proxy::authed))
        .route("/api/v1/{*rest}", any(proxy::authed))
        // route_layer, not layer: it runs only for requests that matched one of these routes,
        // so the SPA shell is never subject to it.
        .route_layer(middleware::from_fn_with_state(
            state.clone(),
            csrf::require_origin,
        ));

    Router::new()
        .route("/healthz", get(assets::healthz))
        // A literal route, ahead of the SPA fallback and outside the `api` router, so it carries no
        // Origin check and no session: Apple's fetcher sends neither.
        .route(
            "/.well-known/apple-app-site-association",
            get(assets::apple_app_site_association),
        )
        // Android's twin of the document above, literal for the same reasons (assets::asset_links).
        .route("/.well-known/assetlinks.json", get(assets::asset_links))
        // The UI is a signed-in app with nothing worth indexing; taldro.com is what search engines
        // should see. Literal for the same reason as the document above: without it the SPA
        // fallback answers `/robots.txt` with the HTML shell, which a crawler reads as "allow all".
        .route("/robots.txt", get(assets::robots_txt))
        .merge(api)
        .fallback(assets::serve)
        .layer(middleware::from_fn(headers::security_headers))
        // tower-http's DefaultPredicate already excludes image/* (and gRPC, and SSE, and bodies
        // under 32 bytes), which is exactly the "never compress image bytes" rule of the spec.
        .layer(CompressionLayer::new())
        .layer(TraceLayer::new_for_http())
        .with_state(state)
}
