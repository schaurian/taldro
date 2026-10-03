//! Receipts (#377): the stored document and its text. R0 added the bounded PDF text extraction;
//! P1 publishes the routes that store, read and delete a document, answering 501 until P2.

pub mod handlers;
pub mod model;
pub mod pdf;

use axum::extract::DefaultBodyLimit;
use utoipa_axum::router::OpenApiRouter;
use utoipa_axum::routes;

use crate::AppState;

/// `image_body_limit` is `Config::body_limit()`: a stored receipt is a photo or a PDF of up to
/// 5 MiB, base64. Only `POST receipts` carries a body; GET and DELETE carry none, so the large
/// limit never applies to them.
pub fn routes(image_body_limit: usize) -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .routes(routes!(handlers::create_receipt))
        .routes(routes!(handlers::get_receipt, handlers::delete_receipt))
        .routes(routes!(handlers::receipt_document))
        .layer(DefaultBodyLimit::max(image_body_limit))
}
