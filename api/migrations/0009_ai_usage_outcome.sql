-- What became of the provider call each ledger row reserved (hardening review before 0.12.0).
--
-- The rule this column exists to record: a reservation is DELETED only when the provider
-- demonstrably never accepted the request. Everything it accepted is KEPT and counted, because a
-- request that reached the model has usually been generated -- and generated tokens are billed
-- whatever this API made of the answer, including to a client that gave up at 25 seconds.
--
-- Additive, like every migration here. The default is 'ok': every row written before this
-- migration was settled by a handler that saw an answer.
alter table ai_usage
  add column outcome text not null default 'ok'
  check (outcome in ('reserved','ok','provider_error','timeout','unparsed','abandoned'));

comment on column ai_usage.outcome is
  'reserved: written, the provider not yet answered. ok: answered and settled. provider_error: answered, reported what it billed, produced nothing usable. timeout / unparsed: the request was accepted and the cost is unknown -- tokens 0 with a NULL cost means unknown, never free. abandoned: a reservation whose handler never came back; the hourly sweep names it after ten minutes.';

-- Exactly the rows the hourly sweep reads: tiny, because a reservation is only ever 'reserved'
-- for the length of one provider call.
create index ai_usage_reserved_idx on ai_usage (created_at) where outcome = 'reserved';
