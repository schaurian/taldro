pub mod config;
pub mod error;
pub mod openapi;
pub mod validate;

use axum::extract::Request;
use axum::routing::get;
use axum::{Json, Router};
use serde_json::{Value, json};
use std::sync::Arc;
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
}

async fn healthz() -> Json<Value> {
    Json(json!({ "status": "ok" }))
}

async fn fallback() -> AppError {
    AppError::NotFound("route")
}
