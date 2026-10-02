use axum::extract::State;
use axum::http::StatusCode;
use serde::Deserialize;

use crate::AppState;
use crate::auth::handlers::{Authority, check_password, replace_password};
use crate::auth::password;
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::mail::{self, Kind, Outgoing, Still, link};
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
/// the address exists. Time says nothing either: the answer takes the same time for every address,
/// because the cooldown query and the send happen in the background after it.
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
    // Time is part of the answer, so the request path is the same length whatever the address.
    // The cooldown query and the send are the work only a *known* address used to pay for -- one
    // extra statement and a whole SMTP conversation, seconds of it against a slow relay -- and an
    // answer that took seconds said "this address has a verified account" as plainly as a 404
    // would. Both happen in `mail::Background` below, after the answer, so whatever the address
    // this handler hits the limiter, normalises, runs one `select` and returns. A malformed
    // address returns one statement earlier, which tells the caller only what they already typed.
    //
    // Nothing is lost by detaching: every failure was already swallowed and answered "as if
    // sent", the send's own `SEND_TIMEOUT` still bounds it, and a token is stored only for a mail
    // that left, so **Resend** still recovers one that did not. The per-IP limit and the
    // per-account cooldown are what bound how many of these can be in flight at once.
    let (config, _) = state.mail().ok_or(AppError::EmailDisabled)?;
    let cooldown = config.resend_cooldown;
    state.ip_limiter.hit(&ip.network_key())?;
    let Ok(email) = normalize_email(&req.email) else {
        return Ok(StatusCode::ACCEPTED);
    };
    let Some(user) = sqlx::query!(
        "select id, display_name, credential_resets from users
         where email = $1 and email_verified_at is not null",
        email
    )
    .fetch_optional(&state.pool)
    .await?
    else {
        return Ok(StatusCode::ACCEPTED);
    };
    let sender = state.clone();
    let (user_id, display_name, credential_resets) =
        (user.id, user.display_name, user.credential_resets);
    state.mail_tasks.spawn(async move {
        // The reset links' own cooldown, not the account's: an email change a thief's session
        // asks for must not mute the owner's way back in (#319).
        match mail::reset_cooldown_remaining(&sender.pool, user_id, cooldown).await {
            Ok(None) => {}
            // Within the cooldown: the caller was already told 202, and nothing more is owed.
            Ok(Some(_)) => return,
            Err(e) => {
                tracing::error!(error = %e, "forgot: the cooldown could not be read; sending nothing");
                return;
            }
        }
        // The link is stored only while the account still has the address it was mailed to. The
        // send can take seconds, and an email change completed meanwhile ends every open link of
        // the account: a reset link stored after that, in the mailbox the account just left,
        // would reset an account it no longer names. Nor after a completed reset or `taldro
        // set-password`, read here as `credential_resets`: each ends every link, reset links
        // included, and a link stored after one would outlive it. The password hash is not
        // re-checked: a thief's `POST /me/password` landing in that window must not cost the owner
        // the link (#319), and it does not move `credential_resets`.
        let still = Still::Address {
            email: &email,
            credential_resets,
        };
        match mail::send_link(
            &sender,
            Outgoing {
                user_id,
                to: &email,
                display_name: &display_name,
                kind: Kind::Reset,
                new_email: None,
            },
            still,
        )
        .await
        {
            Ok(()) => {}
            Err(AppError::InvalidCredentials | AppError::Unauthorized) => tracing::info!(
                "forgot: the account's address changed, or a reset or set-password completed, \
                 while the mail was on its way; its link was not stored"
            ),
            // `send_link` swallows a failed send itself; this is the token insert behind it.
            Err(e) => tracing::error!(error = %e, "forgot: the reset token could not be stored"),
        }
    });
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
    // The token before the hash: an anonymous caller with a made-up or spent token costs a row
    // lookup, not an argon2 run on the memory budget.
    link::check(&state.pool, &[Kind::Reset], &token).await?;
    // Then the hash, with nothing locked and no transaction open. It waits for the memory budget,
    // up to two seconds, and holding the link's row -- and with it the account, which a credential
    // change takes before the links it ends -- across that wait made every password change of the
    // account queue behind it, or deadlock with it (tests/credential_race.rs).
    let new_hash = password::hash_async(&state.budget, req.new_password).await?;
    let mut tx = state.pool.begin().await?;
    // The account row, then the link, locked and decided here: a password change that committed
    // while the hash ran has ended the link, and this answers 410 rather than writing over it. So
    // a reset never undoes a newer change, and a change it has overtaken finds the new hash.
    let consumed = link::consume(&mut tx, &[Kind::Reset], &token).await?;
    // Every token, both kinds: on an anonymous route there is no "current" one to keep. And every
    // open mail link with them: a reset is the remedy for a leaked password, so it has to end the
    // email-change link a thief may already be holding.
    replace_password(&mut tx, consumed.user_id, &new_hash, Authority::Account).await?;
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}
