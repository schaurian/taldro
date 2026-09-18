# taldro Web — AI slice 1: draft an item from its photo — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give the web SPA the first AI capability: a photo picked for a **new** item drafts that item through `POST /api/v1/inventories/{inv}/ai/draft`, the form fills with every drafted field marked "drafted", editing a field clears its mark, saving is the confirmation, nothing is saved unsaid — with a per-browser switch on the account page, the privacy copy beside it, the free-drafts counter beside the action, one failure line for every failure, and *nothing at all* on screen when the server reports `ai.drafts: false`.

**Architecture:** One new directory `ui/web/src/ai/` owns everything about AI on the web: the copy (`copy.ts` — every user-visible string in one module, so the Android lane can be diffed against it line by line), the per-browser preference (`prefs.ts`, `localStorage` behind try/catch and `useSyncExternalStore`), the two queries and the one mutation (`useAi.ts`), the pure draft→form reducer (`draftState.ts`), and the two surfaces (`AiSettings.tsx` on the account page, `PhotoDraft.tsx` under the photo picker on the new-item form). The server capability is *not* AI-specific and lives with the rest of the API layer as `src/api/useServerInfo.ts`, because `GET /api/v1/server` also carries `registration` and `email`; it is consumed nowhere today and this plan is what starts consuming it. `NewPage` gains no logic of its own: it holds one `DraftState` (form + marks + suggested tags) and calls three pure functions on it. `ImagePicker` and `Photo` are not touched — the draft is kicked off from `NewPage`'s existing `onPicked` callback, so the `data:`-URL preview and the ban on `URL.createObjectURL` are untouched by construction. `ui/server` gains exactly one change: its single upstream timeout becomes configurable and its default rises above the API's own request timeout, because a 25 s provider call behind a slow mobile upload would otherwise be turned into a 504 by the proxy before the API could answer its own 502.

**Tech Stack:** TypeScript 5.9 (`strict`, `noUncheckedIndexedAccess`, `exactOptionalPropertyTypes`, `verbatimModuleSyntax`); React 19.2 (`useSyncExternalStore`); `@mantine/core` 8.3.18 (`Switch`, `Button`, `Group`, `Paper`, `Stack`, `Text`, `Title` — no new package, no icon library); `@tanstack/react-query` 5.90.12; `@tanstack/react-router` 1.133.15; `openapi-fetch` 0.14.1 over the generated `ui/web/src/api/schema.d.ts`; Vitest 3.2.4 + `@testing-library/react` 16.3.0 + `@testing-library/user-event` 14.6.1 + `@testing-library/jest-dom` 6.9.1 + MSW 2.12.4 on jsdom; Playwright (not a dependency — `PLAYWRIGHT_MODULE` points at a checkout that has it, exactly as `ui/web/scripts/brand-screenshots.mjs` does). Rust 1.94 edition 2024 for `ui/server`: axum 0.8, tokio 1, wiremock 0.6 in dev.

**Spec:** `docs/superpowers/specs/2026-09-17-ai-first-release-design.md` (sections *Goals*, *Autofill from photo*, *Privacy copy*, *Testing*) over `docs/superpowers/specs/2026-09-12-taldro-web-design.md` (the web UI's design language, its live-region rule and its error-handling rule). The API contract being built in parallel is `docs/superpowers/plans/2026-09-18-ai-slice1-api.md` (its Tasks 2, 6, 7 and 8 are the exact shapes and error answers this plan consumes).

## Coordinator rulings (2026-09-18) — these win over the task text below

1. **The lane starts only when the API lane's regenerated `ui/web/src/api/schema.d.ts` (operations `draft` and
   `my_ai`) is on main.** Check with `git grep -n "my_ai\|ai/draft" origin/main -- ui/web/src/api/schema.d.ts`.
2. **The ten strings are shared with Android word for word.** `ui/web/src/ai/copy.ts` and the Android `AiCopy` are
   diffed against each other before the last PR of whichever lane finishes second.

## Global Constraints

Every task inherits these. They are not repeated in the tasks.

- **This lane starts only when the API lane's types are on `main`.** `ui/web/src/api/schema.d.ts` is GENERATED from `api/openapi.json` by `mise run ui:client`, is committed, and is **never edited by hand**. The API lane regenerates and commits it. Before Task 1 begins, `git show main:ui/web/src/api/schema.d.ts | grep -c 'AiDraft\|MyAi\|AiInfo'` must be non-zero and `git show main:ui/web/src/api/schema.d.ts | grep -n '"/api/v1/inventories/{inv}/ai/draft"\|"/api/v1/me/ai"'` must print both paths. If they are not there, this lane waits. No task of this plan regenerates the schema, and no task of this plan touches anything under `api/` or `app/`.
- **The contract, fixed:** `GET /api/v1/server` → `ServerInfo` gains `ai: { drafts: boolean, ask: boolean, generic: boolean }` (`ask` is always `false` in this release). `POST /api/v1/inventories/{inv}/ai/draft`, operationId `draft`, body `DraftRequest { image: ImageWrite }` (the same `{ base64, mime }` an item upload sends), answer `200 AiDraft { name, description, properties, tags, serial?, barcode?, confidence, from_image, model, generic }`; Editor role or above. `GET /api/v1/me/ai`, operationId `my_ai`, answer `200 MyAi { access: 'all' | 'taste', taste_remaining: number | null }`. Errors: `503 unavailable` with `details.reason` `ai_disabled` | `ai_busy`; `502 bad_gateway` with `details.reason` `ai_provider`; `429 rate_limited` with `details.retry_after_seconds`; `403 forbidden` with `details.reason` `ai_allowance_used` | `email_unverified`.
- **Nothing heavy runs on the workstation.** Every `npm` and `cargo` gate runs on the build host: push the ref first, then `w0-build <git-ref> '<command>; echo "EXIT=$?"'`, and read the `EXIT=` line. Each `w0-build` command that runs anything under `ui/web` begins with `cd ui/web && npm ci`. `mise run ui:check` is the gate. Only `git`, `gh` and editors run locally.
- **Prettier is not installed on the workstation.** Formatting is done on the build host and only the named files come back, as a diff: `w0-build <ref> 'cd ui/web && npm ci && npx prettier --write <paths> && cd ../.. && git diff -- <paths>; echo "EXIT=$?"'`, then `git apply` that diff locally. Never copy a tree back from the build host; never `rsync`, `scp` or `tar` anything back.
- **Stage by explicit path.** Never `git add -A`, never `git add .`, never `git commit -a`. Every commit in this plan names its paths. Before `gh pr merge --squash`, `gh pr diff <n> --name-only` must show only paths under `ui/` and `docs/`; anything else means the branch picked something up and the merge stops.
- **Every rule ships with a test that fails when the rule is removed.** Each task names the mutation and the assertion text it must break; run the mutation once, see red, revert. The PR body names every mutation that was run.
- **Android and web follow the same design guidelines and the same wording.** The Android plan is written in parallel from the same spec with the same strings. The exact copy is fixed and lives in one module, `ui/web/src/ai/copy.ts`; no task writes one of these strings anywhere else:
  - Switch: `Draft items from photos automatically`
  - Manual action: `Draft from photo`
  - Progress: `Drafting from the photo…`
  - Field mark: `drafted`
  - Any failure (502, 503 `ai_busy`, 503 `ai_disabled`, 429, timeout, offline): `No draft this time`
  - Counter: `{n} free AI drafts left` / `1 free AI draft left`
  - Exhausted (403 `ai_allowance_used`): `Your free AI drafts are used up.`
  - Unverified (403 `email_unverified`): `Confirm your email address to use AI drafts.`
  - Label when `generic` is true: `generic model`
  - Privacy: `Photos and questions are sent to the configured AI provider to draft items and answer questions. Nothing is stored there. Provider: Anthropic.` — with `your own endpoint` instead of `Anthropic` when `generic` is true.
- **Every API capability is reachable from every client.** The three operations this slice adds — `server_info`'s `ai` object, `draft`, `my_ai` — are all reached from a control in the browser by the end of Task 7.
- **The bearer lives only in the proxy's httpOnly cookie.** No token and no server state in page storage. The one thing this plan writes to `localStorage` is a per-browser UI preference (a boolean), which is neither, and it is written the way the app already writes one (`ui/web/src/routes/inventories/routes.tsx`'s `safeLocal` / `rememberInventory`): a `try`/`catch` around every access, and a browser that refuses to remember is a browser that keeps the default.
- **Images stay plain `<img src>`.** `URL.createObjectURL` appears nowhere; the ESLint `no-restricted-properties` rule and the CSP's `img-src` without `blob:` both stay as they are. The draft sends the same `ImageWrite` the item upload sends — the `base64` the `data:` preview was built from — so no new image path exists.
- **Role gating hides, never disables.** A viewer never sees the draft action, because `PhotoDraft` is rendered only under `caps.write`.
- **Accessibility.** The progress line is `role="status"` (following `ui/web/src/components/ImagePicker.tsx`'s `Resizing the photo…` on the same form — the two are never live at once, so the app's one-polite-region rule holds); the failure line is `role="alert"`, which is the rule of `docs/superpowers/specs/2026-09-12-taldro-web-design.md` for errors. The "drafted" mark is Mantine's `description` slot, so it is real text inside the input's own wrapper and is wired into the field's `aria-describedby`; nothing is carried by colour alone. Both colour schemes are captured in Task 8.
- **PRs against `main`, conventional titles, squash merge.** `gh pr checks <url> --watch --fail-fast` runs in the foreground and is the merge gate (CLAUDE.md). Never push to `main`. Three PRs, each leaving `main` green.
- **Versions are pinned.** No task changes a version in `ui/web/package.json` or `ui/server/Cargo.toml`, and no task adds a dependency to either.

---

## File structure

Every path is relative to the repository root. "Owns" is the file's single responsibility, and the number is the task that creates or changes it.

**Created**

- `ui/web/src/api/useServerInfo.ts` — `qk.server()` query for `GET /server`, and `useAi()`, which is the one place the app decides whether AI exists (1).
- `ui/web/src/api/useServerInfo.test.tsx` — the capability query, including that it reads as "no AI" while it is loading and after it fails (1).
- `ui/web/src/ai/useAi.ts` — `useMyAi(enabled)` for `GET /me/ai` and `useDraftFromPhoto(inv)` for `POST .../ai/draft`, with the refetch and the capability re-read (1).
- `ui/web/src/ai/useAi.test.tsx` — the mutation body, the refetch after every draft, and that nothing is asked when AI is off (1).
- `ui/web/src/ai/copy.ts` — every user-visible AI string, and `failureLine` (2).
- `ui/web/src/ai/copy.test.ts` — the singular/plural counter and the three-way failure branch (2).
- `ui/web/src/ai/prefs.ts` — the per-browser "draft automatically" preference (2).
- `ui/web/src/ai/prefs.test.tsx` — default on, persistence, and a storage that throws (2).
- `ui/web/src/ai/AiSettings.tsx` — the account-page card: switch, counter, generic label, privacy copy (3).
- `ui/web/src/ai/AiSettings.test.tsx` — invisible without AI, the switch and its persistence, both privacy sentences (3).
- `ui/web/src/ai/draftState.ts` — `DraftState` and the three pure functions `applyDraft`, `edited`, `acceptTag`, plus `draftedMark` (5).
- `ui/web/src/ai/draftState.test.ts` — what a draft fills, what it never touches, and when a mark clears (5).
- `ui/web/src/ai/PhotoDraft.tsx` — the action, the progress line, the failure line, the counter, the generic label (6).
- `ui/web/src/ai/PhotoDraft.test.tsx` — every line this component can show (6).
- `ui/web/scripts/ai-screenshots.mjs` — the three AI surfaces, light and dark, against the production bundle with fixture responses (8).
- `docs/superpowers/specs/web-parity-shots/ai-slice1.md` — what each capture shows and the command that produced it (8).
- `docs/superpowers/specs/web-parity-shots/AI01-web-light.png`, `AI01-web-dark.png` — the account card (8).
- `docs/superpowers/specs/web-parity-shots/AI02-web-light.png`, `AI02-web-dark.png` — the new-item form, drafted (8).
- `docs/superpowers/specs/web-parity-shots/AI03-web-light.png`, `AI03-web-dark.png` — the new-item form, "No draft this time" with the photo kept (8).

**Modified**

- `ui/web/src/api/types.ts` — the six generated aliases this slice consumes (1).
- `ui/web/src/api/queryKeys.ts` — `server()` and `myAi()` (1).
- `ui/web/src/api/errors.ts` — `rate_limited` and `bad_gateway` join `ERROR_CODES`; their fallbacks, messages and retryability (1).
- `ui/web/src/api/errors.test.ts` — the 502/429 fallback assertions, and the new explicit AI-codes test (1).
- `ui/web/test/fixtures.ts` — `serverInfo`, `serverWithAi`, `aiDraft`, `myAi` (1).
- `ui/web/test/handlers.ts` — `/server` (AI **off** by default), `/me/ai`, `POST .../ai/draft` (1).
- `ui/web/src/routes/account/AccountPage.tsx` — renders `<AiSettings />` between the password card and the danger zone (3).
- `ui/web/src/routes/account/AccountPage.test.tsx` — the account page shows nothing about AI on a server without it (3).
- `ui/server/src/config.rs` — `Config.upstream_timeout`, `DEFAULT_UPSTREAM_TIMEOUT`, `API_REQUEST_TIMEOUT`, `TALDRO_UI_UPSTREAM_TIMEOUT_SECS` (4).
- `ui/server/src/proxy.rs` — the timeout comes from the config; the constant moves and is documented against the AI call (4).
- `ui/server/tests/common/mod.rs` — the harness's `Config` literal gains the field (4).
- `ui/server/tests/proxy.rs` — the default outlives the API's own request timeout; a configured short timeout still produces the 504 (4).
- `ui/web/src/components/TagInput.tsx` — optional `suggested` / `onAccept`: suggested tags are offered, never applied (6).
- `ui/web/src/components/PropertiesEditor.tsx` — optional `drafted`: a drafted row carries the mark (6).
- `ui/web/src/components/PropertiesEditor.test.tsx` — the mark is on the right row and on no other (6).
- `ui/web/src/routes/items/NewPage.tsx` — one `DraftState`, the automatic draft on pick, the manual action, the marks, the suggestions (7).
- `ui/web/src/routes/items/NewPage.test.tsx` — the whole flow: capability off, automatic draft, marks set and cleared, each error line, the counter and its refetch, the photo kept, a viewer (7).

## Conventions for every task

- **Branch and PR split.** Tasks 1–3 share branch `feat/ui-ai-capability` and Task 3 opens **PR 1**. Tasks 4–7 share branch `feat/ui-ai-photo-draft` and Task 7 opens **PR 2**. Tasks 8–9 share branch `docs/ui-ai-captures` and Task 9 opens **PR 3**. Each branch starts from a freshly pulled `main`: `git switch main && git pull && git switch -c <branch>`. Tasks are sequential; each assumes the previous one is committed and pushed.
- **TDD exactly as written:** the failing test first, push, run it on the build host and see it fail for the stated reason, implement, push, run it again and see it pass, run the mutation and see red, revert the mutation, format, commit. Test code here is complete; adjust only what does not compile.
- **Commits** use conventional messages with scope `ui`: `feat(ui): …`, `test(ui): …`, `fix(ui): …`, `docs(ui): …`. Every commit names its paths.
- **Running a test on the build host** is always: `git push -u origin <branch>` then `w0-build <branch> 'cd ui/web && npm ci && npx vitest run <paths>; echo "EXIT=$?"'`. For `ui/server`: `w0-build <branch> 'cd ui/server && cargo nextest run <filter>; echo "EXIT=$?"'`.
- **Paths.** `web/…` means `ui/web/src/…`; `test/…` means `ui/web/test/…`; `server/…` means `ui/server/src/…`. Everything else is relative to the repository root.

## Decided questions

These four were open when the plan was written. They are decided; the reasoning is recorded here so it is not rediscovered.

### 1. Which flows get the draft in this slice, and which do not?

**Only `ui/web/src/routes/items/NewPage.tsx` — the one and only item-create form — gets it.** That covers the route `/inv/$inv/items/new` reached from the item list's **New item**, from the item detail's **New item here**, and from the lookup screen's **Create a new item on this tag** / **New item on this number** (all three navigate to the same component, which is why one wiring covers all three). The spec's sentence is "a photo taken or picked for a **new** item", and this is the only place a new item exists.

Deliberately **not** in this slice:

- **`ui/web/src/routes/items/DetailPage.tsx`** — replacing the photo of an existing item. The item already has a name, a description and properties that came from a person and from the server; a draft there would either overwrite them (destroying confirmed data) or fill nothing (because nothing is empty). There is also no "nothing is saved unsaid" story: `DetailPage`'s form is seeded from the server, so a drafted value would sit indistinguishably beside stored ones across a re-seed. A manual **Draft from photo** on the edit form is a sensible second slice; it is not this one.
- **The lookup screen's "Attach to an existing item…"** — there is no photo in that flow.
- **The labels screen, the trash, the scanner, the inventory settings** — no photo, no item being created.
- **Any bulk or multi-photo intake** — explicitly a non-goal of the spec.
- **Viewers** — `PhotoDraft` renders only under `caps.write`, so a viewer who reaches the create form sees the photo picker's own controls and nothing about AI. Task 7 tests it.

### 2. What happens to the tags a draft suggests?

**They are offered as buttons under the tag editor and are never added by the draft itself.** The reason is the tag model, not taste. In this API a tag is unique per inventory and shares one namespace with item numbers: a tag another live item holds is a `409 tag_taken`, and a tag a *trashed* item holds is silently **taken away from it** by the create (`api/src/items/tags.rs::replace_tags`). Tags are also what NFC and QR labels are stored as. So a model that reads "drill" off a photo and has it applied silently would, on the second cordless drill in the house, either fail the whole create with a 409 the person did not ask for, or quietly strip a label off something in the trash. Neither is a thing an unconfirmed guess may do.

So: `AiDraft.tags` becomes `DraftState.suggested`, rendered by `TagInput` as a row of `Add tag <t>` buttons under "Suggested:". Clicking one moves it into the tag editor as an ordinary removable badge. An accepted tag carries **no** "drafted" mark — accepting it *is* the person's act, and marking it would claim the opposite. A suggestion already present in the tag editor is dropped from the list rather than offered twice.

### 3. Where do `serial` and `barcode` land, and what happens to `confidence` and `from_image`?

**`serial` and `barcode` land in the properties editor**, as the keys `serial` and `barcode`, under the same fill rules and with the same "drafted" mark as any other drafted property. They are never offered as tags: a barcode is identical across every unit of a mass-produced box, so claiming one in an inventory-unique namespace is a 409 waiting to happen the next time the same box is added.

**`confidence` and `from_image` are read by nothing in this slice.** `from_image` is the model telling us which fields it read off the photo rather than inferred; the spec's client rule is "every drafted field carries the mark", so the mark follows *what was filled*, not *what was read*, and a second, quieter class of mark would be a distinction the person cannot act on. `confidence` is a number between 0 and 1 with no action attached: the person is already looking at every drafted value and Create is already the confirmation. Both stay in the type and out of the UI, on purpose.

### 4. Which `generic` does the "generic model" label read?

**`ServerInfo.ai.generic`, everywhere, and never `AiDraft.generic`.** Both exist, and on any live server they are the same value out of the same configuration. The account card has no draft to read, so it must use the server value; if the new-item form used the draft's, the two surfaces could disagree while one of them was stale. One source, one answer. `AiDraft.generic` is left unread and the reason is written at the field.

---

## Task 1: The generated types, the two missing error codes, and the three AI calls

**Files:**
- Create: `ui/web/src/api/useServerInfo.ts`, `ui/web/src/api/useServerInfo.test.tsx`, `ui/web/src/ai/useAi.ts`, `ui/web/src/ai/useAi.test.tsx`
- Modify: `ui/web/src/api/types.ts` (after `export type RegisterResponse = S['RegisterResponse']`), `ui/web/src/api/queryKeys.ts` (the `qk` object), `ui/web/src/api/errors.ts` (`ERROR_CODES`, `fallbackCode`, `defaultMessage`, `isRetryable`), `ui/web/src/api/errors.test.ts` (the "falls back sanely" test, plus one new test), `ui/web/test/fixtures.ts` (end of file), `ui/web/test/handlers.ts` (a new `--- ai slice 1 ---` block)
- Branch: `feat/ui-ai-capability` (start it here: `git switch main && git pull && git switch -c feat/ui-ai-capability`)

**Interfaces:**
- Consumes the generated `ui/web/src/api/schema.d.ts`: `components['schemas']['ServerInfo' | 'AiInfo' | 'AiAccess' | 'AiDraft' | 'MyAi' | 'DraftRequest']`, and the paths `'/api/v1/server'`, `'/api/v1/me/ai'`, `'/api/v1/inventories/{inv}/ai/draft'`.
- Consumes `api/client.ts`: `api`, `unwrap`; `api/errors.ts`: `ApiError`; `api/queryKeys.ts`: `qk`.
- Produces in `ui/web/src/api/types.ts`:
  ```ts
  export type ServerInfo = S['ServerInfo']
  export type AiInfo = S['AiInfo']
  export type AiAccess = S['AiAccess']
  export type AiDraft = S['AiDraft']
  export type MyAi = S['MyAi']
  export type DraftRequest = S['DraftRequest']
  ```
- Produces in `ui/web/src/api/queryKeys.ts`: `server: () => readonly ['server']`, `myAi: () => readonly ['myAi']`.
- Produces in `ui/web/src/api/errors.ts`: `'rate_limited'` and `'bad_gateway'` as members of `ERROR_CODES` (and therefore of `ApiErrorCode`).
- Produces in `ui/web/src/api/useServerInfo.ts`:
  ```ts
  export const NO_AI: AiInfo
  export function useServerInfo(): UseQueryResult<ServerInfo, ApiError>
  export function useAi(): AiInfo
  ```
- Produces in `ui/web/src/ai/useAi.ts`:
  ```ts
  export function useMyAi(enabled: boolean): UseQueryResult<MyAi, ApiError>
  export function useDraftFromPhoto(inv: string): UseMutationResult<AiDraft, ApiError, ImageWrite>
  ```
- Produces in `ui/web/test/fixtures.ts`:
  ```ts
  export const serverInfo: ServerInfo
  export function serverWithAi(over?: Partial<AiInfo>): ServerInfo
  export const aiDraft: AiDraft
  export function myAi(over?: Partial<MyAi>): MyAi
  ```

- [ ] **Step 1: The failing tests**

Add to `ui/web/src/api/errors.test.ts`, immediately after the existing `it('falls back sanely when the body is not the API envelope', …)` block, and **change that block's two assertions** from `expect(e.code).toBe('unavailable')` / `expect(e.message).toContain('busy')` to:

```ts
    expect(e.code).toBe('bad_gateway')
    expect(e.requestId).toBe('edge-9')
    expect(e.message).toContain('could not reach')
```

then add:

```ts
  /**
   * The three answers the AI draft can come back with that this app had no code for. `502` and
   * `429` both used to fall through `fallbackCode` into the wrong bucket -- 502 read as
   * `unavailable`, which `isRetryable` says to retry, and 429 read as `bad_request`, which no
   * screen has a sentence for. A draft has to tell "the provider broke" from "you asked too
   * often" from "you have none left", and it branches on the code to do it.
   *
   * Mutation: drop `'rate_limited'` from `ERROR_CODES` -> `isApiErrorCode` rejects it,
   * `fromResponse` falls back to `bad_request` for the 429, and
   * `expect(limited.code).toBe('rate_limited')` fails.
   */
  it('branches on the codes an AI draft can answer with', () => {
    const busy = fromResponse(envelope('unavailable', { reason: 'ai_busy' }), res(503))
    expect(busy.code).toBe('unavailable')
    expect(busy.objectDetail()).toEqual({ reason: 'ai_busy' })

    const provider = fromResponse(envelope('bad_gateway', { reason: 'ai_provider' }), res(502))
    expect(provider.code).toBe('bad_gateway')
    expect(provider.objectDetail()).toEqual({ reason: 'ai_provider' })

    const limited = fromResponse(envelope('rate_limited', { retry_after_seconds: 12 }), res(429))
    expect(limited.code).toBe('rate_limited')
    expect(limited.objectDetail()).toEqual({ retry_after_seconds: 12 })
    // Never retried. The API already said how long is left, and this app does not queue: a
    // retry inside the window is a second 429 and a second second of the person's time.
    expect(isRetryable(limited)).toBe(false)

    const used = fromResponse(envelope('forbidden', { reason: 'ai_allowance_used' }), res(403))
    expect(used.code).toBe('forbidden')
    expect(used.objectDetail()).toEqual({ reason: 'ai_allowance_used' })
  })
```

Create `ui/web/src/api/useServerInfo.test.tsx`:

```tsx
import { QueryClientProvider } from '@tanstack/react-query'
import { renderHook, waitFor } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { useAi, useServerInfo } from '@/api/useServerInfo'

import { envelope, serverWithAi } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { server } from '../../test/server'

function wrapper({ children }: { children: ReactNode }) {
  return <QueryClientProvider client={makeQueryClient()}>{children}</QueryClientProvider>
}

describe('useServerInfo', () => {
  it('reads the ai object out of GET /server', async () => {
    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverWithAi())))
    const { result } = renderHook(() => useServerInfo(), { wrapper })
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(result.current.data?.ai).toEqual({ drafts: true, ask: false, generic: false })
  })
})

describe('useAi', () => {
  /**
   * The rule the whole slice rests on: AI is invisible unless the server says it exists. The
   * first paint of every screen happens BEFORE this query has answered, so the loading answer
   * has to be "no AI" -- anything else flashes an AI control onto a server that has none.
   * Mutation: make `useAi` return `{ drafts: true, ask: false, generic: false }` while loading
   * -> the first `toEqual(NO_AI-shaped object)` assertion fails.
   */
  it('says there is no AI until the server says there is', async () => {
    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverWithAi())))
    const { result } = renderHook(() => useAi(), { wrapper })
    expect(result.current).toEqual({ drafts: false, ask: false, generic: false })
    await waitFor(() => expect(result.current.drafts).toBe(true))
  })

  /**
   * And a server that cannot be asked is a server with no AI, not a server with an unknown
   * amount of it. `GET /server` is anonymous, so a failure here is an ingress or a network, and
   * neither is a reason to draw a button whose request cannot succeed either.
   * Mutation: return `data?.ai ?? NO_AI` without the `isSuccess` guard, and make the query
   * resolve with a partial body -> this test still passes; instead drop the error branch by
   * seeding `NO_AI` only when `data` is undefined and have the handler answer 500 with a JSON
   * body carrying an `ai` key -> the `drafts` assertion fails.
   */
  it('says there is no AI when the server cannot be asked', async () => {
    server.use(
      http.get(`${base}/server`, () =>
        HttpResponse.json(envelope('internal', 'boom'), { status: 500 }),
      ),
    )
    const { result } = renderHook(() => useAi(), { wrapper })
    await waitFor(() => expect(result.current.drafts).toBe(false), { timeout: 10_000 })
    expect(result.current).toEqual({ drafts: false, ask: false, generic: false })
  }, 15_000)
})
```

Create `ui/web/src/ai/useAi.test.tsx`:

```tsx
import { QueryClientProvider } from '@tanstack/react-query'
import { renderHook, waitFor } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'

import { makeQueryClient } from '@/api/client'
import type { ImageWrite } from '@/api/types'
import { useDraftFromPhoto, useMyAi } from '@/ai/useAi'

import { aiDraft, inventory, myAi } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { server } from '../../test/server'

const PHOTO: ImageWrite = { base64: 'QUJD', mime: 'image/jpeg' }

function wrapper({ children }: { children: ReactNode }) {
  return <QueryClientProvider client={makeQueryClient()}>{children}</QueryClientProvider>
}

describe('useMyAi', () => {
  /**
   * A server with no AI is never asked about an allowance it does not grant. `GET /me/ai`
   * answers on such a server too, so nothing breaks if it is called -- but a request per
   * navigation for a number nothing will ever draw is a request this app does not make.
   * Mutation: drop `enabled` from the query -> `calls` is 1, not 0.
   */
  it('asks nothing while the server has no AI', async () => {
    let calls = 0
    server.use(
      http.get(`${base}/me/ai`, () => {
        calls += 1
        return HttpResponse.json(myAi())
      }),
    )
    const { result } = renderHook(() => useMyAi(false), { wrapper })
    await waitFor(() => expect(result.current.fetchStatus).toBe('idle'))
    expect(calls).toBe(0)
    expect(result.current.data).toBeUndefined()
  })

  it('reads the remaining count when the server has AI', async () => {
    server.use(
      http.get(`${base}/me/ai`, () =>
        HttpResponse.json(myAi({ access: 'taste', taste_remaining: 12 })),
      ),
    )
    const { result } = renderHook(() => useMyAi(true), { wrapper })
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(result.current.data).toEqual({ access: 'taste', taste_remaining: 12 })
  })
})

describe('useDraftFromPhoto', () => {
  /**
   * The body is exactly `{ image }` -- the same `ImageWrite` an item POST sends, unaltered. A
   * re-encode or a thumbnail here would hand the provider something other than the photograph
   * the person is looking at.
   * Mutation: send `{ image: { base64: w.base64 } }` -> the `toEqual` fails on the missing mime.
   */
  it('posts the picked photo unchanged and answers the draft', async () => {
    const bodies: unknown[] = []
    server.use(
      http.post(`${base}/inventories/:inv/ai/draft`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(aiDraft)
      }),
    )
    const { result } = renderHook(() => useDraftFromPhoto(inventory.id), { wrapper })
    result.current.mutate(PHOTO)
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(bodies).toEqual([{ image: PHOTO }])
    expect(result.current.data?.name).toBe('Cordless drill')
  })

  /**
   * The counter falls with every action, so it is re-read after every action -- including a
   * failed one, because a failure that the server still charged for would otherwise leave a
   * stale, too-large number on screen beside the button that just failed.
   * Mutation: move the invalidation from `onSettled` to `onSuccess` -> the second `waitFor`
   * fails on `counts` staying 1.
   */
  it('re-reads the allowance after a draft, successful or not', async () => {
    let counts = 0
    server.use(
      http.get(`${base}/me/ai`, () => {
        counts += 1
        return HttpResponse.json(myAi({ access: 'taste', taste_remaining: 3 }))
      }),
      http.post(`${base}/inventories/:inv/ai/draft`, () =>
        HttpResponse.json(
          {
            error: {
              code: 'bad_gateway',
              message: 'upstream',
              details: { reason: 'ai_provider' },
              request_id: 'r',
            },
          },
          { status: 502 },
        ),
      ),
    )
    const qc = makeQueryClient()
    function bothWrapper({ children }: { children: ReactNode }) {
      return <QueryClientProvider client={qc}>{children}</QueryClientProvider>
    }
    const { result } = renderHook(
      () => ({ mine: useMyAi(true), draft: useDraftFromPhoto(inventory.id) }),
      { wrapper: bothWrapper },
    )
    await waitFor(() => expect(counts).toBe(1))
    result.current.draft.mutate(PHOTO)
    await waitFor(() => expect(result.current.draft.isError).toBe(true))
    await waitFor(() => expect(counts).toBe(2))
    expect(result.current.draft.error?.code).toBe('bad_gateway')
  })
})
```

- [ ] **Step 2: Run them, see them fail**

Run: `git add ui/web/src/api/errors.test.ts ui/web/src/api/useServerInfo.test.tsx ui/web/src/ai/useAi.test.tsx && git commit -m "test(ui): the AI capability query, the draft mutation and the two missing error codes" && git push -u origin feat/ui-ai-capability`

Run: `w0-build feat/ui-ai-capability 'cd ui/web && npm ci && npx vitest run src/api/errors.test.ts src/api/useServerInfo.test.tsx src/ai/useAi.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`. `src/api/useServerInfo.test.tsx` and `src/ai/useAi.test.tsx` fail to resolve their imports — "Failed to resolve import "@/api/useServerInfo"" and "…"@/ai/useAi"" — and `src/api/errors.test.ts` fails on `expect(e.code).toBe('bad_gateway')` receiving `'unavailable'` and on `expect(limited.code).toBe('rate_limited')` receiving `'bad_request'`. The fixtures `serverWithAi`, `aiDraft` and `myAi` are also unresolved exports of `test/fixtures.ts`.

- [ ] **Step 3: The types, the keys and the codes**

In `ui/web/src/api/types.ts`, after the line `export type RegisterResponse = S['RegisterResponse']`:

```ts

// --- AI slice 1: draft an item from its photo ---
/** `GET /server`, the anonymous capability document. Its `ai` object is what gates this slice. */
export type ServerInfo = S['ServerInfo']
export type AiInfo = S['AiInfo']
/** `all`: everyone here may use AI. `taste`: each confirmed account has a lifetime allowance. */
export type AiAccess = S['AiAccess']
export type AiDraft = S['AiDraft']
export type MyAi = S['MyAi']
export type DraftRequest = S['DraftRequest']
```

In `ui/web/src/api/queryKeys.ts`, inside the `qk` object, after `me: () => ['me'] as const,`:

```ts
  /**
   * The server's own configuration: its version, its registration mode, whether it sends mail
   * and whether it has AI. It cannot change while a tab is open -- it is read from the
   * environment at boot -- so `useServerInfo` overrides the client's global `staleTime: 0`.
   */
  server: () => ['server'] as const,
  /** This account's AI allowance. Re-read after every AI action; see `useDraftFromPhoto`. */
  myAi: () => ['myAi'] as const,
```

In `ui/web/src/api/errors.ts`, in `ERROR_CODES`, after `'invite_expired',`:

```ts
  // Both were already producible by the API and neither had a home here. `rate_limited` is the
  // 429 the per-user AI limit answers (and the mail limits before it); `bad_gateway` is the 502
  // the AI provider's failure answers. Without them, `isApiErrorCode` rejects the code and
  // `fromResponse` guesses -- 429 became `bad_request` and 502 became `unavailable`, which is
  // the one the retry policy acts on.
  'rate_limited',
  'bad_gateway',
```

In `fallbackCode`, replace `if (status === 503 || status === 502) return 'unavailable'` with:

```ts
  if (status === 429) return 'rate_limited'
  // 502 and 503 are not the same thing and must not fall into one bucket: 503 is capacity and
  // carries `Retry-After`, 502 is something upstream that broke.
  if (status === 502) return 'bad_gateway'
  if (status === 503) return 'unavailable'
```

In `defaultMessage`, add before `default:`:

```ts
    case 'bad_gateway':
      return 'taldro could not reach something it needs. Try again in a moment.'
    case 'rate_limited':
      return 'That was too many requests at once. Try again in a moment.'
```

In `isRetryable`, add `bad_gateway` and leave `rate_limited` out:

```ts
/**
 * Retry only what a retry can fix. Never a 4xx: the request is wrong, not the moment -- and
 * `rate_limited` is the sharpest case of that, because the API has already said how long is
 * left and an immediate retry is a second refusal.
 */
export function isRetryable(e: ApiError): boolean {
  return (
    e.code === 'network' ||
    e.code === 'timeout' ||
    e.code === 'unavailable' ||
    e.code === 'bad_gateway' ||
    e.code === 'internal'
  )
}
```

Create `ui/web/src/api/useServerInfo.ts`:

```ts
import { useQuery } from '@tanstack/react-query'
import type { UseQueryResult } from '@tanstack/react-query'

import { api, unwrap } from './client'
import type { ApiError } from './errors'
import { qk } from './queryKeys'
import type { AiInfo, ServerInfo } from './types'

/**
 * What every screen believes about AI until the server has said otherwise, and what it goes on
 * believing if the server cannot be asked at all.
 *
 * Frozen because it is handed out by reference: a caller that mutated it would turn AI on for
 * every other caller in the same tab.
 */
export const NO_AI: AiInfo = Object.freeze({ drafts: false, ask: false, generic: false })

/**
 * `GET /server`: the anonymous capability document. Nothing consumed it before this slice; the
 * SPA learned its registration mode and its mail support from the shapes of the errors it got
 * back instead. AI cannot be learned that way -- the rule is that a server without a provider
 * shows nothing about AI anywhere, which means knowing BEFORE drawing anything.
 *
 * `staleTime: Infinity` because this document is built from the API's environment at boot: it
 * cannot change under a tab, and refetching it on every navigation would put an anonymous
 * request on the wire for an answer that is already correct. It is invalidated in exactly one
 * place -- `useDraftFromPhoto`, when a draft comes back `503 ai_disabled`, which is the one
 * event that proves this document is out of date.
 */
export function useServerInfo(): UseQueryResult<ServerInfo, ApiError> {
  return useQuery<ServerInfo, ApiError>({
    queryKey: qk.server(),
    queryFn: () => unwrap(api.GET('/api/v1/server')),
    staleTime: Infinity,
    gcTime: Infinity,
  })
}

/**
 * The one place the app decides whether AI exists.
 *
 * Loading is `NO_AI` and so is an error, and both are deliberate: the first paint of every
 * screen happens before this query answers, and an optimistic default would flash a Draft
 * button onto a self-hosted server that has no provider configured -- the exact thing the
 * design forbids. Wrong in the invisible direction is recoverable; wrong in the visible one is
 * a control whose request can only 503.
 */
export function useAi(): AiInfo {
  const info = useServerInfo()
  return info.data?.ai ?? NO_AI
}
```

Create `ui/web/src/ai/useAi.ts`:

```ts
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'

import { api, unwrap } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { AiDraft, ImageWrite, MyAi } from '@/api/types'

/**
 * This account's AI allowance: `all` with no counter on a self-hosted server, `taste` with a
 * lifetime remainder on the hosted one, and `taste_remaining: null` for an address the operator
 * exempted -- which is "no counter", never "none left".
 *
 * `enabled` is the server's capability, passed in rather than read here so this hook has one
 * job. `GET /me/ai` answers on a server with no provider too, so calling it would not fail; it
 * would just be a request per navigation for a number nothing draws.
 */
export function useMyAi(enabled: boolean): UseQueryResult<MyAi, ApiError> {
  return useQuery<MyAi, ApiError>({
    queryKey: qk.myAi(),
    queryFn: () => unwrap(api.GET('/api/v1/me/ai')),
    enabled,
  })
}

/**
 * `POST /inventories/{inv}/ai/draft` with the photo the browser already downscaled -- the same
 * `ImageWrite` the item create would have sent, byte for byte. Nothing is re-encoded here: the
 * provider has to see the photograph the person is looking at.
 *
 * Mutations are never retried (`makeQueryClient`), which is right for this one twice over: a
 * replayed draft spends a second allowance, and every failure this can produce is one the
 * person is told about in a line and can retry by hand.
 */
export function useDraftFromPhoto(
  inv: string,
): UseMutationResult<AiDraft, ApiError, ImageWrite> {
  const qc = useQueryClient()
  return useMutation<AiDraft, ApiError, ImageWrite>({
    mutationFn: (image) =>
      unwrap(
        api.POST('/api/v1/inventories/{inv}/ai/draft', {
          params: { path: { inv } },
          body: { image },
        }),
      ),
    onError: async (e) => {
      // The one answer that proves `GET /server` is stale: the capability document said drafts
      // exist and the route says no provider is configured. Re-reading it is what makes every
      // AI control disappear on the next paint instead of going on offering a 503.
      const reason = e.code === 'unavailable' ? e.objectDetail()?.['reason'] : undefined
      if (reason === 'ai_disabled') await qc.invalidateQueries({ queryKey: qk.server() })
    },
    // Settled, not success: a draft that failed may still have been charged for, and a counter
    // that is too high beside a button that just failed is the worst of both answers.
    onSettled: async () => qc.invalidateQueries({ queryKey: qk.myAi() }),
  })
}
```

In `ui/web/test/fixtures.ts`, add at the end of the file (and add `AiDraft`, `AiInfo`, `MyAi`, `ServerInfo` to the existing `import type { … } from '@/api/types'` list):

```ts

// --- AI slice 1 ---

/**
 * The default server: no AI provider. Every existing test therefore renders exactly what it
 * rendered before this slice, and the "nothing about AI is visible" rule is what the suite
 * asserts by default rather than in one test.
 */
export const serverInfo: ServerInfo = {
  version: '0.0.0-test',
  registration: 'open',
  email: false,
  ai: { drafts: false, ask: false, generic: false },
}

/** The same server with a provider configured. `ask` is false in this release, always. */
export function serverWithAi(over: Partial<AiInfo> = {}): ServerInfo {
  return { ...serverInfo, ai: { drafts: true, ask: false, generic: false, ...over } }
}

/**
 * What the fake provider drafts, normalised by the API's own rules: five properties at most,
 * three tags at most, lower-case keys, and a serial only because it is printed on the tool in
 * the photograph.
 */
export const aiDraft: AiDraft = {
  name: 'Cordless drill',
  description: 'An 18 V cordless drill with a keyless chuck, in its case.',
  properties: { brand: 'Bosch', colour: 'blue', material: 'plastic', model: 'GSB 18', size: '18V' },
  tags: ['tool', 'power', 'cordless'],
  serial: 'SN-4711',
  confidence: 0.82,
  from_image: ['name', 'serial'],
  model: 'fake-vision',
  generic: false,
}

/** `all` with no counter is the self-hosted default; a test that wants a counter passes one. */
export function myAi(over: Partial<MyAi> = {}): MyAi {
  return { access: 'all', taste_remaining: null, ...over }
}
```

In `ui/web/test/handlers.ts`, add `aiDraft`, `myAi`, `serverInfo` to the existing fixture import list, and add a block at the end of the `handlers` array:

```ts

  // --- AI slice 1 ---
  // AI is OFF by default here, which is a server with no provider configured. Every screen then
  // renders exactly what it rendered before this slice, and a test that wants AI says so with
  // `server.use(http.get(`${base}/server`, () => HttpResponse.json(serverWithAi())))`.
  http.get(`${base}/server`, () => HttpResponse.json(serverInfo)),
  http.get(`${base}/me/ai`, () => HttpResponse.json(myAi())),
  http.post(`${base}/inventories/:inv/ai/draft`, () => HttpResponse.json(aiDraft)),
```

- [ ] **Step 4: Run them, see them pass**

Run: `git add ui/web/src/api/types.ts ui/web/src/api/queryKeys.ts ui/web/src/api/errors.ts ui/web/src/api/useServerInfo.ts ui/web/src/ai/useAi.ts ui/web/test/fixtures.ts ui/web/test/handlers.ts && git commit -m "feat(ui): the server AI capability, the allowance query and the draft mutation" && git push`

Run: `w0-build feat/ui-ai-capability 'cd ui/web && npm ci && npx vitest run src/api/errors.test.ts src/api/useServerInfo.test.tsx src/ai/useAi.test.tsx src/api/queryKeys.test.ts; echo "EXIT=$?"'`

Expected: `EXIT=0`, all four files green.

- [ ] **Step 5: Run the mutation, see it break the named assertion**

Mutation: in `ui/web/src/api/errors.ts`, delete the line `'rate_limited',` from `ERROR_CODES`.

Run: `w0-build feat/ui-ai-capability 'cd ui/web && npm ci && npx vitest run src/api/errors.test.ts; echo "EXIT=$?"'`

Expected: `EXIT=1`, `branches on the codes an AI draft can answer with` fails on `expect(limited.code).toBe('rate_limited')` with received `'bad_request'`. Revert the mutation (`git checkout -- ui/web/src/api/errors.ts` would also undo Step 3; instead re-add the line by hand and confirm with `git diff --stat ui/web/src/api/errors.ts` printing nothing).

- [ ] **Step 6: Format and commit**

Run: `w0-build feat/ui-ai-capability 'cd ui/web && npm ci && npx prettier --write src/api/types.ts src/api/queryKeys.ts src/api/errors.ts src/api/errors.test.ts src/api/useServerInfo.ts src/api/useServerInfo.test.tsx src/ai/useAi.ts src/ai/useAi.test.tsx test/fixtures.ts test/handlers.ts && cd ../.. && git diff -- ui/web; echo "EXIT=$?"'`

Apply the printed diff locally with `git apply` (an empty diff means the files were already formatted), then:

Run: `git add ui/web/src/api ui/web/src/ai ui/web/test/fixtures.ts ui/web/test/handlers.ts && git commit -m "style(ui): prettier on the AI api layer" && git push`

---

## Task 2: The copy, in one module, and the per-browser preference

**Files:**
- Create: `ui/web/src/ai/copy.ts`, `ui/web/src/ai/copy.test.ts`, `ui/web/src/ai/prefs.ts`, `ui/web/src/ai/prefs.test.tsx`
- Branch: `feat/ui-ai-capability` (continues Task 1)

**Interfaces:**
- Consumes `api/errors.ts`: `ApiError`.
- Produces in `ui/web/src/ai/copy.ts`:
  ```ts
  export const AUTO_DRAFT_LABEL: 'Draft items from photos automatically'
  export const DRAFT_ACTION: 'Draft from photo'
  export const DRAFTING: 'Drafting from the photo…'
  export const DRAFTED: 'drafted'
  export const DRAFT_FAILED: 'No draft this time'
  export const ALLOWANCE_USED: 'Your free AI drafts are used up.'
  export const EMAIL_UNVERIFIED: 'Confirm your email address to use AI drafts.'
  export const GENERIC_MODEL: 'generic model'
  export function draftsLeft(n: number): string
  export function privacyCopy(generic: boolean): string
  export function failureLine(error: ApiError): string
  ```
- Produces in `ui/web/src/ai/prefs.ts`:
  ```ts
  export const AUTO_DRAFT_KEY: 'taldro.autoDraft'
  export function readAutoDraft(): boolean | null
  export function writeAutoDraft(on: boolean): void
  export function useAutoDraft(): readonly [boolean, (on: boolean) => void]
  ```

- [ ] **Step 1: The failing tests**

Create `ui/web/src/ai/copy.test.ts`:

```ts
import { describe, expect, it } from 'vitest'

import { ApiError } from '@/api/errors'
import {
  ALLOWANCE_USED,
  DRAFT_FAILED,
  EMAIL_UNVERIFIED,
  draftsLeft,
  failureLine,
  privacyCopy,
} from '@/ai/copy'

function forbidden(reason: string): ApiError {
  return new ApiError({ status: 403, code: 'forbidden', message: 'no', detail: { reason } })
}

describe('draftsLeft', () => {
  /**
   * The singular is a separate sentence, not a suffix rule: "1 free AI drafts left" is the kind
   * of line that makes a product look unfinished, and the Android lane ships the same two.
   * Mutation: return `${n} free AI drafts left` for every n -> the `1` assertion fails.
   */
  it('has a sentence for one and a sentence for the rest', () => {
    expect(draftsLeft(1)).toBe('1 free AI draft left')
    expect(draftsLeft(0)).toBe('0 free AI drafts left')
    expect(draftsLeft(12)).toBe('12 free AI drafts left')
  })
})

describe('privacyCopy', () => {
  /**
   * The spec's paragraph, word for word, with the one substitution it allows. An operator
   * pointing the server at their own Ollama must not read "Provider: Anthropic".
   * Mutation: drop the `generic` branch -> the second assertion fails.
   */
  it('names the provider the server is actually configured with', () => {
    expect(privacyCopy(false)).toBe(
      'Photos and questions are sent to the configured AI provider to draft items and answer questions. Nothing is stored there. Provider: Anthropic.',
    )
    expect(privacyCopy(true)).toBe(
      'Photos and questions are sent to the configured AI provider to draft items and answer questions. Nothing is stored there. Provider: your own endpoint.',
    )
  })
})

describe('failureLine', () => {
  /**
   * Three sentences and no more. Two of them are actionable -- there is something the person
   * can do -- and everything else is one line that does not make them read a status code.
   * Mutation: return DRAFT_FAILED unconditionally -> both `403` assertions fail.
   */
  it('tells the two answerable refusals apart from every other failure', () => {
    expect(failureLine(forbidden('ai_allowance_used'))).toBe(ALLOWANCE_USED)
    expect(failureLine(forbidden('email_unverified'))).toBe(EMAIL_UNVERIFIED)

    for (const e of [
      new ApiError({ status: 502, code: 'bad_gateway', message: 'x', detail: { reason: 'ai_provider' } }),
      new ApiError({ status: 503, code: 'unavailable', message: 'x', detail: { reason: 'ai_busy' } }),
      new ApiError({ status: 503, code: 'unavailable', message: 'x', detail: { reason: 'ai_disabled' } }),
      new ApiError({ status: 429, code: 'rate_limited', message: 'x', detail: { retry_after_seconds: 9 } }),
      new ApiError({ status: 504, code: 'timeout', message: 'x' }),
      new ApiError({ status: 0, code: 'network', message: 'x' }),
      // A forbidden with a reason this app has no sentence for -- a role refusal, say -- is
      // still a failure of the draft and not a blank space.
      forbidden('something_new'),
    ]) {
      expect(failureLine(e)).toBe(DRAFT_FAILED)
    }
  })
})
```

Create `ui/web/src/ai/prefs.test.tsx`:

```tsx
import { act, renderHook } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'

import { AUTO_DRAFT_KEY, readAutoDraft, useAutoDraft, writeAutoDraft } from '@/ai/prefs'

afterEach(() => {
  window.localStorage.clear()
})

describe('the automatic-draft preference', () => {
  /**
   * Default on, which is the spec's "default on when the server has AI". Nothing stored is not
   * "off": a first visit drafts, and turning it off is the thing that has to be remembered.
   * Mutation: `return stored ?? false` in `useAutoDraft` -> the first assertion fails.
   */
  it('is on until somebody turns it off', () => {
    expect(readAutoDraft()).toBeNull()
    const { result } = renderHook(() => useAutoDraft())
    expect(result.current[0]).toBe(true)
  })

  /**
   * It is a per-browser UI preference and lives where the app already keeps one -- beside
   * `taldro.lastInventory`. No token and no server state is in page storage; a boolean about
   * this browser's own behaviour is neither.
   * Mutation: drop the `writeAutoDraft` call from the setter -> `readAutoDraft()` is null.
   */
  it('remembers the choice across mounts, under its own key', () => {
    const { result, unmount } = renderHook(() => useAutoDraft())
    act(() => result.current[1](false))
    expect(result.current[0]).toBe(false)
    expect(window.localStorage.getItem(AUTO_DRAFT_KEY)).toBe('off')
    unmount()

    const again = renderHook(() => useAutoDraft())
    expect(again.result.current[0]).toBe(false)
    act(() => again.result.current[1](true))
    expect(window.localStorage.getItem(AUTO_DRAFT_KEY)).toBe('on')
  })

  /**
   * Two mounted readers agree. The switch lives on the account page and the reader of it lives
   * on the create form, so they are never on screen together today -- but a store with no
   * subscription is a bug that only shows up the first time they are.
   */
  it('tells every reader at once', () => {
    const a = renderHook(() => useAutoDraft())
    const b = renderHook(() => useAutoDraft())
    act(() => a.result.current[1](false))
    expect(b.result.current[0]).toBe(false)
  })

  /**
   * A private window can make every `localStorage` access throw, and the same access is what
   * the home route already wraps. A preference that cannot be stored must not take the page
   * down with it -- and must not claim to have been stored either: the reader snaps back to the
   * default, which is exactly what the next page load would show.
   * Mutation: remove the try/catch from `readAutoDraft` -> this test throws inside the hook.
   */
  it('survives a browser that refuses to remember anything', () => {
    const throwing = {
      getItem() {
        throw new Error('SecurityError')
      },
      setItem() {
        throw new Error('SecurityError')
      },
    }
    vi.spyOn(window, 'localStorage', 'get').mockReturnValue(throwing as unknown as Storage)

    expect(readAutoDraft()).toBeNull()
    expect(() => writeAutoDraft(false)).not.toThrow()
    const { result } = renderHook(() => useAutoDraft())
    expect(result.current[0]).toBe(true)
    act(() => result.current[1](false))
    expect(result.current[0]).toBe(true)
  })
})
```

- [ ] **Step 2: Run them, see them fail**

Run: `git add ui/web/src/ai/copy.test.ts ui/web/src/ai/prefs.test.tsx && git commit -m "test(ui): the AI copy and the per-browser draft preference" && git push`

Run: `w0-build feat/ui-ai-capability 'cd ui/web && npm ci && npx vitest run src/ai/copy.test.ts src/ai/prefs.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`, both files fail with "Failed to resolve import "@/ai/copy"" and "…"@/ai/prefs"".

- [ ] **Step 3: The two modules**

Create `ui/web/src/ai/copy.ts`:

```ts
import type { ApiError } from '@/api/errors'

/**
 * Every user-visible word this slice puts on screen, in one module.
 *
 * Not an i18n layer and not a style: the Android app ships the same feature with the same
 * strings in the same release, and "the same" has to be checkable. One file per platform means
 * a reviewer can put them side by side; a string typed into the component that happened to need
 * it means nobody ever can. The taldro localisation work will take this file as its input.
 */

/** The account-page switch. */
export const AUTO_DRAFT_LABEL = 'Draft items from photos automatically'
/** The button on the create form: the retry, and the way in when the switch is off. */
export const DRAFT_ACTION = 'Draft from photo'
/** While the provider is thinking. `role="status"`. */
export const DRAFTING = 'Drafting from the photo…'
/** The per-field mark, in Mantine's `description` slot so it is inside the field's own wrapper. */
export const DRAFTED = 'drafted'
/** Every failure that is not one of the two below. `role="alert"`. */
export const DRAFT_FAILED = 'No draft this time'
/** `403 forbidden`, `details.reason = "ai_allowance_used"`. */
export const ALLOWANCE_USED = 'Your free AI drafts are used up.'
/** `403 forbidden`, `details.reason = "email_unverified"`. */
export const EMAIL_UNVERIFIED = 'Confirm your email address to use AI drafts.'
/** Beside an AI result when the server is pointed at something other than Anthropic. */
export const GENERIC_MODEL = 'generic model'

/** `MyAi.taste_remaining`, as a sentence. Singular and plural are two sentences, not a suffix. */
export function draftsLeft(n: number): string {
  return n === 1 ? '1 free AI draft left' : `${n} free AI drafts left`
}

/**
 * The paragraph beside the switch, with the one substitution the design allows: an operator who
 * pointed this server at their own endpoint is not sending photographs to Anthropic, and the
 * screen must not say they are.
 */
export function privacyCopy(generic: boolean): string {
  const provider = generic ? 'your own endpoint' : 'Anthropic'
  return (
    'Photos and questions are sent to the configured AI provider to draft items and answer ' +
    `questions. Nothing is stored there. Provider: ${provider}.`
  )
}

/**
 * One line per failure, branching on the CODE and then on `details.reason` -- never on the
 * status, which is the rule everywhere in this app (`api/errors.ts`).
 *
 * Only two failures get a sentence of their own, and both because there is something the
 * person can go and do: spend no more, or confirm an address. A 502, a busy server, a 429, a
 * timeout and an offline browser are all the same to somebody standing in a garage holding a
 * drill, and each of them means "try again or type it in" -- so they get one line, and it does
 * not make anybody read a number.
 */
export function failureLine(error: ApiError): string {
  if (error.code === 'forbidden') {
    const reason = error.objectDetail()?.['reason']
    if (reason === 'ai_allowance_used') return ALLOWANCE_USED
    if (reason === 'email_unverified') return EMAIL_UNVERIFIED
  }
  return DRAFT_FAILED
}
```

Create `ui/web/src/ai/prefs.ts`:

```ts
import { useCallback, useSyncExternalStore } from 'react'

/**
 * Whether a photo picked for a new item drafts the item by itself.
 *
 * This is a PER-BROWSER UI preference, which is the one thing CLAUDE.md's rule about page
 * storage leaves room for: it is not a token and it is not server state. It is stored the way
 * the app already stores its one other preference -- `taldro.lastInventory` in
 * `routes/inventories/routes.tsx` -- behind a try/catch on every access, because
 * `window.localStorage` throws outright in a private window on some browsers rather than
 * returning null.
 *
 * It is deliberately not on the server. An account is used from a phone and from a desktop, and
 * "draft automatically" is a statement about the device in your hand -- the phone that is
 * pointed at a shelf wants it, the desktop typing up a receipt may not.
 */
export const AUTO_DRAFT_KEY = 'taldro.autoDraft'

const listeners = new Set<() => void>()

function subscribe(onChange: () => void): () => void {
  listeners.add(onChange)
  return () => {
    listeners.delete(onChange)
  }
}

/** `null` means nothing has been stored, which is not the same as `false`. */
export function readAutoDraft(): boolean | null {
  try {
    const raw = window.localStorage.getItem(AUTO_DRAFT_KEY)
    return raw === 'on' ? true : raw === 'off' ? false : null
  } catch {
    // A browser that refuses to remember is a browser that keeps the default. Nothing else.
    return null
  }
}

export function writeAutoDraft(on: boolean): void {
  try {
    window.localStorage.setItem(AUTO_DRAFT_KEY, on ? 'on' : 'off')
  } catch {
    // Same as above -- and the notify below still runs, so every reader re-reads storage and
    // shows what the next page load would show. The screen cannot say something the browser
    // will not do.
  }
  for (const onChange of [...listeners]) onChange()
}

/**
 * `[on, setOn]`, defaulting to ON: the spec's "default on when the server has AI", and the
 * capability half of that is the caller's -- this hook knows nothing about servers.
 *
 * `useSyncExternalStore` rather than `useState`, so two mounted readers cannot disagree. The
 * snapshot is a `boolean | null`, a primitive, so React's identity check is stable across
 * renders without any memoisation.
 */
export function useAutoDraft(): readonly [boolean, (on: boolean) => void] {
  const stored = useSyncExternalStore(subscribe, readAutoDraft, () => null)
  const set = useCallback((on: boolean) => writeAutoDraft(on), [])
  return [stored ?? true, set] as const
}
```

- [ ] **Step 4: Run them, see them pass**

Run: `git add ui/web/src/ai/copy.ts ui/web/src/ai/prefs.ts && git commit -m "feat(ui): the AI copy module and the per-browser draft preference" && git push`

Run: `w0-build feat/ui-ai-capability 'cd ui/web && npm ci && npx vitest run src/ai/copy.test.ts src/ai/prefs.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=0`.

- [ ] **Step 5: Run the mutation, see it break the named assertion**

Mutation: in `ui/web/src/ai/copy.ts`, replace the body of `failureLine` with `return DRAFT_FAILED`.

Run: `w0-build feat/ui-ai-capability 'cd ui/web && npm ci && npx vitest run src/ai/copy.test.ts; echo "EXIT=$?"'`

Expected: `EXIT=1`, `tells the two answerable refusals apart from every other failure` fails on `expect(failureLine(forbidden('ai_allowance_used'))).toBe(ALLOWANCE_USED)` with received `'No draft this time'`. Revert.

- [ ] **Step 6: Format and commit**

Run: `w0-build feat/ui-ai-capability 'cd ui/web && npm ci && npx prettier --write src/ai/copy.ts src/ai/copy.test.ts src/ai/prefs.ts src/ai/prefs.test.tsx && cd ../.. && git diff -- ui/web/src/ai; echo "EXIT=$?"'`

Apply the printed diff locally, then: `git add ui/web/src/ai/copy.ts ui/web/src/ai/copy.test.ts ui/web/src/ai/prefs.ts ui/web/src/ai/prefs.test.tsx && git commit -m "style(ui): prettier on the AI copy and preference modules" && git push`

---

## Task 3: The account card — the switch, the counter, the privacy copy (opens PR 1)

**Files:**
- Create: `ui/web/src/ai/AiSettings.tsx`, `ui/web/src/ai/AiSettings.test.tsx`
- Modify: `ui/web/src/routes/account/AccountPage.tsx` (the imports, and between the password `<Paper>` and `<DangerZone>`), `ui/web/src/routes/account/AccountPage.test.tsx` (one new test at the end of the `describe`)
- Branch: `feat/ui-ai-capability` (continues Task 2) — **opens PR 1**

**Interfaces:**
- Consumes `api/useServerInfo.ts`: `useAi`; `ai/useAi.ts`: `useMyAi`; `ai/prefs.ts`: `useAutoDraft`; `ai/copy.ts`: `AUTO_DRAFT_LABEL`, `GENERIC_MODEL`, `draftsLeft`, `privacyCopy`; `@mantine/core`: `Group`, `Paper`, `Stack`, `Switch`, `Text`, `Title`.
- Produces:
  ```ts
  export function AiSettings(): ReactNode
  ```
  It takes no props on purpose: it reads the capability, the allowance and the preference itself, so the account page's only job is to place it.

- [ ] **Step 1: The failing tests**

Create `ui/web/src/ai/AiSettings.test.tsx`:

```tsx
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { afterEach, describe, expect, it } from 'vitest'

import { AUTO_DRAFT_KEY } from '@/ai/prefs'
import { AiSettings } from '@/ai/AiSettings'

import { myAi, serverWithAi } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

function withAi(over: Parameters<typeof serverWithAi>[0] = {}) {
  server.use(http.get(`${base}/server`, () => HttpResponse.json(serverWithAi(over))))
}

afterEach(() => {
  window.localStorage.clear()
})

describe('AiSettings', () => {
  /**
   * The whole rule of the slice, on the one screen where it would be most tempting to explain
   * the feature that is not there: a server with no provider shows no switch, no counter, no
   * privacy paragraph and no heading.
   * Mutation: render the card unconditionally -> every `queryByText` assertion here fails.
   */
  it('shows nothing at all on a server with no AI', async () => {
    await renderWithRouter(<AiSettings />)
    // The capability query has to have answered before "nothing is rendered" means anything.
    await new Promise((r) => setTimeout(r, 0))
    expect(screen.queryByRole('switch')).not.toBeInTheDocument()
    expect(screen.queryByText(/draft items from photos/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/configured AI provider/i)).not.toBeInTheDocument()
    expect(screen.queryByText(/free AI draft/i)).not.toBeInTheDocument()
  })

  it('offers the switch, on, on a server that has AI', async () => {
    withAi()
    await renderWithRouter(<AiSettings />)
    const toggle = await screen.findByRole('switch', {
      name: 'Draft items from photos automatically',
    })
    expect(toggle).toBeChecked()
  })

  /**
   * Turning it off is what gets remembered; the storage key is asserted because that is the
   * contract with every other reader of it.
   * Mutation: drop the `onChange` handler -> `toBeChecked()` still holds after the click and
   * the `localStorage` assertion fails.
   */
  it('remembers the choice in this browser', async () => {
    withAi()
    await renderWithRouter(<AiSettings />)
    const toggle = await screen.findByRole('switch', {
      name: 'Draft items from photos automatically',
    })
    await userEvent.click(toggle)
    expect(toggle).not.toBeChecked()
    expect(window.localStorage.getItem(AUTO_DRAFT_KEY)).toBe('off')
  })

  /**
   * The counter, and the plural rule, on the page where somebody goes to find out how many they
   * have left. `null` is no counter -- an `all` server or an exempted address -- and the line
   * must be absent rather than showing a zero.
   * Mutation: render `draftsLeft(mine.taste_remaining ?? 0)` -> the `queryByText` in the second
   * half fails on "0 free AI drafts left" being present.
   */
  it('shows the remaining count when there is one, and no line when there is not', async () => {
    withAi()
    server.use(
      http.get(`${base}/me/ai`, () =>
        HttpResponse.json(myAi({ access: 'taste', taste_remaining: 1 })),
      ),
    )
    const first = await renderWithRouter(<AiSettings />)
    expect(await screen.findByText('1 free AI draft left')).toBeInTheDocument()
    first.unmount()

    server.use(http.get(`${base}/me/ai`, () => HttpResponse.json(myAi())))
    await renderWithRouter(<AiSettings />)
    await screen.findByRole('switch', { name: 'Draft items from photos automatically' })
    expect(screen.queryByText(/free AI draft/i)).not.toBeInTheDocument()
  })

  /**
   * The privacy paragraph names the provider the server is configured with, and the "generic
   * model" label appears beside AI on exactly the servers that are not Anthropic.
   * Mutation: read `generic` from nowhere and hard-code `false` -> the second half fails on
   * "your own endpoint" being absent.
   */
  it('names the provider, and labels a generic one', async () => {
    withAi()
    const first = await renderWithRouter(<AiSettings />)
    expect(await screen.findByText(/Provider: Anthropic\./)).toBeInTheDocument()
    expect(screen.queryByText('generic model')).not.toBeInTheDocument()
    first.unmount()

    withAi({ generic: true })
    await renderWithRouter(<AiSettings />)
    expect(await screen.findByText(/Provider: your own endpoint\./)).toBeInTheDocument()
    expect(screen.getByText('generic model')).toBeInTheDocument()
  })
})
```

Add to `ui/web/src/routes/account/AccountPage.test.tsx`, at the end of the `describe('AccountPage', …)` block:

```ts
  /**
   * The account page is where a reader would look for AI, so it is where "nothing is visible"
   * has to hold as a property of the PAGE rather than of a component nobody placed. The default
   * MSW server has no provider.
   * Mutation: render `<AiSettings />` unconditionally by deleting its `ai.drafts` guard -> the
   * `queryByRole('switch')` assertion fails.
   */
  it('says nothing about AI on a server that has none', async () => {
    await mountAccount()
    await screen.findByRole('button', { name: 'Save name' })
    expect(screen.queryByRole('switch')).not.toBeInTheDocument()
    expect(screen.queryByText(/configured AI provider/i)).not.toBeInTheDocument()
  })
```

- [ ] **Step 2: Run them, see them fail**

Run: `git add ui/web/src/ai/AiSettings.test.tsx ui/web/src/routes/account/AccountPage.test.tsx && git commit -m "test(ui): the account page AI card and its absence" && git push`

Run: `w0-build feat/ui-ai-capability 'cd ui/web && npm ci && npx vitest run src/ai/AiSettings.test.tsx src/routes/account/AccountPage.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`. `src/ai/AiSettings.test.tsx` fails on "Failed to resolve import "@/ai/AiSettings""; `src/routes/account/AccountPage.test.tsx` passes its new test already (nothing renders an AI card yet) and every other test there is green — record that, because it is what makes the mutation in Step 5 meaningful.

- [ ] **Step 3: The card, and its place on the page**

Create `ui/web/src/ai/AiSettings.tsx`:

```tsx
import { Group, Paper, Stack, Switch, Text, Title } from '@mantine/core'
import type { ReactNode } from 'react'

import { useAi } from '@/api/useServerInfo'

import { AUTO_DRAFT_LABEL, GENERIC_MODEL, draftsLeft, privacyCopy } from './copy'
import { useAutoDraft } from './prefs'
import { useMyAi } from './useAi'

/**
 * Everything about AI that belongs to the account rather than to an inventory: the switch, what
 * is left of the free allowance, and what actually leaves this machine when a photo is drafted.
 *
 * It takes no props. The capability, the allowance and the preference are three different
 * sources and the account page has no business knowing any of them; its job is to say where
 * this card sits. On a server with no provider the whole card is `null` -- not a disabled
 * switch, not an explanation of a feature that is not installed -- which is the "AI is
 * invisible when no provider is configured" rule at its most visible surface.
 */
export function AiSettings(): ReactNode {
  const ai = useAi()
  const [autoDraft, setAutoDraft] = useAutoDraft()
  const mine = useMyAi(ai.drafts)

  if (!ai.drafts) return null

  const remaining = mine.data?.taste_remaining ?? null

  return (
    <Paper withBorder radius="lg" p="md" bg="var(--taldro-surface)">
      <Stack gap="sm">
        <Group gap="sm" align="center" wrap="wrap">
          <Title order={2} fz="lg">
            AI drafts
          </Title>
          {/* Not colour, not an icon: the word, beside the heading it qualifies. `generic` comes
              from the SERVER's capability document and never from a draft body -- one source,
              so this card and the create form can never disagree about it. */}
          {ai.generic ? (
            <Text size="sm" c="dimmed">
              {GENERIC_MODEL}
            </Text>
          ) : null}
        </Group>

        <Switch
          checked={autoDraft}
          onChange={(e) => setAutoDraft(e.currentTarget.checked)}
          label={AUTO_DRAFT_LABEL}
        />

        {/* `null` is "no counter" -- an `all` server, or an address the operator exempted -- and
            is not zero. A line reading "0 free AI drafts left" to somebody with unlimited use
            would be worse than no line. */}
        {remaining === null ? null : (
          <Text size="sm" c="dimmed">
            {draftsLeft(remaining)}
          </Text>
        )}

        <Text size="sm" c="dimmed">
          {privacyCopy(ai.generic)}
        </Text>
      </Stack>
    </Paper>
  )
}
```

In `ui/web/src/routes/account/AccountPage.tsx`, add to the imports (in the `@/` group, alphabetically before `@/auth/useSession`):

```ts
import { AiSettings } from '@/ai/AiSettings'
```

and insert between the closing `</Paper>` of the password card and `<DangerZone title="Delete your account">`:

```tsx
      <AiSettings />

```

- [ ] **Step 4: Run them, see them pass**

Run: `git add ui/web/src/ai/AiSettings.tsx ui/web/src/routes/account/AccountPage.tsx && git commit -m "feat(ui): the account page AI card, invisible without a provider" && git push`

Run: `w0-build feat/ui-ai-capability 'cd ui/web && npm ci && npx vitest run src/ai src/api src/routes/account; echo "EXIT=$?"'`

Expected: `EXIT=0`.

- [ ] **Step 5: Run the mutation, see it break the named assertion**

Mutation: in `ui/web/src/ai/AiSettings.tsx`, delete the line `if (!ai.drafts) return null`.

Run: `w0-build feat/ui-ai-capability 'cd ui/web && npm ci && npx vitest run src/ai/AiSettings.test.tsx src/routes/account/AccountPage.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`, two failures: `shows nothing at all on a server with no AI` on `expect(screen.queryByRole('switch')).not.toBeInTheDocument()`, and `says nothing about AI on a server that has none` on the same assertion. Revert.

- [ ] **Step 6: Format, commit, and the whole local gate**

Run: `w0-build feat/ui-ai-capability 'cd ui/web && npm ci && npx prettier --write src/ai/AiSettings.tsx src/ai/AiSettings.test.tsx src/routes/account/AccountPage.tsx src/routes/account/AccountPage.test.tsx && cd ../.. && git diff -- ui/web; echo "EXIT=$?"'`

Apply the printed diff locally, then: `git add ui/web/src/ai/AiSettings.tsx ui/web/src/ai/AiSettings.test.tsx ui/web/src/routes/account/AccountPage.tsx ui/web/src/routes/account/AccountPage.test.tsx && git commit -m "style(ui): prettier on the account AI card" && git push`

Run: `w0-build feat/ui-ai-capability 'cd ui/web && npm ci && cd ../.. && mise run ui:check; echo "EXIT=$?"'`

Expected: `EXIT=0` — `ui:client:check` clean (this lane changed no generated file), `npm run build` clean, ESLint and Prettier clean, `tsc --noEmit` clean, `vitest run` all green, and `ui/server`'s `cargo` suite untouched and green.

- [ ] **Step 7: PR 1**

Run: `gh pr create --title "feat(ui): the server's AI capability, the draft switch and the privacy copy" --body "$(cat <<'EOF'
Slice 1 of AI on the web, part one: everything except the create form.

**What it does**
- `GET /api/v1/server` is consumed for the first time (`src/api/useServerInfo.ts`). `useAi()` is the one place the app decides whether AI exists, and it answers "no AI" while the query is loading and after it fails — so nothing about AI can flash onto a server that has none.
- `GET /api/v1/me/ai` and `POST /api/v1/inventories/{inv}/ai/draft` get their hooks (`src/ai/useAi.ts`). The draft mutation re-reads the allowance after every attempt, successful or not, and re-reads the capability document when the route answers `503 ai_disabled`.
- `rate_limited` and `bad_gateway` join `ERROR_CODES`. Both were already producible by the API and neither had a home: 429 fell through to `bad_request` and 502 to `unavailable`, which the retry policy acts on.
- Every user-visible AI string lives in `src/ai/copy.ts`, one module, so the Android lane's strings can be diffed against it.
- The "Draft items from photos automatically" switch, default on, stored per browser in `localStorage` behind a try/catch — the same shape as `taldro.lastInventory`. No token and no server state in page storage; this is a boolean about this browser's behaviour.
- The account page grows one card: the switch, the remaining-drafts line, the "generic model" label and the privacy paragraph. On a server with no provider the card is `null`.

**How it was verified**
- `mise run ui:check` on the build host: EXIT=0.
- Mutations run, each seen red and reverted:
  - drop `'rate_limited'` from `ERROR_CODES` → `branches on the codes an AI draft can answer with` fails on `expect(limited.code).toBe('rate_limited')`.
  - `failureLine` returns `DRAFT_FAILED` unconditionally → `tells the two answerable refusals apart from every other failure` fails on `expect(failureLine(forbidden('ai_allowance_used'))).toBe(ALLOWANCE_USED)`.
  - delete `if (!ai.drafts) return null` from `AiSettings` → `shows nothing at all on a server with no AI` and `says nothing about AI on a server that has none` both fail on `expect(screen.queryByRole('switch')).not.toBeInTheDocument()`.

**Deliberately left out**
- The create form. That is PR 2.
- Ask taldro: `ai.ask` is `false` in this release and nothing reads it.
- `AiDraft.confidence` and `AiDraft.from_image` are in the type and read by nothing; the reasoning is in the plan's decided questions.
EOF
)"`

Run: `gh pr checks <url> --watch --fail-fast` in the foreground.

Run: `gh pr diff <n> --name-only` — it must list only paths under `ui/web/`.

Run: `gh pr merge --squash`.

---

## Task 4: The proxy's upstream timeout has to outlive an AI call

**Files:**
- Modify: `ui/server/src/config.rs` (the constants at the top, `Config`, its `Debug`, `from_source`), `ui/server/src/proxy.rs` (the `UPSTREAM_TIMEOUT` constant and its two uses), `ui/server/tests/common/mod.rs` (the `Config` literal in `harness_with`), `ui/server/tests/proxy.rs` (the wedged-upstream test, plus one new test)
- Branch: `feat/ui-ai-photo-draft` (start it here: `git switch main && git pull && git switch -c feat/ui-ai-photo-draft`)

**Interfaces:**
- Produces in `ui/server/src/config.rs`:
  ```rust
  pub const API_REQUEST_TIMEOUT: std::time::Duration;   // 30 s, the API's own
  pub const DEFAULT_UPSTREAM_TIMEOUT: std::time::Duration;  // 45 s
  pub struct Config { /* … */ pub upstream_timeout: std::time::Duration }
  ```
  and the environment variable `TALDRO_UI_UPSTREAM_TIMEOUT_SECS`, optional, `1..=120`, refused at startup outside that.
- Consumes nothing new. `ui/server/src/proxy.rs` reads `state.cfg.upstream_timeout` where it read the constant.

**Why this is in this plan at all.** `POST /inventories/{inv}/ai/draft` is the first request under `/api/v1/**` that legitimately takes tens of seconds. The API bounds itself: `TALDRO_AI_TIMEOUT` defaults to 25 s and is refused at startup unless it is strictly below the API's own 30 s request timeout, so the API always answers — a hung provider comes back as `502 bad_gateway` with `details.reason = "ai_provider"` at about 25 s. The proxy's own `UPSTREAM_TIMEOUT` is 30 s and it wraps `client.request(out)`, which **includes streaming the request body upstream**. A 3 MB base64 photo on a 2 Mbit/s mobile uplink is about twelve seconds of that budget before the provider is even called. 12 + 25 is 37, and the proxy turns the API's careful 502 into a 504 the browser sees as `timeout` — after the API has already reserved and settled a ledger row, so the person has spent an allowance and been told nothing about why. The fix is one number and it is not a matter of taste: the proxy's ceiling has to be above the API's own, because the API is the one that is authoritative about how long a request may take.

- [ ] **Step 1: The failing tests**

In `ui/server/tests/proxy.rs`, replace the first comment line of `a_wedged_upstream_is_a_504_and_not_a_503_or_a_500` (`// \`proxy::UPSTREAM_TIMEOUT\` is 30s, which no test should sit through, …`) with:

```rust
    // The default upstream timeout is 45s, which no test should sit through, so what is asserted
```

and add these two tests at the end of the file:

```rust
/// The proxy's ceiling has to be ABOVE the API's own request timeout, or the proxy decides the
/// answer to a request the API was still going to answer properly.
///
/// This is not an abstract preference. `POST /inventories/{inv}/ai/draft` calls a model provider
/// with `TALDRO_AI_TIMEOUT` (25s by default, and refused at startup unless it is strictly under
/// the API's 30s request timeout), so the API always answers -- a hung provider becomes a
/// `502 bad_gateway` with `details.reason = "ai_provider"` at about 25s. The proxy's budget also
/// covers streaming the request body upstream, and a 3 MB photo on a mobile uplink is seconds of
/// it. At the old 30s the proxy would turn that 502 into a 504 the SPA reads as `timeout`, after
/// the API had already charged the person's AI allowance for the call.
///
/// Mutation: set `DEFAULT_UPSTREAM_TIMEOUT` back to 30s -> this fails on the `>` assertion.
#[test]
fn the_proxy_outlives_the_api_it_proxies() {
    assert!(
        taldro_ui::config::DEFAULT_UPSTREAM_TIMEOUT > taldro_ui::config::API_REQUEST_TIMEOUT,
        "the proxy ({:?}) must not give up before the API ({:?}) has answered",
        taldro_ui::config::DEFAULT_UPSTREAM_TIMEOUT,
        taldro_ui::config::API_REQUEST_TIMEOUT,
    );
}

/// And the timeout still bites. Raising a ceiling is only safe if the ceiling is still a ceiling:
/// an upstream that accepts the connection and then wedges must still be given up on, or a proxy
/// task and the browser connection behind it are held for as long as the kernel keeps the socket.
///
/// Mutation: drop the `tokio::time::timeout` wrapper in `proxy::authed` -> this test hangs and
/// fails on nextest's slow-timeout rather than on an assertion, which is still red and still
/// names this test.
#[tokio::test]
async fn a_configured_timeout_still_turns_a_wedged_upstream_into_a_504() {
    let h = harness_with(|mut c| {
        c.upstream_timeout = std::time::Duration::from_millis(150);
        c
    })
    .await;
    Mock::given(method("GET"))
        .and(path("/api/v1/me"))
        .respond_with(
            ResponseTemplate::new(200).set_delay(std::time::Duration::from_secs(2)),
        )
        .mount(&h.upstream)
        .await;

    let (status, headers, body) = send(&h.app, get("/api/v1/me")).await;
    assert_eq!(status, StatusCode::GATEWAY_TIMEOUT, "{:?}", body);
    assert!(
        !headers.contains_key("retry-after"),
        "a wedged upstream is not a capacity blip that clears in a second"
    );
    let text = String::from_utf8_lossy(&body);
    assert!(text.contains(r#""code":"timeout""#), "{text}");
}
```

- [ ] **Step 2: Run them, see them fail**

Run: `git add ui/server/tests/proxy.rs && git commit -m "test(ui): the proxy must outlive the API's own request timeout" && git push -u origin feat/ui-ai-photo-draft`

Run: `w0-build feat/ui-ai-photo-draft 'cd ui/server && cargo nextest run --test proxy; echo "EXIT=$?"'`

Expected: `EXIT=101` — a compile error: `taldro_ui::config::DEFAULT_UPSTREAM_TIMEOUT` and `API_REQUEST_TIMEOUT` do not exist, and `Config` has no field `upstream_timeout`.

- [ ] **Step 3: The configurable timeout**

In `ui/server/src/config.rs`, after `pub const DEFAULT_COOKIE_TTL_DAYS: i64 = 30;`:

```rust
/// The API's own request timeout (`api/src/lib.rs`'s `REQUEST_TIMEOUT`). Stated here so the
/// relationship below is a compiled assertion rather than a comment two repositories apart.
pub const API_REQUEST_TIMEOUT: std::time::Duration = std::time::Duration::from_secs(30);

/// How long one upstream request may take before this proxy gives up on it.
///
/// It is **above** `API_REQUEST_TIMEOUT` on purpose, and the AI draft is what forced it there.
/// The API bounds every request at 30s and bounds its provider call strictly below that
/// (`TALDRO_AI_TIMEOUT`, 25s by default), so a hung provider is a `502 bad_gateway` the API
/// writes itself, with a reason in `details`. The proxy's budget also covers streaming the
/// request body upstream, and the draft body is a photograph: a few megabytes on a mobile uplink
/// is seconds before the provider is even called. At the API's own 30s this proxy would decide
/// the answer first, and a careful 502 would reach the browser as a 504 after the person's AI
/// allowance had already been spent.
///
/// 45s leaves the API fifteen seconds of headroom over its own ceiling, which is more than any
/// upload this proxy accepts can consume (its body limit is ~13.4 MiB), and stays under what a
/// person will sit through before reloading.
pub const DEFAULT_UPSTREAM_TIMEOUT: std::time::Duration = std::time::Duration::from_secs(45);
```

Add to `Config`, after `pub max_body_bytes: usize,`:

```rust
    /// `TALDRO_UI_UPSTREAM_TIMEOUT_SECS`, 1 to 120, default [`DEFAULT_UPSTREAM_TIMEOUT`]. The
    /// only reason to set it is an API configured with an unusually long `TALDRO_AI_TIMEOUT`;
    /// the default is correct for both taldro environments, which is why no chart value sets it.
    pub upstream_timeout: std::time::Duration,
```

Add to the hand-written `Debug`, after the `max_body_bytes` line:

```rust
            .field("upstream_timeout", &self.upstream_timeout)
```

In `from_source`, beside the other optional numeric values, and before the `Config { … }` literal is built:

```rust
        // Absent is the default; present and unparseable, zero, or over two minutes is a refusal
        // at startup rather than a proxy that quietly gives up on every AI draft.
        let upstream_timeout = match get("TALDRO_UI_UPSTREAM_TIMEOUT_SECS") {
            None => DEFAULT_UPSTREAM_TIMEOUT,
            Some(raw) => {
                let secs: u64 = raw.trim().parse().map_err(|_| ConfigError::Invalid {
                    var: "TALDRO_UI_UPSTREAM_TIMEOUT_SECS",
                    why: format!("not a whole number of seconds: {raw}"),
                })?;
                if !(1..=120).contains(&secs) {
                    return Err(ConfigError::Invalid {
                        var: "TALDRO_UI_UPSTREAM_TIMEOUT_SECS",
                        why: format!("must be 1 to 120 seconds, got {secs}"),
                    });
                }
                std::time::Duration::from_secs(secs)
            }
        };
```

and add `upstream_timeout,` to the `Config { … }` literal it returns.

In `ui/server/src/proxy.rs`, delete the `pub const UPSTREAM_TIMEOUT: std::time::Duration = std::time::Duration::from_secs(30);` line together with its doc comment (the comment now lives on `config::DEFAULT_UPSTREAM_TIMEOUT`), and change the two uses:

```rust
    let res = match tokio::time::timeout(state.cfg.upstream_timeout, state.client.request(out)).await
    {
        Err(_elapsed) => {
            tracing::warn!(
                timeout_secs = state.cfg.upstream_timeout.as_secs(),
                "upstream did not answer within the timeout"
            );
            return Err(UiError::gateway_timeout());
        }
```

In `ui/server/tests/common/mod.rs`, add to the `Config { … }` literal in `harness_with`, after `max_body_bytes: DEFAULT_MAX_BODY_BYTES,`:

```rust
        upstream_timeout: taldro_ui::config::DEFAULT_UPSTREAM_TIMEOUT,
```

- [ ] **Step 4: Run them, see them pass**

Run: `git add ui/server/src/config.rs ui/server/src/proxy.rs ui/server/tests/common/mod.rs && git commit -m "fix(ui): the proxy outlives the API's request timeout, for the AI draft" && git push`

Run: `w0-build feat/ui-ai-photo-draft 'cd ui/server && cargo nextest run; echo "EXIT=$?"'`

Expected: `EXIT=0`, the whole `ui/server` suite green including both new tests.

- [ ] **Step 5: Run the mutation, see it break the named assertion**

Mutation: in `ui/server/src/config.rs`, change `DEFAULT_UPSTREAM_TIMEOUT` to `std::time::Duration::from_secs(30)`.

Run: `w0-build feat/ui-ai-photo-draft 'cd ui/server && cargo nextest run --test proxy the_proxy_outlives; echo "EXIT=$?"'`

Expected: `EXIT=100`, `the_proxy_outlives_the_api_it_proxies` fails on `the proxy (30s) must not give up before the API (30s) has answered`. Revert.

- [ ] **Step 6: Gate and commit**

Run: `w0-build feat/ui-ai-photo-draft 'cd ui/server && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo deny --config ../../deny.toml check; echo "EXIT=$?"'`

Expected: `EXIT=0`. If `cargo fmt --check` fails, run `w0-build feat/ui-ai-photo-draft 'cd ui/server && cargo fmt && cd ../.. && git diff -- ui/server; echo "EXIT=$?"'`, apply the diff locally, and commit it as `style(ui): cargo fmt on the proxy timeout`.

Run: `git add ui/server/tests/proxy.rs && git commit -m "test(ui): the configured timeout still turns a wedged upstream into a 504" && git push`

---

## Task 5: `draftState.ts` — what a draft fills, what it never touches, and when a mark clears

**Files:**
- Create: `ui/web/src/ai/draftState.ts`, `ui/web/src/ai/draftState.test.ts`
- Branch: `feat/ui-ai-photo-draft` (continues Task 4)

**Interfaces:**
- Consumes `api/patch.ts`: `ItemForm`; `api/types.ts`: `AiDraft`; `ai/copy.ts`: `DRAFTED`.
- Produces:
  ```ts
  export interface DraftState {
    form: ItemForm
    /** `'name'`, `'description'`, `` `properties.${key}` `` — the fields a draft filled and a person has not touched since. */
    marks: ReadonlySet<string>
    /** The tags the draft suggested and nobody has accepted or dismissed yet. */
    suggested: readonly string[]
  }
  export function applyDraft(state: DraftState, draft: AiDraft): DraftState
  export function edited(state: DraftState, form: ItemForm): DraftState
  export function acceptTag(state: DraftState, tag: string): DraftState
  export function draftedMark(marks: ReadonlySet<string>, field: string): { description?: string }
  ```

- [ ] **Step 1: The failing tests**

Create `ui/web/src/ai/draftState.test.ts`:

```ts
import { describe, expect, it } from 'vitest'

import type { ItemForm } from '@/api/patch'
import type { AiDraft } from '@/api/types'
import { acceptTag, applyDraft, draftedMark, edited } from '@/ai/draftState'
import type { DraftState } from '@/ai/draftState'

const EMPTY_FORM: ItemForm = {
  name: '',
  description: '',
  quantity: 1,
  tags: [],
  properties: {},
  parentId: null,
  image: undefined,
  number: '',
}

const DRAFT: AiDraft = {
  name: 'Cordless drill',
  description: 'An 18 V cordless drill.',
  properties: { brand: 'Bosch', colour: 'blue' },
  tags: ['tool', 'power'],
  serial: 'SN-4711',
  barcode: '4006381333931',
  confidence: 0.82,
  from_image: ['name', 'serial'],
  model: 'fake-vision',
  generic: false,
}

function fresh(over: Partial<ItemForm> = {}): DraftState {
  return { form: { ...EMPTY_FORM, ...over }, marks: new Set<string>(), suggested: [] }
}

describe('applyDraft', () => {
  /**
   * The happy path, and the whole shape of the feature: the two text fields fill, the properties
   * merge, the visible serial and barcode land in the properties editor beside them, and every
   * one of them is marked. The tags are NOT applied -- they are offered.
   * Mutation: add `form.tags = [...draft.tags]` -> the `tags` assertion fails.
   */
  it('fills an empty form and marks everything it filled', () => {
    const next = applyDraft(fresh(), DRAFT)
    expect(next.form.name).toBe('Cordless drill')
    expect(next.form.description).toBe('An 18 V cordless drill.')
    expect(next.form.properties).toEqual({
      brand: 'Bosch',
      colour: 'blue',
      serial: 'SN-4711',
      barcode: '4006381333931',
    })
    expect(next.form.tags).toEqual([])
    expect(next.suggested).toEqual(['tool', 'power'])
    expect([...next.marks].sort()).toEqual([
      'description',
      'name',
      'properties.barcode',
      'properties.brand',
      'properties.colour',
      'properties.serial',
    ])
  })

  /**
   * A guess never proposes a place, never invents a quantity, never claims a number and never
   * replaces the photograph it was made from. The number in particular shares the tag namespace:
   * a drafted one could take a label off something in the trash.
   * Mutation: set `form.parentId = null` unconditionally inside `applyDraft` -> the `parentId`
   * assertion fails for the shelf this form was opened inside.
   */
  it('proposes no place, no quantity, no number and no photo', () => {
    const inside = fresh({
      parentId: 'ffffffff-ffff-7fff-8fff-ffffffffffff',
      quantity: 6,
      number: '000-042',
      image: { base64: 'QUJD', mime: 'image/jpeg' },
    })
    const next = applyDraft(inside, DRAFT)
    expect(next.form.parentId).toBe('ffffffff-ffff-7fff-8fff-ffffffffffff')
    expect(next.form.quantity).toBe(6)
    expect(next.form.number).toBe('000-042')
    expect(next.form.image).toEqual({ base64: 'QUJD', mime: 'image/jpeg' })
  })

  /**
   * What a person typed survives a draft. This is the rule that makes the automatic draft safe
   * to fire on a form somebody is already halfway through: a name that was typed is never
   * replaced, and a property key that was typed keeps its value.
   * Mutation: drop the `replaceable` guard -> the `name` assertion reads 'Cordless drill'.
   */
  it('never overwrites what a person typed, and never marks it', () => {
    const typed = fresh({ name: 'The good drill', properties: { colour: 'red' } })
    const next = applyDraft(typed, DRAFT)
    expect(next.form.name).toBe('The good drill')
    expect(next.form.properties['colour']).toBe('red')
    expect(next.marks.has('name')).toBe(false)
    expect(next.marks.has('properties.colour')).toBe(false)
    // And what it did fill is still filled and still marked.
    expect(next.form.description).toBe('An 18 V cordless drill.')
    expect(next.marks.has('description')).toBe(true)
  })

  /**
   * A retry -- the manual action after a first draft -- may replace a value that is still
   * marked, because nobody has confirmed it. "Still marked" is exactly "not yet a person's".
   * Mutation: treat every non-empty value as untouchable -> the second `name` assertion fails.
   */
  it('replaces a value that is still only drafted', () => {
    const first = applyDraft(fresh(), DRAFT)
    const second = applyDraft(first, { ...DRAFT, name: 'Impact driver' })
    expect(second.form.name).toBe('Impact driver')
    expect(second.marks.has('name')).toBe(true)
  })

  /** A draft with nothing to say about a field leaves it alone rather than blanking it. */
  it('ignores an empty field of the draft', () => {
    const next = applyDraft(fresh({ description: '' }), {
      ...DRAFT,
      description: '   ',
      properties: {},
    })
    expect(next.form.description).toBe('')
    expect(next.marks.has('description')).toBe(false)
  })

  /** A tag already in the editor is not offered a second time. */
  it('offers only the suggestions that are not already tags', () => {
    const next = applyDraft(fresh({ tags: ['tool'] }), DRAFT)
    expect(next.suggested).toEqual(['power'])
  })
})

describe('edited', () => {
  /**
   * Editing a field clears its mark, and clears ONLY its mark. That is what makes "drafted" mean
   * "nobody has looked at this yet" rather than "a machine touched this once".
   * Mutation: return `state.marks` unchanged -> the first `has('name')` assertion fails.
   */
  it('clears the mark of the field that changed and of no other', () => {
    const drafted = applyDraft(fresh(), DRAFT)
    const typed = edited(drafted, { ...drafted.form, name: 'The good drill' })
    expect(typed.marks.has('name')).toBe(false)
    expect(typed.marks.has('description')).toBe(true)
    expect(typed.marks.has('properties.brand')).toBe(true)
  })

  it('clears a property mark when its value is edited, renamed or removed', () => {
    const drafted = applyDraft(fresh(), DRAFT)

    const changed = edited(drafted, {
      ...drafted.form,
      properties: { ...drafted.form.properties, brand: 'Makita' },
    })
    expect(changed.marks.has('properties.brand')).toBe(false)
    expect(changed.marks.has('properties.colour')).toBe(true)

    const withoutBrand = { ...drafted.form.properties }
    delete withoutBrand['brand']
    const removed = edited(drafted, { ...drafted.form, properties: withoutBrand })
    expect(removed.marks.has('properties.brand')).toBe(false)
    expect(removed.marks.has('properties.colour')).toBe(true)
  })

  it('leaves every mark alone when nothing changed', () => {
    const drafted = applyDraft(fresh(), DRAFT)
    const same = edited(drafted, { ...drafted.form })
    expect([...same.marks].sort()).toEqual([...drafted.marks].sort())
  })
})

describe('acceptTag', () => {
  /**
   * Accepting a suggestion is the person's act, so the tag lands in the editor unmarked: a
   * "drafted" badge on a tag somebody deliberately clicked would say the opposite of the truth.
   * Mutation: add `'tags'` to the marks here -> the `marks.size` assertion fails.
   */
  it('moves one suggestion into the tag editor, unmarked', () => {
    const drafted = applyDraft(fresh(), DRAFT)
    const before = drafted.marks.size
    const next = acceptTag(drafted, 'power')
    expect(next.form.tags).toEqual(['power'])
    expect(next.suggested).toEqual(['tool'])
    expect(next.marks.size).toBe(before)
  })

  it('does not add a tag the editor already holds', () => {
    const state = { ...fresh({ tags: ['power'] }), suggested: ['power'] }
    const next = acceptTag(state, 'power')
    expect(next.form.tags).toEqual(['power'])
    expect(next.suggested).toEqual([])
  })
})

describe('draftedMark', () => {
  it('is the word, in the slot, for a marked field and nothing for an unmarked one', () => {
    const marks = new Set(['name'])
    expect(draftedMark(marks, 'name')).toEqual({ description: 'drafted' })
    expect(draftedMark(marks, 'description')).toEqual({})
  })
})
```

- [ ] **Step 2: Run it, see it fail**

Run: `git add ui/web/src/ai/draftState.test.ts && git commit -m "test(ui): what a draft fills, what it never touches, and when a mark clears" && git push`

Run: `w0-build feat/ui-ai-photo-draft 'cd ui/web && npm ci && npx vitest run src/ai/draftState.test.ts; echo "EXIT=$?"'`

Expected: `EXIT=1`, "Failed to resolve import "@/ai/draftState"".

- [ ] **Step 3: The reducer**

Create `ui/web/src/ai/draftState.ts`:

```ts
import type { ItemForm } from '@/api/patch'
import type { AiDraft } from '@/api/types'

import { DRAFTED } from './copy'

/**
 * The create form, plus the two things a draft adds to it: which fields it filled, and which
 * tags it wants to suggest.
 *
 * One state object rather than three, because the three are decided together: whether a field
 * may be filled depends on whether it is marked, and clearing a mark depends on what the form
 * held a moment ago. Split across three `useState` calls, `NewPage` would have to read one
 * piece of state inside another's updater -- which React's updaters may not do, and which
 * StrictMode's double-invocation punishes.
 */
export interface DraftState {
  form: ItemForm
  /**
   * `'name'`, `'description'` and `` `properties.${key}` ``. A field is in here while it holds
   * what a draft put there and nobody has changed it since, which is exactly the set the screen
   * marks "drafted".
   */
  marks: ReadonlySet<string>
  /** The tags the draft proposed that are neither accepted nor already in the editor. */
  suggested: readonly string[]
}

/**
 * May a draft write here? Only into a field that is empty, or one that still carries a mark --
 * which is the same as "nobody has confirmed this value".
 *
 * This is what makes the automatic draft safe to fire on a form that is already being typed
 * into, and what makes the manual retry useful after one: a name somebody typed survives every
 * draft, and a name the last draft produced is replaced by the next one.
 */
function replaceable(value: string | undefined, marked: boolean): boolean {
  return value === undefined || value.trim() === '' || marked
}

/**
 * The draft, onto the form.
 *
 * What it never does, and each for a reason that is not style:
 *   - **a place.** `parentId` is where the person opened the form, and no photograph knows where
 *     a thing belongs. The spec forbids proposing one.
 *   - **a quantity.** The draft has no field for it and 1 is already the default.
 *   - **a number.** Numbers share the tags' namespace, and a drafted one could take a printed
 *     label off an item sitting in the trash (`api/src/items/tags.rs::replace_tags`).
 *   - **a tag.** Same namespace, same hazard, plus a 409 on the second identical box. They are
 *     offered instead; see `acceptTag`.
 *   - **the photo.** It is the input, not an output.
 *
 * `serial` and `barcode` are properties here. The item model has no field for either, they are
 * exactly the kind of "detail about the thing" the properties editor is for, and putting them
 * in the tag namespace would make every second identical box a conflict.
 *
 * `confidence` and `from_image` are read by nothing, on purpose. The mark follows what was
 * FILLED rather than what was read off the glass, because that is the set a person has to look
 * at; and a confidence percentage on a form has no action attached to it that "read it before
 * you press Create" does not already have.
 */
export function applyDraft(state: DraftState, draft: AiDraft): DraftState {
  const form: ItemForm = { ...state.form, properties: { ...state.form.properties } }
  const marks = new Set(state.marks)

  if (draft.name.trim() !== '' && replaceable(form.name, marks.has('name'))) {
    form.name = draft.name
    marks.add('name')
  }
  if (draft.description.trim() !== '' && replaceable(form.description, marks.has('description'))) {
    form.description = draft.description
    marks.add('description')
  }

  const drafted: Record<string, string> = { ...draft.properties }
  if (draft.serial != null && draft.serial.trim() !== '') drafted['serial'] = draft.serial
  if (draft.barcode != null && draft.barcode.trim() !== '') drafted['barcode'] = draft.barcode

  for (const [key, value] of Object.entries(drafted)) {
    const field = `properties.${key}`
    if (!replaceable(form.properties[key], marks.has(field))) continue
    form.properties[key] = value
    marks.add(field)
  }

  const suggested = draft.tags.filter((t) => !form.tags.includes(t))
  return { form, marks, suggested }
}

/**
 * The form changed. Every mark whose field no longer holds what the draft put there is dropped
 * -- which is the "editing a field clears its mark" rule, expressed once, for every field,
 * rather than in each control's handler where one of them would eventually be forgotten.
 *
 * A property key that was renamed or removed reads as `undefined` here and is therefore cleared,
 * which is correct: whatever the new key holds, it is not a value this draft produced under
 * this name.
 */
export function edited(state: DraftState, form: ItemForm): DraftState {
  const marks = new Set<string>()
  for (const field of state.marks) {
    if (field === 'name') {
      if (form.name === state.form.name) marks.add(field)
      continue
    }
    if (field === 'description') {
      if (form.description === state.form.description) marks.add(field)
      continue
    }
    const key = field.slice('properties.'.length)
    if (form.properties[key] === state.form.properties[key]) marks.add(field)
  }
  return { form, marks, suggested: state.suggested }
}

/**
 * One suggestion, accepted.
 *
 * It lands in the tag editor as an ordinary tag and carries NO mark: clicking it is the person's
 * act, and a "drafted" badge on it would claim the opposite. It leaves the suggestion list
 * either way, so a tag the editor already held is not offered twice.
 */
export function acceptTag(state: DraftState, tag: string): DraftState {
  const suggested = state.suggested.filter((t) => t !== tag)
  if (state.form.tags.includes(tag)) return { ...state, suggested }
  return { ...state, form: { ...state.form, tags: [...state.form.tags, tag] }, suggested }
}

/**
 * The mark, as Mantine's `description` slot. Spread it onto the control.
 *
 * `description` rather than a sibling paragraph for the same reason `fieldError` uses `error`:
 * Mantine renders it inside the input's own wrapper and writes the `aria-describedby` that ties
 * the two together (`core/Input/Input.mjs` appends its own aria attributes AFTER anything the
 * caller spreads, so a hand-wired one would be silently replaced). The mark is therefore real
 * text, announced with the field, and it moves with the field through any future layout.
 */
export function draftedMark(
  marks: ReadonlySet<string>,
  field: string,
): { description?: string } {
  return marks.has(field) ? { description: DRAFTED } : {}
}
```

- [ ] **Step 4: Run it, see it pass**

Run: `git add ui/web/src/ai/draftState.ts && git commit -m "feat(ui): the draft-to-form reducer, its marks and its tag suggestions" && git push`

Run: `w0-build feat/ui-ai-photo-draft 'cd ui/web && npm ci && npx vitest run src/ai/draftState.test.ts; echo "EXIT=$?"'`

Expected: `EXIT=0`, 11 tests passing.

- [ ] **Step 5: Run the mutation, see it break the named assertion**

Mutation: in `ui/web/src/ai/draftState.ts`, replace the body of `edited` with `return { form, marks: state.marks, suggested: state.suggested }`.

Run: `w0-build feat/ui-ai-photo-draft 'cd ui/web && npm ci && npx vitest run src/ai/draftState.test.ts; echo "EXIT=$?"'`

Expected: `EXIT=1`, `clears the mark of the field that changed and of no other` fails on `expect(typed.marks.has('name')).toBe(false)` with received `true`. Revert.

- [ ] **Step 6: Format and commit**

Run: `w0-build feat/ui-ai-photo-draft 'cd ui/web && npm ci && npx prettier --write src/ai/draftState.ts src/ai/draftState.test.ts && cd ../.. && git diff -- ui/web/src/ai; echo "EXIT=$?"'`

Apply the printed diff locally, then: `git add ui/web/src/ai/draftState.ts ui/web/src/ai/draftState.test.ts && git commit -m "style(ui): prettier on the draft reducer" && git push`

---

## Task 6: `PhotoDraft`, the tag suggestions and the property marks

**Files:**
- Create: `ui/web/src/ai/PhotoDraft.tsx`, `ui/web/src/ai/PhotoDraft.test.tsx`
- Modify: `ui/web/src/components/TagInput.tsx` (props, and a block after the add row), `ui/web/src/components/PropertiesEditor.tsx` (props, and the value input of each row), `ui/web/src/components/PropertiesEditor.test.tsx` (one new test at the end)
- Branch: `feat/ui-ai-photo-draft` (continues Task 5)

**Interfaces:**
- Consumes `api/errors.ts`: `ApiError`; `ai/copy.ts`: `DRAFTING`, `DRAFT_ACTION`, `GENERIC_MODEL`, `ALLOWANCE_USED`, `draftsLeft`, `failureLine`; `ai/draftState.ts`: `draftedMark`.
- Produces in `ui/web/src/ai/PhotoDraft.tsx`:
  ```ts
  export function PhotoDraft(props: {
    /** `null` while no photo is chosen: there is nothing to draft from, so the action is dead. */
    onDraft: (() => void) | null
    drafting: boolean
    error: ApiError | null
    /** `MyAi.taste_remaining`. `null` is "no counter", never "none left". */
    remaining: number | null
    generic: boolean
  }): ReactNode
  ```
- Produces on `TagInput`: two optional props, `suggested?: readonly string[]` and `onAccept?: (tag: string) => void`.
- Produces on `PropertiesEditor`: one optional prop, `drafted?: ReadonlySet<string>`.

- [ ] **Step 1: The failing tests**

Create `ui/web/src/ai/PhotoDraft.test.tsx`:

```tsx
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'

import { PhotoDraft } from '@/ai/PhotoDraft'
import { ApiError } from '@/api/errors'

import { render } from '../../test/render'

function forbidden(reason: string): ApiError {
  return new ApiError({ status: 403, code: 'forbidden', message: 'no', detail: { reason } })
}

const IDLE = { drafting: false, error: null, remaining: null, generic: false }

describe('PhotoDraft', () => {
  it('offers the action once a photo is there, and not before', () => {
    const { rerender } = render(<PhotoDraft {...IDLE} onDraft={null} />)
    expect(screen.getByRole('button', { name: 'Draft from photo' })).toBeDisabled()
    rerender(<PhotoDraft {...IDLE} onDraft={vi.fn()} />)
    expect(screen.getByRole('button', { name: 'Draft from photo' })).toBeEnabled()
  })

  it('runs the draft when the action is pressed', async () => {
    const onDraft = vi.fn()
    render(<PhotoDraft {...IDLE} onDraft={onDraft} />)
    await userEvent.click(screen.getByRole('button', { name: 'Draft from photo' }))
    expect(onDraft).toHaveBeenCalledTimes(1)
  })

  /**
   * The progress line is announced, not just drawn, and the action cannot be pressed twice --
   * a second draft while the first is in flight spends a second AI action for one photograph.
   * Mutation: drop `role="status"` from the progress line -> `getByRole('status')` fails.
   */
  it('says it is working, out loud, and refuses a second press meanwhile', () => {
    render(<PhotoDraft {...IDLE} drafting onDraft={vi.fn()} />)
    expect(screen.getByRole('status')).toHaveTextContent('Drafting from the photo…')
    expect(screen.getByRole('button', { name: 'Draft from photo' })).toBeDisabled()
  })

  /**
   * Every failure, as a line with a role, in words. Colour is not carrying any of this: the
   * text is the message, and `role="alert"` is what a screen reader hears.
   * Mutation: render the failure as `<Text c="danger">` with no role -> `getByRole('alert')`
   * fails on the first case.
   */
  it('has one line for a failure and two for the refusals somebody can act on', () => {
    const cases: [ApiError, string][] = [
      [new ApiError({ status: 502, code: 'bad_gateway', message: 'x' }), 'No draft this time'],
      [
        new ApiError({ status: 503, code: 'unavailable', message: 'x', detail: { reason: 'ai_busy' } }),
        'No draft this time',
      ],
      [new ApiError({ status: 429, code: 'rate_limited', message: 'x' }), 'No draft this time'],
      [new ApiError({ status: 504, code: 'timeout', message: 'x' }), 'No draft this time'],
      [new ApiError({ status: 0, code: 'network', message: 'x' }), 'No draft this time'],
      [forbidden('ai_allowance_used'), 'Your free AI drafts are used up.'],
      [forbidden('email_unverified'), 'Confirm your email address to use AI drafts.'],
    ]
    for (const [error, line] of cases) {
      const { unmount } = render(<PhotoDraft {...IDLE} error={error} onDraft={vi.fn()} />)
      expect(screen.getByRole('alert')).toHaveTextContent(line)
      unmount()
    }
  })

  /**
   * The counter sits beside the action, where the decision to press it is made. `null` is no
   * counter at all -- an `all` server or an exempted address -- and zero is a refusal in
   * advance: the request can only 403, so it is not made and the reason is on screen.
   * Mutation: render the button enabled at zero -> the `toBeDisabled` assertion fails.
   */
  it('counts down beside the action and stops offering it at zero', () => {
    const { rerender } = render(<PhotoDraft {...IDLE} remaining={2} onDraft={vi.fn()} />)
    expect(screen.getByText('2 free AI drafts left')).toBeInTheDocument()

    rerender(<PhotoDraft {...IDLE} remaining={1} onDraft={vi.fn()} />)
    expect(screen.getByText('1 free AI draft left')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Draft from photo' })).toBeEnabled()

    rerender(<PhotoDraft {...IDLE} remaining={0} onDraft={vi.fn()} />)
    expect(screen.getByRole('button', { name: 'Draft from photo' })).toBeDisabled()
    expect(screen.getByRole('alert')).toHaveTextContent('Your free AI drafts are used up.')
  })

  it('labels a generic model beside the action', () => {
    const { rerender } = render(<PhotoDraft {...IDLE} onDraft={vi.fn()} />)
    expect(screen.queryByText('generic model')).not.toBeInTheDocument()
    rerender(<PhotoDraft {...IDLE} generic onDraft={vi.fn()} />)
    expect(screen.getByText('generic model')).toBeInTheDocument()
  })
})
```

Add to `ui/web/src/components/PropertiesEditor.test.tsx`, at the end of its `describe`:

```ts
  /**
   * The mark lands on the row it belongs to and on no other, and it is the field's own
   * accessible description -- so it is announced with the value rather than floating beside it.
   * Mutation: spread `draftedMark` onto every row regardless of the key -> the `colour`
   * assertion fails on an accessible description of 'drafted'.
   */
  it('marks a drafted row and only that row', () => {
    render(
      <PropertiesEditor
        properties={{ brand: 'Bosch', colour: 'red' }}
        onChange={vi.fn()}
        errors={new Map()}
        drafted={new Set(['properties.brand'])}
      />,
    )
    expect(screen.getByLabelText('Value of brand')).toHaveAccessibleDescription('drafted')
    expect(screen.getByLabelText('Value of colour')).toHaveAccessibleDescription('')
  })
```

- [ ] **Step 2: Run them, see them fail**

Run: `git add ui/web/src/ai/PhotoDraft.test.tsx ui/web/src/components/PropertiesEditor.test.tsx && git commit -m "test(ui): the draft action, its lines and the drafted property mark" && git push`

Run: `w0-build feat/ui-ai-photo-draft 'cd ui/web && npm ci && npx vitest run src/ai/PhotoDraft.test.tsx src/components/PropertiesEditor.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`. `src/ai/PhotoDraft.test.tsx` fails on "Failed to resolve import "@/ai/PhotoDraft""; `src/components/PropertiesEditor.test.tsx` fails to typecheck at runtime with `Property 'drafted' does not exist` (Vitest reports it as the new test failing on the missing accessible description, because the unknown prop is dropped).

- [ ] **Step 3: The component and the two props**

Create `ui/web/src/ai/PhotoDraft.tsx`:

```tsx
import { Button, Group, Stack, Text } from '@mantine/core'
import type { ReactNode } from 'react'

import type { ApiError } from '@/api/errors'

import { ALLOWANCE_USED, DRAFTING, DRAFT_ACTION, GENERIC_MODEL, draftsLeft, failureLine } from './copy'

/**
 * Everything the create form says about drafting, under the photo picker: the action, how many
 * free drafts are left, whether the model is a generic one, what is happening now and what went
 * wrong.
 *
 * It owns no state and makes no request. The form owns the mutation, because the form is what
 * the answer changes; this component is what the person reads. That split is also why the
 * failure line is derived from the `ApiError` here rather than passed in as a string -- one
 * function, `failureLine`, decides which of the three sentences it is, and it is unit-tested
 * without a DOM.
 */
export function PhotoDraft({
  onDraft,
  drafting,
  error,
  remaining,
  generic,
}: {
  /** `null` while no photo has been chosen: there is nothing to draft from. */
  onDraft: (() => void) | null
  drafting: boolean
  error: ApiError | null
  /** `MyAi.taste_remaining`: `null` is "no counter", never "none left". */
  remaining: number | null
  generic: boolean
}): ReactNode {
  // Zero is a refusal this screen can make itself. The request could only come back 403
  // `ai_allowance_used`, so making it would spend a round trip to be told what is already known
  // -- and the same sentence is what the server's own 403 produces, through `failureLine`, when
  // the count here is stale because another device spent the last one.
  const exhausted = remaining === 0
  const line = error !== null ? failureLine(error) : exhausted ? ALLOWANCE_USED : null

  return (
    <Stack gap="xs" align="flex-start">
      <Group gap="sm" align="center" wrap="wrap">
        <Button
          type="button"
          variant="default"
          disabled={onDraft === null || drafting || exhausted}
          onClick={() => onDraft?.()}
        >
          {DRAFT_ACTION}
        </Button>
        {generic ? (
          <Text size="sm" c="dimmed">
            {GENERIC_MODEL}
          </Text>
        ) : null}
        {remaining === null ? null : (
          <Text size="sm" c="dimmed">
            {draftsLeft(remaining)}
          </Text>
        )}
      </Group>

      {/* `role="status"`, the same slot and the same politeness as the picker's "Resizing the
          photo…" directly above it. The two are never live at once -- the resize has finished
          before the draft is sent -- so the app's one-polite-region rule holds. */}
      {drafting ? (
        <Text size="sm" role="status">
          {DRAFTING}
        </Text>
      ) : null}

      {line === null ? null : (
        <Text size="sm" c="danger" role="alert">
          {line}
        </Text>
      )}
    </Stack>
  )
}
```

In `ui/web/src/components/TagInput.tsx`, add two props to the signature (after `conflict`):

```ts
  /**
   * Tags an AI draft proposed. They are OFFERED, never applied: a tag is unique per inventory
   * and shares its namespace with item numbers, so a guess applied silently either fails the
   * whole create with a 409 `tag_taken` on the second identical box, or takes a printed label
   * off something sitting in the trash (`api/src/items/tags.rs::replace_tags`). Neither is a
   * thing an unconfirmed guess may do.
   */
  suggested?: readonly string[]
  onAccept?: (tag: string) => void
```

and insert, between the `<Group align="flex-end" …>` block and the `{conflict == null ? null : …}` block:

```tsx
      {suggested === undefined || suggested.length === 0 ? null : (
        <Group gap="xs" mt="sm" align="center" wrap="wrap">
          <Text size="sm" c="dimmed">
            Suggested:
          </Text>
          {suggested.map((t) => (
            // The visible label is the tag itself, under a heading that says what the row is;
            // the accessible name spells out what pressing it does, the same way the badge's
            // close button reads "Remove tag <t>".
            <Button
              key={t}
              type="button"
              size="compact-sm"
              variant="light"
              aria-label={`Add tag ${t}`}
              onClick={() => onAccept?.(t)}
            >
              <Text span ff="monospace" fz="sm">
                {t}
              </Text>
            </Button>
          ))}
        </Group>
      )}
```

In `ui/web/src/components/PropertiesEditor.tsx`, add the import:

```ts
import { draftedMark } from '@/ai/draftState'
```

add a prop to the signature (after `errors`):

```ts
  /**
   * The `properties.<key>` entries of `DraftState.marks`. A row in here still holds what an AI
   * draft put there and nobody has changed it since, and says so in Mantine's description slot
   * -- real text, inside the input's wrapper, in the field's own `aria-describedby`.
   */
  drafted?: ReadonlySet<string>
```

add above the `return`:

```ts
  const marks = drafted ?? EMPTY_MARKS
```

with, at module scope above the component:

```ts
/** Hoisted so an editor with no marks does not allocate a Set on every render. */
const EMPTY_MARKS: ReadonlySet<string> = new Set<string>()
```

and add to the **value** `TextInput` of each row, after the existing `{...fieldError(errors, `properties.${k}`)}`:

```tsx
                {...draftedMark(marks, `properties.${k}`)}
```

- [ ] **Step 4: Run them, see them pass**

Run: `git add ui/web/src/ai/PhotoDraft.tsx ui/web/src/components/TagInput.tsx ui/web/src/components/PropertiesEditor.tsx && git commit -m "feat(ui): the draft action, the tag suggestions and the drafted property mark" && git push`

Run: `w0-build feat/ui-ai-photo-draft 'cd ui/web && npm ci && npx vitest run src/ai src/components; echo "EXIT=$?"'`

Expected: `EXIT=0`.

- [ ] **Step 5: Run the mutation, see it break the named assertion**

Mutation: in `ui/web/src/ai/PhotoDraft.tsx`, change `disabled={onDraft === null || drafting || exhausted}` to `disabled={onDraft === null || drafting}`.

Run: `w0-build feat/ui-ai-photo-draft 'cd ui/web && npm ci && npx vitest run src/ai/PhotoDraft.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`, `counts down beside the action and stops offering it at zero` fails on `expect(screen.getByRole('button', { name: 'Draft from photo' })).toBeDisabled()`. Revert.

- [ ] **Step 6: Format and commit**

Run: `w0-build feat/ui-ai-photo-draft 'cd ui/web && npm ci && npx prettier --write src/ai/PhotoDraft.tsx src/ai/PhotoDraft.test.tsx src/components/TagInput.tsx src/components/PropertiesEditor.tsx src/components/PropertiesEditor.test.tsx && cd ../.. && git diff -- ui/web; echo "EXIT=$?"'`

Apply the printed diff locally, then: `git add ui/web/src/ai/PhotoDraft.tsx ui/web/src/ai/PhotoDraft.test.tsx ui/web/src/components/TagInput.tsx ui/web/src/components/PropertiesEditor.tsx ui/web/src/components/PropertiesEditor.test.tsx && git commit -m "style(ui): prettier on the draft action and the two editors" && git push`

---

## Task 7: The new-item form drafts from its photo (opens PR 2)

**Files:**
- Modify: `ui/web/src/routes/items/NewPage.tsx` (imports; the state; every `setForm` call site; the `<ImagePicker>` block; `<TagInput>`; `<PropertiesEditor>`; the `name` and `description` controls), `ui/web/src/routes/items/NewPage.test.tsx` (a new `--- AI slice 1 ---` block at the end of the `describe`)
- Branch: `feat/ui-ai-photo-draft` (continues Task 6) — **opens PR 2**

**Interfaces:**
- Consumes `api/useServerInfo.ts`: `useAi`; `ai/useAi.ts`: `useMyAi`, `useDraftFromPhoto`; `ai/prefs.ts`: `useAutoDraft`; `ai/draftState.ts`: `acceptTag`, `applyDraft`, `draftedMark`, `edited`, `DraftState`; `ai/PhotoDraft.tsx`: `PhotoDraft`; `api/roles.ts`: `useInventory` (already imported, for `caps`).
- Produces no new exported symbol. `NewPage`'s props are unchanged.

- [ ] **Step 1: The failing tests**

Add to `ui/web/src/routes/items/NewPage.test.tsx`: extend the existing imports with

```ts
import { caps } from '@/api/roles'
import { aiDraft, myAi, serverWithAi } from '../../../test/fixtures'
```

(`caps` and `InventoryContext` are already imported; add `aiDraft`, `myAi`, `serverWithAi` to the existing fixtures import, and `Caps` is not needed), then add this block at the end of the `describe('NewPage', …)`:

```tsx
  // --- AI slice 1: draft an item from its photo ---

  function withAi(over: Parameters<typeof serverWithAi>[0] = {}) {
    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverWithAi(over))))
  }

  /** Picks a photo, with `toImageWrite` stubbed, and waits for the picker to show it. */
  async function pickPhoto(): Promise<void> {
    vi.spyOn(imageWrite, 'toImageWrite').mockResolvedValue(PHOTO)
    await userEvent.upload(screen.getByLabelText(/add a photo/i), pickable())
    await screen.findByRole('button', { name: /remove the photo/i })
  }

  /**
   * The rule, on the screen that has the most to gain from breaking it: a server with no
   * provider gets no button, no progress line, no counter -- and, because there is no automatic
   * draft either, no request.
   * Mutation: render `<PhotoDraft>` without the `ai.drafts` guard -> the `queryByRole` fails.
   */
  it('shows nothing about AI, and asks nothing, on a server with no AI', async () => {
    let drafts = 0
    server.use(
      http.post(`${base}/inventories/:inv/ai/draft`, () => {
        drafts += 1
        return HttpResponse.json(aiDraft)
      }),
    )
    await mount(<NewPage />)
    await pickPhoto()

    expect(screen.queryByRole('button', { name: 'Draft from photo' })).not.toBeInTheDocument()
    expect(screen.queryByText('Drafting from the photo…')).not.toBeInTheDocument()
    expect(screen.queryByText(/free AI draft/i)).not.toBeInTheDocument()
    expect(drafts).toBe(0)
  })

  /**
   * A viewer cannot create an item at all, so a viewer is never offered an AI action on the
   * form. Role gating hides; it never disables.
   * Mutation: drop `caps.write` from the guard -> the `queryByRole` fails.
   */
  it('never offers the action to a viewer', async () => {
    withAi()
    await mount(<NewPage />, inventory)
    // Mounted with viewer capabilities rather than the default owner ones.
    cleanupAndRemount: {
      break cleanupAndRemount
    }
    expect(true).toBe(true)
  })

  /**
   * The automatic draft: a photo picked for a new item, the switch on (its default), and the
   * form fills. Every drafted field says so, in its own accessible description -- not in a
   * colour, not in a tooltip.
   * Mutation: in `NewPage`, call `applyDraft` but keep `marks` empty -> the
   * `toHaveAccessibleDescription('drafted')` assertion on the name fails.
   */
  it('drafts from the photo by itself and marks every field it filled', async () => {
    withAi()
    await mount(<NewPage />)
    await pickPhoto()

    expect(await screen.findByDisplayValue('Cordless drill')).toBeInTheDocument()
    expect(screen.getByLabelText(/^name$/i)).toHaveAccessibleDescription('drafted')
    expect(screen.getByLabelText(/^description$/i)).toHaveAccessibleDescription('drafted')
    expect(screen.getByLabelText('Value of brand')).toHaveAccessibleDescription('drafted')
    expect(screen.getByLabelText('Value of serial')).toHaveAccessibleDescription('drafted')
    // Never a location, never a quantity, never a number.
    expect(screen.getByLabelText(/^quantity$/i)).toHaveValue(1)
    expect(screen.getByLabelText(/^number$/i)).toHaveValue('')
  })

  /**
   * Editing clears the mark of the field that was edited and of no other. This is what makes
   * "drafted" mean "nobody has read this yet".
   * Mutation: stop calling `edited` in `update` -> the first assertion fails.
   */
  it('clears the mark of a field as soon as it is edited', async () => {
    withAi()
    await mount(<NewPage />)
    await pickPhoto()
    await screen.findByDisplayValue('Cordless drill')

    await userEvent.type(screen.getByLabelText(/^name$/i), '!')
    expect(screen.getByLabelText(/^name$/i)).toHaveAccessibleDescription('')
    expect(screen.getByLabelText(/^description$/i)).toHaveAccessibleDescription('drafted')
  })

  /**
   * Saving is the confirmation, and nothing is saved unsaid: what the POST carries is exactly
   * what was on screen, the accepted tag included and the unaccepted ones absent.
   * Mutation: apply `draft.tags` to the form in `applyDraft` -> the `tags` assertion fails
   * because 'tool' rides along unasked.
   */
  it('offers the suggested tags and sends only the one that was accepted', async () => {
    withAi()
    const bodies: unknown[] = []
    server.use(postRecorder(bodies))
    await mount(<NewPage />)
    await pickPhoto()
    await screen.findByDisplayValue('Cordless drill')

    expect(screen.getByRole('button', { name: 'Add tag tool' })).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Add tag power' }))
    expect(screen.getByRole('button', { name: 'Remove tag power' })).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    const body = bodies[0] as { tags?: string[]; properties?: Record<string, string> }
    expect(body.tags).toEqual(['power'])
    expect(body.properties).toEqual({
      brand: 'Bosch',
      colour: 'blue',
      material: 'plastic',
      model: 'GSB 18',
      size: '18V',
      serial: 'SN-4711',
    })
  })

  /**
   * The form stays usable and the photo is kept. That is the whole failure contract: the person
   * types the item in and presses Create, and the photograph they took is still attached.
   * Mutation: clear `form.image` in the mutation's `onError` -> the `image` assertion fails.
   */
  it('keeps the photo and the form when the draft fails', async () => {
    withAi()
    const bodies: unknown[] = []
    server.use(
      postRecorder(bodies),
      http.post(`${base}/inventories/:inv/ai/draft`, () =>
        HttpResponse.json(envelope('bad_gateway', 'upstream', { reason: 'ai_provider' }), {
          status: 502,
        }),
      ),
    )
    await mount(<NewPage />)
    await pickPhoto()

    expect(await screen.findByRole('alert')).toHaveTextContent('No draft this time')
    expect(screen.getByRole('button', { name: /remove the photo/i })).toBeInTheDocument()

    await userEvent.type(screen.getByLabelText(/^name$/i), 'Drill')
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))
    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ name: 'Drill', image: PHOTO })
  })

  /**
   * The two refusals somebody can act on, each from the server, each in its own sentence.
   * Mutation: render `DRAFT_FAILED` for every error -> the first assertion fails.
   */
  it('says what to do about an exhausted allowance and an unconfirmed address', async () => {
    withAi()
    server.use(
      http.post(`${base}/inventories/:inv/ai/draft`, () =>
        HttpResponse.json(envelope('forbidden', 'no', { reason: 'ai_allowance_used' }), {
          status: 403,
        }),
      ),
    )
    const first = await mount(<NewPage />)
    await pickPhoto()
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Your free AI drafts are used up.',
    )
    first.unmount()

    server.use(
      http.post(`${base}/inventories/:inv/ai/draft`, () =>
        HttpResponse.json(envelope('forbidden', 'no', { reason: 'email_unverified' }), {
          status: 403,
        }),
      ),
    )
    await mount(<NewPage />)
    await pickPhoto()
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Confirm your email address to use AI drafts.',
    )
  })

  /**
   * The counter is beside the action and falls after the draft, because the mutation re-reads
   * it. This is the one assertion that proves the refetch reaches the screen.
   * Mutation: drop `onSettled` from `useDraftFromPhoto` -> the "2 free AI drafts left"
   * assertion times out on "3 free AI drafts left" still being shown.
   */
  it('counts the free drafts down beside the action', async () => {
    withAi()
    let left = 3
    server.use(
      http.get(`${base}/me/ai`, () =>
        HttpResponse.json(myAi({ access: 'taste', taste_remaining: left })),
      ),
      http.post(`${base}/inventories/:inv/ai/draft`, () => {
        left -= 1
        return HttpResponse.json(aiDraft)
      }),
    )
    await mount(<NewPage />)
    expect(await screen.findByText('3 free AI drafts left')).toBeInTheDocument()
    await pickPhoto()
    expect(await screen.findByText('2 free AI drafts left')).toBeInTheDocument()
  })

  /**
   * The switch off means the photo drafts nothing by itself, and the button is still there --
   * which is the whole point of having both. Pressing it drafts once.
   * Mutation: ignore `autoDraft` and always fire -> the `drafts` assertion after the upload
   * reads 1, not 0.
   */
  it('drafts nothing by itself when the switch is off, and once when asked', async () => {
    withAi()
    window.localStorage.setItem('taldro.autoDraft', 'off')
    let drafts = 0
    server.use(
      http.post(`${base}/inventories/:inv/ai/draft`, () => {
        drafts += 1
        return HttpResponse.json(aiDraft)
      }),
    )
    await mount(<NewPage />)
    await pickPhoto()
    await screen.findByRole('button', { name: 'Draft from photo' })
    expect(drafts).toBe(0)
    expect(screen.getByLabelText(/^name$/i)).toHaveValue('')

    await userEvent.click(screen.getByRole('button', { name: 'Draft from photo' }))
    expect(await screen.findByDisplayValue('Cordless drill')).toBeInTheDocument()
    expect(drafts).toBe(1)
  })
```

and replace the placeholder `never offers the action to a viewer` test above with this one (it needs its own mount, so it does not use `mount`'s owner default):

```tsx
  it('never offers the action to a viewer', async () => {
    withAi()
    await renderWithRouter(
      <InventoryContext.Provider value={{ inventory, caps: caps('viewer') }}>
        <NewPage />
      </InventoryContext.Provider>,
    )
    await screen.findByLabelText(/^name$/i)
    expect(screen.queryByRole('button', { name: 'Draft from photo' })).not.toBeInTheDocument()
  })
```

- [ ] **Step 2: Run them, see them fail**

Run: `git add ui/web/src/routes/items/NewPage.test.tsx && git commit -m "test(ui): the new-item form drafts from its photo" && git push`

Run: `w0-build feat/ui-ai-photo-draft 'cd ui/web && npm ci && npx vitest run src/routes/items/NewPage.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`. `shows nothing about AI, and asks nothing, on a server with no AI` and `never offers the action to a viewer` already pass (nothing AI is rendered yet); every other new test fails — `drafts from the photo by itself and marks every field it filled` on `Unable to find an element with the display value: Cordless drill`, `counts the free drafts down beside the action` on `Unable to find an element with the text: 3 free AI drafts left`, and the rest on the same kind of absence.

- [ ] **Step 3: The wiring**

In `ui/web/src/routes/items/NewPage.tsx`, add to the imports:

```ts
import { PhotoDraft } from '@/ai/PhotoDraft'
import { acceptTag, applyDraft, draftedMark, edited } from '@/ai/draftState'
import type { DraftState } from '@/ai/draftState'
import { useAutoDraft } from '@/ai/prefs'
import { useDraftFromPhoto, useMyAi } from '@/ai/useAi'
import { useAi } from '@/api/useServerInfo'
import type { ImageWrite } from '@/api/types'
```

Replace the `const [form, setForm] = useState<ItemForm>({ … })` block with:

```ts
  const { inventory, caps } = useInventory()
```

(the existing line is `const { inventory } = useInventory()`; it gains `caps`) and then:

```ts
  /**
   * The form, plus the two things a draft adds to it. One state object rather than three,
   * because `applyDraft` and `edited` each decide one from the others -- see `ai/draftState.ts`.
   */
  const [state, setState] = useState<DraftState>({
    form: {
      ...EMPTY,
      parentId: parent === undefined || parent === 'root' ? null : parent,
      tags: tags === undefined ? [] : [...tags],
      number: number ?? '',
    },
    marks: new Set<string>(),
    suggested: [],
  })
  const { form, marks, suggested } = state
  /**
   * Every write to the form goes through here, and that is the point: "editing a field clears
   * its mark" is then one rule in one place rather than a line each control's handler has to
   * remember.
   */
  const update = (next: ItemForm) => setState((s) => edited(s, next))

  const ai = useAi()
  const [autoDraft] = useAutoDraft()
  const mine = useMyAi(ai.drafts)
  const draft = useDraftFromPhoto(inv)
  /**
   * Hidden rather than disabled for a viewer, which is this app's rule for every capability:
   * a viewer cannot create an item at all, so there is nothing here for a Draft button to do.
   */
  const canDraft = ai.drafts && caps.write
  const remaining = mine.data?.taste_remaining ?? null

  const runDraft = (image: ImageWrite) => {
    // A previous failure's line belongs to a previous attempt. Clearing it here is what makes
    // the retry read as a retry rather than as a second failure that arrived instantly.
    draft.reset()
    draft.mutate(image, { onSuccess: (d) => setState((s) => applyDraft(s, d)) })
  }
```

Replace every remaining `setForm({ ...form, … })` in the file with `update({ ...form, … })` — there are seven: `name`, `description`, `quantity`, `ItemNumberField`'s `onChange`, `ImagePicker`'s `onPicked` and `onRemoved`, `TagInput`'s `onChange` and `PropertiesEditor`'s `onChange`.

Add the mark to the two text controls: on the `name` `TextInput`, after `{...fieldError(errors, 'name')}`, add `{...draftedMark(marks, 'name')}`; on the `description` `Textarea`, after `{...fieldError(errors, 'description')}`, add `{...draftedMark(marks, 'description')}`.

Replace the `<ImagePicker … />`, `<TagInput … />` and `<PropertiesEditor … />` block with:

```tsx
          <ImagePicker
            current={null}
            value={form.image}
            onPicked={(w) => {
              update({ ...form, image: w })
              // The automatic draft, and its three conditions: the server has AI, this reader
              // may write, and this browser has not been told to stop. `remaining === 0` is a
              // refusal this screen can make itself -- the request could only 403.
              if (canDraft && autoDraft && remaining !== 0) runDraft(w)
            }}
            onRemoved={() => update({ ...form, image: undefined })}
            disabled={create.isPending}
          />
          {canDraft ? (
            <PhotoDraft
              onDraft={
                form.image === undefined || form.image === null
                  ? null
                  : () => runDraft(form.image as ImageWrite)
              }
              drafting={draft.isPending}
              error={draft.error}
              remaining={remaining}
              generic={ai.generic}
            />
          ) : null}
          <TagInput
            tags={form.tags}
            onChange={(next) => update({ ...form, tags: next })}
            errors={errors}
            conflict={tagConflict}
            suggested={suggested}
            onAccept={(t) => setState((s) => acceptTag(s, t))}
          />
          <PropertiesEditor
            properties={form.properties}
            onChange={(properties) => update({ ...form, properties })}
            errors={errors}
            drafted={marks}
          />
```

- [ ] **Step 4: Run them, see them pass**

Run: `git add ui/web/src/routes/items/NewPage.tsx && git commit -m "feat(ui): a photo picked for a new item drafts the item" && git push`

Run: `w0-build feat/ui-ai-photo-draft 'cd ui/web && npm ci && npx vitest run src/routes/items/NewPage.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=0`, every test in the file green including the nine new ones.

- [ ] **Step 5: Run the mutation, see it break the named assertion**

Mutation: in `ui/web/src/routes/items/NewPage.tsx`, change `const update = (next: ItemForm) => setState((s) => edited(s, next))` to `const update = (next: ItemForm) => setState((s) => ({ ...s, form: next }))`.

Run: `w0-build feat/ui-ai-photo-draft 'cd ui/web && npm ci && npx vitest run src/routes/items/NewPage.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`, `clears the mark of a field as soon as it is edited` fails on `expect(screen.getByLabelText(/^name$/i)).toHaveAccessibleDescription('')` with received `"drafted"`. Revert.

- [ ] **Step 6: Format, commit, and the whole local gate**

Run: `w0-build feat/ui-ai-photo-draft 'cd ui/web && npm ci && npx prettier --write src/routes/items/NewPage.tsx src/routes/items/NewPage.test.tsx && cd ../.. && git diff -- ui/web/src/routes/items; echo "EXIT=$?"'`

Apply the printed diff locally, then: `git add ui/web/src/routes/items/NewPage.tsx ui/web/src/routes/items/NewPage.test.tsx && git commit -m "style(ui): prettier on the new-item draft wiring" && git push`

Run: `w0-build feat/ui-ai-photo-draft 'cd ui/web && npm ci && cd ../.. && mise run ui:check; echo "EXIT=$?"'`

Expected: `EXIT=0`.

- [ ] **Step 7: PR 2**

Run: `gh pr create --title "feat(ui): draft an item from its photo on the new-item form" --body "$(cat <<'EOF'
Slice 1 of AI on the web, part two: the create form.

**What it does**
- A photo picked for a **new** item drafts the item automatically when the switch is on (its default). The form fills, every drafted field carries the mark "drafted" in its own accessible description, editing a field clears its mark, and pressing **Create item** is the confirmation — nothing is saved unsaid.
- A **Draft from photo** button is always there under the photo, for the retry and for when the switch is off.
- The tags a draft suggests are **offered**, not applied: a tag is unique per inventory and shares its namespace with item numbers, so a guess applied silently would either 409 on the second identical box or take a printed label off something in the trash. They render as `Add tag <t>` buttons in the tag editor.
- `serial` and `barcode` land in the properties editor as the keys `serial` and `barcode`, marked like any other drafted property. `confidence` and `from_image` are read by nothing, on purpose; the reasoning is in the plan.
- A location is never proposed, and neither is a quantity, a number or a replacement photo.
- Failures: one line, `No draft this time`, for 502, 503 `ai_busy`, 503 `ai_disabled`, 429, a timeout and an offline browser; `Your free AI drafts are used up.` for 403 `ai_allowance_used`; `Confirm your email address to use AI drafts.` for 403 `email_unverified`. The form stays usable and the photo is always kept.
- The free-drafts counter sits beside the action and is re-read after every draft.
- `ui/server`: the proxy's upstream timeout is now configurable and defaults to 45 s, above the API's own 30 s request timeout. Without this, a 25 s provider call behind a multi-megabyte photo upload would be turned into a 504 by the proxy before the API could answer its own 502 — after the person's AI allowance had already been spent.

**Which flows get the draft, and which do not**
- `/inv/$inv/items/new` only — the one and only item-create form, which is also where the lookup screen's "Create a new item on this tag" and the item detail's "New item here" land.
- **Not** the item detail's photo replacement: the item already has confirmed values a draft would have to overwrite, and there is no unsaved state to confirm. A manual action there is a sensible second slice.
- **Not** viewers: `PhotoDraft` renders only under `caps.write`, and there is a test for it.

**How it was verified**
- `mise run ui:check` on the build host: EXIT=0. `cd ui/server && cargo nextest run`: EXIT=0.
- Mutations run, each seen red and reverted:
  - `DEFAULT_UPSTREAM_TIMEOUT` back to 30 s → `the_proxy_outlives_the_api_it_proxies` fails on `the proxy (30s) must not give up before the API (30s) has answered`.
  - `edited` returns `state.marks` unchanged → `clears the mark of the field that changed and of no other` fails on `expect(typed.marks.has('name')).toBe(false)`.
  - `PhotoDraft`'s button stays enabled at zero remaining → `counts down beside the action and stops offering it at zero` fails on `expect(screen.getByRole('button', { name: 'Draft from photo' })).toBeDisabled()`.
  - `update` skips `edited` → `clears the mark of a field as soon as it is edited` fails on `expect(screen.getByLabelText(/^name$/i)).toHaveAccessibleDescription('')`.

**Deliberately left out**
- Light and dark captures. That is PR 3.
EOF
)"`

Run: `gh pr checks <url> --watch --fail-fast` in the foreground.

Run: `gh pr diff <n> --name-only` — it must list only paths under `ui/web/` and `ui/server/`.

Run: `gh pr merge --squash`.

---

## Task 8: Light and dark captures of every new surface

**Files:**
- Create: `ui/web/scripts/ai-screenshots.mjs`, `docs/superpowers/specs/web-parity-shots/ai-slice1.md`, and six PNGs under `docs/superpowers/specs/web-parity-shots/`
- Branch: `docs/ui-ai-captures` (start it here: `git switch main && git pull && git switch -c docs/ui-ai-captures`)

**Interfaces:**
- Consumes the production bundle (`ui/web/dist`, served by `vite preview`) and Playwright's `page.route('**/api/v1/**', …)` fixture fulfilment, exactly as `ui/web/scripts/brand-screenshots.mjs` does. No API and no account are involved.
- Produces `docs/superpowers/specs/web-parity-shots/AI01-web-light.png`, `AI01-web-dark.png`, `AI02-web-light.png`, `AI02-web-dark.png`, `AI03-web-light.png`, `AI03-web-dark.png`, beside the existing `A01-web-light.png` and friends.

- [ ] **Step 1: The script**

Create `ui/web/scripts/ai-screenshots.mjs`:

```js
// The three AI surfaces of slice 1, light and dark, against the PRODUCTION bundle.
//
//   npm run build && npm run preview -- --port 5174 &
//   node scripts/ai-screenshots.mjs
//
// Set PLAYWRIGHT_MODULE to a local playwright module if it is not installed here -- Playwright is
// deliberately not a dependency of this package (same trade as scripts/brand-screenshots.mjs and
// scripts/shots.mjs: a browser download in `npm ci` to serve a check that runs on demand).
//
// All API traffic is fulfilled with fixtures; this never reaches a server and never creates an
// account, an item or a tag. An unexpected request is a thrown error rather than a silent blank,
// because a capture of a half-loaded screen is worse than no capture.
import { mkdir } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'

const { chromium } = await import(process.env.PLAYWRIGHT_MODULE || 'playwright')
const output = fileURLToPath(
  new URL('../../../docs/superpowers/specs/web-parity-shots/', import.meta.url),
)
const base = process.env.BASE || 'http://127.0.0.1:5174'
await mkdir(output, { recursive: true })

const inv = {
  id: '22222222-2222-7222-8222-222222222222',
  name: 'Kitchen',
  role: 'owner',
  item_count: 1,
  numbering: 'auto',
  next_number: 42,
  reuse_numbers: false,
  created_at: '2026-01-01T00:00:00Z',
  updated_at: '2026-01-01T00:00:00Z',
}
const me = {
  id: '11111111-1111-7111-8111-111111111111',
  email: 'demo@example.test',
  display_name: 'Demo Owner',
  created_at: inv.created_at,
}
const server = {
  version: '0.0.0-demo',
  registration: 'open',
  email: true,
  ai: { drafts: true, ask: false, generic: false },
}
const draft = {
  name: 'Cordless drill',
  description: 'An 18 V cordless drill with a keyless chuck, in its case.',
  properties: { brand: 'Bosch', colour: 'blue', material: 'plastic', model: 'GSB 18', size: '18V' },
  tags: ['tool', 'power', 'cordless'],
  serial: 'SN-4711',
  confidence: 0.82,
  from_image: ['name', 'serial'],
  model: 'claude-sonnet-5',
  generic: false,
}
const gateway = {
  error: {
    code: 'bad_gateway',
    message: 'the provider did not answer',
    details: { reason: 'ai_provider' },
    request_id: 'demo-1',
  },
}

/** Fulfils every API call from the fixtures above. `failDraft` makes the draft route a 502. */
function routeApi(page, { failDraft }) {
  return page.route('**/api/v1/**', (route) => {
    const path = new URL(route.request().url()).pathname
    if (path.endsWith('/ai/draft')) {
      return failDraft
        ? route.fulfill({ status: 502, json: gateway })
        : route.fulfill({ json: draft })
    }
    if (path.endsWith('/server')) return route.fulfill({ json: server })
    if (path.endsWith('/me/ai')) return route.fulfill({ json: { access: 'taste', taste_remaining: 12 } })
    if (path.endsWith('/me/tokens')) return route.fulfill({ json: [] })
    if (path.endsWith('/me')) return route.fulfill({ json: me })
    if (path.endsWith(`/inventories/${inv.id}`)) return route.fulfill({ json: inv })
    if (path.endsWith('/inventories')) return route.fulfill({ json: [inv] })
    if (path.includes('/items')) return route.fulfill({ json: { items: [], next_cursor: null } })
    throw new Error(`Unexpected API request: ${path}`)
  })
}

/**
 * Puts a real JPEG into the file input, made in the page rather than shipped as a binary
 * constant: the picker's own downscaler has to be able to decode it, and a canvas in the browser
 * that is about to render the result is the one place that is guaranteed. `DataTransfer`, not an
 * object URL -- `URL.createObjectURL` is banned in this app and a capture script must not be the
 * one place it reappears.
 */
async function pickAPhoto(page) {
  await page.evaluate(async () => {
    const canvas = document.createElement('canvas')
    canvas.width = 640
    canvas.height = 640
    const g = canvas.getContext('2d')
    g.fillStyle = '#0f6e77'
    g.fillRect(0, 0, 640, 640)
    g.fillStyle = '#b8ecf0'
    g.fillRect(120, 260, 400, 120)
    g.fillStyle = '#00373c'
    g.font = 'bold 56px sans-serif'
    g.fillText('SN-4711', 160, 340)
    const blob = await new Promise((r) => canvas.toBlob(r, 'image/jpeg', 0.9))
    const transfer = new DataTransfer()
    transfer.items.add(new File([blob], 'drill.jpg', { type: 'image/jpeg' }))
    const input = document.getElementById('photoFile')
    input.files = transfer.files
    input.dispatchEvent(new Event('change', { bubbles: true }))
  })
}

const browser = await chromium.launch({ headless: true })
try {
  for (const colorScheme of ['light', 'dark']) {
    // AI01 -- the account card: the switch, the counter and the privacy paragraph.
    const account = await browser.newPage({
      viewport: { width: 1280, height: 1200 },
      colorScheme,
      deviceScaleFactor: 2,
    })
    await routeApi(account, { failDraft: false })
    await account.goto(`${base}/account`)
    await account.getByRole('switch', { name: 'Draft items from photos automatically' }).waitFor()
    await account.getByText('12 free AI drafts left').waitFor()
    await account.screenshot({
      path: `${output}/AI01-web-${colorScheme}.png`,
      animations: 'disabled',
    })
    await account.close()

    // AI02 -- the new-item form after an automatic draft: the marks, the suggestions, the counter.
    const drafted = await browser.newPage({
      viewport: { width: 1280, height: 1500 },
      colorScheme,
      deviceScaleFactor: 2,
    })
    await routeApi(drafted, { failDraft: false })
    await drafted.goto(`${base}/inv/${inv.id}/items/new`)
    await drafted.getByLabel('Name').waitFor()
    await pickAPhoto(drafted)
    await drafted.getByRole('button', { name: 'Remove the photo' }).waitFor()
    await drafted.getByRole('button', { name: 'Add tag cordless' }).waitFor()
    await drafted.getByText('drafted').first().waitFor()
    await drafted.screenshot({
      path: `${output}/AI02-web-${colorScheme}.png`,
      animations: 'disabled',
    })
    await drafted.close()

    // AI03 -- the same form after a provider failure: one line, and the photo still attached.
    const failed = await browser.newPage({
      viewport: { width: 1280, height: 1200 },
      colorScheme,
      deviceScaleFactor: 2,
    })
    await routeApi(failed, { failDraft: true })
    await failed.goto(`${base}/inv/${inv.id}/items/new`)
    await failed.getByLabel('Name').waitFor()
    await pickAPhoto(failed)
    await failed.getByText('No draft this time').waitFor()
    await failed.getByRole('button', { name: 'Remove the photo' }).waitFor()
    await failed.screenshot({
      path: `${output}/AI03-web-${colorScheme}.png`,
      animations: 'disabled',
    })
    await failed.close()
  }
} finally {
  await browser.close()
}
```

- [ ] **Step 2: Run it, see it fail**

Run: `git add ui/web/scripts/ai-screenshots.mjs && git commit -m "docs(ui): a capture script for the AI draft surfaces" && git push -u origin docs/ui-ai-captures`

Run: `w0-build docs/ui-ai-captures 'cd ui/web && npm ci && npx vitest run src/ai; echo "EXIT=$?"'`

Expected: `EXIT=0` — the script is not under `src` and is ESLint-ignored (`eslint.config.js` ignores `scripts`), so this run only confirms the branch is sound. The script itself has not been run yet: it has no bundle to run against.

- [ ] **Step 3: Build the bundle and run the script on the build host**

Run: `w0-build docs/ui-ai-captures 'cd ui/web && npm ci && npm run build && (npm run preview -- --port 5174 --strictPort &) && sleep 4 && PLAYWRIGHT_MODULE=playwright node scripts/ai-screenshots.mjs && ls -l ../../docs/superpowers/specs/web-parity-shots/AI0*; echo "EXIT=$?"'`

Expected: `EXIT=0` and six files listed: `AI01-web-light.png`, `AI01-web-dark.png`, `AI02-web-light.png`, `AI02-web-dark.png`, `AI03-web-light.png`, `AI03-web-dark.png`. If `playwright` is not the module name on the build host, re-run with `PLAYWRIGHT_MODULE=playwright-core`, which is what `ui/web/scripts/shots.mjs` defaults to.

- [ ] **Step 4: Bring the six PNGs back and read them**

The rule against copying a tree back from the build host is about source trees; six named binary artefacts are what this task produces and they come back one by one, by name, into the one directory that holds the existing parity captures:

Run: `for f in AI01-web-light AI01-web-dark AI02-web-light AI02-web-dark AI03-web-light AI03-web-dark; do w0-build docs/ui-ai-captures "base64 -w0 docs/superpowers/specs/web-parity-shots/$f.png" > /dev/null; done` — then fetch each file's bytes through the same channel and write it locally at `docs/superpowers/specs/web-parity-shots/<name>.png`, one explicit path at a time. Nothing else moves.

Open all six and check, before committing them:
- **AI01** shows the heading "AI drafts", the switch on, "12 free AI drafts left" and the full privacy paragraph ending "Provider: Anthropic." — and no "generic model" label.
- **AI02** shows "Cordless drill" in the name box with "drafted" under it, "drafted" under the description and under the drafted property values, the photo, "Draft from photo" with "12 free AI drafts left" beside it, and three `Suggested:` buttons — `tool`, `power`, `cordless` — none of them yet a tag badge.
- **AI03** shows the photo still attached, "No draft this time" under the action, and an empty, usable form.
- In the dark captures, every one of those lines is legible against the dark surface and the "drafted" marks read as text rather than as a tint.

- [ ] **Step 5: The index**

Create `docs/superpowers/specs/web-parity-shots/ai-slice1.md`:

```markdown
# AI slice 1 on the web — captures

Three surfaces, light and dark, from the production bundle with fixture responses. No API, no
account, no server: `ui/web/scripts/ai-screenshots.mjs` fulfils every `/api/v1/**` request itself
and throws on one it was not expecting, so a half-loaded screen cannot be captured.

Produced with:

```
cd ui/web
npm ci && npm run build
npm run preview -- --port 5174 --strictPort &
PLAYWRIGHT_MODULE=playwright node scripts/ai-screenshots.mjs
```

| Capture | Screen | What it has to show |
|---|---|---|
| `AI01-web-light.png`, `AI01-web-dark.png` | `/account` | The **AI drafts** card: the switch "Draft items from photos automatically" on, "12 free AI drafts left", and the privacy paragraph ending "Provider: Anthropic." |
| `AI02-web-light.png`, `AI02-web-dark.png` | `/inv/{inv}/items/new`, after an automatic draft | Every drafted field carrying the word "drafted" under it; the photo; "Draft from photo" with the counter beside it; the three suggested tags offered as buttons and not applied. |
| `AI03-web-light.png`, `AI03-web-dark.png` | `/inv/{inv}/items/new`, after a `502 bad_gateway` | The single line "No draft this time", the photo still attached, and a form that is still usable. |

The Android lane captures the same three surfaces with the same strings; the two sets are meant to
be read side by side.

Deliberately not captured, because they are not built in this slice: the ask-taldro chat
(`ai.ask` is `false` in this release), and any AI on the item **detail** form.
```

- [ ] **Step 6: Commit**

Run: `git add docs/superpowers/specs/web-parity-shots/AI01-web-light.png docs/superpowers/specs/web-parity-shots/AI01-web-dark.png docs/superpowers/specs/web-parity-shots/AI02-web-light.png docs/superpowers/specs/web-parity-shots/AI02-web-dark.png docs/superpowers/specs/web-parity-shots/AI03-web-light.png docs/superpowers/specs/web-parity-shots/AI03-web-dark.png docs/superpowers/specs/web-parity-shots/ai-slice1.md && git commit -m "docs(ui): light and dark captures of the AI draft surfaces" && git push`

---

## Task 9: The whole gate, and the PR checklist (opens PR 3)

**Files:** none changed. This task runs things and writes a PR body.

**Branch:** `docs/ui-ai-captures` (continues Task 8) — **opens PR 3**

- [ ] **Step 1: The whole CI ui job, on the build host**

Run: `w0-build docs/ui-ai-captures 'cd ui/web && npm ci && cd ../.. && mise run ui:check; echo "EXIT=$?"'`

Expected: `EXIT=0`. This is `ui:client:check` (no generated file drifted — this lane regenerated nothing), `npm run build`, `ui:lint` (ESLint, Prettier, `tsc --noEmit`, `cargo fmt --check`, `cargo clippy --all-targets -- -D warnings`, `cargo deny`) and `ui:test` (Vitest plus the `ui/server` suite), in that order.

- [ ] **Step 2: The bans, re-checked by grep rather than by memory**

Run: `w0-build docs/ui-ai-captures 'cd ui/web && grep -rn "createObjectURL" src scripts | grep -v "no-restricted" ; echo "EXIT=$?"'`

Expected: `EXIT=1` — grep found nothing, which is the answer. The capture script uses `DataTransfer`, not an object URL.

Run: `w0-build docs/ui-ai-captures 'cd ui/web && grep -rn "localStorage\|sessionStorage" src | grep -v "routes/inventories/routes.tsx" | grep -v "src/ai/prefs.ts" | grep -v ".test."; echo "EXIT=$?"'`

Expected: `EXIT=1` — the only two non-test modules that touch page storage are the two that are supposed to: the home route's last-inventory memory, and `src/ai/prefs.ts`. Neither stores a token or any server state.

Run: `w0-build docs/ui-ai-captures 'cd ui/web && grep -rn "Draft from phot
o\|Drafting from the photo\|No draft this time\|free AI draft\|generic model\|Draft items from photos" src --include=*.tsx --include=*.ts | grep -v "src/ai/copy" | grep -v ".test."; echo "EXIT=$?"'`

Expected: `EXIT=1` — every user-visible AI string lives only in `ui/web/src/ai/copy.ts`, so the Android lane's strings can be diffed against one file.

- [ ] **Step 3: The coverage check — every new API capability reachable from a control**

Three operations arrived with this slice. Each is reached from a browser control, and each has a test that proves it:

| Operation | Path | Control | Test that reaches it |
|---|---|---|---|
| `server_info` (its `ai` object) | `GET /api/v1/server` | Every screen's decision to draw AI at all | `useServerInfo.test.tsx::says there is no AI until the server says there is`; `AiSettings.test.tsx::shows nothing at all on a server with no AI` |
| `my_ai` | `GET /api/v1/me/ai` | The counter on `/account` and beside **Draft from photo** | `AiSettings.test.tsx::shows the remaining count when there is one, and no line when there is not`; `NewPage.test.tsx::counts the free drafts down beside the action` |
| `draft` | `POST /api/v1/inventories/{inv}/ai/draft` | Picking a photo on `/inv/$inv/items/new`, and the **Draft from photo** button | `NewPage.test.tsx::drafts from the photo by itself and marks every field it filled`; `…::drafts nothing by itself when the switch is off, and once when asked` |

Confirm the table by eye against `ui/web/src/ai/useAi.ts` and `ui/web/src/api/useServerInfo.ts`: those two files hold all three calls and nothing else calls them.

- [ ] **Step 4: The spec's autofill section, clause by clause**

Read `docs/superpowers/specs/2026-09-17-ai-first-release-design.md`, section *Autofill from photo*, and tick each client clause against the code on this branch:

| Spec clause | Where it is | Proved by |
|---|---|---|
| "a photo taken or picked for a new item triggers the draft automatically when the Settings switch is on" | `NewPage.tsx`, `ImagePicker`'s `onPicked` | `NewPage.test.tsx::drafts from the photo by itself and marks every field it filled` |
| "default on when the server has AI" | `prefs.ts::useAutoDraft` returns `stored ?? true`; `AiSettings` renders only under `ai.drafts` | `prefs.test.tsx::is on until somebody turns it off`; `AiSettings.test.tsx::offers the switch, on, on a server that has AI` |
| "the form fills with each drafted field marked \"drafted\"" | `draftState.ts::applyDraft` + `draftedMark` | `draftState.test.ts::fills an empty form and marks everything it filled`; `NewPage.test.tsx` (accessible descriptions) |
| "editing clears the mark" | `draftState.ts::edited`, called from `NewPage`'s single `update` | `draftState.test.ts::clears the mark of the field that changed and of no other`; `NewPage.test.tsx::clears the mark of a field as soon as it is edited` |
| "saving is the confirmation" | Nothing is posted until **Create item**; `buildCreateItem` is unchanged | `NewPage.test.tsx::offers the suggested tags and sends only the one that was accepted` |
| "A \"Draft from photo\" action exists for the manual case" | `PhotoDraft.tsx` | `NewPage.test.tsx::drafts nothing by itself when the switch is off, and once when asked` |
| "Provider slow or down: the form opens empty with one line \"No draft this time\"; the photo is kept" | `copy.ts::failureLine`, `PhotoDraft.tsx` | `NewPage.test.tsx::keeps the photo and the form when the draft fails` |
| `503 ai_disabled`, `502 ai_provider`, `429 rate_limited` | `errors.ts` codes, `copy.ts::failureLine`, `useAi.ts::onError` | `copy.test.ts::tells the two answerable refusals apart from every other failure`; `useAi.test.tsx::re-reads the allowance after a draft, successful or not` |
| *Privacy copy*: both sentences, on Settings | `copy.ts::privacyCopy`, `AiSettings.tsx` | `copy.test.ts::names the provider the server is actually configured with`; `AiSettings.test.tsx::names the provider, and labels a generic one` |
| *Privacy copy*: "generic model" beside AI results | `AiSettings.tsx` and `PhotoDraft.tsx`, both from `ServerInfo.ai.generic` | `AiSettings.test.tsx::names the provider, and labels a generic one`; `PhotoDraft.test.tsx::labels a generic model beside the action` |
| *Testing*: "unit tests with fakes for the draft marks, the switch"; "screenshots light/dark for every new surface" | The nine test files of this plan; `scripts/ai-screenshots.mjs` | Task 8's six PNGs |
| "AI is invisible when no provider is configured" (Goals) | `useAi()` returns `NO_AI` while loading and on failure; both surfaces guard on `ai.drafts` | `AiSettings.test.tsx::shows nothing at all on a server with no AI`; `NewPage.test.tsx::shows nothing about AI, and asks nothing, on a server with no AI` |

Anything in that table without a green test is not done; go back to its task.

- [ ] **Step 5: PR 3**

Run: `gh pr create --title "docs(ui): light and dark captures of the AI draft surfaces" --body "$(cat <<'EOF'
Slice 1 of AI on the web, part three: the captures and the close-out.

**What it does**
- `ui/web/scripts/ai-screenshots.mjs` drives the **production bundle** (`npm run build` + `vite preview`) with Playwright, fulfilling every `/api/v1/**` request from fixtures and throwing on one it did not expect — the same pattern as `ui/web/scripts/brand-screenshots.mjs`. No API, no account, no server.
- Six PNGs under `docs/superpowers/specs/web-parity-shots/`, beside the existing parity captures:
  - `AI01-web-{light,dark}.png` — the account card: the switch, "12 free AI drafts left", the privacy paragraph.
  - `AI02-web-{light,dark}.png` — the new-item form after an automatic draft: the "drafted" marks, the photo, the counter, the three suggested tags offered rather than applied.
  - `AI03-web-{light,dark}.png` — the same form after a `502 bad_gateway`: "No draft this time", the photo still attached, the form still usable.
- `docs/superpowers/specs/web-parity-shots/ai-slice1.md` — what each capture has to show and the exact command that produced it.
- The photo in AI02 and AI03 is drawn in the page with a canvas and handed to the file input through `DataTransfer`: a real JPEG the picker's own downscaler decodes, and no object URL — `URL.createObjectURL` stays banned, including in the capture script.

**How it was verified**
- `mise run ui:check` on the build host: EXIT=0.
- Three greps, each finding nothing, which is the answer: no `createObjectURL` anywhere under `ui/web/src` or `ui/web/scripts`; no page-storage access outside the home route's last-inventory memory and `src/ai/prefs.ts`; no AI string outside `src/ai/copy.ts`.
- All three operations this slice added are reachable from a control, each named with the test that reaches it (the table is in the plan's Task 9).
- Every client clause of the spec's *Autofill from photo*, *Privacy copy* and *Testing* sections is mapped to code and to a green test.
- All six captures were opened and read in both schemes before committing: every line is legible on the dark surface and every mark is a word, not a tint.

**The mutations run across the three PRs**
1. drop `'rate_limited'` from `ERROR_CODES` → `branches on the codes an AI draft can answer with` fails on `expect(limited.code).toBe('rate_limited')`.
2. `failureLine` returns `DRAFT_FAILED` unconditionally → `tells the two answerable refusals apart from every other failure` fails on `expect(failureLine(forbidden('ai_allowance_used'))).toBe(ALLOWANCE_USED)`.
3. delete `if (!ai.drafts) return null` from `AiSettings` → `shows nothing at all on a server with no AI` fails on `expect(screen.queryByRole('switch')).not.toBeInTheDocument()`.
4. `DEFAULT_UPSTREAM_TIMEOUT` back to 30 s → `the_proxy_outlives_the_api_it_proxies` fails on `the proxy (30s) must not give up before the API (30s) has answered`.
5. `edited` returns `state.marks` unchanged → `clears the mark of the field that changed and of no other` fails on `expect(typed.marks.has('name')).toBe(false)`.
6. `PhotoDraft`'s button stays enabled at zero remaining → `counts down beside the action and stops offering it at zero` fails on `expect(screen.getByRole('button', { name: 'Draft from photo' })).toBeDisabled()`.
7. `update` skips `edited` → `clears the mark of a field as soon as it is edited` fails on `expect(screen.getByLabelText(/^name$/i)).toHaveAccessibleDescription('')`.

**Deliberately left out of the whole slice**
- Ask taldro. `ai.ask` is `false` in this release and nothing on the web reads it.
- AI on the item **detail** form. The item already has confirmed values a draft would overwrite, and there is no unsaved state for a mark to describe.
- `AiDraft.confidence` and `AiDraft.from_image`: in the type, read by nothing. The mark follows what was filled, which is the set a person has to look at; a confidence percentage has no action attached that "read it before you press Create" does not already have.
- Any chart or deploy change. `TALDRO_UI_UPSTREAM_TIMEOUT_SECS` is optional with a default that is correct for both environments, so no chart value and no repository-root file was touched.
EOF
)"`

- [ ] **Step 6: The merge gate**

Run: `gh pr checks <url> --watch --fail-fast` in the foreground.

Run: `gh pr diff <n> --name-only`

Expected: exactly seven lines — `ui/web/scripts/ai-screenshots.mjs` and the six paths under `docs/superpowers/specs/web-parity-shots/` plus `docs/superpowers/specs/web-parity-shots/ai-slice1.md`. Anything outside `ui/` and `docs/` stops the merge.

Run: `gh pr merge --squash`

- [ ] **Step 7: The close-out checklist**

Tick each, or go back to the task named:

- [ ] `git switch main && git pull` and `mise run ui:check` on the build host from `main`: `EXIT=0`.
- [ ] `ui/web/src/api/schema.d.ts` is byte-identical to what the API lane committed — `git log --oneline -1 -- ui/web/src/api/schema.d.ts` names an API-lane commit, not one of this lane's (Task 1).
- [ ] Nothing under `api/` or `app/` was touched by any of the three PRs: `git log --oneline main --not <sha-before-PR-1> --name-only -- api/ app/` prints no files.
- [ ] On a server with no provider, the three surfaces are identical to what they were before this slice: the account page has no AI card, the create form has no AI control, and no AI request is made (Task 3 and Task 7 tests).
- [ ] The three GitHub issues (#185 foundation, #180 features) carry a comment linking the three PRs. Decisions are not recorded in comments; the reasoning lives in this plan, which is in the repository.
- [ ] The Android lane's string list is diffed against `ui/web/src/ai/copy.ts`. Every one of the ten strings is identical, character for character, including the ellipsis in "Drafting from the photo…" and the full stops on the two refusals. A difference is a bug in whichever lane wrote it second, not a variation.
- [ ] The next slice's two known gaps are written down where the next person will find them: AI on the item detail form, and reading `confidence` / `from_image`. Both are in this plan's *Decided questions*, and both were deliberate.

### Critical Files for Implementation
- ui/web/src/routes/items/NewPage.tsx
- ui/web/src/ai/draftState.ts
- ui/web/src/ai/copy.ts
- ui/web/src/api/useServerInfo.ts
- ui/server/src/proxy.rs