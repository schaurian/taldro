//! `ai_usage`: one row per provider call, and the access rules that decide whether a call happens.
//!
//! The row is inserted before the provider is dialled and settled afterwards. That order is the
//! whole design: it is what makes "every provider call writes a row" true even for a call that
//! failed halfway, and it is what makes the taste allowance race-safe -- the reservation exists
//! before anything slow happens, so a second request counting the allowance sees it.

use sqlx::PgPool;
use uuid::Uuid;

use crate::AppState;
use crate::ai::provider::Usage;
use crate::config::{AiAccess, AiConfig};
use crate::error::{AppError, AppResult};

/// Which AI action a row records. `Ask` has no endpoint in this slice; it is here because the
/// table's check constraint admits it and a ledger with one kind would have to be migrated the
/// day the second one arrives.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Kind {
    Draft,
    Ask,
}

impl Kind {
    pub fn as_str(self) -> &'static str {
        match self {
            Kind::Draft => "draft",
            Kind::Ask => "ask",
        }
    }
}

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
pub const ADVISORY_KEY: i32 = 0;

/// Decides whether this caller may spend an AI action and, when they may, writes the row that
/// says they did -- before the provider is dialled, which is what makes the decision hold.
///
/// Under `all` that is one insert: the instance is somebody's own and their own key pays for it,
/// so there is no allowance to count and nothing to serialise.
///
/// Under `taste` it is one transaction holding [`ADVISORY_KEY`]: read the account, refuse an
/// unconfirmed address, count this account's taste rows, count the instance's taste rows for this
/// UTC day, and insert. Every read and the insert are inside the lock, so two calls arriving
/// together cannot both see the last action free -- the first one's row is committed before the
/// second one counts.
pub async fn reserve(
    state: &AppState,
    user_id: Uuid,
    inventory_id: Option<Uuid>,
    kind: Kind,
) -> AppResult<Reservation> {
    let (ai, provider) = state.ai().ok_or(AppError::AiDisabled)?;
    let id = Uuid::now_v7();
    if ai.access == AiAccess::All {
        sqlx::query!(
            // `action_id = id`: this row IS the action. Migration 0007 makes the column NOT
            // NULL, so it is written here from the first day the column exists -- the counters
            // that read it, and `attach` for a second provider call of the same action, arrive
            // with the rest of the accounting.
            "insert into ai_usage (id, action_id, user_id, inventory_id, kind, provider, model, taste)
             values ($1, $1, $2, $3, $4, $5, $6, false)",
            id,
            user_id,
            inventory_id,
            kind.as_str(),
            provider.name(),
            provider.model(),
        )
        .execute(&state.pool)
        .await?;
        return Ok(Reservation {
            id,
            action_id: id,
            taste: false,
        });
    }

    let mut tx = state.pool.begin().await?;
    sqlx::query!(
        "select pg_advisory_xact_lock($1, $2)",
        ADVISORY_CLASS,
        ADVISORY_KEY
    )
    .execute(&mut *tx)
    .await?;
    let account = sqlx::query!(
        r#"select email, (email_verified_at is not null) as "verified!" from users where id = $1"#,
        user_id
    )
    .fetch_optional(&mut *tx)
    .await?
    // The account was deleted between the extractor and here. There is no session any more, which
    // is what every other route says when a bearer names nobody.
    .ok_or(AppError::Unauthorized)?;
    if !account.verified {
        return Err(AppError::EmailUnverified);
    }
    let taste = !ai.is_unlimited(&account.email);
    if taste {
        let used = sqlx::query_scalar!(
            r#"select count(*) as "n!" from ai_usage
                where user_id = $1 and taste and id = action_id"#,
            user_id
        )
        .fetch_one(&mut *tx)
        .await?;
        if used >= i64::from(ai.taste_actions) {
            return Err(AppError::AiAllowanceUsed);
        }
        // A UTC day, not a rolling window: an operator reading the ledger and the API counting it
        // have to mean the same day, and "since midnight UTC" is the only boundary that needs no
        // explanation.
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
    }
    sqlx::query!(
        // The reservation row names itself as its own action; see the comment above.
        "insert into ai_usage (id, action_id, user_id, inventory_id, kind, provider, model, taste)
         values ($1, $1, $2, $3, $4, $5, $6, $7)",
        id,
        user_id,
        inventory_id,
        kind.as_str(),
        provider.name(),
        provider.model(),
        taste,
    )
    .execute(&mut *tx)
    .await?;
    tx.commit().await?;
    Ok(Reservation {
        id,
        action_id: id,
        taste,
    })
}

/// How many AI actions this account has left, or `None` when no allowance applies to it: an `all`
/// instance, or an address on the unlimited list. `None` is what a client shows as no counter at
/// all, rather than as a zero.
pub async fn taste_remaining(
    pool: &PgPool,
    ai: &AiConfig,
    user_id: Uuid,
    email: &str,
) -> AppResult<Option<i64>> {
    if ai.access == AiAccess::All || ai.is_unlimited(email) {
        return Ok(None);
    }
    let used = sqlx::query_scalar!(
        r#"select count(*) as "n!" from ai_usage
            where user_id = $1 and taste and id = action_id"#,
        user_id
    )
    .fetch_one(pool)
    .await?;
    Ok(Some((i64::from(ai.taste_actions) - used).max(0)))
}

/// Writes what the call actually cost onto its row.
///
/// The two counts are clamped into the `integer` columns they land in: a provider reporting more
/// tokens than an i32 can hold is a provider bug, and a failed insert would lose the whole row
/// rather than record an implausible number.
pub async fn settle(pool: &PgPool, id: Uuid, usage: Usage, ai: &AiConfig) -> AppResult<()> {
    let cost = cost_micro_usd(usage, ai);
    sqlx::query!(
        "update ai_usage set input_tokens = $2, output_tokens = $3, cost_micro_usd = $4
         where id = $1",
        id,
        i32::try_from(usage.input_tokens).unwrap_or(i32::MAX).max(0),
        i32::try_from(usage.output_tokens)
            .unwrap_or(i32::MAX)
            .max(0),
        cost,
    )
    .execute(pool)
    .await?;
    Ok(())
}

/// Hands the action back: the call cost nothing, so it charges nothing. The row is deleted rather
/// than zeroed, because a row of zeroes reads as a call that was free and this was a call that
/// never happened.
pub async fn release(pool: &PgPool, id: Uuid) -> AppResult<()> {
    sqlx::query!("delete from ai_usage where id = $1", id)
        .execute(pool)
        .await?;
    Ok(())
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
/// The action's own `user_id`, `inventory_id`, `kind` and `taste` are COPIED from the reservation
/// row rather than taken as arguments, deliberately: an attached row that disagreed with its
/// action about whether it counted against the allowance would be a row that quietly changed what
/// somebody spent.
pub async fn attach(
    pool: &PgPool,
    reservation: &Reservation,
    provider: &dyn crate::ai::provider::AiProvider,
    usage: Usage,
    ai: &AiConfig,
) -> AppResult<Uuid> {
    let id = Uuid::now_v7();
    sqlx::query!(
        "insert into ai_usage (id, action_id, user_id, inventory_id, kind, provider, model,
                               input_tokens, output_tokens, cost_micro_usd, taste)
         select $1, a.action_id, a.user_id, a.inventory_id, a.kind, $3, $4, $5, $6, $7, a.taste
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

    /// The two kinds are the two the table's check constraint admits, spelled the same way here
    /// and there. `ask` exists as a value in this slice and as nothing else.
    /// Mutation: rename `Draft`'s string to "drafts" -> the insert in `reserve` violates the
    /// constraint and every draft test fails; this assertion fails first.
    #[test]
    fn the_kinds_are_the_two_the_table_admits() {
        assert_eq!(Kind::Draft.as_str(), "draft");
        assert_eq!(Kind::Ask.as_str(), "ask");
    }
}
