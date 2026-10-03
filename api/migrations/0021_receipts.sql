-- Receipt intake (#377, docs/superpowers/specs/2026-10-02-receipt-intake-design.md, *Data*).
-- Additive: two new tables, a widened check, a column with a default, and the view's columns
-- APPENDED. The previous release reads and writes through the rolling deploy unchanged.
alter table ai_usage drop constraint ai_usage_kind_check;
alter table ai_usage add constraint ai_usage_kind_check
  check (kind in ('draft', 'ask', 'find', 'receipt'));

alter table inventories
  add column default_warranty_months smallint not null default 24
    check (default_warranty_months between 0 and 120);

create table receipts (
  id            uuid primary key,
  inventory_id  uuid not null references inventories (id) on delete cascade,
  created_by    uuid references users (id) on delete set null,
  document_kind text not null check (document_kind in ('image', 'pdf', 'text')),
  mime          text not null check (mime in ('image/jpeg', 'image/png', 'application/pdf', 'text/plain')),
  bytes         bytea not null,
  size          integer not null check (size > 0 and size <= 5242880),
  shop          text check (char_length(shop) <= 120),
  purchased_on  date,
  currency      char(3) check (currency ~ '^[A-Z]{3}$'),
  total_minor   bigint check (total_minor >= 0),
  created_at    timestamptz not null default now(),
  unique (id, inventory_id)
);
create index receipts_sweep on receipts (created_at);

create table item_purchases (
  item_id         uuid primary key,
  inventory_id    uuid not null,
  price_minor     bigint check (price_minor >= 0),
  currency        char(3) check (currency ~ '^[A-Z]{3}$'),
  purchased_on    date,
  shop            text check (char_length(shop) between 1 and 120),
  warranty_until  date,
  warranty_source text check (warranty_source in ('document', 'default', 'manual')),
  receipt_id      uuid,
  updated_at      timestamptz not null default now(),
  foreign key (item_id, inventory_id) references items (id, inventory_id) on delete cascade,
  foreign key (receipt_id, inventory_id) references receipts (id, inventory_id)
    on delete set null (receipt_id),
  check (price_minor is null or currency is not null),
  check ((warranty_until is null) = (warranty_source is null))
);
create index item_purchases_warranty on item_purchases (inventory_id, warranty_until);
create index item_purchases_receipt on item_purchases (receipt_id) where receipt_id is not null;

-- `create or replace` keeps every column of 0002's view in place and appends the purchase.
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
  (select t.tag from item_tags t where t.item_id = i.id and t.kind = 'number') as number,
  p.item_id is not null as has_purchase,
  p.price_minor     as purchase_price_minor,
  p.currency        as purchase_currency,
  p.purchased_on    as purchase_purchased_on,
  p.shop            as purchase_shop,
  p.warranty_until  as purchase_warranty_until,
  p.warranty_source as purchase_warranty_source,
  p.receipt_id      as purchase_receipt_id
from items i
left join item_images img on img.item_id = i.id
left join item_purchases p on p.item_id = i.id;
