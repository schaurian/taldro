-- Plan claims (plans design, *How a plan reaches a server* and *Data model*; issue #186).
--
-- One row per plan key an account redeemed on this server. The row stores the KEY, not the plan
-- it grants: every read re-verifies the key and re-reads its claims, so a bug in redemption cannot
-- grant more than the key says and a row can never disagree with the key it came from. `plan`
-- and `expires_at` are copied out only so an operator can ask "which claims lapse this month"
-- in one query; nothing in the API reads them.
--
-- Additive, like every migration here. 0004 stays reserved for the parked localisation migration.
create table plan_claims (
  key_id      text primary key,                      -- the key's jti
  subject     text not null,                         -- the key's sub: the customer, stable across renewals
  user_id     uuid not null references users (id) on delete cascade,
  key         text not null,
  plan        text not null check (plan in ('home', 'teams', 'enterprise')),
  expires_at  timestamptz not null,
  redeemed_at timestamptz not null default now(),
  released_at timestamptz
);

-- One live claim per customer. A renewal releases its predecessor in the same transaction; two
-- accounts racing for one customer cannot both win, because this index -- not a read before the
-- write -- is what refuses the second.
create unique index plan_claims_subject_idx on plan_claims (subject) where released_at is null;
-- What coverage reads on every write to an inventory: the live claims of its owners.
create index plan_claims_user_idx on plan_claims (user_id) where released_at is null;
-- The key chain an allowance walks: every claim of one customer, released or not.
create index plan_claims_subject_all_idx on plan_claims (subject);
