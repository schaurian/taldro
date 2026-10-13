//! The person's permission to send their content to the AI provider (App Store guideline
//! 5.1.2(i)): one timestamp on the account, granted and revoked here, and checked by
//! [`require`] inside `ledger::reserve` -- the one function every provider call goes through -- so
//! no client, however old, can send a photograph, a question or a receipt without it.

use axum::extract::State;
use http::StatusCode;
use sqlx::PgPool;
use uuid::Uuid;

use crate::AppState;
use crate::auth::extract::CurrentUser;
use crate::error::{AppError, AppResult, ErrorBody};

/// `Ok` when the account has said yes. No row is an account deleted between the extractor and
/// here: `401`, as everywhere else in the ledger.
pub async fn require(pool: &PgPool, user_id: Uuid) -> AppResult<()> {
    let consent = sqlx::query_scalar!("select ai_consent_at from users where id = $1", user_id)
        .fetch_optional(pool)
        .await?
        .ok_or(AppError::Unauthorized)?;
    match consent {
        Some(_) => Ok(()),
        None => Err(AppError::AiConsentRequired),
    }
}

/// Allow taldro to send this account's photos, questions and receipts to the AI provider.
///
/// Idempotent: a second grant keeps the first one's time, which is when the person said yes.
#[utoipa::path(put, path = "/me/ai-consent", tag = "ai", security(("bearer" = [])),
    responses((status = 204, description = "Granted; GET /me/ai shows when"),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: details.reason token_read_only", body = ErrorBody)))]
pub async fn grant_ai_consent(
    State(state): State<AppState>,
    user: CurrentUser,
) -> AppResult<StatusCode> {
    sqlx::query!(
        "update users set ai_consent_at = coalesce(ai_consent_at, now()) where id = $1",
        user.id
    )
    .execute(&state.pool)
    .await?;
    Ok(StatusCode::NO_CONTENT)
}

/// Take the permission back. Every AI route answers `403 ai_consent_required` from the next
/// request on; nothing already sent is recalled (the provider's own retention applies to it).
#[utoipa::path(delete, path = "/me/ai-consent", tag = "ai", security(("bearer" = [])),
    responses((status = 204, description = "Revoked"),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: details.reason token_read_only", body = ErrorBody)))]
pub async fn revoke_ai_consent(
    State(state): State<AppState>,
    user: CurrentUser,
) -> AppResult<StatusCode> {
    sqlx::query!(
        "update users set ai_consent_at = null where id = $1",
        user.id
    )
    .execute(&state.pool)
    .await?;
    Ok(StatusCode::NO_CONTENT)
}
