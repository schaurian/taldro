use axum::Json;
use axum::extract::State;
use serde::{Deserialize, Serialize};

use crate::AppState;
use crate::auth::extract::CurrentUser;
use crate::db::begin_snapshot_read;
use crate::error::{AppError, AppPath, AppResult};
use crate::inventories::extract::{Member, Viewer};
use crate::inventories::model::{InventorySummary, summary};
use crate::items::model::ItemDto;
use crate::items::queries;

#[derive(Deserialize)]
pub struct TagPath {
    pub tag: String,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct LookupMatch {
    pub inventory: InventorySummary,
    pub item: ItemDto,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct LookupResponse {
    pub matches: Vec<LookupMatch>,
}

/// Item holding `tag` in this inventory, trashed or not. Clients percent-encode the tag.
#[utoipa::path(get, path = "/inventories/{inv}/lookup/{tag}", tag = "lookup", security(("bearer" = [])),
    params(("inv" = uuid::Uuid, Path), ("tag" = String, Path)),
    responses((status = 200, body = ItemDto), (status = 404, body = crate::error::ErrorBody)))]
pub async fn lookup_in_inventory(
    State(state): State<AppState>,
    m: Member<Viewer>,
    AppPath(p): AppPath<TagPath>,
) -> AppResult<Json<ItemDto>> {
    // Snapshot read: the tag row and the item it names are two statements about the same item, so
    // a purge committing between them must not turn "unknown tag" into "tag points at nothing" —
    // a 404 naming `item` for a request that was answerable when it arrived.
    let mut tx = begin_snapshot_read(&state.pool).await?;
    let item_id = sqlx::query_scalar!(
        "select item_id from item_tags where inventory_id = $1 and tag = $2",
        m.inventory_id,
        p.tag.trim()
    )
    .fetch_optional(&mut *tx)
    .await?
    .ok_or(AppError::NotFound("tag"))?;
    let item = queries::get_item(&mut *tx, m.inventory_id, item_id, true).await?;
    tx.commit().await?;
    Ok(Json(item))
}

/// Every item holding `tag` across the caller's inventories. An empty list is a 200.
#[utoipa::path(get, path = "/lookup/{tag}", tag = "lookup", security(("bearer" = [])),
    params(("tag" = String, Path)), responses((status = 200, body = LookupResponse)))]
pub async fn lookup_everywhere(
    State(state): State<AppState>,
    current: CurrentUser,
    AppPath(p): AppPath<TagPath>,
) -> AppResult<Json<LookupResponse>> {
    // Snapshot read: `hits`, the membership each one is justified by and the items themselves are
    // one statement per row. Without a pinned snapshot a membership revoked mid-loop makes
    // `summary` raise `NotFound("inventory")` and the whole lookup answers 404 instead of listing
    // the matches the caller still has.
    let mut tx = begin_snapshot_read(&state.pool).await?;
    let hits = sqlx::query!(
        r#"select t.inventory_id, t.item_id from item_tags t
           join memberships m on m.inventory_id = t.inventory_id and m.user_id = $1
           where t.tag = $2 order by t.inventory_id"#,
        current.id,
        p.tag.trim()
    )
    .fetch_all(&mut *tx)
    .await?;
    let mut matches = Vec::with_capacity(hits.len());
    for hit in hits {
        let inventory = summary(&mut *tx, hit.inventory_id, current.id).await?;
        let item = queries::get_item(&mut *tx, hit.inventory_id, hit.item_id, true).await?;
        matches.push(LookupMatch { inventory, item });
    }
    tx.commit().await?;
    Ok(Json(LookupResponse { matches }))
}
