-- The AI usage ledger (AI design 2026-09-17, "Autofill from photo"; the money rules of
-- docs/strategy/2026-09-17-plan.md). One row per provider call, written BEFORE the call and
-- settled after it -- which is what makes the row a reservation as well as a record: two
-- concurrent calls cannot both spend the last free action, because the first one's row is
-- already there when the second one counts.
--
-- Additive, like every migration here.
create table ai_usage (
  id             uuid primary key,
  -- Nullable, and set null rather than cascade (coordinator ruling, 2026-09-18): this ledger is
  -- the cost record the price list is built from, so deleting an account anonymises its rows and
  -- must not remove what was spent. Known limit, accepted: an address that deletes its account
  -- and registers again gets a fresh taste; the daily cap and the provider's own spend limit
  -- bound how much that can cost.
  user_id        uuid references users (id) on delete set null,
  -- Nullable, and set null rather than cascade: a deleted inventory must not take the cost of
  -- the calls it caused out of the ledger, because the bill for them was still paid.
  inventory_id   uuid references inventories (id) on delete set null,
  kind           text not null check (kind in ('draft','ask')),
  -- The provider and model as they were at the time, not a foreign key into the configuration:
  -- the configuration is environment and changes without telling anyone, and a ledger read a
  -- year later has to say what actually produced the numbers.
  provider       text not null,
  model          text not null,
  input_tokens   integer not null default 0 check (input_tokens >= 0),
  output_tokens  integer not null default 0 check (output_tokens >= 0),
  -- Micro-USD, because one token at $P per million tokens costs exactly P micro-USD, so every
  -- cost here is whole-number arithmetic two people can reproduce. NULL means the instance
  -- configured no price list -- "unknown", which is not the same statement as "free".
  cost_micro_usd bigint check (cost_micro_usd >= 0),
  -- True exactly when this row counted against a taste allowance and the instance's daily cap.
  -- An `all` instance and an address on TALDRO_AI_UNLIMITED_EMAILS both write false, so an
  -- exempt account never eats the ceiling the taste accounts share.
  taste          boolean not null default false,
  created_at     timestamptz not null default now()
);

-- What a person's own usage list reads.
create index ai_usage_user_idx on ai_usage (user_id, created_at desc);
-- The lifetime allowance: a count per user over taste rows only, which is the statement every
-- reservation under `taste` makes.
create index ai_usage_taste_user_idx on ai_usage (user_id) where taste;
-- The instance's daily cap: a count over one UTC day of taste rows.
create index ai_usage_taste_day_idx on ai_usage (created_at) where taste;
