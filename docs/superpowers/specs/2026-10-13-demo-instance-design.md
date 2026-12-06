# A public demo instance: demo.taldro.com

Design, 2026-10-13. The owner approved the shape (a separate instance, an API demo mode, ephemeral guests with a
template inventory, a capped AI taste, a web landing and banner, a site button, monitoring) and delegated every
remaining decision, with the instruction to decide conservatively, cost and abuse first. Each decision below says
what it costs if wrong. Plan: `docs/superpowers/plans/2026-10-13-demo-instance.md`.

## Who it is for

Somebody on taldro.com who wants to see the product before asking for an invite. Today the only way in is an
invite. With this, **Try the demo** opens demo.taldro.com, one click on **Start demo** gives them a furnished home
inventory (38 things, 19 with photos, three labelled boxes) for 30 minutes: browse, search, move, add, take a
photo and let the AI draft it, ask where the camping stove is. Then it is gone, and nothing they typed outlives
the half hour.

## Goals and non-goals

- **Goals:** no account, no email, one click; a realistic inventory; AI that can be tried but never costs more
  than a fixed small amount; no state that accumulates; prod untouched (a separate instance, a mode that is off
  by default and does nothing when off).
- **Non-goals:** the mobile apps (they stay on prod only and get no demo entry); converting a demo into a real
  account (nothing is carried over); a German web UI (the web UI is English; the language choice picks the
  inventory's language); label printing, receipts, sharing, import/export in the demo.

## Decisions

**D1. A separate instance, not a mode of prod.** Namespace `taldro-demo` on main-ha, its own CloudNativePG
cluster (1 instance), no k8up backup, the prod chart and images. A demo bug or abuse can never touch prod data.
Cost if wrong: one more small database and two pods (about 300 MiB in all; see D14).

**D2. `TALDRO_DEMO=on` is the API's demo mode**, `off` by default; any other value refuses to boot. When on,
the API refuses to boot if SMTP is configured (`TALDRO_SMTP_HOST`), if a plan key is configured
(`TALDRO_PLAN_KEY`), or if AI is configured with any access but `taste`: each of those would let a guest send
mail, get a paid plan's allowance, or spend AI without a cap. Cost if wrong: none; these are boot errors.

**D3. The only way in is `POST /api/v1/demo/session`** (`{ "lang": "en" | "de" }`, anonymous). It creates a
guest account (no email, no password), copies the template inventory of that language into an inventory the guest
owns, and returns a session token, in one transaction. With demo off the route answers `404` as any unknown route
does, so prod does not even reveal it exists. Registration, login and every mail flow answer `403` with reason
`demo_disabled` (D7).

**D4. A guest lives 30 minutes, counted from creation, not from last use.** The session token's `expires_at` is
the guest's `expires_at`, so the existing token extractor refuses it at minute 30 with no new code on the request
path. A background loop (every 60 s, demo only) deletes every expired guest and everything they own. Photos are
`bytea` rows in `item_images` and go with their items by cascade. Cost if wrong: 30 minutes may be short for a
thorough look; the constant is one line (`GUEST_MINUTES`).

**D5. Guest identity.** A `users` row with `email = guest-<uuid>@demo.invalid` (the column is `not null unique`;
`.invalid` is reserved by RFC 2606 and can never be delivered), `password_hash = '!demo'` (not a PHC string, so
no password ever verifies against it), `display_name = 'Demo guest'`, `email_verified_at = now()` (the taste
refuses unverified accounts; a guest has nothing to verify). A row in `demo_guests` marks the account as a guest
and carries `lang` and `expires_at`. Only accounts in `demo_guests` are ever deleted by the demo code.

**D6. The template is two inventories in the demo database, built at boot from assets baked into the API image**
(`api/assets/demo/`: `inventory.en.json`, `inventory.de.json`, 19 JPEGs, `photos.tsv` with their licences — all
CC0 or public domain). Nothing is downloaded at runtime. The template inventories have no members, so no route
can reach them (every inventory route goes through membership). `demo_templates` records each one's checksum (a
SHA-256 over the JSON and the photos) and item count; boot and the nightly reset rebuild a template whose checksum
or count differs. A guest's copy is ONE SQL statement (items, tags and item numbers, images) inside the session
transaction: no image decoding per guest, well under a second for 38 items and about 2.5 MB of photos.
`docs/store/demo/` keeps its screenshot seeding script, reading the moved JSON and the committed photos instead of
downloading them.

**D7. Blocked in the demo** (`403 forbidden`, `details.reason = "demo_disabled"`), by ONE table of method and
path in `api/src/demo/block.rs`, applied by one middleware after routing, so a handler cannot forget it and a
test fails if an entry names a path the API does not have:

| Area | Operations |
|---|---|
| Accounts | `POST /auth/register`, `/auth/login`, `/auth/forgot`, `/auth/reset`, `/auth/verify`; `POST /me/verification/resend`, `/me/password`, `/me/email`; `DELETE /me` |
| API tokens | `GET`, `POST /me/tokens`; `DELETE /me/tokens/{id}` |
| Plans | `POST /me/plan/redeem`; `DELETE /me/plan` |
| Inventories | `POST /inventories` (create), `DELETE /inventories/{inv}`, `POST /inventories/import`, `GET …/export` |
| Sharing | `GET`, `POST …/invites`; `DELETE …/invites/{id}`; `GET /invites/{code}`; `POST /invites/{code}/accept`; `PATCH`, `DELETE …/members/{user}` |
| Printing | every `…/printers*`, `…/print-jobs/{job}`, `…/printer-agents/{id}`, `…/items/{id}/print`, and all four `/agent/*` routes |
| Receipts | `POST …/ai/receipt`; `POST …/receipts`; `GET`, `DELETE …/receipts/{id}`; `GET …/receipts/{id}/document` |

Creating and deleting inventories is blocked because a guest's one inventory is the demo, and because every
extra inventory would be another item allowance (D9). `PATCH /me` (display name), items, tags, trash, search,
lookup, Ask, drafts and find stay open.

**D8. Limits on starting a demo**, counted in the database (so they survive restarts and hold for any number of
replicas) under one advisory lock, in this order:

1. **Per network: 5 starts per rolling hour** per `ClientIp::network_key()` (IPv6 by /64, IPv4 by address) →
   `429 rate_limited` with `retry_after_seconds` until the oldest start in the window is an hour old. The key is
   stored as its SHA-256, never as the address, and rows older than two days are deleted nightly.
2. **Per day: 200 starts per Europe/Berlin calendar day** → `503 unavailable`, reason `demo_full`, `Retry-After`
   until the next Berlin midnight. The web says "All demo slots are taken for today."
3. **At once: 25 live guests** → `503 unavailable`, reason `demo_busy`, `Retry-After: 60`.

The three numbers are `TALDRO_DEMO_STARTS_PER_HOUR` (5), `TALDRO_DEMO_STARTS_PER_DAY` (200) and
`TALDRO_DEMO_LIVE_GUESTS` (25), positive integers, so an operator can tighten them without a release. A refused
start writes nothing. Cost if wrong: a busy launch day turns visitors away with a polite message, which is the
intended failure.

**D9. Storage is bounded.** A guest can hold at most **60 items** (the item limit of the existing plan guard:
in demo mode `free_items = 60` instead of 2 000, so the existing refusal and its UI copy apply), and the demo
chart sets `maxImageBytes` to 2 MiB. Worst case per guest: 60 photos of 2 MiB ≈ 125 MB; times 25 live guests ≈
3 GB, inside a 5 Gi volume. In practice the web downscales photos before upload and a guest holds about 3 MB.

**D10. AI is a taste of 3 actions per guest and 50 per day for the instance**, through the existing ledger:
`TALDRO_AI_ACCESS=taste`, `TALDRO_AI_TASTE_ACTIONS=3`, `TALDRO_AI_TASTE_DAILY_CAP=50`. No new AI code. The
ledger's `ai_usage.user_id` is `on delete set null`, so a deleted guest's actions still count toward the day's
cap (the cap's day is the ledger's UTC day, as everywhere else). **Model: `claude-haiku-5-5`** (the current
Haiku; owner decision 2026-10-13, replacing `claude-haiku-4-5`) via `TALDRO_AI_MODEL` (the model is per
instance), with its prices ($0.10 / $0.50 per million tokens for prompts up to 100K tokens, to be confirmed
against Anthropic's price page at deploy) in the chart so the ledger records cost. A draft costs well under a
tenth of a cent; 50 a day is at most about $1 a month. **The Anthropic key is dedicated to the demo, in its own Anthropic
workspace with a monthly spend limit of $15** (owner action), so even a bug in the caps cannot spend more. Haiku
is not measured on the draft evaluation set; a demo draft that is a little less exact than prod's is acceptable,
and the coordinator may swap the model by one value. Ask actions (`TALDRO_AI_ACTIONS`) keep their Anthropic
default; a wrong proposal in a 30-minute throwaway inventory harms nothing.

**D11. Nightly reset at 03:00 Europe/Berlin, in process.** The same 60-second loop claims the day's reset with
one `update demo_state … returning` (the Berlin date and hour come from Postgres' time zone data, no new crate),
so with several replicas exactly one runs it. It deletes every guest (also live ones: at 03:00 that is nobody or
almost nobody), every inventory that has no member and is not a template, start records older than two days,
and then re-verifies both templates (D6). Ledger rows are kept: they are the spend record and hold no personal
data once the guest is gone. Chosen over a CronJob because it needs no chart change, no second credential and no
time zone in a manifest.

**D12. `GET /server` gains `demo`**: `null` off demo, else `{ guest_minutes: 30, ai_actions: 3 }`
(`ai_actions` is the taste size, 0 without AI). **`UserDto` gains `demo_expires_at`**: `null` except for a guest.
Both declared optional in the document, so the apps' fixtures keep compiling; the apps ignore them.

**D13. Web.** In demo mode `/signin`, `/register` and `/invite` render the **demo landing** instead (the root
redirects there when signed out). A persistent **banner** on every signed-in screen counts down and shows the AI
actions left. At zero, or when any request answers `401` in demo mode, the app signs out and shows the **ended**
screen with **Start a new demo**. Every control for a blocked operation is disabled with the tooltip **Not
available in the demo**; pages that are nothing but a blocked feature (API tokens, printers, a receipt) show that
sentence instead of their content. The UI proxy gets one route line so `POST /api/v1/demo/session` is sealed into
the cookie like login (the token never reaches JavaScript), always as a tab-lifetime cookie. The wording table is
`ui/web/src/demo/demoCopy.ts`; the apps have no demo, so there is no second table.

**D14. Deploy.** ArgoCD app `taldro-demo` in `clusters/main-ha/apps/taldro-demo/` (k8s repo), modelled on
`taldro-staging`: the prod chart `taldro` on prod's version range; only the UI has an ingress (`demo.taldro.com`),
the API has none (no apps, no print agents need it); the `noindex` Traefik middleware on the UI ingress;
embeddings OFF (owner-confirmed 2026-10-13; they cost 700 MiB of memory on a cluster whose nodes run near full; the demo searches by words
only); no SMTP; `trashRetentionDays: 1`, `aiThreadRetentionDays: 1`; API requests 64Mi/limits 384Mi. CNPG 1
instance, 5 Gi, `enablePDB: false`, no k8up annotations. The SOPS secret `taldro-demo` holds only
`TALDRO_UI_COOKIE_KEY` and `ai-api-key`; `taldro-demo-ghcr-pull` is the pull secret.

**D15. taldro.com gets "Try the demo"** beside the two existing calls to action (hero and footer), as a
`button-quiet` link to `https://demo.taldro.com`. Only after the demo answers.

**D16. Monitoring.** Uptime Kuma (`scripts/uptime-kuma/taldro-monitors.py` in the k8s repo) and the external
probe (`apps/external-probe/deployment.yaml` in k8s-infra) each get `https://demo.taldro.com/api/v1/server` with
the keyword `"guest_minutes"`: it proves the UI, the proxy, the API and the database answer AND that demo mode is
on (a demo pod that lost `TALDRO_DEMO` would be an ordinary invite-only instance with no way in).

## Data

Migration `NNNN_demo.sql` (the next free number), additive, unused off demo except one `demo_state` row:

- `demo_templates (lang pk check en|de, inventory_id unique → inventories on delete cascade, checksum, item_count, built_at)`
- `demo_guests (user_id pk → users on delete cascade, lang, created_at, expires_at)`, index on `expires_at`
- `demo_starts (id pk, network bytea, created_at)`, indexes `(network, created_at)` and `(created_at)`
- `demo_state (id smallint pk check id = 1, last_reset_on date)` with its one row

Deleting a guest (one transaction): lock its `demo_guests` row; delete the inventories it is the ONLY member of
and that are not templates (items, tags, images, threads, proposals, trash go by cascade); delete the `users` row
(tokens, memberships, `demo_guests` by cascade; `ai_usage` and AI changes keep their rows with `user_id` null).

## Abuse and cost, summed up

| Threat | Bound |
|---|---|
| AI spend | 3 per guest, 50 per UTC day, a cheap model, a $15/month limit on a dedicated key |
| Guest creation floods | 5/h per /64, 200/day, 25 at once |
| Disk | 60 items × 2 MiB per guest × 25 guests ≈ 3 GB in a 5 Gi volume; everything deleted at 30 min and nightly |
| Mail as a spam relay | no SMTP; boot refuses one; every mail route blocked |
| Accounts that outlive the demo | no login, no password, no tokens; guests deleted at 30 min and every night |
| Sharing illegal content | no invites, no export, no public links; photos visible only to the guest who uploaded them, for at most 30 min |
| Search engines | `X-Robots-Tag: noindex, nofollow` |

## Privacy

What a guest enters and photographs is stored for at most 30 minutes (plus at most one minute for the sweep) and
then deleted with no backup. AI features send the photo or text to Anthropic, as on prod. The network address is
kept only as a hash for two days, for the start limits. **Follow-up (not in this work):** the privacy policy
(`https://taldro.com/privacy`) gets a short "Demo (demo.taldro.com)" section saying exactly this; the final task files it as an issue with this
paragraph as the draft.

## Testing

- **API integration** (`#[sqlx::test]`, the existing `App` helpers, a `Config` with demo on): session creation
  (201, 38 items, 19 images, tags and numbers equal to the template's, token expiry = guest expiry, under 1 s);
  the route is 404 with demo off; each limit at its boundary (per /64 with two addresses in one /64, per day,
  live); expiry deletes the account and every row it owned and nothing else (another guest, the templates); the
  nightly reset with a fixed clock (due once per Berlin day, not before 03:00); every blocked operation is 403
  `demo_disabled` and an open one is not; the AI taste is 3 for a guest and a deleted guest's actions still fill
  the daily cap; the config refusals.
- **Web** (Vitest, Testing Library, MSW): the landing (both languages, the privacy note, the three refusals'
  messages), the banner's countdown and AI count with fake timers, the ended screen on expiry and on a 401, the
  disabled controls; the UI proxy's test that the demo route seals the token.
- **E2E smoke** `scripts/demo-smoke.sh <base-url>`: through the UI proxy like a browser — `/server` says demo,
  a German demo starts and its inventory is "Zuhause" with 38 items, a blocked route answers `demo_disabled`, the
  token never appears in a body. Run once against the deployed demo.

## Rollout

Contract → (template ‖ blocking + chart ‖ web) → sessions → a prod release (the demo runs the prod chart) → the
k8s app → site button and monitors. Prod is unaffected at every step: the mode is off there, the new route is
404, the migration only adds tables.

## Owner action items

1. Create an Anthropic workspace `taldro-demo` with a monthly spend limit of $15 and an API key in it; store the
   key in Bitwarden (AI Access collection); the deploy lane puts it into the SOPS secret.
2. Make `demo.taldro.com` resolve to the cluster's ingress (no DNS automation was found in k8s or k8s-infra).
3. The k8s and k8s-infra repos' `CLAUDE.md` forbid committing or pushing without the owner's confirmation: give
   it for the deploy and the site/monitoring changes.
4. Approve the privacy paragraph above for the privacy policy.
