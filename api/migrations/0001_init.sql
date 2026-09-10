create table users (
  id            uuid primary key,
  email         text not null,
  password_hash text not null,
  display_name  text not null,
  created_at    timestamptz not null default now(),
  updated_at    timestamptz not null default now()
);
create unique index users_email_key on users (email);

create table api_tokens (
  id           uuid primary key,
  user_id      uuid not null references users (id) on delete cascade,
  token_hash   bytea not null unique,
  name         text not null,
  created_at   timestamptz not null default now(),
  last_used_at timestamptz
);
create index api_tokens_user_idx on api_tokens (user_id);

create table inventories (
  id         uuid primary key,
  name       text not null,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table memberships (
  inventory_id uuid not null references inventories (id) on delete cascade,
  user_id      uuid not null references users (id) on delete cascade,
  role         text not null check (role in ('owner', 'editor', 'viewer')),
  created_at   timestamptz not null default now(),
  primary key (inventory_id, user_id)
);
create index memberships_user_idx on memberships (user_id);

create table invites (
  id           uuid primary key,
  inventory_id uuid not null references inventories (id) on delete cascade,
  code         text not null unique,
  role         text not null check (role in ('owner', 'editor', 'viewer')),
  created_by   uuid not null references users (id) on delete cascade,
  expires_at   timestamptz,
  max_uses     integer check (max_uses > 0),
  uses         integer not null default 0,
  created_at   timestamptz not null default now()
);

create table items (
  id           uuid primary key,
  inventory_id uuid not null references inventories (id) on delete cascade,
  parent_id    uuid,
  name         text not null,
  description  text not null default '',
  quantity     integer not null default 1 check (quantity >= 0),
  properties   jsonb not null default '{}'::jsonb,
  deleted_at   timestamptz,
  deletion_id  uuid,
  created_at   timestamptz not null default now(),
  updated_at   timestamptz not null default now(),
  unique (id, inventory_id),
  foreign key (parent_id, inventory_id) references items (id, inventory_id) on delete cascade,
  check ((deleted_at is null) = (deletion_id is null))
);
-- The referencing side of the self-referencing FK above. Postgres indexes only the referenced
-- side, and the cascade's lookup sees trashed rows too, so the partial index below cannot serve
-- it: without this one every ON DELETE CASCADE sequentially scans items, once per deleted row.
create index items_parent_idx on items (parent_id, inventory_id);
create index items_inventory_parent_idx on items (inventory_id, parent_id) where deleted_at is null;
create index items_inventory_deleted_idx on items (inventory_id, deleted_at) where deleted_at is not null;
create index items_properties_idx on items using gin (properties);

create table item_tags (
  inventory_id uuid not null,
  tag          text not null,
  item_id      uuid not null,
  created_at   timestamptz not null default now(),
  primary key (inventory_id, tag),
  foreign key (item_id, inventory_id) references items (id, inventory_id) on delete cascade
);
create index item_tags_item_idx on item_tags (item_id);

create table item_images (
  item_id    uuid primary key references items (id) on delete cascade,
  mime       text not null,
  bytes      bytea not null,
  thumb      bytea not null,
  size       integer not null,
  width      integer not null,
  height     integer not null,
  updated_at timestamptz not null default now()
);

-- One row per item with everything a listing needs and nothing heavy: tags aggregated,
-- live child count, image metadata but never image bytes.
create view items_view as
select
  i.id, i.inventory_id, i.parent_id, i.name, i.description, i.quantity, i.properties,
  i.deleted_at, i.deletion_id, i.created_at, i.updated_at,
  coalesce((select array_agg(t.tag order by t.tag) from item_tags t where t.item_id = i.id), '{}'::text[]) as tags,
  (select count(*) from items c where c.parent_id = i.id and c.deleted_at is null) as child_count,
  img.mime       as image_mime,
  img.size       as image_size,
  img.width      as image_width,
  img.height     as image_height,
  img.updated_at as image_updated_at
from items i
left join item_images img on img.item_id = i.id;
