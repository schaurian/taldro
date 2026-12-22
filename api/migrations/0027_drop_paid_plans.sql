-- Paid plans are gone (owner, 2026-12-22: "There should be no paid plans. It's open source and
-- self hosted only."). This drops what only they used: the redeemed keys (0011), the plan
-- attribution on the AI ledger (0012), the per-person spender the Home seats were counted by
-- (0015), the retired plan totals (0024), and the `on_plan` split of the anonymous monthly totals.
--
-- NOT additive, unlike every migration before it, on the owner's explicit order: a binary older
-- than this one writes `plan_subject` and `spender` and fails against this schema, so a rollback
-- past it needs the database restored too.
--
-- What stays: `ai_usage.taste` and `users.ai_taste_retired`, the operator's per-account AI cap
-- (`TALDRO_AI_ACCESS=taste`), which is configuration, not a price.

drop table plan_claims;
drop table ai_usage_plan_spent;

alter table ai_usage drop constraint ai_usage_plan_attribution;
drop index ai_usage_plan_period_idx;
alter table ai_usage
  drop column plan_subject,
  drop column plan_key_id,
  drop column plan_period_start;

alter table ai_usage drop constraint ai_usage_spender_names_the_account;
alter table ai_usage drop column spender;

-- `on_plan` is part of the monthly totals' primary key, so two rows that differ only in it become
-- one: the counters are summed into it, and nothing is lost.
create temporary table ai_usage_monthly_merged on commit drop as
  select month, kind, provider, model, taste, outcome,
         sum(calls)::bigint          as calls,
         sum(actions)::bigint        as actions,
         sum(input_tokens)::bigint   as input_tokens,
         sum(output_tokens)::bigint  as output_tokens,
         sum(cost_micro_usd)::bigint as cost_micro_usd,
         sum(unpriced_calls)::bigint as unpriced_calls
    from ai_usage_monthly
   group by month, kind, provider, model, taste, outcome;

delete from ai_usage_monthly;
alter table ai_usage_monthly drop constraint ai_usage_monthly_pkey;
alter table ai_usage_monthly drop column on_plan;
alter table ai_usage_monthly add primary key (month, kind, provider, model, taste, outcome);

insert into ai_usage_monthly (month, kind, provider, model, taste, outcome, calls, actions,
                              input_tokens, output_tokens, cost_micro_usd, unpriced_calls)
  select month, kind, provider, model, taste, outcome, calls, actions, input_tokens,
         output_tokens, cost_micro_usd, unpriced_calls
    from ai_usage_monthly_merged;
