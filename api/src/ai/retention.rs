//! How long the AI ledger keeps a request (privacy policy, "AI usage records").
//!
//! An `ai_usage` row names the account, the inventory and the customer behind one provider call.
//! It is kept [`RETENTION_MONTHS`]; after that the hourly task folds it into anonymous monthly
//! totals (`ai_usage_monthly`: month, kind, provider, model, outcome, counts, tokens, cost) and
//! deletes it.
//!
//! Two allowances are computed from these rows, and deleting one must not hand anything back
//! (migration 0024):
//!
//! - the taste, a lifetime count per account: the account's retired taste actions go onto
//!   `users.ai_taste_retired`, which `ledger::reserve_taste` and `ledger::taste_remaining` add to
//!   the rows still there;
//! - a plan's allowance, a walk over every period of the customer's chain: the retired actions
//!   go into `ai_usage_plan_spent` per customer, spender and period, which `plan::charge::account`
//!   reads beside the ledger. Nothing of a plan row survives but that count.
//!
//! Deleting an account takes its id off the ledger at once, whatever the rows' age:
//! [`forget_account`].
//!
//! One statement, so it is exactly-once without a lock: the delete is the source of every total,
//! and a second run (another replica, the next hour) that reaches the same rows waits on the first
//! one's row locks and then finds them gone. A reader of either allowance counts in one statement
//! too, so it sees the rows or their totals, never both and never neither.

use sqlx::PgPool;

use crate::error::AppResult;

/// How long a request's ledger row is kept, in months. The privacy policy states this number.
pub const RETENTION_MONTHS: i32 = 12;

/// Folds every ledger row older than [`RETENTION_MONTHS`] into the totals and deletes it.
/// Returns how many rows it deleted, for the metric.
pub async fn retire_old(pool: &PgPool) -> AppResult<u64> {
    let rows = sqlx::query_scalar!(
        r#"with gone as (
             delete from ai_usage
              where created_at < now() - make_interval(months => $1)
             returning created_at, kind, provider, model, taste, outcome, input_tokens,
                       output_tokens, cost_micro_usd, user_id, spender, plan_subject,
                       plan_period_start, (id = action_id) as action
           ),
           monthly as (
             insert into ai_usage_monthly (month, kind, provider, model, taste, on_plan, outcome,
                                           calls, actions, input_tokens, output_tokens,
                                           cost_micro_usd, unpriced_calls)
             select (date_trunc('month', created_at at time zone 'utc'))::date, kind, provider,
                    model, taste, plan_subject is not null, outcome,
                    count(*), count(*) filter (where action),
                    coalesce(sum(input_tokens), 0), coalesce(sum(output_tokens), 0),
                    coalesce(sum(cost_micro_usd), 0)::bigint,
                    count(*) filter (where cost_micro_usd is null)
               from gone
              group by 1, 2, 3, 4, 5, 6, 7
             on conflict (month, kind, provider, model, taste, on_plan, outcome) do update
                set calls = ai_usage_monthly.calls + excluded.calls,
                    actions = ai_usage_monthly.actions + excluded.actions,
                    input_tokens = ai_usage_monthly.input_tokens + excluded.input_tokens,
                    output_tokens = ai_usage_monthly.output_tokens + excluded.output_tokens,
                    cost_micro_usd = ai_usage_monthly.cost_micro_usd + excluded.cost_micro_usd,
                    unpriced_calls = ai_usage_monthly.unpriced_calls + excluded.unpriced_calls
           ),
           plan as (
             insert into ai_usage_plan_spent (plan_subject, spender, plan_period_start, actions)
             select plan_subject, spender, plan_period_start, count(*)
               from gone
              where action and plan_subject is not null
              group by plan_subject, spender, plan_period_start
             on conflict on constraint ai_usage_plan_spent_key do update
                set actions = ai_usage_plan_spent.actions + excluded.actions
           ),
           taste as (
             update users u set ai_taste_retired = u.ai_taste_retired + t.n
               from (select user_id, count(*)::int as n
                       from gone
                      where action and taste and user_id is not null
                      group by user_id) t
              where u.id = t.user_id
           )
           select count(*) as "n!" from gone"#,
        RETENTION_MONTHS
    )
    .fetch_one(pool)
    .await?;
    Ok(u64::try_from(rows).unwrap_or(0))
}

/// Takes a deleted account's id off the AI ledger. Call it inside the deleting transaction, before
/// `delete from users`, with the account row held FOR UPDATE.
///
/// The id is the account's. `user_id` would go null by its foreign key anyway;
/// `spender` (migration 0015) has none, and kept the former id until now. A row no plan paid
/// for needs no spender at all. A plan's row does -- the seat its spender sat in stays held
/// for the period (#349) -- so it gets ONE fresh random uuid for this deletion: still one
/// spender, now a name nobody can trace back to the account. The retired plan totals
/// (migration 0024) are renamed the same way. By `user_id`, which has an index: every row that
/// names an account names it in both columns (`ai_usage_spender_names_the_account`, and every
/// insert writes the two from one value), and the caller holds the account row FOR UPDATE, so no
/// reservation can add one in between.
pub async fn forget_account(
    tx: &mut sqlx::Transaction<'_, sqlx::Postgres>,
    user_id: uuid::Uuid,
) -> AppResult<()> {
    sqlx::query!(
        "with pseudonym as materialized (select gen_random_uuid() as id),
              ledger as (
                update ai_usage
                   set user_id = null,
                       spender = case when plan_subject is null then null
                                      else (select id from pseudonym) end
                 where user_id = $1
              )
         update ai_usage_plan_spent set spender = (select id from pseudonym) where spender = $1",
        user_id
    )
    .execute(&mut **tx)
    .await?;
    Ok(())
}
