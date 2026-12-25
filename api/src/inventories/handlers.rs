use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;
use serde::Deserialize;

use crate::AppState;
use crate::auth::extract::CurrentUser;
use crate::error::{AppJson, AppResult, ErrorBody};
use crate::inventories::extract::{Member, Owner, Viewer};
use crate::inventories::model::{InventorySummary, Numbering, create_owned, summaries, summary};
use crate::items::model::Patch;
use crate::items::numbers::NUMBER_SPACE;
use crate::items::queries::lock_inventory;
use crate::validate::Validator;

/// The body of both `POST /inventories` and `PATCH /inventories/{inv}`. `name` is required on
/// both. The numbering settings are optional on both: absent takes the default on create and
/// leaves the setting as it is on update; `null` is a 422 naming the field.
#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct InventoryWrite {
    /// Trimmed; no control characters.
    #[schema(min_length = 1, max_length = 100)]
    pub name: String,
    /// `auto` (the default) numbers every item created without a number; `off` numbers nothing.
    #[serde(default)]
    #[schema(value_type = Numbering, required = false)]
    pub numbering: Patch<Numbering>,
    /// Where the counter goes on from: 0 (the default) is `000-000`, 1 000 000 means no number is
    /// left. Any value is allowed; the counter skips every number the inventory already holds.
    #[serde(default)]
    #[schema(value_type = i32, required = false, minimum = 0, maximum = 1000000)]
    pub next_number: Patch<i32>,
    /// `false` (the default) retires a purged item's number for good; `true` frees it for a
    /// person to set again. The counter never goes back either way.
    #[serde(default)]
    #[schema(value_type = bool, required = false)]
    pub reuse_numbers: Patch<bool>,
    /// Owners only. The warranty a receipt's item gets when the receipt states none, in months:
    /// 0 (none) to 120, 24 by default (#377).
    #[serde(default)]
    #[schema(required = false, minimum = 0, maximum = 120)]
    pub default_warranty_months: Option<i16>,
}

/// The numbering settings of an `InventoryWrite`, validated: `None` where the body left one out.
struct NumberingWrite {
    numbering: Option<Numbering>,
    next_number: Option<i32>,
    reuse_numbers: Option<bool>,
}

/// 0 (none) to 120 months (#377, the column's check).
fn validate_warranty(v: &mut Validator, months: Option<i16>) -> Option<i16> {
    if let Some(m) = months
        && !(0..=120).contains(&m)
    {
        v.fail("default_warranty_months", "must be between 0 and 120");
    }
    months
}

fn validate_numbering(v: &mut Validator, req: InventoryWrite) -> NumberingWrite {
    let next_number = req.next_number.required(v, "next_number");
    if let Some(n) = next_number {
        v.range_i32("next_number", n, 0, NUMBER_SPACE as i32);
    }
    NumberingWrite {
        numbering: req.numbering.required(v, "numbering"),
        next_number,
        reuse_numbers: req.reuse_numbers.required(v, "reuse_numbers"),
    }
}

/// The caller's inventories, each with their role and live item count.
#[utoipa::path(get, path = "/inventories", tag = "inventories", security(("bearer" = [])),
    responses((status = 200, description = "The inventories the caller is a member of", body = Vec<InventorySummary>),
              (status = 401, description = "unauthorized", body = ErrorBody)))]
pub async fn list_inventories(
    State(state): State<AppState>,
    current: CurrentUser,
) -> AppResult<Json<Vec<InventorySummary>>> {
    Ok(Json(summaries(&state.pool, current.id, None).await?))
}

/// Create an inventory; the caller becomes its owner.
#[utoipa::path(post, path = "/inventories", tag = "inventories", security(("bearer" = [])), request_body = InventoryWrite,
    responses((status = 201, description = "The created inventory, owned by the caller", body = InventorySummary),
              (status = 400, description = "bad_request: the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: a read-only token, or the caller already owns as many inventories as this server allows (details.reason inventory_limit, details.limit)", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody)))]
pub async fn create_inventory(
    State(state): State<AppState>,
    current: CurrentUser,
    AppJson(req): AppJson<InventoryWrite>,
) -> AppResult<(StatusCode, Json<InventorySummary>)> {
    let mut v = Validator::new();
    let name = v.text("name", &req.name, 1, 100);
    let warranty = validate_warranty(&mut v, req.default_warranty_months);
    let settings = validate_numbering(&mut v, req);
    v.finish()?;
    let mut tx = state.pool.begin().await?;
    crate::inventories::model::lock_inventory_limit(&mut tx, current.id, state.config.inventory_limit)
        .await?;
    let id = create_owned(
        &mut tx,
        current.id,
        &name,
        settings.numbering.unwrap_or(Numbering::Auto),
        settings.next_number.unwrap_or(0),
        settings.reuse_numbers.unwrap_or(false),
    )
    .await?;
    // Whoever creates an inventory owns it, so the owners-only setting is theirs to give.
    if let Some(months) = warranty {
        sqlx::query!(
            "update inventories set default_warranty_months = $2 where id = $1",
            id,
            months
        )
        .execute(&mut *tx)
        .await?;
    }
    let out = summary(&mut *tx, id, current.id).await?;
    tx.commit().await?;
    Ok((StatusCode::CREATED, Json(out)))
}

/// One inventory with the caller's role.
#[utoipa::path(get, path = "/inventories/{inv}", tag = "inventories", security(("bearer" = [])),
    params(("inv" = Uuid, Path)),
    responses((status = 200, description = "The inventory", body = InventorySummary),
              (status = 400, description = "bad_request: the inventory id is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody)))]
pub async fn get_inventory(
    State(state): State<AppState>,
    m: Member<Viewer>,
) -> AppResult<Json<InventorySummary>> {
    Ok(Json(summary(&state.pool, m.inventory_id, m.user.id).await?))
}

/// Rename an inventory, or change how it numbers its items.
#[utoipa::path(patch, path = "/inventories/{inv}", tag = "inventories", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), request_body = InventoryWrite,
    responses((status = 200, description = "The updated inventory", body = InventorySummary),
              (status = 400, description = "bad_request: the inventory id is not a UUID, or the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody)))]
pub async fn update_inventory(
    State(state): State<AppState>,
    m: Member<Owner>,
    AppJson(req): AppJson<InventoryWrite>,
) -> AppResult<Json<InventorySummary>> {
    let mut v = Validator::new();
    let name = v.text("name", &req.name, 1, 100);
    let warranty = validate_warranty(&mut v, req.default_warranty_months);
    let settings = validate_numbering(&mut v, req);
    v.finish()?;
    // One transaction: the update takes the row lock, the read that builds the reply sees its own
    // write, and a competing writer or a concurrent delete waits for the commit instead of
    // slipping between the two statements.
    //
    // It also takes the inventory's item lock first. Every item create reads `next_number` and
    // moves it under that lock, so an owner's new value cannot be overwritten by a create that
    // read the old one, and a create never numbers an item by a setting that is being changed.
    let mut tx = state.pool.begin().await?;
    lock_inventory(&mut tx, m.inventory_id, state.config.lock_timeout).await?;
    sqlx::query!(
        r#"update inventories
           set name = $2,
               numbering = coalesce($3, numbering),
               next_number = coalesce($4, next_number),
               reuse_numbers = coalesce($5, reuse_numbers),
               default_warranty_months = coalesce($6, default_warranty_months),
               updated_at = now()
           where id = $1"#,
        m.inventory_id,
        name,
        settings.numbering.map(Numbering::as_str),
        settings.next_number,
        settings.reuse_numbers,
        warranty
    )
    .execute(&mut *tx)
    .await?;
    let out = summary(&mut *tx, m.inventory_id, m.user.id).await?;
    tx.commit().await?;
    Ok(Json(out))
}

/// Delete an inventory and everything in it.
#[utoipa::path(delete, path = "/inventories/{inv}", tag = "inventories", security(("bearer" = [])),
    params(("inv" = Uuid, Path)),
    responses((status = 204, description = "Inventory deleted with everything in it"),
              (status = 400, description = "bad_request: the inventory id is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody)))]
pub async fn delete_inventory(
    State(state): State<AppState>,
    m: Member<Owner>,
) -> AppResult<StatusCode> {
    sqlx::query!("delete from inventories where id = $1", m.inventory_id)
        .execute(&state.pool)
        .await?;
    Ok(StatusCode::NO_CONTENT)
}
