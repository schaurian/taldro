//! The Teams seat gate (plans design, *Seats*; plan decided question 19).
//!
//! A Teams seat is a member who can write -- owner or editor -- counted once however many of the
//! plan's inventories they are in; a viewer is free. The count gates GROWTH, never existing state:
//! a membership write that would put one more writer on a plan already at its seats is refused,
//! and the members already there keep working. Removing a member or demoting one is never gated.
//!
//! Two halves around the write, because the plan covering an inventory can change WITH the write
//! (a new owner brings their own plan): `before` locks and counts every plan the write could put
//! the inventory under; `after` asks which plan covers it now, and refuses when that plan has more
//! writers than seats and more than it had before.
//!
//! **The lock order.** One membership write can touch several customers -- a person may hold
//! several plans, and a new owner brings their own -- so `before` takes every candidate's lock
//! (`plan::lock_subject`: class 3, keyed by `hashtext(sub)`) in one order, ascending by `sub`, and
//! holds them to the end of the transaction. Two writes that each lock two customers therefore
//! queue rather than deadlock. Nothing here takes any other lock: no `users` row (the rule
//! `claims` keeps), no item-pool lock (class 4, `guard::lock_pools`), no inventory row. The
//! caller's own locks are taken before this one -- the registration lock (class 1) in `register`,
//! the inventory row in `update_member`'s last-owner guard, the account, inventory and invite rows
//! in `invites::redeem` -- and never after it (the full order is in `plan::claims`, #352).

use std::sync::Arc;

use sqlx::PgConnection;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::error::{AppError, AppResult};
use crate::plan::cover::{self, Cover};
use crate::plan::key::{Claims, Plan, Verified};
use crate::plan::state::Plans;

/// Whether a plan's seats are members who can write. Home's seats are the people who use AI --
/// checked where AI is spent -- and `0` seats is unlimited.
pub fn counts_members(claims: &Claims) -> bool {
    claims.plan != Plan::Home && claims.seats > 0
}

/// The writers of every plan a write could put an inventory under, counted under their locks.
#[derive(Debug, Default)]
pub struct SeatsBefore {
    writers: Vec<(String, u64)>,
}

pub async fn before(
    conn: &mut PgConnection,
    plans: &Plans,
    inventory_id: Uuid,
    user_id: Uuid,
    now: OffsetDateTime,
) -> AppResult<SeatsBefore> {
    // The owners' plans (one of them covers the inventory now) and the member's own (they may be
    // becoming an owner, and bring theirs).
    let mut candidates: Vec<(Option<Uuid>, Arc<Verified>)> = Vec::new();
    match plans.instance() {
        Some(key) => {
            if cover::in_force(key, now) {
                candidates.push((None, Arc::clone(key)));
            }
        }
        None => {
            let (_, owners_held) =
                cover::owners_and_claims(&mut *conn, plans, inventory_id).await?;
            let mine = cover::held_by(&mut *conn, plans, user_id).await?;
            for h in owners_held.into_iter().chain(mine) {
                if cover::in_force(&h.verified, now) {
                    candidates.push((Some(h.holder), h.verified));
                }
            }
        }
    }
    candidates.retain(|(_, v)| counts_members(&v.claims));
    // One order for the locks, so two writes that each lock two plans cannot deadlock.
    candidates.sort_by(|a, b| a.1.claims.sub.cmp(&b.1.claims.sub));
    candidates.dedup_by(|a, b| a.1.claims.jti == b.1.claims.jti);
    let mut writers = Vec::with_capacity(candidates.len());
    for (holder, v) in candidates {
        crate::plan::lock_subject(&mut *conn, &v.claims.sub).await?;
        let pool = cover::plan_pool(&mut *conn, plans, holder, &v.claims.jti, now).await?;
        writers.push((
            v.claims.jti.clone(),
            cover::count_writers(&mut *conn, &pool).await?,
        ));
    }
    Ok(SeatsBefore { writers })
}

pub async fn after(
    conn: &mut PgConnection,
    plans: &Plans,
    inventory_id: Uuid,
    before: &SeatsBefore,
    now: OffsetDateTime,
) -> AppResult<()> {
    let (_, cover) = cover::inventory_cover(&mut *conn, plans, inventory_id, now).await?;
    let Cover::Plan { verified, holder } = cover else {
        return Ok(());
    };
    if !counts_members(&verified.claims) {
        return Ok(());
    }
    let pool = cover::plan_pool(&mut *conn, plans, holder, &verified.claims.jti, now).await?;
    let used = cover::count_writers(&mut *conn, &pool).await?;
    let was = before
        .writers
        .iter()
        .find(|(jti, _)| *jti == verified.claims.jti)
        .map_or(0, |(_, n)| *n);
    let seats = verified.claims.seats;
    if used > u64::from(seats) && used > was {
        // What stands once this write rolls back: "2 of 2 seats are taken".
        return Err(AppError::PlanSeatsUsed { seats, used: was });
    }
    Ok(())
}
