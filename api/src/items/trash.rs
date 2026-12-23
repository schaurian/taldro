use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;
use serde::Serialize;
use sqlx::{PgPool, PgTransaction};
use sqlx::types::Json as SqlJson;
use std::collections::{BTreeMap, HashMap};
use uuid::Uuid;

use crate::AppState;
use crate::db::begin_snapshot_read;
use crate::error::{AppError, AppPath, AppResult, ErrorBody};
use crate::inventories::extract::{Editor, Member, Viewer};
use crate::items::model::{ItemDto, ItemPath, ItemRow};
use crate::items::queries;

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct TrashEntry {
    pub item: ItemDto,
    /// Descendants trashed by the same operation.
    pub contains: i64,
}

/// Trash an item and its live descendants.
#[utoipa::path(delete, path = "/inventories/{inv}/items/{id}", tag = "items", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 204, description = "The item and its subtree are in the trash"),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or item", body = ErrorBody)))]
pub async fn delete_item(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppPath(p): AppPath<ItemPath>,
) -> AppResult<StatusCode> {
    let mut tx = state.pool.begin().await?;
    queries::lock_inventory(&mut tx, m.inventory_id, state.config.lock_timeout).await?;
    queries::ensure_live_item(&mut *tx, m.inventory_id, p.id).await?;
    crate::items::write::trash_subtree(&mut tx, m.inventory_id, p.id).await?;
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}

/// Restore an item from the trash.
#[utoipa::path(post, path = "/inventories/{inv}/items/{id}/restore", tag = "items", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 200, description = "The restored item, reattached to its nearest live ancestor", body = ItemDto),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required; with details.reason demo_item_limit the restored items would take this demo inventory past its maximum of items (details.limit, details.used)", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or item", body = ErrorBody),
              (status = 409, description = "not_trashed", body = ErrorBody)))]
pub async fn restore_item(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppPath(p): AppPath<ItemPath>,
) -> AppResult<Json<ItemDto>> {
    let mut tx = state.pool.begin().await?;
    queries::lock_inventory(&mut tx, m.inventory_id, state.config.lock_timeout).await?;
    let row = sqlx::query!(
        "select deletion_id from items where id = $2 and inventory_id = $1",
        m.inventory_id,
        p.id
    )
    .fetch_optional(&mut *tx)
    .await?
    .ok_or(AppError::NotFound("item"))?;
    let Some(deletion_id) = row.deletion_id else {
        return Err(AppError::NotTrashed);
    };
    crate::items::write::restore_deletion(&mut tx, m.inventory_id, p.id, deletion_id).await?;
    // The demo's cap: a subtree can land past it -- a restore is the one write that adds more than
    // one item -- so the inventory is counted here, under its lock, where the restored rows
    // already count and a refusal rolls them back.
    crate::demo::items::check(
        &mut tx,
        &state.config,
        m.inventory_id,
        crate::demo::items::When::After,
    )
    .await?;
    let item = queries::get_item(&mut *tx, m.inventory_id, p.id, false).await?;
    tx.commit().await?;
    Ok(Json(item))
}

/// The roots of the trashed subtrees.
#[utoipa::path(get, path = "/inventories/{inv}/trash", tag = "trash", security(("bearer" = [])),
    params(("inv" = Uuid, Path)),
    responses((status = 200, description = "The roots of the trashed subtrees", body = Vec<TrashEntry>),
              (status = 400, description = "bad_request: the inventory id is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody)))]
pub async fn list_trash(
    State(state): State<AppState>,
    m: Member<Viewer>,
) -> AppResult<Json<Vec<TrashEntry>>> {
    // Roots and sizes are two reads of the same rows: on one snapshot, a purge committing between
    // them cannot leave a root whose `contains` counts a subtree that is already gone. A plain
    // `begin()` would not do — see `begin_snapshot_read`, each READ COMMITTED statement would take
    // its own snapshot.
    let mut tx = begin_snapshot_read(&state.pool).await?;
    let roots = sqlx::query_as!(
        ItemRow,
        r#"select v.id as "id!", v.inventory_id as "inventory_id!", v.parent_id, v.name as "name!", v.description as "description!",
                  v.quantity as "quantity!", v.properties as "properties!: SqlJson<BTreeMap<String, String>>",
                  v.deleted_at, v.deletion_id, v.created_at as "created_at!", v.updated_at as "updated_at!",
                  v.tags as "tags!", v.child_count as "child_count!",
                  v.image_mime, v.image_size, v.image_width, v.image_height, v.image_updated_at, v.number, v.has_purchase as "has_purchase!", v.purchase_price_minor, v.purchase_currency, v.purchase_purchased_on, v.purchase_shop, v.purchase_warranty_until, v.purchase_warranty_source, v.purchase_receipt_id
           from items_view v
           where v.inventory_id = $1 and v.deleted_at is not null
             and (v.parent_id is null or exists (
                   select 1 from items p where p.id = v.parent_id
                     and (p.deleted_at is null or p.deletion_id is distinct from v.deletion_id)))
           order by v.deleted_at desc, v.id
           limit 1000"#,
        m.inventory_id
    )
    .fetch_all(&mut *tx)
    .await?;
    // `deleted_at is not null`, not `deletion_id is not null`, though the check constraint on
    // `items` makes the two the same set of rows. Only the first matches the predicate of
    // `items_inventory_deleted_idx`, and a partial index is used only when the planner can prove
    // the query implies its predicate -- a proof it draws from the query's own clauses and never
    // from a check constraint. With the other spelling it fell back to scanning the inventory:
    // measured on 500 000 items, 200 inventories, 5 % trashed, it read all 2 500 rows of the
    // inventory over 2 500 heap blocks and threw 2 375 of them away (2 510 buffers, 2.8 ms) where
    // this reads 125 rows over 125 blocks (127 buffers, 0.18 ms). Adding an index spelled the
    // other way does not help: the same run with `(inventory_id, deletion_id) where deleted_at is
    // not null` in place left this plan untouched at 2 507 buffers, because the predicate is what
    // blocks the match, not the absence of an index.
    let sizes = sqlx::query!(
        r#"select deletion_id as "deletion_id!", count(*) as "n!" from items
           where inventory_id = $1 and deleted_at is not null group by deletion_id"#,
        m.inventory_id
    )
    .fetch_all(&mut *tx)
    .await?;
    tx.commit().await?;
    let sizes: HashMap<Uuid, i64> = sizes.into_iter().map(|r| (r.deletion_id, r.n)).collect();
    let entries = roots
        .into_iter()
        .map(|row| {
            let contains = row
                .deletion_id
                .and_then(|d| sizes.get(&d))
                .map(|n| n - 1)
                .unwrap_or(0);
            TrashEntry {
                item: ItemDto::from(row),
                contains,
            }
        })
        .collect();
    Ok(Json(entries))
}

/// Purge one trashed subtree.
#[utoipa::path(delete, path = "/inventories/{inv}/trash/{id}", tag = "trash", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 204, description = "The trashed subtree is gone for good"),
              (status = 400, description = "bad_request: a path segment is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or item", body = ErrorBody),
              (status = 409, description = "not_trashed", body = ErrorBody)))]
pub async fn purge_item(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppPath(p): AppPath<ItemPath>,
) -> AppResult<StatusCode> {
    let mut tx = state.pool.begin().await?;
    queries::lock_inventory(&mut tx, m.inventory_id, state.config.lock_timeout).await?;
    // The whole `ItemDto` would be thrown away: the purge needs the row's existence and whether
    // it is trashed, nothing else. Absent is a 404, present but live a 409.
    let deleted_at = sqlx::query_scalar!(
        "select deleted_at from items where inventory_id = $1 and id = $2",
        m.inventory_id,
        p.id
    )
    .fetch_optional(&mut *tx)
    .await?
    .ok_or(AppError::NotFound("item"))?;
    if deleted_at.is_none() {
        return Err(AppError::NotTrashed);
    }
    // LOCK ORDER -- `items` first, then `item_tags`. Shared with `purge_all` and
    // `purge_older_than`; see the note on the latter for why all three must agree. The walk takes
    // the whole subtree, live rows included: `lift_live_children` below may write one.
    sqlx::query!(
        r#"with recursive sub as (
               select id from items where id = $2 and inventory_id = $1
               union all
               select c.id from items c join sub on c.parent_id = sub.id
           )
           select id from items where id in (select id from sub) order by id for update"#,
        m.inventory_id,
        p.id
    )
    .fetch_all(&mut *tx)
    .await?;
    // Never a live row: see `lift_live_children`.
    lift_live_children(&mut tx, &[p.id]).await?;
    // The cascade below takes the whole trashed subtree, so its numbers are retired first. The
    // walk descends through trashed rows only, which -- with every live descendant lifted out
    // above -- is exactly the set the cascade deletes: a live item's number is never retired.
    sqlx::query!(
        r#"with recursive sub as (
               select id from items where id = $2 and inventory_id = $1
               union all
               select c.id from items c join sub on c.parent_id = sub.id
               where c.deleted_at is not null
           )
           update item_tags set item_id = null
           where inventory_id = $1 and kind = 'number' and item_id in (select id from sub)
             and not (select reuse_numbers from inventories where id = $1)"#,
        m.inventory_id,
        p.id
    )
    .execute(&mut *tx)
    .await?;
    sqlx::query!(
        "delete from items where inventory_id = $1 and id = $2",
        m.inventory_id,
        p.id
    )
    .execute(&mut *tx)
    .await?;
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}

/// Purge everything in the trash.
#[utoipa::path(delete, path = "/inventories/{inv}/trash", tag = "trash", security(("bearer" = [])),
    params(("inv" = Uuid, Path)),
    responses((status = 204, description = "The trash is empty"),
              (status = 400, description = "bad_request: the inventory id is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody)))]
pub async fn purge_all(State(state): State<AppState>, m: Member<Editor>) -> AppResult<StatusCode> {
    let mut tx = state.pool.begin().await?;
    queries::lock_inventory(&mut tx, m.inventory_id, state.config.lock_timeout).await?;
    // LOCK ORDER -- `items` first, then `item_tags`. Shared with `purge_item` and
    // `purge_older_than`; see the note on the latter for why all three must agree.
    let trashed = sqlx::query_scalar!(
        "select id from items where inventory_id = $1 and deleted_at is not null order by id for update",
        m.inventory_id
    )
    .fetch_all(&mut *tx)
    .await?;
    // Never a live row: see `lift_live_children`.
    lift_live_children(&mut tx, &trashed).await?;
    sqlx::query!(
        r#"update item_tags t set item_id = null
           from items i
           where i.id = t.item_id and i.inventory_id = t.inventory_id
             and t.inventory_id = $1 and t.kind = 'number' and i.deleted_at is not null
             and not (select reuse_numbers from inventories where id = $1)"#,
        m.inventory_id
    )
    .execute(&mut *tx)
    .await?;
    sqlx::query!(
        "delete from items where inventory_id = $1 and deleted_at is not null",
        m.inventory_id
    )
    .execute(&mut *tx)
    .await?;
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}

/// Hard-deletes trashed items whose `deleted_at` is older than `days`, and returns how many rows
/// it deleted. Every row of one delete operation carries that operation's `deleted_at`, and no
/// descendant is trashed later than its ancestor, so an expiring subtree is matched row by row:
/// the count is the whole subtree, not just its root, and the self-referencing cascade finds
/// nothing left to remove. Cross-inventory, so — unlike every handler in this module — it cannot
/// hold one inventory's advisory lock and may commit between two statements of a handler that
/// does.
///
/// Three statements, because a purge retires numbers before it deletes (spec section 9,
/// "Numbers"). The expired rows are locked first, and the lock re-checks each one: an item
/// restored while the sweep was choosing is no longer trashed and drops out, so its number is
/// never retired out from under a live item, and a restore arriving afterwards waits for the
/// delete.
///
/// LOCK ORDER, and the reason all three purges state it: `items` first, then `item_tags`, rows
/// taken in `id` order. This function is the only writer of those two tables that does not hold
/// the inventory's advisory lock -- it is cross-inventory, so it cannot -- which makes it the one
/// that can be inside a `purge_item` or `purge_all` of the same subtree. While the handlers
/// retired numbers before locking the items they were about to delete, the two orders closed a
/// cycle: a manual purge of an item already past its retention, concurrent with this sweep,
/// deadlocked. `40P01` is mapped to 503 `unavailable` (see `error.rs`), which is the right answer
/// for a lock wait the database broke but the wrong one here: nothing is out of capacity, the
/// purge simply asked in the wrong order, and the sweep's own call fails with it and loses that
/// hour's pass. One order everywhere is the fix.
pub async fn purge_older_than(pool: &PgPool, days: u32) -> AppResult<u64> {
    let mut tx = pool.begin().await?;
    let expired = sqlx::query_scalar!(
        r#"select id from items
           where deleted_at is not null and deleted_at < now() - make_interval(days => $1)
           order by id for update"#,
        days as i32
    )
    .fetch_all(&mut *tx)
    .await?;
    if expired.is_empty() {
        tx.commit().await?;
        return Ok(0);
    }
    // Never a live row: see `lift_live_children`. Still `items` before `item_tags`.
    lift_live_children(&mut tx, &expired).await?;
    sqlx::query!(
        r#"update item_tags t set item_id = null
           from inventories inv
           where inv.id = t.inventory_id and not inv.reuse_numbers
             and t.kind = 'number' and t.item_id = any($1)"#,
        &expired
    )
    .execute(&mut *tx)
    .await?;
    let done = sqlx::query!("delete from items where id = any($1)", &expired)
        .execute(&mut *tx)
        .await?;
    tx.commit().await?;
    Ok(done.rows_affected())
}

/// Lifts to the top level every LIVE item a purge of `roots` would otherwise cascade into, and
/// returns how many it lifted.
///
/// Spec section 3, invariant 3 says a trashed item has no live descendant, and every trash and
/// restore keeps it. But `parent_id` is `ON DELETE CASCADE`, so the purges are the one place a
/// broken invariant stops being a display oddity and becomes silent data loss: before #1 of the
/// 2026-12-23 sweep an import could place a live item inside a trashed box (an export taken while
/// the box was trashed and restored), and `DELETE /trash/{box}` -- which showed `contains: 0` --
/// or the hourly sweep then deleted the live item with the box. Whatever produced the row, a purge
/// deletes trashed rows and nothing else.
///
/// The walk descends from `roots` through trashed rows only and stops at the first live row on
/// each path, which it lifts (`parent_id = null`); everything inside a lifted row comes with it.
/// The callers lock the rows they purge first (LOCK ORDER, `items` before `item_tags`); the lifted
/// rows are `items` rows too, so the order still holds.
async fn lift_live_children(tx: &mut PgTransaction<'_>, roots: &[Uuid]) -> AppResult<u64> {
    let lifted = sqlx::query!(
        r#"with recursive sub as (
               select id from items where id = any($1) and deleted_at is not null
               union all
               select c.id from items c join sub on c.parent_id = sub.id
               where c.deleted_at is not null
           )
           update items set parent_id = null
           where deleted_at is null and parent_id in (select id from sub)"#,
        roots
    )
    .execute(&mut **tx)
    .await?
    .rows_affected();
    if lifted > 0 {
        tracing::warn!(
            lifted,
            "a purge found live items inside trashed ones and lifted them to the top level"
        );
    }
    Ok(lifted)
}
