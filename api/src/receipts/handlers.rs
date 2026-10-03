//! The stored receipt's routes (#377). Every one of them is editors and owners only: the document
//! is kept unredacted (D6), so a viewer never reads it -- not even with its URL.

use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;
use axum::response::Response;

use crate::AppState;
use crate::error::{AppError, AppJson, AppPath, AppResult, ErrorBody};
use crate::inventories::extract::{Editor, Member};
use crate::receipts::model::{Receipt, ReceiptCreate, ReceiptPath};

// P1 of docs/superpowers/plans/2026-10-02-receipt-intake.md: the contract only. Each 501 comes
// after the extractors, so the role, the path and the body are checked as they will be for real.

/// Keep a receipt in this inventory, for a purchase to point at.
#[utoipa::path(post, path = "/inventories/{inv}/receipts", tag = "receipts", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), request_body = ReceiptCreate,
    responses((status = 201, description = "The stored receipt", body = Receipt),
              (status = 400, description = "bad_request: the inventory id is not a UUID, the body is not valid JSON, or a base64 is not base64", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required; with details.reason plan_items_exceeded the inventory is over the covering plan's item limit and is read-only until the count is back under (details.limit, details.used)", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody),
              (status = 413, description = "payload_too_large: the body exceeds the byte limit, or the document is over 5 MiB", body = ErrorBody),
              (status = 415, description = "unsupported_media_type: the image is not a PNG or JPEG, or the PDF is not a PDF", body = ErrorBody),
              (status = 422, description = "validation_failed: on source, shop, purchased_on, currency or total_minor", body = ErrorBody),
              (status = 501, description = "not_implemented: published ahead of its implementation", body = ErrorBody)))]
pub async fn create_receipt(
    State(_state): State<AppState>,
    _m: Member<Editor>,
    AppJson(_req): AppJson<ReceiptCreate>,
) -> AppResult<(StatusCode, Json<Receipt>)> {
    Err(AppError::NotImplemented)
}

/// One stored receipt.
#[utoipa::path(get, path = "/inventories/{inv}/receipts/{id}", tag = "receipts", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 200, description = "The receipt", body = Receipt),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or receipt, or the caller is not a member", body = ErrorBody),
              (status = 501, description = "not_implemented: published ahead of its implementation", body = ErrorBody)))]
pub async fn get_receipt(
    State(_state): State<AppState>,
    _m: Member<Editor>,
    AppPath(_p): AppPath<ReceiptPath>,
) -> AppResult<Json<Receipt>> {
    Err(AppError::NotImplemented)
}

/// The receipt's bytes. Served with `Content-Security-Policy: sandbox` and `nosniff`; a PDF as an
/// attachment (`receipt-<date>.pdf`), an image or text inline.
#[utoipa::path(get, path = "/inventories/{inv}/receipts/{id}/document", tag = "receipts", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 200, description = "The document: image/jpeg, image/png, application/pdf or text/plain", content_type = "*/*"),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or receipt, or the caller is not a member", body = ErrorBody),
              (status = 501, description = "not_implemented: published ahead of its implementation", body = ErrorBody)))]
pub async fn receipt_document(
    State(_state): State<AppState>,
    _m: Member<Editor>,
    AppPath(_p): AppPath<ReceiptPath>,
) -> AppResult<Response> {
    Err(AppError::NotImplemented)
}

/// Delete a stored receipt. Purchases that pointed at it keep their details and lose the link.
#[utoipa::path(delete, path = "/inventories/{inv}/receipts/{id}", tag = "receipts", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 204, description = "Receipt deleted"),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or receipt, or the caller is not a member", body = ErrorBody),
              (status = 501, description = "not_implemented: published ahead of its implementation", body = ErrorBody)))]
pub async fn delete_receipt(
    State(_state): State<AppState>,
    _m: Member<Editor>,
    AppPath(_p): AppPath<ReceiptPath>,
) -> AppResult<StatusCode> {
    Err(AppError::NotImplemented)
}
