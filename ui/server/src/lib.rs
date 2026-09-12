pub mod assets;
pub mod config;
pub mod error;
pub mod proxy;

use std::sync::Arc;

use axum::Router;
use axum::routing::{any, get};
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
}

pub fn router(state: AppState) -> Router {
    Router::new()
        .route("/healthz", get(assets::healthz))
        // `{*rest}` is axum 0.8's wildcard syntax (0.7 used `*rest`). `/api/v1` itself matches
        // no wildcard, so it gets its own route rather than silently rendering the SPA shell.
        .route("/api/v1", any(proxy::proxy))
        .route("/api/v1/{*rest}", any(proxy::proxy))
        .fallback(assets::serve)
        // tower-http's DefaultPredicate already excludes image/* (and gRPC, and SSE, and bodies
        // under 32 bytes), which is exactly the "never compress image bytes" rule of the spec.
        .layer(CompressionLayer::new())
        .layer(TraceLayer::new_for_http())
        .with_state(state)
}
