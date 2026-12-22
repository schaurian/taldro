//! The item writes the item routes and actions from Ask taldro (#460) share. Every function takes
//! the caller's transaction, which already holds `queries::lock_inventory`, and returns the row's
//! new `updated_at` -- the stamp a confirmed change keeps and undo compares against.
//!
//! One place for each statement, so a PATCH and a confirmed proposal cannot disagree about what a
//! move, a quantity or a trash is.

use serde::{Deserialize, Serialize};
use sqlx::{PgConnection, PgTransaction};
use time::OffsetDateTime;
use uuid::Uuid;

use crate::error::{AppError, AppResult};
use crate::items::{queries, tags, tree};

/// An item as one change found it and left it. `before` / `after` of `ai_action_changes`.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ItemState {
    pub name: String,
    pub parent_id: Option<Uuid>,
    pub quantity: i32,
    pub tags: Vec<String>,
    /// Set in `after` of a trash: the deletion undo restores, and only that one.
    pub deletion_id: Option<Uuid>,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
}

/// Why a move cannot be made as it stands.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum MoveProblem {
    /// The new parent is not a live item of this inventory.
    PlaceGone,
    /// The new parent is the item or inside it.
    Cycle,
}

/// What stops moving `id` under `parent`, or `None`. The top level never stops a move.
pub async fn move_problem(
    conn: &mut PgConnection,
    inv: Uuid,
    id: Uuid,
    parent: Option<Uuid>,
) -> AppResult<Option<MoveProblem>> {
    let Some(parent) = parent else {
        return Ok(None);
    };
    if !queries::item_is_live(&mut *conn, inv, parent).await? {
        return Ok(Some(MoveProblem::PlaceGone));
    }
    if tree::is_descendant(&mut *conn, inv, id, parent).await? {
        return Ok(Some(MoveProblem::Cycle));
    }
    Ok(None)
}

/// The rule PATCH uses: a parent that is not a live item of this inventory is a 422 on
/// `parent_id`, one that is the item or inside it is `cycle`.
pub async fn check_move(
    conn: &mut PgConnection,
    inv: Uuid,
    id: Uuid,
    parent: Option<Uuid>,
) -> AppResult<()> {
    match move_problem(conn, inv, id, parent).await? {
        None => Ok(()),
        Some(MoveProblem::PlaceGone) => Err(AppError::field(
            "parent_id",
            "must be a live item in this inventory",
        )),
        Some(MoveProblem::Cycle) => Err(AppError::Cycle),
    }
}

pub async fn set_parent(
    tx: &mut PgTransaction<'_>,
    inv: Uuid,
    id: Uuid,
    parent: Option<Uuid>,
) -> AppResult<OffsetDateTime> {
    Ok(sqlx::query_scalar!(
        "update items set parent_id = $3, updated_at = now()
          where inventory_id = $1 and id = $2 returning updated_at",
        inv,
        id,
        parent
    )
    .fetch_one(&mut **tx)
    .await?)
}

pub async fn set_quantity(
    tx: &mut PgTransaction<'_>,
    inv: Uuid,
    id: Uuid,
    q: i32,
) -> AppResult<OffsetDateTime> {
    Ok(sqlx::query_scalar!(
        "update items set quantity = $3, updated_at = now()
          where inventory_id = $1 and id = $2 returning updated_at",
        inv,
        id,
        q
    )
    .fetch_one(&mut **tx)
    .await?)
}

/// The PATCH statement's range guard: `None`, and nothing written, when the result would leave
/// 0..=1_000_000.
pub async fn add_quantity(
    tx: &mut PgTransaction<'_>,
    inv: Uuid,
    id: Uuid,
    delta: i32,
) -> AppResult<Option<OffsetDateTime>> {
    Ok(sqlx::query_scalar!(
        "update items set quantity = quantity + $3, updated_at = now()
          where inventory_id = $1 and id = $2 and quantity + $3::int between 0 and 1000000
          returning updated_at",
        inv,
        id,
        delta
    )
    .fetch_optional(&mut **tx)
    .await?)
}

pub async fn rename(
    tx: &mut PgTransaction<'_>,
    inv: Uuid,
    id: Uuid,
    name: &str,
) -> AppResult<OffsetDateTime> {
    Ok(sqlx::query_scalar!(
        "update items set name = $3, updated_at = now()
          where inventory_id = $1 and id = $2 returning updated_at",
        inv,
        id,
        name
    )
    .fetch_one(&mut **tx)
    .await?)
}

async fn touch(tx: &mut PgTransaction<'_>, inv: Uuid, id: Uuid) -> AppResult<OffsetDateTime> {
    Ok(sqlx::query_scalar!(
        "update items set updated_at = now() where inventory_id = $1 and id = $2 returning updated_at",
        inv,
        id
    )
    .fetch_one(&mut **tx)
    .await?)
}

/// `tags::claim` of one tag: a live holder is `TagTaken`, a trashed one yields it.
pub async fn add_tag(
    tx: &mut PgTransaction<'_>,
    inv: Uuid,
    id: Uuid,
    tag: &str,
) -> AppResult<OffsetDateTime> {
    tags::claim(tx, inv, id, &[tag.to_owned()], tags::Kind::Tag).await?;
    touch(tx, inv, id).await
}

/// Removes one tag, never the number.
pub async fn remove_tag(
    tx: &mut PgTransaction<'_>,
    inv: Uuid,
    id: Uuid,
    tag: &str,
) -> AppResult<OffsetDateTime> {
    sqlx::query!(
        "delete from item_tags where inventory_id = $1 and item_id = $2 and tag = $3 and kind = 'tag'",
        inv,
        id,
        tag
    )
    .execute(&mut **tx)
    .await?;
    touch(tx, inv, id).await
}

/// The item and its live descendants into the trash, as one deletion. Returns the deletion id and
/// the item's new `updated_at`.
pub async fn trash_subtree(
    tx: &mut PgTransaction<'_>,
    inv: Uuid,
    id: Uuid,
) -> AppResult<(Uuid, OffsetDateTime)> {
    let deletion_id = Uuid::now_v7();
    sqlx::query!(
        r#"with recursive sub as (
               select id from items where id = $2 and inventory_id = $1 and deleted_at is null
               union all
               select c.id from items c join sub on c.parent_id = sub.id where c.deleted_at is null
           )
           update items set deleted_at = now(), deletion_id = $3, updated_at = now()
           where id in (select id from sub)"#,
        inv,
        id,
        deletion_id
    )
    .execute(&mut **tx)
    .await?;
    let at = sqlx::query_scalar!(
        "select updated_at from items where inventory_id = $1 and id = $2",
        inv,
        id
    )
    .fetch_one(&mut **tx)
    .await?;
    Ok((deletion_id, at))
}

/// Restores `deletion` from `id` down, and reattaches `id` to its nearest live ancestor. The
/// caller holds the inventory's lock and, on a demo, counts afterwards (a restore adds items).
pub async fn restore_deletion(
    tx: &mut PgTransaction<'_>,
    inv: Uuid,
    id: Uuid,
    deletion: Uuid,
) -> AppResult<()> {
    sqlx::query!(
        r#"with recursive sub as (
               select id from items where id = $2 and inventory_id = $1
               union all
               select c.id from items c join sub on c.parent_id = sub.id where c.deletion_id = $3
           )
           update items set deleted_at = null, deletion_id = null, updated_at = now()
           where id in (select id from sub) and deletion_id = $3"#,
        inv,
        id,
        deletion
    )
    .execute(&mut **tx)
    .await?;
    // The parent may still be trashed under a different deletion, or gone entirely. The nearest
    // live ancestor is the parent itself whenever the parent is live (`nearest_live_ancestor`
    // starts at depth 1, so it never returns the restored row), and `null` when no ancestor
    // survives — so one unconditional lookup covers every case without a separate probe that
    // could find nothing. `is distinct from` keeps an unchanged parent from writing a row version.
    let new_parent = tree::nearest_live_ancestor(&mut **tx, inv, id).await?;
    sqlx::query!(
        "update items set parent_id = $3 where inventory_id = $1 and id = $2 and parent_id is distinct from $3",
        inv,
        id,
        new_parent
    )
    .execute(&mut **tx)
    .await?;
    Ok(())
}

/// The item as it is now, and whether it is live; `None` when this inventory has no such item.
pub async fn state_of(
    conn: &mut PgConnection,
    inv: Uuid,
    id: Uuid,
) -> AppResult<Option<(ItemState, bool)>> {
    let row = sqlx::query!(
        r#"select name as "name!", parent_id, quantity as "quantity!", tags as "tags!",
                  deletion_id, updated_at as "updated_at!", deleted_at is null as "live!"
             from items_view where inventory_id = $1 and id = $2"#,
        inv,
        id
    )
    .fetch_optional(&mut *conn)
    .await?;
    Ok(row.map(|r| {
        (
            ItemState {
                name: r.name,
                parent_id: r.parent_id,
                quantity: r.quantity,
                tags: r.tags,
                deletion_id: r.deletion_id,
                updated_at: r.updated_at,
            },
            r.live,
        )
    }))
}
