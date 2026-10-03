use sqlx::types::Json;
use sqlx::{PgConnection, PgExecutor};
use std::collections::BTreeMap;
use std::time::Duration;
use uuid::Uuid;

use crate::error::{AppError, AppResult};
use crate::items::model::{ItemDto, ItemRow};
use crate::validate::{Validator, bound_broken};

pub async fn get_item(
    exec: impl PgExecutor<'_>,
    inventory_id: Uuid,
    item_id: Uuid,
    include_trashed: bool,
) -> AppResult<ItemDto> {
    sqlx::query_as!(
        ItemRow,
        r#"select id as "id!", inventory_id as "inventory_id!", parent_id, name as "name!", description as "description!",
                  quantity as "quantity!", properties as "properties!: Json<BTreeMap<String, String>>",
                  deleted_at, deletion_id, created_at as "created_at!", updated_at as "updated_at!",
                  tags as "tags!", child_count as "child_count!",
                  image_mime, image_size, image_width, image_height, image_updated_at, number, has_purchase as "has_purchase!", purchase_price_minor, purchase_currency, purchase_purchased_on, purchase_shop, purchase_warranty_until, purchase_warranty_source, purchase_receipt_id
           from items_view where inventory_id = $1 and id = $2 and ($3 or deleted_at is null)"#,
        inventory_id,
        item_id,
        include_trashed
    )
    .fetch_optional(exec)
    .await?
    .map(ItemDto::from)
    .ok_or(AppError::NotFound("item"))
}

/// True when `item_id` names a live item of this inventory. For handlers that only need to know
/// the item is there — building and dropping a whole `ItemDto` for that costs the view's tag
/// aggregation and child count for nothing. The two wrappers below differ only in the error they
/// raise, so the query itself lives here once.
pub async fn item_is_live(
    exec: impl PgExecutor<'_>,
    inventory_id: Uuid,
    item_id: Uuid,
) -> AppResult<bool> {
    Ok(sqlx::query_scalar!(
        r#"select exists(select 1 from items where id = $2 and inventory_id = $1 and deleted_at is null) as "ok!""#,
        inventory_id,
        item_id
    )
    .fetch_one(exec)
    .await?)
}

/// 404 unless `item_id` names a live item of this inventory.
pub async fn ensure_live_item(
    exec: impl PgExecutor<'_>,
    inventory_id: Uuid,
    item_id: Uuid,
) -> AppResult<()> {
    match item_is_live(exec, inventory_id, item_id).await? {
        true => Ok(()),
        false => Err(AppError::NotFound("item")),
    }
}

/// 422 on `parent_id` unless it names a live item of this inventory.
pub async fn ensure_live_parent(
    exec: impl PgExecutor<'_>,
    inventory_id: Uuid,
    parent_id: Uuid,
) -> AppResult<()> {
    match item_is_live(exec, inventory_id, parent_id).await? {
        true => Ok(()),
        false => Err(AppError::field(
            "parent_id",
            "must be a live item in this inventory",
        )),
    }
}

/// Serialises writers of one inventory for the rest of the transaction: tag uniqueness checks
/// and tree moves race otherwise.
///
/// The wait is bounded by `lock_timeout`, set for the rest of the transaction first: a writer
/// queued behind a stuck one holds a pooled connection while it waits, so an unbounded wait turns
/// one slow transaction into an exhausted pool. Past the timeout the statement fails with
/// `lock_not_available`, which answers 503 `unavailable`.
pub async fn lock_inventory(
    conn: &mut PgConnection,
    inventory_id: Uuid,
    lock_timeout: Duration,
) -> AppResult<()> {
    crate::db::set_lock_timeout(&mut *conn, lock_timeout).await?;
    sqlx::query!(
        "select pg_advisory_xact_lock(hashtext($1::text))",
        inventory_id.to_string()
    )
    .execute(&mut *conn)
    .await?;
    Ok(())
}

// Validation limits from spec section 10. `create_item` and `update_item` enforce the same
// bounds, so they live here rather than as literals repeated in both handlers.
pub const NAME_MIN: usize = 1;
pub const NAME_MAX: usize = 200;
pub const DESCRIPTION_MAX: usize = 10_000;
pub const QUANTITY_MIN: i32 = 0;
pub const QUANTITY_MAX: i32 = 1_000_000;
pub const MAX_PROPERTIES: usize = 100;
pub const PROPERTY_KEY_MIN: usize = 1;
pub const PROPERTY_KEY_MAX: usize = 64;
pub const PROPERTY_VALUE_MAX: usize = 4096;

pub fn validate_properties(
    v: &mut Validator,
    props: BTreeMap<String, String>,
) -> BTreeMap<String, String> {
    if props.len() > MAX_PROPERTIES {
        v.fail(
            "properties",
            &format!("must have at most {MAX_PROPERTIES} keys"),
        );
    }
    let mut out = BTreeMap::new();
    for (key, value) in props {
        let k = key.trim().to_owned();
        // U+0000 before the length limits, on the key and then the value. `properties` is the one
        // `jsonb` column, and jsonb refuses U+0000 with its own error (22P05) rather than the
        // 22021 every `text` column raises — so a fix traced from a single `text` failure misses
        // it. The key needs its own call: the loop skips to the next entry after a bad key, so a
        // check bolted onto the value alone would leave the key open.
        //
        // Two scalar calls suffice only because the field is `BTreeMap<String, String>` — the flat
        // object of strings spec section 9 specifies, so nothing nested survives deserialisation.
        // Were `properties` ever widened to free-form JSON, these would have to become a recursive
        // walk over every object key and string value, because jsonb rejects U+0000 at any depth.
        //
        // The key is short text and takes the control-character rule of spec section 10 with it;
        // the value is the lenient half, and keeps every control character but U+0000, because a
        // property value is as likely to be pasted as a description is.
        if !v.no_nul(&format!("properties.{key}"), &k)
            || !v.no_control(&format!("properties.{key}"), &k)
            || !v.no_nul(&format!("properties.{k}"), &value)
        {
            continue;
        }
        // The upper bound on the key as sent, the lower on what the trim leaves (issue #315).
        if bound_broken(&key, &k, PROPERTY_KEY_MIN, PROPERTY_KEY_MAX).is_some() {
            v.fail(
                &format!("properties.{key}"),
                &format!("key must be {PROPERTY_KEY_MIN} to {PROPERTY_KEY_MAX} characters"),
            );
            continue;
        }
        if value.chars().count() > PROPERTY_VALUE_MAX {
            v.fail(
                &format!("properties.{k}"),
                &format!("value must be at most {PROPERTY_VALUE_MAX} characters"),
            );
            continue;
        }
        if out.insert(k.clone(), value).is_some() {
            v.fail(&format!("properties.{k}"), "duplicate key after trimming");
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn properties_trim_keys_and_report_bad_ones() {
        let mut v = Validator::new();
        let input: BTreeMap<String, String> = [(" a ", "1"), ("", "x"), ("b", "ok")]
            .into_iter()
            .map(|(k, val)| (k.to_owned(), val.to_owned()))
            .collect();
        let out = validate_properties(&mut v, input);
        assert_eq!(out.get("a").map(String::as_str), Some("1"));
        assert_eq!(out.get("b").map(String::as_str), Some("ok"));
        assert!(v.finish().is_err());
    }

    #[test]
    fn a_nul_in_a_key_or_a_value_is_reported_and_dropped() {
        let mut v = Validator::new();
        let input: BTreeMap<String, String> =
            [("co\u{0}lour", "red"), ("size", "4\u{0}"), ("ok", "fine")]
                .into_iter()
                .map(|(k, val)| (k.to_owned(), val.to_owned()))
                .collect();
        let out = validate_properties(&mut v, input);
        // Only the clean entry survives; neither offender is passed on to the jsonb bind.
        assert_eq!(out.len(), 1);
        assert_eq!(out.get("ok").map(String::as_str), Some("fine"));
        let crate::error::AppError::Validation(errs) = v.finish().unwrap_err() else {
            panic!()
        };
        let fields: Vec<&str> = errs.iter().map(|e| e.field.as_str()).collect();
        assert_eq!(fields, ["properties.co\u{0}lour", "properties.size"]);
        assert!(errs.iter().all(|e| e.message == crate::validate::NO_NUL));
    }
}
