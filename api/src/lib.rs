pub mod auth;
pub mod config;
pub mod db;
pub mod error;
pub mod images;
pub mod inventories;
pub mod items;
pub mod openapi;
pub mod tasks;
pub mod validate;

/// Re-exported so the integration tests, a separate crate, can build image fixtures against the
/// exact version the API decodes with.
pub use image;

use axum::extract::{Request, State};
use axum::routing::get;
use axum::{Json, Router};
use serde_json::{Value, json};
use std::sync::Arc;
use std::time::Duration;
use tower::ServiceBuilder;
use tower_http::request_id::{MakeRequestUuid, PropagateRequestIdLayer, SetRequestIdLayer};
use tower_http::trace::TraceLayer;
use utoipa::OpenApi;
use utoipa_axum::router::OpenApiRouter;

use crate::error::AppError;

#[derive(Clone)]
pub struct AppState {
    pub pool: sqlx::PgPool,
    pub config: Arc<config::Config>,
}

/// Builds the application router and the OpenAPI document that describes it.
pub fn build(state: AppState) -> (Router, utoipa::openapi::OpenApi) {
    let (api, openapi) = OpenApiRouter::with_openapi(openapi::ApiDoc::openapi())
        .nest("/api/v1", api_routes())
        .split_for_parts();

    let app = api
        .route("/healthz", get(healthz))
        .route("/readyz", get(readyz))
        .fallback(fallback)
        // Answers a wrong method like an unknown path: spec section 11 has no 405 row. Keep this
        // after every `route` call — it only reaches the routes registered before it.
        .method_not_allowed_fallback(fallback)
        .layer(
            ServiceBuilder::new()
                .layer(SetRequestIdLayer::x_request_id(MakeRequestUuid))
                .layer(PropagateRequestIdLayer::x_request_id())
                .layer(TraceLayer::new_for_http().make_span_with(|req: &Request| {
                    let request_id = req
                        .headers()
                        .get("x-request-id")
                        .and_then(|v| v.to_str().ok())
                        .unwrap_or_default();
                    tracing::info_span!(
                        "request",
                        method = %req.method(),
                        path = %req.uri().path(),
                        request_id = %request_id,
                        user_id = tracing::field::Empty,
                    )
                }))
                .layer(axum::middleware::from_fn(error::error_finalizer)),
        )
        .with_state(state);

    (app, openapi)
}

pub fn router(state: AppState) -> Router {
    build(state).0
}

fn api_routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .merge(auth::routes())
        .merge(inventories::routes())
        .merge(items::routes())
        .merge(images::routes())
        .merge(items::user_routes())
}

async fn healthz() -> Json<Value> {
    Json(json!({ "status": "ok" }))
}

/// Liveness says the process is up; readiness says the database answers. A probe that hangs is
/// as bad as one that fails, so the query is bounded and a timeout is reported as unavailable.
async fn readyz(State(state): State<AppState>) -> Result<Json<Value>, AppError> {
    let probe = sqlx::query("select 1").execute(&state.pool);
    match tokio::time::timeout(Duration::from_secs(2), probe).await {
        Ok(Ok(_)) => Ok(Json(json!({ "status": "ready" }))),
        Ok(Err(e)) => {
            tracing::warn!(error = %e, "readiness probe failed");
            Err(AppError::Unavailable)
        }
        Err(_) => {
            tracing::warn!("readiness probe timed out");
            Err(AppError::Unavailable)
        }
    }
}

async fn fallback() -> AppError {
    AppError::NotFound("route")
}

/// The version the binary reports: `TALDRO_VERSION` set at build time by CI, else the crate version.
pub fn version() -> &'static str {
    option_env!("TALDRO_VERSION").unwrap_or(env!("CARGO_PKG_VERSION"))
}

#[cfg(test)]
mod version_tests {
    #[test]
    fn version_is_never_empty() {
        assert!(!super::version().is_empty());
    }
}
