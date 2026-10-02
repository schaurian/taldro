use axum::extract::State;
use axum::http::StatusCode;
use serde::Deserialize;

use crate::AppState;
use crate::auth::extract::CurrentUser;
use crate::auth::password;
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::mail::{self, Kind, Outgoing, Still};
use crate::validate::{Validator, normalize_email};

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct ChangeEmailRequest {
    /// Trimmed and lowercased, then held to the same shape and bounds as `RegisterRequest::email`.
    #[schema(format = Email, min_length = 3, max_length = 254)]
    pub new_email: String,
    /// Verified, not validated; a wrong one is a 401.
    pub current_password: String,
}

/// Ask to move the account to another address. The login address changes only when the link in
/// the mail to the new address is used (`POST /auth/verify`).
///
/// The order of the checks is the order of what they reveal. The shape is the caller's own input.
/// The address limit is next, so a flood of wrong passwords costs no argon2 run. The password is
/// then, before anything about *other* accounts: `email_taken` says an address has an account,
/// and a stolen session must not get to ask that without the password. The cooldown is last, so
/// it never hides a wrong password or a taken address behind a 429.
#[utoipa::path(post, path = "/me/email", tag = "account", security(("bearer" = [])), request_body = ChangeEmailRequest,
    responses((status = 202, description = "A confirmation mail is on its way to the new address; the account changes only when its link is used"),
              (status = 400, description = "bad_request: the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized, or invalid_credentials when the current password is wrong", body = ErrorBody),
              (status = 409, description = "email_taken: another account already uses the new address", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed: new_email is malformed or is already the account's address", body = ErrorBody),
              (status = 429, description = "rate_limited: a mail went to this account too recently, or too many mail-triggering requests came from this address; details.retry_after_seconds says when to try again", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying"))),
              (status = 503, description = "unavailable: mail is not configured on this server (reason email_disabled), the memory budget for password hashing is exhausted, or the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn change_email(
    State(state): State<AppState>,
    current: CurrentUser,
    ip: mail::limit::ClientIp,
    AppJson(req): AppJson<ChangeEmailRequest>,
) -> AppResult<StatusCode> {
    let (config, _) = state.mail().ok_or(AppError::EmailDisabled)?;
    let mut v = Validator::new();
    let new_email = match normalize_email(&req.new_email) {
        Ok(e) => e,
        Err(msg) => {
            v.fail("new_email", msg);
            String::new()
        }
    };
    v.finish()?;
    let user = sqlx::query!(
        "select email, display_name, password_hash from users where id = $1",
        current.id
    )
    .fetch_one(&state.pool)
    .await?;
    if new_email == user.email {
        return Err(AppError::field(
            "new_email",
            "is already the account's address",
        ));
    }
    state.ip_limiter.hit(&ip.network_key())?;
    if !password::verify_async(
        &state.budget,
        req.current_password,
        user.password_hash.clone(),
    )
    .await?
    {
        return Err(AppError::InvalidCredentials);
    }
    let taken = sqlx::query_scalar!(
        r#"select exists(select 1 from users where email = $1) as "taken!""#,
        new_email
    )
    .fetch_one(&state.pool)
    .await?;
    if taken {
        return Err(AppError::EmailTaken);
    }
    if let Some(secs) =
        mail::cooldown_remaining(&state.pool, current.id, config.resend_cooldown).await?
    {
        return Err(AppError::RateLimited {
            retry_after_seconds: secs,
        });
    }
    // The link is stored only while the account still has the password this request verified and
    // the address it read, and the session that asked still exists: a reset or `set-password` that
    // committed while this was verifying or sending ends every link, and a link stored after it
    // would move the account for a thief the reset was meant to evict (tests/credential_race.rs).
    mail::send_link(
        &state,
        Outgoing {
            user_id: current.id,
            to: &new_email,
            display_name: &user.display_name,
            kind: Kind::EmailChange,
            new_email: Some(&new_email),
        },
        Still::Unchanged {
            email: &user.email,
            password_hash: &user.password_hash,
            session: Some(current.token_id),
        },
    )
    .await?;
    Ok(StatusCode::ACCEPTED)
}
