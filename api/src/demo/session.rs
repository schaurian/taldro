//! `POST /demo/session` (spec D3, D5, D8; plan Decided question 5): the limits, the guest, its
//! copy of the template and its session, in ONE transaction under one advisory lock. A refused
//! start writes nothing: every refusal returns before the first insert, and the transaction is
//! rolled back when it is dropped.

use axum::Json;
use axum::extract::{FromRequest, Request, State};
use axum::http::StatusCode;
use sha2::{Digest, Sha256};
use uuid::Uuid;

use super::{
    DEMO_LOCK_CLASS, DemoSessionRequest, DemoSessionResponse, GUEST_DISPLAY_NAME, GUEST_MINUTES,
    GUEST_PASSWORD_HASH, template,
};
use crate::AppState;
use crate::auth::handlers::{fetch_user, issue_token_until};
use crate::error::{AppError, AppJson, AppResult};
use crate::inventories::model::summary;
use crate::mail::limit::ClientIp;

/// The advisory lock key of starts within [`DEMO_LOCK_CLASS`].
const STARTS_LOCK: i32 = 1;

/// What a start records against its network: the SHA-256 of the network key (an IPv6 address by
/// its /64, an IPv4 address as it is), never the address itself (spec D8, *Privacy*).
pub fn network_hash(ip: &ClientIp) -> Vec<u8> {
    Sha256::digest(ip.network_key().as_bytes()).to_vec()
}

fn count_outcome(outcome: &'static str) {
    metrics::counter!("taldro_demo_starts_total", "outcome" => outcome).increment(1);
}

pub async fn start_session(
    State(state): State<AppState>,
    ip: ClientIp,
    request: Request,
) -> AppResult<(StatusCode, Json<DemoSessionResponse>)> {
    let Some(limits) = state.config.demo else {
        return Err(AppError::NotFound("route"));
    };
    let AppJson(req) = AppJson::<DemoSessionRequest>::from_request(request, &state).await?;
    let network = network_hash(&ip);

    let mut tx = state.pool.begin().await?;
    sqlx::query!(
        "select pg_advisory_xact_lock($1, $2)",
        DEMO_LOCK_CLASS,
        STARTS_LOCK
    )
    .execute(&mut *tx)
    .await?;

    // 1. Per network, per rolling hour; the wait runs until the window's oldest start is an hour old.
    let window = sqlx::query!(
        r#"select count(*) as "n!",
                  greatest(1, ceil(extract(epoch from (min(created_at) + interval '1 hour' - now()))))::bigint
                    as "retry_after?"
             from demo_starts
            where network = $1 and created_at > now() - interval '1 hour'"#,
        network
    )
    .fetch_one(&mut *tx)
    .await?;
    if window.n >= i64::from(limits.starts_per_hour) {
        count_outcome("rate_limited");
        let retry = window.retry_after.unwrap_or(1).max(1);
        return Err(AppError::RateLimited {
            retry_after_seconds: u64::try_from(retry).unwrap_or(1),
        });
    }

    // 2. Per Europe/Berlin calendar day; the wait runs to the next Berlin midnight.
    let day = sqlx::query!(
        r#"select (select count(*) from demo_starts
                    where created_at >= date_trunc('day', now() at time zone 'Europe/Berlin')
                                        at time zone 'Europe/Berlin') as "n!",
                  extract(epoch from ((date_trunc('day', now() at time zone 'Europe/Berlin')
                                       + interval '1 day') at time zone 'Europe/Berlin') - now())::bigint
                    as "retry_after!""#
    )
    .fetch_one(&mut *tx)
    .await?;
    if day.n >= i64::from(limits.starts_per_day) {
        count_outcome("full");
        return Err(AppError::DemoFull {
            retry_after_seconds: u64::try_from(day.retry_after).unwrap_or(1).max(1),
        });
    }

    // 3. Guests alive at once.
    let live =
        sqlx::query_scalar!(r#"select count(*) as "n!" from demo_guests where expires_at > now()"#)
            .fetch_one(&mut *tx)
            .await?;
    if live >= i64::from(limits.live_guests) {
        count_outcome("busy");
        return Err(AppError::DemoBusy);
    }

    // The template is built at boot; without it the boot was broken, which is not the visitor's
    // doing and not a refusal of theirs.
    let Some(template_id) = sqlx::query_scalar!(
        "select inventory_id from demo_templates where lang = $1",
        req.lang.as_str()
    )
    .fetch_optional(&mut *tx)
    .await?
    else {
        tracing::error!(
            lang = req.lang.as_str(),
            "no demo template: was it built at boot?"
        );
        return Err(AppError::Unavailable);
    };

    sqlx::query!(
        "insert into demo_starts (id, network) values ($1, $2)",
        Uuid::now_v7(),
        network
    )
    .execute(&mut *tx)
    .await?;
    let user_id = Uuid::now_v7();
    // Verified from the start: the taste refuses unverified accounts and a guest has no address
    // to confirm (spec D5). `.invalid` can never be delivered (RFC 2606), and `!demo` is not a
    // PHC string, so no password ever verifies against it.
    sqlx::query!(
        "insert into users (id, email, password_hash, display_name, email_verified_at)
         values ($1, $2, $3, $4, now())",
        user_id,
        format!("guest-{user_id}@demo.invalid"),
        GUEST_PASSWORD_HASH,
        GUEST_DISPLAY_NAME
    )
    .execute(&mut *tx)
    .await?;
    let expires_at = sqlx::query_scalar!(
        "insert into demo_guests (user_id, lang, expires_at)
         values ($1, $2, now() + make_interval(mins => $3))
         returning expires_at",
        user_id,
        req.lang.as_str(),
        GUEST_MINUTES
    )
    .fetch_one(&mut *tx)
    .await?;

    let inventory_id = template::copy_into(&mut tx, template_id, user_id).await?;
    // The session dies with the guest: the token extractor refuses it at minute 30 on its own.
    let token = issue_token_until(&mut tx, user_id, "demo", expires_at).await?;
    let inventory = summary(&mut *tx, inventory_id, user_id).await?;
    let user = fetch_user(&mut *tx, user_id).await?;
    tx.commit().await?;
    count_outcome("ok");
    tracing::info!(lang = req.lang.as_str(), "demo started");
    Ok((
        StatusCode::CREATED,
        Json(DemoSessionResponse {
            token,
            user,
            inventory,
            expires_at,
        }),
    ))
}
