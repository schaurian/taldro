# taldro API design

Date: 2026-09-10
Status: draft for review
Component: `api/`

## 1. Purpose and scope

taldro is a home inventory. The API is a JSON HTTP service that stores
**items** which can nest inside other items, carry scannable **tags** (NFC
UIDs, QR payloads) and a **number** (`000-042` by default), hold free
**properties**, and have one **image**.
Several **users** share several **inventories**; each membership has a
**role**. Registration is **invite-only**.

The first client is a Kotlin Multiplatform app (Android first, iOS later). A
web UI was added on 2026-09-12 and is specified separately in
`docs/superpowers/specs/2026-09-12-taldro-web-design.md`: a React SPA served by
a second container, `ui`, which reverse-proxies `/api/v1/**` same-origin and
swaps an httpOnly cookie for the `Authorization: Bearer` header. This API is
unchanged by it — no CORS, no new route, no new representation. Both clients
speak exactly what is documented below.

Explicitly out of scope for v1: offline sync, OIDC or any external identity
provider, email of any kind (verification, password reset), rate limiting,
per-item permissions, typed properties, multiple images per item, item history
or audit log, CORS. CORS stays out of scope deliberately now that a browser
client exists: the web UI is same-origin behind its own proxy, for the reason
recorded in section 15 of the web design — `error_finalizer` below rebuilds
every error response with a one-header allowlist, so a `CorsLayer` under it
would strip `Access-Control-Allow-Origin` from every 4xx and turn real 401,
404 and 422 answers into opaque browser network failures.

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
| Inventory | A container of items. Has members, and a counter that numbers its items. |
| Membership | (inventory, user, role). Roles: `owner` > `editor` > `viewer`. |
| Invite | A code that grants membership in one inventory with one role. Optional expiry and use cap. |
| Item | The thing being tracked. Optional parent item in the same inventory. |
| ItemTag | A scannable identifier or the item's number, bound to one item, unique within the inventory. A number whose item was purged stays behind, bound to none: a retired number. |
| ItemImage | The bytes of an item's single image plus its thumbnail. |

Invariants the database or the service enforce:

1. An item's parent is in the same inventory (composite foreign key).
2. A tag or number string occurs at most once per inventory, counting trashed
   items and retired numbers. A live item claiming a string a trashed item
   holds takes it from the trashed one; a retired number stays taken unless
   the inventory reuses numbers.
3. A trashed item never has a live descendant; a live item never has a
   trashed ancestor.
4. Every inventory has at least one owner.
5. Emails are unique case-insensitively.
6. An item holds at most one number (partial unique index), and the counter
   never issues a string the inventory holds.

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
  id            uuid primary key,
  name          text not null,
  numbering     text not null default 'auto' check (numbering in ('auto', 'off')),
  next_number   integer not null default 0 check (next_number >= 0 and next_number <= 1000000),
  reuse_numbers boolean not null default false,
  created_at    timestamptz not null default now(),
  updated_at    timestamptz not null default now()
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
  inventory_id uuid not null references inventories (id) on delete cascade,
  tag          text not null,
  item_id      uuid,                         -- null only for a retired number
  kind         text not null default 'tag' check (kind in ('tag', 'number')),
  created_at   timestamptz not null default now(),
  primary key (inventory_id, tag),
  foreign key (item_id, inventory_id) references items (id, inventory_id) on delete cascade,
  check (kind = 'number' or item_id is not null)
);
create index item_tags_item_idx on item_tags (item_id);
create unique index item_tags_one_number_idx on item_tags (item_id) where kind = 'number';

create table item_images (
  item_id    uuid primary key references items (id) on delete cascade,
  mime       text not null,                -- sniffed, one of image/jpeg or image/png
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
- Tags and numbers are one table because they are one namespace: a string is
  held once per inventory whichever kind holds it, and both lookups read it
  the same way. A retired number keeps its row with `item_id` null, which the
  item foreign key's MATCH SIMPLE check skips; the foreign key on
  `inventory_id` is what still deletes it with its inventory. Both, and the
  `kind` column, arrived in migration `0002_item_numbers.sql`.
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
  does not reveal whether the email exists. The dummy verification draws on
  the memory budget of section 12 exactly as a real one does, so a 503 from a
  full budget does not reveal it either. Login is rate limited per network and
  per email before any of that runs (429 `rate_limited`; the auth design,
  "Rate limits"), and a session token expires 30 days after the login.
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
| owner | Everything an editor may, plus rename and delete the inventory, change how it numbers items, change member roles, remove members, create and revoke invites |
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
| `GET /lookup/{tag}` | token | Find items with this tag or number across all my inventories |

### Inventories, members, invites

| Method, path | Min role | Purpose |
|---|---|---|
| `GET /inventories` | token | My inventories with my role and live item count |
| `POST /inventories` | token | Create; caller becomes owner |
| `GET /inventories/{inv}` | viewer | One inventory with my role |
| `PATCH /inventories/{inv}` | owner | Rename; change the numbering settings |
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
| `GET /inventories/{inv}/lookup/{tag}` | viewer | Item holding this tag or number, trashed included |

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
{
  "id", "name", "role", "item_count", "created_at", "updated_at",
  "numbering": "auto" | "off", "next_number": 42, "reuse_numbers": false
}

// Inventory write (POST and PATCH body; name required on both, the rest optional)
{ "name", "numbering", "next_number", "reuse_numbers" }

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
  "number": null | "000-042",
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
  "number": null | "...",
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

The three numbering fields are on every `InventorySummary`. The OpenAPI
document declares them optional rather than required, and only so that the
app's and the web UI's committed fixtures, which build summaries of their own,
keep compiling; a client may rely on them being present.

Image URLs are absolute paths with a version query so clients can cache them
as immutable: `/api/v1/inventories/{inv}/items/{id}/image?v=<unix nanoseconds>`
and the same with `&size=thumb`. Nanoseconds, not seconds: two writes inside
the same second would otherwise share a cache-busted URL for different bytes.
The read endpoint's `ETag` is derived from the same `updated_at` at the same
resolution, so the two agree on what counts as a new version.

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

`POST` creates an item, its tags, its number and its image in one
transaction. `PATCH` is partial: a field that is absent is left alone;
`parent_id: null` moves the item to the root; `image: null` removes the image;
`number: null` removes the number; `tags` and `properties` replace the
previous set wholesale, and replacing `tags` never touches the number.
Sending `null` for `name`, `description`, `quantity`, `tags` or `properties`
is a 422 naming the field, on `POST` and `PATCH` alike; only `parent_id`,
`image` and `number` accept `null` as a value (on `POST`, `number: null` is
the same as leaving it out).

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
conflict: a trashed item keeps its tags and its number until a live item
claims one, and a claimed string is gone from the trashed item for good, so a
restored item comes back with whatever tags and number nobody took, never with
one a live item holds. Restoring an item that lost its number does not number
it again.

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
disables the task. All three first retire the numbers of every row they are
about to delete, as Numbers below describes. The background task holds no
inventory lock, so it locks the expired rows before it retires anything: an
item restored while the task was choosing drops out, and never loses its
number to a purge that then skips it.

### Tags

Tags are trimmed and stored exactly as sent, case-preserved, 1 to 128
characters, no control characters — the rule section 10 applies to every short
text field. Uniqueness is per inventory across live and trashed items.
Assigning a tag another live item holds returns 409 `tag_taken` with
`details: { "tag", "item_id" }`. Assigning a tag a trashed item holds moves
the tag, on create and on update alike: the trashed item stays in the trash,
restorable, without it, and the tag resolves to its new holder only. A deleted
thing is gone; the physical tag is free for the next thing, and a lookup of
it never leads back into the trash. The conflict check runs inside the write
transaction before the insert so the details can name the holder; a unique
violation that still slips through is mapped to the same error.

Lookups return trashed items too, with `deleted_at` set, so a client can offer
restore. The cross-inventory lookup searches every inventory the caller is a
member of and returns all matches with the inventory each belongs to; an empty
match list is a 200, not a 404.

The Android app lowercases NFC UIDs before sending them; QR payloads are sent
verbatim. The API does not normalise.

Tags share their namespace with item numbers, below: a string an item holds
as its number is taken for every other item's tags, and the rules above apply
to both.

### Numbers

Two requests from the owner, in their words: "every item added gets a number
uniq id starting from 000-000 to 999-999. That is the default. It can be
changed to something else though via the api or in the app. Its per
Inventory." And after it: "every id is only used once. So if something gets
deleted, the number is still taken. That can be changed though also in the
settings."

An item holds at most one **number**. A number is a row of `item_tags` with
`kind = 'number'`, so it lives in the tags' namespace: a string is held once
per inventory whichever kind holds it. That is the point of storing it there.
A lookup finds an item by its number exactly as it finds one by a tag, a
printed number label scanned as a QR payload leads to its item with no second
code path, and a tag can never collide with a number. `Item.number` is the
number or `null`; `Item.tags` lists tags only.

**The counter.** Every inventory has `numbering`, `auto` or `off` (default
`auto`), and `next_number`, 0 to 1 000 000 (default 0). When an item is
created without a `number` in an inventory whose numbering is `auto`, the
create walks forward from `next_number`, renders each candidate `n` as
`{:03}-{:03}` of `n / 1000` and `n % 1000` — `000-000` to `999-999` — and
skips every candidate the inventory already holds in any form: a tag, a live
item's number, a trashed item's number, a retired number. The first free one
becomes the item's number and `next_number` moves one past it. The walk runs
inside the inventory lock every item write takes, after the item's tags are
written, so two creates in one inventory never get the same number and an
item created with a tag that reads like the next number is numbered past it.
When nothing is free up to `999-999` the create fails as a whole with 409
`numbers_exhausted`: "this inventory has used every number up to 999-999;
switch numbering off or set a custom number". With `off`, an item gets a
number only when the request carries one.

The counter only ever moves forward on its own and never goes back to fill a
gap, so the numbers an inventory hands out are predictable. The owner may set
`next_number` anywhere from 0 to 1 000 000; because the walk skips whatever is
held, winding it back cannot re-issue a number that is in use or retired.
`PATCH /inventories/{inv}` takes the same inventory lock, so a new setting and
a create never interleave.

**Custom numbers.** A `number` on create, or on `PATCH` — a value replaces the
item's number, `null` removes it, absent leaves it — is any short text:
trimmed, 1 to 64 characters, no control characters, the label someone already
printed. It follows the tag rules of the section above: held by another live
item, as its number or as a tag, is 409 `tag_taken` naming that item; held by
a trashed item, it moves to this item and the trashed item keeps its place in
the trash without it; held by this item as one of its tags, or given as both
the number and a tag in one request, is a 422 on `number` (and a tag list
carrying the item's own number is a 422 on `tags`). A `PATCH` that replaces
the tags and sets the number is applied as one change, so a string can move
between the two in either direction. A replaced or removed number is free
again, because its item still exists. A custom number may look like a counter
number, `000-042`; it is then simply taken, the counter skips it, and setting
it does not move `next_number`.

**A deleted item's number stays taken.** Trashing keeps the number on the
item, restorable with it. Purging retires it: one entry, the whole trash and
the retention task all turn the number rows of every item they delete, the
whole subtree included, into rows with `item_id` null before the delete, so
the string stays held in the inventory with nothing holding it. A lookup of a
retired number is 404 `not_found` with `details: { "resource": "tag",
"reason": "retired" }`, so a client can say the number belonged to an item
that was deleted; the cross-inventory lookup does not list it. A person
claiming a retired number, as a number or as a tag, gets 409
`number_retired` with `details: { "tag" }`: "000-042 belonged to an item that
was deleted; numbers of deleted items stay taken in this inventory". Deleting
the inventory deletes its retired numbers with everything else.

`reuse_numbers`, default `false`, is the setting the owner asked for. With it
on, a purge deletes the number rows instead of retiring them, and a person may
set a retired number — one retired before the setting changed — which
replaces the retired row. The counter still never re-issues a number: it does
not move back, so an inventory that reuses numbers still hands out `000-043`
after `000-042` whatever was purged in between. Reusing a number is always a
person's choice, never the counter's.

The one deliberate exception to "used once" is the trashed holder: the number
of an item in the trash moves to an item a person explicitly creates or
updates with it. That is the owner's "find the old one or create a new one"
from the tag rules, chosen by a person; the counter never takes a number from
anyone.

The three settings are owner work, on `POST /inventories` and
`PATCH /inventories/{inv}` beside `name`, which both still require: absent
takes the default on create and leaves the setting alone on update, and
`null` is a 422 naming the field.

**Existing items.** Migration `0002_item_numbers.sql` numbers every live item
that has no number, per inventory, in `created_at, id` order, from `000-000`,
skipping every string the inventory already holds, and leaves each counter one
past the last number it handed out. Trashed items are not numbered, and
restoring one later does not number it. The backfill is one statement, and
`tests/numbers.rs` runs that statement, read out of the migration, against
numberless rows.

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
sniffs the real format from the bytes and rejects anything other than JPEG or
PNG with 415 `unsupported_media_type`. The client's `mime` is advisory and
never stored.

WebP is sniffed and then refused, even though the decoder can read it. A
decode's memory is bounded by the pixel budget plus a 1 MiB allocation limit
on the decoders' working memory, and that pair holds every JPEG and PNG: JPEG
allocation scales with pixels, and the PNG decoder honours the allocation
limit. Neither holds a lossless WebP. The `image` crate constructs the WebP
decoder with no allocation limit, and image-webp's own limit guards only its
metadata chunks; its lossless path builds one Huffman group per distinct
meta-code value in the entropy image, a count that is a 16-bit number
independent of the canvas — up to 65 536 groups of a few kilobytes each. A
small-canvas crafted WebP would pass the pixel budget, be charged a tiny share
of the memory budget, then allocate hundreds of megabytes: the one-request OOM
this design exists to close, reopened for one format. So WebP is not decoded
at all until the library can bound it. The first-party app uploads JPEG, so no
real client is affected; section 15 records the decision.

It then reads the image's header, and nothing else, and rejects an image
whose width times height is over 8 000 000 pixels with 413
`payload_too_large`. A few hundred kilobytes of PNG can declare a picture
that decodes into hundreds of megabytes, so the check has to come before the
decode, not after it; section 12 has the numbers behind the limit. There is
no limit per side: a panorama wider than any camera's is fine when its area
is.

Only then, in a blocking thread and holding its share of the memory budget of
section 12, does the server decode the image, produce a JPEG thumbnail with
the longest side at 256 px and quality 80, and apply the EXIF orientation to
the thumbnail and to the stored width and height. The thumbnail is taken
from the image as decoded and oriented afterwards: the same picture as
orienting first, without copying every pixel of the full-size image to turn
it. The original bytes are stored untouched; the thumbnail, sniffed mime,
byte size, width and height are stored alongside.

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
| item number | trimmed, 1 to 64, no control characters |
| inventory `next_number` | 0 to 1 000 000 |
| property key / value / count | key trimmed, 1 to 64, no control characters / value 0 to 4096, control characters kept / at most 100 |
| image | at most `TALDRO_MAX_IMAGE_BYTES` decoded, JPEG or PNG, at most 8 000 000 pixels (width times height, read from the header); 413 `payload_too_large` beyond either |
| invite `expires_in_hours` | 1 to 8760 when given |
| invite `max_uses` | 1 to 1000 when given |
| list `limit` | 1 to 1000 |

Validation failures return 422 `validation_failed` with
`details: [ { "field", "message" } ]` listing every failing field, not only
the first.

### Control characters

Client text is split in two, and the split is a decision, not an accident.

**Short text is strict.** `display_name`, token names, inventory and item
names, property keys, tags, item numbers and email addresses reject every Unicode control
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
| 404 | `not_found` | Unknown or invisible inventory, item, member, invite, token, tag; `details.resource` names the kind, and `details.reason` is `retired` when the tag is a retired number |
| 408 | `timeout` | The request exceeded the 30 s handler timeout |
| 409 | `email_taken` | Register with an existing email |
| 409 | `tag_taken` | Tag or number already bound to a live item in this inventory |
| 409 | `number_retired` | Tag or number is the retired number of a purged item, and the inventory does not reuse numbers |
| 409 | `numbers_exhausted` | Item create in an inventory numbering automatically, with no number left up to `999-999` |
| 409 | `cycle` | Move would create a cycle |
| 409 | `last_owner` | Would leave an inventory without an owner |
| 409 | `not_trashed` | Restore or purge on a live item |
| 410 | `invite_expired` | Invite expired or use cap reached |
| 413 | `payload_too_large` | Body over the limit, image over `TALDRO_MAX_IMAGE_BYTES`, image over 8 000 000 pixels, or an image the decoders refuse for its working memory (section 12) |
| 415 | `unsupported_media_type` | Image bytes are not JPEG or PNG (WebP is sniffed and refused; see section 9) |
| 422 | `validation_failed` | One or more fields parsed but break a validation rule; `details` lists them |
| 500 | `internal` | Unexpected failure; message is generic, request id logged |
| 503 | `unavailable` | The server is out of capacity for the moment: the memory budget is exhausted, no pooled database connection came free within 5 s, a database lock or statement ran past its timeout, or the readiness check failed. Always carries `Retry-After: 1` |

## 12. Operational behaviour

### Configuration

Environment variables only. The binary refuses to start if `DATABASE_URL` is
missing or the database is unreachable or migrations fail.

| Variable | Default | Meaning |
|---|---|---|
| `DATABASE_URL` | required | Postgres connection string |
| `TALDRO_BIND` | `0.0.0.0:8080` | Listen address |
| `TALDRO_DB_MAX_CONNECTIONS` | `10` | Pool size |
| `TALDRO_MAX_IMAGE_BYTES` | `10485760` | Decoded image limit, also drives the JSON body limit on the two image routes. At most 12 780 544 (12.2 MiB), or the binary refuses to start: past it the largest image's decode would not fit the memory budget |
| `TALDRO_TRASH_RETENTION_DAYS` | `30` | Auto-purge age; `0` disables |
| `TALDRO_DOCS` | `true` | Serve `/openapi.json` and `/docs` |
| `TALDRO_LOG_FORMAT` | `json` | `json` or `text` |
| `RUST_LOG` | `info` | tracing filter |

### Process

- Subcommands: `taldro serve` (default), `taldro openapi` prints the OpenAPI
  document to stdout without touching a database, `taldro migrate` applies
  migrations and exits, `taldro set-password <email>` sets an account's password
  on a server without mail (read from the terminal twice without echo, or one
  line of standard input; never an argument) and revokes every token and mail
  link of that account, as `POST /auth/reset` does.
- Startup order: parse config, connect pool, run migrations, build router,
  spawn the purge task, listen.
- Graceful shutdown on SIGTERM and SIGINT: stop accepting, wait up to 20 s for
  in-flight requests, exit.
- Per-request: `x-request-id` is taken from the request or generated; a
  tracing span carries method, path template, status, latency, request id and
  user id when authenticated.
- JSON body limit is 16 KiB on every route, and `TALDRO_MAX_IMAGE_BYTES * 4 /
  3 + 65536` on the two that carry an image (item create and update); see the
  Capacity section for why. Request timeout is 30 s. Responses are
  gzip-compressed when the client accepts it, except image bytes.
- Metrics: request count and duration histogram by route template, method and
  status; pool size and idle connections; the memory budget's free MiB
  (`taldro_blocking_budget_available_mib`); purge task runs and rows deleted.

### Capacity

Every limit in section 10 is per request, and the pod has one memory limit
for all of them together: 256 MiB, one replica. Two kinds of work allocate far
more than a request body does, both on blocking threads where nothing else
bounds how many run at once, and each was measured to take the pod down on its
own. On a release build under a 256 MiB cgroup with swap disabled:

- **Password hashing.** One argon2id hash or verify allocates its `m_cost`,
  19 MiB. Login pays it for every attempt, known email or not, so no
  credentials are needed to spend it. Concurrent logins peaked at 158 MiB for
  8 and 234 MiB for 12; 14 were OOM-killed, known and unknown email alike.
- **Image decoding.** A decode holds the decoded pixels. A 446 KB PNG of
  12 000 x 9 000 decoded to 432 MB and OOM-killed the pod in one request,
  under the old limit of 12 000 px per side. Orienting the full-size image
  copied it again: a 16-bit PNG with EXIF orientation 5 held 24 bytes a pixel.
  And a 408 KB PNG whose ICC profile inflated to 400 MiB held all of it.

So the process has one memory budget for blocking work, a weighted semaphore
of **128 MiB**, half the pod. Every argon2 operation and every image decode
takes its weight in MiB from it before it allocates and gives it back when the
blocking thread is done with the memory, which on a timeout or a disconnect
is later than the request. A request that cannot get its weight within
**2 seconds** answers 503 `unavailable` with `Retry-After: 1`. The wait
absorbs a burst: one hash takes tens of milliseconds, so six at a time clear a
queue of dozens inside it. A flood is refused rather than queued without
bound, and the process survives either way. The total is not configurable, as
the request timeout is not: it is a property of the pod.

The weights, from measurement:

- **argon2: 20 MiB**, the 19 MiB of blocks plus one. Measured as the marginal
  cost of one more concurrent login: 19.2 MiB for a known email, 19.0 MiB for
  an unknown one. Six run at once.
- **A decode: its pixels at 14 bytes each**, plus eight rows of 8 bytes a
  pixel (capped at 1 MiB a row), plus its input, plus 1 MiB. Fourteen bytes a
  pixel leaves headroom above the worst peak measured over every colour type
  the two accepted decoders produce, and one figure for all of them because
  which of these a file is gets decided by the decoder, not by anything the
  server can read first:

  | Input | Peak, bytes a pixel |
  |---|---|
  | Baseline JPEG, RGB or CMYK | 3.0-3.2 |
  | PNG 8-bit RGBA | 4.0-4.2 |
  | Progressive JPEG 4:2:0 / 4:4:4 | 6.1 / 9.1 |
  | PNG 16-bit RGBA, any orientation | 8.1-8.2 |
  | Progressive CMYK JPEG | 11.1 |

  Fourteen is kept where it was set when WebP was still accepted (an animated
  lossy WebP with alpha held 13.5); with WebP refused, the highest an accepted
  decode reaches is 11.1, so every one is over-reserved. The row term is for
  strips: the PNG decoder buffers six to seven raw rows
  besides the output, nothing for a photo and most of the memory of an image
  half a million pixels wide. The decoders may allocate at most 1 MiB for
  anything but the output, so a wider row, or an ICC profile that inflates
  past it, is 413 `payload_too_large`. The app's upload, a 2048 x 1536 JPEG of
  about a megabyte, weighs 45 MiB; two decode at once.

**The pixel budget, 8 000 000**, follows from the weights. The first-party app
downscales to 2048 px on the long side, 4.2 MP at most, so 8 MP leaves it
twice that. At 8 MP the heaviest decode weighs 126 MiB with the default
`TALDRO_MAX_IMAGE_BYTES`, which the 128 MiB budget holds on its own; it
decodes in about a tenth of a second while everything else waits. That is
also why the pixel budget stops at 8 MP: at 9 MP the heaviest decode would
weigh 140 MiB and could never be served. Measured at the budget, no accepted
image held more than 103 MiB.

What the other 128 MiB is for: the idle process holds 3-4 MiB; every
in-flight request holds its body; glibc keeps freed small allocations in
per-thread arenas; and sqlx holds a copy of every bytea it binds or reads.

The memory budget does not count request bodies, and nothing bounds their
total across concurrent requests — only each body's size, per request, by the
body limit. That per-request limit is the mitigation. It defaults to 16 KiB,
`SMALL_BODY_LIMIT`, on every route; only item create and item update, the two
that carry an image, raise it to `TALDRO_MAX_IMAGE_BYTES * 4 / 3 + 65536`
(13.4 MiB at the default). Applying the large limit to every route, as an
earlier revision did, let a handful of concurrent large-body requests buffer
past the pod before any handler, validation or the memory budget ran, and on
the anonymous `/auth/login` and `/auth/register` no credentials were needed: a
dozen 13.4 MiB bodies exceed the whole 256 MiB. The small default closes that
outright. The two image routes still carry the large limit and their
concurrent bodies are not bounded process-wide; that residual is authenticated
(only a member can create or update an item), it is the only large-body
surface left, and it sits behind Traefik's per-source rate limit — but a
determined authenticated client uploading many images at once is the one way
left to pressure memory with request bodies, and a future revision would bound
in-flight upload bytes to close it.

The budget bounds what blocking work uses, and one allocator setting makes it
bound what the process holds. glibc serves a large allocation with `mmap`
only until the first one is freed, then raises its threshold to that size, so
every later 19 MiB argon2 array came from the arena of the thread that ran
it, and an arena keeps what is freed into it. Tokio starts a new blocking
thread whenever none is idle, each with its own arena: with the budget in
place, ten bursts of 50 logins still held 236-242 MiB between bursts. So
`main` fixes the threshold at 1 MiB (`mallopt(M_MMAP_THRESHOLD)`, which also
turns the adjustment off); the same load then peaked at 128 MiB and fell back
to 7-12 MiB after every burst. Allocations under a MiB are unaffected.

Database waits are bounded the same way. The pool gives a handler 5 s to get
a connection. Every pooled connection starts with `statement_timeout = 10s`,
lock waits included, well under the 30 s request timeout: the timeout drops
the handler but not its query, and Postgres goes on waiting on a lock for a
client that has left while the connection is unusable. Every transaction that
takes an inventory lock (the advisory lock of item writes and of the inventory
`PATCH`, the row lock of the last-owner rule and of account deletion) sets
`lock_timeout = 5s` first.
Running out of any of these is capacity, not a bug, and answers 503
`unavailable` with `Retry-After` rather than 500 `internal`: a pool that timed
out, `55P03 lock_not_available` and `57014 query_canceled`. Migrations run on
a connection of their own with no statement timeout.

### OpenAPI

The document is generated from the code with utoipa and served at
`/openapi.json`. The repository also commits `api/openapi.json`, produced by
`taldro openapi`; CI fails when the committed copy is stale. Every `/api/v1`
endpoint, schema and error code above appears in the document, with the error
shape declared once and referenced. The operational routes (`/healthz`,
`/readyz`, `/metrics`, `/docs`, `/openapi.json`) are deliberately outside it.

`/metrics` is not served to the public host (security audit M2, 2026-10-02).
It has a listener of its own, `TALDRO_METRICS_BIND` (default `0.0.0.0:9090`,
`off` for none), which the chart exposes as the Service port `metrics` and
admits only from the monitoring namespace; the ingress routes the `http` port
alone. Until the cluster scrapes that port, the API listener still answers
`/metrics`, but only to a request carrying no `x-forwarded-for`, `forwarded`
or `x-real-ip` — every request through Traefik has the first — and a 404
otherwise; that fallback goes once the scrape has moved. `/docs` and
`/openapi.json` stay public on purpose: they describe exactly what the SPA
bundle and the app already reveal, and carry no hostnames, configuration or
data.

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
  uniqueness across live and trashed items, both lookups; numbers: the
  counter from `000-000`, skipping held strings and trashed and retired
  numbers, `off`, the owner's `next_number`, exhaustion, two concurrent
  creates, custom numbers set, replaced, cleared, taken and yielded, every
  purge retiring, `reuse_numbers`, tag edits leaving the number, lookup by
  number, and the migration's backfill; image sniffing for
  the three accepted formats and two rejected ones, thumbnail orientation,
  ETag and 304; pagination and cursor; search escaping; the pixel budget one
  pixel over and exactly at it, on create and update; the memory budget
  refusing with 503 and `Retry-After` when exhausted, identically for a known
  and an unknown login; pool exhaustion, a lock timeout and a statement
  timeout each answering 503.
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
    items/                model.rs handlers.rs tree.rs trash.rs tags.rs numbers.rs lookup.rs
    images/               decode.rs handlers.rs
    openapi.rs
    metrics.rs
    tasks.rs              purge loop
  tests/
    common/mod.rs
    auth.rs inventories.rs members.rs invites.rs items.rs tree.rs trash.rs tags.rs numbers.rs images.rs lookup.rs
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
| Image formats | JPEG and PNG; WebP sniffed and refused | Accept WebP too (its lossless decoder's memory cannot be bounded with the current library, so a small file could OOM the pod) |
| Auth | Email + password, opaque non-expiring device tokens | JWT + refresh; OIDC |
| Token idle expiry | None | 90-day idle expiry |
| Signup | Invite-only, first user bootstraps | Open registration; admin-created users |
| Delete | Trash with cascade and per-operation restore | Children move up; refuse if non-empty; hard cascade |
| Core fields | name, description, quantity | archived flag, purchase info, notes as columns |
| Tag lookup | Per inventory and across all memberships | Per inventory only |
| Item numbers | A tag row of kind `number`: one namespace with tags, found by both lookups | A column on `items` (a second uniqueness rule, a second lookup path, and a number that could equal a tag) |
| Number counter | Per inventory, forward only, skipping every held string; never re-issues, never yields | Reusing the lowest free number (unpredictable after a purge); a Postgres sequence (cannot skip strings a person already set) |
| Deleted numbers | Retired on purge and refused as `number_retired`; `reuse_numbers` frees them for a person, not for the counter | Freed by the purge cascade (a purged item's printed label would lead to a stranger) |
| Numbering settings | Optional fields of `InventoryWrite`, the body `PATCH /inventories/{inv}` already had, `name` still required | A new `UpdateInventory` body (renames the schema the app's generated client calls, so the committed app stops compiling); a separate settings endpoint |
| Framework | axum + sqlx + utoipa | actix-web + diesel; Loco; Poem |
| Control characters | Rejected in short text, kept in descriptions and property values | Rejected everywhere but newline; accepted everywhere except tags |
| Capacity | One weighted memory budget (128 MiB) for argon2 and decoding, 503 with `Retry-After` past a 2 s wait; an 8 MP pixel budget from the header | Per-request limits only; a concurrency limit per kind of work; queueing without bound; rate limiting |
| Request bodies | 16 KiB default, the 13.4 MiB image limit only on the two image routes | The image limit on every route (a handful of concurrent large bodies OOM the pod, no credentials needed on the auth routes); a process-wide in-flight-bytes bound (deferred) |
