# Duplicate detection — API, web and Android — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ship issue #378. While a new item is being written, one quiet line under its name says *You may already have this: Bohrmaschine, in Garage › Regal A*, with **Open**, **Not the same**, and — when another of the same is the sensible outcome — **Add n to it**, which raises the existing row's quantity by a relative increment that two people adding at once cannot lose. Free and local: no provider, no AI action, no ledger row, no "AI" in any string; it degrades to the four exact signals with `TALDRO_EMBEDDINGS=off`.

**Architecture:** API — one module `api/src/items/duplicates.rs`: the DTOs, the pure rule (`normalise_*`, `vetoed`, `signal_of`, `decide_with`), two scoped statements (`exact_candidates`, `candidates_by_id`), `check` (the in-process seam bulk intake calls) and the handler `find_duplicates` on `POST /inventories/{inv}/duplicates` (`Member<Editor>`, small body limit). Meaning comes from `ai::retrieve::meaning_scored` over `ai::find::term`, which loses the `serial` and `barcode` values at the source. `PATCH /inventories/{inv}/items/{id}` gains `quantity_delta`, applied in SQL as `quantity + $delta`. Web — `duplicateCopy.ts` is THE wording table for both clients, `duplicateState.ts` the pure state, `useDuplicates.ts` the debounced query, `DuplicateHints.tsx` the rows in `NewPage.tsx`; `DetailPage.tsx` shows **Added to … — Undo**. Android — `vm/Duplicates.kt` (`DuplicateCopy` mapped onto the web table, pure state), `DraftViewModel` asks and adds, `DraftScreen.kt` draws the rows, `ItemScreen.kt` the added line.

**Tech Stack:** Rust 2024, axum 0.8 + `utoipa-axum`, sqlx 0.8 (`#[sqlx::test]`, offline macros), pgvector, `FakeEmbedder`, `BertEmbedder` (ignored calibration), `cargo-nextest`. Web — TypeScript strict, React 19, Mantine 8, TanStack Query 5 and Router 1, `openapi-fetch`, Vitest + Testing Library + MSW, Playwright for captures. Android — Kotlin Multiplatform, Compose Multiplatform, the generated ktor client, Maestro.

**Spec:** `docs/superpowers/specs/2026-10-01-duplicate-detection-design.md` (merged 1b8e8605), the whole document, as amended by the coordinator's rulings below. It reuses find by photo (`2026-09-22-find-by-photo-design.md`) and placement (`2026-09-25-where-does-this-belong-design.md`, plan `docs/superpowers/plans/2026-09-25-where-does-this-belong.md`, whose shape this plan follows). Bulk intake (#376, `docs/superpowers/specs/2026-10-01-bulk-intake-design.md`) is planned in parallel; Decided question 12 is the split.

## Coordinator rulings

1. **Remembered per-item dismissal: deferred**, as the spec proposes. Dismissal is per form, in memory.
2. **The "Add n to it" race is fixed in this feature.** `PATCH /inventories/{inv}/items/{id}` gains `quantity_delta`, applied as `quantity = quantity + $delta` in SQL, mutually exclusive with `quantity`. Both clients use it for **Add** and for **Undo**. Test: two concurrent adds both count. Must-run mutation: the delta becomes an absolute set → the concurrency test fails (MC2).
3. **Exact-only fallback accepted:** if the calibration finds no passing cell, `DUP_FLOOR` is `None` and the meaning signal does not ship.
4. **`ai::find::term` bug fixed at the source in the API PR:** it stops putting the `serial` and `barcode` values into the words. Tested for both callers (placement and duplicates), mutation MA4. Effect on existing calibrations: none — Decided question 13.

*(further rulings: left for the coordinator)*

---

## Global Constraints

Every task inherits these.

- **Calibration first, then contract first.** **P0** (the pure rule and the calibration) changes no route and no schema reachable from a route: `api/openapi.json` stays byte-identical, which its gate proves. **P1** is the contract: the duplicate DTOs, `POST …/duplicates` answering `501 not_implemented` after the role check, `quantity_delta` on the item PATCH (implemented in full — Decided question 5), the regenerated `api/openapi.json`, **both** generated clients (`mise run ui:client`, `mise run app:client`) and `ui/web/src/api/schema.d.ts`. **P2** (API), **P3** (web) and **P4** (Android) start from P1 on `main`, in parallel (the cap of three lanes); client lanes build against fakes. No client task regenerates or hand-edits a generated file. On a conflict in `api/openapi.json`, `api/.sqlx/` or a generated client: take `main`'s and rerun the generator.
- **ONE wording table, the web's:** `ui/web/src/routes/items/duplicateCopy.ts` (Decided question 1 is its content). Android's `DuplicateCopy` maps onto it id by id and writes no wording; `DuplicateCopyMappingTest.kt` pins it. **No string of this feature contains "AI"** (tested on both sides).
- **No migration, no new dependency, no new configuration, no `GET /server` flag.** A file under `api/migrations/`, or a change to `api/Cargo.toml`, `ui/web/package.json`, `ui/web/package-lock.json`, `app/gradle/libs.versions.toml`, is out of scope in every PR.
- **Nothing heavy on the workstation.** Every cargo, npm, Gradle, emulator and script gate runs on the build host: push, then `w0-build <git-ref> '<command>; echo "EXIT=$?"'`; read the `w0-build: <ref> = <sha>` line (it must be the pushed commit) and the `EXIT=` line. Never pipe a gate into `tail`/`head`/`grep`/`jq`. Each run has its own Postgres with migrations applied (`DATABASE_URL` is exported for you); never `createdb`. `$…` in a gate is evaluated on w0; anything longer than two lines is a committed script. Formatting: `w0-fmt <git-ref> <path>… | git apply`, committed as `style(api|ui|app): format`. Waits are foreground and bounded.
- **Stage by explicit path.** Never `git add -A`, `git add .`, `git commit -a`. Before every merge: `gh pr diff <n> --name-only` lists only the paths that PR's tasks name. Merge gate: `gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"` in the foreground, then `gh pr merge --squash <url>`. No auto-merge.
- **Mutations.** Every rule has a test that fails without it; each task names its mutation. Per PR the lane RUNS the **must-run** ones, batched in ONE committed script (`scripts/mut-dup-<pr>.sh`: apply by exact anchor, run the named test, record red/green, revert; an anchor that no longer matches fails the batch) and ONE `w0-build` call, and lists the rest in the PR body as "not run".

  | # | Rule | Task | PR | Mutation | Test it must break |
  |---|---|---|---|---|---|
  | **MD1** | A disagreeing property vetoes `name` and `meaning` | 1 | P0 | `vetoed` returns `c.is_box` alone | `duplicates_pure`: `a_disagreeing_property_vetoes_name_and_meaning` |
  | **MD2** | A box matches only through tag, serial, barcode | 1 | P0 | drop `c.is_box \|\|` from `vetoed` | `duplicates_pure`: `a_box_matches_only_exactly` |
  | **MD3** | Below `DUP_FLOOR` nothing is a meaning match | 3 | P0 | `DUP_FLOOR` set to the highest unvetoed D/E score in `duplicates_scores.json` (exact-only: `Some(that score)`) | `duplicates_rule`: `no_hint_for_a_different_or_absent_thing` |
  | **MD4** | A serial on either side offers no **Add** | 1 | P0 | drop `&& !has_serial(&probe.properties) && !has_serial(&c.properties)` | `duplicates_pure`: `a_serial_on_either_side_offers_no_add` |
  | MD5 | A tag match offers no **Add** | 1 | P0 | `Tag` added to the addable signals | `duplicates_pure`: `a_tag_match_offers_no_add` |
  | MD6 | The strongest signal wins, best first, at most three | 1 | P0 | sort by score alone; `MAX_MATCHES = 4` | `duplicates_pure`: `strongest_first_and_three_at_most` |
  | MD7 | UPC-A equals its zero-padded EAN-13 | 1 | P0 | `Some(d)` instead of `Some(format!("{d:0>14}"))` | `duplicates_pure`: `a_upc_a_is_its_ean_13` |
  | **MC1** | Only an editor may ask | 4 | P1 | `Member<Viewer>` in `find_duplicates` | `duplicates_contract`: `a_viewer_is_refused` |
  | **MC2** | A delta adds to what is there, under concurrency | 4 | P1 | `quantity = coalesce($5, $9, quantity)` | `items_quantity_delta`: `two_concurrent_adds_both_count` |
  | **MC3** | A delta never takes the quantity out of range | 4 | P1 | drop the `and ($9::int is null or quantity + $9 between 0 and 1000000)` line | `items_quantity_delta`: `a_delta_below_zero_is_refused` |
  | MC4 | `quantity` and `quantity_delta` together are refused | 4 | P1 | drop the both-given check | `items_quantity_delta`: `quantity_and_delta_together_are_refused` |
  | **MA1** | The exact statement is this inventory's | 7 | P2 | drop `i.inventory_id = $1` from `exact_candidates` | `duplicates_scope`: `another_inventorys_item_is_never_a_candidate` |
  | **MA2** | A trashed item is never a candidate | 7 | P2 | drop `and i.deleted_at is null` from `exact_candidates` | `duplicates_scope`: `a_trashed_item_is_never_a_candidate` |
  | **MA3** | `candidates_by_id` hydrates only this inventory's live items | 7 | P2 | drop `i.inventory_id = $1` from `candidates_by_id` | `duplicates_scope`: `an_id_from_another_inventory_hydrates_nothing` |
  | **MA4** | `term` carries no serial and no barcode | 6 | P2 | drop the `SERIAL_KEY`/`BARCODE_KEY` skip in `term` | `term_identifiers`: `placement_embeds_no_serial_or_barcode` and `duplicates_embed_no_serial_or_barcode` |
  | MA5 | Without embeddings the exact signals and `name` answer | 8 | P2 | `None => return Ok(vec![DuplicateResult::default(); n])` in `check` | `duplicates`: `without_embeddings_name_still_answers` |
  | MA6 | The route writes nothing | 8 | P2 | structural, a regression net | `duplicates`: `asking_writes_nothing` |
  | **MW1** | Web **Add** sends a relative delta | 12 | P3 | body `{ quantity: match.quantity + n }` | `NewPage.duplicates.test.tsx`: `add sends quantity_delta and creates nothing` |
  | **MW2** | Web **Add** creates no item | 12 | P3 | `create.mutate(...)` after the add succeeds | same test (its `POST …/items` counter stays 0) |
  | MW3 | Web: a stale answer is dropped | 11 | P3 | `visibleMatches` ignores `answerFor` | `duplicateState.test.ts`: `an answer to other words shows nothing` |
  | MW4 | Web: no duplicate word says AI | 10 | P3 | `DUP_MAYBE = 'AI: you may already have this:'` | `duplicateCopy.test.ts`: `nothing about duplicates says AI` |
  | **MAA1** | Android **Add** sends a relative delta | 15 | P4 | `setQuantity(id, match.quantity + n)` | `DraftDuplicateTest`: `add_sends_a_delta_and_creates_nothing` |
  | **MAA2** | Android **Add** creates no item | 15 | P4 | `create()` after the add | same test (fake repository's `created` stays empty) |
  | MAA3 | Android says exactly the web's words | 14 | P4 | change `DuplicateCopy.MAYBE` alone | `DuplicateCopyMappingTest`: `every_word_is_the_web_s_word` |
  | MAA4 | Android: a dismissed row stays dismissed for the form | 14 | P4 | `visibleMatches` ignores `dismissed` | `DuplicatesTest`: `a_dismissed_row_stays_dismissed` |

  **Must-run per PR:** P0 — MD1, MD2, MD3, MD4. P1 — MC1, MC2, MC3. P2 — MA1, MA2, MA3, MA4. P3 — MW1, MW2. P4 — MAA1, MAA2. P5 — none.
- **The emulator runs once, in P4**, for flows `04,13,22` (the draft screen, its tags, its photo path), after P2 is merged and on staging (the flows assert real hints). P0–P3 and P5 change nothing under `app/` but generated code.
- **No adversary pass is required** (no money, no credential, nothing leaves the server; an editor already reads every name a hint shows). The isolation, trash and increment mutations are must-run instead.
- **Builders dispatch no subagents.** P2 + P3 + P4 are exactly the cap of three; with bulk intake lanes running, the coordinator sequences.

---

## PRs, lanes and the order they merge

| PR | Branch | Tasks | Needs merged first | Must-run |
|---|---|---|---|---|
| P0 | `feat/duplicates-rule` | 1–3 | — | MD1–MD4 |
| P1 | `feat/duplicates-contract` | 4–5 | P0 | MC1–MC3 |
| P2 | `feat/duplicates-api` | 6–9 | P1 | MA1–MA4 |
| P3 | `feat/ui-duplicates` | 10–13 | P1 | MW1, MW2 |
| P4 | `feat/app-duplicates` | 14–16 | P1; P2 deployed before its emulator run | MAA1, MAA2 |
| P5 | `docs/duplicates-captures` | 17–18 | P2, P3, P4 | — |

During the `501` window both clients read any failure as "no hint" and draw nothing, which is what an older server must look like too. **Add** works from P1 on (the delta is real in P1).

**Task count:** 18.

---

## File structure

**Created**
- `api/src/items/duplicates.rs` — DTOs, constants, pure rule (P0), statements and `check` and the handler (P1, P2).
- `api/tests/duplicates_pure.rs` (1), `api/tests/fixtures/duplicates_calibration.json`, `api/tests/duplicates_calibrate.rs` (2), `api/tests/fixtures/duplicates_scores.json`, `api/tests/duplicates_rule.rs` (3), `api/tests/duplicates_contract.rs`, `api/tests/items_quantity_delta.rs` (4), `api/tests/term_identifiers.rs` (6), `api/tests/duplicates_scope.rs` (7), `api/tests/duplicates.rs` (8).
- `scripts/mut-dup-rule.sh` (3), `scripts/mut-dup-contract.sh` (5), `scripts/mut-dup-api.sh` (9), `scripts/mut-ui-dup.sh` (13), `scripts/mut-app-dup.sh` (16).
- `ui/web/src/routes/items/duplicateCopy.ts` + `.test.ts` (10), `duplicateState.ts` + `.test.ts`, `useDuplicates.ts` + `.test.tsx` (11), `DuplicateHints.tsx`, `NewPage.duplicates.test.tsx` (12).
- `app/shared/src/commonMain/kotlin/com/taldro/app/vm/Duplicates.kt`; `app/shared/src/commonTest/kotlin/com/taldro/app/vm/DuplicatesTest.kt`, `DuplicateCopyMappingTest.kt` (14), `DraftDuplicateTest.kt` (15); `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/DraftDuplicateRowTest.kt` (15), `DuplicateShotsTest.kt` (17).
- `ui/web/scripts/duplicate-shots.mjs`, `docs/superpowers/specs/web-parity-shots/duplicates.md` and `DU01…DU04-{web,android}-{light,dark}.png` (17).

**Changed**
- `api/src/items/mod.rs` — `pub mod duplicates;` (0), the route (1). `api/src/items/model.rs` — `UpdateItem.quantity_delta` (4). `api/src/items/handlers.rs` — `update_item` (4).
- `api/src/ai/find.rs` — `term` skips `serial`/`barcode` (6). `api/src/ai/embed/fake.rs` — `queries()` (6).
- `api/tests/openapi.rs` (4, 17), `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**` (5, 17), `api/.sqlx/` (4, 7).
- `ui/web/src/api/types.ts`, `queryKeys.ts`, `ui/web/test/handlers.ts`, `ui/web/test/fixtures.ts` (10); `ui/web/src/routes/items/NewPage.tsx`, `DetailPage.tsx`, `DetailPage.test.tsx`, `useItem.ts` (12).
- `app/shared/src/commonMain/kotlin/com/taldro/app/repo/ItemRepository.kt` (14); `vm/DraftViewModel.kt`, `vm/ItemViewModel.kt`, `ui/screens/DraftScreen.kt`, `ui/screens/ItemScreen.kt`, `ui/nav/Routes.kt`, `ui/nav/TaldroNavHost.kt`, `ui/TestTags.kt` (15); `app/e2e/flows/04-create-item-properties.yaml`, `13-create-and-tag.yaml` (16).
- `docs/superpowers/specs/web-parity-checklist.md` (17).

---

## Conventions for every task

- Failing test first, then the implementation, then the passing run, then the named mutation, then the commit with explicit paths.
- Unit runs: API `w0-build <branch> 'cd api && cargo nextest run --test <name>; echo "EXIT=$?"'`; web `w0-build <branch> 'cd ui/web && npm ci && npm run test -- <path>; echo "EXIT=$?"'`; Android `w0-build <branch> 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "<pattern>"; echo "EXIT=$?"'`; Compose tests compile in their task (`:androidApp:compileDebugAndroidTestKotlin`) and run in the PR's one emulator run.
- Gates. API: `mise run api:lint && cargo sqlx prepare --check -- --all-targets && mise run api:openapi:check && cargo nextest run`. Web: `cd ui/web && npm ci && npm run lint && npm run typecheck && npm run test && npm run build`. Android: `mise run app:check && mise run app:client:check && cd app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64`.
- `cargo sqlx prepare -- --all-targets` runs on w0 in the same call as the test that needs it; `api/.sqlx/` comes back through `git diff` and `git apply`.

---

## Decided questions

### 1. THE wording table — `ui/web/src/routes/items/duplicateCopy.ts`, both clients

| id | Constant (web) / Kotlin | Text |
|---|---|---|
| `dup.same` | `DUP_SAME` / `SAME` | `You already have this:` |
| `dup.product` | `DUP_PRODUCT` / `PRODUCT` | `You already have one of these:` |
| `dup.maybe` | `DUP_MAYBE` / `MAYBE` | `You may already have this:` |
| `dup.where` | `dupWhere(name, path)` / `where(name, path)` | `Bohrmaschine, in Garage › Regal A`; with an empty path just `Bohrmaschine` |
| `dup.open` | `DUP_OPEN` / `OPEN` | `Open` |
| `dup.add` | `dupAdd(n)` / `add(n)` | `Add 1 to it`, `Add 12 to it` |
| `dup.dismiss` | `DUP_DISMISS` / `DISMISS` | `Not the same` (the ✕'s accessible label) |
| `dup.added` | `dupAdded(name)` / `added(name)` | `Added to Bohrmaschine` |
| `dup.undo` | `DUP_UNDO` / `UNDO` | `Undo` |
| `dup.undone` | `dupUndone(name)` / `undone(name)` | `Bohrmaschine is back as it was` |
| `dup.addFailed` | `dupAddFailed(name)` / `addFailed(name)` | `Could not add to Bohrmaschine. Nothing was changed.` |
| `dup.undoFailed` | `dupUndoFailed(name)` / `undoFailed(name)` | `Could not undo. Bohrmaschine keeps the new quantity.` |

The path separator is placement's (`PlaceCopy.path`, ` › `). The lead (`dup.same`/`dup.product`/`dup.maybe`) is chosen by signal: `tag`, `serial` → same; `barcode` → product; `name`, `meaning` → maybe.

### 2. `DUP_FLOOR` is an `Option<f32>`
`None` means the meaning signal does not ship (ruling 3): `check` then embeds nothing. P0 starts at `Some(0.91)` marked provisional; Task 2 replaces it with the measured cell or `None`, and its doc comment carries the table.

### 3. The pure rule lands in P0, before the contract
The calibration measures "after vetoes", so the vetoes must exist when it runs. P0 adds `duplicates.rs` with the DTO types `DuplicateProbe` and `DuplicateSignal` and the pure functions, unrouted: no schema reaches `openapi.json`. This is not a contract change, so it does not break contract-first.

### 4. The calibration records scores, not vectors
`duplicates_scores.json` holds, per probe and per shape, the 8 nearest `(item key, cosine)` pairs (about 150 × 4 × 8 rows, well under 1 MB). The rule needs only these; 384-float vectors for every probe would be megabytes for nothing.

### 5. `quantity_delta` is implemented in full in P1
It is about twenty lines, it is a data rule, and the clients' **Add** needs it real. Rules: `Patch<i32>`; `null` is a 422; range `-1_000_000..=1_000_000`; given together with `quantity` is a 422 on `quantity_delta` (`must not be sent with quantity`); a result outside `0..=1_000_000` is a 422 on `quantity_delta` (`would take the quantity outside 0 to 1000000`) and nothing is written. **Undo** is `quantity_delta: -n`, also relative.

### 6. The `tag` signal includes item numbers
Numbers share `item_tags` with tags (`kind = 'number'`), and a typed number held elsewhere is already a `409 tag_taken`. A probe's `tags` are the form's tags plus its custom number when one is typed.

### 7. Which properties are identifiers
Exactly the keys `serial` and `barcode` (what `draftState.ts` writes; Android puts a drafted barcode into the tags, which the barcode signal also reads). A person-typed `Serial` key is an ordinary property. Property keys are compared after `normalise_name` for the veto.

### 8. Normalisation
`normalise_name`: whitespace-split, joined by one space, `to_lowercase()` (Rust has no full case-fold; `ß` stays). `normalise_serial`: `normalise_name`, then without ` `, `-`, `/`, `.`; empty → none. `normalise_barcode`: without ` ` and `-`, all ASCII digits, 8 to 14 of them, left-padded with zeros to 14 (so UPC-A `036000291452` = EAN-13 `0036000291452` = GTIN-14 `00036000291452`). The SQL pre-filter lowers names in Postgres; Rust confirms with `normalise_name`. A disagreement drops a candidate (a miss, the allowed error).

### 9. Order of matches
By signal strength (`Tag < Serial < Barcode < Name < Meaning`, the enum's `Ord`), then score descending (exact signals score 1.0), then id. At most `MAX_MATCHES = 3`.

### 10. A stale answer is dropped, not kept
Unlike placement there is no `keepPreviousData`: a hint for words the form no longer holds would point at the wrong thing. The rows show only when the answer's request equals the form's current probe.

### 11. **Add** closes the form and opens the existing item
Both clients: the PATCH succeeds → the form is replaced by the existing item's screen (web `navigate({ to: item, replace: true, state: { added: n } })`; Android `ItemRoute(id, added = n)` after `navigator.back()`). That screen shows one line `dup.added` with **Undo** until Undo or leaving. Undo succeeds → `dup.undone`; fails → `dup.undoFailed`. A failed **Add** keeps the form and shows `dup.addFailed` in the row. **Add** is shown only when `add_offer` and the form's quantity is at least 1; `n` is the form's quantity. The draft's photo is not attached.

### 12. Bulk intake (#376): who owns what, and the seam
- **Duplicate detection owns** `api/src/items/duplicates.rs`, every `duplicates*`/`items_quantity_delta`/`term_identifiers` test, `api/src/ai/find.rs`'s `term`, `UpdateItem.quantity_delta`, `duplicateCopy.ts`, `duplicateState.ts`, `useDuplicates.ts`, `DuplicateHints.tsx`, `vm/Duplicates.kt`, and the added-line on `DetailPage.tsx`/`ItemScreen.kt`.
- **Bulk intake owns** `api/src/ai/bulk.rs`, `prompt.rs`, the ledger, `placement.rs` (its `given` rule), `bulkCopy.ts`, the several-items route and `BulkScreen`. This plan touches none of them; its placement test lives in the new `term_identifiers.rs`, not in `placement.rs`'s tests.
- **Shared, small hunks, whoever merges second rebases:** `api/src/items/mod.rs` (one route line each), `api/openapi.json` and the generated clients (regenerate, never hand-merge), `NewPage.tsx` (this plan: one hook call and `<DuplicateHints>` directly under the Name field; bulk: a button in the AI section), `DraftScreen.kt`/`DraftViewModel.kt` (this plan: the rows under *What it is* and a `dupWords` flow beside `placeWords`; bulk: the shutter mode), `DetailPage.tsx`/`ItemScreen.kt` (this plan: the added line; bulk: a menu entry).
- **The seam is the batch.** Bulk intake's server step 6 calls `items::duplicates::check(&state, inventory_id, &probes)` with one `DuplicateProbe::from_draft(&detection.draft)` per detection (≤ 12, inside `DUPLICATE_BATCH`), and fills its reserved `BulkDetection.duplicate: Option<DuplicateResult>` (absent when no match). A client may instead call `POST …/duplicates` with the rows. Wiring step 6 is bulk intake's PR, after P2 is on `main`. Any `NewPage` form body that bulk's review embeds passes `duplicates={false}`: one hint source per row (the server's).

### 13. The `term` fix moves no recorded number
Find's calibration builds terms from `AiDraft.properties`, which never holds `serial` or `barcode` (they are the draft's own fields), so find's numbers cannot move. Placement's leave-one-out households (`placement_calibrate.rs`) and every fixture under `api/tests/fixtures/` hold neither key; Task 6 proves it with a `grep -c` that must print 0 per file, so no re-run is needed. Live placement changes only for a form that carries a drafted serial or barcode — which is the bug.

### 14. Performance is measured on staging after P2
The budget (p95 < 150 ms per probe, < 2 s for 50) cannot be measured before deploy. Task 9 measures it on staging with 30 probes and one 50-probe batch, and writes the numbers into the PR and #378. Over budget → a follow-up issue (batched `embed_queries`, or an index), not a revert. One blocking task embeds a batch's probes in a loop.

### 15. Probe validation
`probes` 1..=50 else 422 on `probes`. Per probe, the create rules except the name: `name` 0..=200 characters after trim (empty allowed: tags and properties still answer), `description` ≤ 10 000, `properties` through `queries::validate_properties`, `tags` through `tags::validate_tags`; fields reported as `probes.<i>.<field>`.

### 16. Trash
Trashing an item trashes its live descendants (`items::trash`), so `i.deleted_at is null` on the candidate is the whole rule; `meaning_scored` already filters it.

---

## Task 1: P0 — the pure rule

**Files:** create `api/src/items/duplicates.rs`, `api/tests/duplicates_pure.rs`; modify `api/src/items/mod.rs` (`pub mod duplicates;` only).

**Interfaces — exact (the rule is the decision):**

```rust
//! Duplicate detection (#378): does this inventory already hold the thing being created?
//! Free and local. Spec: docs/superpowers/specs/2026-10-01-duplicate-detection-design.md.

use std::collections::{BTreeMap, BTreeSet, HashMap};
use serde::{Deserialize, Serialize};
use uuid::Uuid;

pub const SERIAL_KEY: &str = "serial";
pub const BARCODE_KEY: &str = "barcode";
pub const DUPLICATE_BATCH: usize = 50;
pub const MAX_MATCHES: usize = 3;
pub const MEANING_NEIGHBOURS: i64 = 8;
/// PROVISIONAL until Task 2 measures it. A cosine of `intfloat/multilingual-e5-small@614241f6`.
/// `None`: the meaning signal does not ship.
pub const DUP_FLOOR: Option<f32> = Some(0.91);

#[derive(Debug, Clone, Default, Deserialize, utoipa::ToSchema)]
pub struct DuplicateProbe {
    pub name: String,
    #[serde(default)] pub description: String,
    #[serde(default)] pub properties: BTreeMap<String, String>,
    #[serde(default)] pub tags: Vec<String>,
}

/// Strongest first: the derived `Ord` IS the strength order.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Serialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum DuplicateSignal { Tag, Serial, Barcode, Name, Meaning }

/// A live item of the inventory, reduced to what the rule reads.
#[derive(Debug, Clone)]
pub struct Candidate {
    pub id: Uuid,
    pub name: String,
    pub properties: BTreeMap<String, String>,
    /// Tags AND the number (one namespace).
    pub tags: Vec<String>,
    /// Holds at least one live item.
    pub is_box: bool,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Decided { pub id: Uuid, pub signal: DuplicateSignal, pub add_offer: bool, pub score: f32 }

pub fn normalise_name(s: &str) -> String {
    s.split_whitespace().collect::<Vec<_>>().join(" ").to_lowercase()
}

pub fn normalise_serial(s: &str) -> Option<String> {
    let n: String = normalise_name(s).chars().filter(|c| !matches!(c, ' ' | '-' | '/' | '.')).collect();
    (!n.is_empty()).then_some(n)
}

pub fn normalise_barcode(s: &str) -> Option<String> {
    let d: String = s.chars().filter(|c| !matches!(c, ' ' | '-')).collect();
    if !(8..=14).contains(&d.len()) || !d.bytes().all(|b| b.is_ascii_digit()) {
        return None;
    }
    Some(format!("{d:0>14}"))
}

fn value_of(key: &str, value: &str) -> Option<String> {
    match key {
        SERIAL_KEY => normalise_serial(value),
        BARCODE_KEY => normalise_barcode(value).or_else(|| Some(normalise_name(value)).filter(|v| !v.is_empty())),
        _ => Some(normalise_name(value)).filter(|v| !v.is_empty()),
    }
}

/// Both carry the same key and the values differ: `length: 2 m` is not `length: 5 m`.
pub fn disagrees(a: &BTreeMap<String, String>, b: &BTreeMap<String, String>) -> bool {
    let theirs: HashMap<String, Option<String>> =
        b.iter().map(|(k, v)| { let k = normalise_name(k); let v = value_of(&k, v); (k, v) }).collect();
    a.iter().any(|(k, v)| {
        let k = normalise_name(k);
        matches!((value_of(&k, v), theirs.get(&k)), (Some(x), Some(Some(y))) if &x != y)
    })
}

/// Applies to `name` and `meaning` only, never to the certain signals.
pub fn vetoed(probe: &DuplicateProbe, c: &Candidate) -> bool {
    c.is_box || disagrees(&probe.properties, &c.properties)
}

fn has_serial(p: &BTreeMap<String, String>) -> bool {
    p.get(SERIAL_KEY).and_then(|s| normalise_serial(s)).is_some()
}

fn barcodes(properties: &BTreeMap<String, String>, tags: &[String]) -> BTreeSet<String> {
    properties.get(BARCODE_KEY).into_iter().chain(tags.iter()).filter_map(|s| normalise_barcode(s)).collect()
}

/// The strongest exact signal, if any. `name` already respects the vetoes.
pub fn signal_of(probe: &DuplicateProbe, c: &Candidate) -> Option<DuplicateSignal> {
    if probe.tags.iter().map(|t| t.trim()).any(|t| !t.is_empty() && c.tags.iter().any(|h| h == t)) {
        return Some(DuplicateSignal::Tag);
    }
    let serial = |p: &BTreeMap<String, String>| p.get(SERIAL_KEY).and_then(|s| normalise_serial(s));
    if let (Some(a), Some(b)) = (serial(&probe.properties), serial(&c.properties)) && a == b {
        return Some(DuplicateSignal::Serial);
    }
    if !barcodes(&probe.properties, &probe.tags).is_disjoint(&barcodes(&c.properties, &c.tags)) {
        return Some(DuplicateSignal::Barcode);
    }
    let name = normalise_name(&probe.name);
    if !name.is_empty() && name == normalise_name(&c.name) && !vetoed(probe, c) {
        return Some(DuplicateSignal::Name);
    }
    None
}

pub fn add_offer(probe: &DuplicateProbe, c: &Candidate, signal: DuplicateSignal) -> bool {
    matches!(signal, DuplicateSignal::Barcode | DuplicateSignal::Name | DuplicateSignal::Meaning)
        && !has_serial(&probe.properties) && !has_serial(&c.properties)
}

/// `exact`: the exact statement's candidates (any probe of the batch may have found them).
/// `meaning`: nearest first, cosine of the current model. `floor: None` ignores `meaning` scores.
pub fn decide_with(probe: &DuplicateProbe, exact: &[Candidate], meaning: &[(Candidate, f32)], floor: Option<f32>) -> Vec<Decided> {
    let mut best: HashMap<Uuid, Decided> = HashMap::new();
    let mut consider = |c: &Candidate, score: Option<f32>| {
        let found = match signal_of(probe, c) {
            Some(s) => Some((s, 1.0)),
            None => match (score, floor) {
                (Some(x), Some(f)) if x >= f && !vetoed(probe, c) => Some((DuplicateSignal::Meaning, x)),
                _ => None,
            },
        };
        if let Some((signal, score)) = found {
            let d = Decided { id: c.id, signal, add_offer: add_offer(probe, c, signal), score };
            best.entry(c.id).and_modify(|o| if (d.signal, -d.score) < (o.signal, -o.score) { *o = d.clone() }).or_insert(d);
        }
    };
    exact.iter().for_each(|c| consider(c, None));
    meaning.iter().for_each(|(c, s)| consider(c, Some(*s)));
    let mut out: Vec<Decided> = best.into_values().collect();
    out.sort_by(|a, b| a.signal.cmp(&b.signal).then(b.score.total_cmp(&a.score)).then(a.id.cmp(&b.id)));
    out.truncate(MAX_MATCHES);
    out
}

pub fn decide(probe: &DuplicateProbe, exact: &[Candidate], meaning: &[(Candidate, f32)]) -> Vec<Decided> {
    decide_with(probe, exact, meaning, DUP_FLOOR)
}
```

**Tests (`api/tests/duplicates_pure.rs`, no database; a `cand(name, props, tags, is_box)` helper):**
- `tag_is_certain_even_on_a_box`: probe tags `["T-1"]`, box candidate holding `T-1` → `[Tag]`, `add_offer` false.
- `serial_matches_through_dashes_and_case`: `SN-12/34.a` vs `sn1234A` → `Serial`; `add_offer` false.
- `a_upc_a_is_its_ean_13`: probe `barcode: "036000291452"` vs candidate tag `0036000291452` → `Barcode`, `add_offer` true; `normalise_barcode("1234567")` and `("12345678901234x")` → `None`.
- `name_matches_case_and_whitespace_folded`: `"  HDMI-kabel   2 m"` vs `"HDMI-Kabel 2 m"` → `Name`, `add_offer` true.
- `a_disagreeing_property_vetoes_name_and_meaning` (MD1): name `HDMI-Kabel`, probe `{length: "2 m"}`, candidate `HDMI-Kabel` `{length: "5 m"}`, also in `meaning` at 0.99 → empty; the same with candidate `{length: "2 M"}` → `Name`; candidate without `length` → `Name`.
- `a_box_matches_only_exactly` (MD2): box candidate `Kabel`, probe `Kabel`, in `meaning` at 0.99 → empty; nothing else filters boxes (the statements compute `is_box`, they never drop a box), so only `vetoed` keeps this empty.
- `a_serial_on_either_side_offers_no_add` (MD4): barcode match where only the candidate has `serial: X1` → `add_offer` false; name match where only the probe has a serial → false. Decisive: the signal is `Barcode`/`Name`, which the signal clause allows, so only the serial clause makes it false.
- `a_tag_match_offers_no_add` (MD5): tag match, no serials → false.
- `two_serials_are_two_things`: same name, serials differ → empty (the veto reads `serial`).
- `below_the_floor_is_nothing_and_none_ships_nothing`: meaning 0.90 at floor `Some(0.91)` → empty; 0.91 → `Meaning`; any score at `None` → empty.
- `strongest_first_and_three_at_most` (MD6): five candidates matching by meaning 0.99, name, barcode, serial, tag → `[Tag, Serial, Barcode]`.
- `one_candidate_once`: a candidate in both lists keeps its exact signal.

**Mutations:** MD1, MD2, MD4, MD5, MD6, MD7 as in the table.

**Commit:** `feat(api): duplicate detection's pure rule` — `api/src/items/duplicates.rs api/src/items/mod.rs api/tests/duplicates_pure.rs`.

---

## Task 2: P0 — the calibration fixture and the ignored harness, run on w0

**Files:** create `api/tests/fixtures/duplicates_calibration.json`, `api/tests/duplicates_calibrate.rs`, `api/tests/fixtures/duplicates_scores.json`; modify `api/src/items/duplicates.rs` (`DUP_FLOOR` and its comment only).

**Fixture shape (exact — the harness and Task 3 both read it):**

```json
{
  "model": "intfloat/multilingual-e5-small@614241f6",
  "households": [
    { "id": "haushalt",
      "items": [ { "key": "bohrmaschine", "name": "Bohrmaschine", "description": "",
                   "properties": { "brand": "Bosch" }, "box": false } ] }
  ],
  "probes": [
    { "household": "haushalt", "class": "B", "lang": "de",
      "name": "Akku-Bohrschrauber Bosch", "properties": {}, "description": "Akkubohrer mit zwei Gängen",
      "target": "bohrmaschine" }
  ]
}
```

- Households: find's *Haushalt* (17, from `find_calibration.json`), find's e2e inventory (16, `find_calibration_e2e.json`), placement's three (the `BOXES` of `placement_calibrate.rs`, boxes as `"box": true`). Items copied, not referenced, so the fixture stands alone.
- ≥ 150 probes, about half German, half English; classes A ≥ 30, B ≥ 40, C ≥ 30 (each sibling once with the distinguishing property, once with it only in the name), D ≥ 25, E ≥ 25 — the spec's table. `target`: the item key for A/B, the sibling's key for C (reported, never "right"), `null` for D/E.
- **No probe and no item carries a `serial` or `barcode` property** (the exact signals are proven by Task 1; this keeps the `term` fix out of the measurement — Decided question 13).

**Harness behaviour (`#[ignore]`, the shape and the run line of `placement_calibrate.rs`):** embeds each household's items with `passage_text`, each probe in four shapes — `N` (name), `NP` (name + properties), `F` (name + properties + description, find's shape), all as `query_text(term(...))`, and `P` (the `F` term as a passage, A/B only) — scores against its own household, keeps the 8 nearest, and builds candidates with `is_box` from the fixture. For floors 0.860 to 0.960 step 0.005 it runs `decide_with(probe, &household_candidates, &nearest, Some(floor))` and prints right / wrong / missed per class and shape (A/B right = the target is among the matches; C hinted = any match; D/E wrong = any match). With `TALDRO_DUP_SCORES_OUT=<path>` it writes `duplicates_scores.json`: `{ "model": …, "scores": { "<probe index>": { "N": [["key", 0.931], …], "NP": …, "F": …, "P": … } } }`, scores rounded to 4 decimals.

**Choosing:** the spec's criteria, over shapes `N`, `NP` and `F` together: zero D/E hints with ≥ 0.005 headroom below the floor; ≤ 20 % of C hinted; the most A+B caught; ±0.005 neighbours also pass. Write the chosen value (or `None` with the sentence "no cell passed; meaning does not ship") into `DUP_FLOOR`, with the printed table in its doc comment exactly as `NEIGHBOUR_FLOOR`'s, and the `P` row for the record.

**Run:** `w0-build <branch> 'bash scripts/fetch-embedding-model.sh && cd api && TALDRO_CALIBRATION_MODEL_DIR=models/multilingual-e5-small TALDRO_DUP_SCORES_OUT=tests/fixtures/duplicates_scores.json cargo nextest run --test duplicates_calibrate --run-ignored all --no-capture; git diff --stat; echo "EXIT=$?"'`; bring the scores file back with `git diff` / `git apply`.

**Test:** the harness itself asserts the fixture's class counts (≥ 30/40/30/25/25, ≥ 150) and that no probe or item has `serial`/`barcode`.

**Commit:** `test(api): calibrate the duplicate floor` — `api/tests/fixtures/duplicates_calibration.json api/tests/duplicates_calibrate.rs api/tests/fixtures/duplicates_scores.json api/src/items/duplicates.rs`.

---

## Task 3: P0 — the rule over recorded scores; the gate; the merge

**Files:** create `api/tests/duplicates_rule.rs`, `scripts/mut-dup-rule.sh`.

**Behaviour:** not ignored, no model, no database. Loads both fixtures, rebuilds each household's candidates, and for every probe and shape `N`, `NP`, `F` runs `decide(...)` with the recorded nearest list.

**Tests:**
- `no_hint_for_a_different_or_absent_thing` (MD3): every D/E probe, every shape → no match. Decisive: the mutation lowers the floor to exactly the highest unvetoed D/E score, so that probe hints at `score >= floor`.
- `siblings_hinted_at_most_one_in_five`: C hinted / C total ≤ 0.20.
- `every_same_words_reentry_is_hinted`: all class A at `N` → target among matches (by `name`, so this holds even with `None`).
- `other_words_reentries_caught`: B caught ≥ `RECORDED_B_CAUGHT` (a constant in the test equal to the chosen cell's count; 0 when `None`).

**PR P0:** `w0-build feat/duplicates-rule 'bash scripts/mut-dup-rule.sh; echo "EXIT=$?"'` runs MD1–MD4 (all red); the API gate (proves `openapi.json` unchanged); PR body: the chosen cell and table, mutations run and "not run" (MD5–MD7). `gh pr diff --name-only` = Tasks 1–3's paths. Merge.

**Commit:** `test(api): the duplicate rule over recorded scores` — `api/tests/duplicates_rule.rs scripts/mut-dup-rule.sh`.

---

## Task 4: P1 — the contract DTOs, the route answering 501, and `quantity_delta`

**Files:** modify `api/src/items/duplicates.rs`, `api/src/items/mod.rs`, `api/src/items/model.rs`, `api/src/items/handlers.rs`, `api/tests/openapi.rs`, `api/.sqlx/`; create `api/tests/duplicates_contract.rs`, `api/tests/items_quantity_delta.rs`.

**DTOs (exact):**

```rust
#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct DuplicateRequest {
    /// 1 to 50 (`DUPLICATE_BATCH`). Each is answered against the stored inventory only.
    pub probes: Vec<DuplicateProbe>,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct DuplicateAnswer {
    /// One per probe, in the request's order.
    pub results: Vec<DuplicateResult>,
}

#[derive(Debug, Clone, Default, Serialize, utoipa::ToSchema)]
pub struct DuplicateResult {
    /// At most three, strongest signal first. Empty: nothing here is the same.
    pub matches: Vec<DuplicateMatch>,
}

#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct DuplicateMatch {
    #[serde(flatten)]
    pub item: ItemDto,
    /// Ancestors, root first, parent last.
    pub path: Vec<PathEntry>,
    pub signal: DuplicateSignal,
    /// Whether "Add n to it" is offered. Decided here so the two clients cannot drift.
    pub add_offer: bool,
}
```

No score on the wire. Handler `find_duplicates(State, m: Member<Editor>, AppJson<DuplicateRequest>) -> AppResult<Json<DuplicateAnswer>>` returns `Err(AppError::NotImplemented)` after the extractor; documented responses 200, 400, 401, 403, 404, 413, 422, 501 (the 501 row reads `not_implemented: published ahead of its implementation`). Registered in `items::routes` on the small body limit.

**`quantity_delta` (exact):** in `UpdateItem`

```rust
    /// Added to the current quantity in the same statement, so two people adding at once both
    /// count. Not together with `quantity`. The result must stay within 0 to 1 000 000.
    #[serde(default)]
    #[schema(value_type = i32, required = false, minimum = -1000000, maximum = 1000000)]
    pub quantity_delta: Patch<i32>,
```

in `update_item`, with the other validation:

```rust
    let quantity_delta = req.quantity_delta.required(&mut v, "quantity_delta");
    if let Some(d) = quantity_delta {
        v.range_i32("quantity_delta", d, -queries::QUANTITY_MAX, queries::QUANTITY_MAX);
        if quantity.is_some() {
            v.fail("quantity_delta", "must not be sent with quantity");
        }
    }
```

and the update statement becomes (new lines marked):

```sql
update items
   set name = coalesce($3, name),
       description = coalesce($4, description),
       quantity = coalesce($5, quantity + $9, quantity),            -- changed
       properties = coalesce($6, properties),
       parent_id = case when $7 then $8 else parent_id end,
       updated_at = now()
 where inventory_id = $1 and id = $2
   and ($9::int is null or quantity + $9 between 0 and 1000000)   -- new
```

with `$9 = quantity_delta`. `rows_affected() == 0` after `ensure_live_item` passed means out of range: return `AppError::validation("quantity_delta", "would take the quantity outside 0 to 1000000")` (the existing single-field 422 constructor) before any tag, number or image write; the transaction rolls back on drop. The 422 description of the PATCH names `quantity_delta`.

**Tests:**
- `duplicates_contract`: `the_501_window_is_open` (editor, valid body → 501 `not_implemented`); `a_viewer_is_refused` (MC1: viewer → 403; decisive, the 501 comes after the extractor so only the role turns 403 into 501); `a_stranger_gets_404`; `no_token_is_401`; the document lists the path with `DuplicateRequest`/`DuplicateAnswer` and `DuplicateMatch` carrying `id`, `name`, `path`, `signal`, `add_offer` and no `score`.
- `items_quantity_delta`: `a_delta_adds_to_what_is_there` (3 + 2 → 5); `two_concurrent_adds_both_count` (MC2: quantity 3, two `PATCH {quantity_delta: 1}` under `tokio::join!` → both 200, then GET → 5; mutated → 1); `a_negative_delta_takes_away` (5 − 2 → 3); `a_delta_below_zero_is_refused` (MC3: 1 − 2 → 422 on `quantity_delta`, quantity still 1, and a name sent in the same body is not written); `a_delta_above_the_max_is_refused`; `quantity_and_delta_together_are_refused` (MC4); `a_null_delta_is_refused`; `a_viewer_cannot_add` (403).

**Commit:** `feat(api): duplicates contract and a relative quantity` — the paths above.

---

## Task 5: P1 — publish the contract; the gate; the merge

**Files:** `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**`, `scripts/mut-dup-contract.sh`.

**Steps:** `mise run api:openapi`, `mise run ui:client`, `mise run app:client` on w0, brought back as diffs. Check by reading: `UpdateItem` in both clients has an optional `quantity_delta`; `findDuplicates` exists in the Kotlin `ItemsApi`. Run MC1–MC3 in one call (all red), then API, web and Android gates (generated code compiles; no behaviour). PR body lists MC4 as not run. `gh pr diff --name-only` = Tasks 4–5's paths. Merge.

**Commit:** `feat(api): publish the duplicates contract` — those paths.

---

## Task 6: P2 — `term` loses serial and barcode, for both callers

**Files:** modify `api/src/ai/find.rs`, `api/src/ai/embed/fake.rs`; create `api/tests/term_identifiers.rs`.

**Behaviour:** in `term`'s property loop, skip `crate::items::duplicates::SERIAL_KEY` and `BARCODE_KEY` as `BRAND_KEY` is skipped there (the doc comment already says so). `FakeEmbedder` records every text passed to `embed_query` in a `Mutex<Vec<String>>`; `pub fn queries(&self) -> Vec<String>`.

**Tests:**
- unit in `find.rs`'s tests: `term("Bohrmaschine", "", {serial: "SN-1", barcode: "4006381333931", colour: "blau"}) == "Bohrmaschine blau"`.
- `placement_embeds_no_serial_or_barcode`: `App::with_embeddings`, one item, `POST …/placement` with those properties → the embedder's last query is `query: Bohrmaschine blau`.
- `duplicates_embed_no_serial_or_barcode`: written now, `#[ignore]`d with reason "until Task 8", un-ignored in Task 8: the same through `POST …/duplicates`.
- The fixture check of Decided question 13: `w0-build <branch> 'for f in api/tests/fixtures/*.json api/tests/placement_calibrate.rs; do echo "$f $(grep -c "\"serial\"\|\"barcode\"" $f)"; done; echo "EXIT=$?"'` — every count 0 except `duplicates_calibration.json`'s own assertion text if any; record the output in the PR.

**Mutation:** MA4 (both caller tests red once Task 8 un-ignores the second).

**Commit:** `fix(api): keep serial and barcode out of search words` — `api/src/ai/find.rs api/src/ai/embed/fake.rs api/tests/term_identifiers.rs`.

---

## Task 7: P2 — the two statements, each scope on its own

**Files:** modify `api/src/items/duplicates.rs`, `api/.sqlx/`; create `api/tests/duplicates_scope.rs`.

**Interfaces and SQL (exact — the scope is the decision):**

```rust
pub async fn exact_candidates(pool: &PgPool, inventory_id: Uuid, tags: &[String], names: &[String]) -> AppResult<Vec<Candidate>>
pub async fn candidates_by_id(pool: &PgPool, inventory_id: Uuid, ids: &[Uuid]) -> AppResult<Vec<Candidate>>
```

```sql
-- exact_candidates: $2 = every probe's tags, $3 = every probe's raw name
select i.id as "id!", i.name as "name!",
       i.properties as "properties!: SqlJson<BTreeMap<String, String>>",
       coalesce((select array_agg(t.tag order by t.tag) from item_tags t
                  where t.item_id = i.id and t.inventory_id = $1), '{}') as "tags!",
       exists (select 1 from items c where c.parent_id = i.id and c.deleted_at is null) as "is_box!"
  from items i
 where i.inventory_id = $1
   and i.deleted_at is null
   and (   exists (select 1 from item_tags t where t.item_id = i.id and t.inventory_id = $1
                     and t.tag = any($2))
        or lower(regexp_replace(btrim(i.name), '\s+', ' ', 'g'))
             = any(select lower(regexp_replace(btrim(n), '\s+', ' ', 'g')) from unnest($3::text[]) n)
        or i.properties ? 'serial'
        or i.properties ? 'barcode'
        or exists (select 1 from item_tags t where t.item_id = i.id and t.inventory_id = $1
                     and t.tag ~ '^[0-9 -]{8,}$'))
```

`candidates_by_id` is the same select with the `where` reduced to `i.inventory_id = $1 and i.deleted_at is null and i.id = any($2)`.

**Tests (`duplicates_scope.rs`, below the route, two inventories A and B of one owner):**
- `another_inventorys_item_is_never_a_candidate` (MA1): B holds `Bohrmaschine` with `serial: X`, tag `T-9`, `barcode: 4006381333931`; `exact_candidates(A, ["T-9"], ["Bohrmaschine"])` → empty. Decisive: with `i.inventory_id` gone the tag subqueries stay scoped, but the name, `serial` and `barcode` branches return B's item; nothing above the statement filters by inventory in this test.
- `a_trashed_item_is_never_a_candidate` (MA2): A's trashed `Bohrmaschine` (and a live child of a trashed box) → empty.
- `an_id_from_another_inventory_hydrates_nothing` (MA3): `candidates_by_id(A, [B's id])` → empty; A's own trashed id → empty.
- `a_box_is_marked_not_dropped`: A's box holding a live item → returned with `is_box = true`; a box whose only child is trashed → `is_box = false`.
- `numbers_are_tags_here`: an item whose number is `000-042`; tags `["000-042"]` → returned with `000-042` in `tags`.

**Commit:** `feat(api): the duplicate statements, scoped` — `api/src/items/duplicates.rs api/.sqlx api/tests/duplicates_scope.rs`.

---

## Task 8: P2 — `check` and the route for real

**Files:** modify `api/src/items/duplicates.rs`, `api/tests/openapi.rs` (the 501 stays documented until P5), `api/tests/term_identifiers.rs` (un-ignore); create `api/tests/duplicates.rs`.

**Interfaces:**

```rust
pub async fn check(state: &AppState, inventory_id: Uuid, probes: &[DuplicateProbe]) -> AppResult<Vec<DuplicateResult>>
impl DuplicateProbe { pub fn from_draft(draft: &crate::ai::draft::AiDraft) -> DuplicateProbe }
```

**Behaviour of `check`:** validate (Decided question 15) in the handler, not in `check`. One `exact_candidates` for the whole batch. If `state.embeddings` is `Some` and `DUP_FLOOR` is `Some`: one `spawn_blocking` embeds `query_text(term(name, description, properties))` for every probe with a non-empty term, in a loop; each failure is `taldro_embedding_failures_total` + a warning and that probe has no meaning list; then per probe `retrieve::meaning_scored(…, MEANING_NEIGHBOURS)` with the current model; one `candidates_by_id` for the union of ids. Per probe `decide(...)`. Hydrate the decided ids with the existing `queries::get_item`-family read used by `GET /items/{id}` and the ancestors query `items::tree` already offers (scoped to the inventory, the third scope), build `DuplicateMatch`es in decided order. Metrics: `taldro_duplicate_hints_total{signal}` per match, `taldro_duplicate_probes_total{answered="yes"|"no"}` per probe. The handler wraps it: `Json(DuplicateAnswer { results })`. `from_draft`: name, description, properties plus `serial`/`barcode` from the draft's own fields when non-empty, `tags` empty (a draft's tags are category guesses).

**Tests (`duplicates.rs`, `#[sqlx::test]`, `App::with_embeddings` unless noted):**
- `each_signal_end_to_end`: one probe per signal against seeded items → the expected `signal`, `add_offer`, `path` root first, `item.name`.
- `meaning_matches_at_the_floor` (FakeEmbedder synonyms map `Akkubohrer` onto `Bohrmaschine`) → `meaning`; skipped with a printed reason when `DUP_FLOOR` is `None`, and then `meaning_never_answers` asserts the opposite.
- `without_embeddings_name_still_answers` (MA5, `App::new`): name and tag answer, nothing else fails.
- `a_trashed_item_never_matches`; `a_box_matches_by_tag_not_by_name`.
- `asking_writes_nothing` (MA6): row counts of `items`, `item_tags`, `item_embeddings`, `ai_usage` equal before and after.
- `batch_order_and_limits`: three probes → three results in order; 0 and 51 probes → 422 on `probes`; a 201-character name → 422 on `probes.0.name`.
- `a_viewer_is_refused` stays green; `the_501_window_is_open` in `duplicates_contract` is deleted in this task (the route now answers).
- `from_draft_carries_serial_and_barcode_not_tags`.

**Commit:** `feat(api): answer duplicate probes` — `api/src/items/duplicates.rs api/tests/duplicates.rs api/tests/duplicates_contract.rs api/tests/term_identifiers.rs api/tests/openapi.rs`.

---

## Task 9: P2 — must-run batch, gate, merge, staging

**Files:** `scripts/mut-dup-api.sh`.

**Steps:** MA1–MA4 in one call (all red); the API gate; PR body lists MA5, MA6 not run and the Task 6 fixture counts. `gh pr diff --name-only` = Tasks 6–9's paths. Merge. After staging deploys (the `sha-*` tag of the merge): with an editor token on the owner's staging inventory, time 30 single-probe calls and one 50-probe call with `curl -w '%{time_total}'`; re-enter three things he has, one consumable, three siblings, three absent things; record which hinted and the p95 in a PR comment and on #378.

**Commit:** `test(api): duplicates must-run batch` — `scripts/mut-dup-api.sh`.

---

## Task 10: P3 — web: THE wording table, the types, the fixtures

**Files:** create `ui/web/src/routes/items/duplicateCopy.ts`, `duplicateCopy.test.ts`; modify `ui/web/src/api/types.ts` (`DuplicateProbe`, `DuplicateRequest`, `DuplicateAnswer`, `DuplicateMatch`, `DuplicateSignal`), `ui/web/src/api/queryKeys.ts` (`duplicates: (inv, probe) => ['duplicates', inv, probe]`), `ui/web/test/handlers.ts` (default `POST …/duplicates` → `{ results: [{ matches: [] }] }`; default PATCH echoes the quantity), `ui/web/test/fixtures.ts` (`dupMatch(signal, overrides)`).

**Behaviour:** Decided question 1, verbatim, with `dupLead(signal)` returning the lead. Header comment: THE table for both clients; Android maps onto it.

**Tests:** every entry's exact text; `dupWhere('Bohrmaschine', [])` → `Bohrmaschine`; `dupLead` per signal; `nothing about duplicates says AI` (MW4) over every exported string and every function's output with sample arguments, `/\bAI\b/`.

**Commit:** `feat(ui): duplicate wording table` — the paths above.

---

## Task 11: P3 — web: the pure state and the query

**Files:** create `ui/web/src/routes/items/duplicateState.ts` + `.test.ts`, `useDuplicates.ts` + `.test.tsx`.

**Interfaces:**

```ts
export const DUPLICATE_DEBOUNCE_MS = 500
export const MIN_NAME_CHARS = 3
export function duplicateProbe(form: Pick<ItemForm, 'name' | 'description' | 'properties' | 'tags' | 'number'>): DuplicateProbe | null
export function visibleMatches(answer: { for: string; matches: DuplicateMatch[] } | undefined, current: string, dismissed: ReadonlySet<string>): DuplicateMatch[]
export function addCount(m: DuplicateMatch, quantity: number): number | null
export function useDuplicates(inv: string, probe: DuplicateProbe | null, enabled: boolean): { for: string; matches: DuplicateMatch[] } | undefined
```

**Behaviour:** `duplicateProbe` → `null` when the trimmed name is under 3 characters and there is no tag and no number; tags are the form's tags plus the trimmed number when non-empty. `useDuplicates` debounces the words (name, description, properties) by 500 ms but sends the current tags at once (the body is the debounced words plus the live tags), no `placeholderData`, `retry: false`, any error → `undefined`; it returns the answer tagged with the JSON of the body it was asked for. `visibleMatches` → `[]` unless `answer.for === current`; drops dismissed ids. `addCount` → `quantity` when `m.add_offer && quantity >= 1`, else `null`.

**Tests:** `an answer to other words shows nothing` (MW3); dismissed rows drop, others stay; `addCount` for `add_offer` false, quantity 0, quantity 3; probe null at `Bo`, non-null at `Bo` with a tag; the number joins the tags; the hook: one request after 500 ms of typing (fake timers), a tag added asks without waiting, a 501 yields `undefined`, disabled asks nothing.

**Commit:** `feat(ui): duplicate state and query` — the four paths.

---

## Task 12: P3 — web: the rows on New item, **Add**, **Undo**

**Files:** create `ui/web/src/routes/items/DuplicateHints.tsx`, `NewPage.duplicates.test.tsx`; modify `NewPage.tsx`, `useItem.ts` (`useAddToQuantity(inv)`: PATCH `{ quantity_delta }`, invalidates the item's queries), `DetailPage.tsx`, `DetailPage.test.tsx`.

**Behaviour:** `NewPage` gains a `duplicates?: boolean` prop (default `true`; bulk intake passes `false`), computes the probe, calls `useDuplicates(inv, probe, duplicates && caps.write)`, keeps `dismissed` in `useState`, and renders `<DuplicateHints>` directly under the Name `TextInput`. Each row: the match's thumbnail `<img src={thumb_url}>` when it has an image, the lead in bold, `dupWhere(name, path)`, **Open** as `<a href="/inv/{inv}/items/{id}" target="_blank" rel="noopener">`, **Add n to it** when `addCount` is non-null, and an ✕ `ActionIcon` with `aria-label="Not the same"`. Quiet styling: dimmed text, no alert colour, no `role="alert"`. **Add** → `useAddToQuantity` with `n`; success → `navigate({ to: '/inv/$inv/items/$id', params, replace: true, state: { added: n } })`; failure → `dupAddFailed(name)` under that row, form intact. `DetailPage` reads `added` from router state: a line `dupAdded(name)` with **Undo** (PATCH `{ quantity_delta: -added }`) → `dupUndone`/`dupUndoFailed`; the line is gone after Undo or on leaving.

**Tests (`NewPage.duplicates.test.tsx`, MSW):**
- `shows the maybe row for a same-name answer` (text `You may already have this:` and `Bohrmaschine, in Garage › Regal A`); `same` for a tag answer; `product` for a barcode answer.
- `add sends quantity_delta and creates nothing` (MW1, MW2): quantity field 2, **Add 2 to it** → the PATCH body equals `{ quantity_delta: 2 }` exactly, the `POST …/items` handler's call counter is 0, and the router lands on the item. Decisive: the body is captured in the MSW handler, not through the mutation hook; the counter is the handler's own.
- `not the same hides the row for this form`; `saving with a row showing creates the item`; `no add for a tag match`; `open is a new tab` (`target="_blank"`, `rel` contains `noopener`); `duplicates={false} asks nothing`.
- `DetailPage.test.tsx`: `added line undoes with a negative delta` (body `{ quantity_delta: -2 }`, then `Bohrmaschine is back as it was`); `undo failure says so`.

**Commit:** `feat(ui): duplicate hints on New item` — the six paths.

---

## Task 13: P3 — must-run batch, the CSP pass, gate, merge

**Files:** `scripts/mut-ui-dup.sh`.

**Steps:** MW1, MW2 in one call (red); the web gate; a real-browser pass under the CSP (the UI container against an API with P1 on it, Playwright via `PLAYWRIGHT_MODULE`): the New item page mounts with no CSP violation in the console, and **Open** opens a second page at the item URL. PR body lists MW3, MW4 not run. `gh pr diff --name-only` = Tasks 10–13's paths. Merge.

**Commit:** `test(ui): duplicates must-run batch` — `scripts/mut-ui-dup.sh`.

---

## Task 14: P4 — Android: `DuplicateCopy`, the pure state, the repository

**Files:** create `app/shared/src/commonMain/kotlin/com/taldro/app/vm/Duplicates.kt`, `commonTest/.../vm/DuplicatesTest.kt`, `DuplicateCopyMappingTest.kt`; modify `repo/ItemRepository.kt`.

**Interfaces:**

```kotlin
object DuplicateCopy { const val SAME; const val PRODUCT; const val MAYBE; const val OPEN; const val DISMISS; const val UNDO
    fun lead(signal: DuplicateSignal): String; fun where(name: String, path: List<PathEntry>): String
    fun add(n: Int): String; fun added(name: String): String; fun undone(name: String): String
    fun addFailed(name: String): String; fun undoFailed(name: String): String }
fun duplicateProbe(name: String, description: String, properties: Map<String, String>, tags: List<String>, number: String?): DuplicateProbe?
data class DuplicateAnswerFor(val probe: DuplicateProbe, val matches: List<DuplicateMatch>)
fun visibleMatches(answer: DuplicateAnswerFor?, current: DuplicateProbe?, dismissed: Set<String>): List<DuplicateMatch>
fun addCount(m: DuplicateMatch, quantity: Int): Int?
// ItemRepository
suspend fun findDuplicates(probes: List<DuplicateProbe>): ApiResult<DuplicateAnswer>
suspend fun addToQuantity(id: String, delta: Int): ApiResult<ItemDto>   // UpdateItem(quantityDelta = delta)
```

**Behaviour:** identical to Task 11's functions; `where` uses `PlaceCopy.path`.

**Tests:** `every_word_is_the_web_s_word` (MAA3, every string of Decided question 1 character for character, including `where` with an empty path and `add(12)`); `nothing_about_duplicates_says_AI`; `a_dismissed_row_stays_dismissed` (MAA4); `an_answer_to_other_words_shows_nothing`; `add_count_needs_the_offer_and_a_quantity`.

**Commit:** `feat(app): duplicate wording and state` — the four paths.

---

## Task 15: P4 — Android: the draft screen asks, shows, adds; the item screen undoes

**Files:** modify `vm/DraftViewModel.kt`, `vm/ItemViewModel.kt`, `ui/screens/DraftScreen.kt`, `ui/screens/ItemScreen.kt`, `ui/nav/Routes.kt` (`ItemRoute(id, added: Int = 0)`), `ui/nav/TaldroNavHost.kt`, `ui/TestTags.kt`; create `commonTest/.../vm/DraftDuplicateTest.kt`, `androidTest/.../DraftDuplicateRowTest.kt`.

**Behaviour:** `DraftViewModel` gains a `dupWords` flow beside `placeWords`, fed from the same field setters (name, description, properties, tags, number), debounced 500 ms for words and immediate for tags, asking `findDuplicates(listOf(probe))`; state gains `duplicates: DuplicateAnswerFor?` and `dismissed: Set<String>`; any failure is no hint; a retake keeps both. `dismiss(id)`; `add(match)` → `addToQuantity(match.id, n)` → success emits `DraftEvent.Added(itemId, n)`, failure sets `addFailed` on that row; no create. The nav host on `Added`: `navigator.back()` then `navigate(ItemRoute(id, added = n))`. `DraftScreen` draws the rows under *What it is* (`DuplicateRow`: thumbnail, lead, where, **Open** pushing `ItemRoute(id)` over the draft — its view model survives on the back stack — **Add n to it**, ✕ with `contentDescription = "Not the same"`), test tags `DUP_ROW`, `DUP_OPEN`, `DUP_ADD`, `DUP_DISMISS`, `ITEM_ADDED`, `ITEM_ADDED_UNDO`. `ItemScreen` with `added > 0` shows the added line with **Undo** (`ItemViewModel.undoAdd(n)` → `addToQuantity(id, -n)` → `undone` / `undoFailed`).

**Tests:** `DraftDuplicateTest` (fake repository): `add_sends_a_delta_and_creates_nothing` (MAA1, MAA2: the fake records `addToQuantity("i1", 2)` and no `setQuantity`; `created` empty; one `Added` event); `a_tag_asks_without_waiting`; `a_stale_answer_is_dropped`; `a_failed_ask_is_no_hint`; `a_retake_keeps_the_dismissals`. `DraftDuplicateRowTest` (Compose, compiled here, run in Task 16): the row shows lead and where; **Add** absent for `add_offer = false`; ✕ removes the row.

**Commit:** `feat(app): duplicate hints on the draft screen` — the nine paths.

---

## Task 16: P4 — flows 04 and 13, the one emulator run, gate, merge

**Files:** modify `app/e2e/flows/04-create-item-properties.yaml`, `13-create-and-tag.yaml`; create `scripts/mut-app-dup.sh`.

**Behaviour:** flow 04 creates its item, then opens a second New item with the same name, asserts `DUP_ROW` containing `You may already have this:`, taps **Add 1 to it**, and asserts the item screen shows `Added to <name>` and the quantity raised by one. Flow 13 types a tag another item holds and asserts `You already have this:` before the save. Both against staging, so **P2 must be deployed first** (`curl -s -o /dev/null -w '%{http_code}' -X POST https://staging.api.taldro.com/api/v1/inventories/<inv>/duplicates …` answers not 501).

**Steps:** MAA1, MAA2 in one call (red); the Android gate; one emulator run `w0-build feat/app-duplicates 'app/e2e/run.sh 04,13,22; echo "EXIT=$?"'` — the log must say "Flows Passed" for all three, plus the Compose tests. PR body lists MAA3, MAA4 not run. `gh pr diff --name-only` = Tasks 14–16's paths. Merge.

**Commit:** `test(app): duplicate flows` — the three paths.

---

## Task 17: P5 — the 501 leaves the document; captures; parity

**Files:** modify `api/src/items/duplicates.rs` (drop the 501 response row), `api/tests/openapi.rs`, `api/openapi.json`, `ui/web/src/api/schema.d.ts`, generated Kotlin, `docs/superpowers/specs/web-parity-checklist.md`; create `ui/web/scripts/duplicate-shots.mjs`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/DuplicateShotsTest.kt`, `docs/superpowers/specs/web-parity-shots/duplicates.md`, 16 PNGs `DU01…DU04-{web,android}-{light,dark}.png` (DU01 `dup.same`, DU02 `dup.product`, DU03 `dup.maybe` with **Add**, DU04 `dup.added` with **Undo**).

**Behaviour:** the openapi test's error-code row for the path no longer has 501; regenerate both clients and the schema. Web captures with Playwright against MSW fixtures; Android through the Compose test's capture rule, both themes. Parity rows: `DuplicateHints`/`DetailPage` added line ↔ `DuplicateRow`/`ItemScreen` added line, one row per DU id.

**Commit:** `docs: duplicate captures and parity` — the paths above.

---

## Task 18: P5 — the whole gate and the PR checklist

**Steps:** API, web and Android gates on the P5 branch, each `EXIT=0` on the pushed sha. `gh pr diff --name-only` = Task 17's paths. Merge with the checks green.

**PR checklist (every PR body of this plan carries the relevant lines):**
- [ ] Branch from current `main`; only this PR's tasks' paths in `gh pr diff --name-only`.
- [ ] Must-run mutations run in ONE batch, each red; the rest listed "not run".
- [ ] `openapi.json`, `.sqlx/`, `schema.d.ts`, generated Kotlin regenerated, never hand-edited (P0: proven unchanged).
- [ ] No migration, no dependency, no "AI" string, no `GET /server` change.
- [ ] P0: the calibration table and the chosen `DUP_FLOOR` (or `None`) in the PR body.
- [ ] P2: the Task 6 fixture counts; the staging timings and the re-entry check on #378.
- [ ] P4: the emulator ran once, flows 04, 13, 22, "Flows Passed".
- [ ] Gate on the build host, `EXIT=0`, sha matches the pushed commit; checks green before `gh pr merge --squash`.

---

## Spec coverage

Moments and trigger — Tasks 11, 15. Signals, normalisation, vetoes, box, trash — Tasks 1, 7. Threshold and calibration, fallback — Tasks 2, 3. Hint copy and actions — Decided question 1, Tasks 10, 12, 14, 15. Add to quantity — ruling 2, Tasks 4, 12, 15. Dismissal — Tasks 11, 14. Cost and naming — Global Constraints, Tasks 10, 14. Performance and metrics — Task 8, Decided question 14. The route and the bulk seam — Tasks 4, 8, Decided question 12. Testing and emulator — Tasks 3, 7, 8, 12, 15, 16. Rollout — the PR table. Deferred: persistent dismissal (ruling 1), photo signal, inventory sweep, other Android create paths, within-batch duplicates.
