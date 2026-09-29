-- Label printers (docs/superpowers/specs/2026-09-28-label-printers-design.md, *Data*).
--
-- Additive: four new tables and nothing else. The previous release never reads or writes them, so
-- it keeps working through the rolling deploy; no existing table gains a column or a constraint.
-- `0015_ai_usage_spender.sql` is the highest on main; 0004 stays reserved.
--
-- Every row belongs to one inventory and goes with it (`on delete cascade`). The ids are uuid v7,
-- made by the API.

-- A pairing code, single use, ten minutes. Only its SHA-256 is stored.
create table print_pairings (
    id uuid primary key,
    inventory_id uuid not null references inventories (id) on delete cascade,
    code_hash bytea not null unique,
    created_by uuid references users (id) on delete set null,
    created_at timestamptz not null default now(),
    expires_at timestamptz not null,
    used_at timestamptz
);

-- A paired print agent. `credential_hash` is the SHA-256 of its `tpa_` credential; a revoked
-- agent is refused at once and deleted by the sweep 30 days later. `queues` is its last report.
create table print_agents (
    id uuid primary key,
    inventory_id uuid not null references inventories (id) on delete cascade,
    name text not null,
    credential_hash bytea not null unique,
    version text not null,
    queues jsonb not null default '[]',
    created_at timestamptz not null default now(),
    last_seen_at timestamptz,
    revoked_at timestamptz
);
create index print_agents_inventory on print_agents (inventory_id);

-- A printer: one queue of one agent. `media_*` mirror the agent's latest report (source `printer`
-- or `cups`); `manual_media` is the owner's choice, used only while the report has none.
-- `media_length_mm` is null for a continuous roll.
create table printers (
    id uuid primary key,
    inventory_id uuid not null references inventories (id) on delete cascade,
    agent_id uuid not null references print_agents (id) on delete cascade,
    queue text not null,
    name text not null,
    is_default boolean not null default false,
    content text not null default 'qr_and_number'
        check (content in ('qr_and_number', 'qr_only', 'number_only')),
    show_name boolean not null default true,
    media_width_mm real,
    media_length_mm real,
    media_kind text check (media_kind in ('continuous', 'die_cut')),
    media_source text check (media_source in ('printer', 'cups')),
    manual_media jsonb,
    created_at timestamptz not null default now(),
    unique (agent_id, queue)
);
create unique index printers_one_default on printers (inventory_id) where is_default;

-- A print job. `pdf` and `options.label` are dropped when it is printed, failed or cancelled; the
-- row is deleted 30 days after it finished. `item_id` is null for a test print.
create table print_jobs (
    id uuid primary key,
    inventory_id uuid not null references inventories (id) on delete cascade,
    printer_id uuid not null references printers (id) on delete cascade,
    item_id uuid references items (id) on delete cascade,
    created_by uuid references users (id) on delete set null,
    state text not null default 'waiting'
        check (state in ('waiting', 'sent', 'printed', 'failed', 'cancelled')),
    options jsonb not null,
    media jsonb not null,
    pdf bytea,
    reason text,
    created_at timestamptz not null default now(),
    sent_at timestamptz,
    finished_at timestamptz
);
create index print_jobs_queue on print_jobs (printer_id, state, created_at);
create index print_jobs_waiting on print_jobs (inventory_id) where state = 'waiting';
