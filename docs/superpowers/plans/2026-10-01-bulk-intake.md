# Bulk intake — one photograph of a shelf becomes several drafted items — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ship issue #376. **AI add several** on both clients: one photograph goes to one new route, `POST /inventories/{inv}/ai/bulk`; the server orients and resizes it once, asks the provider for at most `cap` detections, normalises each exactly like a single draft, cuts a JPEG crop per detection from the same bitmap the provider saw, chooses one batch place, and charges one AI action per detection kept (at least one). The client shows a review list where keep is the default and saves item by item, each row at most once. Nothing about the photo or the crops is stored by the route. The release is gated on a measured recall of at least 0.70 and a per-item precision of at least 0.85 on a calibration set, measured before any API build task starts.

**Architecture:** API — new `api/src/ai/bulk.rs` (the pure core: `prepare`, `normalise`, `crop_rect`, `cut`, the plan switch, then the DTOs and the handler); `api/src/ai/prompt.rs` gains `BULK_SYSTEM`, `bulk_user` and `bulk_schema()`; `api/src/ai/provider.rs`'s `Completion` gains a per-call `timeout`; `api/src/ai/ledger.rs` gains `Kind::Bulk`, `reserve_weighted` and `settle_actions`, and every action counter reads `sum(actions)`; `api/src/plan/cover.rs` gains `headroom`; `api/src/items/placement.rs` gains `PlacementRule::Given`; one additive migration; `deadline_for` gains a bulk arm, and so does the UI proxy's own `proxy::deadline_for`. Web — `ui/web/src/routes/items/bulkCopy.ts` is THE wording table for both clients; `bulkState.ts` is the pure review state and the save runner; `SeveralPage.tsx` is the capture, the wait and the review at `/inv/$inv/items/several`. Android — `ai/BulkCopy.kt` maps onto the web table; `vm/BulkReview.kt` is the pure state, `vm/BulkViewModel.kt` drives it, `platform/BulkReviewStore.kt` is the app-private cache, `ui/screens/BulkScreen.kt` is the surface. No new dependency anywhere.

**Tech Stack:** API — Rust 2024, axum 0.8 + `utoipa-axum`, sqlx 0.8 (`#[sqlx::test]`, offline macros), the `image` crate already in `images::decode`, `cargo-nextest`. UI proxy — `ui/server` (axum, hyper client). Web — TypeScript 5.9 strict, React 19.2, `@mantine/core` 8.3.18, `@tanstack/react-query` 5.90.12, `@tanstack/react-router` 1.133.15, `openapi-fetch` over `ui/web/src/api/schema.d.ts`, Vitest 3.2.4 + Testing Library + MSW 2.12.4, Playwright via `PLAYWRIGHT_MODULE`. Android — Kotlin Multiplatform, Compose Multiplatform, the generated ktor client, `:shared:testDebugUnitTest`, `:androidApp:connectedDebugAndroidTest`, Maestro.

**Spec:** `docs/superpowers/specs/2026-10-01-bulk-intake-design.md` (merged as b1074ea2, issue #376), the whole document. It rests on `2026-09-17-ai-first-release-design.md`, `2026-09-22-find-by-photo-design.md` and `2026-09-25-where-does-this-belong-design.md`; the code they produced is the model for every piece here (`api/src/ai/find.rs` for the handler, `api/src/items/placement.rs` for the vote, `ui/web/src/ai/FindByPhoto.tsx` and `vm/FindViewModel.kt` for the clients). Working rules: `CLAUDE.md`, *How lanes work*.

## Coordinator rulings

1. **Price (2026-10-01):** one AI action per item drafted, at least one per photo, as the spec says (D2). Accepted.
2. **Timeout (2026-10-01):** the UI proxy's global upstream timeout is NOT raised. The bulk route gets its own deadline in the API's `deadline_for` (70 s, like find's arm) and its own per-route deadline in the UI proxy (75 s). The proxy already supports a per-route deadline — `ui/server/src/proxy.rs::deadline_for` has the import's arm keyed on method and exact path — so Task 8 adds a second arm there; no global change and no new mechanism.
3. **Calibration gate (2026-10-01):** the first tasks are the calibration set and its run (about 40 photos: Wikimedia Commons, Open Images V7 and owner-household placeholders; the photos outside the repo, the source list, licences and truth committed). Recall ≥ 0.70 and per-item precision ≥ 0.85 must hold before any API build task (Task 4 onward) starts. Task 3 says what changes, in which order, when it fails.
4. **Plan gating — owner ruling (2026-10-01):** bulk intake is available on EVERY plan with AI, "for now". It stays one server-side check behind one named switch, `ai::bulk::BULK_ON_EVERY_AI_PLAN`, defaulting to `true` (every AI plan), so a later move to Teams-only is the one-line change `true` → `false`. Decided question 1 records the mechanism.

---

## Global Constraints

Every task inherits these; they are not repeated.

- **Calibration gates everything.** PR B0 (Tasks 1–3) merges with its measured numbers in `ai/eval/results/`. No branch of B1–B5 is cut until the coordinator has read those numbers and they pass (≥ 0.70 recall, ≥ 0.85 precision on Sonnet 5 at the shipped cap). If they fail after Task 3's remediation ladder, the plan stops and the numbers go on #376.
- **Contract first.** PR B1 (Task 4) is the contract and nothing else: the DTOs, `POST /inventories/{inv}/ai/bulk` answering `501 not_implemented`, `ai.bulk` on `GET /server`, `PlacementRule::Given`, the `plan_no_bulk` reason, the regenerated `api/openapi.json`, both generated clients (`mise run ui:client`, `mise run app:client`) and `ui/web/src/api/schema.d.ts`. B2 (API), B3 (web) and B4 (Android) start from B1 on `main`, in parallel — three lanes, the cap — and the clients answer the `501` window with `bulk.failed`. No client task regenerates or hand-edits the schema.
- **Migration number.** `0017_printer_margins.sql` is the highest on `main` today; this plan writes **`0018_ai_usage_bulk.sql`**. If another lands first, take the next free number and say so in the PR body. Migrations are additive.
- **ONE wording table, the web's.** Every user-visible string of this feature is in `ui/web/src/routes/items/bulkCopy.ts` (Decided question 9 is that file as a table). Android's `app/shared/src/commonMain/kotlin/com/taldro/app/ai/BulkCopy.kt` maps onto it id for id and writes no wording of its own; `BulkCopyMappingTest.kt` asserts it. The spending controls join `AI_SPENDING_CONTROLS` (web) and `AiCopyMappingTest` (Android).
- **Nothing heavy on the workstation.** Every cargo, npm, Gradle, emulator and eval gate runs on the build host: push, then `w0-build <git-ref> '<cmd>; echo "EXIT=$?"'`; read the `w0-build: <ref> = <sha>` line (must be the pushed commit) and the `EXIT=` line. Never pipe a gate into `tail`/`head`/`grep`/`jq`. Wait for a queued slot in the foreground. Formatting: `w0-fmt <git-ref> <path>… | git apply`, committed as `style(api): format`, `style(ui): prettier` or `style(app): ktlint format`. Each `w0-build` run has its own Postgres with migrations applied (`$W0_BUILD_PG`); never `createdb` on `taldro-postgres`. Anything longer than two lines goes into a committed script, run as `bash scripts/<name>.sh`.
- **Stage by explicit path.** Never `git add -A`, `git add .` or `git commit -a`. Before every merge `gh pr diff <n> --name-only` must list only the paths the PR's tasks name; anything else is rebased out. Merge gate: `gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"` in the foreground, then `gh pr merge --squash <url>`. No auto-merge. On a conflict in `api/openapi.json`, `api/.sqlx/` or a generated client, take `main` and rerun the generator.
- **Mutations.** Every rule ships with a test that fails when the rule is removed. The table below names one per rule; **bold** ids are MUST-RUN: the lane runs them, batched in ONE script and ONE `w0-build` call per PR (apply, run the named test, record red/green, revert), and lists the rest in the PR body as "not run". A substitution that no longer matches is applied by hand and the PR body says so.

  | # | Rule | Task | PR | Mutation | Test that must break |
  |---|---|---|---|---|---|
  | **MB1** | No more than `cap` detections survive normalise | 2 | B0 | `normalise` skips `truncate(cap)` | `bulk::tests::an_answer_over_the_cap_keeps_the_first_cap_and_says_more` |
  | **MB2** | No serial or barcode in a bulk draft (D8) | 2 | B0 | drop `draft.serial = None` | `bulk::tests::a_bulk_draft_never_carries_a_serial_or_barcode` |
  | MB3 | Crop padding and the 64 px floor | 2 | B0 | `PAD_PERMILLE = 0` | `bulk::tests::a_crop_is_the_box_padded_by_a_tenth_and_clamped` |
  | MB4 | The scorer matches one-to-one | 3 | B0 | allow a truth row to match twice | `ai_eval::tests::two_drafts_of_one_thing_count_once` |
  | **MC1** | A server with no provider offers no bulk | 4 | B1 | `bulk: true` in `AiInfo::from` | `ai_server`: `a server with no provider offers no bulk` |
  | MC2 | The contract window answers 501 and spends nothing | 4 | B1 | reserve before the 501 | `bulk_contract`: `the route answers 501 and writes no ai_usage row` |
  | **MW1** | One action per detection kept, at least one | 7 | B2 | settle with `granted` instead of `kept` | `bulk_money`: `three found under a cap of twelve spend three` |
  | **MW2** | Every counter reads `sum(actions)` | 5 | B2 | `plan/charge.rs` back to `count(*)` | `bulk_money`: `two bulks against an allowance of ten never spend more than ten` |
  | **MW3** | The grant is clamped to the allowance under the lock | 6 | B2 | `reserve_weighted` inserts `want` instead of `granted` | `bulk_money`: `two bulks against an allowance of ten never spend more than ten` |
  | **MW4** | The cap includes the item headroom | 7 | B2 | `want = MAX_DETECTIONS`, headroom ignored | `bulk_money`: `three items of headroom draft three` |
  | **MW5** | The photo and the crops reach no table | 7 | B2 | `images::store` the first crop onto the parent item | `bulk_privacy`: `nothing of the photograph or its crops is stored` |
  | **MW6** | `parent_id` must be a live item of THIS inventory | 7 | B2 | drop `and inventory_id = $2` from the parent lookup | `bulk_scope`: `a parent from another inventory is 404 and spends nothing` |
  | MW7 | The cap is obeyed when the provider ignores it | 7 | B2 | the handler calls `normalise(…, MAX_DETECTIONS, …)` | `bulk_money`: `twelve answered under a grant of five keep five` |
  | MW8 | A kept failure settles at one | 5 | B2 | `settle_actions` skipped on failure | `bulk_money`: `a timeout keeps one action, a refusal keeps none` |
  | MW9 | The taste and the daily cap count actions | 5 | B2 | taste counter back to `count(*)` | `bulk_money`: `a bulk of five spends five tastes` |
  | MW10 | Settle never raises a row above its reservation | 5 | B2 | drop `least(actions, …)` | `bulk_money`: `settle cannot raise the reservation` |
  | MW11 | The batch place: given, vote, newest, top | 7 | B2 | the vote needs a strict majority | `bulk`: `half of the votes decide the batch place` |
  | MB5 | Crops come from the oriented photo | 2 | B0 | `prepare` skips `apply_orientation` | `bulk::tests::a_rotated_photo_crops_the_same_rectangle` |
  | MW13 | The bulk deadline is 70 s, on that path only | 7 | B2 | `is_bulk_path` accepts a longer path | `lib::tests::only_the_bulk_path_gets_the_bulk_deadline` |
  | MW14 | `TALDRO_AI_BULK_TIMEOUT` ≥ 5 s under the route | 7 | B2 | bound `<= BULK_TIMEOUT` | `config`: `a bulk timeout within five seconds of the route is refused` |
  | MW15 | The plan switch | 6 | B2 | `bulk_allowed` returns `true` always | `bulk::tests::teams_only_refuses_home_and_the_taste` |
  | MW16 | The proxy gives the bulk path 75 s, only it | 8 | B2 | arm matches any `/ai/` path | `ui/server` `proxy`: `only_a_post_to_the_bulk_path_gets_the_bulk_deadline` |
  | **MS1** | Web: a row is created at most once | 10 | B3 | `saveAll` drops the `createdId` skip | `bulkState.test`: `a retry after a failure creates each row once` |
  | **MS2** | Web: a given place is never replaced | 10 | B3 | `parentFor` prefers `row.placement` | `bulkState.test`: `every row saves into the given box` |
  | MS3 | Web: the item limit stops the rest | 10 | B3 | `saveAll` continues on `plan_items_exceeded` | `bulkState.test`: `the item limit stops the save` |
  | MS4 | Web: every spending control says AI | 9 | B3 | drop `AI` from `BULK_ENTRY` | `copy.test`: `every control that spends an AI action says AI` |
  | **MA1** | Android: a row is created at most once | 13 | B4 | `saveAll` drops the `createdId` skip | `BulkReviewTest`: `a retry after a failure creates each row once` |
  | **MA2** | Android: a given place is never replaced | 13 | B4 | `parentFor` prefers `row.placement` | `BulkReviewTest`: `every row saves into the given box` |
  | **MA3** | Android: the cached review is wiped on sign-out | 13 | B4 | remove `parts.bulkReview?.clear()` from `Session.wipe` | `SessionTest`: `sign-out wipes the cached bulk review` |
  | MA4 | Android: the cache expires after 24 h | 13 | B4 | `MAX_AGE` 48 h | `BulkReviewStoreTest`: `a review older than a day is not restored` |
  | MA5 | Android says exactly what the web says | 12 | B4 | change one `BulkCopy` string | `BulkCopyMappingTest` |
  | **MS5** | Crops reach no page storage and no blob, under the real CSP | 15 | B5 | write the first crop's data URL to `sessionStorage` | `csp-smoke`: `a crop reached page storage` |

  PR B2 runs **six** (MW1–MW6, MW2 and MW3 against the same test): three money, one data, one privacy, one isolation — the ruling's list, and privacy and isolation have no other net on this route.
- **The emulator runs once per PR**, at the end, for the affected flows only. B4 → `04,05,22` (the capture stage and the item screen it touches); B5 → the new `26-bulk-intake` plus `22`. B0–B3 run no flow. Android flows target staging, so B5's run happens after B2 has deployed.
- **Builders dispatch no subagents.** Lanes count against the cap of three build lanes, API lanes included.
- **One adversary pass before the release** (Task 16 hands the coordinator its scope). The coordinator dispatches it; no lane does.
- **No new dependency.** No task changes `api/Cargo.toml`, `ui/server/Cargo.toml`, `ui/web/package.json`, its lockfile or `app/gradle/libs.versions.toml`.

---

## Decided questions

1. **Plan gating — settled by the owner (2026-10-01): every plan with AI, for now.** Implemented as `pub const BULK_ON_EVERY_AI_PLAN: bool = true;` in `api/src/ai/bulk.rs`, read in one place (`ledger::reserve_weighted` through `bulk::bulk_allowed`). `false` would mean Teams and Enterprise plans plus `TALDRO_AI_ACCESS=all` instances (a self-hoster's own model), with Home and the taste answering `403 plan_no_bulk`. The reason code ships in the contract now (a deviation from the spec's "no new reason codes") so a later Teams-only ruling changes no contract and no client. `GET /server`'s `ai.bulk` does not read the switch: plan is per inventory.
2. **The grant is decided under the ledger's lock.** The handler computes `want = min(12, item headroom)` and `reserve_weighted` returns `granted = min(want, actions left)` from inside the same transaction that counts and inserts. Computing the cap before the lock (spec wording) would let two concurrent bulks each reserve the last ten.
3. **`capped_by`:** `allowance` when `granted < want`; else `items` when `want < 12`; else `photo`.
4. **The photo is kept as the JPEG sent, not as a bitmap.** `prepare` decodes, orients, downsizes to ≤ 2048 px and encodes JPEG q85; those bytes go to the provider; after the answer they are decoded once more for the crops (no EXIF in them, so the axes cannot disagree). A 12 MB bitmap is not held across a 60 s provider call.
5. **Box units:** the prompt asks for thousandths. `TALDRO_AI_BULK_BOX_UNITS=thousandths|pixels` (default `thousandths`) exists for a model that answers pixels of the sent image; Task 3 measures both readings per provider and sets the default the shipped provider needs. An out-of-range, inverted or empty box is `None` (no clamping of overshoot).
6. **Order:** the provider's order is kept (the prompt asks for reading order); the server does not sort.
7. **Settling:** `actions = max(1, kept)`, applied as `least(actions, …)` so a settle can never raise a reservation. A kept failure (timeout, unparsed, upstream with usage) settles 1; a refusal deletes the row. `sweep_abandoned` also sets `actions = 1` on the rows it marks: a dropped handler's call has an unknown size, the spec's rule for unknown size.
8. **Placement under `given`:** the batch place is the parent and the header shows no **Change**; rows may still show **Usually in: X — Put this one there** (a person's choice per row). The vote counts only `likes` answers, as the spec says; `top` answers do not vote.
9. **The wording table** (`ui/web/src/routes/items/bulkCopy.ts`; constant names in brackets). Additions to the spec's table are marked +.

   | id | Text |
   |---|---|
   | `bulk.entry` [`BULK_ENTRY`] | AI add several |
   | `bulk.entryNew` + [`BULK_ENTRY_NEW`] | AI add several from one photo |
   | `bulk.entryHere` [`BULK_ENTRY_HERE`] | AI add several here |
   | `bulk.mode` [`BULK_MODE`] | Several (AI) |
   | `bulk.tryAgain` + [`BULK_TRY_AGAIN`] | Try again with AI |
   | `bulk.title` + [`BULK_TITLE`] | Add several |
   | `bulk.privacy` [`BULK_PRIVACY`] | Everything in the photo is sent to the AI provider. |
   | `bulk.waiting` [`BULK_WAITING`] | Looking for things… up to a minute. |
   | `bulk.cancelled` + [`BULK_CANCELLED`] | Stopped. If the photo had already reached the AI provider, its actions are used. |
   | `bulk.found` [`bulkFound(n)`] | Found {n} things / Found 1 thing |
   | `bulk.more` [`BULK_MORE`] | There is more in this photo than one pass drafts. Save these, then photograph the rest closer. |
   | `bulk.moreAllowance` [`bulkMoreAllowance(n)`] | You have {n} AI actions left, so {n} were drafted. |
   | `bulk.moreItems` + [`bulkMoreItems(n)`] | Your plan has room for {n} more items, so {n} were drafted. |
   | `bulk.none` [`BULK_NONE`] | Nothing to add was found in this photo. |
   | `bulk.failed` [`BULK_FAILED`] | No items this time. |
   | `bulk.addOne` + [`BULK_ADD_ONE`] | Add one item |
   | `bulk.keep` + / `bulk.drop` + / `bulk.edit` + | Keep / Drop / Edit |
   | `bulk.usually` [`bulkUsually(place)`] | Usually in: {place} |
   | `bulk.putThere` + [`BULK_PUT_THERE`] | Put this one there |
   | `bulk.save` [`bulkSave(n)`] | Save {n} items / Save 1 item |
   | `bulk.notSaved` + [`bulkNotSaved(reason)`] | Not saved: {reason} |
   | `bulk.retry` + [`BULK_RETRY`] | Retry |
   | `bulk.labels` [`BULK_LABELS`] | Print a label for each |
   | `bulk.labelsSent` + [`bulkLabelsSent(n, printer)`] | {n} labels sent to {printer} / 1 label sent to {printer} |
   | `bulk.discard` [`bulkDiscard(n)`] | Discard {n} drafted items? The AI actions are already used. |
   | `bulk.noCrop` + [`BULK_NO_CROP`] | No picture of this one. Retake photo for a better one. |
   | `plan.noBulk` + (in `ui/web/src/plan/copy.ts`, `NO_BULK`) | Adding several from one photo is part of the Teams plan. |

   **Try again spends**, so it says AI (the owner's naming rule of 2026-09-22 outranks the spec's bare "Try again"). **Add one item does not spend**: it opens the single new-item form with this photo attached and does not draft; that form's own **AI draft from photo** is the spending control. Both are deviations recorded here. The **Goes in** row and its **Change** reuse `placeCopy.ts`.
10. **Recall at the cap:** per photo, recall's denominator is `min(|truth|, cap)`; a dense shelf that drafts twelve right things of twenty scores full recall, and a separate metric, `more honest`, counts photos with `|truth| > cap` that answered `more: true`. Precision is over all drafted rows.
11. **The gate is the production model's.** It is measured on Sonnet 5 (`claude-sonnet-5`); the w0 lab model's numbers are recorded for self-hosters and do not gate.
12. **Web edit panel:** `NewPage.tsx` exports its form body as `ItemFormBody` (no behaviour change; the existing `NewPage` tests are the guard, unmodified). In the bulk drawer its submit reads **Done** and writes back to the row instead of creating.
13. **Label switch memory:** web `localStorage` key `taldro.bulk.printLabels` (a per-device convenience, wrapped in try/catch); Android `PrintPreference.bulkLabels`. Both separate from the new-item switch.

---

## PRs, lanes and order

```
 PR B0 calibration (Tasks 1–3)  feat/bulk-calibration   — the gate; nothing else starts until it passes
        │ merged + numbers ruled
 PR B1 contract    (Task 4)     feat/bulk-contract      — DTOs, 501, ai.bulk, given, plan_no_bulk, clients
        │ merged
   ┌────┴──────────────┬───────────────────┐   3 lanes (the cap)
 PR B2 API (5–8)     PR B3 web (9–11)     PR B4 Android (12–14)
 feat/bulk-api       feat/ui-bulk         feat/app-bulk
   └────┬──────────────┴───────────────────┘
 PR B5 501 out, captures, parity, e2e, CSP (15–16)  docs/bulk-captures
        ▼
 adversary (money · privacy · isolation) → release
```

| PR | Must-run | Emulator |
|---|---|---|
| B0 | MB1, MB2 | — |
| B1 | MC1 | — |
| B2 | MW1–MW6 | — |
| B3 | MS1, MS2 | — |
| B4 | MA1, MA2, MA3 | 04, 05, 22 |
| B5 | MS5 | 26, 22 |

## File map

| Path | PR | Change |
|---|---|---|
| `ai/eval/bulk/manifest.json`, `ai/eval/bulk/fetch.sh`, `ai/eval/README.md` | B0 | create, create, a *Bulk set* section |
| `ai/eval/results/2026-10-0N-bulk.md` | B0 | the measured run |
| `api/src/images/decode.rs` | B0 | `oriented` |
| `api/src/ai/bulk.rs` | B0, B1, B2 | pure core; DTOs + 501; handler |
| `api/src/ai/prompt.rs`, `api/src/ai/provider.rs`, `api/src/ai/anthropic.rs`, `api/src/ai/openai.rs`, every `Completion { … }` literal (`draft.rs`, `find.rs`, `ask.rs`) | B0 | bulk prompt + schema; `Completion.timeout` |
| `api/src/bin/ai_eval.rs` | B0 | `--bulk` |
| `api/src/ai/mod.rs`, `api/src/auth/server_info.rs`, `api/src/items/placement.rs`, `api/src/error.rs`, `api/src/plan/guard.rs`, `api/src/ai/ledger.rs` (`Kind::Bulk`) | B1 | route, `ai.bulk`, `Given`, `PlanNoBulk`, guard row |
| `api/tests/bulk_contract.rs`, `api/tests/ai_server.rs`, `api/tests/openapi.rs`, `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**` | B1 | contract tests and generated files |
| `api/migrations/0018_ai_usage_bulk.sql`, `api/src/ai/ledger.rs`, `api/src/plan/charge.rs`, `api/src/plan/cover.rs`, `api/src/config.rs`, `api/src/lib.rs`, `api/src/ai/fake.rs`, `api/.sqlx/**` | B2 | money, config, deadline |
| `api/tests/bulk.rs`, `api/tests/bulk_money.rs`, `api/tests/bulk_privacy.rs`, `api/tests/bulk_scope.rs`, `api/tests/bulk_refusals.rs`, `api/tests/common/mod.rs`, `.env.example`, `docs/self-hosting.md`, `api/src/items/placement.rs` | B2 | tests, the shelf fixture |
| `ui/server/src/proxy.rs`, `ui/server/tests/proxy.rs` | B2 | bulk upstream deadline |
| `ui/web/src/routes/items/{bulkCopy,bulkState}.ts` (+ tests), `SeveralPage.tsx` (+ test), `routes.tsx`, `NewPage.tsx`, `DetailPage.tsx`, `ui/web/src/ai/{copy.ts,copy.test.ts,useAi.ts}`, `ui/web/src/plan/copy.ts` | B3 | web |
| `app/shared/.../ai/BulkCopy.kt`, `vm/BulkReview.kt`, `vm/BulkViewModel.kt`, `platform/BulkReviewStore.kt` (+ actuals), `ai/AiRepository.kt`, `net/PlanRefusal.kt`, `auth/Session.kt`, `di/AppGraph.kt`, `ui/nav/{Routes,TaldroNavHost}.kt`, `ui/screens/{BulkScreen,DraftScreen,ItemScreen}.kt`, `platform/PrintPreference.kt`, tests | B4 | Android |
| `api/src/ai/bulk.rs` (annotation), `api/tests/{bulk_contract,openapi}.rs`, generated files, `ui/web/scripts/bulk-shots.mjs`, `ui/web/scripts/csp-smoke.mjs`, `app/androidApp/src/androidTest/.../BulkShotsTest.kt`, `app/e2e/flows/26-bulk-intake.yaml`, `app/e2e/fixtures/shelf.jpg`, `docs/superpowers/specs/web-parity-shots/BK0{1..4}-*.png`, `docs/superpowers/specs/web-parity-checklist.md` | B5 | captures, parity, e2e |

---

## Task 1: PR B0 — the calibration set

**Files:** Create `ai/eval/bulk/manifest.json`, `ai/eval/bulk/fetch.sh`. Modify `ai/eval/README.md` (a *Bulk set* section). Branch `feat/bulk-calibration` from `origin/main`.

**The set: 40 entries.** 20 from Wikimedia Commons (CC0, CC-BY, CC-BY-SA; search Commons for shelves, pantries, open toolboxes, drawers, garage walls, bookshelves with objects, open moving boxes from above), 10 from Open Images V7 (CC-BY 2.0, chosen from the validation split's images with ≥ 4 human boxes of catalogue-able classes: Bottle, Mug, Tin can, Toy, Book, Hammer, Scissors, Jar, Box, Kitchen appliance, Camera, Headphones), and 10 owner-household placeholders. Mix: at least 8 photos with more than 12 things, at least 5 open boxes from above, at least 5 with 1–3 things, at least 3 with identical things side by side (D7), at least 2 with a person or a screen in the frame (skip-list checks).

**Manifest shape** (the contract between the set and `ai_eval --bulk`):

```json
{
  "version": 1,
  "photos": [
    {
      "file": "commons-01.jpg",
      "source": "commons",
      "url": "https://upload.wikimedia.org/…",
      "page": "https://commons.wikimedia.org/wiki/File:…",
      "author": "…",
      "licence": "CC BY-SA 4.0",
      "provisional": true,
      "things": [ { "name": "Jam jar", "quantity": 4, "box": [120, 340, 410, 620] } ]
    },
    { "file": "owner-01.jpg", "source": "owner", "url": null, "page": null, "author": "owner",
      "licence": "private", "provisional": false, "things": null }
  ]
}
```

`box` is `[x0, y0, x1, y1]` in thousandths of the photo **as displayed** (EXIF-oriented). `things: null` means "not yet written": `ai_eval` skips the entry and says so. Truth written by the lane is `provisional: true` (the #185 convention). For Open Images entries the lane converts the image's own human boxes (`validation-annotations-bbox.csv`, normalised 0–1 → ×1000) for the classes it covers and adds the things OI did not annotate by eye; the PR body names which boxes came from OI.

**`fetch.sh <dir>`:** for every entry with a `url`, `curl -fsSL` into `<dir>/<file>` unless present, then `sha256sum` printed per file; exits non-zero on any failure. Default dir `~/Pictures/taldro-eval/bulk`. It is a download, not a build: it runs on the workstation, and the lane then `rsync`s the directory to `w0:/mnt/build/taldro-eval/bulk/` for the runs.

**Truth by eye:** the lane fetches locally, opens each photo with the Read tool and writes `things` — a careful person's list of what they would catalogue, applying the spec's *Zero, one, too many* skip list. Owner placeholders stay `things: null`; the PR body asks the owner to drop ten household photos into `~/Pictures/taldro-eval/bulk/owner-NN.jpg` and the truth is written when they exist (they do not block the gate).

**Test:** `bash ai/eval/bulk/fetch.sh` prints 30 hashes and `EXIT=0`; `jq '.photos | length' ai/eval/bulk/manifest.json` is 40; `jq '[.photos[] | select(.things != null) | .things[] | .box | select(.[0] >= .[2] or .[1] >= .[3])] | length'` is 0.

**Commit:** `git add ai/eval/bulk/manifest.json ai/eval/bulk/fetch.sh ai/eval/README.md` — `feat(eval): the bulk intake calibration set`.

## Task 2: PR B0 — the pure core the eval measures

**Files:** Create `api/src/ai/bulk.rs` (pure part). Modify `api/src/ai/mod.rs` (`pub mod bulk;`), `api/src/ai/prompt.rs`, `api/src/ai/provider.rs`, `api/src/ai/anthropic.rs`, `api/src/ai/openai.rs`, `api/src/ai/draft.rs`, `api/src/ai/find.rs`, `api/src/ai/ask.rs` (each `Completion` literal gains `timeout: None`), `api/src/images/decode.rs`.

**Interfaces:**

```rust
// provider.rs — per-call override of the client's total timeout. `None` keeps TALDRO_AI_TIMEOUT.
pub struct Completion<'a> { /* existing fields */ pub timeout: Option<std::time::Duration> }
// anthropic.rs / openai.rs: `if let Some(t) = req.timeout { builder = builder.timeout(t) }`,
// and `classify_send(&e, req.timeout.unwrap_or(self.timeout))`.

// images/decode.rs — the whole image, oriented. Run in spawn_blocking under the budget's permits.
pub fn oriented(bytes: &[u8], probe: &Probe) -> AppResult<image::DynamicImage>;

// bulk.rs
pub const MAX_DETECTIONS: u16 = 12;
pub const MAX_TOKENS: u32 = 4096;
pub const SENT_LONG_EDGE: u32 = 2048;
pub const SENT_QUALITY: u8 = 85;
pub const CROP_LONG_EDGE: u32 = 1024;
pub const CROP_MIN_SHORT_EDGE: u32 = 64;
pub const PAD_PERMILLE: u32 = 100; // 10 % of the box on every side
pub const MAX_QUANTITY: i32 = 99;

#[derive(Clone, Copy, Debug, PartialEq, Eq)] pub enum BoxUnits { Thousandths, Pixels }

pub struct Prepared { pub jpeg: Vec<u8>, pub width: u32, pub height: u32 }
/// Decode, orient, shrink to ≤ SENT_LONG_EDGE (never enlarge), encode JPEG q85. Blocking.
pub fn prepare(bytes: &[u8], probe: &Probe) -> AppResult<Prepared>;

#[derive(Deserialize)] pub struct RawBulk { #[serde(default)] pub detections: Vec<RawDetection>, #[serde(default)] pub more: bool }
#[derive(Deserialize)] pub struct RawDetection {
    #[serde(flatten)] pub draft: draft::RawDraft,
    #[serde(default = "one")] pub quantity: i64,
    #[serde(default)] pub bbox: Option<Vec<f64>>,
}
pub struct Detected { pub draft: AiDraft, pub quantity: i32, pub bbox: Option<[u16; 4]> }
pub struct Normalised { pub detections: Vec<Detected>, pub more: bool }

pub fn normalise(raw: RawBulk, cap: u16, units: BoxUnits, sent: (u32, u32), model: &str, generic: bool) -> Normalised;
pub fn crop_rect(bbox: [u16; 4], width: u32, height: u32) -> Option<(u32, u32, u32, u32)>;
/// Cut `rect` from the decoded sent JPEG, shrink to ≤ CROP_LONG_EDGE, encode JPEG q85. Blocking.
pub fn cut(img: &image::DynamicImage, rect: (u32, u32, u32, u32)) -> AppResult<(Vec<u8>, u32, u32)>;
pub fn request<'a>(photo: &'a Photo, user: &'a str, timeout: Duration) -> Completion<'a>; // schema_name "bulk"

// prompt.rs
pub const BULK_SYSTEM: &str; pub fn bulk_user(cap: u16, names: &[String]) -> String;
pub fn bulk_schema() -> Box<RawValue>; pub fn bulk_schema_value() -> serde_json::Value;
```

**`normalise` — the rules, in order:**

```rust
pub fn normalise(raw: RawBulk, cap: u16, units: BoxUnits, sent: (u32, u32), model: &str, generic: bool) -> Normalised {
    let mut more = raw.more;
    let mut out = Vec::new();
    for d in raw.detections {
        let quantity = i32::try_from(d.quantity.clamp(1, i64::from(MAX_QUANTITY))).unwrap_or(1);
        let bbox = d.bbox.as_deref().and_then(|b| to_thousandths(b, units, sent));
        // Every single-draft rule, including the refusal of a drafted location. A detection the
        // draft rules refuse (no name) is dropped and NOT counted -- it is not charged.
        let Ok(mut draft) = draft::normalise(d.draft, model, generic) else { continue };
        draft.serial = None;                       // D8, whatever the provider wrote
        draft.barcode = None;
        draft.from_image.retain(|f| f != "serial" && f != "barcode");
        if out.len() == usize::from(cap) { more = true; break; }   // MB1
        out.push(Detected { draft, quantity, bbox });
    }
    Normalised { detections: out, more }
}
```

`to_thousandths`: exactly four finite numbers; `Pixels` divides by the sent width/height and multiplies by 1000, rounded; then each coordinate must be in `0..=1000`, `x0 < x1`, `y0 < y1`, else `None`.

**`crop_rect` — the algorithm:**

```rust
pub fn crop_rect(b: [u16; 4], w: u32, h: u32) -> Option<(u32, u32, u32, u32)> {
    let px = |t: u16, side: u32| (u64::from(t) * u64::from(side) / 1000) as i64;
    let (x0, y0, x1, y1) = (px(b[0], w), px(b[1], h), px(b[2], w), px(b[3], h));
    if x1 <= x0 || y1 <= y0 { return None; }
    let pad_x = (x1 - x0) * i64::from(PAD_PERMILLE) / 1000;
    let pad_y = (y1 - y0) * i64::from(PAD_PERMILLE) / 1000;
    let (cx0, cy0) = ((x0 - pad_x).max(0), (y0 - pad_y).max(0));
    let (cx1, cy1) = ((x1 + pad_x).min(i64::from(w)), (y1 + pad_y).min(i64::from(h)));
    let (cw, ch) = ((cx1 - cx0) as u32, (cy1 - cy0) as u32);
    if cw.min(ch) < CROP_MIN_SHORT_EDGE { return None; }
    Some((cx0 as u32, cy0 as u32, cw, ch))
}
```

**`BULK_SYSTEM`** (model-facing; Task 3 may change only the *Skip* and *Count* paragraphs, and the PR body quotes the diff):

```text
You catalogue a household's things from one photograph of a shelf, a drawer, an open box or a wall,
for a home inventory. Answer with the JSON object the schema describes and nothing else.

List each distinct thing a person would catalogue, in reading order: top to bottom, then left to
right. For each one, the fields follow the same rules as a single item:
- name: what the thing IS, short and generic, two to four words; the brand may go in front when it is
  identifiable and tells the thing apart. No model numbers, colours or sizes in the name.
- description: one plain sentence of what is visible.
- properties: at most five key/value pairs, only what is visible or printed on the thing; brand
  whenever identifiable, never guessed. Keys are lowercase single words. Never where it is kept.
- tags: at most three lowercase search words.
- quantity: identical things side by side are ONE entry with their count; different things are
  separate entries.
- bbox: the thing's box as [x0, y0, x1, y1] in thousandths of the image width and height (0 to 1000),
  x0 < x1 and y0 < y1. For one entry with a quantity, the box around all of them.
- confidence: 0 to 1, how sure you are of the name.
- from_image: the field names you read off the photo rather than inferred.
Never write serial numbers or barcodes. Never guess a room, shelf, box or location in any field.

Skip: the shelf, the furniture, the wall, the floor; packaging around something else; people and
pets; what is shown on a screen or written on paper; anything so small or hidden you could only call
it "object". A closed container whose contents you cannot see is listed as the container.

Count: list at most the number of things the user turn allows. If there are more, list the first
ones in reading order and set more to true; otherwise more is false.
```

`bulk_user(cap, names)`: `"List the things in this photograph, at most {cap}."`, then when `names` is non-empty a blank line, `prompt::FIND_NAMES_HEAD`, the names one per line prefixed `- `, a blank line and `"Name each thing the way this inventory names things."` (D12; the find route's sample, `find::SAMPLE_NAMES`).

**`bulk_schema()`:** `{"type":"object","additionalProperties":false,"required":["detections","more"],"properties":{"detections":{"type":"array","items":{DETECTION}},"more":{"type":"boolean"}}}` where `DETECTION` is a closed object with properties in this order — `name`, `description`, `properties` (the draft's `PROPERTY_PAIR` list), `tags`, `quantity` (`integer`), `bbox` (array of `number`), `confidence`, `from_image` — all required. No numeric constraints anywhere (#250). Built with `schema::Node` like `SCHEMA`.

**Tests** (unit, in `bulk.rs` and `prompt.rs`):
- `an_answer_over_the_cap_keeps_the_first_cap_and_says_more`: 14 valid detections, `more: false`, cap 12 → 12 kept, names are the first 12 in order, `more == true`. Same with cap 5 → 5.
- `a_detection_without_a_name_is_dropped_and_not_counted`: `[{"name":""}, valid, valid]` cap 2 → 2 kept, `more == false`.
- `a_bulk_draft_never_carries_a_serial_or_barcode`: provider sends `serial: "SN1"`, `barcode: "4006381333931"`, `from_image: ["name","serial"]` → both `None`, `from_image == ["name"]`.
- `quantity_is_clamped`: 0 → 1, 250 → 99, missing → 1.
- `boxes`: `[100,200,300,400]` → `Some`; `[300,200,100,400]`, `[0,0,0,10]`, `[-1,0,10,10]`, `[0,0,1001,10]`, three numbers, `NaN` → `None`; `Pixels` with sent `(2000,1000)`: `[200,100,600,500]` → `[100,100,300,500]`.
- `a_crop_is_the_box_padded_by_a_tenth_and_clamped`: box `[100,100,300,300]` on 1000×1000 → `(80,80,240,240)`; box `[0,0,200,200]` → `(0,0,220,220)`; box `[0,0,50,50]` on 1000×1000 (→ 55 px padded) → `None`; box `[0,0,1000,1000]` → whole image.
- `a_rotated_photo_crops_the_same_rectangle`: a JPEG of 400×200 with a red block in its stored top-left, spliced with the orientation-6 APP1 segment (`images/decode.rs`'s test fixture builds that segment; reuse it as a helper) → `prepare` yields 200×400 and the red block lies in the oriented top-right; `crop_rect` + `cut` of that box is predominantly red (mean R > 200, G and B < 60).
- `cut_shrinks_to_the_ceiling`: a 2048×2048 rect → 1024×1024 JPEG.
- `prompt`: `bulk_schema_value()` has `additionalProperties: false` on every object (reuse the draft's closed-object walk); its `detections.items.properties` keys serialise in the order above; `BULK_SYSTEM` contains `"Never write serial numbers or barcodes"` and `"in reading order"`; `bulk_user(5, &[])` contains `"at most 5"` and not `FIND_NAMES_HEAD`.

**Mutations:** MB1 (drop the cap check → `an_answer_over_the_cap…` sees 14; nothing else truncates), MB2 (drop `draft.serial = None` → `Some("SN1")`; `draft::normalise` keeps serials for single drafts, so nothing else nulls it), MB3 and MB5 (not run).

**Commits:** `api/src/images/decode.rs api/src/ai/bulk.rs api/src/ai/mod.rs api/src/ai/prompt.rs api/src/ai/provider.rs api/src/ai/anthropic.rs api/src/ai/openai.rs api/src/ai/draft.rs api/src/ai/find.rs api/src/ai/ask.rs` — `feat(api): the bulk intake core (prompt, normalise, crops)`. Gate: `w0-build feat/bulk-calibration 'cd api && cargo nextest run --lib ai:: images::; echo "EXIT=$?"'`.

## Task 3: PR B0 — `ai_eval --bulk`, the runs, the gate

**Files:** Modify `api/src/bin/ai_eval.rs`. Create `ai/eval/results/<date>-bulk.md`, `scripts/bulk-eval.sh`.

**Interface:** `ai_eval --bulk <manifest> --photos <dir> [--model M] [--limit N] [--cap 12] [--units thousandths|pixels]`. Per photo: read bytes, `probe`, `bulk::prepare`, `bulk::request(&photo, &prompt::bulk_user(cap, &[]), 60 s)` (no inventory names: there is no inventory), `serde_json::from_str::<RawBulk>`, `bulk::normalise(raw, cap, units, …)`, and for each detection with a bbox the `crop_rect`. It also re-reads every raw box under the OTHER unit and reports that IoU, so the box convention is measured, not assumed. Stdout TSV per photo; stderr summary per model.

**Scoring** (the code is the decision):

```rust
/// One-to-one, greedy by IoU: every (truth, draft) pair with name token F1 >= 0.5 and IoU >= 0.3,
/// best IoU first; each truth and each draft used once.
fn match_rows(truth: &[TruthThing], drafted: &[Detected]) -> Vec<(usize, usize, f64)> {
    let mut pairs = Vec::new();
    for (t, tt) in truth.iter().enumerate() {
        for (d, dd) in drafted.iter().enumerate() {
            let Some(b) = dd.bbox else { continue };
            let iou = iou(tt.box_, b);
            if iou >= 0.3 && token_f1(&tt.name, &dd.draft.name, None) >= 0.5 { pairs.push((t, d, iou)); }
        }
    }
    pairs.sort_by(|a, b| b.2.total_cmp(&a.2));
    let (mut ut, mut ud, mut out) = (HashSet::new(), HashSet::new(), Vec::new());
    for (t, d, iou) in pairs { if ut.insert(t) && ud.insert(d) { out.push((t, d, iou)); } }
    out
}
```

Per photo: `recall = matches / min(|truth|, cap)` (capped at 1), `precision = matches / |drafted|` (a photo with zero drafted and zero truth is 1/1; zero drafted and some truth is precision undefined, excluded from precision, recall 0). Summary reports the **micro** recall and precision (sums over photos), quantity exact over matches, mean IoU over matches, `crop contains` (IoU of the padded crop rect over the truth box, computed as intersection/truth area ≥ 0.9), `more honest`, latency p50/p95 (from request start to answer), tokens and cost per photo and per detection, and the photos skipped (`things: null`).

**Test:** `ai_eval::tests::two_drafts_of_one_thing_count_once` (one truth, two drafts of it → 1 match, precision 0.5, recall 1); `a_box_without_iou_is_no_match` (right name, IoU 0.2 → 0); `recall_is_over_the_cap` (20 truth, 12 drafted all right, cap 12 → recall 1.0).

**The runs** (`scripts/bulk-eval.sh <model> <extra args>` holds the env and the command; the provider key is read on w0 from a file the lane copies there with `scp` — `w0:/mnt/build/taldro-eval/.bulk-eval.env`, mode 600, from Bitwarden's Anthropic key used by staging, `bw list items --search anthropic` — and deleted by the script's `trap` on exit):
1. `--limit 5` on `claude-sonnet-5`; read the cost per photo (budget: ~3 USD for the full set).
2. Full set on `claude-sonnet-5`, `--units thousandths`.
3. Full set on the w0 lab model (generic path, `TALDRO_AI_PROVIDER=openai`, endpoint `http://127.0.0.1:8080/v1/chat/completions`), both units reported.

**The gate and the ladder.** Pass = Sonnet 5 micro recall ≥ 0.70 **and** micro precision ≥ 0.85 at cap 12, with p95 latency ≤ 40 s. If it fails, in this order, re-running the full set after each step (at most four full runs, about 12 USD, then stop):
1. **Box convention:** if the other unit's IoU is higher for the provider, set that unit's default for it (Decided question 5) and re-score without a new run.
2. **Prompt:** precision low → read the false positives and extend *Skip*; recall low → read the misses and loosen *Skip* or add the missed kinds to the first paragraph. One revision per run, quoted in the results file.
3. **Cap:** p95 > 40 s, or precision falls on photos with more than 8 drafted → `MAX_DETECTIONS = 8` (the constant and `bulk_user`), re-run.
4. **Model:** only after 1–3, a larger vision model of the same provider is measured once; adopting it changes the cost per action, so the coordinator rules (and the owner on price) before B1.
Still failing → B0 merges the tooling and the numbers anyway (they are the record), and the PR body says **"gate failed — plan stops"**; numbers go on #376.

**Results file:** model id, date, set size (and how many skipped), every metric above for each run, the prompt diff if any, the chosen units and cap, and one line: `GATE: PASS` or `GATE: FAIL`.

**Commits:** `api/src/bin/ai_eval.rs scripts/bulk-eval.sh` — `feat(eval): ai_eval --bulk scores detections and crops`; `ai/eval/results/<date>-bulk.md` (and `api/src/ai/prompt.rs`, `api/src/ai/bulk.rs` if the ladder changed them) — `docs(eval): bulk intake calibration, <model>, <date>`.

**PR B0 checklist:** must-runs MB1, MB2 in one batch; `w0-build feat/bulk-calibration 'mise run check; echo "EXIT=$?"'`; body carries the gate line and the numbers table; `gh pr diff --name-only` shows only Task 1–3 paths. The coordinator rules on the numbers before B1.

## Task 4: PR B1 — the contract

**Files:** Modify `api/src/ai/bulk.rs` (DTOs + 501 handler), `api/src/ai/mod.rs` (`.routes(routes!(bulk::bulk))` on the image-limit router), `api/src/ai/ledger.rs` (`Kind::Bulk` → `"bulk"`; nothing writes it yet), `api/src/auth/server_info.rs` (`AiInfo.bulk`), `api/src/items/placement.rs` (`PlacementRule::Given`, its arm in `suggest_placement`'s metric: `"given"`), `api/src/error.rs` (`PlanNoBulk` → 403, reason `plan_no_bulk`), `api/src/plan/guard.rs` (route row), `api/tests/openapi.rs`, `api/tests/ai_server.rs`. Create `api/tests/bulk_contract.rs`. Regenerate `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**`. Branch `feat/bulk-contract`.

**The DTOs (in full):**

```rust
/// One photograph and, when opened inside a box, that box. The `image` object item create takes.
#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct BulkRequest {
    pub image: ImageWrite,
    /// Opened inside a box: the batch place, never replaced. A live item of this inventory, else 404.
    #[serde(default)]
    pub parent_id: Option<Uuid>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum BulkCap { Photo, Allowance, Items }

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct BulkCrop {
    /// Standard base64 of a JPEG, at most 1024 px on the long edge.
    pub base64: String,
    /// Always `image/jpeg`.
    pub mime: &'static str,
    pub width: u32,
    pub height: u32,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct BulkDetection {
    /// The draft's own DTO and rules; `serial` and `barcode` are always null.
    pub draft: AiDraft,
    /// 1 to 99. Identical things side by side are one detection.
    pub quantity: i32,
    /// Thousandths of the oriented photo, x0 < x1 and y0 < y1; null when none usable came back.
    pub bbox: Option<[u16; 4]>,
    /// Null when `bbox` is null or the padded box is under 64 px on its short edge.
    pub crop: Option<BulkCrop>,
    /// This detection's own likes answer, only when it names a different place than `place`.
    pub placement: Option<Placement>,
    // Reserved for #378: `duplicate`. Not serialised until that design defines it.
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct BulkAnswer {
    /// Reading order. At most the cap.
    pub detections: Vec<BulkDetection>,
    /// The provider saw more than it was allowed to draft.
    pub more: bool,
    pub capped_by: BulkCap,
    /// What the cap was: `detections.len()` never exceeds it.
    pub cap: u16,
    /// The actions this call spent, as settled: max(1, detections).
    pub actions: u32,
    /// The batch place. Rule `given` when `parent_id` was sent. Null: the top level.
    pub place: Option<Placement>,
    pub model: String,
    pub generic: bool,
}
```

`cap` is added to the spec's DTO so `bulk.moreAllowance` / `bulk.moreItems` can say `{n}` without the client inferring it. **Annotation:** `post, path = "/inventories/{inv}/ai/bulk", tag = "ai"`, `Member<Editor>`, `request_body = BulkRequest`; responses `200 BulkAnswer`, then find's `400 401 403 404 413 415 429 502 503` texts with these changes: 403 adds `forbidden: editor or owner required`, `plan_items_exceeded` (at the item limit, like a draft) and `plan_no_bulk` (this plan does not include adding several from one photo); 404 adds "or `parent_id` is not a live item of this inventory"; plus `501 not_implemented`. The 501 handler takes `m: Member<Editor>` and the body (so 400/401/403/404 behave as they will) and returns `Err(AppError::NotImplemented)` before anything else.

**Guard row:** `("POST", "/api/v1/inventories/{inv}/ai/bulk", Class::Create)` with a comment: it exists to create items; refused at the limit like `ai/draft`.

**`AiInfo.bulk`:** `/// Whether POST /inventories/{inv}/ai/bulk exists here: true exactly when a provider is configured.` set from `state.ai.is_some()`. In the 501 window it is `true` where a provider exists: clients show the entry and answer the 501 with `bulk.failed` (the find precedent).

**Tests** (`api/tests/bulk_contract.rs`, `api/tests/ai_server.rs`, `api/tests/openapi.rs`):
- `the_document_publishes_the_route_and_its_answers`: the path exists with exactly `200 400 401 403 404 413 415 429 501 502 503`; `BulkAnswer.required` contains `detections more capped_by cap actions place model generic`; `BulkCap` enum is `["photo","allowance","items"]`; `PlacementRule` enum contains `given`.
- `the_route_answers_501_and_writes_no_ai_usage_row` (MC2): an editor with AI → 501, `select count(*) from ai_usage` = 0, `app.ai().calls()` = 0.
- `a_viewer_is_403`; `an_outsider_is_404`.
- `ai_server`: `a server with no provider offers no bulk` (`ai.bulk == false`), and with the fake provider `true`.
- `openapi.rs` row: `"POST   /inventories/{inv}/ai/bulk            bad_request unauthorized forbidden not_found payload_too_large unsupported_media_type rate_limited not_implemented bad_gateway"` and the guard table test stays green with the new row.

**Generated files:** `w0-build feat/bulk-contract 'mise run api:openapi && mise run ui:client && mise run app:client && git diff --stat; echo "EXIT=$?"'` then bring the diff back with `git diff > <scratch>/bulk-b1.diff` on w0 + `scp` + `git apply` (the find plan's Task 18 pattern), and `git status --short` must show only `api/openapi.json`, `ui/web/src/api/schema.d.ts` and `app/.../api/generated/`. Exhaustive `switch`/`when` over `PlacementRule` in `ui/web/src/routes/items/placeCopy.ts` and `app/.../vm/Placement.kt` get a `given` arm returning the `place.label` row with no reason line (the type check forces it; the arm is part of this PR).

**Commits:** API sources and tests — `feat(api): the bulk intake contract (501)`; generated files — `chore: regenerate clients for the bulk contract`; client arms — `feat(ui,app): placement rule given`. Gate: `mise run check` on w0. Must-run MC1. Merge before B2–B4 are cut.

## Task 5: PR B2 — the weighted ledger

**Files:** Create `api/migrations/0018_ai_usage_bulk.sql`. Modify `api/src/ai/ledger.rs`, `api/src/plan/charge.rs`, `api/.sqlx/**`. Branch `feat/bulk-api` from `main` after B1.

**Migration (in full):**

```sql
-- Bulk intake (#376): one call can spend several actions. Additive: the previous release keeps
-- inserting rows of one action (the default) during the rolling deploy and reads count(*), which
-- under-counts a bulk row only inside that window and only after this release has written one.
alter table ai_usage drop constraint ai_usage_kind_check;
alter table ai_usage add constraint ai_usage_kind_check check (kind in ('draft', 'ask', 'find', 'bulk'));
alter table ai_usage add column actions smallint not null default 1
    check (actions between 1 and 50);
```

**Counters:** the four action counters read `coalesce(sum(actions), 0)` instead of `count(*)`, with `"n!"` / `"actions!"` kept: `reserve_taste`'s per-account and daily counts, `taste_remaining`, and `plan::charge::account`'s grouped query. Nothing else changes in them.

**Settle (in full):**

```rust
/// What a bulk call finally costs. `least`: a settle can lower its reservation and never raise it,
/// whatever a caller passes; `greatest(…, 1)`: a call the provider accepted is never free.
/// A deleted (released) row matches nothing and stays deleted.
pub async fn settle_actions(pool: &PgPool, id: Uuid, actions: u16) -> AppResult<()> {
    sqlx::query!(
        "update ai_usage set actions = least(actions, greatest($2::smallint, 1::smallint)) where id = $1",
        id,
        i16::try_from(actions).unwrap_or(i16::MAX),
    )
    .execute(pool)
    .await?;
    Ok(())
}
```

`sweep_abandoned`'s update gains `, actions = 1` (Decided question 7).

**Tests** (`api/tests/bulk_money.rs`, ledger-level, `#[sqlx::test]`): `settle cannot raise the reservation` (reserve weight 5 via Task 6's function — this file lands with Task 6; for Task 5 write the row by SQL with `actions = 5`, settle 9 → 5; settle 0 → 1); `a bulk of five spends five tastes` (taste 25: insert a taste row with `actions = 5`, then `taste_remaining` = 20); `the daily cap counts actions` (cap 10, one row of 9 → one draft reserves, a second refuses `ai_busy`); `a draft still costs one` (two drafts → `taste_remaining` 23, unchanged behaviour); `sweep sets an abandoned bulk to one`.

**Mutations:** MW9, MW10 (not run); MW2 is run in Task 6's batch against the concurrency test.

**Commit:** `api/migrations/0018_ai_usage_bulk.sql api/src/ai/ledger.rs api/src/plan/charge.rs api/.sqlx api/tests/bulk_money.rs` — `feat(api): ai_usage rows can weigh several actions`. Run `cargo sqlx prepare` on w0 and bring `.sqlx/` back the same way as generated files.

## Task 6: PR B2 — the weighted reservation, the headroom, the switch

**Files:** Modify `api/src/ai/ledger.rs`, `api/src/plan/cover.rs`, `api/src/ai/bulk.rs`, `api/tests/bulk_money.rs`.

**Interfaces:**

```rust
// ledger.rs
pub struct Grant { pub reservation: Reservation, pub granted: u16 }
/// `reserve` for a call that may spend up to `want` actions: one row, `actions = granted`,
/// under the same locks and the same refusals; `granted = min(want, actions left)` is read
/// INSIDE the transaction that inserts, so two concurrent calls cannot both take the last ones.
/// `want == 0` is a caller bug: Internal.
pub async fn reserve_weighted(state: &AppState, user_id: Uuid, inventory_id: Option<Uuid>, kind: Kind, want: u16) -> AppResult<Grant>;

// cover.rs
/// Items this inventory may still gain: min over its limits of `limit - used`; None = unlimited.
pub async fn headroom(conn: &mut PgConnection, plans: &Plans, inventory_id: Uuid, now: OffsetDateTime) -> AppResult<Option<u32>>;
```

**Implementation rule:** `reserve` becomes `reserve_weighted(…, 1).map(|g| g.reservation)`; the three branches take `want` and compute `left`:
- `all`: `left = want`.
- plan: unbounded pool (`period::grant` is `None`) → `want`; else `balance.remaining` (0 → existing `PlanAllowanceUsed`).
- taste: `left = min(taste_actions − used, taste_daily_cap − today)` with the existing refusals when either is ≤ 0.
`granted = min(want, left)`, inserted as `actions`. The insert statements gain the `actions` column.

**The switch (in full, `bulk.rs`):**

```rust
/// Owner ruling 2026-10-01 (#376, D1): every plan with AI, "for now". `true`: every plan with AI may add several from one photo --
/// Home, Teams, Enterprise, the taste, an `all` instance. `false`: Teams and Enterprise plans and
/// `all` instances only; Home and the taste answer 403 `plan_no_bulk`. Teams-only later is this one line.
pub const BULK_ON_EVERY_AI_PLAN: bool = true;

pub fn bulk_allowed(on_every_ai_plan: bool, access: AiAccess, charge: &Charge) -> bool {
    if on_every_ai_plan || access == AiAccess::All {
        return true;
    }
    matches!(charge, Charge::Plan(v) if matches!(v.claims.plan, Plan::Teams | Plan::Enterprise))
}
```

`reserve_weighted` calls it for `Kind::Bulk` only, after `charge::target` and after the `Expired` refusal, before any lock: `if kind == Kind::Bulk && !bulk::bulk_allowed(bulk::BULK_ON_EVERY_AI_PLAN, ai.access, &charge) { return Err(AppError::PlanNoBulk) }`.

**Tests:**
- `bulk::tests::teams_only_refuses_home_and_the_taste` (pure): with `false` — Home plan, `Free` → false; Teams, Enterprise → true; `All` with `Free` → true. With `true` — all true.
- `bulk_money`: `two bulks against an allowance of ten never spend more than ten` — a Home plan key with 10 actions (the `plan/testing.rs` helpers the plan tests use), `reserve_weighted(…, Kind::Bulk, 12)` twice concurrently (`tokio::join!`) → granted sum = 10 (one 10, one refused `plan_allowance_used`, or 10 and 0 → refusal), `select sum(actions)` = 10. Run sequentially too: 10 then refused.
- `a grant is the actions left`: 4 left, want 12 → granted 4, row `actions = 4`.
- `headroom`: Free limit `F`, `F − 3` items → `Some(3)`; a plan with `items: 0` → `None`; two co-owners' Free pools → the smaller.
- `reserve still reserves one` (existing draft tests stay green unmodified — the guard).

**Mutations:** MW2 (charge.rs `count(*)` → the second reservation sees 1 used and grants 9: sum 19 ≠ 10), MW3 (insert `want` → sum 24): both break the same assertion and nothing else bounds the sum, because `settle_actions` only lowers to `kept` and the fake answers 12. MW15 not run.

**Commit:** `api/src/ai/ledger.rs api/src/plan/cover.rs api/src/ai/bulk.rs api/tests/bulk_money.rs api/.sqlx` — `feat(api): weighted AI reservations and the bulk plan switch`.

## Task 7: PR B2 — the handler

**Files:** Modify `api/src/ai/bulk.rs`, `api/src/config.rs`, `api/src/lib.rs`, `api/src/ai/fake.rs`. Create `api/tests/bulk.rs`, `api/tests/bulk_privacy.rs`, `api/tests/bulk_scope.rs`, `api/tests/bulk_refusals.rs`; extend `api/tests/bulk_money.rs`, `api/tests/common/mod.rs` (`shelf_png() -> (Vec<u8>, [[u16; 4]; 4])`: a 1000×800 PNG with four pure-colour rectangles — red, green, blue, yellow — at known thousandth boxes on grey; and `fake_bulk_answer(n)` building a `RawBulk` JSON of n detections over those boxes, cycling).

**Config:** `AiConfig.bulk_timeout: Duration` from `TALDRO_AI_BULK_TIMEOUT` (default `60s`; refused unless `1s ≤ d ≤ BULK_TIMEOUT − 5s`, message `"must be at least 1s and at least 5 s under the 70 s bulk deadline"`); `AiConfig.bulk_box_units: BoxUnits` from `TALDRO_AI_BULK_BOX_UNITS` (`thousandths` default, `pixels`, anything else refused). `for_tests()` sets 60 s and thousandths. Both documented in `.env.example` and `docs/self-hosting.md` in one line each.

**Deadline (`lib.rs`):** `pub const BULK_TIMEOUT: Duration = Duration::from_secs(70);` with the doc "under the UI proxy's 75 s bulk deadline (`ui/server/src/proxy.rs`, `BULK_UPSTREAM_TIMEOUT`)"; `deadline_for` gains `else if method == Method::POST && is_bulk_path(path) { BULK_TIMEOUT.max(configured) }`; `is_bulk_path` is `is_find_path` with `/ai/bulk`.

**The handler, in order** (each step's reason is find's; only the differences are spelled out):
1. `state.ai()` → `AiDisabled`; `ai_limiter.take` → `RateLimited` (the DRAFT's limiter, one take per call).
2. `parent_id`: `select 1 from items where id = $1 and inventory_id = $2 and deleted_at is null` → else `NotFound`. Before any image work and before any reservation.
3. Image: `decode_base64` + `probe` in `spawn_blocking`; budget permits for `probe.cost_mib`; `bulk::prepare` holding them; drop the upload bytes.
4. `retrieve::recent_names(…, SAMPLE_NAMES)`.
5. `want = min(MAX_DETECTIONS, cover::headroom(…).unwrap_or(u32::MAX))`; `want == 0` → `PlanItemsExceeded` from the guard's own count (the guard already refuses at the limit; this is the race's backstop).
6. `ledger::reserve_weighted(…, Kind::Bulk, want)` → `Grant`.
7. `provider.complete(bulk::request(&photo, &prompt::bulk_user(granted, &names), ai.bulk_timeout))`. On `Err(e)`: `settle_failure`, then `settle_actions(id, 1)`, log, `AiUpstream`. On `Ok`: `settle_answer::<RawBulk, _, Infallible>`; `Unparsed` → `settle_actions(id, 1)`, `AiUpstream`.
8. `bulk::normalise(raw, granted, ai.bulk_box_units, (prepared.width, prepared.height), model, generic)`; `settle_actions(id, max(1, kept))`.
9. Crops: permits for the sent JPEG's decode cost; in one `spawn_blocking`, decode `prepared.jpeg` once, `crop_rect` + `cut` per detection; then drop the JPEG and the bitmap. Nothing is written anywhere.
10. Placement: `parent_id` → `Placement { rule: Given, place: describe(parent), likes: 0, of: 0 }`. Per detection `placement::suggest(&state, inv, &PlacementRequest { name, description, properties })`. Without a given place, the vote: among detections whose answer is `Likes`, the place named by `2 * count >= likes_total` (first in reading order on a tie) → `Placement { rule: Likes, place, likes: count, of: likes_total }`; else `newest_box` → `Newest`; else `None`. A detection's own `placement` is its `Likes` answer when its place differs from the batch place's. `placement::describe` and `newest_box` become `pub(crate)`.
11. `duplicates(&state, inv, &mut detections)` — an empty `async fn` with the #378 comment (step 6 of the spec's pipeline).
12. Metrics `taldro_ai_bulk_detections` (histogram) and `taldro_ai_bulk_capped_total{by}`; answer with `cap = granted`, `capped_by` per Decided question 3, `actions = max(1, kept)`.

**Tests** (`#[sqlx::test]`, `App::with_ai*`, the fake answering `fake_bulk_answer`):
- `bulk`: four detections → four crops; each crop decoded is predominantly its rectangle's colour; `serial`/`barcode` null; `kind = 'bulk'` row with `actions = 4`; `zero detections is one action and an empty list`; `half of the votes decide the batch place` (embeddings fake: two of four detections like box A, one box B → A, `likes 2 of 3`; MW11); `a given parent is the batch place and never voted away` (rule `given`, even when all four like box B, and each row's `placement` names B); `no box and no likes is the top level` (`place: null`); `a detection with no usable box has no crop`.
- `bulk_money`: `three found under a cap of twelve spend three` (MW1: fake answers 3 → row `actions = 3`, answer `actions = 3`); `twelve answered under a grant of five keep five` (MW7: allowance 5 → 5 detections, `more`, `capped_by allowance`, `cap 5`); `three items of headroom draft three` (MW4: Free limit with 3 left, fake answers 12 → 3 detections, `capped_by items`, `actions 3`, and the provider's user turn contains `at most 3`); `a timeout keeps one action, a refusal keeps none` (MW8); `the provider is asked for the grant` (`last_prompt` contains `at most 4` with 4 left).
- `bulk_privacy`: `nothing of the photograph or its crops is stored` (MW5): after a 200, for every `bytea`, `text` and `jsonb` column of every table (`information_schema.columns`), no value contains the first 64 bytes of any crop, of the sent JPEG (`app.ai().last_photo()`), or their base64 prefixes; `item_images` row count unchanged; the `ai_usage` row has no content columns beyond tokens, cost, actions.
- `bulk_scope`: `a parent from another inventory is 404 and spends nothing` (MW6: no `ai_usage` row, fake not called); `a trashed parent is 404`; `the vote only sees this inventory` (a second inventory full of items liking its own box → never the batch place).
- `bulk_refusals`: viewer 403; at the item limit `plan_items_exceeded` with no row; `415`, `413` from the image rules; `429` after `drafts_per_min` takes shared with drafts; with `BULK_ON_EVERY_AI_PLAN` untouched a Home plan is 200.
- `lib.rs`: `only_the_bulk_path_gets_the_bulk_deadline` (MW13: `/api/v1/inventories/x/ai/bulk` → 70 s; `/ai/bulk/x`, `/inventories/a/b/ai/bulk`, GET → configured). `config`: MW14 (`65s` accepted, `66s` refused, `0s` refused, `pixels` accepted, `points` refused).

**The 501 goes away from the handler, not the document:** the annotation keeps its `501` line until B5 (the find precedent).

**Commit:** `api/src/ai/bulk.rs api/src/config.rs api/src/lib.rs api/src/ai/fake.rs api/src/items/placement.rs api/tests/bulk.rs api/tests/bulk_money.rs api/tests/bulk_privacy.rs api/tests/bulk_scope.rs api/tests/bulk_refusals.rs api/tests/common/mod.rs api/.sqlx .env.example docs/self-hosting.md` — `feat(api): bulk intake drafts, crops and places a shelf`.

## Task 8: PR B2 — the proxy's bulk deadline, and the PR gate

**Files:** Modify `ui/server/src/proxy.rs`, `ui/server/tests/proxy.rs`, `ui/server/src/config.rs` (doc comment only: the per-route arms).

**Code (in full):**

```rust
/// How long `POST /api/v1/inventories/{inv}/ai/bulk` may take upstream. The API's own deadline for
/// it is 70 s (`api/src/lib.rs`, `BULK_TIMEOUT`); 75 s here so the API, not this proxy, writes the
/// answer a browser sees after an action was spent. Every other path keeps its own deadline.
pub const BULK_UPSTREAM_TIMEOUT: std::time::Duration = std::time::Duration::from_secs(75);

fn is_bulk_path(path: &str) -> bool {
    path.strip_prefix("/api/v1/inventories/")
        .and_then(|rest| rest.strip_suffix("/ai/bulk"))
        .is_some_and(|inv| !inv.is_empty() && !inv.contains('/'))
}
// deadline_for: `else if method == Method::POST && is_bulk_path(path) { BULK_UPSTREAM_TIMEOUT }`
```

**Tests:** `only_a_post_to_the_bulk_path_gets_the_bulk_deadline` (POST bulk → 75 s; GET bulk, POST `/ai/find`, POST `/ai/bulk/x`, POST `/inventories/a/b/ai/bulk` → `cfg.upstream_timeout`); `the_bulk_deadline_is_outside_the_apis_own` (`> 70 s` and `> DEFAULT_UPSTREAM_TIMEOUT`). MW16 not run.

**Commit:** `ui/server/src/proxy.rs ui/server/src/config.rs ui/server/tests/proxy.rs` — `feat(ui): the proxy gives bulk intake its own 75 s deadline`.

**PR B2 checklist:** `scripts/bulk-b2-mutants.sh` (committed on the branch, not merged: removed in the last commit) applies MW1–MW6 one at a time, runs the named test, prints `MWn red|green`, reverts; one `w0-build feat/bulk-api 'bash scripts/bulk-b2-mutants.sh; echo "EXIT=$?"'`; all six red. Then `w0-build feat/bulk-api 'mise run check; echo "EXIT=$?"'`. PR body: the six results, "not run" MW7–MW16, the migration number. `gh pr diff --name-only` ⊆ Tasks 5–8 paths.

## Task 9: PR B3 — the wording table and the naming rule (web)

**Files:** Create `ui/web/src/routes/items/bulkCopy.ts`, `bulkCopy.test.ts`. Modify `ui/web/src/ai/copy.ts` (`AI_SPENDING_CONTROLS` gains `bulk.entry`, `bulk.entryNew`, `bulk.entryHere`, `bulk.mode`, `bulk.tryAgain`, imported from `bulkCopy.ts`), `ui/web/src/ai/copy.test.ts` (count 5 → 10, the exact spellings), `ui/web/src/plan/copy.ts` (+ test: `plan_no_bulk` → `NO_BULK`, and in the answerable set). Branch `feat/ui-bulk` from `main` after B1.

**Content:** Decided question 9, every row, one exported constant or function each, a JSDoc line naming its id. `bulkFound(1)` = `Found 1 thing`; `bulkSave(1)` = `Save 1 item`; `bulkLabelsSent(1, 'Werkstatt')` = `1 label sent to Werkstatt`. `bulkFailureLine(error)` = `answerableRefusal(error) ?? BULK_FAILED` (the 501 falls through).

**Tests:** every id spelled exactly (one `it` per plural function, both forms); `every control that spends an AI action says AI` with 10 entries (MS4); `nothing that does not spend says AI` over `BULK_ADD_ONE`, `BULK_TITLE`, `bulkSave(3)`.

**Commit:** the five paths above — `feat(ui): the bulk intake wording table`.

## Task 10: PR B3 — the review state and the save runner (web, pure)

**Files:** Create `ui/web/src/routes/items/bulkState.ts`, `bulkState.test.ts`. Modify `ui/web/src/ai/useAi.ts` (`useBulkFromPhoto(inv)`: a mutation posting `{ image, parent_id? }` to `/inventories/{inv}/ai/bulk`, invalidating `myAi` on settle, like `useFindByPhoto`).

**Interfaces:**

```ts
export type RowStatus = { kind: 'idle' } | { kind: 'saving' } | { kind: 'saved'; id: string }
  | { kind: 'failed'; reason: string }
export interface Row {
  key: number; draft: AiDraft; name: string; quantity: number
  crop: BulkCrop | null; placement: Placement | null
  kept: boolean; edited: Partial<CreateItemBody> | null
  moveTo: string | null | undefined   // undefined = batch place; null = top level; id = that box
  createdId: string | null; status: RowStatus
}
export interface Review { answer: BulkAnswer; rows: Row[]; place: Placement | null; given: boolean }
export function fromAnswer(answer: BulkAnswer): Review
export function setKept(r: Review, key: number, kept: boolean): Review
export function setName(r: Review, key: number, name: string): Review
export function setQuantity(r: Review, key: number, q: number): Review          // clamped 1..99
export function putThere(r: Review, key: number): Review                       // moveTo = row.placement.place.id
export function changePlace(r: Review, place: Placement | null): Review        // no-op when given
export function applyEdit(r: Review, key: number, body: Partial<CreateItemBody>): Review
export function keptCount(r: Review): number
export function parentFor(r: Review, row: Row): string | null
export type Create = (body: CreateItemBody) => Promise<{ id: string }>
export type Print = (itemId: string) => Promise<void>
export async function saveAll(r: Review, create: Create, onRow: (r: Review) => void, print?: Print): Promise<{ review: Review; stoppedByLimit: boolean; printed: number }>
```

**The two must-run rules (in full):**

```ts
/** The batch place unless the person moved this row. A GIVEN place is the box the screen was
 * opened from: no vote and no row's own likes ever replace it -- only the person's own
 * "Put this one there" (`moveTo`). */
export function parentFor(r: Review, row: Row): string | null {
  if (row.moveTo !== undefined) return row.moveTo
  return r.place?.place?.id ?? null
}

/** Top to bottom. A row that already has an id is never created again: a retry skips it. */
export async function saveAll(r, create, onRow, print) {
  let review = r; let printed = 0
  for (const row of r.rows) {
    if (!row.kept) continue
    const current = review.rows.find((x) => x.key === row.key)!
    if (current.createdId !== null) continue
    review = withStatus(review, row.key, { kind: 'saving' }); onRow(review)
    try {
      const { id } = await create(bodyFor(review, current))
      review = withCreated(review, row.key, id); onRow(review)
      if (print) { try { await print(id); printed++ } catch { /* a print never fails a save */ } }
    } catch (e) {
      const err = e as ApiError
      review = withStatus(review, row.key, { kind: 'failed', reason: saveFailureReason(err) }); onRow(review)
      if (err.code === 'forbidden' && err.details?.reason === 'plan_items_exceeded') {
        return { review, stoppedByLimit: true, printed }
      }
    }
  }
  return { review, stoppedByLimit: false, printed }
}
```

`bodyFor`: `{ name, description, properties, tags, quantity, parent_id: parentFor(...), image: crop ? { base64: crop.base64, mime: 'image/jpeg' } : undefined, ...edited }`.

**Tests:** `fromAnswer` keeps every row, `place` and `given` (`rule === 'given'`); `keptCount` after drops; `a retry after a failure creates each row once` (MS1: create fails for row 2 once; second `saveAll` → create called for rows 1, 2, 3 exactly once each overall — count calls by name); `every row saves into the given box` (MS2: answer with rule `given` place X, every row's `placement` naming Y → every body's `parent_id === X`; after `putThere(row 2)` that row alone is Y); `changePlace is a no-op under a given place`; `the item limit stops the save` (MS3: row 2 → 403 plan_items_exceeded → row 3 never created, `stoppedByLimit`); `a print failure never fails a save`; `a dropped row is not saved`; `the crop is the image`.

**Commit:** `ui/web/src/routes/items/bulkState.ts ui/web/src/routes/items/bulkState.test.ts ui/web/src/ai/useAi.ts ui/web/src/ai/useAi.test.tsx` — `feat(ui): the bulk review state and save runner`.

## Task 11: PR B3 — the screen and the entries (web), and the PR gate

**Files:** Create `ui/web/src/routes/items/SeveralPage.tsx`, `SeveralPage.test.tsx`. Modify `ui/web/src/routes/items/routes.tsx` (route `/items/several`, search `parent` validated like `/items/new`), `NewPage.tsx` (export `ItemFormBody`; a secondary button `BULK_ENTRY_NEW` beside the AI draft action when `ai.bulk && caps.write`, linking to `several` with the same `parent`), `DetailPage.tsx` (`BULK_ENTRY_HERE` in the menu holding **New item here**, same gate, `parent = item.id`).

**Behaviour:** states `capture` (file input `accept="image/jpeg,image/png"`, the existing photo compressor, `BULK_PRIVACY` under it) → `waiting` (the photo, a hairline progress, `BULK_WAITING`, a **Cancel** that aborts the fetch and shows `BULK_CANCELLED`) → `review` / `none` / `failed`. Review header: `bulkFound(n)`, then `BULK_MORE` / `bulkMoreAllowance(cap)` / `bulkMoreItems(cap)` when `more` or `capped_by != 'photo'` (`allowance` and `items` win over `photo`); the **Goes in** row (`PlaceField`'s display) with **Change** only when not `given`; the label switch (`BULK_LABELS`) only when the inventory has a printer (the existing printers query). Rows: crop as `<img src={`data:image/jpeg;base64,${crop.base64}`}>` (never `createObjectURL`), or the shelf photo dimmed with `BULK_NO_CROP`; name `TextInput`; quantity `NumberInput` 1–99; Keep/Drop toggle; **Edit** opens a Mantine `Drawer` with `ItemFormBody` (submit **Done**); `bulkUsually(place)` + `BULK_PUT_THERE` when `row.placement`. Footer `bulkSave(keptCount)`; saving shows per-row tick or `bulkNotSaved(reason)` + `BULK_RETRY` (retry = `saveAll` again). Item-limit stop shows the plan copy. Done → navigate to the batch place's list (`/items?parent=…`), new items on top by the list's own default sort. `none`: `BULK_NONE`, `BULK_TRY_AGAIN` (re-posts the same photo), `BULK_ADD_ONE` (navigates to `/items/new` with the photo handed over through the existing `photoHandoff` module, no draft). `failed`: `bulkFailureLine(err)`, same two buttons. `beforeunload` is registered while any kept row is unsaved, and an in-app navigation away asks `bulkDiscard(n)` in a Mantine confirm. Nothing goes to page storage except the label switch key.

**Tests** (MSW): each state renders its copy; a `501` renders `BULK_FAILED`; Change hidden under `given`; a review with 3 rows and a drop saves 2 and the POST bodies carry the crops; Retry after a failed row posts only that row; the label switch absent without printers, and on → one print call per saved item and `bulkLabelsSent`; `beforeunload` is prevented with unsaved rows and not after save; the entries appear only with `ai.bulk` and write capability.

**Commits:** `ui/web/src/routes/items/SeveralPage.tsx ui/web/src/routes/items/SeveralPage.test.tsx ui/web/src/routes/items/routes.tsx ui/web/src/routes/items/NewPage.tsx ui/web/src/routes/items/DetailPage.tsx ui/web/src/routes/items/DetailPage.test.tsx ui/web/src/routes/items/NewPage.test.tsx` — `feat(ui): AI add several from one photo`.

**PR B3 checklist:** MS1, MS2 batched in one `w0-build` (`scripts/bulk-b3-mutants.sh`, removed before merge); `w0-build feat/ui-bulk 'cd ui/web && npm ci && npm run lint && npm run typecheck && npm test; echo "EXIT=$?"'` then `mise run check`; the CSP smoke runs in B5.

## Task 12: PR B4 — `BulkCopy` (Android)

**Files:** Create `app/shared/src/commonMain/kotlin/com/taldro/app/ai/BulkCopy.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ai/BulkCopyMappingTest.kt`. Modify `ai/AiCopy.kt`'s spending list and `AiCopyMappingTest.kt` (the five bulk spending ids), `net/PlanRefusal.kt` (`NO_BULK("plan_no_bulk")` and its line). Branch `feat/app-bulk` from `main` after B1.

**Content:** `object BulkCopy` with one `const val` or function per id of Decided question 9, same names in camel case (`ENTRY`, `ENTRY_NEW`, `ENTRY_HERE`, `MODE`, `TRY_AGAIN`, …, `fun found(n: Int)`). The mapping test spells every string as the web table does (the test is the copy of the table, one assertion per id).

**Mutation:** MA5 (not run). **Commit:** the five paths — `feat(app): the bulk intake wording, mapped onto the web table`.

## Task 13: PR B4 — review state, cache, view model (Android)

**Files:** Create `vm/BulkReview.kt`, `vm/BulkViewModel.kt`, `platform/BulkReviewStore.kt` (+ `androidMain` actual writing `cacheDir/bulk-review.json`, `iosMain` actual in memory), tests `vm/BulkReviewTest.kt`, `vm/BulkViewModelTest.kt`, `platform/BulkReviewStoreTest.kt`, `auth/SessionTest.kt` (one case). Modify `ai/AiRepository.kt` (`suspend fun bulk(jpeg: ByteArray, parentId: String?): ApiResult<BulkAnswer>`), `auth/Session.kt` (`parts.bulkReview?.clear()` in `wipe`), `di/AppGraph.kt` (wiring), `platform/PrintPreference.kt` (`bulkLabels`).

**Interfaces:** `BulkReview` mirrors the web's `Review` and functions one for one (`fromAnswer`, `setKept`, `setName`, `setQuantity`, `putThere`, `changePlace`, `applyEdit`, `keptCount`, `parentFor`, `suspend fun saveAll(create, print?, onRow)`), with `parentFor` and the `createdId` skip written exactly as the web's (Task 10's code is the rule). `@Serializable` so the store can hold it.

```kotlin
interface BulkReviewStore {
    suspend fun read(now: Instant): StoredReview?   // null when absent or older than MAX_AGE (then deleted)
    suspend fun write(review: StoredReview)         // StoredReview(savedAt, inventoryId, review)
    suspend fun clear()
    companion object { val MAX_AGE: Duration = 24.hours }
    class InMemory : BulkReviewStore
}
expect fun bulkReviewStore(): BulkReviewStore
```

`BulkViewModel(inventoryId, parentId, repo, items, printer, store, clock)`: states `Capture | Waiting | Review | None | Failed | Cancelled`; on answer → `fromAnswer` + `store.write`; every edit → `store.write`; save complete or discard → `store.clear()`; on start, `store.read` for the same inventory restores a review. Cancel cancels the request job and shows `Cancelled`.

**Tests:** the web's MS1/MS2/MS3 cases as `BulkReviewTest` (`a retry after a failure creates each row once` — MA1; `every row saves into the given box` — MA2; `the item limit stops the save`); `BulkReviewStoreTest` with an in-memory file system fake: `a review older than a day is not restored` (MA4), `clear deletes`; `SessionTest`: `sign-out wipes the cached bulk review` (MA3: write a review, `signOut(UserRequested)`, `read` → null); `BulkViewModelTest`: save clears the store, discard clears it, a restored review appears on start, cancel → `Cancelled`.

**Commit:** the listed paths — `feat(app): the bulk review state, cache and view model`.

## Task 14: PR B4 — the screen, the entries, the flows, the PR gate

**Files:** Create `ui/screens/BulkScreen.kt`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/BulkScreenTest.kt`. Modify `ui/nav/Routes.kt` (`@Serializable data class BulkRoute(val inventoryId: String, val parentId: String?)`), `ui/nav/TaldroNavHost.kt`, `ui/screens/DraftScreen.kt` (a second shutter mode `BulkCopy.MODE` in `CaptureStage` → `BulkRoute` with the draft's parent), `ui/screens/ItemScreen.kt` (`BulkCopy.ENTRY_HERE` in the item's action menu → `BulkRoute(parentId = item.id)`), `ui/TestTags.kt`.

**Behaviour:** the web's states and copy, Compose: the existing camera capture (`CameraPanel`) with `BulkCopy.PRIVACY` under it; waiting with the photo and a `LinearProgressIndicator`; Back during wait cancels; review list as `LazyColumn`, crop decoded from base64 into an `ImageBitmap` in memory; the existing `PlacePicker` for **Change** (hidden under `given`); **Edit** opens the existing `DraftForm` prefilled from the row, its **Retake photo** replacing the crop and offering the single **AI draft from photo**; label switch when the inventory has a printer, remembered in `PrintPreference.bulkLabels`; save → ticks or `notSaved` + Retry; done → `BrowseRoute(parent)`. Back with unsaved kept rows → dialog `BulkCopy.discard(n)`. Entries only when `caps.aiBulk && caps.write`.

**Tests** (`BulkScreenTest`, Compose): every state's copy; Change hidden under given; drop then Save posts kept rows only (fake repository); discard dialog on back.

**PR B4 checklist:** MA1, MA2, MA3 batched in one `w0-build` (`scripts/bulk-b4-mutants.sh`, removed before merge); `w0-build feat/app-bulk 'cd app && ./gradlew :shared:testDebugUnitTest :shared:compileKotlinIosArm64 :androidApp:connectedDebugAndroidTest ktlintCheck detekt; echo "EXIT=$?"'`; emulator flows `04,05,22` once (`w0-build feat/app-bulk 'app/e2e/run.sh 04 05 22; echo "EXIT=$?"'`, "Flows Passed" in the log). **Commit:** the listed paths — `feat(app): AI add several from one photo`.

## Task 15: PR B5 — 501 out, captures, parity, the e2e flow, the CSP smoke

**Files:** Modify `api/src/ai/bulk.rs` (drop the `501` annotation line), `api/tests/bulk_contract.rs` (status list without `501` + `assert!(route["responses"]["501"].is_null())`), `api/tests/openapi.rs` (row without `not_implemented`), regenerated `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/.../api/generated/**`, `ui/web/scripts/csp-smoke.mjs`, `docs/superpowers/specs/web-parity-checklist.md`. Create `ui/web/scripts/bulk-shots.mjs`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/BulkShotsTest.kt`, `app/e2e/flows/26-bulk-intake.yaml`, `app/e2e/fixtures/shelf.jpg` (one Commons CC0 photo from the set, ≤ 500 KB, its source in the flow's header), `docs/superpowers/specs/web-parity-shots/BK0{1,2,3,4}-{web,android}-{light,dark}.png` (16). Branch `docs/bulk-captures` after B2, B3, B4 merged and B2 deployed.

**Captures** (fixtures, no server — the `placement-shots.mjs` pattern): BK01 capture with the privacy line; BK02 review of five rows (one with `Usually in`, one without crop) and `bulk.more`; BK03 inside a box (`given`, no Change) with the label switch; BK04 the zero state. Android the same four via `BulkShotsTest`. Parity checklist: four rows `BK01–BK04`, both clients, light and dark.

**CSP smoke:** `csp-smoke.mjs` gains a pass through `/inv/<inv>/items/several` with the bulk answer fulfilled from a fixture: the review mounts under the production CSP, the crops render (natural width > 0), no `blob:` URL is created, and no crop base64 prefix is found in `localStorage`, `sessionStorage` or IndexedDB → else `at('a crop reached page storage: …')` (MS5).

**E2E flow `26-bulk-intake`**, opt-in like `22-photo-draft` (real provider, about five cents, the staging owner's credentials from `.env.e2e`): open the seeded box by its item screen, **AI add several here**, pick `shelf.jpg` through the debug image injector, wait ≤ 90 s, assert at least three rows with crops (by test tag), Save, assert the box's list holds at least three more items. Structure only, never wording.

**Staging, by the lane itself:** three real photos through `staging.ui.taldro.com` and the app — a shelf, an open box via its tag, a photo of one thing — each answer's row count, crops and `ai_usage.actions` (read through the admin query the find smoke used) recorded in the PR body.

**Gate:** MS5 run; `mise run check`; flows `26,22` once on w0. **Commits:** API annotation + tests + generated — `feat(api): bulk intake leaves the contract window`; captures + parity — `docs: bulk intake captures and parity rows`; flow + fixture + CSP — `test(e2e): bulk intake flow and CSP smoke`.

## Task 16: the whole gate, the PR checklist, the adversary scope

**Every PR, before merge:** must-runs of that PR red in one batch (PR body lists red/green and "not run"); `mise run check` green on w0 at the pushed sha; `gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"` → 0; `gh pr diff <n> --name-only` only the paths this plan names for that PR; no `scripts/bulk-b*-mutants.sh` left in the diff; generated files regenerated, not edited.

**Before the release:** B0's `GATE: PASS` line on `main`; staging verified (Task 15); the nightly Android suite green on `main` with B5 in; the coordinator dispatches ONE adversary on the merged code with this scope:
- **Money:** the weighted reservation under races (two bulks at the last actions; a bulk racing a draft at the last action; a bulk racing a bulk across two inventories of one Home pool); a settle can never exceed its reservation; the provider ignoring the cap; a client disconnecting mid-call (row left `reserved` at `granted` until the sweep sets 1); `sum(actions)` everywhere a count of actions is read (grep `from ai_usage`); the switch's single read site.
- **Privacy:** the photo, the sent JPEG and the crops never persisting (tables, logs at `info` and `debug`, the provider error path); the inventory-name sample is names only; Android's cache wiped on sign-out and expiring; the web keeping nothing in page storage.
- **Isolation:** `parent_id` across inventories and in the trash; the vote and per-row placement only seeing this inventory; a viewer, an outsider and a read-only token refused.
- **Limits:** the item headroom race (two bulks at headroom 3 both drafting 3 — the creates must stop at the limit, not the drafts); 413/415 before reserving; the 70 s / 75 s deadlines in that order.

**Commit:** none (this task is the checklist). The coordinator records the adversary's findings on #376 before the release PR.
