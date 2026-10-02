use axum::extract::State;
use axum::http::StatusCode;
use serde::Deserialize;

use crate::AppState;
use crate::auth::extract::CurrentUser;
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::mail::{self, Kind, Outgoing, Still, link};
use crate::validate::Validator;

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct VerifyRequest {
    /// The `token` query parameter of the link in the mail.
    #[schema(min_length = 1, max_length = 128)]
    pub token: String,
}

/// Confirm an email address from its link -- or, for an email-change link, move the account to
/// the new address.
#[utoipa::path(post, path = "/auth/verify", tag = "auth", request_body = VerifyRequest,
    responses((status = 204, description = "The address is verified; for an email-change link the account now signs in with the new address"),
              (status = 400, description = "bad_request: the body is not valid JSON", body = ErrorBody),
              (status = 404, description = "not_found: no such token", body = ErrorBody),
              (status = 409, description = "email_taken: the new address was taken while the link was in the mail", body = ErrorBody),
              (status = 410, description = "gone: the link has expired (reason token_expired) or was already used (reason token_used)", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody)))]
pub async fn verify(
    State(state): State<AppState>,
    AppJson(req): AppJson<VerifyRequest>,
) -> AppResult<StatusCode> {
    let mut v = Validator::new();
    let token = v.text("token", &req.token, 1, 128);
    v.finish()?;
    let mut tx = state.pool.begin().await?;
    let consumed = link::consume(&mut tx, &[Kind::Verify, Kind::EmailChange], &token).await?;
    match consumed.new_email {
        None => {
            sqlx::query!(
                "update users set email_verified_at = now(), updated_at = now() where id = $1",
                consumed.user_id
            )
            .execute(&mut *tx)
            .await?;
        }
        Some(new_email) => {
            // The unique index on `users.email` is the check: a `select` first would still race
            // another account taking the address between the two statements. On the violation the
            // transaction is dropped, so the token stays unused and the old address stays.
            let updated = sqlx::query!(
                "update users set email = $2, email_verified_at = now(), updated_at = now() where id = $1",
                consumed.user_id,
                new_email
            )
            .execute(&mut *tx)
            .await;
            match updated {
                Ok(_) => {}
                Err(sqlx::Error::Database(db)) if db.is_unique_violation() => {
                    return Err(AppError::EmailTaken);
                }
                Err(e) => return Err(e.into()),
            }
            // The login address is a credential: moving it ends every open link of the account,
            // so a reset link left behind in the old mailbox cannot be spent afterwards.
            link::invalidate_all(&mut tx, consumed.user_id).await?;
        }
    }
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}

/// Send the verification mail again.
#[utoipa::path(post, path = "/me/verification/resend", tag = "account", security(("bearer" = [])),
    responses((status = 202, description = "A verification mail is on its way -- or the address was already verified and nothing was sent"),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 429, description = "rate_limited: a mail went to this account too recently, or too many mail-triggering requests came from this address; details.retry_after_seconds says when to try again", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying"))),
              (status = 503, description = "unavailable: mail is not configured on this server (reason email_disabled), or the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn resend_verification(
    State(state): State<AppState>,
    current: CurrentUser,
    ip: mail::limit::ClientIp,
) -> AppResult<StatusCode> {
    let (config, _) = state.mail().ok_or(AppError::EmailDisabled)?;
    let user = sqlx::query!(
        "select email, display_name, email_verified_at from users where id = $1",
        current.id
    )
    .fetch_optional(&state.pool)
    .await?
    .ok_or(AppError::NotFound("user"))?;
    if user.email_verified_at.is_some() {
        return Ok(StatusCode::ACCEPTED);
    }
    state.ip_limiter.hit(&ip.network_key())?;
    if let Some(secs) =
        mail::cooldown_remaining(&state.pool, current.id, config.resend_cooldown).await?
    {
        return Err(AppError::RateLimited {
            retry_after_seconds: secs,
        });
    }
    mail::send_link(
        &state,
        Outgoing {
            user_id: current.id,
            to: &user.email,
            display_name: &user.display_name,
            kind: Kind::Verify,
            new_email: None,
        },
        Still::Anything,
    )
    .await?;
    Ok(StatusCode::ACCEPTED)
}
