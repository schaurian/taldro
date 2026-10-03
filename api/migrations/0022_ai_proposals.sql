-- Actions from Ask taldro (#460): what the AI proposed, and what a person confirmed.
create table ai_proposals (
    id uuid primary key,
    inventory_id uuid not null references inventories (id) on delete cascade,
    thread_id uuid not null references ai_threads (id) on delete cascade,
    message_id uuid not null unique references ai_messages (id) on delete cascade,
    user_id uuid not null references users (id) on delete cascade,
    -- The ai_usage row of the ask that produced it; not a foreign key, like ai_usage.spender.
    action_id uuid not null,
    ops jsonb not null,
    state text not null default 'proposed'
        check (state in ('proposed', 'confirmed', 'cancelled', 'expired')),
    created_at timestamptz not null default now(),
    expires_at timestamptz not null,
    decided_at timestamptz
);
create index ai_proposals_user_inventory_created on ai_proposals (user_id, inventory_id, created_at);

create table ai_action_changes (
    id uuid primary key,
    change_id uuid not null,
    proposal_id uuid references ai_proposals (id) on delete set null,
    inventory_id uuid not null references inventories (id) on delete cascade,
    item_id uuid not null references items (id) on delete cascade,
    user_id uuid references users (id) on delete set null,
    op text not null check (op in ('move', 'move_contents', 'set_quantity', 'change_quantity',
                                   'add_tag', 'remove_tag', 'rename', 'trash')),
    before jsonb not null,
    after jsonb not null,
    done_at timestamptz not null default now(),
    undone_at timestamptz,
    undo_left text check (undo_left in ('changed_since', 'tag_taken', 'place_gone'))
);
create index ai_action_changes_change on ai_action_changes (change_id);
create index ai_action_changes_inventory_done on ai_action_changes (inventory_id, done_at);
-- The view of a confirmed proposal reads its change by proposal.
create index ai_action_changes_proposal on ai_action_changes (proposal_id);
