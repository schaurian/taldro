# Task 3: Authentication and account

**Files:**
- Create: `api/src/auth/mod.rs`, `api/src/auth/password.rs`, `api/src/auth/token.rs`, `api/src/auth/extract.rs`, `api/src/auth/dto.rs`, `api/src/auth/handlers.rs`
- Create: `api/src/inventories/mod.rs`, `api/src/inventories/model.rs`, `api/src/inventories/invites.rs` (only `redeem` and `generate_code`; Task 5 adds the endpoints)
- Modify: `api/src/lib.rs` (`pub mod auth; pub mod inventories;`, wire `auth::routes()`)
- Modify: `api/tests/common/mod.rs` (add `bootstrap`)
- Test: `api/tests/auth.rs`

**Interfaces:**
- Consumes: `AppState`, `AppError`, `AppJson`, `AppPath`, `Validator`, `normalize_email`, harness.
- Produces: `CurrentUser`, `password::*`, `token::*`, `Role`, `InventorySummary`, `model::summary`, `invites::redeem`, `handlers::fetch_user`, `UserDto`, `TokenDto`. Routes: `POST /auth/register`, `POST /auth/login`, `POST /auth/logout`, `GET /me`, `PATCH /me`, `POST /me/password`, `GET /me/tokens`, `DELETE /me/tokens/{id}`. `DELETE /me` is Task 5.

- [ ] **Step 1: Failing tests**

Append to `api/tests/common/mod.rs`:

```rust
/// Registers the first user. The instance must be empty; the user becomes owner of `Home`.
pub async fn bootstrap(app: &App) -> Session {
    let res = app
        .post_anon("/auth/register", serde_json::json!({
            "email": "owner@example.com",
            "password": "correct horse",
            "display_name": "Owner",
            "token_name": "test"
        }))
        .await
        .expect(StatusCode::CREATED);
    let body = res.json();
    Session {
        token: body["token"].as_str().unwrap().to_owned(),
        user_id: Uuid::parse_str(body["user"]["id"].as_str().unwrap()).unwrap(),
        inventory_id: Uuid::parse_str(body["inventory"]["id"].as_str().unwrap()).unwrap(),
    }
}
```

Create `api/tests/auth.rs`:

```rust
mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use uuid::Uuid;

#[sqlx::test]
async fn first_registration_bootstraps_an_owner_with_a_home_inventory(pool: PgPool) {
    let app = App::new(pool);
    let res = app
        .post_anon("/auth/register", json!({
            "email": " First@Example.com ",
            "password": "correct horse",
            "display_name": "  First  "
        }))
        .await
        .expect(StatusCode::CREATED);
    let body = res.json();
    assert!(body["token"].as_str().unwrap().starts_with("tal_"));
    assert_eq!(body["token"].as_str().unwrap().len(), 47);
    assert_eq!(body["user"]["email"], "first@example.com");
    assert_eq!(body["user"]["display_name"], "First");
    assert_eq!(body["inventory"]["name"], "Home");
    assert_eq!(body["inventory"]["role"], "owner");
    assert_eq!(body["inventory"]["item_count"], 0);
}

#[sqlx::test]
async fn second_registration_needs_a_valid_invite(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;

    let res = app
        .post_anon("/auth/register", json!({
            "email": "b@example.com", "password": "correct horse", "display_name": "B"
        }))
        .await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
    assert_eq!(res.json()["error"]["details"][0]["field"], "invite_code");

    let res = app
        .post_anon("/auth/register", json!({
            "email": "b@example.com", "password": "correct horse", "display_name": "B",
            "invite_code": "NOPE123456"
        }))
        .await;
    assert_eq!(res.status, StatusCode::NOT_FOUND);
    assert_eq!(res.json()["error"]["details"]["resource"], "invite");

    // The invite endpoints arrive in Task 5; insert one directly.
    sqlx::query("insert into invites (id, inventory_id, code, role, created_by) values ($1, $2, 'ABCDEFGHJK', 'editor', $3)")
        .bind(Uuid::now_v7()).bind(s.inventory_id).bind(s.user_id)
        .execute(&pool).await.unwrap();
    let res = app
        .post_anon("/auth/register", json!({
            "email": "b@example.com", "password": "correct horse", "display_name": "B",
            "invite_code": " abcdefghjk "
        }))
        .await
        .expect(StatusCode::CREATED);
    assert_eq!(res.json()["inventory"]["id"], s.inventory_id.to_string());
    assert_eq!(res.json()["inventory"]["role"], "editor");
    let uses: i32 = sqlx::query_scalar("select uses from invites where code = 'ABCDEFGHJK'").fetch_one(&pool).await.unwrap();
    assert_eq!(uses, 1);
}

#[sqlx::test]
async fn expired_or_exhausted_invites_are_gone(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    sqlx::query("insert into invites (id, inventory_id, code, role, created_by, expires_at) values ($1, $2, 'EXPIRED000', 'viewer', $3, now() - interval '1 hour')")
        .bind(Uuid::now_v7()).bind(s.inventory_id).bind(s.user_id).execute(&pool).await.unwrap();
    sqlx::query("insert into invites (id, inventory_id, code, role, created_by, max_uses, uses) values ($1, $2, 'USEDUP0000', 'viewer', $3, 1, 1)")
        .bind(Uuid::now_v7()).bind(s.inventory_id).bind(s.user_id).execute(&pool).await.unwrap();
    for code in ["EXPIRED000", "USEDUP0000"] {
        let res = app.post_anon("/auth/register", json!({
            "email": format!("{code}@example.com"), "password": "correct horse", "display_name": "X", "invite_code": code
        })).await;
        assert_eq!(res.status, StatusCode::GONE, "{code}");
        assert_eq!(res.code(), "invite_expired");
    }
}

#[sqlx::test]
async fn registration_validates_every_field_at_once(pool: PgPool) {
    let app = App::new(pool);
    let res = app
        .post_anon("/auth/register", json!({ "email": "nope", "password": "short", "display_name": "" }))
        .await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
    let fields: Vec<String> = res.json()["error"]["details"].as_array().unwrap().iter().map(|d| d["field"].as_str().unwrap().to_owned()).collect();
    assert_eq!(fields, ["email", "display_name", "password"]);
}

#[sqlx::test]
async fn duplicate_email_conflicts(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    sqlx::query("insert into invites (id, inventory_id, code, role, created_by) values ($1, $2, 'DUPE000000', 'viewer', $3)")
        .bind(Uuid::now_v7()).bind(s.inventory_id).bind(s.user_id).execute(&pool).await.unwrap();
    let res = app.post_anon("/auth/register", json!({
        "email": "OWNER@example.com", "password": "correct horse", "display_name": "Dup", "invite_code": "DUPE000000"
    })).await;
    assert_eq!(res.status, StatusCode::CONFLICT);
    assert_eq!(res.code(), "email_taken");
}

#[sqlx::test]
async fn login_issues_a_new_token_and_rejects_bad_credentials(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let res = app
        .post_anon("/auth/login", json!({ "email": "owner@example.com", "password": "correct horse", "token_name": "phone" }))
        .await
        .expect(StatusCode::OK);
    let token = res.json()["token"].as_str().unwrap().to_owned();
    assert_ne!(token, s.token);
    app.get("/me", &token).await.expect(StatusCode::OK);

    for (email, password) in [("owner@example.com", "wrong"), ("nobody@example.com", "correct horse")] {
        let res = app.post_anon("/auth/login", json!({ "email": email, "password": password, "token_name": "x" })).await;
        assert_eq!(res.status, StatusCode::UNAUTHORIZED);
        assert_eq!(res.code(), "invalid_credentials");
    }
}

#[sqlx::test]
async fn me_requires_a_valid_bearer_token(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let me = app.get("/me", &s.token).await.expect(StatusCode::OK).json();
    assert_eq!(me["email"], "owner@example.com");
    assert_eq!(me["id"], s.user_id.to_string());

    let res = app.req("GET", "/api/v1/me", None, None).await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED);
    assert_eq!(res.code(), "unauthorized");
    let res = app.get("/me", "tal_definitelynotatoken").await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED);
    let res = app.req("GET", "/api/v1/me", Some("Basic abc"), None).await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED);
}

#[sqlx::test]
async fn patch_me_changes_display_name(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let me = app.patch("/me", &s.token, json!({ "display_name": " New Name " })).await.expect(StatusCode::OK).json();
    assert_eq!(me["display_name"], "New Name");
    let res = app.patch("/me", &s.token, json!({ "display_name": "" })).await;
    assert_eq!(res.status, StatusCode::UNPROCESSABLE_ENTITY);
}

#[sqlx::test]
async fn logout_revokes_only_the_current_token(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let other = app.post_anon("/auth/login", json!({ "email": "owner@example.com", "password": "correct horse", "token_name": "other" }))
        .await.json()["token"].as_str().unwrap().to_owned();
    app.post("/auth/logout", &s.token, json!({})).await.expect(StatusCode::NO_CONTENT);
    assert_eq!(app.get("/me", &s.token).await.status, StatusCode::UNAUTHORIZED);
    app.get("/me", &other).await.expect(StatusCode::OK);
}

#[sqlx::test]
async fn tokens_can_be_listed_and_revoked(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let other = app.post_anon("/auth/login", json!({ "email": "owner@example.com", "password": "correct horse", "token_name": "tablet" }))
        .await.json()["token"].as_str().unwrap().to_owned();
    let list = app.get("/me/tokens", &s.token).await.expect(StatusCode::OK).json();
    let tokens = list.as_array().unwrap();
    assert_eq!(tokens.len(), 2);
    let current = tokens.iter().find(|t| t["current"] == true).unwrap();
    assert_eq!(current["name"], "test");
    let tablet = tokens.iter().find(|t| t["name"] == "tablet").unwrap();
    assert_eq!(tablet["current"], false);
    assert!(tablet["last_used_at"].is_null());
    let tablet_id = tablet["id"].as_str().unwrap();

    app.delete(&format!("/me/tokens/{tablet_id}"), &s.token).await.expect(StatusCode::NO_CONTENT);
    assert_eq!(app.get("/me", &other).await.status, StatusCode::UNAUTHORIZED);
    let res = app.delete(&format!("/me/tokens/{tablet_id}"), &s.token).await;
    assert_eq!(res.status, StatusCode::NOT_FOUND);
    let res = app.delete("/me/tokens/not-a-uuid", &s.token).await;
    assert_eq!(res.status, StatusCode::BAD_REQUEST);
}

#[sqlx::test]
async fn using_a_token_records_last_used_at_once_per_five_minutes(pool: PgPool) {
    let app = App::new(pool.clone());
    let s = bootstrap(&app).await;
    let before: Option<time::OffsetDateTime> = sqlx::query_scalar("select last_used_at from api_tokens").fetch_one(&pool).await.unwrap();
    assert!(before.is_none(), "registration must not count as a use");
    app.get("/me", &s.token).await.expect(StatusCode::OK);
    let first: Option<time::OffsetDateTime> = sqlx::query_scalar("select last_used_at from api_tokens").fetch_one(&pool).await.unwrap();
    assert!(first.is_some());
    app.get("/me", &s.token).await.expect(StatusCode::OK);
    let second: Option<time::OffsetDateTime> = sqlx::query_scalar("select last_used_at from api_tokens").fetch_one(&pool).await.unwrap();
    assert_eq!(first, second, "a second use within five minutes must not write");
}

#[sqlx::test]
async fn changing_the_password_revokes_other_tokens(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let other = app.post_anon("/auth/login", json!({ "email": "owner@example.com", "password": "correct horse", "token_name": "other" }))
        .await.json()["token"].as_str().unwrap().to_owned();

    let res = app.post("/me/password", &s.token, json!({ "current_password": "wrong", "new_password": "new password 1" })).await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED);
    assert_eq!(res.code(), "invalid_credentials");

    app.post("/me/password", &s.token, json!({ "current_password": "correct horse", "new_password": "new password 1" }))
        .await.expect(StatusCode::NO_CONTENT);
    app.get("/me", &s.token).await.expect(StatusCode::OK);
    assert_eq!(app.get("/me", &other).await.status, StatusCode::UNAUTHORIZED);
    app.post_anon("/auth/login", json!({ "email": "owner@example.com", "password": "new password 1", "token_name": "x" }))
        .await.expect(StatusCode::OK);
    let res = app.post_anon("/auth/login", json!({ "email": "owner@example.com", "password": "correct horse", "token_name": "x" })).await;
    assert_eq!(res.status, StatusCode::UNAUTHORIZED);
}
```

Add `time = { version = "0.3", features = ["serde-well-known", "macros"] }` is already a dependency; nothing to add.

- [ ] **Step 2: Run to verify failure**

Run: `cargo test --test auth`
Expected: compile error, `bootstrap` posts to a route that does not exist. After creating empty modules it fails with 404s.

- [ ] **Step 3: Passwords and tokens**

Create `api/src/auth/password.rs`:

```rust
use argon2::password_hash::rand_core::OsRng;
use argon2::password_hash::SaltString;
use argon2::{Argon2, PasswordHash, PasswordHasher, PasswordVerifier};
use std::sync::LazyLock;

use crate::error::{AppError, AppResult};

pub fn hash(password: &str) -> AppResult<String> {
    let salt = SaltString::generate(&mut OsRng);
    Argon2::default()
        .hash_password(password.as_bytes(), &salt)
        .map(|h| h.to_string())
        .map_err(|e| AppError::Internal(anyhow::anyhow!("hashing password: {e}")))
}

pub fn verify(password: &str, hash: &str) -> bool {
    let Ok(parsed) = PasswordHash::new(hash) else {
        return false;
    };
    Argon2::default().verify_password(password.as_bytes(), &parsed).is_ok()
}

/// A real hash verified against when the email is unknown, so login takes the same time either way.
pub static DUMMY_HASH: LazyLock<String> =
    LazyLock::new(|| hash("dummy-password-for-constant-time").expect("hashing a constant"));

pub async fn hash_async(password: String) -> AppResult<String> {
    tokio::task::spawn_blocking(move || hash(&password))
        .await
        .map_err(|e| AppError::Internal(e.into()))?
}

pub async fn verify_async(password: String, hash: String) -> bool {
    tokio::task::spawn_blocking(move || verify(&password, &hash))
        .await
        .unwrap_or(false)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn roundtrip_and_rejections() {
        let h = hash("hunter22").unwrap();
        assert!(h.starts_with("$argon2id$"));
        assert!(verify("hunter22", &h));
        assert!(!verify("hunter23", &h));
        assert!(!verify("hunter22", "not a hash"));
        assert!(!verify("anything", &DUMMY_HASH));
    }
}
```

Create `api/src/auth/token.rs`:

```rust
use base64::Engine;
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use rand::RngCore;
use sha2::{Digest, Sha256};

pub const PREFIX: &str = "tal_";

pub struct NewToken {
    pub plain: String,
    pub hash: Vec<u8>,
}

pub fn generate() -> NewToken {
    let mut bytes = [0u8; 32];
    rand::rngs::OsRng.fill_bytes(&mut bytes);
    let plain = format!("{PREFIX}{}", URL_SAFE_NO_PAD.encode(bytes));
    let hash = hash_of(&plain);
    NewToken { plain, hash }
}

pub fn hash_of(plain: &str) -> Vec<u8> {
    Sha256::digest(plain.as_bytes()).to_vec()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn shape_uniqueness_and_hash() {
        let a = generate();
        let b = generate();
        assert!(a.plain.starts_with(PREFIX));
        assert_eq!(a.plain.len(), 47);
        assert_ne!(a.plain, b.plain);
        assert_eq!(a.hash.len(), 32);
        assert_eq!(a.hash, hash_of(&a.plain));
        assert_ne!(a.hash, b.hash);
    }
}
```

- [ ] **Step 4: CurrentUser extractor**

Create `api/src/auth/extract.rs`:

```rust
use axum::extract::FromRequestParts;
use axum::http::header::AUTHORIZATION;
use axum::http::request::Parts;
use uuid::Uuid;

use crate::AppState;
use crate::auth::token;
use crate::error::AppError;

#[derive(Clone, Debug)]
pub struct CurrentUser {
    pub id: Uuid,
    pub token_id: Uuid,
}

impl FromRequestParts<AppState> for CurrentUser {
    type Rejection = AppError;

    async fn from_request_parts(parts: &mut Parts, state: &AppState) -> Result<Self, AppError> {
        if let Some(cached) = parts.extensions.get::<CurrentUser>() {
            return Ok(cached.clone());
        }
        let header = parts
            .headers
            .get(AUTHORIZATION)
            .and_then(|v| v.to_str().ok())
            .ok_or(AppError::Unauthorized)?;
        let plain = header.strip_prefix("Bearer ").map(str::trim).ok_or(AppError::Unauthorized)?;
        if !plain.starts_with(token::PREFIX) {
            return Err(AppError::Unauthorized);
        }
        let hash = token::hash_of(plain);
        // One round trip: read the token and, when its last use is older than five minutes
        // or unset, stamp it. The data-modifying CTE runs even though nothing selects from it.
        let row = sqlx::query!(
            r#"
            with found as (
                select id, user_id, last_used_at from api_tokens where token_hash = $1
            ),
            touched as (
                update api_tokens set last_used_at = now()
                where id = (select id from found)
                  and (last_used_at is null or last_used_at < now() - interval '5 minutes')
            )
            select id, user_id from found
            "#,
            hash
        )
        .fetch_optional(&state.pool)
        .await?
        .ok_or(AppError::Unauthorized)?;
        let user = CurrentUser { id: row.user_id, token_id: row.id };
        tracing::Span::current().record("user_id", tracing::field::display(user.id));
        parts.extensions.insert(user.clone());
        Ok(user)
    }
}
```

- [ ] **Step 5: Role, inventory summary, invite redemption**

Create `api/src/inventories/mod.rs`:

```rust
pub mod invites;
pub mod model;

use utoipa_axum::router::OpenApiRouter;

use crate::AppState;

pub fn routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
}
```

Create `api/src/inventories/model.rs`:

```rust
use serde::{Deserialize, Serialize};
use sqlx::PgExecutor;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::error::{AppError, AppResult};

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize, sqlx::Type, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
#[sqlx(rename_all = "lowercase")]
pub enum Role {
    Viewer,
    Editor,
    Owner,
}

impl Role {
    pub fn as_str(self) -> &'static str {
        match self {
            Role::Viewer => "viewer",
            Role::Editor => "editor",
            Role::Owner => "owner",
        }
    }
}

#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct InventorySummary {
    pub id: Uuid,
    pub name: String,
    pub role: Role,
    pub item_count: i64,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    pub updated_at: OffsetDateTime,
}

/// The inventory as seen by one member. `NotFound("inventory")` when the user is not a member.
pub async fn summary(exec: impl PgExecutor<'_>, inventory_id: Uuid, user_id: Uuid) -> AppResult<InventorySummary> {
    sqlx::query_as!(
        InventorySummary,
        r#"
        select i.id, i.name, m.role as "role: Role", i.created_at, i.updated_at,
               (select count(*) from items x where x.inventory_id = i.id and x.deleted_at is null) as "item_count!"
        from inventories i
        join memberships m on m.inventory_id = i.id and m.user_id = $2
        where i.id = $1
        "#,
        inventory_id,
        user_id
    )
    .fetch_optional(exec)
    .await?
    .ok_or(AppError::NotFound("inventory"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn roles_are_ordered() {
        assert!(Role::Viewer < Role::Editor);
        assert!(Role::Editor < Role::Owner);
        assert_eq!(serde_json::to_string(&Role::Owner).unwrap(), "\"owner\"");
    }
}
```

Create `api/src/inventories/invites.rs`:

```rust
use rand::Rng;
use sqlx::PgTransaction;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::error::{AppError, AppResult};
use crate::inventories::model::{InventorySummary, Role, summary};

/// No I, O, 0, 1: codes are read aloud and typed.
const ALPHABET: &[u8] = b"ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
pub const CODE_LEN: usize = 10;

pub fn generate_code() -> String {
    let mut rng = rand::thread_rng();
    (0..CODE_LEN)
        .map(|_| ALPHABET[rng.gen_range(0..ALPHABET.len())] as char)
        .collect()
}

/// Joins `user_id` to the invite's inventory. Idempotent: an existing member keeps their role and
/// the use counter is not incremented. Locks the invite row so a use cap cannot be overrun.
pub async fn redeem(tx: &mut PgTransaction<'_>, code: &str, user_id: Uuid) -> AppResult<InventorySummary> {
    let invite = sqlx::query!(
        r#"select id, inventory_id, role as "role: Role", expires_at, max_uses, uses
           from invites where code = $1 for update"#,
        code
    )
    .fetch_optional(&mut **tx)
    .await?
    .ok_or(AppError::NotFound("invite"))?;

    let expired = invite.expires_at.is_some_and(|e| e <= OffsetDateTime::now_utc());
    let exhausted = invite.max_uses.is_some_and(|max| invite.uses >= max);
    if expired || exhausted {
        return Err(AppError::InviteExpired);
    }

    let inserted = sqlx::query!(
        "insert into memberships (inventory_id, user_id, role) values ($1, $2, $3) on conflict do nothing",
        invite.inventory_id,
        user_id,
        invite.role.as_str()
    )
    .execute(&mut **tx)
    .await?;
    if inserted.rows_affected() == 1 {
        sqlx::query!("update invites set uses = uses + 1 where id = $1", invite.id)
            .execute(&mut **tx)
            .await?;
    }
    summary(&mut **tx, invite.inventory_id, user_id).await
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn codes_use_the_unambiguous_alphabet() {
        let code = generate_code();
        assert_eq!(code.len(), CODE_LEN);
        assert!(code.bytes().all(|b| ALPHABET.contains(&b)));
        assert_ne!(code, generate_code());
    }
}
```

- [ ] **Step 6: DTOs and handlers**

Create `api/src/auth/dto.rs`:

```rust
use serde::{Deserialize, Serialize};
use time::OffsetDateTime;
use uuid::Uuid;

use crate::inventories::model::InventorySummary;

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct RegisterRequest {
    pub email: String,
    pub password: String,
    pub display_name: String,
    /// Required unless this is the very first user of the instance.
    pub invite_code: Option<String>,
    /// Name for the token issued with the account, e.g. the device. Defaults to "first login".
    pub token_name: Option<String>,
}

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct LoginRequest {
    pub email: String,
    pub password: String,
    pub token_name: String,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct UserDto {
    pub id: Uuid,
    pub email: String,
    pub display_name: String,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct AuthResponse {
    pub token: String,
    pub user: UserDto,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct RegisterResponse {
    pub token: String,
    pub user: UserDto,
    pub inventory: InventorySummary,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct TokenDto {
    pub id: Uuid,
    pub name: String,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339::option")]
    pub last_used_at: Option<OffsetDateTime>,
    pub current: bool,
}

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct UpdateMeRequest {
    pub display_name: String,
}

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct ChangePasswordRequest {
    pub current_password: String,
    pub new_password: String,
}

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct DeleteMeRequest {
    pub password: String,
}
```

Create `api/src/auth/handlers.rs`:

```rust
use axum::extract::State;
use axum::http::StatusCode;
use axum::Json;
use serde::Deserialize;
use sqlx::{PgExecutor, PgTransaction};
use uuid::Uuid;

use crate::AppState;
use crate::auth::dto::*;
use crate::auth::extract::CurrentUser;
use crate::auth::{password, token};
use crate::error::{AppError, AppJson, AppPath, AppResult};
use crate::inventories::invites;
use crate::inventories::model::{InventorySummary, Role, summary};
use crate::validate::{Validator, normalize_email};

const PASSWORD_MIN: usize = 8;
const PASSWORD_MAX: usize = 128;

fn check_password(v: &mut Validator, field: &str, password: &str) {
    let n = password.chars().count();
    if !(PASSWORD_MIN..=PASSWORD_MAX).contains(&n) {
        v.fail(field, &format!("must be {PASSWORD_MIN} to {PASSWORD_MAX} characters"));
    }
}

pub async fn fetch_user(exec: impl PgExecutor<'_>, user_id: Uuid) -> AppResult<UserDto> {
    sqlx::query_as!(
        UserDto,
        "select id, email, display_name, created_at from users where id = $1",
        user_id
    )
    .fetch_optional(exec)
    .await?
    .ok_or(AppError::NotFound("user"))
}

async fn issue_token(tx: &mut PgTransaction<'_>, user_id: Uuid, name: &str) -> AppResult<String> {
    let t = token::generate();
    sqlx::query!(
        "insert into api_tokens (id, user_id, token_hash, name) values ($1, $2, $3, $4)",
        Uuid::now_v7(),
        user_id,
        t.hash,
        name
    )
    .execute(&mut **tx)
    .await?;
    Ok(t.plain)
}

async fn create_home(tx: &mut PgTransaction<'_>, user_id: Uuid) -> AppResult<InventorySummary> {
    let inventory_id = Uuid::now_v7();
    sqlx::query!("insert into inventories (id, name) values ($1, 'Home')", inventory_id)
        .execute(&mut **tx)
        .await?;
    sqlx::query!(
        "insert into memberships (inventory_id, user_id, role) values ($1, $2, $3)",
        inventory_id,
        user_id,
        Role::Owner.as_str()
    )
    .execute(&mut **tx)
    .await?;
    summary(&mut **tx, inventory_id, user_id).await
}

#[utoipa::path(post, path = "/auth/register", tag = "auth", request_body = RegisterRequest,
    responses((status = 201, body = RegisterResponse), (status = 404, body = crate::error::ErrorBody),
              (status = 409, body = crate::error::ErrorBody), (status = 410, body = crate::error::ErrorBody),
              (status = 422, body = crate::error::ErrorBody)))]
pub async fn register(
    State(state): State<AppState>,
    AppJson(req): AppJson<RegisterRequest>,
) -> AppResult<(StatusCode, Json<RegisterResponse>)> {
    let mut v = Validator::new();
    let email = match normalize_email(&req.email) {
        Ok(e) => e,
        Err(msg) => {
            v.fail("email", msg);
            String::new()
        }
    };
    let display_name = v.text("display_name", &req.display_name, 1, 100);
    check_password(&mut v, "password", &req.password);
    let token_name = v.text("token_name", req.token_name.as_deref().unwrap_or("first login"), 1, 100);
    let invite_code = req.invite_code.as_deref().map(|c| c.trim().to_uppercase()).filter(|c| !c.is_empty());
    v.finish()?;

    let password_hash = password::hash_async(req.password).await?;
    let mut tx = state.pool.begin().await?;
    // Serialises registrations so two first users cannot both bootstrap.
    sqlx::query!("select pg_advisory_xact_lock(1)").execute(&mut *tx).await?;
    let existing_users = sqlx::query_scalar!(r#"select count(*) as "n!" from users"#)
        .fetch_one(&mut *tx)
        .await?;
    let user_id = Uuid::now_v7();
    let inserted = sqlx::query!(
        "insert into users (id, email, password_hash, display_name) values ($1, $2, $3, $4) on conflict (email) do nothing",
        user_id,
        email,
        password_hash,
        display_name
    )
    .execute(&mut *tx)
    .await?;
    if inserted.rows_affected() == 0 {
        return Err(AppError::EmailTaken);
    }
    let inventory = if existing_users == 0 {
        create_home(&mut tx, user_id).await?
    } else {
        let code = invite_code.ok_or_else(|| AppError::field("invite_code", "is required"))?;
        invites::redeem(&mut tx, &code, user_id).await?
    };
    let plain = issue_token(&mut tx, user_id, &token_name).await?;
    let user = fetch_user(&mut *tx, user_id).await?;
    tx.commit().await?;
    Ok((StatusCode::CREATED, Json(RegisterResponse { token: plain, user, inventory })))
}

#[utoipa::path(post, path = "/auth/login", tag = "auth", request_body = LoginRequest,
    responses((status = 200, body = AuthResponse), (status = 401, body = crate::error::ErrorBody),
              (status = 422, body = crate::error::ErrorBody)))]
pub async fn login(
    State(state): State<AppState>,
    AppJson(req): AppJson<LoginRequest>,
) -> AppResult<Json<AuthResponse>> {
    let mut v = Validator::new();
    let token_name = v.text("token_name", &req.token_name, 1, 100);
    v.finish()?;

    let email = normalize_email(&req.email).unwrap_or_default();
    let row = sqlx::query!("select id, password_hash from users where email = $1", email)
        .fetch_optional(&state.pool)
        .await?;
    let (user_id, hash) = match row {
        Some(r) => (Some(r.id), r.password_hash),
        None => (None, password::DUMMY_HASH.clone()),
    };
    let ok = password::verify_async(req.password, hash).await;
    let Some(user_id) = user_id.filter(|_| ok) else {
        return Err(AppError::InvalidCredentials);
    };

    let mut tx = state.pool.begin().await?;
    let plain = issue_token(&mut tx, user_id, &token_name).await?;
    let user = fetch_user(&mut *tx, user_id).await?;
    tx.commit().await?;
    Ok(Json(AuthResponse { token: plain, user }))
}

#[utoipa::path(post, path = "/auth/logout", tag = "auth", security(("bearer" = [])),
    responses((status = 204), (status = 401, body = crate::error::ErrorBody)))]
pub async fn logout(State(state): State<AppState>, current: CurrentUser) -> AppResult<StatusCode> {
    sqlx::query!("delete from api_tokens where id = $1", current.token_id)
        .execute(&state.pool)
        .await?;
    Ok(StatusCode::NO_CONTENT)
}

#[utoipa::path(get, path = "/me", tag = "account", security(("bearer" = [])),
    responses((status = 200, body = UserDto), (status = 401, body = crate::error::ErrorBody)))]
pub async fn me(State(state): State<AppState>, current: CurrentUser) -> AppResult<Json<UserDto>> {
    Ok(Json(fetch_user(&state.pool, current.id).await?))
}

#[utoipa::path(patch, path = "/me", tag = "account", security(("bearer" = [])), request_body = UpdateMeRequest,
    responses((status = 200, body = UserDto), (status = 422, body = crate::error::ErrorBody)))]
pub async fn update_me(
    State(state): State<AppState>,
    current: CurrentUser,
    AppJson(req): AppJson<UpdateMeRequest>,
) -> AppResult<Json<UserDto>> {
    let mut v = Validator::new();
    let display_name = v.text("display_name", &req.display_name, 1, 100);
    v.finish()?;
    sqlx::query!(
        "update users set display_name = $2, updated_at = now() where id = $1",
        current.id,
        display_name
    )
    .execute(&state.pool)
    .await?;
    Ok(Json(fetch_user(&state.pool, current.id).await?))
}

#[utoipa::path(post, path = "/me/password", tag = "account", security(("bearer" = [])), request_body = ChangePasswordRequest,
    responses((status = 204), (status = 401, body = crate::error::ErrorBody), (status = 422, body = crate::error::ErrorBody)))]
pub async fn change_password(
    State(state): State<AppState>,
    current: CurrentUser,
    AppJson(req): AppJson<ChangePasswordRequest>,
) -> AppResult<StatusCode> {
    let mut v = Validator::new();
    check_password(&mut v, "new_password", &req.new_password);
    v.finish()?;
    let hash = sqlx::query_scalar!("select password_hash from users where id = $1", current.id)
        .fetch_one(&state.pool)
        .await?;
    if !password::verify_async(req.current_password, hash).await {
        return Err(AppError::InvalidCredentials);
    }
    let new_hash = password::hash_async(req.new_password).await?;
    let mut tx = state.pool.begin().await?;
    sqlx::query!("update users set password_hash = $2, updated_at = now() where id = $1", current.id, new_hash)
        .execute(&mut *tx)
        .await?;
    sqlx::query!("delete from api_tokens where user_id = $1 and id <> $2", current.id, current.token_id)
        .execute(&mut *tx)
        .await?;
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}

#[utoipa::path(get, path = "/me/tokens", tag = "account", security(("bearer" = [])),
    responses((status = 200, body = Vec<TokenDto>)))]
pub async fn list_tokens(State(state): State<AppState>, current: CurrentUser) -> AppResult<Json<Vec<TokenDto>>> {
    let rows = sqlx::query!(
        "select id, name, created_at, last_used_at from api_tokens where user_id = $1 order by created_at",
        current.id
    )
    .fetch_all(&state.pool)
    .await?;
    Ok(Json(
        rows.into_iter()
            .map(|r| TokenDto {
                current: r.id == current.token_id,
                id: r.id,
                name: r.name,
                created_at: r.created_at,
                last_used_at: r.last_used_at,
            })
            .collect(),
    ))
}

#[derive(Deserialize)]
pub struct TokenPath {
    pub id: Uuid,
}

#[utoipa::path(delete, path = "/me/tokens/{id}", tag = "account", security(("bearer" = [])),
    params(("id" = Uuid, Path)), responses((status = 204), (status = 404, body = crate::error::ErrorBody)))]
pub async fn revoke_token(
    State(state): State<AppState>,
    current: CurrentUser,
    AppPath(p): AppPath<TokenPath>,
) -> AppResult<StatusCode> {
    let deleted = sqlx::query!("delete from api_tokens where id = $1 and user_id = $2", p.id, current.id)
        .execute(&state.pool)
        .await?;
    if deleted.rows_affected() == 0 {
        return Err(AppError::NotFound("token"));
    }
    Ok(StatusCode::NO_CONTENT)
}
```

Create `api/src/auth/mod.rs`:

```rust
pub mod dto;
pub mod extract;
pub mod handlers;
pub mod password;
pub mod token;

use utoipa_axum::router::OpenApiRouter;
use utoipa_axum::routes;

use crate::AppState;

pub fn routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .routes(routes!(handlers::register))
        .routes(routes!(handlers::login))
        .routes(routes!(handlers::logout))
        .routes(routes!(handlers::me, handlers::update_me))
        .routes(routes!(handlers::change_password))
        .routes(routes!(handlers::list_tokens))
        .routes(routes!(handlers::revoke_token))
}
```

In `api/src/lib.rs` add `pub mod auth; pub mod inventories;` and change `api_routes`:

```rust
fn api_routes() -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .merge(auth::routes())
        .merge(inventories::routes())
}
```

Also declare the `user_id` span field so the extractor can record it. In the `make_span_with` closure add `user_id = tracing::field::Empty,` after `request_id`.

- [ ] **Step 7: Run tests until green**

Run: `cargo sqlx prepare && cargo test --test auth`
Expected: 12 tests pass. The registration validation test expects field order `email, display_name, password`; the validator pushes in call order, which the handler follows.

- [ ] **Step 8: Lint and commit**

Run: `cargo fmt --check && cargo clippy --all-targets -- -D warnings`

```bash
git add api/
git commit -m "feat(api): registration, login, device tokens, account endpoints"
```
