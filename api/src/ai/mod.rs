//! Autofill from photo: the provider switch, the prompt, the draft, and the ledger every provider
//! call is written into.

use axum::extract::DefaultBodyLimit;
use utoipa_axum::router::OpenApiRouter;
use utoipa_axum::routes;

use crate::AppState;

pub mod anthropic;
pub mod draft;
pub mod fake;
pub mod handlers;
pub mod ledger;
pub mod limit;
pub mod openai;
pub mod prompt;
pub mod provider;

/// `image_body_limit` is `Config::body_limit()`, the same limit item create and update carry: a
/// draft is sent the same compressed JPEG an item is, so it needs the same room and nothing else
/// on this router does.
pub fn routes(image_body_limit: usize) -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .routes(routes!(handlers::draft))
        .layer(DefaultBodyLimit::max(image_body_limit))
}

/// The routes that are not scoped to one inventory, which keep the small default body limit.
pub fn user_routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new().routes(routes!(handlers::my_ai))
}
