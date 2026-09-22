-- Plan attribution on the AI ledger (plans design, *Allowances*; issue #186).
--
-- Written at reservation time, before the provider is dialled, like everything else on the row,
-- so a period boundary crossed mid-request cannot move a row between periods. Attribution is by
-- `sub` -- the customer, stable across renewals -- so the rollover chain survives one; the key id
-- is recorded beside it for the audit trail. A taste row carries none of the three, and neither
-- does an `all` instance's: it counts nothing.
--
-- `plan_subject` is deliberately not a foreign key: a released claim or a deleted account must not
-- take the cost of its calls out of the ledger, and an invoice must be reconstructable a year on.
alter table ai_usage
  add column plan_subject      text,
  add column plan_key_id       text,
  add column plan_period_start timestamptz;

alter table ai_usage add constraint ai_usage_plan_attribution check (
  ((plan_subject is null) = (plan_key_id is null))
  and ((plan_subject is null) = (plan_period_start is null))
  and not (taste and plan_subject is not null)
);

-- Exactly what an allowance walk reads: one customer's action rows, by period.
create index ai_usage_plan_period_idx on ai_usage (plan_subject, plan_period_start)
  where plan_subject is not null and id = action_id;
