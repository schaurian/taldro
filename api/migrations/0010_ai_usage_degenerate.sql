-- An answer that says nothing is its own outcome (#290).
--
-- On staging one ask of three came back as the single character ',' -- billed, and useless to the
-- person who paid an action for it. The API now refuses to show such an answer (no letter and no
-- digit in it) and settles its row as 'degenerate': kept and counted like 'ok', because the
-- provider billed the tokens, but under a word an operator can count.
--
-- Additive: the check admits one more word and nothing that was admitted before is refused. A
-- binary from before this migration never writes it. 0009 declared the check inline, so Postgres
-- named it <table>_<column>_check.
alter table ai_usage drop constraint ai_usage_outcome_check;
alter table ai_usage add constraint ai_usage_outcome_check
  check (outcome in ('reserved','ok','provider_error','timeout','unparsed','abandoned','degenerate'));

comment on column ai_usage.outcome is
  'reserved: written, the provider not yet answered. ok: answered and settled. provider_error: answered, reported what it billed, produced nothing usable. timeout / unparsed: the request was accepted and the cost is unknown -- tokens 0 with a NULL cost means unknown, never free. abandoned: a reservation whose handler never came back; the hourly sweep names it after ten minutes. degenerate: answered and billed, and the answer had no letter or digit in it; the person was told there was no answer.';
