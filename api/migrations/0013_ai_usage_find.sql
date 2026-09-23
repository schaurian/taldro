-- `find` joins the two words `ai_usage.kind` admits (#342).
--
-- Finding an item from a photograph is ONE provider call with the DRAFT's own prompt and the
-- draft's own schema, so it is one row of exactly a draft's shape -- under its own word, so an
-- operator counting what the photographs cost can tell the two apart. Reusing 'draft' would
-- have been one fewer migration and would have made that question unanswerable for ever.
--
-- Additive: the constraint is widened and no row changes. `0012_ai_usage_plan.sql` is the
-- highest on main, so this is the next free number.
alter table ai_usage drop constraint ai_usage_kind_check;
alter table ai_usage add constraint ai_usage_kind_check check (kind in ('draft', 'ask', 'find'));
