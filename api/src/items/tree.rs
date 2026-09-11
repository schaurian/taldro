use sqlx::PgExecutor;
use uuid::Uuid;

use crate::error::AppResult;
use crate::items::model::PathEntry;

/// Ancestors of `item_id`, root first, parent last. Empty for a root item.
pub async fn ancestors(
    exec: impl PgExecutor<'_>,
    inventory_id: Uuid,
    item_id: Uuid,
) -> AppResult<Vec<PathEntry>> {
    let rows = sqlx::query_as!(
        PathEntry,
        r#"with recursive up as (
               select id, parent_id, name, 0 as depth from items where id = $2 and inventory_id = $1
               union all
               select p.id, p.parent_id, p.name, up.depth + 1 from items p join up on p.id = up.parent_id
           )
           select id as "id!", name as "name!" from up where depth > 0 order by depth desc"#,
        inventory_id,
        item_id
    )
    .fetch_all(exec)
    .await?;
    Ok(rows)
}

/// True when `candidate` is `ancestor` itself or somewhere below it.
pub async fn is_descendant(
    exec: impl PgExecutor<'_>,
    inventory_id: Uuid,
    ancestor: Uuid,
    candidate: Uuid,
) -> AppResult<bool> {
    let found = sqlx::query_scalar!(
        r#"with recursive down as (
               select id from items where id = $2 and inventory_id = $1
               union all
               select c.id from items c join down on c.parent_id = down.id
           )
           select exists(select 1 from down where id = $3) as "found!""#,
        inventory_id,
        ancestor,
        candidate
    )
    .fetch_one(exec)
    .await?;
    Ok(found)
}

/// The closest ancestor that is not trashed, or `None` if every ancestor is trashed or there are none.
pub async fn nearest_live_ancestor(
    exec: impl PgExecutor<'_>,
    inventory_id: Uuid,
    item_id: Uuid,
) -> AppResult<Option<Uuid>> {
    let id = sqlx::query_scalar!(
        r#"with recursive up as (
               select id, parent_id, deleted_at, 0 as depth from items where id = $2 and inventory_id = $1
               union all
               select p.id, p.parent_id, p.deleted_at, up.depth + 1 from items p join up on p.id = up.parent_id
           )
           select id as "id!" from up where depth > 0 and deleted_at is null order by depth limit 1"#,
        inventory_id,
        item_id
    )
    .fetch_optional(exec)
    .await?;
    Ok(id)
}
