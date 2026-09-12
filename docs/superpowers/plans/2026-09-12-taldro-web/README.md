# taldro Web Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build taldro's web UI in `ui/` as specified: a React/TypeScript SPA served by a small Rust container that embeds the bundle and reverse-proxies `/api/v1/**` same-origin, swapping an AEAD-sealed httpOnly cookie for the `Authorization: Bearer` header — so that all 34 operations of `api/openapi.json` are reachable from a control in a browser, photographs can be taken and saved from a phone, and `ui.taldro.com` is live with a valid certificate.

**Architecture:** Two halves under one path. `ui/server` is a Cargo package `taldro-ui` with its **own** `[workspace]` — never a member of `api/`'s — holding the config, the `PrivateCookieJar` session, the deny-by-default `Origin` CSRF layer, the streaming proxy, the auth cookie lifecycle, the `rust-embed` asset server and the security headers, and nothing else: no business logic, no compile-time coupling to the API, and knowledge of exactly two API facts (the `/api/v1` prefix, and that three auth responses carry a `token`). `ui/web` is the SPA: TanStack Router for typed, URL-addressable state, TanStack Query for the server cache, `openapi-fetch` bound to the committed `src/api/schema.d.ts` that `scripts/ui-client.sh` generates from `api/openapi.json`. Because the proxy injects auth, an authenticated image is a plain `<img src={thumb_url}>` — no fetch, no blob, no object URL. Because the browser downscales, the cluster decodes no pixels.

**Tech Stack:** TypeScript 5.9 (`strict`, `noUncheckedIndexedAccess`); React 19.2 with `StrictMode`; Vite 7.1 (`build.target: es2022`); `@tanstack/react-router` 1.133 and `@tanstack/react-query` 5.90; `openapi-typescript` 7.9 (generate) and `openapi-fetch` 0.14 (runtime); `zxing-wasm` 2.3 lazily, only where `BarcodeDetector` is absent; hand-written CSS, global class names in `src/styles/reset.css` (tasks 1-3 shipped no CSS module and none is planned); Vitest 3.2 + `@testing-library/react` 16.3 + `@testing-library/user-event` 14.6 + MSW 2.12 on jsdom; Playwright 1.56 behind `UI_E2E=1`; ESLint 9.38 flat config + `typescript-eslint` 8.46 + Prettier 3.6; Node 22.23.2 (already in `.mise.toml [tools]`). Rust 1.94 edition 2024; axum 0.8, `axum-extra` 0.10 with features `cookie-private` and `typed-header`, `hyper` 1.7 + `hyper-util` 0.1 (legacy client, `http1`), `tower` 0.5, `tower-http` 0.6 (`trace`, `compression-gzip`, `limit`), `rust-embed` 8.7, `serde` 1, `serde_json` 1, `base64` 0.22, `clap` 4.5 (`derive`), `tracing` 0.1 + `tracing-subscriber` 0.3 (`json`, `env-filter`), `mime_guess` 2.0, `sha2` 0.10; dev: `wiremock` 0.6, `tokio` 1 (`macros`, `rt-multi-thread`), `http-body-util` 0.1, `tower` (`util`). No state manager beyond TanStack Query, no form library, no icon package, no date library, no CSS framework, no meta-framework, no SSR.

**Spec:** `docs/superpowers/specs/2026-09-12-taldro-web-design.md` (the web UI; section 9 is the 34-operation coverage table this plan delivers, and section 12 the delivery design). It assumes `docs/superpowers/specs/2026-09-10-taldro-api-design.md` (sections 6 permissions, 7 endpoints, 8 representations, 9 item semantics, 10 limits, 11 errors, 12 configuration — every path, field and error code named in this plan is the one there) and `docs/superpowers/specs/2026-09-10-taldro-delivery-design.md` (sections 1, 3, 6). `api/openapi.json` is the contract; `ui/web/src/api/schema.d.ts` is that document in TypeScript and is generated, committed, and never edited by hand.

## Global Constraints

Copied from the specs. Every task inherits these.

- **The API crate is not touched.** No file under `api/` changes in any task of this plan except `api/openapi.json` never changing — it is read, never written. If a task believes it needs an API change, it stops and says so; it does not make one. Nothing under `app/` is touched either.
- **`ui/server` is its own workspace.** `ui/server/Cargo.toml` carries a bare `[workspace]` table so cargo does not walk up and try to join `api/`'s. `cargo` commands for it run from `ui/server`, and `cargo deny` there is `cargo deny --config ../../deny.toml check` — the repo has one policy file.
- **The proxy holds no business logic.** It knows the `/api/v1` prefix and that `POST /auth/login`, `POST /auth/register` and `POST /auth/logout` need cookie handling. It never inspects, validates or rewrites any other body, never parses a path segment, and never maps an error. Every rule about items, roles, tags or images lives in `ui/web` or in the API.
- **`uri.path_and_query()` byte-for-byte.** The proxy builds the upstream URI by string concatenation of the configured API origin and `req.uri().path_and_query()`, and never re-parses or re-encodes the path. A tag may contain `%2F`, `%23` or `%25`; round-tripping it through a parser changes it.
- **Bearer overwrite, never merge.** On every proxied request the `Authorization` header is *removed* and then, if a session cookie unsealed, *inserted*. A page script must not be able to smuggle its own bearer through the proxy.
- **CSRF is one layer, not an annotation.** Every method other than `GET` and `HEAD` under `/api/v1/` requires `Origin` present and exactly equal to `TALDRO_UI_PUBLIC_ORIGIN`, and is refused with a 403 in the API's own envelope *before* anything is forwarded. No route opts out; no route has to opt in.
- **The token never reaches page JavaScript.** No task may write the token into `localStorage`, `sessionStorage`, IndexedDB, a non-httpOnly cookie, a global, a query string or a DOM attribute. `document.cookie` must be empty on `ui.taldro.com`; task 2's gate checks it in devtools and every later task's gate re-checks it.
- **No object URLs.** `URL.createObjectURL` appears nowhere in `ui/web/src`. Authenticated images are `<img src={image.thumb_url}>` / `<img src={image.url}>`; upload previews are the `data:` URL the request body was built from. The CSP omits `blob:` from `img-src` so a reintroduction fails visibly. An ESLint `no-restricted-properties` rule enforces it (task 2).
- **Generated types.** `api/openapi.json` is the only source of request and response types. `ui/web/src/api/schema.d.ts` is produced by `scripts/ui-client.sh generate`, committed, and never edited; `scripts/ui-client.sh check` fails on any drift and runs in the CI `ui` job, in the lefthook pre-push hook **and inside `deploy/Dockerfile.ui`**, so a drifted file cannot be released. Hand-written request/response interfaces are forbidden; components hold `components['schemas']['ItemDto']` and friends through the aliases of *Shared interfaces* below. The only hand-written data shapes are those with no API counterpart (`ApiError`, `ItemForm`, `Downscaled`, `Caps`).
- **Paths.** `openapi-fetch` is created with `baseUrl: '/api/v1'`, so every path written in `ui/web` omits the prefix exactly as the API spec does (`'/me'`, `'/inventories/{inv}/items'`). Image URLs from the API already carry `/api/v1/...` and are used **verbatim**, never concatenated with anything.
- **Branch on `error.code`, never on `error.status`.** 409 alone covers `email_taken`, `tag_taken`, `cycle`, `last_owner` and `not_trashed`; `invite_expired` is a **410**. The 17 codes of API section 11 plus `'network'` are the `ErrorCode` union, and `ApiError.code` is what every `catch` and every conditional reads.
- **Role gating hides, never disables.** Capability comes from `InventorySummary.role` on `GET /inventories/{inv}`, through `caps()` in `src/api/roles.ts`. A control a role may not use is not rendered. 403 `forbidden` is therefore unreachable by design; a received one renders the global banner and `console.warn`s as a bug signal.
- **The tri-state patch.** `buildUpdateItem` emits by **omission** — only keys whose value differs from the loaded item. `null` is emitted for exactly two fields, `parent_id` (move to root) and `image` (remove photo), and for nothing else. `name`, `description`, `quantity`, `tags` and `properties` are 422 on `null`. `tags` and `properties` are wholesale replacements: when either differs by content, the complete array or object is sent.
- **Images are downscaled in the browser.** Long side clamped to 2048, re-encoded as JPEG q0.85, in a module Worker with a main-thread `<canvas>` fallback. That makes the 8 MP 413 and the WebP/HEIC 415 unreachable by construction. `FileReader.readAsDataURL`, never `btoa`. A pre-flight size guard re-encodes once at q0.7 and then refuses with a readable message rather than tripping the API's `close_on_unread_body`, which reaches `fetch` as an opaque `TypeError`.
- **`ui.enabled` defaults to `false` in `values.yaml`.** `taldro-prod` runs `targetRevision: ">=0.1.0 <1.0.0"` with `prune: true, selfHeal: true` and adopts the next released chart unattended. `scripts/chart-lint.sh` renders both environments with `--set ui.enabled=false` and diffs against a committed golden proving the chart is byte-identical to today's API-only chart. Prod's values turn the UI on in task 12 and not before.
- **No UI template may embed `.Chart.Name`.** `chart-lint.sh` proves `taldro` and `taldro-staging` render identically apart from three known lines; a chart-name reference in a new template breaks that proof.
- **The read-only rootfs holds with no volume.** The UI container writes nothing at runtime — no `/tmp`, no cache, no logs to disk. `readOnlyRootFilesystem: true` and `runAsUser: 65532` are asserted by `chart-lint.sh` at indent 12 on the UI container.
- **Never push to `main`.** One task, one PR, checks green before `gh pr merge --squash`, per CLAUDE.md. `gh pr checks <url> --watch --fail-fast` is the merge gate.
- **Versions** are pinned in `ui/web/package.json` (exact, no `^`) and `ui/server/Cargo.toml`; Renovate moves them. No task changes a version outside those two files.

## Conventions for every task

- **Commits** use conventional commit messages with scope `ui`: `feat(ui): ...`, `test(ui): ...`, `fix(ui): ...`, `chore(ui): ...`. A task that also touches repository tooling (`.mise.toml`, `lefthook.yml`, `renovate.json`, `.github/workflows/*`, `.dockerignore`, `scripts/`) does so in the same PR with separate `ci: ...` / `chore: ...` commits. A regenerated `schema.d.ts` is always its own commit: `chore(ui): regenerate schema.d.ts from api/openapi.json`.
- **One task = one pull request** against `main`, from a git worktree named after the task slug (`ui-01-walking-skeleton`, …). The PR description says what the task does, how it was verified (paste every gate command and its summary line, and for a task with a staging gate, the URL and what was observed), and what is deliberately left out.
- **TDD:** write the failing test, run it and see it fail for the expected reason, implement, run it and see it pass, commit. Do not skip the failing run. Test code in this plan is complete; copy it as written and adjust only what does not compile.
- **Never run a build, test or package manager command on the user's workstation without saying so first** is not a constraint here — these tasks build. But `mise run ui:check` is a single invocation that runs the whole CI job locally, and it is what every gate uses rather than a dozen ad-hoc commands.
- **Commands.** From `ui/web`: `npm run lint`, `npm run typecheck`, `npm run test`, `npm run build`. From `ui/server`: `cargo fmt --check`, `cargo clippy --all-targets -- -D warnings`, `cargo deny --config ../../deny.toml check`, `cargo nextest run`. From the repository root: `scripts/ui-client.sh generate|check`, `mise run ui:check`, `mise run chart:lint`, `mise run --skip-tools workflows:lint`.
- **Running it locally.** `mise run db` and the API on `127.0.0.1:8090` (CLAUDE.md); then `mise run ui` starts `taldro-ui` on `127.0.0.1:8091` pointed at it; then `cd ui/web && npm run dev` serves Vite on `127.0.0.1:5173` proxying `/api` to 8091. Three processes, identical cookie and origin semantics to production. `.env` gains `TALDRO_UI_*` (gitignored); `.env.example` gains them with safe placeholders.
- **Staging.** Every task's gate ends on `https://staging.ui.taldro.com` with a real account. The staging seed owner is the Bitwarden item "taldro staging seed owner" in the AI Access collection. A gate run against a local API is reported as such, never as a staging run.
- **Paths.** `server/…` means `ui/server/src/…`; `web/…` means `ui/web/src/…`; `tests/…` means `ui/server/tests/…`; `test/…` means `ui/web/test/…`. Other paths are relative to the repository root.

## Decided questions

These five were flagged as open by the architecture decision. They are decided. The reasoning is recorded so it survives the decision document.

### 1. Is it acceptable that the full API becomes reachable at a second public hostname?

**Yes.** Authentication is identical on both hosts — the same `tal_` bearer, the same extractors, the same 401 — so this is not a privilege escalation; it is the same API answering at a second name. Three things bound it. The proxy carries **only** `/api/v1/**`, so `/docs`, `/metrics`, `/healthz`, `/readyz` and `/openapi.json` are not reachable on the UI host at all. The UI pod's NetworkPolicy permits egress to kube-dns and the API pod and nothing else, so the second hostname adds no reachability inside the cluster. And the proxy's body limit is derived from `TALDRO_MAX_IMAGE_BYTES`, so it refuses only what the API would have refused anyway — the API stays authoritative.

What is genuinely given up: request counts for proxied traffic are indistinguishable from direct traffic in the VictoriaMetrics `component =~ api` scrape, because the API sees both as ordinary requests. That is acceptable for a single-author home inventory and is the cost of the alternative being strictly worse. CORS was the alternative, and it is worse for a reason verified in the source rather than assumed: `error_finalizer` in `api/src/error.rs` rebuilds every error response with a one-header allowlist, so a `CorsLayer` below it silently strips `Access-Control-Allow-Origin` from every 4xx — real 401, 404 and 422 responses would reach the browser as opaque network failures, and the entire error-handling design of spec section 6 would be unimplementable.

### 2. Does a percent-encoded path segment survive Traefik?

**Verify it; do not assume it — and the fallback is pre-written.** The proxy forwards `uri.path_and_query()` byte-for-byte and never re-parses, so the proxy hop is safe by construction. Traefik's own normalisation is not something a workstation can settle. Task 11's gate is a live staging request for a tag containing `/`, `#` and `%`, with the API's log line as evidence that the tag arrived intact. Task 11 also carries the fallback in full: `GET /api/v1/inventories/{inv}/lookup?tag=<encoded>` on the browser → proxy hop, with the proxy rebuilding `/lookup/<segment>` before forwarding. That is roughly twenty lines and is written out in the task file, so if the live test fails the remedy is an edit, not a redesign. The task is not done until the live test has been run either way.

### 3. What happens to HEIC from iOS Safari?

**Ship the JPEG-first pipeline with an explicit, named failure path; confirm on a device in task 12.** `createImageBitmap` decoding whatever the file input hands over is the assumption, and Safari usually transcodes HEIC for form uploads — but not on every version and not through every share path. Reasoning cannot settle it. So task 7 implements the failure path rather than hoping: `createImageBitmap` throwing is caught and reported as *"this browser could not read that image — set Camera → Formats → Most Compatible, or choose a JPEG"*, which is the only action a user can actually take. Task 12 checks a real iPhone and records the result. This does not block v1: the Android app is the primary capture surface, and a desktop browser handles the fallback fine.

### 4. What is the session TTL?

**30 days, with "stay signed in" checked by default.** Unchecking it appends `?remember=0` to the login or register call, which the proxy strips before forwarding and answers with a `Max-Age`-less cookie — a tab-lifetime session. The underlying API token still never expires and is revocable only from `/account/tokens`, so the cookie TTL is the only expiry the web surface has, which is an argument for having one rather than against it. 30 days is chosen because this is a home inventory used from a phone at a shelf: a weekly re-authentication is friction with no threat model behind it, and a never-expiring cookie gives up the one control the design bought. The value is `ui.config.cookieTtlDays` in the chart and `TALDRO_UI_COOKIE_TTL_DAYS` in the pod, so changing it is one line in two ArgoCD Applications. `issued_at` inside the sealed cookie is checked server-side on every unseal, so the TTL holds even against a client that ignores `Max-Age`.

### 5. Should the VictoriaMetrics scrape widen from `component =~ api` to `api|ui`?

**No, and not because it is hard.** The UI pod exports no `/metrics` endpoint in v1, so widening the selector would scrape a Service with nothing behind it and produce a permanently failing target. Adding metrics to the proxy is cheap — request count and upstream latency by status — but it also means a second scrape target, a second set of series, and the question of which alerts it should raise, none of which has a demand behind it yet. The UI's failure mode is visible: the page does not load. Recorded here so it is not rediscovered: the change is a one-character edit in `apps/victoria-metrics/values.yaml` *after* the proxy grows a `/metrics` route, and neither is in this plan.

## File structure

Spec section 3.1 and 12, with the task that creates each file. Files marked `+` are named by this plan.

```
ui/
  server/
    Cargo.toml                       package taldro-ui; bare [workspace]; every dependency  (1; deps grow 2)
    Cargo.lock                       committed                                              (1)
    rustfmt.toml                     copy of api/rustfmt.toml                               (1)
    .gitignore  +                    /target                                                (1)
    src/
      main.rs                        clap: serve | --version; tracing init; router assembly (1; rewired 2)
      lib.rs   +                     pub mod re-exports and version(); what tests import    (1)
      config.rs                      Config::from_env, every TALDRO_UI_* and its validation (1; cookie key + ttl 2)
      proxy.rs                       streaming reverse proxy, verbatim path_and_query       (1; bearer injection 2)
      assets.rs                      the hand-written page (1) -> rust-embed of ../web/dist (2)
      session.rs                     PrivateCookieJar seal/unseal of {token, issued_at}     (2)
      csrf.rs                        deny-by-default Origin check on every non-GET          (2)
      auth.rs                        cookie lifecycle on login / register / logout          (2)
      headers.rs                     CSP, nosniff, Referrer-Policy, Permissions-Policy, COOP(2)
      error.rs  +                    UiError -> the API's ErrorBody envelope                (1)
    tests/
      proxy.rs                       wiremock: paths, headers, 304, hop-by-hop, body limit  (1; bearer 2)
      assets.rs                      immutable, no-cache, deep-link fallback, 404           (1; embedded 2)
      session.rs                     seal/unseal, tamper, expiry, remember=0                (2)
      csrf.rs                        403 before upstream sees anything                      (2)
      auth.rs                        token lifted out, cookie set, logout clears            (2)
      common/mod.rs  +               spawn a test server over a wiremock upstream           (1; grows 2)
  web/
    package.json  package-lock.json  exact versions, scripts                                (2)
    tsconfig.json  tsconfig.node.json  vite.config.ts  vitest.config.ts                     (2)
    eslint.config.js  .prettierrc  .gitignore  index.html                                   (2)
    playwright.config.ts                                                                    (12)
    dist/.gitkeep                    everything else gitignored; rust-embed reads ../web/dist (2)
    src/
      main.tsx  App.tsx  router.tsx  styles/reset.css  styles/tokens.css                    (2)
      api/schema.d.ts                GENERATED, COMMITTED                                   (2)
      api/client.ts  errors.ts  queryKeys.ts  types.ts                                      (2)
      api/roles.ts                                                                          (4)
      api/patch.ts                                                                          (6)
      auth/useSession.ts  SignInPage.tsx                                                    (2)
      auth/RegisterPage.tsx  InvitePage.tsx                                                 (3)
      components/ErrorBanner.tsx  FieldErrors.tsx  Toasts.tsx                               (2)
      components/AppShell.tsx  InventorySwitcher.tsx  ConfirmDialog.tsx  EmptyState.tsx     (4)
      components/QrCode.tsx          inline SVG from lib/qrcode.ts, opaque white ground     (9)
      components/Breadcrumbs.tsx  ItemCard.tsx  SearchBox.tsx                               (5)
      components/TagInput.tsx  PropertiesEditor.tsx  ItemPicker.tsx                         (6)
      components/ImagePicker.tsx  Photo.tsx                                                 (7)
      components/QrScanner.tsx                                                              (11)
      routes/inventories/{IndexPage,OverviewPage,SettingsPage}.tsx                          (4)
      routes/items/{ListPage,DetailPage,NewPage}.tsx                                        (5, 6)
      routes/trash/TrashPage.tsx                                                            (8)
      routes/members/MembersPage.tsx  routes/invites/InvitesPage.tsx                        (9)
      routes/account/{AccountPage,TokensPage}.tsx                                           (10)
      routes/lookup/{ScopedLookupPage,ScanPage}.tsx                                         (11)
      lib/format.ts                  formatDateTime — one Intl formatter, used by 8, 9, 10  (4)
      lib/useDebounced.ts  useInfiniteItems.ts                                              (5)
      lib/downscale.ts  downscale.worker.ts  base64.ts  imageWrite.ts                       (7)
      lib/qrcode.ts                  a byte-mode QR *encoder* (~180 lines) for the invite
                                     link; components/QrCode.tsx renders it as inline SVG   (9)
      lib/qr.ts                      QR *decoding*: BarcodeDetector + lazy zxing-wasm        (11)
    test/
      setup.ts  server.ts  handlers.ts  fixtures.ts                                         (2; handlers grow per task)
    e2e/smoke.spec.ts                                                                       (12)
scripts/ui-client.sh                 generate | check — sibling of scripts/app-client.sh    (2)
deploy/Dockerfile.ui                 node -> cargo-chef -> distroless/cc                    (1; npm stages real 2)
deploy/helm/taldro/templates/ui-deployment.yaml  ui-service.yaml  ui-ingress.yaml           (1)
deploy/helm/taldro/templates/_helpers.tpl        + taldro.ui.*                              (1)
deploy/helm/taldro/templates/networkpolicy.yaml  + the 4th policy and the -api peer         (1)
deploy/helm/taldro/values.yaml                   + ui: (enabled: false)                     (1)
deploy/helm/examples/staging.yaml  prod.yaml     + ui:                                      (1)
deploy/helm/goldens/{staging,prod}-no-ui.yaml  + the byte-identical render golden           (1)
scripts/chart-lint.sh                + ui assertions and the golden diff                    (1)
.dockerignore                        + !ui/ and the three exclusions                        (1)
.github/workflows/ci.yml             + a `ui` output on the `changes` job, and the `ui` job
                                       gated on it, in the style #54 established               (1)
.github/workflows/build.yml          + `ui-image`; chart needs [image, ui-image]            (1)
.github/workflows/release.yml        + the UI image leg and its smoke test                  (12)
.mise.toml                           + ui, ui:client, ui:client:check, ui:web, ui:lint,
                                       ui:test, ui:check; check depends                     (1, 2)
lefthook.yml                         + pre-push ui-client-fresh                             (2)
renovate.json                        + the npm grouping rule                                (2)
.env.example                         + TALDRO_UI_*                                          (1)
CLAUDE.md                            + ui/                                                  (1)
~/Sync/code/k8s/clusters/main-ha/apps/taldro-staging/application.yaml   + ui: enabled true  (1)
~/Sync/code/k8s/clusters/main-ha/apps/taldro-prod/application.yaml      + ui: enabled true  (12)
~/Sync/code/k8s/clusters/main-ha/secrets/taldro-{staging,prod}-secrets.yaml + COOKIE_KEY    (2)
```

## Task index

One row per task. The gate is what closes the task's PR; every gate names only screens and endpoints that task or an earlier one delivers.

| # | File | Delivers | Gate |
|---|---|---|---|
| 1 | `01-walking-skeleton.md` | `ui/server` serving one hand-written HTML page plus a passthrough proxy (no cookie yet); `error.rs`, `config.rs`, `proxy.rs`, `assets.rs`; `deploy/Dockerfile.ui`; `ui-{deployment,service,ingress}.yaml`, `_helpers.tpl`, the 4th NetworkPolicy and the `-api` peer, `ui.enabled: false`, both example files, the `chart-lint.sh` extension **including the `ui.enabled=false` golden**; `.dockerignore`; the `ui` CI job; `ui-image` in `build.yml`; the staging ArgoCD `ui:` block; `CLAUDE.md` | `cargo nextest run` green; `mise run chart:lint` green; the golden diff clean; `https://staging.ui.taldro.com` serves a page with a valid Let's Encrypt certificate whose one script line `fetch`es `/api/v1/me` and renders the literal `401 unauthorized` envelope it got back |
| 2 | `02-spa-session.md` | `ui/web` scaffold, `scripts/ui-client.sh`, the committed `schema.d.ts`, `client.ts`, `errors.ts`, `queryKeys.ts`, `types.ts`, the Router + Query providers, `ErrorBanner`, `FieldErrors`, `Toasts`; server: `session.rs`, `csrf.rs`, `auth.rs`, `headers.rs`, `assets.rs` over `rust-embed`; `TALDRO_UI_COOKIE_KEY` in both SOPS files and Bitwarden. **Ops 1–3** | `npm run lint typecheck test build` and the server suite green; sign in on staging, reload and stay signed in; `document.cookie` empty and `__Host-taldro_session` HttpOnly+Secure+SameSite=Strict in devtools; sign out; a cargo test proving a non-GET with a wrong `Origin` is 403 before wiremock records a request |
| 3 | `03-register-invite.md` | `/register` with `invite_code` prefilled from `?invite=`; `/invite/$code` three-state flow holding the code across the auth hop; route guards and the signed-out/signed-in shell split. **Ops 4–6** | Unit tests green; create an invite against staging with curl, open the link in a private window, register through it, land in the invited inventory |
| 4 | `04-shell-inventories.md` | `AppShell`, `InventorySwitcher`, nav, toast surface, `ConfirmDialog`, `EmptyState`; `api/roles.ts`; `/inventories`, `/inv/$inv`, `/inv/$inv/settings` with rename and a type-the-name delete. **Ops 7–11** | `roles.test.ts` covers the 3×3 matrix; create, rename and delete an inventory on staging; a viewer-role account sees no rename and no delete control at all |
| 5 | `05-item-list.md` | `/inv/$inv/items`: `useInfiniteItems` over `limit`+`cursor` with an `IntersectionObserver` sentinel and a keyboard **Load more**, `?parent=` bound to `Breadcrumbs`, `?q=` bound to a debounced `SearchBox`, client-side sort labelled as such; `ItemCard`. **Op 12** | Seed >200 items on staging, scroll every page, navigate three levels deep, confirm every state is a bookmarkable URL that restores on reload |
| 6 | `06-item-detail.md` | `/inv/$inv/items/new` and `/inv/$inv/items/$id`; `TagInput`, `PropertiesEditor`, `ItemPicker`; `api/patch.ts`; `FieldErrors` bound to `tags[i]` and `properties.<key>`; Move, Move to root, Move to trash. **Ops 13–16** | The vitest case that stringifies every producible patch body and asserts no `null` for the five fields; edit one field on staging and confirm with curl that the others were not sent |
| 7 | `07-photos.md` | `downscale.worker.ts` + main-thread fallback, `base64.ts`, `imageWrite.ts` with the pre-flight guard and the single q0.7 retry, `ImagePicker`, `Photo`; `<img src={thumb_url}>` on the grid and `<img src={url}>` on the detail hero; remove-photo sends `image: null`. **Op 17** | Upload a 12 MP phone photo on staging (which would 413 undownscaled) and see it render; a second grid visit produces 304s; `grep -r createObjectURL ui/web/src` is empty |
| 8 | `08-trash.md` | `/inv/$inv/trash` with per-row Restore and Delete-forever, and Empty-trash behind a typed confirm; invalidation shared with the item list. **Ops 18–21** | Trash an item, restore it, trash it again, purge it, and empty a populated trash on staging |
| 9 | `09-members-invites.md` | `/inv/$inv/members` with a per-row role select, Remove and Leave; `/inv/$inv/invites` with the create form, Revoke, and a copyable `https://ui.taldro.com/invite/<code>` rendered as a QR; the `last_owner` 409 rendering its `details`. **Ops 22–27** | A two-account staging run that invites, joins, promotes, demotes and removes, and hits `last_owner` deliberately and reads a specific message |
| 10 | `10-account.md` | `/account` (display name, change password, danger-zone delete with password confirm) and `/account/tokens` (name, created, last used, `current` badge, per-row Revoke with an extra confirm on the current row). **Ops 28–32** | Change the display name and password on staging, sign back in with the new password, confirm the web session appears in the token list and can be revoked |
| 11 | `11-lookup-scan.md` | `QrScanner` (`BarcodeDetector` + lazy `zxing-wasm`), an always-present manual tag field; `/inv/$inv/lookup` (finds trashed, 404 on no match) and `/scan` (200 with empty `matches` is "no match", not an error). **Ops 33–34** | A staging lookup for a tag containing `/`, `#` and `%`, proving it survives Traefik → proxy → API intact; the camera path confirmed on a real phone |
| 12 | `12-hardening-cutover.md` | The written 34-operation audit against staging with the request log; the Playwright smoke flow behind `UI_E2E=1`; the `release.yml` UI leg and its `--version`/CSP smoke test; responsive, dark-mode and keyboard/a11y passes; a real iOS Safari and Android Chrome photo check; a 10 MiB upload proving the proxy streams; the prod ArgoCD `ui:` block with `enabled: true`; striking "There is no web UI in this version" from the API spec and recording the UI in the delivery spec | `ui.taldro.com` live with a valid certificate and the audit table showing all 34 exercised |

Dependencies: 1 → 2 → 3 → 4; 5 needs 4; 6 needs 5; 7 needs 6; **8 needs 7** (its trash rows render `Photo`); 9 needs 4; 10 needs 4; **11 needs 6 and 8** (it wires `TagInput`'s scan button on the item detail, and offers Restore on a trashed lookup hit through `useRestoreItem`); 12 needs everything. 9 and 10 depend only on 4 and can run in parallel with 5–8 once 4 has merged.

## Shared interfaces

These names are used across tasks. The task that introduces one defines it in full; later tasks use it exactly as written here. Where a name comes from `schema.d.ts` it is a **generated** type and the aliases in `web/api/types.ts` are the only way tasks refer to it.

### web/api/types.ts (task 2)

```ts
import type { components, operations } from './schema'

type S = components['schemas']

export type Role = S['Role']                               // 'viewer' | 'editor' | 'owner'
export type UserDto = S['UserDto']
export type TokenDto = S['TokenDto']
export type InventorySummary = S['InventorySummary']
export type MemberDto = S['MemberDto']
export type InviteDto = S['InviteDto']
export type InvitePreview = S['InvitePreview']
export type ItemDto = S['ItemDto']
export type ItemDetail = S['ItemDetail']
export type ItemsPage = S['ItemsPage']
export type PathEntry = S['PathEntry']
export type TrashEntry = S['TrashEntry']
export type LookupMatch = S['LookupMatch']
export type LookupResponse = S['LookupResponse']
export type ImageInfo = S['ImageInfo']
export type ImageWrite = S['ImageWrite']
export type CreateItem = S['CreateItem']
export type UpdateItem = S['UpdateItem']
export type InventoryWrite = S['InventoryWrite']
export type InviteWrite = S['InviteWrite']
export type RoleWrite = S['RoleWrite']
export type ErrorBody = S['ErrorBody']
export type ErrorDetail = S['ErrorDetail']
export type FieldErrorDto = S['FieldError']
export type AuthResponse = S['AuthResponse']
export type RegisterResponse = S['RegisterResponse']

/** The three auth responses minus the `token` the proxy strips. */
export type AuthResponseNoToken = Omit<AuthResponse, 'token'>
export type RegisterResponseNoToken = Omit<RegisterResponse, 'token'>

/** `list_items` query, exactly as the document declares it. */
export type ListItemsQuery = NonNullable<operations['list_items']['parameters']['query']>
```

### web/api/errors.ts (task 2)

```ts
export const ERROR_CODES = [
  'bad_request', 'unauthorized', 'invalid_credentials', 'forbidden', 'not_found',
  'email_taken', 'tag_taken', 'cycle', 'last_owner', 'not_trashed', 'invite_expired',
  'payload_too_large', 'unsupported_media_type', 'validation_failed', 'timeout',
  'unavailable', 'internal',
] as const
export type ApiErrorCode = (typeof ERROR_CODES)[number]
export type ErrorCode = ApiErrorCode | 'network'

export class ApiError extends Error {
  readonly status: number            // HTTP status; 0 for a transport failure
  readonly code: ErrorCode
  readonly detail: unknown           // `error.details`, verbatim
  readonly requestId: string | null
  readonly retryAfter: number | null // seconds, from Retry-After
  constructor(init: {
    status: number; code: ErrorCode; message: string;
    detail?: unknown; requestId?: string | null; retryAfter?: number | null
  })
  /** `details` as FieldErrorDto[] when code === 'validation_failed', else []. */
  fieldErrors(): FieldErrorDto[]
  /** `details` as a record when it is a plain object, else null. Used by tag_taken / last_owner / not_found. */
  objectDetail(): Record<string, unknown> | null
}

/** Turns any thrown value into an ApiError. Never throws. */
export function toApiError(e: unknown): ApiError
/** Builds an ApiError from a non-2xx openapi-fetch result. */
export function fromResponse(body: unknown, res: Response): ApiError
/** True when a query should be retried: network, timeout, unavailable, internal. */
export function isRetryable(e: ApiError): boolean
```

### web/api/client.ts (task 2)

```ts
import type { paths } from './schema'
import type { FetchResponse } from 'openapi-fetch'

/**
 * openapi-fetch client, `baseUrl: window.location.origin`. **Every path is written in full,
 * exactly as `api/openapi.json` declares it — `api.GET('/api/v1/items')`, never `'/items'`.**
 *
 * The document's `servers` is `[{ url: '/' }]` and its path keys already carry the prefix
 * (`/api/v1/auth/login`), so the generated `paths` type has it too: a prefix-less path is a
 * type error, and a `baseUrl` of `'/api/v1'` would address `/api/v1/api/v1/...`. The base is
 * the origin rather than `''` because openapi-fetch builds a `Request` before it fetches and a
 * relative URL has no base to resolve against there.
 *
 * The sample `useXxx` code in tasks 3–12 predates this and writes the prefix-less form. Add
 * `/api/v1` to every path when copying it; nothing else about those calls changes.
 */
export const api: ReturnType<typeof createClient<paths>>

/**
 * Awaits an openapi-fetch call, returns `data` on 2xx and throws an ApiError otherwise.
 * `T` is inferred; callers never annotate.
 */
export async function unwrap<T, O, M extends `${string}/${string}`>(
  p: Promise<FetchResponse<T, O, M>>,
): Promise<NonNullable<FetchResponse<T, O, M>['data']>>

/** Awaits a 204-returning call; throws an ApiError on non-2xx, resolves to void otherwise. */
export async function unwrapVoid(p: Promise<{ error?: unknown; response: Response }>): Promise<void>

/** The QueryClient every provider uses: retry per isRetryable, mutations never retry. */
export function makeQueryClient(): QueryClient
```

### web/api/queryKeys.ts (task 2)

```ts
export const qk = {
  me: () => ['me'] as const,
  tokens: () => ['tokens'] as const,
  inventories: () => ['inventories'] as const,
  inventory: (inv: string) => ['inventory', inv] as const,
  items: (inv: string, parent: string, q: string) => ['items', inv, parent, q] as const,
  item: (inv: string, id: string) => ['item', inv, id] as const,
  children: (inv: string, id: string) => ['items', inv, id, ''] as const,   // the same key as items()
  trash: (inv: string) => ['trash', inv] as const,
  members: (inv: string) => ['members', inv] as const,
  invites: (inv: string) => ['invites', inv] as const,
  invitePreview: (code: string) => ['invitePreview', code] as const,
  lookup: (inv: string | null, tag: string) => ['lookup', inv ?? '*', tag] as const,
}

/** Every key that a write inside an inventory can invalidate, in one call. */
export function invalidateInventory(qc: QueryClient, inv: string): Promise<void>
```

`children(inv, id)` is deliberately the same tuple `items(inv, id, '')` produces, so invalidating one invalidates the other: the item detail's children strip and the item list at that parent are the same server query.

### web/auth/useSession.ts (task 2)

```ts
/** `GET /me`. `null` means signed out (a 401 resolves, it does not throw). */
export function useSession(): UseQueryResult<UserDto | null, ApiError>

/** Throws to the route guard when signed out; use inside the signed-in shell only. */
export function useUser(): UserDto

export interface SignInInput { email: string; password: string; tokenName: string; remember: boolean }
export function useSignIn(): UseMutationResult<AuthResponseNoToken, ApiError, SignInInput>
export function useSignOut(): UseMutationResult<void, ApiError, void>

/** A default token name from the UA, e.g. "Firefox on Linux". Never empty, at most 100 chars. */
export function defaultTokenName(ua?: string): string
```

### web/api/roles.ts (task 4)

```ts
export const RANK: Record<Role, number> = { viewer: 0, editor: 1, owner: 2 }
export function atLeast(role: Role, min: Role): boolean

export interface Caps {
  /** read the inventory, members, items, images, trash, lookups — every member */
  read: boolean
  /** create, update, move, trash, restore, purge items; set tags; set images — editor+ */
  write: boolean
  /** rename and delete the inventory, change roles, remove members, create and revoke invites — owner */
  admin: boolean
}
export function caps(role: Role): Caps

/** The inventory the current route is scoped to, with its role. Throws outside /inv/$inv. */
export function useInventory(): { inventory: InventorySummary; caps: Caps }
```

### web/api/patch.ts (task 6)

```ts
/** What the item form holds. `image: undefined` means "leave alone", `null` means "remove". */
export interface ItemForm {
  name: string
  description: string
  quantity: number
  tags: string[]
  properties: Record<string, string>
  parentId: string | null
  image: ImageWrite | null | undefined
}

/** The form as it should start for an existing item. `image` is always `undefined` here. */
export function formOf(item: ItemDto): ItemForm

/** Emits only changed keys. `null` only for parent_id and image. Never for the other five. */
export function buildUpdateItem(before: ItemDto, after: ItemForm): UpdateItem

/** The POST body. Omits everything at its documented default; `parent_id` is omitted when null,
    since absent and null both mean the root. */
export function buildCreateItem(form: ItemForm): CreateItem
```

### web/lib (tasks 4, 5, 7, 9, 11)

```ts
// lib/format.ts (task 4) — one formatter for every date in the UI. `Intl` follows the
// reader's locale, so nothing here hard-codes a date order, and a null renders as a word
// rather than as "Invalid Date".
export function formatDateTime(iso: string | null | undefined, fallback?: string): string

// lib/useDebounced.ts (task 5)
export function useDebounced<T>(value: T, ms?: number): T

// lib/useInfiniteItems.ts (task 5)
export interface InfiniteItems {
  items: ItemDto[]
  hasNextPage: boolean
  isFetchingNextPage: boolean
  fetchNextPage: () => void
  status: 'pending' | 'error' | 'success'
  error: ApiError | null
  refetch: () => void
}
export function useInfiniteItems(inv: string, parent: string | undefined, q: string): InfiniteItems

// lib/downscale.ts (task 7)
export const MAX_LONG_SIDE = 2048
export const JPEG_QUALITY = 0.85
export const RETRY_QUALITY = 0.7
export interface Downscaled { blob: Blob; width: number; height: number }
/** Pure arithmetic, exported for the unit test. */
export function targetSize(w: number, h: number, maxLongSide?: number): { width: number; height: number }
export async function downscale(file: Blob, quality?: number, maxLongSide?: number): Promise<Downscaled>

// lib/base64.ts (task 7)
/** The payload of a data URL, without the `data:...;base64,` prefix. */
export function blobToBase64(blob: Blob): Promise<string>

// lib/imageWrite.ts (task 7)
export class ImageTooLargeError extends Error {}
export class ImageUnreadableError extends Error {}
/** Downscales, encodes, guards the size; one q0.7 retry; then throws ImageTooLargeError. */
export async function toImageWrite(file: Blob, maxBodyBytes?: number): Promise<ImageWrite>
export const MAX_BODY_BYTES = 14046549   // TALDRO_MAX_IMAGE_BYTES * 4 / 3 + 65536

// lib/qrcode.ts (task 9)
/** Byte-mode QR, error correction L, the smallest version that fits. Returns an SVG path `d`. */
export function qrSvgPath(text: string): { d: string; size: number }

// lib/qr.ts (task 11)
export interface QrReader { read(video: HTMLVideoElement): Promise<string | null>; stop(): void }
/** BarcodeDetector where present; lazily imports zxing-wasm where not. */
export async function makeQrReader(): Promise<QrReader>
```

### web components (tasks 2, 4, 5, 6, 7, 11)

```tsx
// components/ErrorBanner.tsx (2)
export function ErrorBanner(p: { error: unknown; onRetry?: () => void; className?: string }): JSX.Element | null

// components/FieldErrors.tsx (2)
/** field path -> message, from a validation_failed ApiError. Empty map for anything else. */
export function useFieldErrors(error: unknown): Map<string, string>
export function FieldError(p: { errors: Map<string, string>; field: string }): JSX.Element | null
/** The aria wiring for one input: { 'aria-invalid', 'aria-describedby' }. */
export function fieldAria(errors: Map<string, string>, field: string): Record<string, string | undefined>

// components/Toasts.tsx (2)
export function ToastProvider(p: { children: ReactNode }): JSX.Element
export function useToast(): (message: string, tone?: 'info' | 'error') => void

// components/AppShell.tsx (4)
export function AppShell(p: { children: ReactNode }): JSX.Element

// components/ConfirmDialog.tsx (4)
export function ConfirmDialog(p: {
  open: boolean
  title: string
  body: ReactNode
  /** When set, the confirm button stays disabled until the user types this exactly. */
  confirmWord?: string
  confirmLabel: string
  destructive?: boolean
  busy?: boolean
  error?: unknown
  onConfirm: () => void
  onCancel: () => void
}): JSX.Element

// components/EmptyState.tsx (4)
export function EmptyState(p: { title: string; body?: ReactNode; action?: ReactNode }): JSX.Element

// components/Breadcrumbs.tsx (5)
export function Breadcrumbs(p: { inv: string; path: PathEntry[]; currentName?: string }): JSX.Element

// components/ItemCard.tsx (5)
export function ItemCard(p: { inv: string; item: ItemDto }): JSX.Element

// components/SearchBox.tsx (5)
export function SearchBox(p: { value: string; onChange: (v: string) => void; label?: string }): JSX.Element

// components/TagInput.tsx (6)
export function TagInput(p: {
  tags: string[]; onChange: (tags: string[]) => void
  errors: Map<string, string>; conflict?: { tag: string; itemId: string; inv: string } | null
  onScan?: () => void
}): JSX.Element

// components/PropertiesEditor.tsx (6)
export function PropertiesEditor(p: {
  properties: Record<string, string>
  onChange: (p: Record<string, string>) => void
  errors: Map<string, string>
}): JSX.Element

// components/ItemPicker.tsx (6)
export function ItemPicker(p: {
  open: boolean; inv: string; excludeId?: string
  title: string; onPick: (id: string | null) => void; onCancel: () => void
}): JSX.Element

// components/ImagePicker.tsx (7)
export function ImagePicker(p: {
  current: ImageInfo | null
  onPicked: (w: ImageWrite) => void
  onRemoved: () => void
  disabled?: boolean
}): JSX.Element

// components/Photo.tsx (7)
export function Photo(p: { image: ImageInfo | null; alt: string; size: 'thumb' | 'full' }): JSX.Element

// components/QrScanner.tsx (11)
export function QrScanner(p: { open: boolean; onRead: (text: string) => void; onClose: () => void }): JSX.Element
```

### server/lib.rs (task 1; modules grow in task 2)

```rust
pub mod assets;
pub mod config;
pub mod error;
pub mod proxy;
// task 2 adds: pub mod auth; pub mod csrf; pub mod headers; pub mod session;

/// The build-time version: TALDRO_VERSION if set, else "0.0.0". Mirrors api/src/lib.rs.
pub fn version() -> &'static str;

/// Everything a handler needs. Cheap to clone.
#[derive(Clone)]
pub struct AppState {
    pub cfg: std::sync::Arc<config::Config>,
    pub client: proxy::HttpClient,
    // task 2 adds: pub key: axum_extra::extract::cookie::Key,
}

/// The whole router: /healthz, /api/v1/{*rest}, and the SPA fallback.
pub fn router(state: AppState) -> axum::Router;
```

### server/config.rs (task 1; two fields added in task 2)

```rust
pub const DEFAULT_MAX_BODY_BYTES: usize = 14_046_549; // TALDRO_MAX_IMAGE_BYTES * 4 / 3 + 65536

pub struct Config {
    pub bind: std::net::SocketAddr,   // TALDRO_UI_BIND,             default 0.0.0.0:8080
    pub api_url: String,              // TALDRO_UI_API_URL,          required, origin only, no trailing slash
    pub public_origin: String,        // TALDRO_UI_PUBLIC_ORIGIN,    required, origin only, no trailing slash
    pub max_body_bytes: usize,        // TALDRO_UI_MAX_BODY_BYTES,   default DEFAULT_MAX_BODY_BYTES
    pub log_format: LogFormat,        // TALDRO_UI_LOG_FORMAT,       json | text, default json
    // task 2:
    pub cookie_key: Vec<u8>,          // TALDRO_UI_COOKIE_KEY,       required, base64 of exactly 64 bytes
    pub cookie_ttl_days: i64,         // TALDRO_UI_COOKIE_TTL_DAYS,  default 30, 1..=365
}

pub enum LogFormat { Json, Text }

#[derive(Debug, thiserror::Error)]
pub enum ConfigError { Missing(&'static str), Invalid { var: &'static str, why: String } }

impl Config {
    pub fn from_env() -> Result<Self, ConfigError>;
    /// The exact string the CSRF layer compares Origin against.
    pub fn public_origin(&self) -> &str;
}
```

### server/error.rs (task 1)

```rust
/// Every error this container emits uses the API's own envelope, so the SPA's one
/// normaliser handles a proxy refusal exactly like an API refusal.
pub struct UiError {
    pub status: axum::http::StatusCode,
    pub code: &'static str,     // one of the API's 17 codes
    pub message: String,
}

impl UiError {
    pub fn forbidden(message: impl Into<String>) -> Self;      // 403 forbidden
    pub fn bad_gateway() -> Self;                              // 503 unavailable, Retry-After: 1
    pub fn payload_too_large() -> Self;                        // 413 payload_too_large
    pub fn not_found() -> Self;                                // 404 not_found
}

impl axum::response::IntoResponse for UiError {
    /// {"error":{"code":…,"message":…,"details":null,"request_id":"ui-<uuid-ish>"}}
    fn into_response(self) -> axum::response::Response;
}
```

### server/proxy.rs (task 1; bearer injection in task 2)

```rust
pub type HttpClient = hyper_util::client::legacy::Client<
    hyper_util::client::legacy::connect::HttpConnector,
    axum::body::Body,
>;

pub fn make_client() -> HttpClient;

/// Hop-by-hop headers stripped in both directions, lowercase, sorted.
pub const HOP_BY_HOP: [&str; 8] = [
    "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
    "te", "trailer", "transfer-encoding", "upgrade",
];

/// Builds the upstream URI by concatenation. NEVER parses the path.
pub fn upstream_uri(api_url: &str, req_uri: &axum::http::Uri) -> Result<axum::http::Uri, UiError>;

/// The one proxy handler. Task 2 wraps it so a sealed cookie becomes an Authorization header.
pub async fn proxy(
    state: axum::extract::State<AppState>,
    req: axum::extract::Request,
) -> Result<axum::response::Response, UiError>;

/// Task 2: the same forward with an explicit bearer. `token: None` forwards none.
pub async fn forward(
    state: &AppState,
    req: axum::extract::Request,
    token: Option<&str>,
) -> Result<axum::response::Response, UiError>;
```

### server/session.rs (task 2)

```rust
pub const COOKIE_NAME: &str = "__Host-taldro_session";

#[derive(serde::Serialize, serde::Deserialize)]
pub struct Session { pub token: String, pub issued_at: i64 }

/// Seals into the jar. `ttl = None` produces a session cookie (no Max-Age).
pub fn seal(jar: PrivateCookieJar, s: &Session, ttl: Option<time::Duration>) -> PrivateCookieJar;

/// Unseals and checks `issued_at` against `ttl_days`. `None` on absent, tampered or expired.
pub fn unseal(jar: &PrivateCookieJar, now: i64, ttl_days: i64) -> Option<Session>;

/// Removes the cookie with the same attributes it was set with.
pub fn clear(jar: PrivateCookieJar) -> PrivateCookieJar;

pub fn now_unix() -> i64;
```

### server/csrf.rs, headers.rs, auth.rs, assets.rs (task 2)

```rust
// csrf.rs
/// Deny-by-default on every non-GET/HEAD. Runs before anything is forwarded.
pub async fn require_origin(
    state: axum::extract::State<AppState>,
    req: axum::extract::Request,
    next: axum::middleware::Next,
) -> axum::response::Response;

// headers.rs
pub const CSP: &str = "default-src 'self'; script-src 'self'; style-src 'self'; \
img-src 'self' data:; connect-src 'self'; worker-src 'self' blob:; font-src 'self'; \
media-src 'none'; frame-ancestors 'none'; base-uri 'none'; object-src 'none'; form-action 'self'";
pub async fn security_headers(req: axum::extract::Request, next: axum::middleware::Next)
    -> axum::response::Response;

// auth.rs
/// POST /api/v1/auth/login and /auth/register: forwards, lifts `token`, seals the cookie,
/// returns the upstream body minus `token`. `?remember=0` is stripped and makes it a session cookie.
pub async fn auth_exchange(
    state: axum::extract::State<AppState>,
    jar: PrivateCookieJar,
    req: axum::extract::Request,
) -> Result<axum::response::Response, UiError>;

/// POST /api/v1/auth/logout: forwards with the bearer, then clears the cookie regardless.
pub async fn logout(
    state: axum::extract::State<AppState>,
    jar: PrivateCookieJar,
    req: axum::extract::Request,
) -> Result<axum::response::Response, UiError>;

// assets.rs
#[derive(rust_embed::Embed)]
#[folder = "../web/dist"]
pub struct Assets;

/// /assets/* immutable; index.html no-cache; extensionless misses fall back to index.html;
/// a miss with an extension is a 404.
pub async fn serve(uri: axum::http::Uri) -> axum::response::Response;
```

### mise tasks (tasks 1 and 2)

| Task | What |
|---|---|
| `ui` | Run `taldro-ui` locally on `127.0.0.1:8091` against the API on `127.0.0.1:8090` (1) |
| `ui:client` | `scripts/ui-client.sh generate` (2) |
| `ui:client:check` | `scripts/ui-client.sh check` (2) |
| `ui:web` | `cd ui/web && npm ci && npm run build` (2) |
| `ui:lint` | `cd ui/web && npm run lint && npm run typecheck`, then `cd ui/server && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo deny --config ../../deny.toml check` (1 for the Rust half, 2 for the web half) |
| `ui:test` | `cd ui/web && npm run test`, then `cd ui/server && cargo nextest run` (1, 2) |
| `ui:check` | The whole CI job in order: client check → web lint, typecheck, test, build → cargo fmt, clippy, deny, nextest. Joins `tasks.check.depends`. (1, extended 2) |

## Plan defects found before task 1

Recorded here because they contradict the architecture decision this plan implements, and every task file that would have acted on them is corrected.

1. **~~`ci.yml` has no `changes` job and no path filters.~~ Corrected: it does, and the decision was right — it was just early.** This entry is kept rather than deleted, because the timeline is the useful part.

   **What was checked, and when.** At `7fd6a42` on 2026-09-12, `.github/workflows/ci.yml` declared `pr-title`, `workflows`, `api`, `api-fuzz`, `chart` and `app` with no `if:` filter of any kind, and `grep -rn 'dorny\|paths-filter\|changes' .github/workflows/` found nothing. That was true at that commit. The decision's instruction — "the `changes` job gains a `ui` output" and "fix the confirmed pre-existing defect: the `app` filter is `^app/` only, so a change to `api/openapi.json` alone does not run the `app` job" — described a file that did not exist yet, so it was recorded here as unactionable.

   **What landed while this plan was being written.** #54 added the `changes` job: it diffs the pull request, gates `api`, `api-fuzz`, `chart` and `app` on its outputs, answers "run it" unless certain an area is untouched, runs everything on a push to `main`, and turns every area back on when anything shared changes (`.github/`, `.mise.toml`, `mise.lock`, `lefthook.yml`). #56 fixed it to diff from the merge base (`A...B`) rather than the base tip, which had been reporting the reverse of everything merged meanwhile. #58 widens the `app` filter to `^app/|^api/openapi\.json$`.

   **The `app`-filter defect was real.** As of #54 the `app` job — which runs `scripts/app-client.sh check`, the only gate proving the committed 53-file Kotlin client still matches `api/openapi.json` — was gated on `^app/` alone. An api-only change could therefore edit the document, skip the job, and merge green with a stale client. That is exactly the defect the architecture decision named. It is fixed in #58 and is **not** this plan's to fix.

   **Resolution.** Task 1 adds `ui` to the `changes` job's outputs and gates the `ui` job on it, in the style the merged file already uses. The lesson stands unchanged: verify against the tree rather than assuming, and record the commit you verified at — that is what made this discrepancy explainable in one reading rather than an argument.
2. **The SOPS secrets live at `clusters/main-ha/secrets/`, not `clusters/main-ha/apps/secrets/`.** The delivery spec names the latter; the real files are `~/Sync/code/k8s/clusters/main-ha/secrets/taldro-{staging,prod}-secrets.yaml`, each holding `POSTGRES_PASSWORD` and `DATABASE_URL`. Task 2 uses the real path.
3. **`chart` in `build.yml` does not gate on a second image today.** It is `needs: image`. Task 1 changes it to `needs: [image, ui-image]`, which is the whole reason both images can share one `appVersion`: without it a chart could be published naming a tag the UI image does not have.
4. **`release.yml` has no APK job of its own** — it calls the reusable `.github/workflows/apk.yml`. The UI image leg therefore lands inside `release.yml`'s existing `publish` job (task 12), beside the API image build, not in a new reusable workflow.
5. **The API container mounts a writable `/tmp` emptyDir and `chart-lint.sh` asserts it.** The UI container must **not**: it writes nothing. The lint's `mountPath: /tmp` assertion is anchored to `$env.deployment.yaml` (the API's own render, via `--show-only`), so it keeps passing unchanged — but a copy-paste of the API Deployment into `ui-deployment.yaml` would add a volume the design says does not exist. Task 1 writes the UI Deployment from scratch.
