# Task 4: Inventories and the role extractor

**Files:**
- Create: `api/src/inventories/extract.rs`, `api/src/inventories/handlers.rs`
- Modify: `api/src/inventories/mod.rs` (routes), `api/tests/common/mod.rs` (add `direct_member`, `create_inventory`)
- Test: `api/tests/inventories.rs`

**Interfaces:**
- Consumes: `CurrentUser`, `Role`, `InventorySummary`, `summary`, `AppPath`, `Validator`.
- Produces: `Member<R>`, `Viewer`, `Editor`, `Owner`, `InvPath`. Routes: `GET/POST /inventories`, `GET/PATCH/DELETE /inventories/{inv}`.

- [ ] **Step 1: Failing tests**

Append to `api/tests/common/mod.rs`:

```rust
/// Creates a user, a token and a membership directly in the database. Used until the invite
/// endpoints exist (Task 5) and afterwards wherever a test only needs "a user with role X".
pub async fn direct_member(pool: &PgPool, inventory_id: Uuid, email: &str, role: &str) -> Session {
    let user_id = Uuid::now_v7();
    let hash = taldro::auth::password::hash("correct horse").unwrap();
    sqlx::query("insert into users (id, email, password_hash, display_name) values ($1, $2, $3, $4)")
        .bind(user_id).bind(email).bind(hash).bind(email)
        .execute(pool).await.unwrap();
    sqlx::query("insert into memberships (inventory_id, user_id, role) values ($1, $2, $3)")
        .bind(inventory_id).bind(user_id).bind(role)
        .execute(pool).await.unwrap();
    let t = taldro::auth::token::generate();
    sqlx::query("insert into api_tokens (id, user_id, token_hash, name) values ($1, $2, $3, 'test')")
        .bind(Uuid::now_v7()).bind(user_id).bind(t.hash)
        .execute(pool).await.unwrap();
    Session { token: t.plain, user_id, inventory_id }
}

pub async fn create_inventory(app: &App, s: &Session, name: &str) -> Uuid {
    app.post("/inventories", &s.token, serde_json::json!({ "name": name }))
        .await
        .expect(StatusCode::CREATED)
        .id()
}
```

Create `api/tests/inventories.rs`:

```rust
mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

#[sqlx::test]
async fn list_shows_my_inventories_with_role_and_count(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let list = app.get("/inventories", &s.token).await.expect(StatusCode::OK).json();
    let list = list.as_array().unwrap();
    assert_eq!(list.len(), 1);
    assert_eq!(list[0]["name"], "Home");
    assert_eq!(list[0]["role"], "owner");
    assert_eq!(list[0]["item_count"], 0);

    let other = create_inventory(&app, &s, "Garage").await;
    let viewer = direct_member(&pool, other, "v@example.com", "viewer").await;
    let list = app.get("/inventories", &viewer.token).await.expect(StatusCode::OK).json();
    assert_eq!(list.as_array().unwrap().len(), 1);
    assert_eq!(list[0]["name"], "Garage");
    assert_eq!(list[0]["role"], "viewer");
}

#[sqlx::test]
async fn create_makes_the_caller_owner(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let res = app.post("/inventories", &s.token, json!({ "name": "  Garage " })).await.expect(StatusCode::CREATED);
    assert_eq!(res.json()["name"], "Garage");
    assert_eq!(res.json()["role"], "owner");
    let res = app.post("/inventories", &s.token, json!({ "name": "" })).await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
}

#[sqlx::test]
async fn non_members_get_404_and_low_roles_get_403(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let stranger = {
        let other = create_inventory(&app, &s, "Other").await;
        direct_member(&pool, other, "stranger@example.com", "owner").await
    };
    let res = app.get(&format!("/inventories/{inv}"), &stranger.token).await;
    assert_eq!(res.status, StatusCode::NOT_FOUND);
    assert_eq!(res.json()["error"]["details"]["resource"], "inventory");

    let editor = direct_member(&pool, inv, "e@example.com", "editor").await;
    app.get(&format!("/inventories/{inv}"), &editor.token).await.expect(StatusCode::OK);
    let res = app.patch(&format!("/inventories/{inv}"), &editor.token, json!({ "name": "X" })).await;
    assert_eq!(res.status, StatusCode::FORBIDDEN);
    assert_eq!(res.code(), "forbidden");
    let res = app.delete(&format!("/inventories/{inv}"), &editor.token).await;
    assert_eq!(res.status, StatusCode::FORBIDDEN);

    let res = app.get("/inventories/not-a-uuid", &s.token).await;
    assert_eq!(res.status, StatusCode::BAD_REQUEST);
}

#[sqlx::test]
async fn owner_can_rename_and_delete(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s, "Garage").await;
    let res = app.patch(&format!("/inventories/{inv}"), &s.token, json!({ "name": "Shed" })).await.expect(StatusCode::OK);
    assert_eq!(res.json()["name"], "Shed");
    let updated: String = res.json()["updated_at"].as_str().unwrap().to_owned();
    let created: String = res.json()["created_at"].as_str().unwrap().to_owned();
    assert!(updated >= created);

    app.delete(&format!("/inventories/{inv}"), &s.token).await.expect(StatusCode::NO_CONTENT);
    assert_eq!(app.get(&format!("/inventories/{inv}"), &s.token).await.status, StatusCode::NOT_FOUND);
    let n: i64 = sqlx::query_scalar("select count(*) from memberships where inventory_id = $1").bind(inv).fetch_one(&pool).await.unwrap();
    assert_eq!(n, 0);
}
```

- [ ] **Step 2: Run to verify failure**

Run: `cargo test --test inventories`
Expected: 404 for every inventory route.

- [ ] **Step 3: Member extractor**

Create `api/src/inventories/extract.rs`:

```rust
use axum::extract::FromRequestParts;
use axum::http::request::Parts;
use serde::Deserialize;
use std::marker::PhantomData;
use uuid::Uuid;

use crate::AppState;
use crate::auth::extract::CurrentUser;
use crate::error::{AppError, AppPath};
use crate::inventories::model::Role;

pub trait MinRole: Send + Sync + 'static {
    const MIN: Role;
}

pub struct Viewer;
pub struct Editor;
pub struct Owner;

impl MinRole for Viewer {
    const MIN: Role = Role::Viewer;
}
impl MinRole for Editor {
    const MIN: Role = Role::Editor;
}
impl MinRole for Owner {
    const MIN: Role = Role::Owner;
}

/// Path parameter shared by every inventory-scoped route. Extra path fields are ignored by serde,
/// so this deserialises from `/inventories/{inv}` and `/inventories/{inv}/items/{id}` alike.
#[derive(Deserialize)]
pub struct InvPath {
    pub inv: Uuid,
}

/// An authenticated member of the inventory in the path holding at least role `R`.
/// Non-members are told the inventory does not exist.
pub struct Member<R: MinRole> {
    pub user: CurrentUser,
    pub inventory_id: Uuid,
    pub role: Role,
    _min: PhantomData<R>,
}

impl<R: MinRole> FromRequestParts<AppState> for Member<R> {
    type Rejection = AppError;

    async fn from_request_parts(parts: &mut Parts, state: &AppState) -> Result<Self, AppError> {
        let user = CurrentUser::from_request_parts(parts, state).await?;
        let AppPath(InvPath { inv }) = AppPath::<InvPath>::from_request_parts(parts, state).await?;
        let role = sqlx::query_scalar!(
            r#"select role as "role: Role" from memberships where inventory_id = $1 and user_id = $2"#,
            inv,
            user.id
        )
        .fetch_optional(&state.pool)
        .await?
        .ok_or(AppError::NotFound("inventory"))?;
        if role < R::MIN {
            return Err(AppError::Forbidden);
        }
        Ok(Member { user, inventory_id: inv, role, _min: PhantomData })
    }
}
```

- [ ] **Step 4: Handlers**

Create `api/src/inventories/handlers.rs`:

```rust
use axum::extract::State;
use axum::http::StatusCode;
use axum::Json;
use serde::Deserialize;
use uuid::Uuid;

use crate::AppState;
use crate::auth::extract::CurrentUser;
use crate::error::{AppJson, AppResult};
use crate::inventories::extract::{Member, Owner, Viewer};
use crate::inventories::model::{InventorySummary, Role, summary};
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
    let rows = sqlx::query_as!(
        InventorySummary,
        r#"
        select i.id, i.name, m.role as "role: Role", i.created_at, i.updated_at,
               (select count(*) from items x where x.inventory_id = i.id and x.deleted_at is null) as "item_count!"
        from inventories i
        join memberships m on m.inventory_id = i.id
        where m.user_id = $1
        order by i.name, i.id
        "#,
        current.id
    )
    .fetch_all(&state.pool)
    .await?;
    Ok(Json(rows))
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
    sqlx::query!("insert into inventories (id, name) values ($1, $2)", id, name)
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
pub async fn get_inventory(State(state): State<AppState>, m: Member<Viewer>) -> AppResult<Json<InventorySummary>> {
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
    sqlx::query!("update inventories set name = $2, updated_at = now() where id = $1", m.inventory_id, name)
        .execute(&state.pool)
        .await?;
    Ok(Json(summary(&state.pool, m.inventory_id, m.user.id).await?))
}

#[utoipa::path(delete, path = "/inventories/{inv}", tag = "inventories", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), responses((status = 204), (status = 403, body = crate::error::ErrorBody), (status = 404, body = crate::error::ErrorBody)))]
pub async fn delete_inventory(State(state): State<AppState>, m: Member<Owner>) -> AppResult<StatusCode> {
    sqlx::query!("delete from inventories where id = $1", m.inventory_id)
        .execute(&state.pool)
        .await?;
    Ok(StatusCode::NO_CONTENT)
}
```

Update `api/src/inventories/mod.rs`:

```rust
pub mod extract;
pub mod handlers;
pub mod invites;
pub mod model;

use utoipa_axum::router::OpenApiRouter;
use utoipa_axum::routes;

use crate::AppState;

pub fn routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .routes(routes!(handlers::list_inventories, handlers::create_inventory))
        .routes(routes!(handlers::get_inventory, handlers::update_inventory, handlers::delete_inventory))
}
```

- [ ] **Step 5: Run tests until green**

Run: `cargo sqlx prepare && cargo test --test inventories --test auth`
Expected: all pass.

- [ ] **Step 6: Lint and commit**

Run: `cargo fmt --check && cargo clippy --all-targets -- -D warnings`

```bash
git add api/
git commit -m "feat(api): inventories with role-checked member extractor"
```
