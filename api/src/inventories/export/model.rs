//! The shape of `inventory.json` and the paged readers that fill it.

use serde::Serialize;
use sqlx::types::Json;
use sqlx::{PgExecutor, PgPool};
use std::collections::BTreeMap;
use time::OffsetDateTime;
use time::format_description::FormatItem;
use time::macros::format_description;
use uuid::Uuid;

use crate::error::{AppError, AppResult};
use crate::inventories::model::{Numbering, Role};

/// What `inventory.json` says it is. A consumer branches on these two and nothing else.
pub const FORMAT: &str = "taldro-export";
/// 2 (#377): every item carries `purchase`, and the receipts it points at ride under `receipts/`.
pub const VERSION: u32 = 2;

/// Everything that comes before the two streamed arrays. Serialised once, in full.
#[derive(Debug, Serialize)]
pub struct ExportHead {
    pub format: &'static str,
    pub version: u32,
    #[serde(with = "time::serde::rfc3339")]
    pub exported_at: OffsetDateTime,
    /// The display name of whoever asked. Never an address: no email leaves this API in an export.
    pub exported_by: String,
    pub inventory: ExportInventory,
    pub members: Vec<ExportMember>,
    /// Whether this export carries the stored receipts: for editors and owners only, the same rule
    /// as `GET …/receipts/{id}/document` (receipt design D6, #575). A viewer's export keeps every
    /// purchase field and leaves out each `receipts/` entry, its `purchase.receipt` null. Not part
    /// of the document: a consumer sees the nulls, as it does for a purchase without a receipt.
    #[serde(skip)]
    pub receipts: bool,
}

#[derive(Debug, Serialize)]
pub struct ExportInventory {
    pub id: Uuid,
    pub name: String,
    pub numbering: Numbering,
    pub next_number: i32,
    pub reuse_numbers: bool,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    /// The months a warranty runs when a receipt does not say (#377). Added inside version 2 as an
    /// optional field: an importer reads its absence as the default, 24, so an archive written
    /// before it was exported still imports, and a client that reads version 2 is not refused.
    pub default_warranty_months: i16,
}

/// A member, by the name the inventory knows them under. `email` is deliberately absent.
#[derive(Debug, Serialize)]
pub struct ExportMember {
    pub display_name: String,
    pub role: Role,
}

#[derive(Debug, Serialize)]
pub struct ExportItem {
    pub id: Uuid,
    pub parent_id: Option<Uuid>,
    pub name: String,
    pub description: String,
    pub quantity: i32,
    pub number: Option<String>,
    pub tags: Vec<String>,
    pub properties: BTreeMap<String, String>,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
    /// Set for a trashed item, null for a live one: the trash travels with the export.
    #[serde(with = "time::serde::rfc3339::option")]
    pub deleted_at: Option<OffsetDateTime>,
    /// `images/<id>.<ext>`, the entry in this archive, or null when the item has no photo.
    pub image: Option<String>,
    /// The item's purchase, or null (version 2).
    pub purchase: Option<ExportPurchase>,
}

/// `items::purchase::Purchase` without its URL: the receipt is named by its archive entry.
#[derive(Debug, Serialize)]
pub struct ExportPurchase {
    pub price_minor: Option<i64>,
    pub currency: Option<String>,
    #[serde(with = "crate::validate::iso_date::option")]
    pub purchased_on: Option<time::Date>,
    pub shop: Option<String>,
    #[serde(with = "crate::validate::iso_date::option")]
    pub warranty_until: Option<time::Date>,
    pub warranty_source: Option<crate::ai::receipt::WarrantySource>,
    /// `receipts/<receipt id>.<jpg|png|pdf|txt>`, the entry in this archive, or null.
    pub receipt: Option<String>,
}

const DATE: &[FormatItem<'static>] = format_description!("[year]-[month]-[day]");

/// `<slug>-<YYYY-MM-DD>.zip`, the name the download is offered under.
pub fn file_name(inventory_name: &str, at: OffsetDateTime) -> String {
    let date = at
        .to_offset(time::UtcOffset::UTC)
        .format(DATE)
        .expect("a fixed format cannot fail on a valid date");
    format!("{}-{date}.zip", slug(inventory_name))
}

/// ASCII lower-case alphanumerics, every other run collapsed to one dash, no leading or trailing
/// dash. It lands in a `Content-Disposition` filename and in an Android file picker, so it is
/// deliberately narrow: no quoting rule, no percent-encoding, no RFC 5987 `filename*`, and nothing
/// a file system on any of the three platforms objects to. A name with nothing ASCII in it is
/// `inventory`, because a file called `-2026-09-16.zip` is worse than a generic one.
pub fn slug(inventory_name: &str) -> String {
    let mut out = String::with_capacity(inventory_name.len());
    for ch in inventory_name.chars() {
        if ch.is_ascii_alphanumeric() {
            out.push(ch.to_ascii_lowercase());
        } else if !out.ends_with('-') {
            out.push('-');
        }
    }
    let trimmed = out.trim_matches('-');
    if trimmed.is_empty() {
        "inventory".to_owned()
    } else {
        trimmed.to_owned()
    }
}

/// The archive extension for a stored content type.
pub fn extension(mime: &str) -> &'static str {
    match mime {
        "image/jpeg" => "jpg",
        "image/png" => "png",
        "image/webp" => "webp",
        "application/pdf" => "pdf",
        "text/plain" => "txt",
        _ => "bin",
    }
}

/// One row of `items_view` as the export reads it: no child count, no deletion id, and the image's
/// content type rather than its bytes.
pub struct ItemRow {
    pub id: Uuid,
    pub parent_id: Option<Uuid>,
    pub name: String,
    pub description: String,
    pub quantity: i32,
    pub properties: Json<BTreeMap<String, String>>,
    pub number: Option<String>,
    pub tags: Vec<String>,
    pub image_mime: Option<String>,
    pub created_at: OffsetDateTime,
    pub updated_at: OffsetDateTime,
    pub deleted_at: Option<OffsetDateTime>,
    pub has_purchase: bool,
    pub purchase_price_minor: Option<i64>,
    pub purchase_currency: Option<String>,
    pub purchase_purchased_on: Option<time::Date>,
    pub purchase_shop: Option<String>,
    pub purchase_warranty_until: Option<time::Date>,
    pub purchase_warranty_source: Option<String>,
    pub purchase_receipt_id: Option<Uuid>,
    pub receipt_mime: Option<String>,
}

impl From<ItemRow> for ExportItem {
    fn from(r: ItemRow) -> Self {
        let image = r
            .image_mime
            .as_deref()
            .map(|mime| format!("images/{}.{}", r.id, extension(mime)));
        let purchase = r.has_purchase.then(|| ExportPurchase {
            price_minor: r.purchase_price_minor,
            currency: r.purchase_currency,
            purchased_on: r.purchase_purchased_on,
            shop: r.purchase_shop,
            warranty_until: r.purchase_warranty_until,
            warranty_source: r
                .purchase_warranty_source
                .as_deref()
                .and_then(crate::ai::receipt::WarrantySource::from_db),
            receipt: match (r.purchase_receipt_id, r.receipt_mime.as_deref()) {
                (Some(id), Some(mime)) => Some(format!("receipts/{id}.{}", extension(mime))),
                _ => None,
            },
        });
        ExportItem {
            id: r.id,
            parent_id: r.parent_id,
            name: r.name,
            description: r.description,
            quantity: r.quantity,
            number: r.number,
            tags: r.tags,
            properties: r.properties.0,
            created_at: r.created_at,
            updated_at: r.updated_at,
            deleted_at: r.deleted_at,
            image,
            purchase,
        }
    }
}

/// How many items one statement reads. Bounded on purpose: every read here is its own statement,
/// so none of them can outlive `STATEMENT_TIMEOUT` however large the inventory is, and the writer
/// holds one page -- not one inventory -- in memory at a time.
pub const ITEM_PAGE: i64 = 500;
pub const NUMBER_PAGE: i64 = 1000;

pub struct ImageRow {
    pub item_id: Uuid,
    pub mime: String,
    pub bytes: Vec<u8>,
}

pub async fn head(pool: &PgPool, inventory_id: Uuid, user_id: Uuid) -> AppResult<ExportHead> {
    let exported_by = sqlx::query_scalar!("select display_name from users where id = $1", user_id)
        .fetch_optional(pool)
        .await?
        .ok_or(AppError::NotFound("user"))?;
    // The caller's role, read here rather than handed in, so no caller of `head` can forget it.
    // No membership (gone since the route's check) reads as the least: no receipts.
    let role = sqlx::query_scalar!(
        r#"select role as "role: Role" from memberships where inventory_id = $1 and user_id = $2"#,
        inventory_id,
        user_id
    )
    .fetch_optional(pool)
    .await?;
    head_as(
        pool,
        inventory_id,
        exported_by,
        role.is_some_and(|r| r >= Role::Editor),
    )
    .await
}

/// The head for a writer that is not a member: the scheduled backup, which exports every
/// inventory as its owners would see it (receipts included) under a name of its own.
pub async fn head_as(
    pool: &PgPool,
    inventory_id: Uuid,
    exported_by: String,
    receipts: bool,
) -> AppResult<ExportHead> {
    let inv = sqlx::query!(
        r#"select id, name, numbering as "numbering: Numbering", next_number, reuse_numbers, created_at,
                  default_warranty_months
           from inventories where id = $1"#,
        inventory_id
    )
    .fetch_optional(pool)
    .await?
    .ok_or(AppError::NotFound("inventory"))?;
    // Display names and roles only. An export leaves this API with no address in it, which is why
    // this is its own projection and not `members::list_members`'s `MemberDto`.
    let members = sqlx::query_as!(
        ExportMember,
        r#"select u.display_name, m.role as "role: Role"
           from memberships m join users u on u.id = m.user_id
           where m.inventory_id = $1
           order by u.display_name, m.user_id"#,
        inventory_id
    )
    .fetch_all(pool)
    .await?;
    Ok(ExportHead {
        format: FORMAT,
        version: VERSION,
        exported_at: OffsetDateTime::now_utc(),
        exported_by,
        inventory: ExportInventory {
            id: inv.id,
            name: inv.name,
            numbering: inv.numbering,
            next_number: inv.next_number,
            reuse_numbers: inv.reuse_numbers,
            created_at: inv.created_at,
            default_warranty_months: inv.default_warranty_months,
        },
        members,
        receipts,
    })
}

/// One page of items, trashed ones included, in id order after `after` (`Uuid::nil()` for the
/// first). `items_view` is the single projection every other read goes through, so the export
/// cannot disagree with the list about what an item's tags or number are.
pub async fn item_page(
    pool: impl PgExecutor<'_>,
    inventory_id: Uuid,
    after: Uuid,
) -> AppResult<Vec<ExportItem>> {
    let rows = sqlx::query_as!(
        ItemRow,
        r#"select id as "id!", parent_id, name as "name!", description as "description!",
                  quantity as "quantity!",
                  properties as "properties!: Json<BTreeMap<String, String>>",
                  number, tags as "tags!", image_mime,
                  created_at as "created_at!", updated_at as "updated_at!", deleted_at,
                  has_purchase as "has_purchase!", purchase_price_minor, purchase_currency,
                  purchase_purchased_on, purchase_shop, purchase_warranty_until,
                  purchase_warranty_source, purchase_receipt_id,
                  (select r.mime from receipts r where r.id = v.purchase_receipt_id) as receipt_mime
           from items_view v
           where inventory_id = $1 and id > $2
           order by id
           limit $3"#,
        inventory_id,
        after,
        ITEM_PAGE
    )
    .fetch_all(pool)
    .await?;
    Ok(rows.into_iter().map(ExportItem::from).collect())
}

/// One page of retired numbers: `item_tags` rows of kind `number` whose item was purged, so the
/// string stays taken in the inventory and belongs to nobody (migration 0002).
pub async fn retired_number_page(
    pool: impl PgExecutor<'_>,
    inventory_id: Uuid,
    after: &str,
) -> AppResult<Vec<String>> {
    Ok(sqlx::query_scalar!(
        r#"select tag from item_tags
           where inventory_id = $1 and kind = 'number' and item_id is null and tag > $2
           order by tag
           limit $3"#,
        inventory_id,
        after,
        NUMBER_PAGE
    )
    .fetch_all(pool)
    .await?)
}

pub struct ReceiptRow {
    pub id: Uuid,
    pub mime: String,
    pub bytes: Vec<u8>,
}

/// The next receipt a purchase of this inventory points at, in id order, bytes and all. One row
/// per statement, as the photos are; each receipt once, however many purchases name it.
pub async fn next_receipt(
    pool: &PgPool,
    inventory_id: Uuid,
    after: Uuid,
) -> AppResult<Option<ReceiptRow>> {
    Ok(sqlx::query_as!(
        ReceiptRow,
        r#"select r.id, r.mime, r.bytes from receipts r
           where r.inventory_id = $1 and r.id > $2
             and exists (select 1 from item_purchases p where p.receipt_id = r.id)
           order by r.id
           limit 1"#,
        inventory_id,
        after
    )
    .fetch_optional(pool)
    .await?)
}

/// The next photo in item-id order, bytes and all. One row per statement on purpose: the whole
/// point of the export is that an inventory of a thousand photographs never has more than one of
/// them in this process at a time.
pub async fn next_image(
    pool: &PgPool,
    inventory_id: Uuid,
    after: Uuid,
) -> AppResult<Option<ImageRow>> {
    Ok(sqlx::query_as!(
        ImageRow,
        r#"select it.id as "item_id!", img.mime, img.bytes
           from item_images img join items it on it.id = img.item_id
           where it.inventory_id = $1 and it.id > $2
           order by it.id
           limit 1"#,
        inventory_id,
        after
    )
    .fetch_optional(pool)
    .await?)
}

#[cfg(test)]
mod tests {
    use super::*;
    use time::macros::datetime;

    #[test]
    fn a_slug_is_ascii_lower_case_words_joined_by_one_dash() {
        assert_eq!(slug("Kitchen"), "kitchen");
        assert_eq!(slug("  Nan's Garage / Shed  "), "nan-s-garage-shed");
        assert_eq!(slug("A---B"), "a-b");
        assert_eq!(slug("Küche"), "k-che");
        // A name with nothing ASCII-alphanumeric in it still has to produce a file name, and
        // `-2026-09-16.zip` is not one.
        assert_eq!(slug("日本語"), "inventory");
        assert_eq!(slug("   "), "inventory");
    }

    #[test]
    fn an_extension_follows_the_stored_content_type() {
        assert_eq!(extension("image/jpeg"), "jpg");
        assert_eq!(extension("image/png"), "png");
        assert_eq!(extension("image/webp"), "webp");
        // The API stores only JPEG and PNG today (`images::decode::probe`), so anything else is a
        // format a future version added: give it an honest extension rather than a wrong one.
        assert_eq!(extension("application/octet-stream"), "bin");
    }

    #[test]
    fn the_file_name_is_the_slug_and_the_utc_date() {
        assert_eq!(
            file_name("Kitchen", datetime!(2026-09-16 23:30:00 UTC)),
            "kitchen-2026-09-16.zip"
        );
    }
}
