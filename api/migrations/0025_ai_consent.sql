-- The person's explicit permission to send their content (a photo, a question, a receipt) to the
-- AI provider: App Store guideline 5.1.2(i). Null is "not asked yet or said no", and every AI
-- route answers 403 `ai_consent_required` until it is set. Existing accounts are deliberately NOT
-- backfilled: they are asked on their next AI use like everybody else.
alter table users add column ai_consent_at timestamptz;
