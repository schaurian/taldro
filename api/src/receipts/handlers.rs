//! The stored receipt's routes (#377). Every one of them is editors and owners only: the document
//! is kept unredacted (D6), so a viewer never reads it -- not even with its URL.

use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;
use axum::http::header::{
    CACHE_CONTROL, CONTENT_DISPOSITION, CONTENT_SECURITY_POLICY, CONTENT_TYPE,
    X_CONTENT_TYPE_OPTIONS,
};
use axum::response::{IntoResponse, Response};
use time::{Date, OffsetDateTime};
use uuid::Uuid;

use crate::AppState;
use crate::ai::receipt::{ReceiptSource, TEXT_MAX_CHARS};
use crate::error::{AppError, AppJson, AppPath, AppResult, ErrorBody};
use crate::inventories::extract::{Editor, Member};
use crate::items::purchase::{PRICE_MAX, SHOP_MAX, is_currency, purchase_date_ok};
use crate::receipts::model::{Receipt, ReceiptCreate, ReceiptPath};
use crate::receipts::pdf::PDF_MAX_BYTES;
use crate::validate::Validator;

/// The largest document kept, after preparation (the `receipts.size` check).
pub const DOCUMENT_MAX_BYTES: usize = 5 * 1024 * 1024;

/// One row of `receipts` without its bytes.
struct ReceiptRow {
    id: Uuid,
    inventory_id: Uuid,
    document_kind: String,
    mime: String,
    size: i32,
    shop: Option<String>,
    purchased_on: Option<Date>,
    currency: Option<String>,
    total_minor: Option<i64>,
    created_at: OffsetDateTime,
}

impl From<ReceiptRow> for Receipt {
    fn from(r: ReceiptRow) -> Receipt {
        Receipt {
            document_url: format!(
                "/api/v1/inventories/{}/receipts/{}/document",
                r.inventory_id, r.id
            ),
            id: r.id,
            document_kind: r.document_kind,
            mime: r.mime,
            size: r.size,
            shop: r.shop,
            purchased_on: r.purchased_on,
            currency: r.currency,
            total_minor: r.total_minor,
            created_at: r.created_at,
        }
    }
}

/// The text a person pasted: 1 to 20 000 characters, no NUL (the column cannot hold one).
pub fn check_text(v: &mut Validator, field: &str, text: &str) {
    if !v.no_nul(field, text) {
        return;
    }
    if text.trim().is_empty() {
        v.fail(field, "must not be empty");
    } else if text.chars().count() > TEXT_MAX_CHARS {
        v.fail(
            field,
            &format!("must be at most {TEXT_MAX_CHARS} characters"),
        );
    }
}

/// A PDF's bytes: base64 of at most 5 MiB (413 above), starting `%PDF-` (415 otherwise).
pub async fn pdf_bytes(base64: String) -> AppResult<Vec<u8>> {
    let bytes = tokio::task::spawn_blocking(move || {
        crate::images::decode::decode_base64(&base64, PDF_MAX_BYTES)
    })
    .await
    .map_err(|e| AppError::Internal(e.into()))??;
    if !bytes.starts_with(b"%PDF-") {
        return Err(AppError::UnsupportedMediaType);
    }
    Ok(bytes)
}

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
              (status = 422, description = "validation_failed: on source.text (empty, or over 20 000 characters), shop, purchased_on, currency or total_minor", body = ErrorBody),
              (status = 503, description = "unavailable: the memory budget for image decoding is exhausted, or the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn create_receipt(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppJson(req): AppJson<ReceiptCreate>,
) -> AppResult<(StatusCode, Json<Receipt>)> {
    let mut v = Validator::new();
    let shop = match req.shop.as_deref().map(str::trim) {
        None | Some("") => None,
        Some(_) => Some(v.text("shop", req.shop.as_deref().unwrap_or_default(), 1, SHOP_MAX)),
    };
    if let Some(on) = req.purchased_on
        && !purchase_date_ok(on, OffsetDateTime::now_utc().date())
    {
        v.fail("purchased_on", "must be between 1990-01-01 and tomorrow");
    }
    if let Some(c) = req.currency.as_deref()
        && !is_currency(c)
    {
        v.fail("currency", "must be three capital letters");
    }
    if let Some(t) = req.total_minor
        && !(0..=PRICE_MAX).contains(&t)
    {
        v.fail("total_minor", &format!("must be between 0 and {PRICE_MAX}"));
    }
    if let ReceiptSource::Text { text } = &req.source {
        check_text(&mut v, "source.text", text);
    }
    v.finish()?;
    // A photo goes the item photo's way: sniffed, decoded under the memory budget, and stored
    // without its metadata, so no camera's GPS position is kept. PNG stays PNG, JPEG JPEG.
    let (kind, mime, bytes): (&str, &str, Vec<u8>) = match req.source {
        ReceiptSource::Image(w) => {
            let img =
                crate::images::prepare(w, state.config.max_image_bytes, &state.budget).await?;
            ("image", img.mime, img.bytes)
        }
        ReceiptSource::Pdf { base64 } => ("pdf", "application/pdf", pdf_bytes(base64).await?),
        ReceiptSource::Text { text } => ("text", "text/plain", text.into_bytes()),
    };
    if bytes.len() > DOCUMENT_MAX_BYTES {
        return Err(AppError::PayloadTooLarge);
    }
    let size = i32::try_from(bytes.len()).map_err(|_| AppError::PayloadTooLarge)?;
    let row = sqlx::query_as!(
        ReceiptRow,
        r#"insert into receipts (id, inventory_id, created_by, document_kind, mime, bytes, size,
                                 shop, purchased_on, currency, total_minor)
           values ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11)
           returning id, inventory_id, document_kind, mime, size, shop, purchased_on,
                     currency, total_minor, created_at"#,
        Uuid::now_v7(),
        m.inventory_id,
        m.user.id,
        kind,
        mime,
        bytes,
        size,
        shop,
        req.purchased_on,
        req.currency,
        req.total_minor
    )
    .fetch_one(&state.pool)
    .await?;
    Ok((StatusCode::CREATED, Json(row.into())))
}

/// One stored receipt.
#[utoipa::path(get, path = "/inventories/{inv}/receipts/{id}", tag = "receipts", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 200, description = "The receipt", body = Receipt),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or receipt, or the caller is not a member", body = ErrorBody)))]
pub async fn get_receipt(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppPath(p): AppPath<ReceiptPath>,
) -> AppResult<Json<Receipt>> {
    let row = sqlx::query_as!(
        ReceiptRow,
        r#"select id, inventory_id, document_kind, mime, size, shop, purchased_on, currency,
                  total_minor, created_at
           from receipts where id = $1 and inventory_id = $2"#,
        p.id,
        m.inventory_id
    )
    .fetch_optional(&state.pool)
    .await?
    .ok_or(AppError::NotFound("receipt"))?;
    Ok(Json(row.into()))
}

/// `Content-Disposition` for a stored document (receipt plan, Decided question 8): a PDF is
/// downloaded -- a browser renders none inside a sandboxed document -- as
/// `receipt-<purchase date, else the day it was kept>.pdf`; an image or text is shown inline.
pub fn disposition(mime: &str, purchased_on: Option<Date>, created_at: OffsetDateTime) -> String {
    if mime == "application/pdf" {
        let day = purchased_on.unwrap_or(created_at.date());
        format!("attachment; filename=\"receipt-{day}.pdf\"")
    } else {
        "inline".to_owned()
    }
}

/// The receipt's bytes. Served with `Content-Security-Policy: sandbox` and `nosniff`; a PDF as an
/// attachment (`receipt-<date>.pdf`), an image or text inline.
#[utoipa::path(get, path = "/inventories/{inv}/receipts/{id}/document", tag = "receipts", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 200, description = "The document: image/jpeg, image/png, application/pdf or text/plain", content_type = "*/*"),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or receipt, or the caller is not a member", body = ErrorBody)))]
pub async fn receipt_document(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppPath(p): AppPath<ReceiptPath>,
) -> AppResult<Response> {
    let row = sqlx::query!(
        "select mime, bytes, purchased_on, created_at from receipts
         where id = $1 and inventory_id = $2",
        p.id,
        m.inventory_id
    )
    .fetch_optional(&state.pool)
    .await?
    .ok_or(AppError::NotFound("receipt"))?;
    let content_type = match row.mime.as_str() {
        "text/plain" => "text/plain; charset=utf-8".to_owned(),
        other => other.to_owned(),
    };
    let disposition = disposition(&row.mime, row.purchased_on, row.created_at);
    Ok((
        [
            (CONTENT_TYPE, content_type),
            (CONTENT_DISPOSITION, disposition),
            (CACHE_CONTROL, "private, max-age=300".to_owned()),
            // A document somebody else wrote, served from the API's origin: no script in it runs,
            // and nothing about it is guessed from its bytes.
            (CONTENT_SECURITY_POLICY, "sandbox".to_owned()),
            (X_CONTENT_TYPE_OPTIONS, "nosniff".to_owned()),
        ],
        row.bytes,
    )
        .into_response())
}

/// Delete a stored receipt. Purchases that pointed at it keep their details and lose the link.
#[utoipa::path(delete, path = "/inventories/{inv}/receipts/{id}", tag = "receipts", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 204, description = "Receipt deleted"),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or receipt, or the caller is not a member", body = ErrorBody)))]
pub async fn delete_receipt(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppPath(p): AppPath<ReceiptPath>,
) -> AppResult<StatusCode> {
    // The purchases that pointed at it keep their details: the foreign key sets their
    // `receipt_id` to null and touches nothing else.
    let done = sqlx::query!(
        "delete from receipts where id = $1 and inventory_id = $2",
        p.id,
        m.inventory_id
    )
    .execute(&state.pool)
    .await?;
    if done.rows_affected() == 0 {
        return Err(AppError::NotFound("receipt"));
    }
    Ok(StatusCode::NO_CONTENT)
}
