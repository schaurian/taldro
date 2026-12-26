-- Reminders (docs/superpowers/specs/2026-12-25-reminders.md): warranty endings and maintenance
-- tasks, delivered as one digest per user per day. Additive: three new tables, nothing altered.

-- One row per user; no row means every reminder and every channel is off.
create table reminder_settings (
  user_id       uuid primary key references users (id) on delete cascade,
  warranty      boolean not null default false,
  warranty_days smallint not null default 30 check (warranty_days between 1 and 365),
  maintenance   boolean not null default false,
  email         boolean not null default false,
  ntfy_server   text check (char_length(ntfy_server) <= 500),
  ntfy_topic    text check (char_length(ntfy_topic) <= 64),
  webhook_url   text check (char_length(webhook_url) <= 500),
  updated_at    timestamptz not null default now(),
  -- The last test mail (`POST /me/reminders/test`): one per ten minutes, because each is a mail
  -- the server's own sender reputation pays for.
  test_email_at timestamptz,
  check ((ntfy_server is null) = (ntfy_topic is null))
);

create table maintenance_tasks (
  id           uuid primary key,
  inventory_id uuid not null,
  item_id      uuid not null,
  title        text not null check (char_length(title) between 1 and 120),
  every        integer not null check (every between 1 and 1000),
  unit         text not null check (unit in ('day', 'week', 'month', 'year')),
  next_due     date not null,
  last_done    date,
  created_at   timestamptz not null default now(),
  updated_at   timestamptz not null default now(),
  foreign key (item_id, inventory_id) references items (id, inventory_id) on delete cascade
);
create index maintenance_tasks_item_idx on maintenance_tasks (item_id, inventory_id);
create index maintenance_tasks_due_idx on maintenance_tasks (inventory_id, next_due);

-- One digest per user per UTC day: the claim a run takes before it sends anything.
create table reminder_digests (
  user_id uuid not null references users (id) on delete cascade,
  day     date not null,
  primary key (user_id, day)
);

-- Every reminder a user was sent: a warranty end or a maintenance due date, once each.
create table reminder_sent (
  user_id    uuid not null references users (id) on delete cascade,
  kind       text not null check (kind in ('warranty', 'maintenance')),
  subject_id uuid not null,
  due_on     date not null,
  day        date not null,
  primary key (user_id, kind, subject_id, due_on)
);
create index reminder_sent_day_idx on reminder_sent (user_id, day);
