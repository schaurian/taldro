# taldro API design

Date: 2026-09-10
Status: draft for review
Component: `api/`

## 1. Purpose and scope

taldro is a home inventory. The API is a JSON HTTP service that stores
**items** which can nest inside other items, carry scannable **tags** (NFC
UIDs, QR payloads), hold free **properties**, and have one **image**.
Several **users** share several **inventories**; each membership has a
**role**. Registration is **invite-only**.

The first client is a Kotlin Multiplatform app (Android first, iOS later).
There is no web UI in this version.

Explicitly out of scope for v1: offline sync, web UI, OIDC or any external
identity provider, email of any kind (verification, password reset), rate
limiting, per-item permissions, typed properties, multiple images per item,
item history or audit log, CORS.

## 2. Stack

| Concern | Choice |
|---|---|
| Language | Rust, stable, edition 2024 |
| HTTP | axum 0.8 on tokio, tower-http for trace, timeout, compression, request id, body limit |
| Database | PostgreSQL 18, sqlx 0.8 with compile-time checked queries, migrations embedded and run at startup |
| OpenAPI | utoipa + utoipa-axum, Swagger UI served by the binary |
| Passwords | argon2id (argon2 crate), default parameters |
| Tokens | 32 random bytes, base64url, stored as SHA-256 |
| Ids | uuid v7 everywhere |
| Images | image crate for sniffing, decoding and thumbnails; kamadak-exif for orientation |
| Logs | tracing, JSON output by default, text optional |
| Metrics | Prometheus text format on `/metrics` |
| Errors | one `AppError` enum, thiserror, mapped to status + JSON |

Rationale for the two decisions that had real alternatives: sqlx over an ORM
because the tree operations are recursive CTEs that no ORM expresses well and
sqlx checks them against the real schema at compile time; utoipa because the
whole point of the OpenAPI document is generating the app's client.

## 3. Domain model

| Entity | Meaning |
|---|---|
| User | A person with an email and password. Belongs to any number of inventories. |
| ApiToken | A long-lived bearer token for one device. Belongs to a user. Never expires; revocable. |
| Inventory | A container of items. Has members. |
| Membership | (inventory, user, role). Roles: `owner` > `editor` > `viewer`. |
| Invite | A code that grants membership in one inventory with one role. Optional expiry and use cap. |
| Item | The thing being tracked. Optional parent item in the same inventory. |
| ItemTag | A scannable identifier bound to one item, unique within the inventory. |
| ItemImage | The bytes of an item's single image plus its thumbnail. |

Invariants the database or the service enforce:

1. An item's parent is in the same inventory (composite foreign key).
2. A tag string occurs at most once per inventory, counting trashed items.
3. A trashed item never has a live descendant; a live item never has a
   trashed ancestor.
4. Every inventory has at least one owner.
5. Emails are unique case-insensitively.

## 4. Schema

All tables have `created_at timestamptz not null default now()`. Tables with
mutable rows also have `updated_at`, maintained by the service, not a trigger.

```sql
create table users (
  id            uuid primary key,
  email         text not null,             -- stored lowercased, trimmed
  password_hash text not null,
  display_name  text not null,
  created_at    timestamptz not null default now(),
  updated_at    timestamptz not null default now()
);
create unique index users_email_key on users (email);

create table api_tokens (
  id           uuid primary key,
  user_id      uuid not null references users (id) on delete cascade,
  token_hash   bytea not null unique,      -- sha256 of the bearer token
  name         text not null,              -- device name chosen by the client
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
  code         text not null unique,       -- uppercase, 10 chars, no ambiguous glyphs
  role         text not null check (role in ('owner', 'editor', 'viewer')),
  created_by   uuid not null references users (id) on delete cascade,
  expires_at   timestamptz,                -- null = never
  max_uses     integer check (max_uses > 0), -- null = unlimited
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
  properties   jsonb not null default '{}'::jsonb, -- string -> string
  deleted_at   timestamptz,
  deletion_id  uuid,                        -- groups rows trashed by one operation
  created_at   timestamptz not null default now(),
  updated_at   timestamptz not null default now(),
  unique (id, inventory_id),
  foreign key (parent_id, inventory_id) references items (id, inventory_id) on delete cascade,
  check ((deleted_at is null) = (deletion_id is null))
);
create index items_inventory_parent_idx on items (inventory_id, parent_id) where deleted_at is null;
create index items_parent_idx on items (parent_id, inventory_id); -- referencing side of the parent FK, used by every cascade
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
  mime       text not null,                -- sniffed, one of image/jpeg, image/png, image/webp
  bytes      bytea not null,
  thumb      bytea not null,               -- image/jpeg, longest side 256 px
  size       integer not null,             -- byte length of bytes
  width      integer not null,
  height     integer not null,
  updated_at timestamptz not null default now()
);
```

Notes:

- The composite foreign key on `(parent_id, inventory_id)` makes a
  cross-inventory parent impossible rather than merely checked.
- `on delete cascade` on the parent link means a hard delete of a trashed root
  removes its whole subtree in one statement, which is what purge needs.
- The GIN index on `properties` is there so a property filter can be added
  later without a migration. No endpoint uses it in v1.
- Roles are text with a check constraint, not a Postgres enum, so a future
  migration can change the set without the enum's restrictions.
- No `citext`: the service lowercases emails before storing and querying.

## 5. Authentication

### Tokens

A bearer token is `tal_` followed by 43 characters of base64url encoding 32
random bytes from the OS RNG. The server stores only the SHA-256 of the full
string and looks tokens up by that hash. Tokens never expire. They are
revoked by deleting the row. Every request that carries a valid token updates
`last_used_at`, but only if the stored value is null or more than five minutes
old, to avoid a write per request.

Clients send `Authorization: Bearer tal_...`. A missing or unknown token yields
401 `unauthorized`.

### Registration and bootstrap

`POST /auth/register` takes email, password, display name and an optional
invite code.

- The request runs inside a transaction holding `pg_advisory_xact_lock(1)` so
  two concurrent first registrations cannot both bootstrap.
- If the users table is empty, the invite code is ignored. The user is created
  together with an inventory named `Home` where they are `owner`.
- Otherwise the invite code is required. The invite must exist, not be
  expired, and have `uses < max_uses` when a cap is set. The user is created,
  added to the invite's inventory with the invite's role, and `uses` is
  incremented.
- The response carries a fresh token (name from the request, default
  `"first login"`), the user, and the inventory joined.

Registration on a non-empty instance without a valid invite fails with 404
`not_found` (unknown code) or 410 `invite_expired` (expired or exhausted).
Duplicate email fails with 409 `email_taken`.

### Login, logout, account

- `POST /auth/login` with email, password and a token name. Wrong email or
  password both return 401 `invalid_credentials`. When the email is unknown,
  the server still runs argon2 against a fixed dummy hash so response time
  does not reveal whether the email exists.
- `POST /auth/logout` revokes the token used for the request.
- `GET /me` returns the user. `PATCH /me` updates `display_name`.
- `POST /me/password` takes `current_password` and `new_password`, updates the
  hash and revokes every token except the current one.
- `GET /me/tokens` lists the user's tokens with `current: true` on the one
  making the request. `DELETE /me/tokens/{id}` revokes one.
- `DELETE /me` takes `password` and deletes the account, its tokens, its
  memberships and the invites it created, including invites to inventories
  that survive. It is refused with 409 `last_owner` if the user is the only
  owner of any inventory; `details.inventory_ids` lists them.

## 6. Permissions

Roles are strictly ordered: `owner` > `editor` > `viewer`.

| Role | May |
|---|---|
| viewer | Read the inventory, its members, items, images, trash, lookups |
| editor | Everything a viewer may, plus create, update, move, trash, restore and purge items, set tags, set images |
| owner | Everything an editor may, plus rename and delete the inventory, change member roles, remove members, create and revoke invites |
| any signed-in user | Create an inventory (becoming owner), accept an invite, leave an inventory, use the cross-inventory lookup |

Enforcement is an axum extractor per minimum role. A handler whose signature
takes `Member<Editor>` cannot execute unless the bearer token belongs to a
member of the inventory named in the path with role editor or owner. The
extractor runs one query joining `memberships` on the path's inventory id and
the token's user id.

Visibility policy: a request for an inventory the user is not a member of
returns 404 `not_found`, never 403, so the API does not confirm the inventory
exists. A member whose role is too low gets 403 `forbidden`.

The last-owner rule: demoting or removing the last owner, or the last owner
leaving, fails with 409 `last_owner`.

## 7. Endpoints

All paths are under `/api/v1`. All request and response bodies are JSON
except image bytes. Authentication is required unless marked `none`.

### Account and auth

| Method, path | Auth | Purpose |
|---|---|---|
| `POST /auth/register` | none | Create user via invite, or bootstrap the first user |
| `POST /auth/login` | none | Exchange credentials for a token |
| `POST /auth/logout` | token | Revoke current token |
| `GET /me` | token | Current user |
| `PATCH /me` | token | Update display name |
| `POST /me/password` | token | Change password, revoke other tokens |
| `DELETE /me` | token | Delete account |
| `GET /me/tokens` | token | List tokens |
| `DELETE /me/tokens/{id}` | token | Revoke a token |
| `GET /lookup/{tag}` | token | Find items with this tag across all my inventories |

### Inventories, members, invites

| Method, path | Min role | Purpose |
|---|---|---|
| `GET /inventories` | token | My inventories with my role and live item count |
| `POST /inventories` | token | Create; caller becomes owner |
| `GET /inventories/{inv}` | viewer | One inventory with my role |
| `PATCH /inventories/{inv}` | owner | Rename |
| `DELETE /inventories/{inv}` | owner | Hard delete everything in it |
| `GET /inventories/{inv}/members` | viewer | Members with role |
| `PATCH /inventories/{inv}/members/{user}` | owner | Change role |
| `DELETE /inventories/{inv}/members/{user}` | owner, or self | Remove member, or leave |
| `GET /inventories/{inv}/invites` | owner | List invites |
| `POST /inventories/{inv}/invites` | owner | Create invite |
| `DELETE /inventories/{inv}/invites/{id}` | owner | Revoke invite |
| `GET /invites/{code}` | none | Preview: inventory name and role only |
| `POST /invites/{code}/accept` | token | Join; idempotent if already a member |

### Items

| Method, path | Min role | Purpose |
|---|---|---|
| `GET /inventories/{inv}/items` | viewer | List live items, filters below |
| `POST /inventories/{inv}/items` | editor | Create |
| `GET /inventories/{inv}/items/{id}` | viewer | One item with ancestor path |
| `PATCH /inventories/{inv}/items/{id}` | editor | Partial update, including move |
| `DELETE /inventories/{inv}/items/{id}` | editor | Trash the item and its live descendants |
| `POST /inventories/{inv}/items/{id}/restore` | editor | Restore from trash |
| `GET /inventories/{inv}/items/{id}/image` | viewer | Image bytes; `?size=thumb` for the thumbnail |
| `GET /inventories/{inv}/trash` | viewer | Roots of trashed subtrees |
| `DELETE /inventories/{inv}/trash/{id}` | editor | Purge one trashed subtree |
| `DELETE /inventories/{inv}/trash` | editor | Purge everything in trash |
| `GET /inventories/{inv}/lookup/{tag}` | viewer | Item holding this tag, trashed included |

### Operational

| Method, path | Auth | Purpose |
|---|---|---|
| `GET /healthz` | none | Liveness: process is up |
| `GET /readyz` | none | Readiness: `select 1` succeeds within 2 s, else 503 |
| `GET /metrics` | none | Prometheus text format |
| `GET /openapi.json` | none | OpenAPI 3.1 document (when docs are enabled) |
| `GET /docs` | none | Swagger UI (when docs are enabled) |

## 8. Representations

Timestamps are RFC 3339 in UTC with a `Z` suffix. Ids are UUID strings.
Absent optional values are `null`, never omitted.

```jsonc
// User
{ "id", "email", "display_name", "created_at" }

// Token (list entry)
{ "id", "name", "created_at", "last_used_at", "current": true }

// Login response
{ "token": "tal_...", "user": User }

// Register response
{ "token": "tal_...", "user": User, "inventory": InventorySummary }

// InventorySummary (list entry and inventory in register response)
{ "id", "name", "role", "item_count", "created_at", "updated_at" }

// Member
{ "user_id", "email", "display_name", "role", "joined_at" }

// Invite
{ "id", "code", "role", "expires_at", "max_uses", "uses", "created_at" }

// Invite preview (unauthenticated)
{ "inventory_name", "role" }

// Item
{
  "id", "inventory_id", "parent_id",
  "name", "description", "quantity",
  "tags": ["04a1b2c3d4e5f6"],
  "properties": { "color": "red" },
  "image": null | { "url", "thumb_url", "mime", "size", "width", "height", "updated_at" },
  "child_count": 3,
  "deleted_at": null,
  "created_at", "updated_at"
}
// GET one item adds:
//   "path": [ { "id", "name" }, ... ]   ancestors, root first, parent last

// Item write (POST body; every field optional on PATCH)
{
  "name", "description", "quantity",
  "parent_id": null | "uuid",
  "tags": [ "..." ],
  "properties": { "k": "v" },
  "image": null | { "base64": "...", "mime": "image/jpeg" }
}

// Item list page
{ "items": [ Item ], "next_cursor": null | "uuid" }

// Trash entry
{ "item": Item, "contains": 12 }   // count of descendants trashed in the same operation

// Cross-inventory lookup
{ "matches": [ { "inventory": InventorySummary, "item": Item } ] }

// Error
{ "error": { "code": "tag_taken", "message": "...", "details": { ... } | null, "request_id": "..." } }
```

Image URLs are absolute paths with a version query so clients can cache them
as immutable: `/api/v1/inventories/{inv}/items/{id}/image?v=<unix seconds>`
and the same with `&size=thumb`.

## 9. Item semantics

### Listing

`GET /inventories/{inv}/items` accepts:

- `parent`: omitted returns every live item flat; `root` returns items with
  no parent; a UUID returns that item's direct live children.
- `q`: case-insensitive substring match on name or description. `%` and `_`
  in the query are escaped before the ILIKE.
- `limit`: default 100, max 1000.
- `cursor`: the id of the last item of the previous page.

Order is ascending by id, which is creation order because ids are UUID v7.
The page carries `next_cursor` when more items exist. Clients sort locally.
`child_count` counts live children only.

### Create and update

`POST` creates an item, its tags and its image in one transaction. `PATCH` is
partial: a field that is absent is left alone; `parent_id: null` moves the
item to the root; `image: null` removes the image; `tags` and `properties`
replace the previous set wholesale. Sending `null` for `name`, `description`,
`quantity`, `tags` or `properties` is a 422 naming the field, on `POST` and
`PATCH` alike; only `parent_id` and `image` accept `null` as a value.

### Moves

A `parent_id` must reference a live item in the same inventory, otherwise 422
`validation_failed` on field `parent_id`. It must not be the item itself or
any of its descendants, otherwise 409 `cycle`. The descendant check is a
recursive CTE walking down from the item. Moving under a trashed parent is
refused by the same 422.

### Trash, restore, purge

Deleting an item stamps `deleted_at = now()` and a fresh `deletion_id` on the
item and every live descendant, found by a recursive CTE. Items that were
already trashed inside that subtree keep their own earlier `deletion_id`.

Restoring an item:

1. Fails with 409 `not_trashed` if the item is live.
2. Clears `deleted_at` and `deletion_id` on the item and on every descendant
   that shares its `deletion_id`. Descendants trashed in an earlier operation
   stay trashed.
3. If the item's parent is still trashed, re-parents the item to its nearest
   live ancestor, or to the root when there is none.

Together these keep invariant 3 from section 3. Restore cannot cause a tag
conflict because trashed items keep their tags and uniqueness already holds
across live and trashed rows.

The trash listing returns only the root of each trashed subtree: trashed items
whose parent is null, live, or trashed with a different `deletion_id`. Each
entry carries `contains`, the number of descendants sharing the root's
`deletion_id`. The listing is not paginated; it is capped at 1000 entries.
The entry's item carries `child_count` as everywhere else, counting live
children only, so a trashed root whose whole subtree is trashed reports
`child_count: 0` next to `contains: 2`. The two count different things; the
disagreement is correct, not a bug.

Purging one entry hard-deletes the item; the cascade on `parent_id` removes
the subtree. Purging the trash hard-deletes every trashed root in the
inventory. A background task runs hourly and hard-deletes trashed items whose
`deleted_at` is older than the retention setting; the default is 30 days and 0
disables the task.

### Tags

Tags are trimmed and stored exactly as sent, case-preserved, 1 to 128
characters, no control characters — the rule section 10 applies to every short
text field. Uniqueness is per inventory across live and trashed items.
Assigning a tag another item holds returns 409 `tag_taken` with
`details: { "tag", "item_id" }`. The conflict check runs inside the write
transaction before the insert so the details can name the holder; a unique
violation that still slips through is mapped to the same error.

Lookups return trashed items too, with `deleted_at` set, so a client can offer
restore. The cross-inventory lookup searches every inventory the caller is a
member of and returns all matches with the inventory each belongs to; an empty
match list is a 200, not a 404.

The Android app lowercases NFC UIDs before sending them; QR payloads are sent
verbatim. The API does not normalise.

### Properties

A flat JSON object of string keys to string values. Keys are trimmed, 1 to 64
characters, and reject control characters; values are up to 4096 characters,
may be empty, and keep the control characters they are sent — the split of
section 10. At most 100 keys. A value that breaks a limit is a 422 naming the
key; a body whose `properties` is not an object of strings fails to
deserialise and is a 400.

### Images

The write side accepts `{ "base64", "mime" }`. The server decodes the base64,
rejects a payload over the configured limit with 413 `payload_too_large`,
sniffs the real format from the bytes and rejects anything other than JPEG,
PNG or WebP with 415 `unsupported_media_type`. The client's `mime` is
advisory and never stored.

In a blocking thread the server decodes the image, reads EXIF orientation and
applies it, and produces a JPEG thumbnail with the longest side at 256 px and
quality 80. The original bytes are stored untouched; the thumbnail, sniffed
mime, byte size, width and height are stored alongside.

The read endpoint sends `Content-Type`, `Content-Length`, an `ETag` derived
from `updated_at`, and `Cache-Control: private, max-age=31536000, immutable`.
An `If-None-Match` hit returns 304.

## 10. Validation limits

| Field | Rule |
|---|---|
| email | trimmed, lowercased, 3 to 254 chars, contains `@` with a non-empty local part and a dot in the domain |
| password | 8 to 128 characters |
| display_name | trimmed, 1 to 100, no control characters |
| token name | trimmed, 1 to 100, no control characters |
| inventory name | trimmed, 1 to 100, no control characters |
| item name | trimmed, 1 to 200, no control characters |
| item description | 0 to 10 000, control characters kept |
| quantity | 0 to 1 000 000 |
| tag | see section 9 |
| tag count | at most 100 per item |
| property key / value / count | key trimmed, 1 to 64, no control characters / value 0 to 4096, control characters kept / at most 100 |
| image | at most `TALDRO_MAX_IMAGE_BYTES` decoded, JPEG, PNG or WebP |
| invite `expires_in_hours` | 1 to 8760 when given |
| invite `max_uses` | 1 to 1000 when given |
| list `limit` | 1 to 1000 |

Validation failures return 422 `validation_failed` with
`details: [ { "field", "message" } ]` listing every failing field, not only
the first.

### Control characters

Client text is split in two, and the split is a decision, not an accident.

**Short text is strict.** `display_name`, token names, inventory and item
names, property keys, tags and email addresses reject every Unicode control
character (`Cc`) with 422 naming the field. These are labels, printed on a screen, a shelf card
or a log line, and a label carrying a control character renders wrong wherever
it is shown. Tags have always had this rule, see section 9; the other short
text fields now agree with them.

An address is the one strict field whose rule is not only about rendering.
`normalize_email` already refused U+0000 and every whitespace character, so a
TAB was a 422 while a bell was accepted and stored — an address nobody can
type and a login nobody can repeat. Login keeps its own answer: it maps every
address error onto a 401, so an unauthenticated caller still cannot tell a
malformed address from a wrong password.

`Cc` means both of its ranges: C0, U+0000–U+001F and U+007F, the familiar TAB,
bell and ESC; and C1, U+0080–U+009F, which carries CSI (U+009B) — an ANSI
escape introducer that is invisible in the JSON that stored it and active on
any terminal that later prints it. An ASCII-only reading of the rule would
take that one, so it is not an ASCII-only rule.

The check runs *before* the length bounds, and the message it produces is the
only one the field gets. Two cases need it. A name that is nothing but a bell
survives `trim` — trimming removes whitespace, and a bell is not whitespace —
and satisfies "at least 1 character", so the bounds would say nothing at all.
A name that is both over-long and control-bearing is worse: the bounds would
say something, and a client that believes it truncates, resubmits and is
refused again for the reason it was never given. Neither field hears a length
complaint about a value whose real fault is a control character.

**Long text is lenient, deliberately.** An item `description` and a property
*value* keep every control character they are sent. That is where a client
pastes what it has out of a PDF or a terminal, and tabs, newlines and the odd
escape sequence come with it; a description that silently loses its tabs is a
worse API than one that stores an ESC. The stricter rule — reject everything
but a newline, everywhere — was considered and rejected. Anything rendered as
a label is strict; anything rendered as a body is not.

**U+0000 is refused everywhere regardless**, on the lenient fields as much as
the strict ones, and in path and query parameters as much as in bodies. It is
not a product limit but a property of the storage: Postgres cannot hold it in
`text` or `jsonb`, and the bind fails before the statement runs, so an
unrejected NUL is a 500 out of ordinary input rather than a stored oddity. Its
422 names the field and says specifically that the null character is the
problem.

`email` belongs to neither half: it has its own address rule above, which
already refuses U+0000 and every whitespace character. Whether an address may
carry a bell has not been asked, and this section does not answer it.

## 11. Errors

One shape everywhere, see section 8. The `request_id` matches the
`x-request-id` response header and the log line.

| Status | Code | When |
|---|---|---|
| 400 | `bad_request` | Malformed JSON, a body that fails to deserialise (wrong JSON type for a field, unknown enum value), invalid base64, unparsable path or query value |
| 401 | `unauthorized` | Missing or unknown bearer token |
| 401 | `invalid_credentials` | Login failed |
| 403 | `forbidden` | Member, but role too low |
| 404 | `not_found` | Unknown or invisible inventory, item, member, invite, token, tag; `details.resource` names the kind |
| 408 | `timeout` | The request exceeded the 30 s handler timeout |
| 409 | `email_taken` | Register with an existing email |
| 409 | `tag_taken` | Tag already bound in this inventory |
| 409 | `cycle` | Move would create a cycle |
| 409 | `last_owner` | Would leave an inventory without an owner |
| 409 | `not_trashed` | Restore or purge on a live item |
| 410 | `invite_expired` | Invite expired or use cap reached |
| 413 | `payload_too_large` | Body or decoded image over the limit |
| 415 | `unsupported_media_type` | Image bytes are not JPEG, PNG or WebP |
| 422 | `validation_failed` | One or more fields parsed but break a validation rule; `details` lists them |
| 500 | `internal` | Unexpected failure; message is generic, request id logged |
| 503 | `unavailable` | Readiness check failed |

## 12. Operational behaviour

### Configuration

Environment variables only. The binary refuses to start if `DATABASE_URL` is
missing or the database is unreachable or migrations fail.

| Variable | Default | Meaning |
|---|---|---|
| `DATABASE_URL` | required | Postgres connection string |
| `TALDRO_BIND` | `0.0.0.0:8080` | Listen address |
| `TALDRO_DB_MAX_CONNECTIONS` | `10` | Pool size |
| `TALDRO_MAX_IMAGE_BYTES` | `10485760` | Decoded image limit, also drives the JSON body limit |
| `TALDRO_TRASH_RETENTION_DAYS` | `30` | Auto-purge age; `0` disables |
| `TALDRO_DOCS` | `true` | Serve `/openapi.json` and `/docs` |
| `TALDRO_LOG_FORMAT` | `json` | `json` or `text` |
| `RUST_LOG` | `info` | tracing filter |

### Process

- Subcommands: `taldro serve` (default), `taldro openapi` prints the OpenAPI
  document to stdout without touching a database, `taldro migrate` applies
  migrations and exits.
- Startup order: parse config, connect pool, run migrations, build router,
  spawn the purge task, listen.
- Graceful shutdown on SIGTERM and SIGINT: stop accepting, wait up to 20 s for
  in-flight requests, exit.
- Per-request: `x-request-id` is taken from the request or generated; a
  tracing span carries method, path template, status, latency, request id and
  user id when authenticated.
- JSON body limit is `TALDRO_MAX_IMAGE_BYTES * 4 / 3 + 65536`. Request timeout
  is 30 s. Responses are gzip-compressed when the client accepts it, except
  image bytes.
- Metrics: request count and duration histogram by route template, method and
  status; pool size and idle connections; purge task runs and rows deleted.

### OpenAPI

The document is generated from the code with utoipa and served at
`/openapi.json`. The repository also commits `api/openapi.json`, produced by
`taldro openapi`; CI fails when the committed copy is stale. Every `/api/v1`
endpoint, schema and error code above appears in the document, with the error
shape declared once and referenced. The operational routes (`/healthz`,
`/readyz`, `/metrics`, `/docs`, `/openapi.json`) are deliberately outside it.

## 13. Testing

- **Integration tests** in `api/tests/` are the bulk. Each test gets a fresh
  database via sqlx's `#[sqlx::test]`, which creates a database, runs the
  migrations and drops it afterwards. Tests build the router in-process and
  drive it with tower's `oneshot`; no network. A shared helper provides
  `bootstrap()`, `register_with_invite()`, `inventory()`, `invite()`, and a
  client that carries a token, so a test reads as a scenario.
- **Required coverage:** every endpoint against every role including
  non-member; bootstrap versus invite registration, expired and exhausted
  invites; login timing path for unknown email; token revocation and password
  change revoking others; last-owner rules for demote, remove, leave and
  account deletion; move validation and cycle detection; the four trash cases
  (restore a root, restore a nested item, restore when the parent is still
  trashed, earlier deletion stays trashed) plus purge and auto-purge; tag
  uniqueness across live and trashed items, both lookups; image sniffing for
  the three accepted formats and two rejected ones, thumbnail orientation,
  ETag and 304; pagination and cursor; search escaping.
- **Unit tests** for pure logic: token generation and hashing, validation
  functions, invite code alphabet, EXIF rotation on fixture images.
- **Contract fuzzing** with Schemathesis in CI, described in the delivery
  design.

## 14. Crate layout

```
api/
  Cargo.toml
  .sqlx/                  offline query metadata, committed
  migrations/             0001_init.sql, ...
  openapi.json            generated, committed, CI-checked
  src/
    main.rs               CLI: serve | openapi | migrate
    lib.rs                AppState, router(), shared test entry point
    config.rs
    error.rs
    auth/                 password.rs token.rs extract.rs handlers.rs
    inventories/          model.rs handlers.rs members.rs invites.rs extract.rs
    items/                model.rs handlers.rs tree.rs trash.rs tags.rs lookup.rs
    images/               decode.rs handlers.rs
    openapi.rs
    metrics.rs
    tasks.rs              purge loop
  tests/
    common/mod.rs
    auth.rs inventories.rs members.rs invites.rs items.rs tree.rs trash.rs tags.rs images.rs lookup.rs
```

Modules are grouped by domain. Handlers are thin: parse, authorise via
extractor, call a function that takes a transaction or pool, map the result.
No service-layer indirection beyond that.

## 15. Decisions log

| Decision | Chosen | Rejected |
|---|---|---|
| Spatial model | One tree of items | Separate location tree; flat |
| Users | Many inventories per user, invites with roles | Single household; single user |
| Properties | Fixed columns + JSONB string map | Typed schema; everything key/value |
| Storage | Hybrid columns + JSONB, tags and images in own tables | Fully normalised; document |
| Images | One per item, base64 in JSON, bytes in Postgres | Gallery with multipart; raw bytes endpoint |
| Auth | Email + password, opaque non-expiring device tokens | JWT + refresh; OIDC |
| Token idle expiry | None | 90-day idle expiry |
| Signup | Invite-only, first user bootstraps | Open registration; admin-created users |
| Delete | Trash with cascade and per-operation restore | Children move up; refuse if non-empty; hard cascade |
| Core fields | name, description, quantity | archived flag, purchase info, notes as columns |
| Tag lookup | Per inventory and across all memberships | Per inventory only |
| Framework | axum + sqlx + utoipa | actix-web + diesel; Loco; Poem |
| Control characters | Rejected in short text, kept in descriptions and property values | Rejected everywhere but newline; accepted everywhere except tags |
