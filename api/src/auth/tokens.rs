//! API tokens: the kind of a bearer, their expiry sweep, and their creation.

use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;
use serde::{Deserialize, Serialize};
use sqlx::PgPool;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::AppState;
use crate::auth::extract::CurrentUser;
use crate::auth::{guard, token};
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::validate::Validator;

/// What a row of `api_tokens` is: a login session, or a named token a person created to act as
/// themselves from a script. Stored as text with a check constraint, the same way `Role` is.
#[derive(
    Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, sqlx::Type, utoipa::ToSchema,
)]
#[serde(rename_all = "lowercase")]
#[sqlx(type_name = "text", rename_all = "lowercase")]
pub enum TokenKind {
    Session,
    Api,
}

impl TokenKind {
    pub fn as_str(self) -> &'static str {
        match self {
            TokenKind::Session => "session",
            TokenKind::Api => "api",
        }
    }
}

/// Deletes every API token past its `expires_at`, and every link token that expired more than a
/// week ago -- kept that long so a late click on an old link still reads `token_expired` rather
/// than `not_found`. Returns the rows removed. Run hourly by `tasks::spawn_hourly`; the extractor
/// also deletes an expired bearer the moment one is presented.
pub async fn purge_expired(pool: &PgPool) -> AppResult<u64> {
    let bearers =
        sqlx::query!("delete from api_tokens where expires_at is not null and expires_at <= now()")
            .execute(pool)
            .await?
            .rows_affected();
    let links =
        sqlx::query!("delete from mail_tokens where expires_at < now() - interval '7 days'")
            .execute(pool)
            .await?
            .rows_affected();
    Ok(bearers + links)
}

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct CreateTokenRequest {
    /// Trimmed; no control characters; unique among the account's API tokens.
    #[schema(min_length = 1, max_length = 64)]
    pub name: String,
    /// Days until the token stops working; omitted means never.
    #[schema(minimum = 1, maximum = 3650)]
    pub expires_in_days: Option<i64>,
    /// A read-only token may only GET and HEAD. Off unless asked for.
    #[serde(default)]
    pub read_only: bool,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct CreatedTokenDto {
    /// The secret. It appears in this response and nowhere else.
    pub token: String,
    pub id: Uuid,
    pub name: String,
    pub kind: TokenKind,
    #[serde(with = "time::serde::rfc3339")]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339::option")]
    pub expires_at: Option<OffsetDateTime>,
    pub read_only: bool,
}

/// Create an API token: a named credential that acts as the account, optionally read-only,
/// optionally expiring. Only a login session may; a token that could mint tokens would be a
/// token that cannot be revoked.
#[utoipa::path(post, path = "/me/tokens", tag = "account", security(("bearer" = [])), request_body = CreateTokenRequest,
    responses((status = 201, description = "The token; its secret is in this response and nowhere else", body = CreatedTokenDto),
              (status = 400, description = "bad_request: the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: the caller is an API token, and only a session may create tokens (reason session_required)", body = ErrorBody),
              (status = 409, description = "token_name_taken: the account already has an API token with this name", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody)))]
pub async fn create_token(
    State(state): State<AppState>,
    current: CurrentUser,
    AppJson(req): AppJson<CreateTokenRequest>,
) -> AppResult<(StatusCode, Json<CreatedTokenDto>)> {
    if current.kind != TokenKind::Session {
        return Err(AppError::SessionRequired);
    }
    let mut v = Validator::new();
    let name = v.text("name", &req.name, 1, 64);
    if let Some(d) = req.expires_in_days
        && !(1..=3650).contains(&d)
    {
        v.fail("expires_in_days", "must be between 1 and 3650");
    }
    v.finish()?;
    let expires_at = req
        .expires_in_days
        .map(|d| OffsetDateTime::now_utc() + time::Duration::days(d));
    let t = token::generate();
    let mut tx = state.pool.begin().await?;
    // The session was found by the extractor, before this transaction: a reset that committed
    // since has ended it, and a token minted now on its strength would be a credential the reset
    // did not end. So the account row is share-locked -- a password change waits for this insert
    // and then deletes the new token with every other, or has committed and the session is gone --
    // and the session is checked again under it (tests/credential_race.rs).
    guard::account_held(&mut tx, current.id).await?;
    guard::session_live(&mut tx, current.id, current.token_id).await?;
    // The partial unique index (migration 0003) is the uniqueness check; `do nothing` turns the
    // race between two creates of one name into a 409 for the second, never a 500.
    let row = sqlx::query!(
        r#"insert into api_tokens (id, user_id, token_hash, name, kind, expires_at, read_only)
           values ($1, $2, $3, $4, 'api', $5, $6)
           on conflict (user_id, name) where kind = 'api' do nothing
           returning id, name, created_at, expires_at, read_only"#,
        Uuid::now_v7(),
        current.id,
        t.hash,
        name,
        expires_at,
        req.read_only
    )
    .fetch_optional(&mut *tx)
    .await?
    .ok_or(AppError::TokenNameTaken)?;
    tx.commit().await?;
    Ok((
        StatusCode::CREATED,
        Json(CreatedTokenDto {
            token: t.plain,
            id: row.id,
            name: row.name,
            kind: TokenKind::Api,
            created_at: row.created_at,
            expires_at: row.expires_at,
            read_only: row.read_only,
        }),
    ))
}
