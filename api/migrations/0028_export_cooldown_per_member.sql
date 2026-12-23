-- The export cooldown, per member (2026-12-23). Keyed on the inventory alone (0005), the one
-- minute was shared by everybody who could export it: a viewer, or a read-only token, exporting
-- once a minute kept the owner out with 429 for as long as it kept going. One row per (inventory,
-- user) that has ever exported, gone with either.
--
-- Additive: `inventories.last_export_at` stays and is no longer written or read, so a pod still
-- running the previous release during a rollout keeps working against this schema.
create table export_cooldowns (
  inventory_id   uuid not null references inventories (id) on delete cascade,
  user_id        uuid not null references users (id) on delete cascade,
  last_export_at timestamptz not null,
  primary key (inventory_id, user_id)
);
create index export_cooldowns_user_idx on export_cooldowns (user_id);
