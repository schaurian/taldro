# Task 5: Members, invites, last-owner rules, account deletion

**Files:**
- Create: `api/src/inventories/members.rs`
- Modify: `api/src/inventories/invites.rs` (endpoints), `api/src/inventories/mod.rs` (routes), `api/src/auth/handlers.rs` (`delete_me`), `api/src/auth/mod.rs` (route), `api/tests/common/mod.rs` (`invite`, `register_with_invite`)
- Test: `api/tests/members.rs`, `api/tests/invites.rs`

**Interfaces:**
- Consumes: `Member<R>`, `CurrentUser`, `redeem`, `generate_code`, `summary`, `password::verify_async`.
- Produces: routes `GET /inventories/{inv}/members`, `PATCH|DELETE /inventories/{inv}/members/{user}`, `GET|POST /inventories/{inv}/invites`, `DELETE /inventories/{inv}/invites/{id}`, `GET /invites/{code}`, `POST /invites/{code}/accept`, `DELETE /me`. Helper `members::last_owner_guard`.

- [ ] **Step 1: Failing tests**

Append to `api/tests/common/mod.rs`:

```rust
pub async fn invite(app: &App, s: &Session, inventory_id: Uuid, role: &str) -> String {
    app.post(&format!("/inventories/{inventory_id}/invites"), &s.token, serde_json::json!({ "role": role }))
        .await
        .expect(StatusCode::CREATED)
        .json()["code"]
        .as_str()
        .unwrap()
        .to_owned()
}

pub async fn register_with_invite(app: &App, code: &str, email: &str) -> Session {
    let body = app
        .post_anon("/auth/register", serde_json::json!({
            "email": email, "password": "correct horse", "display_name": email, "invite_code": code
        }))
        .await
        .expect(StatusCode::CREATED)
        .json();
    Session {
        token: body["token"].as_str().unwrap().to_owned(),
        user_id: Uuid::parse_str(body["user"]["id"].as_str().unwrap()).unwrap(),
        inventory_id: Uuid::parse_str(body["inventory"]["id"].as_str().unwrap()).unwrap(),
    }
}
```

Create `api/tests/invites.rs`:

```rust
mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

#[sqlx::test]
async fn owner_creates_lists_and_revokes_invites(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let res = app.post(&format!("/inventories/{inv}/invites"), &s.token, json!({ "role": "editor", "expires_in_hours": 24, "max_uses": 3 }))
        .await.expect(StatusCode::CREATED);
    let created = res.json();
    assert_eq!(created["role"], "editor");
    assert_eq!(created["max_uses"], 3);
    assert_eq!(created["uses"], 0);
    assert!(created["expires_at"].is_string());
    assert_eq!(created["code"].as_str().unwrap().len(), 10);

    let list = app.get(&format!("/inventories/{inv}/invites"), &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(list.as_array().unwrap().len(), 1);

    let editor = direct_member(&pool, inv, "e@example.com", "editor").await;
    assert_eq!(app.get(&format!("/inventories/{inv}/invites"), &editor.token).await.status, StatusCode::FORBIDDEN);
    assert_eq!(app.post(&format!("/inventories/{inv}/invites"), &editor.token, json!({ "role": "viewer" })).await.status, StatusCode::FORBIDDEN);

    let id = created["id"].as_str().unwrap();
    app.delete(&format!("/inventories/{inv}/invites/{id}"), &s.token).await.expect(StatusCode::NO_CONTENT);
    assert_eq!(app.delete(&format!("/inventories/{inv}/invites/{id}"), &s.token).await.status, StatusCode::NOT_FOUND);
}

#[sqlx::test]
async fn invite_validation(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    for body in [json!({ "role": "admin" }), json!({ "role": "viewer", "expires_in_hours": 0 }), json!({ "role": "viewer", "max_uses": 1001 })] {
        let res = app.post(&format!("/inventories/{inv}/invites"), &s.token, body.clone()).await;
        assert!(res.status == StatusCode::UNPROCESSABLE_ENTITY || res.status == StatusCode::BAD_REQUEST, "{body}: {}", res.text());
    }
}

#[sqlx::test]
async fn preview_is_public_and_accept_is_idempotent(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let other_inv = create_inventory(&app, &s, "Garage").await;
    let code = invite(&app, &s, other_inv, "viewer").await;

    let preview = app.req("GET", &format!("/api/v1/invites/{code}"), None, None).await.expect(StatusCode::OK).json();
    assert_eq!(preview, json!({ "inventory_name": "Garage", "role": "viewer" }));
    assert_eq!(app.req("GET", "/api/v1/invites/NOPE000000", None, None).await.status, StatusCode::NOT_FOUND);

    let joiner = {
        let home_code = invite(&app, &s, s.inventory_id, "viewer").await;
        register_with_invite(&app, &home_code, "j@example.com").await
    };
    let res = app.post(&format!("/invites/{code}/accept"), &joiner.token, json!({})).await.expect(StatusCode::OK);
    assert_eq!(res.json()["id"], other_inv.to_string());
    assert_eq!(res.json()["role"], "viewer");
    app.post(&format!("/invites/{code}/accept"), &joiner.token, json!({})).await.expect(StatusCode::OK);
    let uses: i32 = sqlx::query_scalar("select uses from invites where code = $1").bind(&code).fetch_one(&pool).await.unwrap();
    assert_eq!(uses, 1);
    let list = app.get("/inventories", &joiner.token).await.json();
    assert_eq!(list.as_array().unwrap().len(), 2);
}

#[sqlx::test]
async fn expired_preview_and_accept_are_gone(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let code = invite(&app, &s, s.inventory_id, "viewer").await;
    sqlx::query("update invites set expires_at = now() - interval '1 minute' where code = $1").bind(&code).execute(&pool).await.unwrap();
    let res = app.req("GET", &format!("/api/v1/invites/{code}"), None, None).await;
    assert_eq!(res.status, StatusCode::GONE);
    let other = create_inventory(&app, &s, "X").await;
    let u = direct_member(&pool, other, "u@example.com", "owner").await;
    assert_eq!(app.post(&format!("/invites/{code}/accept"), &u.token, json!({})).await.status, StatusCode::GONE);
}
```

Create `api/tests/members.rs`:

```rust
mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

#[sqlx::test]
async fn members_are_listed_with_roles(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let v = direct_member(&pool, inv, "v@example.com", "viewer").await;
    let list = app.get(&format!("/inventories/{inv}/members"), &v.token).await.expect(StatusCode::OK).json();
    let list = list.as_array().unwrap();
    assert_eq!(list.len(), 2);
    let owner = list.iter().find(|m| m["role"] == "owner").unwrap();
    assert_eq!(owner["email"], "owner@example.com");
    assert_eq!(owner["user_id"], s.user_id.to_string());
    assert!(owner["joined_at"].is_string());
}

#[sqlx::test]
async fn owner_changes_roles_and_removes_members(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let v = direct_member(&pool, inv, "v@example.com", "viewer").await;
    let e = direct_member(&pool, inv, "e@example.com", "editor").await;

    let res = app.patch(&format!("/inventories/{inv}/members/{}", v.user_id), &s.token, json!({ "role": "editor" })).await.expect(StatusCode::OK);
    assert_eq!(res.json()["role"], "editor");
    assert_eq!(app.patch(&format!("/inventories/{inv}/members/{}", v.user_id), &e.token, json!({ "role": "owner" })).await.status, StatusCode::FORBIDDEN);
    assert_eq!(app.patch(&format!("/inventories/{inv}/members/{}", uuid::Uuid::now_v7()), &s.token, json!({ "role": "owner" })).await.status, StatusCode::NOT_FOUND);

    app.delete(&format!("/inventories/{inv}/members/{}", v.user_id), &s.token).await.expect(StatusCode::NO_CONTENT);
    assert_eq!(app.get(&format!("/inventories/{inv}"), &v.token).await.status, StatusCode::NOT_FOUND);
    assert_eq!(app.delete(&format!("/inventories/{inv}/members/{}", s.user_id), &e.token).await.status, StatusCode::FORBIDDEN);
}

#[sqlx::test]
async fn anyone_can_leave_except_the_last_owner(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let inv = s.inventory_id;
    let e = direct_member(&pool, inv, "e@example.com", "editor").await;
    app.delete(&format!("/inventories/{inv}/members/{}", e.user_id), &e.token).await.expect(StatusCode::NO_CONTENT);

    let res = app.delete(&format!("/inventories/{inv}/members/{}", s.user_id), &s.token).await;
    assert_eq!(res.status, StatusCode::CONFLICT);
    assert_eq!(res.code(), "last_owner");
    let res = app.patch(&format!("/inventories/{inv}/members/{}", s.user_id), &s.token, json!({ "role": "viewer" })).await;
    assert_eq!(res.status, StatusCode::CONFLICT);

    let o2 = direct_member(&pool, inv, "o2@example.com", "owner").await;
    app.delete(&format!("/inventories/{inv}/members/{}", s.user_id), &s.token).await.expect(StatusCode::NO_CONTENT);
    let res = app.patch(&format!("/inventories/{inv}/members/{}", o2.user_id), &o2.token, json!({ "role": "editor" })).await;
    assert_eq!(res.status, StatusCode::CONFLICT);
}

#[sqlx::test]
async fn delete_me_needs_password_and_refuses_last_owners(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let res = app.delete_with("/me", &s.token, json!({ "password": "wrong" })).await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED);
    let res = app.delete_with("/me", &s.token, json!({ "password": "correct horse" })).await;
    assert_eq!(res.status, StatusCode::CONFLICT);
    assert_eq!(res.code(), "last_owner");
    assert_eq!(res.json()["error"]["details"]["inventory_ids"][0], s.inventory_id.to_string());

    let o2 = direct_member(&pool, s.inventory_id, "o2@example.com", "owner").await;
    app.delete_with("/me", &s.token, json!({ "password": "correct horse" })).await.expect(StatusCode::NO_CONTENT);
    assert_eq!(app.get("/me", &s.token).await.status, StatusCode::UNAUTHORIZED);
    let members = app.get(&format!("/inventories/{}/members", s.inventory_id), &o2.token).await.json();
    assert_eq!(members.as_array().unwrap().len(), 1);
}
```

- [ ] **Step 2: Run to verify failure**

Run: `cargo test --test invites --test members`
Expected: compile errors for the missing helpers, then 404s.

- [ ] **Step 3: Members**

Create `api/src/inventories/members.rs`:

```rust
use axum::extract::State;
use axum::http::StatusCode;
use axum::Json;
use serde::{Deserialize, Serialize};
use sqlx::PgTransaction;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::AppState;
use crate::error::{AppError, AppJson, AppPath, AppResult};
use crate::inventories::extract::{Member, Owner, Viewer};
use crate::inventories::model::Role;

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct MemberDto {
    pub user_id: Uuid,
    pub email: String,
    pub display_name: String,
    pub role: Role,
    #[serde(with = "time::serde::rfc3339")]
    pub joined_at: OffsetDateTime,
}

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct RoleWrite {
    pub role: Role,
}

#[derive(Deserialize)]
pub struct MemberPath {
    pub inv: Uuid,
    pub user: Uuid,
}

/// Errors with `LastOwner` if `user_id` is the only owner of `inventory_id`.
pub async fn last_owner_guard(tx: &mut PgTransaction<'_>, inventory_id: Uuid, user_id: Uuid) -> AppResult<()> {
    let others = sqlx::query_scalar!(
        r#"select count(*) as "n!" from memberships where inventory_id = $1 and role = 'owner' and user_id <> $2"#,
        inventory_id,
        user_id
    )
    .fetch_one(&mut **tx)
    .await?;
    let is_owner = sqlx::query_scalar!(
        r#"select exists(select 1 from memberships where inventory_id = $1 and user_id = $2 and role = 'owner') as "e!""#,
        inventory_id,
        user_id
    )
    .fetch_one(&mut **tx)
    .await?;
    if is_owner && others == 0 {
        return Err(AppError::LastOwner { inventory_ids: vec![inventory_id] });
    }
    Ok(())
}

async fn fetch_member(exec: impl sqlx::PgExecutor<'_>, inventory_id: Uuid, user_id: Uuid) -> AppResult<MemberDto> {
    sqlx::query_as!(
        MemberDto,
        r#"select u.id as user_id, u.email, u.display_name, m.role as "role: Role", m.created_at as joined_at
           from memberships m join users u on u.id = m.user_id
           where m.inventory_id = $1 and m.user_id = $2"#,
        inventory_id,
        user_id
    )
    .fetch_optional(exec)
    .await?
    .ok_or(AppError::NotFound("member"))
}

#[utoipa::path(get, path = "/inventories/{inv}/members", tag = "members", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), responses((status = 200, body = Vec<MemberDto>)))]
pub async fn list_members(State(state): State<AppState>, m: Member<Viewer>) -> AppResult<Json<Vec<MemberDto>>> {
    let rows = sqlx::query_as!(
        MemberDto,
        r#"select u.id as user_id, u.email, u.display_name, m.role as "role: Role", m.created_at as joined_at
           from memberships m join users u on u.id = m.user_id
           where m.inventory_id = $1 order by m.created_at, u.email"#,
        m.inventory_id
    )
    .fetch_all(&state.pool)
    .await?;
    Ok(Json(rows))
}

#[utoipa::path(patch, path = "/inventories/{inv}/members/{user}", tag = "members", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("user" = Uuid, Path)), request_body = RoleWrite,
    responses((status = 200, body = MemberDto), (status = 404, body = crate::error::ErrorBody), (status = 409, body = crate::error::ErrorBody)))]
pub async fn update_member(
    State(state): State<AppState>,
    m: Member<Owner>,
    AppPath(p): AppPath<MemberPath>,
    AppJson(req): AppJson<RoleWrite>,
) -> AppResult<Json<MemberDto>> {
    let mut tx = state.pool.begin().await?;
    fetch_member(&mut *tx, m.inventory_id, p.user).await?;
    if req.role < Role::Owner {
        last_owner_guard(&mut tx, m.inventory_id, p.user).await?;
    }
    sqlx::query!(
        "update memberships set role = $3 where inventory_id = $1 and user_id = $2",
        m.inventory_id,
        p.user,
        req.role.as_str()
    )
    .execute(&mut *tx)
    .await?;
    let out = fetch_member(&mut *tx, m.inventory_id, p.user).await?;
    tx.commit().await?;
    Ok(Json(out))
}

#[utoipa::path(delete, path = "/inventories/{inv}/members/{user}", tag = "members", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("user" = Uuid, Path)),
    responses((status = 204), (status = 403, body = crate::error::ErrorBody), (status = 404, body = crate::error::ErrorBody), (status = 409, body = crate::error::ErrorBody)))]
pub async fn remove_member(
    State(state): State<AppState>,
    m: Member<Viewer>,
    AppPath(p): AppPath<MemberPath>,
) -> AppResult<StatusCode> {
    let leaving = p.user == m.user.id;
    if !leaving && m.role < Role::Owner {
        return Err(AppError::Forbidden);
    }
    let mut tx = state.pool.begin().await?;
    fetch_member(&mut *tx, m.inventory_id, p.user).await?;
    last_owner_guard(&mut tx, m.inventory_id, p.user).await?;
    sqlx::query!("delete from memberships where inventory_id = $1 and user_id = $2", m.inventory_id, p.user)
        .execute(&mut *tx)
        .await?;
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}
```

- [ ] **Step 4: Invite endpoints**

Append to `api/src/inventories/invites.rs`:

```rust
use axum::extract::State;
use axum::http::StatusCode;
use axum::Json;
use serde::{Deserialize, Serialize};

use crate::AppState;
use crate::auth::extract::CurrentUser;
use crate::error::{AppJson, AppPath};
use crate::inventories::extract::{Member, Owner};
use crate::validate::Validator;

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct InviteWrite {
    pub role: Role,
    /// 1 to 8760; omitted means the invite never expires.
    pub expires_in_hours: Option<i64>,
    /// 1 to 1000; omitted means unlimited.
    pub max_uses: Option<i32>,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct InviteDto {
    pub id: Uuid,
    pub code: String,
    pub role: Role,
    #[serde(with = "time::serde::rfc3339::option")]
    pub expires_at: Option<OffsetDateTime>,
    pub max_uses: Option<i32>,
    pub uses: i32,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct InvitePreview {
    pub inventory_name: String,
    pub role: Role,
}

#[derive(Deserialize)]
pub struct InvitePath {
    pub inv: Uuid,
    pub id: Uuid,
}

#[derive(Deserialize)]
pub struct CodePath {
    pub code: String,
}

#[utoipa::path(get, path = "/inventories/{inv}/invites", tag = "invites", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), responses((status = 200, body = Vec<InviteDto>)))]
pub async fn list_invites(State(state): State<AppState>, m: Member<Owner>) -> AppResult<Json<Vec<InviteDto>>> {
    let rows = sqlx::query_as!(
        InviteDto,
        r#"select id, code, role as "role: Role", expires_at, max_uses, uses, created_at
           from invites where inventory_id = $1 order by created_at"#,
        m.inventory_id
    )
    .fetch_all(&state.pool)
    .await?;
    Ok(Json(rows))
}

#[utoipa::path(post, path = "/inventories/{inv}/invites", tag = "invites", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), request_body = InviteWrite,
    responses((status = 201, body = InviteDto), (status = 422, body = crate::error::ErrorBody)))]
pub async fn create_invite(
    State(state): State<AppState>,
    m: Member<Owner>,
    AppJson(req): AppJson<InviteWrite>,
) -> AppResult<(StatusCode, Json<InviteDto>)> {
    let mut v = Validator::new();
    if let Some(h) = req.expires_in_hours {
        if !(1..=8760).contains(&h) {
            v.fail("expires_in_hours", "must be between 1 and 8760");
        }
    }
    if let Some(n) = req.max_uses {
        v.range_i32("max_uses", n, 1, 1000);
    }
    v.finish()?;
    let expires_at = req.expires_in_hours.map(|h| OffsetDateTime::now_utc() + time::Duration::hours(h));
    let id = Uuid::now_v7();
    let code = generate_code();
    let row = sqlx::query_as!(
        InviteDto,
        r#"insert into invites (id, inventory_id, code, role, created_by, expires_at, max_uses)
           values ($1, $2, $3, $4, $5, $6, $7)
           returning id, code, role as "role: Role", expires_at, max_uses, uses, created_at"#,
        id,
        m.inventory_id,
        code,
        req.role.as_str(),
        m.user.id,
        expires_at,
        req.max_uses
    )
    .fetch_one(&state.pool)
    .await?;
    Ok((StatusCode::CREATED, Json(row)))
}

#[utoipa::path(delete, path = "/inventories/{inv}/invites/{id}", tag = "invites", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)), responses((status = 204), (status = 404, body = crate::error::ErrorBody)))]
pub async fn revoke_invite(
    State(state): State<AppState>,
    m: Member<Owner>,
    AppPath(p): AppPath<InvitePath>,
) -> AppResult<StatusCode> {
    let deleted = sqlx::query!("delete from invites where id = $1 and inventory_id = $2", p.id, m.inventory_id)
        .execute(&state.pool)
        .await?;
    if deleted.rows_affected() == 0 {
        return Err(AppError::NotFound("invite"));
    }
    Ok(StatusCode::NO_CONTENT)
}

#[utoipa::path(get, path = "/invites/{code}", tag = "invites", params(("code" = String, Path)),
    responses((status = 200, body = InvitePreview), (status = 404, body = crate::error::ErrorBody), (status = 410, body = crate::error::ErrorBody)))]
pub async fn preview_invite(State(state): State<AppState>, AppPath(p): AppPath<CodePath>) -> AppResult<Json<InvitePreview>> {
    let code = p.code.trim().to_uppercase();
    let row = sqlx::query!(
        r#"select i.name as inventory_name, v.role as "role: Role", v.expires_at, v.max_uses, v.uses
           from invites v join inventories i on i.id = v.inventory_id where v.code = $1"#,
        code
    )
    .fetch_optional(&state.pool)
    .await?
    .ok_or(AppError::NotFound("invite"))?;
    let expired = row.expires_at.is_some_and(|e| e <= OffsetDateTime::now_utc());
    let exhausted = row.max_uses.is_some_and(|max| row.uses >= max);
    if expired || exhausted {
        return Err(AppError::InviteExpired);
    }
    Ok(Json(InvitePreview { inventory_name: row.inventory_name, role: row.role }))
}

#[utoipa::path(post, path = "/invites/{code}/accept", tag = "invites", security(("bearer" = [])), params(("code" = String, Path)),
    responses((status = 200, body = InventorySummary), (status = 404, body = crate::error::ErrorBody), (status = 410, body = crate::error::ErrorBody)))]
pub async fn accept_invite(
    State(state): State<AppState>,
    current: CurrentUser,
    AppPath(p): AppPath<CodePath>,
) -> AppResult<Json<InventorySummary>> {
    let code = p.code.trim().to_uppercase();
    let mut tx = state.pool.begin().await?;
    let out = redeem(&mut tx, &code, current.id).await?;
    tx.commit().await?;
    Ok(Json(out))
}
```

Update `api/src/inventories/mod.rs` to add `pub mod members;` and the routes:

```rust
pub fn routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .routes(routes!(handlers::list_inventories, handlers::create_inventory))
        .routes(routes!(handlers::get_inventory, handlers::update_inventory, handlers::delete_inventory))
        .routes(routes!(members::list_members))
        .routes(routes!(members::update_member, members::remove_member))
        .routes(routes!(invites::list_invites, invites::create_invite))
        .routes(routes!(invites::revoke_invite))
        .routes(routes!(invites::preview_invite))
        .routes(routes!(invites::accept_invite))
}
```

- [ ] **Step 5: Account deletion**

Append to `api/src/auth/handlers.rs`:

```rust
#[utoipa::path(delete, path = "/me", tag = "account", security(("bearer" = [])), request_body = DeleteMeRequest,
    responses((status = 204), (status = 401, body = crate::error::ErrorBody), (status = 409, body = crate::error::ErrorBody)))]
pub async fn delete_me(
    State(state): State<AppState>,
    current: CurrentUser,
    AppJson(req): AppJson<DeleteMeRequest>,
) -> AppResult<StatusCode> {
    let hash = sqlx::query_scalar!("select password_hash from users where id = $1", current.id)
        .fetch_one(&state.pool)
        .await?;
    if !password::verify_async(req.password, hash).await {
        return Err(AppError::InvalidCredentials);
    }
    let mut tx = state.pool.begin().await?;
    let sole_owner_of = sqlx::query_scalar!(
        r#"select m.inventory_id from memberships m
           where m.user_id = $1 and m.role = 'owner'
             and not exists (select 1 from memberships o where o.inventory_id = m.inventory_id and o.role = 'owner' and o.user_id <> $1)
           order by m.inventory_id"#,
        current.id
    )
    .fetch_all(&mut *tx)
    .await?;
    if !sole_owner_of.is_empty() {
        return Err(AppError::LastOwner { inventory_ids: sole_owner_of });
    }
    sqlx::query!("delete from users where id = $1", current.id).execute(&mut *tx).await?;
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}
```

In `api/src/auth/mod.rs` change the `/me` line to `.routes(routes!(handlers::me, handlers::update_me, handlers::delete_me))`.

- [ ] **Step 6: Run tests until green**

Run: `cargo sqlx prepare && cargo test`
Expected: all test binaries pass.

- [ ] **Step 7: Lint and commit**

Run: `cargo fmt --check && cargo clippy --all-targets -- -D warnings`

```bash
git add api/
git commit -m "feat(api): members, invites, last-owner rules, account deletion"
```
