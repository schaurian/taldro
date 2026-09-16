-- The export cooldown (export design, "Cooldown"): one export per inventory per 60 s. The state is
-- one nullable column, because the rule is "when was the last one" and nothing else -- a table of
-- export attempts would be a log nobody reads and a row nobody deletes.
--
-- Additive, like every migration here: a nullable column with no default, so the rewrite is a
-- catalogue change and every existing inventory reads as "never exported", which is what it is.
alter table inventories add column last_export_at timestamptz;
