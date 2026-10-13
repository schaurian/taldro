-- Demo instance (docs/superpowers/specs/2026-10-13-demo-instance-design.md, *Data*). Additive: four
-- new tables, written only with TALDRO_DEMO=on, and the one row of demo_state.
create table demo_templates (
  lang         text primary key check (lang in ('en', 'de')),
  inventory_id uuid not null unique references inventories (id) on delete cascade,
  checksum     text not null,
  item_count   integer not null,
  built_at     timestamptz not null default now()
);

create table demo_guests (
  user_id    uuid primary key references users (id) on delete cascade,
  lang       text not null check (lang in ('en', 'de')),
  created_at timestamptz not null default now(),
  expires_at timestamptz not null
);
create index demo_guests_expires_idx on demo_guests (expires_at);

-- One row per demo that was started. `network` is the SHA-256 of ClientIp::network_key(), never
-- the address. Deleted after two days by the nightly reset.
create table demo_starts (
  id         uuid primary key,
  network    bytea not null,
  created_at timestamptz not null default now()
);
create index demo_starts_network_idx on demo_starts (network, created_at);
create index demo_starts_created_idx on demo_starts (created_at);

create table demo_state (
  id            smallint primary key check (id = 1),
  last_reset_on date
);
insert into demo_state (id, last_reset_on) values (1, null);
