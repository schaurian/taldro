-- Item numbers (spec section 9, "Numbers"): every item an inventory creates gets a number,
-- 000-000 to 999-999, from a per-inventory counter. A number is a row of `item_tags` with
-- `kind = 'number'`, so it shares the tag namespace: one string per inventory, whoever holds it,
-- and a lookup finds an item by its number exactly as it finds one by a tag.
--
-- Additive only. Production's database is never rolled back, so every statement here adds a
-- column, relaxes a constraint the old code never relied on, or adds one the old data satisfies.

alter table item_tags
  add column kind text not null default 'tag' check (kind in ('tag', 'number'));

-- A purged item's number outlives it as a RETIRED number: the row stays, `item_id` null, so the
-- string stays taken in the inventory. Only a number may be retired; a tag goes with its item.
alter table item_tags alter column item_id drop not null;
alter table item_tags
  add constraint item_tags_holder_check check (kind = 'number' or item_id is not null);

-- A retired row no longer reaches its inventory through the item foreign key, whose MATCH SIMPLE
-- check is skipped when `item_id` is null. This one takes it with the inventory. The primary key
-- leads with `inventory_id`, so the cascade has its index.
alter table item_tags
  add constraint item_tags_inventory_id_fkey
  foreign key (inventory_id) references inventories (id) on delete cascade;

-- At most one number per item. Retired rows carry a null `item_id` and nulls are distinct in a
-- unique index, so any number of them may exist.
create unique index item_tags_one_number_idx on item_tags (item_id) where kind = 'number';

alter table inventories
  add column numbering text not null default 'auto' check (numbering in ('auto', 'off')),
  -- The next number the counter tries. 1 000 000 is one past 999-999: the counter is exhausted.
  add column next_number integer not null default 0 check (next_number >= 0 and next_number <= 1000000),
  -- false: a purged item's number is retired and never used again. true: purge frees it.
  add column reuse_numbers boolean not null default false;

-- `tags` lists only tags now, and the number has a column of its own. `create or replace` keeps
-- every existing column in place and appends `number`, which is all it permits.
create or replace view items_view as
select
  i.id, i.inventory_id, i.parent_id, i.name, i.description, i.quantity, i.properties,
  i.deleted_at, i.deletion_id, i.created_at, i.updated_at,
  coalesce((select array_agg(t.tag order by t.tag) from item_tags t
            where t.item_id = i.id and t.kind = 'tag'), '{}'::text[]) as tags,
  (select count(*) from items c where c.parent_id = i.id and c.deleted_at is null) as child_count,
  img.mime       as image_mime,
  img.size       as image_size,
  img.width      as image_width,
  img.height     as image_height,
  img.updated_at as image_updated_at,
  (select t.tag from item_tags t where t.item_id = i.id and t.kind = 'number') as number
from items i
left join item_images img on img.item_id = i.id;

-- Backfill. Every LIVE item without a number gets one, per inventory, in `created_at, id` order,
-- starting at 000-000 and skipping every string the inventory already holds, tag or number. Each
-- inventory's counter then sits one past the last number handed out. Trashed items get none: a
-- number is for what is on the shelf, and restoring an item does not number it either.
--
-- One statement between the markers below; `tests/numbers.rs` runs exactly this text against
-- numberless items, because a migration that has already run cannot be run again by the test
-- harness. Keep the markers and keep it one statement.
--
-- The candidate series per inventory is bounded: an inventory needing k numbers skips at most as
-- many strings as it holds, so k plus that count candidates always suffice, capped at 999 999.
-- backfill:begin
with need as (
  select i.id, i.inventory_id,
         row_number() over (partition by i.inventory_id order by i.created_at, i.id) as k
  from items i
  where i.deleted_at is null
    and not exists (select 1 from item_tags t where t.item_id = i.id and t.kind = 'number')
),
sizes as (
  select n.inventory_id, count(*) as needed,
         (select count(*) from item_tags t where t.inventory_id = n.inventory_id) as held
  from need n
  group by n.inventory_id
),
candidates as (
  select s.inventory_id, g.n,
         row_number() over (partition by s.inventory_id order by g.n) as k
  from sizes s
  cross join lateral generate_series(0, least(999999, s.needed + s.held - 1)::integer) as g(n)
  where not exists (
    select 1 from item_tags t
    where t.inventory_id = s.inventory_id
      and t.tag = lpad((g.n / 1000)::text, 3, '0') || '-' || lpad((g.n % 1000)::text, 3, '0')
  )
),
assigned as (
  select need.id, need.inventory_id, c.n
  from need
  join candidates c on c.inventory_id = need.inventory_id and c.k = need.k
),
inserted as (
  insert into item_tags (inventory_id, tag, item_id, kind)
  select a.inventory_id, lpad((a.n / 1000)::text, 3, '0') || '-' || lpad((a.n % 1000)::text, 3, '0'),
         a.id, 'number'
  from assigned a
  returning 1
)
update inventories inv
set next_number = greatest(inv.next_number, highest.n + 1)
from (select inventory_id, max(n) as n from assigned group by inventory_id) as highest
where inv.id = highest.inventory_id;
-- backfill:end
