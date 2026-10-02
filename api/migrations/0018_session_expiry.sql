-- Login sessions expire on the server (security audit L4): `issue_token` now sets
-- `expires_at = now() + 30 days` on every session it creates. The sessions made before that carry
-- no expiry, so they get the same lifetime counted from when they were made; the hourly token
-- sweep deletes the ones already past it. Data only, no schema change: a pod still running the
-- previous release reads `expires_at` the same way (its extractor already refuses an expired
-- token), so the rollout needs nothing in between.
update api_tokens
   set expires_at = created_at + interval '30 days'
 where kind = 'session' and expires_at is null;
