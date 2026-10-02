-- Who an owner removed from which inventory, and when (security audit M3). `invites::redeem`
-- refuses an invite created before the removal, so a removed member cannot walk back in on the
-- link that let them in the first time; a NEW invite still works. One row per pair, the latest
-- removal winning. Additive: the previous release never reads it.
create table member_removals (
  inventory_id uuid not null references inventories (id) on delete cascade,
  user_id      uuid not null references users (id) on delete cascade,
  removed_at   timestamptz not null default now(),
  primary key (inventory_id, user_id)
);
