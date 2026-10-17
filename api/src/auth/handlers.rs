use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;
use serde::Deserialize;
use sqlx::{PgExecutor, PgTransaction};
use uuid::Uuid;

use crate::AppState;
use crate::auth::dto::*;
use crate::auth::extract::CurrentUser;
use crate::auth::tokens::TokenKind;
use crate::auth::{disposable, guard, password, token};
use crate::config::Registration;
use crate::error::{AppError, AppJson, AppPath, AppResult, ErrorBody};
use crate::inventories::invites;
use crate::inventories::model::{InventorySummary, summary};
use crate::mail;
use crate::validate::{Validator, normalize_email};

const PASSWORD_MIN: usize = 8;
const PASSWORD_MAX: usize = 128;

/// The password rule, stated once. `register`, `POST /me/password`, `POST /auth/reset` and
/// `taldro set-password` all hold a new password to exactly this, so none of them can come to
/// accept a password another would refuse. `Err` is the message, without a subject.
pub(crate) fn password_rule(password: &str) -> Result<(), String> {
    let n = password.chars().count();
    if !(PASSWORD_MIN..=PASSWORD_MAX).contains(&n) {
        return Err(format!(
            "must be {PASSWORD_MIN} to {PASSWORD_MAX} characters"
        ));
    }
    Ok(())
}

pub(crate) fn check_password(v: &mut Validator, field: &str, password: &str) {
    if let Err(message) = password_rule(password) {
        v.fail(field, &message);
    }
}

/// On whose authority a password is replaced, which decides what must still hold when it is.
pub(crate) enum Authority<'a> {
    /// `POST /me/password`: the caller proved `verified_hash` with `session`. The replacement goes
    /// ahead only while the account still has that hash and the session still exists, and the
    /// session is the one bearer kept.
    Session {
        verified_hash: &'a str,
        session: Uuid,
    },
    /// `POST /auth/reset` and `taldro set-password`: the caller has already locked the account row
    /// -- `link::consume` does, under a link that was still open, and `set_password` does itself --
    /// so there is nothing older for this to overwrite. Nothing is kept.
    Account,
}

/// A new password on an account, and the end of everything the old one could have opened: every
/// bearer token of the account but the one `authority` keeps, and every open mail link -- except,
/// on a `Session` change, the reset links (#319: a thief's session must not be able to void the
/// owner's recovery; see `link::invalidate_all_but_resets`). An `Account` change also moves
/// `users.credential_resets`, which ends the reset links still in the mail (`mail::Still::Address`).
///
/// The one place a password is replaced. Three copies of these statements were how one of them
/// could forget a step -- and a forgotten `delete` here is a stolen session that outlives the very
/// remedy for it, a forgotten `invalidate_all` an email-change link a thief parked with the old
/// password (tests/credential_change.rs).
///
/// A `Session` replacement compares the hash it verified on the row it writes, so a change that
/// committed after the caller read the hash -- a reset, `set-password`, another `POST
/// /me/password` -- is not written over: `invalid_credentials`, and nothing changes. Its session
/// is re-checked under the account's lock too: `unauthorized` if it was revoked in the meantime.
/// Both refusals return before anything else is written, and the caller drops the transaction
/// (tests/credential_race.rs).
pub(crate) async fn replace_password(
    tx: &mut PgTransaction<'_>,
    user_id: Uuid,
    new_hash: &str,
    authority: Authority<'_>,
) -> AppResult<()> {
    match authority {
        Authority::Session {
            verified_hash,
            session,
        } => {
            let replaced = sqlx::query!(
                "update users set password_hash = $2, updated_at = now()
                 where id = $1 and password_hash = $3",
                user_id,
                new_hash,
                verified_hash
            )
            .execute(&mut **tx)
            .await?;
            if replaced.rows_affected() == 0 {
                return Err(AppError::InvalidCredentials);
            }
            guard::session_live(tx, user_id, session).await?;
            sqlx::query!(
                "delete from api_tokens where user_id = $1 and id <> $2",
                user_id,
                session
            )
            .execute(&mut **tx)
            .await?;
            // Every open link but the reset links: a session that knows the password must not be
            // able to take the owner's way back in away from them, and spending one ends this
            // very session (#319, `link::invalidate_all_but_resets`).
            crate::mail::link::invalidate_all_but_resets(tx, user_id).await?;
        }
        Authority::Account => {
            sqlx::query!(
                "update users set password_hash = $2, updated_at = now(),
                                  credential_resets = credential_resets + 1
                 where id = $1",
                user_id,
                new_hash
            )
            .execute(&mut **tx)
            .await?;
            // `credential_resets` moves here and nowhere else: it is what stops a reset link whose
            // mail was still in flight from being stored after this (`mail::Still::Address`).
            // Both kinds, sessions and API tokens alike.
            sqlx::query!("delete from api_tokens where user_id = $1", user_id)
                .execute(&mut **tx)
                .await?;
            crate::mail::link::invalidate_all(tx, user_id).await?;
        }
    }
    Ok(())
}

pub async fn fetch_user(exec: impl PgExecutor<'_>, user_id: Uuid) -> AppResult<UserDto> {
    // `demo_guests` holds a row only for a guest of a demo instance; everyone else gets null.
    let row = sqlx::query!(
        r#"select u.id, u.email, u.display_name, u.created_at, u.email_verified_at,
                  g.expires_at as "demo_expires_at?"
             from users u left join demo_guests g on g.user_id = u.id
            where u.id = $1"#,
        user_id
    )
    .fetch_optional(exec)
    .await?
    .ok_or(AppError::NotFound("user"))?;
    Ok(UserDto {
        id: row.id,
        email: row.email,
        display_name: row.display_name,
        created_at: row.created_at,
        email_verified_at: row.email_verified_at,
        demo_expires_at: row.demo_expires_at,
    })
}

/// How long a login session lives on the server: the web's cookie lifetime
/// (`ui/server`'s `TALDRO_UI_COOKIE_TTL_DAYS` default), so a bearer that leaks out of a cookie,
/// a phone or a log stops working when the cookie that carried it would have. Counted from the
/// login, not from the last use; the hourly token sweep (`tasks.rs`) deletes what has passed it.
pub const SESSION_TTL_DAYS: i32 = 30;

/// A session token that ends at `expires_at` instead of [`SESSION_TTL_DAYS`] from now: a demo
/// guest's, which must die with the guest (spec D4), so the token extractor refuses it at minute
/// 30 with no new code on the request path.
pub(crate) async fn issue_token_until(
    tx: &mut PgTransaction<'_>,
    user_id: Uuid,
    name: &str,
    expires_at: time::OffsetDateTime,
) -> AppResult<String> {
    let t = token::generate();
    sqlx::query!(
        "insert into api_tokens (id, user_id, token_hash, name, kind, expires_at)
         values ($1, $2, $3, $4, 'session', $5)",
        Uuid::now_v7(),
        user_id,
        t.hash,
        name,
        expires_at
    )
    .execute(&mut **tx)
    .await?;
    Ok(t.plain)
}

pub(crate) async fn issue_token(
    tx: &mut PgTransaction<'_>,
    user_id: Uuid,
    name: &str,
) -> AppResult<String> {
    let t = token::generate();
    sqlx::query!(
        "insert into api_tokens (id, user_id, token_hash, name, kind, expires_at)
         values ($1, $2, $3, $4, 'session', now() + make_interval(days => $5))",
        Uuid::now_v7(),
        user_id,
        t.hash,
        name,
        SESSION_TTL_DAYS
    )
    .execute(&mut **tx)
    .await?;
    Ok(t.plain)
}

async fn create_home(tx: &mut PgTransaction<'_>, user_id: Uuid) -> AppResult<InventorySummary> {
    let inventory_id = crate::inventories::model::create_owned(
        tx,
        user_id,
        "Home",
        crate::inventories::model::Numbering::Auto,
        0,
        false,
    )
    .await?;
    summary(&mut **tx, inventory_id, user_id).await
}

/// Register: from an invite, with a `Home` of one's own where registration is open, or as the
/// first user of an empty instance.
///
/// Which of the three applies is decided in this order, and the order is the point. An empty
/// instance always bootstraps -- an invite-only server with nobody on it has nobody who could
/// issue the first invite, so refusing there would lock the instance out of itself. A code, where
/// one is given, is redeemed whatever the mode is: an invite is an invitation to a particular
/// inventory and `open` does not make it meaningless. Only the remaining case -- no code, and
/// somebody already here -- reads `TALDRO_REGISTRATION`, and that is where `invite` refuses.
#[utoipa::path(post, path = "/auth/register", tag = "auth", request_body = RegisterRequest,
    responses((status = 201, description = "The account and its first token", body = RegisterResponse),
              (status = 400, description = "bad_request: the body is not valid JSON", body = ErrorBody),
              (status = 403, description = "forbidden with details.reason registration_closed: this instance is invite-only and no invite_code was given; with email_disposable this instance is open and the address is at a disposable email domain (or a subdomain of one); with plan_seats_used the invite would take a seat the covering plan does not have, and no account was created", body = ErrorBody),
              (status = 404, description = "not_found: no invite with that code", body = ErrorBody),
              (status = 409, description = "email_taken", body = ErrorBody),
              (status = 410, description = "invite_expired", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody),
              (status = 429, description = "rate_limited: too many mail-triggering requests from this address, or on an open instance too many registrations from this network (TALDRO_SIGNUP_IP_LIMIT); details.retry_after_seconds says when to try again", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying"))),
              (status = 503, description = "unavailable: with details.reason signups_paused_today this open instance has taken its TALDRO_SIGNUP_DAILY_CAP self-service accounts for this Europe/Berlin day, and details.retry_after_seconds and Retry-After run to the next Berlin midnight (an invite_code still works); with no reason the memory budget for password hashing is exhausted, or the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn register(
    State(state): State<AppState>,
    ip: mail::limit::ClientIp,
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
    let token_name = v.text(
        "token_name",
        req.token_name.as_deref().unwrap_or("first login"),
        1,
        100,
    );
    let invite_code = req
        .invite_code
        .as_deref()
        .map(|c| invites::normalize_code(&mut v, "invite_code", c))
        .filter(|c| !c.is_empty());
    v.finish()?;
    let open = state.config.registration == Registration::Open;

    // The open server's guards, all before the hash. An invite-only server consults none of them:
    // a member vouches for every newcomer there, and its behaviour is the one it always had.
    if open && state.config.block_disposable_email && disposable::is_disposable(&email) {
        return Err(AppError::EmailDisposable);
    }
    if open
        && invite_code.is_none()
        && let Some(cap) = state.config.signup_daily_cap
    {
        // Spares the argon2 work once the day is full; `take_signup_place` under the lock below
        // is what decides. The first account of an empty instance is never refused.
        let today = sqlx::query!(
            r#"select coalesce((select homes from signup_days
                                 where day = (now() at time zone 'Europe/Berlin')::date), 0)::bigint as "homes!",
                      exists(select 1 from users) as "anyone!",
                      extract(epoch from ((date_trunc('day', now() at time zone 'Europe/Berlin')
                                           + interval '1 day') at time zone 'Europe/Berlin') - now())::bigint as "wait!""#
        )
        .fetch_one(&state.pool)
        .await?;
        if today.anyone && today.homes >= i64::from(cap) {
            return Err(AppError::SignupsPaused {
                retry_after_seconds: today.wait.max(1) as u64,
            });
        }
    }

    // Before the hash, which is the expensive part: an `invite` server refuses a registration
    // without a code outright, unless the instance is empty. The count under the advisory lock
    // below is the one that decides; this read only spares the argon2 work for the common refusal.
    if state.config.registration == Registration::Invite && invite_code.is_none() {
        let existing = sqlx::query_scalar!(r#"select count(*) as "n!" from users"#)
            .fetch_one(&state.pool)
            .await?;
        if existing > 0 {
            return Err(AppError::RegistrationClosed);
        }
    }
    // The invite, before the hash and before the insert (audit L1): a code that does not exist or
    // is used up answers as such for any address, so `email_taken` -- which only the insert can
    // tell -- is never reached with a worthless code, and nobody without an invite can ask an
    // invite-only server whether an address is registered. An empty instance bootstraps whatever
    // code it is given, as before, so there the refusal does not stand.
    if let Some(code) = invite_code.as_deref()
        && let Err(e) = invites::check_open(&state.pool, code).await
    {
        let anyone = sqlx::query_scalar!(r#"select exists(select 1 from users) as "e!""#)
            .fetch_one(&state.pool)
            .await?;
        if anyone {
            return Err(e);
        }
    }
    // Counted only where a mail would go out: without mail a registration triggers nothing.
    if state.mail().is_some() {
        state.ip_limiter.hit(&ip.network_key())?;
    }
    // An open server counts every registration, mail or no mail: each one costs an argon2 hash
    // and, without an invite, a new `Home` -- what a script would otherwise mint by the thousand.
    if open {
        state.signup_limiter.hit(&ip.network_key())?;
    }

    let password_hash = password::hash_async(&state.budget, req.password).await?;
    let mut tx = state.pool.begin().await?;
    // Serialises registrations so two first users cannot both bootstrap.
    sqlx::query!("select pg_advisory_xact_lock(1)")
        .execute(&mut *tx)
        .await?;
    let existing_users = sqlx::query_scalar!(r#"select count(*) as "n!" from users"#)
        .fetch_one(&mut *tx)
        .await?;
    let user_id = Uuid::now_v7();
    // Verified from the start only where no verification mail can be sent (design, "Email
    // disabled"): there would be no link that could ever confirm the address, and an account left
    // unverified forever is one that can never reset its password. With mail on, `null` until the
    // link is used.
    let verified_now = state.mail().is_none();
    let inserted = sqlx::query!(
        "insert into users (id, email, password_hash, display_name, email_verified_at)
         values ($1, $2, $3, $4, case when $5 then now() end) on conflict (email) do nothing",
        user_id,
        email,
        password_hash,
        display_name,
        verified_now
    )
    .execute(&mut *tx)
    .await?;
    if inserted.rows_affected() == 0 {
        return Err(AppError::EmailTaken);
    }
    let inventory = if existing_users == 0 {
        // The first user of an empty instance bootstraps in both modes, as before: an
        // invite-only server could otherwise never get the person who writes its first invite.
        create_home(&mut tx, user_id).await?
    } else {
        match (invite_code, state.config.registration) {
            (Some(code), _) => {
                invites::redeem(&mut tx, &state.plans, &state.config, &code, user_id).await?
            }
            // Self-service: a newcomer with no invite gets a `Home` of their own, the bootstrap
            // path generalised. Read literally, the design's "`open`: as today" would make the two
            // modes differ only in the status of one refusal and leave `GET /server` saying
            // nothing a client could act on. Accepted by the owner, 2026-09-16.
            (None, Registration::Open) => {
                take_signup_place(&mut tx, state.config.signup_daily_cap).await?;
                create_home(&mut tx, user_id).await?
            }
            (None, Registration::Invite) => return Err(AppError::RegistrationClosed),
        }
    };
    let plain = issue_token(&mut tx, user_id, &token_name).await?;
    let user = fetch_user(&mut *tx, user_id).await?;
    tx.commit().await?;
    // After the commit, not inside it. The account exists whatever the relay does: a mail sent
    // from inside a transaction that then rolled back would be a live link to nothing, and a
    // transaction held open across an SMTP round trip would hold a pooled connection for the ten
    // seconds `send_link` allows it. The response is unchanged either way -- 201 with the account
    // and its first token -- because the design says login is allowed while unverified, so there
    // is nothing here a failed send should take away from the person who just registered.
    if state.mail().is_some() {
        mail::send_link(
            &state,
            mail::Outgoing {
                user_id,
                to: &user.email,
                display_name: &user.display_name,
                kind: mail::Kind::Verify,
                new_email: None,
            },
            mail::Still::Anything,
        )
        .await?;
    }
    Ok((
        StatusCode::CREATED,
        Json(RegisterResponse {
            token: plain,
            user,
            inventory,
        }),
    ))
}

/// Counts one self-service sign-up against today's (Europe/Berlin) `signup_days` row and refuses it
/// once `cap` is exceeded. Inside the registration transaction and under its lock: the increment
/// and the check are one statement, and a refusal rolls the increment back with the account.
async fn take_signup_place(tx: &mut PgTransaction<'_>, cap: Option<u32>) -> AppResult<()> {
    let row = sqlx::query!(
        r#"insert into signup_days (day, homes)
           values ((now() at time zone 'Europe/Berlin')::date, 1)
           on conflict (day) do update set homes = signup_days.homes + 1
           returning homes::bigint as "homes!",
                     extract(epoch from ((date_trunc('day', now() at time zone 'Europe/Berlin')
                                          + interval '1 day') at time zone 'Europe/Berlin') - now())::bigint as "wait!""#
    )
    .fetch_one(&mut **tx)
    .await?;
    match cap {
        Some(cap) if row.homes > i64::from(cap) => Err(AppError::SignupsPaused {
            retry_after_seconds: row.wait.max(1) as u64,
        }),
        _ => Ok(()),
    }
}

/// Exchange credentials for a token.
#[utoipa::path(post, path = "/auth/login", tag = "auth", request_body = LoginRequest,
    responses((status = 200, description = "The account and a new token", body = AuthResponse),
              (status = 400, description = "bad_request: the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "invalid_credentials", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody),
              (status = 429, description = "rate_limited: too many login attempts from this network (10 a minute) or wrong ones for this email (5 in 15 minutes), answered alike whether or not the email exists; details.retry_after_seconds says when to try again", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying"))),
              (status = 503, description = "unavailable: the memory budget for password hashing is exhausted, or the database is at capacity. Answered alike whether or not the email exists", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn login(
    State(state): State<AppState>,
    ip: mail::limit::ClientIp,
    AppJson(req): AppJson<LoginRequest>,
) -> AppResult<Json<AuthResponse>> {
    let mut v = Validator::new();
    let token_name = v.text("token_name", &req.token_name, 1, 100);
    v.finish()?;

    let email = normalize_email(&req.email).unwrap_or_default();
    // Both before anything that costs: the lookup, and above all argon2, whose memory budget is
    // shared with every other login. Every attempt counts against the network; against the email
    // only a wrong one does (refunded below). The 429 is the same for an address with an account
    // and one without, and a wrong password is still the one generic 401.
    state.login_network_limiter.hit(&ip.network_key())?;
    state.login_email_limiter.hit(&email)?;
    let row = sqlx::query!(
        "select id, password_hash from users where email = $1",
        email
    )
    .fetch_optional(&state.pool)
    .await?;
    let (user_id, hash) = match row {
        Some(r) => (Some(r.id), r.password_hash),
        None => (None, password::DUMMY_HASH.clone()),
    };
    // One call for both branches: see `verify_async` on why the unknown email must pay the same.
    let ok = password::verify_async(&state.budget, req.password, hash.clone()).await?;
    let Some(user_id) = user_id.filter(|_| ok) else {
        return Err(AppError::InvalidCredentials);
    };
    state.login_email_limiter.refund(&email);

    let mut tx = state.pool.begin().await?;
    // The hash was read and verified outside this transaction, and a reset or `set-password` may
    // have committed since. A token minted now would be a working session made with a password the
    // account no longer has, so the hash is compared again, under a share lock a password change
    // has to wait for. A mismatch is answered exactly as a wrong password is: the same error, and
    // nothing written (tests/credential_race.rs).
    guard::password_unchanged(&mut tx, user_id, &hash).await?;
    let plain = issue_token(&mut tx, user_id, &token_name).await?;
    let user = fetch_user(&mut *tx, user_id).await?;
    tx.commit().await?;
    Ok(Json(AuthResponse { token: plain, user }))
}

/// Revoke the token this request was made with.
#[utoipa::path(post, path = "/auth/logout", tag = "auth", security(("bearer" = [])),
    responses((status = 204, description = "The token this call authenticated with is revoked"),
              (status = 401, description = "unauthorized", body = ErrorBody)))]
pub async fn logout(State(state): State<AppState>, current: CurrentUser) -> AppResult<StatusCode> {
    sqlx::query!("delete from api_tokens where id = $1", current.token_id)
        .execute(&state.pool)
        .await?;
    Ok(StatusCode::NO_CONTENT)
}

/// The current user.
#[utoipa::path(get, path = "/me", tag = "account", security(("bearer" = [])),
    responses((status = 200, description = "The authenticated account", body = UserDto),
              (status = 401, description = "unauthorized", body = ErrorBody)))]
pub async fn me(State(state): State<AppState>, current: CurrentUser) -> AppResult<Json<UserDto>> {
    Ok(Json(fetch_user(&state.pool, current.id).await?))
}

/// Update the display name.
#[utoipa::path(patch, path = "/me", tag = "account", security(("bearer" = [])), request_body = UpdateMeRequest,
    responses((status = 200, description = "The updated account", body = UserDto),
              (status = 400, description = "bad_request: the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody)))]
pub async fn update_me(
    State(state): State<AppState>,
    current: CurrentUser,
    AppJson(req): AppJson<UpdateMeRequest>,
) -> AppResult<Json<UserDto>> {
    let mut v = Validator::new();
    let display_name = v.text("display_name", &req.display_name, 1, 100);
    v.finish()?;
    let row = sqlx::query!(
        r#"with u as (
             update users set display_name = $2, updated_at = now() where id = $1
             returning id, email, display_name, created_at, email_verified_at
           )
           select u.id as "id!", u.email as "email!", u.display_name as "display_name!",
                  u.created_at as "created_at!", u.email_verified_at as "email_verified_at?",
                  g.expires_at as "demo_expires_at?"
             from u left join demo_guests g on g.user_id = u.id"#,
        current.id,
        display_name
    )
    .fetch_optional(&state.pool)
    .await?
    .ok_or(AppError::NotFound("user"))?;
    Ok(Json(UserDto {
        id: row.id,
        email: row.email,
        display_name: row.display_name,
        created_at: row.created_at,
        email_verified_at: row.email_verified_at,
        demo_expires_at: row.demo_expires_at,
    }))
}

/// Change the password and revoke every other token.
#[utoipa::path(post, path = "/me/password", tag = "account", security(("bearer" = [])), request_body = ChangePasswordRequest,
    responses((status = 204, description = "Password changed, every other token revoked"),
              (status = 400, description = "bad_request: the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized, or invalid_credentials when the current password is wrong", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody),
              (status = 503, description = "unavailable: the memory budget for password hashing is exhausted, or the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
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
    if !password::verify_async(&state.budget, req.current_password, hash.clone()).await? {
        return Err(AppError::InvalidCredentials);
    }
    let new_hash = password::hash_async(&state.budget, req.new_password).await?;
    let mut tx = state.pool.begin().await?;
    // Every other token goes, and every open mail link but the reset links -- the email-change
    // confirmation a thief with the old password may be holding included. The reset links stay,
    // stored or still in the mail: a session that knows the password must not be able to take the
    // owner's way back in away from them (#319). The session that asked stays -- if it still
    // exists, and if the password it proved is still the account's: see `replace_password`.
    replace_password(
        &mut tx,
        current.id,
        &new_hash,
        Authority::Session {
            verified_hash: &hash,
            session: current.token_id,
        },
    )
    .await?;
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}

/// Delete the account.
#[utoipa::path(delete, path = "/me", tag = "account", security(("bearer" = [])), request_body = DeleteMeRequest,
    responses((status = 204, description = "Account deleted"),
              (status = 400, description = "bad_request: the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized, or invalid_credentials when the password is wrong", body = ErrorBody),
              (status = 409, description = "last_owner: details lists the inventories that would be left without an owner", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 503, description = "unavailable: the memory budget for password hashing is exhausted, or the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn delete_me(
    State(state): State<AppState>,
    current: CurrentUser,
    AppJson(req): AppJson<DeleteMeRequest>,
) -> AppResult<StatusCode> {
    let hash = sqlx::query_scalar!("select password_hash from users where id = $1", current.id)
        .fetch_one(&state.pool)
        .await?;
    if !password::verify_async(&state.budget, req.password, hash.clone()).await? {
        return Err(AppError::InvalidCredentials);
    }
    let mut tx = state.pool.begin().await?;
    crate::db::set_lock_timeout(&mut tx, state.config.lock_timeout).await?;
    // Freeze the account before reading anything about it. Every `insert into memberships` takes a
    // FOR KEY SHARE lock on this row to check the foreign key, and FOR UPDATE is the one row lock
    // that conflicts with it: an insert already in flight commits before this statement returns,
    // and one that starts afterwards waits for this transaction and then finds no row to reference.
    // So the membership set read below is the final one. Without it the set was whatever a bare
    // snapshot happened to show, and an inventory the account was promoted into after that read was
    // neither locked nor re-checked -- its last owner was deleted out from under it.
    //
    // No row means the account is already gone, which is what this call asks for; 204 says so
    // rather than inventing a 404 the operation does not document.
    //
    // On the frozen row, the password this request verified outside the transaction has to be the
    // account's still, and the session it came with has to exist still: a deletion in flight when
    // a reset or `set-password` committed was made with a password that no longer opens the
    // account, and nothing undoes a deletion (tests/credential_race.rs).
    let Some(now_hash) = sqlx::query_scalar!(
        "select password_hash from users where id = $1 for update",
        current.id
    )
    .fetch_optional(&mut *tx)
    .await?
    else {
        return Ok(StatusCode::NO_CONTENT);
    };
    if now_hash != hash {
        return Err(AppError::InvalidCredentials);
    }
    guard::session_live(&mut tx, current.id, current.token_id).await?;
    // Every inventory the account belongs to, not only the ones it owns, and locked the same way
    // `last_owner_guard` locks one: an owner leaving in a parallel transaction is invisible to the
    // read below until it commits, and two accounts deleting themselves on stale reads would leave
    // an inventory ownerless. The set is wider than the guard's on purpose -- the membership set is
    // frozen above but a *role* inside one can still change, and `update_member` promoting someone
    // to owner takes no lock at all, so holding these rows is what stops the other owners of such
    // an inventory from leaving between the check below and the commit. Locking in id order keeps
    // two deletions from deadlocking on each other.
    sqlx::query_scalar!(
        r#"select id from inventories
           where id in (select inventory_id from memberships where user_id = $1)
           order by id for update"#,
        current.id
    )
    .fetch_all(&mut *tx)
    .await?;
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
        return Err(AppError::LastOwner {
            inventory_ids: sole_owner_of,
        });
    }
    // The AI ledger forgets the account id before the account goes (`ai::retention`).
    crate::ai::retention::forget_account(&mut tx, current.id).await?;
    sqlx::query!("delete from users where id = $1", current.id)
        .execute(&mut *tx)
        .await?;
    tx.commit().await?;
    Ok(StatusCode::NO_CONTENT)
}

/// List the caller's tokens.
#[utoipa::path(get, path = "/me/tokens", tag = "account", security(("bearer" = [])),
    responses((status = 200, description = "The account's tokens", body = Vec<TokenDto>),
              (status = 401, description = "unauthorized", body = ErrorBody)))]
pub async fn list_tokens(
    State(state): State<AppState>,
    current: CurrentUser,
) -> AppResult<Json<Vec<TokenDto>>> {
    let rows = sqlx::query!(
        // The id breaks ties: two tokens minted in the same instant share a `created_at`, and
        // sorting on that alone leaves their order up to the plan. A token past its expiry is
        // left out: it cannot authenticate, and the sweep removes it within the hour.
        r#"select id, name, created_at, last_used_at, kind as "kind: TokenKind", expires_at, read_only
           from api_tokens
           where user_id = $1 and (expires_at is null or expires_at > now())
           order by created_at, id"#,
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
                kind: r.kind,
                expires_at: r.expires_at,
                read_only: r.read_only,
            })
            .collect(),
    ))
}

#[derive(Deserialize)]
pub struct TokenPath {
    pub id: Uuid,
}

/// Revoke one token.
#[utoipa::path(delete, path = "/me/tokens/{id}", tag = "account", security(("bearer" = [])),
    params(("id" = Uuid, Path)),
    responses((status = 204, description = "Token revoked"),
              (status = 400, description = "bad_request: the token id is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such token on this account", body = ErrorBody)))]
pub async fn revoke_token(
    State(state): State<AppState>,
    current: CurrentUser,
    AppPath(p): AppPath<TokenPath>,
) -> AppResult<StatusCode> {
    let deleted = sqlx::query!(
        "delete from api_tokens where id = $1 and user_id = $2",
        p.id,
        current.id
    )
    .execute(&state.pool)
    .await?;
    if deleted.rows_affected() == 0 {
        return Err(AppError::NotFound("token"));
    }
    Ok(StatusCode::NO_CONTENT)
}
