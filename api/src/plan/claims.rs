//! Redeeming and releasing a plan key in account mode (plans design, *How a plan reaches a
//! server*).
//!
//! The claim row stores the KEY, never the plan: every read re-verifies it (`cover`), so a bug
//! here cannot grant more than the key says and a row can never disagree with its key. The caller
//! has already refused instance mode; nothing here looks at it.
//!
//! **The lock order.** The caller share-locks the account row and re-checks its session first
//! (`auth::guard`, the order every per-account write keeps since #312). Only then does this module
//! take the customer's lock (`plan::lock_subject`: class 3, keyed by `hashtext(sub)`), and only
//! under it does it read or write a `plan_claims` row. So a redemption or a release never waits
//! for an account row while holding the customer's lock: a login, a password change or `DELETE
//! /me` -- which take the account row and never a customer's lock -- cannot close a cycle with
//! either of them, and neither can a later writer that takes an account row and then a customer's
//! lock.
//!
//! **One order for every writer that takes class 3** (#352): account row -> inventory row ->
//! (invite row) -> class 3 (customer, ascending `sub`) -> class 4 (item pools). A row a writer
//! will touch under the customer's lock -- including the FOR KEY SHARE a foreign key takes on
//! insert -- is locked BEFORE `lock_subject`, so nothing ever waits for a row while holding a
//! customer's lock. The writers:
//!
//! - this module: the caller share-locks the account row (`auth::guard`); nothing under class 3
//!   touches another row but `plan_claims`.
//! - `ai::ledger::reserve_on_plan`: the `ai_usage` insert references the account and the
//!   inventory, so both are taken FOR KEY SHARE first.
//! - `inventories::invites::redeem`: the `memberships` insert references the same two; both, then
//!   the invite row, then `seats::before`.
//! - `inventories::members::update_member`: `last_owner_guard` takes the inventory row FOR UPDATE,
//!   then `seats::before`.
//! - `auth::handlers::register`: class 1, then the account row it inserts, then as `invites::redeem`.
//!
//! This comment used to say the rule held for class 3 everywhere when only this module kept it:
//! `reserve_on_plan` and `invites::redeem` waited for those rows under the customer's lock, and a
//! members PATCH (inventory row, then class 3), a `DELETE /me` (account row, then inventory rows)
//! and a reservation (class 3, then the account row) closed a three-way cycle that Postgres broke
//! with 40P01. `tests/plan_lock_order.rs` holds each row and checks the customer's lock is free.
//!
//! **Uniqueness is the database's.** The customer's lock orders two redemptions of one customer so
//! that each reads what the other wrote, and answers accordingly; it is not what keeps a key or a
//! customer to one live claim. The primary key and the partial unique index on `subject` do that
//! for a key never claimed here, and the `where` of the upsert does it for a released row claimed
//! again -- so a writer that ever skipped the lock would get a refusal, never two holders.

use std::sync::Arc;

use sqlx::PgConnection;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::error::{AppError, AppResult};
use crate::plan::cover;
use crate::plan::key::{Status, Verified};
use crate::plan::state::Plans;

/// SQLSTATE `unique_violation`: the partial unique index on one live claim per customer said no.
const UNIQUE_VIOLATION: &str = "23505";

/// Claims `raw` for `user_id`, inside the caller's transaction, after the caller has taken the
/// account row (see the module doc on the lock order).
///
/// - Re-redeeming a key this account holds is a no-op.
/// - A key another account holds, or whose customer another account holds live:
///   `plan_key_claimed`.
/// - A key of a customer this account holds live replaces that claim when it starts no earlier
///   (a renewal), and is `plan_key_superseded` when it starts earlier.
/// - A key not yet valid is refused; a lapsed one is accepted and grants Free.
pub async fn redeem(
    conn: &mut PgConnection,
    plans: &Plans,
    user_id: Uuid,
    raw: &str,
    now: OffsetDateTime,
) -> AppResult<Arc<Verified>> {
    let v = plans.verify(raw)?;
    if v.status(now) == Status::NotYetValid {
        return Err(AppError::PlanKeyRefused("plan_key_not_yet_valid"));
    }
    let c = &v.claims;
    // One customer at a time: two redemptions of one customer queue here, so the second reads
    // what the first wrote.
    crate::plan::lock_subject(&mut *conn, &c.sub).await?;

    let same = sqlx::query!(
        r#"select user_id, released_at is null as "live!" from plan_claims where key_id = $1"#,
        c.jti
    )
    .fetch_optional(&mut *conn)
    .await?;
    if let Some(row) = &same
        && row.live
    {
        return if row.user_id == user_id {
            Ok(Arc::clone(&v))
        } else {
            Err(AppError::PlanConflict("plan_key_claimed"))
        };
    }
    let live = sqlx::query!(
        "select key_id, user_id, key from plan_claims where subject = $1 and released_at is null",
        c.sub
    )
    .fetch_optional(&mut *conn)
    .await?;
    if let Some(live) = live {
        if live.user_id != user_id {
            return Err(AppError::PlanConflict("plan_key_claimed"));
        }
        // A renewal only goes forward. A live key this build no longer verifies is replaced.
        if let Ok(current) = plans.verify(&live.key)
            && c.nbf < current.claims.nbf
        {
            return Err(AppError::PlanConflict("plan_key_superseded"));
        }
        sqlx::query!(
            "update plan_claims set released_at = now() where key_id = $1",
            live.key_id
        )
        .execute(&mut *conn)
        .await?;
    }
    // One statement for a key never claimed here and for one claimed and released before: the
    // same row either way, so a customer's claims stay one row per key. The `where` is the
    // database refusing a live row -- which the checks above have already ruled out under the
    // lock, so it answers only for a writer that skipped the lock. A row that was there when read
    // and was deleted since (its last holder deleted the account) is simply inserted again.
    let written = sqlx::query!(
        "insert into plan_claims (key_id, subject, user_id, key, plan, expires_at)
         values ($1, $2, $3, $4, $5, $6)
         on conflict (key_id) do update
            set user_id = excluded.user_id, subject = excluded.subject, key = excluded.key,
                plan = excluded.plan, expires_at = excluded.expires_at,
                released_at = null, redeemed_at = now()
          where plan_claims.released_at is not null",
        c.jti,
        c.sub,
        user_id,
        v.key,
        c.plan.as_str(),
        c.exp
    )
    .execute(&mut *conn)
    .await;
    match written {
        Ok(done) if done.rows_affected() == 1 => Ok(Arc::clone(&v)),
        Ok(_) => Err(AppError::PlanConflict("plan_key_claimed")),
        Err(sqlx::Error::Database(db)) if db.code().as_deref() == Some(UNIQUE_VIOLATION) => {
            Err(AppError::PlanConflict("plan_key_claimed"))
        }
        Err(e) => Err(e.into()),
    }
}

/// Releases one of `user_id`'s claims: `key_id`, or the one `GET /me/plan` shows. Nothing held is
/// not an error -- the state asked for is the state there is -- but a `key_id` the caller does not
/// hold is a 404, which says nothing about whether another account holds it.
///
/// Under the customer's lock, like a redemption: a release changes which plan covers the holder's
/// inventories, and everything that counts against a customer's plan serialises on that lock.
pub async fn release(
    conn: &mut PgConnection,
    plans: &Plans,
    user_id: Uuid,
    key_id: Option<&str>,
    now: OffsetDateTime,
) -> AppResult<()> {
    let (target, subject) = match key_id {
        // A NUL can never be stored, so it names no key; bound, it would be Postgres's 22021 and
        // a 500 out of a query string.
        Some(k) if crate::validate::has_nul(k) => return Err(AppError::NotFound("plan_key")),
        Some(k) => {
            let subject = sqlx::query_scalar!(
                "select subject from plan_claims
                  where key_id = $1 and user_id = $2 and released_at is null",
                k,
                user_id
            )
            .fetch_optional(&mut *conn)
            .await?
            .ok_or(AppError::NotFound("plan_key"))?;
            (k.to_owned(), subject)
        }
        None => {
            let held = cover::held_by(&mut *conn, plans, user_id).await?;
            match cover::strongest(&held, now).or_else(|| cover::strongest_lapsed(&held, now)) {
                Some(h) => (h.verified.claims.jti.clone(), h.verified.claims.sub.clone()),
                None => return Ok(()),
            }
        }
    };
    crate::plan::lock_subject(&mut *conn, &subject).await?;
    // Still conditional on the holder and on being live: a release of the caller's own that won
    // the lock first has done the work, and the state asked for is the state there is.
    sqlx::query!(
        "update plan_claims set released_at = now()
          where key_id = $1 and user_id = $2 and released_at is null",
        target,
        user_id
    )
    .execute(&mut *conn)
    .await?;
    // Never the key: its id and its customer are enough to find it in the issuing ledger.
    tracing::info!(key_id = %target, %subject, "a plan key was released");
    Ok(())
}
