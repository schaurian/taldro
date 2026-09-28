# Where does this belong? — API, web and Android — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ship issue #374. A new item's place is **pre-filled** with the box its likes already live in — "Goes in: Video cables · 7 of the 8 things most like this are in it" — or, when nothing alike decides, with the newest box, and one tap on **Change** puts it anywhere else. Free: no provider call, no AI action, no ledger row; it works with no provider configured and with `TALDRO_EMBEDDINGS=off`. Nothing is moved without the person choosing: the route only reads, a place given when the form opened is never replaced, and a place picked in the form is never replaced. Web **New item** and Android's draft screen, one wording table.

**Architecture:** API — one new module `api/src/items/placement.rs` holding the DTOs, the pure `vote`, the three scoped statements (`places`, `newest_box`, `describe`) and the handler `suggest_placement` on `POST /inventories/{inv}/placement` (`Member<Editor>`, registered in `items::routes` on the small body limit). The neighbours come from the existing `ai::retrieve::meaning_scored` (embeddings) or `ai::retrieve::hits` with no embedder (words); the words come from `ai::find::term`, which Task 4 extracts out of `find::query_of` without changing it. No migration, no new configuration, no new flag on `GET /server`. Web — `ui/web/src/routes/items/placeCopy.ts` is **THE wording table for both clients**; `place.ts` is the pure state, `usePlacement.ts` the debounced query, `PlaceField.tsx` the row; `NewPage.tsx` composes them with the existing `ItemPicker`, which gains a third confirm label. Android — `vm/Placement.kt` holds `PlaceCopy` (mapped onto the web table, no wording of its own) and the pure state functions; `DraftViewModel` asks and applies; `DraftScreen.kt` draws `PlaceRow` and an in-screen `PlacePicker`.

**Tech Stack:** API — Rust 2024, axum 0.8 + `utoipa-axum`, sqlx 0.8 (`#[sqlx::test]`, offline macros), pgvector through `retrieve::meaning_scored`, the `FakeEmbedder`, `cargo-nextest`. Web — TypeScript 5.9 strict, React 19.2, `@mantine/core` 8.3.18, `@tanstack/react-query` 5.90.12, `openapi-fetch` 0.14.1 over `ui/web/src/api/schema.d.ts`, Vitest 3.2.4 + Testing Library + MSW 2.12.4, Playwright via `PLAYWRIGHT_MODULE` for captures. Android — Kotlin Multiplatform, Compose Multiplatform, the generated ktor client, `:shared:testDebugUnitTest`, `:androidApp:connectedDebugAndroidTest`, Maestro.

**Spec:** `docs/superpowers/specs/2026-09-25-where-does-this-belong-design.md` — the whole document. It rests on the search by meaning of `docs/superpowers/plans/2026-09-18-ai-slice2-api.md` (`item_embeddings`, `retrieve.rs`), on find by photo (`docs/superpowers/specs/2026-09-22-find-by-photo-design.md`: `query_of`, the calibration discipline, the naming rule) and on the new-item pass of `docs/superpowers/plans/2026-09-22-find-by-photo.md` Tasks 4–8. Format and lane rules: that plan, and `CLAUDE.md`.

## Coordinator rulings

*(left empty for the coordinator)*

---

## Global Constraints

Every task inherits these. They are not repeated in the tasks.

- **Contract first.** **PR P1** is the contract and nothing else: the DTOs, `POST /inventories/{inv}/placement` answering `501 not_implemented` after the role check, the regenerated `api/openapi.json`, **both** generated clients (`mise run ui:client`, `mise run app:client`) and `ui/web/src/api/schema.d.ts`. **PR P2** (API), **PR P3** (web) and **PR P4** (Android) start from P1 on `main`, in parallel, and the client lanes build against fakes. No client task regenerates or hand-edits a generated file.
- **In-flight work this plan meets.** PR #373 (`feat/find-android`) changes `DraftScreen.kt`, `DraftViewModel.kt`, `AiCopy.kt` and `TestTags.kt`: **PR P4 starts only after #373 is on `main`** (`git log origin/main --oneline | grep -c 'find by photo — AI photo in Look up'` must print `2` — the web's #369 and Android's). PR #375 (`fix/web-number-sort`) touches `ui/web/src/routes/items/ListPage.tsx` only; no conflict. On a conflict in `api/openapi.json`, `api/.sqlx/` or a generated client, take `main`'s version and rerun the generator.
- **No migration.** This plan adds no table, no column and no index. The newest-box statement reads `items_inventory_parent_idx`. If a reviewer finds a file under `api/migrations/` in any PR of this plan, it is out of scope.
- **ONE wording table, and it is the web's.** Every user-visible string lives in `ui/web/src/routes/items/placeCopy.ts` (Decided question 1 is that file in Markdown, one stable id per entry). Android maps onto the ids in `PlaceCopy` (`app/shared/src/commonMain/kotlin/com/taldro/app/vm/Placement.kt`) and writes no wording of its own; `PlaceCopyMappingTest.kt` asserts the mapping. **No string of this feature contains "AI"**: it spends nothing (the naming rule of 2026-09-22), and Task 9 pins that with a test.
- **Nothing heavy runs on the workstation.** Every cargo, npm, Gradle, emulator and script gate runs on the build host: `git push`, then `w0-build <git-ref> '<command>; echo "EXIT=$?"'`. Read the `w0-build: <ref> = <sha>` line — it must be the commit you pushed — and the `EXIT=` line. **Never pipe a gate into `tail`, `head`, `grep` or `jq`.** Formatting is `w0-fmt <git-ref> <path>… | git apply`, committed as `style(api): format`, `style(ui): prettier` or `style(app): ktlint format`. Only `git`, `gh`, `scp`, `base64` and editors run locally. A queued `w0-build` is waited for in the **foreground**, in bounded chunks; never background a gate.
- **Three w0 gotchas.** (1) `$…` inside a gate is evaluated on the build host; anything longer than two lines goes into a committed script. (2) An interrupted `w0-build` leaves its transient unit: `ssh w0 'systemctl list-units "taldro-build-*" --no-legend'`, then `ssh w0 'sudo systemctl stop <unit>'`. (3) `_sqlx_test_` databases collide between lanes: **every API command in this plan uses this lane's own database**, created once in Task 1:

  ```bash
  w0-build <branch> 'createdb -h localhost -U taldro taldro_place 2>/dev/null; echo "EXIT=$?"'
  # every cargo command that touches the database:
  w0-build <branch> 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place cargo nextest run --test placement; echo "EXIT=$?"'
  ```

  `cargo sqlx prepare -- --all-targets` runs against the same database with migrations applied, in the same call, and `api/.sqlx/` comes back as text through `git diff` on the build host and `git apply` locally.
- **Stage by explicit path.** Never `git add -A`, `git add .` or `git commit -a`. Before every `gh pr merge --squash`, `gh pr diff <n> --name-only` lists only the paths that PR's tasks name. **Merge gate:** `gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"` in the foreground, then `gh pr merge --squash <url>`. No auto-merge.
- **Every rule ships with a test that fails when the rule is removed.** Each task names its mutation and the assertion it breaks; every **MUST-RUN** one says why nothing else keeps that assertion true. Per PR the lane RUNS the must-run ones — batched into ONE committed script and ONE `w0-build` call — and lists the rest in the PR body as "not run". A substitution whose anchor no longer matches is a failure of the batch (`swap` exits non-zero), never a silent pass.

  | # | Rule | Task | PR | Mutation | Test it must break |
  |---|---|---|---|---|---|
  | **MP1** | Only an editor may ask where a new item goes | 1 | P1 | `Member<Viewer>` in `suggest_placement` | `placement_contract`: `a_viewer_is_refused` |
  | **MP2** | The newest box is this inventory's | 5 | P2 | drop BOTH `c.inventory_id = $1` and `b.inventory_id = $1` from `newest_box` | `placement_scope`: `the_newest_box_is_this_inventorys` |
  | **MP3** | A neighbour of another inventory never votes | 5 | P2 | drop `i.inventory_id = $1` from `places` | `placement_scope`: `a_neighbour_of_another_inventory_never_votes` |
  | **MP4** | A neighbour in a trashed box never votes | 5 | P2 | drop the `p.deleted_at is null` line from `places` | `placement_scope`: `a_neighbour_in_a_trashed_box_never_votes` |
  | **MP5** | A trashed box is never the newest | 5 | P2 | drop `and b.deleted_at is null` from `newest_box` | `placement_scope`: `a_trashed_box_is_never_the_newest` |
  | **MP6** | Without embeddings the word neighbours still vote | 6 | P2 | `None => Ok((Vec::new(), FindMatch::Words))` in `neighbours` | `placement`: `without_embeddings_the_word_neighbours_vote` |
  | **MP7** | No provider is needed and nothing is billed | 6 | P2 | `state.ai().ok_or(AppError::AiDisabled)?;` first in the handler | `placement`: `the_box_its_likes_live_in_is_offered_with_no_provider` |
  | MP8 | Below the floor nothing votes | 4 | P2 | drop the floor filter in `vote_with` | `placement_vote`: `below_the_floor_nothing_votes` |
  | MP9 | A split neighbourhood decides nothing | 4 | P2 | drop the `weight <= total * MAJORITY` test | `placement_vote`: `a_split_neighbourhood_decides_nothing` |
  | MP10 | One like is an anecdote | 4 | P2 | `MIN_LIKES = 1` | `placement_vote`: `one_like_is_an_anecdote` |
  | MP11 | A box is not a neighbour | 5 | P2 | drop the `not exists` clause from `places` | `placement_scope`: `a_box_is_not_a_neighbour` |
  | MP12 | The newest box is by creation, a tie by last touched | 5 | P2 | `order by max(c.updated_at) desc, b.created_at desc` | `placement_scope`: `the_newest_box_is_by_creation_then_by_last_touched` |
  | MP13 | The route writes nothing | 6 | P2 | structural — no write statement exists to remove; the test is a regression net | `placement`: `asking_writes_nothing` |
  | MP14 | `describe` names only a live box of this inventory | 5 | P2 | drop `inventory_id = $1` from `describe` (keeping `$1` referenced) | `placement_scope`: `describe_names_a_live_box_of_this_inventory` |
  | **MW1** | Web: a place the form opened with is never replaced | 10 | P3 | `pinned: false` in `initialPlace` for a given parent | `place.test.ts`: `a place the form opened with is never replaced` |
  | **MW2** | Web: a place picked in the form is never replaced | 10 | P3 | `choose` keeps `pinned: p.pinned` | `place.test.ts`: `a place picked in the form is never replaced` |
  | MW3 | Web: saving untouched files the item where its likes live | 12 | P3 | submit `form.parentId` instead of `place.parentId` | `NewPage.test.tsx`: `files the item where its likes live when nothing was touched` |
  | MW4 | Web: no placement word says AI | 9 | P3 | `PLACE_LABEL = 'AI: goes in'` | `placeCopy.test.ts`: `nothing about placement says AI` |
  | MW5 | Web: a disabled query asks nothing | 11 | P3 | drop `enabled &&` from the query's `enabled` | `usePlacement.test.tsx`: `asks nothing while disabled` |
  | **MA1** | Android: a place the screen opened with is never replaced | 15 | P4 | `placePinned = false` in the view model's first state | `DraftPlacementTest`: `the_place_the_screen_opened_with_is_never_replaced` |
  | **MA2** | Android: a place picked in the form is never replaced | 15 | P4 | `withChosenPlace` keeps `placePinned = placePinned` | `DraftPlacementTest`: `a_place_picked_in_the_form_is_never_replaced` |
  | MA3 | Android says exactly what the web says | 14 | P4 | change `PlaceCopy.LABEL` alone | `PlaceCopyMappingTest`: `every_word_of_placement_is_the_web_s_word` |
  | MA4 | Android: retake keeps the place | 15 | P4 | `retake` builds a state without the place fields | `DraftPlacementTest`: `a_retake_keeps_the_place` |

  **Must-run per PR:** P1 — MP1. P2 — MP2, MP3, MP4, MP5, MP6, MP7 (six, one over the usual five: four are isolation and trash — the three the issue names — one is the no-embeddings rule and one is money). P3 — MW1, MW2. P4 — MA1, MA2. P5 — none (it changes no rule).
- **The emulator runs once per PR**, at the end, for the flows the PR can affect, through `w0-build` (which takes all three build slots). **PR P4** → flows `04,05,22`. P1, P2, P3 and P5 change nothing under `app/` except generated code (P1, P5), and a regenerated client with no behavioural change runs no flow. Flow 22 targets staging; it passes whether or not P2 has deployed (a `404` from an older server is "no suggestion" and the row still draws).
- **Builders dispatch no subagents.** Lanes count against the cap of **three build lanes at once**: after P1, P2 + P3 + P4 are exactly the cap.
- **No adversary pass is required** by the standing rule (no money moves, no credential, no content leaves the server); the isolation and trash mutations are must-run instead, and Task 19 hands the coordinator a one-paragraph scope in case it wants one anyway.
- **No new dependency anywhere.** No task changes `api/Cargo.toml`, `ui/web/package.json`, `ui/web/package-lock.json` or `app/gradle/libs.versions.toml`.

---

## PRs, lanes and the order they merge

```
   ┌──────────────────────────────┐
   │ PR P1  contract              │  1 lane   feat/placement-contract
   │ Tasks 1–3                    │  DTOs, route → 501 after the role check,
   └──────┬───────────────────────┘  openapi, both clients, the web schema
          │ merged
    ┌─────┴──────────────┬──────────────────────┐
    ▼                    ▼                      ▼
┌────────────────┐ ┌──────────────────┐ ┌──────────────────┐   3 lanes (the cap)
│ PR P2  API     │ │ PR P3  web       │ │ PR P4  Android   │
│ Tasks 4–8      │ │ Tasks 9–13       │ │ Tasks 14–17      │
│ vote, scopes,  │ │ table, state,    │ │ mapping, VM,     │
│ handler,       │ │ query, the row,  │ │ row, picker,     │
│ calibration    │ │ the picker       │ │ emulator 04,05,22│
└───────┬────────┘ └────────┬─────────┘ └────────┬─────────┘
        │ merged → staging  │ merged             │ merged (after #373)
        └──────────┬────────┴────────────────────┘
                   ▼
   ┌──────────────────────────────┐
   │ PR P5  501 out, captures,    │  1 lane   docs/placement-captures
   │        parity, whole gate    │  Tasks 18–19
   └──────────────────────────────┘
```

| PR | Branch | Needs merged first | Real behaviour on staging needs | Must-run |
|---|---|---|---|---|
| P1 | `feat/placement-contract` | — | — (the route answers 501) | MP1 |
| P2 | `feat/placement-api` | P1 | — | MP2–MP7 |
| P3 | `feat/ui-placement` | P1 | P2 deployed, for the real row | MW1, MW2 |
| P4 | `feat/app-placement` | P1 and #373 | P2 deployed, for a real suggestion in flow 22 | MA1, MA2 |
| P5 | `docs/placement-captures` | P2, P3, P4 | P2 deployed | — |

**Neither client PR waits for P2.** Both are tested against fakes; during the `501` window both read the answer as "no suggestion" and draw **Top level**, which is exactly what a server without the route must look like.

**Task count:** 19 — Tasks 1–3 (P1), 4–8 (P2), 9–13 (P3), 14–17 (P4), 18–19 (P5).

---

## File structure

**Created**

- `api/src/items/placement.rs` — `PlacementRequest`, `PlacementRule`, `PlacementBox`, `Placement`, `PlacementAnswer`, `NEIGHBOURS`, `NEIGHBOUR_FLOOR`, `MIN_LIKES`, `MAJORITY`, `Neighbour`, `Vote`, `vote`, `vote_with`, `places`, `newest_box`, `describe`, `suggest`, `suggest_placement` (1, 4, 5, 6, 7).
- `api/tests/placement_contract.rs` — the `501`, the `403`, the `404`, the document (1, 2).
- `api/tests/placement_vote.rs` — `vote`, no database (4).
- `api/tests/placement_scope.rs` — `places`, `newest_box` and `describe` below the route (5).
- `api/tests/placement.rs` — the route end to end (6).
- `api/tests/placement_calibrate.rs` — leave-one-out with the real model, `#[ignore]` (7).
- `scripts/mut-place-contract.sh` (3), `scripts/mut-place-api.sh` (8), `scripts/mut-ui-place.sh` (13), `scripts/mut-app-place.sh` (17).
- `ui/web/src/routes/items/placeCopy.ts`, `placeCopy.test.ts` (9).
- `ui/web/src/routes/items/place.ts`, `place.test.ts` (10).
- `ui/web/src/routes/items/usePlacement.ts`, `usePlacement.test.tsx` (11).
- `ui/web/src/routes/items/PlaceField.tsx` (12).
- `ui/web/scripts/placement-shots.mjs` (18).
- `app/shared/src/commonMain/kotlin/com/taldro/app/vm/Placement.kt` — `PlaceCopy`, `PlacePick`, `PlacePickerState`, `placementBody`, `withSuggestion`, `withChosenPlace` (14).
- `app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlacementTest.kt`, `PlaceCopyMappingTest.kt` (14), `DraftPlacementTest.kt` (15).
- `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/DraftPlaceRowTest.kt` (16), `PlaceShotsTest.kt` (18).
- `docs/superpowers/specs/web-parity-shots/placement.md` and `PL01…PL03-{web,android}-{light,dark}.png` — 12 files (18).

**Changed**

- `api/src/items/mod.rs` — `pub mod placement;` and the route (1).
- `api/src/ai/find.rs` — `term` extracted from `query_of`, behaviour unchanged (4).
- `api/tests/openapi.rs` — the path and its error-code row (1, 18).
- `api/tests/common/mod.rs` — `App::with_embeddings` (6).
- `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**` — regenerated (2, 18).
- `api/.sqlx/` — the three new statements (5).
- `ui/web/src/api/types.ts`, `ui/web/src/api/queryKeys.ts` (9), `ui/web/test/handlers.ts`, `ui/web/test/fixtures.ts` (9).
- `ui/web/src/components/ItemPicker.tsx` — the third confirm label (12).
- `ui/web/src/routes/items/NewPage.tsx`, `NewPage.test.tsx` (12).
- `app/shared/src/commonMain/kotlin/com/taldro/app/repo/ItemRepository.kt` — `suggestPlacement` (14).
- `app/shared/src/commonMain/kotlin/com/taldro/app/vm/DraftViewModel.kt` (15).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/DraftScreen.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt` (16).
- `app/e2e/flows/22-photo-draft.yaml` — asserts the row (16).
- `docs/superpowers/specs/web-parity-checklist.md` — the PL rows (18).

---

## Conventions for every task

- **The failing test comes first**, with its code, then the command and the failure it must print, then the implementation with its code, then the passing run, then the named mutation, then the commit with explicit paths.
- **Unit tests on the build host:**
  - API: `w0-build <branch> 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place cargo nextest run --test <name>; echo "EXIT=$?"'`
  - Web: `w0-build <branch> 'cd ui/web && npm ci && npm run test -- <path>; echo "EXIT=$?"'`
  - Android units: `w0-build <branch> 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "<pattern>"; echo "EXIT=$?"'`
  - Android Compose tests **compile** in the task that writes them (`:androidApp:compileDebugAndroidTestKotlin`) and **run** in the PR's one emulator run.
- **Gates**, per platform. API: `mise run api:lint`, `cargo sqlx prepare --check -- --all-targets`, `mise run api:openapi:check`, `cargo nextest run`. Web: `cd ui/web && npm ci && npm run lint && npm run typecheck && npm run test && npm run build`. Android: `mise run app:check && mise run app:client:check && cd app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64`.
- **Commit titles** are conventional: `feat(api)`, `feat(ui)`, `feat(app)`, `test(api)`, `style(…)`, `docs`.
- **Every step is one action.**

---
## Decided questions

### 1. Exact copy — THE wording table, `ui/web/src/routes/items/placeCopy.ts`, for BOTH clients

Android maps onto these ids in `PlaceCopy` and writes nothing of its own. The constant name is the id's web constant; the Kotlin name is in the last column. No entry contains "AI" (the feature spends nothing).

| id | Web constant | Kotlin (`PlaceCopy.`) | Text |
|---|---|---|---|
| `place.label` | `PLACE_LABEL` | `LABEL` | Goes in |
| `place.top` | `PLACE_TOP` | `TOP` | Top level |
| `place.change` | `PLACE_CHANGE` | `CHANGE` | Change |
| `place.likes` | `placeLikes(likes, of)` | `likes(likes, of)` | `{likes} of the {of} things most like this are in it` — when `likes == 1`: `The thing most like this is in it`; when `likes == of`: `All {of} things most like this are in it` |
| `place.topLikes` | `placeTopLikes(likes, of)` | `topLikes(likes, of)` | `{likes} of the {of} things most like this are not in a box` — when `likes == 1`: `The thing most like this is not in a box`; when `likes == of`: `All {of} things most like this are not in a box` |
| `place.newest` | `PLACE_NEWEST` | `NEWEST` | The newest box in this inventory |
| `place.path` | `placePath(path)` | `path(path)` | the ancestors' names joined by ` › `, empty for none |
| `place.pickTitle` | `PLACE_PICK_TITLE` | `PICK_TITLE` | Where does it go? |
| `place.pickSearch` | `PLACE_PICK_SEARCH` | `PICK_SEARCH` | Search for the destination |
| `place.pickConfirm` | `PLACE_PICK_CONFIRM` | `PICK_CONFIRM` | Put it here |
| `place.pickConfirmNamed` | *(ItemPicker renders `${confirmLabel} — ${name}`)* | `pickConfirm(name)` | `Put it here — {name}`; `Put it here` when nothing is picked |
| `place.pickCancel` | *(ItemPicker's own `Cancel`)* | `PICK_CANCEL` | Cancel |

Since #414 the meaning path answers `likes` = the neighbours in a row in one place and `of` = those plus the first one elsewhere, so the counts the API produces are 1 of 2, 2 of 3, 3 of 4, … and all of N (N ≥ 2); the word path adds k of N with k ≥ 2 and k > N/2. `likes == 1` is checked first: "1 of the 2 things" read like a count of nothing (P5, 2026-09-28).

`place.pickSearch` and `place.pickCancel` are the literals `ItemPicker.tsx` already renders; the web keeps them where they are (the picker serves moves too) and the table records them so Android's picker says the same.

### 2. Not an AI action

No provider call, no `ledger::reserve`, no allowance, no limiter, no `ai_usage` row, no "AI" in a label. The route exists on every server; `GET /server` gains nothing. A client reads every failure — `404` from an older server, `501` in the contract window, a network error — as "no suggestion".

### 3. Tier two is deferred

The paid AI pick by box name is not built (spec, *Tier two is deferred*). **Deviation from the owner's order of 2026-09-23, for the coordinator to rule on.** Order in this plan: likes → newest box → nothing.

### 4. When the client asks

Whenever the words change — name, description, property values, including a draft being applied — debounced **500 ms**, once `name + " " + description` trimmed reaches **3** characters, and only while the place is **open** (not given at open, not picked). Constants: web `PLACEMENT_DEBOUNCE_MS = 500`, `MIN_CHARS = 3` in `place.ts`; Android `PLACE_DEBOUNCE_MS = 500L`, `PLACE_MIN_CHARS = 3` in `Placement.kt`.

### 5. Which forms

Web: `NewPage` opened with no `parent` or with `parent === 'root'` (the top-level list's **New item**) is open; any other `parent` is given, the row is not drawn and nothing is asked. Android: `DraftScreen` with `parentId == null` (Home's camera action, a top-level place) is open; a non-null `parentId` is given. Android's Home quick-create panel is not touched (the panel is at its height limit — `HomeScreen.kt` records why — and is a follow-up).

### 6. One place

The answer carries one place. No runner-up.

### 7. The vote

`NEIGHBOURS = 8`; `NEIGHBOUR_FLOOR = 0.85` (provisional, Task 7 sets it); `MIN_LIKES = 2`; `MAJORITY = 0.5` (strictly more than half the weight). A neighbour votes for its direct parent or the top level; a box (an item with a live child) never votes; a neighbour whose parent is trashed never votes. Meaning path: weight = cosine similarity, floor applies. Word path: weight 1, no floor, words = the name alone. Ties go to the place the nearest neighbour named (first seen wins unless strictly outweighed).

### 8. The newest box

`newest_box` = the live item with at least one live child, ordered by its `created_at` desc, then the newest `updated_at` among its live children desc, then `id` desc.

### 9. Empty words

Not an error: rule 1 is skipped, rule 3 answers. `PlacementRequest.name` is required by the schema only so the generated clients have one mandatory field; `""` is accepted.

### 10. The answer names the box, not the item

`PlacementBox { id, name, number, path }` rather than a flattened `ItemDto`: the row shows a name and its path, and a slim object keeps both fakes small. `path` is the box's ancestors, root first — `retrieve::paths_for`'s shape.

### 11. `find::term`

`ai::find::query_of` is refactored into `pub fn term(name, description, properties) -> String` plus a one-line `query_of` that calls it. Same order, same cut, same NUL filter; `find_rule`'s existing tests are the net that it did not change (they run in Task 4).

### 12. The evaluation set is leave-one-out

No outcome is recorded. `api/tests/placement_calibrate.rs` hides each item of a fixture household, votes with the rest, and prints right / wrong / abstained per floor. It is `#[ignore]`d (the real model is 467 MB) and runs on the build host in Task 7. A counter `taldro_placements_total{rule}` gives the live mix of rules; it holds no content.

### 13. The `501` stays documented until P5

As with find: the annotation keeps its `501` until both client lanes have merged, and P5 removes it and regenerates, so no lane's generated client moves underneath it.

### 14. The Android picker is in-screen

Not a `ModalBottomSheet`: Maestro cannot reach a second Compose root (`HomeScreen.kt`'s `SortMenu` records the same decision). While picking, the picker replaces the form and **Add** is hidden; Back closes the picker.

---
## Task 1: The contract — the DTOs and the route answering 501 after the role check

**Files:**
- Create: `api/src/items/placement.rs`, `api/tests/placement_contract.rs`
- Modify: `api/src/items/mod.rs`, `api/tests/openapi.rs`
- Branch: `feat/placement-contract` (from `origin/main`)

**Interfaces:**

```rust
// api/src/items/placement.rs
pub struct PlacementRequest { pub name: String, #[serde(default)] pub description: String,
                              #[serde(default)] pub properties: BTreeMap<String, String> }
pub enum PlacementRule { Likes, Top, Newest }                       // serde lowercase
pub struct PlacementBox { pub id: Uuid, pub name: String, pub number: Option<String>, pub path: Vec<PathEntry> }
pub struct Placement { pub rule: PlacementRule, pub place: Option<PlacementBox>, pub likes: u32, pub of: u32 }
pub struct PlacementAnswer { pub suggestion: Option<Placement> }
pub async fn suggest_placement(State<AppState>, Member<Editor>, AppJson<PlacementRequest>)
    -> AppResult<Json<PlacementAnswer>>                             // 501 in this PR
```

- [ ] **Step 1: Cut the branch and the lane's database**

```bash
cd ~/Sync/code/taldro && git fetch origin main
git worktree add .claude/worktrees/place-contract -b feat/placement-contract origin/main
cd .claude/worktrees/place-contract && git push -u origin feat/placement-contract
w0-build feat/placement-contract 'createdb -h localhost -U taldro taldro_place 2>/dev/null; echo "EXIT=$?"'
```

- [ ] **Step 2: The failing test**

Create `api/tests/placement_contract.rs`:

```rust
//! The contract of `POST /inventories/{inv}/placement` (#374), as a client reads it before the
//! implementation exists: who may ask, what the window answers, and what the document promises.

mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use uuid::Uuid;

fn path(inv: Uuid) -> String {
    format!("/inventories/{inv}/placement")
}

fn body() -> serde_json::Value {
    json!({ "name": "HDMI cable" })
}

/// The window between this contract and PR P2: a real 501 with the code a client branches on,
/// reached only AFTER the role check, so a client testing roles already sees the real refusals.
/// Mutation: answer `AppError::Forbidden` instead -> the status assertion fails (403 != 501).
#[sqlx::test]
async fn an_editor_gets_the_501_until_it_is_implemented(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let e = app
        .post(&path(s.inventory_id), &s.token, body())
        .await
        .expect(StatusCode::NOT_IMPLEMENTED)
        .json();
    assert_eq!(e["error"]["code"], json!("not_implemented"));
}

/// Only an editor creates, so only an editor is told where a new item goes: the answer names the
/// inventory's boxes, and the only use of it is a create a viewer may not make.
/// Mutation (MP1, MUST-RUN): `Member<Viewer>` in `suggest_placement` -> the viewer reaches the
/// handler and gets the 501, and `expect(StatusCode::FORBIDDEN)` fails.
#[sqlx::test]
async fn a_viewer_is_refused(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let viewer = direct_member(&pool, owner.inventory_id, "viewer@example.com", "viewer").await;
    let e = app
        .post(&path(owner.inventory_id), &viewer.token, body())
        .await
        .expect(StatusCode::FORBIDDEN)
        .json();
    assert_eq!(e["error"]["code"], json!("forbidden"));
}

/// A member of another inventory is told nothing: the 404 every inventory route gives.
/// Mutation: take `CurrentUser` instead of `Member<Editor>` -> this gets a 501 and fails.
#[sqlx::test]
async fn a_stranger_is_told_nothing(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let other = create_inventory(&app, &owner, "Other").await;
    let stranger = direct_member(&pool, other, "stranger@example.com", "editor").await;
    app.post(&path(owner.inventory_id), &stranger.token, body())
        .await
        .expect(StatusCode::NOT_FOUND);
}

/// What the clients generate from, read off the running document rather than the file, because
/// `mise run api:openapi` writes the file from these very annotations.
/// Mutation: drop `of` from `Placement` -> the field loop fails naming it.
#[sqlx::test]
async fn the_document_publishes_the_route_and_its_answer(pool: PgPool) {
    let app = App::new(pool);
    let doc: serde_json::Value = app
        .req("GET", "/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    let route = &doc["paths"]["/api/v1/inventories/{inv}/placement"]["post"];
    assert!(route.is_object(), "the route is not in the document");
    for status in ["200", "400", "401", "403", "404", "413", "501"] {
        assert!(route["responses"][status].is_object(), "no {status} documented");
    }
    let schemas = &doc["components"]["schemas"];
    for (schema, fields) in [
        ("PlacementRequest", &["name", "description", "properties"][..]),
        ("PlacementAnswer", &["suggestion"][..]),
        ("Placement", &["rule", "place", "likes", "of"][..]),
        ("PlacementBox", &["id", "name", "number", "path"][..]),
    ] {
        for field in fields {
            assert!(
                schemas[schema]["properties"][*field].is_object(),
                "{schema} has no {field}"
            );
        }
    }
    assert_eq!(schemas["PlacementRule"]["enum"], json!(["likes", "top", "newest"]));
}
```

- [ ] **Step 3: Watch it fail**

```bash
git add api/tests/placement_contract.rs && git commit -m "test(api): the placement contract" && git push
w0-build feat/placement-contract 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place cargo nextest run --test placement_contract; echo "EXIT=$?"'
```

Expected `EXIT=100` (nextest's failure code): three failures — the first two get a `404` (no such route), the fourth says "the route is not in the document". `a_stranger_is_told_nothing` passes already, because a missing route is a `404` too; it becomes meaningful once the route exists.

- [ ] **Step 4: `api/src/items/placement.rs`**

```rust
//! Where does this belong? (#374): the place a new item is offered, pre-filled, before it exists.
//!
//! Free. Nothing here calls a provider, reserves an AI action or writes a row: the neighbours come
//! from this server's own embeddings (or its word search), and the tree is the inventory's own.
//! The rules are the spec's (`docs/superpowers/specs/2026-09-25-where-does-this-belong-design.md`):
//! the box its likes already live in; else the newest box; else nothing.

use std::collections::BTreeMap;

use axum::Json;
use axum::extract::State;
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::AppState;
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::inventories::extract::{Editor, Member};
use crate::items::model::PathEntry;

/// The new item's words, as the form holds them right now. Nothing else: the place is what is
/// being asked for, and the photograph is not needed -- a draft has already turned it into words.
#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct PlacementRequest {
    /// May be empty: empty words skip the likes and answer the newest box.
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub properties: BTreeMap<String, String>,
}

/// Which rule chose the place, and therefore which sentence explains it.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum PlacementRule {
    /// Most of the things most like this are in `place`.
    Likes,
    /// Most of the things most like this are not in a box; `place` is null.
    Top,
    /// Nothing alike decided; `place` is the box created most recently.
    Newest,
}

/// A box, as the new-item form shows it: its name, its number, and where it is.
#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct PlacementBox {
    pub id: Uuid,
    pub name: String,
    pub number: Option<String>,
    /// The box's ancestors, root first, parent last -- `GET /items/{id}`'s shape. Empty for a box
    /// at the top level.
    pub path: Vec<PathEntry>,
}

/// The place to pre-fill, and why.
#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct Placement {
    pub rule: PlacementRule,
    /// The box. Null only when `rule` is `top`.
    pub place: Option<PlacementBox>,
    /// How many of the neighbours that counted are in the chosen place. 0 for `newest`.
    pub likes: u32,
    /// How many neighbours counted at all. 0 for `newest`.
    pub of: u32,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct PlacementAnswer {
    /// Null when this inventory has no box: the form keeps the top level.
    pub suggestion: Option<Placement>,
}

/// Where a new item with these words most likely belongs, in this inventory.
///
/// `Editor`, because only an editor creates and the answer has no other use. A read: nothing is
/// written, nothing is billed, nothing moves -- the client pre-fills a field and the person saves.
#[utoipa::path(post, path = "/inventories/{inv}/placement", tag = "items", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), request_body = PlacementRequest,
    responses((status = 200, description = "The place to pre-fill and why, or null when this inventory has no box", body = PlacementAnswer),
              (status = 400, description = "bad_request: the inventory id is not a UUID or the body is not valid JSON", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: editor or owner required", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody),
              (status = 413, description = "payload_too_large: the body exceeds the default body limit", body = ErrorBody),
              (status = 501, description = "not_implemented: this server publishes the route and its implementation has not landed here yet", body = ErrorBody)))]
pub async fn suggest_placement(
    State(_state): State<AppState>,
    _m: Member<Editor>,
    AppJson(_req): AppJson<PlacementRequest>,
) -> AppResult<Json<PlacementAnswer>> {
    // The contract's window (PR P1 of docs/superpowers/plans/2026-09-25-where-does-this-belong.md).
    // Task 6 replaces this body.
    Err(AppError::NotImplemented)
}
```

- [ ] **Step 5: Register it**

In `api/src/items/mod.rs`, add `pub mod placement;` after `pub mod numbers;`, and in `routes` add the route after search, on the small-limit part:

```rust
        .routes(routes!(crate::search::search))
        // #374. A sentence of words, never an image: the small default body limit, like search.
        .routes(routes!(placement::suggest_placement))
```

- [ ] **Step 6: The document test's two lists**

In `api/tests/openapi.rs`, add `"/api/v1/inventories/{inv}/placement",` after `"/api/v1/inventories/{inv}/search",` in the paths list, and this row after the `GET    /inventories/{inv}/search` row of the error-code table:

```rust
    "POST   /inventories/{inv}/placement          bad_request unauthorized forbidden not_found payload_too_large not_implemented",
```

- [ ] **Step 7: Watch it pass**

```bash
git add api/src/items/placement.rs api/src/items/mod.rs api/tests/openapi.rs
git commit -m "feat(api): the placement contract — POST /inventories/{inv}/placement answers 501" && git push
w0-build feat/placement-contract 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place cargo nextest run --test placement_contract --test openapi; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 8: The mutation (MP1, MUST-RUN) by hand once**

```bash
perl -0pi -e 's/_m: Member<Editor>,/_m: Member<crate::inventories::extract::Viewer>,/' api/src/items/placement.rs
git commit -am "wip: MP1" && git push
w0-build feat/placement-contract 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place cargo nextest run --test placement_contract -E "test(a_viewer_is_refused)"; echo "EXIT=$?"'
```

Expected `EXIT=100`: `a_viewer_is_refused` gets `501` where `403` was expected.

**Why nothing else keeps that assertion true.** The role is checked by the extractor and only by it: the handler body answers `501` to anybody who reaches it, so with `Viewer` the viewer reaches it. No middleware on this router checks roles.

Revert: `git reset --hard HEAD~1 && git push -f`.

---

## Task 2: The contract, published — `openapi.json`, both clients, the web schema

**Files:**
- Modify: `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**`
- Branch: `feat/placement-contract` (continues Task 1)

- [ ] **Step 1: Regenerate on the build host and bring the text back**

```bash
w0-build feat/placement-contract 'mise run api:openapi && mise run ui:client && mise run app:client && git diff > /tmp/place-contract.diff; git diff --stat; echo "EXIT=$?"'
scp w0:/tmp/place-contract.diff /tmp/place-contract.diff && git apply /tmp/place-contract.diff && rm /tmp/place-contract.diff
```

Expected `EXIT=0`, and a stat naming only `api/openapi.json`, `ui/web/src/api/schema.d.ts` and files under `app/shared/.../api/generated/` — among them `apis/ItemsApi.kt` (a `suggestPlacement` method) and `models/Placement.kt`, `PlacementAnswer.kt`, `PlacementBox.kt`, `PlacementRequest.kt`, `PlacementRule.kt`. **Never edit them by hand.**

- [ ] **Step 2: Check they are fresh, and that both clients still compile**

```bash
git add api/openapi.json ui/web/src/api/schema.d.ts app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
git commit -m "feat(api): publish the placement contract — openapi, both clients, the web schema" && git push
w0-build feat/placement-contract 'mise run api:openapi:check && mise run ui:client:check && mise run app:client:check && cd ui/web && npm ci && npm run typecheck && cd ../../app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileDebugKotlinAndroid; echo "EXIT=$?"'
```

Expected `EXIT=0`.

---

## Task 3: PR P1 — the whole gate, the must-run batch, the merge

**Files:**
- Create: `scripts/mut-place-contract.sh`

- [ ] **Step 1: The batch script**

```bash
#!/usr/bin/env bash
# Batched must-run mutations for PR P1 -- the placement contract (issue #374, plan
# docs/superpowers/plans/2026-09-25-where-does-this-belong.md, task 3).
#
#   w0-build feat/placement-contract 'export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place; bash scripts/mut-place-contract.sh; echo "EXIT=$?"'
#
# Edits in place and restores from a copy, so a failed run leaves the tree as it found it.
set -uo pipefail
cd "$(dirname "$0")/.."

PLACE=api/src/items/placement.rs
BAK=$(mktemp -d)
trap 'cp "$BAK/placement.rs" "$PLACE"; rm -rf "$BAK"' EXIT
cp "$PLACE" "$BAK/placement.rs"
fail=0

swap() {
  python3 - "$1" "$2" "$3" <<'PY'
import sys
path, old, new = sys.argv[1], sys.argv[2], sys.argv[3]
s = open(path).read()
if s.count(old) != 1:
    print(f"ANCHOR NOT FOUND ({s.count(old)} matches) in {path}", file=sys.stderr)
    sys.exit(1)
open(path, "w").write(s.replace(old, new))
PY
}

run_api() {
  if (cd api && cargo nextest run --test "$1" -E "test($2)" >/dev/null 2>&1); then
    echo "GREEN (BAD)"; fail=1
  else
    echo "RED (good)"
  fi
}

# MP1 (MUST-RUN) -- only an editor may ask. Breaks placement_contract::a_viewer_is_refused
# (501 where 403 was expected); the extractor is the only role check on this route.
echo -n "MP1 a viewer reaches the handler: "
if swap "$PLACE" '_m: Member<Editor>,' '_m: Member<crate::inventories::extract::Viewer>,'; then
  run_api placement_contract a_viewer_is_refused
else
  echo "SUBSTITUTION DID NOT APPLY"; fail=1
fi
cp "$BAK/placement.rs" "$PLACE"

exit $fail
```

- [ ] **Step 2: Run the batch**

```bash
chmod +x scripts/mut-place-contract.sh
git add scripts/mut-place-contract.sh && git commit -m "test(api): the placement contract's must-run mutation" && git push
w0-build feat/placement-contract 'export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place; bash scripts/mut-place-contract.sh; echo "EXIT=$?"'
```

Expected: `MP1 a viewer reaches the handler: RED (good)` and `EXIT=0`.

- [ ] **Step 3: The whole API gate**

```bash
w0-build feat/placement-contract 'mise run api:lint && mise run api:openapi:check && cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place cargo sqlx prepare --check -- --all-targets && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place cargo nextest run && cd .. && mise run ui:client:check && mise run app:client:check; echo "EXIT=$?"'
```

Expected `EXIT=0`. This PR adds no `sqlx::query!`; a `--check` complaint means `main` moved and the lane rebases.

- [ ] **Step 4: Open the PR**

```bash
gh pr create --base main --head feat/placement-contract \
  --title "feat(api): the placement contract — POST /inventories/{inv}/placement" \
  --body "Issue #374, plan docs/superpowers/plans/2026-09-25-where-does-this-belong.md PR P1. The DTOs, the route answering 501 after the Editor check, openapi.json and both generated clients. Must-run: MP1 RED. Not run: none. The client lanes may start.

🤖 Generated with [Claude Code](https://claude.com/claude-code)"
```

- [ ] **Step 5: Watch, check the scope, merge**

```bash
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
```

Expected paths and no others: `api/src/items/placement.rs`, `api/src/items/mod.rs`, `api/tests/placement_contract.rs`, `api/tests/openapi.rs`, `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**`, `scripts/mut-place-contract.sh`.

```bash
gh pr merge --squash <url>
```

- [ ] **Step 6: Clean up and report**

```bash
cd ~/Sync/code/taldro && git worktree remove .claude/worktrees/place-contract && git branch -D feat/placement-contract
```

The final message names the merged sha and says: P2 and P3 may start now; P4 starts when #373 is also on `main`.

---
## Task 4: The words and the vote — `find::term`, `vote`

**Files:**
- Create: `api/tests/placement_vote.rs`
- Modify: `api/src/ai/find.rs`, `api/src/items/placement.rs`
- Branch: `feat/placement-api` (from `origin/main` after P1 merged)

**Interfaces:**

```rust
// api/src/ai/find.rs
pub fn term(name: &str, description: &str, properties: &BTreeMap<String, String>) -> String;
pub fn query_of(draft: &AiDraft) -> String;          // now `term(&draft.name, &draft.description, &draft.properties)`

// api/src/items/placement.rs
pub const NEIGHBOURS: i64 = 8;
pub const NEIGHBOUR_FLOOR: f32 = 0.85;               // provisional; Task 7 sets it
pub const MIN_LIKES: u32 = 2;
pub const MAJORITY: f32 = 0.5;
#[derive(Debug, Clone, Copy, PartialEq)] pub struct Neighbour { pub score: f32, pub parent: Option<Uuid> }
#[derive(Debug, Clone, Copy, PartialEq, Eq)] pub enum Vote { Box { id: Uuid, likes: u32, of: u32 }, Top { likes: u32, of: u32 }, Nothing }
pub fn vote(neighbours: &[Neighbour], matched: FindMatch) -> Vote;
pub fn vote_with(neighbours: &[Neighbour], matched: FindMatch, floor: f32) -> Vote;
```

- [ ] **Step 1: Cut the branch**

```bash
cd ~/Sync/code/taldro && git fetch origin main
git worktree add .claude/worktrees/place-api -b feat/placement-api origin/main
cd .claude/worktrees/place-api && git log --oneline -1 -- api/src/items/placement.rs    # P1 must be in
git push -u origin feat/placement-api
```

- [ ] **Step 2: The failing test**

Create `api/tests/placement_vote.rs`:

```rust
//! The vote, without a database: which neighbours count, how much, and when nobody wins.

use std::collections::BTreeMap;

use taldro::ai::find::{FindMatch, term};
use taldro::items::placement::{NEIGHBOUR_FLOOR, Neighbour, Vote, vote};
use uuid::Uuid;

fn a() -> Uuid {
    Uuid::from_u128(0xA)
}
fn b() -> Uuid {
    Uuid::from_u128(0xB)
}
fn n(score: f32, parent: Option<Uuid>) -> Neighbour {
    Neighbour { score, parent }
}

/// The owner's cables: most of the things most like this are in one box, and the answer says how
/// many of how many.
#[test]
fn the_likes_live_in_one_box() {
    let ns = [n(0.99, Some(a())), n(0.98, Some(a())), n(0.97, Some(b())), n(0.96, Some(a()))];
    assert_eq!(vote(&ns, FindMatch::Meaning), Vote::Box { id: a(), likes: 3, of: 4 });
}

/// Below the floor a neighbour is noise, not a like: an item the inventory does not hold still
/// scores 0.80-0.87 against the nearest thing it does (the find calibration).
/// Mutation (MP8): drop the floor filter -> `Box { a, 3, 3 }` where `Nothing` was expected.
#[test]
fn below_the_floor_nothing_votes() {
    let low = NEIGHBOUR_FLOOR - 0.01;
    let ns = [n(low, Some(a())), n(low, Some(a())), n(low, Some(a()))];
    assert_eq!(vote(&ns, FindMatch::Meaning), Vote::Nothing);
}

/// Half is a tie, and a tie is not a place.
/// Mutation (MP9): drop the `weight <= total * MAJORITY` test -> `Box { a, 2, 4 }`.
#[test]
fn a_split_neighbourhood_decides_nothing() {
    let ns = [n(0.99, Some(a())), n(0.99, Some(b())), n(0.99, Some(a())), n(0.99, Some(b()))];
    assert_eq!(vote(&ns, FindMatch::Meaning), Vote::Nothing);
}

/// One neighbour is an anecdote.
/// Mutation (MP10): `MIN_LIKES = 1` -> `Box { a, 1, 1 }`.
#[test]
fn one_like_is_an_anecdote() {
    assert_eq!(vote(&[n(0.99, Some(a()))], FindMatch::Meaning), Vote::Nothing);
}

/// When the likes are loose, the answer is the top level -- which is what stops the newest-box
/// rule from filing a loose kind of thing into a box.
/// Mutation: map a `None` winner to `Vote::Nothing` -> this fails.
#[test]
fn the_top_level_can_win() {
    let ns = [n(0.99, None), n(0.98, None), n(0.97, Some(a()))];
    assert_eq!(vote(&ns, FindMatch::Meaning), Vote::Top { likes: 2, of: 3 });
}

/// The word path's scores are reciprocal-rank scores, about 0.016: no floor, one vote each.
/// Mutation: apply the floor on `Words` -> `Nothing`.
#[test]
fn the_word_path_has_no_floor() {
    let ns = [n(0.0164, Some(a())), n(0.0161, Some(a())), n(0.0159, Some(b()))];
    assert_eq!(vote(&ns, FindMatch::Words), Vote::Box { id: a(), likes: 2, of: 3 });
}

/// The placement's words are find's words: name, brand, the other values, the description.
/// Mutation: drop the brand branch from `term` -> the brand moves after "black".
#[test]
fn the_words_are_finds_words() {
    let properties = BTreeMap::from([
        ("brand".to_owned(), "Belkin".to_owned()),
        ("colour".to_owned(), "black".to_owned()),
    ]);
    assert_eq!(
        term(" HDMI cable ", "2 m, braided", &properties),
        "HDMI cable Belkin black 2 m, braided"
    );
    assert_eq!(term("", "", &BTreeMap::new()), "");
    assert_eq!(term("a\u{0}b", "", &BTreeMap::new()), "ab");
}
```

- [ ] **Step 3: Watch it fail**

```bash
git add api/tests/placement_vote.rs && git commit -m "test(api): the placement vote" && git push
w0-build feat/placement-api 'cd api && cargo nextest run --test placement_vote; echo "EXIT=$?"'
```

Expected: a compile failure — `term`, `Neighbour`, `Vote`, `vote` and `NEIGHBOUR_FLOOR` do not exist.

- [ ] **Step 4: `find::term`**

In `api/src/ai/find.rs`, add `use std::collections::BTreeMap;` to the imports and replace the whole `pub fn query_of` (its doc comment stays on `term`, which is now where the rule lives) with:

```rust
/// Words as a search term: what a person would say about the thing, in that order.
///
/// Name, brand, the other property VALUES, then the description. That is the order the `sure`
/// rule was calibrated in (spec, *The `sure` rule, and the numbers behind it*), and the
/// thresholds belong to it -- changing this is recalibrating and not refactoring. Placement
/// (#374) builds its words here too, so a new item typed by hand and a drafted one are searched
/// the same way.
///
/// NOT the tags: a model's category guess, and not measured. NOT the serial and NOT the
/// barcode: an exact string in a nearest-neighbour term pulls the nearest number-shaped noise
/// and answers nothing. The keys are left out on purpose. "colour" is not what the thing is;
/// "blue" is.
pub fn term(name: &str, description: &str, properties: &BTreeMap<String, String>) -> String {
    let mut parts: Vec<&str> = Vec::with_capacity(2 + properties.len());
    parts.push(name.trim());
    if let Some(brand) = properties.get(crate::ai::draft::BRAND_KEY) {
        parts.push(brand.trim());
    }
    for (key, value) in properties {
        if key != crate::ai::draft::BRAND_KEY {
            parts.push(value.trim());
        }
    }
    let description = description.trim();
    if !description.is_empty() {
        parts.push(description);
    }
    // NUL filtered: a SQLSTATE 22021 at Bind time would be a 500 out of ordinary input.
    let joined: String = parts
        .into_iter()
        .filter(|p| !p.is_empty())
        .collect::<Vec<_>>()
        .join(" ")
        .chars()
        .filter(|c| *c != '\u{0}')
        .collect();
    joined.chars().take(QUERY_MAX).collect()
}

/// The draft as a search term: [`term`] over its name, description and properties.
pub fn query_of(draft: &AiDraft) -> String {
    term(&draft.name, &draft.description, &draft.properties)
}
```

- [ ] **Step 5: The vote**

Append to `api/src/items/placement.rs` (and add `use crate::ai::find::FindMatch;` to its imports):

```rust
/// How many nearest items are asked. The issue's "7 of the 8": enough that one misfiled thing
/// cannot decide, few enough that the eighth is still about the same kind of thing.
pub const NEIGHBOURS: i64 = 8;

/// Below this cosine similarity a neighbour is not a like. PROVISIONAL until Task 7 of the plan
/// measures it (leave-one-out, `api/tests/placement_calibrate.rs`); like `find`'s numbers it
/// belongs to `crate::ai::embed::bert::MODEL_ID` and to nothing else.
pub const NEIGHBOUR_FLOOR: f32 = 0.85;

/// A place needs at least this many likes. One is an anecdote.
pub const MIN_LIKES: u32 = 2;

/// ...and strictly more than this share of the weight. Half is a tie.
pub const MAJORITY: f32 = 0.5;

/// One nearest item, reduced to what the vote needs: how near, and where it is.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Neighbour {
    pub score: f32,
    /// Its direct parent -- the innermost box. `None` is the top level.
    pub parent: Option<Uuid>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Vote {
    Box { id: Uuid, likes: u32, of: u32 },
    Top { likes: u32, of: u32 },
    Nothing,
}

/// [`vote_with`] at [`NEIGHBOUR_FLOOR`].
pub fn vote(neighbours: &[Neighbour], matched: FindMatch) -> Vote {
    vote_with(neighbours, matched, NEIGHBOUR_FLOOR)
}

/// Where the likes live, if anywhere clearly.
///
/// Meaning: only neighbours at or above `floor` count, each weighing its similarity. Words: no
/// floor and one vote each -- reciprocal-rank scores are not similarities. The place with the
/// most weight wins if it holds at least [`MIN_LIKES`] and strictly more than [`MAJORITY`] of
/// the weight. `floor` is a parameter only so the calibration can sweep it.
pub fn vote_with(neighbours: &[Neighbour], matched: FindMatch, floor: f32) -> Vote {
    let words = matched == FindMatch::Words;
    let kept: Vec<(Option<Uuid>, f32)> = neighbours
        .iter()
        .take(NEIGHBOURS as usize)
        .filter(|n| words || n.score >= floor)
        .map(|n| (n.parent, if words { 1.0 } else { n.score }))
        .collect();
    if kept.is_empty() {
        return Vote::Nothing;
    }
    let of = kept.len() as u32;
    let total: f32 = kept.iter().map(|(_, w)| w).sum();
    // First seen first: the neighbours arrive nearest first, so on equal weight the place the
    // nearest one named stays in front.
    let mut tally: Vec<(Option<Uuid>, f32, u32)> = Vec::new();
    for (place, weight) in &kept {
        match tally.iter_mut().find(|(p, _, _)| p == place) {
            Some(t) => {
                t.1 += weight;
                t.2 += 1;
            }
            None => tally.push((*place, *weight, 1)),
        }
    }
    let mut best = tally[0];
    for t in &tally[1..] {
        if t.1 > best.1 {
            best = *t;
        }
    }
    let (place, weight, likes) = best;
    if likes < MIN_LIKES || weight <= total * MAJORITY {
        return Vote::Nothing;
    }
    match place {
        Some(id) => Vote::Box { id, likes, of },
        None => Vote::Top { likes, of },
    }
}
```

- [ ] **Step 6: Watch it pass, with find's own tests as the net for the refactor**

```bash
git add api/src/ai/find.rs api/src/items/placement.rs
git commit -m "feat(api): the placement vote, on find's words" && git push
w0-build feat/placement-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place cargo nextest run --test placement_vote --test find_rule --test find; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 7: The mutations (MP8, MP9, MP10) — not must-run, listed as "not run" in the PR**

Each breaks the test named beside it in Step 2 with the value quoted there. MP8: replace `.filter(|n| words || n.score >= floor)` with `.filter(|_| true)`. MP9: replace `if likes < MIN_LIKES || weight <= total * MAJORITY {` with `if likes < MIN_LIKES {`. MP10: `pub const MIN_LIKES: u32 = 1;`.

---

## Task 5: The three statements — `places`, `newest_box`, `describe`, each scope on its own

**Files:**
- Create: `api/tests/placement_scope.rs`
- Modify: `api/src/items/placement.rs`, `api/.sqlx/`

**Interfaces:**

```rust
pub async fn places(pool: &PgPool, inventory_id: Uuid, ids: &[Uuid]) -> AppResult<HashMap<Uuid, Option<Uuid>>>;
pub async fn newest_box(pool: &PgPool, inventory_id: Uuid) -> AppResult<Option<Uuid>>;
pub async fn describe(pool: &PgPool, inventory_id: Uuid, id: Uuid) -> AppResult<Option<PlacementBox>>;
```

- [ ] **Step 1: The failing test**

Create `api/tests/placement_scope.rs`:

```rust
//! Each scope of placement's three statements, below the route. Through HTTP the route answers
//! from several of them at once, so deleting one predicate can change nothing anybody sees; here
//! each is alone and one assertion goes red per predicate.

mod common;

use common::*;
use sqlx::PgPool;
use taldro::items::placement::{describe, newest_box, places};
use uuid::Uuid;

async fn inventory(pool: &PgPool, name: &str) -> Uuid {
    let id = Uuid::now_v7();
    sqlx::query("insert into inventories (id, name) values ($1, $2)")
        .bind(id)
        .bind(name)
        .execute(pool)
        .await
        .unwrap();
    id
}

/// An item `age` seconds old, created and last updated then. The order of creation is the
/// test's, not the clock's: two statements a microsecond apart are not an order to rely on.
async fn item(pool: &PgPool, inv: Uuid, name: &str, parent: Option<Uuid>, age: f64) -> Uuid {
    let id = Uuid::now_v7();
    sqlx::query(
        "insert into items (id, inventory_id, parent_id, name, created_at, updated_at)
         values ($1, $2, $3, $4, now() - make_interval(secs => $5), now() - make_interval(secs => $5))",
    )
    .bind(id)
    .bind(inv)
    .bind(parent)
    .bind(name)
    .bind(age)
    .execute(pool)
    .await
    .unwrap();
    id
}

async fn set_created(pool: &PgPool, id: Uuid, at: &str) {
    sqlx::query("update items set created_at = $2::text::timestamptz where id = $1")
        .bind(id)
        .bind(at)
        .execute(pool)
        .await
        .unwrap();
}

/// Mutation (MP3, MUST-RUN): drop `i.inventory_id = $1` from `places` (keeping `$1` referenced
/// as `$1::uuid is not null`, or the statement no longer prepares) -> B's cable comes back
/// with its box and the first assertion fails. Nothing else in `places` looks at an inventory:
/// the join to the parent carries no inventory predicate, because the composite foreign key
/// already ties a parent to its child's inventory.
#[sqlx::test]
async fn a_neighbour_of_another_inventory_never_votes(pool: PgPool) {
    let a = inventory(&pool, "A").await;
    let b = inventory(&pool, "B").await;
    let box_b = item(&pool, b, "Cables", None, 100.0).await;
    let cable_b = item(&pool, b, "HDMI cable", Some(box_b), 90.0).await;

    assert!(places(&pool, a, &[cable_b]).await.unwrap().is_empty(), "B's cable voted in A");
    assert_eq!(places(&pool, b, &[cable_b]).await.unwrap()[&cable_b], Some(box_b));
}

/// A box in the trash is not a place, so what is in it does not vote for it.
/// Mutation (MP4, MUST-RUN): drop the `(i.parent_id is null or p.deleted_at is null)` line ->
/// the cable comes back pointing at the trashed box and the first assertion fails. Nothing else
/// looks at the PARENT's trash state: `i.deleted_at is null` is the neighbour's own.
/// (`trash_item` trashes the one row: the state a restore race or a purge half-way leaves.)
#[sqlx::test]
async fn a_neighbour_in_a_trashed_box_never_votes(pool: PgPool) {
    let a = inventory(&pool, "A").await;
    let cables = item(&pool, a, "Cables", None, 100.0).await;
    let cable = item(&pool, a, "HDMI cable", Some(cables), 90.0).await;
    let torch = item(&pool, a, "Torch", None, 80.0).await;
    trash_item(&pool, cables).await;

    let got = places(&pool, a, &[cable, torch]).await.unwrap();
    assert!(!got.contains_key(&cable), "a neighbour voted for a trashed box");
    assert_eq!(got[&torch], None, "a loose neighbour votes for the top level");
}

/// A box's words describe its contents; it would vote for the shelf it stands on.
/// Mutation (MP11): drop the `not exists (…)` clause -> the box comes back and the first
/// assertion fails.
#[sqlx::test]
async fn a_box_is_not_a_neighbour(pool: PgPool) {
    let a = inventory(&pool, "A").await;
    let shelf = item(&pool, a, "Shelf", None, 100.0).await;
    let cables = item(&pool, a, "Video cables", Some(shelf), 90.0).await;
    let cable = item(&pool, a, "HDMI cable", Some(cables), 80.0).await;

    let got = places(&pool, a, &[cables, cable]).await.unwrap();
    assert!(!got.contains_key(&cables), "a box voted");
    assert_eq!(got[&cable], Some(cables));
}

/// Mutation (MP5, MUST-RUN): drop `and b.deleted_at is null` from `newest_box` -> the trashed,
/// newer box is answered and the assertion fails. `c.deleted_at is null` is the CHILD's state,
/// and the trashed box's child is live, so nothing else excludes it.
#[sqlx::test]
async fn a_trashed_box_is_never_the_newest(pool: PgPool) {
    let a = inventory(&pool, "A").await;
    let old = item(&pool, a, "Old box", None, 100.0).await;
    item(&pool, a, "Thing", Some(old), 90.0).await;
    let new = item(&pool, a, "New box", None, 10.0).await;
    item(&pool, a, "Other thing", Some(new), 5.0).await;
    trash_item(&pool, new).await;

    assert_eq!(newest_box(&pool, a).await.unwrap(), Some(old));
}

/// Mutation (MP2, MUST-RUN): drop BOTH `c.inventory_id = $1` and `b.inventory_id = $1` (keeping
/// `$1` referenced) -> B's newer box is answered for A and the assertion fails.
/// **Both, and why:** the composite foreign key `(parent_id, inventory_id) references items (id,
/// inventory_id)` makes a parent always share its child's inventory, so either predicate alone
/// scopes the statement completely. Dropping one is not decisive -- this test stays green -- and
/// that is the property the statement is built on, not a gap: the rule is "at least one".
#[sqlx::test]
async fn the_newest_box_is_this_inventorys(pool: PgPool) {
    let a = inventory(&pool, "A").await;
    let b = inventory(&pool, "B").await;
    let box_a = item(&pool, a, "Box A", None, 100.0).await;
    item(&pool, a, "Thing", Some(box_a), 90.0).await;
    let box_b = item(&pool, b, "Box B", None, 1.0).await;
    item(&pool, b, "Thing", Some(box_b), 0.5).await;

    assert_eq!(newest_box(&pool, a).await.unwrap(), Some(box_a));
}

/// Owner, 2026-09-23: the box last CREATED, tie-broken by the one last TOUCHED. An empty item is
/// not a box however new it is.
/// Mutation (MP12): `order by max(c.updated_at) desc, b.created_at desc` -> the older box whose
/// child was touched a second ago wins and the assertion fails.
#[sqlx::test]
async fn the_newest_box_is_by_creation_then_by_last_touched(pool: PgPool) {
    let a = inventory(&pool, "A").await;
    let older = item(&pool, a, "Older box", None, 500.0).await;
    item(&pool, a, "Touched a second ago", Some(older), 1.0).await;
    let x = item(&pool, a, "X", None, 50.0).await;
    item(&pool, a, "In X, touched 5 s ago", Some(x), 5.0).await;
    let y = item(&pool, a, "Y", None, 50.0).await;
    item(&pool, a, "In Y, touched 60 s ago", Some(y), 60.0).await;
    item(&pool, a, "An empty torch", None, 0.1).await;
    set_created(&pool, x, "2026-01-01T00:00:00Z").await;
    set_created(&pool, y, "2026-01-01T00:00:00Z").await;
    set_created(&pool, older, "2025-12-01T00:00:00Z").await;

    assert_eq!(newest_box(&pool, a).await.unwrap(), Some(x));
}

/// `describe` names a live box of this inventory, with its ancestors, and nothing else.
/// Mutation (MP14): drop `inventory_id = $1` from `describe` (keeping `$1` referenced) -> the
/// first assertion gets B's box.
#[sqlx::test]
async fn describe_names_a_live_box_of_this_inventory(pool: PgPool) {
    let a = inventory(&pool, "A").await;
    let b = inventory(&pool, "B").await;
    let box_b = item(&pool, b, "Box B", None, 10.0).await;
    let shelf = item(&pool, a, "Shelf", None, 10.0).await;
    let cables = item(&pool, a, "Video cables", Some(shelf), 9.0).await;
    let gone = item(&pool, a, "Gone", None, 8.0).await;
    trash_item(&pool, gone).await;

    assert!(describe(&pool, a, box_b).await.unwrap().is_none(), "B's box named for A");
    assert!(describe(&pool, a, gone).await.unwrap().is_none(), "a trashed box named");
    let named = describe(&pool, a, cables).await.unwrap().expect("the box");
    assert_eq!(named.name, "Video cables");
    assert_eq!(
        named.path.iter().map(|p| p.name.as_str()).collect::<Vec<_>>(),
        ["Shelf"]
    );
}
```

- [ ] **Step 2: Watch it fail**

```bash
git add api/tests/placement_scope.rs && git commit -m "test(api): each scope of the placement statements" && git push
w0-build feat/placement-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place cargo nextest run --test placement_scope; echo "EXIT=$?"'
```

Expected: a compile failure — `places`, `newest_box` and `describe` do not exist.

- [ ] **Step 3: The statements**

Append to `api/src/items/placement.rs`, adding `use std::collections::HashMap;`, `use sqlx::PgPool;` and `use crate::ai::retrieve;` to its imports:

```rust
/// Where each of these neighbours is, for the ones that may vote: live, of THIS inventory, not
/// a box themselves, and not in a trashed box. A neighbour missing from the map does not vote.
/// `None` in the map is the top level.
pub async fn places(
    pool: &PgPool,
    inventory_id: Uuid,
    ids: &[Uuid],
) -> AppResult<HashMap<Uuid, Option<Uuid>>> {
    if ids.is_empty() {
        return Ok(HashMap::new());
    }
    let rows = sqlx::query!(
        r#"select i.id as "id!", i.parent_id
             from items i
             left join items p on p.id = i.parent_id
            where i.inventory_id = $1
              and i.id = any($2)
              and i.deleted_at is null
              and (i.parent_id is null or p.deleted_at is null)
              and not exists (select 1 from items c
                               where c.parent_id = i.id and c.deleted_at is null)"#,
        inventory_id,
        ids
    )
    .fetch_all(pool)
    .await?;
    Ok(rows.into_iter().map(|r| (r.id, r.parent_id)).collect())
}

/// The box created most recently, tie-broken by the one touched most recently (its newest live
/// child's `updated_at`), then by id. A box is an item holding at least one live item, which is
/// why the statement starts from the children: an empty item is never a box here.
///
/// Scoped twice: `c.inventory_id` and `b.inventory_id`. The composite foreign key makes either
/// one sufficient; both are written so the statement reads as scoped without knowing that.
pub async fn newest_box(pool: &PgPool, inventory_id: Uuid) -> AppResult<Option<Uuid>> {
    let id = sqlx::query_scalar!(
        r#"select b.id as "id!"
             from items c
             join items b on b.id = c.parent_id
            where c.inventory_id = $1
              and b.inventory_id = $1
              and c.deleted_at is null
              and b.deleted_at is null
            group by b.id, b.created_at
            order by b.created_at desc, max(c.updated_at) desc, b.id desc
            limit 1"#,
        inventory_id
    )
    .fetch_optional(pool)
    .await?;
    Ok(id)
}

/// A live box of this inventory as the form shows it. `None` for anything else -- the third lock
/// behind the two statements above.
pub async fn describe(
    pool: &PgPool,
    inventory_id: Uuid,
    id: Uuid,
) -> AppResult<Option<PlacementBox>> {
    let row = sqlx::query!(
        r#"select id as "id!", name as "name!", number
             from items_view
            where inventory_id = $1 and id = $2 and deleted_at is null"#,
        inventory_id,
        id
    )
    .fetch_optional(pool)
    .await?;
    let Some(row) = row else {
        return Ok(None);
    };
    let mut paths = retrieve::paths_for(pool, inventory_id, &[row.id]).await?;
    Ok(Some(PlacementBox {
        id: row.id,
        name: row.name,
        number: row.number,
        path: paths.remove(&row.id).unwrap_or_default(),
    }))
}
```

- [ ] **Step 4: Prepare the offline queries and bring them back**

```bash
git add api/src/items/placement.rs && git commit -m "feat(api): the placement statements, scoped" && git push
w0-build feat/placement-api 'cd api && export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place && sqlx migrate run && cargo sqlx prepare -- --all-targets && cd .. && git add -N api/.sqlx && git diff api/.sqlx > /tmp/place-sqlx.diff; git diff --stat api/.sqlx; echo "EXIT=$?"'
scp w0:/tmp/place-sqlx.diff /tmp/place-sqlx.diff && git apply /tmp/place-sqlx.diff && rm /tmp/place-sqlx.diff
```

Expected `EXIT=0` and three new `api/.sqlx/query-*.json` files.

- [ ] **Step 5: Watch it pass**

```bash
git add api/.sqlx && git commit -m "chore(api): prepare the placement statements" && git push
w0-build feat/placement-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place cargo nextest run --test placement_scope; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 6: The mutations** — MP2, MP3, MP4 and MP5 are must-run and are run in Task 8's batch, with the anchors written there. MP11, MP12 and MP14 are not run; each breaks the assertion its test's comment names.

---

## Task 6: The route for real — the handler, `App::with_embeddings`, end to end

**Files:**
- Create: `api/tests/placement.rs`
- Modify: `api/src/items/placement.rs`, `api/tests/common/mod.rs`

**Interfaces:**

```rust
pub async fn suggest(state: &AppState, inventory_id: Uuid, req: &PlacementRequest) -> AppResult<Option<Placement>>;
// api/tests/common/mod.rs
impl App { pub fn with_embeddings(pool: PgPool) -> (App, Arc<FakeEmbedder>) }   // embeddings on, NO provider
```

- [ ] **Step 1: The test helper**

In `api/tests/common/mod.rs`, after `with_ai_and_embeddings_config`:

```rust
    /// Embeddings on (fake), and NO provider: the server placement (#374) must work on, because
    /// nothing about it is an AI action. `App::new` is the other half -- no provider and no
    /// embeddings, the word path.
    pub fn with_embeddings(pool: PgPool) -> (App, Arc<FakeEmbedder>) {
        let config = Config::for_tests();
        let embedder = Arc::new(FakeEmbedder::new());
        let app_pool = app_pool(&pool, &config);
        let embeddings = Embeddings::new(app_pool.clone(), embedder.clone() as Arc<dyn Embedder>);
        let state = AppState::with_parts(app_pool, config, None, None, Some(embeddings));
        let app = App {
            router: router(state.clone()),
            state,
            mail: None,
            ai: None,
        };
        (app, embedder)
    }
```

- [ ] **Step 2: The failing test**

Create `api/tests/placement.rs`:

```rust
//! `POST /inventories/{inv}/placement` end to end: the three rules, the two paths, no provider,
//! nothing written.
//!
//! The fake embedder is a bag of hashed words: "HDMI cable" against "HDMI cable" is a similarity
//! of 1, against "Cables" or "Spoon" 0. That is all these tests need of it.

mod common;

use common::*;
use http::StatusCode;
use serde_json::{Value, json};
use sqlx::PgPool;
use uuid::Uuid;

fn path(inv: Uuid) -> String {
    format!("/inventories/{inv}/placement")
}

/// Garage holds Cables, which holds three HDMI cables; Kitchen, created last, holds a spoon.
async fn household(app: &App, s: &Session) -> (Uuid, Uuid, Uuid) {
    let inv = s.inventory_id;
    let garage = create_item(app, s, inv, json!({ "name": "Garage" })).await;
    let cables = create_item(app, s, inv, json!({ "name": "Cables", "parent_id": garage })).await;
    for _ in 0..3 {
        create_item(app, s, inv, json!({ "name": "HDMI cable", "parent_id": cables })).await;
    }
    let kitchen = create_item(app, s, inv, json!({ "name": "Kitchen" })).await;
    create_item(app, s, inv, json!({ "name": "Spoon", "parent_id": kitchen })).await;
    (garage, cables, kitchen)
}

async fn ask(app: &App, s: &Session, body: Value) -> Value {
    app.post(&path(s.inventory_id), &s.token, body)
        .await
        .expect(StatusCode::OK)
        .json()
}

async fn count(pool: &PgPool, table: &str) -> i64 {
    sqlx::query_scalar(&format!("select count(*) from {table}"))
        .fetch_one(pool)
        .await
        .unwrap()
}

/// The owner's cables, on a server with embeddings and no provider at all.
/// Mutation (MP7, MUST-RUN): `let _ = state.ai().ok_or(AppError::AiDisabled)?;` first in the
/// handler -> 503 where 200 was expected, at `expect(StatusCode::OK)`. Nothing else on this
/// route consults the provider, so nothing else could make a provider-less server refuse.
#[sqlx::test]
async fn the_box_its_likes_live_in_is_offered_with_no_provider(pool: PgPool) {
    let (app, _) = App::with_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let (garage, cables, _) = household(&app, &s).await;
    app.settle_embeddings().await;

    let got = ask(&app, &s, json!({ "name": "HDMI cable" })).await;
    let s_ = &got["suggestion"];
    assert_eq!(s_["rule"], json!("likes"));
    assert_eq!(s_["place"]["id"], json!(cables));
    assert_eq!(s_["place"]["name"], json!("Cables"));
    assert_eq!(s_["place"]["path"], json!([{ "id": garage, "name": "Garage" }]));
    assert_eq!((s_["likes"].clone(), s_["of"].clone()), (json!(3), json!(3)));
    assert_eq!(count(&pool, "ai_usage").await, 0, "a placement was billed");
}

/// `TALDRO_EMBEDDINGS=off` and no provider: the word search's neighbours vote.
/// Mutation (MP6, MUST-RUN): `None => (Vec::new(), FindMatch::Words),` in `neighbours` -> no
/// likes, the newest box (Kitchen) answers, and `rule` is "newest" where "likes" was expected.
/// Nothing else yields "likes" here: the meaning path does not exist on this server.
#[sqlx::test]
async fn without_embeddings_the_word_neighbours_vote(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let (_, cables, _) = household(&app, &s).await;

    let got = ask(&app, &s, json!({ "name": "HDMI cable" })).await;
    assert_eq!(got["suggestion"]["rule"], json!("likes"));
    assert_eq!(got["suggestion"]["place"]["id"], json!(cables));
}

/// Nothing alike: the box created most recently.
#[sqlx::test]
async fn nothing_alike_falls_back_to_the_newest_box(pool: PgPool) {
    let (app, _) = App::with_embeddings(pool);
    let s = bootstrap(&app).await;
    let (_, _, kitchen) = household(&app, &s).await;
    app.settle_embeddings().await;

    let got = ask(&app, &s, json!({ "name": "Bicycle pump" })).await;
    assert_eq!(
        got["suggestion"],
        json!({ "rule": "newest", "place": { "id": kitchen, "name": "Kitchen",
                "number": got["suggestion"]["place"]["number"], "path": [] },
                "likes": 0, "of": 0 })
    );
}

/// Loose likes: the top level, with no box.
#[sqlx::test]
async fn the_top_level_can_be_where_the_likes_live(pool: PgPool) {
    let (app, _) = App::with_embeddings(pool);
    let s = bootstrap(&app).await;
    household(&app, &s).await;
    for _ in 0..3 {
        create_item(&app, &s, s.inventory_id, json!({ "name": "Torch" })).await;
    }
    app.settle_embeddings().await;

    let got = ask(&app, &s, json!({ "name": "Torch" })).await;
    assert_eq!(got["suggestion"]["rule"], json!("top"));
    assert!(got["suggestion"]["place"].is_null());
    assert_eq!(got["suggestion"]["likes"], json!(3));
}

/// A new inventory with no box: nothing to suggest, and the form keeps the top level.
#[sqlx::test]
async fn an_inventory_without_boxes_gets_nothing(pool: PgPool) {
    let (app, _) = App::with_embeddings(pool);
    let s = bootstrap(&app).await;
    create_item(&app, &s, s.inventory_id, json!({ "name": "Torch" })).await;
    app.settle_embeddings().await;

    assert_eq!(ask(&app, &s, json!({ "name": "Bicycle pump" })).await, json!({ "suggestion": null }));
}

/// Embeddings on, but the backfill has not reached these items yet: the newest box, not an error.
#[sqlx::test]
async fn before_anything_is_embedded_the_newest_box_answers(pool: PgPool) {
    let (app, _) = App::with_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let (_, _, kitchen) = household(&app, &s).await;
    app.settle_embeddings().await;
    sqlx::query("delete from item_embeddings").execute(&pool).await.unwrap();

    let got = ask(&app, &s, json!({ "name": "HDMI cable" })).await;
    assert_eq!(got["suggestion"]["rule"], json!("newest"));
    assert_eq!(got["suggestion"]["place"]["id"], json!(kitchen));
}

/// Asking is a read. Mutation (MP13): structural -- the module has no write statement to
/// remove; this is the net for the day somebody adds one.
#[sqlx::test]
async fn asking_writes_nothing(pool: PgPool) {
    let (app, _) = App::with_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    household(&app, &s).await;
    app.settle_embeddings().await;
    let snapshot = || async {
        let items: (i64, Option<String>) = sqlx::query_as(
            "select count(*), max(updated_at)::text from items",
        )
        .fetch_one(&pool)
        .await
        .unwrap();
        (items, count(&pool, "ai_usage").await, count(&pool, "item_embeddings").await)
    };
    let before = snapshot().await;
    for name in ["HDMI cable", "Bicycle pump", ""] {
        ask(&app, &s, json!({ "name": name })).await;
    }
    assert_eq!(snapshot().await, before);
}

/// Empty words skip the likes; NUL and a long description are answered, not a 500.
#[sqlx::test]
async fn empty_and_awkward_words_are_answered(pool: PgPool) {
    let (app, _) = App::with_embeddings(pool);
    let s = bootstrap(&app).await;
    let (_, _, kitchen) = household(&app, &s).await;
    app.settle_embeddings().await;

    let got = ask(&app, &s, json!({ "name": "" })).await;
    assert_eq!(got["suggestion"]["place"]["id"], json!(kitchen));
    ask(
        &app,
        &s,
        json!({ "name": "HDMI\u{0} cable", "description": "x".repeat(5000),
                "properties": { "brand": "Belkin\u{0}" } }),
    )
    .await;
}
```

- [ ] **Step 3: Watch it fail**

```bash
git add api/tests/common/mod.rs api/tests/placement.rs && git commit -m "test(api): placement end to end" && git push
w0-build feat/placement-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place cargo nextest run --test placement; echo "EXIT=$?"'
```

Expected `EXIT=100`: every test gets the `501`.

- [ ] **Step 4: The handler for real**

In `api/src/items/placement.rs`, replace the whole `suggest_placement` function (keep its `#[utoipa::path]` annotation unchanged, `501` included — Decided question 13) with:

```rust
pub async fn suggest_placement(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppJson(req): AppJson<PlacementRequest>,
) -> AppResult<Json<PlacementAnswer>> {
    let suggestion = suggest(&state, m.inventory_id, &req).await?;
    let rule = match &suggestion {
        Some(p) => match p.rule {
            PlacementRule::Likes => "likes",
            PlacementRule::Top => "top",
            PlacementRule::Newest => "newest",
        },
        None => "none",
    };
    // The live mix of rules; no content. How often rule 1 decides is the number that says
    // whether tier two would ever pay for itself (spec, *Tier two is deferred*).
    metrics::counter!("taldro_placements_total", "rule" => rule).increment(1);
    Ok(Json(PlacementAnswer { suggestion }))
}

/// The three rules, in order: the likes, the newest box, nothing.
pub async fn suggest(
    state: &AppState,
    inventory_id: Uuid,
    req: &PlacementRequest,
) -> AppResult<Option<Placement>> {
    let words = crate::ai::find::term(&req.name, &req.description, &req.properties);
    if !words.is_empty() {
        let (neighbours, matched) = neighbours(state, inventory_id, req, &words).await?;
        match vote(&neighbours, matched) {
            Vote::Box { id, likes, of } => {
                if let Some(place) = describe(&state.pool, inventory_id, id).await? {
                    return Ok(Some(Placement {
                        rule: PlacementRule::Likes,
                        place: Some(place),
                        likes,
                        of,
                    }));
                }
            }
            Vote::Top { likes, of } => {
                return Ok(Some(Placement {
                    rule: PlacementRule::Top,
                    place: None,
                    likes,
                    of,
                }));
            }
            Vote::Nothing => {}
        }
    }
    if let Some(id) = newest_box(&state.pool, inventory_id).await? {
        if let Some(place) = describe(&state.pool, inventory_id, id).await? {
            return Ok(Some(Placement {
                rule: PlacementRule::Newest,
                place: Some(place),
                likes: 0,
                of: 0,
            }));
        }
    }
    Ok(None)
}

/// The nearest items and where they are. Meaning when this server has embeddings and the words
/// embed; otherwise the word search over the NAME alone.
async fn neighbours(
    state: &AppState,
    inventory_id: Uuid,
    req: &PlacementRequest,
    words: &str,
) -> AppResult<(Vec<Neighbour>, FindMatch)> {
    let (scored, matched) = match state.embeddings.as_deref() {
        Some(embeddings) => {
            let text = crate::ai::embed::query_text(words);
            let embedder = embeddings.embedder_arc();
            let vector = tokio::task::spawn_blocking(move || embedder.embed_query(&text))
                .await
                .map_err(|e| AppError::Internal(e.into()))?;
            match vector {
                Ok(v) => (
                    retrieve::meaning_scored(&state.pool, inventory_id, &v, NEIGHBOURS).await?,
                    FindMatch::Meaning,
                ),
                // A model that failed on one query is a narrower answer, not a failed request.
                Err(err) => {
                    tracing::warn!(error = %err, "embedding a placement failed; word neighbours only");
                    metrics::counter!("taldro_embedding_failures_total").increment(1);
                    by_words(state, inventory_id, req).await?
                }
            }
        }
        None => by_words(state, inventory_id, req).await?,
    };
    let ids: Vec<Uuid> = scored.iter().map(|(id, _)| *id).collect();
    let places = places(&state.pool, inventory_id, &ids).await?;
    let neighbours = scored
        .into_iter()
        .filter_map(|(id, score)| places.get(&id).map(|parent| Neighbour { score, parent: *parent }))
        .collect();
    Ok((neighbours, matched))
}

/// The word search's best for the name alone. A description's words would match everything
/// that shares an adjective with it.
async fn by_words(
    state: &AppState,
    inventory_id: Uuid,
    req: &PlacementRequest,
) -> AppResult<(Vec<(Uuid, f32)>, FindMatch)> {
    let name = crate::ai::find::term(&req.name, "", &BTreeMap::new());
    if name.is_empty() {
        return Ok((Vec::new(), FindMatch::Words));
    }
    let hits = retrieve::hits(&state.pool, None, inventory_id, &name, NEIGHBOURS as usize).await?;
    Ok((hits.into_iter().map(|h| (h.id, h.score)).collect(), FindMatch::Words))
}
```

The `None =>` arm of `neighbours` is written on one line exactly as above: Task 8's MP6 anchors on `        None => by_words(state, inventory_id, req).await?,`.

- [ ] **Step 5: Watch it pass**

```bash
git add api/src/items/placement.rs && git commit -m "feat(api): where does this belong — the likes, the newest box, nothing" && git push
w0-build feat/placement-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place cargo nextest run --test placement --test placement_contract --test placement_scope --test placement_vote; echo "EXIT=$?"'
```

Expected `EXIT=0`. `placement_contract::an_editor_gets_the_501_until_it_is_implemented` now FAILS — it answered 200. Replace that test with:

```rust
/// The window is closed: an editor gets an answer. The `501` stays in the document until P5
/// (Decided question 13); this is the test that says it is unreachable.
#[sqlx::test]
async fn the_501_window_is_closed(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let got = app
        .post(&path(s.inventory_id), &s.token, body())
        .await
        .expect(StatusCode::OK)
        .json();
    assert!(got.as_object().expect("an object").contains_key("suggestion"));
}
```

and rerun the same command: `EXIT=0`. Commit: `git add api/tests/placement_contract.rs && git commit -m "test(api): the placement 501 window is closed" && git push`.

---

## Task 7: The calibration — leave one out, with the real model

**Files:**
- Create: `api/tests/placement_calibrate.rs`
- Modify: `api/src/items/placement.rs` (`NEIGHBOUR_FLOOR` and its comment)

- [ ] **Step 1: The measurement**

Create `api/tests/placement_calibrate.rs`:

```rust
//! Leave one out (#374, the evaluation set): every item's place is the person's final choice,
//! so hide each one, vote with the rest, and compare. `#[ignore]`d -- it loads the real 467 MB
//! model, which lives in the image and in `api/models/`, never in CI:
//!
//! ```bash
//! bash scripts/fetch-embedding-model.sh
//! TALDRO_CALIBRATION_MODEL_DIR=api/models/multilingual-e5-small \
//!   cargo nextest run --test placement_calibrate --run-ignored all --no-capture
//! ```
//!
//! German, like staging's smoke inventory; the English rows measure the one-language limit.

use std::collections::BTreeMap;

use taldro::ai::embed::bert::{BertEmbedder, MODEL_ID};
use taldro::ai::embed::{Embedder, passage_text, query_text};
use taldro::ai::find::{FindMatch, term};
use taldro::items::placement::{NEIGHBOURS, Neighbour, Vote, vote_with};
use uuid::Uuid;

const BOXES: &[(&str, &[&str])] = &[
    ("Kiste 12 – Videokabel", &["HDMI-Kabel 2 m", "HDMI-Kabel 5 m", "DisplayPort-Kabel", "VGA-Kabel", "Mini-HDMI-Adapter", "USB-C-auf-HDMI-Adapter"]),
    ("Kiste 3 – Batterien", &["AA-Batterien", "AAA-Batterien", "9-Volt-Block", "Knopfzellen CR2032", "Akku-Ladegerät"]),
    ("Werkzeugkoffer", &["Hammer", "Schraubendreher-Satz", "Kombizange", "Maßband", "Wasserwaage", "Inbusschlüssel"]),
    ("Küchenschublade", &["Dosenöffner", "Korkenzieher", "Schneebesen", "Kartoffelschäler", "Pfannenwender"]),
    ("Erste-Hilfe-Kasten", &["Pflaster", "Mullbinde", "Desinfektionsspray", "Fieberthermometer", "Verbandschere"]),
    ("Weihnachtskiste", &["Lichterkette", "Christbaumkugeln", "Weihnachtsstern", "Adventskerzen"]),
];
const LOOSE: &[&str] = &["Staubsauger", "Bügeleisen", "Trittleiter", "Laserdrucker", "Wäscheständer"];
const ENGLISH: &[(&str, &str)] = &[
    ("HDMI cable", "Kiste 12 – Videokabel"),
    ("AA batteries", "Kiste 3 – Batterien"),
    ("claw hammer", "Werkzeugkoffer"),
    ("can opener", "Küchenschublade"),
    ("sticking plasters", "Erste-Hilfe-Kasten"),
    ("fairy lights", "Weihnachtskiste"),
];

fn cosine(a: &[f32], b: &[f32]) -> f32 {
    a.iter().zip(b).map(|(x, y)| x * y).sum()
}

enum Judged {
    Right,
    Wrong,
    Abstained,
}

fn judge(v: Vote, truth: Option<Uuid>) -> Judged {
    match v {
        Vote::Nothing => Judged::Abstained,
        Vote::Box { id, .. } if Some(id) == truth => Judged::Right,
        Vote::Top { .. } if truth.is_none() => Judged::Right,
        _ => Judged::Wrong,
    }
}

#[test]
#[ignore = "loads the real 467 MB model: run by hand when recalibrating"]
fn leave_one_out() {
    let dir = std::env::var("TALDRO_CALIBRATION_MODEL_DIR")
        .expect("TALDRO_CALIBRATION_MODEL_DIR: config.json, tokenizer.json, model.safetensors");
    let embedder = BertEmbedder::load(std::path::Path::new(&dir)).expect("the model loads");
    let box_id = |i: usize| Uuid::from_u128(i as u128 + 1);

    let mut items: Vec<(&str, Option<Uuid>)> = Vec::new();
    for (i, (_, things)) in BOXES.iter().enumerate() {
        for t in things.iter() {
            items.push((*t, Some(box_id(i))));
        }
    }
    for t in LOOSE.iter() {
        items.push((*t, None));
    }
    let passages: Vec<String> = items
        .iter()
        .map(|(name, _)| passage_text(name, "", &[], &BTreeMap::new()))
        .collect();
    let vectors = embedder.embed_passages(&passages).expect("the passages");
    let query = |words: &str| {
        embedder
            .embed_query(&query_text(&term(words, "", &BTreeMap::new())))
            .expect("the query")
    };
    let neighbours = |q: &[f32], skip: Option<usize>| -> Vec<Neighbour> {
        let mut scored: Vec<(usize, f32)> = vectors
            .iter()
            .enumerate()
            .filter(|(j, _)| Some(*j) != skip)
            .map(|(j, v)| (j, cosine(v, q)))
            .collect();
        scored.sort_by(|a, b| b.1.total_cmp(&a.1).then(a.0.cmp(&b.0)));
        scored
            .into_iter()
            .take(NEIGHBOURS as usize)
            .map(|(j, score)| Neighbour { score, parent: items[j].1 })
            .collect()
    };
    let german: Vec<(Vec<f32>, Option<Uuid>, usize)> = items
        .iter()
        .enumerate()
        .map(|(k, (name, truth))| (query(name), *truth, k))
        .collect();
    let english: Vec<(Vec<f32>, Option<Uuid>)> = ENGLISH
        .iter()
        .map(|(name, b)| {
            let i = BOXES.iter().position(|(n, _)| n == b).expect("a fixture box");
            (query(name), Some(box_id(i)))
        })
        .collect();

    println!("model {MODEL_ID}; {} German items, {} English", german.len(), english.len());
    println!("floor  de_right de_wrong de_none  en_right en_wrong en_none");
    for step in 0..=12 {
        let floor = 0.80 + step as f32 * 0.01;
        let mut de = [0u32; 3];
        for (q, truth, k) in &german {
            let v = vote_with(&neighbours(q, Some(*k)), FindMatch::Meaning, floor);
            de[match judge(v, *truth) { Judged::Right => 0, Judged::Wrong => 1, Judged::Abstained => 2 }] += 1;
        }
        let mut en = [0u32; 3];
        for (q, truth) in &english {
            let v = vote_with(&neighbours(q, None), FindMatch::Meaning, floor);
            en[match judge(v, *truth) { Judged::Right => 0, Judged::Wrong => 1, Judged::Abstained => 2 }] += 1;
        }
        println!(
            "{floor:.2}  {:>8} {:>8} {:>7}  {:>8} {:>8} {:>7}",
            de[0], de[1], de[2], en[0], en[1], en[2]
        );
    }
}
```

- [ ] **Step 2: Run it on the build host**

```bash
git add api/tests/placement_calibrate.rs && git commit -m "test(api): the placement calibration, leave one out" && git push
w0-build feat/placement-api 'bash scripts/fetch-embedding-model.sh && cd api && TALDRO_CALIBRATION_MODEL_DIR=models/multilingual-e5-small cargo nextest run --test placement_calibrate --run-ignored all --no-capture; echo "EXIT=$?"'
```

Expected `EXIT=0` and a thirteen-row table, `0.80` to `0.92`.

- [ ] **Step 3: Choose the floor by the rule, not by taste**

`NEIGHBOUR_FLOOR` = the **lowest** floor in the table whose `de_wrong + en_wrong` is **at most 1**. Wrong is the error that costs trust (a confident box that is not it); abstaining costs a tap and hands over to the newest box. If no row qualifies, `0.92`, and the PR body says the fixture could not be satisfied. Edit the constant and replace its doc comment's "PROVISIONAL" sentence with the measured row, for example:

```rust
/// Below this cosine similarity a neighbour is not a like. Measured 2026-09-2x by
/// `api/tests/placement_calibrate.rs` (leave one out, 36 German items in six boxes, six English
/// names): at <floor>, <r> right, <w> wrong, <n> abstained in German; <er>/<ew>/<en> in English.
/// The lowest floor with at most one wrong answer. Belongs to `MODEL_ID` and to nothing else.
```

with the real numbers in place of the angle brackets. The whole table goes into the PR body. `placement_vote` uses `NEIGHBOUR_FLOOR` symbolically and scores of 0.96 and above, so it stays green for any floor up to 0.92.

- [ ] **Step 4: Commit**

```bash
git add api/src/items/placement.rs && git commit -m "feat(api): the placement floor, measured" && git push
w0-build feat/placement-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place cargo nextest run --test placement_vote --test placement; echo "EXIT=$?"'
```

Expected `EXIT=0`.

---

## Task 8: PR P2 — six must-run mutations, the whole gate, staging, the merge

**Files:**
- Create: `scripts/mut-place-api.sh`

- [ ] **Step 1: The batch script**

```bash
#!/usr/bin/env bash
# Batched must-run mutations for PR P2 -- placement, the API (issue #374, plan
# docs/superpowers/plans/2026-09-25-where-does-this-belong.md, task 8).
#
#   w0-build feat/placement-api 'export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place; bash scripts/mut-place-api.sh; echo "EXIT=$?"'
#
# python3 for the substitutions: the anchors contain `$1`, which perl would read as a capture.
# The SQL mutations keep `$1` referenced as `$1::uuid is not null`: a parameter no clause uses
# cannot be typed, the statement would not prepare, the build would fail -- and a build failure
# reads as RED for the wrong reason.
set -uo pipefail
cd "$(dirname "$0")/.."

PLACE=api/src/items/placement.rs
BAK=$(mktemp -d)
trap 'cp "$BAK/placement.rs" "$PLACE"; rm -rf "$BAK"' EXIT
cp "$PLACE" "$BAK/placement.rs"
fail=0

swap() {
  python3 - "$1" "$2" "$3" <<'PY'
import sys
path, old, new = sys.argv[1], sys.argv[2], sys.argv[3]
s = open(path).read()
if s.count(old) != 1:
    print(f"ANCHOR NOT FOUND ({s.count(old)} matches) in {path}", file=sys.stderr)
    sys.exit(1)
open(path, "w").write(s.replace(old, new))
PY
}

# Compiles first, so a mutation that does not build is reported as such and not as RED.
run_api() {
  if ! (cd api && cargo nextest run --no-run --test "$1" >/dev/null 2>&1); then
    echo "DID NOT BUILD (BAD)"; fail=1; return
  fi
  if (cd api && cargo nextest run --test "$1" -E "test($2)" >/dev/null 2>&1); then
    echo "GREEN (BAD)"; fail=1
  else
    echo "RED (good)"
  fi
}

mutate() { # mutate <label> <old> <new> <test file> <test name>
  echo -n "$1: "
  if swap "$PLACE" "$2" "$3"; then run_api "$4" "$5"; else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
  cp "$BAK/placement.rs" "$PLACE"
}

# MP2 -- the newest box is this inventory's. BOTH predicates: the composite FK makes either one
# sufficient (placement_scope's comment). Breaks the_newest_box_is_this_inventorys (B's box).
mutate "MP2 newest_box unscoped" \
'            where c.inventory_id = $1
              and b.inventory_id = $1
              and c.deleted_at is null' \
'            where $1::uuid is not null
              and c.deleted_at is null' \
  placement_scope the_newest_box_is_this_inventorys

# MP3 -- a neighbour of another inventory never votes. The only inventory predicate in `places`.
mutate "MP3 places unscoped" \
'            where i.inventory_id = $1
              and i.id = any($2)' \
'            where $1::uuid is not null
              and i.id = any($2)' \
  placement_scope a_neighbour_of_another_inventory_never_votes

# MP4 -- a neighbour in a trashed box never votes. The only look at the PARENT's trash state.
mutate "MP4 trashed parent votes" \
'              and (i.parent_id is null or p.deleted_at is null)
' \
'' \
  placement_scope a_neighbour_in_a_trashed_box_never_votes

# MP5 -- a trashed box is never the newest. `c.deleted_at` is the child's, and it is live.
mutate "MP5 trashed box is newest" \
'              and b.deleted_at is null
' \
'' \
  placement_scope a_trashed_box_is_never_the_newest

# MP6 -- without embeddings the word neighbours still vote. Breaks
# without_embeddings_the_word_neighbours_vote: "newest" where "likes" was expected.
mutate "MP6 no embeddings, no likes" \
'        None => by_words(state, inventory_id, req).await?,' \
'        None => (Vec::new(), FindMatch::Words),' \
  placement without_embeddings_the_word_neighbours_vote

# MP7 -- no provider is needed. Breaks the_box_its_likes_live_in_is_offered_with_no_provider
# (503 where 200 was expected).
mutate "MP7 a provider is required" \
'    let suggestion = suggest(&state, m.inventory_id, &req).await?;' \
'    let _ = state.ai().ok_or(AppError::AiDisabled)?;
    let suggestion = suggest(&state, m.inventory_id, &req).await?;' \
  placement the_box_its_likes_live_in_is_offered_with_no_provider

exit $fail
```

- [ ] **Step 2: Run the batch**

```bash
chmod +x scripts/mut-place-api.sh
git add scripts/mut-place-api.sh && git commit -m "test(api): placement's must-run mutations" && git push
w0-build feat/placement-api 'export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place; bash scripts/mut-place-api.sh; echo "EXIT=$?"'
```

Expected six lines ending `RED (good)` and `EXIT=0`. A `GREEN (BAD)` or `DID NOT BUILD (BAD)` is fixed in the test or the anchor, never by dropping the mutation.

- [ ] **Step 3: The whole API gate**

```bash
w0-build feat/placement-api 'mise run api:lint && mise run api:openapi:check && cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place cargo sqlx prepare --check -- --all-targets && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place cargo nextest run; echo "EXIT=$?"'
```

Expected `EXIT=0`. `mise run api:openapi:check` passes unchanged: this PR changes no DTO and no annotation.

- [ ] **Step 4: Open the PR**

```bash
gh pr create --base main --head feat/placement-api \
  --title "feat(api): where does this belong — the box a new item's likes live in" \
  --body "Issue #374, plan PR P2. The vote on find's words, the three scoped statements, the handler (no provider, no ledger). Calibration table: <paste Task 7's table and the chosen floor>. Must-run: MP2 MP3 MP4 MP5 MP6 MP7 RED. Not run: MP8 MP9 MP10 MP11 MP12 MP13 MP14.

🤖 Generated with [Claude Code](https://claude.com/claude-code)"
```

- [ ] **Step 5: Watch, check the scope, merge**

```bash
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
```

Expected paths and no others: `api/src/ai/find.rs`, `api/src/items/placement.rs`, `api/.sqlx/query-*.json` (three new), `api/tests/common/mod.rs`, `api/tests/placement.rs`, `api/tests/placement_scope.rs`, `api/tests/placement_vote.rs`, `api/tests/placement_calibrate.rs`, `api/tests/placement_contract.rs`, `scripts/mut-place-api.sh`. **No `api/openapi.json`, no migration, nothing under `ui/` or `app/`.**

```bash
gh pr merge --squash <url>
```

- [ ] **Step 6: Verify on staging**

Wait for the `sha-*` image of the merge commit to roll out (the Release run of that sha, then ArgoCD). Then, with the staging owner's credentials from `.env.e2e`:

```bash
TOKEN=$(curl -fsS -X POST https://staging.api.taldro.com/api/v1/auth/login -H 'content-type: application/json' \
  -d "{\"email\":\"$TALDRO_E2E_OWNER_EMAIL\",\"password\":\"$TALDRO_E2E_OWNER_PASSWORD\",\"token_name\":\"placement-check\"}" | jq -r .token)
curl -fsS -X POST https://staging.api.taldro.com/api/v1/inventories/01a0bb07-9bbe-7683-a56c-059543267492/placement \
  -H "authorization: Bearer $TOKEN" -H 'content-type: application/json' -d '{"name":"Akkuschrauber"}'; echo " EXIT=$?"
```

Expected `EXIT=0` and a JSON `suggestion` (any rule). Record the answer in the PR as a comment. Revoke the token afterwards (`DELETE /me/tokens/{id}`, id from `GET /me/tokens`).

- [ ] **Step 7: Clean up**

```bash
cd ~/Sync/code/taldro && git worktree remove .claude/worktrees/place-api && git branch -D feat/placement-api
```

---
## Task 9: Web — THE wording table, the types, the key, the default handler, the fixtures

**Files:**
- Create: `ui/web/src/routes/items/placeCopy.ts`, `ui/web/src/routes/items/placeCopy.test.ts`
- Modify: `ui/web/src/api/types.ts`, `ui/web/src/api/queryKeys.ts`, `ui/web/test/handlers.ts`, `ui/web/test/fixtures.ts`
- Branch: `feat/ui-placement` (from `origin/main` after P1 merged)

**Interfaces:**

```ts
// placeCopy.ts
export const PLACE_LABEL, PLACE_TOP, PLACE_CHANGE, PLACE_NEWEST, PLACE_PICK_TITLE, PLACE_PICK_SEARCH, PLACE_PICK_CONFIRM: string
export function placeLikes(likes: number, of: number): string
export function placeTopLikes(likes: number, of: number): string
export function placePath(path: readonly PathEntry[]): string
export function placeReason(s: Placement): string
export const PLACE_WORDS: readonly string[]
// types.ts
export type PlacementRequest, PlacementAnswer, Placement, PlacementBox, PlacementRule
// queryKeys.ts
qk.placement(inv: string, words: string): readonly ['placement', string, string]
// test/fixtures.ts
export function placementBox(over?: Partial<PlacementBox>): PlacementBox
export function placementAnswer(over?: Partial<Placement>): PlacementAnswer
```

- [ ] **Step 1: Cut the branch**

```bash
cd ~/Sync/code/taldro && git fetch origin main
git worktree add .claude/worktrees/ui-place -b feat/ui-placement origin/main
cd .claude/worktrees/ui-place && grep -c PlacementAnswer ui/web/src/api/schema.d.ts    # > 0: P1 is in
git push -u origin feat/ui-placement
```

- [ ] **Step 2: The failing test**

Create `ui/web/src/routes/items/placeCopy.test.ts`:

```ts
import { describe, expect, it } from 'vitest'

import {
  PLACE_CHANGE,
  PLACE_LABEL,
  PLACE_NEWEST,
  PLACE_PICK_CONFIRM,
  PLACE_PICK_SEARCH,
  PLACE_PICK_TITLE,
  PLACE_TOP,
  PLACE_WORDS,
  placeLikes,
  placePath,
  placeReason,
  placeTopLikes,
} from './placeCopy'

describe('placeCopy — THE table of #374', () => {
  it('says exactly what the plan’s Exact copy table says', () => {
    expect(PLACE_LABEL).toBe('Goes in')
    expect(PLACE_TOP).toBe('Top level')
    expect(PLACE_CHANGE).toBe('Change')
    expect(PLACE_NEWEST).toBe('The newest box in this inventory')
    expect(PLACE_PICK_TITLE).toBe('Where does it go?')
    expect(PLACE_PICK_SEARCH).toBe('Search for the destination')
    expect(PLACE_PICK_CONFIRM).toBe('Put it here')
  })

  it('counts the likes, and says All when every one of them agrees', () => {
    expect(placeLikes(7, 8)).toBe('7 of the 8 things most like this are in it')
    expect(placeLikes(3, 3)).toBe('All 3 things most like this are in it')
    expect(placeTopLikes(2, 3)).toBe('2 of the 3 things most like this are not in a box')
    expect(placeTopLikes(4, 4)).toBe('All 4 things most like this are not in a box')
  })

  it('names the rule that chose the place', () => {
    const box = { id: 'b', name: 'Video cables', number: null, path: [] }
    expect(placeReason({ rule: 'likes', place: box, likes: 7, of: 8 })).toBe(placeLikes(7, 8))
    expect(placeReason({ rule: 'top', place: null, likes: 2, of: 3 })).toBe(placeTopLikes(2, 3))
    expect(placeReason({ rule: 'newest', place: box, likes: 0, of: 0 })).toBe(PLACE_NEWEST)
  })

  it('joins a path root first', () => {
    expect(placePath([])).toBe('')
    expect(
      placePath([
        { id: 'g', name: 'Garage' },
        { id: 's', name: 'Shelf 2' },
      ]),
    ).toBe('Garage › Shelf 2')
  })

  /**
   * The naming rule of 2026-09-22: "AI" is for controls that spend. A placement spends nothing.
   * Mutation (MW4): `PLACE_LABEL = 'AI: goes in'` -> this fails naming it.
   */
  it('nothing about placement says AI', () => {
    for (const words of PLACE_WORDS) expect(words).not.toMatch(/\bAI\b/)
    expect(PLACE_WORDS).toContain(PLACE_LABEL)
  })
})
```

- [ ] **Step 3: Watch it fail**

```bash
git add ui/web/src/routes/items/placeCopy.test.ts && git commit -m "test(ui): the placement wording table" && git push
w0-build feat/ui-placement 'cd ui/web && npm ci && npm run test -- src/routes/items/placeCopy.test.ts; echo "EXIT=$?"'
```

Expected `EXIT=1`: `./placeCopy` cannot be resolved.

- [ ] **Step 4: The types and the key**

In `ui/web/src/api/types.ts`, after `export type PathEntry = S['PathEntry']`:

```ts
export type PlacementRequest = S['PlacementRequest']
export type PlacementAnswer = S['PlacementAnswer']
export type Placement = S['Placement']
export type PlacementBox = S['PlacementBox']
export type PlacementRule = S['PlacementRule']
```

In `ui/web/src/api/queryKeys.ts`, after the `search` entry:

```ts
  /**
   * Where a new item with these words would go (#374). `words` is the request body as JSON: the
   * answer is about words nobody has saved, so it is inventory-scoped and never invalidated -- it
   * goes stale with the words, not with the data.
   */
  placement: (inv: string, words: string) => ['placement', inv, words] as const,
```

- [ ] **Step 5: The table**

Create `ui/web/src/routes/items/placeCopy.ts`:

```ts
/**
 * THE wording table of "where does this belong?" (#374), for BOTH clients. Android's `PlaceCopy`
 * (`app/shared/src/commonMain/kotlin/com/taldro/app/vm/Placement.kt`) maps onto these ids one to
 * one and writes nothing of its own; `PlaceCopyMappingTest.kt` asserts it.
 *
 * Nothing here says "AI": a placement calls no provider and spends nothing, and the naming rule
 * of 2026-09-22 keeps "AI" for the controls that do.
 */
import type { PathEntry, Placement } from '@/api/types'

/** `place.label` — the row's name. */
export const PLACE_LABEL = 'Goes in'
/** `place.top` — the place that is no box. The same words as the picker's own row. */
export const PLACE_TOP = 'Top level'
/** `place.change` */
export const PLACE_CHANGE = 'Change'
/** `place.newest` — the reason under a place chosen by rule 3. */
export const PLACE_NEWEST = 'The newest box in this inventory'
/** `place.pickTitle` */
export const PLACE_PICK_TITLE = 'Where does it go?'
/** `place.pickSearch` — the literal `ItemPicker` already renders, recorded so Android says it too. */
export const PLACE_PICK_SEARCH = 'Search for the destination'
/** `place.pickConfirm` — `ItemPicker` appends ` — <name>` once something is picked. */
export const PLACE_PICK_CONFIRM = 'Put it here'

/** `place.likes` */
export function placeLikes(likes: number, of: number): string {
  return likes === of
    ? `All ${of} things most like this are in it`
    : `${likes} of the ${of} things most like this are in it`
}

/** `place.topLikes` */
export function placeTopLikes(likes: number, of: number): string {
  return likes === of
    ? `All ${of} things most like this are not in a box`
    : `${likes} of the ${of} things most like this are not in a box`
}

/** `place.path` — the box's ancestors, root first. */
export function placePath(path: readonly PathEntry[]): string {
  return path.map((p) => p.name).join(' › ')
}

/** The one line under the place: which rule chose it. */
export function placeReason(s: Placement): string {
  switch (s.rule) {
    case 'likes':
      return placeLikes(s.likes, s.of)
    case 'top':
      return placeTopLikes(s.likes, s.of)
    case 'newest':
      return PLACE_NEWEST
  }
}

/** Every sentence this feature can put on screen, for the naming test. */
export const PLACE_WORDS: readonly string[] = [
  PLACE_LABEL,
  PLACE_TOP,
  PLACE_CHANGE,
  PLACE_NEWEST,
  PLACE_PICK_TITLE,
  PLACE_PICK_SEARCH,
  PLACE_PICK_CONFIRM,
  placeLikes(2, 3),
  placeLikes(3, 3),
  placeTopLikes(2, 3),
  placeTopLikes(3, 3),
]
```

- [ ] **Step 6: The default handler and the fixtures**

In `ui/web/test/handlers.ts`, directly after the `http.get(`${base}/inventories/:inv/search`, …)` entry:

```ts
  // #374. Every open New item form asks where the item goes once a name is typed; `null` is "no
  // box in this inventory", which draws Top level -- the form as it was before this feature. A
  // test about the suggestion answers with `placementAnswer()` through `server.use`.
  http.post(`${base}/inventories/:inv/placement`, () => HttpResponse.json({ suggestion: null })),
```

In `ui/web/test/fixtures.ts`, add `Placement`, `PlacementAnswer` and `PlacementBox` to the `import type { … } from '@/api/types'` list, and append:

```ts
/** The owner's cable box, on a shelf in the garage (#374). */
export function placementBox(over: Partial<PlacementBox> = {}): PlacementBox {
  return {
    id: '33333333-3333-7333-8333-000000000077',
    name: 'Video cables',
    number: '000-012',
    path: [{ id: '33333333-3333-7333-8333-000000000076', name: 'Garage' }],
    ...over,
  }
}

/** "7 of the 8 things most like this are in it", unless the test says otherwise. */
export function placementAnswer(over: Partial<Placement> = {}): PlacementAnswer {
  return { suggestion: { rule: 'likes', place: placementBox(), likes: 7, of: 8, ...over } }
}
```

- [ ] **Step 7: Watch it pass**

```bash
git add ui/web/src/routes/items/placeCopy.ts ui/web/src/api/types.ts ui/web/src/api/queryKeys.ts ui/web/test/handlers.ts ui/web/test/fixtures.ts
git commit -m "feat(ui): the placement wording table, types and fixtures" && git push
w0-build feat/ui-placement 'cd ui/web && npm ci && npm run typecheck && npm run test -- src/routes/items/placeCopy.test.ts; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 8: The mutation (MW4) — not must-run.** `export const PLACE_LABEL = 'AI: goes in'` breaks `nothing about placement says AI` (and the first test).

---

## Task 10: Web — the place, as pure state

**Files:**
- Create: `ui/web/src/routes/items/place.ts`, `ui/web/src/routes/items/place.test.ts`

**Interfaces:**

```ts
export interface Place { parentId: string | null; name: string | null; path: readonly PathEntry[];
                         reason: string | null; pinned: boolean; fixed: boolean }
export const MIN_CHARS = 3
export const PLACEMENT_DEBOUNCE_MS = 500
export function initialPlace(parent?: string): Place
export function applySuggestion(p: Place, answer: PlacementAnswer | undefined): Place
export function choose(p: Place, id: string | null, name: string | null): Place
export function placementBody(form: Pick<ItemForm, 'name' | 'description' | 'properties'>): PlacementRequest | null
```

- [ ] **Step 1: The failing test**

Create `ui/web/src/routes/items/place.test.ts`:

```ts
import { describe, expect, it } from 'vitest'

import { placementAnswer, placementBox } from '../../../test/fixtures'
import { applySuggestion, choose, initialPlace, placementBody } from './place'

const PARENT = '33333333-3333-7333-8333-000000000042'

describe('place', () => {
  it('an open form starts at the top level and may be told where to go', () => {
    for (const p of [initialPlace(), initialPlace('root')]) {
      expect(p).toEqual({
        parentId: null,
        name: null,
        path: [],
        reason: null,
        pinned: false,
        fixed: false,
      })
    }
  })

  it('a suggestion fills an open place, with its path and its reason', () => {
    const p = applySuggestion(initialPlace(), placementAnswer())
    expect(p.parentId).toBe(placementBox().id)
    expect(p.name).toBe('Video cables')
    expect(p.path).toEqual(placementBox().path)
    expect(p.reason).toBe('7 of the 8 things most like this are in it')
    expect(p.pinned).toBe(false)
  })

  it('a top-level suggestion names no box', () => {
    const p = applySuggestion(
      initialPlace(),
      placementAnswer({ rule: 'top', place: null, likes: 2, of: 3 }),
    )
    expect(p.parentId).toBeNull()
    expect(p.name).toBeNull()
    expect(p.reason).toBe('2 of the 3 things most like this are not in a box')
  })

  it('no answer, or no box in the inventory, leaves the place as it is', () => {
    const open = initialPlace()
    expect(applySuggestion(open, undefined)).toBe(open)
    expect(applySuggestion(open, { suggestion: null })).toBe(open)
  })

  /**
   * "New item here" inside a box is a choice the person already made.
   * Mutation (MW1, MUST-RUN): `pinned: false` in `initialPlace` for a given parent ->
   * `applySuggestion` fills the box and the parentId assertion fails. `pinned` is the only thing
   * `applySuggestion` reads to decide, and the page asks nothing only because of it.
   */
  it('a place the form opened with is never replaced', () => {
    const given = initialPlace(PARENT)
    expect(given).toMatchObject({ parentId: PARENT, pinned: true, fixed: true })
    expect(applySuggestion(given, placementAnswer()).parentId).toBe(PARENT)
  })

  /**
   * Mutation (MW2, MUST-RUN): `choose` keeps `pinned: p.pinned` -> the later suggestion puts the
   * box back and the first parentId assertion fails. Nothing but `choose` ever pins an open place.
   */
  it('a place picked in the form is never replaced', () => {
    const suggested = applySuggestion(initialPlace(), placementAnswer())
    const top = choose(suggested, null, null)
    expect(applySuggestion(top, placementAnswer()).parentId).toBeNull()
    const shelf = choose(suggested, 'shelf-id', 'Shelf')
    expect(applySuggestion(shelf, placementAnswer())).toMatchObject({
      parentId: 'shelf-id',
      name: 'Shelf',
      reason: null,
      pinned: true,
    })
  })

  it('asks nothing for fewer than three characters, and sends the words as the form holds them', () => {
    expect(placementBody({ name: 'TV', description: '', properties: {} })).toBeNull()
    expect(placementBody({ name: ' ', description: 'ab', properties: {} })).toBeNull()
    expect(
      placementBody({ name: ' HDMI ', description: '2 m ', properties: { brand: 'Belkin' } }),
    ).toEqual({ name: 'HDMI', description: '2 m', properties: { brand: 'Belkin' } })
  })
})
```

- [ ] **Step 2: Watch it fail**

```bash
git add ui/web/src/routes/items/place.test.ts && git commit -m "test(ui): the place state" && git push
w0-build feat/ui-placement 'cd ui/web && npm ci && npm run test -- src/routes/items/place.test.ts; echo "EXIT=$?"'
```

Expected `EXIT=1`: `./place` cannot be resolved.

- [ ] **Step 3: The state**

Create `ui/web/src/routes/items/place.ts`:

```ts
/**
 * Where a new item will be created, and whether anything may still change that (#374).
 *
 * Pure, so the two rules that matter are provable without a page: a place the form OPENED with
 * is never replaced, and a place the person PICKED is never replaced. Both are the one field
 * `pinned`; `applySuggestion` reads nothing else to decide.
 */
import type { ItemForm } from '@/api/patch'
import type { PathEntry, PlacementAnswer, PlacementRequest } from '@/api/types'

import { placeReason } from './placeCopy'

export interface Place {
  /** Where the item will be created. `null` is the top level. */
  parentId: string | null
  /** The box's name for the row; `null` draws Top level. */
  name: string | null
  /** The box's ancestors, root first; only a suggestion carries them. */
  path: readonly PathEntry[]
  /** Why this place, in words; only a suggestion has one. */
  reason: string | null
  /** Given when the form opened, or picked since: no answer replaces it. */
  pinned: boolean
  /** Given when the form opened: the row is not drawn (the title says "New item here"). */
  fixed: boolean
}

/** Fewer words than this and nothing is asked: two letters are not a kind of thing. */
export const MIN_CHARS = 3
/** One settled pause in typing. */
export const PLACEMENT_DEBOUNCE_MS = 500

/** `root` is the top-level list's own New item: the same open form as no parent at all. */
export function initialPlace(parent?: string): Place {
  const open = parent === undefined || parent === 'root'
  return {
    parentId: open ? null : parent,
    name: null,
    path: [],
    reason: null,
    pinned: !open,
    fixed: !open,
  }
}

export function applySuggestion(p: Place, answer: PlacementAnswer | undefined): Place {
  const s = answer?.suggestion
  if (p.pinned || s === undefined || s === null) return p
  const box = s.place ?? null
  return {
    ...p,
    parentId: box === null ? null : box.id,
    name: box === null ? null : box.name,
    path: box === null ? [] : box.path,
    reason: placeReason(s),
  }
}

/** The person's choice from the picker. `id` null is the top level. */
export function choose(p: Place, id: string | null, name: string | null): Place {
  return {
    ...p,
    parentId: id,
    name: id === null ? null : name,
    path: [],
    reason: null,
    pinned: true,
  }
}

export function placementBody(
  form: Pick<ItemForm, 'name' | 'description' | 'properties'>,
): PlacementRequest | null {
  const name = form.name.trim()
  const description = form.description.trim()
  if (`${name} ${description}`.trim().length < MIN_CHARS) return null
  return { name, description, properties: form.properties }
}
```

- [ ] **Step 4: Watch it pass**

```bash
git add ui/web/src/routes/items/place.ts && git commit -m "feat(ui): the place, as pure state" && git push
w0-build feat/ui-placement 'cd ui/web && npm ci && npm run typecheck && npm run test -- src/routes/items/place.test.ts; echo "EXIT=$?"'
```

Expected `EXIT=0`. MW1 and MW2 are run in Task 13's batch.

---

## Task 11: Web — the query, debounced

**Files:**
- Create: `ui/web/src/routes/items/usePlacement.ts`, `ui/web/src/routes/items/usePlacement.test.tsx`

**Interfaces:**

```ts
export function usePlacement(inv: string, body: PlacementRequest | null, enabled: boolean):
  UseQueryResult<PlacementAnswer, ApiError>
```

- [ ] **Step 1: The failing test**

Create `ui/web/src/routes/items/usePlacement.test.tsx`:

```tsx
import { QueryClientProvider } from '@tanstack/react-query'
import { renderHook, waitFor } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'

import { makeQueryClient } from '@/api/client'

import { inventory, placementAnswer } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { server } from '../../../test/server'
import { PLACEMENT_DEBOUNCE_MS } from './place'
import { usePlacement } from './usePlacement'

function wrapper({ children }: { children: ReactNode }) {
  return <QueryClientProvider client={makeQueryClient()}>{children}</QueryClientProvider>
}

const WORDS = { name: 'HDMI cable', description: '', properties: {} }
const settle = () => new Promise((r) => setTimeout(r, PLACEMENT_DEBOUNCE_MS + 400))

describe('usePlacement', () => {
  it('asks once the words have settled, with the words', async () => {
    const bodies: unknown[] = []
    server.use(
      http.post(`${base}/inventories/:inv/placement`, async ({ request }) => {
        bodies.push(await request.json())
        return HttpResponse.json(placementAnswer())
      }),
    )
    const { result } = renderHook(() => usePlacement(inventory.id, WORDS, true), { wrapper })
    await waitFor(() => expect(result.current.data).toEqual(placementAnswer()), { timeout: 3000 })
    expect(bodies).toEqual([WORDS])
  })

  /**
   * A pinned place asks nothing: the page passes `enabled = false` once the place was given or
   * picked. Mutation (MW5): drop `enabled &&` from the query's `enabled` -> one request.
   */
  it('asks nothing while disabled', async () => {
    let asked = 0
    server.use(
      http.post(`${base}/inventories/:inv/placement`, () => {
        asked += 1
        return HttpResponse.json(placementAnswer())
      }),
    )
    renderHook(() => usePlacement(inventory.id, WORDS, false), { wrapper })
    await settle()
    expect(asked).toBe(0)
  })

  it('asks nothing without words', async () => {
    let asked = 0
    server.use(
      http.post(`${base}/inventories/:inv/placement`, () => {
        asked += 1
        return HttpResponse.json(placementAnswer())
      }),
    )
    renderHook(() => usePlacement(inventory.id, null, true), { wrapper })
    await settle()
    expect(asked).toBe(0)
  })
})
```

- [ ] **Step 2: Watch it fail**

```bash
git add ui/web/src/routes/items/usePlacement.test.tsx && git commit -m "test(ui): the placement query" && git push
w0-build feat/ui-placement 'cd ui/web && npm ci && npm run test -- src/routes/items/usePlacement.test.tsx; echo "EXIT=$?"'
```

Expected `EXIT=1`: `./usePlacement` cannot be resolved.

- [ ] **Step 3: The hook**

Create `ui/web/src/routes/items/usePlacement.ts`:

```ts
import { keepPreviousData, useQuery } from '@tanstack/react-query'
import type { UseQueryResult } from '@tanstack/react-query'

import { api, unwrap } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { PlacementAnswer, PlacementRequest } from '@/api/types'
import { useDebounced } from '@/lib/useDebounced'

import { PLACEMENT_DEBOUNCE_MS } from './place'

/**
 * `POST /inventories/{inv}/placement` (#374), once the words have settled.
 *
 * Debounced on the body as JSON, not on the object: a fresh object every render would restart
 * the timer every render and never settle. `keepPreviousData`, so the row does not fall back to
 * Top level for the moment between two answers while somebody types. No retry and no error
 * surface: a failure -- an older server's 404, the contract's 501 -- is simply no suggestion.
 * Not an AI call: nothing here spends, and no counter moves.
 */
export function usePlacement(
  inv: string,
  body: PlacementRequest | null,
  enabled: boolean,
): UseQueryResult<PlacementAnswer, ApiError> {
  const words = body === null ? null : JSON.stringify(body)
  const settled = useDebounced(words, PLACEMENT_DEBOUNCE_MS)
  return useQuery<PlacementAnswer, ApiError>({
    queryKey: qk.placement(inv, settled ?? ''),
    queryFn: () =>
      unwrap(
        api.POST('/api/v1/inventories/{inv}/placement', {
          params: { path: { inv } },
          body: JSON.parse(settled as string) as PlacementRequest,
        }),
      ),
    enabled: enabled && settled !== null,
    placeholderData: keepPreviousData,
    retry: false,
    staleTime: 60_000,
  })
}
```

- [ ] **Step 4: Watch it pass**

```bash
git add ui/web/src/routes/items/usePlacement.ts && git commit -m "feat(ui): the placement query, debounced" && git push
w0-build feat/ui-placement 'cd ui/web && npm ci && npm run typecheck && npm run test -- src/routes/items/usePlacement.test.tsx; echo "EXIT=$?"'
```

Expected `EXIT=0`.

---

## Task 12: Web — the **Goes in** row on New item, and **Put it here** in the picker

**Files:**
- Create: `ui/web/src/routes/items/PlaceField.tsx`
- Modify: `ui/web/src/components/ItemPicker.tsx`, `ui/web/src/routes/items/NewPage.tsx`, `ui/web/src/routes/items/NewPage.test.tsx`

**Interfaces:**

```tsx
export function PlaceField(props: { place: Place; onChange: () => void; disabled: boolean }): JSX.Element
// ItemPicker: confirmLabel?: 'Move here' | 'Attach here' | 'Put it here'
```

- [ ] **Step 1: The failing tests**

In `ui/web/src/routes/items/NewPage.test.tsx`, add to the imports `PLACE_CHANGE`, `PLACE_TOP` from `@/routes/items/placeCopy`, `PLACEMENT_DEBOUNCE_MS` from `@/routes/items/place`, and `placementAnswer`, `placementBox` from the fixtures; then append inside `describe('NewPage', …)`:

```tsx
  const settle = () => new Promise((r) => setTimeout(r, PLACEMENT_DEBOUNCE_MS + 400))

  /**
   * The owner's ruling: the place is pre-filled, and saving without touching it files the item
   * there. Mutation (MW3): submit `form.parentId` instead of `place.parentId` -> no `parent_id`.
   */
  it('files the item where its likes live when nothing was touched', async () => {
    const bodies: unknown[] = []
    server.use(
      postRecorder(bodies),
      http.post(`${base}/inventories/:inv/placement`, () => HttpResponse.json(placementAnswer())),
    )
    await mount(<NewPage />)
    await userEvent.type(screen.getByLabelText(/^name$/i), 'HDMI cable')
    await screen.findByText('Video cables', undefined, { timeout: 3000 })
    expect(screen.getByTestId('new.placeReason')).toHaveTextContent(
      '7 of the 8 things most like this are in it',
    )
    expect(screen.getByTestId('new.place')).toHaveTextContent('Garage')
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))
    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toMatchObject({ name: 'HDMI cable', parent_id: placementBox().id })
  })

  /** The wiring of MW1: opened inside a box, the form draws no row and asks nothing. */
  it('asks nothing when opened inside a box, and keeps that box', async () => {
    const bodies: unknown[] = []
    let asked = 0
    server.use(
      postRecorder(bodies),
      http.post(`${base}/inventories/:inv/placement`, () => {
        asked += 1
        return HttpResponse.json(placementAnswer())
      }),
    )
    await mount(<NewPage parent={PARENT} />)
    expect(screen.queryByTestId('new.place')).toBeNull()
    await userEvent.type(screen.getByLabelText(/^name$/i), 'HDMI cable')
    await settle()
    expect(asked).toBe(0)
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))
    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toMatchObject({ parent_id: PARENT })
  })

  /** The wiring of MW2: after a pick, more typing asks nothing and moves nothing. */
  it('a place picked in the form stays picked', async () => {
    const bodies: unknown[] = []
    let asked = 0
    server.use(
      postRecorder(bodies),
      http.post(`${base}/inventories/:inv/placement`, () => {
        asked += 1
        return HttpResponse.json(placementAnswer())
      }),
    )
    await mount(<NewPage />)
    await userEvent.type(screen.getByLabelText(/^name$/i), 'HDMI')
    await screen.findByText('Video cables', undefined, { timeout: 3000 })
    await userEvent.click(
      within(screen.getByTestId('new.place')).getByRole('button', { name: PLACE_CHANGE }),
    )
    const dialog = await screen.findByRole('dialog')
    await userEvent.click(within(dialog).getByText(PLACE_TOP))
    await userEvent.click(within(dialog).getByRole('button', { name: /^put it here/i }))
    await userEvent.type(screen.getByLabelText(/^name$/i), ' cable')
    await settle()
    expect(asked).toBe(1)
    expect(within(screen.getByTestId('new.place')).getByText(PLACE_TOP)).toBeInTheDocument()
    expect(screen.queryByTestId('new.placeReason')).toBeNull()
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))
    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).not.toHaveProperty('parent_id')
  })
```

- [ ] **Step 2: Watch it fail**

```bash
git add ui/web/src/routes/items/NewPage.test.tsx && git commit -m "test(ui): the Goes in row on New item" && git push
w0-build feat/ui-placement 'cd ui/web && npm ci && npm run test -- src/routes/items/NewPage.test.tsx; echo "EXIT=$?"'
```

Expected `EXIT=1` with two failures: the first and third new tests time out finding `Video cables`. The second passes already — the form sends `PARENT` today and draws no row — and becomes the wiring net for MW1 once the row exists.

- [ ] **Step 3: The picker's third label**

In `ui/web/src/components/ItemPicker.tsx`, change the prop's type and its comment:

```tsx
  /**
   * What the primary says, before the chosen name is appended to it.
   * `BrowseScreen.kt:741` — **Move here** for a move, **Attach here** for a tag; **Put it here**
   * for the place of an item that does not exist yet (#374, `routes/items/placeCopy.ts`).
   */
  confirmLabel?: 'Move here' | 'Attach here' | 'Put it here'
```

- [ ] **Step 4: The row**

Create `ui/web/src/routes/items/PlaceField.tsx`:

```tsx
import { Button, Group, Stack, Text } from '@mantine/core'
import { useId } from 'react'

import type { Place } from './place'
import { PLACE_CHANGE, PLACE_LABEL, PLACE_TOP, placePath } from './placeCopy'

/**
 * **Goes in**: where the new item will be created, why, and the one control that changes it.
 *
 * Not a form control of its own: the value is set by a suggestion or by the picker, and a
 * select over every item of an inventory is the control `ItemPicker` exists to replace. The
 * reason is a polite live region, because it arrives while somebody is still typing.
 */
export function PlaceField({
  place,
  onChange,
  disabled,
}: {
  place: Place
  onChange: () => void
  disabled: boolean
}) {
  const id = useId()
  const path = placePath(place.path)
  return (
    <Stack gap={4} data-testid="new.place">
      <Text size="sm" fw={500} id={`${id}-label`}>
        {PLACE_LABEL}
      </Text>
      <Group justify="space-between" wrap="nowrap" gap="sm">
        <Stack gap={0} aria-labelledby={`${id}-label`} id={`${id}-value`}>
          <Text fw={600}>{place.name ?? PLACE_TOP}</Text>
          {path === '' ? null : (
            <Text size="xs" c="dimmed">
              {path}
            </Text>
          )}
        </Stack>
        <Button
          variant="subtle"
          onClick={onChange}
          disabled={disabled}
          aria-describedby={`${id}-value`}
        >
          {PLACE_CHANGE}
        </Button>
      </Group>
      {place.reason === null ? null : (
        <Text size="sm" c="dimmed" data-testid="new.placeReason" aria-live="polite">
          {place.reason}
        </Text>
      )}
    </Stack>
  )
}
```

- [ ] **Step 5: `NewPage` composes it**

In `ui/web/src/routes/items/NewPage.tsx`:

1. Imports — add `import { ItemPicker } from '@/components/ItemPicker'` beside the other `@/components` imports, and after `import { useCreateItem } from './useItem'`:

```tsx
import { applySuggestion, choose, initialPlace, placementBody } from './place'
import { PLACE_PICK_CONFIRM, PLACE_PICK_TITLE } from './placeCopy'
import { PlaceField } from './PlaceField'
import { usePlacement } from './usePlacement'
```

2. After the line `const counter = aiCounter(mine.data, 'inventory')`:

```tsx
  /**
   * Where the item goes (#374). `chosen` holds what the form opened with or the person picked;
   * `place` is DERIVED from it and the latest answer rather than written by an effect -- a
   * suggestion that arrives is shown on the next render, and React's own lint forbids the
   * effect (`react-hooks/set-state-in-effect`). A pinned `chosen` is returned unchanged by
   * `applySuggestion`, and the query is off for it, so a given or picked place cannot move.
   */
  const [chosen, setChosen] = useState(() => initialPlace(parent))
  const [picking, setPicking] = useState(false)
  const placement = usePlacement(inv, placementBody(form), !chosen.pinned && caps.write)
  const place = applySuggestion(chosen, placement.data)
```

3. In the form's `onSubmit`, replace `create.mutate(buildCreateItem(form), {` with:

```tsx
          create.mutate(buildCreateItem({ ...form, parentId: place.parentId }), {
```

4. First inside `<Section title={SECTION_WHERE}>`, before the quantity `TextInput`'s comment:

```tsx
            {place.fixed ? null : (
              <PlaceField
                place={place}
                onChange={() => setPicking(true)}
                disabled={create.isPending}
              />
            )}
```

5. After the closing `</form>` and before the closing `</Stack>`:

```tsx
      <ItemPicker
        open={picking}
        inv={inv}
        title={PLACE_PICK_TITLE}
        confirmLabel={PLACE_PICK_CONFIRM}
        onPick={(id, picked) => {
          setChosen((c) => choose(c, id, picked?.name ?? null))
          setPicking(false)
        }}
        onCancel={() => setPicking(false)}
      />
```

- [ ] **Step 6: Watch it pass, then format**

```bash
git add ui/web/src/components/ItemPicker.tsx ui/web/src/routes/items/PlaceField.tsx ui/web/src/routes/items/NewPage.tsx
git commit -m "feat(ui): New item says where the item goes, and Change puts it elsewhere" && git push
w0-build feat/ui-placement 'cd ui/web && npm ci && npm run lint && npm run typecheck && npm run test -- src/routes/items; echo "EXIT=$?"'
w0-fmt feat/ui-placement ui/web/src/routes/items ui/web/src/components/ItemPicker.tsx ui/web/test | git apply
```

Expected `EXIT=0`. Commit any formatting as `style(ui): prettier` with the paths `git status --short` names.

- [ ] **Step 7: The mutation (MW3) — not must-run.** Replace `buildCreateItem({ ...form, parentId: place.parentId })` with `buildCreateItem(form)`: `files the item where its likes live when nothing was touched` fails, `parent_id` missing.

---

## Task 13: PR P3 — the must-run batch, the whole gate, the merge

**Files:**
- Create: `scripts/mut-ui-place.sh`

- [ ] **Step 1: The batch script**

```bash
#!/usr/bin/env bash
# Batched must-run mutations for PR P3 -- placement on the web (issue #374, plan
# docs/superpowers/plans/2026-09-25-where-does-this-belong.md, task 13).
#
#   w0-build feat/ui-placement 'cd ui/web && npm ci && cd ../.. && bash scripts/mut-ui-place.sh; echo "EXIT=$?"'
set -uo pipefail
cd "$(dirname "$0")/.."

PLACE=ui/web/src/routes/items/place.ts
BAK=$(mktemp -d)
trap 'cp "$BAK/place.ts" "$PLACE"; rm -rf "$BAK"' EXIT
cp "$PLACE" "$BAK/place.ts"
fail=0

swap() {
  python3 - "$1" "$2" "$3" <<'PY'
import sys
path, old, new = sys.argv[1], sys.argv[2], sys.argv[3]
s = open(path).read()
if s.count(old) != 1:
    print(f"ANCHOR NOT FOUND ({s.count(old)} matches) in {path}", file=sys.stderr)
    sys.exit(1)
open(path, "w").write(s.replace(old, new))
PY
}

run_web() {
  if (cd ui/web && npx vitest run "$1" -t "$2" >/dev/null 2>&1); then
    echo "GREEN (BAD)"; fail=1
  else
    echo "RED (good)"
  fi
}

mutate() { # mutate <label> <old> <new> <test file> <test name>
  echo -n "$1: "
  if swap "$PLACE" "$2" "$3"; then run_web "$4" "$5"; else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
  cp "$BAK/place.ts" "$PLACE"
}

# MW1 -- a place the form opened with is never replaced.
mutate "MW1 a given place is open" '    pinned: !open,' '    pinned: false,' \
  src/routes/items/place.test.ts 'a place the form opened with is never replaced'

# MW2 -- a place picked in the form is never replaced.
mutate "MW2 a pick does not pin" '    pinned: true,' '    pinned: p.pinned,' \
  src/routes/items/place.test.ts 'a place picked in the form is never replaced'

exit $fail
```

- [ ] **Step 2: Run the batch**

```bash
chmod +x scripts/mut-ui-place.sh
git add scripts/mut-ui-place.sh && git commit -m "test(ui): placement's must-run mutations" && git push
w0-build feat/ui-placement 'cd ui/web && npm ci && cd ../.. && bash scripts/mut-ui-place.sh; echo "EXIT=$?"'
```

Expected two lines ending `RED (good)` and `EXIT=0`.

- [ ] **Step 3: The whole web gate**

```bash
w0-build feat/ui-placement 'cd ui/web && npm ci && npm run lint && npm run typecheck && npm run test && npm run build; echo "EXIT=$?"'
```

Expected `EXIT=0`. The rest of the suite is the net for the default handler: every New item test that types a name now also asks where it goes and gets `null`.

- [ ] **Step 4: Open the PR, watch, check the scope, merge**

```bash
gh pr create --base main --head feat/ui-placement \
  --title "feat(ui): New item says where the item goes — the box its likes live in" \
  --body "Issue #374, plan PR P3. THE wording table placeCopy.ts, the pure place, the debounced query, the Goes in row, Put it here in ItemPicker. Must-run: MW1 MW2 RED. Not run: MW3 MW4 MW5.

🤖 Generated with [Claude Code](https://claude.com/claude-code)"
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
```

Expected paths and no others: `ui/web/src/routes/items/{placeCopy.ts,placeCopy.test.ts,place.ts,place.test.ts,usePlacement.ts,usePlacement.test.tsx,PlaceField.tsx,NewPage.tsx,NewPage.test.tsx}`, `ui/web/src/components/ItemPicker.tsx`, `ui/web/src/api/types.ts`, `ui/web/src/api/queryKeys.ts`, `ui/web/test/handlers.ts`, `ui/web/test/fixtures.ts`, `scripts/mut-ui-place.sh`. **No `schema.d.ts`.**

```bash
gh pr merge --squash <url>
cd ~/Sync/code/taldro && git worktree remove .claude/worktrees/ui-place && git branch -D feat/ui-placement
```

---
## Task 14: Android — `PlaceCopy` mapped onto the web's table, the pure state, the repository call

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/vm/Placement.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlaceCopyMappingTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlacementTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/repo/ItemRepository.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/vm/DraftViewModel.kt` (the state's new fields only)
- Branch: `feat/app-placement` (from `origin/main` after P1 **and #373** merged)

**Interfaces:**

```kotlin
// vm/Placement.kt
object PlaceCopy { LABEL; TOP; CHANGE; NEWEST; PICK_TITLE; PICK_SEARCH; PICK_CONFIRM; PICK_CANCEL
                   fun likes(likes: Int, of: Int): String; fun topLikes(likes: Int, of: Int): String
                   fun path(path: List<PathEntry>): String; fun pickConfirm(name: String?): String
                   fun reason(s: Placement): String }
const val PLACE_DEBOUNCE_MS = 500L; const val PLACE_MIN_CHARS = 3
data class PlacePick(val id: String?, val name: String)
data class PlacePickerState(val query: String = "", val rows: List<ItemDto> = emptyList(),
                            val picked: PlacePick? = null, val loading: Boolean = true)
fun placementBody(name: String, description: String, properties: List<DraftProperty>): PlacementRequest?
fun DraftUiState.withSuggestion(s: Placement): DraftUiState
fun DraftUiState.withChosenPlace(pick: PlacePick): DraftUiState
// DraftUiState gains: placeName: String?, placePath: List<PathEntry>, placeReason: String?,
//                     placePinned: Boolean, placeFixed: Boolean, placePicker: PlacePickerState?
// ItemRepository
suspend fun suggestPlacement(body: PlacementRequest): ApiResult<PlacementAnswer>
```

- [ ] **Step 1: Cut the branch and check the preconditions**

```bash
cd ~/Sync/code/taldro && git fetch origin main
git log origin/main --oneline | grep -c 'find by photo — AI photo in Look up'      # must print 2 (#369 and #373)
git worktree add .claude/worktrees/app-place -b feat/app-placement origin/main
cd .claude/worktrees/app-place && ls app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/models/PlacementAnswer.kt
git push -u origin feat/app-placement
```

If the count is `1`, #373 is not in and this lane waits.

- [ ] **Step 2: The failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlaceCopyMappingTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.api.generated.models.PathEntry
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every word of "where does this belong?" (#374), pinned character for character against the web's
 * `ui/web/src/routes/items/placeCopy.ts` -- THE table. If a string here has to change, it changes there
 * first, in the same wave.
 */
class PlaceCopyMappingTest {
    /** Mutation (MA3): change `PlaceCopy.LABEL` alone -> the first assertion fails. */
    @Test
    fun every_word_of_placement_is_the_web_s_word() {
        assertEquals("Goes in", PlaceCopy.LABEL)
        assertEquals("Top level", PlaceCopy.TOP)
        assertEquals("Change", PlaceCopy.CHANGE)
        assertEquals("The newest box in this inventory", PlaceCopy.NEWEST)
        assertEquals("Where does it go?", PlaceCopy.PICK_TITLE)
        assertEquals("Search for the destination", PlaceCopy.PICK_SEARCH)
        assertEquals("Put it here", PlaceCopy.PICK_CONFIRM)
        assertEquals("Cancel", PlaceCopy.PICK_CANCEL)
        assertEquals("7 of the 8 things most like this are in it", PlaceCopy.likes(7, 8))
        assertEquals("All 3 things most like this are in it", PlaceCopy.likes(3, 3))
        assertEquals("2 of the 3 things most like this are not in a box", PlaceCopy.topLikes(2, 3))
        assertEquals("All 4 things most like this are not in a box", PlaceCopy.topLikes(4, 4))
        assertEquals("Garage › Shelf 2", PlaceCopy.path(listOf(PathEntry("g", "Garage"), PathEntry("s", "Shelf 2"))))
        assertEquals("", PlaceCopy.path(emptyList()))
        assertEquals("Put it here — Shelf", PlaceCopy.pickConfirm("Shelf"))
        assertEquals("Put it here", PlaceCopy.pickConfirm(null))
    }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlacementTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.api.generated.models.Placement
import com.taldro.app.api.generated.models.PlacementBox
import com.taldro.app.api.generated.models.PlacementRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The place as pure state: the same rules as the web's `place.ts`, on `DraftUiState`. */
class PlacementTest {
    private val box = PlacementBox(id = "box", name = "Video cables", path = listOf(PathEntry("g", "Garage")))
    private val likes = Placement(rule = PlacementRule.LIKES, likes = 7, of = 8, place = box)

    @Test
    fun a_suggestion_fills_an_open_place() {
        val st = DraftUiState(parentId = null).withSuggestion(likes)
        assertEquals("box", st.parentId)
        assertEquals("Video cables", st.placeName)
        assertEquals(listOf(PathEntry("g", "Garage")), st.placePath)
        assertEquals("7 of the 8 things most like this are in it", st.placeReason)
    }

    @Test
    fun a_top_suggestion_names_no_box_and_newest_says_so() {
        val top = DraftUiState(parentId = null).withSuggestion(Placement(rule = PlacementRule.TOP, likes = 2, of = 3))
        assertNull(top.parentId)
        assertNull(top.placeName)
        assertEquals("2 of the 3 things most like this are not in a box", top.placeReason)
        val newest =
            DraftUiState(parentId = null).withSuggestion(Placement(rule = PlacementRule.NEWEST, likes = 0, of = 0, place = box))
        assertEquals("The newest box in this inventory", newest.placeReason)
    }

    @Test
    fun a_pinned_place_ignores_a_suggestion() {
        val given = DraftUiState(parentId = "shelf", placePinned = true, placeFixed = true)
        assertEquals("shelf", given.withSuggestion(likes).parentId)
    }

    @Test
    fun a_choice_pins_the_place_and_drops_the_reason() {
        val chosen = DraftUiState(parentId = null).withSuggestion(likes).withChosenPlace(PlacePick(null, PlaceCopy.TOP))
        assertNull(chosen.parentId)
        assertNull(chosen.placeName)
        assertNull(chosen.placeReason)
        assertTrue(chosen.placePinned)
        assertNull(chosen.placePicker)
    }

    @Test
    fun fewer_than_three_characters_ask_nothing() {
        assertNull(placementBody("TV", "", emptyList()))
        val body = placementBody(" HDMI ", "2 m ", listOf(DraftProperty("brand", "Belkin"), DraftProperty(" ", "x")))
        assertEquals("HDMI", body?.name)
        assertEquals("2 m", body?.description)
        assertEquals(mapOf("brand" to "Belkin"), body?.properties)
    }
}
```

- [ ] **Step 3: Watch them fail**

```bash
git add app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlaceCopyMappingTest.kt app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlacementTest.kt
git commit -m "test(app): the placement copy mapping and pure state" && git push
w0-build feat/app-placement 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "*PlaceCopyMappingTest*" --tests "*PlacementTest*"; echo "EXIT=$?"'
```

Expected `EXIT=1`: unresolved `PlaceCopy`, `withSuggestion`, `placePinned`.

- [ ] **Step 4: The state's new fields**

In `DraftViewModel.kt`, add to `DraftUiState` after `val error: TaldroError? = null,`:

```kotlin
    /** #374. The box's name for the row; null draws **Top level**. [parentId] is the place itself. */
    val placeName: String? = null,
    /** The box's ancestors, root first; only a suggestion carries them. */
    val placePath: List<PathEntry> = emptyList(),
    /** Why this place, in words; only a suggestion has one. */
    val placeReason: String? = null,
    /** Given when the screen opened, or picked since: no answer replaces it. */
    val placePinned: Boolean = false,
    /** Given when the screen opened: the row is not drawn. */
    val placeFixed: Boolean = false,
    /** Non-null while the in-screen picker is open. */
    val placePicker: PlacePickerState? = null,
```

and `import com.taldro.app.api.generated.models.PathEntry`.

- [ ] **Step 5: `vm/Placement.kt`**

```kotlin
package com.taldro.app.vm

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.api.generated.models.Placement
import com.taldro.app.api.generated.models.PlacementRequest
import com.taldro.app.api.generated.models.PlacementRule

/**
 * The words of "where does this belong?" (#374), mapped one to one onto the web's
 * `ui/web/src/routes/items/placeCopy.ts`, which is THE table. Nothing here says "AI": a placement spends
 * nothing.
 */
object PlaceCopy {
    const val LABEL = "Goes in"
    const val TOP = "Top level"
    const val CHANGE = "Change"
    const val NEWEST = "The newest box in this inventory"
    const val PICK_TITLE = "Where does it go?"
    const val PICK_SEARCH = "Search for the destination"
    const val PICK_CONFIRM = "Put it here"
    const val PICK_CANCEL = "Cancel"

    fun likes(
        likes: Int,
        of: Int,
    ): String = if (likes == of) "All $of things most like this are in it" else "$likes of the $of things most like this are in it"

    fun topLikes(
        likes: Int,
        of: Int,
    ): String =
        if (likes == of) {
            "All $of things most like this are not in a box"
        } else {
            "$likes of the $of things most like this are not in a box"
        }

    fun path(path: List<PathEntry>): String = path.joinToString(" › ") { it.name }

    /** The web's `ItemPicker` renders `${confirmLabel} — ${name}`; this is the same sentence. */
    fun pickConfirm(name: String?): String = if (name == null) PICK_CONFIRM else "$PICK_CONFIRM — $name"

    fun reason(s: Placement): String =
        when (s.rule) {
            PlacementRule.LIKES -> likes(s.likes, s.of)
            PlacementRule.TOP -> topLikes(s.likes, s.of)
            PlacementRule.NEWEST -> NEWEST
        }
}

/** One settled pause in typing, the web's `PLACEMENT_DEBOUNCE_MS`. */
const val PLACE_DEBOUNCE_MS = 500L

/** Fewer characters than this ask nothing, the web's `MIN_CHARS`. */
const val PLACE_MIN_CHARS = 3

/** A row the person tapped in the picker. `id` null is the top level. */
data class PlacePick(
    val id: String?,
    val name: String,
)

data class PlacePickerState(
    val query: String = "",
    val rows: List<ItemDto> = emptyList(),
    val picked: PlacePick? = null,
    val loading: Boolean = true,
)

/** The words the server is asked about, or null when there are too few to be a kind of thing. */
fun placementBody(
    name: String,
    description: String,
    properties: List<DraftProperty>,
): PlacementRequest? {
    val n = name.trim()
    val d = description.trim()
    if ("$n $d".trim().length < PLACE_MIN_CHARS) return null
    val props = properties.filter { it.key.isNotBlank() && it.value.isNotBlank() }.associate { it.key.trim() to it.value }
    return PlacementRequest(name = n, description = d, properties = props)
}

/** An answer, applied -- unless the place is pinned, which is the whole rule (MA1, MA2). */
fun DraftUiState.withSuggestion(s: Placement): DraftUiState =
    if (placePinned) {
        this
    } else {
        copy(
            parentId = s.place?.id,
            placeName = s.place?.name,
            placePath = s.place?.path.orEmpty(),
            placeReason = PlaceCopy.reason(s),
        )
    }

/** The person's choice from the picker: it pins the place, and the picker closes. */
fun DraftUiState.withChosenPlace(pick: PlacePick): DraftUiState =
    copy(
        parentId = pick.id,
        placeName = pick.id?.let { pick.name },
        placePath = emptyList(),
        placeReason = null,
        placePinned = true,
        placePicker = null,
    )
```

- [ ] **Step 6: The repository call**

In `ItemRepository.kt`, after `searchByMeaning`, with `import com.taldro.app.api.generated.models.PlacementAnswer` and `import com.taldro.app.api.generated.models.PlacementRequest`:

```kotlin
    /**
     * `POST …/placement` (#374): where a new item with these words most likely belongs. NOT an AI route --
     * no provider, nothing billed -- which is why it lives here beside [searchByMeaning]. Never cached: the
     * answer is about words nobody has saved.
     */
    suspend fun suggestPlacement(body: PlacementRequest): ApiResult<PlacementAnswer> {
        val inv = active.id ?: return noInventory()
        return client.call { items.suggestPlacement(inv, body) }
    }
```

- [ ] **Step 7: Watch them pass**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/vm/Placement.kt app/shared/src/commonMain/kotlin/com/taldro/app/vm/DraftViewModel.kt app/shared/src/commonMain/kotlin/com/taldro/app/repo/ItemRepository.kt
git commit -m "feat(app): the placement words, state and call" && git push
w0-build feat/app-placement 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "*PlaceCopyMappingTest*" --tests "*PlacementTest*"; echo "EXIT=$?"'
```

Expected `EXIT=0`.

---

## Task 15: Android — the draft screen's view model asks, applies, and never replaces a place

**Files:**
- Create: `app/shared/src/commonTest/kotlin/com/taldro/app/vm/DraftPlacementTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/vm/DraftViewModel.kt`

**Interfaces:**

```kotlin
fun openPlacePicker(); fun setPlaceQuery(q: String); fun pickPlace(pick: PlacePick)
fun confirmPlace(); fun closePlacePicker()
```

- [ ] **Step 1: The failing test**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/DraftPlacementTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.fake.TestGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Where the new item goes (#374), through the real view model, the generated client and the fake API. Virtual
 * time: `advanceUntilIdle()` runs the 500 ms debounce, so "nothing was asked" is exact here and not a sleep.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DraftPlacementTest {
    private val shot = ByteArray(32) { it.toByte() }
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private class Opened(
        val sh: TestGraph,
        val vm: DraftViewModel,
        val inv: String,
        val box: String,
        val shelf: String,
    )

    private fun likes(box: String) =
        buildJsonObject {
            putJsonObject("suggestion") {
                put("rule", "likes")
                put("likes", 7)
                put("of", 8)
                putJsonObject("place") {
                    put("id", box)
                    put("name", "Video cables")
                    put("number", JsonNull)
                    putJsonArray("path") {}
                }
            }
        }

    /** Signed in, the form open on a photograph, no AI (so no draft runs by itself), the fake answering "likes". */
    private suspend fun TestScope.open(parentOf: (shelf: String) -> String?): Opened {
        val sh = TestGraph(scheduler = testScheduler)
        sh.server.setServer(drafts = false)
        sh.server.respond(
            "GET",
            "/me/ai",
            200,
            buildJsonObject {
                put("access", JsonPrimitive("all"))
                put("taste_remaining", JsonNull)
            },
        )
        val owner = sh.server.addUser("owner@taldro.test")
        val home = sh.server.addInventory("Home", owner)
        val box = sh.server.addItem(home.id, "Video cables").id
        val shelf = sh.server.addItem(home.id, "Shelf").id
        sh.graph.baseUrl.set("https://api.example")
        sh.signedIn(owner, home.id)
        advanceUntilIdle()
        sh.server.respond("POST", "/inventories/${home.id}/placement", 200, likes(box))
        val vm = sh.graph.draftViewModel(parentId = parentOf(shelf), compress = { bytes, _, _ -> bytes })
        advanceUntilIdle()
        vm.captured(shot)
        advanceUntilIdle()
        return Opened(sh, vm, home.id, box, shelf)
    }

    private fun Opened.asked() = sh.server.count("POST", "/inventories/$inv/placement")

    private fun Opened.createdIn(): String? =
        sh.server
            .lastRequest("POST", "/inventories/$inv/items")
            .body!!
            .jsonObject["parent_id"]
            ?.jsonPrimitive
            ?.content

    /** The owner's ruling: pre-filled, and saving untouched files the item there. */
    @Test
    fun saving_untouched_files_the_item_where_its_likes_live() =
        runTest(dispatcher) {
            val s = open { null }
            s.vm.setName("HDMI cable")
            advanceUntilIdle()
            assertEquals(1, s.asked())
            assertEquals("Video cables", s.vm.state.value.placeName)
            assertEquals("7 of the 8 things most like this are in it", s.vm.state.value.placeReason)
            s.vm.save()
            advanceUntilIdle()
            assertEquals(s.box, s.createdIn())
            s.sh.close()
        }

    /**
     * Opened from inside a place, the place is the person's: nothing is asked and nothing replaces it.
     * Mutation (MA1, MUST-RUN): `placePinned = false` in the view model's first state -> the words are asked
     * about, the suggestion lands, and `assertEquals(0, s.asked())` fails (then the parent would too). Both
     * the asking and the applying read `placePinned` and nothing else.
     */
    @Test
    fun the_place_the_screen_opened_with_is_never_replaced() =
        runTest(dispatcher) {
            val s = open { shelf -> shelf }
            s.vm.setName("HDMI cable")
            advanceUntilIdle()
            assertEquals(0, s.asked())
            s.vm.save()
            advanceUntilIdle()
            assertEquals(s.shelf, s.createdIn())
            s.sh.close()
        }

    /**
     * Mutation (MA2, MUST-RUN): `withChosenPlace` keeps `placePinned = placePinned` -> the next words are
     * asked about, the box comes back, and the parentId assertion after the second `setName` fails. Nothing
     * but `withChosenPlace` pins an open place.
     */
    @Test
    fun a_place_picked_in_the_form_is_never_replaced() =
        runTest(dispatcher) {
            val s = open { null }
            s.vm.setName("HDMI")
            advanceUntilIdle()
            assertEquals(s.box, s.vm.state.value.parentId)
            s.vm.openPlacePicker()
            advanceUntilIdle()
            s.vm.pickPlace(PlacePick(s.shelf, "Shelf"))
            s.vm.confirmPlace()
            s.vm.setName("HDMI cable")
            advanceUntilIdle()
            assertEquals(s.shelf, s.vm.state.value.parentId)
            assertEquals(1, s.asked())
            s.vm.save()
            advanceUntilIdle()
            assertEquals(s.shelf, s.createdIn())
            s.sh.close()
        }

    /** Mutation (MA4): `retake` builds a state without the place fields -> `placePinned` is false. */
    @Test
    fun a_retake_keeps_the_place() =
        runTest(dispatcher) {
            val s = open { shelf -> shelf }
            s.vm.retake()
            assertEquals(s.shelf, s.vm.state.value.parentId)
            assertTrue(s.vm.state.value.placePinned)
            assertTrue(s.vm.state.value.placeFixed)
            s.sh.close()
        }

    /** The picker opens on the top level and searches as the person types. */
    @Test
    fun the_picker_lists_the_top_level_then_searches() =
        runTest(dispatcher) {
            val s = open { null }
            s.vm.openPlacePicker()
            advanceUntilIdle()
            val names = s.vm.state.value.placePicker!!.rows.map { it.name }
            assertTrue("Video cables" in names && "Shelf" in names, "top level rows: $names")
            s.vm.setPlaceQuery("Shelf")
            advanceUntilIdle()
            assertEquals(listOf("Shelf"), s.vm.state.value.placePicker!!.rows.map { it.name })
            s.vm.closePlacePicker()
            assertEquals(null, s.vm.state.value.placePicker)
            s.sh.close()
        }
}
```

- [ ] **Step 2: Watch it fail**

```bash
git add app/shared/src/commonTest/kotlin/com/taldro/app/vm/DraftPlacementTest.kt && git commit -m "test(app): where the new item goes" && git push
w0-build feat/app-placement 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "*DraftPlacementTest*"; echo "EXIT=$?"'
```

Expected `EXIT=1`: unresolved `openPlacePicker`, `pickPlace`, `confirmPlace`, `setPlaceQuery`, `closePlacePicker`.

- [ ] **Step 3: The view model**

In `DraftViewModel.kt`:

1. Imports: `com.taldro.app.api.generated.models.PlacementRequest`, `kotlinx.coroutines.FlowPreview`, `kotlinx.coroutines.flow.collectLatest`, `kotlinx.coroutines.flow.debounce`, `kotlinx.coroutines.flow.distinctUntilChanged`. Annotate the class `@OptIn(FlowPreview::class)` beside its `@Suppress`.

2. The first state — replace `private val mutable = MutableStateFlow(DraftUiState(parentId = parentId))` with:

```kotlin
    /**
     * A screen opened inside a place starts PINNED (#374): that place is the person's choice, and nothing
     * asks about it or replaces it (MA1). A screen opened at the top level starts open.
     */
    private val mutable =
        MutableStateFlow(
            DraftUiState(parentId = parentId, placePinned = parentId != null, placeFixed = parentId != null),
        )

    /** The words to ask about, or null for "ask nothing". Debounced in `init`. */
    private val placeWords = MutableStateFlow<PlacementRequest?>(null)

    /** The picker's search, or null while it is closed. */
    private val pickerQueries = MutableStateFlow<String?>(null)
```

3. In `init`, after the existing `viewModelScope.launch { … }` block:

```kotlin
        // #374. One request per settled pause, the latest words only; an answer to words the person has since
        // changed is cancelled by `collectLatest`. A failure -- an older server's 404, the contract's 501 -- is
        // no suggestion and no notice.
        viewModelScope.launch {
            placeWords.debounce(PLACE_DEBOUNCE_MS).distinctUntilChanged().collectLatest { body ->
                if (body == null || mutable.value.placePinned) return@collectLatest
                val result = items.suggestPlacement(body)
                if (result is ApiResult.Ok) {
                    val suggestion = result.value.suggestion ?: return@collectLatest
                    mutable.update { it.withSuggestion(suggestion) }
                }
            }
        }
        viewModelScope.launch {
            pickerQueries.debounce(PICK_DEBOUNCE_MS).collectLatest { q -> if (q != null) loadPickRows(q) }
        }
```

4. The words change — replace the four one-line setters with:

```kotlin
    fun setName(text: String) {
        mutable.update { it.copy(name = text, nameDrafted = false) }
        placeChanged()
    }

    fun setDescription(text: String) {
        mutable.update { it.copy(description = text, descriptionDrafted = false) }
        placeChanged()
    }
```

and

```kotlin
    fun clearDraftedName() {
        mutable.update { it.copy(name = "", nameDrafted = false) }
        placeChanged()
    }

    fun clearDraftedDescription() {
        mutable.update { it.copy(description = "", descriptionDrafted = false) }
        placeChanged()
    }
```

keeping their KDoc; and at the end of `apply(draft: AiDraft)`, after `haptics.play(Feedback.ADDED)`, add `placeChanged()`.

5. `retake()` carries the place — replace its `DraftUiState(…)` with:

```kotlin
            DraftUiState(
                parentId = it.parentId,
                canDraft = it.canDraft,
                autoDraft = it.autoDraft,
                generic = it.generic,
                myAi = it.myAi,
                // A new photograph is a new item in the SAME place: a given or picked place stays pinned (MA4).
                placeName = it.placeName,
                placePath = it.placePath,
                placeReason = it.placeReason,
                placePinned = it.placePinned,
                placeFixed = it.placeFixed,
            )
```

6. The picker and the ask, before `private fun editRow(`:

```kotlin
    // --- the place (#374) ---

    fun openPlacePicker() {
        mutable.update { it.copy(placePicker = PlacePickerState()) }
        pickerQueries.value = ""
    }

    fun setPlaceQuery(q: String) {
        mutable.update { st -> st.copy(placePicker = st.placePicker?.copy(query = q, loading = true)) }
        pickerQueries.value = q
    }

    fun pickPlace(pick: PlacePick) =
        mutable.update { st -> st.copy(placePicker = st.placePicker?.copy(picked = pick)) }

    /** The person's choice: it pins the place, so no later answer replaces it (MA2). */
    fun confirmPlace() {
        val pick = mutable.value.placePicker?.picked ?: return
        mutable.update { it.withChosenPlace(pick) }
        pickerQueries.value = null
        placeWords.value = null
    }

    fun closePlacePicker() {
        mutable.update { it.copy(placePicker = null) }
        pickerQueries.value = null
    }

    private fun placeChanged() {
        val st = mutable.value
        placeWords.value = if (st.placePinned) null else placementBody(st.name, st.description, st.properties)
    }

    /** Empty: the top level's first page, as Browse shows it. Otherwise the whole inventory's matches. */
    private suspend fun loadPickRows(q: String) {
        val result = if (q.isBlank()) items.children(null) else items.search(q.trim())
        mutable.update { st ->
            val picker = st.placePicker ?: return@update st
            when (result) {
                is ApiResult.Ok -> st.copy(placePicker = picker.copy(rows = result.value.items, loading = false))
                is ApiResult.Err -> st.copy(placePicker = picker.copy(loading = false))
            }
        }
    }
```

7. In the `companion object`, add `const val PICK_DEBOUNCE_MS = 250L`.

- [ ] **Step 4: Watch it pass, with the existing draft tests as the net**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/vm/DraftViewModel.kt
git commit -m "feat(app): the draft screen asks where the item goes and never replaces a chosen place" && git push
w0-build feat/app-placement 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "*DraftPlacementTest*" --tests "*DraftViewModelTest*" --tests "*PlacementTest*"; echo "EXIT=$?"'
```

Expected `EXIT=0`. `DraftViewModelTest` now also sends placement requests; the fake answers them `404` (no canned route), which the view model reads as no suggestion. If a test there asserts an exact list of calls, it gains the placement call in its expected list — the only permitted change to `DraftViewModelTest.kt`, named in the PR body and then in Task 17's scope list.

---

## Task 16: Android — the **Goes in** row and the in-screen picker; flow 22 asserts the row

**Files:**
- Create: `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/DraftPlaceRowTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/DraftScreen.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, `app/e2e/flows/22-photo-draft.yaml`

**Interfaces:**

```kotlin
@Composable fun PlaceRow(state: DraftUiState, onChange: () -> Unit)
class PlacePickerActions(val setQuery: (String) -> Unit = {}, val pick: (PlacePick) -> Unit = {},
                         val confirm: () -> Unit = {}, val cancel: () -> Unit = {})
@Composable fun PlacePicker(picker: PlacePickerState, actions: PlacePickerActions, modifier: Modifier = Modifier)
// DraftFormActions gains: val changePlace: () -> Unit = {}
```

- [ ] **Step 1: The tags**

In `TestTags.kt`, after `DRAFT_NOTICE_CODE`:

```kotlin
    /** #374: the place the new item goes, its name, the reason, and the control that changes it. */
    const val DRAFT_PLACE = "draft.place"
    const val DRAFT_PLACE_NAME = "draft.placeName"
    const val DRAFT_PLACE_REASON = "draft.placeReason"
    const val DRAFT_PLACE_CHANGE = "draft.placeChange"

    /** The in-screen picker (not a sheet: Maestro reaches one Compose root only). */
    const val PLACE_PICKER = "place.picker"
    const val PLACE_PICKER_SEARCH = "place.pickerSearch"
    const val PLACE_PICKER_TOP = "place.pickerTop"
    const val PLACE_PICKER_ROW = "place.pickerRow"
    const val PLACE_PICKER_CONFIRM = "place.pickerConfirm"
    const val PLACE_PICKER_CANCEL = "place.pickerCancel"
```

- [ ] **Step 2: The failing Compose test**

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/DraftPlaceRowTest.kt`:

```kotlin
package com.taldro.app.android

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.DraftForm
import com.taldro.app.ui.screens.DraftFormActions
import com.taldro.app.ui.screens.PlacePicker
import com.taldro.app.ui.screens.PlacePickerActions
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.DraftStage
import com.taldro.app.vm.DraftUiState
import com.taldro.app.vm.PlaceCopy
import com.taldro.app.vm.PlacePick
import com.taldro.app.vm.PlacePickerState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The **Goes in** row and the picker on a device: what is drawn, and that Change reaches the view model. */
@RunWith(AndroidJUnit4::class)
class DraftPlaceRowTest {
    @get:Rule
    val compose = createComposeRule()

    private fun suggested() =
        DraftUiState(
            parentId = "box",
            stage = DraftStage.Editing,
            photo = ByteArray(8),
            name = "HDMI cable",
            placeName = "Video cables",
            placePath = listOf(PathEntry("g", "Garage")),
            placeReason = PlaceCopy.likes(7, 8),
        )

    @Test
    fun the_row_names_the_place_its_path_and_why_and_change_opens_the_picker() {
        var changed = 0
        compose.setContent { TaldroTheme { DraftForm(suggested(), DraftFormActions(changePlace = { changed += 1 })) } }
        compose.onNodeWithTag(Tags.DRAFT_PLACE_NAME).performScrollTo().assertTextEquals("Video cables")
        compose.onNodeWithTag(Tags.DRAFT_PLACE_REASON).assertTextEquals("7 of the 8 things most like this are in it")
        compose.onNodeWithTag(Tags.DRAFT_PLACE_CHANGE).performClick()
        assertEquals(1, changed)
    }

    /** Mutation: draw the row whatever `placeFixed` says -> the node exists and `assertDoesNotExist` fails. */
    @Test
    fun a_given_place_draws_no_row() {
        compose.setContent {
            TaldroTheme { DraftForm(suggested().copy(placePinned = true, placeFixed = true), DraftFormActions()) }
        }
        compose.onNodeWithTag(Tags.DRAFT_PLACE).assertDoesNotExist()
    }

    @Test
    fun the_picker_confirms_only_a_pick_and_names_it() {
        var picked: PlacePick? = null
        var state by androidx.compose.runtime.mutableStateOf(PlacePickerState(loading = false))
        compose.setContent {
            TaldroTheme {
                PlacePicker(
                    state,
                    PlacePickerActions(pick = { p -> picked = p; state = state.copy(picked = p) }),
                )
            }
        }
        compose.onNodeWithTag(Tags.PLACE_PICKER_CONFIRM).assertIsNotEnabled()
        compose.onNodeWithTag(Tags.PLACE_PICKER_TOP).performClick()
        assertEquals(PlacePick(null, PlaceCopy.TOP), picked)
        compose.onNodeWithTag(Tags.PLACE_PICKER_CONFIRM).assertIsEnabled()
    }
}
```

Add `import androidx.compose.runtime.getValue`, `import androidx.compose.runtime.setValue` for the `by` delegate.

- [ ] **Step 3: Watch it fail to compile**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt app/androidApp/src/androidTest/kotlin/com/taldro/app/android/DraftPlaceRowTest.kt
git commit -m "test(app): the Goes in row and the picker" && git push
w0-build feat/app-placement 'cd app && ./gradlew --no-daemon :androidApp:compileDebugAndroidTestKotlin; echo "EXIT=$?"'
```

Expected `EXIT=1`: unresolved `PlacePicker`, `PlacePickerActions`, `changePlace`.

- [ ] **Step 4: The composables**

In `DraftScreen.kt`:

1. `DraftFormActions` gains, after `val draftNow: () -> Unit = {},`:

```kotlin
    /** #374: **Change** on the Goes in row opens the in-screen picker. */
    val changePlace: () -> Unit = {},
```

2. In `DraftForm`, directly after the description's `MarkedField(…)`:

```kotlin
        // #374. Not drawn when the screen was opened inside a place: that place is the person's already.
        if (!state.placeFixed) PlaceRow(state, onChange = actions.changePlace)
```

3. Append to the file (before the `private const val` lines):

```kotlin
/**
 * **Goes in**: where the new item will be created, why, and the one control that changes it (#374). The
 * reason is a polite live region because it arrives while somebody is still typing.
 */
@Composable
fun PlaceRow(
    state: DraftUiState,
    onChange: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().testTag(Tags.DRAFT_PLACE)) {
        Text(PlaceCopy.LABEL, style = MaterialTheme.typography.labelLarge)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    state.placeName ?: PlaceCopy.TOP,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.testTag(Tags.DRAFT_PLACE_NAME),
                )
                val path = PlaceCopy.path(state.placePath)
                if (path.isNotEmpty()) Text(path, style = MaterialTheme.typography.bodySmall)
            }
            TextButton(
                onClick = onChange,
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.DRAFT_PLACE_CHANGE),
            ) { Text(PlaceCopy.CHANGE) }
        }
        state.placeReason?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag(Tags.DRAFT_PLACE_REASON).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

class PlacePickerActions(
    val setQuery: (String) -> Unit = {},
    val pick: (PlacePick) -> Unit = {},
    val confirm: () -> Unit = {},
    val cancel: () -> Unit = {},
)

/**
 * The in-screen picker. In the screen's own composition and not a `ModalBottomSheet`, because Maestro selects
 * by id in ONE Compose root (`HomeScreen.kt`'s `SortMenu` records the same decision). Select, then confirm --
 * `ItemPicker.tsx`'s rule, for the same reason: a list that scrolls must not act on one tap.
 */
@Composable
fun PlacePicker(
    picker: PlacePickerState,
    actions: PlacePickerActions,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxSize().padding(horizontal = GUTTER_DP.dp).testTag(Tags.PLACE_PICKER),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(PlaceCopy.PICK_TITLE, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        OutlinedTextField(
            value = picker.query,
            onValueChange = actions.setQuery,
            singleLine = true,
            label = { Text(PlaceCopy.PICK_SEARCH) },
            modifier = Modifier.fillMaxWidth().testTag(Tags.PLACE_PICKER_SEARCH),
        )
        if (picker.loading) ProgressHairline()
        LazyColumn(Modifier.weight(1f)) {
            item {
                PickRow(PlaceCopy.TOP, picker.picked != null && picker.picked.id == null, Tags.PLACE_PICKER_TOP) {
                    actions.pick(PlacePick(null, PlaceCopy.TOP))
                }
            }
            items(picker.rows, key = { it.id }) { row ->
                PickRow(row.name, picker.picked?.id == row.id, Tags.PLACE_PICKER_ROW) {
                    actions.pick(PlacePick(row.id, row.name))
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(
                onClick = actions.cancel,
                modifier = Modifier.weight(1f).heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.PLACE_PICKER_CANCEL),
            ) { Text(PlaceCopy.PICK_CANCEL) }
            Button(
                onClick = actions.confirm,
                enabled = picker.picked != null,
                modifier = Modifier.weight(1f).heightIn(min = PRIMARY_TARGET_DP.dp).testTag(Tags.PLACE_PICKER_CONFIRM),
            ) { Text(PlaceCopy.pickConfirm(picker.picked?.name)) }
        }
    }
}

@Composable
private fun PickRow(
    name: String,
    selected: Boolean,
    tag: String,
    onPick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = SECONDARY_TARGET_DP.dp)
            .selectable(selected = selected, onClick = onPick, role = Role.RadioButton)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 8.dp))
    }
}
```

Imports to add: `androidx.compose.foundation.lazy.LazyColumn`, `androidx.compose.foundation.lazy.items`, `androidx.compose.foundation.selection.selectable`, `androidx.compose.material3.RadioButton`, `androidx.compose.ui.semantics.Role`, `androidx.compose.ui.backhandler.BackHandler`, `androidx.compose.ui.ExperimentalComposeUiApi`, `com.taldro.app.vm.PlaceCopy`, `com.taldro.app.vm.PlacePick`, `com.taldro.app.vm.PlacePickerState`.

4. In `DraftScreen`, the `DraftStage.Editing ->` branch becomes:

```kotlin
            DraftStage.Editing ->
                state.placePicker?.let { picker ->
                    PlacePicker(
                        picker,
                        PlacePickerActions(
                            setQuery = vm::setPlaceQuery,
                            pick = vm::pickPlace,
                            confirm = vm::confirmPlace,
                            cancel = vm::closePlacePicker,
                        ),
                        Modifier.weight(1f),
                    )
                } ?: DraftForm(
                    state = state,
                    actions =
                        DraftFormActions(
                            setName = vm::setName,
                            setDescription = vm::setDescription,
                            clearDraftedName = vm::clearDraftedName,
                            clearDraftedDescription = vm::clearDraftedDescription,
                            setPropertyKey = vm::setPropertyKey,
                            setPropertyValue = vm::setPropertyValue,
                            removeProperty = vm::removeProperty,
                            addProperty = vm::addProperty,
                            acceptTag = vm::acceptTag,
                            retake = vm::retake,
                            draftNow = vm::draftNow,
                            changePlace = vm::openPlacePicker,
                        ),
                    modifier = Modifier.weight(1f),
                )
```

5. **Add** is hidden while picking: change `if (state.stage == DraftStage.Editing) {` (the `ThumbBar` block) to `if (state.stage == DraftStage.Editing && state.placePicker == null) {`.

6. Back closes the picker first — directly after the `LaunchedEffect(vm) { … }` block in `DraftScreen`:

```kotlin
    @OptIn(ExperimentalComposeUiApi::class)
    BackHandler(enabled = state.placePicker != null) { vm.closePlacePicker() }
```

- [ ] **Step 5: Flow 22 asserts the row**

In `app/e2e/flows/22-photo-draft.yaml`, after the `extendedWaitUntil` on `draft.markName`:

```yaml
# #374: every open form draws where the item goes -- a suggestion or Top level. Structure only: the words
# depend on staging's inventory.
- assertVisible:
    id: "draft.place"
```

- [ ] **Step 6: Compile, unit tests, format**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/DraftScreen.kt app/e2e/flows/22-photo-draft.yaml
git commit -m "feat(app): the draft screen says where the item goes, and picks another place in-screen" && git push
w0-build feat/app-placement 'cd app && ./gradlew --no-daemon :androidApp:compileDebugAndroidTestKotlin :shared:testDebugUnitTest; echo "EXIT=$?"'
w0-fmt feat/app-placement app/shared/src app/androidApp/src/androidTest | git apply
```

Expected `EXIT=0`. Commit any formatting as `style(app): ktlint format` with the paths `git status --short` names. The Compose test runs in Task 17's one emulator run.

---

## Task 17: PR P4 — the batch, the one emulator run, the whole gate, the merge

**Files:**
- Create: `scripts/mut-app-place.sh`

- [ ] **Step 1: The batch script**

```bash
#!/usr/bin/env bash
# Batched must-run mutations for PR P4 -- placement on Android (issue #374, plan
# docs/superpowers/plans/2026-09-25-where-does-this-belong.md, task 17).
#
#   w0-build feat/app-placement 'bash scripts/mut-app-place.sh; echo "EXIT=$?"'
set -uo pipefail
cd "$(dirname "$0")/.."

VM=app/shared/src/commonMain/kotlin/com/taldro/app/vm/DraftViewModel.kt
PL=app/shared/src/commonMain/kotlin/com/taldro/app/vm/Placement.kt
BAK=$(mktemp -d)
trap 'cp "$BAK/vm" "$VM"; cp "$BAK/pl" "$PL"; rm -rf "$BAK"' EXIT
cp "$VM" "$BAK/vm"; cp "$PL" "$BAK/pl"
fail=0

swap() {
  python3 - "$1" "$2" "$3" <<'PY'
import sys
path, old, new = sys.argv[1], sys.argv[2], sys.argv[3]
s = open(path).read()
if s.count(old) != 1:
    print(f"ANCHOR NOT FOUND ({s.count(old)} matches) in {path}", file=sys.stderr)
    sys.exit(1)
open(path, "w").write(s.replace(old, new))
PY
}

run_kt() {
  if (cd app && ./gradlew --no-daemon -q :shared:testDebugUnitTest --tests "$1" >/dev/null 2>&1); then
    echo "GREEN (BAD)"; fail=1
  else
    echo "RED (good)"
  fi
}

# MA1 -- the place the screen opened with is never replaced.
echo -n "MA1 a given place is open: "
if swap "$VM" 'placePinned = parentId != null, placeFixed' 'placePinned = false, placeFixed'; then
  run_kt "*DraftPlacementTest.the_place_the_screen_opened_with_is_never_replaced"
else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
cp "$BAK/vm" "$VM"

# MA2 -- a place picked in the form is never replaced.
echo -n "MA2 a pick does not pin: "
if swap "$PL" '        placePinned = true,' '        placePinned = placePinned,'; then
  run_kt "*DraftPlacementTest.a_place_picked_in_the_form_is_never_replaced"
else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
cp "$BAK/pl" "$PL"

exit $fail
```

- [ ] **Step 2: Run the batch**

```bash
chmod +x scripts/mut-app-place.sh
git add scripts/mut-app-place.sh && git commit -m "test(app): placement's must-run mutations" && git push
w0-build feat/app-placement 'bash scripts/mut-app-place.sh; echo "EXIT=$?"'
```

Expected two lines ending `RED (good)` and `EXIT=0`.

- [ ] **Step 3: The whole Android gate**

```bash
w0-build feat/app-placement 'mise run app:check && mise run app:client:check && cd app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 4: The one emulator run** — the Compose tests of this PR and the three flows that reach the new-item form. P2 should be deployed to staging first so flow 22 meets a real answer; it passes either way.

```bash
w0-build feat/app-placement 'cd app && ./gradlew --no-daemon :androidApp:connectedDebugAndroidTest --tests "*DraftPlaceRowTest*" --tests "*DraftChipTest*" --tests "*DraftFormTest*" && cd .. && app/e2e/run.sh --flows 04,05,22; echo "EXIT=$?"'
```

Expected `EXIT=0`. Flow 22 is opt-in: if `.env.e2e` on the build host carries no owner credentials the runner says so in one line and skips it — then the PR body says "22 not run", and the coordinator decides.

- [ ] **Step 5: Open the PR, watch, check the scope, merge**

```bash
gh pr create --base main --head feat/app-placement \
  --title "feat(app): the draft screen says where the item goes — the box its likes live in" \
  --body "Issue #374, plan PR P4. PlaceCopy mapped onto the web's table, the view model asks and never replaces a given or picked place, the Goes in row and the in-screen picker, flow 22 asserts the row. Must-run: MA1 MA2 RED. Not run: MA3 MA4. Emulator: DraftPlaceRowTest DraftChipTest DraftFormTest, flows 04 05 22.

🤖 Generated with [Claude Code](https://claude.com/claude-code)"
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
```

Expected paths and no others: `app/shared/src/commonMain/kotlin/com/taldro/app/vm/{Placement.kt,DraftViewModel.kt}`, `app/shared/src/commonMain/kotlin/com/taldro/app/repo/ItemRepository.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/DraftScreen.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/{PlaceCopyMappingTest.kt,PlacementTest.kt,DraftPlacementTest.kt}`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/DraftPlaceRowTest.kt`, `app/e2e/flows/22-photo-draft.yaml`, `scripts/mut-app-place.sh`, and `app/shared/src/commonTest/kotlin/com/taldro/app/vm/DraftViewModelTest.kt` only if Task 15 Step 4 needed it. **Nothing under `api/generated/`.**

```bash
gh pr merge --squash <url>
cd ~/Sync/code/taldro && git worktree remove .claude/worktrees/app-place && git branch -D feat/app-placement
```

---
## Task 18: PR P5 — the 501 leaves the document, captures on both clients, the parity rows

**Files:**
- Create: `ui/web/scripts/placement-shots.mjs`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlaceShotsTest.kt`, `docs/superpowers/specs/web-parity-shots/placement.md`, `docs/superpowers/specs/web-parity-shots/PL0{1,2,3}-{web,android}-{light,dark}.png` (12)
- Modify: `api/src/items/placement.rs` (the annotation), `api/tests/placement_contract.rs`, `api/tests/openapi.rs`, `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**` (whatever the generator changes), `docs/superpowers/specs/web-parity-checklist.md`
- Branch: `docs/placement-captures` (from `origin/main` after P2, P3 and P4 merged)

- [ ] **Step 1: Cut the branch**

```bash
cd ~/Sync/code/taldro && git fetch origin main
git worktree add .claude/worktrees/place-captures -b docs/placement-captures origin/main
cd .claude/worktrees/place-captures
ls ui/web/src/routes/items/PlaceField.tsx app/shared/src/commonMain/kotlin/com/taldro/app/vm/Placement.kt   # P3 and P4 are in
grep -c 'the_501_window_is_closed' api/tests/placement_contract.rs                                          # 1: P2 is in
git push -u origin docs/placement-captures
```

- [ ] **Step 2: The failing test — the document stops promising a 501**

In `api/tests/placement_contract.rs`, in `the_document_publishes_the_route_and_its_answer`, change the status list to `["200", "400", "401", "403", "404", "413"]` and add after the loop:

```rust
    // Both client lanes have merged (Decided question 13): the window is closed in the document too.
    // Mutation: put the 501 line back in the annotation -> this fails.
    assert!(route["responses"]["501"].is_null(), "the document still promises a 501");
```

```bash
git add api/tests/placement_contract.rs && git commit -m "test(api): the placement document promises no 501" && git push
w0-build docs/placement-captures 'createdb -h localhost -U taldro taldro_place 2>/dev/null; cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place cargo nextest run --test placement_contract; echo "EXIT=$?"'
```

Expected `EXIT=100`: "the document still promises a 501".

- [ ] **Step 3: Remove the 501 and regenerate**

In `api/src/items/placement.rs`, delete the annotation's line
`(status = 501, description = "not_implemented: this server publishes the route and its implementation has not landed here yet", body = ErrorBody)`
and move the closing `))]` onto the `413` line. In `api/tests/openapi.rs`, the row becomes:

```rust
    "POST   /inventories/{inv}/placement          bad_request unauthorized forbidden not_found payload_too_large",
```

```bash
git add api/src/items/placement.rs api/tests/openapi.rs && git commit -m "feat(api): the placement route no longer documents a 501" && git push
w0-build docs/placement-captures 'mise run api:openapi && mise run ui:client && mise run app:client && git add -N . && git diff > /tmp/place-p5.diff; git diff --stat; echo "EXIT=$?"'
scp w0:/tmp/place-p5.diff /tmp/place-p5.diff && git apply /tmp/place-p5.diff && rm /tmp/place-p5.diff
git status --short    # only api/openapi.json, ui/web/src/api/schema.d.ts and files under app/.../api/generated/
git add api/openapi.json ui/web/src/api/schema.d.ts app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
git commit -m "chore: regenerate the clients without the placement 501" && git push
w0-build docs/placement-captures 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place cargo nextest run --test placement_contract --test openapi && cd .. && mise run api:openapi:check && mise run ui:client:check && mise run app:client:check; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 4: The web captures**

Create `ui/web/scripts/placement-shots.mjs`:

```js
// The three surfaces of WHERE DOES THIS BELONG (#374) on the web -- the likes, the newest box, the
// picker -- light and dark, against the PRODUCTION bundle.
//
//   npm run build && npm run preview -- --port 5174 --strictPort --host 127.0.0.1 &
//   PLAYWRIGHT_MODULE=playwright node scripts/placement-shots.mjs
//
// Every API request is fulfilled from fixtures and an unexpected one throws: no server, no account.
import { mkdir } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'

const pw = await import(process.env.PLAYWRIGHT_MODULE || 'playwright')
const { chromium } = pw.chromium === undefined && pw.default !== undefined ? pw.default : pw
const output = fileURLToPath(
  new URL('../../../docs/superpowers/specs/web-parity-shots/', import.meta.url),
)
const base = process.env.BASE || 'http://127.0.0.1:5174'
await mkdir(output, { recursive: true })

const stamp = '2026-01-01T00:00:00Z'
const inv = {
  id: '22222222-2222-7222-8222-222222222222',
  name: 'Home',
  role: 'owner',
  item_count: 36,
  numbering: 'auto',
  next_number: 42,
  reuse_numbers: false,
  created_at: stamp,
  updated_at: stamp,
}
const me = {
  id: '11111111-1111-7111-8111-111111111111',
  email: 'demo@example.test',
  display_name: 'Demo Owner',
  created_at: stamp,
  email_verified_at: stamp,
}
// No provider: placement is free and works without one, and the captures should show it that way.
const serverInfo = {
  version: '0.0.0-demo',
  registration: 'open',
  email: true,
  ai: { drafts: false, find: false, ask: false, generic: false, smart_search: true },
}
const box = {
  id: '33333333-3333-7333-8333-000000000077',
  name: 'Video cables',
  number: '000-012',
  path: [{ id: '33333333-3333-7333-8333-000000000076', name: 'Garage' }],
}
const row = (n, name) => ({
  id: `33333333-3333-7333-8333-0000000000${n}`,
  inventory_id: inv.id,
  parent_id: null,
  name,
  description: '',
  quantity: 1,
  number: null,
  tags: [],
  properties: {},
  image: null,
  child_count: 1,
  deleted_at: null,
  created_at: stamp,
  updated_at: stamp,
})
const listing = { items: [row(76, 'Garage'), row(81, 'Kitchen'), row(82, 'Hallway')], next_cursor: null }

const SHOTS = [
  { name: 'PL01', answer: { suggestion: { rule: 'likes', place: box, likes: 7, of: 8 } }, wait: 'Video cables' },
  {
    name: 'PL02',
    answer: { suggestion: { rule: 'newest', place: { ...box, name: 'Box 13', number: '000-013', path: [] }, likes: 0, of: 0 } },
    wait: 'Box 13',
  },
  { name: 'PL03', answer: { suggestion: { rule: 'likes', place: box, likes: 7, of: 8 } }, wait: 'Video cables', pick: true },
]

function routeApi(page, answer) {
  return page.route('**/api/v1/**', (route) => {
    const path = new URL(route.request().url()).pathname
    if (path.endsWith('/placement')) return route.fulfill({ json: answer })
    if (path.endsWith('/server')) return route.fulfill({ json: serverInfo })
    if (path.endsWith('/me/ai')) return route.fulfill({ json: { access: 'all', taste_remaining: null } })
    if (path.endsWith('/me/tokens')) return route.fulfill({ json: [] })
    if (path.endsWith('/me')) return route.fulfill({ json: me })
    if (path.endsWith(`/inventories/${inv.id}`)) return route.fulfill({ json: inv })
    if (path.endsWith('/inventories')) return route.fulfill({ json: [inv] })
    if (path.includes('/items')) return route.fulfill({ json: listing })
    throw new Error(`Unexpected API request: ${path}`)
  })
}

const browser = await chromium.launch({ headless: true })
try {
  for (const colorScheme of ['light', 'dark']) {
    for (const shot of SHOTS) {
      const page = await browser.newPage({ viewport: { width: 1280, height: 1100 }, colorScheme })
      await routeApi(page, shot.answer)
      await page.goto(`${base}/inv/${inv.id}/items/new`)
      await page.getByLabel('Name', { exact: true }).fill('HDMI cable')
      await page.getByTestId('new.place').getByText(shot.wait).waitFor()
      if (shot.pick) {
        await page.getByTestId('new.place').getByRole('button', { name: 'Change' }).click()
        await page.getByRole('dialog').getByText('Garage').click()
        await page.getByRole('button', { name: /^Put it here — Garage/ }).waitFor()
      }
      const file = `${output}/${shot.name}-web-${colorScheme}.png`
      await page.screenshot({ path: file, animations: 'disabled', fullPage: true })
      console.log(file)
      await page.close()
    }
  }
} finally {
  await browser.close()
}
```

```bash
git add ui/web/scripts/placement-shots.mjs && git commit -m "docs(ui): the placement captures script" && git push
w0-build docs/placement-captures 'cd ui/web && npm ci && npm run build && (npm run preview -- --port 5174 --strictPort --host 127.0.0.1 >/dev/null 2>&1 &) && sleep 3 && PLAYWRIGHT_MODULE="$PW" node scripts/placement-shots.mjs && for f in ../../docs/superpowers/specs/web-parity-shots/PL0*-web-*.png; do echo "== $(basename $f)"; base64 -w0 "$f"; echo; done; echo "EXIT=$?"'
```

Decode each `== <name>` block locally into `docs/superpowers/specs/web-parity-shots/<name>` with `base64 -d`. Six files. **Open every one** and check: PL01 shows **Goes in**, **Video cables**, `Garage` under it, the reason and **Change**; PL02 **Box 13** with *The newest box in this inventory*; PL03 the picker with **Garage** selected and **Put it here — Garage**. Both schemes legible.

- [ ] **Step 5: The Android captures**

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlaceShotsTest.kt`:

```kotlin
package com.taldro.app.android

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.ui.screens.DraftForm
import com.taldro.app.ui.screens.DraftFormActions
import com.taldro.app.ui.screens.PlacePicker
import com.taldro.app.ui.screens.PlacePickerActions
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.DraftStage
import com.taldro.app.vm.DraftUiState
import com.taldro.app.vm.PlaceCopy
import com.taldro.app.vm.PlacePick
import com.taldro.app.vm.PlacePickerState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** PL01-PL03 on Android, composed from fixed state: no view model, no server. Pulled with adb after the suite. */
@RunWith(AndroidJUnit4::class)
class PlaceShotsTest {
    @get:Rule
    val compose = createComposeRule()

    private fun form(
        name: String,
        path: List<PathEntry>,
        reason: String,
    ) = DraftUiState(
        parentId = "box",
        stage = DraftStage.Editing,
        photo = ByteArray(8),
        name = "HDMI cable",
        placeName = name,
        placePath = path,
        placeReason = reason,
    )

    @Test
    fun pl01_the_likes() = shoot("PL01") { DraftForm(form("Video cables", listOf(PathEntry("g", "Garage")), PlaceCopy.likes(7, 8)), DraftFormActions()) }

    @Test
    fun pl02_the_newest_box() = shoot("PL02") { DraftForm(form("Box 13", emptyList(), PlaceCopy.NEWEST), DraftFormActions()) }

    @Test
    fun pl03_the_picker() =
        shoot("PL03") {
            PlacePicker(
                PlacePickerState(
                    rows = listOf(item("Garage", childCount = 1, id = "g"), item("Kitchen", childCount = 1, id = "k")),
                    picked = PlacePick("g", "Garage"),
                    loading = false,
                ),
                PlacePickerActions(),
            )
        }

    private fun shoot(
        row: String,
        content: @androidx.compose.runtime.Composable () -> Unit,
    ) {
        val dark = mutableStateOf(false)
        compose.setContent { TaldroTheme(darkTheme = dark.value) { content() } }
        save("$row-android-light")
        compose.runOnIdle { dark.value = true }
        save("$row-android-dark")
    }

    private fun save(name: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.filesDir, "brand-screenshots").apply { mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
```

```bash
git add app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlaceShotsTest.kt && git commit -m "docs(app): the placement captures" && git push
w0-build docs/placement-captures 'cd app && ./gradlew --no-daemon :androidApp:connectedDebugAndroidTest --tests "*PlaceShotsTest*" && for n in PL01 PL02 PL03; do for m in light dark; do f="$n-android-$m.png"; echo "== $f"; adb exec-out run-as com.taldro.app.debug cat "files/brand-screenshots/$f" | base64 -w0; echo; done; done; echo "EXIT=$?"'
```

Pulled in the same call, before any Maestro pass (`launchApp` clears `files/`, `docs/brand/validation.md`). Decode the six blocks locally the same way and open every one.

- [ ] **Step 6: The parity rows**

Create `docs/superpowers/specs/web-parity-shots/placement.md`:

```markdown
# Where does this belong? (#374) — captures

| Shot | Surface |
|---|---|
| `PL01` | New item with the place pre-filled by its likes: **Goes in**, the box, its path, *7 of the 8 things most like this are in it*, **Change** |
| `PL02` | The newest box, when nothing alike decides: *The newest box in this inventory* |
| `PL03` | The picker: **Top level**, the rows, one picked, **Put it here — Garage** |
```

Append to `docs/superpowers/specs/web-parity-checklist.md`, before `## Adversary pass`:

```markdown
## Where does this belong? — `DraftScreen.kt` (`PlaceRow`, `PlacePicker`) ↔ `ui/web/src/routes/items/NewPage.tsx` (`PlaceField`, `ItemPicker`)

Issue #374. The wording is decided question 1 of `docs/superpowers/plans/2026-09-25-where-does-this-belong.md`,
in `ui/web/src/routes/items/placeCopy.ts`; Android maps onto it in `vm/Placement.kt` (`PlaceCopyMappingTest`).
Captures `PL01`–`PL03`, both clients, both schemes (`web-parity-shots/placement.md`).

| Row | Android | Web | Difference | Fix | Task |
|---|---|---|---|---|---|
| PL-1 | **Goes in** row under *What it is* | **Goes in** row first in *Where and how many* | intentional: Android's form has no *Where* section (no quantity there) | — | 12, 16 |
| PL-2 | the row is not drawn for a place given at open | the same | = | — | 12, 16 |
| PL-3 | in-screen picker, select then confirm | `ItemPicker` modal, select then confirm | intentional: Maestro reaches one Compose root, the web has a dialog | — | 12, 16 |
| PL-4 | the picker opens on the top level's rows | the picker opens on the flat listing | intentional: the web's picker is a search over the flat listing (row B12) | — | 12, 15 |
| PL-5 | the reason line, polite live region | the same | = | — | 12, 16 |
| PL-6 | asks after 500 ms, 3 characters | the same | = | — | 11, 15 |
```

- [ ] **Step 7: Commit**

```bash
git add docs/superpowers/specs/web-parity-shots/placement.md docs/superpowers/specs/web-parity-checklist.md \
  docs/superpowers/specs/web-parity-shots/PL01-web-light.png docs/superpowers/specs/web-parity-shots/PL01-web-dark.png \
  docs/superpowers/specs/web-parity-shots/PL02-web-light.png docs/superpowers/specs/web-parity-shots/PL02-web-dark.png \
  docs/superpowers/specs/web-parity-shots/PL03-web-light.png docs/superpowers/specs/web-parity-shots/PL03-web-dark.png \
  docs/superpowers/specs/web-parity-shots/PL01-android-light.png docs/superpowers/specs/web-parity-shots/PL01-android-dark.png \
  docs/superpowers/specs/web-parity-shots/PL02-android-light.png docs/superpowers/specs/web-parity-shots/PL02-android-dark.png \
  docs/superpowers/specs/web-parity-shots/PL03-android-light.png docs/superpowers/specs/web-parity-shots/PL03-android-dark.png
git commit -m "docs: placement captures and parity rows" && git push
```

---

## Task 19: PR P5 — the whole gate, the PR checklist, the merge

- [ ] **Step 1: Every gate, on the pushed sha**

```bash
w0-build docs/placement-captures 'mise run api:lint && mise run api:openapi:check && cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place cargo sqlx prepare --check -- --all-targets && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place cargo nextest run; echo "EXIT=$?"'
w0-build docs/placement-captures 'cd ui/web && npm ci && npm run lint && npm run typecheck && npm run test && npm run build; echo "EXIT=$?"'
w0-build docs/placement-captures 'mise run app:check && mise run app:client:check && cd app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64; echo "EXIT=$?"'
```

Expected `EXIT=0` three times, each on the sha the `w0-build:` line names. No emulator run: this PR changes no behaviour under `app/` (a regenerated client that only drops a response, and a capture test).

- [ ] **Step 2: The PR checklist** — the body carries each line, ticked:

- [ ] P1, P2, P3, P4 merged; their must-run lines were RED: MP1; MP2–MP7; MW1, MW2; MA1, MA2.
- [ ] Staging answered `POST …/placement` with a suggestion (P2 Step 6 comment linked).
- [ ] The document promises no `501`; both clients regenerated; `api:openapi:check`, `ui:client:check`, `app:client:check` green.
- [ ] Twelve captures opened and checked, both schemes.
- [ ] The parity section added; every `=` row stays.
- [ ] No migration, no configuration, no dependency anywhere in the five PRs.
- [ ] For the coordinator: tier two deferred (Decided question 3); an empty box is not a box (spec, *What a box is*) — both deviations from the owner's comments of 2026-09-23, awaiting a ruling. Optional adversary scope, if wanted: isolation (a box or a neighbour of another inventory), trash (a trashed box or neighbour), roles (a viewer or a read-only token), and "nothing moves" (any write reachable from the route).

- [ ] **Step 3: Open, watch, check the scope, merge**

```bash
gh pr create --base main --head docs/placement-captures \
  --title "docs: where does this belong — captures, parity, the 501 leaves the document" \
  --body "<the checklist above>

🤖 Generated with [Claude Code](https://claude.com/claude-code)"
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
```

Expected paths and no others: `api/src/items/placement.rs`, `api/tests/placement_contract.rs`, `api/tests/openapi.rs`, `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**`, `ui/web/scripts/placement-shots.mjs`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlaceShotsTest.kt`, `docs/superpowers/specs/web-parity-checklist.md`, `docs/superpowers/specs/web-parity-shots/placement.md`, the twelve `PL0*` PNGs.

```bash
gh pr merge --squash <url>
cd ~/Sync/code/taldro && git worktree remove .claude/worktrees/place-captures && git branch -D docs/placement-captures
```

---

## Spec coverage

| Spec section | Where |
|---|---|
| Goals: pre-filled, free, nothing moved, one table | Tasks 6, 10, 12, 15; Decided questions 1, 2 |
| It is not an AI action | Task 6 (MP7, `ai_usage` count), Task 9 (MW4) |
| Tier two is deferred | Decided question 3; Task 19 checklist |
| When it appears; which forms | Decided questions 4, 5; Tasks 10–12, 15 |
| How many | Decided question 6; the answer carries one place (Task 1) |
| How "likes" is computed | Tasks 4, 5, 6; Decided question 7 |
| What a box is; the newest box | Task 5 (MP5, MP12, MP2); Decided question 8 |
| A new inventory | Task 6: `an_inventory_without_boxes_gets_nothing`, `nothing_alike_falls_back_to_the_newest_box` |
| Never suggested | MP1 (roles), MP2/MP3/MP14 (isolation), MP4/MP5 (trash), MP11 (a box never votes) |
| Nothing is moved without the person choosing | MP13; MW1, MW2, MA1, MA2 |
| Known limit: one language | Task 7's English rows |
| The evaluation set | Task 7; Decided question 12 |
| The route | Tasks 1, 2, 18 |
| The clients | Tasks 9–17 |
| Testing, rollout | Global Constraints; Tasks 3, 8, 13, 17, 19 |
