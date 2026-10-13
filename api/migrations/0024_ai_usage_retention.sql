-- Retention for the AI ledger: a request's row is kept twelve months, then folded into anonymous
-- monthly totals and deleted (`ai::retention`, run by the hourly task).
--
-- Deleting a row must not change what anybody is allowed to spend, and two counters are computed
-- from these rows:
--
-- * The taste is a LIFETIME allowance counted per account. `users.ai_taste_retired` holds how many
--   of the account's taste actions the retention removed from the ledger, and the count adds it to
--   the rows still there. It is a count of retired rows, not of all actions: a reservation the
--   provider never accepted is still handed back by deleting its row (`ledger::release`), with no
--   counter to keep in step. Nothing has been retired before this migration, so 0 is exact for
--   every existing account -- that is the backfill.
--
-- * A plan's allowance is a walk over EVERY period of the customer's chain (`plan::allowance`):
--   a period's spending consumes the oldest grant still valid, so what was spent a year ago decides
--   which grants are left today, and forgetting it would hand a heavy user up to three months'
--   allowance back. `ai_usage_plan_spent` keeps exactly what the walk reads -- actions per
--   customer, spender and period -- for the rows the retention removed.
--
-- Additive, like every migration here.

alter table users
  add column ai_taste_retired integer not null default 0 check (ai_taste_retired >= 0);

comment on column users.ai_taste_retired is
  'Taste actions of this account whose ai_usage rows the twelve-month retention deleted. The lifetime taste allowance counts these plus the taste action rows still in ai_usage.';

-- The anonymous half: what the instance spent, by month and by what produced it. No account, no
-- inventory, no customer -- nothing in a row here says who.
create table ai_usage_monthly (
  -- The first day of the UTC month the calls were made in.
  month          date not null,
  kind           text not null,
  provider       text not null,
  model          text not null,
  taste          boolean not null,
  -- Whether a plan paid (the row carried a `plan_subject`); which plan is not kept.
  on_plan        boolean not null,
  outcome        text not null,
  -- Provider calls, and the actions among them (`id = action_id`).
  calls          bigint not null check (calls >= 0),
  actions        bigint not null check (actions >= 0),
  input_tokens   bigint not null check (input_tokens >= 0),
  output_tokens  bigint not null check (output_tokens >= 0),
  -- The sum of the known costs; `unpriced_calls` is how many calls had none (NULL means unknown,
  -- never free, on the ledger as here).
  cost_micro_usd bigint not null check (cost_micro_usd >= 0),
  unpriced_calls bigint not null check (unpriced_calls >= 0),
  primary key (month, kind, provider, model, taste, on_plan, outcome)
);

-- A plan's spending in a period, for the rows the retention removed. `spender` is the ledger's
-- (0015): an account id while the account exists, a random uuid once it is deleted
-- (`ai::retention::forget_account`), and null on rows that predate it.
create table ai_usage_plan_spent (
  plan_subject      text not null,
  spender           uuid,
  plan_period_start timestamptz not null,
  actions           bigint not null check (actions >= 0),
  constraint ai_usage_plan_spent_key unique nulls not distinct (plan_subject, spender, plan_period_start)
);

-- What the retention reads every hour: the rows past the cutoff.
create index ai_usage_created_idx on ai_usage (created_at);
