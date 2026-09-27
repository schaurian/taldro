-- Who spent an action, in a name that outlives the account (issue #349).
--
-- `user_id` is `on delete set null` (0006) while `plan_claims.user_id` is `on delete cascade`
-- (0011), so deleting an account anonymised its ledger rows AND released its claim. The per-person
-- (Home) bucket counts a row only when it names the acting account and a seat is held by whoever
-- spent in the period, so the same key redeemed by a second account after a delete opened a fresh
-- month's allowance and a free seat. A pooled plan (Teams, Enterprise) never noticed: it counts
-- every row of the customer whoever wrote it.
--
-- `spender` is the account id as it was at reservation, and it is deliberately NOT a foreign key,
-- for the reason `plan_subject` is not one (0012): an account that is gone must not take the cost
-- of its calls out of the ledger, and the seat it held for the period it spent in stays held --
-- exactly as a member who was merely REMOVED keeps theirs, which is the sold semantics of a Home
-- seat: one seat per period, whoever sat in it.
--
-- After the account is deleted this column is a random uuid with no row behind it: it identifies
-- nobody and is not personal data. `user_id` keeps its foreign key and its `set null`, so the
-- anonymisation of who-did-what after a deletion is unchanged.
--
-- Additive, like every migration here.
alter table ai_usage add column spender uuid;

-- Every row that named an account gets the spender it will still name once that account is gone.
-- Rows already anonymised before this migration ran cannot be attributed now: nothing on the row
-- or beside it records who they belonged to. They keep `spender is null`, count in no per-person
-- bucket and hold no seat -- the behaviour they had yesterday, for the handful of rows that
-- predate the rule.
update ai_usage set spender = user_id where user_id is not null;

-- The rule, in the only form that is true of every row already here. The narrower statement --
-- a row with `plan_subject is not null` names a spender -- is what the per-person bucket actually
-- needs, but a plan row whose account was deleted before this migration has no account to name and
-- would fail it, so it could only be added `not valid`, which checks nothing that exists and
-- refuses the `outcome` updates (`settle`, `sweep_abandoned`) that later touch such a row. This
-- form is equivalent where it matters: every insert into `ai_usage` names the acting account
-- (`ai::ledger::reserve`, `reserve_on_plan`, `reserve_taste`, and `attach`, which copies its
-- action's), so on the per-person path "names an account" and "names a spender" are one statement.
alter table ai_usage add constraint ai_usage_spender_names_the_account
  check (user_id is null or spender is not null);

-- No index. The allowance walk reads one customer's action rows
-- (`ai_usage_plan_period_idx (plan_subject, plan_period_start) where ... and id = action_id`, 0012)
-- and groups the rows it already has by `spender`; nothing searches by spender.
