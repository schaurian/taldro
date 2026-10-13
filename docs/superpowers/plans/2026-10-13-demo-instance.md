# Public demo instance (demo.taldro.com) — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A public demo at demo.taldro.com: one click on **Start demo** gives an anonymous visitor a furnished home inventory (EN "Home" or DE "Zuhause", 38 items, 19 photos) for 30 minutes, with 3 AI actions, after which the account and everything in it are deleted. Prod is untouched: a separate instance, and an API mode that is off by default.

**Architecture:** API — `TALDRO_DEMO=on` in `config.rs` (with boot refusals: SMTP, plan key, AI access other than `taste`); `api/src/demo/`: `mod.rs` (routes, DTOs, constants), `template.rs` (the two template inventories built at boot from `api/assets/demo/`, and the one-statement copy), `session.rs` (`POST /demo/session`: limits, guest, copy, token), `sweep.rs` (expiry deletion and the nightly reset), `block.rs` (the one table of blocked operations and its middleware). Migration `NNNN_demo.sql`. A 60-second loop `tasks::spawn_demo`. `GET /server` gains `demo`, `UserDto` gains `demo_expires_at`. AI is the existing taste, configured. UI proxy — one route line. Web — `ui/web/src/demo/` (THE wording table `demoCopy.ts`, `useDemo`, landing, ended screen, banner, `DemoLock`). Deploy — chart value `config.demo`; ArgoCD app `taldro-demo` in the k8s repo; site button; Uptime Kuma and the external probe.

**Tech Stack:** Rust 2024, axum 0.8 + `utoipa-axum`, sqlx 0.8 (`#[sqlx::test]`, offline macros), PostgreSQL 18 (`uuidv7()`, `at time zone 'Europe/Berlin'`), `sha2`, `cargo-nextest`. Web — TypeScript strict, React 19, Mantine 8, TanStack Query 5 / Router 1, `openapi-fetch`, Vitest + Testing Library + MSW. UI proxy — axum, `axum-extra` private cookies. Deploy — Helm, ArgoCD, CloudNativePG, Traefik, SOPS (age).

**Spec:** `docs/superpowers/specs/2026-10-13-demo-instance-design.md`, the whole document (D1–D16), as amended by the coordinator's rulings and the decided questions below.

## Coordinator rulings

Owner decisions of 2026-10-13, applied in PR C:
- **AI model for the demo: `claude-haiku-5-5`** (the current Haiku, $0.10 / $0.50 per million tokens up to
  100K-token prompts), not Haiku 4.5. Spec D10 and Task 14 say so.
- **"Request an invite"** links to `mailto:taldro@schauer.to?subject=taldro%20invite` (Decided question 8's
  `REQUEST_INVITE_URL`).
- **Embeddings off in the demo:** confirmed (spec D14).

---

## Global Constraints

Every task inherits these.

- **Contract first.** PR **C** (Tasks 1–2) is the contract: `TALDRO_DEMO` and its refusals, the DTOs, `POST /demo/session` answering `404` with demo off and `501 not_implemented` with demo on, `ServerInfo.demo`, `UserDto.demo_expires_at` (always `null` in C), the error reasons, the regenerated `api/openapi.json`, **both** generated clients (`mise run ui:client`, `mise run app:client`) and `ui/web/src/api/schema.d.ts`. PRs **B**, **S**, **W** and T's Task 4 start from C on `main`; T's Task 3 (assets only) starts at once. No later task regenerates or hand-edits a generated file except where it changes the API document (S does not change it). On a conflict in `api/openapi.json`, `api/.sqlx/` or a generated client: take `main`'s and rerun the generator.
- **ONE wording table:** `ui/web/src/demo/demoCopy.ts`. The apps get no demo; there is no second table.
- **Nothing heavy on the workstation.** Every cargo, npm, generator and chart gate runs on the build host: push, then `w0-build <git-ref> '<command>; echo "EXIT=$?"'`; read the `w0-build: <ref> = <sha>` line (it must be the pushed commit) and the `EXIT=` line. Never pipe a gate into `tail`/`head`/`grep`/`jq`. Each run has its own Postgres with migrations applied (`DATABASE_URL` is exported). Anything longer than two lines is a committed script. Formatting: `w0-fmt <git-ref> <path>… | git apply`, committed as `style(api|ui): format`. The one-time photo fetch (Task 3) also runs on w0.
- **Stage by explicit path.** Never `git add -A`, `git add .`, `git commit -a`. Before every merge: `gh pr diff <n> --name-only` lists only the paths that PR's tasks name. Merge gate: `gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"` in the foreground, then `gh pr merge --squash <url>`. No auto-merge. In the k8s and k8s-infra repos (GitLab), the same rule with `git diff --name-only origin/main...HEAD`, and their `CLAUDE.md` applies: commit and push only after the coordinator relays the owner's go (Decided question 9).
- **Mutations.** Every rule has a test that fails without it; each task names its mutation. Per PR the lane RUNS the **must-run** ones, batched in ONE committed script (`scripts/mut-demo-<pr>.sh`: apply by exact anchor, run the named test, record red/green, revert; an anchor that no longer matches fails the batch) and ONE `w0-build` call, and lists the rest in the PR body as "not run".

  | # | Rule | Task | PR | Mutation | Test it must break |
  |---|---|---|---|---|---|
  | **MC1** | Demo mode never runs with uncounted AI | 1 | C | delete the `access != Taste` refusal in `demo_config` | `config::tests::demo_refuses_ai_access_all` |
  | **MC2** | Prod has no demo route | 1 | C | delete the `config.demo.is_none()` → `NotFound` guard in `start_session` | `demo_contract`: `the_route_is_404_off_demo` |
  | MC3 | Demo mode never sends mail | 1 | C | delete the SMTP refusal | `config::tests::demo_refuses_smtp` |
  | MC4 | A guest's item allowance is 60 | 1 | C | `free_items: crate::plan::FREE_ITEMS` in the demo branch | `config::tests::demo_sets_the_item_limit` |
  | **MT1** | A copy is complete | 4 | T | delete the `tags as (insert into item_tags …)` CTE from `COPY_SQL` | `demo_template`: `a_copy_equals_the_template` |
  | MT2 | A changed template is rebuilt | 4 | T | compare only `item_count` in `ensure` | `demo_template`: `a_changed_checksum_rebuilds` |
  | MT3 | A copy shares nothing with the template | 4 | T | `copy_into` returns `Ok(template)` instead of the new id | `demo_template`: `editing_a_copy_leaves_the_template_alone` |
  | **MB1** | A guest cannot mint an API token | 5 | B | delete the `("POST", "/api/v1/me/tokens")` row of `BLOCKED` | `demo_block`: `a_guest_cannot_mint_a_token` |
  | **MB2** | A guest cannot invite anybody | 5 | B | delete the `("POST", "/api/v1/inventories/{inv}/invites")` row | `demo_block`: `a_guest_cannot_invite` |
  | MB3 | Off demo nothing is blocked | 5 | B | drop the `config.demo.is_some()` check in the middleware | `demo_block`: `off_demo_tokens_still_work` |
  | MB4 | The chart renders `TALDRO_DEMO` only when asked | 6 | B | render the line unconditionally | `scripts/chart-lint.sh` golden diff |
  | **MS1** | The per-network limit keys on the /64 | 7 | S | hash `ip.0` instead of `ip.network_key()` in `start_session` | `demo_session`: `the_sixth_start_from_one_64_is_refused` |
  | **MS2** | The daily cap holds | 7 | S | delete the `starts_today >= per_day` check | `demo_session`: `the_day_cap_says_demo_full` |
  | **MS3** | A guest session ends at 30 minutes | 7 | S | issue the token with `issue_token` (30 days) instead of `issue_token_until` | `demo_session`: `the_token_dies_with_the_guest` |
  | **MS4** | Expiry deletes everything the guest owned | 8 | S | delete the `delete from inventories …` statement in `delete_guest` | `demo_sweep`: `expiry_deletes_every_row_the_guest_owned` |
  | **MS5** | A deleted guest's AI still fills the day | 8 | S | add `delete from ai_usage where user_id = $1` to `delete_guest` | `demo_sweep`: `a_deleted_guest_still_counts_toward_the_ai_day` |
  | MS6 | The live cap holds | 7 | S | delete the `live >= live_guests` check | `demo_session`: `the_live_cap_says_demo_busy` |
  | MS7 | The reset runs once per Berlin day, from 03:00 | 8 | S | drop `and extract(hour …) >= 3` from `CLAIM_SQL` | `demo_sweep`: `no_reset_before_three` |
  | MS8 | The reset keeps the templates | 8 | S | drop the `not exists (… demo_templates …)` clause of the orphan delete | `demo_sweep`: `the_reset_keeps_the_templates` |
  | **MW1** | The demo token never reaches JavaScript | 10 | W | delete the `/api/v1/demo/session` route line in `ui/server/src/lib.rs` | `ui/server/tests/auth.rs`: `demo_session_is_sealed_into_the_cookie` |
  | **MW2** | The landing warns before anything is created | 11 | W | remove `{demoCopy.LANDING_NOTE}` from `DemoLanding` | `DemoLanding.test.tsx`: `says it is deleted and asks for no personal data` |
  | MW3 | At zero the demo signs out | 12 | W | delete the `logout()` call in `DemoBanner`'s expiry effect | `DemoBanner.test.tsx`: `at zero it signs out and shows the ended screen` |
  | MW4 | Blocked controls are disabled | 13 | W | `DemoLock` renders its child unchanged | `DemoLock.test.tsx`: `disables and explains` |

  **Must-run per PR:** C — MC1, MC2. T — MT1. B — MB1, MB2. S — MS1, MS2, MS3, MS4, MS5. W — MW1, MW2. D, M — none (the smoke run is their proof).
- **No emulator run.** Nothing under `app/` changes except the regenerated client in C, whose gate is the Android compile.
- **E2E once:** `scripts/demo-smoke.sh https://demo.taldro.com` after D is live (Task 14), and again in Task 16.
- **Builders dispatch no subagents.** At most three lanes at a time; the coordinator sequences.

---

## PRs, lanes and the order they merge

| PR | Repo / branch | Tasks | Needs merged first | Must-run |
|---|---|---|---|---|
| C | taldro `feat/demo-contract` | 1–2 | — | MC1, MC2 |
| T | taldro `feat/demo-template` | 3–4 | Task 3 at once; Task 4 on C (it needs `DemoLang` and `demo/mod.rs`) | MT1 |
| B | taldro `feat/demo-block` | 5–6 | C | MB1, MB2 |
| W | taldro `feat/ui-demo` | 10–13 | C | MW1, MW2 |
| S | taldro `feat/demo-sessions` | 7–9 | C, T | MS1–MS5 |
| — | release-please PR | — | B, S, W | — (coordinator merges it; the demo runs the prod chart) |
| D | k8s `feat/taldro-demo` | 14 | the release; owner actions 1–3 | — |
| M | k8s `feat/taldro-demo-site-monitors` + k8s-infra `feat/probe-taldro-demo` | 15 | D live | — |
| F | taldro `docs/demo-checklist` | 16 | all | — |

**Task count:** 16.

---

## File structure

**Created (taldro)**
- `api/src/demo/{mod.rs,template.rs,session.rs,sweep.rs,block.rs}`; `api/migrations/NNNN_demo.sql` (4).
- `api/assets/demo/{inventory.en.json,inventory.de.json,photos.tsv,photos/<key>.jpg ×19}` (3); `scripts/demo-photos.sh` (3).
- `api/tests/{demo_contract.rs,demo_template.rs,demo_block.rs,demo_session.rs,demo_sweep.rs}`; `api/tests/common/demo.rs`.
- `scripts/demo-smoke.sh` (9); `scripts/mut-demo-{contract,template,block,sessions}.sh`; `scripts/mut-ui-demo.sh`.
- `ui/web/src/demo/{demoCopy.ts,useDemo.ts,DemoLanding.tsx,DemoEnded.tsx,DemoBanner.tsx,DemoLock.tsx,banner.ts}` + tests.

**Changed (taldro)**
- API: `config.rs`, `error.rs`, `lib.rs` (module, routes, middleware), `main.rs` (boot `ensure`, the loop), `tasks.rs` (`spawn_demo`), `auth/{dto.rs,handlers.rs,server_info.rs}`, `openapi.rs` (tag), `.sqlx/`, `openapi.json`, `tests/openapi.rs` if it lists tags; `.env.example`.
- Clients: `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**` (C only).
- UI proxy: `ui/server/src/lib.rs`, `ui/server/tests/auth.rs`.
- Web: `routes/auth/routes.tsx`, `api/client.ts`, `api/errors.ts`, `api/useServerInfo.ts` (one export), `components/AppShell.tsx`, `test/handlers.ts`, `test/fixtures.ts`, and the pages Task 13 lists.
- Docs/deploy: `docs/store/demo/seed-demo.sh` (3; `inventory.*.json` and `photos.tsv` move out of `docs/store/demo/`), `deploy/helm/taldro/{values.yaml,templates/configmap.yaml}` (6).

**k8s repo:** `clusters/main-ha/apps/taldro-demo/{application.yaml,postgresql-cluster.yaml,database.yaml,postgresql-networkpolicy.yaml,noindex-middleware.yaml}`, `clusters/main-ha/apps/taldro-namespaces.yaml`, `clusters/main-ha/apps/kustomization.yaml`, `clusters/main-ha/secrets/{taldro-demo-secrets.yaml,taldro-demo-ghcr-pull.yaml}` (14); `clusters/main-ha/apps/taldro-site/site/index.html`, `scripts/uptime-kuma/taldro-monitors.py` (15). **k8s-infra:** `apps/external-probe/deployment.yaml` (15).

---

## Conventions for every task

- Failing test first, then the implementation, then the passing run, then the named mutation, then the commit with explicit paths.
- Unit runs: API `w0-build <branch> 'cd api && cargo nextest run --test <name>; echo "EXIT=$?"'`; web `w0-build <branch> 'cd ui/web && npm ci && npm run test -- <path>; echo "EXIT=$?"'`; UI proxy `w0-build <branch> 'cd ui/server && cargo nextest run --test auth; echo "EXIT=$?"'`.
- Gates. API: `mise run api:lint && cargo sqlx prepare --check -- --all-targets && mise run api:openapi:check && cargo nextest run`. Web: `cd ui/web && npm ci && npm run lint && npm run typecheck && npm run test && npm run build`. UI proxy: `cd ui/server && cargo clippy --all-targets -- -D warnings && cargo nextest run`. Android (C only): `mise run app:check && mise run app:client:check`. Chart (B only): `scripts/chart-lint.sh`.
- `cargo sqlx prepare -- --all-targets` and `mise run api:openapi` run on w0 in the call that needs them; their output comes back by `git diff` / `git apply`.
- Test helper (created in Task 1, extended later): `api/tests/common/demo.rs` with `pub fn demo_config() -> Config` (`Config::for_tests()` with `demo: Some(DemoConfig { starts_per_hour: 5, starts_per_day: 200, live_guests: 25 })` and `free_items: DEMO_ITEMS`) and `pub async fn start(app: &App, ip: &str, lang: &str) -> Resp` (`app.post_anon_from(ip, "/api/v1/demo/session", json!({"lang": lang}))`).

---

## Decided questions

### 1. Constants and configuration (exact)
In `api/src/demo/mod.rs`:

```rust
/// A guest lives this long from creation (spec D4). The token's `expires_at` is the guest's.
pub const GUEST_MINUTES: i32 = 30;
/// The item limit of every inventory in demo mode (spec D9); replaces `plan::FREE_ITEMS` there.
pub const DEMO_ITEMS: u32 = 60;
/// Start records are kept this long for the per-network window; the nightly reset deletes older ones.
pub const START_RETENTION_DAYS: i32 = 2;
/// `pg_advisory_xact_lock(DEMO_LOCK_CLASS, key)`: 1 = starts, 2 = templates. A class of its own,
/// so it never meets `ledger::ADVISORY_CLASS` or `plan::PLAN_LOCK_CLASS`.
pub const DEMO_LOCK_CLASS: i32 = 0x0de0;
pub const GUEST_DISPLAY_NAME: &str = "Demo guest";
pub const GUEST_PASSWORD_HASH: &str = "!demo";
```

In `config.rs`: `pub demo: Option<DemoConfig>` on `Config` (`None` in `for_tests()` and when off) and

```rust
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct DemoConfig {
    /// TALDRO_DEMO_STARTS_PER_HOUR, default 5: starts per network key per rolling hour.
    pub starts_per_hour: u32,
    /// TALDRO_DEMO_STARTS_PER_DAY, default 200: starts per Europe/Berlin day.
    pub starts_per_day: u32,
    /// TALDRO_DEMO_LIVE_GUESTS, default 25: guests alive at once.
    pub live_guests: u32,
}
```

`fn demo_config(get, smtp_set: bool, plan_key_set: bool, ai: Option<&AiConfig>) -> Result<Option<DemoConfig>, ConfigError>`, read after `mail`, `ai` and `plans`: `TALDRO_DEMO` unset or `off` → `Ok(None)`; `on` → the three positives (the existing `positive` helper's rules) and the refusals, in this order and with these texts:
- SMTP configured → `ConfigError::Invalid("TALDRO_DEMO", "a demo instance sends no mail: unset TALDRO_SMTP_HOST".into())`
- plan key → `Invalid("TALDRO_DEMO", "a demo instance takes no plan key: unset TALDRO_PLAN_KEY".into())`
- `ai.access != AiAccess::Taste` → `Invalid("TALDRO_AI_ACCESS", "a demo instance needs taste, or no AI at all".into())`
- any other value of `TALDRO_DEMO` → `Invalid("TALDRO_DEMO", format!("expected on or off, got {other}"))`.

When on, `free_items = demo::DEMO_ITEMS`. `.env.example` documents the four variables, commented out.

### 2. The migration (exact)
File `api/migrations/NNNN_demo.sql`, NNNN the next free number when T's PR opens (0023 if nothing landed):

```sql
-- Demo instance (docs/superpowers/specs/2026-10-13-demo-instance-design.md, *Data*). Additive: four
-- new tables, written only with TALDRO_DEMO=on, and the one row of demo_state.
create table demo_templates (
  lang         text primary key check (lang in ('en', 'de')),
  inventory_id uuid not null unique references inventories (id) on delete cascade,
  checksum     text not null,
  item_count   integer not null,
  built_at     timestamptz not null default now()
);

create table demo_guests (
  user_id    uuid primary key references users (id) on delete cascade,
  lang       text not null check (lang in ('en', 'de')),
  created_at timestamptz not null default now(),
  expires_at timestamptz not null
);
create index demo_guests_expires_idx on demo_guests (expires_at);

-- One row per demo that was started. `network` is the SHA-256 of ClientIp::network_key(), never
-- the address. Deleted after two days by the nightly reset.
create table demo_starts (
  id         uuid primary key,
  network    bytea not null,
  created_at timestamptz not null default now()
);
create index demo_starts_network_idx on demo_starts (network, created_at);
create index demo_starts_created_idx on demo_starts (created_at);

create table demo_state (
  id            smallint primary key check (id = 1),
  last_reset_on date
);
insert into demo_state (id, last_reset_on) values (1, null);
```

### 3. The contract (exact)
In `api/src/demo/mod.rs`, route `POST /demo/session`, tag `demo`, no security:

```rust
#[derive(Debug, Clone, Copy, Deserialize, Serialize, PartialEq, Eq, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum DemoLang { En, De }

impl DemoLang {
    pub fn as_str(self) -> &'static str { match self { DemoLang::En => "en", DemoLang::De => "de" } }
}

#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct DemoSessionRequest {
    /// Which template: `en` ("Home") or `de` ("Zuhause"). The web UI itself stays English.
    pub lang: DemoLang,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct DemoSessionResponse {
    /// The session. The UI proxy lifts it out and seals it into its cookie, as on login.
    pub token: String,
    pub user: UserDto,
    pub inventory: InventorySummary,
    /// When the guest, its inventory and this session are deleted.
    #[serde(with = "time::serde::rfc3339")]
    pub expires_at: OffsetDateTime,
}

/// `GET /server`'s `demo`: null off demo.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct DemoInfo {
    pub guest_minutes: u32,      // GUEST_MINUTES
    pub ai_actions: u32,         // ai.taste_actions, 0 without AI
}
```

Responses documented: `201 DemoSessionResponse`; `400 bad_request`; `404 not_found` ("not a demo server"); `413 payload_too_large`; (as built: no 422 — an unknown `lang` is the 400); `429 rate_limited` with `Retry-After` ("too many demos from this network"); `503 unavailable` with `details.reason` `demo_full` (the day's starts are used; `Retry-After` until the next Europe/Berlin midnight) or `demo_busy` (`Retry-After: 60`) or none (database at capacity).
`ServerInfo.demo: Option<DemoInfo>` with `#[schema(required = false)]`, always sent. `UserDto.demo_expires_at: Option<OffsetDateTime>` (`rfc3339::option`, `#[schema(required = false)]`, always sent). `AppError` gains `DemoDisabled` (403, code `forbidden`, details `{"reason":"demo_disabled"}`), `DemoFull { retry_after_seconds: u64 }` (503, `unavailable`, `{"reason":"demo_full","retry_after_seconds":…}` + `Retry-After`), `DemoBusy` (503, `unavailable`, `{"reason":"demo_busy"}` + `Retry-After: 60`), each in the existing exhaustive tables and the reasons test of `error.rs`.

### 4. The copy (exact SQL)
`template::copy_into(tx, template: Uuid, owner: Uuid) -> AppResult<Uuid>` reads the template's `name, numbering, next_number, reuse_numbers`, calls `inventories::model::create_owned(tx, owner, &name, numbering, next_number, reuse_numbers)` for the new id, then runs ONE statement (`sqlx::query_scalar!`, checked offline). Data-modifying CTEs see one snapshot, and the foreign keys are checked at the end of the statement, which is why parents, children, their tags and images can go in together; `map` is referenced more than once and calls a volatile function, so Postgres materialises it once:

```sql
-- $1 template inventory, $2 new inventory
with map as (
  select id as old_id, uuidv7() as new_id
    from items where inventory_id = $1 and deleted_at is null
),
items_in as (
  insert into items (id, inventory_id, parent_id, name, description, quantity, properties)
  select m.new_id, $2, p.new_id, i.name, i.description, i.quantity, i.properties
    from items i join map m on m.old_id = i.id
    left join map p on p.old_id = i.parent_id
  returning id
),
tags as (
  insert into item_tags (inventory_id, tag, item_id, kind)
  select $2, t.tag, m.new_id, t.kind
    from item_tags t join map m on m.old_id = t.item_id
   where t.inventory_id = $1
),
images as (
  insert into item_images (item_id, mime, bytes, thumb, size, width, height)
  select m.new_id, g.mime, g.bytes, g.thumb, g.size, g.width, g.height
    from item_images g join map m on m.old_id = g.item_id
)
select count(*) as "n!" from items_in
```

If `item_images` or `items` has gained a NOT NULL column without a default since `0001_init.sql`, the builder adds it to the column lists (read the migrations; the test catches a miss). `item_embeddings` is not copied: the demo runs with embeddings off (spec D14).

### 5. Starting a session (order is the rule)
`session::start_session(State, ClientIp, AppJson<DemoSessionRequest>) -> AppResult<(StatusCode, Json<DemoSessionResponse>)>`:
1. `state.config.demo` is `None` → `AppError::NotFound("route")` (identical to the fallback's answer).
2. `begin`; `pg_advisory_xact_lock(DEMO_LOCK_CLASS, 1)`.
3. `network = sha256(ip.network_key())`. `count(*) from demo_starts where network = $1 and created_at > now() - interval '1 hour'` ≥ `starts_per_hour` → `RateLimited { retry_after_seconds }`, seconds until `min(created_at) + 1 hour` of that window, at least 1.
4. starts since `date_trunc('day', now() at time zone 'Europe/Berlin') at time zone 'Europe/Berlin'` ≥ `starts_per_day` → `DemoFull { retry_after_seconds }` with
   `extract(epoch from ((date_trunc('day', now() at time zone 'Europe/Berlin') + interval '1 day') at time zone 'Europe/Berlin') - now())::bigint`.
5. `count(*) from demo_guests where expires_at > now()` ≥ `live_guests` → `DemoBusy`.
6. template row for `lang` missing → `AppError::Unavailable` (boot builds it; this is a broken boot).
7. insert `demo_starts (uuidv7, network)`; insert `users (id, email, password_hash, display_name, email_verified_at)` = `(now_v7, format!("guest-{id}@demo.invalid"), GUEST_PASSWORD_HASH, GUEST_DISPLAY_NAME, now())`; insert `demo_guests (user_id, lang, expires_at = now() + make_interval(mins => GUEST_MINUTES)) returning expires_at`.
8. `copy_into`; `issue_token_until(tx, user_id, "demo", expires_at)` (new, `auth/handlers.rs`, `pub(crate)`, same insert as `issue_token` with `expires_at = $5`).
9. `summary`, `fetch_user`, commit, `201`. Metric `taldro_demo_starts_total{outcome}` with `ok | rate_limited | full | busy`.

### 6. Deleting a guest and the nightly reset (exact SQL)
`sweep::delete_guest(pool, user_id) -> AppResult<bool>`, one transaction:

```sql
select user_id from demo_guests where user_id = $1 for update;          -- none: Ok(false)
delete from inventories i
 where i.id in (select inventory_id from memberships where user_id = $1)
   and not exists (select 1 from memberships o where o.inventory_id = i.id and o.user_id <> $1)
   and not exists (select 1 from demo_templates t where t.inventory_id = i.id);
delete from users where id = $1;
```

`sweep::delete_expired(pool) -> AppResult<u64>`: `select user_id from demo_guests where expires_at <= now() order by expires_at limit 200`, then `delete_guest` each (one failing is logged and the rest go on).

`sweep::reset_if_due(state, now: OffsetDateTime) -> AppResult<bool>` claims the day with

```sql
update demo_state
   set last_reset_on = ($1::timestamptz at time zone 'Europe/Berlin')::date
 where id = 1
   and (last_reset_on is null or last_reset_on < ($1::timestamptz at time zone 'Europe/Berlin')::date)
   and extract(hour from $1::timestamptz at time zone 'Europe/Berlin') >= 3
returning last_reset_on
```

(`CLAIM_SQL`), and when it claimed: `delete_guest` for every `demo_guests` row; `delete from inventories i where not exists (select 1 from memberships m where m.inventory_id = i.id) and not exists (select 1 from demo_templates t where t.inventory_id = i.id)`; `delete from demo_starts where created_at < now() - make_interval(days => START_RETENTION_DAYS)`; `template::ensure` for both languages. `ai_usage` is not touched.

### 7. The blocked table (exact)
`api/src/demo/block.rs`:

```rust
/// Every operation a demo refuses (spec D7), as the router names it. Kept equal to real routes by
/// `every_blocked_operation_is_in_the_document`.
pub const BLOCKED: &[(&str, &str)] = &[
    ("POST", "/api/v1/auth/register"), ("POST", "/api/v1/auth/login"),
    ("POST", "/api/v1/auth/forgot"), ("POST", "/api/v1/auth/reset"), ("POST", "/api/v1/auth/verify"),
    ("POST", "/api/v1/me/verification/resend"), ("POST", "/api/v1/me/password"),
    ("POST", "/api/v1/me/email"), ("DELETE", "/api/v1/me"),
    ("GET", "/api/v1/me/tokens"), ("POST", "/api/v1/me/tokens"), ("DELETE", "/api/v1/me/tokens/{id}"),
    ("POST", "/api/v1/me/plan/redeem"), ("DELETE", "/api/v1/me/plan"),
    ("POST", "/api/v1/inventories"), ("POST", "/api/v1/inventories/import"),
    ("DELETE", "/api/v1/inventories/{inv}"), ("GET", "/api/v1/inventories/{inv}/export"),
    ("GET", "/api/v1/inventories/{inv}/invites"), ("POST", "/api/v1/inventories/{inv}/invites"),
    ("DELETE", "/api/v1/inventories/{inv}/invites/{id}"),
    ("GET", "/api/v1/invites/{code}"), ("POST", "/api/v1/invites/{code}/accept"),
    ("PATCH", "/api/v1/inventories/{inv}/members/{user}"),
    ("DELETE", "/api/v1/inventories/{inv}/members/{user}"),
    ("POST", "/api/v1/inventories/{inv}/items/{id}/print"),
    ("GET", "/api/v1/inventories/{inv}/print-jobs/{job}"),
    ("DELETE", "/api/v1/inventories/{inv}/print-jobs/{job}"),
    ("DELETE", "/api/v1/inventories/{inv}/printer-agents/{id}"),
    ("GET", "/api/v1/inventories/{inv}/printers"), ("POST", "/api/v1/inventories/{inv}/printers"),
    ("POST", "/api/v1/inventories/{inv}/printers/pairings"),
    ("PATCH", "/api/v1/inventories/{inv}/printers/{id}"),
    ("DELETE", "/api/v1/inventories/{inv}/printers/{id}"),
    ("GET", "/api/v1/inventories/{inv}/printers/{id}/jobs"),
    ("DELETE", "/api/v1/inventories/{inv}/printers/{id}/jobs"),
    ("POST", "/api/v1/inventories/{inv}/printers/{id}/test"),
    ("GET", "/api/v1/agent/jobs/next"), ("POST", "/api/v1/agent/jobs/{id}/result"),
    ("POST", "/api/v1/agent/pair"), ("PUT", "/api/v1/agent/printers"),
    ("POST", "/api/v1/inventories/{inv}/ai/receipt"), ("POST", "/api/v1/inventories/{inv}/receipts"),
    ("GET", "/api/v1/inventories/{inv}/receipts/{id}"),
    ("DELETE", "/api/v1/inventories/{inv}/receipts/{id}"),
    ("GET", "/api/v1/inventories/{inv}/receipts/{id}/document"),
];
```

`pub async fn refuse_blocked(State(state): State<AppState>, req: Request, next: Next) -> Response`: when `state.config.demo.is_some()` and `(req.method().as_str(), MatchedPath)` is in `BLOCKED` (HEAD matches GET), answer `AppError::DemoDisabled.into_response()`; otherwise `next.run(req)`. Wired in `lib::build` as a `route_layer` on the nested API router, so `MatchedPath` is set, it runs before every extractor (an anonymous blocked call is `403`, not `401`) and unmatched paths keep their `404`. If a route added later is a demo risk, it goes into this table; the openapi test only proves the entries are real.

### 8. The web wording table (exact)
`ui/web/src/demo/demoCopy.ts`:

```ts
export const LANDING_TITLE = 'Try taldro'
export const LANDING_BODY =
  'A furnished home inventory with 38 things in it, yours for 30 minutes. Look around, move things, add your own, and try the AI.'
export const LANDING_NOTE =
  'Everything you do here is deleted after 30 minutes. Please do not enter personal data.'
export const LANDING_AI_NOTE =
  'The AI features send your photo or question to Anthropic. A demo has 3 AI actions.'
export const LANGUAGE_LABEL = 'Language of the inventory'
export const LANG_EN = 'English'
export const LANG_DE = 'Deutsch'
export const START = 'Start demo'
export const START_BUSY = 'Starting…'
export const FULL_TODAY = 'All demo slots are taken for today. Please come back tomorrow.'
export const BUSY_NOW = 'The demo is busy right now. Please try again in a few minutes.'
export const TOO_MANY = 'You have started several demos in a short time. Please try again later.'
export const REQUEST_INVITE = 'Request an invite'
export const REQUEST_INVITE_URL = 'mailto:taldro@schauer.to?subject=taldro%20invite'
export const NOT_IN_DEMO = 'Not available in the demo'
export const ENDED_TITLE = 'Your demo has ended'
export const ENDED_BODY =
  'After 30 minutes the demo and everything in it are deleted. You can start a fresh one.'
export const RESTART = 'Start a new demo'
/** `Demo · 27 min left · AI: 2 of 3 left`; the AI part is left out when `ai` is null. */
export function banner(minutes: number, ai: { left: number; total: number } | null): string {
  const time = minutes <= 1 ? 'less than a minute left' : `${minutes} min left`
  return ai === null ? `Demo · ${time}` : `Demo · ${time} · AI: ${ai.left} of ${ai.total} left`
}
```

`minutes` is `Math.ceil((expiresAt - now) / 60000)`; at `≤ 0` the banner ends the demo (Task 12).

### 9. The k8s repos
Both repos' `CLAUDE.md` say never commit or push without the owner's confirmation. The lanes of D and M prepare the change in a worktree, run the checks that need no push (`kustomize build`, `sops -d` round trip, `helm template` of the values against the published chart), and report; they commit, push and open the GitLab merge request (`glab mr create`) only after the coordinator relays the owner's go. ArgoCD changes go through Git only, never kubectl.

### 10. What the demo does not change
No change under `app/` besides C's regenerated client; no change to `ai/ledger.rs` (the taste already does per-account and per-day counting, and `user_id … on delete set null` keeps a deleted guest's actions in the day's count); no change to `plan/` (the item limit is `free_items`); no CronJob.

---

## Task 1: C — `TALDRO_DEMO`, the DTOs, the route, the reasons

**Files:** create `api/src/demo/mod.rs` (DTOs, constants, `routes()`, the 501 handler), `api/tests/demo_contract.rs`, `api/tests/common/demo.rs`; modify `api/src/config.rs`, `api/src/error.rs`, `api/src/lib.rs` (`pub mod demo;`, `.merge(demo::routes())`), `api/src/auth/{dto.rs,handlers.rs,server_info.rs}`, `api/src/openapi.rs` (tag `demo`), `api/tests/common/mod.rs` (`pub mod demo;`), `.env.example`.

**Interfaces:** Decided questions 1 and 3 verbatim. `pub fn routes() -> OpenApiRouter<AppState>`; `pub async fn start_session(State(state): State<AppState>, ip: ClientIp, AppJson(req): AppJson<DemoSessionRequest>) -> AppResult<(StatusCode, Json<DemoSessionResponse>)>` — C body: `if state.config.demo.is_none() { return Err(AppError::NotFound("route")) }` then `Err(AppError::NotImplemented)`. `fetch_user` fills `demo_expires_at` by `left join demo_guests` only once the table exists (S); in C it is the literal `None`.

**Tests:** config unit tests in `config.rs`: `demo_is_off_by_default` (`demo == None`, `free_items == FREE_ITEMS`); `demo_on_reads_the_three_numbers` (`TALDRO_DEMO=on`, `…_STARTS_PER_HOUR=7` → 7, others default); `demo_refuses_smtp` (MC3: with `TALDRO_SMTP_HOST` → `Invalid("TALDRO_DEMO", _)`); `demo_refuses_a_plan_key`; `demo_refuses_ai_access_all` (MC1: provider `anthropic`, key set, `TALDRO_AI_ACCESS` unset (= `all`) → `Invalid("TALDRO_AI_ACCESS", _)`; decisive: without the refusal the config parses and the `Err` match fails); `demo_allows_taste` (`access=taste` → `Ok`); `demo_allows_no_ai`; `demo_rejects_yes` (`TALDRO_DEMO=yes` → `Invalid`); `demo_sets_the_item_limit` (MC4: `free_items == 60`). `demo_contract`: `the_route_is_404_off_demo` (MC2: `Config::for_tests()`, POST `{lang:"en"}` → 404, `error == "not_found"`; decisive: without the guard the handler answers 501); `the_route_is_501_on_demo` (`demo_config()` → 501); `server_says_demo` (on: `demo == {guest_minutes: 30, ai_actions: 0}`; off: `demo == null`); `me_carries_demo_expires_at_null` (a registered user's `/me` has the key, value null); `a_bad_lang_is_400` (as built: a `lang` serde cannot read is `400 bad_request`, `AppJson`'s rule for every body; the 404 off demo comes before the body is read); the document names `DemoSessionResponse`, `DemoInfo`, `UserDto.demo_expires_at`, the path `/api/v1/demo/session` and the reasons `demo_full`, `demo_busy`; `error.rs`'s reasons test covers `demo_disabled`, `demo_full`, `demo_busy`.

**Commit:** `feat(api): demo mode contract` — the paths above.

---

## Task 2: C — publish the contract; gate; merge

**Files:** `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**`, `scripts/mut-demo-contract.sh`.

**Steps:** `mise run api:openapi`, `mise run ui:client`, `mise run app:client` on w0, brought back as diffs. Check by reading: `ServerInfo.demo` and `UserDto.demo_expires_at` are optional-nullable in both clients (the app's fixtures compile unchanged). MC1, MC2 in one call (both red), then API, web and Android gates. `gh pr diff --name-only` = Tasks 1–2's paths. Merge.

**Commit:** `feat(api): publish the demo contract` — those paths.

---

## Task 3: T — the template assets, baked in

**Files:** create `scripts/demo-photos.sh`, `api/assets/demo/photos/<key>.jpg` (19), `api/assets/demo/photos.tsv`; move (`git mv`) `docs/store/demo/inventory.{en,de}.json` → `api/assets/demo/`, `docs/store/demo/photos.tsv` → `api/assets/demo/photos.tsv`; modify `docs/store/demo/seed-demo.sh`.

**Behaviour:** `scripts/demo-photos.sh` (run once on w0, output committed): for each key of `photos.tsv`, the same Wikimedia `imageinfo` query `seed-demo.sh` uses (its User-Agent), width 1024, then `convert -auto-orient -strip -resize '1024x1024>' -quality 82` into `api/assets/demo/photos/<key>.jpg`; it fails if any key has no file or any file is over 300 KB. The licence column stays in `photos.tsv` (all CC0 / public domain; no attribution needed, the file records the source). `seed-demo.sh` reads the tree from `api/assets/demo/inventory.<lang>.json` and the photo from `api/assets/demo/photos/<key>.jpg`, and loses its download function and the `TALDRO_DEMO_PHOTOS` cache (its header comment says so).

**Tests:** the script's own checks; `du -sh api/assets/demo/photos` in the PR body (expected 1.5–3 MB). Task 4's tests read every key.

**Mutation:** none (assets).

**Commit:** `chore(api): bake the demo inventory and its photos into the API` — the paths above.

---

## Task 4: T — the migration, the template, the copy; gate; merge

**Files:** create `api/migrations/NNNN_demo.sql` (Decided question 2), `api/src/demo/template.rs`, `api/tests/demo_template.rs`, `scripts/mut-demo-template.sh`; modify `api/src/demo/mod.rs` (`pub mod template;`), `api/.sqlx/`.

**Interfaces:**

```rust
pub enum Ensured { Unchanged, Rebuilt }
/// The tree and photos compiled in: include_str!/include_bytes! of api/assets/demo/*.
pub fn source(lang: DemoLang) -> TemplateSource;          // { name, items: Vec<Node> }, parsed once
pub fn checksum(lang: DemoLang) -> String;                // hex SHA-256 over the JSON bytes, then each photo's bytes in key order
pub async fn ensure(state: &AppState, lang: DemoLang) -> AppResult<Ensured>;
pub async fn ensure_all(state: &AppState) -> AppResult<()>;   // both languages; logs the outcome
pub async fn copy_into(tx: &mut PgTransaction<'_>, template: Uuid, owner: Uuid) -> AppResult<Uuid>;
```

**Behaviour:** `ensure`: decode the photos first, outside any transaction (`images::process` in `spawn_blocking`, through `state.budget`); then one transaction with `pg_advisory_xact_lock(DEMO_LOCK_CLASS, 2)`: read `demo_templates` for `lang`; if the checksum matches AND `item_count` equals the live item count of its inventory → `Unchanged`. Otherwise delete the old inventory (cascade), insert a new `inventories` row with numbering auto and NO membership, walk the tree depth first (insert item; its tags with `kind = 'tag'`; `numbers::assign_next`; `images::store` for a photo), upsert `demo_templates (lang, inventory_id, checksum, item_count)` → `Rebuilt`. `copy_into`: Decided question 4.

**Tests (`demo_template`, `#[sqlx::test]`, `App::with_config(pool, demo_config())`):** `ensure_builds_both` (EN: name "Home", 38 items, 19 `item_images`, tags `tt-xmasdecorations2`, `tt-campinggearbox22`, `tt-cablesandcharger`, 38 numbers, no `memberships` row; DE: "Zuhause", 38/19, `tt-weihnachtsdeko22` …); `a_second_ensure_changes_nothing` (`Unchanged`, same `inventory_id`); `a_changed_checksum_rebuilds` (MT2: set `checksum = 'x'` → `Rebuilt`, new id, old inventory gone; decisive: comparing only the count returns `Unchanged`); `a_missing_item_rebuilds` (delete one template item → `Rebuilt`); `a_copy_equals_the_template` (MT1: register a user, `copy_into` in a transaction, commit; the copy's (name, description, quantity, properties, parent's name, sorted tags, number) multiset equals the template's, 19 images with byte-equal `bytes` and `thumb`, and every copied id differs from every template id; decisive: without the `tags` CTE the copy has no tags or numbers and the multiset differs — nothing else writes `item_tags` in this test); `editing_a_copy_leaves_the_template_alone` (MT3: rename and trash an item of the returned inventory, delete one of its images → the template's rows are unchanged; decisive: returning the template's id makes those edits land on the template); `the_copy_is_fast` (`copy_into` of 38 items under 3 s in the debug test build, the assertion message naming the spec's < 1 s for release, which Task 14's smoke observes).

**Steps:** `cargo sqlx prepare` on w0; MT1 (red) in one call; API gate; `gh pr diff --name-only` = Tasks 3–4's paths. Merge.

**Commit:** `feat(api): demo template inventories and their copy` — the paths above.

---

## Task 5: B — the blocked operations

**Files:** create `api/src/demo/block.rs`, `api/tests/demo_block.rs`; modify `api/src/demo/mod.rs` (`pub mod block;`), `api/src/lib.rs` (the `route_layer` in `build`).

**Interfaces:** Decided question 7 verbatim.

**Tests (`demo_block`):** a demo user for these tests is made WITHOUT the session route (S is not merged): `App::with_config(pool, demo_config())`, a user inserted by SQL with a session token through the test helpers' existing token minting, and an inventory via `create_owned`. Then: `a_guest_cannot_mint_a_token` (MB1: `POST /me/tokens` → 403, `details.reason == "demo_disabled"`; decisive: without the row the handler answers 201 — the token is a session, not read-only); `a_guest_cannot_invite` (MB2: `POST …/invites {role:"editor"}` → 403 `demo_disabled`; decisive: without the row an owner gets 201); `login_and_register_are_closed` (anonymous → 403 `demo_disabled`, not 401/422); `printing_and_receipts_are_closed` (`GET …/printers`, `POST …/receipts` → 403); `items_stay_open` (`POST …/items`, `PATCH`, `GET …/search`, `GET /me`, `PATCH /me` → their normal 2xx); `an_unknown_path_is_still_404`; `off_demo_tokens_still_work` (MB3: `Config::for_tests()`, `POST /me/tokens` → 201); `every_blocked_operation_is_in_the_document` (each `BLOCKED` pair is a method of that path in the generated OpenAPI document, the way `plan::guard`'s table test reads it).

**Commit:** `feat(api): the demo refuses accounts, tokens, sharing, printing, import, export and receipts` — the paths above.

---

## Task 6: B — the chart switch; gate; merge

**Files:** modify `deploy/helm/taldro/values.yaml` (`config.demo: false` with a comment naming spec D2 and saying the other three `TALDRO_DEMO_*` values keep the binary's defaults unless set through `config.demoLimits`), `deploy/helm/taldro/templates/configmap.yaml`; create `scripts/mut-demo-block.sh`.

**Behaviour:** `{{- if .Values.config.demo }} TALDRO_DEMO: "on"{{- end }}` and, inside the same `if`, `TALDRO_DEMO_STARTS_PER_HOUR` / `_PER_DAY` / `_LIVE_GUESTS` from `config.demoLimits.{startsPerHour,startsPerDay,liveGuests}` each rendered only when set. Off renders nothing, so the committed goldens stay byte-identical.

**Tests:** `scripts/chart-lint.sh` green with no golden change (MB4: rendering the line unconditionally changes the golden render); `helm template` with `config.demo=true` shows `TALDRO_DEMO: "on"` (pasted in the PR body).

**Steps:** MB1, MB2 in one call (red); API gate; chart lint; `gh pr diff --name-only` = Tasks 5–6's paths. Merge.

**Commit:** `feat(chart): config.demo renders TALDRO_DEMO` — the paths above.

---

## Task 7: S — `POST /demo/session` for real

**Files:** create `api/src/demo/session.rs`, `api/tests/demo_session.rs`; modify `api/src/demo/mod.rs` (route points at `session::start_session`; the C stub goes), `api/src/auth/handlers.rs` (`issue_token_until`; `fetch_user` left-joins `demo_guests` for `demo_expires_at`), `api/src/lib.rs` only if a use line moves, `api/.sqlx/`.

**Interfaces:** Decided question 5. `pub(crate) async fn issue_token_until(tx: &mut PgTransaction<'_>, user_id: Uuid, name: &str, expires_at: OffsetDateTime) -> AppResult<String>`.

**Tests (`demo_session`, every test builds both templates with `template::ensure_all` first):**
- `a_demo_starts` — `start(app, "203.0.113.5", "de")` → 201; `inventory.name == "Zuhause"`; `GET /inventories` with the token lists exactly that one; its items count 38; `user.email` ends `@demo.invalid`; `user.demo_expires_at == expires_at`; `expires_at` within 5 s of now + 30 min.
- `the_token_dies_with_the_guest` (MS3) — the issued session's `api_tokens.expires_at` equals its guest's `demo_guests.expires_at` (read back by SQL). Decisive: with `issue_token` the token's expiry is now + 30 days and the equality breaks; nothing else writes that column.
- `the_sixth_start_from_one_64_is_refused` (MS1) — five starts from `2001:db8:1:2::1` … `::5`, the sixth from `2001:db8:1:2::ffff` → 429 `rate_limited` with `retry_after_seconds` in 1..=3600; a start from `2001:db8:1:3::1` → 201. Decisive: keyed on the full address, the sixth is a new key and gets 201.
- `the_day_cap_says_demo_full` (MS2) — `starts_per_day: 2`; two starts from two networks → 201; the third from a third network → 503, `details.reason == "demo_full"`, `Retry-After` present and ≤ 86 400 + 3 600. Decisive: without the check the third is 201 (per-network and live caps are not reached).
- `the_live_cap_says_demo_busy` (MS6) — `live_guests: 1`; second start from another network → 503 `demo_busy`, `Retry-After: 60`; after `delete_guest` of the first, a start → 201.
- `a_refused_start_writes_nothing` — after a 429, `users`, `demo_guests`, `demo_starts` counts unchanged.
- `the_address_is_not_stored` — `demo_starts.network` is 32 bytes and equals `sha256("203.0.113.5")`; no column holds the text.
- `a_guest_has_three_ai_actions` — `App::with_ai_config` with demo on and `access: Taste, taste_actions: 3, taste_daily_cap: 50`; three drafts on the guest's inventory → 200; the fourth → 403 `ai_allowance_used`; `GET /me/ai` says `taste_remaining: 0`. (Guards that the guest is verified: with `email_verified_at` null the first is 403 `email_unverified`.)
- `the_item_limit_is_sixty` — 22 creates succeed, the 23rd is refused with the plan guard's existing item-limit error.
- `two_guests_do_not_see_each_other` — guest B's token on guest A's inventory → 404.
- `a_start_is_fast` — the 201 arrives in under 3 s in the debug test build (the same rule as Task 4).

**Commit:** `feat(api): start a demo session` — the paths above.

---

## Task 8: S — expiry, the nightly reset, the loop, the boot

**Files:** create `api/src/demo/sweep.rs`, `api/tests/demo_sweep.rs`; modify `api/src/tasks.rs` (`spawn_demo`), `api/src/main.rs` (in demo mode: `template::ensure_all(&state).await?` after migrations and before listening — a failure exits non-zero; then `spawn_demo` beside `spawn_hourly`, joined into the same shutdown), `api/.sqlx/`.

**Interfaces:** Decided question 6; `pub fn spawn_demo(state: AppState) -> JoinHandle<()>` — `tokio::time::interval(Duration::from_secs(60))`; each tick `sweep::delete_expired` then `sweep::reset_if_due(&state, OffsetDateTime::now_utc())`; metrics `taldro_demo_guests_deleted_total`, `taldro_demo_sweep_failures_total`, `taldro_demo_resets_total`, `taldro_demo_reset_failures_total`; errors logged at `error`, the loop never ends on one.

**Tests (`demo_sweep`):**
- `expiry_deletes_every_row_the_guest_owned` (MS4) — start a guest, give one item a new photo, an Ask thread (fake AI), a trashed item; set its `demo_guests.expires_at` to the past; `delete_expired` → 1; then zero rows in `users`, `api_tokens`, `memberships`, `demo_guests` for it, zero `inventories`, `items`, `item_images`, `item_tags`, `ai_threads` for its inventory id. Decisive: without the inventory delete the user goes but its inventory, items and images stay (inventories have no foreign key to users).
- `expiry_leaves_others_alone` — a second, live guest and both templates keep every row.
- `a_live_guest_is_not_swept`.
- `a_deleted_guest_still_counts_toward_the_ai_day` (MS5) — `taste_daily_cap: 2`; guest A spends 2 drafts; `delete_guest(A)`; guest B's first draft → 503 `ai_busy`. Decisive: deleting A's `ai_usage` rows empties the day's count and B gets 200.
- `no_reset_before_three` (MS7) — `reset_if_due` at `2026-10-14T00:30:00Z` (02:30 Berlin, CEST) → `false`, guests intact; at `01:05Z` (03:05 Berlin) → `true`, guests gone; again at `05:00Z` → `false`.
- `the_reset_runs_once_per_berlin_day` — after a run at `2026-10-14T01:05Z`, `2026-10-14T21:59Z` (23:59 Berlin) → `false`; `2026-10-15T01:00Z` → `true`. Also across the DST change: `2026-10-25T02:30Z` (03:30 CET) → `true` once.
- `the_reset_keeps_the_templates` (MS8) — after a reset both `demo_templates` rows and their 38 items exist; an orphan inventory (no members) inserted before is gone.
- `the_reset_drops_old_starts` — a `demo_starts` row from three days ago goes, one from an hour ago stays.
- `the_reset_rebuilds_a_damaged_template` — delete a template item, reset → `item_count` 38 again.

**Commit:** `feat(api): delete demo guests at 30 minutes and reset the demo nightly` — the paths above.

---

## Task 9: S — the smoke script; must-run batch; gate; merge

**Files:** create `scripts/demo-smoke.sh`, `scripts/mut-demo-sessions.sh`.

**`scripts/demo-smoke.sh <base-url>`** (bash, `set -euo pipefail`, curl + jq, a temp cookie jar, every request with `Origin: <base-url>`): (1) `GET /api/v1/server` → `.demo.guest_minutes == 30`; (2) `POST /api/v1/demo/session?remember=0` `{"lang":"de"}` → 201, the body has no `token` key, a `Set-Cookie` arrived, `.inventory.name == "Zuhause"`; (3) `GET /api/v1/me` with the cookie → `.demo_expires_at` non-null; (4) the inventory's items list, counted the way the web's list does, → 38; (5) `POST /api/v1/me/tokens` → 403 `.details.reason == "demo_disabled"`; (6) `POST /api/v1/auth/logout` → 204. Prints `SMOKE OK` last, exits non-zero with the failing step otherwise. It spends one of the day's starts.

**Steps:** MS1–MS5 in one call (all red); API gate; `shellcheck scripts/demo-smoke.sh` on w0 (its first real run is Task 14: no demo deployment exists before). `gh pr diff --name-only` = Tasks 7–9's paths. Merge.

**Commit:** `test(api): demo smoke script and mutation batch` — the paths above.

---

## Task 10: W — the wording table, `useDemo`, errors, the proxy route

**Files:** create `ui/web/src/demo/{demoCopy.ts,useDemo.ts}` + `demoCopy.test.ts`; modify `ui/web/src/api/errors.ts` (+ test), `ui/web/src/test/{handlers.ts,fixtures.ts}`, `ui/server/src/lib.rs`, `ui/server/tests/auth.rs`.

**Interfaces:** Decided question 8 verbatim. `export function useDemo(): DemoInfo | null` (`useServerInfo().data?.demo ?? null` — loading and error read as not-demo, the `useMail` rule). `errors.ts`: reason `demo_disabled` → `NOT_IN_DEMO`, `demo_full` → `FULL_TODAY`, `demo_busy` → `BUSY_NOW`, a `rate_limited` from the demo route → `TOO_MANY` (the landing passes the context). UI proxy: `.route("/api/v1/demo/session", post(auth::auth_exchange))` beside login and register, inside the same `route_layer` (the Origin check applies).

**Tests:** `demoCopy.test.ts`: `banner(27, {left: 2, total: 3}) === 'Demo · 27 min left · AI: 2 of 3 left'`, `banner(1, null) === 'Demo · less than a minute left'`. `errors.test.ts`: the three reasons map. `ui/server/tests/auth.rs`: `demo_session_is_sealed_into_the_cookie` (MW1: an upstream stub answering 201 `{token:"tld_x", user:{…}, inventory:{…}, expires_at:"…"}`; the proxy's response has no `token` key and sets the session cookie; with `?remember=0` the cookie has no Max-Age. Decisive: without the route the wildcard proxy forwards blind and the body carries `token`); `demo_session_needs_the_origin` (no Origin → the CSRF refusal).

**Commit:** `feat(ui): demo wording, server flag and the sealed demo session` — the paths above.

---

## Task 11: W — the landing and the ended screen

**Files:** create `ui/web/src/demo/{DemoLanding.tsx,DemoEnded.tsx}` + tests; modify `ui/web/src/routes/auth/routes.tsx` (+ its test).

**Behaviour:** In demo mode (`useDemo() !== null`) `/signin` renders `DemoEnded` when its search has `ended=1` (add `ended` to the sign-in route's search validation, `'1'` or absent) and `DemoLanding` otherwise; `/register` and `/invite` render `DemoLanding`. The landing: the brand, `LANDING_TITLE`, `LANDING_BODY`, a two-option `SegmentedControl` labelled `LANGUAGE_LABEL` (`LANG_EN`/`LANG_DE`, default from `navigator.language` starting with `de`), `LANDING_NOTE` and `LANDING_AI_NOTE` (the AI note only when `demo.ai_actions > 0`) above the `START` button, then a quiet `REQUEST_INVITE` link. **Start** posts `/api/v1/demo/session?remember=0` `{lang}` the way `SignInPage` posts login (the same client call and error handling), shows `START_BUSY` while pending, on 201 writes the returned user into `qk.me()` and navigates to `/inv/$inv` of the returned inventory; on 503 `demo_full` / `demo_busy` / 429 shows the mapped sentence in an `ErrorBanner` and keeps the button. `DemoEnded`: `ENDED_TITLE`, `ENDED_BODY`, a `RESTART` button that navigates to `/signin` (the landing), and `REQUEST_INVITE`.

**Tests:** `DemoLanding.test.tsx`: `says it is deleted and asks for no personal data` (MW2: `LANDING_NOTE` is in the document before any click, and no request has been made; decisive: removing the element leaves nothing else rendering that sentence); `starts in German` (choose Deutsch, Start → MSW sees `{lang:"de"}` and `remember=0`, navigation to the returned inventory); `a full day says so` (503 `demo_full` → `FULL_TODAY`); `a busy demo says so`; `too many says so` (429); `no AI note without AI`. `DemoEnded.test.tsx`: restart goes to the landing. `routes` test: off demo `/signin` still renders the sign-in form (the existing tests stay green).

**Commit:** `feat(ui): the demo landing and the ended screen` — the paths above.

---

## Task 12: W — the banner and the end of a demo

**Files:** create `ui/web/src/demo/{DemoBanner.tsx,banner.ts}` + tests; modify `ui/web/src/components/AppShell.tsx` (+ test), `ui/web/src/api/client.ts` (+ test).

**Behaviour:** `banner.ts`: `minutesLeft(expiresAt: string, now: number): number` (Decided question 8's formula). `DemoBanner` renders only when `useDemo()` and `me.demo_expires_at` are both set: a full-width strip at the top of `AppShell` (above the existing `VerifyBanner` slot), `banner(minutes, ai)` with `ai` from `GET /me/ai` (`taste_remaining` and `demo.ai_actions`; null when `ai_actions` is 0), and the `REQUEST_INVITE` link (new tab, `rel="noopener"`). It re-renders every 15 s (one `setInterval`, cleared on unmount). At `minutes ≤ 0` it calls the existing logout (POST `/api/v1/auth/logout`, ignoring its answer), clears the query cache's `me`, and navigates to `/signin?ended=1`. `client.ts`: `goToSignIn` becomes demo-aware — when the cached `qk.server()` data has a non-null `demo`, a lost session goes to `/signin?ended=1` instead of `/signin?next=…`.

**Tests:** `DemoBanner.test.tsx` (fake timers): `shows minutes and AI` (expires in 27 min, taste 2, actions 3 → the exact banner string); `counts down` (advance 15 min → `12 min left`); `at zero it signs out and shows the ended screen` (MW3: advance past expiry → MSW sees POST logout and the router is at `/signin?ended=1`; decisive: the navigation alone would pass the location check, so the test asserts the logout request explicitly); `no banner off demo`. `client.test.ts`: a 401 with demo cached → `/signin?ended=1`; without demo → `/signin?next=…` as before.

**Commit:** `feat(ui): the demo banner and its end` — the paths above.

---

## Task 13: W — disabled controls; must-run batch; gate; merge

**Files:** create `ui/web/src/demo/DemoLock.tsx` + test, `scripts/mut-ui-demo.sh`; modify, each with the smallest change and its existing test file extended: `routes/account/{AccountPage.tsx,EmailCard.tsx,TokensPage.tsx}`, the password card and the account deletion (`components/DangerZone.tsx` usage on the account page), `plan/` redeem form, `routes/inventories/` (the "New inventory" control, the settings page's export, import and delete), `routes/members/` (role change, remove), `routes/invites/` (create, revoke), `routes/printers/` (the pages), `routes/items/` print action, `routes/receipts/` (the entry points and the page).

**Interfaces:** `export function DemoLock({ children }: { children: ReactElement }): ReactElement` — off demo returns `children` unchanged; in demo clones it with `disabled: true` and wraps it in a Mantine `Tooltip` with `NOT_IN_DEMO` (a wrapper `span` so the tooltip works on a disabled button). `export function DemoUnavailable(): ReactElement` — `EmptyState` with `NOT_IN_DEMO`, used by the tokens page, the printers pages and the receipt page in demo mode instead of their content.

**Tests:** `DemoLock.test.tsx`: `disables and explains` (MW4: in demo a wrapped button is disabled and hovering shows `NOT_IN_DEMO`; decisive: returning the child unchanged leaves it enabled); `changes nothing off demo`. One test per touched page: in demo the control is disabled (or the page shows `NOT_IN_DEMO`) and no request is sent on click; off demo the existing tests stay green.

**Steps:** MW1, MW2 in one call (red; MW1 runs on the UI proxy, so the script calls both test runners); web gate; UI proxy gate; `gh pr diff --name-only` = Tasks 10–13's paths. Merge.

**Commit:** `feat(ui): grey out what the demo does not offer` — the paths above.

---

## Task 14: D — the demo instance (k8s repo)

**Precondition:** a release containing B, S and W is on prod (the coordinator merged the release-please PR); owner actions 1–3 of the spec are done (key in Bitwarden, DNS, the go for the k8s repo).

**Files (k8s repo):** create `clusters/main-ha/apps/taldro-demo/{application.yaml,postgresql-cluster.yaml,database.yaml,postgresql-networkpolicy.yaml,noindex-middleware.yaml}`, `clusters/main-ha/secrets/{taldro-demo-secrets.yaml,taldro-demo-ghcr-pull.yaml}`; modify `clusters/main-ha/apps/taldro-namespaces.yaml` (namespace `taldro-demo`), `clusters/main-ha/apps/kustomization.yaml` (the five lines, after the prod block, same order as staging's).

**Behaviour:** copy staging's five files, renamed `taldro-demo`, with these differences:
- `postgresql-cluster.yaml`: name `taldro-demo-postgresql`, `instances: 1`, `enablePDB: false`, storage 5Gi longhorn, NO `inheritedMetadata` k8up annotations (no backup, spec D1), the same pinned image.
- `application.yaml`: `chart: taldro`, `targetRevision` = prod's range; values: `existingSecret: taldro-demo`; `config: { demo: true, registration: invite, trashRetentionDays: 1, aiThreadRetentionDays: 1, maxImageBytes: 2097152, embeddings: false, ai: { provider: anthropic, model: claude-haiku-5-5, access: taste, tasteActions: 3, tasteDailyCap: 50, priceInputPerMtok: "0.10", priceOutputPerMtok: "0.50" } }` (no `smtp`, no `publicApiUrl`, `publicUiUrl: https://demo.taldro.com`); `ingress.enabled: false`; `resources: { requests: { cpu: 25m, memory: 64Mi }, limits: { cpu: 500m, memory: 384Mi } }`; `ui.enabled: true`, `ui.config.publicOrigin: https://demo.taldro.com`, UI ingress host `demo.taldro.com` with `taldro-demo-noindex@kubernetescrd` and TLS secret `taldro-demo-ui-tls`; `postgresql.enabled: false`, `externalDatabase.secretName: taldro-demo-postgresql-app`, `networkPolicy.databasePodSelector: { cnpg.io/cluster: taldro-demo-postgresql }`. Comments say why each value differs from staging (one line each, pointing at the spec's decision). Confirm the Haiku prices against Anthropic's price page (claude-api skill) before writing them.
- `taldro-demo-secrets.yaml`: `stringData` with `TALDRO_UI_COOKIE_KEY` (fresh, generated the way the staging one was — read the chart's `ui` notes for the format) and `ai-api-key` (from Bitwarden), encrypted with `sops -e` under the repo's `.sops.yaml`; the cookie key is also stored in Bitwarden (AI Access collection, Lobster org). `taldro-demo-ghcr-pull.yaml`: staging's pull secret decrypted, renamed, re-encrypted.

**Verification:** `kustomize build clusters/main-ha/apps` renders; after the owner's go: commit, push, `glab mr create`, merge; then read-only `kubectl -n taldro-demo get pods,cluster,ingress` until the API and UI pods are Ready (bounded polls ≤ 5 s apart, per the k8s CLAUDE.md); the API log shows the two templates built; `curl -sI https://demo.taldro.com` carries `X-Robots-Tag: noindex, nofollow`; `scripts/demo-smoke.sh https://demo.taldro.com` prints `SMOKE OK`; `https://demo.taldro.com/api/v1/server` → `.registration`, `.email == false`, `.demo.ai_actions == 3`. One real AI draft through the browser (one of the day's 50) and its `ai_usage` row shows `model = claude-haiku-5-5` and a cost.

**Commit (k8s):** `feat(taldro): demo instance at demo.taldro.com` — the paths above.

---

## Task 15: M — the site button and the monitors

**Precondition:** Task 14's smoke passed.

**Files:** k8s: `clusters/main-ha/apps/taldro-site/site/index.html`, `scripts/uptime-kuma/taldro-monitors.py`. k8s-infra: `apps/external-probe/deployment.yaml`.

**Behaviour:** `index.html`: in the hero and the closing call to action, after the existing two links, `<a class="button button-quiet" href="https://demo.taldro.com">Try the demo</a>` (same markup as its neighbours; no new CSS). `taldro-monitors.py` `MONITORS` gains `{"name": "taldro demo", "type": "keyword", "url": "https://demo.taldro.com/api/v1/server", "keyword": '"guest_minutes"', "accepted_statuscodes": ["200-299"]}`; run the script as its header says and paste its output. `deployment.yaml` `TARGETS` gains `taldro demo|https://demo.taldro.com/api/v1/server|200|"guest_minutes"`.

**Verification:** the site shows the button and it opens the landing; Uptime Kuma shows the monitor up; the probe pod's log shows the demo target up on its next round.

**Commits:** k8s `feat(taldro): Try the demo on taldro.com, and monitor it`; k8s-infra `feat(external-probe): watch demo.taldro.com` — each with its paths, after the owner's go.

---

## Task 16: F — the whole gate and the checklist

**Files:** none in the tree (the PR is the checklist; if a doc correction is needed it is the only file).

**Steps:** on `main`: API gate, web gate, UI proxy gate, `scripts/chart-lint.sh` (one `w0-build` call each, foreground). `scripts/demo-smoke.sh https://demo.taldro.com` once more. File the privacy follow-up issue: `gh issue create --title "docs(legal): privacy section for demo.taldro.com" --body <the spec's Privacy paragraph>`. Report in the PR body:
- [ ] Every must-run mutation of C, T, B, S, W recorded red in its PR; the "not run" lists present.
- [ ] `gh pr diff --name-only` (or the GitLab equivalent) of every PR listed only its tasks' paths.
- [ ] Prod `GET /api/v1/server` has `demo: null`, and `POST https://ui.taldro.com/api/v1/demo/session` answers 404.
- [ ] demo.taldro.com: smoke OK; `noindex` header; a start after the 30th minute's sweep shows the old guest's rows gone (`kubectl exec` read-only `psql` count of `demo_guests`).
- [ ] The Anthropic workspace's spend limit is set (owner confirms) and the key is only in the demo secret.
- [ ] Both monitors up; the site button live.
- [ ] The privacy issue is filed.

`gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"`, then merge.

**Commit:** none beyond the checklist PR's own, if any.

---

## Spec coverage

D1 → Task 14. D2 → Decided question 1, Task 1. D3 → Decided questions 3, 5; Tasks 1, 7. D4 → Tasks 7 (token), 8 (sweep). D5 → Decided question 5, Task 7. D6 → Decided question 4, Tasks 3, 4, 8 (boot, reset). D7 → Decided question 7, Task 5 (API), Task 13 (web). D8 → Decided question 5, Task 7. D9 → Decided question 1 (`DEMO_ITEMS`), Tasks 7, 14 (`maxImageBytes`). D10 → Tasks 7, 8, 14; Decided question 10. D11 → Decided question 6, Task 8. D12 → Decided question 3, Tasks 1, 7. D13 → Decided question 8, Tasks 10–13. D14 → Task 14. D15, D16 → Task 15. Privacy → Task 16's issue. Testing → every task; E2E → Tasks 9, 14, 16.
