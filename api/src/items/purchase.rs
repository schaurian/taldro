//! An item's purchase (#377): what it cost, when and where it was bought, until when it is under
//! warranty, and the receipt that says so. Typed columns, not properties (D2).
//!
//! One row of `item_purchases` per item at most (migration 0021). A write replaces the whole
//! purchase, never merges it (receipt plan, Decided question 9): an object upserts the row,
//! `null` in a PATCH deletes it, absent leaves it.

use serde::{Deserialize, Serialize};
use sqlx::PgConnection;
use time::{Date, Duration, Month};
use uuid::Uuid;

use crate::ai::receipt::WarrantySource;
use crate::error::{AppError, AppResult};
use crate::items::model::Patch;
use crate::validate::Validator;

/// The largest price a purchase stores, in minor units: 999 999 999.99 in a two-digit currency.
pub const PRICE_MAX: i64 = 99_999_999_999;
/// A shop's name, in characters (the `item_purchases.shop` check).
pub const SHOP_MAX: usize = 120;
/// The latest year a warranty may end in.
pub const WARRANTY_YEAR_MAX: i32 = 2100;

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

impl PurchaseWrite {
    /// True when the write says nothing at all: `{}`, or every field null (a shop of only spaces
    /// counts, once [`validate`] has made it `None`). Stored, it would be a purchase row with
    /// nothing in it -- `ItemDto.purchase` an object of nulls, and `has_purchase` true for an item
    /// nobody bought anything for -- so [`write`] treats it as `null`.
    pub fn is_empty(&self) -> bool {
        self.price_minor.is_none()
            && self.currency.is_none()
            && self.purchased_on.is_none()
            && self.shop.is_none()
            && self.warranty_until.is_none()
            && self.warranty_source.is_none()
            && self.receipt_id.is_none()
    }
}

/// `^[A-Z]{3}$`, the column's check, said in Rust.
pub fn is_currency(c: &str) -> bool {
    c.len() == 3 && c.bytes().all(|b| b.is_ascii_uppercase())
}

/// A purchase date a write takes: 1990-01-01 to one day after `today` (UTC), for a person a
/// timezone ahead.
pub fn purchase_date_ok(on: Date, today: Date) -> bool {
    let earliest = Date::from_calendar_date(1990, Month::January, 1).expect("a valid date");
    let latest = today.checked_add(Duration::days(1)).unwrap_or(today);
    (earliest..=latest).contains(&on)
}

/// Decided question 9's rules, every failure on `<prefix>.<field>`. Returns the purchase as it is
/// stored: the shop trimmed, an empty one `None`. `today` is the UTC date; a purchase may be dated
/// up to one day after it, for a person a timezone ahead.
pub fn validate(v: &mut Validator, prefix: &str, w: &PurchaseWrite, today: Date) -> PurchaseWrite {
    let field = |f: &str| format!("{prefix}.{f}");
    if let Some(p) = w.price_minor
        && !(0..=PRICE_MAX).contains(&p)
    {
        v.fail(
            &field("price_minor"),
            &format!("must be between 0 and {PRICE_MAX}"),
        );
    }
    match w.currency.as_deref() {
        Some(c) if !is_currency(c) => v.fail(&field("currency"), "must be three capital letters"),
        None if w.price_minor.is_some() => v.fail(&field("currency"), "is required with a price"),
        _ => {}
    }
    if let Some(on) = w.purchased_on
        && !purchase_date_ok(on, today)
    {
        v.fail(
            &field("purchased_on"),
            "must be between 1990-01-01 and tomorrow",
        );
    }
    let shop = match w.shop.as_deref().map(str::trim) {
        None | Some("") => None,
        Some(_) => Some(v.text(
            &field("shop"),
            w.shop.as_deref().unwrap_or_default(),
            1,
            SHOP_MAX,
        )),
    };
    match (w.warranty_until, w.warranty_source) {
        (Some(_), None) => v.fail(&field("warranty_source"), "is required with warranty_until"),
        (None, Some(_)) => v.fail(&field("warranty_until"), "is required with warranty_source"),
        _ => {}
    }
    if let Some(until) = w.warranty_until {
        if until.year() > WARRANTY_YEAR_MAX {
            v.fail(
                &field("warranty_until"),
                &format!("must be in {WARRANTY_YEAR_MAX} or before"),
            );
        }
        if w.purchased_on.is_some_and(|on| until < on) {
            v.fail(&field("warranty_until"), "must not be before purchased_on");
        }
    }
    PurchaseWrite {
        shop,
        currency: w.currency.clone(),
        ..w.clone()
    }
}

/// Whether `receipt_id` names a receipt of this inventory. The rule a purchase may never break --
/// pointing at another inventory's document -- is checked here, in the write's transaction, and
/// the composite foreign key is only the second line.
pub async fn receipt_exists(
    tx: &mut PgConnection,
    receipt_id: Uuid,
    inventory_id: Uuid,
) -> AppResult<bool> {
    Ok(sqlx::query_scalar!(
        r#"select exists(select 1 from receipts where id = $1 and inventory_id = $2) as "ok!""#,
        receipt_id,
        inventory_id
    )
    .fetch_one(&mut *tx)
    .await?)
}

/// Upsert, delete or nothing, in the caller's transaction, after the item row is written. `w` is
/// what [`validate`] returned. An empty purchase ([`PurchaseWrite::is_empty`]) is a delete: the
/// one place create, PATCH and import all write through.
pub async fn write(
    tx: &mut PgConnection,
    inventory_id: Uuid,
    item_id: Uuid,
    w: &Patch<PurchaseWrite>,
) -> AppResult<()> {
    match w {
        Patch::Absent => Ok(()),
        Patch::Value(p) if p.is_empty() => {
            sqlx::query!("delete from item_purchases where item_id = $1", item_id)
                .execute(&mut *tx)
                .await?;
            Ok(())
        }
        Patch::Null => {
            sqlx::query!("delete from item_purchases where item_id = $1", item_id)
                .execute(&mut *tx)
                .await?;
            Ok(())
        }
        Patch::Value(p) => {
            if let Some(receipt_id) = p.receipt_id
                && !receipt_exists(tx, receipt_id, inventory_id).await?
            {
                return Err(AppError::NotFound("receipt"));
            }
            sqlx::query!(
                r#"insert into item_purchases (item_id, inventory_id, price_minor, currency,
                                               purchased_on, shop, warranty_until, warranty_source,
                                               receipt_id)
                   values ($1, $2, $3, $4, $5, $6, $7, $8, $9)
                   on conflict (item_id) do update
                     set price_minor = excluded.price_minor, currency = excluded.currency,
                         purchased_on = excluded.purchased_on, shop = excluded.shop,
                         warranty_until = excluded.warranty_until,
                         warranty_source = excluded.warranty_source,
                         receipt_id = excluded.receipt_id, updated_at = now()"#,
                item_id,
                inventory_id,
                p.price_minor,
                p.currency,
                p.purchased_on,
                p.shop,
                p.warranty_until,
                p.warranty_source.map(WarrantySource::as_str),
                p.receipt_id
            )
            .execute(&mut *tx)
            .await?;
            Ok(())
        }
    }
}

/// The purchase columns `items_view` appends, as `ItemRow` carries them.
pub struct PurchaseColumns {
    pub has_purchase: bool,
    pub price_minor: Option<i64>,
    pub currency: Option<String>,
    pub purchased_on: Option<Date>,
    pub shop: Option<String>,
    pub warranty_until: Option<Date>,
    pub warranty_source: Option<String>,
    pub receipt_id: Option<Uuid>,
}

impl PurchaseColumns {
    /// `None` when the item has no purchase row.
    pub fn into_purchase(self, inventory_id: Uuid) -> Option<Purchase> {
        if !self.has_purchase {
            return None;
        }
        Some(Purchase {
            price_minor: self.price_minor,
            currency: self.currency,
            purchased_on: self.purchased_on,
            shop: self.shop,
            warranty_until: self.warranty_until,
            warranty_source: self
                .warranty_source
                .as_deref()
                .and_then(WarrantySource::from_db),
            receipt_url: self
                .receipt_id
                .map(|id| format!("/api/v1/inventories/{inventory_id}/receipts/{id}/document")),
            receipt_id: self.receipt_id,
        })
    }
}
