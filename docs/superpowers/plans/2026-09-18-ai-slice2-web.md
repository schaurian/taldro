# taldro Web — AI slice 2: ask taldro, and search by meaning — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give the web SPA its second AI capability — **ask taldro**, a typed question about one inventory answered from the things in it, with the items the answer rests on rendered as links; conversations kept on the server, listed, continued and deleted, with one plain sentence saying what is kept and for how long; and **search by meaning**, a second labelled section under the item list's word matches, drawn only where the server computes embeddings and marked in words rather than in colour. Nothing about asking exists on a server whose `ai.ask` is false; nothing about meaning exists where `ai.smart_search` is false; a test proves each. There is no microphone and no spoken answer on the web, and no screen mentions either.

**Architecture:** `ui/web/src/ai/` — the directory slice 1 created — grows four surfaces and one adapter, and `ui/web/src/api/` grows nothing but aliases and keys. `copy.ts` stays the single module holding every user-visible AI word, and this plan's table is **the reference the Android slice-2 plan maps onto**. `useAi.ts` gains the five calls of the new contract (`ask`, the three thread reads/deletes, and `search`) beside the two it has. A new route module `ui/web/src/routes/ask/routes.tsx` hangs `/inv/$inv/ask` and `/inv/$inv/ask/$threadId` off the existing `inventoryRoute`, following `routes/registry.ts`'s stated recipe. `AskPage.tsx` owns the typed question, the in-flight state and the focus ref, and composes two pure children: `Conversation.tsx` (the `role="log"` region, the turns, the cited-item links) and `ThreadList.tsx` (the list, the two deletes, the retention sentence). `turns.ts` is the one adapter between the two shapes the contract gives a turn — `AskAnswer` for the turn just made, `ThreadMessage` for a turn read back — so a later contract that carries item names on a stored message changes one function and nothing else. The item list is not restructured: `ListPage.tsx` keeps its paginated `GET /items?q=` exactly as it is and gains one child, `MeaningResults.tsx`, rendered beneath the grid, fed by `GET /inventories/{inv}/search` and showing only the hits the server labelled `meaning`. `ui/server` gains the upstream-timeout change slice 1's Task 4 specified, if and only if that lane has not already merged it.

**Tech Stack:** TypeScript 5.9 (`strict`, `noUncheckedIndexedAccess`, `exactOptionalPropertyTypes`, `verbatimModuleSyntax`); React 19.2; `@mantine/core` 8.3.18 (`Anchor`, `Badge`, `Box`, `Button`, `Group`, `Paper`, `SimpleGrid`, `Stack`, `Text`, `Textarea`, `Title`, `VisuallyHidden`, plus the app's own `ConfirmDialog`, `EmptyState`, `ErrorBanner`, `ItemCard`, `AnchorLink`/`ButtonLink`/`NavLinkLink` — **no new package, no icon library, no markdown renderer**); `@tanstack/react-query` 5.90.12; `@tanstack/react-router` 1.133.15; `openapi-fetch` 0.14.1 over the generated `ui/web/src/api/schema.d.ts`; Vitest 3.2.4 + `@testing-library/react` 16.3.0 + `user-event` 14.6.1 + `jest-dom` 6.9.1 + MSW 2.12.4 on jsdom 27; Playwright through `PLAYWRIGHT_MODULE`, exactly as `ui/web/scripts/auth-screenshots.mjs` does (it is not a dependency). Rust 1.94 edition 2024 for `ui/server`: axum 0.8, tokio 1, wiremock 0.6 in dev.

**Spec:** `docs/superpowers/specs/2026-09-17-ai-first-release-design.md` (sections *Goals*, *Smart search (the foundation of "ask")*, *Ask taldro*, *Privacy copy*, *Testing*) over `docs/superpowers/specs/2026-09-12-taldro-web-design.md` (the design language, section 6 *Error handling*, section 11 *Accessibility*). The API contract this plan consumes is `docs/superpowers/plans/2026-09-18-ai-slice2-api.md` — its Tasks 2, 3 and 4 are PR 1 of that lane and are the exact shapes and error answers used here. Foundation: `docs/superpowers/plans/2026-09-18-ai-slice1-web.md` and the code it produced (`ui/web/src/ai/`, `ui/web/src/api/useServerInfo.ts`).

## Coordinator rulings

*(left empty for the coordinator)*

---

## Global Constraints

Every task inherits these. They are not repeated in the tasks.

- **This lane starts only when the API lane's contract PR is on `main`.** `ui/web/src/api/schema.d.ts` is GENERATED from `api/openapi.json` by `mise run ui:client`, is committed, and is **never edited by hand**. The API lane regenerates and commits it in its Task 4. Before Task 1 begins, all three of these must print something:

  ```bash
  git fetch origin main
  git show origin/main:ui/web/src/api/schema.d.ts | grep -n '"/api/v1/inventories/{inv}/ai/ask"'
  git show origin/main:ui/web/src/api/schema.d.ts | grep -n '"/api/v1/inventories/{inv}/ai/threads"'
  git show origin/main:ui/web/src/api/schema.d.ts | grep -c 'AskAnswer\|SearchResults\|ThreadSummary\|smart_search'
  ```

  At the time this plan was written they printed nothing (`origin/main` was `c8451d6`), so the lane waits. No task of this plan regenerates the schema, and no task touches anything under `api/` or `app/`.
- **The contract, fixed** (from the API lane's Tasks 3 and 4; do not re-derive it from the running server):
  - `GET /api/v1/server` → `ServerInfo.ai` is **four** booleans: `{ drafts, ask, generic, smart_search }`. `ask` is `state.ai.is_some()`; `smart_search` is the server's `TALDRO_EMBEDDINGS` and needs **no provider**, so a server with no AI at all can still answer `true`.
  - `GET /api/v1/inventories/{inv}/search?q=&limit=`, operationId `search`, Viewer, **not an AI route** — no provider, no billing, no allowance. `200 SearchResults { hits: SearchHit[] }`; `SearchHit` is an `ItemDto` flattened plus `path: PathEntry[]`, `score: number` and `matched: 'word' | 'meaning'`. An item found both ways is labelled `word`. `limit` is at most 50, 20 by default. Errors: `400`, `401`, `404`, `422`, and `501 not_implemented` until the API lane's PR 4 lands.
  - `POST /api/v1/inventories/{inv}/ai/ask`, operationId `ask`, Viewer, body `AskRequest { thread_id?: string, question: string }` (question ≤ 2000 characters), answer `200 AskAnswer { thread_id, answer, items: AskItem[] }`, `AskItem { id, name, path: PathEntry[] }`.
  - `GET /api/v1/inventories/{inv}/ai/threads` → `Threads { threads: ThreadSummary[] }`; `ThreadSummary { id, title, message_count, created_at, updated_at }`.
  - `GET /api/v1/inventories/{inv}/ai/threads/{id}` → `Thread { id, title, created_at, updated_at, messages: ThreadMessage[] }`; `ThreadMessage { id, role, body, item_ids: string[], created_at }`.
  - `DELETE /api/v1/inventories/{inv}/ai/threads/{id}` and `DELETE /api/v1/inventories/{inv}/ai/threads` → `204`.
  - Errors reuse slice 1's vocabulary and add none: `403 forbidden` with `details.reason` `ai_allowance_used` | `email_unverified`; `429 rate_limited` with `details.retry_after_seconds`; `502 bad_gateway` with `details.reason` `ai_provider`; `503 unavailable` with `details.reason` `ai_disabled` | `ai_busy`; plus `404 not_found` (no such inventory, not a member, or a thread that is not the caller's) and `422 validation_failed`.
  - **One question is ONE AI action**, against the same ledger and the same counter a draft spends. `GET /me/ai`'s `taste_remaining` counts down by one for either.
  - **Answers cite items by id**, and the server has already dropped every id that was not a candidate. Every id in `AskAnswer.items` is an item of this inventory that this caller may read.
  - **The chat performs no actions.** The API's prompt refuses "move it to the shelf" and the answer schema has no field that could carry an instruction. A refusal arrives as an ordinary `answer` string.
- **Typing only. No microphone, no spoken answers, and no screen says the word "voice".** The spec's "voice in" clause is Android's alone in this release. The browser's `SpeechRecognition` sends audio to a third-party service in Chrome and does not exist in Firefox, so a "talk to it" control on the web would mean one of two browsers silently shipping the person's speech to Google under a sentence that says nothing leaves the device. `speechSynthesis` is dropped with it, because an answer that is read aloud on one client and not the other is a parity claim this release cannot make. The proxy's CSP already helps: `connect-src 'self'` forbids reaching any third-party recogniser and `media-src 'none'` forbids an audio element. Nothing in this plan adds a microphone permission, a `Permissions-Policy` entry, or a string mentioning speech. If the owner wants it later it is a follow-up slice with its own privacy sentence.
- **Nothing about a capability the server does not have is ever drawn.** `useAi()` in `ui/web/src/api/useServerInfo.ts` returns the frozen `NO_AI` while the capability query is loading **and** after it fails, and this plan keeps that rule: `ai.ask === false` means no nav item, no route content, no request; `ai.smart_search === false` means no "by meaning" heading, no mark and no `GET /search`. Both are must-run mutations (MW1, MW2).
- **Nothing of a conversation reaches page storage.** The bearer lives only in the proxy's AEAD-sealed httpOnly cookie. Threads are server state: they live in the URL (`/inv/$inv/ask/$threadId`) and in react-query's in-memory cache, and nowhere else. This plan writes **no** new `localStorage` or `sessionStorage` key — slice 1's `taldro.autoDraft` and the home route's `taldro.lastInventory` remain the only two the app writes. Must-run mutation MW5, plus a grep in the gate task.
- **Images stay plain `<img src>`.** `URL.createObjectURL` appears nowhere; the ESLint `no-restricted-properties` rule and the CSP's `img-src` without `blob:` both stay as they are. The cited-item links in an answer are text links, and where a thumbnail is shown it is the existing `ItemCard`, which is already a plain `<img>`.
- **One request, one answer. No streaming.** `unwrap()` in `ui/web/src/api/client.ts` is JSON-only, `ui/server`'s `UPSTREAM_TIMEOUT` doc comment records that nothing under `/api/v1` streams or long-polls, and the API's `ask` handler is a plain JSON endpoint. SSE would mean a `connect-src` review, a `CompressionLayer` predicate, a second error path and a partial answer a person could act on — for a wait this plan bounds at the API's own 30 s.
- **Nothing heavy runs on the workstation.** Every `npm` and `cargo` gate runs on the build host: push the ref first, then `w0-build <git-ref> '<command>; echo "EXIT=$?"'`, and read the `EXIT=` line. Never pipe a gate into `tail` or `head` — a pipe exits 0 even when the build died. Each command that runs anything under `ui/web` begins with `cd ui/web && npm ci`. `mise run ui:check` is the whole gate. Only `git`, `gh` and editors run locally.
- **Prettier is not installed on the workstation.** Formatting is done on the build host and only the named files come back, as a diff: `w0-build <ref> 'cd ui/web && npm ci && npx prettier --write <paths> && cd ../.. && git diff -- <paths>; echo "EXIT=$?"'`, then `git apply` that diff locally. For `ui/server`: `w0-fmt <ref> ui/server | git apply`. Never copy a tree back from the build host; never `rsync`, `scp` or `tar` anything back.
- **Stage by explicit path.** Never `git add -A`, never `git add .`, never `git commit -a`. Every commit in this plan names its paths. Before `gh pr merge --squash`, `gh pr diff <n> --name-only` must show only paths under `ui/` and `docs/`; anything else means the branch picked something up and the merge stops.
- **Every rule ships with a test that fails when the rule is removed.** Each task names its mutation and quotes the assertion text it must break; run the mutation once, see red, revert. Per PR the lane RUNS the ones marked **MUST-RUN**, batched into ONE script and ONE build-host call, and lists the rest in the PR body as "not run".

  | # | Rule | Task | Mutation | Test it must break |
  |---|---|---|---|---|
  | **MW1** | Nothing about asking exists without `ai.ask` | 7 | delete the `ai.ask ?` guard around the nav item and the `if (!ai.ask)` guard in `AskPage` | `shows nothing about asking, and asks nothing, on a server without it` |
  | **MW2** | Nothing about meaning exists without `ai.smart_search` | 3 | delete `enabled: ai.smart_search && q !== ''` from `useSmartSearch` and the guard in `MeaningResults` | `draws no by-meaning section and makes no search request on a server without it` |
  | **MW3** | Only the items the server cited are linked | 5 | make `Conversation` scan the answer text for uuids and link them | `links only the items the API cited, and renders a bare id as text` |
  | **MW4** | The question survives a failure | 6 | clear `typed` in the mutation's `onSettled` | `keeps the question in the box when the answer fails` |
  | **MW5** | Nothing of a conversation reaches page storage | 6 | write the pending question to `sessionStorage` before sending | `puts nothing of a conversation into page storage` |

- **`copy.ts` is the reference for both clients.** The Android slice-2 plan is written after this one and maps onto the *Exact copy* table in *Decided questions* below, word for word. No task of this plan writes a user-visible AI string anywhere but `ui/web/src/ai/copy.ts`; the gate task greps for it.
- **Three of slice 1's strings change in this plan**, because the counter now counts questions as well as drafts. They are renamed by grep rather than by a fixed file list, because slice 1's PR 2 (`PhotoDraft.tsx`, `draftState.ts`, the `NewPage` wiring) had **not** merged when this plan was written and may land before or after this lane's PR 1. Task 2 runs `git grep -n "draftsLeft\|free AI draft\|Your free AI drafts\|to use AI drafts" -- ui/web` and renames every hit it finds, whatever the file list is on the day. If slice 1's PR 2 lands afterwards carrying the old names, that is a rebase conflict in one module and is resolved towards this plan's table.
- **Cross-lane note for slice 1's remaining PRs.** Whoever finishes slice 1's Task 8 must expect `12 free AI actions left` on the account card, not `12 free AI drafts left`, and `ai-slice1.md`'s capture table must say so. If `docs/superpowers/specs/web-parity-shots/ai-slice1.md` exists on `main` when this lane's Task 8 runs, that task updates the one row and re-captures `AI01`; if it does not exist yet, the task records the wording in its PR body instead and does nothing to that lane's files.
- **Accessibility.** The conversation is **one `role="log"` region with an explicit `aria-live="polite"`**, and that is a third role, not a second status region: `ui/web/src/components/Toasts.tsx` owns the app's only `role="status" aria-live="polite"` region and `role="alert"` is the app's error convention, and `log` collides with neither `getByRole('status')` nor `getByRole('alert')`. The pending line lives **inside** that log as a turn rather than in a second region, so nothing interleaves. Focus returns to the question box after every answer and after every failure. Every control is a real `<button>`, `<a>` or `<textarea>`; the whole page works from the keyboard; both colour schemes are captured in Task 8; "matched by meaning" is a word, never a tint.
- **No new stylesheet.** `routes/registry.ts` suggests a `styles/<feature>.css` per feature, but `routes/labels/routes.tsx` imports none — `main.tsx` imports the four sheets — and this feature needs exactly one declaration (`white-space: pre-wrap` on an answer) which is an inline style like every other in this app. Adding a fifth sheet would mean editing `main.tsx` too, for one line.
- **PRs against `main`, conventional titles, squash merge.** `gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"` runs in the **foreground** and is the merge gate (CLAUDE.md). Never push to `main`. Three PRs, each leaving `main` green.
- **Versions are pinned.** No task changes a version in `ui/web/package.json` or `ui/server/Cargo.toml`, and no task adds a dependency to either. The open renovate PRs for vitest 4 and vite 7.3.5 are not this lane's business.

---

## File structure

Every path is relative to the repository root. "Owns" is the file's single responsibility; the number is the task that creates or changes it.

**Created**

- `ui/web/src/ai/turns.ts` — `Turn`, `turnsOfThread`, `turnOfAnswer`, `questionTurn`: the one adapter between the contract's two turn shapes (1).
- `ui/web/src/ai/turns.test.ts` — what a stored turn carries and what it deliberately does not (1).
- `ui/web/src/ai/MeaningResults.tsx` — the "Also matching by meaning" section under the item grid (3).
- `ui/web/src/ai/MeaningResults.test.tsx` — invisible without the capability, the mark, the de-duplication, the quiet failure (3).
- `ui/web/src/ai/Conversation.tsx` — the `role="log"` region, the turns, the cited-item links, the pending turn (5).
- `ui/web/src/ai/Conversation.test.tsx` — every line this component can show, and every link it must not draw (5).
- `ui/web/src/ai/ThreadList.tsx` — the list, the retention sentence, delete one, delete all (7).
- `ui/web/src/ai/ThreadList.test.tsx` — the empty list, the sentence, both deletes, the confirm (7).
- `ui/web/src/ai/AskPage.tsx` — the page: the question box, the send, the failure, the focus, the counter (6).
- `ui/web/src/ai/AskPage.test.tsx` — capability off, a question answered, every error line, the question kept, page storage (6).
- `ui/web/src/routes/ask/routes.tsx` — `askRoutes`, `/ask` and `/ask/$threadId` (7).
- `ui/web/src/routes/ask/routes.test.tsx` — both hrefs mount the page, and the thread id reaches it (7).
- `ui/web/scripts/ai-ask-screenshots.mjs` — the four new surfaces, light and dark, against the production bundle with fixture responses (8).
- `docs/superpowers/specs/web-parity-shots/ai-slice2.md` — what each capture shows and the command that produced it (8).
- `docs/superpowers/specs/web-parity-shots/AI04-web-{light,dark}.png` — the ask page, a fresh conversation beside the thread list (8).
- `docs/superpowers/specs/web-parity-shots/AI05-web-{light,dark}.png` — a conversation with an answer and its cited items (8).
- `docs/superpowers/specs/web-parity-shots/AI06-web-{light,dark}.png` — the ask page after a failure, the question still in the box (8).
- `docs/superpowers/specs/web-parity-shots/AI07-web-{light,dark}.png` — the item list, word matches and "Also matching by meaning" (8).

**Modified**

- `ui/web/src/api/types.ts` — the ten generated aliases this slice consumes (1).
- `ui/web/src/api/queryKeys.ts` — `search()`, `threads()`, `thread()`, and the two new prefixes in `contentKeys` (1).
- `ui/web/src/api/errors.ts` — `not_implemented` joins `ERROR_CODES`; it is deliberately not retryable (1).
- `ui/web/src/api/errors.test.ts` — the 501 assertion (1).
- `ui/web/src/api/useServerInfo.ts` — `NO_AI` gains `smart_search: false` (1).
- `ui/web/src/ai/useAi.ts` — `useSmartSearch`, `useAskTaldro`, `useThreads`, `useThread`, `useDeleteThread`, `useDeleteThreads` (1).
- `ui/web/src/ai/useAi.test.tsx` — the ask body, the invalidations, and that nothing is asked when AI is off (1).
- `ui/web/test/fixtures.ts` — `searchResults`, `askAnswer`, `threadSummary`, `thread`; `serverWithAi` gains `smart_search` (1).
- `ui/web/test/handlers.ts` — the six new routes, all AI **off** by default (1).
- `ui/web/test/renderWithRouter.tsx` — `PATHS` gains `/inv/$inv/ask` and `/inv/$inv/ask/$threadId` (7).
- `ui/web/src/ai/copy.ts` — the three renamed strings and every new one (2).
- `ui/web/src/ai/copy.test.ts` — the renames and each new branch (2).
- `ui/web/src/ai/AiSettings.tsx` — the heading comes from `copy.ts` and the card appears for `ask` as well as `drafts` (2).
- `ui/web/src/ai/AiSettings.test.tsx` — the renamed counter, and the card on an ask-only server (2).
- `ui/web/src/routes/items/ListPage.tsx` — one child under the grid, and the two empty-state sentences (3).
- `ui/web/src/routes/items/ListPage.test.tsx` — the section appears, the word list is untouched, the empty state changes (3).
- `ui/web/src/components/AppShell.tsx` — the "Ask taldro" nav item, under `ai.ask` (7).
- `ui/web/src/components/AppShell.test.tsx` — the item is there with the capability and absent without it (7).
- `ui/server/src/config.rs`, `ui/server/src/proxy.rs`, `ui/server/tests/common/mod.rs`, `ui/server/tests/proxy.rs` — the upstream timeout, **only if slice 1's Task 4 has not merged** (4).

## Conventions for every task

- **Branch and PR split.** Tasks 1–3 share branch `feat/ui-ai-search-by-meaning` and Task 3 opens **PR 1**. Tasks 4–7 share branch `feat/ui-ai-ask` and Task 7 opens **PR 2**. Tasks 8–9 share branch `docs/ui-ai-ask-captures` and Task 9 opens **PR 3**. Each branch starts from a freshly pulled `main`: `git switch main && git pull && git switch -c <branch>`. Tasks are sequential; each assumes the previous one is committed and pushed.
- **TDD exactly as written:** the failing test first, push, run it on the build host and see it fail for the stated reason, implement, push, run it again and see it pass, run the mutation and see red, revert the mutation, format, commit. Test code here is complete; adjust only what does not compile.
- **Commits** use conventional messages with scope `ui`: `feat(ui): …`, `test(ui): …`, `fix(ui): …`, `docs(ui): …`, `style(ui): …`. Every commit names its paths.
- **Running a test on the build host** is always: `git push -u origin <branch>` then `w0-build <branch> 'cd ui/web && npm ci && npx vitest run <paths>; echo "EXIT=$?"'`. For `ui/server`: `w0-build <branch> 'cd ui/server && cargo nextest run <filter>; echo "EXIT=$?"'`.
- **Paths.** `web/…` means `ui/web/src/…`; `test/…` means `ui/web/test/…`; `server/…` means `ui/server/src/…`. Everything else is relative to the repository root.
- **Test shape**, copied from `ui/web/src/ai/AiSettings.test.tsx`: a local `withAi()` / `forbidden()` helper at the top; a JSDoc block on every non-obvious test ending in a `Mutation:` line; queries by role and accessible name, never by test id; `findBy*` for anything that follows a query; `first.unmount()` between two states in one test rather than a second `describe`. Import order is external → `@/…` → relative `../../test/…`, blank-line separated, and Prettier enforces it.
- **MSW is strict.** `test/setup.ts` runs `server.listen({ onUnhandledRequest: 'error' })`, so every endpoint a mounted surface touches must have a default handler in `test/handlers.ts` or the test explodes rather than fails.

---

## Decided questions

Every one of these was open when the plan was written and is closed by it. Do not reopen one in a task; raise it with the coordinator if the code says otherwise.

### 1. The exact copy — the reference for BOTH clients

One table, here, for the web and for the Android slice-2 plan that is written after it. Android maps onto this; it does not write its own. Strings are platform-neutral: nothing names a browser, a key, a gesture or a widget.

**Changed from slice 1** — the counter now counts questions as well as drafts, because one question is one AI action against the same allowance (`GET /me/ai` counts down by one for either), and a person who has just asked something and watched "free AI drafts" drop has been told a falsehood.

| Slice 1 | Slice 2 | Where |
|---|---|---|
| `draftsLeft(n)` → `1 free AI draft left` / `{n} free AI drafts left` | **`aiActionsLeft(n)`** → `1 free AI action left` / `{n} free AI actions left` | The account card; beside **Draft from photo**; beside **Ask** |
| `ALLOWANCE_USED` = `Your free AI drafts are used up.` | `ALLOWANCE_USED` = **`Your free AI actions are used up.`** | `403 forbidden`, `details.reason = "ai_allowance_used"` |
| `EMAIL_UNVERIFIED` = `Confirm your email address to use AI drafts.` | `EMAIL_UNVERIFIED` = **`Confirm your email address to use AI.`** | `403 forbidden`, `details.reason = "email_unverified"` |
| the inline heading `AI drafts` in `AiSettings.tsx` | **`AI_CARD_TITLE`** = `AI`, in `copy.ts` | The account card's `<h2>` |

**Unchanged from slice 1**, kept character for character — including the ellipsis and the full stops: `AUTO_DRAFT_LABEL` = `Draft items from photos automatically`; `DRAFT_ACTION` = `Draft from photo`; `DRAFTING` = `Drafting from the photo…`; `DRAFTED` = `drafted`; `DRAFT_FAILED` = `No draft this time`; `GENERIC_MODEL` = `generic model`; `privacyCopy(generic)` = `Photos and questions are sent to the configured AI provider to draft items and answer questions. Nothing is stored there. Provider: Anthropic.` (with `your own endpoint` instead of `Anthropic` when `generic` is true). The privacy paragraph already says "and answer questions" and needs no change for this slice.

**New — ask taldro**

| Constant | English | Where it appears |
|---|---|---|
| `ASK_NAV` | `Ask taldro` | The inventory nav item, and the page's `<h1>` |
| `ASK_LABEL` | `Your question` | The question box's label |
| `ASK_PLACEHOLDER` | `Where is the cordless drill?` | The question box's placeholder |
| `ASK_SEND` | `Ask` | The send button |
| `ASK_SENDING` | `Asking…` | The send button while a question is in flight |
| `ASK_THINKING` | `Looking through this inventory…` | The pending turn, inside the conversation |
| `ASK_EMPTY` | `Ask about anything in this inventory — where something is, what is in a box, how many you have.` | An empty conversation |
| `ASK_FAILED` | `No answer this time` | Every failure that is not one of the two refusals above |
| `TURN_YOU` | `You` | The label on a question turn |
| `TURN_TALDRO` | `taldro` | The label on an answer turn |
| `ANSWER_ITEMS_LABEL` | `Items this answer is about` | The accessible name of the cited-item group; not drawn as a heading |
| `NEW_CONVERSATION` | `New conversation` | The link from an open conversation back to a fresh one |

**New — conversations**

| Constant | English | Where it appears |
|---|---|---|
| `THREADS_HEADING` | `Earlier conversations` | Above the list |
| `THREADS_EMPTY` | `No conversations yet.` | Instead of the list |
| `THREAD_DELETE` | `Delete this conversation` | One button per row |
| `THREADS_DELETE_ALL` | `Delete all conversations` | Under the list |
| `THREADS_DELETE_ALL_TITLE` | `Delete all conversations?` | The confirmation's title |
| `THREADS_DELETE_ALL_BODY` | `Every conversation you have had about this inventory is removed from the server. This cannot be undone.` | The confirmation's body |
| `THREADS_DELETE_ALL_CONFIRM` | `Delete them all` | The confirmation's button |
| `THREAD_PRIVACY` | `Only you can see these conversations. Your questions and taldro's answers are kept on this server so you can pick one up again, and are deleted after a while without use. You can delete one, or all of them, at any time.` | One paragraph beside the list |
| `threadWhen(iso)` | `Last used ` + the app's relative phrase — `Last used 2 days ago`, `Last used just now` | The second line of a row |

**New — search by meaning**

| Constant | English | Where it appears |
|---|---|---|
| `MEANING_HEADING` | `Also matching by meaning` | Above the second section of the item list |
| `MEANING_MARK` | `matched by meaning` | On every row of that section |
| `MEANING_FAILED` | `Could not look by meaning this time` | In the section's place when `GET /search` fails |
| `NOTHING_BY_MEANING` | `Nothing matches those words, and nothing in here is close in meaning either.` | The item list's empty state, on a server that searches by meaning |

**Deliberately not written anywhere:** any word about voice, speech, a microphone or reading an answer aloud; any number of days in the retention sentence (see 6); any sentence that offers to change something from the chat (see 8).

### 2. Where "search by meaning" lives: inside the existing item list, as a second section

Against the real code. `ui/web/src/routes/items/ListPage.tsx` holds `q`, `parent` and `sort` in the URL, debounces typing by 250 ms through `lib/useDebounced.ts`, and lists through `lib/useInfiniteItems.ts` — `GET /items?q=&parent=&limit=100&cursor=`, keyset pagination, an `IntersectionObserver` sentinel and a **Load more** button. `GET /search` has none of that: no cursor, no `parent`, no `sort`, at most 50 hits. Replacing the list's call with it would trade working pagination and a working level filter for a ranked top-20, on every search, on every server.

So the word list is **not touched**. `MeaningResults` is one child rendered under the grid when `ai.smart_search` is true and the settled term is not empty; it calls `GET /search?q=<term>&limit=20`, keeps only `hit.matched === 'meaning'`, drops any id the word list has already shown, and renders the rest as `ItemCard`s under `MEANING_HEADING` with `MEANING_MARK` on each. The costs, named: one extra request per settled term on servers that have embeddings (the server does the word half twice, cheaply, with no provider and no billing), and a section that can show an item from outside the current level while the grid above is filtered to a level — which is the *point* of it, and is why it carries its own heading rather than being mixed into the grid.

Three consequences the task implements rather than discovers:

- **The word-empty case changes.** Today "Nothing matches “x”" is shown whenever the grid is empty. With meaning on, the most valuable search there is — "something to make holes in a wall" — has an empty word list and a full meaning list. So the empty state is suppressed when the meaning section has hits, and its body becomes `NOTHING_BY_MEANING` when both are empty.
- **The two existing sentences become false.** `Search looks at names and descriptions — not tags, and not property values.` is only true where `ai.smart_search` is false. They stay exactly as they are on such a server and are replaced by `NOTHING_BY_MEANING` on one that searches by meaning.
- **`SearchBox` is not duplicated.** It hard-codes `id="itemSearch"`; a second instance on the page would be a duplicate id and two nodes for one accessible name. There is one box, and it feeds both lists.

### 3. Where "ask" lives: two routes of its own, not a panel

`/inv/$inv/ask` is a fresh conversation with the thread list beside it; `/inv/$inv/ask/$threadId` is one conversation open. Asking on the first navigates (`replace: true`) to the second with the `thread_id` the answer returned, so every conversation is a link somebody can bookmark, send to their other device and hit Back out of — which is the whole reason threads are server-side. A modal or a drawer would have had none of that and would have fought the app's one-dialog convention (`ConfirmDialog` is the only `Modal` this app opens). The route module follows `routes/registry.ts` verbatim: `ui/web/src/routes/ask/routes.tsx` exporting `askRoutes(parent)`, one line added to `router.tsx`'s `inventoryRoute.addChildren([…])`.

Ask needs **Viewer**, so there is no `caps` gate: `if (!ai.ask) return null` is the only guard, exactly as `AiSettings` guards on `ai.drafts`.

### 4. A turn read back from the server has no item names, so it draws no links

The contract's two turn shapes disagree. `AskAnswer.items` is `AskItem[]` — id, name and path, everything a link needs. `ThreadMessage.item_ids` is `string[]` — ids alone. There is no batch item endpoint (`GET /items` takes `q`, `parent`, `cursor`, never a list of ids), so a reopened thread of twenty turns would cost up to sixty `GET /items/{id}` requests to label its chips.

**Decision: a turn made in this session shows its cited items as links; a turn read back from the server shows its answer text and no links.** A link whose visible label is `0199...-7a3f` is worse than no link — it is unreadable, it is unpronounceable to a screen reader, and it leaks a raw identifier onto a screen for no gain. `ui/web/src/ai/turns.ts` is the single seam: `Turn.items` is `AskItem[]`, `turnOfAnswer` fills it and `turnsOfThread` returns `[]`, and `Conversation` never knows which it was given.

**This is the one thing worth the coordinator's attention.** The API's contract PR had not merged when this plan was written. Changing `ThreadMessage.item_ids: Vec<Uuid>` to `items: Vec<AskItem>` is a one-field change to an unmerged DTO — the API already hydrates `AskItem`s to answer the question, and its thread store already holds the ids. If that lands, `turnsOfThread` maps the field instead of returning `[]`, every test in Task 5 already covers the rendering, and a reopened conversation becomes identical to a fresh one. Until then this plan ships the honest version.

### 5. The conversation is a `role="log"`, and that is not a second status region

`docs/superpowers/specs/2026-09-12-taldro-web-design.md` section 11 says: one `role="status" aria-live="polite"` region, `role="alert"` for errors, never more than one of each. `ui/web/src/components/Toasts.tsx` owns the status region and goes as far as putting `role="presentation"` on each Mantine `Notification` so a toast cannot become a second `alert` match.

`log` is the ARIA role for a transcript that grows at the end, it carries an implicit polite live region, and it is neither `status` nor `alert` — so the design rule holds ("one of each") and `getByRole('status')` and `getByRole('alert')` keep finding exactly what they find today. `aria-live="polite"` is written out on the same element because not every screen reader honours the implicit value. The **pending** line is a turn inside that log rather than a `role="status"` of its own, which is both the accessible answer and the honest one: "Looking through this inventory…" is replaced in place by the answer it becomes.

Failures are `role="alert"`, which is this app's rule for errors and is what fifteen existing tests find with `getByRole('alert')`.

### 6. The retention sentence carries no number

The API's retention is `TALDRO_AI_THREAD_RETENTION_DAYS`, 30 by default, `0` meaning for ever — and **no endpoint publishes it**. `GET /server` carries `version`, `registration`, `email` and the four AI booleans, and nothing else. A web page that printed "kept for 30 days" would be stating a server setting it cannot read, and would be wrong on the first self-hosted instance that changed it or turned it off.

So `THREAD_PRIVACY` says what is true everywhere: only you can see them, they are kept so you can come back to one, they are deleted after a while without use, and you can delete them now. The two actions it names are real buttons on the same screen. If a later slice puts the retention days into `GET /server`, this sentence gets its number and the Android table follows; that is a deliberate follow-up and not an oversight.

The facts behind it, from the API plan's *Decided questions* 11 and its *Global Constraints*: threads are per user **and** per inventory; another member of the same inventory gets `404`, not `403`; `ai_messages.body` holds the question as typed and the answer as returned plus the cited ids, and never the assembled prompt, the candidate list or the system turn; deleting the account or the inventory cascades.

### 7. `not_implemented` joins `ERROR_CODES`, and is not retryable

Between the API lane's PR 1 and its PR 4, `GET /server` reports `smart_search: true` — the flag is `TALDRO_EMBEDDINGS` and defaults on from the API's Task 2 — while `GET /inventories/{inv}/search` still answers `501 not_implemented`. A client that draws the meaning section against staging in that window therefore meets a 501.

Today `isApiErrorCode('not_implemented')` is false, so `fromResponse` falls to `fallbackCode(501)`, which is `status >= 500 → 'internal'`, which `isRetryable` says **yes** to — three requests per settled keystroke against a route that will answer 501 every time. Adding the code is the same fix slice 1 made for `bad_gateway`, for the same reason, and leaving it out of `isRetryable` is the point of adding it.

`ask` is not exposed to this: `ai.ask` stays `false` until the API lane's PR 5, and nothing draws a chat before then.

### 8. The chat offers no actions, and an answer is plain text

The API's prompt refuses "move it to the shelf" in the question's language and the answer schema has no field that could carry an instruction. The client's half is to render that refusal as an ordinary answer and to offer nothing beside it: the only controls in the conversation are the question box, the send button, the cited-item links and the delete buttons on the list. No "do it" button, no suggested action, no inferred intent.

The answer is rendered as **text**, in a `<Text style={{ whiteSpace: 'pre-wrap' }}>`. No markdown parser (that would be a dependency and an HTML surface), no `dangerouslySetInnerHTML` anywhere. A test asserts that an answer containing `<script>` renders as those characters.

### 9. `GET /me/ai` is refreshed on settle, and `GET /server` on `ai_disabled`

Exactly slice 1's `useDraftFromPhoto` convention, for exactly its reasons: `onSettled` invalidates `qk.myAi()` because a question that failed may still have been charged for, and a counter that is too high beside a button that just failed is the worst of both answers; `onError` invalidates `qk.server()` when the code is `unavailable` and `details.reason` is `ai_disabled`, because that answer is the proof the capability document is stale and is what makes every AI control disappear on the next paint instead of going on offering a 503.

### 10. The thread keys join `contentKeys`

`ui/web/src/api/queryKeys.ts` states its own rule: a new inventory-scoped key is added to `contentKeys(inv)` once. `['askThreads', inv]` and `['search', inv]` both go in. `search` needs it outright — an item write changes what a search returns. `askThreads` does not strictly need the invalidation (an item write does not change what somebody asked), and gets it anyway for the **removal** half: `forgetInventory` removes every key under an inventory this account has left or deleted, and a thread list left in the cache would name an inventory the API now answers `404` for. The cost is one refetch of a small list, and only while the ask screen is mounted, because react-query refetches only active queries.

### 11. No microphone, no spoken answers

Recorded in Global Constraints above and repeated here because it is the decision most likely to be re-proposed. The browser's `SpeechRecognition` is Chrome-only and, in Chrome, sends the audio to a Google service — under a privacy sentence that tells the person nothing leaves their machine. Firefox has no implementation at all. Android gets voice because `SpeechRecognizer` can be made to run on-device and the audio genuinely stays there; the web cannot make that promise, so it makes none and says nothing. `speechSynthesis` goes with it rather than shipping an answer that is read aloud on one client and silent on the other.

### 12. The captures use the production bundle, not the design harness

`ui/web/src/screenshots/main.tsx` never seeds `qk.server()` and `ui/web/src/screenshots/fixtures.ts` has no `ServerInfo` at all, so every AI surface renders as `null` in that harness and covering them would mean seeding two more caches in a third file. `ui/web/scripts/auth-screenshots.mjs` already does the right thing for a feature with server capabilities: `npm run build`, `vite preview`, Playwright's `page.route('**/api/v1/**', …)` fulfilling every request from fixtures and **throwing** on one it did not expect. Task 8 copies that script's shape. Slice 1's Task 8 made the same choice.

---

## Task 1: The generated types, the 501, the six calls and the turn adapter

**Files:**
- Create: `ui/web/src/ai/turns.ts`, `ui/web/src/ai/turns.test.ts`
- Modify: `ui/web/src/api/types.ts`, `ui/web/src/api/queryKeys.ts`, `ui/web/src/api/errors.ts`, `ui/web/src/api/errors.test.ts`, `ui/web/src/api/useServerInfo.ts`, `ui/web/src/ai/useAi.ts`, `ui/web/src/ai/useAi.test.tsx`, `ui/web/test/fixtures.ts`, `ui/web/test/handlers.ts`
- Branch: `feat/ui-ai-search-by-meaning` (start it here: `git switch main && git pull && git switch -c feat/ui-ai-search-by-meaning`)

**Interfaces:**
- Produces in `ui/web/src/api/types.ts`:
  ```ts
  export type SearchMatch = S['SearchMatch']      // 'word' | 'meaning'
  export type SearchHit = S['SearchHit']
  export type SearchResults = S['SearchResults']
  export type AskRequest = S['AskRequest']
  export type AskItem = S['AskItem']
  export type AskAnswer = S['AskAnswer']
  export type ThreadSummary = S['ThreadSummary']
  export type ThreadMessage = S['ThreadMessage']
  export type Thread = S['Thread']
  export type Threads = S['Threads']
  ```
- Produces in `ui/web/src/api/queryKeys.ts`:
  ```ts
  search: (inv: string, q: string) => ['search', inv, q] as const
  threads: (inv: string) => ['askThreads', inv] as const
  thread: (inv: string, id: string) => ['askThread', inv, id] as const
  ```
- Produces in `ui/web/src/ai/useAi.ts`:
  ```ts
  export function useSmartSearch(inv: string, q: string, enabled: boolean): UseQueryResult<SearchResults, ApiError>
  export function useThreads(inv: string, enabled: boolean): UseQueryResult<Threads, ApiError>
  export function useThread(inv: string, threadId: string | null): UseQueryResult<Thread, ApiError>
  export function useAskTaldro(inv: string): UseMutationResult<AskAnswer, ApiError, AskRequest>
  export function useDeleteThread(inv: string): UseMutationResult<void, ApiError, string>
  export function useDeleteThreads(inv: string): UseMutationResult<void, ApiError, void>
  ```
- Produces in `ui/web/src/ai/turns.ts`:
  ```ts
  export interface Turn { id: string; role: 'you' | 'taldro'; body: string; items: AskItem[] }
  export function questionTurn(seq: number, question: string): Turn
  export function turnOfAnswer(seq: number, answer: AskAnswer): Turn
  export function turnsOfThread(thread: Thread | undefined): Turn[]
  ```
- Produces in `ui/web/test/fixtures.ts`: `searchResults`, `askAnswer`, `threadSummary`, `thread`; `serverWithAi` gains `smart_search`.

- [ ] **Step 1: The failing tests**

Create `ui/web/src/ai/turns.test.ts`:

```ts
import { describe, expect, it } from 'vitest'

import type { AskAnswer, Thread } from '@/api/types'
import { questionTurn, turnOfAnswer, turnsOfThread } from '@/ai/turns'

const DRILL = '33333333-3333-7333-8333-333333333333'

const answer: AskAnswer = {
  thread_id: '44444444-4444-7444-8444-444444444444',
  answer: 'The cordless drill is in the Garage, on the second shelf.',
  items: [{ id: DRILL, name: 'Cordless drill', path: [{ id: 'g', name: 'Garage' }] }],
}

const stored: Thread = {
  id: answer.thread_id,
  title: 'where is the drill?',
  created_at: '2026-09-18T09:00:00Z',
  updated_at: '2026-09-18T09:00:05Z',
  messages: [
    { id: 'm1', role: 'user', body: 'where is the drill?', item_ids: [], created_at: '2026-09-18T09:00:00Z' },
    {
      id: 'm2',
      role: 'assistant',
      body: 'The cordless drill is in the Garage, on the second shelf.',
      item_ids: [DRILL],
      created_at: '2026-09-18T09:00:05Z',
    },
  ],
}

describe('turns', () => {
  /**
   * The turn made in this session carries everything a link needs, because `AskAnswer.items` is
   * `AskItem[]` -- id, name and path.
   * Mutation: return `items: []` from `turnOfAnswer` -> the `items` assertion fails.
   */
  it('gives an answer made here its cited items', () => {
    const t = turnOfAnswer(1, answer)
    expect(t.role).toBe('taldro')
    expect(t.body).toBe(answer.answer)
    expect(t.items).toEqual(answer.items)
    expect(t.id).not.toBe(questionTurn(1, 'x').id)
  })

  /**
   * A turn READ BACK carries `item_ids` and nothing else -- no name, no path -- and there is no
   * batch item endpoint to resolve them with. A link whose visible label is a uuid is worse than
   * no link, so a stored turn draws none. `turns.ts` is the single seam: the day the contract
   * carries `items` on a stored message, this function maps it and nothing else changes.
   * Mutation: map `item_ids` into `items` as `{ id, name: id, path: [] }` -> this fails on the
   * `toEqual([])`, which is the whole point of the rule.
   */
  it('gives a stored answer no items, because ids alone cannot be labelled', () => {
    const turns = turnsOfThread(stored)
    expect(turns).toHaveLength(2)
    expect(turns[0]).toMatchObject({ role: 'you', body: 'where is the drill?', items: [] })
    expect(turns[1]?.role).toBe('taldro')
    expect(turns[1]?.body).toBe('The cordless drill is in the Garage, on the second shelf.')
    expect(turns[1]?.items).toEqual([])
  })

  /** Nothing loaded is an empty conversation, not a crash and not a spinner's worth of turns. */
  it('reads an absent thread as no turns', () => {
    expect(turnsOfThread(undefined)).toEqual([])
  })

  /**
   * Ids are derived from a sequence the page owns, not from `Math.random` or `crypto`: two turns
   * of the same question in the same conversation must have stable keys across a re-render.
   * Mutation: return the same `id` for both roles -> React's key warning aside, this fails.
   */
  it('keys a question and an answer apart', () => {
    expect(questionTurn(2, 'a').id).not.toBe(turnOfAnswer(2, answer).id)
    expect(questionTurn(2, 'a').id).toBe(questionTurn(2, 'b').id)
  })
})
```

Append to `ui/web/src/api/errors.test.ts`:

```ts
describe('a 501 from a route that is only a contract', () => {
  /**
   * The API publishes `search`, `ask` and the thread routes before it answers them, and a
   * documented `501 not_implemented` is what they answer in between. Without the code in
   * `ERROR_CODES`, `isApiErrorCode` rejects it, `fallbackCode(501)` returns `internal`, and
   * `isRetryable('internal')` is TRUE -- so react-query would retry a route that will answer 501
   * every time, three requests per settled keystroke. This is the same fix, for the same reason,
   * that slice 1 made for `bad_gateway`.
   * Mutation: remove `'not_implemented'` from `ERROR_CODES` -> the first assertion reads
   * `'internal'` and the third reads `true`.
   */
  it('keeps its own code and is never retried', () => {
    const body = {
      error: { code: 'not_implemented', message: 'not answered yet', request_id: 'r1' },
    }
    const e = fromResponse(body, new Response(JSON.stringify(body), { status: 501 }))
    expect(e.code).toBe('not_implemented')
    expect(e.status).toBe(501)
    expect(isRetryable(e)).toBe(false)
  })
})
```

Adjust that block's imports to whatever the file already imports (`fromResponse`, `isRetryable` come from `./errors`).

Append to `ui/web/src/ai/useAi.test.tsx`:

```tsx
describe('ask taldro', () => {
  /**
   * The body is the contract's `AskRequest` and nothing else: `thread_id` is omitted on a first
   * question rather than sent as null, because `exactOptionalPropertyTypes` is on here and the
   * API's `Option<Uuid>` is "absent", not "null".
   * Mutation: always send `thread_id` -> the first body assertion fails on the extra key.
   */
  it('sends the question, and the thread only when there is one', async () => {
    const bodies: unknown[] = []
    server.use(
      http.post(`${base}/inventories/:inv/ai/ask`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(askAnswer())
      }),
    )
    const { result } = renderHook(() => useAskTaldro(inventory.id), { wrapper })
    await act(async () => {
      await result.current.mutateAsync({ question: 'where is the drill?' })
    })
    await act(async () => {
      await result.current.mutateAsync({ question: 'and the bits?', thread_id: 'T1' })
    })
    expect(bodies[0]).toEqual({ question: 'where is the drill?' })
    expect(bodies[1]).toEqual({ question: 'and the bits?', thread_id: 'T1' })
  })

  /**
   * One question is one AI action against the same counter a draft spends, so the allowance is
   * re-read after EVERY ask -- settled, not success, because a question that failed may still
   * have been charged for.
   * Mutation: `onSuccess` instead of `onSettled` -> the second count assertion reads 1.
   */
  it('re-reads the allowance after a question, answered or not', async () => {
    let allowance = 0
    server.use(
      http.get(`${base}/me/ai`, () => {
        allowance += 1
        return HttpResponse.json(myAi({ access: 'taste', taste_remaining: 5 }))
      }),
      http.post(`${base}/inventories/:inv/ai/ask`, () =>
        HttpResponse.json({ error: { code: 'bad_gateway', message: 'x', details: { reason: 'ai_provider' } } }, { status: 502 }),
      ),
    )
    const qc = makeQueryClient()
    const wrap = ({ children }: { children: ReactNode }) => (
      <QueryClientProvider client={qc}>{children}</QueryClientProvider>
    )
    const { result } = renderHook(
      () => ({ mine: useMyAi(true), ask: useAskTaldro(inventory.id) }),
      { wrapper: wrap },
    )
    await waitFor(() => expect(allowance).toBe(1))
    await act(async () => {
      await result.current.ask.mutateAsync({ question: 'q' }).catch(() => undefined)
    })
    await waitFor(() => expect(allowance).toBe(2))
  })

  /**
   * `503 ai_disabled` is the one answer that proves `GET /server` is stale: the capability
   * document said ask exists and the route says no provider is configured. Re-reading it is what
   * makes the nav item and the whole page disappear on the next paint.
   * Mutation: drop the `onError` handler -> `server` stays at 1.
   */
  it('re-reads the capability document when the route says AI is off', async () => {
    let servers = 0
    server.use(
      http.get(`${base}/server`, () => {
        servers += 1
        return HttpResponse.json(serverWithAi({ ask: true }))
      }),
      http.post(`${base}/inventories/:inv/ai/ask`, () =>
        HttpResponse.json({ error: { code: 'unavailable', message: 'x', details: { reason: 'ai_disabled' } } }, { status: 503 }),
      ),
    )
    const qc = makeQueryClient()
    const wrap = ({ children }: { children: ReactNode }) => (
      <QueryClientProvider client={qc}>{children}</QueryClientProvider>
    )
    const { result } = renderHook(
      () => ({ info: useServerInfo(), ask: useAskTaldro(inventory.id) }),
      { wrapper: wrap },
    )
    await waitFor(() => expect(servers).toBe(1))
    await act(async () => {
      await result.current.ask.mutateAsync({ question: 'q' }).catch(() => undefined)
    })
    await waitFor(() => expect(servers).toBe(2))
  })
})

describe('the smart search', () => {
  /**
   * **MUST-RUN mutation MW2 (the hook half).** A server that computes no embeddings is never
   * asked. Not "asked and ignored": the request itself is what must not happen, because
   * `GET /search` on such a server is a round trip for a list the screen will not draw.
   * Mutation: drop `enabled` from `useSmartSearch` -> `calls` is 1.
   */
  it('asks nothing when the server does not search by meaning', async () => {
    let calls = 0
    server.use(
      http.get(`${base}/inventories/:inv/search`, () => {
        calls += 1
        return HttpResponse.json(searchResults())
      }),
    )
    const { result } = renderHook(() => useSmartSearch(inventory.id, 'drill', false), { wrapper })
    await new Promise((r) => setTimeout(r, 20))
    expect(calls).toBe(0)
    expect(result.current.data).toBeUndefined()
  })

  /** And it sends the term and a bounded limit when it is on. */
  it('sends the term and a limit of 20', async () => {
    const urls: string[] = []
    server.use(
      http.get(`${base}/inventories/:inv/search`, ({ request }) => {
        urls.push(new URL(request.url).search)
        return HttpResponse.json(searchResults())
      }),
    )
    const { result } = renderHook(() => useSmartSearch(inventory.id, 'a hole maker', true), { wrapper })
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(urls[0]).toContain('q=a+hole+maker')
    expect(urls[0]).toContain('limit=20')
  })
})
```

Add the imports these need at the top of that file: `useAskTaldro`, `useSmartSearch` from `@/ai/useAi`, `useServerInfo` from `@/api/useServerInfo`, `askAnswer`, `searchResults`, `serverWithAi` from `../../test/fixtures`, and `act`, `waitFor` from `@testing-library/react` if they are not there already.

- [ ] **Step 2: Run them, see them fail**

Run: `git add ui/web/src/ai/turns.test.ts ui/web/src/api/errors.test.ts ui/web/src/ai/useAi.test.tsx && git commit -m "test(ui): the turn adapter, the 501 code and the six AI calls" && git push -u origin feat/ui-ai-search-by-meaning`

Run: `w0-build feat/ui-ai-search-by-meaning 'cd ui/web && npm ci && npx vitest run src/ai/turns.test.ts src/api/errors.test.ts src/ai/useAi.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`. `turns.test.ts` fails with `Failed to resolve import "@/ai/turns"`; `errors.test.ts` fails on `expect(e.code).toBe('not_implemented')` receiving `'internal'`; `useAi.test.tsx` fails to resolve `useAskTaldro`, `useSmartSearch`, `askAnswer`, `searchResults`.

- [ ] **Step 3: The types, the keys, the code**

`ui/web/src/api/types.ts`, at the end, after slice 1's block:

```ts
// --- AI slice 2: ask taldro, and the search by meaning under it ---

/** `word` when the term occurs in the text; `meaning` when only the embedding brought it. An
 *  item found both ways is `word`, because that is the stronger statement to a reader. */
export type SearchMatch = S['SearchMatch']
/** An `ItemDto` plus `path`, `score` and `matched`. `score` ranks within ONE answer and is
 *  meaningless between two, so nothing renders it. */
export type SearchHit = S['SearchHit']
export type SearchResults = S['SearchResults']
export type AskRequest = S['AskRequest']
/** An item an answer rests on: always an item of this inventory the caller may read. */
export type AskItem = S['AskItem']
export type AskAnswer = S['AskAnswer']
export type ThreadSummary = S['ThreadSummary']
/** `item_ids` and no names: see `ai/turns.ts` for why a stored turn draws no links. */
export type ThreadMessage = S['ThreadMessage']
export type Thread = S['Thread']
export type Threads = S['Threads']
```

`ui/web/src/api/queryKeys.ts`, in the `qk` object after `myAi`:

```ts
  /** One inventory's hits for one term. Inventory-scoped, so it is in `contentKeys` below. */
  search: (inv: string, q: string) => ['search', inv, q] as const,
  /** This person's conversations about one inventory. */
  threads: (inv: string) => ['askThreads', inv] as const,
  /** One conversation, with its turns. */
  thread: (inv: string, id: string) => ['askThread', inv, id] as const,
```

and in `contentKeys`, beside the existing entries:

```ts
  // A write changes what a search returns, so `search` needs the invalidation outright. The two
  // thread keys are here for the REMOVAL half: `forgetInventory` walks this same list, and a
  // conversation left in the cache would name an inventory the API now answers 404 for. The
  // invalidation they also get is one refetch of a small list, and only while the ask screen is
  // mounted -- react-query refetches active queries and no others.
  const search: QueryKey = ['search', inv]
  const askThreads: QueryKey = ['askThreads', inv]
  const askThread: QueryKey = ['askThread', inv]
  return [items, item, lookup, search, askThreads, askThread, qk.trash(inv), qk.inventory(inv)]
```

`ui/web/src/api/errors.ts`, in `ERROR_CODES` after `'bad_gateway'`:

```ts
  // The 501 a route answers between the contract that publishes it and the PR that implements
  // it. Without it here `isApiErrorCode` rejects the code, `fallbackCode(501)` returns
  // `internal`, and `isRetryable` says yes -- so a client would retry a route that will answer
  // 501 every time. It is deliberately absent from `isRetryable`: nothing about a 501 is a
  // moment that passes.
  'not_implemented',
```

`ui/web/src/api/useServerInfo.ts`, the frozen default gains the fourth flag:

```ts
export const NO_AI: AiInfo = Object.freeze({
  drafts: false,
  ask: false,
  generic: false,
  // Loading and failure both read as "this server does not search by meaning", the same
  // direction as the other three: a section that appears and then disappears is worse than one
  // that appears a beat late.
  smart_search: false,
})
```

- [ ] **Step 4: The turn adapter**

Create `ui/web/src/ai/turns.ts`:

```ts
import type { AskAnswer, AskItem, Thread } from '@/api/types'

/**
 * One line of a conversation, in the one shape the screen draws.
 *
 * The contract gives a turn in two shapes and they do not carry the same thing. `AskAnswer`, the
 * answer to the question just asked, carries `items: AskItem[]` -- id, name and path, everything
 * a link needs. `ThreadMessage`, a turn read back from the server, carries `item_ids: string[]`
 * and nothing else, and there is no batch item endpoint to resolve them with: a reopened thread
 * of twenty turns would cost up to sixty `GET /items/{id}` requests to label its links.
 *
 * So a stored turn gets NO items. A link whose visible label is `0199c3f4-…` is worse than no
 * link -- unreadable, unpronounceable to a screen reader, and a raw identifier on screen for no
 * gain. This module is the single seam: the day `ThreadMessage` carries `items`, `turnsOfThread`
 * maps that field and `Conversation` does not change at all.
 */
export interface Turn {
  /** Stable across re-renders; derived from a sequence the page owns, never from randomness. */
  id: string
  role: 'you' | 'taldro'
  body: string
  /** The items this turn's answer rests on. Always empty for a question, and for a stored turn. */
  items: AskItem[]
}

/** The question, echoed into the conversation the moment it is sent. */
export function questionTurn(seq: number, question: string): Turn {
  return { id: `q${seq}`, role: 'you', body: question, items: [] }
}

/** The answer to a question asked in this session, with everything it cited. */
export function turnOfAnswer(seq: number, answer: AskAnswer): Turn {
  return { id: `a${seq}`, role: 'taldro', body: answer.answer, items: answer.items }
}

/**
 * A conversation read back from the server. `role` is the API's own word; anything that is not
 * `user` is the machine, which is the safe direction: a turn mislabelled as the person's would
 * put an answer behind the word "You".
 */
export function turnsOfThread(thread: Thread | undefined): Turn[] {
  if (thread === undefined) return []
  return thread.messages.map((m) => ({
    id: m.id,
    role: m.role === 'user' ? ('you' as const) : ('taldro' as const),
    body: m.body,
    items: [],
  }))
}
```

- [ ] **Step 5: The six calls**

Append to `ui/web/src/ai/useAi.ts` (and extend its import of `@/api/types` with the new aliases, and its `@tanstack/react-query` import with nothing — it already has all four):

```ts
/**
 * `GET /inventories/{inv}/search`: word matches and, where this server computes embeddings,
 * matches by meaning beneath them.
 *
 * NOT an AI call. No provider is dialled, nothing leaves the server and nobody is billed -- which
 * is why `enabled` is `ai.smart_search` and not `ai.ask`, and why this hook lives beside the AI
 * calls rather than among them only because the section it feeds is labelled by meaning.
 *
 * `enabled` carries BOTH the capability and "there is a term", passed in rather than read here so
 * the hook has one job. `limit` is fixed at 20: the contract's default, the spec's "top 20", and
 * a number a person scrolls rather than pages.
 */
export function useSmartSearch(
  inv: string,
  q: string,
  enabled: boolean,
): UseQueryResult<SearchResults, ApiError> {
  return useQuery<SearchResults, ApiError>({
    queryKey: qk.search(inv, q),
    queryFn: () =>
      unwrap(
        api.GET('/api/v1/inventories/{inv}/search', {
          params: { path: { inv }, query: { q, limit: 20 } },
        }),
      ),
    enabled,
  })
}

/** This person's conversations about this inventory, newest use first (the API orders them). */
export function useThreads(inv: string, enabled: boolean): UseQueryResult<Threads, ApiError> {
  return useQuery<Threads, ApiError>({
    queryKey: qk.threads(inv),
    queryFn: () => unwrap(api.GET('/api/v1/inventories/{inv}/ai/threads', { params: { path: { inv } } })),
    enabled,
  })
}

/**
 * One conversation. `null` is "there is no open conversation" -- a fresh page -- and is not a
 * request for one, so the hook is disabled rather than being handed an empty id.
 */
export function useThread(inv: string, threadId: string | null): UseQueryResult<Thread, ApiError> {
  return useQuery<Thread, ApiError>({
    queryKey: qk.thread(inv, threadId ?? ''),
    queryFn: () =>
      unwrap(
        api.GET('/api/v1/inventories/{inv}/ai/threads/{id}', {
          params: { path: { inv, id: threadId ?? '' } },
        }),
      ),
    enabled: threadId !== null,
  })
}

/**
 * `POST /inventories/{inv}/ai/ask`. One question is ONE AI action against the same ledger and the
 * same lifetime allowance a draft spends, however many provider calls the API makes for it.
 *
 * Mutations are never retried (`makeQueryClient`), which is right twice over: a replayed question
 * spends a second action, and every failure this can produce is one the person is told about in
 * a line and can send again by hand -- with the question still in the box.
 */
export function useAskTaldro(inv: string): UseMutationResult<AskAnswer, ApiError, AskRequest> {
  const qc = useQueryClient()
  return useMutation<AskAnswer, ApiError, AskRequest>({
    mutationFn: (body) =>
      unwrap(api.POST('/api/v1/inventories/{inv}/ai/ask', { params: { path: { inv } }, body })),
    onError: async (e) => {
      // Exactly `useDraftFromPhoto`'s rule: the one answer that proves `GET /server` is stale.
      const reason = e.code === 'unavailable' ? e.objectDetail()?.['reason'] : undefined
      if (reason === 'ai_disabled') await qc.invalidateQueries({ queryKey: qk.server() })
    },
    onSettled: async () => {
      // Settled, not success: a question that failed may still have been charged for. The thread
      // list is re-read too -- a first question creates a conversation and every question moves
      // one to the top of the list.
      await Promise.all([
        qc.invalidateQueries({ queryKey: qk.myAi() }),
        qc.invalidateQueries({ queryKey: qk.threads(inv) }),
      ])
    },
  })
}

/** `DELETE /inventories/{inv}/ai/threads/{id}`: one conversation, gone from the server. */
export function useDeleteThread(inv: string): UseMutationResult<void, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, string>({
    mutationFn: (id) =>
      unwrapVoid(
        api.DELETE('/api/v1/inventories/{inv}/ai/threads/{id}', { params: { path: { inv, id } } }),
      ),
    onSuccess: async (_v, id) => {
      // Removed, not invalidated: the conversation is gone, and a refetch of it is a guaranteed
      // 404 banner over a screen that is already on its way out. This is `forgetInventory`'s rule
      // applied to one row.
      qc.removeQueries({ queryKey: qk.thread(inv, id) })
      await qc.invalidateQueries({ queryKey: qk.threads(inv) })
    },
  })
}

/** `DELETE /inventories/{inv}/ai/threads`: every conversation this person has here. */
export function useDeleteThreads(inv: string): UseMutationResult<void, ApiError, void> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, void>({
    mutationFn: () =>
      unwrapVoid(api.DELETE('/api/v1/inventories/{inv}/ai/threads', { params: { path: { inv } } })),
    onSuccess: async () => {
      qc.removeQueries({ queryKey: ['askThread', inv] })
      await qc.invalidateQueries({ queryKey: qk.threads(inv) })
    },
  })
}
```

`unwrapVoid` is already exported from `@/api/client`; add it to this file's import.

- [ ] **Step 6: The fixtures and the handlers**

`ui/web/test/fixtures.ts` — extend `serverWithAi` and add four factories:

```ts
export function serverWithAi(over: Partial<AiInfo> = {}): ServerInfo {
  return serverInfo({ ai: { drafts: true, ask: false, generic: false, smart_search: false, ...over } })
}

export const DRILL_ID = '33333333-3333-7333-8333-333333333333'
export const THREAD_ID = '44444444-4444-7444-8444-444444444444'

/** One word hit and one meaning hit, which is the only shape the section has to tell apart. */
export function searchResults(hits: SearchHit[] | null = null): SearchResults {
  if (hits !== null) return { hits }
  return {
    hits: [
      { ...item({ id: DRILL_ID, name: 'Cordless drill' }), path: [], score: 0.9, matched: 'word' },
      {
        ...item({ id: '55555555-5555-7555-8555-555555555555', name: 'Masonry bit set' }),
        path: [{ id: 'g', name: 'Garage' }],
        score: 0.5,
        matched: 'meaning',
      },
    ] as SearchHit[],
  }
}

export function askAnswer(over: Partial<AskAnswer> = {}): AskAnswer {
  return {
    thread_id: THREAD_ID,
    answer: 'The cordless drill is in the Garage, on the second shelf.',
    items: [{ id: DRILL_ID, name: 'Cordless drill', path: [{ id: 'g', name: 'Garage' }] }],
    ...over,
  }
}

export function threadSummary(over: Partial<ThreadSummary> = {}): ThreadSummary {
  return {
    id: THREAD_ID,
    title: 'where is the drill?',
    message_count: 2,
    created_at: '2026-09-18T09:00:00Z',
    updated_at: '2026-09-18T09:00:05Z',
    ...over,
  }
}

export function thread(over: Partial<Thread> = {}): Thread {
  return {
    id: THREAD_ID,
    title: 'where is the drill?',
    created_at: '2026-09-18T09:00:00Z',
    updated_at: '2026-09-18T09:00:05Z',
    messages: [
      { id: 'm1', role: 'user', body: 'where is the drill?', item_ids: [], created_at: '2026-09-18T09:00:00Z' },
      {
        id: 'm2',
        role: 'assistant',
        body: 'The cordless drill is in the Garage, on the second shelf.',
        item_ids: [DRILL_ID],
        created_at: '2026-09-18T09:00:05Z',
      },
    ],
    ...over,
  }
}
```

`item({…})` is the existing item factory in that file; if its name differs, use whatever it is called. Import the new types from `@/api/types`.

`ui/web/test/handlers.ts` — a new banner and six handlers, before the closing `]`:

```ts
  // --- AI slice 2 ---
  // Like slice 1: everything AI is OFF in `serverInfo()`, `smart_search` included, so every
  // screen renders exactly what it rendered before this slice and a test that wants ask or
  // meaning says so with `server.use(http.get(`${base}/server`, () =>
  // HttpResponse.json(serverWithAi({ ask: true, smart_search: true }))))`.
  http.get(`${base}/inventories/:inv/search`, () => HttpResponse.json(searchResults())),
  http.post(`${base}/inventories/:inv/ai/ask`, () => HttpResponse.json(askAnswer())),
  http.get(`${base}/inventories/:inv/ai/threads`, () =>
    HttpResponse.json({ threads: [threadSummary()] }),
  ),
  http.delete(`${base}/inventories/:inv/ai/threads`, () => new HttpResponse(null, { status: 204 })),
  http.get(`${base}/inventories/:inv/ai/threads/:id`, () => HttpResponse.json(thread())),
  http.delete(`${base}/inventories/:inv/ai/threads/:id`, () => new HttpResponse(null, { status: 204 })),
```

The two `DELETE /ai/threads` handlers must be registered in that order — MSW matches in order, and `:id` would otherwise swallow neither, but the collectionless DELETE reads clearest first.

- [ ] **Step 7: Run them, see them pass**

Run: `git add ui/web/src/ai/turns.ts ui/web/src/ai/useAi.ts ui/web/src/api/types.ts ui/web/src/api/queryKeys.ts ui/web/src/api/errors.ts ui/web/src/api/useServerInfo.ts ui/web/test/fixtures.ts ui/web/test/handlers.ts && git commit -m "feat(ui): the ask and search calls, the turn adapter and the 501 code" && git push`

Run: `w0-build feat/ui-ai-search-by-meaning 'cd ui/web && npm ci && npx vitest run src/ai src/api; echo "EXIT=$?"'`

Expected: `EXIT=0`, every file in `src/ai` and `src/api` green, including slice 1's `useServerInfo.test.tsx` and `AiSettings.test.tsx` (the extra `smart_search: false` in `NO_AI` and in `serverWithAi` changes no assertion they make).

- [ ] **Step 8: Run the mutation, see it break the named assertion**

Mutation: in `ui/web/src/api/errors.ts`, delete the `'not_implemented',` line.

Run: `w0-build feat/ui-ai-search-by-meaning 'cd ui/web && npm ci && npx vitest run src/api/errors.test.ts; echo "EXIT=$?"'`

Expected: `EXIT=1`, `keeps its own code and is never retried` fails on `expect(e.code).toBe('not_implemented')` with received `'internal'`. Revert.

- [ ] **Step 9: Format and commit**

Run: `w0-build feat/ui-ai-search-by-meaning 'cd ui/web && npm ci && npx prettier --write src/ai src/api test && cd ../.. && git diff -- ui/web; echo "EXIT=$?"'`

Apply the printed diff locally, then: `git add ui/web/src/ai ui/web/src/api ui/web/test && git commit -m "style(ui): prettier on the slice 2 API layer" && git push`

---

## Task 2: The copy — three renames, and every new word

**Files:**
- Modify: `ui/web/src/ai/copy.ts`, `ui/web/src/ai/copy.test.ts`, `ui/web/src/ai/AiSettings.tsx`, `ui/web/src/ai/AiSettings.test.tsx`, plus every file `git grep` finds still holding a renamed string
- Branch: `feat/ui-ai-search-by-meaning` (continues Task 1)

**Interfaces:**
- Renames `draftsLeft(n)` → `aiActionsLeft(n)`; changes the text of `ALLOWANCE_USED` and `EMAIL_UNVERIFIED`; moves the account card's heading into `AI_CARD_TITLE`.
- Produces the new constants and the two new functions exactly as the *Exact copy* table in *Decided questions* fixes them, plus:
  ```ts
  export function askFailureLine(error: ApiError): string
  export function threadWhen(iso: string): string
  ```
- `failureLine(error)` keeps its name and its meaning (the draft's line) and delegates its two refusal branches to a new private `answerableRefusal(error)`.

- [ ] **Step 1: Find every old string, before changing one**

Run: `git grep -n "draftsLeft\|free AI draft\|Your free AI drafts\|to use AI drafts\|AI drafts" -- ui/web`

Write the file list down. On the day this plan was written it was `ui/web/src/ai/copy.ts`, `ui/web/src/ai/copy.test.ts`, `ui/web/src/ai/AiSettings.tsx` and `ui/web/src/ai/AiSettings.test.tsx` — slice 1's PR 2 had not merged. If it has by now, `ui/web/src/ai/PhotoDraft.tsx`, `ui/web/src/ai/PhotoDraft.test.tsx` and `ui/web/src/routes/items/NewPage.test.tsx` are in the list too, and they are renamed here with everything else. **Every hit is renamed; none is left behind.**

- [ ] **Step 2: The failing tests**

In `ui/web/src/ai/copy.test.ts`, replace the `draftsLeft` describe with this one and append the three new ones:

```ts
describe('aiActionsLeft', () => {
  /**
   * The counter counts ACTIONS, not drafts, because one question is one AI action against the
   * same lifetime allowance a draft spends and `GET /me/ai` counts down by one for either. A
   * person who has just asked something and watched "free AI drafts" drop has been told a
   * falsehood. The singular is a separate sentence, not a suffix rule, and Android ships both.
   * Mutation: return `${n} free AI actions left` for every n -> the `1` assertion fails.
   */
  it('has a sentence for one and a sentence for the rest', () => {
    expect(aiActionsLeft(1)).toBe('1 free AI action left')
    expect(aiActionsLeft(0)).toBe('0 free AI actions left')
    expect(aiActionsLeft(12)).toBe('12 free AI actions left')
  })

  /** The old wording is gone, not aliased: two names for one sentence is how two clients drift. */
  it('says nothing about drafts', () => {
    expect(aiActionsLeft(3)).not.toContain('draft')
  })
})

describe('the two answerable refusals', () => {
  /**
   * Both sentences now cover drafting AND asking, because one allowance covers both and one
   * confirmed address unlocks both. "Your free AI drafts are used up." beside a question box
   * would be a sentence about the wrong thing.
   * Mutation: restore either old string -> the matching assertion fails.
   */
  it('are about AI, not about drafts', () => {
    expect(ALLOWANCE_USED).toBe('Your free AI actions are used up.')
    expect(EMAIL_UNVERIFIED).toBe('Confirm your email address to use AI.')
  })
})

describe('askFailureLine', () => {
  /**
   * The same two-refusals-and-one-line shape as the draft's, with the question's own sentence
   * for everything else: "No draft this time" beside a question box is about the wrong thing.
   * Every other failure -- a provider that broke, a busy server, a rate limit, a timeout, an
   * offline browser, a 501 from a route that is only a contract -- is the same to somebody
   * standing in a garage, and each means "ask again in a moment".
   * Mutation: return ASK_FAILED unconditionally -> both `403` assertions fail.
   */
  it('tells the two answerable refusals apart from every other failure', () => {
    expect(askFailureLine(forbidden('ai_allowance_used'))).toBe(ALLOWANCE_USED)
    expect(askFailureLine(forbidden('email_unverified'))).toBe(EMAIL_UNVERIFIED)

    for (const e of [
      new ApiError({ status: 502, code: 'bad_gateway', message: 'x', detail: { reason: 'ai_provider' } }),
      new ApiError({ status: 503, code: 'unavailable', message: 'x', detail: { reason: 'ai_busy' } }),
      new ApiError({ status: 503, code: 'unavailable', message: 'x', detail: { reason: 'ai_disabled' } }),
      new ApiError({ status: 429, code: 'rate_limited', message: 'x', detail: { retry_after_seconds: 9 } }),
      new ApiError({ status: 501, code: 'not_implemented', message: 'x' }),
      new ApiError({ status: 504, code: 'timeout', message: 'x' }),
      new ApiError({ status: 0, code: 'network', message: 'x' }),
      new ApiError({ status: 404, code: 'not_found', message: 'x' }),
      forbidden('something_new'),
    ]) {
      expect(askFailureLine(e)).toBe(ASK_FAILED)
    }
  })

  /** The two functions share their refusal branch and differ only in their last line. */
  it('differs from the draft line only where it has to', () => {
    const e = new ApiError({ status: 504, code: 'timeout', message: 'x' })
    expect(failureLine(e)).toBe(DRAFT_FAILED)
    expect(askFailureLine(e)).toBe(ASK_FAILED)
    expect(failureLine(forbidden('ai_allowance_used'))).toBe(askFailureLine(forbidden('ai_allowance_used')))
  })
})

describe('the words the web deliberately does not have', () => {
  /**
   * There is no microphone and no spoken answer on the web in this release: the browser's
   * speech recognition sends audio to a third party in one browser and does not exist in
   * another, under a privacy sentence that says nothing leaves the machine. Android gets voice
   * on-device; the web says nothing at all about it, and a string is how that would leak back in.
   * Mutation: add a `SPEAK_ANSWERS` constant -> this fails on whichever word it contains.
   */
  it('mentions no voice, no microphone and no speaking', async () => {
    const copy: Record<string, unknown> = await import('@/ai/copy')
    const words = Object.values(copy)
      .filter((v): v is string => typeof v === 'string')
      .join(' ')
      .toLowerCase()
    for (const banned of ['voice', 'microphone', 'speak', 'spoken', 'say it', 'listen']) {
      expect(words).not.toContain(banned)
    }
  })
})

describe('the conversation copy', () => {
  /**
   * The retention sentence carries NO number, and that is the decision: the retention is
   * `TALDRO_AI_THREAD_RETENTION_DAYS` on the server, no endpoint publishes it, and a page that
   * printed "kept for 30 days" would be stating a setting it cannot read and would be wrong on
   * the first instance that changed it. What it says instead is true on every instance, and the
   * two actions it names are real buttons on the same screen.
   * Mutation: put "30 days" in the sentence -> the digit assertion fails.
   */
  it('says what is kept, who can see it, and what you can do -- and states no number', () => {
    expect(THREAD_PRIVACY).toBe(
      'Only you can see these conversations. Your questions and taldro’s answers are kept on ' +
        'this server so you can pick one up again, and are deleted after a while without use. ' +
        'You can delete one, or all of them, at any time.',
    )
    expect(THREAD_PRIVACY).not.toMatch(/\d/)
  })

  /** A row's second line prepends its own word to the app's relative phrase, as every screen does. */
  it('says when a conversation was last used', () => {
    const now = new Date('2026-09-18T10:00:00Z')
    expect(threadWhen('2026-09-18T09:58:00Z', now)).toBe('Last used 2 minutes ago')
  })
})
```

Add `ApiError`, `ASK_FAILED`, `DRAFT_FAILED`, `THREAD_PRIVACY`, `aiActionsLeft`, `askFailureLine`, `failureLine`, `threadWhen` to that file's imports, and keep its existing `forbidden()` helper.

In `ui/web/src/ai/AiSettings.test.tsx`, change the two counter assertions to the new wording (`'1 free AI action left'`, `/free AI action/i`) and append:

```ts
  /**
   * The card is about AI, not about drafts: its counter is the allowance a question spends too,
   * and its privacy paragraph already covers both. So a server that answers questions and drafts
   * nothing still shows the card -- with the counter and the paragraph, and without the switch,
   * which is about photographs and only about photographs.
   * Mutation: keep `if (!ai.drafts) return null` -> the heading assertion fails.
   */
  it('appears on a server that answers questions and drafts nothing', async () => {
    withAi({ drafts: false, ask: true })
    server.use(
      http.get(`${base}/me/ai`, () => HttpResponse.json(myAi({ access: 'taste', taste_remaining: 4 }))),
    )
    await renderWithRouter(<AiSettings />)
    expect(await screen.findByRole('heading', { name: 'AI' })).toBeInTheDocument()
    expect(await screen.findByText('4 free AI actions left')).toBeInTheDocument()
    expect(screen.queryByRole('switch')).not.toBeInTheDocument()
  })
```

- [ ] **Step 3: Run them, see them fail**

Run: `git add ui/web/src/ai/copy.test.ts ui/web/src/ai/AiSettings.test.tsx && git commit -m "test(ui): the AI counter counts actions, and the conversation copy" && git push`

Run: `w0-build feat/ui-ai-search-by-meaning 'cd ui/web && npm ci && npx vitest run src/ai/copy.test.ts src/ai/AiSettings.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`. `copy.test.ts` cannot resolve `aiActionsLeft`, `askFailureLine`, `ASK_FAILED`, `THREAD_PRIVACY`, `threadWhen`; `AiSettings.test.tsx` fails on `'4 free AI actions left'` and on the heading `AI`.

- [ ] **Step 4: The copy module**

In `ui/web/src/ai/copy.ts`: change the two refusal constants and replace `draftsLeft`, then append the new block. The header comment gains one sentence.

```ts
import { formatRelative } from '@/lib/format'
import type { ApiError } from '@/api/errors'

/**
 * Every user-visible word the AI features put on screen, in one module.
 *
 * Not an i18n layer and not a style: the Android app ships the same features with the same
 * strings in the same release, and "the same" has to be checkable. One file per platform means
 * a reviewer can put them side by side; a string typed into the component that happened to need
 * it means nobody ever can. The taldro localisation work will take this file as its input.
 *
 * Slice 2's table in `docs/superpowers/plans/2026-09-18-ai-slice2-web.md` is the REFERENCE for
 * both clients: the Android plan maps onto it rather than writing its own.
 */
```

```ts
/** `403 forbidden`, `details.reason = "ai_allowance_used"`. One allowance covers drafts AND
 *  questions -- one question is one AI action -- so the sentence names neither. */
export const ALLOWANCE_USED = 'Your free AI actions are used up.'
/** `403 forbidden`, `details.reason = "email_unverified"`. Same reason: one address, all of AI. */
export const EMAIL_UNVERIFIED = 'Confirm your email address to use AI.'
/** The account card's heading. It covers everything about AI that belongs to the account, which
 *  since slice 2 includes the allowance a question spends. */
export const AI_CARD_TITLE = 'AI'

/**
 * `MyAi.taste_remaining`, as a sentence. ACTIONS, not drafts: a draft is one and a question is
 * one, against the same lifetime counter, and `GET /me/ai` counts down by one for either.
 * Singular and plural are two sentences, not a suffix.
 */
export function aiActionsLeft(n: number): string {
  return n === 1 ? '1 free AI action left' : `${n} free AI actions left`
}

// --- AI slice 2: ask taldro ---

/** The inventory nav item, and the page's own heading. */
export const ASK_NAV = 'Ask taldro'
/** The question box's label. */
export const ASK_LABEL = 'Your question'
/** Its placeholder: an example, so the first thing a person sees is the shape of a question. */
export const ASK_PLACEHOLDER = 'Where is the cordless drill?'
/** The send button. */
export const ASK_SEND = 'Ask'
/** The send button while a question is in flight. */
export const ASK_SENDING = 'Asking…'
/** The pending turn, INSIDE the conversation log -- not a second live region. */
export const ASK_THINKING = 'Looking through this inventory…'
/** An empty conversation. It names the kinds of question the API actually answers. */
export const ASK_EMPTY =
  'Ask about anything in this inventory — where something is, what is in a box, how many you have.'
/** Every failure that is not one of the two answerable refusals. `role="alert"`. */
export const ASK_FAILED = 'No answer this time'
/** The label on a question turn. */
export const TURN_YOU = 'You'
/** The label on an answer turn. */
export const TURN_TALDRO = 'taldro'
/** The accessible name of the cited-item group. Not drawn as a heading: the links say it. */
export const ANSWER_ITEMS_LABEL = 'Items this answer is about'
/** Back to a fresh conversation, from an open one. */
export const NEW_CONVERSATION = 'New conversation'

// --- AI slice 2: the conversations kept on the server ---

export const THREADS_HEADING = 'Earlier conversations'
export const THREADS_EMPTY = 'No conversations yet.'
export const THREAD_DELETE = 'Delete this conversation'
export const THREADS_DELETE_ALL = 'Delete all conversations'
export const THREADS_DELETE_ALL_TITLE = 'Delete all conversations?'
export const THREADS_DELETE_ALL_BODY =
  'Every conversation you have had about this inventory is removed from the server. This cannot be undone.'
export const THREADS_DELETE_ALL_CONFIRM = 'Delete them all'

/**
 * What is kept, who can see it, and what you can do about it -- in one paragraph beside the list.
 *
 * It states NO number of days on purpose. The retention is `TALDRO_AI_THREAD_RETENTION_DAYS` on
 * the server (30 by default, `0` meaning for ever) and NO endpoint publishes it: `GET /server`
 * carries the version, the registration mode, whether mail works and four AI booleans, and
 * nothing else. A screen that printed "kept for 30 days" would be stating a setting it cannot
 * read and would be wrong on the first self-hosted instance that changed it. What this says is
 * true on every instance, and the two actions it names are buttons on the same screen.
 *
 * The facts behind it: a thread belongs to one person and one inventory, another member of that
 * inventory gets a 404 for it, the stored body is the question as typed and the answer as
 * returned and never the assembled prompt, and deleting the account or the inventory takes the
 * threads with them.
 */
export const THREAD_PRIVACY =
  'Only you can see these conversations. Your questions and taldro’s answers are kept on ' +
  'this server so you can pick one up again, and are deleted after a while without use. ' +
  'You can delete one, or all of them, at any time.'

/** A row's second line. Every screen in this app prepends its own word to the relative phrase. */
export function threadWhen(iso: string, now: Date = new Date()): string {
  return `Last used ${formatRelative(iso, now)}`
}

// --- AI slice 2: search by meaning ---

/** Above the second section of the item list. */
export const MEANING_HEADING = 'Also matching by meaning'
/** On every row of it. A WORD, never a tint: status is never carried by colour alone. */
export const MEANING_MARK = 'matched by meaning'
/** In the section's place when the search route fails. Quiet: the word list above still works. */
export const MEANING_FAILED = 'Could not look by meaning this time'
/** The item list's empty state, on a server that searches by meaning. The old sentence --
 *  "Search looks at names and descriptions — not tags, and not property values." -- is FALSE
 *  there, and stays exactly as it is on a server that does not. */
export const NOTHING_BY_MEANING =
  'Nothing matches those words, and nothing in here is close in meaning either.'

/**
 * The refusal both features share, or `null` when this failure is not one of the two.
 *
 * Only two failures get a sentence of their own, and both because there is something the person
 * can go and do: spend no more, or confirm an address. Everything else is one line per feature.
 */
function answerableRefusal(error: ApiError): string | null {
  if (error.code === 'forbidden') {
    const reason = error.objectDetail()?.['reason']
    if (reason === 'ai_allowance_used') return ALLOWANCE_USED
    if (reason === 'email_unverified') return EMAIL_UNVERIFIED
  }
  return null
}

/** The draft's line. Branches on the CODE and then on `details.reason`, never on the status. */
export function failureLine(error: ApiError): string {
  return answerableRefusal(error) ?? DRAFT_FAILED
}

/**
 * The question's line. The same two refusals, and one sentence for everything else: a provider
 * that broke, a busy server, a rate limit, a timeout, an offline browser and a route that is
 * still only a contract are all the same to somebody holding a phone in a garage, and each of
 * them means "ask again in a moment". None of them makes anybody read a number.
 */
export function askFailureLine(error: ApiError): string {
  return answerableRefusal(error) ?? ASK_FAILED
}
```

- [ ] **Step 5: The account card**

`ui/web/src/ai/AiSettings.tsx` — three changes and nothing else:

```tsx
import { AI_CARD_TITLE, AUTO_DRAFT_LABEL, GENERIC_MODEL, aiActionsLeft, privacyCopy } from './copy'
```

```tsx
  const mine = useMyAi(ai.drafts || ai.ask)

  // The card is about AI on this account, and since slice 2 its counter is the allowance a
  // QUESTION spends too. A server that answers questions and drafts nothing still has an
  // allowance to show and a provider to name.
  if (!ai.drafts && !ai.ask) return null
```

```tsx
          <Title order={2} fz="lg">
            {AI_CARD_TITLE}
          </Title>
```

and the switch — which is about photographs and only about photographs — gets the one guard it needs:

```tsx
        {ai.drafts ? (
          <Switch
            checked={autoDraft}
            onChange={(e) => setAutoDraft(e.currentTarget.checked)}
            label={AUTO_DRAFT_LABEL}
          />
        ) : null}
```

and the counter line reads `{aiActionsLeft(remaining)}`.

Then rename every remaining hit from Step 1 (`draftsLeft` → `aiActionsLeft`, and the two sentences) in whatever files the grep found.

- [ ] **Step 6: Run them, see them pass**

Run: `git add ui/web/src/ai/copy.ts ui/web/src/ai/AiSettings.tsx && git commit -m "feat(ui): the counter counts AI actions, and the slice 2 copy" && git push`

Run: `w0-build feat/ui-ai-search-by-meaning 'cd ui/web && npm ci && npx vitest run src; echo "EXIT=$?"'`

Expected: `EXIT=0`, the whole web suite green. A failure here is almost certainly a file the Step 1 grep missed.

- [ ] **Step 7: Run the mutation, see it break the named assertion**

Mutation: in `ui/web/src/ai/copy.ts`, set `THREAD_PRIVACY` to `'… kept for 30 days …'` (any wording, as long as it contains the digits).

Run: `w0-build feat/ui-ai-search-by-meaning 'cd ui/web && npm ci && npx vitest run src/ai/copy.test.ts; echo "EXIT=$?"'`

Expected: `EXIT=1`, `says what is kept, who can see it, and what you can do -- and states no number` fails on `expect(THREAD_PRIVACY).not.toMatch(/\d/)`. Revert.

- [ ] **Step 8: Format and commit**

Run: `w0-build feat/ui-ai-search-by-meaning 'cd ui/web && npm ci && npx prettier --write src/ai && cd ../.. && git diff -- ui/web/src/ai; echo "EXIT=$?"'`

Apply the diff locally, then: `git add ui/web/src/ai && git commit -m "style(ui): prettier on the slice 2 copy" && git push`

---

## Task 3: Search by meaning, under the item list (opens PR 1)

**Files:**
- Create: `ui/web/src/ai/MeaningResults.tsx`, `ui/web/src/ai/MeaningResults.test.tsx`
- Modify: `ui/web/src/routes/items/ListPage.tsx`, `ui/web/src/routes/items/ListPage.test.tsx`
- Branch: `feat/ui-ai-search-by-meaning` (continues Task 2) — **this task opens PR 1**

**Interfaces:**
- Produces:
  ```ts
  export function meaningHits(results: SearchResults | undefined, shown: readonly string[]): SearchHit[]
  export function MeaningResults(props: { inv: string; hits: SearchHit[]; failed: boolean }): ReactNode
  ```
- Consumes `useSmartSearch` (Task 1), `useAi()` from `@/api/useServerInfo`, and `ItemCard` from `@/components/ItemCard`.
- `ListPage.tsx` keeps `useInfiniteItems` exactly as it is. Nothing about its pagination, its level filter, its sort or its URL state changes.

- [ ] **Step 1: The failing tests**

Create `ui/web/src/ai/MeaningResults.test.tsx`:

```tsx
import { screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'

import { MeaningResults, meaningHits } from '@/ai/MeaningResults'
import type { SearchHit, SearchResults } from '@/api/types'

import { inventory, searchResults } from '../../test/fixtures'
import { renderWithRouter } from '../../test/renderWithRouter'

function hit(id: string, name: string, matched: 'word' | 'meaning'): SearchHit {
  return { id, name, matched, path: [], score: 1 } as unknown as SearchHit
}

describe('meaningHits', () => {
  /**
   * Only the hits the SERVER labelled `meaning`. An item found both ways is labelled `word` by
   * the API, deliberately, because that is the stronger statement -- and it is already in the
   * grid above, so repeating it under "Also matching by meaning" would claim the weaker one.
   * Mutation: drop the `matched === 'meaning'` filter -> the length assertion reads 2.
   */
  it('keeps only what the words did not find', () => {
    const results: SearchResults = { hits: [hit('a', 'A', 'word'), hit('b', 'B', 'meaning')] }
    expect(meaningHits(results, []).map((h) => h.id)).toEqual(['b'])
  })

  /**
   * And nothing already on screen. The grid above is a different query with a different filter --
   * it may be scoped to one level while the search is not -- so the two lists can overlap even
   * though the API labelled the overlap `word`.
   * Mutation: ignore `shown` -> the length assertion reads 1 instead of 0.
   */
  it('drops anything the word list is already showing', () => {
    const results: SearchResults = { hits: [hit('b', 'B', 'meaning')] }
    expect(meaningHits(results, ['b'])).toEqual([])
  })

  /** Nothing loaded is no hits: a section that is not there yet is not a section that is empty. */
  it('reads an absent answer as nothing', () => {
    expect(meaningHits(undefined, [])).toEqual([])
  })
})

describe('MeaningResults', () => {
  /**
   * The mark is a WORD on every row, not a tint on the section: "status is never carried by
   * colour alone" is this app's rule, and somebody scrolling past the heading has to be able to
   * tell a meaning match from a word match without having read it.
   * Mutation: move the mark from the row to the heading -> the `getAllByText` count fails.
   */
  it('marks every row in words', async () => {
    const hits = meaningHits(searchResults(), [])
    await renderWithRouter(<MeaningResults inv={inventory.id} hits={hits} failed={false} />)
    expect(screen.getByRole('heading', { name: 'Also matching by meaning' })).toBeInTheDocument()
    expect(screen.getAllByText('matched by meaning')).toHaveLength(hits.length)
    expect(screen.getByRole('link', { name: 'Masonry bit set' })).toHaveAttribute(
      'href',
      `/inv/${inventory.id}/items/55555555-5555-7555-8555-555555555555`,
    )
  })

  /** No hits and no failure is no section at all -- not an empty heading over nothing. */
  it('draws nothing when there is nothing to draw', async () => {
    await renderWithRouter(<MeaningResults inv={inventory.id} hits={[]} failed={false} />)
    expect(screen.queryByRole('heading', { name: 'Also matching by meaning' })).not.toBeInTheDocument()
  })

  /**
   * A failure here is QUIET. The word list above is unaffected and still working, so an alert
   * banner over a working search would be an alarm about an enhancement. One plain dimmed line,
   * in the place the section would have been, and nothing else.
   * Mutation: render it with `role="alert"` -> the `queryByRole('alert')` assertion fails.
   */
  it('says one plain line when the search route fails, and raises no alarm', async () => {
    await renderWithRouter(<MeaningResults inv={inventory.id} hits={[]} failed />)
    expect(screen.getByText('Could not look by meaning this time')).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })
})
```

Append to `ui/web/src/routes/items/ListPage.test.tsx` (inside its existing `describe`, with `withAi` and `base`/`server`/`http`/`HttpResponse` imported as `AiSettings.test.tsx` does):

```tsx
  /**
   * **MUST-RUN mutation MW2.** A server that does not compute embeddings gets no "by meaning"
   * section, no mark, and -- the part that matters -- no request. Not "asked and ignored": the
   * round trip itself is what must not happen, and a client that made it would also be drawing
   * a section the moment somebody flipped a flag it never read.
   * Mutation: drop `ai.smart_search &&` from the `enabled` expression in `ListPage` -> `calls`
   * is 1 and this fails on `expect(calls).toBe(0)`.
   */
  it('draws no by-meaning section and makes no search request on a server without it', async () => {
    let calls = 0
    server.use(
      http.get(`${base}/inventories/:inv/search`, () => {
        calls += 1
        return HttpResponse.json(searchResults())
      }),
    )
    await mountAt(`/inv/${inventory.id}/items?parent=root&q=drill`)
    await screen.findByRole('heading', { name: 'Items' })
    await new Promise((r) => setTimeout(r, 300))
    expect(calls).toBe(0)
    expect(screen.queryByText('Also matching by meaning')).not.toBeInTheDocument()
    expect(screen.queryByText('matched by meaning')).not.toBeInTheDocument()
  })

  /**
   * With the capability, the section appears BENEATH the word matches and the word list is
   * untouched: same call, same pagination, same level filter. The two are separate queries on
   * purpose -- `GET /search` has no cursor, no parent and no sort, and trading working
   * pagination for a ranked top-20 is not a trade this feature is worth.
   * Mutation: replace `useInfiniteItems` with the search hits -> the "Load more" control and the
   * word row both disappear and this fails on the first `findByRole`.
   */
  it('puts the meaning matches under the word matches, and leaves the word list alone', async () => {
    server.use(
      http.get(`${base}/server`, () => HttpResponse.json(serverWithAi({ smart_search: true }))),
    )
    await mountAt(`/inv/${inventory.id}/items?parent=root&q=hole+maker`)
    expect(await screen.findByRole('heading', { name: 'Also matching by meaning' })).toBeInTheDocument()
    expect(screen.getByText('matched by meaning')).toBeInTheDocument()
    // The word list above still came from `GET /items`, not from the search route.
    expect(screen.getByRole('list', { name: 'Items' })).toBeInTheDocument()
  })

  /**
   * The empty state is the case this feature exists for. "something to make holes in a wall"
   * has NO word match and a full meaning list, so "Nothing matches" over a section full of
   * answers would be a screen contradicting itself. And when both are empty, the old sentence --
   * "Search looks at names and descriptions — not tags, and not property values." -- is false on
   * a server that also looks at meaning, so it is replaced.
   * Mutation: keep the empty state unconditional -> the first `queryByText` finds "Nothing
   * matches" and fails.
   */
  it('gives way to the meaning section, and changes its sentence when both are empty', async () => {
    server.use(
      http.get(`${base}/server`, () => HttpResponse.json(serverWithAi({ smart_search: true }))),
      http.get(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json({ items: [], next_cursor: null }),
      ),
    )
    const first = await mountAt(`/inv/${inventory.id}/items?parent=root&q=hole+maker`)
    await screen.findByRole('heading', { name: 'Also matching by meaning' })
    expect(screen.queryByText(/Nothing matches/)).not.toBeInTheDocument()
    first.unmount()

    server.use(
      http.get(`${base}/server`, () => HttpResponse.json(serverWithAi({ smart_search: true }))),
      http.get(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json({ items: [], next_cursor: null }),
      ),
      http.get(`${base}/inventories/:inv/search`, () => HttpResponse.json({ hits: [] })),
    )
    await mountAt(`/inv/${inventory.id}/items?parent=root&q=zzzz`)
    expect(await screen.findByText(/Nothing matches/)).toBeInTheDocument()
    expect(
      screen.getByText('Nothing matches those words, and nothing in here is close in meaning either.'),
    ).toBeInTheDocument()
    expect(screen.queryByText(/not tags, and not property values/)).not.toBeInTheDocument()
  })
```

- [ ] **Step 2: Run them, see them fail**

Run: `git add ui/web/src/ai/MeaningResults.test.tsx ui/web/src/routes/items/ListPage.test.tsx && git commit -m "test(ui): the by-meaning section under the item list" && git push`

Run: `w0-build feat/ui-ai-search-by-meaning 'cd ui/web && npm ci && npx vitest run src/ai/MeaningResults.test.tsx src/routes/items/ListPage.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`; `MeaningResults.test.tsx` cannot resolve `@/ai/MeaningResults`, and the three `ListPage` tests fail on the missing heading (and the first one passes trivially, which is why its mutation is the one that matters).

- [ ] **Step 3: The section**

Create `ui/web/src/ai/MeaningResults.tsx`:

```tsx
import { SimpleGrid, Stack, Text, Title } from '@mantine/core'
import type { ReactNode } from 'react'

import type { SearchHit, SearchResults } from '@/api/types'
import { ItemCard } from '@/components/ItemCard'

import { MEANING_FAILED, MEANING_HEADING, MEANING_MARK } from './copy'

/**
 * The hits worth drawing under the word matches: the ones the SERVER labelled `meaning`, minus
 * anything the grid above is already showing.
 *
 * The server labels an item found both ways `word`, deliberately — it is the stronger statement
 * to a person reading the result — so the filter is a filter and not a set difference. The
 * `shown` pass is still needed because the two lists are different queries: the grid may be
 * scoped to one level while the search is not, so an item can be in both with either label.
 */
export function meaningHits(
  results: SearchResults | undefined,
  shown: readonly string[],
): SearchHit[] {
  if (results === undefined) return []
  return results.hits.filter((h) => h.matched === 'meaning' && !shown.includes(h.id))
}

/**
 * "Also matching by meaning": the second section of the item list, on a server that computes
 * embeddings.
 *
 * It renders nothing at all when there is nothing to render, which is what makes a server
 * without the capability, a server with it and no close match, and a term nobody typed all look
 * the same — like the item list did before this slice.
 *
 * A failure is QUIET: one dimmed line, no `role="alert"`, no retry button. The word list above
 * is a different query and is still working, so an alarm over a working search would be about
 * the wrong thing. That is the one deliberate exception to this app's "every failure is an
 * alert" rule, and it is an exception because this section is an enhancement to a result the
 * person already has.
 */
export function MeaningResults({
  inv,
  hits,
  failed,
}: {
  inv: string
  hits: SearchHit[]
  failed: boolean
}): ReactNode {
  if (hits.length === 0) {
    return failed ? (
      <Text c="dimmed" size="sm" mt="md">
        {MEANING_FAILED}
      </Text>
    ) : null
  }

  return (
    <Stack gap="sm" mt="lg">
      <Title order={2} fz="md">
        {MEANING_HEADING}
      </Title>
      <SimpleGrid
        component="ul"
        aria-label={MEANING_HEADING}
        cols={{ base: 2, xs: 3, sm: 4, lg: 5 }}
        spacing="sm"
        p={0}
        style={{ listStyle: 'none' }}
      >
        {hits.map((h) => (
          <Stack key={h.id} gap={4}>
            <ItemCard inv={inv} item={h} />
            {/* A word under the card, not a colour on it. `Status is never carried by colour
                alone` (web design spec, section 11) and the mark is the only thing that tells a
                reader why this row is here rather than in the grid above. */}
            <Text c="dimmed" size="xs">
              {MEANING_MARK}
            </Text>
          </Stack>
        ))}
      </SimpleGrid>
    </Stack>
  )
}
```

`ItemCard` takes an `ItemDto`; a `SearchHit` is an `ItemDto` plus three fields, so it is structurally assignable. If the generated type turns out to be an `allOf` intersection that TypeScript refuses at the call site, pass `item={h as ItemDto}` with a one-line comment — do not reshape the hit.

- [ ] **Step 4: The item list**

In `ui/web/src/routes/items/ListPage.tsx`, inside `ItemsView`:

```tsx
  const ai = useAi()
  const term = search.q ?? ''
  // ONE request per settled term, and only where the server computes embeddings. `term` is the
  // settled one from the URL, not `typed`, so this rides the same 250 ms debounce the word list
  // already has and does not fire per keystroke.
  const smart = useSmartSearch(inv, term, ai.smart_search && term !== '')
  const meaning = meaningHits(smart.data, items.map((i) => i.id))
```

Immediately after the closing `</SimpleGrid>` of the item grid and before `<div ref={sentinel} />`:

```tsx
      {searching ? <MeaningResults inv={inv} hits={meaning} failed={smart.isError} /> : null}
```

And the `searching` arm of the empty-state ternary becomes:

```tsx
        searching ? (
          // The case this feature exists for: "something to make holes in a wall" has no word
          // match and a full meaning list, and "Nothing matches" over a section of answers is a
          // screen contradicting itself. So the empty state gives way whenever the section below
          // has something -- and when neither has anything, the old sentence is replaced,
          // because "not tags, and not property values" is false on a server that also looks at
          // meaning.
          meaning.length > 0 ? null : (
            <EmptyState
              title={`Nothing matches “${term}”`}
              body={
                ai.smart_search
                  ? NOTHING_BY_MEANING
                  : inLevel
                    ? 'Search looks at names and descriptions — not tags, and not the details in a property.'
                    : 'Search looks at names and descriptions — not tags, and not property values.'
              }
              action={
                offer === null ? null : (
                  <AnchorLink to="/inv/$inv/lookup" params={{ inv }} search={{ tag: term }}>
                    {offer}
                  </AnchorLink>
                )
              }
            />
          )
        ) : parent === 'root' ? (
```

Add the imports: `useAi` from `@/api/useServerInfo`, `useSmartSearch` from `@/ai/useAi`, `MeaningResults`/`meaningHits` from `@/ai/MeaningResults`, `NOTHING_BY_MEANING` from `@/ai/copy`. The existing local `term` binding, if the file already has one under another name, is reused rather than shadowed.

- [ ] **Step 5: Run them, see them pass**

Run: `git add ui/web/src/ai/MeaningResults.tsx ui/web/src/routes/items/ListPage.tsx && git commit -m "feat(ui): search by meaning under the item list" && git push`

Run: `w0-build feat/ui-ai-search-by-meaning 'cd ui/web && npm ci && npx vitest run src; echo "EXIT=$?"'`

Expected: `EXIT=0`.

- [ ] **Step 6: The mutations**

Batch both into one build-host call:

```bash
w0-build feat/ui-ai-search-by-meaning 'cd ui/web && npm ci && \
  sed -i "s/ai.smart_search && term !== \x27\x27/term !== \x27\x27/" src/routes/items/ListPage.tsx && \
  npx vitest run src/routes/items/ListPage.test.tsx; echo "MW2_EXIT=$?"; \
  git checkout -- src/routes/items/ListPage.tsx; \
  sed -i "s/h.matched === \x27meaning\x27 \&\& //" src/ai/MeaningResults.tsx && \
  npx vitest run src/ai/MeaningResults.test.tsx; echo "M3_EXIT=$?"; \
  git checkout -- src/ai/MeaningResults.tsx'
```

Expected: `MW2_EXIT=1` with `draws no by-meaning section and makes no search request on a server without it` failing on `expect(calls).toBe(0)` (received 1) — **this is must-run mutation MW2**; `M3_EXIT=1` with `keeps only what the words did not find` failing on `expect(meaningHits(results, []).map((h) => h.id)).toEqual(['b'])` (received `['a','b']`). Both reverted by the `git checkout` in the same call; confirm with `git status --short` locally afterwards that nothing changed on the workstation.

- [ ] **Step 7: The gate and PR 1**

Run: `w0-build feat/ui-ai-search-by-meaning 'cd ui/web && npm ci && cd ../.. && mise run ui:check; echo "EXIT=$?"'` → `EXIT=0`.

Run: `w0-build feat/ui-ai-search-by-meaning 'cd ui/web && npm ci && npx prettier --write src test && cd ../.. && git diff -- ui/web; echo "EXIT=$?"'`, apply the diff, commit as `style(ui): prettier on the by-meaning section`, push.

```bash
gh pr create --title "feat(ui): search by meaning, and the AI counter that counts questions" --body "$(cat <<'EOF'
Slice 2 of AI on the web, part one: the API layer for ask and search, the copy both clients share, and the "Also matching by meaning" section under the item list.

**What it does**
- `ui/web/src/api/` learns the slice-2 contract: ten generated aliases, three query keys (all three inventory-scoped, so `contentKeys` walks them and `forgetInventory` removes them), and `not_implemented` in `ERROR_CODES` — without which a `501` from a route that is still only a contract falls to `internal`, which `isRetryable` says yes to, and the SPA retries a route that will answer 501 every time.
- `ui/web/src/ai/useAi.ts` gains `useSmartSearch`, `useAskTaldro`, `useThreads`, `useThread`, `useDeleteThread`, `useDeleteThreads` — same conventions as slice 1's `useDraftFromPhoto`: `onSettled` re-reads the allowance because a question that failed may still have been charged for, `onError` re-reads `GET /server` on `ai_disabled`.
- **The counter now counts AI actions, not drafts.** One question is one AI action against the same lifetime allowance a draft spends, and `GET /me/ai` counts down by one for either. `draftsLeft` → `aiActionsLeft`, `Your free AI drafts are used up.` → `Your free AI actions are used up.`, `Confirm your email address to use AI drafts.` → `Confirm your email address to use AI.`, and the account card's heading is `AI`. **The Android slice-2 lane maps onto this table**, which lives in the plan's *Decided questions*.
- `MeaningResults` renders the hits the server labelled `meaning`, under their own heading, with the words `matched by meaning` on every row. The word list is untouched: `GET /search` has no cursor, no parent and no sort, and trading working pagination for a ranked top-20 was not a trade worth making.
- The item list's empty state gives way when the meaning section has hits — "something to make holes in a wall" is exactly the search with no word match and a full meaning list — and its sentence changes on a server that searches by meaning, because "not tags, and not property values" is false there.

**How it was verified**
- `mise run ui:check` on the build host: EXIT=0.
- Mutations RUN: **MW2** (drop `ai.smart_search` from the search's `enabled`) → `draws no by-meaning section and makes no search request on a server without it` fails on `expect(calls).toBe(0)`; and the `matched === 'meaning'` filter → `keeps only what the words did not find` fails on `toEqual(['b'])`.
- Mutations NOT run (listed, each named in the plan's tasks): `turnOfAnswer` returning no items; `turnsOfThread` labelling ids as names; `onSuccess` instead of `onSettled`; dropping the `onError` capability re-read; `aiActionsLeft` losing its singular; `THREAD_PRIVACY` gaining a number; the mark moving from the row to the heading; the quiet failure becoming an alert.

**Deliberately not here**
- Ask taldro itself — PR 2. `ai.ask` is still false on every server until the API lane's last PR.
- Any microphone or spoken answer. The web ships typing only in this release; the reasoning is in the plan's *Decided questions* 11.
EOF
)"
```

Run in the FOREGROUND: `gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"`

Run: `gh pr diff <n> --name-only` — only paths under `ui/web/`. Anything else stops the merge.

Run: `gh pr merge --squash`

---

## Task 4: The proxy, checked against a question

**Files:**
- Modify (conditionally): `ui/server/src/config.rs`, `ui/server/src/proxy.rs`, `ui/server/tests/common/mod.rs`, `ui/server/tests/proxy.rs`
- Branch: `feat/ui-ai-ask` (start it here: `git switch main && git pull && git switch -c feat/ui-ai-ask`)

**What is being checked, and against what.** `POST /api/v1/inventories/{inv}/ai/ask` is the second request under `/api/v1/**` that can legitimately take tens of seconds, and the API's own bound is what makes it safe: `TALDRO_AI_TIMEOUT` defaults to 25 s and is refused at startup unless it is strictly below the API's 30 s request timeout, so the API always answers — a hung provider comes back as `502 bad_gateway` with `details.reason = "ai_provider"`. The API lane's *Decided question* 7 records that **this release makes exactly one provider call per ask**, and that however many it later makes they all happen inside that one 30 s request. So the question for this task is not "how many calls" but "does the proxy outlive the API", and there are two answers depending on what has merged.

- [ ] **Step 1: Read the two numbers off `main`**

Run:

```bash
git show origin/main:ui/server/src/config.rs | grep -n "DEFAULT_UPSTREAM_TIMEOUT\|API_REQUEST_TIMEOUT\|DEFAULT_MAX_BODY_BYTES"
git show origin/main:ui/server/src/proxy.rs   | grep -n "UPSTREAM_TIMEOUT"
```

Record what they print. Two outcomes:

- **`DEFAULT_UPSTREAM_TIMEOUT` and `API_REQUEST_TIMEOUT` are there** — slice 1's Task 4 has merged. The ceiling is 45 s over the API's 30 s, the relationship is already pinned by `the_proxy_outlives_the_api_it_proxies`, and **this task changes nothing**. Skip to Step 4.
- **`proxy.rs` still holds `pub const UPSTREAM_TIMEOUT: … from_secs(30)`** — which is what `origin/main` held when this plan was written (`c8451d6`). Slice 1's PR 2 has not merged, the proxy would race the API, and **this task makes the change itself**, at Step 2. It is slice 1's Task 4 verbatim; if that lane merges it first, this task's branch takes the merge and skips to Step 4.

The body limit needs no branch either way: `DEFAULT_MAX_BODY_BYTES` is `14_046_549` and a question is capped at 2 000 characters by the API's `QUESTION_MAX`, so an `AskRequest` is about four orders of magnitude under the ceiling. Record the two numbers in the PR body and change nothing.

- [ ] **Step 2 (only in the second case): The failing tests**

In `ui/server/tests/proxy.rs`, replace the first comment line of `a_wedged_upstream_is_a_504_and_not_a_503_or_a_500` (`// \`proxy::UPSTREAM_TIMEOUT\` is 30s, which no test should sit through, …`) with:

```rust
    // The default upstream timeout is 45s, which no test should sit through, so what is asserted
```

and add these two tests at the end of the file:

```rust
/// The proxy's ceiling has to be ABOVE the API's own request timeout, or the proxy decides the
/// answer to a request the API was still going to answer properly.
///
/// This is not an abstract preference. `POST /inventories/{inv}/ai/ask` and
/// `POST /inventories/{inv}/ai/draft` both call a model provider with `TALDRO_AI_TIMEOUT` (25s by
/// default, and refused at startup unless it is strictly under the API's 30s request timeout), so
/// the API always answers -- a hung provider becomes a `502 bad_gateway` with
/// `details.reason = "ai_provider"`. The proxy's budget also covers streaming the request body
/// upstream. At the old 30s the proxy would turn that careful 502 into a 504 the SPA reads as
/// `timeout`, AFTER the API had already spent the person's AI action on the call.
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
/// Mutation: drop the `tokio::time::timeout` wrapper in `proxy::forward` -> this test hangs and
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
        .respond_with(ResponseTemplate::new(200).set_delay(std::time::Duration::from_secs(2)))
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

Run: `git add ui/server/tests/proxy.rs && git commit -m "test(ui): the proxy must outlive the API's own request timeout" && git push -u origin feat/ui-ai-ask`

Run: `w0-build feat/ui-ai-ask 'cd ui/server && cargo nextest run --test proxy; echo "EXIT=$?"'`

Expected: `EXIT=101` — a compile error: `DEFAULT_UPSTREAM_TIMEOUT` and `API_REQUEST_TIMEOUT` do not exist, and `Config` has no `upstream_timeout`.

- [ ] **Step 3 (only in the second case): The configurable timeout**

In `ui/server/src/config.rs`, after `pub const DEFAULT_COOKIE_TTL_DAYS: i64 = 30;`:

```rust
/// The API's own request timeout (`api/src/lib.rs`'s `REQUEST_TIMEOUT`). Stated here so the
/// relationship below is a compiled assertion rather than a comment two directories apart.
pub const API_REQUEST_TIMEOUT: std::time::Duration = std::time::Duration::from_secs(30);

/// How long one upstream request may take before this proxy gives up on it.
///
/// It is **above** `API_REQUEST_TIMEOUT` on purpose, and the AI routes are what forced it there.
/// The API bounds every request at 30s and bounds its provider call strictly below that
/// (`TALDRO_AI_TIMEOUT`, 25s by default), so a hung provider is a `502 bad_gateway` the API
/// writes itself, with a reason in `details`. The proxy's budget also covers streaming the
/// request body upstream. At the API's own 30s this proxy would decide the answer first, and a
/// careful 502 would reach the browser as a 504 after the person's AI action had been spent.
///
/// 45s leaves fifteen seconds of headroom over the API's ceiling, which is more than any upload
/// this proxy accepts can consume (its body limit is ~13.4 MiB), and stays under what a person
/// will sit through before reloading.
pub const DEFAULT_UPSTREAM_TIMEOUT: std::time::Duration = std::time::Duration::from_secs(45);
```

Add to `Config`, after `pub max_body_bytes: usize,`:

```rust
    /// `TALDRO_UI_UPSTREAM_TIMEOUT_SECS`, 1 to 120, default [`DEFAULT_UPSTREAM_TIMEOUT`]. The
    /// only reason to set it is an API configured with an unusually long `TALDRO_AI_TIMEOUT`;
    /// the default is correct for both taldro environments, which is why no chart value sets it.
    pub upstream_timeout: std::time::Duration,
```

Add `.field("upstream_timeout", &self.upstream_timeout)` to the hand-written `Debug`, after the `max_body_bytes` line. In `from_source`, beside the other optional numeric values:

```rust
        // Absent is the default; present and unparseable, zero, or over two minutes is a refusal
        // at startup rather than a proxy that quietly gives up on every AI call.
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

and add `upstream_timeout,` to the returned `Config { … }` literal.

In `ui/server/src/proxy.rs`, delete `pub const UPSTREAM_TIMEOUT: … from_secs(30);` with its doc comment (the comment now lives on `config::DEFAULT_UPSTREAM_TIMEOUT`) and change its two uses inside `forward`:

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

Run: `git add ui/server/src/config.rs ui/server/src/proxy.rs ui/server/tests/common/mod.rs && git commit -m "fix(ui): the proxy outlives the API's request timeout, for the AI routes" && git push`

Run: `w0-build feat/ui-ai-ask 'cd ui/server && cargo nextest run; echo "EXIT=$?"'` → `EXIT=0`.

Mutation: set `DEFAULT_UPSTREAM_TIMEOUT` to `from_secs(30)`.
Run: `w0-build feat/ui-ai-ask 'cd ui/server && cargo nextest run --test proxy the_proxy_outlives; echo "EXIT=$?"'`
Expected: `EXIT=100`, `the_proxy_outlives_the_api_it_proxies` fails on `the proxy (30s) must not give up before the API (30s) has answered`. Revert.

- [ ] **Step 4: Record the numbers either way**

Whichever branch was taken, the PR body of PR 2 carries this paragraph with the real values filled in:

> The proxy was re-checked against an ask. The API bounds one ask inside its own 30 s request timeout however many provider calls it makes (`TALDRO_AI_TIMEOUT` is refused at startup unless it is strictly below it), so a hung provider is always the API's `502 bad_gateway` and never the proxy's 504. `DEFAULT_UPSTREAM_TIMEOUT` is **45 s**, above that, and `the_proxy_outlives_the_api_it_proxies` pins the relationship. The body limit needed nothing: `DEFAULT_MAX_BODY_BYTES` is **14 046 549** and the API caps a question at 2 000 characters. *(Either: "This PR made that change, because slice 1's PR 2 had not merged" or "Slice 1's PR 2 had already made it; this lane changed nothing under `ui/server`.")*

- [ ] **Step 5: The gate**

Run: `w0-build feat/ui-ai-ask 'cd ui/server && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo deny --config ../../deny.toml check; echo "EXIT=$?"'` → `EXIT=0`. If `cargo fmt --check` fails, `w0-fmt feat/ui-ai-ask ui/server | git apply` and commit as `style(ui): cargo fmt on the proxy timeout`.

If Step 1 took the first branch, this task has no commit of its own and the branch simply exists for Task 5.

---

## Task 5: `Conversation.tsx` — the log, the turns, and the only links it may draw

**Files:**
- Create: `ui/web/src/ai/Conversation.tsx`, `ui/web/src/ai/Conversation.test.tsx`
- Branch: `feat/ui-ai-ask` (continues Task 4)

**Interfaces:**
- Produces:
  ```ts
  export function Conversation(props: {
    inv: string
    turns: Turn[]
    pending: boolean
    generic: boolean
  }): ReactNode
  ```
- Consumes `Turn` from `@/ai/turns`, `AnchorLink` from `@/components/links`, and the copy module. It holds no state, makes no request and reads no hook.

- [ ] **Step 1: The failing tests**

Create `ui/web/src/ai/Conversation.test.tsx`:

```tsx
import { screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'

import { Conversation } from '@/ai/Conversation'
import type { Turn } from '@/ai/turns'

import { inventory } from '../../test/fixtures'
import { renderWithRouter } from '../../test/renderWithRouter'

const DRILL = '33333333-3333-7333-8333-333333333333'
const inv = inventory.id

const asked: Turn = { id: 'q1', role: 'you', body: 'where is the drill?', items: [] }
const answered: Turn = {
  id: 'a1',
  role: 'taldro',
  body: 'The cordless drill is in the Garage, on the second shelf.',
  items: [{ id: DRILL, name: 'Cordless drill', path: [{ id: 'g', name: 'Garage' }] }],
}

describe('Conversation', () => {
  /**
   * ONE live region, and it is a `log` -- not a second `status`. This app has exactly one
   * `role="status" aria-live="polite"` region (the toasts) and `role="alert"` for errors, and the
   * design spec's rule is "never more than one of each, so announcements do not interleave".
   * `log` is the ARIA role for a transcript that grows at the end, it is neither of those two,
   * and it is written with an explicit `aria-live` because not every reader honours the implicit
   * one.
   * Mutation: give the region `role="status"` -> `queryByRole('status')` finds it and this fails.
   */
  it('is one polite log, and neither a status nor an alert', async () => {
    await renderWithRouter(<Conversation inv={inv} turns={[asked, answered]} pending={false} generic={false} />)
    const log = screen.getByRole('log')
    expect(log).toHaveAttribute('aria-live', 'polite')
    expect(screen.queryByRole('status')).not.toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  /** Each turn says whose it is, in a word, so a reader hearing the log can tell them apart. */
  it('labels whose turn each one is', async () => {
    await renderWithRouter(<Conversation inv={inv} turns={[asked, answered]} pending={false} generic={false} />)
    expect(screen.getByText('You')).toBeInTheDocument()
    expect(screen.getByText('taldro')).toBeInTheDocument()
    expect(screen.getByText('where is the drill?')).toBeInTheDocument()
  })

  /**
   * **MUST-RUN mutation MW3.** The ONLY links are the items the server put in `items`. The server
   * has already dropped every id the model invented and every id outside this inventory, so an
   * id in `items` is always one the caller may open -- and an id that appears anywhere ELSE, in
   * the answer's own prose, is text and stays text.
   *
   * This is the rule a "helpful" linkifier would break: a regex over the answer that turns every
   * uuid into a link would link ids the server deliberately did not cite, including one a person
   * cannot open, and would turn the chat into an oracle for the existence of other people's
   * items.
   * Mutation: scan `turn.body` for uuids and render each as an `AnchorLink` -> the second
   * `getAllByRole('link')` assertion reads 2.
   */
  it('links only the items the API cited, and renders a bare id as text', async () => {
    const foreign = '99999999-9999-7999-8999-999999999999'
    const sneaky: Turn = {
      ...answered,
      body: `The drill is in the Garage. I also saw ${foreign} nearby.`,
    }
    await renderWithRouter(<Conversation inv={inv} turns={[sneaky]} pending={false} generic={false} />)

    const cited = screen.getByRole('group', { name: 'Items this answer is about' })
    const links = within(cited).getAllByRole('link')
    expect(links).toHaveLength(1)
    expect(links[0]).toHaveAttribute('href', `/inv/${inv}/items/${DRILL}`)

    expect(screen.getAllByRole('link')).toHaveLength(1)
    expect(screen.getByText(new RegExp(foreign))).toBeInTheDocument()
  })

  /**
   * A turn read back from the server has ids and no names (`ThreadMessage.item_ids`), so it gets
   * no links at all -- a link labelled `0199c3f4-…` is unreadable and unpronounceable, and worse
   * than no link. `turns.ts` is where that decision lives; this asserts the component obeys it.
   * Mutation: render a chip per id with the id as its label -> the `queryByRole('group')` fails.
   */
  it('draws no cited items for a turn that has none', async () => {
    const stored: Turn = { ...answered, items: [] }
    await renderWithRouter(<Conversation inv={inv} turns={[stored]} pending={false} generic={false} />)
    expect(screen.queryByRole('group', { name: 'Items this answer is about' })).not.toBeInTheDocument()
    expect(screen.queryByRole('link')).not.toBeInTheDocument()
  })

  /**
   * The answer is TEXT. No markdown renderer (a dependency and an HTML surface for a sentence),
   * no `dangerouslySetInnerHTML` anywhere in this app. Line breaks survive through
   * `white-space: pre-wrap`, which is CSS and not parsing.
   * Mutation: render the body through any HTML-producing path -> the exact-text assertion fails.
   */
  it('renders an answer as characters, never as markup', async () => {
    const nasty: Turn = { ...answered, body: '<script>alert(1)</script> and <b>bold</b>' }
    await renderWithRouter(<Conversation inv={inv} turns={[nasty]} pending={false} generic={false} />)
    expect(screen.getByText('<script>alert(1)</script> and <b>bold</b>')).toBeInTheDocument()
    expect(document.querySelector('script')).toBeNull()
    expect(document.querySelector('b')).toBeNull()
  })

  /**
   * The pending line is a TURN INSIDE the log, not a second live region: it is announced by the
   * log that is already there, and it is replaced in place by the answer it becomes.
   * Mutation: render it outside the log, or with `role="status"` -> one of these two fails.
   */
  it('waits inside the log, not in a region of its own', async () => {
    await renderWithRouter(<Conversation inv={inv} turns={[asked]} pending generic={false} />)
    const log = screen.getByRole('log')
    expect(within(log).getByText('Looking through this inventory…')).toBeInTheDocument()
    expect(screen.queryByRole('status')).not.toBeInTheDocument()
  })

  /** An empty conversation says what can be asked, rather than showing an empty box. */
  it('says what it can answer when there is nothing in it yet', async () => {
    await renderWithRouter(<Conversation inv={inv} turns={[]} pending={false} generic={false} />)
    expect(
      screen.getByText(
        'Ask about anything in this inventory — where something is, what is in a box, how many you have.',
      ),
    ).toBeInTheDocument()
  })

  /**
   * "generic model" beside the answer, from the SERVER's capability document, on the servers that
   * are not Anthropic. A word, next to the thing it qualifies, exactly as the account card does it.
   * Mutation: hard-code `false` -> this fails on the label being absent.
   */
  it('labels a generic model beside the answer', async () => {
    const plain = await renderWithRouter(
      <Conversation inv={inv} turns={[answered]} pending={false} generic={false} />,
    )
    expect(screen.queryByText('generic model')).not.toBeInTheDocument()
    plain.unmount()

    await renderWithRouter(<Conversation inv={inv} turns={[answered]} pending={false} generic />)
    expect(screen.getByText('generic model')).toBeInTheDocument()
  })

  /**
   * The chat offers no actions, and this is where that would first leak in: no button of any
   * kind lives inside the conversation. The API refuses "move it to the shelf" in the prompt and
   * its answer schema has no field that could carry an instruction, so a refusal arrives as an
   * ordinary answer -- which is what this renders, with nothing beside it.
   * Mutation: add any action button to a turn -> this fails.
   */
  it('offers nothing to do, only something to read and somewhere to go', async () => {
    const refusal: Turn = {
      ...answered,
      body: 'I can only answer questions about what is in this inventory — I cannot move things.',
      items: [],
    }
    await renderWithRouter(<Conversation inv={inv} turns={[refusal]} pending={false} generic={false} />)
    expect(screen.getByText(/I cannot move things/)).toBeInTheDocument()
    expect(screen.queryByRole('button')).not.toBeInTheDocument()
  })
})
```

- [ ] **Step 2: Run them, see them fail**

Run: `git add ui/web/src/ai/Conversation.test.tsx && git commit -m "test(ui): the conversation log and the only links it may draw" && git push`

Run: `w0-build feat/ui-ai-ask 'cd ui/web && npm ci && npx vitest run src/ai/Conversation.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`, `Failed to resolve import "@/ai/Conversation"`.

- [ ] **Step 3: The component**

Create `ui/web/src/ai/Conversation.tsx`:

```tsx
import { Box, Group, Paper, Stack, Text } from '@mantine/core'
import type { ReactNode } from 'react'

import { AnchorLink } from '@/components/links'

import {
  ANSWER_ITEMS_LABEL,
  ASK_EMPTY,
  ASK_THINKING,
  GENERIC_MODEL,
  TURN_TALDRO,
  TURN_YOU,
} from './copy'
import type { Turn } from './turns'

/**
 * The transcript.
 *
 * **One live region, and it is a `log`.** This app has exactly one `role="status"
 * aria-live="polite"` region — the toasts — and `role="alert"` for errors, and the design spec's
 * rule is "never more than one of each, so announcements do not interleave". `log` is the ARIA
 * role for a transcript that grows at the end; it is neither of the two, so `getByRole('status')`
 * and `getByRole('alert')` go on finding exactly what they found before this slice. `aria-live`
 * is written out because not every screen reader honours `log`'s implicit polite value.
 *
 * **The pending line is a turn inside this log**, not a region of its own: it is announced by the
 * region that is already here and is replaced in place by the answer it becomes.
 *
 * **The only links are `turn.items`.** The server has already dropped every id the model invented
 * and every id outside this inventory, so an id in `items` is one the caller may open. An id that
 * appears anywhere else — in the answer's own prose — is characters and stays characters. A
 * "helpful" regex over the body would link ids the server deliberately did not cite and would
 * turn the chat into an oracle for the existence of other people's things.
 *
 * This component holds no state, makes no request and reads no hook. Everything it knows it was
 * handed.
 */
export function Conversation({
  inv,
  turns,
  pending,
  generic,
}: {
  inv: string
  turns: Turn[]
  pending: boolean
  generic: boolean
}): ReactNode {
  return (
    <Stack
      role="log"
      aria-live="polite"
      aria-label="Conversation"
      gap="md"
      component="div"
      mih={120}
    >
      {turns.length === 0 && !pending ? <Text c="dimmed">{ASK_EMPTY}</Text> : null}

      {turns.map((turn) => (
        <Stack key={turn.id} gap={4}>
          <Group gap="xs" align="baseline">
            <Text size="sm" fw={600}>
              {turn.role === 'you' ? TURN_YOU : TURN_TALDRO}
            </Text>
            {/* Not colour, not an icon: the word, beside the thing it qualifies. `generic` comes
                from the SERVER's capability document and never from a body, so this and the
                account card can never disagree about it. */}
            {turn.role === 'taldro' && generic ? (
              <Text size="xs" c="dimmed">
                {GENERIC_MODEL}
              </Text>
            ) : null}
          </Group>

          {turn.role === 'you' ? (
            <Paper withBorder radius="md" p="sm" bg="var(--taldro-surface-variant)">
              <Text style={{ whiteSpace: 'pre-wrap' }}>{turn.body}</Text>
            </Paper>
          ) : (
            // Characters, not markup. No markdown renderer — that would be a dependency and an
            // HTML surface for a sentence — and no `dangerouslySetInnerHTML` anywhere in this
            // app. `pre-wrap` keeps the line breaks the model wrote, in CSS rather than by
            // parsing anything.
            <Text style={{ whiteSpace: 'pre-wrap' }}>{turn.body}</Text>
          )}

          {turn.items.length > 0 ? (
            <Group
              role="group"
              aria-label={ANSWER_ITEMS_LABEL}
              gap="sm"
              wrap="wrap"
              mt={4}
              component="div"
            >
              {turn.items.map((it) => (
                <AnchorLink key={it.id} to="/inv/$inv/items/$id" params={{ inv, id: it.id }}>
                  {it.name}
                </AnchorLink>
              ))}
            </Group>
          ) : null}
        </Stack>
      ))}

      {pending ? (
        <Box>
          <Text size="sm" fw={600}>
            {TURN_TALDRO}
          </Text>
          <Text c="dimmed">{ASK_THINKING}</Text>
        </Box>
      ) : null}
    </Stack>
  )
}
```

- [ ] **Step 4: Run them, see them pass**

Run: `git add ui/web/src/ai/Conversation.tsx && git commit -m "feat(ui): the conversation log and its cited items" && git push`

Run: `w0-build feat/ui-ai-ask 'cd ui/web && npm ci && npx vitest run src/ai/Conversation.test.tsx; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 5: The mutation (MW3 — run it here, and again in Task 7's batch)**

Mutation: in `Conversation.tsx`, replace the answer's `<Text …>{turn.body}</Text>` with a linkifier:

```tsx
            <Text style={{ whiteSpace: 'pre-wrap' }}>
              {turn.body.split(/([0-9a-f-]{36})/).map((part, i) =>
                /^[0-9a-f-]{36}$/.test(part) ? (
                  <AnchorLink key={i} to="/inv/$inv/items/$id" params={{ inv, id: part }}>
                    {part}
                  </AnchorLink>
                ) : (
                  part
                ),
              )}
            </Text>
```

Run: `w0-build feat/ui-ai-ask 'cd ui/web && npm ci && npx vitest run src/ai/Conversation.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`, `links only the items the API cited, and renders a bare id as text` fails on `expect(screen.getAllByRole('link')).toHaveLength(1)` with received 2. Revert.

- [ ] **Step 6: Format and commit**

Run: `w0-build feat/ui-ai-ask 'cd ui/web && npm ci && npx prettier --write src/ai && cd ../.. && git diff -- ui/web/src/ai; echo "EXIT=$?"'`, apply the diff, `git add ui/web/src/ai && git commit -m "style(ui): prettier on the conversation" && git push`

---

## Task 6: `AskPage.tsx` — the question, the answer, and the question that survives a failure

**Files:**
- Create: `ui/web/src/ai/AskPage.tsx`, `ui/web/src/ai/AskPage.test.tsx`
- Modify: `ui/web/test/renderWithRouter.tsx` (the file map lists this under Task 7; it moves here because Task 6's tests need the two stub paths first)
- Branch: `feat/ui-ai-ask` (continues Task 5)

**Interfaces:**
- Produces `export function AskPage(props: { inv: string; threadId: string | null }): ReactNode`.
- Consumes `useAi`, `useMyAi`, `useThread`, `useAskTaldro`, `Conversation`, `turnsOfThread`, `questionTurn`, `turnOfAnswer`, and the copy module. `ThreadList` is wired in by Task 7.

- [ ] **Step 1: The two stub paths**

In `ui/web/test/renderWithRouter.tsx`, add to `PATHS` after `'/inv/$inv/labels'`:

```ts
  '/inv/$inv/ask',
  '/inv/$inv/ask/$threadId',
```

- [ ] **Step 2: The failing tests**

Create `ui/web/src/ai/AskPage.test.tsx`:

```tsx
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { AskPage } from '@/ai/AskPage'

import { askAnswer, inventory, myAi, serverWithAi, thread } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

const inv = inventory.id

function withAsk(over: Parameters<typeof serverWithAi>[0] = {}) {
  server.use(http.get(`${base}/server`, () => HttpResponse.json(serverWithAi({ ask: true, ...over }))))
}

function refuse(status: number, code: string, details: Record<string, unknown> | null = null) {
  server.use(
    http.post(`${base}/inventories/:inv/ai/ask`, () =>
      HttpResponse.json({ error: { code, message: 'no', details, request_id: 'r' } }, { status }),
    ),
  )
}

async function ask(question: string) {
  const box = await screen.findByLabelText('Your question')
  await userEvent.type(box, question)
  await userEvent.click(screen.getByRole('button', { name: 'Ask' }))
  return box
}

describe('AskPage', () => {
  /**
   * **MUST-RUN mutation MW1 (the page half).** A server whose `ai.ask` is false has no chat, and
   * the page draws NOTHING -- not a disabled box, not an explanation of a feature that is not
   * installed -- and asks the server nothing. `useAi()` reads as `NO_AI` while loading and after
   * a failure, so this is also what a broken capability query renders.
   * Mutation: delete `if (!ai.ask) return null` -> `queryByLabelText` finds the box and this
   * fails on the first assertion.
   */
  it('shows nothing about asking, and asks nothing, on a server without it', async () => {
    let calls = 0
    server.use(
      http.get(`${base}/inventories/:inv/ai/threads`, () => {
        calls += 1
        return HttpResponse.json({ threads: [] })
      }),
    )
    await renderWithRouter(<AskPage inv={inv} threadId={null} />)
    await new Promise((r) => setTimeout(r, 20))
    expect(screen.queryByLabelText('Your question')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Ask' })).not.toBeInTheDocument()
    expect(screen.queryByRole('log')).not.toBeInTheDocument()
    expect(calls).toBe(0)
  })

  /**
   * The whole loop: the question appears as a turn, the pending line shows while the provider
   * thinks, the answer replaces it, and the items it cited are links to those items.
   * Mutation: render the answer without appending the question turn -> the `You` assertion fails.
   */
  it('turns a question into an answer with the items it rests on', async () => {
    withAsk()
    await renderWithRouter(<AskPage inv={inv} threadId={null} />)
    await ask('where is the drill?')

    expect(await screen.findByText('The cordless drill is in the Garage, on the second shelf.')).toBeInTheDocument()
    expect(screen.getByText('where is the drill?')).toBeInTheDocument()
    expect(screen.getByText('You')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Cordless drill' })).toHaveAttribute(
      'href',
      `/inv/${inv}/items/33333333-3333-7333-8333-333333333333`,
    )
  })

  /**
   * The answer's thread becomes the URL, so a conversation is a link somebody can bookmark, send
   * to their phone and press Back out of -- which is the reason threads are on the server at all.
   * `replace`, so one Back leaves the feature rather than walking back through every question.
   * Mutation: drop the navigate -> the pathname assertion fails.
   */
  it('puts the conversation in the URL once it exists', async () => {
    withAsk()
    const { router } = await renderWithRouter(<AskPage inv={inv} threadId={null} />)
    await ask('where is the drill?')
    await waitFor(() =>
      expect(router.state.location.pathname).toBe(
        `/inv/${inv}/ask/44444444-4444-7444-8444-444444444444`,
      ),
    )
  })

  /** An open conversation is read back from the server and continued in the same box. */
  it('opens a conversation that already exists', async () => {
    withAsk()
    await renderWithRouter(<AskPage inv={inv} threadId={thread().id} />)
    expect(await screen.findByText('where is the drill?')).toBeInTheDocument()
    expect(screen.getByText('The cordless drill is in the Garage, on the second shelf.')).toBeInTheDocument()
    // Read back from the server, so its cited ids have no names and draw no links (`ai/turns.ts`).
    expect(screen.queryByRole('group', { name: 'Items this answer is about' })).not.toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'New conversation' })).toHaveAttribute('href', `/inv/${inv}/ask`)
  })

  /**
   * A follow-up carries the thread, which is what makes it a follow-up rather than a new
   * question about nothing.
   * Mutation: never send `thread_id` -> the body assertion fails.
   */
  it('continues the conversation it is in', async () => {
    withAsk()
    const bodies: unknown[] = []
    server.use(
      http.post(`${base}/inventories/:inv/ai/ask`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(askAnswer({ answer: 'In the same box.' }))
      }),
    )
    await renderWithRouter(<AskPage inv={inv} threadId={thread().id} />)
    await screen.findByText('where is the drill?')
    await ask('and the bits?')
    await screen.findByText('In the same box.')
    expect(bodies[0]).toEqual({ question: 'and the bits?', thread_id: thread().id })
    // And the turns that were already there are still there.
    expect(screen.getByText('where is the drill?')).toBeInTheDocument()
  })

  /**
   * **MUST-RUN mutation MW4.** The question is never lost. A provider that broke, a rate limit,
   * an offline browser -- whatever the failure, the words the person typed are still in the box,
   * so trying again is one click and not one retyping. This is the difference between an error
   * and an insult.
   * Mutation: clear `typed` in the mutation's `onSettled` -> `toHaveValue` reads `''`.
   */
  it('keeps the question in the box when the answer fails', async () => {
    withAsk()
    refuse(502, 'bad_gateway', { reason: 'ai_provider' })
    await renderWithRouter(<AskPage inv={inv} threadId={null} />)
    const box = await ask('where is the drill?')

    expect(await screen.findByRole('alert')).toHaveTextContent('No answer this time')
    expect(box).toHaveValue('where is the drill?')
    expect(box).toHaveFocus()
  })

  /**
   * **MUST-RUN mutation MW5.** Nothing of a conversation reaches page storage. A thread is server
   * state, and CLAUDE.md's rule is that no token and no server state goes into page storage; the
   * one carve-out is a per-browser UI preference, which a question is not. The URL and
   * react-query's in-memory cache are the whole of where a conversation lives in this client.
   * Mutation: `sessionStorage.setItem('taldro.pendingQuestion', typed)` before sending -> the
   * `sessionStorage` assertion reads 1.
   */
  it('puts nothing of a conversation into page storage', async () => {
    withAsk()
    await renderWithRouter(<AskPage inv={inv} threadId={null} />)
    await ask('where is the drill?')
    await screen.findByText('The cordless drill is in the Garage, on the second shelf.')

    expect(window.sessionStorage.length).toBe(0)
    for (let i = 0; i < window.localStorage.length; i += 1) {
      const key = window.localStorage.key(i)
      expect(['taldro.autoDraft', 'taldro.lastInventory']).toContain(key)
    }
  })

  /**
   * Every failure is a plain sentence, and exactly two of them are their own sentence because
   * there is something the person can go and do. Nothing here makes anybody read a status code.
   * Mutation: drop the `askFailureLine` call and render `error.message` -> every arm fails.
   */
  it('has a plain sentence for every way this can fail', async () => {
    for (const [status, code, details, line] of [
      [403, 'forbidden', { reason: 'ai_allowance_used' }, 'Your free AI actions are used up.'],
      [403, 'forbidden', { reason: 'email_unverified' }, 'Confirm your email address to use AI.'],
      [429, 'rate_limited', { retry_after_seconds: 9 }, 'No answer this time'],
      [503, 'unavailable', { reason: 'ai_busy' }, 'No answer this time'],
      [502, 'bad_gateway', { reason: 'ai_provider' }, 'No answer this time'],
    ] as const) {
      withAsk()
      refuse(status, code, details)
      const r = await renderWithRouter(<AskPage inv={inv} threadId={null} />)
      await ask('where is the drill?')
      expect(await screen.findByRole('alert')).toHaveTextContent(line)
      r.unmount()
    }
  })

  /**
   * The counter beside the action, because a question spends one AI action exactly as a draft
   * does, and the action is where somebody decides whether to spend it. `null` is "no counter" --
   * an `all` server or an exempted address -- and is not zero.
   * Mutation: render `aiActionsLeft(remaining ?? 0)` -> the second half finds "0 free AI actions
   * left" and fails.
   */
  it('counts the free actions down beside the question', async () => {
    withAsk()
    server.use(
      http.get(`${base}/me/ai`, () => HttpResponse.json(myAi({ access: 'taste', taste_remaining: 3 }))),
    )
    const first = await renderWithRouter(<AskPage inv={inv} threadId={null} />)
    expect(await screen.findByText('3 free AI actions left')).toBeInTheDocument()
    first.unmount()

    withAsk()
    server.use(http.get(`${base}/me/ai`, () => HttpResponse.json(myAi())))
    await renderWithRouter(<AskPage inv={inv} threadId={null} />)
    await screen.findByLabelText('Your question')
    expect(screen.queryByText(/free AI action/i)).not.toBeInTheDocument()
  })

  /**
   * Focus comes back to the box after an answer, because the next thing a person does is ask
   * another question and a keyboard user must not have to Tab back through the transcript to get
   * there. The box is also where focus starts.
   * Mutation: drop the `.focus()` in the success path -> `toHaveFocus` fails after the answer.
   */
  it('gives the box the focus to start with, and back after an answer', async () => {
    withAsk()
    await renderWithRouter(<AskPage inv={inv} threadId={null} />)
    const box = await screen.findByLabelText('Your question')
    expect(box).toHaveFocus()
    await ask('where is the drill?')
    await screen.findByText('The cordless drill is in the Garage, on the second shelf.')
    expect(box).toHaveFocus()
  })

  /** An empty box sends nothing: a blank question is a 422 and one spent moment for nothing. */
  it('refuses to send an empty question', async () => {
    withAsk()
    let calls = 0
    server.use(
      http.post(`${base}/inventories/:inv/ai/ask`, () => {
        calls += 1
        return HttpResponse.json(askAnswer())
      }),
    )
    await renderWithRouter(<AskPage inv={inv} threadId={null} />)
    const send = await screen.findByRole('button', { name: 'Ask' })
    expect(send).toBeDisabled()
    await userEvent.click(send)
    expect(calls).toBe(0)
  })
})
```

- [ ] **Step 3: Run them, see them fail**

Run: `git add ui/web/src/ai/AskPage.test.tsx ui/web/test/renderWithRouter.tsx && git commit -m "test(ui): the ask page, its failures and its focus" && git push`

Run: `w0-build feat/ui-ai-ask 'cd ui/web && npm ci && npx vitest run src/ai/AskPage.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1`, `Failed to resolve import "@/ai/AskPage"`.

- [ ] **Step 4: The page**

Create `ui/web/src/ai/AskPage.tsx`:

```tsx
import { Button, Group, Stack, Text, Textarea, Title } from '@mantine/core'
import { useNavigate } from '@tanstack/react-router'
import { useRef, useState } from 'react'
import type { ReactNode } from 'react'

import { useAi } from '@/api/useServerInfo'
import { AnchorLink } from '@/components/links'

import { Conversation } from './Conversation'
import {
  ASK_LABEL,
  ASK_NAV,
  ASK_PLACEHOLDER,
  ASK_SEND,
  ASK_SENDING,
  NEW_CONVERSATION,
  aiActionsLeft,
  askFailureLine,
} from './copy'
import { questionTurn, turnOfAnswer, turnsOfThread } from './turns'
import type { Turn } from './turns'
import { useAskTaldro, useMyAi, useThread } from './useAi'

/**
 * "Ask taldro": a typed question about one inventory, answered from the things in it.
 *
 * **Typing only.** There is no microphone and no spoken answer on the web in this release, and
 * no string on this screen mentions either. The browser's speech recognition sends audio to a
 * third-party service in one browser and does not exist in another, under a privacy sentence
 * that tells the person nothing leaves their machine; Android gets voice because it can genuinely
 * keep the audio on the device, and this client makes no promise it cannot keep.
 *
 * **Nothing of a conversation is written to page storage.** A thread is server state. It lives in
 * the URL and in react-query's in-memory cache, and nowhere else.
 *
 * **Viewer is enough.** Asking where something is, is reading, so there is no `caps` gate here —
 * `ai.ask` is the only guard, exactly as `AiSettings` guards on `ai.drafts`.
 */
export function AskPage({ inv, threadId }: { inv: string; threadId: string | null }): ReactNode {
  const ai = useAi()
  const navigate = useNavigate()
  const box = useRef<HTMLTextAreaElement>(null)

  const [typed, setTyped] = useState('')
  const [turns, setTurns] = useState<Turn[]>([])
  const [seq, setSeq] = useState(0)
  // Which conversation the turns on screen belong to. It is set BOTH when one is read back and
  // when one is created by an answer, which is what stops the fetch that follows the navigation
  // from replacing a fresh answer -- with its cited items -- by the stored copy that has none.
  const [shown, setShown] = useState<string | null>(null)

  const stored = useThread(inv, threadId)
  const mine = useMyAi(ai.ask)
  const asking = useAskTaldro(inv)

  // Adjusting state while rendering, the way `ListPage` already syncs its search box with the
  // URL: cheaper than an effect and impossible to observe half-applied.
  if (stored.data !== undefined && stored.data.id !== shown) {
    setShown(stored.data.id)
    setTurns(turnsOfThread(stored.data))
  }

  if (!ai.ask) return null

  const question = typed.trim()

  const send = () => {
    if (question === '' || asking.isPending) return
    const n = seq + 1
    setSeq(n)
    setTurns((t) => [...t, questionTurn(n, question)])
    asking.mutate(
      threadId === null ? { question } : { question, thread_id: threadId },
      {
        onSuccess: (answer) => {
          setTurns((t) => [...t, turnOfAnswer(n, answer)])
          setTyped('')
          // This conversation is already on screen, so the fetch the navigation triggers must not
          // overwrite it.
          setShown(answer.thread_id)
          if (threadId === null) {
            void navigate({
              to: '/inv/$inv/ask/$threadId',
              params: { inv, threadId: answer.thread_id },
              replace: true,
            })
          }
        },
        // The question is NOT cleared on failure: the words stay in the box so trying again is
        // one click and not one retyping.
        onSettled: () => box.current?.focus(),
      },
    )
  }

  const remaining = mine.data?.taste_remaining ?? null

  return (
    <Stack gap="md">
      <Group justify="space-between" align="center" wrap="wrap">
        <Title order={1} tabIndex={-1}>
          {ASK_NAV}
        </Title>
        {threadId === null ? null : (
          <AnchorLink to="/inv/$inv/ask" params={{ inv }}>
            {NEW_CONVERSATION}
          </AnchorLink>
        )}
      </Group>

      <Conversation inv={inv} turns={turns} pending={asking.isPending} generic={ai.generic} />

      <Textarea
        ref={box}
        label={ASK_LABEL}
        placeholder={ASK_PLACEHOLDER}
        value={typed}
        onChange={(e) => setTyped(e.currentTarget.value)}
        onKeyDown={(e) => {
          // Enter sends, Shift+Enter is a new line: the convention of every chat anybody has
          // used, and the textarea is still a textarea for the paragraph somebody pastes in.
          if (e.key === 'Enter' && !e.shiftKey) {
            e.preventDefault()
            send()
          }
        }}
        autosize
        minRows={2}
        maxRows={8}
        autoFocus
      />

      {asking.isError ? (
        <Text c="danger" role="alert">
          {askFailureLine(asking.error)}
        </Text>
      ) : null}

      <Group gap="md" align="center" wrap="wrap">
        <Button type="button" onClick={send} disabled={question === '' || asking.isPending}>
          {asking.isPending ? ASK_SENDING : ASK_SEND}
        </Button>
        {/* `null` is "no counter" -- an `all` server, or an address the operator exempted -- and
            is not zero. A line reading "0 free AI actions left" to somebody with unlimited use
            would be worse than no line. */}
        {remaining === null ? null : (
          <Text size="sm" c="dimmed">
            {aiActionsLeft(remaining)}
          </Text>
        )}
      </Group>
    </Stack>
  )
}
```

- [ ] **Step 5: Run them, see them pass**

Run: `git add ui/web/src/ai/AskPage.tsx && git commit -m "feat(ui): the ask page" && git push`

Run: `w0-build feat/ui-ai-ask 'cd ui/web && npm ci && npx vitest run src/ai; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 6: The mutations (MW4 and MW5 — here, and again in Task 7's batch)**

MW4: add `setTyped('')` to the mutation's `onSettled`.
Run: `w0-build feat/ui-ai-ask 'cd ui/web && npm ci && npx vitest run src/ai/AskPage.test.tsx; echo "EXIT=$?"'`
Expected: `EXIT=1`, `keeps the question in the box when the answer fails` fails on `expect(box).toHaveValue('where is the drill?')` with received `''`. Revert.

MW5: add `window.sessionStorage.setItem('taldro.pendingQuestion', question)` at the top of `send`.
Run the same command.
Expected: `EXIT=1`, `puts nothing of a conversation into page storage` fails on `expect(window.sessionStorage.length).toBe(0)` with received 1. Revert.

- [ ] **Step 7: Format and commit**

Run the prettier round for `src/ai` and `test`, apply the diff, `git add ui/web/src/ai ui/web/test && git commit -m "style(ui): prettier on the ask page" && git push`

---

## Task 7: The conversations, the routes and the nav item (opens PR 2)

**Files:**
- Create: `ui/web/src/ai/ThreadList.tsx`, `ui/web/src/ai/ThreadList.test.tsx`, `ui/web/src/routes/ask/routes.tsx`, `ui/web/src/routes/ask/routes.test.tsx`
- Modify: `ui/web/src/ai/AskPage.tsx` (renders `<ThreadList>`), `ui/web/src/router.tsx` (one line), `ui/web/src/components/AppShell.tsx`, `ui/web/src/components/AppShell.test.tsx`
- Branch: `feat/ui-ai-ask` (continues Task 6) — **this task opens PR 2**

**Interfaces:**
- Produces `export function ThreadList(props: { inv: string; openId: string | null }): ReactNode`.
- Produces `export function askRoutes<TParent extends AnyRoute>(parent: TParent): readonly AnyRoute[]`.

- [ ] **Step 1: The failing tests**

Create `ui/web/src/ai/ThreadList.test.tsx`:

```tsx
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { ThreadList } from '@/ai/ThreadList'

import { inventory, threadSummary } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

const inv = inventory.id

describe('ThreadList', () => {
  /**
   * The sentence beside the list is the whole privacy story of this feature, and it states NO
   * number of days: the retention is a server setting no endpoint publishes, and a page that
   * printed "30 days" would be stating something it cannot read. It says who can see them, why
   * they are kept, that they go away, and what you can do now -- and the two actions it names
   * are buttons on this very screen.
   * Mutation: drop the paragraph -> the `getByText` fails.
   */
  it('says in one plain sentence what is kept and what you can do about it', async () => {
    await renderWithRouter(<ThreadList inv={inv} openId={null} />)
    const sentence = await screen.findByText(/Only you can see these conversations\./)
    expect(sentence).toHaveTextContent('deleted after a while without use')
    expect(sentence.textContent ?? '').not.toMatch(/\d/)
    expect(screen.getByRole('button', { name: 'Delete all conversations' })).toBeInTheDocument()
  })

  /** Each row opens its conversation; the row is a link, so it is a middle-click and a bookmark. */
  it('lists the conversations, newest use first, each one a link', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/ai/threads`, () =>
        HttpResponse.json({
          threads: [
            threadSummary({ id: 'T1', title: 'where is the drill?', updated_at: '2026-09-18T09:59:00Z' }),
            threadSummary({ id: 'T2', title: 'how many hammers?', updated_at: '2026-09-11T09:00:00Z' }),
          ],
        }),
      ),
    )
    await renderWithRouter(<ThreadList inv={inv} openId={null} />)
    const list = await screen.findByRole('list', { name: 'Earlier conversations' })
    const links = within(list).getAllByRole('link')
    expect(links[0]).toHaveTextContent('where is the drill?')
    expect(links[0]).toHaveAttribute('href', `/inv/${inv}/ask/T1`)
    expect(links[1]).toHaveTextContent('how many hammers?')
    expect(within(list).getAllByText(/^Last used /)).toHaveLength(2)
  })

  /** Nothing yet is a sentence, not an empty list with a heading over it. */
  it('says so when there are none', async () => {
    server.use(http.get(`${base}/inventories/:inv/ai/threads`, () => HttpResponse.json({ threads: [] })))
    await renderWithRouter(<ThreadList inv={inv} openId={null} />)
    expect(await screen.findByText('No conversations yet.')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Delete all conversations' })).not.toBeInTheDocument()
  })

  /**
   * One conversation, gone, with no confirmation: it is one row, it is the person's own words,
   * and the app confirms what is destructive and irreversible for OTHERS -- an inventory, a
   * member, the trash -- not every delete.
   * Mutation: drop the mutation call -> `deleted` stays null.
   */
  it('deletes one conversation', async () => {
    let deleted: string | null = null
    server.use(
      http.get(`${base}/inventories/:inv/ai/threads`, () =>
        HttpResponse.json({ threads: [threadSummary({ id: 'T1' })] }),
      ),
      http.delete(`${base}/inventories/:inv/ai/threads/:id`, ({ params }) => {
        deleted = String(params['id'])
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await renderWithRouter(<ThreadList inv={inv} openId={null} />)
    await userEvent.click(await screen.findByRole('button', { name: 'Delete this conversation' }))
    await waitFor(() => expect(deleted).toBe('T1'))
  })

  /**
   * All of them IS confirmed, because it is the one action here that cannot be undone and cannot
   * be judged from one row. It uses the app's own `ConfirmDialog`, which is the only modal this
   * app opens.
   * Mutation: call the mutation straight from the button -> `calls` is 1 before the confirm and
   * the first assertion fails.
   */
  it('confirms before deleting all of them', async () => {
    let calls = 0
    server.use(
      http.delete(`${base}/inventories/:inv/ai/threads`, () => {
        calls += 1
        return new HttpResponse(null, { status: 204 })
      }),
    )
    await renderWithRouter(<ThreadList inv={inv} openId={null} />)
    await userEvent.click(await screen.findByRole('button', { name: 'Delete all conversations' }))
    expect(calls).toBe(0)
    expect(await screen.findByText(/Every conversation you have had about this inventory/)).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Delete them all' }))
    await waitFor(() => expect(calls).toBe(1))
  })
})
```

Create `ui/web/src/routes/ask/routes.test.tsx`:

```tsx
import { screen } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { inventory, serverWithAi, thread } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { mountAt } from '../../../test/mountAt'
import { server } from '../../../test/server'

const inv = inventory.id

describe('the ask routes', () => {
  it('mounts a fresh conversation at /ask', async () => {
    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverWithAi({ ask: true }))))
    await mountAt(`/inv/${inv}/ask`)
    expect(await screen.findByRole('heading', { level: 1, name: 'Ask taldro' })).toBeInTheDocument()
    expect(await screen.findByLabelText('Your question')).toBeInTheDocument()
  })

  /**
   * And the id in the path reaches the page, which is what makes a conversation a link.
   * Mutation: read the param with the wrong name -> the stored question never appears.
   */
  it('opens the conversation the path names', async () => {
    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverWithAi({ ask: true }))))
    await mountAt(`/inv/${inv}/ask/${thread().id}`)
    expect(await screen.findByText('where is the drill?')).toBeInTheDocument()
  })
})
```

Append to `ui/web/src/components/AppShell.test.tsx`:

```tsx
  /**
   * **MUST-RUN mutation MW1 (the nav half).** The way into the chat exists only where the server
   * answers questions. `useAi()` reads as `NO_AI` while the capability query is loading and after
   * it fails, so a nav item that appears and then vanishes is impossible by construction -- and a
   * nav item that appears on a self-hosted server with no provider would be a link to a page that
   * can only 503.
   * Mutation: delete the `ai.ask ?` guard -> the first `queryByRole` finds the link and fails.
   */
  it('offers Ask taldro only on a server that answers questions', async () => {
    const off = await mountAt(`/inv/${inventory.id}`)
    await screen.findByRole('navigation', { name: 'Inventory' })
    expect(screen.queryByRole('link', { name: 'Ask taldro' })).not.toBeInTheDocument()
    off.unmount()

    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverWithAi({ ask: true }))))
    await mountAt(`/inv/${inventory.id}`)
    expect(await screen.findByRole('link', { name: 'Ask taldro' })).toHaveAttribute(
      'href',
      `/inv/${inventory.id}/ask`,
    )
  })
```

- [ ] **Step 2: Run them, see them fail**

Run: `git add ui/web/src/ai/ThreadList.test.tsx ui/web/src/routes/ask/routes.test.tsx ui/web/src/components/AppShell.test.tsx && git commit -m "test(ui): the conversations, the ask routes and the nav item" && git push`

Run: `w0-build feat/ui-ai-ask 'cd ui/web && npm ci && npx vitest run src/ai/ThreadList.test.tsx src/routes/ask src/components/AppShell.test.tsx; echo "EXIT=$?"'`

Expected: `EXIT=1` — `@/ai/ThreadList` does not resolve, `/inv/$inv/ask` is not a route so `mountAt` lands on the not-found component, and the nav test fails on the missing link.

- [ ] **Step 3: The list**

Create `ui/web/src/ai/ThreadList.tsx`:

```tsx
import { Button, Group, Stack, Text, Title } from '@mantine/core'
import { useState } from 'react'
import type { ReactNode } from 'react'

import { useAi } from '@/api/useServerInfo'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { ErrorBanner } from '@/components/ErrorBanner'
import { AnchorLink } from '@/components/links'

import {
  THREADS_DELETE_ALL,
  THREADS_DELETE_ALL_BODY,
  THREADS_DELETE_ALL_CONFIRM,
  THREADS_DELETE_ALL_TITLE,
  THREADS_EMPTY,
  THREADS_HEADING,
  THREAD_DELETE,
  THREAD_PRIVACY,
  threadWhen,
} from './copy'
import { useDeleteThread, useDeleteThreads, useThreads } from './useAi'

/**
 * The conversations this person has had about this inventory: a list, a way into each one, a way
 * to remove one, a way to remove all of them, and one paragraph saying what is kept.
 *
 * A single delete is not confirmed and a delete-all is. This app confirms what is irreversible
 * AND hard to judge from what is on screen — an inventory, a member, the whole trash — and one
 * row of one's own words is neither: the row is right there, its title is the question, and the
 * cost of the mistake is asking it again.
 */
export function ThreadList({ inv, openId }: { inv: string; openId: string | null }): ReactNode {
  const ai = useAi()
  const list = useThreads(inv, ai.ask)
  const removeOne = useDeleteThread(inv)
  const removeAll = useDeleteThreads(inv)
  const [confirming, setConfirming] = useState(false)

  const threads = list.data?.threads ?? []

  return (
    <Stack gap="sm">
      <Title order={2} fz="md">
        {THREADS_HEADING}
      </Title>

      <ErrorBanner error={list.error} onRetry={() => void list.refetch()} />
      <ErrorBanner error={removeOne.error ?? removeAll.error} />

      {list.isSuccess && threads.length === 0 ? (
        <Text c="dimmed">{THREADS_EMPTY}</Text>
      ) : (
        <Stack
          component="ul"
          aria-label={THREADS_HEADING}
          gap="sm"
          p={0}
          style={{ listStyle: 'none' }}
        >
          {threads.map((t) => (
            <Group key={t.id} component="li" justify="space-between" align="center" wrap="nowrap" gap="sm">
              <Stack gap={0} style={{ minWidth: 0 }}>
                <AnchorLink
                  to="/inv/$inv/ask/$threadId"
                  params={{ inv, threadId: t.id }}
                  fw={t.id === openId ? 700 : 500}
                  lineClamp={1}
                >
                  {t.title}
                </AnchorLink>
                <Text size="xs" c="dimmed">
                  {threadWhen(t.updated_at)}
                </Text>
              </Stack>
              <Button
                type="button"
                variant="subtle"
                color="danger"
                size="compact-sm"
                onClick={() => removeOne.mutate(t.id)}
                disabled={removeOne.isPending}
              >
                {THREAD_DELETE}
              </Button>
            </Group>
          ))}
        </Stack>
      )}

      {/* The whole privacy story of this feature, in one paragraph, beside the list it is about
          and beside the two buttons that act on it. It states no number of days: see `copy.ts`. */}
      <Text size="sm" c="dimmed">
        {THREAD_PRIVACY}
      </Text>

      {threads.length > 0 ? (
        <Group>
          <Button
            type="button"
            variant="default"
            onClick={() => setConfirming(true)}
            disabled={removeAll.isPending}
          >
            {THREADS_DELETE_ALL}
          </Button>
        </Group>
      ) : null}

      <ConfirmDialog
        open={confirming}
        title={THREADS_DELETE_ALL_TITLE}
        body={THREADS_DELETE_ALL_BODY}
        confirmLabel={THREADS_DELETE_ALL_CONFIRM}
        destructive
        busy={removeAll.isPending}
        onConfirm={() => {
          removeAll.mutate(undefined, { onSuccess: () => setConfirming(false) })
        }}
        onCancel={() => setConfirming(false)}
      />
    </Stack>
  )
}
```

If `ErrorBanner`'s prop shape or `ConfirmDialog`'s `busy`/`destructive` names differ from the above, use the file's own signature — do not add props to those components.

- [ ] **Step 4: The routes, the nav item, and the list on the page**

Create `ui/web/src/routes/ask/routes.tsx`:

```tsx
import type { AnyRoute } from '@tanstack/react-router'
import { createRoute, useParams } from '@tanstack/react-router'

import { AskPage } from '@/ai/AskPage'

/**
 * `/inv/$inv/ask` and `/inv/$inv/ask/$threadId`.
 *
 * Two routes rather than one screen with a panel, because a conversation that is a URL is one
 * somebody can bookmark, send to their other device and press Back out of — which is the whole
 * reason threads are kept on the server. Asking on the first navigates to the second with the
 * thread the answer named.
 *
 * `/ask` is declared before `/ask/$threadId` for the same reason `/items/new` comes before
 * `/items/$id`: a literal sibling must never be a candidate value for the parameter beside it.
 */
export function askRoutes<TParent extends AnyRoute>(parent: TParent): readonly AnyRoute[] {
  const askRoute = createRoute({
    getParentRoute: () => parent,
    path: '/ask',
    component: function Ask() {
      const { inv } = useParams({ strict: false })
      if (inv === undefined) throw new Error('ask rendered without an inventory')
      return <AskPage inv={inv} threadId={null} />
    },
  })

  const askThreadRoute = createRoute({
    getParentRoute: () => parent,
    path: '/ask/$threadId',
    component: function AskThread() {
      const { inv, threadId } = useParams({ strict: false })
      if (inv === undefined) throw new Error('ask rendered without an inventory')
      if (threadId === undefined) throw new Error('ask/$threadId rendered without a thread')
      return <AskPage inv={inv} threadId={threadId} />
    },
  })

  return [askRoute, askThreadRoute] as const
}
```

`ui/web/src/router.tsx` — one line inside `inventoryRoute.addChildren([…])`, after `...labelRoutes(inventoryRoute),`:

```tsx
      ...askRoutes(inventoryRoute),
```

with `import { askRoutes } from '@/routes/ask/routes'` beside the other route-module imports.

`ui/web/src/components/AppShell.tsx` — `const ai = useAi()` beside the other hooks (import from `@/api/useServerInfo`), and one nav item after **Look up**:

```tsx
            {/* Only where the server answers questions. `useAi()` is `NO_AI` while the capability
                query is loading and after it fails, so this cannot flash in and out, and it is
                never a link to a page that could only answer 503. */}
            {ai.ask ? (
              <NavLinkLink
                to="/inv/$inv/ask"
                params={{ inv }}
                label={ASK_NAV}
                active={isSection('/ask')}
                onClick={close}
              />
            ) : null}
```

with `import { ASK_NAV } from '@/ai/copy'`.

`ui/web/src/ai/AskPage.tsx` — render the list beneath the box, at the end of the outer `<Stack>`:

```tsx
      <ThreadList inv={inv} openId={threadId} />
```

with its import. The page's own `if (!ai.ask) return null` already covers it, so the list needs no second guard of its own beyond the `enabled` on its query.

- [ ] **Step 5: Run them, see them pass**

Run: `git add ui/web/src/ai/ThreadList.tsx ui/web/src/ai/AskPage.tsx ui/web/src/routes/ask/routes.tsx ui/web/src/router.tsx ui/web/src/components/AppShell.tsx && git commit -m "feat(ui): ask taldro, its conversations and the way in" && git push`

Run: `w0-build feat/ui-ai-ask 'cd ui/web && npm ci && npx vitest run src; echo "EXIT=$?"'` → `EXIT=0`, the whole web suite green.

- [ ] **Step 6: The must-run mutations, batched into one call**

```bash
w0-build feat/ui-ai-ask 'cd ui/web && npm ci && \
  sed -i "s/{ai.ask ? (/{true ? (/" src/components/AppShell.tsx && \
  sed -i "s/if (!ai.ask) return null//" src/ai/AskPage.tsx && \
  npx vitest run src/components/AppShell.test.tsx src/ai/AskPage.test.tsx; echo "MW1_EXIT=$?"; \
  git checkout -- src/components/AppShell.tsx src/ai/AskPage.tsx; \
  sed -i "s|onSettled: () => box.current?.focus(),|onSettled: () => { setTyped(\x27\x27); box.current?.focus() },|" src/ai/AskPage.tsx && \
  npx vitest run src/ai/AskPage.test.tsx; echo "MW4_EXIT=$?"; \
  git checkout -- src/ai/AskPage.tsx; \
  sed -i "s|if (question === \x27\x27 \|\| asking.isPending) return|window.sessionStorage.setItem(\x27p\x27, typed); if (question === \x27\x27 \|\| asking.isPending) return|" src/ai/AskPage.tsx && \
  npx vitest run src/ai/AskPage.test.tsx; echo "MW5_EXIT=$?"; \
  git checkout -- src/ai/AskPage.tsx'
```

Then MW3 once more, in the same session, with the linkifier from Task 5 Step 5 applied to `src/ai/Conversation.tsx`.

Expected:
- `MW1_EXIT=1` — `offers Ask taldro only on a server that answers questions` fails on `expect(screen.queryByRole('link', { name: 'Ask taldro' })).not.toBeInTheDocument()`, and `shows nothing about asking, and asks nothing, on a server without it` fails on `expect(screen.queryByLabelText('Your question')).not.toBeInTheDocument()`.
- `MW3_EXIT=1` — `links only the items the API cited, and renders a bare id as text` fails on `expect(screen.getAllByRole('link')).toHaveLength(1)`, received 2.
- `MW4_EXIT=1` — `keeps the question in the box when the answer fails` fails on `expect(box).toHaveValue('where is the drill?')`, received `''`.
- `MW5_EXIT=1` — `puts nothing of a conversation into page storage` fails on `expect(window.sessionStorage.length).toBe(0)`, received 1.

Every mutation is reverted by the `git checkout` in the same call. Confirm with `git status --short` locally that the workstation tree is unchanged.

If a `sed` does not match because the code was formatted differently, edit the file by hand on the build host for that one mutation rather than skipping it: a must-run mutation that was not run is a must-run mutation that failed.

- [ ] **Step 7: The gate and PR 2**

Run: `w0-build feat/ui-ai-ask 'cd ui/web && npm ci && cd ../.. && mise run ui:check; echo "EXIT=$?"'` → `EXIT=0`.

Run the prettier round for `ui/web/src` and `ui/web/test`, apply the diff, commit as `style(ui): prettier on ask taldro`, push.

```bash
gh pr create --title "feat(ui): ask taldro — a question, an answer, and the conversations behind it" --body "$(cat <<'EOF'
Slice 2 of AI on the web, part two: the chat.

**What it does**
- `/inv/$inv/ask` is a fresh conversation; `/inv/$inv/ask/$threadId` is one open. Asking on the first navigates (replacing, not pushing) to the second with the thread the answer named — so a conversation is a link somebody can bookmark, send to their phone and press Back out of, which is the reason threads are on the server at all.
- **Ask taldro** appears in the inventory nav only where `GET /server` says `ai.ask`; the page renders `null` otherwise. `useAi()` reads as `NO_AI` while loading and after a failure, so nothing can flash in and out.
- The conversation is **one `role="log"` with an explicit `aria-live="polite"`** — a third role, not a second status region: the toasts keep the app's only `role="status"` and errors keep `role="alert"`, so the design spec's "never more than one of each" holds. The pending line is a turn *inside* that log, replaced in place by the answer it becomes. Focus starts in the question box and comes back to it after every answer and every failure.
- **Only the items the server cited are links.** The API has already dropped every id the model invented and every id outside the inventory; an id that appears in the answer's prose is characters and stays characters. A turn read back from the server carries `item_ids` without names (`ThreadMessage`), and draws no links at all — a link labelled `0199c3f4-…` is worse than no link. `ui/web/src/ai/turns.ts` is the single seam if that contract ever carries names.
- The answer is text: no markdown renderer, no `dangerouslySetInnerHTML`, line breaks through `white-space: pre-wrap`.
- **The question is never lost.** Every failure is a plain sentence — the two answerable refusals have their own, everything else is "No answer this time" — and the words stay in the box.
- Conversations: a list per inventory, each row a link and a delete; **Delete all conversations** behind the app's `ConfirmDialog`; and one paragraph saying who can see them, why they are kept and that they go away. It states **no number of days**, because the retention is a server setting no endpoint publishes and a page must not print a value it cannot read.
- **Nothing of a conversation reaches page storage.** The URL and react-query's in-memory cache are the whole of it; the only two keys this app writes are still `taldro.autoDraft` and `taldro.lastInventory`.
- **Typing only.** No microphone and no spoken answer on the web in this release, and no string on any screen mentions either — the browser's speech recognition sends audio to a third party in one browser and does not exist in another. Android gets voice on-device. A test asserts the copy module contains none of those words.

**The proxy, re-checked against an ask**
<the paragraph from Task 4 Step 4, with the real numbers>

**How it was verified**
- `mise run ui:check` on the build host: EXIT=0.
- Mutations RUN (batched into one build-host call): **MW1** both halves → the nav test and the page test fail as named; **MW3** (linkify uuids in the answer) → `links only the items the API cited` fails on `toHaveLength(1)`; **MW4** (clear the box on settle) → `keeps the question in the box when the answer fails` fails on `toHaveValue`; **MW5** (stash the question in `sessionStorage`) → `puts nothing of a conversation into page storage` fails on `sessionStorage.length`.
- Mutations NOT run: the thread-id on a follow-up; the navigate after a first answer; the delete-all confirmation; the `role="log"` becoming a `status`; the generic-model label; the empty-question guard; the pending turn moving out of the log.

**Deliberately not here**
- Any action from the chat. The API refuses "move it to the shelf" in its prompt and its answer schema has no field that could carry an instruction; the client's half is to render that refusal as an ordinary answer and to offer no button beside it. A test asserts the conversation contains no button at all.
- Links on a turn read back from the server — see above, and the plan's *Decided questions* 4, which names the one-field contract change that would fix it.
EOF
)"
```

Run in the FOREGROUND: `gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"`

Run: `gh pr diff <n> --name-only` — only paths under `ui/web/` and, if Task 4 took its second branch, `ui/server/`.

Run: `gh pr merge --squash`

---

## Task 8: Light and dark captures of every new surface

**Files:**
- Create: `ui/web/scripts/ai-ask-screenshots.mjs`, `docs/superpowers/specs/web-parity-shots/ai-slice2.md`, and eight PNGs under `docs/superpowers/specs/web-parity-shots/`
- Branch: `docs/ui-ai-ask-captures` (start it here: `git switch main && git pull && git switch -c docs/ui-ai-ask-captures`)

**Interfaces:**
- Consumes the production bundle (`ui/web/dist`, served by `vite preview`) and Playwright's `page.route('**/api/v1/**', …)` fixture fulfilment, exactly as `ui/web/scripts/auth-screenshots.mjs` does. No API and no account are involved.
- Produces `AI04`–`AI07`, `-web-light.png` and `-web-dark.png` each, beside the existing parity captures. **`AI01`–`AI03` are slice 1's** and are not touched here except at Step 6.

- [ ] **Step 1: The script**

Create `ui/web/scripts/ai-ask-screenshots.mjs`:

```js
// The four surfaces of AI slice 2 -- ask taldro and search by meaning -- light and dark, against
// the PRODUCTION bundle.
//
//   npm run build && npm run preview -- --port 5174 --strictPort &
//   node scripts/ai-ask-screenshots.mjs
//
// Set PLAYWRIGHT_MODULE to a local playwright module if it is not installed here -- Playwright is
// deliberately not a dependency of this package (the same trade as scripts/auth-screenshots.mjs
// and scripts/brand-screenshots.mjs).
//
// All API traffic is fulfilled with fixtures; this never reaches a server, never creates an
// account and never spends an AI action. An unexpected request is a thrown error rather than a
// silent blank, because a capture of a half-loaded screen is worse than no capture.
import { mkdir } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'

// `playwright-core`'s entry is CommonJS, so pointing PLAYWRIGHT_MODULE at a file in another
// checkout gives a namespace whose `chromium` sits on `.default`. Unwrap whichever one has it.
const pw = await import(process.env.PLAYWRIGHT_MODULE || 'playwright')
const { chromium } = pw.chromium === undefined && pw.default !== undefined ? pw.default : pw
const output = fileURLToPath(
  new URL('../../../docs/superpowers/specs/web-parity-shots/', import.meta.url),
)
const base = process.env.BASE || 'http://127.0.0.1:5174'
await mkdir(output, { recursive: true })

const inv = {
  id: '22222222-2222-7222-8222-222222222222',
  name: 'Kitchen',
  role: 'owner',
  item_count: 2,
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
  ai: { drafts: true, ask: true, generic: false, smart_search: true },
}
const DRILL = '33333333-3333-7333-8333-333333333333'
const BITS = '55555555-5555-7555-8555-555555555555'

const drill = {
  id: DRILL,
  name: 'Cordless drill',
  description: 'An 18 V cordless drill with a keyless chuck, in its case.',
  number: '101-204',
  tags: [],
  properties: {},
  parent_id: null,
  quantity: 1,
  created_at: inv.created_at,
  updated_at: inv.created_at,
  deleted_at: null,
  image: null,
}
const bits = { ...drill, id: BITS, name: 'Masonry bit set', number: '101-205' }

const answer = {
  thread_id: '44444444-4444-7444-8444-444444444444',
  answer:
    'The cordless drill is in the Garage, on the second shelf, in its own case.\nThe masonry bits are in the same case.',
  items: [
    { id: DRILL, name: 'Cordless drill', path: [{ id: 'g', name: 'Garage' }] },
    { id: BITS, name: 'Masonry bit set', path: [{ id: 'g', name: 'Garage' }] },
  ],
}
const threads = {
  threads: [
    {
      id: answer.thread_id,
      title: 'where is the cordless drill?',
      message_count: 2,
      created_at: '2026-09-18T09:00:00Z',
      updated_at: new Date(Date.now() - 4 * 60_000).toISOString(),
    },
    {
      id: '66666666-6666-7666-8666-666666666666',
      title: 'how many hammers do we have?',
      message_count: 4,
      created_at: '2026-09-11T09:00:00Z',
      updated_at: new Date(Date.now() - 3 * 86_400_000).toISOString(),
    },
  ],
}
const thread = {
  id: answer.thread_id,
  title: 'where is the cordless drill?',
  created_at: '2026-09-18T09:00:00Z',
  updated_at: '2026-09-18T09:00:05Z',
  messages: [
    { id: 'm1', role: 'user', body: 'where is the cordless drill?', item_ids: [], created_at: '2026-09-18T09:00:00Z' },
    { id: 'm2', role: 'assistant', body: answer.answer, item_ids: [DRILL, BITS], created_at: '2026-09-18T09:00:05Z' },
  ],
}
const search = {
  hits: [
    { ...drill, path: [{ id: 'g', name: 'Garage' }], score: 0.61, matched: 'meaning' },
    { ...bits, path: [{ id: 'g', name: 'Garage' }], score: 0.44, matched: 'meaning' },
  ],
}
const gateway = {
  error: {
    code: 'bad_gateway',
    message: 'the provider did not answer',
    details: { reason: 'ai_provider' },
    request_id: 'demo-1',
  },
}

/** Fulfils every API call from the fixtures above. `failAsk` makes the ask route a 502. */
function routeApi(page, { failAsk = false, items = [] } = {}) {
  return page.route('**/api/v1/**', (route) => {
    const path = new URL(route.request().url()).pathname
    if (path.endsWith('/ai/ask')) {
      return failAsk ? route.fulfill({ status: 502, json: gateway }) : route.fulfill({ json: answer })
    }
    if (path.includes('/ai/threads/')) return route.fulfill({ json: thread })
    if (path.endsWith('/ai/threads')) return route.fulfill({ json: threads })
    if (path.endsWith('/search')) return route.fulfill({ json: search })
    if (path.endsWith('/server')) return route.fulfill({ json: server })
    if (path.endsWith('/me/ai')) return route.fulfill({ json: { access: 'taste', taste_remaining: 12 } })
    if (path.endsWith('/me/tokens')) return route.fulfill({ json: [] })
    if (path.endsWith('/me')) return route.fulfill({ json: me })
    if (path.endsWith(`/inventories/${inv.id}`)) return route.fulfill({ json: inv })
    if (path.endsWith('/inventories')) return route.fulfill({ json: [inv] })
    if (path.includes('/items')) return route.fulfill({ json: { items, next_cursor: null } })
    throw new Error(`Unexpected API request: ${path}`)
  })
}

async function shot(browser, name, colorScheme, height, run, opts = {}) {
  const page = await browser.newPage({
    viewport: { width: 1280, height },
    colorScheme,
    deviceScaleFactor: 2,
  })
  await routeApi(page, opts)
  await run(page)
  await page.screenshot({ path: `${output}/${name}-web-${colorScheme}.png`, animations: 'disabled' })
  await page.close()
}

const browser = await chromium.launch({ headless: true })
try {
  for (const scheme of ['light', 'dark']) {
    // AI04 -- a fresh conversation: the empty-conversation line, the box, the counter, the list
    // of earlier conversations and the paragraph that says what is kept.
    await shot(browser, 'AI04', scheme, 1200, async (page) => {
      await page.goto(`${base}/inv/${inv.id}/ask`)
      await page.getByLabel('Your question').waitFor()
      await page.getByText('12 free AI actions left').waitFor()
      await page.getByText('Only you can see these conversations.').waitFor()
      await page.getByRole('link', { name: 'where is the cordless drill?' }).waitFor()
    })

    // AI05 -- a conversation with an answer and the items it rests on, asked in this session so
    // the links are there.
    await shot(browser, 'AI05', scheme, 1200, async (page) => {
      await page.goto(`${base}/inv/${inv.id}/ask`)
      await page.getByLabel('Your question').fill('where is the cordless drill?')
      await page.getByRole('button', { name: 'Ask' }).click()
      await page.getByRole('link', { name: 'Cordless drill' }).waitFor()
      await page.getByRole('link', { name: 'Masonry bit set' }).waitFor()
    })

    // AI06 -- the same page after a 502: one plain sentence, and the question still in the box.
    await shot(
      browser,
      'AI06',
      scheme,
      1100,
      async (page) => {
        await page.goto(`${base}/inv/${inv.id}/ask`)
        await page.getByLabel('Your question').fill('where is the cordless drill?')
        await page.getByRole('button', { name: 'Ask' }).click()
        await page.getByText('No answer this time').waitFor()
      },
      { failAsk: true },
    )

    // AI07 -- the item list: a term with no word match, and the by-meaning section under it with
    // the mark on every row.
    await shot(browser, 'AI07', scheme, 1100, async (page) => {
      await page.goto(`${base}/inv/${inv.id}/items?parent=root&q=something+to+make+holes`)
      await page.getByRole('heading', { name: 'Also matching by meaning' }).waitFor()
      await page.getByText('matched by meaning').first().waitFor()
    })
  }
} finally {
  await browser.close()
}
```

- [ ] **Step 2: Build the bundle and run it on the build host**

Run: `git add ui/web/scripts/ai-ask-screenshots.mjs && git commit -m "docs(ui): a capture script for the ask surfaces" && git push -u origin docs/ui-ai-ask-captures`

Run: `w0-build docs/ui-ai-ask-captures 'cd ui/web && npm ci && npm run build && (npm run preview -- --port 5174 --strictPort &) && sleep 4 && PLAYWRIGHT_MODULE=playwright node scripts/ai-ask-screenshots.mjs && ls -l ../../docs/superpowers/specs/web-parity-shots/AI0[4-7]*; echo "EXIT=$?"'`

Expected: `EXIT=0` and eight files listed. If `playwright` is not the module name on the build host, re-run with `PLAYWRIGHT_MODULE=playwright-core`, which is what `ui/web/scripts/shots.mjs` defaults to.

- [ ] **Step 3: Bring the eight PNGs back and read them**

The rule against copying a tree back from the build host is about source trees; eight named binary artefacts are what this task produces and they come back one by one, by name, into the one directory that holds the existing parity captures. Fetch each file's bytes and write it locally at `docs/superpowers/specs/web-parity-shots/<name>.png`, one explicit path at a time. Nothing else moves.

Open all eight and check, before committing them:
- **AI04** — the heading "Ask taldro", the empty-conversation sentence, the labelled box with its placeholder, **Ask** with "12 free AI actions left" beside it, "Earlier conversations" with two rows each showing a "Last used …" line and a **Delete this conversation** button, the privacy paragraph with **no digits in it**, and **Delete all conversations**.
- **AI05** — the question turn under "You", the answer under "taldro" with its line break intact, and the two item links beneath it. No button anywhere inside the conversation.
- **AI06** — "No answer this time", the question still in the box, and a page that is still usable.
- **AI07** — the word-match grid (empty here) with "Also matching by meaning" beneath it and the words "matched by meaning" under every card.
- In the **dark** captures, every one of those lines is legible against the dark surface, the "matched by meaning" mark reads as text rather than as a tint, and the question turn's panel is distinguishable from the answer without relying on colour alone.

- [ ] **Step 4: The index**

Create `docs/superpowers/specs/web-parity-shots/ai-slice2.md`:

````markdown
# AI slice 2 on the web — captures

Four surfaces, light and dark, from the production bundle with fixture responses. No API, no
account, no server, no AI action spent: `ui/web/scripts/ai-ask-screenshots.mjs` fulfils every
`/api/v1/**` request itself and throws on one it was not expecting, so a half-loaded screen
cannot be captured.

Produced with:

```
cd ui/web
npm ci && npm run build
npm run preview -- --port 5174 --strictPort &
PLAYWRIGHT_MODULE=playwright node scripts/ai-ask-screenshots.mjs
```

| Capture | Screen | What it has to show |
|---|---|---|
| `AI04-web-{light,dark}.png` | `/inv/{inv}/ask` | A fresh conversation: the empty-conversation line, the question box, **Ask** with "12 free AI actions left", "Earlier conversations" with two rows and their deletes, the privacy paragraph (which contains no digits), and **Delete all conversations**. |
| `AI05-web-{light,dark}.png` | `/inv/{inv}/ask`, after a question | The question under "You", the answer under "taldro" with its line break, and the two items the answer cited as links. No button inside the conversation. |
| `AI06-web-{light,dark}.png` | `/inv/{inv}/ask`, after a `502 bad_gateway` | "No answer this time", the question still in the box, the page still usable. |
| `AI07-web-{light,dark}.png` | `/inv/{inv}/items?q=something to make holes` | The word matches (none for this term) and "Also matching by meaning" beneath them, with "matched by meaning" under every card. |

The Android lane captures the same surfaces with the same strings; the two sets are meant to be
read side by side, and the wording table they share is in
`docs/superpowers/plans/2026-09-18-ai-slice2-web.md`.

Deliberately not captured, because they are not built in this slice:
- Any microphone or spoken-answer control. The web ships typing only in this release.
- Cited-item links on a conversation READ BACK from the server: `ThreadMessage` carries ids
  without names, so a stored turn draws none, and AI05 is captured from a question asked in the
  session for that reason.
````

- [ ] **Step 5: Commit**

Run: `git add docs/superpowers/specs/web-parity-shots/AI04-web-light.png docs/superpowers/specs/web-parity-shots/AI04-web-dark.png docs/superpowers/specs/web-parity-shots/AI05-web-light.png docs/superpowers/specs/web-parity-shots/AI05-web-dark.png docs/superpowers/specs/web-parity-shots/AI06-web-light.png docs/superpowers/specs/web-parity-shots/AI06-web-dark.png docs/superpowers/specs/web-parity-shots/AI07-web-light.png docs/superpowers/specs/web-parity-shots/AI07-web-dark.png docs/superpowers/specs/web-parity-shots/ai-slice2.md && git commit -m "docs(ui): light and dark captures of the ask surfaces" && git push`

- [ ] **Step 6: Slice 1's capture, if it exists yet**

Run: `git show origin/main:docs/superpowers/specs/web-parity-shots/ai-slice1.md >/dev/null 2>&1; echo "EXISTS=$?"`

- `EXISTS=0` — slice 1's PR 3 has merged. Its `AI01` capture and its table row both say "12 free AI drafts left", which is no longer what the account card renders. Change that one row of `ai-slice1.md` to "12 free AI actions left", re-run slice 1's `scripts/ai-screenshots.mjs` (adding `smart_search: false` to its `server` fixture's `ai` object so the bundle's `AiInfo` is complete), bring `AI01-web-light.png` and `AI01-web-dark.png` back, read them, and commit those three paths.
- `EXISTS=1` — slice 1's captures have not landed. Change nothing of that lane's; instead the PR body of PR 3 says: *"The account card now reads `12 free AI actions left`; slice 1's Task 8 must capture that wording, and its `server` fixture needs `smart_search` in the `ai` object."*

---

## Task 9: The whole gate, and the PR checklist (opens PR 3)

**Files:** none changed. This task runs things and writes a PR body.

**Branch:** `docs/ui-ai-ask-captures` (continues Task 8) — **opens PR 3**

- [ ] **Step 1: The whole CI ui job, on the build host**

Run: `w0-build docs/ui-ai-ask-captures 'cd ui/web && npm ci && cd ../.. && mise run ui:check; echo "EXIT=$?"'`

Expected: `EXIT=0`. That is `ui:client:check` (no generated file drifted — this lane regenerated nothing), `npm run build`, `ui:lint` (ESLint, Prettier, `tsc --noEmit`, `cargo fmt --check`, `cargo clippy --all-targets -- -D warnings`, `cargo deny`) and `ui:test` (Vitest plus the `ui/server` suite), in that order. Never pipe it.

- [ ] **Step 2: The bans, re-checked by grep rather than by memory**

Run: `w0-build docs/ui-ai-ask-captures 'cd ui/web && grep -rn "createObjectURL" src scripts | grep -v "no-restricted"; echo "EXIT=$?"'` → `EXIT=1`: grep found nothing, which is the answer.

Run: `w0-build docs/ui-ai-ask-captures 'cd ui/web && grep -rn "localStorage\|sessionStorage\|indexedDB" src | grep -v "routes/inventories/routes.tsx" | grep -v "src/ai/prefs.ts" | grep -v "components/Providers.tsx" | grep -v ".test."; echo "EXIT=$?"'` → `EXIT=1`: the only non-test modules that touch page storage are still the two that are supposed to. **Nothing of a conversation is stored anywhere in this client.**

Run: `w0-build docs/ui-ai-ask-captures 'cd ui/web && grep -rniE "speechrecognition|speechsynthesis|getusermedia|microphone|\bvoice\b|speak" src scripts | grep -v ".test."; echo "EXIT=$?"'` → `EXIT=1`: the web ships typing only, and says nothing about voice.

Run: `w0-build docs/ui-ai-ask-captures 'cd ui/web && grep -rn "dangerouslySetInnerHTML" src; echo "EXIT=$?"'` → `EXIT=1`: an answer is characters.

Run:

```bash
w0-build docs/ui-ai-ask-captures 'cd ui/web && grep -rn "Ask taldro\|Your question\|No answer this time\|free AI action\|matched by meaning\|Also matching by meaning\|Earlier conversations\|Only you can see these conversations\|generic model\|Draft from photo\|Draft items from photos" src --include=*.tsx --include=*.ts | grep -v "src/ai/copy" | grep -v ".test."; echo "EXIT=$?"'
```

→ `EXIT=1`: every user-visible AI string lives only in `ui/web/src/ai/copy.ts`, so the Android lane's table can be diffed against one file.

- [ ] **Step 3: Every new API capability is reachable from a control**

Six operations arrived with this slice. Each is reached from a browser control, and each has a test that proves it:

| Operation | Path | Control | Test that reaches it |
|---|---|---|---|
| `search` | `GET /inventories/{inv}/search` | Typing in the item list's search box on a server with `smart_search` | `ListPage.test.tsx::puts the meaning matches under the word matches, and leaves the word list alone` |
| `ask` | `POST /inventories/{inv}/ai/ask` | The **Ask** button, and Enter in the question box | `AskPage.test.tsx::turns a question into an answer with the items it rests on` |
| `list_threads` | `GET /inventories/{inv}/ai/threads` | "Earlier conversations" on the ask page | `ThreadList.test.tsx::lists the conversations, newest use first, each one a link` |
| `get_thread` | `GET /inventories/{inv}/ai/threads/{id}` | Opening a conversation from the list, or its URL | `AskPage.test.tsx::opens a conversation that already exists`; `routes.test.tsx::opens the conversation the path names` |
| `delete_thread` | `DELETE /inventories/{inv}/ai/threads/{id}` | **Delete this conversation** on a row | `ThreadList.test.tsx::deletes one conversation` |
| `delete_threads` | `DELETE /inventories/{inv}/ai/threads` | **Delete all conversations**, behind the confirm | `ThreadList.test.tsx::confirms before deleting all of them` |
| `server_info`'s `ai.smart_search` | `GET /server` | Whether the item list draws the section at all | `ListPage.test.tsx::draws no by-meaning section and makes no search request on a server without it` |
| `server_info`'s `ai.ask` | `GET /server` | Whether the nav item and the page exist at all | `AppShell.test.tsx::offers Ask taldro only on a server that answers questions` |

Confirm the table by eye against `ui/web/src/ai/useAi.ts`: that file holds all six calls and nothing else calls them.

- [ ] **Step 4: The spec's clauses, one by one**

Read `docs/superpowers/specs/2026-09-17-ai-first-release-design.md`, sections *Smart search*, *Ask taldro*, *Privacy copy* and *Testing*, and tick each client clause against the code on `main`:

| Spec clause | Where it is | Proved by |
|---|---|---|
| "The web's and app's search boxes gain 'by meaning' results beneath the word matches" | `ListPage.tsx` + `MeaningResults.tsx` | `ListPage.test.tsx::puts the meaning matches under the word matches…` |
| "The clients render the ids as item chips that open the item" | `Conversation.tsx`, from `AskAnswer.items` only | `Conversation.test.tsx::links only the items the API cited…` |
| "Threads are stored server-side … so follow-ups work on both clients. `GET/DELETE …/ai/threads[/{id}]`" | `ThreadList.tsx`, `useAi.ts`, the two routes | `ThreadList.test.tsx` (four tests); `AskPage.test.tsx::continues the conversation it is in` |
| "Anything else gets an honest 'I can only answer about what is in this inventory.'" | Nothing client-side: the API's answer is rendered as an answer | `Conversation.test.tsx::offers nothing to do, only something to read and somewhere to go` |
| "Voice in … the Web Speech API in the browser" | **Not built**, deliberately | `copy.test.ts::mentions no voice, no microphone and no speaking`; the Task 9 grep |
| "Voice out (optional) … Speak answers" | **Not built**, deliberately | same |
| *Privacy copy*: the paragraph on Settings | `copy.ts::privacyCopy`, `AiSettings.tsx` — unchanged from slice 1, it already covers questions | `copy.test.ts::names the provider the server is actually configured with` |
| *Privacy copy*: "generic model" beside AI results | `Conversation.tsx` and `AiSettings.tsx`, both from `ServerInfo.ai.generic` | `Conversation.test.tsx::labels a generic model beside the answer` |
| *Testing*: "unit tests with fakes for … the chat rendering" | The eight test files of this plan | the suite |
| *Testing*: "screenshots light/dark for every new surface" | `scripts/ai-ask-screenshots.mjs` | Task 8's eight PNGs |
| "AI is invisible when no provider is configured" (Goals) | `useAi()` is `NO_AI` while loading and on failure; both surfaces guard | MW1 and MW2 |
| "Both clients, same wording" | The *Exact copy* table in this plan | the Task 9 grep, and the diff in Step 6 |

Anything in that table without a green test is not done; go back to its task.

- [ ] **Step 5: PR 3**

```bash
gh pr create --title "docs(ui): light and dark captures of the ask and by-meaning surfaces" --body "$(cat <<'EOF'
Slice 2 of AI on the web, part three: the captures and the close-out.

**What it does**
- `ui/web/scripts/ai-ask-screenshots.mjs` drives the **production bundle** with Playwright, fulfilling every `/api/v1/**` request from fixtures and throwing on one it did not expect — the same pattern as `scripts/auth-screenshots.mjs`. No API, no account, no AI action spent.
- Eight PNGs under `docs/superpowers/specs/web-parity-shots/`: `AI04` a fresh conversation with the list and the privacy paragraph, `AI05` an answer with the items it cited, `AI06` a failure with the question still in the box, `AI07` the item list with "Also matching by meaning".
- `ai-slice2.md` — what each capture has to show and the exact command that produced it.

**How it was verified**
- `mise run ui:check` on the build host from this branch: EXIT=0.
- Five greps, each finding nothing, which is the answer: no `createObjectURL`; no page-storage access outside the home route's last-inventory memory and `src/ai/prefs.ts`; no speech, microphone or voice anywhere; no `dangerouslySetInnerHTML`; no AI string outside `src/ai/copy.ts`.
- All six new operations are reachable from a control, each named with the test that reaches it.
- Every client clause of the spec's *Smart search*, *Ask taldro*, *Privacy copy* and *Testing* sections is mapped to code and to a green test — including the two that are deliberately **not** built, with the test that keeps them out.
- All eight captures were opened and read in both schemes before committing: every line is legible on the dark surface, the meaning mark is a word rather than a tint, and the privacy paragraph contains no digits.

**The mutations run across the three PRs**
1. drop `ai.smart_search` from the search's `enabled` → `draws no by-meaning section and makes no search request on a server without it` fails on `expect(calls).toBe(0)`. **(MW2)**
2. drop the `matched === 'meaning'` filter → `keeps only what the words did not find` fails on `toEqual(['b'])`.
3. delete the `ai.ask` guards on the nav item and the page → `offers Ask taldro only on a server that answers questions` and `shows nothing about asking, and asks nothing, on a server without it` both fail. **(MW1)**
4. linkify uuids found in the answer text → `links only the items the API cited, and renders a bare id as text` fails on `toHaveLength(1)`. **(MW3)**
5. clear the box on settle → `keeps the question in the box when the answer fails` fails on `toHaveValue`. **(MW4)**
6. stash the question in `sessionStorage` → `puts nothing of a conversation into page storage` fails on `sessionStorage.length`. **(MW5)**
7. remove `not_implemented` from `ERROR_CODES` → `keeps its own code and is never retried` fails with `'internal'`.
8. put a number of days in `THREAD_PRIVACY` → `states no number` fails on `not.toMatch(/\d/)`.

**Deliberately left out of the whole slice**
- Any microphone or spoken answer on the web. The browser's speech recognition sends audio to a third party in one browser and does not exist in another, under a privacy sentence that says nothing leaves the machine; Android keeps its audio on the device and gets voice, the web ships typing and says nothing about it. A test and a grep keep it out.
- Cited-item links on a conversation read back from the server. `ThreadMessage` carries `item_ids` without names and there is no batch item endpoint; a link labelled with a raw uuid is worse than no link. `ui/web/src/ai/turns.ts` is the one function that changes if the contract ever carries names — see the plan's *Decided questions* 4.
- Streaming the answer. One request, one answer: `unwrap()` is JSON-only, the proxy's own documentation records that nothing under `/api/v1` streams, and a partial answer is one a person could act on.
- Any chart or deploy change. Nothing outside `ui/` and `docs/` was touched.
EOF
)"
```

- [ ] **Step 6: The merge gate**

Run in the FOREGROUND: `gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"`

Run: `gh pr diff <n> --name-only`

Expected: `ui/web/scripts/ai-ask-screenshots.mjs`, the eight PNGs, `ai-slice2.md`, and — only if Task 8 Step 6 took its first branch — `ai-slice1.md` and the two `AI01` PNGs. Anything outside `ui/` and `docs/` stops the merge.

Run: `gh pr merge --squash`

- [ ] **Step 7: The close-out checklist**

Tick each, or go back to the task named:

- [ ] `git switch main && git pull`, then `mise run ui:check` on the build host from `main`: `EXIT=0`.
- [ ] `ui/web/src/api/schema.d.ts` is byte-identical to what the API lane committed — `git log --oneline -1 -- ui/web/src/api/schema.d.ts` names an API-lane commit, not one of this lane's.
- [ ] Nothing under `api/` or `app/` was touched by any of the three PRs: `git log --oneline main --not <sha-before-PR-1> --name-only -- api/ app/` prints no files.
- [ ] On a server with no provider and no embeddings, every screen is identical to what it was before this slice: no nav item, no ask route content, no by-meaning section, and **no request** to any of the six new operations (MW1 and MW2).
- [ ] The Android slice-2 lane's string table is diffed against `ui/web/src/ai/copy.ts`, character for character — including the em dash in `ASK_EMPTY`, the ellipses in `ASK_SENDING` and `ASK_THINKING`, the typographic apostrophe in `taldro’s` inside `THREAD_PRIVACY`, and the full stops on the two refusals. A difference is a bug in whichever lane wrote it second, not a variation.
- [ ] The three changed slice-1 strings are consistent everywhere: `git grep -n "free AI draft\|Your free AI drafts\|to use AI drafts" -- ui/web app` prints nothing on either client.
- [ ] Whoever owns slice 1's remaining PRs has been told that the counter now reads "free AI actions" and that its `server` capture fixture needs `smart_search` (Task 8 Step 6).
- [ ] The two known gaps are written where the next person will find them, and both are in this plan's *Decided questions*: cited-item links on a stored turn (4), and a retention sentence with a number in it (6). The first is a one-field API contract change; the second needs `GET /server` to publish the retention.
- [ ] The GitHub issues for this work (#185 foundation, #180 features) carry a comment linking the three PRs. Decisions are not recorded in comments; the reasoning lives in this plan, which is in the repository.

### Critical Files for Implementation
- ui/web/src/ai/copy.ts
- ui/web/src/ai/AskPage.tsx
- ui/web/src/ai/Conversation.tsx
- ui/web/src/ai/turns.ts
- ui/web/src/ai/MeaningResults.tsx
- ui/web/src/routes/items/ListPage.tsx
- ui/web/src/api/useServerInfo.ts
