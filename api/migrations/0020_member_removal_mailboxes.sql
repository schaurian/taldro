-- The second key of a removal (security audit M3, follow-up to 0019). `member_removals` keys on
-- the account, and its row goes with the account: a removed member who deletes it and registers
-- again on the same address was a stranger to the check. This row holds an HMAC of the canonical
-- mailbox (`inventories::mailbox`), never the address, and outlives the account on purpose; it
-- goes with the inventory. Additive: the previous release never reads it.
create table member_removal_mailboxes (
  inventory_id uuid not null references inventories (id) on delete cascade,
  mailbox_hmac bytea not null,
  removed_at   timestamptz not null default now(),
  primary key (inventory_id, mailbox_hmac)
);

-- The HMAC key when `TALDRO_MAILBOX_HMAC_KEY` is unset: 32 bytes of gen_random_uuid (strong
-- randomness, 244 bits), made once per database so every replica hashes alike.
create table instance_secrets (
  name  text primary key,
  value bytea not null
);
insert into instance_secrets (name, value)
values ('mailbox_hmac',
        decode(replace(gen_random_uuid()::text || gen_random_uuid()::text, '-', ''), 'hex'));
