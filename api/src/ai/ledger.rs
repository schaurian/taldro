//! `ai_usage`: one row per provider call, and the access rules that decide whether a call happens.
//!
//! The row is inserted before the provider is dialled and settled afterwards. That order is the
//! whole design: it is what makes "every provider call writes a row" true even for a call that
//! failed halfway, and it is what makes the taste allowance race-safe -- the reservation exists
//! before anything slow happens, so a second request counting the allowance sees it.
//!
//! **Who pays** (plans design, *The taste and the unlimited list*): `all` counts nothing, because
//! the instance pays its own bill. Otherwise the plan covering the inventory pays from its
//! allowance (`plan::charge`), a plan that lapsed stops AI with `plan_expired`, and where no plan
//! covers, a confirmed account gets the taste. A plan's reservation serialises on its customer's
//! lock (`plan::PLAN_LOCK_CLASS`); the taste's on [`ADVISORY_KEY`].
//!
//! **What a failed call does to its row** (hardening review before 0.12.0, and the money rules of
//! `docs/strategy/2026-09-18-pricing-and-licence.md`: every AI call is covered by a payment
//! already received):
//!
//! - The row is **released** -- deleted -- only when the provider demonstrably never accepted the
//!   request: a connect, DNS or TLS failure before any response, or a status it refused the
//!   request with. Nothing was generated, so nothing is charged.
//! - The row is **kept**, and the action is spent against both counters, whenever the request was
//!   accepted and the outcome is unknown: a timeout after the request went out, a 2xx that does
//!   not parse, a connection dropped mid-response, a handler dropped before it could settle. A
//!   non-streaming request a client gave up on at 25 seconds has usually been generated and
//!   billed; the provider does not stop writing because nobody is reading.
//!
//! [`Outcome`] is the ledger's honest word for which of those happened. Both allowance counters
//! read EVERY row that was not deleted, whatever its outcome -- filtering them by `outcome = 'ok'`
//! would put the release's costliest case back where this review found it.

use std::sync::Arc;

use sqlx::PgPool;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::AppState;
use crate::ai::provider::{AiError, Usage};
use crate::config::{AiAccess, AiConfig};
use crate::error::{AppError, AppResult};
use crate::plan::allowance;
use crate::plan::charge::{self, Charge};
use crate::plan::key::Verified;

/// Which AI action a row records. `Ask` has no endpoint in this slice; it is here because the
/// table's check constraint admits it and a ledger with one kind would have to be migrated the
/// day the second one arrives.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Kind {
    Draft,
    Ask,
    /// Finding an item from a photograph (#342). One provider call with the draft's own prompt,
    /// so it is one row of exactly the draft's shape under its own word -- an operator counting
    /// what the photographs cost can tell a find from a draft, which `draft` would have hidden.
    ///
    /// The `ai_usage.kind` check constraint is widened by the migration that lands the handler;
    /// the contract PR that introduced this variant writes no `find` row, because its route
    /// answers `501` before it reserves anything.
    Find,
    /// Reading a receipt, an invoice or an order confirmation (#377): one action per document,
    /// whatever its length. An AI extra ([`Kind::is_extra`]).
    Receipt,
}

impl Kind {
    pub fn as_str(self) -> &'static str {
        match self {
            Kind::Draft => "draft",
            Kind::Ask => "ask",
            Kind::Find => "find",
            Kind::Receipt => "receipt",
        }
    }

    /// An AI extra: sold with a plan only where `plan::extras::extras_allowed` says so (D10).
    pub fn is_extra(self) -> bool {
        matches!(self, Kind::Receipt)
    }
}

/// What became of the provider call a row reserved. The column's check constraint admits exactly
/// these seven words, spelled here and in migrations 0009 and 0010 the same way.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Outcome {
    /// Written; the provider has not answered yet. A row that stays this way for ten minutes is
    /// a handler that never came back, and the hourly sweep names it [`Outcome::Abandoned`].
    Reserved,
    /// Answered, and settled with the tokens the provider reported.
    Ok,
    /// Answered and billed, and the provider itself said the answer is not one: a refusal, a
    /// truncation, a response with no text in it. The tokens are the provider's own.
    ProviderError,
    /// The request was sent and nothing came back in time. Tokens 0 and cost NULL: unknown.
    Timeout,
    /// Answered, and what came back could not be read. Two cases, told apart by the cost column:
    /// a body that is not a provider response at all, or a connection dropped mid-response --
    /// tokens 0 and cost NULL, unknown -- and (#304) a response whose TEXT is not the JSON the
    /// schema asked for, where the provider did report what it billed and the row carries its
    /// own tokens and their cost. Either way kept and counted: see [`settle_answer`].
    Unparsed,
    /// A reservation whose handler was dropped between `reserve` and `settle` -- a client that
    /// hung up, or the outer request deadline. Kept and counted: a dropped handler is exactly the
    /// case where a provider may have answered into a socket nobody was reading.
    Abandoned,
    /// Answered, billed, and the answer said nothing -- not one letter or digit (#290: a `,`).
    /// The person is told "no answer" and the action stays spent, because the provider billed it;
    /// the tokens are the provider's own. Its own word so an operator can count how often a model
    /// does this, which `ok` would have hidden.
    Degenerate,
}

impl Outcome {
    pub fn as_str(self) -> &'static str {
        match self {
            Outcome::Reserved => "reserved",
            Outcome::Ok => "ok",
            Outcome::ProviderError => "provider_error",
            Outcome::Timeout => "timeout",
            Outcome::Unparsed => "unparsed",
            Outcome::Abandoned => "abandoned",
            Outcome::Degenerate => "degenerate",
        }
    }
}

/// How long a reservation may stay `reserved` before the hourly sweep calls it abandoned. Well
/// above the API's own 30 s request timeout, which is the longest a live handler can hold one, so
/// the sweep can never overtake a call that is still running.
pub const ABANDONED_AFTER_MINUTES: i32 = 10;

/// What one call cost, in micro-USD, or `None` when the instance configured no price list.
///
/// The identity this rests on: a token priced at `P` US dollars per million tokens costs `P`
/// micro-USD, so the whole cost is `input * price_input + output * price_output` with no scaling.
/// [`crate::config::Price`] holds the price as pico-USD per token -- the same figure times a
/// thousand -- so the sum is divided by 1e6 once, rounding half up, at the end.
pub fn cost_micro_usd(usage: Usage, ai: &AiConfig) -> Option<i64> {
    let (input_price, output_price) = (ai.price_input?, ai.price_output?);
    // A negative count is a provider bug and never a refund; a count nobody could have spent
    // saturates rather than wrapping into a plausible small number.
    let input = u64::try_from(usage.input_tokens).unwrap_or(0);
    let output = u64::try_from(usage.output_tokens).unwrap_or(0);
    let pico = input
        .saturating_mul(input_price.0)
        .saturating_add(output.saturating_mul(output_price.0));
    // Half up, once, at the end: two rows of the same call then always sum to the same total
    // however the call was split.
    let micro = pico.saturating_add(500_000) / 1_000_000;
    Some(i64::try_from(micro).unwrap_or(i64::MAX))
}

/// A row already in `ai_usage`, waiting for the call it is about to pay for.
#[derive(Clone, Copy, Debug)]
pub struct Reservation {
    pub id: Uuid,
    /// The ACTION this row belongs to. For a reservation it is the row's own id; every further
    /// provider call of the same action carries this value and an id of its own.
    ///
    /// This is what makes "one question is one action" arithmetic rather than a convention: both
    /// allowance counters read `where taste and id = action_id`, so they count actions with no
    /// `distinct` anywhere, and a partial index on that predicate is exactly the rows they read.
    pub action_id: Uuid,
    /// Whether this row counted against a taste allowance. `settle` and `release` do not care;
    /// the field is here so a handler can say so in a log line.
    pub taste: bool,
}

/// The advisory-lock namespace AI reservations serialise on. `1` is the registration lock in
/// `auth::handlers::register`; `2` is this.
pub const ADVISORY_CLASS: i32 = 2;

/// The second half of the key. One fixed value rather than a hash of the user id, deliberately:
/// the daily cap is a count over the WHOLE instance, so a per-user lock would serialise the
/// allowance and leave the cap racing. One lock held for three short statements against a handler
/// that is about to spend a second on a network round trip is a queue nobody can measure.
///
/// It is the TASTE's lock: a plan's allowance is a count over one customer and serialises on that
/// customer's key in `plan::PLAN_LOCK_CLASS`, so taldro.com does not queue every paid AI call
/// behind one lock.
pub const ADVISORY_KEY: i32 = 0;

/// Decides whether this caller may spend an AI action and, when they may, writes the row that
/// says they did -- before the provider is dialled, which is what makes the decision hold.
///
/// Under `all` that is one insert: the instance is somebody's own and their own key pays for it,
/// so there is no allowance to count and nothing to serialise.
///
/// Otherwise the precedence of the plans design applies: the plan covering the inventory pays
/// from its allowance ([`reserve_on_plan`]), a plan that lapsed refuses with `plan_expired`, and
/// where no plan covers, the taste ([`reserve_taste`]).
pub async fn reserve(
    state: &AppState,
    user_id: Uuid,
    inventory_id: Option<Uuid>,
    kind: Kind,
) -> AppResult<Reservation> {
    let (ai, provider) = state.ai().ok_or(AppError::AiDisabled)?;
    // The person's permission first (App Store 5.1.2(i)): every provider call is reserved here,
    // so this is the one check that no route, old or new, can forget. Before any row and before
    // any allowance is read -- a refusal here spends nothing and sends nothing.
    crate::ai::consent::require(&state.pool, user_id).await?;
    let id = Uuid::now_v7();
    if ai.access == AiAccess::All {
        if kind.is_extra() && !crate::plan::extras::extras_allowed(None) {
            return Err(AppError::PlanNoReceipts);
        }
        let mut tx = state.pool.begin().await?;
        // No row is an account deleted between the extractor and here: there is no session any
        // more, so the answer is `401` as in `reserve_on_plan` and `reserve_taste` -- not the `500`
        // the insert's foreign key would turn it into. FOR KEY SHARE, the strength the insert takes
        // anyway, so the row cannot go between this check and the insert.
        sqlx::query!(
            "select 1 as one from users where id = $1 for key share",
            user_id
        )
        .fetch_optional(&mut *tx)
        .await?
        .ok_or(AppError::Unauthorized)?;
        sqlx::query!(
            // `action_id = id`: this row IS the action. Migration 0007 makes the column NOT
            // NULL, so it is written here from the first day the column exists -- the counters
            // that read it, and `attach` for a second provider call of the same action, arrive
            // with the rest of the accounting.
            "insert into ai_usage (id, action_id, user_id, spender, inventory_id, kind, provider,
                                   model, taste, outcome)
             values ($1, $1, $2, $2, $3, $4, $5, $6, false, 'reserved')",
            id,
            user_id,
            inventory_id,
            kind.as_str(),
            provider.name(),
            provider.model(),
        )
        .execute(&mut *tx)
        .await?;
        tx.commit().await?;
        return Ok(Reservation {
            id,
            action_id: id,
            taste: false,
        });
    }
    let now = OffsetDateTime::now_utc();
    let charge = {
        let mut conn = state.pool.acquire().await?;
        charge::target(&mut conn, &state.plans, user_id, inventory_id, now).await?
    };
    // The extras switch (D10), before any row: a plan sold without them is refused here.
    let covering = match &charge {
        Charge::Plan(plan) => Some(plan.claims.plan),
        _ => None,
    };
    if kind.is_extra() && !crate::plan::extras::extras_allowed(covering) {
        return Err(AppError::PlanNoReceipts);
    }
    match charge {
        Charge::Expired { expired_at } => Err(AppError::PlanExpired { expired_at }),
        Charge::Plan(plan) => {
            reserve_on_plan(state, id, user_id, inventory_id, kind, &plan, now).await
        }
        Charge::Free => reserve_taste(state, id, user_id, inventory_id, kind).await,
    }
}

/// A plan pays: under its customer's lock, the Home seat rule, then the allowance, then the row
/// -- attributed to the customer, the key and the period, before the provider is dialled.
async fn reserve_on_plan(
    state: &AppState,
    id: Uuid,
    user_id: Uuid,
    inventory_id: Option<Uuid>,
    kind: Kind,
    plan: &Arc<Verified>,
    now: OffsetDateTime,
) -> AppResult<Reservation> {
    let (_, provider) = state.ai().ok_or(AppError::AiDisabled)?;
    let claims = &plan.claims;
    let plan_ai = claims.ai.ok_or(AppError::PlanNoAi)?;
    let mut tx = state.pool.begin().await?;
    // Per customer, not per instance: a plan's allowance is a count over one plan, so this lock is
    // exact where the taste's instance-wide one would be a queue (decided question 20).
    //
    // **The lock order** (`plan::claims` keeps the whole list): account row -> inventory row ->
    // class 3 -> class 4. The `ai_usage` insert below takes FOR KEY SHARE on its `users` row and its
    // `inventories` row through the two foreign keys, and `DELETE /me` holds the first FOR UPDATE
    // while `members::last_owner_guard` holds the second FOR UPDATE and then waits for class 3
    // (`seats::before`). Taken only by the insert, both waits would happen UNDER the customer's
    // lock, and a members PATCH, a `DELETE /me` and this reservation closed a three-way cycle that
    // Postgres broke with 40P01 (#352). So both rows are taken here, first, and the customer's lock
    // is never held while this transaction waits for a row. Locking only the account row would
    // have left the inventory edge, which the same PATCH holds: a two-way cycle for a three-way.
    // FOR KEY SHARE on both, exactly the strength the insert takes: taking them early adds no wait
    // this transaction did not already have, it only moves it in front of the customer's lock.
    //
    // No row is an account deleted between the extractor and here: there is no session any more,
    // so the answer is `401` as in `reserve_taste` -- not the `500` the insert's foreign key would
    // turn it into further down.
    sqlx::query!(
        "select 1 as one from users where id = $1 for key share",
        user_id
    )
    .fetch_optional(&mut *tx)
    .await?
    .ok_or(AppError::Unauthorized)?;
    if let Some(inventory_id) = inventory_id {
        sqlx::query!(
            "select 1 as one from inventories where id = $1 for key share",
            inventory_id
        )
        .fetch_optional(&mut *tx)
        .await?;
    }
    crate::plan::lock_subject(&mut tx, &claims.sub).await?;
    let acct = charge::account(&mut tx, &state.plans, plan, now)
        .await?
        .ok_or_else(|| {
            AppError::Internal(anyhow::anyhow!("a plan in force with no current period"))
        })?;
    // Home: a seat is taken by spending, first come in the seat's window -- the month, on every
    // key (plans design, *Seats*).
    if !plan_ai.pooled && claims.seats > 0 {
        let holders = allowance::seat_holders(&acct.slots, acct.k, &acct.spends, now);
        let used = u64::try_from(holders.len()).unwrap_or(u64::MAX);
        if !holders.contains(&user_id) && used >= u64::from(claims.seats) {
            return Err(AppError::PlanSeatsUsed {
                seats: claims.seats,
                used,
            });
        }
    }
    // An unbounded pool (Enterprise, pooled, `seats: 0`) has nothing to count.
    if crate::plan::period::grant(claims).is_some() {
        let balance =
            allowance::balance(&acct.slots, acct.k, &acct.spends, plan_ai.pooled, user_id)
                .ok_or_else(|| {
                    AppError::Internal(anyhow::anyhow!("no balance for the current period"))
                })?;
        if balance.remaining == 0 {
            return Err(AppError::PlanAllowanceUsed {
                resets_at: balance.resets_at,
            });
        }
    }
    // The seat window's start: the slot's own start, except in a yearly Home slot, where it is the
    // month's -- which is what lets the seat free when the month ends. The row still maps to the
    // yearly slot (`allowance::slot_of`), so the allowance sees one year.
    let period_start = allowance::seat_window(&acct.slots[acct.k], now).0;
    sqlx::query!(
        // `spender` is `user_id` again, and the column the per-person bucket and the Home seat
        // are counted by (migration 0015): `user_id` goes null when the account is deleted, and
        // a seat that vanished with its holder would hand the next account on the same key a
        // fresh month (#349).
        "insert into ai_usage (id, action_id, user_id, spender, inventory_id, kind, provider,
                               model, taste, outcome, plan_subject, plan_key_id, plan_period_start)
         values ($1, $1, $2, $2, $3, $4, $5, $6, false, 'reserved', $7, $8, $9)",
        id,
        user_id,
        inventory_id,
        kind.as_str(),
        provider.name(),
        provider.model(),
        claims.sub,
        claims.jti,
        period_start,
    )
    .execute(&mut *tx)
    .await?;
    tx.commit().await?;
    Ok(Reservation {
        id,
        action_id: id,
        taste: false,
    })
}

/// No plan pays: the taste. One transaction holding [`ADVISORY_KEY`] -- read the account, refuse
/// an unconfirmed address, count this account's taste actions and the instance's for this UTC
/// day, insert. Every read and the insert are inside the lock, so two calls arriving together
/// cannot both see the last action free.
async fn reserve_taste(
    state: &AppState,
    id: Uuid,
    user_id: Uuid,
    inventory_id: Option<Uuid>,
    kind: Kind,
) -> AppResult<Reservation> {
    let (ai, provider) = state.ai().ok_or(AppError::AiDisabled)?;
    let mut tx = state.pool.begin().await?;
    sqlx::query!(
        "select pg_advisory_xact_lock($1, $2)",
        ADVISORY_CLASS,
        ADVISORY_KEY
    )
    .execute(&mut *tx)
    .await?;
    let verified = sqlx::query_scalar!(
        r#"select (email_verified_at is not null) as "verified!" from users where id = $1"#,
        user_id
    )
    .fetch_optional(&mut *tx)
    .await?
    // The account was deleted between the extractor and here: there is no session any more, which
    // is what every other route says when a bearer names nobody.
    .ok_or(AppError::Unauthorized)?;
    // Verification is what stops one person collecting tastes by the dozen. A plan's allowance is
    // paid for and does not ask (decided question 23).
    if !verified {
        return Err(AppError::EmailUnverified);
    }
    // EVERY row that was not deleted counts, whatever its `outcome`: a timeout the provider may
    // have billed is an action spent, and a counter that read `outcome = 'ok'` would hand an
    // unlimited number of them out for free. See the module header.
    let used = sqlx::query_scalar!(
        // The rows still in the ledger plus the ones the retention folded away
        // (`ai::retention`), in ONE statement so a retention committing in between is seen
        // whole or not at all: twelve months on, the allowance is still a lifetime one.
        r#"select (select count(*) from ai_usage
                    where user_id = $1 and taste and id = action_id)
                  + u.ai_taste_retired as "n!"
             from users u where u.id = $1"#,
        user_id
    )
    .fetch_one(&mut *tx)
    .await?;
    if used >= i64::from(ai.taste_actions) {
        return Err(AppError::AiAllowanceUsed);
    }
    // A UTC day, not a rolling window: an operator reading the ledger and the API counting it have
    // to mean the same day, and "since midnight UTC" is the only boundary that needs no
    // explanation. Every row again, for the same reason: the cap bounds what the instance may
    // SPEND, and a call whose cost is unknown is the one it can least afford to ignore.
    let today = sqlx::query_scalar!(
        r#"select count(*) as "n!" from ai_usage
           where taste and id = action_id
             and created_at >= date_trunc('day', now() at time zone 'utc') at time zone 'utc'"#
    )
    .fetch_one(&mut *tx)
    .await?;
    if today >= i64::from(ai.taste_daily_cap) {
        return Err(AppError::AiBusy);
    }
    sqlx::query!(
        // The reservation row names itself as its own action; see the comment above.
        "insert into ai_usage (id, action_id, user_id, spender, inventory_id, kind, provider,
                               model, taste, outcome)
         values ($1, $1, $2, $2, $3, $4, $5, $6, true, 'reserved')",
        id,
        user_id,
        inventory_id,
        kind.as_str(),
        provider.name(),
        provider.model(),
    )
    .execute(&mut *tx)
    .await?;
    tx.commit().await?;
    Ok(Reservation {
        id,
        action_id: id,
        taste: true,
    })
}

/// How many taste actions this account has left, or `None` when no taste applies: an `all`
/// instance. `None` is what a client shows as no counter at all, rather than as a zero. Whether a
/// plan pays instead is `GET /me/ai`'s question, not this one's.
pub async fn taste_remaining(
    pool: &PgPool,
    ai: &AiConfig,
    user_id: Uuid,
) -> AppResult<Option<i64>> {
    if ai.access == AiAccess::All {
        return Ok(None);
    }
    let used = sqlx::query_scalar!(
        // The rows still in the ledger plus the ones the retention folded away
        // (`ai::retention`), in ONE statement so a retention committing in between is seen
        // whole or not at all: twelve months on, the allowance is still a lifetime one.
        r#"select (select count(*) from ai_usage
                    where user_id = $1 and taste and id = action_id)
                  + u.ai_taste_retired as "n!"
             from users u where u.id = $1"#,
        user_id
    )
    .fetch_optional(pool)
    .await?
    // An account deleted under the caller has spent nothing anybody can still ask about.
    .unwrap_or(0);
    Ok(Some((i64::from(ai.taste_actions) - used).max(0)))
}

/// Writes what the call actually cost onto its row, and marks it answered.
///
/// The two counts are clamped into the `integer` columns they land in: a provider reporting more
/// tokens than an i32 can hold is a provider bug, and a failed insert would lose the whole row
/// rather than record an implausible number.
pub async fn settle(pool: &PgPool, id: Uuid, usage: Usage, ai: &AiConfig) -> AppResult<()> {
    settle_as(pool, id, Outcome::Ok, usage, ai).await
}

/// What a provider's 2xx turned out to be, once its text was read as the shape the caller's
/// schema asked for. Each variant is also the word [`settle_answer`] wrote on the row.
#[derive(Debug)]
pub enum Answered<A, N> {
    /// The JSON the schema asked for, and an answer: `ok`.
    Answer(A),
    /// The JSON the schema asked for, saying nothing (#290: a `,`): `degenerate`.
    Nothing(N),
    /// Not the JSON the schema asked for at all (#304): `unparsed`. The error is serde's, which
    /// names a line and a column and none of the text, so it may go to a log.
    Unparsed(serde_json::Error),
}

/// Settles a call the provider ANSWERED -- a 2xx with text in it -- and reads that text as `T`,
/// the shape the caller's schema asked for. The draft handler and the ask handler both settle
/// every 2xx here and nowhere else, so they cannot disagree about what an answer cost somebody.
///
/// The row is settled with the provider's own tokens and their cost in EVERY case, and what the
/// text turned out to be decides only the word:
///
/// - it is not `T` at all -> `unparsed`. Before #304 both handlers wrote `ok` here, which hid a
///   model that answered prose to a schema from anybody counting how often it does;
/// - it is `T`, and `judge` says it is nothing (`Err`) -> `degenerate`;
/// - otherwise -> `ok`.
///
/// There is deliberately no path from here to [`release`]. The provider answered, so it billed;
/// and a free way out of an answer is one anybody could take on purpose ("answer in prose", "answer
/// with only a comma"). Handing an action back is [`settle_failure`]'s alone, for a request the
/// provider never accepted.
pub async fn settle_answer<T, A, N>(
    pool: &PgPool,
    id: Uuid,
    raw: &str,
    usage: Usage,
    ai: &AiConfig,
    judge: impl FnOnce(T) -> Result<A, N>,
) -> AppResult<Answered<A, N>>
where
    T: serde::de::DeserializeOwned,
{
    let (outcome, answered) = match serde_json::from_str::<T>(raw) {
        Err(e) => (Outcome::Unparsed, Answered::Unparsed(e)),
        Ok(parsed) => match judge(parsed) {
            Ok(answer) => (Outcome::Ok, Answered::Answer(answer)),
            Err(nothing) => (Outcome::Degenerate, Answered::Nothing(nothing)),
        },
    };
    settle_as(pool, id, outcome, usage, ai).await?;
    Ok(answered)
}

async fn settle_as(
    pool: &PgPool,
    id: Uuid,
    outcome: Outcome,
    usage: Usage,
    ai: &AiConfig,
) -> AppResult<()> {
    let cost = cost_micro_usd(usage, ai);
    sqlx::query!(
        "update ai_usage set input_tokens = $2, output_tokens = $3, cost_micro_usd = $4,
                             outcome = $5
         where id = $1",
        id,
        i32::try_from(usage.input_tokens).unwrap_or(i32::MAX).max(0),
        i32::try_from(usage.output_tokens)
            .unwrap_or(i32::MAX)
            .max(0),
        cost,
        outcome.as_str(),
    )
    .execute(pool)
    .await?;
    Ok(())
}

/// What a FAILED provider call does to its reservation -- the whole rule, in one function, so the
/// draft handler and the ask handler cannot drift apart about somebody's money.
///
/// Released only for [`AiError::Refused`], where the provider never accepted the request. Every
/// other failure is a request that was accepted, and an accepted request has usually been
/// generated and billed: the row stays, the action is spent, and the outcome says what is known.
pub async fn settle_failure(
    pool: &PgPool,
    id: Uuid,
    error: &AiError,
    ai: &AiConfig,
) -> AppResult<()> {
    match error {
        AiError::Refused { .. } => release(pool, id).await,
        AiError::Upstream {
            usage: Some(usage), ..
        } => settle_as(pool, id, Outcome::ProviderError, *usage, ai).await,
        AiError::Upstream { usage: None, .. } => keep_unknown(pool, id, Outcome::Unparsed).await,
        AiError::Timeout(_) => keep_unknown(pool, id, Outcome::Timeout).await,
    }
}

/// Keeps a row whose cost nobody can know: zero tokens and a NULL cost.
///
/// NULL and not zero, deliberately, and it is the same statement migration 0006 makes about an
/// instance with no price list: zero says the call was free, and this call may well have been the
/// most expensive one of the day.
async fn keep_unknown(pool: &PgPool, id: Uuid, outcome: Outcome) -> AppResult<()> {
    sqlx::query!(
        "update ai_usage set input_tokens = 0, output_tokens = 0, cost_micro_usd = null,
                             outcome = $2
         where id = $1",
        id,
        outcome.as_str(),
    )
    .execute(pool)
    .await?;
    Ok(())
}

/// Hands the action back: the provider never accepted the request, so it charges nothing. The row
/// is deleted rather than zeroed, because a row of zeroes reads as a call that was free and this
/// was a call that never happened.
///
/// Private: the decision of WHEN to release is [`settle_failure`]'s alone, and a handler that
/// could reach past it is a handler that could give an unbilled answer away for nothing.
async fn release(pool: &PgPool, id: Uuid) -> AppResult<()> {
    sqlx::query!("delete from ai_usage where id = $1", id)
        .execute(pool)
        .await?;
    Ok(())
}

/// Names the reservations nobody settled.
///
/// A handler dropped between [`reserve`] and [`settle`] -- a client that hung up, the outer 30 s
/// request deadline, a pod that went away -- leaves a `reserved` row of zeroes for ever. Keeping
/// it is the right answer (the provider may have answered into a socket nobody was reading) but
/// leaving it called `reserved` is not: the word would stop meaning "in flight".
///
/// Returns how many it renamed, for the metric.
pub async fn sweep_abandoned(pool: &PgPool) -> AppResult<u64> {
    let rows = sqlx::query!(
        "update ai_usage set outcome = 'abandoned'
          where outcome = 'reserved'
            and created_at < now() - make_interval(mins => $1)",
        ABANDONED_AFTER_MINUTES
    )
    .execute(pool)
    .await?;
    Ok(rows.rows_affected())
}

/// Records a FURTHER provider call of an action that is already reserved.
///
/// It is not a second reservation: the access check ran once, when the action began, and a person
/// who was allowed to ask a question is allowed to have that question answered however many round
/// trips it took. The row is written after the call rather than before it, because the thing a
/// reservation protects -- the allowance -- is already spent, and what is left to record is the
/// bill.
///
/// This release makes exactly one provider call per action. The function exists, and is tested,
/// because the accounting has to be right before the second call is added rather than after.
///
/// The action's own `user_id`, `spender`, `inventory_id`, `kind` and `taste` are COPIED from the
/// reservation row rather than taken as arguments, deliberately: an attached row that disagreed
/// with its action about whether it counted against the allowance would be a row that quietly
/// changed what somebody spent.
pub async fn attach(
    pool: &PgPool,
    reservation: &Reservation,
    provider: &dyn crate::ai::provider::AiProvider,
    usage: Usage,
    ai: &AiConfig,
) -> AppResult<Uuid> {
    let id = Uuid::now_v7();
    sqlx::query!(
        // `outcome` is written explicitly rather than left to the column default: this row is
        // inserted AFTER its call, so it is settled the moment it exists.
        "insert into ai_usage (id, action_id, user_id, spender, inventory_id, kind, provider, model,
                               input_tokens, output_tokens, cost_micro_usd, taste, outcome,
                               plan_subject, plan_key_id, plan_period_start)
         select $1, a.action_id, a.user_id, a.spender, a.inventory_id, a.kind, $3, $4, $5, $6, $7,
                a.taste, 'ok', a.plan_subject, a.plan_key_id, a.plan_period_start
           from ai_usage a where a.id = $2",
        id,
        reservation.id,
        provider.name(),
        provider.model(),
        i32::try_from(usage.input_tokens).unwrap_or(i32::MAX).max(0),
        i32::try_from(usage.output_tokens)
            .unwrap_or(i32::MAX)
            .max(0),
        cost_micro_usd(usage, ai),
    )
    .execute(pool)
    .await?;
    Ok(id)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn priced(input: &str, output: &str) -> AiConfig {
        AiConfig {
            price_input: Some(crate::config::parse_price(input).unwrap()),
            price_output: Some(crate::config::parse_price(output).unwrap()),
            ..AiConfig::for_tests()
        }
    }

    /// One token at $P per million tokens costs exactly P micro-USD, so a whole draft's cost in
    /// micro-USD is `input * price_input + output * price_output` with no scaling anywhere. The
    /// numbers below are hand-checked: 1200 input at $2/MTok is $0.0024, 80 output at $10/MTok is
    /// $0.0008, together $0.0032 -- 3200 micro-USD.
    /// Mutation: divide the sum by 1e9 -> the first assertion reads 3 instead of 3200.
    #[test]
    fn a_cost_is_the_tokens_times_the_price_in_micro_usd() {
        let ai = priced("2", "10");
        assert_eq!(
            cost_micro_usd(
                Usage {
                    input_tokens: 1200,
                    output_tokens: 80
                },
                &ai
            ),
            Some(3200)
        );
        assert_eq!(
            cost_micro_usd(
                Usage {
                    input_tokens: 1_000_000,
                    output_tokens: 0
                },
                &ai
            ),
            Some(2_000_000),
            "a million input tokens at $2/MTok is $2"
        );
        assert_eq!(cost_micro_usd(Usage::default(), &ai), Some(0));
    }

    /// A fractional price rounds half up, once, at the end -- so two rows of the same call always
    /// sum to the same total however they were split.
    /// Mutation: truncate instead of rounding -> the `Some(1)` assertion reads `Some(0)`.
    #[test]
    fn a_fraction_of_a_micro_usd_rounds_half_up() {
        let ai = priced("0.5", "0.5");
        assert_eq!(
            cost_micro_usd(
                Usage {
                    input_tokens: 1,
                    output_tokens: 0
                },
                &ai
            ),
            Some(1)
        );
        assert_eq!(
            cost_micro_usd(
                Usage {
                    input_tokens: 0,
                    output_tokens: 3
                },
                &ai
            ),
            Some(2)
        );
        assert_eq!(
            cost_micro_usd(
                Usage {
                    input_tokens: 100,
                    output_tokens: 0
                },
                &ai
            ),
            Some(50)
        );
    }

    /// No price list means no cost, not a zero: a row with `cost_micro_usd = 0` says the call was
    /// free, and the only honest answer for an instance that never configured prices is "unknown".
    /// Mutation: return `Some(0)` when a price is missing -> `assert_eq!(..., None)` fails.
    #[test]
    fn no_price_list_means_no_cost_rather_than_a_free_call() {
        let ai = AiConfig::for_tests();
        assert!(ai.price_input.is_none());
        assert_eq!(
            cost_micro_usd(
                Usage {
                    input_tokens: 9,
                    output_tokens: 9
                },
                &ai
            ),
            None
        );
    }

    /// Nothing a provider reports can overflow the ledger's bigint: a negative count is nonsense
    /// read as zero, and a count nobody could have spent saturates rather than wrapping into a
    /// small positive number.
    /// Mutation: use `*` and `+` instead of the saturating forms -> this panics in a debug build.
    #[test]
    fn absurd_token_counts_do_not_overflow_the_ledger() {
        let ai = priced("1000000", "1000000");
        assert_eq!(
            cost_micro_usd(
                Usage {
                    input_tokens: -5,
                    output_tokens: -5
                },
                &ai
            ),
            Some(0),
            "a negative count is a provider bug, not a refund"
        );
        let absurd = cost_micro_usd(
            Usage {
                input_tokens: i64::MAX,
                output_tokens: i64::MAX,
            },
            &ai,
        )
        .expect("a price list");
        assert!(
            absurd > 0,
            "saturation must never wrap into a negative or a plausible small cost"
        );
        // u64::MAX pico-USD is where the saturating multiply lands, and that divided by 1e6 is
        // this. A number, not i64::MAX: the point is that it is large and positive, never wrapped.
        assert_eq!(absurd, 18_446_744_073_709);
    }

    /// The seven outcomes are the seven the table's check constraint admits, spelled the same way
    /// here and in migrations 0009 and 0010.
    /// Mutation: rename `Timeout`'s string to "timed_out" -> `keep_unknown` violates the check
    /// constraint and every timeout test fails; this assertion fails first.
    #[test]
    fn the_outcomes_are_the_seven_the_table_admits() {
        assert_eq!(
            [
                Outcome::Reserved,
                Outcome::Ok,
                Outcome::ProviderError,
                Outcome::Timeout,
                Outcome::Unparsed,
                Outcome::Abandoned,
                Outcome::Degenerate,
            ]
            .map(Outcome::as_str),
            [
                "reserved",
                "ok",
                "provider_error",
                "timeout",
                "unparsed",
                "abandoned",
                "degenerate"
            ]
        );
    }

    /// Each kind is spelled here the way the `ai_usage.kind` check constraint spells it. `draft`
    /// and `ask` are in the constraint today; `find` is the contract's word for #342 and is
    /// admitted by the migration that lands that handler -- until then nothing reserves a `find`
    /// row, because the route answers `501` before it reaches the ledger.
    /// Mutation: rename `Draft`'s string to "drafts" -> the insert in `reserve` violates the
    /// constraint and every draft test fails; this assertion fails first.
    #[test]
    fn each_kind_is_spelled_the_way_the_table_reads_it() {
        assert_eq!(Kind::Draft.as_str(), "draft");
        assert_eq!(Kind::Ask.as_str(), "ask");
        assert_eq!(Kind::Find.as_str(), "find");
    }
}
