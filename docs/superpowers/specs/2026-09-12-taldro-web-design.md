# taldro web design

Date: 2026-09-12
Status: approved for planning (synthesised from four judged proposals, three
judges and a synthesis; the architecture is settled)
Component: `ui/` (`ui/web`, `ui/server`)
Assumes: the API design of 2026-09-10 (section 6 permissions, 7 endpoints, 8
representations, 9 item semantics, 10 limits, 11 errors, 12 configuration) and
the delivery design of 2026-09-10 (sections 1 repository, 3 CI, 6
environments). Where this document names a path, field or error code, it is the
one in those documents; `api/openapi.json` is the authority on request and
response field names, and the generated `ui/web/src/api/schema.d.ts` is that
document in TypeScript. Paths are written without the `/api/v1` prefix, as in
the API design, except where the prefix is the subject.

## 1. Purpose and scope

taldro's web surface is the whole API in a browser. The Android app is a
scanner with an inventory attached; the web UI is the other half — the surface
for the work that wants a keyboard, a big screen and a mouse: naming and
describing things, editing properties, curating the tree, managing members and
invites, emptying the trash, and looking at photographs of your own shelves.
It runs on a phone browser too, and it takes photos there.

The requirement is coverage, stated by the author twice: *"All the api can do
needs to able to be done via the android app"* and the same for web, and *"I
wanna create pictures and safe it."* So **all 34 operations of
`api/openapi.json` are reachable from a UI control**, section 9 maps each one
to the control that reaches it, and no operation is deferred to curl.

The UI is a React/TypeScript single-page application built with Vite, served by
a small Rust container that also reverse-proxies the API same-origin. The
browser never sees a bearer token: the proxy holds it in an AEAD-sealed
httpOnly cookie and writes the `Authorization` header itself. Because the proxy
injects auth, an authenticated image is a plain `<img src>`.

v1 covers: sign in, registration through an invite, and the three-state invite
flow; several inventories with switching, creation, rename and delete; the item
tree with breadcrumb navigation, search and keyset pagination; item detail with
tags, properties, quantity, move, one photo, and trash; trash with restore,
purge and empty; members with role changes and removal; invites with creation,
revocation and a scannable link; account with display name, password, account
deletion and active sessions; tag lookup scoped and cross-inventory, by camera
QR or by typing.

Non-goals for v1:

- Offline use, service workers, installability, push notifications. The page
  needs the network and fails visibly.
- Server-side rendering, hydration, meta-framework, streaming HTML. The bundle
  is static; there is no Node process in production.
- NFC. `NDEFReader` exists only on Android Chrome behind a flag and a permission
  prompt; the tag surface is QR plus a typed tag field.
- More than one image per item; cropping, annotation, galleries, EXIF display.
- Typed properties, property templates, per-key UI. Properties are string pairs.
- Bulk selection and bulk edit; drag-and-drop tree reorganisation. Moves are one
  item at a time through a picker.
- Sorting the item list on the server. The keyset orders by id and the API
  offers no sort key; the UI sorts the loaded pages client-side and says so.
- Localisation beyond English; printing; CSV or JSON export.
- Any change to `api/`. The API crate is not touched by this design, and the UI
  container has no compile-time coupling to it.
- Seeing the API's `/docs`, `/metrics`, `/healthz`, `/readyz` or `/openapi.json`
  on the UI host. The proxy carries `/api/v1/**` and nothing else.

## 2. Stack

| Concern | Choice | Version |
|---|---|---|
| SPA language | TypeScript, `strict`, `noUncheckedIndexedAccess` | 5.9 |
| UI library | React, `StrictMode` on | 19.2 |
| Bundler | Vite, `build.target: es2022` | 7.1 |
| Routing | TanStack Router (file-free, code-defined, typed search params) | 1.133 |
| Server cache | TanStack Query (`@tanstack/react-query`, `useInfiniteQuery`) | 5.90 |
| API types | `openapi-typescript` → `src/api/schema.d.ts`, committed | 7.9 |
| API client | `openapi-fetch` (~2 KB, types-only binding to the same document) | 0.14 |
| QR fallback | `zxing-wasm` (`readBarcodes`), loaded lazily when `BarcodeDetector` is absent | 2.3 |
| Styling | CSS modules, hand-written; no framework, no CSS-in-JS | — |
| SPA tests | Vitest + `@testing-library/react` + MSW, `jsdom` | vitest 3.2, MSW 2.12 |
| Browser smoke | Playwright, behind `UI_E2E=1`, not in the default CI job | 1.56 |
| Lint | ESLint 9 flat config + `typescript-eslint`, Prettier | eslint 9.38 |
| Node | already pinned in `.mise.toml` `[tools]` | 22.23.2 |
| Server language | Rust, edition 2024, own workspace under `ui/server` | 1.94 |
| Server HTTP | axum, `axum-extra` with `cookie-private`, hyper + hyper-util legacy client | axum 0.8 |
| Server embed | `rust-embed` over `../web/dist` | 8.7 |
| Server tests | `cargo nextest`, upstream faked with `wiremock` | nextest 0.9.143 |

Rationale for the choices that had real alternatives:

- **A separate SPA over reusing `app/shared`.** Verified on 2026-09-12:
  `app/shared/src/commonMain` holds one repository, one view model and two
  screens. 32 of the 34 operations are unwritten on every surface, so "write it
  once" and "write it twice" are today the same 32 operations — and only one of
  the two paths also puts a usable page on staging this month. A Compose
  wasmJs or Kotlin/JS target additionally welds a multi-GB link step onto the
  single Gradle invocation that already carries a 40-minute timeout on a
  `maxRunners: 1` scale set. This design touches neither `app/` nor `api/src/`.
- **A Rust container over nginx-unprivileged.** `nginx-unprivileged` at uid
  65532 with `readOnlyRootFilesystem: true` plus the stock envsubst entrypoint
  is unverified here and introduces a base-image family outside the repo's
  distroless precedent — which is precisely what `scripts/chart-lint.sh`'s
  `readOnlyRootFilesystem` and `runAsUser: 65532` assertions would then be
  testing against. A Rust binary in `gcr.io/distroless/cc-debian12:nonroot`
  with the bundle embedded needs no `/tmp`, no `/var/cache`, no conf.d
  emptyDir, no pid redirection and no template substitution.
- **A reverse proxy over a static file server plus CORS.** Three reasons, all
  verified in the source. (1) `error_finalizer` in `api/src/error.rs` rebuilds
  every error response with a deliberate one-header allowlist, so a `CorsLayer`
  below it silently strips `Access-Control-Allow-Origin` from every 4xx and the
  browser surfaces real 401/404/422 responses as opaque network failures.
  (2) `Authorization` is not a CORS-simple header, so every authenticated
  request would pay a preflight. (3) `x-request-id`, `etag` and `retry-after`
  would each need `Access-Control-Expose-Headers`. Same-origin needs none of
  it, and the API stays untouched — `tower-http` is compiled without the `cors`
  feature.
- **Server-rendered HTML from Rust (askama), rejected.** It is the only
  proposal with a mechanism to stall the Android app: it requires turning
  `api/Cargo.toml` into a workspace and extracting the DTOs out of
  `items/model.rs`, `inventories/model.rs`, `auth/dto.rs` and `error.rs` purely
  to serve the UI, where a `utoipa::ToSchema` regression changes
  `api/openapi.json` and breaks the committed 53-file Kotlin client. It also
  decodes images server-side — roughly 48 MB of RGBA per 12 MP photo, with
  `capacity::Budget` living in the API crate and not reusable — on cluster
  nodes already at 71–91 % memory. This design does that work in the browser
  for free. Its container discipline is kept wholesale; only its rendering
  layer is rejected.
- **`openapi-typescript` + `openapi-fetch` over a full generated client.** The
  generated artefact is one `.d.ts` file: reviewable in a diff, zero generated
  runtime, and the freshness check is a `diff` exactly like
  `scripts/app-client.sh check`. A generated runtime client would be thousands
  of committed lines for a fetch wrapper.
- **Hand-written CSS modules over a framework.** Fifteen screens of forms,
  lists and one grid. A utility framework's play CDN is a second origin the CSP
  would have to admit; a compiled one is a second build step for the same
  result.

Versions are pinned in `ui/web/package.json` and `ui/server/Cargo.toml`;
Renovate moves them. No state manager beyond TanStack Query, no form library,
no icon package (inline SVG), no date library (`Intl.DateTimeFormat`).

## 3. Architecture

### 3.1 Two halves under one path filter

```
ui/
  server/          the container: embedded bundle + same-origin API proxy
  web/             the SPA
```

`ui/server` is a Cargo package `taldro-ui` with its own `[workspace]` — it is
deliberately **not** a member of `api/`'s workspace, so `cargo build` in `api/`
never sees it and a change here cannot change `api/openapi.json`. It has no
dependency on the API crate and knows exactly two things about the API: that
its routes live under `/api/v1`, and that three auth responses carry a `token`
field. Everything else it forwards without looking.

`ui/web` is the SPA. Its only contract with the API is `api/openapi.json`,
turned into `ui/web/src/api/schema.d.ts` by `scripts/ui-client.sh generate` and
committed. `scripts/ui-client.sh check` regenerates into a temp directory and
diffs — a literal sibling of `scripts/app-client.sh` — and runs in both the CI
`ui` job and the Docker build, so a drifted `schema.d.ts` cannot be released.

### 3.2 Request paths

```
browser                    ui pod (taldro-ui)                  api pod
   |                              |                               |
   |  GET /inv/x/items            |                               |
   |----------------------------->| assets.rs: index.html         |
   |<-----------------------------| (SPA route, client-side)      |
   |                              |                               |
   |  GET /assets/index-a1b2.js   |                               |
   |----------------------------->| assets.rs: immutable, ETag    |
   |<-----------------------------|                               |
   |                              |                               |
   |  GET /api/v1/me              |                               |
   | Cookie: __Host-taldro_sess.. |                               |
   |----------------------------->| session.rs unseal             |
   |                              | proxy.rs + Authorization: ---->|
   |                              |<------------------------------|
   |<-----------------------------| streamed back verbatim        |
   |                              |                               |
   |  <img src="/api/v1/inventories/x/items/y/image?size=thumb&v=..."
   |----------------------------->| same path: bearer injected -->|
   |<-----------------------------| 200 or 304 with ETag          |
```

There is no `/session` endpoint and no bootstrap payload. The SPA boots by
calling `GET /me`; a 401 means signed out. One less surface to get wrong.

### 3.3 The proxy contract

This is the whole of it. No business logic lives in the UI container.

1. **Every method under `/api/v1/`.** Unseal `__Host-taldro_session`; if present,
   **overwrite** `Authorization: Bearer <token>` — never merge, so page script
   cannot smuggle its own; if absent, forward with no `Authorization` at all
   and let the API answer 401. Forward `uri.path_and_query()` byte-for-byte and
   never re-parse it: a tag may contain `%2F`, `%23` or `%25` and
   re-serialising a parsed path changes it. Stream request and response bodies.
   Relay `ETag`, `If-None-Match`, `If-Modified-Since`, `Cache-Control`,
   `Retry-After`, `Content-Type`, `Content-Length`, `Last-Modified` and
   `x-request-id` untouched, and pass 304 through as a 304. Strip hop-by-hop
   headers (`Connection`, `Keep-Alive`, `Proxy-*`, `TE`, `Trailer`,
   `Transfer-Encoding`, `Upgrade`) in both directions. Never compress
   `image/*`. The request body limit is `TALDRO_UI_MAX_BODY_BYTES`, defaulting
   to `10485760 * 4 / 3 + 65536 = 14046549` — the API's own limit on the two
   image routes, so the API stays authoritative and the proxy refuses only what
   the API would have refused anyway.
2. **CSRF, deny-by-default.** For any method other than `GET` or `HEAD` under
   `/api/v1/`, require an `Origin` header that is present and **exactly equal**
   to `TALDRO_UI_PUBLIC_ORIGIN`. Otherwise 403 `forbidden`, in the API's own
   error envelope, before anything is forwarded. One layer, not a per-route
   annotation, so there is no route to forget.
3. **`POST /api/v1/auth/login` and `POST /api/v1/auth/register`.** Forward
   without a cookie. Buffer the (small, 16 KiB-capped) JSON response; on 2xx,
   lift `token` out of it, seal `{token, issued_at}` into `__Host-taldro_session`, and
   return the upstream body **minus the `token` field**, with the upstream
   status. Non-2xx passes through untouched and sets no cookie.
4. **`POST /api/v1/auth/logout`.** Forward with the bearer, then clear the
   cookie regardless of what upstream answered — a logout that cannot reach the
   API must still sign the browser out.
5. **Everything else.** Serve the embedded bundle. `/assets/*` is
   content-hashed by Vite → `Cache-Control: public, max-age=31536000,
   immutable`; `/index.html` and `/` → `no-cache`; a path with no asset and no
   extension falls back to `index.html` so client-side deep links work; a path
   with an extension and no asset is a 404. `GET /healthz` → `200 ok` for the
   probes, and it is the UI's own, not the API's.
6. **Response headers on every reply** (section 5.4).

### 3.4 Development

`vite.config.ts` proxies `/api` to the local `taldro-ui` on `127.0.0.1:8091`,
which proxies to the API on `127.0.0.1:8090` (the port CLAUDE.md fixes). Origin
and cookie semantics are therefore identical in development and production —
the dev server is same-origin with the proxy, the proxy is the only thing that
holds a token, and `TALDRO_UI_PUBLIC_ORIGIN=http://localhost:5173` makes the
CSRF check bite locally too rather than being a production-only surprise.

## 4. Routes and screens

Paths are the browser's; API paths are in section 9. Every screen is
URL-addressable and restores on reload. TanStack Router's typed search params
carry list state, so a filtered, paginated, three-levels-deep item view is a
bookmark.

| Route | Screen | Auth | Notes |
|---|---|---|---|
| `/` | — | any | Redirects to `/inventories`, or to `/signin` on 401 |
| `/signin` | SignIn | signed out | Email, password, "stay signed in", token name defaulting to the browser and platform |
| `/register` | Register | signed out | Email, password, display name, invite code (prefilled from `?invite=`) |
| `/invite/$code` | Invite | either | Three states: anonymous preview, sign-in branch, register branch; accepts when signed in |
| `/inventories` | Inventories | signed in | Cards with name, role, item count; "New inventory" |
| `/inv/$inv` | Inventory overview | member | Name, role, counts, links to items, trash, members, invites |
| `/inv/$inv/settings` | Inventory settings | member | Rename (owner only, hidden for viewer and editor per section 8); Delete behind a type-the-name confirm (owner only) |
| `/inv/$inv/items` | Items | member | `?parent=`, `?q=`, breadcrumb trail, infinite grid |
| `/inv/$inv/items/new` | Item create | editor+ | `?parent=` preselects the destination |
| `/inv/$inv/items/$id` | Item detail | member | Fields, tags, properties, photo, children, move, trash |
| `/inv/$inv/trash` | Trash | member | Restore, delete forever, empty trash |
| `/inv/$inv/members` | Members | member | Role select and Remove are owner-only |
| `/inv/$inv/invites` | Invites | owner | Create, revoke, copyable link with a QR |
| `/inv/$inv/lookup` | Scoped lookup | member | Camera QR or typed tag; finds trashed items |
| `/scan` | Cross-inventory lookup | signed in | Camera QR or typed tag across every membership |
| `/account` | Account | signed in | Display name, change password, danger zone |
| `/account/tokens` | Sessions | signed in | Active tokens, `current` badge, revoke |

### 4.1 The shell

Two shells, chosen by the boot query (`GET /me`):

- **Signed out.** A centred card on a plain ground. Only `/signin`,
  `/register` and `/invite/$code` render here; anything else redirects to
  `/signin` carrying `?next=` so the deep link survives the sign-in.
- **Signed in.** A header with the taldro wordmark, an inventory switcher
  (a `<select>`-shaped button opening a listbox of `GET /inventories`), a nav
  row (Items · Trash · Members · Invites · Lookup, filtered by role), and an
  account menu (Account · Sessions · Sign out). Below it, `<main id="main">`.
  A single toast region, `role="status"` `aria-live="polite"`, sits at the
  bottom; fatal errors render as a banner inside `<main>` with `role="alert"`.

The switcher writes the chosen inventory into the URL, not into storage: there
is no "active inventory" concept on the web, because every inventory-scoped
route already carries `$inv`. The last-visited inventory id is kept in
`localStorage` purely to answer "where should `/` go" and is validated against
`GET /inventories` before it is used.

### 4.2 Items

The item list is a responsive grid of cards: thumbnail (or a placeholder
glyph), name, quantity when it is not 1, child count when it is not 0, and the
first two tags. The header carries the breadcrumb trail, a search box, a
`parent` toggle (This level / Everything), and a sort control whose label says
**"sorts the loaded pages"** — the API's keyset orders by id and offers no sort
key, so sorting more than what has been fetched would be a lie.

Pagination is `useInfiniteQuery` over `limit=100` plus `cursor`, driven by an
`IntersectionObserver` sentinel below the grid; a "Load more" button is
rendered beside it and is the keyboard path, because an observer that only
fires on scroll is unreachable without a pointer.

`?parent=` is `root`, an item uuid, or absent. Absent is the API's "every live
item, flat" and is what the Everything toggle selects; `root` is the tree's top
level and is the default. The breadcrumb comes from the level item's `path`
(`GET /items/{id}` carries it), so a deep link renders a full trail without
walking parents.

### 4.3 Item detail

One page, not a modal: fields are edited in place and saved by an explicit
**Save**, which sends the tri-state patch of section 6. Below the fields:

- **Tags** — chips with a remove ×, an add field, and a **Scan** button that
  opens the camera and appends what it reads. A tag the API refuses with 409
  `tag_taken` renders the holder from `details.item_id` as a link.
- **Properties** — a two-column key/value editor with per-row remove and an add
  row. Keys and values are strings; the editor enforces nothing the API does
  not (1–64 key, 0–4096 value, at most 100) and shows the server's message when
  it does.
- **Photo** — one `<img>`; **Replace** and **Remove**; capture from the camera
  on a phone (section 7).
- **Children** — the first page of `?parent=<id>`, with a link into the list.
- **Move** — a picker dialog listing candidate parents, plus an explicit **Move
  to root** which is the only control that sends `parent_id: null`.
- **Move to trash** — a type-the-name confirm.

`tags` and `properties` are replaced wholesale by `PATCH` (API section 9), so
the editor always sends the complete array or object it is holding, and the page
re-fetches the item after every write rather than trusting the response to be
the whole truth — in practice, `staleTime: 0` on `qk.item()` plus invalidation
of that key by every mutation that touches the item.

### 4.4 Lookup

`/inv/$inv/lookup` and `/scan` share one component. It offers, in this order:
a **manual tag field** that is always present and always focused first; a
**Scan** button that starts the camera. Camera decoding uses `BarcodeDetector`
where the browser has it (Chrome, Edge, Android WebView) and lazily imports
`zxing-wasm` where it does not (Firefox, Safari). The camera is never started
without a click, so the permission prompt is always the answer to a deliberate
action.

The scoped lookup returns trashed items with `deleted_at` set and offers
**Restore**; a miss is a 404, rendered as "no item carries this tag in this
inventory" with a link to the cross-inventory lookup. The cross-inventory
lookup returns 200 with an empty `matches` array on a miss — that is not an
error and is rendered as "no match", with each match showing the inventory it
belongs to.

Tags go through `encodeURIComponent` on the way into the path. Section 11 of
the plan proves on live staging that a tag containing `/`, `#` and `%`
survives Traefik → proxy → API intact.

## 5. Session, cookie and CSRF

### 5.1 Why the token is not in the page

The API's `tal_` bearer never expires, has no refresh and no revocation the
client itself controls (only `DELETE /me/tokens/{id}`, from the account
screen). A token in `sessionStorage` or `localStorage` is readable by any
script the page ever runs, and an exfiltrated one is a permanent credential.
Holding it in an httpOnly cookie the proxy unseals turns an XSS on
`ui.taldro.com` from *permanent credential theft* into *request forgery while
the tab is open* — still bad, bounded instead of forever.

### 5.2 The cookie

| Property | Value |
|---|---|
| Name | `__Host-taldro_session` — the prefix is browser-enforced: a cookie of this name is only stored when the `Set-Cookie` is `Secure`, is `Path=/` and carries **no** `Domain`, so no sibling host under the registrable domain can plant one |
| Content | `PrivateCookieJar` (AES-256-GCM-SIV via `axum-extra`'s `cookie-private`) over `{"token": "tal_…", "issued_at": <unix seconds>}` |
| Key | `TALDRO_UI_COOKIE_KEY`, base64 of 64 random bytes, per environment, from the SOPS secret |
| Flags | `HttpOnly; Secure; SameSite=Strict; Path=/` |
| Max-Age | `TALDRO_UI_COOKIE_TTL_DAYS` × 86400, default 30 days |
| Session variant | `POST /auth/login?remember=0` (or `register`) omits `Max-Age`, producing a tab-lifetime cookie. The query parameter is stripped before the request is forwarded. |

`issued_at` is checked on every unseal against `cookie_ttl_days`, so the
server-side TTL holds even if a client replays a cookie whose `Max-Age` it
ignored. The AEAD also makes the cookie unforgeable and unreadable: page script
cannot read it (`HttpOnly`), and a stolen ciphertext is useless without the
key. Rotating `TALDRO_UI_COOKIE_KEY` signs everyone out — but it revokes
nothing: the sealed payload is a raw `tal_` bearer and the API never expires
one, so whoever holds the key *and* a captured cookie still has a working token
after the rotation. Containing a key compromise takes two steps: rotate, then
have each user sign in again (a fresh token) and change their password, because
`POST /me/password` is the only call that deletes a user's other tokens.

`SameSite=Strict` is safe here in a way it would not be for server-rendered
HTML: an invite link pasted into a chat app lands on a static, unauthenticated
shell, the SPA boots, and every subsequent API call is a same-site `fetch` from
the loaded page — which carries the cookie. Nothing depends on a cookie
arriving with a cross-site top-level navigation.

### 5.3 CSRF

Deny-by-default `Origin` equality on every non-GET, non-HEAD request under
`/api/v1/` (section 3.3 rule 2). Why this is sufficient, and why it is better
than a token here:

- A cross-site HTML `<form>` can send `POST` with
  `application/x-www-form-urlencoded`, `multipart/form-data` or `text/plain`
  and **cannot** set `Origin` to a foreign value — the browser sets it to the
  attacker's origin, which fails equality.
- A cross-site `fetch` with `Content-Type: application/json` or a custom header
  triggers a CORS preflight, which the proxy answers with 403 (it never
  emits `Access-Control-Allow-Origin`), so the real request is never sent.
- `PATCH` and `DELETE` are not form-reachable at all.
- A per-session CSRF token would need to be minted, delivered, stored, rotated
  and attached — and a single route that forgets to attach it is a hole. The
  `Origin` check is one middleware layer above the whole prefix; there is
  nothing to forget.

`SameSite=Strict` is the second, independent layer. The 403 body is the API's
own envelope with `code: "forbidden"` so the SPA's error normaliser handles it
like any other, and the `message` names the failure ("request origin not
allowed") so a misconfigured `TALDRO_UI_PUBLIC_ORIGIN` is diagnosable from the
network panel.

### 5.4 Response headers

Every response the UI container emits, asset or proxied:

```
Content-Security-Policy: default-src 'self'; script-src 'self'; style-src 'self';
  img-src 'self' data:; connect-src 'self'; worker-src 'self' blob:;
  font-src 'self'; media-src 'none'; frame-ancestors 'none'; base-uri 'none';
  object-src 'none'; form-action 'self'
X-Content-Type-Options: nosniff
Referrer-Policy: no-referrer
Permissions-Policy: camera=(self), geolocation=(), microphone=(), payment=()
Cross-Origin-Opener-Policy: same-origin
```

Two deliberate tightenings against the architecture's draft:

- **`img-src` excludes `blob:`.** The design's central image simplification is
  that there are no object URLs (section 7). Removing `blob:` from `img-src`
  makes the CSP enforce that property rather than merely document it: a
  reintroduced `URL.createObjectURL` in an `<img>` fails visibly in development
  instead of shipping a leak. `data:` stays, because the upload preview is the
  data URL the upload body is built from anyway.
- **`form-action 'self'` and `media-src 'none'`** are added; nothing posts a
  form off-origin and nothing plays media. `worker-src` keeps `blob:` because
  Vite's worker plugin may emit one.

HSTS is **not** set by the UI container. Traefik terminates TLS and owns
`Strict-Transport-Security` for the whole cluster; a second, differently
configured header from an origin server is how a wrong `max-age` reaches a
browser that then cannot be told otherwise.

### 5.5 The sign-out path

**Sign out** calls `POST /auth/logout` through the proxy, which forwards the
bearer (revoking the token server-side) and then clears the cookie
unconditionally. The SPA clears the entire TanStack Query cache and navigates
to `/signin`. A 401 received on any other request also clears the cache and
redirects, carrying `?next=` — but it does **not** call logout, because the
token is already gone.

## 6. Error handling

### 6.1 Normalisation

Every failure becomes one `ApiError`:

```ts
class ApiError extends Error {
  readonly status: number                    // HTTP status, 0 for a transport failure
  readonly code: ErrorCode                   // the API's `error.code`, or 'network'
  readonly detail: unknown                   // the API's `error.details`, verbatim
  readonly requestId: string | null          // the API's `error.request_id`
  readonly retryAfter: number | null         // seconds, from Retry-After, on 503
}
```

`ErrorCode` is the 17 values of API section 11 plus `'network'`:
`bad_request`, `unauthorized`, `invalid_credentials`, `forbidden`,
`not_found`, `email_taken`, `tag_taken`, `cycle`, `last_owner`, `not_trashed`,
`invite_expired`, `payload_too_large`, `unsupported_media_type`,
`validation_failed`, `timeout`, `unavailable`, `internal`.

**Every branch in the UI is on `error.code`, never on `error.status`.** 409
alone covers `email_taken`, `tag_taken`, `cycle`, `last_owner` and
`not_trashed`, which want five different sentences and three different
recovery affordances. `invite_expired` is a **410**, not a 409 — branching on
status would miss it.

### 6.2 Where each code surfaces

| Code | Handling |
|---|---|
| `validation_failed` | `details` is a `FieldError[]`; each entry binds to the input whose name equals `field`, including `tags[i]` and `properties.<key>`. Unbound entries render in the form-level banner. |
| `tag_taken` | Inline on the tag input; `details.item_id` becomes a link to the holding item, `details.tag` names the tag |
| `cycle` | Inline in the move picker: "that would put the item inside itself" |
| `last_owner` | Inline on the member row or the leave button; when `details` carries ids they render as links |
| `not_trashed` | The trash list is stale — invalidate `qk.trash(inv)` and re-render, with a one-line toast |
| `email_taken` | Inline on the register email field, with a link to `/signin` |
| `invite_expired` | Full-page state on `/invite/$code`: "this invite is no longer valid" |
| `not_found` | Route-level: the screen renders an empty state naming `details.resource`. On an inventory 404, redirect to `/inventories` with a reason line — membership can be removed under you. |
| `unauthorized` | Global: clear the cache, redirect to `/signin?next=<here>` |
| `forbidden` | Global banner and a logged warning. Section 8 hides unavailable actions, so a 403 is a bug signal, not a normal outcome. |
| `payload_too_large` | Only reachable on an image write. The picker re-encodes once at quality 0.7 and retries; a second 413 is a readable refusal (section 7). |
| `unsupported_media_type` | "that file is not a JPEG or PNG the server will take" — unreachable through the picker, which always re-encodes to JPEG |
| `timeout` (408) | Global banner with **Retry** |
| `unavailable` (503) | Global banner with a countdown from `Retry-After`; TanStack Query retries GETs automatically after that delay, mutations never |
| `internal` (500) | Global banner, **Retry**, and the `request_id` shown prominently — that is the string the author greps the logs for |
| `network` | Global banner, **Retry** |

`request_id` is rendered on every error surface, small and selectable. It is
the only thing that ties a user-visible failure to `x-request-id` in the pod
log.

### 6.3 Retry policy

TanStack Query: queries retry twice with exponential backoff on `network`,
`timeout`, `internal` and `unavailable` (honouring `Retry-After` when present),
and **never** on any 4xx. Mutations never retry automatically — every mutation
in this UI is non-idempotent or has a visible undo path, and a silent retry of
`POST /items` creates two items. The one exception is the single image-size
retry of section 7, which is an explicit re-encode, not a replay.

## 7. The image pipeline

The constraints, from API sections 9 and 10: at most `TALDRO_MAX_IMAGE_BYTES`
(10 MiB) decoded, JPEG or PNG only (WebP is sniffed and refused with 415), at
most 8 000 000 pixels (413), and a JSON body limit of
`TALDRO_MAX_IMAGE_BYTES * 4 / 3 + 65536` on the two image routes. A modern
phone photo is 12 MP and 3–6 MB: it would 413 on pixels before it ever reached
the byte limit, and an iPhone HEIC would 415.

So the browser does the work, and the cluster does none:

```
<input type="file" accept="image/jpeg,image/png,image/*" capture="environment">
        |
        v
  downscale.worker.ts  (a module Worker; falls back to the main thread)
        |
        |  createImageBitmap(file)              decode, EXIF-oriented by the browser
        |  OffscreenCanvas(w, h)                long side clamped to 2048
        |  ctx.drawImage(bitmap, 0, 0, w, h)
        |  convertToBlob({ type: 'image/jpeg', quality: 0.85 })
        v
  Blob (JPEG, <= 2048 x 2048 = 4.2 MP, typically 200-600 KB)
        |
        |  FileReader.readAsDataURL  ->  "data:image/jpeg;base64,AAAA..."
        |  split once on ','          ->  the base64 payload
        v
  { base64, mime: "image/jpeg" }  ->  ImageWrite
```

This satisfies all three API constraints at once by construction:

- Output is at most 2048 × 2048 = 4 194 304 pixels, comfortably under the
  8 000 000 cap, so the pixel 413 is unreachable.
- Output is always a JPEG this code produced, so the WebP/HEIC 415 is
  unreachable.
- Output is typically 200–600 KB, far under the byte limit; a pre-flight guard
  compares `base64.length` against `maxBodyBytes` before sending and, if it is
  over, re-encodes once at quality 0.7 and then refuses with a readable
  message. The refusal matters: the API's `close_on_unread_body` behaviour
  turns a rejected oversized body into an opaque `TypeError` in `fetch`, so
  hitting it is strictly worse than not sending.

`OffscreenCanvas` and `createImageBitmap` in a worker are absent on older
Safari; the fallback is a main-thread `<canvas>` plus `canvas.toBlob`, same
parameters, same output. `createImageBitmap` throwing (a HEIC Safari declined
to transcode) is caught and reported as "this browser could not read that
image — set the camera to Most Compatible, or choose a JPEG", because there is
no recovery from the page.

`FileReader.readAsDataURL`, **not** `btoa` over a `Uint8Array`: `btoa` on a
binary string is O(n) string concatenation over megabytes and throws on
characters above U+00FF if the buffer is mishandled. `FileReader` is the
browser's own, native, and gives a string the split of which is the exact
standard base64 the API wants.

### 7.1 Display

Because the proxy injects `Authorization` on every `/api/v1/**` request, and
`ImageInfo.url` and `ImageInfo.thumb_url` are already root-relative
`/api/v1/...` paths, an authenticated image is:

```tsx
<img src={item.image.thumb_url} alt={item.name} loading="lazy" decoding="async"
     width={256} height={256} />
```

No `fetch`, no `Blob`, no `URL.createObjectURL`, no revoke, no refcount, no LRU,
no `useEffect` cleanup, no `StrictMode` double-invoke hazard. The browser's own
HTTP cache handles it, the API's `ETag` plus `Cache-Control: private,
max-age=31536000, immutable` makes a revisit a 304 or a memory-cache hit, and
the `?v=<nanos>` buster on `ImageInfo.url` makes a replaced photo a new URL.
On a 100-item grid this is the single largest simplification in the design, and
it costs one line in the proxy.

The upload preview is the `data:` URL the body was built from, so even the
optimistic pre-save state creates no object URL. Section 5.4's CSP enforces it.

## 8. Roles and visibility

The API's matrix (API section 6) is encoded once, in `src/api/roles.ts`:

```
viewer < editor < owner
viewer  read inventory, members, items, images, trash, lookups
editor  + create, update, move, trash, restore, purge items; set tags; set images
owner   + rename and delete the inventory, change roles, remove members,
          create and revoke invites
```

The role comes from `InventorySummary.role` on `GET /inventories/{inv}` and is
put in a context by the `/inv/$inv` route. **Unavailable actions are hidden,
not disabled.** A disabled control advertises a capability and then refuses it;
a hidden one leaves a viewer's screen honest. The consequence is that 403
`forbidden` is unreachable by design, so receiving one is logged as a bug
signal (section 6.2).

Two things are visible to everyone regardless of role: **Leave this inventory**
(any member may leave, subject to the `last_owner` 409) and the whole of
`/account`, which is per-user and not per-inventory.

## 9. Operation coverage

All 34 operations of `api/openapi.json`, each with the control that reaches it.
Paths omit `/api/v1`. "Task" is the plan task that delivers the control.

| # | operationId | Method, path | Route | UI control | Task |
|---|---|---|---|---|---|
| 1 | `login` | POST `/auth/login` | `/signin` | **Sign in** button on the sign-in form | 2 |
| 2 | `logout` | POST `/auth/logout` | any | **Sign out** in the header account menu | 2 |
| 3 | `me` | GET `/me` | any | Boot query behind every route guard; also the `/account` form's initial values | 2 |
| 4 | `register` | POST `/auth/register` | `/register` | **Create account** button | 3 |
| 5 | `preview_invite` | GET `/invites/{code}` | `/invite/$code` | Loaded on arrival, anonymously, to render "join *Kitchen* as *editor*" | 3 |
| 6 | `accept_invite` | POST `/invites/{code}/accept` | `/invite/$code` | **Join this inventory** button (signed-in state) | 3 |
| 7 | `list_inventories` | GET `/inventories` | `/inventories`, header | The inventory cards, and the header switcher's listbox | 4 |
| 8 | `create_inventory` | POST `/inventories` | `/inventories` | **New inventory** form | 4 |
| 9 | `get_inventory` | GET `/inventories/{inv}` | `/inv/$inv/*` | Route loader for every inventory-scoped screen; source of the role | 4 |
| 10 | `update_inventory` | PATCH `/inventories/{inv}` | `/inv/$inv/settings` | **Rename** form (owner only) | 4 |
| 11 | `delete_inventory` | DELETE `/inventories/{inv}` | `/inv/$inv/settings` | **Delete this inventory**, behind a type-the-name confirm (owner only) | 4 |
| 12 | `list_items` | GET `/inventories/{inv}/items` | `/inv/$inv/items` | The grid: `parent`, `q`, `limit`, `cursor`; also the item detail children strip and the move picker | 5 |
| 13 | `create_item` | POST `/inventories/{inv}/items` | `/inv/$inv/items/new` | **Create item** button | 6 |
| 14 | `get_item` | GET `/inventories/{inv}/items/{id}` | `/inv/$inv/items/$id` | Route loader; also the breadcrumb's source (`path`) | 6 |
| 15 | `update_item` | PATCH `/inventories/{inv}/items/{id}` | `/inv/$inv/items/$id` | **Save**, the tag chips, the properties editor, **Move**, **Move to root**, **Remove photo** | 6 |
| 16 | `delete_item` | DELETE `/inventories/{inv}/items/{id}` | `/inv/$inv/items/$id` | **Move to trash**, behind a type-the-name confirm | 6 |
| 17 | `get_image` | GET `/inventories/{inv}/items/{id}/image` | grid, detail | `<img src={image.thumb_url}>` on cards, `<img src={image.url}>` on the detail hero — the proxy injects the bearer | 7 |
| 18 | `list_trash` | GET `/inventories/{inv}/trash` | `/inv/$inv/trash` | The trash table | 8 |
| 19 | `restore_item` | POST `/inventories/{inv}/items/{id}/restore` | `/inv/$inv/trash`, `/inv/$inv/lookup` | **Restore** on a trash row, and on a lookup hit whose `deleted_at` is set | 8 |
| 20 | `purge_item` | DELETE `/inventories/{inv}/trash/{id}` | `/inv/$inv/trash` | **Delete forever** on a trash row, behind a confirm | 8 |
| 21 | `purge_all` | DELETE `/inventories/{inv}/trash` | `/inv/$inv/trash` | **Empty trash**, behind a type-the-word confirm | 8 |
| 22 | `list_members` | GET `/inventories/{inv}/members` | `/inv/$inv/members` | The member table | 9 |
| 23 | `update_member` | PATCH `/inventories/{inv}/members/{user}` | `/inv/$inv/members` | The per-row role `<select>` (owner only) | 9 |
| 24 | `remove_member` | DELETE `/inventories/{inv}/members/{user}` | `/inv/$inv/members` | **Remove** on a member row (owner only); **Leave this inventory** on your own row (anyone) | 9 |
| 25 | `list_invites` | GET `/inventories/{inv}/invites` | `/inv/$inv/invites` | The invite table | 9 |
| 26 | `create_invite` | POST `/inventories/{inv}/invites` | `/inv/$inv/invites` | **Create invite** form: role, `expires_in_hours` (1–8760 or never), `max_uses` (1–1000 or unlimited) | 9 |
| 27 | `revoke_invite` | DELETE `/inventories/{inv}/invites/{id}` | `/inv/$inv/invites` | **Revoke** on an invite row | 9 |
| 28 | `update_me` | PATCH `/me` | `/account` | **Save** on the display-name form | 10 |
| 29 | `change_password` | POST `/me/password` | `/account` | **Change password** form | 10 |
| 30 | `delete_me` | DELETE `/me` | `/account` | **Delete my account**, danger zone, password confirm | 10 |
| 31 | `list_tokens` | GET `/me/tokens` | `/account/tokens` | The sessions table | 10 |
| 32 | `revoke_token` | DELETE `/me/tokens/{id}` | `/account/tokens` | **Revoke** on a token row; an extra confirm on the `current` row, which signs this browser out | 10 |
| 33 | `lookup_in_inventory` | GET `/inventories/{inv}/lookup/{tag}` | `/inv/$inv/lookup` | The scoped lookup: camera QR or typed tag | 11 |
| 34 | `lookup_everywhere` | GET `/lookup/{tag}` | `/scan` | The cross-inventory lookup: camera QR or typed tag | 11 |

Thirty-four rows, thirty-four operations, no omissions. Task 12 re-walks this
table against live staging with the network log as evidence.

## 10. The tri-state patch

`UpdateItem` distinguishes three things per field and the UI must too:

| Field | absent | value | `null` |
|---|---|---|---|
| `name`, `description`, `quantity`, `tags`, `properties` | leave alone | set | **422** |
| `parent_id` | leave alone | move under that item | move to root |
| `image` | leave alone | replace | remove |

`src/api/patch.ts` therefore **builds by omission**: it diffs the form against
the loaded item and emits only the keys that changed. `null` is emitted for
exactly two fields — `parent_id`, when the user chose *Move to root*, and
`image`, when the user chose *Remove photo* — and for nothing else, ever. A
Vitest case stringifies every body the builder can produce across a matrix of
before/after pairs and asserts that `null` never appears for the five forbidden
keys. TypeScript alone cannot enforce this: `schema.d.ts` types those five as
optional-but-not-nullable, which stops a literal `null`, but not a
`someMaybeNull` variable widened along the way.

`tags` and `properties` are wholesale replacements, so the patch builder emits
the complete array or object whenever it differs by content — a tag removed
means the full remaining array is sent, not a delta.

## 11. Accessibility and responsive behaviour

**Keyboard.** Every interactive element is a real `<button>`, `<a>`,
`<input>`, `<select>` or `<textarea>`; there are no `div`s with click handlers.
A skip link (`Skip to content` → `#main`) is the first focusable node. Focus is
moved to the `<h1>` of the new screen on route change and announced through a
visually hidden `role="status"` region, because an SPA navigation does not move
focus by itself. `:focus-visible` renders a 2 px outline at 2 px offset in the
accent colour everywhere; no rule ever sets `outline: none` without a
replacement.

**Dialogs.** Every confirm and picker is a native `<dialog>` opened with
`showModal()`, which gives the focus trap, the inert backdrop, `Escape` to
close and the correct `aria-modal` semantics from the platform rather than from
300 lines of hand-rolled focus management.

**Forms.** Every input has a `<label for>`. Errors bind with
`aria-describedby` to a message node and set `aria-invalid="true"`; the
form-level banner is `role="alert"`. Destructive confirms require typing an
exact word or name, so no destructive action is one stray `Enter` away.

**Images.** `alt` is the item name; decorative glyphs are `alt=""` and
`aria-hidden`. The grid reserves the thumbnail box with `aspect-ratio: 1` and
explicit `width`/`height` so the layout does not shift as images arrive.

**Colour and motion.** Contrast is at least 4.5:1 for text and 3:1 for UI
boundaries, checked per token. Dark mode follows `prefers-color-scheme` with a
three-state override (system / light / dark) stored in `localStorage`. Every
transition is wrapped in `@media (prefers-reduced-motion: no-preference)`.
Status is never carried by colour alone — the trashed state is a word and an
icon as well as a tint.

**Live regions.** One `role="status" aria-live="polite"` region for toasts and
route announcements; `role="alert"` for errors. Never more than one of each, so
announcements do not interleave.

**Responsive.** Mobile-first, three breakpoints and no more:

| Width | Layout |
|---|---|
| < 640 px | One column. The header nav collapses into a `<details>` disclosure. The item grid is `repeat(auto-fill, minmax(140px, 1fr))`. Tables become stacked definition rows with the column name as a `::before` label. Touch targets are at least 44 × 44 px. |
| 640–1023 px | Two-column forms where the pair fits; the grid is `minmax(180px, 1fr)`. |
| ≥ 1024 px | The header nav is a row; content is capped at 72 rem and centred; the item detail runs photo and fields side by side. |

No horizontal scroll at any width; the only `overflow-x: auto` containers are
the wide tables above 640 px. Typography is `clamp()`-scaled between the ends
and never below 16 px for body text, so iOS Safari does not zoom a focused
input.

## 12. Delivery

### 12.1 Container

`deploy/Dockerfile.ui`, repo-root context, buildable standalone from a clean
checkout — not a packager for a CI artefact. Four stages: `npm ci` in its own
cacheable layer; the web build, which runs `scripts/ui-client.sh check` first
so a drifted `schema.d.ts` fails the image build; a cargo-chef planner and
builder; and `gcr.io/distroless/cc-debian12:nonroot`, uid 65532, with the
bundle already inside the binary via `rust-embed`. Bases are digest-pinned, the
same way `deploy/Dockerfile` pins them. Image ≈ 35 MB; runtime RSS 15–25 MB
while streaming.

`#[folder = "../web/dist"]` resolves relative to `CARGO_MANIFEST_DIR`, so the
identical path works at `ui/server` locally and at `/app` in the image — the
web stage's `dist` is copied to `/web/dist` for exactly that reason. Nothing is
written at runtime, so `readOnlyRootFilesystem: true` holds with **no** volume
at all, not even `/tmp` — unlike the API container, which mounts one.

`.dockerignore` currently reads `*`, `!api/`, `api/target/`, `!deploy/Dockerfile`,
which makes `ui/` invisible to the build context. It gains `!ui/`,
`ui/web/node_modules/`, `ui/web/dist/`, `ui/server/target/` and
`!deploy/Dockerfile.ui`.

### 12.2 Chart

One chart, a second workload. No second chart, no third ArgoCD Application, no
new namespace, no new pull secret. release-please bumps one version across the
crate, the chart and the APK, and both image pipelines pass `--app-version`
with the exact tag they pushed, so both images share a tag for free and a
rollback stays one `targetRevision` edit that moves them together.

- `_helpers.tpl` gains `taldro.ui.fullname` (`<fullname>-ui` →
  `taldro-staging-ui`), `taldro.ui.selectorLabels` (same `name` and `instance`,
  `component: ui`), `taldro.ui.labels` and `taldro.ui.imageTag`.
  `taldro.selectorLabels` is **not** touched, so every existing selector and
  the VictoriaMetrics `component =~ api` scrape keep matching exactly what they
  match today — and the UI Service is correctly not scraped.
- `ui-ingress.yaml` is its own object. `ingress.yaml` hardcodes
  `name: {{ include "taldro.fullname" $ }}` as every backend, so a host
  appended to `ingress.hosts` would route to the API.
- `networkpolicy.yaml` grows a **fourth** policy, `<fullname>-ui`: ingress from
  the Traefik namespace on the UI port; egress to kube-dns and to the API pod
  on `taldro.httpPort` only, so the UI pod cannot reach the internet at all.
  And the existing `-api` policy's `ingress.from` list gains a `podSelector`
  for the UI pod **as a separate list entry** — a sibling key under one entry
  is an AND, and getting it wrong means the namespace default-deny drops
  ui → api and every page 502s.
- `values.yaml` gains a `ui:` block with **`enabled: false` by default**. This
  is load-bearing: `taldro-prod` runs `targetRevision: ">=0.1.0 <1.0.0"` with
  `prune: true, selfHeal: true` and adopts the next released chart unattended,
  so the released chart must render byte-identically to today's until prod's
  own values turn the UI on.
- `deploy/helm/examples/{staging,prod}.yaml` gain the matching `ui:` block.
  These files are `chart-lint.sh`'s only input; without them the lint would
  validate a shape the cluster never runs.

`scripts/chart-lint.sh` asserts the current single-workload shape in about a
dozen places and fails the moment a second Deployment appears. It gains:
`ui-deployment ui-service ui-ingress` in `ANCHORED`; per-environment assertions
for the Service and Deployment named `taldro-<env>-ui`, the UI host rule with
dots escaped, the UI Ingress backend, and `readOnlyRootFilesystem: true` plus
`runAsUser: 65532` at indent 12 on the UI container; the NetworkPolicy count
raised from 3 to 4; an assertion that the UI podSelector peer exists inside the
`-api` policy; and the most valuable new check — render both environments with
`--set ui.enabled=false` and diff against a committed golden, proving the chart
is still exactly today's API-only chart whenever the flag is off. No UI
template may embed `.Chart.Name`, or the existing `taldro` vs `taldro-staging`
byte-identical rename proof breaks.

### 12.3 Configuration

| Variable | Default | Meaning |
|---|---|---|
| `TALDRO_UI_BIND` | `0.0.0.0:8080` | Listen address |
| `TALDRO_UI_API_URL` | required | Upstream origin, e.g. `http://taldro-staging` (the in-cluster API Service) |
| `TALDRO_UI_PUBLIC_ORIGIN` | required | The exact origin the browser sees, e.g. `https://staging.ui.taldro.com`. The CSRF equality check compares against this. |
| `TALDRO_UI_COOKIE_KEY` | required | base64 of 64 random bytes; the AEAD key |
| `TALDRO_UI_COOKIE_TTL_DAYS` | `30` | Session lifetime |
| `TALDRO_UI_MAX_BODY_BYTES` | `14046549` | `TALDRO_MAX_IMAGE_BYTES * 4 / 3 + 65536` |
| `TALDRO_UI_LOG_FORMAT` | `json` | `json` or `text` |
| `RUST_LOG` | `info` | tracing filter |

The binary refuses to start when `TALDRO_UI_API_URL`,
`TALDRO_UI_PUBLIC_ORIGIN` or `TALDRO_UI_COOKIE_KEY` is missing, when the key is
not 64 bytes of base64, or when the public origin carries a path or a trailing
slash — all four are silent-misbehaviour failures otherwise.

### 12.4 CI

**`ci.yml`** gains one `ui` job, gated the way `api`, `api-fuzz`, `chart` and
`app` are: `needs: changes` plus `if: needs.changes.outputs.ui == 'true'`, with
the `changes` job growing a `ui` output filtered on
`^(ui/|api/openapi\.json$|scripts/ui-client\.sh$|deploy/Dockerfile\.ui$)`.
`api/openapi.json` is on that list for the same reason it is on the `app` one:
the `ui` job runs `scripts/ui-client.sh check`, the only gate proving the
committed `schema.d.ts` still matches the document. The chart's `ui-*.yaml`
templates are deliberately **not** on it — they are gated by the existing
`chart` filter, and no Rust or npm test can fail on a YAML edit.
`runs-on: arc-runner-taldro`, `timeout-minutes: 25`. **One** job, not two,
because `maxRunners: 1` means jobs serialise anyway and a single checkout is
strictly cheaper. Order matters: the web build must precede the cargo build,
because `rust-embed` reads `ui/web/dist` at compile time. Steps: checkout →
`actions/setup-node` 22 → `npm ci` → `scripts/ui-client.sh check` →
`npm run lint && npm run typecheck && npm run test && npm run build` →
`dtolnay/rust-toolchain` 1.94 → `Swatinem/rust-cache` with
`workspaces: ui/server` → apt `build-essential pkg-config` (the runner image
ships no C toolchain) → `cargo fmt --check` → `cargo clippy --all-targets -- -D
warnings` → `cargo deny --config ../../deny.toml check` → `cargo nextest run`.
Roughly 5–6 minutes warm. It never invokes Gradle, so it cannot contend for the
`app` job's Gradle file lock.

**`build.yml`** gains a `ui-image` job beside `image`, under the identical
three-part trust gate (`conclusion == 'success' && head_repository.full_name ==
github.repository && event == 'push'`), `file: deploy/Dockerfile.ui`, tag
`sha-${HEAD_SHA::7}` — the **same** tag as the API, which is what lets one
chart `appVersion` drive both images — `build-args: TALDRO_VERSION=<tag>`,
`cache-from/to: type=gha,scope=taldro-ui` (its own scope, so an api-only merge
is a full cache hit costing ~40 s), `provenance: false`. `chart` becomes
`needs: [image, ui-image]` so no chart is published naming a tag one of the two
images does not have.

**`release.yml`**'s `publish` job builds and pushes
`ghcr.io/schaurian/taldro-ui:vX.Y.Z` before `helm package`, with a smoke step
mirroring the existing one: `docker run --rm "$UI_IMAGE:$TAG" --version | grep
-Fqx "taldro-ui $TAG"`, then run the container and `curl -f` `/` and `/healthz`
and assert the `Content-Security-Policy` header is present.

**`.mise.toml`** gains `ui:client`, `ui:client:check`, `ui:web`, `ui:lint`,
`ui:test`, `ui:check` (the whole job, in order) and `ui` (run locally on
`127.0.0.1:8091` against the API on `127.0.0.1:8090`). `ui:check` joins
`tasks.check.depends`. No new `[tools]` entry: node 22.23.2 is already pinned.

**`lefthook.yml`** gains a pre-push `ui-client-fresh` job on
`{api/openapi.json,ui/web/**}`.

**`renovate.json`** gains a packageRule grouping npm minor and patch into one
PR, mirroring the existing "rust crates" rule. `ui/server/Cargo.toml` is picked
up by the existing cargo manager; npm activates automatically on
`ui/web/package.json`.

### 12.5 ArgoCD, DNS and TLS

No new Application, no `kustomization.yaml` entry, no namespace change. Both
`~/Sync/code/k8s/clusters/main-ha/apps/taldro-{staging,prod}/application.yaml`
gain a `ui:` block inside their existing raw `values:` string. Raw on purpose:
`scripts/ci/check-helm-values-render.py` skips these (private registry), which
makes `chart-lint.sh` the **only** gate — and is why its extension in 12.2 is a
safety net rather than polish. Staging turns the UI on in task 1; prod's block
lands with `enabled: true` only in task 12, after all 34 operations are
verified on staging.

DNS and certificates need no work. `k8s/dns/records.tf` already defines
`a_ui`/`aaaa_ui` and `a_staging_ui`/`aaaa_staging_ui` at `138.199.129.202` and
`2a01:4f8:c01e:b58::1`, with the comment *"reserved for the web UI; nothing
listens there yet"*, and all four rrsets are applied. Certificates need only
`cert-manager.io/cluster-issuer: letsencrypt-prod` and a `tls:` entry
(`taldro-staging-ui-tls`, `taldro-prod-ui-tls`); the issuer solves DNS-01
through the Hetzner webhook, so there is no HTTP-01 reachability requirement.

End state:

| | staging | prod |
|---|---|---|
| API host | `staging.api.taldro.com` | `api.taldro.com` |
| UI host | `staging.ui.taldro.com` | `ui.taldro.com` |
| Namespace | `taldro-staging` | `taldro-prod` |
| Chart | `taldro-staging`, `>=0.0.0-0` | `taldro`, `>=0.1.0 <1.0.0` |

The Android app keeps talking to `api.taldro.com` and is unaffected by all of
this.

### 12.6 Secrets

One genuinely new key, `TALDRO_UI_COOKIE_KEY` — base64 of 64 random bytes, one
per environment — added to the existing SOPS files
`~/Sync/code/k8s/clusters/main-ha/secrets/taldro-{staging,prod}-secrets.yaml`
(which today carry `POSTGRES_PASSWORD` and `DATABASE_URL`) and stored in the
Bitwarden "AI Access" collection. The UI Deployment reads it with a
`secretKeyRef` against the same `existingSecret` the API uses. No other new
secret: `ghcr-pull` is an account-wide `read:packages` PAT and already covers
`ghcr.io/schaurian/taldro-ui`.

k8up needs nothing — the UI pod is stateless and mounts no volume.

## 13. Testing strategy

**`ui/web` unit (Vitest, jsdom).** The logic worth testing is the logic that is
easy to get silently wrong:

- `api/patch.ts` — the omission matrix, and the assertion that `null` never
  appears for `name`, `description`, `quantity`, `tags` or `properties` across
  every producible body.
- `api/errors.ts` — one recorded body per code of API section 11 (17 of them),
  plus a transport failure, plus a 503 with `Retry-After`, plus a body that is
  not JSON at all.
- `api/roles.ts` — the full 3 × 3 capability matrix.
- `lib/downscale.ts` — the dimension arithmetic (long side clamped, aspect
  preserved, an already-small image untouched) against a stubbed
  `createImageBitmap`/`OffscreenCanvas`.
- `lib/base64.ts` — a data URL with a `;base64,` marker, one without, and one
  whose payload itself contains a comma.
- Screens, through `@testing-library/react` over MSW handlers typed off
  `schema.d.ts`, asserting: a viewer sees no mutating control; a
  `validation_failed` binds to the right input including `tags[1]` and
  `properties.colour`; a `tag_taken` renders the holder link.

**`ui/server` (cargo nextest, wiremock upstream).** The proxy's whole contract:
bearer injection and overwrite; no cookie means no `Authorization`;
`path_and_query` byte-for-byte with `%2F`, `%23`, `%25` in a tag; ETag and 304
relay; hop-by-hop stripping; the body limit; `image/*` never compressed. The
session's seal/unseal round trip, a tampered ciphertext, an expired
`issued_at`, and the `?remember=0` variant. CSRF: a POST with no `Origin`, with
a wrong `Origin`, and with the right one — the first two answering 403 before
wiremock records any request at all, which is the assertion that matters. Auth:
`token` lifted out of the response body and a cookie set; a 401 login setting
none; logout clearing the cookie even when upstream 500s. Assets: the immutable
header on a hashed name, `no-cache` on `index.html`, the deep-link fallback,
and a 404 for `/nope.js`.

**Browser smoke (Playwright).** One flow — sign in → create an item with a
photo → find it by tag — behind `UI_E2E=1`, run on the developer machine
against staging. Not in the default CI job: a browser download on a
`maxRunners: 1` scale set buys little over the MSW tests and costs minutes on
every PR.

**Staging verification.** Every task's gate ends on `staging.ui.taldro.com`
with a real account, and task 12 is a written audit of all 34 operations with
the request log as evidence.

## 14. Verification items

Things that must be observed rather than reasoned about. Each names the task
that settles it.

1. **Traefik and `%2F`.** The proxy forwards `uri.path_and_query()` verbatim,
   but Traefik's own percent-encoding normalisation cannot be verified from a
   workstation. Task 11 sends a tag containing `/`, `#` and `%` end to end on
   live staging. If it does not survive, the fallback is written out in that
   task: carry the tag as a query parameter on the browser → proxy hop and have
   the proxy rebuild the path segment — a contained change, but it must be
   settled by the live test, not assumed.
2. **HEIC from iOS Safari.** The pipeline assumes `createImageBitmap` can
   decode whatever the file input hands over. Safari usually transcodes HEIC
   for form uploads, but not on every version or through every share path. Task
   12 checks a real iPhone; the failure path is already implemented (section 7)
   and names the camera setting that fixes it.
3. **Streaming, not buffering, at a 128 Mi limit.** Task 12 pushes a 10 MiB
   body through the proxy and watches the pod's RSS. If it tracks the body, the
   proxy is buffering somewhere it should not.
4. **`ui.enabled=false` renders today's chart byte-for-byte.** Task 1's
   `chart-lint.sh` golden. The whole safety of prod's unattended `>=0.1.0
   <1.0.0` adoption rests on it.
5. **The `ui` filter skips nothing it should run.** `ci.yml` gained a `changes`
   job after this design was drafted (#54, merge-base fix #56, `app` widening
   #58 — the plan's README records the timeline), so the `ui` job is gated on a
   `ui` output rather than running unconditionally. The filter is conservative
   by construction, like its siblings, but conservative is not the same as
   correct: on the first few pull requests that touch only one of `ui/web`,
   `ui/server`, `api/openapi.json` and `deploy/Dockerfile.ui`, confirm from the
   run list that the `ui` job actually ran. A filter that silently skips the
   one job proving `schema.d.ts` is fresh reproduces exactly the `app`-filter
   defect it was written to avoid.
6. **`Permissions-Policy: camera=(self)` does not break the camera.** The
   lookup screen calls `getUserMedia` from the top-level document, which
   `self` permits; task 11 confirms it on a real phone, because a
   Permissions-Policy refusal surfaces as a generic `NotAllowedError`
   indistinguishable from a denied prompt.

## 15. Decisions log

| Decision | Chosen | Rejected |
|---|---|---|
| Surface | A React/TypeScript SPA in `ui/web` | Compose Multiplatform wasmJs on `app/shared` (28–46 days, no intermediate working state, an 8–12 MB canvas bundle with no incremental fallback); Kotlin/JS with kotlin-wrappers (a ~20-file refactor of the module Android is being built out of, on unverified wrapper compatibility) |
| Container | A Rust `taldro-ui` binary, cargo-chef → distroless/cc, uid 65532, read-only rootfs, bundle embedded with `rust-embed` | nginx-unprivileged (unverified at uid 65532 with a read-only rootfs; a fourth base-image family); serving the SPA from the API container's `ServeDir` (couples every UI tweak to an API rebuild, and puts node in the Rust image's build graph) |
| Rendering | Client-side only | askama server-rendered HTML (needs the API's DTOs extracted into a workspace, which can break the committed Kotlin client; decodes images server-side on nodes at 71–91 % memory; ~25 templates behind a `cargo build` loop) |
| Auth transport | AEAD-sealed httpOnly cookie swapped for `Authorization` by the proxy | The `tal_` bearer in `sessionStorage` (a never-expiring credential readable by any script) |
| Cross-origin | Same-origin reverse proxy of `/api/v1/**` | CORS on the API (`error_finalizer`'s header allowlist strips `Access-Control-Allow-Origin` from every 4xx; a preflight on every authenticated request; `Access-Control-Expose-Headers` for three headers) |
| CSRF | Deny-by-default `Origin` equality on every non-GET under `/api/v1/`, plus `SameSite=Strict` | A per-session CSRF token (one unannotated route is a hole); `SameSite=Lax` alone |
| Images | `<img src={thumb_url}>`, bearer injected by the proxy | A fetch-to-blob loader with a refcounted object-URL LRU (~150 lines that look right and leak under `StrictMode`) |
| CSP `img-src` | `'self' data:` — no `blob:` | `'self' blob: data:` (would permit the object-URL bug class the design exists to delete) |
| HSTS | Not set by the UI container | A second `Strict-Transport-Security` beside Traefik's |
| Image resizing | In the browser: `createImageBitmap` → `OffscreenCanvas` → JPEG q85, long side ≤ 2048 | Server-side decode (48 MB of RGBA per 12 MP photo; `capacity::Budget` is not reusable from a second crate) |
| base64 | `FileReader.readAsDataURL` then split on `,` | `btoa` over a `Uint8Array` (O(n) concatenation, and throws above U+00FF when mishandled) |
| Session boot | `GET /me`; a 401 means signed out | A `/session` endpoint on the proxy; a bootstrap payload injected into `index.html` |
| Session TTL | 30 days, with "stay signed in" on by default; unchecking sends `?remember=0` for a tab-lifetime cookie | A fixed non-expiring cookie (the API token never expires, so the cookie is the only expiry the web has) |
| Types | `openapi-typescript` → one committed `schema.d.ts`, `openapi-fetch` at runtime | A full generated runtime client (thousands of committed lines for a fetch wrapper); hand-written DTOs |
| Freshness | `scripts/ui-client.sh check` in CI **and** in the Docker build | Generating at build time only (the anti-precedent of "declare the target, stub it, keep it out of the gate") |
| Chart | One chart, a second workload, `ui.enabled: false` by default plus a byte-identical golden | A second chart (two more Applications, two more kustomization entries, a duplicated rename trick, its own rollback runbook — justified only by a different release cadence, which contradicts the single-version rule) |
| Image tag | The same `sha-*` / `vX.Y.Z` tag as the API, one `appVersion` driving both | A retag-when-unchanged shortcut in `build.yml` (the separate gha cache scope already makes an api-only merge ~40 s) |
| CI shape | One `ui` job, web build before cargo build | Two jobs (they serialise anyway at `maxRunners: 1`, and pay two checkouts) |
| Sorting | Client-side over loaded pages, labelled as such | Pretending the list is fully sorted (the keyset orders by id and the API has no sort key) |
| Role gating | Unavailable actions hidden, so 403 is unreachable and a received one is a bug signal | Disabled controls (advertise a capability, then refuse it) |
| Error branching | On `error.code`, always | On HTTP status (409 alone covers five distinct codes; `invite_expired` is a 410) |
| Dialogs | Native `<dialog>` + `showModal()` | A hand-rolled focus trap |
| Scanning | QR via `BarcodeDetector`, `zxing-wasm` fallback, manual tag field always present | Web NFC (`NDEFReader` is Android-Chrome-only behind a flag) |
| Metrics | None on the UI pod in v1; the VictoriaMetrics scrape keeps `component =~ api` | Widening the scrape to `api|ui` now (there is no `/metrics` to scrape) |
</content>
</invoke>
