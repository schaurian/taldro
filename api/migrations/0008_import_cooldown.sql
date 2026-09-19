-- One import per user per minute. Per user rather than per inventory, because the inventory an
-- import creates does not exist when the rule has to be applied, and in Postgres rather than in
-- memory because this cooldown guards a hundred megabytes of upload and a whole inventory being
-- rebuilt -- not, as the per-minute AI brake does, a nuisance.
alter table users add column last_import_at timestamptz;
