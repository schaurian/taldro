-- One key per tag or number for "is this the same string" (security review 2026-12-25): NFKC,
-- then full Unicode case folding, so `BOX`, `box` and the fullwidth `ｂｏｘ` cannot be three tags
-- of one inventory. `items::tags::claim` judges a claim on this key; the primary key on the exact
-- text stays as it is.
--
-- Computed HERE and only here, by a trigger, so the key the API compares and the key a row holds
-- cannot come from two implementations, and an insert by the previous release's binary during
-- the rolling deploy gets one too. `pg_unicode_fast` is the builtin collation, present on every
-- PostgreSQL 18 whatever its locale: `casefold` under a `C` database would fold ASCII alone.
--
-- Existing rows get their key and keep their text. Two that already collide are left alone --
-- which is why the index is not unique; the rule applies to new claims.
create function taldro_tag_key(t text) returns text
  language sql immutable strict parallel safe
  return casefold(normalize(t, NFKC) collate pg_unicode_fast);

alter table item_tags add column tag_key text;
update item_tags set tag_key = taldro_tag_key(tag);
create index item_tags_key_idx on item_tags (inventory_id, tag_key);

create function item_tags_set_key() returns trigger
  language plpgsql as $$
begin
  new.tag_key := taldro_tag_key(new.tag);
  return new;
end
$$;

create trigger item_tags_set_key
  before insert or update of tag on item_tags
  for each row execute function item_tags_set_key();
