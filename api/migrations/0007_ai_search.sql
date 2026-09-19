-- Smart search and "ask taldro" (AI design 2026-09-17, "Smart search" and "Ask taldro").
--
-- Three tables and one column. Additive, like every migration here.

-- pgvector. `if not exists` and not a bare CREATE, because this statement runs in three different
-- worlds: a compose or CI Postgres where the connecting role is a superuser and this installs the
-- extension, a `#[sqlx::test]` database of the same kind, and a CloudNativePG cluster where the
-- app role is NOT a superuser and the extension was installed declaratively by the operator
-- before this ran (clusters/main-ha/apps/taldro-*/database.yaml in the k8s repository). There it
-- is a NOTICE and an exit 0; without that resource it is `permission denied to create extension`
-- and the API refuses to boot, which is the right way round: a database that cannot hold the
-- vectors must not quietly serve a schema that promises them.
create extension if not exists vector;

-- One row per item with an embedding of its text.
--
-- `inventory_id` is denormalised from `items` on purpose. Retrieval is scoped twice -- this
-- column in the nearest-neighbour statement, and the join to `items` for `deleted_at is null` --
-- because the one rule that must never fail here is that nothing of another inventory reaches a
-- prompt, and one predicate is one edit away from not being there.
create table item_embeddings (
  item_id      uuid primary key references items (id) on delete cascade,
  inventory_id uuid not null references inventories (id) on delete cascade,
  -- 384, the output width of intfloat/multilingual-e5-small. A model of another width is a
  -- migration and not a configuration change, which is why `model` below records which one wrote
  -- the row: the backfill treats a row from a different model as missing and recomputes it.
  text_vec     vector(384),
  -- Reserved for a CLIP-class image vector and null throughout this release. The column exists so
  -- the day image embeddings land is a backfill rather than a migration.
  image_vec    vector(512),
  model        text not null,
  -- sha256 of the text that was embedded. A write that does not change the text -- moving an
  -- item, taking a photograph of it, restoring it from the trash -- skips the forward pass.
  text_hash    bytea not null,
  updated_at   timestamptz not null default now()
);

-- HNSW rather than IVFFlat: it needs no training pass over rows that do not exist yet, which
-- matters for an inventory that starts empty and is filled one item at a time. Cosine, because
-- the model's vectors are L2-normalised and cosine is what it was trained for.
create index item_embeddings_text_idx on item_embeddings using hnsw (text_vec vector_cosine_ops);
-- The scoping predicate of every retrieval, and the backfill's "what is left" scan.
create index item_embeddings_inventory_idx on item_embeddings (inventory_id);

-- One conversation, belonging to one person and one inventory.
--
-- Both foreign keys cascade, unlike `ai_usage`, which keeps its rows with a null user: a ledger
-- row records what was spent and has to outlive the account, and a thread records what somebody
-- said and must not.
create table ai_threads (
  id           uuid primary key,
  inventory_id uuid not null references inventories (id) on delete cascade,
  user_id      uuid not null references users (id) on delete cascade,
  -- The first question, cut to 60 characters. Not asked of a model: a title is not worth a
  -- provider call, and the person's own words are a better title than a paraphrase of them.
  title        text not null,
  created_at   timestamptz not null default now(),
  updated_at   timestamptz not null default now()
);
-- The list a person opens, and the retention sweep's scan.
create index ai_threads_owner_idx on ai_threads (user_id, inventory_id, updated_at desc);
create index ai_threads_stale_idx on ai_threads (updated_at);

-- One turn. `body` is the question as typed or the answer as returned, and nothing else: not the
-- assembled prompt, not the candidate list, not the system turn. That is the sentence the
-- clients' privacy copy makes, and api/tests/ai_ask.rs proves it.
create table ai_messages (
  id         uuid primary key,
  thread_id  uuid not null references ai_threads (id) on delete cascade,
  role       text not null check (role in ('user','assistant')),
  body       text not null,
  -- The items the answer cited, in the order it cited them. Empty for a question. Ids and not
  -- names: a thread holds references, and the name and path a client draws are read back from
  -- `items` when the thread is read, under the reader's own membership.
  item_ids   uuid[] not null default '{}',
  created_at timestamptz not null default now()
);
create index ai_messages_thread_idx on ai_messages (thread_id, created_at);

-- One AI ACTION may be several provider calls. The first row of an action is its reservation and
-- names itself (`id = action_id`); every further call of the same action is a row beside it with
-- the same `action_id` and a different `id`. Every call keeps its own tokens and its own cost,
-- because that is what the price list is built from, and the two allowance counters count
-- reservation rows, because a person spent one question and not three round trips.
alter table ai_usage add column action_id uuid;
update ai_usage set action_id = id where action_id is null;
alter table ai_usage alter column action_id set not null;

-- The lifetime allowance and the instance's daily cap, both counting ACTIONS. The predicate is
-- what makes `count(*)` mean "actions" with no `distinct` anywhere, and a partial index on it is
-- exactly the rows the two statements read.
create index ai_usage_action_user_idx on ai_usage (user_id) where taste and id = action_id;
create index ai_usage_action_day_idx on ai_usage (created_at) where taste and id = action_id;
-- Every row of one action, for a ledger read that wants to see what a question really cost.
create index ai_usage_action_idx on ai_usage (action_id);
