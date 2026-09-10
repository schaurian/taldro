use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;
use serde::Deserialize;
use uuid::Uuid;

use crate::AppState;
use crate::auth::extract::CurrentUser;
use crate::error::{AppJson, AppResult};
use crate::inventories::extract::{Member, Owner, Viewer};
use crate::inventories::model::{InventorySummary, Role, summaries, summary};
use crate::validate::Validator;

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct InventoryWrite {
    pub name: String,
}

#[utoipa::path(get, path = "/inventories", tag = "inventories", security(("bearer" = [])),
    responses((status = 200, body = Vec<InventorySummary>)))]
pub async fn list_inventories(
    State(state): State<AppState>,
    current: CurrentUser,
) -> AppResult<Json<Vec<InventorySummary>>> {
    Ok(Json(summaries(&state.pool, current.id, None).await?))
}

#[utoipa::path(post, path = "/inventories", tag = "inventories", security(("bearer" = [])), request_body = InventoryWrite,
    responses((status = 201, body = InventorySummary), (status = 422, body = crate::error::ErrorBody)))]
pub async fn create_inventory(
    State(state): State<AppState>,
    current: CurrentUser,
    AppJson(req): AppJson<InventoryWrite>,
) -> AppResult<(StatusCode, Json<InventorySummary>)> {
    let mut v = Validator::new();
    let name = v.text("name", &req.name, 1, 100);
    v.finish()?;
    let id = Uuid::now_v7();
    let mut tx = state.pool.begin().await?;
    sqlx::query!(
        "insert into inventories (id, name) values ($1, $2)",
        id,
        name
    )
    .execute(&mut *tx)
    .await?;
    sqlx::query!(
        "insert into memberships (inventory_id, user_id, role) values ($1, $2, $3)",
        id,
        current.id,
        Role::Owner.as_str()
    )
    .execute(&mut *tx)
    .await?;
    let out = summary(&mut *tx, id, current.id).await?;
    tx.commit().await?;
    Ok((StatusCode::CREATED, Json(out)))
}

#[utoipa::path(get, path = "/inventories/{inv}", tag = "inventories", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), responses((status = 200, body = InventorySummary), (status = 404, body = crate::error::ErrorBody)))]
pub async fn get_inventory(
    State(state): State<AppState>,
    m: Member<Viewer>,
) -> AppResult<Json<InventorySummary>> {
    Ok(Json(summary(&state.pool, m.inventory_id, m.user.id).await?))
}

#[utoipa::path(patch, path = "/inventories/{inv}", tag = "inventories", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), request_body = InventoryWrite,
    responses((status = 200, body = InventorySummary), (status = 403, body = crate::error::ErrorBody), (status = 404, body = crate::error::ErrorBody)))]
pub async fn update_inventory(
    State(state): State<AppState>,
    m: Member<Owner>,
    AppJson(req): AppJson<InventoryWrite>,
) -> AppResult<Json<InventorySummary>> {
    let mut v = Validator::new();
    let name = v.text("name", &req.name, 1, 100);
    v.finish()?;
    // One transaction: the update takes the row lock, the read that builds the reply sees its own
    // write, and a competing writer or a concurrent delete waits for the commit instead of
    // slipping between the two statements.
    let mut tx = state.pool.begin().await?;
    sqlx::query!(
        "update inventories set name = $2, updated_at = now() where id = $1",
        m.inventory_id,
        name
    )
    .execute(&mut *tx)
    .await?;
    let out = summary(&mut *tx, m.inventory_id, m.user.id).await?;
    tx.commit().await?;
    Ok(Json(out))
}

#[utoipa::path(delete, path = "/inventories/{inv}", tag = "inventories", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), responses((status = 204), (status = 403, body = crate::error::ErrorBody), (status = 404, body = crate::error::ErrorBody)))]
pub async fn delete_inventory(
    State(state): State<AppState>,
    m: Member<Owner>,
) -> AppResult<StatusCode> {
    sqlx::query!("delete from inventories where id = $1", m.inventory_id)
        .execute(&state.pool)
        .await?;
    Ok(StatusCode::NO_CONTENT)
}
