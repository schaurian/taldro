//! Plans: the signed plan key a customer is sold, the arithmetic derived from its claims, and
//! what a server does with it (issue #186).
//!
//! `key`, `period` and `allowance` are pure: no clock, no environment, no socket, no database.
//! `state` holds what one process knows; `cover` decides which plan covers an inventory and counts
//! its pools; `view`, `claims`, `guard`, `seats` and `charge` are the routes and the rules built
//! on it. The `plan_key` binary shares `key` and `period` by construction, so the tool that issues
//! a key and the server that reads it can never disagree about what it means.

pub mod allowance;
pub mod charge;
pub mod claims;
pub mod cover;
pub mod dto;
pub mod extras;
pub mod guard;
pub mod handlers;
pub mod key;
pub mod period;
pub mod seats;
pub mod state;
pub mod testing;
pub mod view;

/// The Free tier's item limit, on taldro.com and on a self-hosted server alike (owner,
/// 2026-09-19): every non-trashed row of `items` across an account's Free inventories. A
/// constant because Free has no key to carry a number, and there is deliberately no variable --
/// a setting would be a self-serve way around the one line the strategy draws for Free.
pub const FREE_ITEMS: u32 = 2_000;

/// The advisory-lock class per-customer work serialises on: a redemption, the seats and the AI
/// allowance of one `sub`, keyed by `hashtext(sub)`. `1` is registration; `2` is the AI ledger's
/// taste lock AND the embeddings backfill's session lock (key 1, held for a whole backfill), so a
/// customer whose hash landed in class 2 could queue every AI call behind a backfill.
pub const PLAN_LOCK_CLASS: i32 = 3;

/// Takes this customer's lock until the transaction ends.
pub async fn lock_subject(
    conn: &mut sqlx::PgConnection,
    subject: &str,
) -> crate::error::AppResult<()> {
    sqlx::query!(
        "select pg_advisory_xact_lock($1, hashtext($2))",
        PLAN_LOCK_CLASS,
        subject
    )
    .execute(conn)
    .await?;
    Ok(())
}
