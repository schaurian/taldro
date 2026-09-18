use axum::extract::State;
use axum::http::StatusCode;
use serde::Deserialize;

use crate::AppState;
use crate::auth::handlers::check_password;
use crate::auth::password;
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::mail::{self, Kind, Outgoing, link};
use crate::validate::{Validator, normalize_email};

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct ForgotRequest {
    /// Looked up, never validated: an address this cannot make sense of is answered 202 like an
    /// unknown one, so nothing in the answer says anything about the address. No `format` and no
    /// bounds for the reason `LoginRequest::email` has none.
    pub email: String,
}

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct ResetRequest {
    /// The `token` query parameter of the link in the mail.
    #[schema(min_length = 1, max_length = 128)]
    pub token: String,
    #[schema(min_length = 8, max_length = 128)]
    pub new_password: String,
}

/// Ask for a password-reset mail.
///
/// Everything after the mail check answers 202: the shape of the address, whether it has an
/// account, whether that account is verified, the cooldown, and the send itself all decide in
/// silence. An unverified address never gets a reset link -- a typo at registration would
/// otherwise hand the account to a stranger -- and a cooldown that answered 429 here would say
/// the address exists. What this cannot hide is time: a send takes longer than a lookup, and the
/// design puts the send on the request path knowingly.
#[utoipa::path(post, path = "/auth/forgot", tag = "auth", request_body = ForgotRequest,
    responses((status = 202, description = "Answered alike whether or not the address has an account; if it has a verified one, a mail is on its way"),
              (status = 400, description = "bad_request: the body is not valid JSON", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 429, description = "rate_limited: too many mail-triggering requests from this address; details.retry_after_seconds says when to try again", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying"))),
              (status = 503, description = "unavailable: mail is not configured on this server (reason email_disabled), or the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn forgot(
    State(state): State<AppState>,
    ip: mail::limit::ClientIp,
    AppJson(req): AppJson<ForgotRequest>,
) -> AppResult<StatusCode> {
    let (config, _) = state.mail().ok_or(AppError::EmailDisabled)?;
    state.ip_limiter.hit(&ip.0)?;
    let Ok(email) = normalize_email(&req.email) else {
        return Ok(StatusCode::ACCEPTED);
    };
    let Some(user) = sqlx::query!(
        "select id, display_name from users where email = $1 and email_verified_at is not null",
        email
    )
    .fetch_optional(&state.pool)
    .await?
    else {
        return Ok(StatusCode::ACCEPTED);
    };
    if mail::cooldown_remaining(&state.pool, user.id, config.resend_cooldown)
        .await?
        .is_some()
    {
        return Ok(StatusCode::ACCEPTED);
    }
    mail::send_link(
        &state,
        Outgoing {
            user_id: user.id,
            to: &email,
            display_name: &user.display_name,
            kind: Kind::Reset,
            new_email: None,
        },
    )
    .await?;
    Ok(StatusCode::ACCEPTED)
}

/// Set a new password from a reset link. Revokes every token of the account.
#[utoipa::path(post, path = "/auth/reset", tag = "auth", request_body = ResetRequest,
    responses((status = 204, description = "Password changed; every session and API token of the account is revoked"),
              (status = 400, description = "bad_request: the body is not valid JSON", body = ErrorBody),
              (status = 404, description = "not_found: no such token", body = ErrorBody),
              (status = 410, description = "gone: the link has expired (reason token_expired) or was already used (reason token_used)", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed: the new password breaks the rule register applies", body = ErrorBody),
              (status = 503, description = "unavailable: the memory budget for password hashing is exhausted, or the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn reset(
    State(state): State<AppState>,
    AppJson(req): AppJson<ResetRequest>,
) -> AppResult<StatusCode> {
    let mut v = Validator::new();
    let token = v.text("token", &req.token, 1, 128);
    check_password(&mut v, "new_password", &req.new_password);
    // Before the token is touched: a weak password must not spend the one link the person has.
    v.finish()?;
    let mut tx = state.pool.begin().await?;
    // The token before the hash: an anonymous caller with a made-up token costs a row lookup, not
    // an argon2 run on the memory budget. The hash then runs with the token's row locked, which
    // only a second use of the same link could ever wait on.
    let consumed = link::consume(&mut tx, &[Kind::Reset], &token).await?;
    let new_hash = password::hash_async(&state.budget, req.new_password).await?;
    sqlx::query!(
        "update users set password_hash = $2, updated_at = now() where id = $1",
        consumed.user_id,
        new_hash
    )
    .execute(&mut *tx)
    .await?;
    // Every token, both kinds: on an anonymous route there is no "current" one to keep.
    sqlx::query!(
        "delete from api_tokens where user_id = $1",
        consumed.user_id
    )
    .execute(&mut *tx)
    .await?;
    // And every open mail link with them: a reset is the remedy for a leaked password, so it has
    // to end the email-change link a thief may already be holding.
    link::invalidate_all(&mut tx, consumed.user_id).await?;
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}
