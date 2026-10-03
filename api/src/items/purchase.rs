//! An item's purchase (#377): what it cost, when and where it was bought, until when it is under
//! warranty, and the receipt that says so. Typed columns, not properties (D2).
//!
//! P1 publishes the shapes only: `ItemDto.purchase` is always `null`, and a create or PATCH that
//! carries `purchase` answers 501 before anything is written. P2 adds the table and the write.

use serde::{Deserialize, Serialize};
use time::Date;
use uuid::Uuid;

use crate::ai::receipt::WarrantySource;

/// `ItemDto.purchase`.
#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct Purchase {
    /// In minor units of `currency`.
    pub price_minor: Option<i64>,
    /// ISO 4217, three capital letters; present whenever `price_minor` is.
    pub currency: Option<String>,
    /// `YYYY-MM-DD`.
    #[serde(with = "crate::validate::iso_date::option")]
    #[schema(value_type = Option<String>, format = Date)]
    pub purchased_on: Option<Date>,
    pub shop: Option<String>,
    /// `YYYY-MM-DD`; present exactly when `warranty_source` is.
    #[serde(with = "crate::validate::iso_date::option")]
    #[schema(value_type = Option<String>, format = Date)]
    pub warranty_until: Option<Date>,
    pub warranty_source: Option<WarrantySource>,
    /// The stored receipt, in this inventory.
    pub receipt_id: Option<Uuid>,
    /// `/api/v1/inventories/{inv}/receipts/{id}/document`. Present for every reader; the document
    /// itself answers editors and owners only, so a client shows it to them only.
    pub receipt_url: Option<String>,
}

/// The whole purchase: an object replaces the item's purchase, `null` in a PATCH deletes it, and
/// absent leaves it. Never merged field by field.
#[derive(Debug, Clone, Deserialize, utoipa::ToSchema)]
pub struct PurchaseWrite {
    /// 0 to 99 999 999 999, in minor units of `currency`.
    #[serde(default)]
    #[schema(required = false, minimum = 0)]
    pub price_minor: Option<i64>,
    /// `^[A-Z]{3}$`; required with a price.
    #[serde(default)]
    #[schema(required = false, pattern = "^[A-Z]{3}$")]
    pub currency: Option<String>,
    /// `YYYY-MM-DD`, from 1990-01-01 to tomorrow (UTC).
    #[serde(default, with = "crate::validate::iso_date::option")]
    #[schema(value_type = Option<String>, format = Date, required = false)]
    pub purchased_on: Option<Date>,
    /// Trimmed; empty is `null`; up to 120 characters.
    #[serde(default)]
    #[schema(required = false, max_length = 120)]
    pub shop: Option<String>,
    /// `YYYY-MM-DD`, not before `purchased_on`, year at most 2100. Both or neither with
    /// `warranty_source`.
    #[serde(default, with = "crate::validate::iso_date::option")]
    #[schema(value_type = Option<String>, format = Date, required = false)]
    pub warranty_until: Option<Date>,
    #[serde(default)]
    #[schema(required = false)]
    pub warranty_source: Option<WarrantySource>,
    /// A receipt of this inventory (`POST receipts`); another inventory's is a 404.
    #[serde(default)]
    #[schema(required = false)]
    pub receipt_id: Option<Uuid>,
}
