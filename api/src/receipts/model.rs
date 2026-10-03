//! The stored receipt's DTOs (#377, `docs/superpowers/specs/2026-10-02-receipt-intake-design.md`,
//! *Data*).

use serde::{Deserialize, Serialize};
use time::{Date, OffsetDateTime};
use uuid::Uuid;

use crate::ai::receipt::ReceiptSource;

/// A document to keep: the receipt a purchase points at. The header fields are what the review
/// showed; all optional.
#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct ReceiptCreate {
    pub source: ReceiptSource,
    /// Up to 120 characters.
    #[serde(default)]
    #[schema(required = false)]
    pub shop: Option<String>,
    /// `YYYY-MM-DD`.
    #[serde(default, with = "crate::validate::iso_date::option")]
    #[schema(value_type = Option<String>, format = Date, required = false)]
    pub purchased_on: Option<Date>,
    /// ISO 4217, three capital letters.
    #[serde(default)]
    #[schema(required = false)]
    pub currency: Option<String>,
    /// In minor units of `currency`, at least 0.
    #[serde(default)]
    #[schema(required = false, minimum = 0)]
    pub total_minor: Option<i64>,
}

/// A stored receipt. Editors and owners only; the bytes are at `document_url`.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct Receipt {
    pub id: Uuid,
    /// `image`, `pdf` or `text`.
    pub document_kind: String,
    /// `image/jpeg`, `image/png`, `application/pdf` or `text/plain`.
    pub mime: String,
    /// Bytes.
    pub size: i32,
    pub shop: Option<String>,
    /// `YYYY-MM-DD`.
    #[serde(with = "crate::validate::iso_date::option")]
    #[schema(value_type = Option<String>, format = Date)]
    pub purchased_on: Option<Date>,
    pub currency: Option<String>,
    pub total_minor: Option<i64>,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    /// `/api/v1/inventories/{inv}/receipts/{id}/document`.
    pub document_url: String,
}

#[derive(Deserialize)]
pub struct ReceiptPath {
    pub inv: Uuid,
    pub id: Uuid,
}
