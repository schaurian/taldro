//! Deleting demo guests (spec D4, D11; plan Decided question 6): at 30 minutes, and every guest at
//! the nightly reset at 03:00 Europe/Berlin. Only accounts in `demo_guests` are ever deleted here.
//!
//! What goes with a guest: the inventories it is the ONLY member of and that are not templates
//! (items, tags, images, threads, proposals and trash by cascade), then the `users` row (tokens,
//! memberships and its `demo_guests` row by cascade). The AI ledger keeps its rows -- they are the
//! spend record, and a deleted guest's actions must still fill the instance's day (spec D10) -- but
//! with the account's id taken off them ([`crate::ai::retention::forget_account`]), as for any
//! deleted account.

use sqlx::PgPool;
use time::OffsetDateTime;
use uuid::Uuid;

use super::{START_RETENTION_DAYS, template};
use crate::AppState;
use crate::error::AppResult;

/// How many expired guests one tick deletes at most; the next tick, a minute later, takes the rest.
const EXPIRED_BATCH: i64 = 200;

/// Deletes the guest `user_id` and everything it owned, in one transaction. `Ok(false)` when it is
/// not a guest (or is gone already): this never deletes an account that is not in `demo_guests`.
pub async fn delete_guest(pool: &PgPool, user_id: Uuid) -> AppResult<bool> {
    let mut tx = pool.begin().await?;
    // Both rows held: `forget_account` wants the account row FOR UPDATE, so no AI reservation can
    // name it between the forgetting and the delete.
    let guest = sqlx::query_scalar!(
        "select g.user_id from demo_guests g join users u on u.id = g.user_id
          where g.user_id = $1 for update",
        user_id
    )
    .fetch_optional(&mut *tx)
    .await?;
    if guest.is_none() {
        return Ok(false);
    }
    // Inventories have no foreign key to users: without this the account goes and its inventory,
    // items and photos stay behind with nobody able to reach them.
    sqlx::query!(
        "delete from inventories i
          where i.id in (select inventory_id from memberships where user_id = $1)
            and not exists (select 1 from memberships o where o.inventory_id = i.id and o.user_id <> $1)
            and not exists (select 1 from demo_templates t where t.inventory_id = i.id)",
        user_id
    )
    .execute(&mut *tx)
    .await?;
    crate::ai::retention::forget_account(&mut tx, user_id).await?;
    sqlx::query!("delete from users where id = $1", user_id)
        .execute(&mut *tx)
        .await?;
    tx.commit().await?;
    Ok(true)
}

/// Deletes every guest whose 30 minutes are over, oldest first, at most [`EXPIRED_BATCH`] per
/// call. One that fails is logged and counted and the rest go on. Returns how many went.
pub async fn delete_expired(pool: &PgPool) -> AppResult<u64> {
    let due = sqlx::query_scalar!(
        "select user_id from demo_guests where expires_at <= now() order by expires_at limit $1",
        EXPIRED_BATCH
    )
    .fetch_all(pool)
    .await?;
    let mut deleted = 0;
    for user_id in due {
        match delete_guest(pool, user_id).await {
            Ok(true) => deleted += 1,
            Ok(false) => {}
            Err(e) => {
                metrics::counter!("taldro_demo_sweep_failures_total").increment(1);
                tracing::error!(error = %e, %user_id, "deleting an expired demo guest failed");
            }
        }
    }
    Ok(deleted)
}

/// The nightly reset, at most once per Europe/Berlin day and not before 03:00 there. `now` is a
/// parameter so the tests can fix the clock; the loop passes the real one. Returns whether this
/// call ran it.
///
/// The day is claimed with ONE `update … returning` on `demo_state`, so with several replicas
/// exactly one runs it; the Berlin date and hour come from Postgres' time zone data. A claimed
/// reset that then fails part-way is not retried until the next day: the 30-minute expiry keeps
/// deleting guests meanwhile, and the failure is counted.
pub async fn reset_if_due(state: &AppState, now: OffsetDateTime) -> AppResult<bool> {
    let claimed = sqlx::query_scalar!(
        "update demo_state
            set last_reset_on = ($1::timestamptz at time zone 'Europe/Berlin')::date
          where id = 1
            and (last_reset_on is null
                 or last_reset_on < ($1::timestamptz at time zone 'Europe/Berlin')::date)
            and extract(hour from $1::timestamptz at time zone 'Europe/Berlin') >= 3
         returning last_reset_on",
        now
    )
    .fetch_optional(&state.pool)
    .await?;
    if claimed.is_none() {
        return Ok(false);
    }
    let pool = &state.pool;
    // Every guest, live ones too: at 03:00 that is nobody or almost nobody.
    let guests = sqlx::query_scalar!("select user_id from demo_guests")
        .fetch_all(pool)
        .await?;
    let mut deleted = 0u64;
    for user_id in guests {
        if delete_guest(pool, user_id).await? {
            deleted += 1;
        }
    }
    // Whatever a failed deletion or a crash left with nobody in it, except the templates (which
    // never have members).
    let orphans = sqlx::query!(
        "delete from inventories i
          where not exists (select 1 from memberships m where m.inventory_id = i.id)
            and not exists (select 1 from demo_templates t where t.inventory_id = i.id)"
    )
    .execute(pool)
    .await?
    .rows_affected();
    let starts = sqlx::query!(
        "delete from demo_starts where created_at < now() - make_interval(days => $1)",
        START_RETENTION_DAYS
    )
    .execute(pool)
    .await?
    .rows_affected();
    // Re-verified, and rebuilt where a checksum or the item count differs (spec D6).
    template::ensure_all(state).await?;
    metrics::counter!("taldro_demo_guests_deleted_total").increment(deleted);
    tracing::info!(guests = deleted, orphans, starts, "demo reset");
    Ok(true)
}
