# Find by photo — API, web and Android, with the AI naming rule and the New item pass — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ship issue #342 end to end. Look up gains an **AI photo** option on both clients: one AI action drafts the photograph with the prompt `POST …/ai/draft` already uses, the draft becomes a search term, the inventory's own embeddings answer, and the person sees one of three states — **Looks like: \<name\>**, **Could be one of these**, or **Nothing you have matches** — with **Create it from this photo** reachable in every one of them, opening the new-item form from the draft that already came back. One new route, one new `ai_usage.kind`, no new money code. Riding with it, because they touch the same wording table and the same screen: the owner's rule of 2026-09-22 that **every control which spends an AI action says "AI"** (the local search by meaning does not), and the **New item** form's visual pass — one clear AI action, drafted values as chips you can dismiss, and a form with structure. The naming and design work ships **first** and depends on no API change.

**Architecture:** API — one new module `api/src/ai/find.rs` holding the DTOs, `query_of`, the pure `decide` that turns scored ids into an answer, and the handler; it is registered on the image-limit router beside `draft` (`ai::routes`). `api/src/ai/retrieve.rs` gains `meaning_scored`, the scored twin of `meaning`, scoped twice over exactly as it is. `api/src/ai/ledger.rs` gains one enum variant, `Kind::Find`; one additive migration widens `ai_usage`'s `kind` check. `api/src/auth/server_info.rs` gains `AiInfo::find`. Nothing else under `api/src/` changes behaviour. Web — the AI wording table `ui/web/src/ai/copy.ts` is **THE table for both clients** and gains the find and naming entries; `ui/web/src/ai/useAi.ts` gains `useFindByPhoto`; `ui/web/src/ai/FindByPhoto.tsx` is the surface, composed by `ui/web/src/routes/lookup/LookupView.tsx`; `ui/web/src/routes/items/NewPage.tsx` and a new `ui/web/src/ai/AiAction.tsx` carry the New item pass. Android — `app/shared/.../ai/AiCopy.kt` maps onto the web table entry for entry and writes no wording of its own; `FindRepository`/`FindViewModel` behind the generated client; `ui/screens/FindPanel.kt` is the surface, opened from `LookupPanel`; `ui/screens/DraftScreen.kt` and `BrowseScreen.kt` carry the New item pass. No new dependency anywhere.

**Tech Stack:** API — Rust 2024, axum 0.8 + `utoipa-axum`, sqlx 0.8 (`#[sqlx::test]`, offline macros), `candle` through the existing `BertEmbedder`, pgvector through `::vector` text literals, `cargo-nextest`. Web — TypeScript 5.9 (`strict`, `noUncheckedIndexedAccess`, `exactOptionalPropertyTypes`, `verbatimModuleSyntax`), React 19.2, `@mantine/core` 8.3.18, `@tanstack/react-query` 5.90.12, `@tanstack/react-router` 1.133.15, `openapi-fetch` 0.14.1 over the generated `ui/web/src/api/schema.d.ts`, Vitest 3.2.4 + `@testing-library/react` 16.3.0 + `user-event` 14.6.1 + MSW 2.12.4 on jsdom 27, Playwright through `PLAYWRIGHT_MODULE` / `PW` for the captures and the CSP smoke. Android — Kotlin Multiplatform, Compose Multiplatform, ktor client through the generated `app/shared/.../api/generated/`, `:shared:testDebugUnitTest` for units, `:androidApp:connectedDebugAndroidTest` for Compose screens, Maestro for the e2e flows.

**Spec:** `docs/superpowers/specs/2026-09-22-find-by-photo-design.md` — the whole document. It rests on `docs/superpowers/specs/2026-09-17-ai-first-release-design.md` (*Smart search*, *Autofill from photo*, *Privacy copy*, *Testing*), and on the code the AI slices produced: `docs/superpowers/plans/2026-09-18-ai-slice1-{api,web,android}.md` and `-slice2-{api,web,android}.md`. The money path it calls is PR 7 of `docs/superpowers/plans/2026-09-21-plans-api.md` (`plan::charge`, `feat/plans-allowances`). Format and copy-table model: `docs/superpowers/plans/2026-09-21-plans-web.md` and `-android.md`. Working rules: `CLAUDE.md`, *How lanes work*.

## Coordinator rulings

*(left empty for the coordinator)*

---

## Global Constraints

Every task inherits these. They are not repeated in the tasks.

- **Contract first.** The first API PR of this plan (**PR F1**) is the contract and nothing else: the DTOs, `POST /inventories/{inv}/ai/find` answering `501 not_implemented`, `ai.find` on `GET /server`, the regenerated `api/openapi.json`, **both** generated clients (`mise run ui:client`, `mise run app:client`) and the web schema `ui/web/src/api/schema.d.ts`. The two client lanes (**PR F3**, **PR F4**) start from that PR being on `main`, in parallel with the implementation (**PR F2**), against fakes, and each answers the `501` window honestly. No client task regenerates the schema and no client task edits it by hand.
- **`api/openapi.json` is contended.** The in-flight lane `feat/import-contract` changes it, and `feat/plans-allowances` (PR 7 of the plans API plan) changes `api/src/ai/ledger.rs`, `api/src/ai/handlers.rs` and `api/migrations/`. **PR F1 starts only after `feat/import-contract` is on `main`**, and **PR F2 rebases onto `main` after `feat/plans-allowances` merges**. Before Task 12 begins, this must print something:

  ```bash
  git fetch origin main
  git log origin/main --oneline -1 -- api/openapi.json
  git show origin/main:api/openapi.json | grep -c '"/api/v1/inventories/{inv}/import"'
  ```

  On a conflict in `api/openapi.json` or `api/.sqlx/`, take `main`'s version and rerun the generator (`mise run api:openapi`, `cargo sqlx prepare`) rather than resolving by hand.
- **Migration numbers.** `0011_plan_claims.sql` is the highest on `main`; `feat/plans-allowances` holds `0012_ai_usage_plan.sql`. This plan writes **`0013_ai_usage_find.sql`**. If another migration lands first, take the next free number and say so in the PR body. `0004` stays reserved for the parked localisation migration. Migrations are additive.
- **ONE wording table, and it is the web's.** Every user-visible string of this work lives in `ui/web/src/ai/copy.ts` (Decided question 1 below is that file in Markdown, one stable id per entry). The Android lane maps onto the ids one to one in `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt` and **writes no wording of its own**; `AiCopyMappingTest.kt` is where the mapping is asserted. A string that changes on one client changes in the table and on the other in the same wave.
- **Nothing heavy runs on the workstation.** Every cargo, npm, Gradle, emulator and script gate runs on the build host: `git push`, then `w0-build <git-ref> '<command>; echo "EXIT=$?"'`. Read the `w0-build: <ref> = <sha>` line it prints — it must be the commit you pushed — and the `EXIT=` line. **Never pipe a gate into `tail`, `head`, `grep` or `jq`**: a pipe exits 0 when the build died. Formatting is `w0-fmt <git-ref> <path>… | git apply`, committed as `style(api): format`, `style(ui): prettier` or `style(app): ktlint format`. Only `git`, `gh`, `scp`, `base64` and editors run locally. If `w0-build` answers "all 3 build slots busy, queueing", wait for it in the **foreground**, in bounded chunks; never background a gate.
- **Three known w0 gotchas.**
  1. **`${…}` inside a gate command.** The command reaches w0 through `bash -c '<cmd>'`, so a `${VAR}` in it is expanded there and a `$(…)` runs there. Write `$?`, `$VAR` and `$(…)` only where you mean the build host to evaluate them, never rely on a local value, and put anything longer than two lines in a script committed on the branch and invoked as `bash scripts/<name>.sh` rather than inline.
  2. **An aborted `w0-build` leaves its transient unit running.** Before re-running a gate that you interrupted, check and clear it: `ssh w0 'systemctl list-units "taldro-build-*" --no-legend'` and `ssh w0 'sudo systemctl stop <unit>'`. A ghost holds a build slot and the next gate queues behind nothing.
  3. **`_sqlx_test_` databases collide between lanes.** `w0-build` exports one `DATABASE_URL` (`postgres://taldro:taldro@localhost:5432/taldro`) and `#[sqlx::test]` creates `_sqlx_test_*` databases in it; two API lanes running at once drop each other's. **Every API task in this plan overrides it with this lane's own database**, created once in Task 12's first step:

     ```bash
     w0-build <branch> 'createdb -h localhost -U taldro taldro_fbp 2>/dev/null; echo "EXIT=$?"'
     # and every cargo command that touches the database:
     w0-build <branch> 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp cargo nextest run --test find; echo "EXIT=$?"'
     ```

     `cargo sqlx prepare` runs against the same database with migrations applied.
- **Stage by explicit path.** Never `git add -A`, `git add .` or `git commit -a`; every commit in this plan names its paths (#204: a lane's "regenerated files" commit reverted six merged PRs). Never copy a tree back from the build host — the only binaries that come back are the named PNGs of Task 26, base64 through `w0-build`'s stdout. Before every `gh pr merge --squash`, `gh pr diff <n> --name-only` must list only the paths that PR's tasks name; anything else is rebased out, not merged. **Merge gate:** `gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"` in the **foreground**, then `gh pr merge --squash <url>`. No auto-merge.
- **Every rule ships with a test that fails when the rule is removed.** Each task names its mutation and quotes the assertion it must break; for every **MUST-RUN** mutation it says *why nothing else keeps that assertion true*. Per PR the lane RUNS the must-run ones — batched into ONE script and ONE `w0-build` call — and lists the rest in the PR body as "not run". A `perl` substitution that no longer matches (a formatter moved a line) is applied by hand and the PR body says so.

  | # | Rule | Task | PR | Mutation | Test it must break |
  |---|---|---|---|---|---|
  | **MN1** | A control that spends an AI action says "AI" | 1 | N1 | drop `AI ` from `DRAFT_ACTION` | `every control that spends an AI action says AI` |
  | MN2 | The local search by meaning is NOT relabelled | 1 | N1 | rename `MEANING_HEADING` to `Also matching with AI` | `the free search by meaning is not an AI control` |
  | MN3 | Android says exactly what the web says | 2 | N1 | change `AiCopy.ACTION` alone | `AiCopyMappingTest`: `the spending controls read the same on both clients` |
  | **MD1** | Dismissing a drafted chip clears the value, not just the mark | 5 | N2 | the chip's `onRemove` clears `drafted` only | `dismissing a drafted chip clears the field it filled` |
  | MD2 | The AI action is disabled when the counter is exhausted | 4 | N2 | drop `exhausted` from `disabled` | `offers no AI action when the next one can only be refused` |
  | **MD3** | Android: dismissing a drafted chip clears the value | 8 | N3 | the same, in `DraftScreen` | `DraftChipTest`: `dismissing a drafted chip clears the field it filled` |
  | **MF1** | A server with no provider offers no find | 10 | F1 | `find: true` in `AiInfo` | `ai_server`: `a server with no provider offers no find` |
  | **MF2** | Every call is counted, whatever the outcome | 16 | F2 | `reserve` after the provider call | `find_money`: `one ai_usage row per call, kind find, whatever came back` |
  | **MF3** | An accepted request is never handed back | 16 | F2 | `ledger::release` on every error | `find_money`: `a provider that answered keeps the action` |
  | **MF4** | A candidate is only ever this inventory's item | 15 | F2 | drop `i.inventory_id = $1` from `meaning_scored` | `find_scope`: `each scope of the scored meaning query holds on its own` |
  | **MF5** | `sure` needs the margin, not just the floor | 14 | F2 | `decide` ignores `SURE_MARGIN` | `find_rule`: `the ambiguous photo is never sure` |
  | **MF6** | The word path is never sure | 14 | F2 | `decide` applies the meaning rule to `Words` | `find_rule`: `without embeddings nothing is ever sure` |
  | **MF7** | The photograph reaches no table and no disk | 16 | F2 | write `photo.bytes` to the item image column | `find_privacy`: `nothing of the photograph is stored` |
  | MF8 | The item limit does not gate a find | 17 | F2 | add `ai/find` to the guard's route table | `find_refusals`: `a full plan can still look something up` |
  | **MF9** | Create from this photo spends nothing | 21 | F3 | `onCreate` calls `useDraftFromPhoto` | `FindByPhoto`: `creating from the photo makes no second AI call` |
  | MF10 | The web offers no find when the server has none | 20 | F3 | render the option without `ai.find` | `LookupView`: `offers no AI photo on a server without it` |
  | **MF11** | Android: create from this photo spends nothing | 23 | F4 | `onCreate` calls the draft endpoint | `FindViewModelTest`: `creating from the photo makes no second AI call` |
  | MF12 | Android offers no find when the server has none | 24 | F4 | compose the option without `caps.aiFind` | `LookupPanelTest`: `offers no AI photo on a server without it` |
  | **MF13** | The photograph reaches no page storage, under the real CSP | 27 | F5 | write the data URL to `sessionStorage`, rebuild | `csp-smoke`: `the photograph reached page storage` |

  **Six must-run on PR F2**, one over the usual five: two are money (**MF2**, **MF3**), one is isolation (**MF4**), two are the `sure` rule this feature's honesty rests on (**MF5**, **MF6**) and one is privacy (**MF7**), and privacy has no other net on this route.
- **The emulator runs once per PR**, at the end of that PR's work, for the flows the PR can affect, and only where there are any — never per task. Through `w0-build`, which takes all three build slots for an emulator run. **PR N3** → flows `04,05,22`; **PR F4** → flows `06,07,22`; **PR F5** → the new flow `24-find-by-photo` plus `22`. PRs N1, N2, F1, F2 and F3 change nothing under `app/` and run no flow. Android flows target staging, so a flow that needs the route runs **after the API PR's merge has deployed**.
- **Builders dispatch no subagents.** A lane reads what it needs itself and reports in its final message; a helper's report arrives where nobody can use it. Lanes count against the project's cap of **three build lanes at once**, API lanes included.
- **One adversary pass before the release**, on the find work (Task 28 hands the coordinator its scope): money, privacy, isolation. The coordinator dispatches it; no lane does.
- **No new dependency anywhere.** No task changes `api/Cargo.toml`, `ui/web/package.json`, `ui/web/package-lock.json` or `app/gradle/libs.versions.toml`. No new stylesheet on the web; inline styles only where Mantine props cannot say it.

---

## PRs, lanes and the order they merge

```
   ── the two owner rules of 2026-09-22; no API dependency ──────────────────────

   ┌──────────────────────────────┐
   │ PR N1  AI naming, both       │  1 lane   feat/ai-naming
   │ Tasks 1–3                    │  THE wording table's AI rule, the mapping test
   └──────────────┬───────────────┘
                  │ merged
                  ▼
   ┌──────────────────────────────┐
   │ PR N2  New item — web        │  1 lane   feat/ui-new-item-design
   │ Tasks 4–6                    │  one AI action, drafted chips, sections, captures
   └──────────────┬───────────────┘
                  │ merged
                  ▼
   ┌──────────────────────────────┐
   │ PR N3  New item — Android    │  1 lane   feat/app-new-item-design
   │ Tasks 7–9                    │  mirrors PR N2; emulator 04,05,22
   └──────────────────────────────┘

   ── find by photo ─────────────────────────────────────────────────────────────

   feat/import-contract on main
              │
              ▼
   ┌──────────────────────────────┐
   │ PR F1  contract              │  1 lane   feat/find-by-photo-contract
   │ Tasks 10–12                  │  DTOs, route → 501, ai.find, openapi,
   └──────┬───────────────────────┘  both clients, the web schema
          │ merged
    ┌─────┴──────────────┬──────────────────────┐
    ▼                    ▼                      ▼
┌────────────────┐ ┌──────────────────┐ ┌──────────────────┐   3 lanes (the cap)
│ PR F2  API     │ │ PR F3  web       │ │ PR F4  Android   │
│ Tasks 13–18    │ │ Tasks 19–22      │ │ Tasks 23–25      │
│ the route for  │ │ the AI photo     │ │ the AI photo     │
│ real, measured │ │ option, 3 states,│ │ option, 3 states,│
│ sure rule      │ │ the hand-off     │ │ the hand-off     │
└───────┬────────┘ └────────┬─────────┘ └────────┬─────────┘
        │ merged → staging  │ merged             │ merged (emulator 06,07,22)
        └──────────┬────────┴────────────────────┘
                   ▼
   ┌──────────────────────────────┐
   │ PR F5  captures, parity,     │  1 lane   docs/find-by-photo-captures
   │        e2e, the whole gate   │  Tasks 26–28; emulator 24,22
   └──────────────┬───────────────┘
                  ▼
      adversary pass (money · privacy · isolation) → release
```

| PR | Branch | Needs merged first | Real behaviour on staging needs | Must-run |
|---|---|---|---|---|
| N1 | `feat/ai-naming` | — | nothing | MN1 |
| N2 | `feat/ui-new-item-design` | PR N1 | nothing | MD1 |
| N3 | `feat/app-new-item-design` | PR N2 | nothing | MD3 |
| F1 | `feat/find-by-photo-contract` | `feat/import-contract` | — (the route answers 501) | MF1 |
| F2 | `feat/find-by-photo-api` | PR F1; rebased after `feat/plans-allowances` | — | MF2, MF3, MF4, MF5, MF6, MF7 |
| F3 | `feat/ui-find-by-photo` | PR F1 | PR F2 deployed, for the real states | MF9 |
| F4 | `feat/app-find-by-photo` | PR F1 | PR F2 deployed, for flows 06,07,22 | MF11 |
| F5 | `docs/find-by-photo-captures` | PRs F2, F3, F4 | PR F2 deployed to staging | MF13 |

**Parallelism.** PR N1 → N2 → N3 is a chain of one lane (the web pass decides the shape the Android pass mirrors). PR F1 is one lane. Then PR F2, PR F3 and PR F4 are the three lanes and that is the cap — the naming/design chain must be finished, or paused, before that wave starts. PR F5 is one lane at the end.

**Neither client PR waits for PR F2 to merge.** Both are built and tested against fakes from the published contract and both answer the `501` window honestly (Decided question 11).

**Task count:** 28 — Tasks 1–3 (PR N1), 4–6 (PR N2), 7–9 (PR N3), 10–12 (PR F1), 13–18 (PR F2), 19–22 (PR F3), 23–25 (PR F4), 26–28 (PR F5).

---

## File structure

Every path is relative to the repository root. The number is the task that creates or changes it.

**Created**

- `api/src/ai/find.rs` — `FindRequest`, `FindCandidate`, `FindAnswer`, `FindMatch`, `CANDIDATES`, `FLOOR`, `SURE_FLOOR`, `SURE_MARGIN`, `SPREAD`, `query_of`, `Scored`, `decide`, `find` (10, 13, 14, 16, 17).
- `api/migrations/0013_ai_usage_find.sql` — the widened `kind` check (16).
- `api/tests/find_contract.rs` — the contract's shape and its `501` (11).
- `api/tests/find.rs` — the route end to end against the fake provider (16, 17).
- `api/tests/find_rule.rs` — `decide` and `query_of`, no database (14).
- `api/tests/find_scope.rs` — `meaning_scored`'s two predicates, each alone (15).
- `api/tests/find_money.rs` — the ledger rows (16).
- `api/tests/find_privacy.rs` — nothing of the photograph is stored (16).
- `api/tests/find_refusals.rs` — every refusal, and the absent item-limit guard (17).
- `api/tests/fixtures/find_calibration.json` — the 17 measured passages, the 35 measured terms and their recorded scores (14).
- `ui/web/src/ai/AiAction.tsx` — the one prominent AI action, with its counter and notes (4).
- `ui/web/src/ai/AiAction.test.tsx` (4).
- `ui/web/src/ai/DraftedChip.tsx` — the drafted mark that is also its own undo (5).
- `ui/web/src/ai/DraftedChip.test.tsx` (5).
- `ui/web/src/ai/FindByPhoto.tsx` — the three states and the hand-off (20, 21).
- `ui/web/src/ai/FindByPhoto.test.tsx` (20, 21).
- `ui/web/src/ai/findState.ts` — the pure read of a `FindAnswer` into what the surface draws (19).
- `ui/web/src/ai/findState.test.ts` (19).
- `ui/web/scripts/find-screenshots.mjs` — the light/dark captures (26).
- `app/shared/src/commonMain/kotlin/com/taldro/app/repo/FindRepository.kt` (23).
- `app/shared/src/commonMain/kotlin/com/taldro/app/vm/FindViewModel.kt` (23, 25).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/FindPanel.kt` (24, 25).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/DraftedChip.kt` (8).
- `app/shared/src/commonTest/kotlin/com/taldro/app/ai/FindStateTest.kt` (23).
- `app/shared/src/commonTest/kotlin/com/taldro/app/vm/FindViewModelTest.kt` (23, 25).
- `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/FindPanelTest.kt` (24).
- `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/DraftActionTest.kt` (7).
- `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/DraftChipTest.kt` (8).
- `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/NewItemShotsTest.kt` (9).
- `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/FindShotsTest.kt` (26).
- `app/e2e/flows/24-find-by-photo.yaml` (27).
- `scripts/mut-ai-naming.sh` (3), `scripts/mut-ui-new-item.sh` (6), `scripts/mut-app-new-item.sh` (9), `scripts/mut-fbp-contract.sh` (12), `scripts/mut-fbp-api.sh` (18), `scripts/mut-ui-find.sh` (22), `scripts/mut-app-find.sh` (25), `scripts/mut-fbp-captures.sh` (28) — each is committed on its own branch and merges with its PR, so a reviewer can rerun any batch.
- `docs/superpowers/specs/web-parity-shots/find-by-photo.md` — what each capture shows (26).
- `docs/superpowers/specs/web-parity-shots/FP01…FP06-{web,android}-{light,dark}.png` — 24 files (26).

**Changed**

- `api/src/ai/mod.rs` — `pub mod find;` and `routes!(find::find)` on the image-limit router (10).
- `api/src/ai/retrieve.rs` — `meaning_scored` (15).
- `api/src/ai/ledger.rs` — `Kind::Find` and its `as_str` arm (10).
- `api/src/auth/server_info.rs` — `AiInfo::find` (10).
- `api/src/lib.rs` — nothing but the router wiring already in `ai::routes` (10, no edit expected; named so a reviewer checks).
- `api/openapi.json` — regenerated (11).
- `api/tests/ai_server.rs` — `ai.find` (10).
- `ui/web/src/api/schema.d.ts` — regenerated by `mise run ui:client` (11).
- `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**` — regenerated by `mise run app:client` (11).
- `ui/web/src/ai/copy.ts` — **THE wording table**: the AI naming entries (1) and the find entries (19).
- `ui/web/src/ai/copy.test.ts` — the table-driven naming test and the find entries (1, 19).
- `ui/web/src/ai/AiSettings.tsx` — the renamed switch (1).
- `ui/web/src/ai/AskPage.tsx` — `ASK_HEADING` and `ASK_SEND` (1).
- `ui/web/src/components/AppShell.tsx` — `ASK_NAV` (1).
- `ui/web/src/ai/PhotoDraft.tsx` — replaced in place by `AiAction` + `DraftedChip` (4, 5).
- `ui/web/src/routes/items/NewPage.tsx` — the sections, the AI action, the chips (4, 5).
- `ui/web/src/routes/items/NewPage.test.tsx` (4, 5, 21).
- `ui/web/src/routes/lookup/LookupView.tsx` — the **AI photo** option and the surface (20).
- `ui/web/src/routes/lookup/LookupView.test.tsx` (20).
- `ui/web/src/ai/useAi.ts` — `useFindByPhoto` (19).
- `ui/web/src/ai/useAi.test.tsx` (19).
- `ui/web/scripts/csp-smoke.mjs` — the find pass (27).
- `ui/web/test/fixtures.ts` — `findAnswer`, `findCandidate`, `serverAi` gains `find` (19).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt` — the naming entries (2) and the find entries (23).
- `app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyTest.kt`, `AiCopyMappingTest.kt` (2, 23).
- `app/shared/src/commonMain/kotlin/com/taldro/app/net/ServerCapabilities.kt` — `aiFind` (23).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/DraftScreen.kt` — the AI action and the chips (7, 8); the draft hand-off (25).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/BrowseScreen.kt`, `HomeScreen.kt` — the renamed camera action's description (2), the create panel's shape (7).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt` — the renamed switch (2).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/AskScreen.kt` — `ASK_HEADING` (2).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/LookupPanel.kt` — the **AI photo** option (24).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt` — the new tags (4, 5, 8, 20, 24).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Routes.kt` — the find destination (24).
- `app/e2e/run.sh`, `app/e2e/lib.ios.sh` — flow 24 in the opt-in and the iOS skip list (27).
- `docs/superpowers/specs/web-parity-checklist.md` — the FP rows (26).
- `deploy/helm/taldro/values.yaml` — untouched: this plan adds no configuration (stated so a reviewer checks).

---

## Conventions for every task

- **The failing test comes first**, with its code in full, then the command that runs it and the failure it must print, then the implementation with its code in full, then the passing run, then the named mutation with the assertion it breaks, then the commit with explicit paths.
- **Unit tests on the build host:**
  - API: `w0-build <branch> 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp cargo nextest run --test <name>; echo "EXIT=$?"'`
  - Web: `w0-build <branch> 'cd ui/web && npm ci && npm run test -- <path>; echo "EXIT=$?"'`
  - Android units: `w0-build <branch> 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "<pattern>"; echo "EXIT=$?"'`
  - Android Compose tests **compile** in the task that writes them (`:androidApp:compileDebugAndroidTestKotlin`) and **run** only in the PR's one emulator run.
- **Gate steps**, in this order, per platform. API: `mise run api:lint`, `cargo sqlx prepare --check -- --all-targets`, `mise run api:openapi:check`, `cargo nextest run`, and in PR F1 also `mise run ui:client:check && mise run app:client:check`. Web: `cd ui/web && npm ci && npm run lint && npm run typecheck && npm run test && npm run build`. Android: `mise run app:check && mise run app:client:check && cd app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64`.
- **After any `sqlx::query!` change**, `cargo sqlx prepare -- --all-targets` runs in the same `w0-build` call against this lane's database with migrations applied, and `api/.sqlx/` is copied back and committed.
- **Commit titles** are conventional and name the scope: `feat(api)`, `feat(ui)`, `feat(app)`, `test(api)`, `style(ui)`, `docs`.
- **Every step is one action.** A step that would be "write the test and the code" is two steps.

---

## Decided questions

### 1. THE wording table — `ui/web/src/ai/copy.ts`, and the reference for BOTH clients

The AI wording table already in that file gains the section below and changes five entries. **Android maps onto these ids and writes nothing of its own.** Ids are stable; the constant name is the id in upper snake case unless the table says otherwise.

**Changed by the naming rule (5 entries, Task 1 / Task 2):**

| id | Constant | Was | Is |
|---|---|---|---|
| `draft.action` | `DRAFT_ACTION` | Draft from photo | **AI draft from photo** |
| `draft.switch` | `AUTO_DRAFT_LABEL` | Draft items from photos automatically | **AI draft from photos automatically** |
| `ask.entry` | `ASK_NAV` | Ask taldro | **Ask AI** |
| `ask.heading` | `ASK_HEADING` *(new constant, split out of `ASK_NAV`)* | — | **Ask taldro** |
| `ask.send` | `ASK_SEND` | Ask | **Ask AI** |

`ASK_NAV` was used in two places (`AppShell.tsx` for the nav entry, `AskPage.tsx:101` for the page's own `h1`); Task 1 splits it, and the `h1` keeps "Ask taldro". The local search by meaning — `MEANING_HEADING`, `MEANING_MARK`, `MEANING_FAILED`, `NOTHING_BY_MEANING` — is **not** touched: it is free, it needs no provider and nothing leaves the server.

**New, the find surface (14 entries, Task 19 / Task 23):**

| id | Constant | String |
|---|---|---|
| `find.option` | `FIND_OPTION` | AI photo |
| `find.hint` | `FIND_HINT` | Take a photo of the thing and taldro looks for it in this inventory. |
| `find.title` | `FIND_TITLE` | Found with AI |
| `find.working` | `FIND_WORKING` | Looking for it in this inventory… |
| `find.sure` | `findSure(name)` | Looks like: {name} |
| `find.not_it` | `FIND_NOT_IT` | Not it? |
| `find.maybe` | `FIND_MAYBE` | Could be one of these |
| `find.list_label` | `FIND_LIST_LABEL` | Things this could be |
| `find.none_title` | `FIND_NONE_TITLE` | Nothing you have matches |
| `find.none_body` | `findNoneBody(name)` | Nothing in this inventory is close to {name}. |
| `find.create` | `FIND_CREATE` | Create it from this photo |
| `find.again` | `FIND_AGAIN` | Try another photo |
| `find.failed` | `FIND_FAILED` | No match this time |
| `find.words_note` | `FIND_WORDS_NOTE` | This server matches on words only, so this is a guess. |

**New, the New item pass (5 entries, Task 4 / Task 5 / Task 7 / Task 8):**

| id | Constant | String |
|---|---|---|
| `newitem.photo` | `SECTION_PHOTO` | Photo |
| `newitem.what` | `SECTION_WHAT` | What it is |
| `newitem.where` | `SECTION_WHERE` | Where and how many |
| `newitem.details` | `SECTION_DETAILS` | Details |
| `draft.clear` | `draftedClear(field)` | Clear the drafted {field} |

`draft.mark` (`DRAFTED` = "drafted") is unchanged and is what the chip says. `GENERIC_MODEL`, `DRAFTING`, `DRAFT_FAILED`, `ALLOWANCE_USED`, `EMAIL_UNVERIFIED`, `privacyCopy` and the whole plan-refusal path are unchanged and are reused by the find surface.

**24 entries in all: 5 changed, 19 new** (14 find, 5 New item).

**The spending controls, as a map the test reads:**

```ts
/**
 * Every control whose action spends an AI action -- goes to the provider and costs somebody
 * money. Owner rule, 2026-09-22: each of these says "AI". The LOCAL search by meaning is not
 * here and must not be: it is free, needs no provider, and nothing leaves the server.
 */
export const AI_SPENDING_CONTROLS = Object.freeze({
  'draft.action': DRAFT_ACTION,
  'draft.switch': AUTO_DRAFT_LABEL,
  'ask.entry': ASK_NAV,
  'ask.send': ASK_SEND,
  'find.option': FIND_OPTION,
})
```

### 2. The find surface is a panel on the lookup screen, not a route

Web: `FindByPhoto` is composed by `LookupView`, under the tag form, behind the **AI photo** button — the same shape `QrScanner` already has there. Android: `FindPanel` is an in-composition overlay of the lookup panel, exactly as `LookupPanel` is of Home. Neither is a route. A find has no addressable state: the answer belongs to a photograph that exists only in memory, and a URL that could not restore it is a URL that lies.

### 3. The result list is the item row both clients already draw

`FindCandidate` flattens an `ItemDto`, so the web renders it with the same `Photo` + name + `ItemNumberLine` + place row `LookupView` uses for a cross-inventory match, and Android with the same row `ResolveSheet` uses. No new row component on either client.

### 4. **Create it from this photo** is in every state and spends nothing

It carries the `draft` object that came back with the answer. Web: `navigate({ to: '/inv/$inv/items/new' })` with the draft in the router's `state` (not the search string — a draft is prose and would be a URL nobody can read), and `NewPage` applies it exactly as a `useDraftFromPhoto` answer is applied today, marks and all. Android: `FindViewModel` hands the draft to the draft screen's existing `applyDraft`. **Neither path calls an AI endpoint.** Mutations MF9 and MF11.

### 5. The photograph is compressed by the client, once, and is the same object a draft sends

Web: `ui/web/src/lib/image.ts`'s existing resize, the one the create form's picker uses. Android: `ImageCompress`, the one `DraftScreen` uses. Nothing new on either side, and the byte limits, the 415 and the pixel 413 are the item rules.

### 6. `sure` with one candidate

`decide` returns `sure` for a single candidate that clears `SURE_FLOOR`, because there is no second to be clear of. A single candidate that does not clear it is "could be one of these" with one row — which is why the cut never goes below two when two exist above the floor.

### 7. The word fallback answers, and never claims

With `TALDRO_EMBEDDINGS=off` the route answers from `retrieve::hits` with no embedder — the word list — with `matched: "words"`, the reciprocal-rank scores, no floor, no spread and `sure` always false. The clients show **Could be one of these** with `FIND_WORDS_NOTE` beneath the heading. The floor and the margin are calibrated for cosine similarity and mean nothing on a reciprocal-rank score; applying them there would drop every candidate (an RRF score is about 0.016).

### 8. The route is `Member<Viewer>`; the create is gated on the client

As `ai/ask` is. **Create it from this photo** is composed only when the caller may write, the same rule `LookupView`'s `canWrite` and `ResolveSheet`'s gates already follow — a control that is not offered is a 403 that cannot happen.

### 9. No new configuration, and the draft's own brake

No `TALDRO_AI_FINDS_PER_MIN`, no chart value, no `values.yaml` change. `state.ai_limiter` (`TALDRO_AI_DRAFTS_PER_MIN`) is the brake, for the reason the spec gives. A reviewer should see `deploy/helm/` absent from every `gh pr diff --name-only` in this plan.

### 10. `ai.find` is its own boolean

Even though it equals `ai.drafts` today. The Look up screen depends on *find*; the create form depends on *drafts*. `ai_server.rs` asserts both, and MF1 is the test that a server with no provider offers neither.

### 11. The contract's `501` window is answered honestly

Between PR F1 and PR F2 the route answers `501 not_implemented`. Both client lanes map it to `FIND_FAILED` through their existing failure path (`failureLine` / `AiCopy.noticeFor`), which already falls through to one line for everything that is not an answerable refusal. No client shows "not implemented".

### 12. A nameless draft stays `ok`, as it does for `draft` today

`settle_answer` is called with `Ok::<RawDraft, Infallible>` and `normalise`'s `Err` answers `502` — byte for byte what `ai/draft` does. Settling it `degenerate` would be better and is a **follow-up for both handlers together** (spec, *Follow-ups*); one of the two changing alone is exactly the drift `ledger.rs` warns about.

### 13. The calibration is a fixture, not a comment

`api/tests/fixtures/find_calibration.json` holds the 17 passages, the 35 terms and the score each term gave each passage, as measured on 2026-09-22. `find_rule.rs` runs `decide` over those recorded scores and asserts the classification the spec states: 13 sure and all correct, zero sure among the 8 absent and the 3 ambiguous. No model runs in that test — the scores are data — so it is fast, deterministic and still the thing that fails when somebody moves a threshold.

### 14. The New item pass is a layout and a component change, not a redesign

The palette does not move: teal stays the one accent (`teal[7]` light, `teal[4]` dark on the web; `MaterialTheme.colorScheme.primary` on Android), surfaces stay `--taldro-surface` / `surfaceVariant`, and the property rows adopt #326's treatment rather than inventing a second. What changes is hierarchy: one filled full-width AI action instead of an outline button in a row with two dimmed strings; four named sections instead of one undifferentiated stack; drafted values as chips that are their own undo instead of a word in a `description` slot plus a separate Remove control. Nothing animates that did not animate before.

### 15. Both New item PRs capture before and after

Light and dark, the same surface, from the commit before the change and from the tip. They go in the PR body, not in `web-parity-shots/` — that directory is the parity record and these are a change record.

### 16. The e2e flow is opt-in, exactly as flow 22 is

`24-find-by-photo` calls a real provider, costs about a cent, signs in as the staging owner through `subflows/sign-in-owner.yaml`, is left out of the default selection with one loud line when `.env.e2e` carries no owner credentials, and an explicit `--flows 24` fails loudly without them. It asserts **structure and never wording**: that a candidate row or the "nothing matches" panel appeared, that the photo is still on screen, and that **Create it from this photo** reaches the create form with a name in it.

---

## Task 1: The naming rule on the web — `ui/web/src/ai/copy.ts` and its three call sites

**Files:**
- Modify: `ui/web/src/ai/copy.ts`, `ui/web/src/ai/copy.test.ts`, `ui/web/src/ai/AiSettings.tsx`, `ui/web/src/ai/AskPage.tsx`, `ui/web/src/components/AppShell.tsx`
- Branch: `feat/ai-naming` (from `origin/main`)

**Interfaces:**

```ts
export const DRAFT_ACTION = 'AI draft from photo'
export const AUTO_DRAFT_LABEL = 'AI draft from photos automatically'
export const ASK_NAV = 'Ask AI'
export const ASK_HEADING = 'Ask taldro'
export const ASK_SEND = 'Ask AI'
export const AI_SPENDING_CONTROLS: Readonly<Record<string, string>>
```

- [ ] **Step 1: Cut the branch**

```bash
cd ~/Sync/code/taldro && git fetch origin main
git worktree add .claude/worktrees/ai-naming -b feat/ai-naming origin/main
```

- [ ] **Step 2: The failing test**

Append to `ui/web/src/ai/copy.test.ts`:

```ts
describe('the naming rule: call AI if it is AI', () => {
  /**
   * Owner rule, 2026-09-22. Every control whose action goes to the provider and spends an AI
   * action says so in its own visible label -- because a person pressing it is spending money
   * and the word "AI" is the only warning the interface gives them. The list is data, so a
   * control added later is added here or it is not covered, and the assertion names the id it
   * failed on rather than "some label".
   * Mutation (MN1): drop the leading `AI ` from `DRAFT_ACTION` -> this fails naming
   * `draft.action`.
   */
  it('every control that spends an AI action says AI', () => {
    const entries = Object.entries(AI_SPENDING_CONTROLS)
    expect(entries.length).toBe(5)
    for (const [id, label] of entries) {
      expect(label, `${id} spends an AI action and must say so`).toMatch(/\bAI\b/)
    }
  })

  /**
   * The exact strings, so the Android mapping test has something to be equal to and a reviewer
   * can read the rule without reading the components.
   */
  it('spells each renamed control exactly', () => {
    expect(AI_SPENDING_CONTROLS['draft.action']).toBe('AI draft from photo')
    expect(AI_SPENDING_CONTROLS['draft.switch']).toBe('AI draft from photos automatically')
    expect(AI_SPENDING_CONTROLS['ask.entry']).toBe('Ask AI')
    expect(AI_SPENDING_CONTROLS['ask.send']).toBe('Ask AI')
    expect(ASK_HEADING).toBe('Ask taldro')
  })

  /**
   * The other half of the rule, and the half that is easy to lose: searching by meaning is the
   * LOCAL embedding search. It needs no provider, costs nothing, and nothing leaves the server.
   * Labelling it "AI" would teach people that the word means "a thing that might cost money"
   * in one place and "a thing that does" everywhere else, and the warning stops working.
   * Mutation (MN2): rename `MEANING_HEADING` to 'Also matching with AI' -> the first assertion
   * fails, and the membership assertion below fails with it.
   */
  it('the free search by meaning is not an AI control', () => {
    expect(MEANING_HEADING).toBe('Also matching by meaning')
    expect(MEANING_MARK).toBe('matched by meaning')
    expect(Object.values(AI_SPENDING_CONTROLS)).not.toContain(MEANING_HEADING)
    expect(Object.values(AI_SPENDING_CONTROLS)).not.toContain(MEANING_MARK)
  })
})
```

Add to that file's import from `@/ai/copy`: `AI_SPENDING_CONTROLS`, `ASK_HEADING`, `MEANING_HEADING`, `MEANING_MARK`.

- [ ] **Step 3: Watch it fail**

```bash
git push -u origin feat/ai-naming
w0-build feat/ai-naming 'cd ui/web && npm ci && npm run test -- src/ai/copy.test.ts; echo "EXIT=$?"'
```

Expected: `EXIT=1`, with `error TS2305: Module '"@/ai/copy"' has no exported member 'AI_SPENDING_CONTROLS'` (and the same for `ASK_HEADING`) reported by vitest's transform.

- [ ] **Step 4: The implementation**

In `ui/web/src/ai/copy.ts`, change the five strings and add the map. Replace the existing declarations:

```ts
/**
 * The account-page switch.
 *
 * Owner rule, 2026-09-22 -- "call AI if it's AI": the switch turns on a provider call for every
 * photograph taken, so the word is in the label and not only in the card heading above it.
 */
export const AUTO_DRAFT_LABEL = 'AI draft from photos automatically'
/** The button on the create form: the retry, and the way in when the switch is off. */
export const DRAFT_ACTION = 'AI draft from photo'
```

```ts
/**
 * The way in to the chat, from the nav column and from Home. It SPENDS, so it says AI.
 * The screen it opens is still called `ASK_HEADING` -- see below.
 */
export const ASK_NAV = 'Ask AI'
/**
 * The chat screen's own name, and only that.
 *
 * Decided question 1: the entry says AI because pressing it is how somebody spends an action;
 * the screen is a place, and "Ask taldro" is what this product has called it since slice 2 --
 * in the spec, in the threads list, in the privacy paragraph and on both clients. Renaming a
 * place to satisfy a rule about controls would cost five strings and buy nothing.
 */
export const ASK_HEADING = 'Ask taldro'
```

```ts
/** The send button. The control that spends, so it says AI. */
export const ASK_SEND = 'Ask AI'
```

And, at the end of the AI section:

```ts
/**
 * Every control whose action spends an AI action -- goes to the provider and costs somebody
 * money. Owner rule, 2026-09-22: each of these says "AI", and `copy.test.ts` is what keeps it
 * true when the sixth one is added.
 *
 * The LOCAL search by meaning is deliberately NOT here. It is computed in the API process, it
 * needs no provider, nothing leaves the server and nothing is billed; calling it AI would make
 * the word mean two different things and stop it warning anybody.
 *
 * The Android client maps onto these ids in `app/shared/.../ai/AiCopy.kt` and
 * `AiCopyMappingTest.kt` asserts the two agree.
 */
export const AI_SPENDING_CONTROLS: Readonly<Record<string, string>> = Object.freeze({
  'draft.action': DRAFT_ACTION,
  'draft.switch': AUTO_DRAFT_LABEL,
  'ask.entry': ASK_NAV,
  'ask.send': ASK_SEND,
})
```

**The map has four entries here and the test expects five.** The fifth, `'find.option': FIND_OPTION`, is added by Task 19 with the find surface; until then the count assertion in Step 2 reads `toBe(4)`. Write `4` in Step 2 and change it to `5` in Task 19 — a count that is checked is what makes a forgotten control a red test rather than a shrug.

- [ ] **Step 5: The call sites**

`ui/web/src/ai/AskPage.tsx` — the page's `h1` takes the heading, the button keeps `ASK_SEND`:

```tsx
import { ASK_HEADING, ASK_LABEL, ASK_PLACEHOLDER, ASK_SEND, ASK_SENDING, /* … */ } from './copy'
```

and at line 101 `{ASK_NAV}` becomes `{ASK_HEADING}`. `ui/web/src/components/AppShell.tsx` keeps `ASK_NAV` and needs no edit — its import is already the entry's. `ui/web/src/ai/AiSettings.tsx` keeps `AUTO_DRAFT_LABEL` and needs no edit.

Confirm with a grep that no component holds one of these strings inline:

```bash
w0-build feat/ai-naming 'cd ui/web && ! grep -rn "Draft from photo\|Ask taldro" src --include=*.tsx | grep -v "copy.ts"; echo "EXIT=$?"'
```

Expected `EXIT=0` (the grep finds nothing, so the negation succeeds).

- [ ] **Step 6: Watch it pass**

```bash
git push
w0-build feat/ai-naming 'cd ui/web && npm ci && npm run test -- src/ai src/routes/items src/components; echo "EXIT=$?"'
```

Expected `EXIT=0`. Existing tests that assert `'Draft from photo'` or `'Ask'` by name — `PhotoDraft.test.tsx`, `AskPage.test.tsx`, `NewPage.test.tsx`, `AiSettings.test.tsx` — are updated to import the constant instead of repeating the literal, in this step, and the PR body names each one.

- [ ] **Step 7: The mutation (MN1, MUST-RUN)**

```bash
perl -0pi -e "s/export const DRAFT_ACTION = 'AI draft from photo'/export const DRAFT_ACTION = 'Draft from photo'/" ui/web/src/ai/copy.ts
git push -f
w0-build feat/ai-naming 'cd ui/web && npm ci && npm run test -- src/ai/copy.test.ts; echo "EXIT=$?"'
```

Expected `EXIT=1` on `every control that spends an AI action says AI`, reported as `draft.action spends an AI action and must say so`. **Nothing else keeps that assertion true:** the label is read from the exported map rather than from a component, so no render, no snapshot and no type check is involved — the only thing that can satisfy `/\bAI\b/` for `draft.action` is the string itself. Revert with `git checkout ui/web/src/ai/copy.ts` and push.

- [ ] **Step 8: Commit**

```bash
git add ui/web/src/ai/copy.ts ui/web/src/ai/copy.test.ts ui/web/src/ai/AskPage.tsx \
        ui/web/src/ai/PhotoDraft.test.tsx ui/web/src/ai/AskPage.test.tsx \
        ui/web/src/ai/AiSettings.test.tsx ui/web/src/routes/items/NewPage.test.tsx
git commit -m "feat(ui): call AI if it's AI — every spending control says so"
```

---

## Task 2: The naming rule on Android — `AiCopy.kt`, its call sites and the mapping test

**Files:**
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyMappingTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyTest.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/AskScreen.kt`
- Branch: `feat/ai-naming` (continues Task 1)

**Interfaces:**

```kotlin
object AiCopy {
    const val ACTION: String        // "AI draft from photo"
    const val SWITCH: String        // "AI draft from photos automatically"
    const val ASK_NAV: String       // "Ask AI"
    const val ASK_HEADING: String   // "Ask taldro"   (new)
    const val ASK_SEND: String      // "Ask AI"
    val AI_SPENDING_CONTROLS: Map<String, String>
}
```

- [ ] **Step 1: The failing test**

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyMappingTest.kt`:

```kotlin
    /**
     * The owner's rule of 2026-09-22, on this client, pinned to the web's own map.
     *
     * The ids and the strings are `ui/web/src/ai/copy.ts`'s `AI_SPENDING_CONTROLS`, copied here
     * character for character. Two clients that disagree about what a button is called are two
     * products; this is the file that stops that, and it has to be a table rather than four
     * loose assertions so that a control added on one side and forgotten on the other is a
     * failing count instead of a silent gap.
     * Mutation (MN3): change `AiCopy.ACTION` alone -> the `draft.action` entry fails.
     */
    @Test
    fun the_spending_controls_read_the_same_on_both_clients() {
        assertEquals(
            mapOf(
                "draft.action" to "AI draft from photo",
                "draft.switch" to "AI draft from photos automatically",
                "ask.entry" to "Ask AI",
                "ask.send" to "Ask AI",
            ),
            AiCopy.AI_SPENDING_CONTROLS,
        )
        // The place keeps its name; only the control that spends says AI.
        assertEquals("Ask taldro", AiCopy.ASK_HEADING)
    }

    /**
     * The free half of the rule: searching by meaning runs in the API process, needs no
     * provider and bills nothing, so it is not an AI control and does not say so.
     * Mutation: add `AiCopy.MEANING_HEADING` to the map -> the map equality above fails on the
     * extra key, and this fails on the membership.
     */
    @Test
    fun the_free_search_by_meaning_is_not_an_ai_control() {
        assertEquals("Also matching by meaning", AiCopy.MEANING_HEADING)
        assertEquals(false, AiCopy.AI_SPENDING_CONTROLS.containsValue(AiCopy.MEANING_HEADING))
        assertEquals(false, AiCopy.AI_SPENDING_CONTROLS.containsValue(AiCopy.MEANING_MARK))
    }
```

In the same file, the existing `every_word_of_asking_is_the_web_s_word` asserts `assertEquals("Ask taldro", AiCopy.ASK_NAV)` and `assertEquals("Ask", AiCopy.ASK_SEND)`; change those two lines to `"Ask AI"` for both, in this step, so the file states one rule.

- [ ] **Step 2: Watch it fail**

```bash
git push
w0-build feat/ai-naming 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ai.AiCopyMappingTest"; echo "EXIT=$?"'
```

Expected `EXIT=1`, with `Unresolved reference: AI_SPENDING_CONTROLS` and `Unresolved reference: ASK_HEADING` from the Kotlin compiler.

- [ ] **Step 3: The implementation**

In `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt`:

```kotlin
    /** Owner rule, 2026-09-22 ("call AI if it's AI"): this switch turns on a provider call per photograph. */
    const val SWITCH: String = "AI draft from photos automatically"
    const val ACTION: String = "AI draft from photo"
```

```kotlin
    /** The way in to the chat. It spends, so it says AI; the screen it opens is [ASK_HEADING]. */
    const val ASK_NAV: String = "Ask AI"

    /**
     * The chat screen's own name. The entry says AI because pressing it spends an action; the screen is a
     * place, and "Ask taldro" is what the spec, the threads list and the privacy paragraph have called it
     * since slice 2 (web decided question 1).
     */
    const val ASK_HEADING: String = "Ask taldro"

    const val ASK_SEND: String = "Ask AI"
```

and, beside them:

```kotlin
    /**
     * Every control whose action spends an AI action, by the web's own ids.
     *
     * `ui/web/src/ai/copy.ts`'s `AI_SPENDING_CONTROLS` is the reference; `AiCopyMappingTest` asserts this
     * map equals it entry for entry. The LOCAL search by meaning is deliberately absent: it is computed on
     * the server, needs no provider and bills nothing.
     */
    val AI_SPENDING_CONTROLS: Map<String, String> =
        mapOf(
            "draft.action" to ACTION,
            "draft.switch" to SWITCH,
            "ask.entry" to ASK_NAV,
            "ask.send" to ASK_SEND,
        )
```

Task 23 adds `"find.option" to FIND_OPTION` here and to the test's expected map, together with the web's.

- [ ] **Step 4: The call sites**

`AskScreen.kt` — the screen's title takes `AiCopy.ASK_HEADING`; the send button keeps `AiCopy.ASK_SEND`. `SettingsScreen.kt:537` keeps `AiCopy.SWITCH` and needs no edit; `DraftScreen.kt:323`, `BrowseScreen.kt:755` and `HomeScreen.kt:959` keep `AiCopy.ACTION` (two of them as a `contentDescription`, which is the camera control's visible name to a screen reader and is therefore covered by the rule) and need no edit. Wherever `AskScreen` or the hub composes the entry, it takes `AiCopy.ASK_NAV`.

```bash
w0-build feat/ai-naming 'cd app && ! grep -rn "\"Draft from photo\"\|\"Ask taldro\"" shared/src/commonMain --include=*.kt | grep -v AiCopy.kt; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 5: Watch it pass**

```bash
git push
w0-build feat/ai-naming 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ai.*"; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 6: The mutation (MN3)**

```bash
perl -0pi -e 's/const val ACTION: String = "AI draft from photo"/const val ACTION: String = "Draft from photo"/' \
  app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt
git push -f
w0-build feat/ai-naming 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ai.AiCopyMappingTest"; echo "EXIT=$?"'
```

Expected `EXIT=1` on `the_spending_controls_read_the_same_on_both_clients`, with the map equality reporting `draft.action`. Revert and push.

- [ ] **Step 7: Format and commit**

```bash
w0-fmt feat/ai-naming app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt \
       app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyMappingTest.kt | git apply
git add app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyMappingTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyTest.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/AskScreen.kt
git commit -m "feat(app): call AI if it's AI — the same five words as the web"
```

---

## Task 3: PR N1 — the whole gate, the must-run mutations, the merge

**Files:** none changed; this task runs and merges.

- [ ] **Step 1: The web gate**

```bash
git push
w0-build feat/ai-naming 'cd ui/web && npm ci && npm run lint && npm run typecheck && npm run test && npm run build; echo "EXIT=$?"'
```

Expected `EXIT=0`. A Prettier complaint comes back as `w0-fmt feat/ai-naming <paths> | git apply` and is committed as `style(ui): prettier`.

- [ ] **Step 2: The app gate**

```bash
w0-build feat/ai-naming 'mise run app:check && mise run app:client:check && cd app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 3: The must-run mutations, batched**

Write `scripts/mut-ai-naming.sh` **on the branch** (Global Constraint: nothing longer than two lines goes inline), commit it, push, and run it in one call. It applies each mutation, runs the one named test, records RED or GREEN, reverts, and moves on:

```bash
#!/usr/bin/env bash
# Batched must-run mutations for PR N1. Each must print RED.
set -uo pipefail
cd "$(dirname "$0")/.."
run_web() { (cd ui/web && npm run test -- "$1" >/dev/null 2>&1) && echo "GREEN (BAD)" || echo "RED (good)"; }
run_app() { (cd app && ./gradlew --no-daemon -q :shared:testDebugUnitTest --tests "$1" >/dev/null 2>&1) && echo "GREEN (BAD)" || echo "RED (good)"; }

echo -n "MN1 draft.action loses AI: "
perl -0pi -e "s/export const DRAFT_ACTION = 'AI draft from photo'/export const DRAFT_ACTION = 'Draft from photo'/" ui/web/src/ai/copy.ts
run_web src/ai/copy.test.ts
git checkout ui/web/src/ai/copy.ts

echo -n "MN2 search by meaning relabelled AI: "
perl -0pi -e "s/export const MEANING_HEADING = 'Also matching by meaning'/export const MEANING_HEADING = 'Also matching with AI'/" ui/web/src/ai/copy.ts
run_web src/ai/copy.test.ts
git checkout ui/web/src/ai/copy.ts

echo -n "MN3 Android drifts from the web: "
perl -0pi -e 's/const val ACTION: String = "AI draft from photo"/const val ACTION: String = "Draft from photo"/' app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt
run_app "com.taldro.app.ai.AiCopyMappingTest"
git checkout app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt
```

```bash
git add scripts/mut-ai-naming.sh && git commit -m "test(ui): the batched must-run mutations for the naming rule" && git push
w0-build feat/ai-naming 'cd ui/web && npm ci >/dev/null && cd ../.. && bash scripts/mut-ai-naming.sh; echo "EXIT=$?"'
```

Expected: three `RED (good)` lines and `EXIT=0`.

- [ ] **Step 4: Open the PR**

```bash
gh pr create --base main --head feat/ai-naming \
  --title "feat(ui): call AI if it's AI — every control that spends an action says so" \
  --body "<the wording table's five changed entries, the three RED mutation lines, and 'not run: none — all three are must-run'>"
```

- [ ] **Step 5: The merge gate, in the foreground**

```bash
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
```

Expected `EXIT=0`, and the name list holds only paths under `ui/web/src/ai/`, `ui/web/src/routes/items/NewPage.test.tsx`, `app/shared/src/`, and `scripts/mut-ai-naming.sh`. Anything else is rebased out.

- [ ] **Step 6: Merge and clean up**

```bash
gh pr merge --squash <url>
cd ~/Sync/code/taldro && git worktree remove .claude/worktrees/ai-naming && git branch -D feat/ai-naming
```

---

## Task 4: New item, web — one prominent AI action (`AiAction.tsx`)

**Files:**
- Create: `ui/web/src/ai/AiAction.tsx`, `ui/web/src/ai/AiAction.test.tsx`
- Modify: `ui/web/src/ai/copy.ts`, `ui/web/src/routes/items/NewPage.tsx`
- Delete: `ui/web/src/ai/PhotoDraft.tsx`, `ui/web/src/ai/PhotoDraft.test.tsx`
- Branch: `feat/ui-new-item-design` (from `origin/main`, after PR N1 merged)

**Interfaces:**

```tsx
export function AiAction({
  label, onRun, running, runningLabel, error, counter, generic, testId,
}: {
  label: string
  /** `null` when there is nothing to run on -- no photo chosen yet. */
  onRun: (() => void) | null
  running: boolean
  runningLabel: string
  error: ApiError | null
  counter: AiCounter
  generic: boolean
  testId: string
}): ReactNode
```

**The design decision this task encodes** (spec, *New item*): today the draft control is an outline `Button` sharing a `Group` with a dimmed counter and a dimmed "generic model" string — three things of equal visual weight, none of them the action. It becomes **one filled, full-width action** with the counter and the model note as a single quiet line beneath it, and the failure line where it already is. One bold thing on the form; everything else quiet. The palette does not move: `variant="filled"` picks up `teal[7]` in light and `teal[4]` in dark from `theme.ts`'s `primaryShade`, which is the accent this app already has.

- [ ] **Step 1: Cut the branch**

```bash
cd ~/Sync/code/taldro && git fetch origin main
git worktree add .claude/worktrees/ui-new-item -b feat/ui-new-item-design origin/main
git -C .claude/worktrees/ui-new-item log --oneline -1 -- ui/web/src/ai/copy.ts    # must show PR N1
```

- [ ] **Step 2: The failing test**

Create `ui/web/src/ai/AiAction.test.tsx`:

```tsx
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'

import { AiAction } from '@/ai/AiAction'
import { DRAFTING, DRAFT_ACTION, GENERIC_MODEL, NO_COUNTER } from '@/ai/copy'
import { ApiError } from '@/api/errors'

import { renderWithProviders } from '../../test/render'

function props(over: Partial<Parameters<typeof AiAction>[0]> = {}) {
  return {
    label: DRAFT_ACTION,
    onRun: vi.fn(),
    running: false,
    runningLabel: DRAFTING,
    error: null,
    counter: NO_COUNTER,
    generic: false,
    testId: 'new.aiAction',
    ...over,
  }
}

describe('AiAction', () => {
  /**
   * The whole point of the component: ONE action, named, reachable, and the two notes beneath
   * it rather than beside it. `accessibleName` and not `textContent`, because the counter used
   * to sit inside the same `Group` and a reader tabbing to the button heard three strings.
   */
  it('is one named action with its notes underneath', () => {
    renderWithProviders(
      <AiAction
        {...props({ counter: { text: '12 free AI actions left', exhausted: false, alert: null }, generic: true })}
      />,
    )
    const button = screen.getByRole('button', { name: DRAFT_ACTION })
    expect(button).toBeEnabled()
    expect(button.textContent).toBe(DRAFT_ACTION)
    const notes = screen.getByTestId('new.aiAction-notes')
    expect(notes.textContent).toContain('12 free AI actions left')
    expect(notes.textContent).toContain(GENERIC_MODEL)
  })

  /**
   * `exhausted` is a refusal this screen can make itself -- the request could only 403 -- and
   * the same one the server's own 403 produces. A control that is offered and then refused is
   * one AI action's worth of somebody's time and none of their money, which is worse than not
   * offering it.
   * Mutation (MD2): drop `counter.exhausted` from the `disabled` expression -> this fails on
   * `toBeDisabled`.
   */
  it('offers no AI action when the next one can only be refused', () => {
    const onRun = vi.fn()
    renderWithProviders(
      <AiAction {...props({ onRun, counter: { text: 'No AI actions left', exhausted: true, alert: null } })} />,
    )
    expect(screen.getByRole('button', { name: DRAFT_ACTION })).toBeDisabled()
  })

  it('offers nothing to run on before a photo is chosen', () => {
    renderWithProviders(<AiAction {...props({ onRun: null })} />)
    expect(screen.getByRole('button', { name: DRAFT_ACTION })).toBeDisabled()
  })

  /**
   * While it runs, the action itself says so and the polite region stays the one the picker
   * already owns -- this app has one polite region per screen, and the resize has finished
   * before the draft is sent (slice 1's rule, `PhotoDraft.tsx`).
   */
  it('says what it is doing on the action, in one polite region', () => {
    renderWithProviders(<AiAction {...props({ running: true })} />)
    expect(screen.getByRole('button', { name: DRAFTING })).toBeDisabled()
    expect(screen.getAllByRole('status')).toHaveLength(1)
  })

  it('shows the failure where the action is', async () => {
    const error = new ApiError({ status: 502, code: 'bad_gateway', message: 'x', detail: { reason: 'ai_provider' } })
    renderWithProviders(<AiAction {...props({ error })} />)
    expect(await screen.findByRole('alert')).toHaveTextContent('No draft this time')
  })

  it('runs once per press', async () => {
    const onRun = vi.fn()
    renderWithProviders(<AiAction {...props({ onRun })} />)
    await userEvent.click(screen.getByRole('button', { name: DRAFT_ACTION }))
    expect(onRun).toHaveBeenCalledTimes(1)
  })
})
```

- [ ] **Step 3: Watch it fail**

```bash
git push -u origin feat/ui-new-item-design
w0-build feat/ui-new-item-design 'cd ui/web && npm ci && npm run test -- src/ai/AiAction.test.tsx; echo "EXIT=$?"'
```

Expected `EXIT=1`: `Failed to resolve import "@/ai/AiAction"`.

- [ ] **Step 4: The implementation**

Create `ui/web/src/ai/AiAction.tsx`:

```tsx
import { Button, Stack, Text } from '@mantine/core'
import type { ReactNode } from 'react'

import type { ApiError } from '@/api/errors'

import { GENERIC_MODEL, failureLine } from './copy'
import type { AiCounter } from './copy'

/**
 * One AI action, on the block it belongs to, with everything it has to say underneath it.
 *
 * What it replaces (spec, *New item*): an outline button sharing a row with a dimmed counter
 * and a dimmed "generic model" string -- three things of equal weight, none of them the action,
 * and three strings in the button's accessible neighbourhood. Here the button is the one filled
 * control on the form, the two notes are one quiet line under it, and the failure keeps the
 * place and the politeness it already had.
 *
 * It owns no state and makes no request: the form owns the mutation, because the form is what
 * the answer changes. That split is why the failure line is derived from the `ApiError` here --
 * `failureLine` decides which sentence it is and is unit-tested without a DOM.
 */
export function AiAction({
  label,
  onRun,
  running,
  runningLabel,
  error,
  counter,
  generic,
  testId,
}: {
  label: string
  /** `null` while there is nothing to run on. */
  onRun: (() => void) | null
  running: boolean
  runningLabel: string
  error: ApiError | null
  counter: AiCounter
  generic: boolean
  testId: string
}): ReactNode {
  // A refusal this screen can make itself: with the count at zero the request could only 403,
  // and the same sentence is what the server's own 403 produces through `failureLine` when the
  // count here is stale because another device spent the last one.
  const disabled = onRun === null || running || counter.exhausted
  const line = error !== null ? failureLine(error) : counter.alert
  const notes = [counter.text, generic ? GENERIC_MODEL : null].filter((s) => s !== null)

  return (
    <Stack gap={6}>
      <Button
        type="button"
        variant="filled"
        fullWidth
        size="md"
        data-testid={testId}
        disabled={disabled}
        onClick={() => onRun?.()}
        {...(running ? { role: 'status' } : {})}
      >
        {running ? runningLabel : label}
      </Button>
      {notes.length === 0 ? null : (
        <Text size="sm" c="dimmed" data-testid={`${testId}-notes`}>
          {notes.join(' · ')}
        </Text>
      )}
      {line === null ? null : (
        <Text size="sm" c="red" role="alert">
          {line}
        </Text>
      )}
    </Stack>
  )
}
```

`role="status"` moves onto the button while it runs rather than onto a second `Text`: that is what makes the app's one-polite-region rule hold with the picker's "Resizing the photo…" directly above, and what the fourth test asserts.

- [ ] **Step 5: Replace `PhotoDraft` at its one call site**

In `ui/web/src/routes/items/NewPage.tsx`, the `{canDraft ? <PhotoDraft … /> : null}` block becomes:

```tsx
          {canDraft ? (
            <AiAction
              label={DRAFT_ACTION}
              onRun={
                form.image === undefined || form.image === null
                  ? null
                  : () => runDraft(form.image as ImageWrite)
              }
              running={draft.isPending}
              runningLabel={DRAFTING}
              error={draft.error === null ? null : toApiError(draft.error)}
              counter={counter}
              generic={ai.generic}
              testId="new.aiAction"
            />
          ) : null}
```

Delete `ui/web/src/ai/PhotoDraft.tsx` and `ui/web/src/ai/PhotoDraft.test.tsx`; the cases that file covered are in `AiAction.test.tsx` above, case for case (the PR body lists the mapping).

- [ ] **Step 6: Watch it pass**

```bash
git push
w0-build feat/ui-new-item-design 'cd ui/web && npm ci && npm run test -- src/ai src/routes/items; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 7: The mutation (MD2)**

```bash
perl -0pi -e 's/const disabled = onRun === null \|\| running \|\| counter\.exhausted/const disabled = onRun === null || running/' ui/web/src/ai/AiAction.tsx
git push -f
w0-build feat/ui-new-item-design 'cd ui/web && npm ci && npm run test -- src/ai/AiAction.test.tsx; echo "EXIT=$?"'
```

Expected `EXIT=1` on `offers no AI action when the next one can only be refused`. Revert and push.

- [ ] **Step 8: Commit**

```bash
git add ui/web/src/ai/AiAction.tsx ui/web/src/ai/AiAction.test.tsx ui/web/src/routes/items/NewPage.tsx
git rm ui/web/src/ai/PhotoDraft.tsx ui/web/src/ai/PhotoDraft.test.tsx
git commit -m "feat(ui): one prominent AI action on the new-item form"
```

---

## Task 5: New item, web — drafted values as chips that undo themselves, and four sections

**Files:**
- Create: `ui/web/src/ai/DraftedChip.tsx`, `ui/web/src/ai/DraftedChip.test.tsx`
- Modify: `ui/web/src/ai/copy.ts`, `ui/web/src/ai/draftState.ts`, `ui/web/src/ai/draftState.test.ts`, `ui/web/src/routes/items/NewPage.tsx`, `ui/web/src/routes/items/NewPage.test.tsx`
- Branch: `feat/ui-new-item-design` (continues Task 4)

**Interfaces:**

```ts
// copy.ts
export const SECTION_PHOTO = 'Photo'
export const SECTION_WHAT = 'What it is'
export const SECTION_WHERE = 'Where and how many'
export const SECTION_DETAILS = 'Details'
export function draftedClear(field: string): string   // `Clear the drafted ${field}`

// draftState.ts
export function cleared(state: DraftState, field: string): DraftState
```

```tsx
// DraftedChip.tsx
export function draftedChip(
  marks: ReadonlySet<string>,
  field: string,
  label: string,
  onClear: () => void,
): { description?: ReactNode }
```

- [ ] **Step 1: The failing test**

Create `ui/web/src/ai/DraftedChip.test.tsx`:

```tsx
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'

import { DRAFTED, draftedClear } from '@/ai/copy'
import { draftedChip } from '@/ai/DraftedChip'

import { renderWithProviders } from '../../test/render'

describe('draftedChip', () => {
  it('says nothing about a field the draft did not fill', () => {
    expect(draftedChip(new Set(['name']), 'description', 'Description', vi.fn())).toEqual({})
  })

  /**
   * The mark and its undo are ONE control, because they are one thought: "the model wrote this
   * and I do not want it". Before this they were a word in the `description` slot and a Remove
   * control somewhere else, and a person who disagreed with a drafted value had to find the
   * second one.
   */
  it('marks a drafted field and names what clearing it would clear', () => {
    const onClear = vi.fn()
    const chip = draftedChip(new Set(['name']), 'name', 'Name', onClear)
    renderWithProviders(<div>{chip.description}</div>)
    expect(screen.getByText(DRAFTED)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: draftedClear('Name') })).toBeInTheDocument()
  })

  it('clears on one press', async () => {
    const onClear = vi.fn()
    const chip = draftedChip(new Set(['name']), 'name', 'Name', onClear)
    renderWithProviders(<div>{chip.description}</div>)
    await userEvent.click(screen.getByRole('button', { name: draftedClear('Name') }))
    expect(onClear).toHaveBeenCalledTimes(1)
  })
})
```

Append to `ui/web/src/routes/items/NewPage.test.tsx`:

```tsx
  /**
   * The rule the chip exists for, end to end on the real form.
   *
   * A chip that took the MARK off and left the model's words in the field would be the worst of
   * both: the person believes they rejected the draft, the form still holds it, and a press of
   * **Create item** saves a name nobody wrote. Slice 1 could not have this defect because there
   * was no undo at all; this task adds one, so this is the test that comes with it.
   * Mutation (MD1): `cleared` removes the mark and leaves `form[field]` alone -> the
   * `toHaveValue('')` assertion fails while the `queryByText(DRAFTED)` one still passes.
   */
  it('dismissing a drafted chip clears the field it filled', async () => {
    server.use(draftHandler({ name: 'Cordless drill', description: 'An 18 V drill.' }))
    renderNewPage()
    await pickAPhoto()
    expect(await screen.findByLabelText('Name')).toHaveValue('Cordless drill')
    expect(screen.getAllByText(DRAFTED).length).toBeGreaterThan(0)

    await userEvent.click(screen.getByRole('button', { name: draftedClear('Name') }))

    expect(screen.getByLabelText('Name')).toHaveValue('')
    expect(screen.queryByRole('button', { name: draftedClear('Name') })).not.toBeInTheDocument()
    // The description was drafted too and is untouched: one chip clears one field.
    expect(screen.getByLabelText('Description')).toHaveValue('An 18 V drill.')
  })

  /** The form's shape, so a section that disappears in a refactor is a red test. */
  it('groups the form into four named sections', () => {
    renderNewPage()
    for (const heading of [SECTION_PHOTO, SECTION_WHAT, SECTION_WHERE, SECTION_DETAILS]) {
      expect(screen.getByRole('heading', { name: heading, level: 2 })).toBeInTheDocument()
    }
  })
```

- [ ] **Step 2: Watch it fail**

```bash
git push
w0-build feat/ui-new-item-design 'cd ui/web && npm ci && npm run test -- src/ai/DraftedChip.test.tsx src/routes/items/NewPage.test.tsx; echo "EXIT=$?"'
```

Expected `EXIT=1`: `Failed to resolve import "@/ai/DraftedChip"`, and `draftedClear` / `SECTION_PHOTO` missing from `@/ai/copy`.

- [ ] **Step 3: The copy entries**

In `ui/web/src/ai/copy.ts`, in a new `// --- the new-item form ---` section:

```ts
/** The new-item form's four sections (spec, *New item*). Headings, not cards: a second radius
 *  inside one of this app's `--taldro-surface` panels reads as a second app. */
export const SECTION_PHOTO = 'Photo'
export const SECTION_WHAT = 'What it is'
export const SECTION_WHERE = 'Where and how many'
export const SECTION_DETAILS = 'Details'

/**
 * The accessible name of a drafted chip's dismiss. It names the FIELD, because a form with four
 * drafted chips has four dismisses and "Clear" four times is a list a screen reader cannot use.
 */
export function draftedClear(field: string): string {
  return `Clear the drafted ${field}`
}
```

- [ ] **Step 4: `cleared` in `draftState.ts`**

```ts
/**
 * The person rejected what the model wrote in one field: the value goes AND the mark goes.
 *
 * Both, and that is the whole rule. Taking only the mark off would leave the model's words in
 * the field, unmarked, in a form the person believes they corrected -- and **Create item**
 * would save them. Taking only the value out would leave a "drafted" chip over an empty box.
 */
export function cleared(state: DraftState, field: string): DraftState {
  const marks = new Set(state.marks)
  marks.delete(field)
  return { ...state, marks }
}
```

`cleared` owns the MARK; the FORM's own value is cleared by the caller in the same handler, because `DraftState` does not hold the form. Both halves live in one place on the page — the `onClear` the chip is given:

```tsx
const clearDrafted = (field: keyof ItemForm & string, empty: ItemForm[typeof field]) => {
  update({ ...form, [field]: empty })
  setState((s) => cleared(s, field))
}
```

Add to `draftState.test.ts`:

```ts
  /** Mutation: `cleared` returns `state` -> the second assertion fails. */
  it('forgets that a cleared field was ever drafted', () => {
    const s = applyDraft(fresh(), draft({ name: 'Drill', description: 'An 18 V drill.' }))
    expect(s.marks.has('name')).toBe(true)
    const after = cleared(s, 'name')
    expect(after.marks.has('name')).toBe(false)
    expect(after.marks.has('description')).toBe(true)
  })
```

- [ ] **Step 5: `DraftedChip.tsx`**

```tsx
import { Badge, CloseButton } from '@mantine/core'
import type { ReactNode } from 'react'

import { DRAFTED, draftedClear } from './copy'

/**
 * The "drafted" mark, and its undo, as one control in the field's own wrapper.
 *
 * It returns Mantine's `description` prop rather than a component, so it drops into every field
 * exactly where `draftedMark` used to and the form's markup does not change shape: the chip
 * sits under the label, above the input, inside the field's own wrapper, and is therefore
 * associated with the input by `aria-describedby` without anybody wiring it.
 *
 * A WORD and a dismiss, never a tint: status in this app is never carried by colour alone.
 */
export function draftedChip(
  marks: ReadonlySet<string>,
  field: string,
  /** The field's visible label, for the dismiss's accessible name. */
  label: string,
  onClear: () => void,
): { description?: ReactNode } {
  if (!marks.has(field)) return {}
  return {
    description: (
      <Badge
        variant="light"
        color="teal"
        radius="sm"
        data-testid={`drafted-${field}`}
        rightSection={
          <CloseButton
            size="xs"
            variant="transparent"
            aria-label={draftedClear(label)}
            onClick={onClear}
          />
        }
      >
        {DRAFTED}
      </Badge>
    ),
  }
}
```

`draftedMark` stays exported and unused by `NewPage`; `DetailPage` still calls it. Removing it is out of this PR's scope and the PR body says so.

- [ ] **Step 6: The four sections in `NewPage.tsx`**

The single `<Paper>` becomes four, each with an `h2`. Order, and why: the photo comes first because it is what starts the AI action and because it is the one thing a person has in their hand; then what the thing is; then where and how many; then the details somebody may never open.

```tsx
<Paper withBorder radius="lg" p="md" bg="var(--taldro-surface)">
  <Stack gap="md">
    <Title order={2} fz="h4">{SECTION_PHOTO}</Title>
    <ImagePicker … />
    {canDraft ? <AiAction … /> : null}
  </Stack>
</Paper>

<Paper withBorder radius="lg" p="md" bg="var(--taldro-surface)">
  <Stack gap="md">
    <Title order={2} fz="h4">{SECTION_WHAT}</Title>
    <TextInput id="name" label="Name" … {...draftedChip(marks, 'name', 'Name', () => clearDrafted('name', ''))} />
    <Textarea id="description" label="Description" … {...draftedChip(marks, 'description', 'Description', () => clearDrafted('description', ''))} />
  </Stack>
</Paper>

<Paper …>{SECTION_WHERE}: the quantity field and `ItemNumberField`</Paper>
<Paper …>{SECTION_DETAILS}: `TagInput` and `PropertiesEditor`</Paper>
```

`fz="h4"` on an `h2`: the page's `h1` is the item's title and a second `h1`-sized heading four times over would make the form shout. The document outline is right and the type scale is quiet — which is the section's job.

`PropertiesEditor` keeps its own per-row remove and adopts #326's property-row treatment; no change to that component is in this PR, and the PR body says which row of the parity checklist it leaves alone.

- [ ] **Step 7: Watch it pass**

```bash
git push
w0-build feat/ui-new-item-design 'cd ui/web && npm ci && npm run test -- src/ai src/routes/items; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 8: The mutation (MD1, MUST-RUN)**

```bash
perl -0pi -e 's/  update\(\{ \.\.\.form, \[field\]: empty \}\)\n//' ui/web/src/routes/items/NewPage.tsx
git push -f
w0-build feat/ui-new-item-design 'cd ui/web && npm ci && npm run test -- src/routes/items/NewPage.test.tsx; echo "EXIT=$?"'
```

Expected `EXIT=1` on `dismissing a drafted chip clears the field it filled`, at `expect(screen.getByLabelText('Name')).toHaveValue('')` — received `'Cordless drill'`.

**Why nothing else keeps that assertion true.** The chip's visibility is driven by `marks`, which `cleared` still updates, so the "the chip is gone" assertion in the same test stays green and would have hidden this on its own — that is exactly why the value assertion is written first and separately. No type error is produced (the handler still type-checks with one statement), no other test reads the field's value after a dismiss, and `create` is never submitted in this test, so no request-body assertion covers it either. The only thing that fails is the value.

Revert and push.

- [ ] **Step 9: Commit**

```bash
git add ui/web/src/ai/DraftedChip.tsx ui/web/src/ai/DraftedChip.test.tsx ui/web/src/ai/copy.ts \
        ui/web/src/ai/draftState.ts ui/web/src/ai/draftState.test.ts \
        ui/web/src/routes/items/NewPage.tsx ui/web/src/routes/items/NewPage.test.tsx
git commit -m "feat(ui): drafted values are chips that undo themselves, and the form has sections"
```

---

## Task 6: PR N2 — before-and-after captures, the whole gate, the merge

**Files:**
- Modify: `ui/web/scripts/shots.mjs` (one entry)
- Branch: `feat/ui-new-item-design`

- [ ] **Step 1: The captures**

Add a `new-item` surface to `ui/web/scripts/shots.mjs` beside the ones already there: the create form with a photo chosen, a draft applied (name and description marked), the AI action present and the counter at 12, in light and in dark. It is driven by the same Playwright entry point `ai-screenshots.mjs` uses, against the production bundle, with the API stubbed by the script's existing route interception — no server and no AI key.

```bash
git push
w0-build feat/ui-new-item-design 'cd ui/web && npm ci && npm run build && PW=1 node scripts/shots.mjs --only new-item; echo "EXIT=$?"'
```

- [ ] **Step 2: The BEFORE captures, from the commit before this PR**

```bash
w0-build origin/main 'cd ui/web && npm ci && npm run build && PW=1 node scripts/shots.mjs --only new-item --out /tmp/before; echo "EXIT=$?"'
```

- [ ] **Step 3: Bring the four PNGs back through stdout**

```bash
w0-build feat/ui-new-item-design 'cd ui/web && for f in out/new-item-light.png out/new-item-dark.png /tmp/before/new-item-light.png /tmp/before/new-item-dark.png; do echo "== $f"; base64 -w0 "$f"; echo; done; echo "EXIT=$?"'
```

Decode locally into `/tmp/claude-*/scratchpad/` and attach the four to the PR body as before/after. **They are not committed**: `web-parity-shots/` is the parity record, and a change record belongs in the PR (Decided question 15).

- [ ] **Step 4: The whole gate**

```bash
w0-build feat/ui-new-item-design 'cd ui/web && npm ci && npm run lint && npm run typecheck && npm run test && npm run build; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 5: The must-run mutation, batched**

`scripts/mut-ui-new-item.sh` on the branch, with MD1 and MD2 in the shape Task 3's script uses. Run it in one call; expect two `RED (good)` lines and `EXIT=0`.

- [ ] **Step 6: Open the PR, watch, check the scope, merge**

```bash
gh pr create --base main --head feat/ui-new-item-design \
  --title "feat(ui): New item — one AI action, drafted chips that undo themselves, four sections" \
  --body "<before/after light and dark, the four new copy entries, MD1 and MD2 RED, 'not run: none'>"
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
gh pr merge --squash <url>
cd ~/Sync/code/taldro && git worktree remove .claude/worktrees/ui-new-item && git branch -D feat/ui-new-item-design
```

The name list must hold only `ui/web/src/ai/`, `ui/web/src/routes/items/`, `ui/web/scripts/shots.mjs` and `scripts/mut-ui-new-item.sh`. **No path under `api/` or `app/`.**

---

## Task 7: New item, Android — the AI action on the draft screen

**Files:**
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/DraftScreen.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`
- Create: `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/DraftActionTest.kt`
- Branch: `feat/app-new-item-design` (from `origin/main`, after PR N2 merged)

**Interfaces:** no new public function; `Tags.DRAFT_ACTION_NOTES = "draft.actionNotes"` is added.

**What changes.** `DraftScreen.kt:295-322` composes, in order, the counter, the generic-model label and then — conditionally — the action button. That is the web's old shape: the notes come first and the action is last and least. It becomes the web's new shape: the action first and filled, then one notes line under it carrying the counter and the model label joined by ` · `. The composition condition (`state.canDraftNow && (!state.autoDraft || state.notice != null)`) and the failure line are unchanged; `Tags.DRAFT_ACTION`, `Tags.DRAFT_COUNTER` and `Tags.DRAFT_GENERIC` keep their names so flow 22 and the existing Compose tests still find them, and `Tags.DRAFT_COUNTER` / `Tags.DRAFT_GENERIC` now sit on spans inside the one notes row.

- [ ] **Step 1: Cut the branch**

```bash
cd ~/Sync/code/taldro && git fetch origin main
git worktree add .claude/worktrees/app-new-item -b feat/app-new-item-design origin/main
git -C .claude/worktrees/app-new-item log --oneline -1 -- ui/web/src/ai/AiAction.tsx   # must show PR N2
```

- [ ] **Step 2: The failing Compose test**

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/DraftActionTest.kt`:

```kotlin
package com.taldro.app.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.taldro.app.ai.AiCopy
import com.taldro.app.ai.AiCounter
import com.taldro.app.ui.Tags
import org.junit.Rule
import org.junit.Test

/**
 * The draft screen's AI block, from fixed state -- no view model, no server, no provider.
 * The same three rules the web's `AiAction.test.tsx` asserts, so the two screens cannot drift.
 */
class DraftActionTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun the_action_is_one_control_with_its_notes_underneath() {
        rule.setContent {
            DraftAiBlockForTest(
                counter = AiCounter("12 free AI actions left", exhausted = false),
                generic = true,
            )
        }
        rule.onNodeWithTag(Tags.DRAFT_ACTION).assertIsDisplayed().assertTextContains(AiCopy.ACTION)
        rule.onNodeWithTag(Tags.DRAFT_ACTION_NOTES)
            .assertTextContains("12 free AI actions left · ${AiCopy.GENERIC_MODEL}")
    }

    /** Mutation: drop `!counter.exhausted` from the button's `enabled` -> this fails. */
    @Test
    fun a_spent_allowance_offers_no_action() {
        rule.setContent {
            DraftAiBlockForTest(counter = AiCounter("No AI actions left", exhausted = true), generic = false)
        }
        rule.onNodeWithTag(Tags.DRAFT_ACTION).assertIsNotEnabled()
    }
}
```

`DraftAiBlockForTest` is a `@Composable` in the test source that wraps `TaldroTheme { DraftAiBlock(...) }`; `DraftAiBlock` is the private composable Step 4 extracts from `DraftScreen`, made `internal` so the test module can call it — the same treatment `AskShotsTest` gives the ask screen's halves.

- [ ] **Step 3: Watch it fail**

```bash
git push -u origin feat/app-new-item-design
w0-build feat/app-new-item-design 'cd app && ./gradlew --no-daemon :androidApp:compileDebugAndroidTestKotlin; echo "EXIT=$?"'
```

Expected `EXIT=1`: `Unresolved reference: DraftAiBlock` and `Unresolved reference: DRAFT_ACTION_NOTES`.

- [ ] **Step 4: The implementation**

In `TestTags.kt`, beside `DRAFT_GENERIC`:

```kotlin
    /** The one quiet line under the AI action: the counter and the generic-model label, joined by ` · `. */
    const val DRAFT_ACTION_NOTES = "draft.actionNotes"
```

In `DraftScreen.kt`, replace the counter block, the generic block and the button block with one `internal` composable, composed where the button was:

```kotlin
/**
 * One AI action, and everything it has to say underneath it.
 *
 * `ui/web/src/ai/AiAction.tsx`, composable for composable: the button is the one filled control
 * on this screen, and the counter and the "generic model" label are one dimmed line beneath it
 * rather than two strings above it. Before this they came first and the action came last, which
 * is the opposite of what the screen is for.
 *
 * `internal` so `DraftActionTest` can compose it from fixed state.
 */
@Composable
internal fun DraftAiBlock(
    counter: AiCounter,
    generic: Boolean,
    onDraftNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(
            onClick = onDraftNow,
            // A refusal this screen can make itself: at zero the request could only 403.
            enabled = !counter.exhausted,
            shape = MaterialTheme.shapes.medium,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = PRIMARY_TARGET_DP.dp)
                    .testTag(Tags.DRAFT_ACTION),
        ) { Text(AiCopy.ACTION) }
        val notes = listOfNotNull(counter.text, AiCopy.GENERIC_MODEL.takeIf { generic })
        if (notes.isNotEmpty()) {
            Text(
                notes.joinToString(" · "),
                Modifier.testTag(Tags.DRAFT_ACTION_NOTES),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
```

`PRIMARY_TARGET_DP` rather than `SECONDARY_TARGET_DP`: this is now the screen's primary action, and the target size says so. The call site keeps its condition:

```kotlin
        if (state.canDraftNow && (!state.autoDraft || state.notice != null)) {
            DraftAiBlock(state.counter, state.generic, actions.draftNow)
        }
```

The separate `Tags.DRAFT_COUNTER` and `Tags.DRAFT_GENERIC` nodes go; the PR body names the two existing Compose tests that read them and how each was rewritten onto `DRAFT_ACTION_NOTES`.

- [ ] **Step 5: Compile the instrumented test**

```bash
git push
w0-build feat/app-new-item-design 'cd app && ./gradlew --no-daemon :androidApp:compileDebugAndroidTestKotlin; echo "EXIT=$?"'
```

Expected `EXIT=0`. It **runs** in Task 9's one emulator run.

- [ ] **Step 6: Format and commit**

```bash
w0-fmt feat/app-new-item-design app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/DraftScreen.kt \
       app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt | git apply
git add app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/DraftScreen.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt \
        app/androidApp/src/androidTest/kotlin/com/taldro/app/android/DraftActionTest.kt
git commit -m "feat(app): one prominent AI action on the draft screen"
```

---

## Task 8: New item, Android — drafted chips that undo themselves

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/DraftedChip.kt`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/DraftChipTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/DraftScreen.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyMappingTest.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`
- Branch: `feat/app-new-item-design` (continues Task 7)

**Interfaces:**

```kotlin
object AiCopy {
    fun draftedClear(field: String): String       // "Clear the drafted $field"
    const val SECTION_PHOTO / SECTION_WHAT / SECTION_WHERE / SECTION_DETAILS: String
}

@Composable
fun DraftedChip(label: String, onClear: () -> Unit, modifier: Modifier = Modifier)
```

and `MarkedField` gains `onClearDrafted: (() -> Unit)?`.

- [ ] **Step 1: The failing test**

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/DraftChipTest.kt`:

```kotlin
package com.taldro.app.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.taldro.app.ai.AiCopy
import com.taldro.app.ui.Tags
import org.junit.Rule
import org.junit.Test

class DraftChipTest {
    @get:Rule val rule = createComposeRule()

    /**
     * The rule the chip exists for. A chip that took the MARK off and left the model's words in
     * the field would be the worst of both: the person believes they rejected the draft, the
     * field still holds it, and **Add** saves a name nobody wrote.
     * Mutation (MD3): the chip's `onClear` clears `nameDrafted` and leaves `name` alone -> the
     * `assertTextEquals("")` fails while the chip-is-gone assertion still passes.
     */
    @Test
    fun dismissing_a_drafted_chip_clears_the_field_it_filled() {
        rule.setContent {
            var name by mutableStateOf("Cordless drill")
            var drafted by mutableStateOf(true)
            TaldroThemeForTest {
                MarkedFieldForTest(
                    value = name,
                    onValueChange = { name = it },
                    label = "Name",
                    drafted = drafted,
                    onClearDrafted = { name = ""; drafted = false },
                )
            }
        }
        rule.onNodeWithTag(Tags.DRAFT_NAME).assertTextEquals("Name", "Cordless drill")
        rule.onNodeWithContentDescription(AiCopy.draftedClear("Name")).performClick()
        rule.onNodeWithTag(Tags.DRAFT_NAME).assertTextEquals("Name", "")
        rule.onNodeWithContentDescription(AiCopy.draftedClear("Name")).assertDoesNotExist()
    }
}
```

Append to `AiCopyMappingTest.kt`:

```kotlin
    /** The new-item form's words, from `ui/web/src/ai/copy.ts`. */
    @Test
    fun every_word_of_the_new_item_form_is_the_web_s_word() {
        assertEquals("Photo", AiCopy.SECTION_PHOTO)
        assertEquals("What it is", AiCopy.SECTION_WHAT)
        assertEquals("Where and how many", AiCopy.SECTION_WHERE)
        assertEquals("Details", AiCopy.SECTION_DETAILS)
        assertEquals("Clear the drafted Name", AiCopy.draftedClear("Name"))
        assertEquals("drafted", AiCopy.MARK)
    }
```

- [ ] **Step 2: Watch it fail**

```bash
git push
w0-build feat/app-new-item-design 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ai.AiCopyMappingTest"; echo "EXIT=$?"'
```

Expected `EXIT=1`: `Unresolved reference: SECTION_PHOTO` and `Unresolved reference: draftedClear`.

- [ ] **Step 3: The copy entries**

In `AiCopy.kt`:

```kotlin
    // --- the new-item form (web decided question 1) ---

    const val SECTION_PHOTO: String = "Photo"
    const val SECTION_WHAT: String = "What it is"
    const val SECTION_WHERE: String = "Where and how many"
    const val SECTION_DETAILS: String = "Details"

    /** The dismiss's content description. It names the FIELD: four chips with four "Clear"s is a list nobody can use. */
    fun draftedClear(field: String): String = "Clear the drafted $field"
```

- [ ] **Step 4: `DraftedChip.kt`**

```kotlin
/**
 * The "drafted" mark, and its undo, as one control in the field's own label row.
 *
 * `ui/web/src/ai/DraftedChip.tsx`: a WORD and a dismiss, never a tint -- status in this app is
 * never carried by colour alone, and a chip that only tinted the box would say nothing to a
 * screen reader and nothing to anyone who cannot tell teal from grey.
 */
@Composable
fun DraftedChip(
    label: String,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.testTag(Tags.draftChip(label)),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            AiCopy.MARK,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        IconButton(
            onClick = onClear,
            modifier = Modifier.size(SECONDARY_TARGET_DP.dp),
        ) {
            Icon(TaldroIcons.Close, contentDescription = AiCopy.draftedClear(label))
        }
    }
}
```

`Tags.draftChip(label)` is added to `TestTags.kt` as `fun draftChip(label: String) = "draft.chip.$label"`.

- [ ] **Step 5: `MarkedField` takes the clear**

```kotlin
@Composable
private fun MarkedField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    drafted: Boolean,
    fieldTag: String,
    markTag: String,
    /** Null where a mark is not undoable; on the draft screen it never is. */
    onClearDrafted: (() -> Unit)? = null,
)
```

and where it composes the mark today, it composes `DraftedChip(label, onClearDrafted)` when both `drafted` and `onClearDrafted != null`, keeping `Modifier.testTag(markTag)` on the chip so flow 22's `draft.markName` assertion is unchanged. The draft screen passes, for the name:

```kotlin
onClearDrafted = { actions.setName(""); actions.clearNameDraftedMark() }
```

— **the value and the mark, in one lambda**, which is the rule MD3 protects.

- [ ] **Step 6: The four sections**

`DraftScreen`'s single `Column` gains four `Text(AiCopy.SECTION_*, style = MaterialTheme.typography.titleMedium)` headings in the web's order (photo and the AI action; name and description; quantity and number; properties and tags), with the section's own `semantics { heading() }` so TalkBack can jump between them. No card inside a card: the screen is already one surface.

- [ ] **Step 7: Watch the units pass and the instrumented test compile**

```bash
git push
w0-build feat/app-new-item-design 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ai.*" :androidApp:compileDebugAndroidTestKotlin; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 8: Format and commit**

```bash
w0-fmt feat/app-new-item-design app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/DraftedChip.kt \
       app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/DraftScreen.kt \
       app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt \
       app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt | git apply
git add app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/DraftedChip.kt \
        app/androidApp/src/androidTest/kotlin/com/taldro/app/android/DraftChipTest.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/DraftScreen.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyMappingTest.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt
git commit -m "feat(app): drafted values are chips that undo themselves, and the screen has sections"
```

---

## Task 9: PR N3 — captures, the emulator run, the whole gate, the merge

**Files:**
- Create: `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/NewItemShotsTest.kt`
- Branch: `feat/app-new-item-design`

- [ ] **Step 1: The capture test**

`NewItemShotsTest` composes the draft screen's stateless halves from fixed state under `TaldroTheme(darkTheme = …)` — no view model, no server, no provider — exactly as `AskShotsTest` does, and writes `new-item-android-light.png` and `-dark.png`.

- [ ] **Step 2: The app gate**

```bash
git push
w0-build feat/app-new-item-design 'mise run app:check && mise run app:client:check && cd app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 3: The must-run mutation (MD3), batched with the instrumented run**

`scripts/mut-app-new-item.sh` on the branch applies MD3, runs `:androidApp:connectedDebugAndroidTest --tests "*DraftChipTest*"`, records RED, and reverts — inside the **one** emulator boot of Step 4, so the emulator is taken once.

- [ ] **Step 4: The one emulator run**

```bash
w0-build feat/app-new-item-design 'bash scripts/mut-app-new-item.sh && cd app && ./gradlew --no-daemon :androidApp:connectedDebugAndroidTest --tests "*DraftChipTest*" --tests "*DraftActionTest*" --tests "*NewItemShotsTest*" && cd .. && app/e2e/run.sh --flows 04,05,22; echo "EXIT=$?"'
```

Expected: `RED (good)` for MD3, `EXIT=0` for the rest. `w0-build` takes all three build slots for this (an emulator run is exclusive), so it is started when no other lane is mid-gate and waited for in the **foreground**. Flow 22 is in the list because this PR moves the draft screen's AI block and its marks; it runs only if `.env.e2e` carries the owner credentials, and the run summary's loud line is quoted in the PR body when it does not.

- [ ] **Step 5: Bring the four PNGs back and open the PR**

Before/after light and dark, base64 through `w0-build`'s stdout, decoded locally, attached to the PR body. Not committed.

```bash
gh pr create --base main --head feat/app-new-item-design \
  --title "feat(app): New item — one AI action, drafted chips that undo themselves, sections" \
  --body "<before/after, the mapping-test additions, MD3 RED, flows 04,05,22 green, 'not run: none'>"
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
gh pr merge --squash <url>
cd ~/Sync/code/taldro && git worktree remove .claude/worktrees/app-new-item && git branch -D feat/app-new-item-design
```

The name list must hold only `app/` paths and `scripts/mut-app-new-item.sh`. **No path under `api/` or `ui/`.**

---

## Task 10: The contract — the DTOs, the route answering 501, `ai.find`, `Kind::Find`

**Files:**
- Create: `api/src/ai/find.rs`
- Modify: `api/src/ai/mod.rs`, `api/src/ai/ledger.rs`, `api/src/auth/server_info.rs`, `api/src/error.rs`, `api/tests/ai_server.rs`
- Branch: `feat/find-by-photo-contract` (from `origin/main`, after `feat/import-contract` merged)

**Interfaces:**

```rust
// api/src/error.rs
pub enum AppError { /* … */ NotImplemented }   // 501, code "not_implemented", details null

// api/src/ai/ledger.rs
pub enum Kind { Draft, Ask, Find }             // as_str() -> "find"

// api/src/auth/server_info.rs
pub struct AiInfo { pub drafts: bool, pub ask: bool, pub find: bool, pub smart_search: bool, pub generic: bool }

// api/src/ai/find.rs
pub struct FindRequest { pub image: ImageWrite }
pub enum FindMatch { Meaning, Words }                       // serde lowercase
pub struct FindCandidate { #[serde(flatten)] pub item: ItemDto, pub path: Vec<PathEntry>, pub score: f32 }
pub struct FindAnswer { pub draft: AiDraft, pub candidates: Vec<FindCandidate>, pub sure: bool, pub matched: FindMatch }
pub async fn find(State<AppState>, Member<Viewer>, AppJson<FindRequest>) -> AppResult<Json<FindAnswer>>
```

**Contradiction with `main`, and how it is resolved:** the web's `ui/web/src/api/errors.ts` already lists `not_implemented` in `ERROR_CODES` (the plans lane added it), but **`api/src/error.rs` has no variant that answers 501** — the plans routes were implemented before their 501 window was ever exercised. This PR adds the variant. It is the smallest possible addition (one enum arm, one status arm, one code arm, no `details`) and it belongs to the contract, because the contract is what needs it.

- [ ] **Step 1: Cut the branch and check the precondition**

```bash
cd ~/Sync/code/taldro && git fetch origin main
git show origin/main:api/openapi.json | grep -c '"/api/v1/inventories/{inv}/import"'
```

Must print a number greater than 0 (`feat/import-contract` is in). If it prints `0`, this lane waits.

```bash
git worktree add .claude/worktrees/fbp-contract -b feat/find-by-photo-contract origin/main
w0-build feat/find-by-photo-contract 'createdb -h localhost -U taldro taldro_fbp 2>/dev/null; echo "EXIT=$?"'
```

- [ ] **Step 2: The failing test**

Append to `api/tests/ai_server.rs`:

```rust
/// `ai.find` is its own boolean, even though it equals `ai.drafts` today.
///
/// The Look up screen draws its **AI photo** option from `find` and the create form draws its
/// draft action from `drafts`; the day anything gates one and not the other -- a plan that sells
/// drafts only, a provider whose model cannot see, an operator switch -- must be a change in one
/// server and not in three clients.
/// Mutation (MF1, MUST-RUN): `find: true` in `AiInfo` -> the first assertion fails.
#[sqlx::test]
async fn a_server_with_no_provider_offers_no_find(pool: PgPool) {
    let app = App::new(pool.clone());
    let info = app
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(
        info["ai"],
        json!({ "drafts": false, "ask": false, "find": false,
                "smart_search": false, "generic": false })
    );

    let app = App::with_ai(pool);
    let info = app
        .req("GET", "/api/v1/server", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(info["ai"]["find"], json!(true));
    assert_eq!(info["ai"]["drafts"], json!(true));
}
```

The two existing assertions in that file compare the whole `ai` object and will fail on the new key; both gain `"find": …` in this step, and the PR body says so.

- [ ] **Step 3: Watch it fail**

```bash
git push -u origin feat/find-by-photo-contract
w0-build feat/find-by-photo-contract 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp cargo nextest run --test ai_server; echo "EXIT=$?"'
```

Expected `EXIT=1`, three failures, each reporting a left/right difference on the `find` key.

- [ ] **Step 4: `AppError::NotImplemented`**

In `api/src/error.rs`, beside `AiBusy`:

```rust
    /// A route that the contract publishes and the implementation has not landed yet.
    ///
    /// It exists so a client lane can be built and tested against the published contract while
    /// the server is still being written, and so that window answers something a client can
    /// tell apart from a server that is broken. It carries no `details`: there is nothing about
    /// it a caller can act on, and `isRetryable` on the web deliberately says no -- nothing
    /// about a 501 is a moment that passes.
    #[error("this route is not implemented yet")]
    NotImplemented,
```

and the two match arms: `NotImplemented => StatusCode::NOT_IMPLEMENTED` and `NotImplemented => "not_implemented"`. No `details` arm — the default `null` is right.

- [ ] **Step 5: `Kind::Find`**

In `api/src/ai/ledger.rs`:

```rust
pub enum Kind {
    Draft,
    Ask,
    /// Finding an item from a photograph (#342). One provider call with the draft's own prompt,
    /// so it is one row of exactly the draft's shape under its own word -- an operator counting
    /// what the photographs cost can tell a find from a draft, which `draft` would have hidden.
    Find,
}
```

with `Kind::Find => "find"` in `as_str`. The column's check constraint is widened by Task 16's migration; **this PR writes no `find` row**, because the handler answers 501 before it reserves, so the constraint is not yet a problem and the two changes stay in the PRs they belong to.

- [ ] **Step 6: `AiInfo::find`**

```rust
    /// Whether `POST /inventories/{inv}/ai/find` exists on this server: Look up's **AI photo**
    /// option. The same value as `drafts` today -- both are "a provider is configured" -- and a
    /// field of its own so the two can be gated apart without a client change.
    pub find: bool,
```

and `find: state.ai.is_some()` in `server_info`.

- [ ] **Step 7: `api/src/ai/find.rs`**

```rust
//! Finding an item you already have, from a photograph (#342).
//!
//! One provider call -- the DRAFT's call, with the draft's prompt and the draft's schema, reused
//! and not forked -- then the draft becomes a search term and this inventory's own embeddings
//! answer it. Everything about money is `ai::ledger`'s and nothing about it is written here.

use axum::Json;
use axum::extract::State;
use serde::{Deserialize, Serialize};

use crate::AppState;
use crate::ai::draft::AiDraft;
use crate::error::{AppError, AppJson, AppResult, ErrorBody};
use crate::inventories::extract::{Member, Viewer};
use crate::items::model::{ImageWrite, ItemDto, PathEntry};

/// One photograph. The same `image` object item create and update take, and the same one
/// `DraftRequest` takes: a client that already compresses a JPEG for an item sends exactly that.
#[derive(Debug, Deserialize, utoipa::ToSchema)]
pub struct FindRequest {
    pub image: ImageWrite,
}

/// Which half found these candidates.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, utoipa::ToSchema)]
#[serde(rename_all = "lowercase")]
pub enum FindMatch {
    /// This server's embeddings; the scores are cosine similarities and `sure` may be true.
    Meaning,
    /// `TALDRO_EMBEDDINGS=off`: the word search, reciprocal-rank scores, `sure` never true.
    Words,
}

/// One item this could be.
///
/// It flattens a whole [`ItemDto`], exactly as `search::SearchHit` does and for the same reason:
/// the result list is the item row both clients already draw, so what a person sees here is byte
/// for byte what they see in the item list and the two cannot drift. `item_id`, `name`, `number`
/// and `image.thumb_url` are all fields of that object.
#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct FindCandidate {
    #[serde(flatten)]
    pub item: ItemDto,
    /// Ancestors, root first, parent last -- the same shape `GET /items/{id}` returns.
    pub path: Vec<PathEntry>,
    /// Ranking only. A cosine similarity when `matched` is `meaning` and a reciprocal-rank score
    /// when it is `words`; comparable inside one answer and meaningless between two.
    pub score: f32,
}

#[derive(Debug, Serialize, utoipa::ToSchema)]
pub struct FindAnswer {
    /// What the provider made of the photograph -- the same object `POST …/ai/draft` returns,
    /// from the same call. "Create it from this photo" fills the form from this and spends
    /// nothing, because the draft is already here.
    pub draft: AiDraft,
    /// Best first, at most five. Empty means nothing in this inventory is close.
    pub candidates: Vec<FindCandidate>,
    /// One candidate stands clear of the rest and is worth naming. Never true on the word path.
    pub sure: bool,
    pub matched: FindMatch,
}

/// Find the item(s) this photograph is of, among the ones this inventory already holds.
///
/// `Viewer` and not `Editor`, unlike `ai/draft` and like `ai/ask`: finding what you already own
/// is reading, and a viewer may already spend the covering plan's allowance by asking a
/// question. The WRITE this screen offers afterwards -- "Create it from this photo" -- is the
/// item routes' business and the clients gate it on `caps.write`.
#[utoipa::path(post, path = "/inventories/{inv}/ai/find", tag = "ai", security(("bearer" = [])),
    params(("inv" = Uuid, Path)), request_body = FindRequest,
    responses((status = 200, description = "The draft, the items it could be, and whether one of them stands clear", body = FindAnswer),
              (status = 400, description = "bad_request: the inventory id is not a UUID, the body is not valid JSON, or image.base64 is not base64", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden. details.reason: ai_allowance_used, the account has spent its free AI actions; email_unverified, the address is not confirmed; plan_allowance_used (details.resets_at), plan_seats_used (details.seats, details.used), plan_expired (details.expired_at) or plan_no_ai, from the plan that pays for AI in this inventory. NEVER plan_items_exceeded: finding what you already have works at the item limit, and the refusal belongs where the create is", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the caller is not a member", body = ErrorBody),
              (status = 413, description = "payload_too_large: the body or the inline image exceeds the byte limit, or the image is over 8 000 000 pixels", body = ErrorBody),
              (status = 415, description = "unsupported_media_type: the image is not a PNG or JPEG", body = ErrorBody),
              (status = 429, description = "rate_limited: more AI photographs per minute than TALDRO_AI_DRAFTS_PER_MIN, which is the same brake a draft takes; details.retry_after_seconds says how long is left", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying"))),
              (status = 501, description = "not_implemented: the contract is published and the implementation has not landed on this server yet", body = ErrorBody),
              (status = 502, description = "bad_gateway with details.reason ai_provider: the provider failed or did not answer; the reason is logged, never echoed", body = ErrorBody),
              (status = 503, description = "unavailable: with details.reason ai_disabled no provider is configured; with ai_busy the server's AI budget for today is used up; or the database is at capacity", body = ErrorBody,
               headers(("Retry-After" = u32, description = "Seconds to wait before retrying")))))]
pub async fn find(
    State(_state): State<AppState>,
    _m: Member<Viewer>,
    AppJson(_req): AppJson<FindRequest>,
) -> AppResult<Json<FindAnswer>> {
    // The contract's window (PR F1 of docs/superpowers/plans/2026-09-22-find-by-photo.md).
    // Task 16 replaces this whole body; until then both client lanes build against the published
    // shape and word this the way they word every other failure.
    Err(AppError::NotImplemented)
}
```

- [ ] **Step 8: Register it**

In `api/src/ai/mod.rs`: `pub mod find;` beside the others, and in `routes`:

```rust
pub fn routes(image_body_limit: usize) -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .routes(routes!(handlers::draft))
        // A find carries the same photograph a draft does, so it wants the same room and
        // belongs on the same router. It is deliberately NOT on `text_routes`.
        .routes(routes!(find::find))
        .layer(DefaultBodyLimit::max(image_body_limit))
}
```

- [ ] **Step 9: Watch it pass**

```bash
git push
w0-build feat/find-by-photo-contract 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp cargo nextest run --test ai_server; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 10: The mutation (MF1, MUST-RUN)**

```bash
perl -0pi -e 's/            find: state\.ai\.is_some\(\),/            find: true,/' api/src/auth/server_info.rs
git push -f
w0-build feat/find-by-photo-contract 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp cargo nextest run --test ai_server; echo "EXIT=$?"'
```

Expected `EXIT=1` on `a_server_with_no_provider_offers_no_find`, at the first `assert_eq!` — `"find": true` where `false` was expected.

**Why nothing else keeps that assertion true.** `find` is a plain `bool` on a `Serialize` struct, so no type check is involved; `App::new` builds a server with `state.ai == None`, which no other test in this file asserts the `find` key of; and the route's own tests all run under `App::with_ai`, where `true` is correct. The only test that sees a provider-less server's `find` is this one.

Revert and push.

- [ ] **Step 11: Commit**

```bash
git add api/src/ai/find.rs api/src/ai/mod.rs api/src/ai/ledger.rs \
        api/src/auth/server_info.rs api/src/error.rs api/tests/ai_server.rs
git commit -m "feat(api): the find-by-photo contract — DTOs, the route, ai.find"
```

---

## Task 11: The contract, published — `openapi.json`, both clients, the web schema, the shape test

**Files:**
- Create: `api/tests/find_contract.rs`
- Modify: `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/**`
- Branch: `feat/find-by-photo-contract` (continues Task 10)

- [ ] **Step 1: The failing test**

Create `api/tests/find_contract.rs`:

```rust
//! The contract, as a client reads it, before the implementation exists.

mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

fn one_pixel_png() -> serde_json::Value {
    // The 1x1 PNG every image test in this suite uses (`common::PNG_1X1`).
    json!({ "image": { "base64": common::PNG_1X1, "mime": "image/png" } })
}

/// The window between this contract and PR F2: a real 501 with the code a client branches on,
/// reached only AFTER the ordinary refusals, so a client testing membership still gets a 404.
/// Mutation: answer `AppError::AiDisabled` instead -> the status assertion fails (503 ≠ 501).
#[sqlx::test]
async fn the_route_answers_501_until_it_is_implemented(pool: PgPool) {
    let app = App::with_ai(pool);
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s.token, "Garage").await;

    let e = app
        .post(&format!("/inventories/{inv}/ai/find"), &s.token, one_pixel_png())
        .await
        .expect(StatusCode::NOT_IMPLEMENTED)
        .json();
    assert_eq!(e["error"]["code"], json!("not_implemented"));
    assert_eq!(e["error"]["details"], json!(null));
}

/// A member of nothing gets the 404 every inventory route gives, not the 501: the extractor runs
/// first, and this route must not become the way to learn which inventories exist.
/// Mutation: take `CurrentUser` instead of `Member<Viewer>` -> this gets a 501 and fails.
#[sqlx::test]
async fn a_non_member_is_told_nothing(pool: PgPool) {
    let app = App::with_ai(pool);
    let owner = bootstrap(&app).await;
    let inv = create_inventory(&app, &owner.token, "Garage").await;
    let other = register(&app, "other@example.test").await;

    app.post(&format!("/inventories/{inv}/ai/find"), &other.token, one_pixel_png())
        .await
        .expect(StatusCode::NOT_FOUND);
}

/// The document says what the clients generate from. Asserted here rather than by reading the
/// file, because `mise run api:openapi` writes it from these very annotations and a test that
/// read the file would only be testing the generator.
#[sqlx::test]
async fn the_document_publishes_the_find_route_and_its_answer(pool: PgPool) {
    let app = App::with_ai(pool);
    let doc: serde_json::Value = app
        .req("GET", "/api/v1/openapi.json", None, None)
        .await
        .expect(StatusCode::OK)
        .json();
    let route = &doc["paths"]["/api/v1/inventories/{inv}/ai/find"]["post"];
    assert!(route.is_object(), "the route is not in the document");
    for status in ["200", "403", "404", "413", "415", "429", "501", "502", "503"] {
        assert!(route["responses"][status].is_object(), "no {status} documented");
    }
    let answer = &doc["components"]["schemas"]["FindAnswer"]["properties"];
    for field in ["draft", "candidates", "sure", "matched"] {
        assert!(answer[field].is_object(), "FindAnswer has no {field}");
    }
    // The candidate IS an item row: the flattened `ItemDto`'s own fields are on it.
    let candidate = &doc["components"]["schemas"]["FindCandidate"]["properties"];
    for field in ["id", "name", "number", "image", "path", "score"] {
        assert!(candidate[field].is_object(), "FindCandidate has no {field}");
    }
    assert_eq!(doc["components"]["schemas"]["AiInfo"]["properties"]["find"]["type"], json!("boolean"));
}
```

- [ ] **Step 2: Watch it fail**

```bash
git push
w0-build feat/find-by-photo-contract 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp cargo nextest run --test find_contract; echo "EXIT=$?"'
```

Expected `EXIT=0` for the first two and `EXIT=1` overall is **not** what happens here — all three should pass from Task 10's code, because the document is generated at runtime from the annotations. If any fails, the annotation is wrong and this is the step that says so. Record the actual output in the PR body.

- [ ] **Step 3: Regenerate the document and both clients**

```bash
git push
w0-build feat/find-by-photo-contract 'mise run api:openapi && mise run ui:client && mise run app:client; echo "EXIT=$?"'
```

Then bring the three generated trees back — they are text, so `git diff` on the build host and `git apply` locally, or simply re-run the generators locally if `mise` is available without a build (they are code generators, not compilers). Either way: **never edit them by hand.**

- [ ] **Step 4: Check they are fresh**

```bash
w0-build feat/find-by-photo-contract 'mise run api:openapi:check && mise run ui:client:check && mise run app:client:check; echo "EXIT=$?"'
```

Expected `EXIT=0`. This is the check CI runs and the image build runs; a stale schema fails both.

- [ ] **Step 5: Commit**

```bash
git add api/tests/find_contract.rs api/openapi.json ui/web/src/api/schema.d.ts \
        app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
git commit -m "feat(api): publish the find-by-photo contract — openapi, both clients, the web schema"
```

---

## Task 12: PR F1 — the whole gate, the mutation, the merge

- [ ] **Step 1: The API gate**

```bash
git push
w0-build feat/find-by-photo-contract 'mise run api:lint && mise run api:openapi:check && cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp cargo sqlx prepare --check -- --all-targets && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp cargo nextest run && cd .. && mise run ui:client:check && mise run app:client:check; echo "EXIT=$?"'
```

Expected `EXIT=0`. This PR adds no `sqlx::query!`, so `cargo sqlx prepare` should need no rerun; if `--check` complains, `main` moved and the lane rebases.

- [ ] **Step 2: The client gates, because this PR touches both generated clients**

```bash
w0-build feat/find-by-photo-contract 'cd ui/web && npm ci && npm run typecheck && npm run build; echo "EXIT=$?"'
w0-build feat/find-by-photo-contract 'cd app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64 :shared:testDebugUnitTest; echo "EXIT=$?"'
```

Expected `EXIT=0` for both. A generated client that does not compile is a contract that cannot be built against, and finding that out in a client lane costs that lane a day.

- [ ] **Step 3: The must-run mutation (MF1), batched**

`scripts/mut-fbp-contract.sh` on the branch, in Task 3's shape, applying MF1 and running `--test ai_server`. One `RED (good)` line, `EXIT=0`.

- [ ] **Step 4: Open the PR**

```bash
gh pr create --base main --head feat/find-by-photo-contract \
  --title "feat(api): the find-by-photo contract — POST /inventories/{inv}/ai/find" \
  --body "<the DTOs; ai.find; AppError::NotImplemented and why main had no 501; the three generated
           trees; MF1 RED; 'not run: none'; 'the client lanes may start'>"
```

- [ ] **Step 5: Watch, check the scope, merge**

```bash
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
```

Expected paths and no others: `api/src/ai/find.rs`, `api/src/ai/mod.rs`, `api/src/ai/ledger.rs`, `api/src/auth/server_info.rs`, `api/src/error.rs`, `api/tests/ai_server.rs`, `api/tests/find_contract.rs`, `api/openapi.json`, `ui/web/src/api/schema.d.ts`, `app/shared/.../api/generated/**`, `scripts/mut-fbp-contract.sh`. **No migration, no `deploy/`, nothing under `ui/web/src/ai/` or `app/shared/.../ui/`.**

```bash
gh pr merge --squash <url>
```

- [ ] **Step 6: Tell the coordinator the client lanes may start**

The final message names the merged sha and says: PR F3 and PR F4 may start; PR F2 starts on the same sha and rebases once `feat/plans-allowances` is in.

---

## Task 13: The draft as a search term — `query_of`

**Files:**
- Modify: `api/src/ai/find.rs`
- Create: `api/tests/find_rule.rs`
- Branch: `feat/find-by-photo-api` (from the sha PR F1 merged at)

**Interfaces:**

```rust
/// The longest search term. `search::QUERY_MAX`, so the word half's `ilike` pattern is the same
/// size a typed search would build and both halves see one text.
pub const QUERY_MAX: usize = crate::search::QUERY_MAX;
pub fn query_of(draft: &AiDraft) -> String
```

- [ ] **Step 1: Cut the branch and the database**

```bash
cd ~/Sync/code/taldro && git fetch origin main
git worktree add .claude/worktrees/fbp-api -b feat/find-by-photo-api origin/main
w0-build feat/find-by-photo-api 'createdb -h localhost -U taldro taldro_fbp_api 2>/dev/null; echo "EXIT=$?"'
```

Every cargo command in Tasks 13–18 uses `DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp_api`, written out in full each time.

- [ ] **Step 2: The failing test**

Create `api/tests/find_rule.rs` with this module first (the `decide` module follows in Task 14):

```rust
//! The two pure halves of find-by-photo: the search term, and the rule that decides what an
//! answer claims. No database, no model, no provider -- the scores are recorded data.

use std::collections::BTreeMap;

use taldro::ai::draft::AiDraft;
use taldro::ai::find::{QUERY_MAX, query_of};

fn draft(name: &str, description: &str, properties: &[(&str, &str)]) -> AiDraft {
    AiDraft {
        name: name.to_owned(),
        description: description.to_owned(),
        properties: properties
            .iter()
            .map(|(k, v)| ((*k).to_owned(), (*v).to_owned()))
            .collect::<BTreeMap<_, _>>(),
        tags: vec!["tool".to_owned()],
        serial: Some("SN-99812".to_owned()),
        barcode: Some("4006381333931".to_owned()),
        confidence: 0.9,
        from_image: vec!["name".to_owned()],
        model: "m".to_owned(),
        generic: false,
    }
}

/// The measured shape (spec, *From the draft to a search term*): name, brand, the other property
/// VALUES, then the description. The order is the one the calibration was measured in, and the
/// thresholds belong to it -- reordering this is recalibrating.
/// Mutation: drop the description -> the `contains("keyless chuck")` assertion fails, and with
/// it the whole calibration this feature's honesty rests on.
#[test]
fn the_term_is_the_draft_as_a_person_would_say_it() {
    let q = query_of(&draft(
        "Cordless drill",
        "A blue drill with a keyless chuck.",
        &[("brand", "Bosch"), ("colour", "blue"), ("voltage", "18 V")],
    ));
    assert_eq!(q, "Cordless drill Bosch blue 18 V A blue drill with a keyless chuck.");
}

/// A serial and a barcode are exact strings, and an exact string in a nearest-neighbour term
/// pulls whatever number-shaped noise is closest -- it answers nothing and it moves every other
/// word's weight. The tags are a model's category guess and were NOT measured, so they are out
/// until somebody measures them (spec, *Follow-ups*).
/// Mutation: push `draft.serial` into the parts -> the `!contains("SN-99812")` assertion fails.
#[test]
fn the_term_carries_no_serial_no_barcode_and_no_tags() {
    let q = query_of(&draft("Drill", "", &[("brand", "Bosch")]));
    assert!(!q.contains("SN-99812"), "{q}");
    assert!(!q.contains("4006381333931"), "{q}");
    assert!(!q.contains("tool"), "{q}");
}

/// A property whose key is `brand` goes FIRST and by its value; the others follow in key order,
/// by their values. The keys are not in the term: "colour" is not what the thing is.
/// Mutation: join `format!("{k}: {v}")` -> the equality fails on the keys.
#[test]
fn brand_leads_and_no_key_is_in_the_term() {
    let q = query_of(&draft("Lamp", "", &[("colour", "red"), ("brand", "Ikea"), ("watt", "9")]));
    assert_eq!(q, "Lamp Ikea red 9");
}

/// Bounded, on a char boundary, because a description is free text and the word half builds an
/// `ilike` pattern out of this. 200 is `search::QUERY_MAX`, so a find and a typed search agree
/// about how much text a search term is.
/// Mutation: remove the truncation -> the length assertion fails.
#[test]
fn the_term_is_bounded_and_never_splits_a_character() {
    let q = query_of(&draft("Ärger", &"ä".repeat(500), &[]));
    assert!(q.chars().count() <= QUERY_MAX, "{}", q.chars().count());
    assert!(q.is_char_boundary(q.len()));
    assert!(q.starts_with("Ärger"), "{q}");
}

/// `normalise` has already stripped NUL from every field it returns, so this can only be a
/// regression -- and a NUL in an `ilike` parameter is SQLSTATE 22021 at Bind time, which is a
/// 500 out of ordinary input (the sweep that found `GET /search?q=%00`).
#[test]
fn the_term_holds_no_nul() {
    let q = query_of(&draft("a\u{0}b", "c\u{0}d", &[("k", "e\u{0}f")]));
    assert!(!q.contains('\u{0}'), "{q:?}");
}
```

- [ ] **Step 3: Watch it fail**

```bash
git push -u origin feat/find-by-photo-api
w0-build feat/find-by-photo-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp_api cargo nextest run --test find_rule; echo "EXIT=$?"'
```

Expected `EXIT=1`: `cannot find function 'query_of' in module 'taldro::ai::find'`.

- [ ] **Step 4: The implementation**

In `api/src/ai/find.rs`:

```rust
/// The longest search term this route builds. `search::QUERY_MAX`, so the word half's `ilike`
/// pattern is the size a typed search would build and both halves read one text.
pub const QUERY_MAX: usize = crate::search::QUERY_MAX;

/// The draft as a search term: what a person would say about the thing, in that order.
///
/// Name, brand, the other property VALUES, then the description. That is the order the `sure`
/// rule was calibrated in (spec, *The `sure` rule, and the numbers behind it*), and the
/// thresholds belong to it -- changing this is recalibrating and not refactoring.
///
/// NOT the tags: a model's category guess, and not measured. NOT the serial and NOT the
/// barcode: an exact string in a nearest-neighbour term pulls the nearest number-shaped noise
/// and answers nothing. Routing a drafted barcode into the tag lookup, which IS exact, is a
/// follow-up (spec, *Follow-ups*).
///
/// The keys are left out on purpose. "colour" is not what the thing is; "blue" is.
pub fn query_of(draft: &AiDraft) -> String {
    let mut parts: Vec<&str> = Vec::with_capacity(2 + draft.properties.len());
    parts.push(draft.name.trim());
    if let Some(brand) = draft.properties.get(crate::ai::draft::BRAND_KEY) {
        parts.push(brand.trim());
    }
    for (key, value) in &draft.properties {
        if key != crate::ai::draft::BRAND_KEY {
            parts.push(value.trim());
        }
    }
    let description = draft.description.trim();
    if !description.is_empty() {
        parts.push(description);
    }
    // `normalise` has already stripped NUL from every one of these; the filter is the second
    // lock on a SQLSTATE 22021 at Bind time, which would be a 500 out of ordinary input.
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
```

`chars().take(QUERY_MAX).collect()` rather than a byte truncation: it cuts on a character and never on a byte, which is what the fourth test asserts.

- [ ] **Step 5: Watch it pass**

```bash
git push
w0-build feat/find-by-photo-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp_api cargo nextest run --test find_rule; echo "EXIT=$?"'
```

Expected `EXIT=0`, five tests.

- [ ] **Step 6: The mutation**

```bash
perl -0pi -e 's/    let description = draft\.description\.trim\(\);\n    if !description\.is_empty\(\) \{\n        parts\.push\(description\);\n    \}\n//' api/src/ai/find.rs
git push -f
w0-build feat/find-by-photo-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp_api cargo nextest run --test find_rule; echo "EXIT=$?"'
```

Expected `EXIT=1` on `the_term_is_the_draft_as_a_person_would_say_it`. Revert and push.

- [ ] **Step 7: Commit**

```bash
git add api/src/ai/find.rs api/tests/find_rule.rs
git commit -m "feat(api): the draft as a search term"
```

---

## Task 14: The `sure` rule — `decide`, and the calibration as a fixture

**Files:**
- Modify: `api/src/ai/find.rs`, `api/tests/find_rule.rs`
- Create: `api/tests/fixtures/find_calibration.json`
- Branch: `feat/find-by-photo-api` (continues Task 13)

**Interfaces:**

```rust
pub const CANDIDATES: usize = 5;
pub const FLOOR: f32 = 0.82;
pub const SURE_FLOOR: f32 = 0.87;
pub const SURE_MARGIN: f32 = 0.040;
pub const SPREAD: f32 = 0.03;

/// One scored id, before it is hydrated into an item.
pub struct Scored { pub id: Uuid, pub score: f32 }

/// What the answer claims, from the scored list (best first) and which half produced it.
/// Returns the ids to hydrate, in order, and `sure`.
pub fn decide(scored: Vec<Scored>, matched: FindMatch) -> (Vec<Scored>, bool)
```

- [ ] **Step 1: The calibration fixture**

Create `api/tests/fixtures/find_calibration.json` — the measurement of 2026-09-22 (spec, *What was measured*). Each row is one search term built by `query_of` from a plausible draft, and the six nearest items of staging's smoke inventory with their cosine similarities. `truth` is the item the photograph was of, `(none)` for a thing the inventory does not hold and `(ambiguous)` for one that could honestly be two of them.

```json
{"model":"intfloat/multilingual-e5-small@614241f6","measured":"2026-09-22","inventory":"Haushalt (AI slice 2 smoke) 01a0bb07-9bbe-7683-a56c-059543267492","queries":[
{"q":"drill-de","truth":"Bohrmaschine","top":[{"name":"Bohrmaschine","score":0.9288},{"name":"Akkuschrauber","score":0.8462},{"name":"Drucker","score":0.8407},{"name":"Schraubenbox","score":0.8256},{"name":"Aktenordner","score":0.8224},{"name":"Einweckglaeser","score":0.8166}]},
 {"q":"drill-en","truth":"Bohrmaschine","top":[{"name":"Bohrmaschine","score":0.839},{"name":"Akkuschrauber","score":0.8215},{"name":"Drucker","score":0.8194},{"name":"Aktenordner","score":0.8185},{"name":"Einweckglaeser","score":0.8073},{"name":"Regal A","score":0.8063}]},
 {"q":"drill-nobrand-en","truth":"Bohrmaschine","top":[{"name":"Aktenordner","score":0.8339},{"name":"Akkuschrauber","score":0.8333},{"name":"Werkbank","score":0.8276},{"name":"Regal A","score":0.826},{"name":"Einweckglaeser","score":0.8194},{"name":"Taschenlampe","score":0.8191}]},
 {"q":"screwdriver-de","truth":"Akkuschrauber","top":[{"name":"Akkuschrauber","score":0.9604},{"name":"Einweckglaeser","score":0.8757},{"name":"Schraubenbox","score":0.8741},{"name":"Bohrmaschine","score":0.8586},{"name":"Drucker","score":0.8577},{"name":"Aktenordner","score":0.8554}]},
 {"q":"screwdriver-en","truth":"Akkuschrauber","top":[{"name":"Akkuschrauber","score":0.8662},{"name":"Aktenordner","score":0.8252},{"name":"Einweckglaeser","score":0.8202},{"name":"Drucker","score":0.813},{"name":"Regal A","score":0.8065},{"name":"Kerzen","score":0.8044}]},
 …the remaining 30 rows, exactly as the file `find-by-photo-fixture-lines.json` produced by the
 measurement of 2026-09-22 holds them; the whole file is quoted in the PR body and is 37 lines…
 {"q":"ambiguous-shelf-de","truth":"(ambiguous)","top":[{"name":"Regal A","score":0.9081},{"name":"Regal B","score":0.8719},{"name":"Einweckglaeser","score":0.8576},{"name":"Kerzen","score":0.8528},{"name":"Werkbank","score":0.8526},{"name":"Taschenlampe","score":0.8518}]}
]}
```

**Six rows per query and not seventeen, and that is faithful rather than economical:** `decide` filters by `FLOOR`, truncates to `CANDIDATES` (5) and then cuts by `SPREAD`, so nothing below rank six can ever appear in an answer. A seventh row could change no result.

**Reproducing it** (the lane does not need to; this is for whoever recalibrates after a model change): the passages are `embed::passage_text(name, description, [], {})` over the inventory's items, the terms are `query_of` over the drafts, and the score is `1 - (passage <=> term)` under `intfloat/multilingual-e5-small@614241f6` with mean pooling over the attention mask and L2 normalisation — the arithmetic of `api/src/ai/embed/bert.rs`. The inventory is read with `GET /inventories/{inv}/items?limit=100` as the staging seed owner.

- [ ] **Step 2: The failing test**

Append to `api/tests/find_rule.rs`:

```rust
mod decide {
    use taldro::ai::find::{CANDIDATES, FLOOR, FindMatch, SURE_FLOOR, SURE_MARGIN, Scored, decide};
    use uuid::Uuid;

    /// Scored ids from bare numbers, best first, with stable ids so a failure names a position.
    fn scored(scores: &[f32]) -> Vec<Scored> {
        scores
            .iter()
            .enumerate()
            .map(|(i, &score)| Scored { id: Uuid::from_u128(i as u128 + 1), score })
            .collect()
    }

    #[derive(serde::Deserialize)]
    struct Calibration { queries: Vec<Query> }
    #[derive(serde::Deserialize)]
    struct Query { q: String, truth: String, top: Vec<Hit> }
    #[derive(serde::Deserialize)]
    struct Hit { name: String, score: f32 }

    fn calibration() -> Calibration {
        serde_json::from_str(include_str!("fixtures/find_calibration.json")).expect("the fixture")
    }

    /// THE test this feature's honesty rests on, over the measurement of 2026-09-22.
    ///
    /// Thirteen of the twenty-four photographs of things the inventory HOLDS are answered
    /// "Looks like", every one of them correctly; not one of the eight photographs of things it
    /// does NOT hold is, and not one of the three deliberately ambiguous ones. The numbers are
    /// data and no model runs here, so this is fast, deterministic, and still the thing that
    /// goes red when somebody moves a threshold.
    /// Mutation (MF5, MUST-RUN): `decide` ignores `SURE_MARGIN` -> `the ambiguous photo is
    /// never sure` fails below, and this one fails on the sure count.
    #[test]
    fn the_measured_calibration_is_what_the_rule_claims() {
        let c = calibration();
        assert_eq!(c.queries.len(), 35);
        let (mut sure_right, mut sure_wrong, mut empty) = (0usize, Vec::new(), Vec::new());
        for q in &c.queries {
            let (kept, sure) = decide(scored(&q.top.iter().map(|h| h.score).collect::<Vec<_>>()), FindMatch::Meaning);
            if kept.is_empty() {
                empty.push(q.q.clone());
                continue;
            }
            assert!(kept.len() <= CANDIDATES, "{}: {} candidates", q.q, kept.len());
            if sure {
                // `kept` is positional, and position 0 of `top` is the name.
                let best = &q.top[0].name;
                if *best == q.truth { sure_right += 1 } else { sure_wrong.push(q.q.clone()) }
            }
        }
        assert_eq!(sure_right, 13, "the measured count of confident, correct answers");
        assert_eq!(sure_wrong, Vec::<String>::new(), "a confident answer that is wrong");
        assert_eq!(empty, vec!["none-shoe-en".to_owned()], "the one photograph nothing is near");
    }

    /// The ambiguous ones, named. A photograph of "a metal shelf" in an inventory holding
    /// `Regal A` and `Regal B` is the case the margin exists for: 0.9081 against 0.8719 is
    /// 0.0362, under the 0.040 threshold, so the person is shown both and picks.
    /// Mutation (MF5, MUST-RUN): drop the margin from `decide` -> this fails naming
    /// `ambiguous-shelf-de`.
    #[test]
    fn the_ambiguous_photo_is_never_sure() {
        let c = calibration();
        for q in c.queries.iter().filter(|q| q.truth == "(ambiguous)" || q.truth == "(none)") {
            let (_, sure) = decide(scored(&q.top.iter().map(|h| h.score).collect::<Vec<_>>()), FindMatch::Meaning);
            assert!(!sure, "{} was answered as a sure match", q.q);
        }
    }

    /// The word path's scores are reciprocal-rank scores -- about 0.016 for a first place -- and
    /// the floor, the spread and the margin are calibrated for cosine similarity. Applying them
    /// there would drop every candidate; claiming `sure` there would be a claim about a number
    /// that means nothing. So: every candidate is kept, in order, and `sure` is false.
    /// Mutation (MF6, MUST-RUN): `decide` treats `Words` like `Meaning` -> the first assertion
    /// fails (the list is empty, because 0.0164 is below `FLOOR`).
    #[test]
    fn without_embeddings_nothing_is_ever_sure() {
        let rrf = scored(&[1.0 / 61.0, 1.0 / 62.0, 1.0 / 63.0]);
        let (kept, sure) = decide(rrf, FindMatch::Words);
        assert_eq!(kept.len(), 3, "the word list is kept whole, up to the cap");
        assert!(!sure);

        // Even a word list that happens to look like a confident cosine answer.
        let (kept, sure) = decide(scored(&[0.99, 0.10]), FindMatch::Words);
        assert_eq!(kept.len(), 2);
        assert!(!sure, "the word half never claims");
    }

    /// A single candidate above the floor has nothing to be clear OF, so the floor alone
    /// decides. Below the sure floor it is still offered -- "could be one of these", with one.
    #[test]
    fn one_candidate_is_decided_by_the_floor_alone() {
        let (kept, sure) = decide(scored(&[0.91, 0.40]), FindMatch::Meaning);
        assert_eq!(kept.len(), 1);
        assert!(sure);
        let (kept, sure) = decide(scored(&[0.83, 0.40]), FindMatch::Meaning);
        assert_eq!(kept.len(), 1);
        assert!(!sure, "0.83 is above the floor and below the sure floor");
    }

    /// The second, independent guard. Two poor matches far apart clear the margin and must not
    /// clear the claim: 0.86 is not "looks like", however far ahead of 0.80 it is.
    /// Mutation: drop `SURE_FLOOR` from `decide` -> this fails.
    #[test]
    fn a_wide_margin_between_two_poor_matches_is_not_a_claim() {
        let (kept, sure) = decide(scored(&[0.865, 0.821]), FindMatch::Meaning);
        assert_eq!(kept.len(), 2);
        assert!(!sure, "{SURE_FLOOR} is the second guard and it is what refuses this");
        assert!(0.865 - 0.821 > SURE_MARGIN, "the margin alone would have said yes");
    }

    /// The spread cut, and the floor that comes before it.
    #[test]
    fn the_list_is_cut_by_the_spread_and_never_below_two() {
        // Five above the floor, but only two within 0.03 of the best -> two, not five.
        let (kept, _) = decide(scored(&[0.95, 0.94, 0.87, 0.86, 0.85]), FindMatch::Meaning);
        assert_eq!(kept.len(), 2);
        // One runaway best and one distant second: still two, because a comparison of one is a
        // claim and this list is not making one.
        let (kept, sure) = decide(scored(&[0.95, 0.83, 0.40]), FindMatch::Meaning);
        assert_eq!(kept.len(), 2);
        assert!(sure, "the second is far behind, so this one IS a claim");
        // Everything below the floor: nothing at all.
        let (kept, sure) = decide(scored(&[0.81, 0.80]), FindMatch::Meaning);
        assert!(kept.is_empty());
        assert!(!sure);
        // Never more than the cap, however many clear the floor and the spread.
        let (kept, _) = decide(scored(&[0.95, 0.949, 0.948, 0.947, 0.946, 0.945]), FindMatch::Meaning);
        assert_eq!(kept.len(), CANDIDATES);
        assert!(FLOOR < 0.945);
    }
}
```

- [ ] **Step 3: Watch it fail**

```bash
git push
w0-build feat/find-by-photo-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp_api cargo nextest run --test find_rule; echo "EXIT=$?"'
```

Expected `EXIT=1`: `cannot find function 'decide'`, `cannot find type 'Scored'`, and the five constants unresolved.

- [ ] **Step 4: The implementation**

In `api/src/ai/find.rs`:

```rust
/// At most this many candidates in one answer. Five is a list a person reads standing in a
/// garage; the sixth-best guess at what they are holding was never worth the line.
pub const CANDIDATES: usize = 5;

/// Below this cosine similarity nothing is offered at all.
///
/// A WEAK filter, and the measurement says so (spec, *The `sure` rule*): an item this inventory
/// does not hold still scores 0.81-0.89 against the nearest thing it does. At 0.82 this removed
/// one of eight photographs of absent things and none of the twenty-four correct ones, with
/// 0.019 to spare below the lowest correct score. It is what makes "Nothing you have matches"
/// possible at all -- it is not what makes an answer trustworthy.
pub const FLOOR: f32 = 0.82;

/// `sure` needs the best candidate at least this near. The second, independent guard: two poor
/// matches far apart clear the margin and must not clear the claim.
pub const SURE_FLOOR: f32 = 0.87;

/// …and this far clear of the second. THE number the honesty of this feature rests on.
///
/// Measured 2026-09-22 over 35 search terms against staging's smoke inventory: the highest
/// margin a photograph of a thing the inventory does NOT hold produced was 0.0289 and the
/// highest a deliberately ambiguous one produced was 0.0362. At 0.040 the rule is `sure` for
/// thirteen of the twenty-four photographs of things it DOES hold, every one of them correct,
/// and for none of the eleven others.
pub const SURE_MARGIN: f32 = 0.040;

/// A candidate this far behind the best is not part of the same question. Without it, an
/// inventory of seventeen things answers every photograph with five rows of noise -- a
/// nearest-neighbour query returns its k nearest whatever the distance.
pub const SPREAD: f32 = 0.03;

/// THESE FIVE NUMBERS BELONG TO `crate::ai::embed::bert::MODEL_ID` AND TO NOTHING ELSE.
/// A model change is a recalibration as well as a migration; `api/tests/fixtures/
/// find_calibration.json` is the measurement they came from and the test that keeps them true.
const _: () = {
    assert!(FLOOR < SURE_FLOOR);
    assert!(SURE_MARGIN > 0.0 && SPREAD > 0.0);
};

/// One scored id, before it is hydrated into an item.
#[derive(Debug, Clone, Copy)]
pub struct Scored {
    pub id: uuid::Uuid,
    pub score: f32,
}

/// What the answer claims. `scored` arrives best first; the ids that survive come back in that
/// order, with whether one of them stands clear enough to be named.
///
/// The order is the rule: floor, cap, spread, claim.
///
/// 1. below [`FLOOR`] is not offered;
/// 2. at most [`CANDIDATES`];
/// 3. more than [`SPREAD`] behind the best is not part of the same question -- **but never
///    fewer than two**, because "could be one of these" is a comparison and a comparison of one
///    is a claim this function has decided not to make;
/// 4. `sure` needs [`SURE_FLOOR`] AND [`SURE_MARGIN`] (or no second candidate at all).
///
/// On [`FindMatch::Words`] none of it applies: those scores are reciprocal-rank scores, about
/// 0.016 for a first place, and the four numbers above are cosine similarities. The list is
/// kept as it came, up to the cap, and `sure` is false -- a server without embeddings answers,
/// and never claims.
pub fn decide(scored: Vec<Scored>, matched: FindMatch) -> (Vec<Scored>, bool) {
    if matched == FindMatch::Words {
        let mut kept = scored;
        kept.truncate(CANDIDATES);
        return (kept, false);
    }
    let mut kept: Vec<Scored> = scored.into_iter().filter(|s| s.score >= FLOOR).collect();
    kept.truncate(CANDIDATES);
    if kept.is_empty() {
        return (kept, false);
    }
    let best = kept[0].score;
    let within = kept.iter().take_while(|s| best - s.score <= SPREAD).count();
    let keep = within.max(2).min(kept.len());
    kept.truncate(keep);
    let sure = best >= SURE_FLOOR
        && (kept.len() == 1 || best - kept[1].score >= SURE_MARGIN);
    (kept, sure)
}
```

`take_while` and not `filter`: the list is ordered, so the first candidate that falls behind ends the run, and a later one that happens to be near cannot jump back in.

- [ ] **Step 5: Watch it pass**

```bash
git push
w0-build feat/find-by-photo-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp_api cargo nextest run --test find_rule; echo "EXIT=$?"'
```

Expected `EXIT=0`, eleven tests.

- [ ] **Step 6: The mutations (MF5 and MF6, both MUST-RUN)**

```bash
# MF5: the margin goes; the floor alone decides.
perl -0pi -e 's/    let sure = best >= SURE_FLOOR\n        && \(kept\.len\(\) == 1 \|\| best - kept\[1\]\.score >= SURE_MARGIN\);/    let sure = best >= SURE_FLOOR;/' api/src/ai/find.rs
git push -f
w0-build feat/find-by-photo-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp_api cargo nextest run --test find_rule; echo "EXIT=$?"'
```

Expected `EXIT=1`, **two** failures: `the_ambiguous_photo_is_never_sure` naming `ambiguous-shelf-de` (0.9081 clears 0.87), and `the_measured_calibration_is_what_the_rule_claims` on the sure count.

**Why nothing else keeps those assertions true.** `SURE_MARGIN` is read in exactly one expression; removing it leaves the constant used by `a_wide_margin_between_two_poor_matches_is_not_a_claim`'s own assertion, so there is no dead-code warning and no `-D warnings` failure to mask the result. No integration test in this PR asserts `sure` for an ambiguous input — the fake provider returns one canned draft — so the fixture test is the only thing that sees the case at all.

```bash
git checkout api/src/ai/find.rs
# MF6: the word path is treated like the meaning path.
perl -0pi -e 's/    if matched == FindMatch::Words \{\n        let mut kept = scored;\n        kept\.truncate\(CANDIDATES\);\n        return \(kept, false\);\n    \}\n//' api/src/ai/find.rs
git push -f
w0-build feat/find-by-photo-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp_api cargo nextest run --test find_rule; echo "EXIT=$?"'
```

Expected `EXIT=1` on `without_embeddings_nothing_is_ever_sure`, at `assert_eq!(kept.len(), 3)` — received `0`, because 0.0164 is below `FLOOR`. The second half of the same test (`0.99, 0.10` → `sure`) fails too.

**Why nothing else keeps that assertion true.** `matched` is read in exactly this one branch, so removing it leaves the parameter unused — an `unused_variables` **warning**, which `cargo nextest run` does not turn into an error (only `cargo clippy -- -D warnings` does, and the gate is a separate step). The test therefore compiles and the assertion is what fails, which is the point. The route's own word-path integration test (Task 17) would also go red; that is a second net, not the reason this one is decisive — the fixture test needs no database and runs in milliseconds, so it is the one the lane runs.

Revert with `git checkout api/src/ai/find.rs` and push.

- [ ] **Step 7: Commit**

```bash
git add api/src/ai/find.rs api/tests/find_rule.rs api/tests/fixtures/find_calibration.json
git commit -m "feat(api): the sure rule, and the measurement it came from as a fixture"
```

---

## Task 15: The scored meaning query — `meaning_scored`, scoped twice over

**Files:**
- Modify: `api/src/ai/retrieve.rs`
- Create: `api/tests/find_scope.rs`
- Branch: `feat/find-by-photo-api` (continues Task 14)

**Interfaces:**

```rust
pub async fn meaning_scored(
    pool: &PgPool, inventory_id: Uuid, query_vector: &[f32], limit: i64,
) -> AppResult<Vec<(Uuid, f32)>>
```

- [ ] **Step 1: The failing test**

Create `api/tests/find_scope.rs`:

```rust
//! The one rule here whose failure is a disclosure and not a bug: a candidate can only ever be
//! an item of the inventory that was asked about.

mod common;

use common::*;
use sqlx::PgPool;
use taldro::ai::retrieve::meaning_scored;

/// Both predicates, each on its own, exactly as `each_scope_of_the_meaning_query_holds_on_its_own`
/// does for `meaning` -- and for the reason that test records: through the HTTP route all three
/// scopes (these two and `hydrate`'s) hold at once, so deleting any single one changes nothing
/// anybody can observe and a route-level test's named mutation does not go red. This calls the
/// function directly, where the two predicates are alone and one assertion each goes red.
///
/// `e.inventory_id = $1` is the denormalised column on the embedding row. `i.inventory_id = $1`
/// is the item's own, through the join. They can only disagree about a row a bad migration, a
/// restored backup or a future bug left behind -- and when they do, each excludes it from a
/// different direction.
/// Mutation (MF4, MUST-RUN): drop `i.inventory_id = $1` -> the second assertion fails.
#[sqlx::test]
async fn each_scope_of_the_scored_meaning_query_holds_on_its_own(pool: PgPool) {
    let a = seed_inventory_with_embeddings(&pool, "A", &[("Bohrmaschine", [1.0f32; 384])]).await;
    let b = seed_inventory_with_embeddings(&pool, "B", &[("Drill", [1.0f32; 384])]).await;

    // Asked about A: only A's item, and its score is a similarity and not a distance.
    let hits = meaning_scored(&pool, a.inventory_id, &[1.0f32; 384], 10).await.unwrap();
    assert_eq!(hits.len(), 1, "B's item must not be here");
    assert_eq!(hits[0].0, a.item_ids[0]);
    assert!(hits[0].1 > 0.99, "identical vectors are a similarity of 1, got {}", hits[0].1);

    // The row whose two columns disagree: the embedding says A, the item says B. Each predicate
    // excludes it on its own, so with both in place it can reach neither inventory's answer.
    misfile_embedding(&pool, b.item_ids[0], a.inventory_id).await;
    let hits = meaning_scored(&pool, a.inventory_id, &[1.0f32; 384], 10).await.unwrap();
    assert!(
        hits.iter().all(|(id, _)| *id != b.item_ids[0]),
        "an item of another inventory reached A's candidates"
    );
    let hits = meaning_scored(&pool, b.inventory_id, &[1.0f32; 384], 10).await.unwrap();
    assert!(
        hits.iter().all(|(id, _)| *id != b.item_ids[0]),
        "the misfiled embedding row reached B through the item's own column"
    );
}

/// A trashed item is not a candidate: it is not a thing you have.
/// Mutation: drop `i.deleted_at is null` -> the length assertion fails.
#[sqlx::test]
async fn a_trashed_item_is_not_something_you_have(pool: PgPool) {
    let a = seed_inventory_with_embeddings(
        &pool, "A", &[("Bohrmaschine", [1.0f32; 384]), ("Handsaege", [1.0f32; 384])],
    ).await;
    trash_item(&pool, a.item_ids[0]).await;
    let hits = meaning_scored(&pool, a.inventory_id, &[1.0f32; 384], 10).await.unwrap();
    assert_eq!(hits.len(), 1);
    assert_eq!(hits[0].0, a.item_ids[1]);
}

/// Best first, and the caller depends on it: `decide` reads position 0 as the best and stops
/// cutting at the first candidate that falls behind.
/// Mutation: `order by e.text_vec <=> $2 desc` -> the ordering assertion fails.
#[sqlx::test]
async fn the_nearest_comes_first(pool: PgPool) {
    let mut near = [0.0f32; 384];
    near[0] = 1.0;
    let mut far = [0.0f32; 384];
    far[1] = 1.0;
    let a = seed_inventory_with_embeddings(&pool, "A", &[("near", near), ("far", far)]).await;
    let hits = meaning_scored(&pool, a.inventory_id, &near, 10).await.unwrap();
    assert_eq!(hits[0].0, a.item_ids[0]);
    assert!(hits[0].1 > hits[1].1, "{:?}", hits);
}
```

`seed_inventory_with_embeddings`, `misfile_embedding` and `trash_item` are added to `api/tests/common/mod.rs` in this step, written with the **runtime** query API (`sqlx::query(...).bind(...)`) and never the macros, so `cargo sqlx prepare` is not involved in test helpers:

```rust
pub struct SeededInventory { pub inventory_id: Uuid, pub item_ids: Vec<Uuid> }

/// An inventory, some items, and an `item_embeddings` row per item with the vector given.
pub async fn seed_inventory_with_embeddings(
    pool: &PgPool, name: &str, items: &[(&str, [f32; 384])],
) -> SeededInventory { /* insert inventory, items, and for each item an item_embeddings row with
   text_vec = $vector::text::vector, model = 'test', inventory_id = the inventory */ }

/// Points an existing embedding row at another inventory, leaving the item where it is: the one
/// state in which the query's two predicates disagree.
pub async fn misfile_embedding(pool: &PgPool, item_id: Uuid, inventory_id: Uuid) { /* update */ }

pub async fn trash_item(pool: &PgPool, item_id: Uuid) { /* set deleted_at */ }
```

- [ ] **Step 2: Watch it fail**

```bash
git push
w0-build feat/find-by-photo-api 'cd api && DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp_api cargo nextest run --test find_scope; echo "EXIT=$?"'
```

Expected `EXIT=1`: `cannot find function 'meaning_scored' in module 'taldro::ai::retrieve'`.

- [ ] **Step 3: The implementation**

In `api/src/ai/retrieve.rs`, immediately after `meaning`:

```rust
/// The nearest items AND how near, for a route that has to decide whether to make a claim.
///
/// [`meaning`] returns an ORDER, which is all reciprocal-rank fusion needs. Find-by-photo needs
/// the number itself: its whole answer is "is the best one far enough ahead of the second", and
/// a rank cannot say that. `1 - (a <=> b)` is the cosine similarity, because both vectors are
/// L2-normalised by [`crate::ai::embed::bert::BertEmbedder`].
///
/// **Scoped twice, and both halves are load-bearing** -- the same two predicates [`meaning`]
/// carries, for the same reason and with the same warning: `e.inventory_id = $1` is the
/// denormalised column on the embedding row and `i.inventory_id = $1` is the item's own through
/// the join; losing either carries an item into an inventory it does not belong to, which is a
/// disclosure and not a bug. `api/tests/find_scope.rs` calls this function DIRECTLY, because
/// through the route all three scopes hold at once and a route-level mutation goes green.
pub async fn meaning_scored(
    pool: &PgPool,
    inventory_id: Uuid,
    query_vector: &[f32],
    limit: i64,
) -> AppResult<Vec<(Uuid, f32)>> {
    let rows = sqlx::query!(
        r#"select e.item_id as "id!",
                  (1 - (e.text_vec <=> $2::text::vector))::float4 as "score!"
             from item_embeddings e
             join items i on i.id = e.item_id
            where e.inventory_id = $1
              and i.inventory_id = $1
              and i.deleted_at is null
              and e.text_vec is not null
            order by e.text_vec <=> $2::text::vector
            limit $3"#,
        inventory_id,
        crate::ai::embed::vector_literal(query_vector),
        limit
    )
    .fetch_all(pool)
    .await?;
    Ok(rows.into_iter().map(|r| (r.id, r.score)).collect())
}
```

`order by … <=>` and not `order by score desc`: the ascending distance is what the ivfflat/hnsw index can answer, and `1 - distance` is monotonic in it, so the order is identical and the index is still used.

- [ ] **Step 4: Prepare and watch it pass**

This adds a `sqlx::query!`, so `cargo sqlx prepare` runs in the same call, against this lane's database with migrations applied:

```bash
git push
w0-build feat/find-by-photo-api 'cd api && export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp_api && cargo sqlx prepare -- --all-targets && cargo nextest run --test find_scope; echo "EXIT=$?"'
```

Expected `EXIT=0`, three tests. Copy `api/.sqlx/` back and commit it.

- [ ] **Step 5: The mutation (MF4, MUST-RUN)**

```bash
perl -0pi -e 's/              and i\.inventory_id = \$1\n//' api/src/ai/retrieve.rs
git push -f
w0-build feat/find-by-photo-api 'cd api && export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp_api && cargo sqlx prepare -- --all-targets && cargo nextest run --test find_scope; echo "EXIT=$?"'
```

Expected `EXIT=1` on `each_scope_of_the_scored_meaning_query_holds_on_its_own`, at the **second** assertion: `an item of another inventory reached A's candidates`.

**Why nothing else keeps that assertion true.** The misfiled row is reachable only when the two predicates disagree, and `misfile_embedding` is the only thing in the suite that creates that state. Through the route it would still be excluded by `hydrate`'s own `inventory_id = $1`, which is exactly why this test calls `meaning_scored` directly instead. `cargo sqlx prepare` regenerates cleanly without the predicate, so there is no type or offline-data failure standing in for the assertion.

Revert, re-prepare, push.

- [ ] **Step 6: Commit**

```bash
git add api/src/ai/retrieve.rs api/tests/find_scope.rs api/tests/common/mod.rs api/.sqlx
git commit -m "feat(api): the scored meaning query, scoped twice over"
```

---

## Task 16: The handler for real — the migration, the ledger, the provider, the search

**Files:**
- Create: `api/migrations/0013_ai_usage_find.sql`, `api/tests/find.rs`, `api/tests/find_money.rs`, `api/tests/find_privacy.rs`
- Modify: `api/src/ai/find.rs`
- Branch: `feat/find-by-photo-api` (continues Task 15)

**Precondition:** `feat/plans-allowances` is on `main` and this branch is rebased onto it, so `ledger::reserve` already asks `plan::charge`. Check before starting:

```bash
git fetch origin main && git log origin/main --oneline -1 -- api/src/plan/charge.rs
git rebase origin/main
```

- [ ] **Step 1: The failing tests**

Create `api/tests/find.rs`:

```rust
//! Find by photo, end to end, against the in-process fake provider.

mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

/// The whole happy path: one provider call, a draft, candidates from THIS inventory, and an
/// answer whose `matched` says which half found them.
#[sqlx::test]
async fn a_photograph_finds_the_thing_you_already_have(pool: PgPool) {
    let app = App::with_fake_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s.token, "Haushalt").await;
    // The fake embedder's synonyms (`embed::fake::FakeEmbedder::with_synonyms`) put this item's
    // passage next to the canned draft's term; every other item is far away.
    let drill = create_item(&app, &s.token, &inv, "Bohrmaschine", "Bosch Akku-Bohrmaschine").await;
    create_item(&app, &s.token, &inv, "Kerzen", "Haushaltskerzen, weiss").await;
    app.embeddings_settled().await;

    let body = app
        .post(&format!("/inventories/{inv}/ai/find"), &s.token, one_pixel_png())
        .await
        .expect(StatusCode::OK)
        .json();

    assert_eq!(app.fake_provider().calls(), 1, "one provider call per find");
    assert_eq!(body["matched"], json!("meaning"));
    assert_eq!(body["draft"]["name"], json!("Cordless drill"));   // fake::CANNED_DRAFT
    let first = &body["candidates"][0];
    assert_eq!(first["id"], json!(drill.to_string()));
    // The candidate IS an item row: the flattened ItemDto's own fields are there.
    assert_eq!(first["name"], json!("Bohrmaschine"));
    assert!(first["path"].is_array());
    assert!(first["score"].is_number());
    assert!(body["sure"].is_boolean());
}

/// The one provider call is the DRAFT's call: the same prompt, the same schema and the same
/// schema name, because a second prompt is a second thing to keep in step and a second thing to
/// pay for.
/// Mutation: give `find` its own `Completion` with a different `schema_name` -> the last
/// assertion fails.
#[sqlx::test]
async fn a_find_asks_the_provider_exactly_what_a_draft_asks(pool: PgPool) {
    let app = App::with_fake_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s.token, "Haushalt").await;

    app.post(&format!("/inventories/{inv}/ai/find"), &s.token, one_pixel_png())
        .await
        .expect(StatusCode::OK);
    let find_prompt = app.fake_provider().last_prompt();
    let find_schema = app.fake_provider().last_schema();
    assert_eq!(app.fake_provider().last_schema_name(), Some("draft"));

    app.post(&format!("/inventories/{inv}/ai/draft"), &s.token, one_pixel_png())
        .await
        .expect(StatusCode::OK);
    assert_eq!(app.fake_provider().last_prompt(), find_prompt);
    assert_eq!(app.fake_provider().last_schema(), find_schema);
}

/// Nothing near enough: an empty list, `sure` false, and the draft still there -- which is what
/// makes "Create it from this photo" possible without a second AI call.
/// Mutation: answer the candidates below `FLOOR` anyway -> the length assertion fails.
#[sqlx::test]
async fn nothing_you_have_matches_still_hands_back_the_draft(pool: PgPool) {
    let app = App::with_fake_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s.token, "Haushalt").await;
    create_item(&app, &s.token, &inv, "Kerzen", "Haushaltskerzen, weiss").await;
    app.embeddings_settled().await;

    let body = app
        .post(&format!("/inventories/{inv}/ai/find"), &s.token, one_pixel_png())
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(body["candidates"].as_array().unwrap().len(), 0);
    assert_eq!(body["sure"], json!(false));
    assert_eq!(body["draft"]["name"], json!("Cordless drill"));
}

/// An empty inventory answers, rather than failing. There is nothing to be near.
#[sqlx::test]
async fn an_empty_inventory_answers_an_empty_list(pool: PgPool) {
    let app = App::with_fake_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s.token, "Haushalt").await;
    let body = app
        .post(&format!("/inventories/{inv}/ai/find"), &s.token, one_pixel_png())
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(body["candidates"].as_array().unwrap().len(), 0);
}
```

Create `api/tests/find_money.rs`:

```rust
//! Whose money a find spends, and when it is handed back. The rule of #293, on a second route.

mod common;

use common::*;
use http::StatusCode;
use sqlx::PgPool;
use taldro::ai::provider::Usage;

async fn find_rows(pool: &PgPool) -> Vec<(String, String)> {
    sqlx::query_as::<_, (String, String)>("select kind, outcome from ai_usage order by id")
        .fetch_all(pool)
        .await
        .unwrap()
}

/// One row per call, under its own word, whatever came back.
///
/// Four outcomes, four rows, and not one of them free. `find` rather than `draft` because an
/// operator counting what the photographs cost has to be able to tell the two apart -- which
/// reusing `draft` would have hidden.
/// Mutation (MF2, MUST-RUN): reserve AFTER the provider call -> the timeout case writes no row
/// at all and the count assertion fails.
#[sqlx::test]
async fn one_ai_usage_row_per_call_kind_find_whatever_came_back(pool: PgPool) {
    let app = App::with_fake_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s.token, "Haushalt").await;
    let path = format!("/inventories/{inv}/ai/find");

    app.post(&path, &s.token, one_pixel_png()).await.expect(StatusCode::OK);

    app.fake_provider().set_body("this is prose, not a draft");
    app.post(&path, &s.token, one_pixel_png()).await.expect(StatusCode::BAD_GATEWAY);

    app.fake_provider().fail_upstream("the model fell over", Some(Usage { input_tokens: 900, output_tokens: 0 }));
    app.post(&path, &s.token, one_pixel_png()).await.expect(StatusCode::BAD_GATEWAY);

    app.fake_provider().fail_timeout();
    app.post(&path, &s.token, one_pixel_png()).await.expect(StatusCode::BAD_GATEWAY);

    let rows = find_rows(&pool).await;
    assert_eq!(rows.len(), 4, "{rows:?}");
    assert!(rows.iter().all(|(kind, _)| kind == "find"), "{rows:?}");
    assert_eq!(
        rows.iter().map(|(_, o)| o.as_str()).collect::<Vec<_>>(),
        vec!["ok", "unparsed", "provider_error", "timeout"]
    );
}

/// The release rule, on this route: handed back ONLY when the provider never accepted the
/// request. Everything else was probably generated and probably billed, and a free way out of
/// an answer is one anybody could take on purpose.
/// Mutation (MF3, MUST-RUN): call `ledger::release` on every provider error -> the second
/// count assertion fails (three rows become one).
#[sqlx::test]
async fn a_provider_that_answered_keeps_the_action(pool: PgPool) {
    let app = App::with_fake_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s.token, "Haushalt").await;
    let path = format!("/inventories/{inv}/ai/find");

    // Refused: the provider never accepted it. The row goes; nobody paid for nothing.
    app.fake_provider().fail_refused("no such model");
    app.post(&path, &s.token, one_pixel_png()).await.expect(StatusCode::BAD_GATEWAY);
    assert_eq!(find_rows(&pool).await.len(), 0, "a refused request is released");

    // Accepted, then failed three different ways. Every one of them is kept and counted.
    app.fake_provider().fail_upstream("fell over", Some(Usage { input_tokens: 900, output_tokens: 0 }));
    app.post(&path, &s.token, one_pixel_png()).await.expect(StatusCode::BAD_GATEWAY);
    app.fake_provider().fail_timeout();
    app.post(&path, &s.token, one_pixel_png()).await.expect(StatusCode::BAD_GATEWAY);
    app.fake_provider().set_body("prose");
    app.post(&path, &s.token, one_pixel_png()).await.expect(StatusCode::BAD_GATEWAY);
    assert_eq!(find_rows(&pool).await.len(), 3, "an accepted request is never handed back");
}

/// A find spends from the same counter a draft and a question spend from: one allowance, three
/// doors. A separate counter would let somebody photograph their way past a spent allowance.
#[sqlx::test]
async fn a_find_spends_the_same_taste_a_draft_spends(pool: PgPool) {
    let app = App::with_taste_ai_and_embeddings(pool.clone(), 2);
    let s = bootstrap_verified(&app).await;
    let inv = create_inventory(&app, &s.token, "Haushalt").await;

    app.post(&format!("/inventories/{inv}/ai/draft"), &s.token, one_pixel_png()).await.expect(StatusCode::OK);
    app.post(&format!("/inventories/{inv}/ai/find"), &s.token, one_pixel_png()).await.expect(StatusCode::OK);
    let e = app
        .post(&format!("/inventories/{inv}/ai/find"), &s.token, one_pixel_png())
        .await
        .expect(StatusCode::FORBIDDEN)
        .json();
    assert_eq!(e["error"]["details"]["reason"], serde_json::json!("ai_allowance_used"));
}

/// One brake, not two. A person alternating a draft and a find is one person photographing at
/// one rate; two buckets of `TALDRO_AI_DRAFTS_PER_MIN` would let them photograph twice as fast.
/// Mutation: give `find` its own `UserLimiter` -> the 429 never arrives and the last assertion
/// fails.
#[sqlx::test]
async fn a_find_and_a_draft_share_one_brake(pool: PgPool) {
    let app = App::with_fake_ai_per_min(pool, 2);
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s.token, "Haushalt").await;

    app.post(&format!("/inventories/{inv}/ai/draft"), &s.token, one_pixel_png()).await.expect(StatusCode::OK);
    app.post(&format!("/inventories/{inv}/ai/find"), &s.token, one_pixel_png()).await.expect(StatusCode::OK);
    let res = app.post(&format!("/inventories/{inv}/ai/find"), &s.token, one_pixel_png()).await;
    res.expect(StatusCode::TOO_MANY_REQUESTS);
}
```

Create `api/tests/find_privacy.rs`:

```rust
//! The photograph is looked at and dropped. Nothing writes it.

mod common;

use common::*;
use http::StatusCode;
use sqlx::PgPool;

/// The spec's promise, as a query.
///
/// A find creates no item, makes no thumbnail and stores no bytes: the image is decoded in
/// memory, sent to the provider a draft already goes to, and dropped when the handler returns.
/// The `ai_usage` row holds tokens and a cost and no content.
/// Mutation (MF7, MUST-RUN): write `photo.bytes` into an item's image columns after the search
/// -> the item count assertion fails.
#[sqlx::test]
async fn nothing_of_the_photograph_is_stored(pool: PgPool) {
    let app = App::with_fake_ai_and_embeddings(pool.clone());
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s.token, "Haushalt").await;
    create_item(&app, &s.token, &inv, "Kerzen", "Haushaltskerzen").await;
    app.embeddings_settled().await;

    let items_before: i64 = sqlx::query_scalar("select count(*) from items")
        .fetch_one(&pool).await.unwrap();
    let bytes_before: i64 = sqlx::query_scalar(
        "select count(*) from items where image_mime is not null or image_size is not null")
        .fetch_one(&pool).await.unwrap();

    app.post(&format!("/inventories/{inv}/ai/find"), &s.token, one_pixel_png())
        .await
        .expect(StatusCode::OK);

    assert_eq!(
        sqlx::query_scalar::<_, i64>("select count(*) from items").fetch_one(&pool).await.unwrap(),
        items_before,
        "a find created an item"
    );
    assert_eq!(
        sqlx::query_scalar::<_, i64>(
            "select count(*) from items where image_mime is not null or image_size is not null")
            .fetch_one(&pool).await.unwrap(),
        bytes_before,
        "a find stored image bytes"
    );
    // And the ledger row carries no content of any kind.
    let cols: Vec<String> = sqlx::query_scalar(
        "select column_name::text from information_schema.columns where table_name = 'ai_usage'")
        .fetch_all(&pool).await.unwrap();
    for forbidden in ["image", "photo", "prompt", "answer", "body", "content"] {
        assert!(!cols.iter().any(|c| c.contains(forbidden)), "ai_usage has a {forbidden} column");
    }
}
```

`App::with_fake_ai_and_embeddings`, `App::with_taste_ai_and_embeddings`, `App::with_fake_ai_per_min`, `App::embeddings_settled` and `one_pixel_png` are added to `api/tests/common/mod.rs` in this step, on top of the existing `App::with_ai` and the `FakeEmbedder`. `embeddings_settled` is `store.wait_for(store.enqueued())`, which the embedding store already exposes.

- [ ] **Step 2: Watch them fail**

```bash
git push
w0-build feat/find-by-photo-api 'cd api && export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp_api && cargo nextest run --test find --test find_money --test find_privacy; echo "EXIT=$?"'
```

Expected `EXIT=1`: every request answers `501 not_implemented`, so each test fails on its first `expect(StatusCode::OK)` / `expect(StatusCode::BAD_GATEWAY)`.

- [ ] **Step 3: The migration**

Create `api/migrations/0013_ai_usage_find.sql`:

```sql
-- `find` joins the two words `ai_usage.kind` admits (#342).
--
-- Finding an item from a photograph is ONE provider call with the DRAFT's own prompt and the
-- draft's own schema, so it is one row of exactly a draft's shape -- under its own word, so an
-- operator counting what the photographs cost can tell the two apart. Reusing 'draft' would
-- have been one fewer migration and would have made that question unanswerable for ever.
--
-- Additive: the constraint is widened and no row changes. Take the next free number if another
-- migration has landed since this plan was written.
alter table ai_usage drop constraint ai_usage_kind_check;
alter table ai_usage add constraint ai_usage_kind_check check (kind in ('draft', 'ask', 'find'));
```

- [ ] **Step 4: The handler**

Replace the `find` body in `api/src/ai/find.rs`:

```rust
pub async fn find(
    State(state): State<AppState>,
    m: Member<Viewer>,
    AppJson(req): AppJson<FindRequest>,
) -> AppResult<Json<FindAnswer>> {
    // The draft handler's order, step for step, and every cheap refusal is before the expensive
    // call: no provider means nothing to offer; the limiter is a brake on one person's phone;
    // the image is checked by the item rules so nothing is reserved for a file this API would
    // not store; and only then is an action reserved and the provider dialled.
    let (ai, provider) = state.ai().ok_or(AppError::AiDisabled)?;
    // The DRAFT's limiter, deliberately: a find is the draft's call at the draft's price, and a
    // person alternating the two is one person photographing at one rate.
    state
        .ai_limiter
        .take(m.user.id)
        .map_err(|retry_after_seconds| AppError::RateLimited { retry_after_seconds })?;

    let max_bytes = state.config.max_image_bytes;
    let image = req.image;
    let photo = tokio::task::spawn_blocking(move || {
        let bytes = crate::images::decode::decode_base64(&image.base64, max_bytes)?;
        drop(image);
        let probe = crate::images::decode::probe(&bytes)?;
        Ok::<_, AppError>(Photo { mime: probe.mime, bytes })
    })
    .await
    .map_err(|e| AppError::Internal(e.into()))??;

    let reservation =
        ledger::reserve(&state, m.user.id, Some(m.inventory_id), Kind::Find).await?;
    let raw = match provider.complete(draft::request(&photo)).await {
        Ok((raw, usage)) => {
            let answered = ledger::settle_answer(
                &state.pool,
                reservation.id,
                &raw,
                usage,
                ai,
                Ok::<draft::RawDraft, std::convert::Infallible>,
            )
            .await?;
            match answered {
                ledger::Answered::Answer(raw_draft) => raw_draft,
                ledger::Answered::Nothing(never) => match never {},
                ledger::Answered::Unparsed(e) => {
                    tracing::warn!(
                        error = %e,
                        answer = %crate::ai::provider::for_the_log(&raw),
                        provider = provider.name(),
                        "the provider drafted nothing usable for a find"
                    );
                    metrics::counter!("taldro_ai_failures_total").increment(1);
                    return Err(AppError::AiUpstream);
                }
            }
        }
        Err(e) => {
            tracing::warn!(error = %e, provider = provider.name(), model = provider.model(), "the AI provider failed");
            metrics::counter!("taldro_ai_failures_total").increment(1);
            // Released only when the provider never accepted the request; kept and counted
            // whenever it may have been billed. One function, shared with draft and ask, so the
            // three cannot drift apart about somebody's money.
            ledger::settle_failure(&state.pool, reservation.id, &e, ai).await?;
            return Err(AppError::AiUpstream);
        }
    };
    // The photograph's last use. Nothing below this line can write it, because nothing below
    // this line can see it.
    drop(photo);

    let draft = draft::normalise(raw, provider.model(), ai.generic).map_err(|reason| {
        tracing::warn!(reason, provider = provider.name(), "the provider drafted nothing usable for a find");
        metrics::counter!("taldro_ai_failures_total").increment(1);
        AppError::AiUpstream
    })?;

    let (scored, matched) = search(&state, m.inventory_id, &query_of(&draft)).await?;
    let (kept, sure) = decide(scored, matched);
    let candidates = hydrate_candidates(&state.pool, m.inventory_id, &kept).await?;
    Ok(Json(FindAnswer { draft, candidates, sure, matched }))
}

/// The candidates and which half found them.
///
/// With embeddings: the MEANING list alone, scored by cosine similarity. Not the fused list
/// `GET /search` uses -- reciprocal-rank fusion produces `1/(60+rank)`, which is 0.0164 for a
/// first place and 0.0161 for a second, and a margin rule on those numbers is a rule about
/// nothing. `retrieve`'s own module doc makes that argument about weighting the two lists; it
/// applies with more force here, where the answer is a claim and not a list.
///
/// Without: the word list, through the retrieval both doors already share, with no embedder.
async fn search(
    state: &AppState,
    inventory_id: uuid::Uuid,
    term: &str,
) -> AppResult<(Vec<Scored>, FindMatch)> {
    match state.embeddings.as_deref() {
        Some(embeddings) => {
            let text = crate::ai::embed::query_text(term);
            let embedder = embeddings.embedder_arc();
            let vector = tokio::task::spawn_blocking(move || embedder.embed_query(&text))
                .await
                .map_err(|e| AppError::Internal(e.into()))?;
            match vector {
                Ok(v) => {
                    let rows = retrieve::meaning_scored(
                        &state.pool, inventory_id, &v, CANDIDATES as i64 * 2,
                    ).await?;
                    Ok((
                        rows.into_iter().map(|(id, score)| Scored { id, score }).collect(),
                        FindMatch::Meaning,
                    ))
                }
                // A model that failed on one query is a narrower answer, not a failed request --
                // `retrieve::hits`' own rule. The person has already paid for the draft.
                Err(err) => {
                    tracing::warn!(error = %err, "embedding a find failed; word matches only");
                    metrics::counter!("taldro_embedding_failures_total").increment(1);
                    words(state, inventory_id, term).await
                }
            }
        }
        None => words(state, inventory_id, term).await,
    }
}

async fn words(
    state: &AppState,
    inventory_id: uuid::Uuid,
    term: &str,
) -> AppResult<(Vec<Scored>, FindMatch)> {
    let hits = retrieve::hits(&state.pool, None, inventory_id, term, CANDIDATES).await?;
    Ok((
        hits.into_iter().map(|h| Scored { id: h.id, score: h.score }).collect(),
        FindMatch::Words,
    ))
}

/// The kept ids, as item rows. `retrieve::hydrate` is scoped a third time -- `inventory_id` and
/// `deleted_at is null` -- so an id that reached it from anywhere still cannot name an item the
/// caller may not read, and the caller's order survives.
async fn hydrate_candidates(
    pool: &sqlx::PgPool,
    inventory_id: uuid::Uuid,
    kept: &[Scored],
) -> AppResult<Vec<FindCandidate>> {
    let hits: Vec<retrieve::Hit> = kept
        .iter()
        .map(|s| retrieve::Hit { id: s.id, score: s.score, matched: retrieve::Match::Meaning })
        .collect();
    let candidates = retrieve::hydrate(pool, inventory_id, &hits).await?;
    Ok(candidates
        .into_iter()
        .map(|c| FindCandidate { score: c.score, item: c.item, path: c.path })
        .collect())
}
```

`CANDIDATES as i64 * 2` asked of the database: `decide`'s floor and spread throw some away, so asking for ten and keeping at most five is what stops a single low-scoring neighbour becoming the whole answer. It is not a second cap — `decide` is the only thing that decides what is shown.

- [ ] **Step 5: Prepare, migrate and watch them pass**

```bash
git push
w0-build feat/find-by-photo-api 'cd api && export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp_api && cargo sqlx prepare -- --all-targets && cargo nextest run --test find --test find_money --test find_privacy --test find_rule --test find_scope; echo "EXIT=$?"'
```

Expected `EXIT=0`. Copy `api/.sqlx/` back.

- [ ] **Step 6: The mutations (MF2, MF3, MF7, all MUST-RUN)**

```bash
# MF2: reserve after the provider call.
perl -0pi -e 's/    let reservation =\n        ledger::reserve\(&state, m\.user\.id, Some\(m\.inventory_id\), Kind::Find\)\.await\?;\n    let raw = match provider\.complete\(draft::request\(&photo\)\)\.await \{/    let completed = provider.complete(draft::request(&photo)).await;\n    let reservation =\n        ledger::reserve(&state, m.user.id, Some(m.inventory_id), Kind::Find).await?;\n    let raw = match completed {/' api/src/ai/find.rs
```

Expected `EXIT=1` on `one_ai_usage_row_per_call_kind_find_whatever_came_back`: the timeout case answers `502` from a path that now reserves after the call, so there are three rows and the `assert_eq!(rows.len(), 4)` fails. **Why nothing else keeps it true:** the other three outcomes still write their row, so the per-outcome assertion below it would pass on its own; the count is what catches a call that was never reserved, and no other test in the suite counts `ai_usage` rows for this route.

```bash
# MF3: hand the action back on every provider failure.
perl -0pi -e 's/            ledger::settle_failure\(&state\.pool, reservation\.id, &e, ai\)\.await\?;/            ledger::release(&state.pool, reservation.id).await?;/' api/src/ai/find.rs
```

Expected `EXIT=1` on `a_provider_that_answered_keeps_the_action`, at `assert_eq!(find_rows(&pool).await.len(), 3)` — received `0`. **Why nothing else keeps it true:** the first half of the same test (a refused request IS released) still passes, which is exactly why the two halves are in one test with two counts; and `one_ai_usage_row_per_call…` uses different failures and would also go red, which is a second net rather than the reason.

```bash
# MF7: keep the photograph.
# Insert, after `drop(photo);`, a write of the bytes onto the first candidate's image columns.
```

Expected `EXIT=1` on `nothing_of_the_photograph_is_stored`, at `a find stored image bytes`. **Why nothing else keeps it true:** no other test in the suite asserts anything about `items.image_*` after an AI call, the write succeeds (the columns are nullable and the row exists), and the response body is unchanged — so the only observable difference is the one this test looks at.

Each mutation is applied, run, recorded and reverted in turn; all three go in `scripts/mut-fbp-api.sh` for Task 18's single batched call, and the per-step runs above are the lane's own confirmation while writing.

- [ ] **Step 7: Commit**

```bash
git add api/migrations/0013_ai_usage_find.sql api/src/ai/find.rs \
        api/tests/find.rs api/tests/find_money.rs api/tests/find_privacy.rs \
        api/tests/common/mod.rs api/.sqlx
git commit -m "feat(api): find by photo — one draft call, the inventory's own embeddings, one ledger row"
```

---

## Task 17: The refusals, the word fallback, and the item limit that does not apply

**Files:**
- Create: `api/tests/find_refusals.rs`
- Modify: `api/src/ai/find.rs` (only if a refusal is missing)
- Branch: `feat/find-by-photo-api` (continues Task 16)

- [ ] **Step 1: The failing test**

Create `api/tests/find_refusals.rs`:

```rust
//! Every way this route says no, and the one way it must not.

mod common;

use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;

/// No provider: the draft's own answer, so a client that already words `ai_disabled` needs
/// nothing new. `GET /server`'s `ai.find` means the option is not drawn at all, and this is
/// what a stale client gets.
#[sqlx::test]
async fn a_server_without_ai_refuses_a_find_the_way_it_refuses_a_draft(pool: PgPool) {
    let app = App::new(pool);
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s.token, "Haushalt").await;
    let e = app
        .post(&format!("/inventories/{inv}/ai/find"), &s.token, one_pixel_png())
        .await
        .expect(StatusCode::SERVICE_UNAVAILABLE)
        .json();
    assert_eq!(e["error"]["details"]["reason"], json!("ai_disabled"));
}

/// THE rule this test exists for: a covering plan at its item limit still answers a find.
///
/// Finding what you already have is exactly what somebody at their limit needs most, and the
/// route saves nothing — the refusal belongs where the CREATE is, and `ai/draft` already
/// carries it because a draft ends in a save. `ai/find` is deliberately absent from the
/// item-limit guard's route table.
/// Mutation (MF8): add the find route to `plan::guard`'s table -> this fails with a 403.
#[sqlx::test]
async fn a_full_plan_can_still_look_something_up(pool: PgPool) {
    let app = App::with_fake_ai_and_embeddings_and_item_limit(pool, 1);
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s.token, "Haushalt").await;
    create_item(&app, &s.token, &inv, "Kerzen", "Haushaltskerzen").await;
    app.embeddings_settled().await;

    // The limit is real: a second item is refused.
    let e = create_item_expecting(&app, &s.token, &inv, "Bohrmaschine", StatusCode::FORBIDDEN).await;
    assert_eq!(e["error"]["details"]["reason"], json!("plan_items_exceeded"));

    // And the find still works.
    app.post(&format!("/inventories/{inv}/ai/find"), &s.token, one_pixel_png())
        .await
        .expect(StatusCode::OK);
}

/// A viewer may look something up, as a viewer may ask a question. The write it leads to is the
/// item routes' business and the clients gate it on `caps.write`.
#[sqlx::test]
async fn a_viewer_may_find(pool: PgPool) {
    let app = App::with_fake_ai_and_embeddings(pool);
    let owner = bootstrap(&app).await;
    let inv = create_inventory(&app, &owner.token, "Haushalt").await;
    let viewer = add_member(&app, &owner.token, &inv, "viewer@example.test", "viewer").await;
    app.post(&format!("/inventories/{inv}/ai/find"), &viewer.token, one_pixel_png())
        .await
        .expect(StatusCode::OK);
}

/// The image rules are the item rules, because it is the item's own `image` object.
#[sqlx::test]
async fn the_photograph_obeys_the_item_rules(pool: PgPool) {
    let app = App::with_fake_ai_and_embeddings(pool);
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s.token, "Haushalt").await;
    let path = format!("/inventories/{inv}/ai/find");

    app.post(&path, &s.token, json!({ "image": { "base64": GIF_1X1, "mime": "image/gif" } }))
        .await
        .expect(StatusCode::UNSUPPORTED_MEDIA_TYPE);
    app.post(&path, &s.token, json!({ "image": { "base64": "not base64!", "mime": "image/png" } }))
        .await
        .expect(StatusCode::BAD_REQUEST);
    app.post(&path, &s.token, json!({ "image": { "base64": HUGE_PNG, "mime": "image/png" } }))
        .await
        .expect(StatusCode::PAYLOAD_TOO_LARGE);
    // Nothing was reserved for any of the three: every one of them is refused before the
    // reservation, which is the order the handler is written in.
    assert_eq!(
        sqlx::query_scalar::<_, i64>("select count(*) from ai_usage")
            .fetch_one(app.pool()).await.unwrap(),
        0
    );
}

/// `TALDRO_EMBEDDINGS=off`: the route answers from the word search, says which half answered,
/// and NEVER claims. A self-hosted instance without pgvector gets "could be one of these" and
/// never a false "looks like".
/// Mutation (MF6's route-level twin): `decide` applied to the word path -> `candidates` is
/// empty (an RRF score is 0.0164, below `FLOOR`) and the first assertion fails.
#[sqlx::test]
async fn without_embeddings_a_find_answers_from_words_and_never_claims(pool: PgPool) {
    let app = App::with_fake_ai_no_embeddings(pool);
    let s = bootstrap(&app).await;
    let inv = create_inventory(&app, &s.token, "Haushalt").await;
    // `fake::CANNED_DRAFT` names a "Cordless drill", so a word match exists for it.
    create_item(&app, &s.token, &inv, "Cordless drill", "An 18 V drill").await;

    let body = app
        .post(&format!("/inventories/{inv}/ai/find"), &s.token, one_pixel_png())
        .await
        .expect(StatusCode::OK)
        .json();
    assert_eq!(body["candidates"].as_array().unwrap().len(), 1, "{body}");
    assert_eq!(body["matched"], json!("words"));
    assert_eq!(body["sure"], json!(false), "the word half never claims");
    // And `GET /server` told the client so before it drew anything.
    let info = app.req("GET", "/api/v1/server", None, None).await.expect(StatusCode::OK).json();
    assert_eq!(info["ai"]["smart_search"], json!(false));
    assert_eq!(info["ai"]["find"], json!(true));
}
```

- [ ] **Step 2: Watch it fail**

```bash
git push
w0-build feat/find-by-photo-api 'cd api && export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp_api && cargo nextest run --test find_refusals; echo "EXIT=$?"'
```

Expected: the two helper constructors and `create_item_expecting` / `add_member` / `GIF_1X1` / `HUGE_PNG` are missing, so it fails to compile. Add them to `api/tests/common/mod.rs` — several already exist under other names; reuse rather than duplicate, and the PR body says which.

- [ ] **Step 3: Watch it pass**

```bash
git push
w0-build feat/find-by-photo-api 'cd api && export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp_api && cargo nextest run --test find_refusals; echo "EXIT=$?"'
```

Expected `EXIT=0`, five tests, **with no change to `api/src/ai/find.rs`** — every one of these behaviours falls out of the handler's order and of `ledger::reserve`. If any fails, the handler is wrong and this is the step that says which line.

The plan refusals (`plan_no_ai`, `plan_allowance_used`, `plan_expired`, `plan_seats_used`) are not re-tested here: they are raised inside `ledger::reserve`, which `api/tests/plan_allowance.rs` already covers for every kind, and `Kind::Find` takes the identical path. The PR body says so and names that file.

- [ ] **Step 4: The mutation (MF8)**

```bash
# Add "/api/v1/inventories/{inv}/ai/find" to plan::guard's route table.
```

Expected `EXIT=1` on `a_full_plan_can_still_look_something_up`, at the final `expect(StatusCode::OK)` — received `403 plan_items_exceeded`. Revert.

- [ ] **Step 5: Commit**

```bash
git add api/tests/find_refusals.rs api/tests/common/mod.rs
git commit -m "test(api): every way a find says no, and the item limit that does not apply"
```

---

## Task 18: PR F2 — the whole gate, six must-run mutations, staging, the merge

- [ ] **Step 1: The whole API gate**

```bash
git push
w0-build feat/find-by-photo-api 'mise run api:lint && mise run api:openapi:check && cd api && export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_fbp_api && cargo sqlx prepare --check -- --all-targets && cargo nextest run; echo "EXIT=$?"'
```

Expected `EXIT=0`. `api:openapi:check` must pass **without a regeneration**: this PR changes no DTO and no annotation, and a document that moved here means the contract moved, which belonged in PR F1.

- [ ] **Step 2: The six must-run mutations, batched**

`scripts/mut-fbp-api.sh` on the branch, in Task 3's shape, one `w0-build` call:

| # | What it removes | Test that must go RED |
|---|---|---|
| MF2 | reserve before the provider call | `find_money`: `one_ai_usage_row_per_call_kind_find_whatever_came_back` |
| MF3 | `settle_failure` → `release` | `find_money`: `a_provider_that_answered_keeps_the_action` |
| MF4 | `i.inventory_id = $1` | `find_scope`: `each_scope_of_the_scored_meaning_query_holds_on_its_own` |
| MF5 | `SURE_MARGIN` | `find_rule`: `the_ambiguous_photo_is_never_sure` |
| MF6 | the `Words` branch of `decide` | `find_rule`: `without_embeddings_nothing_is_ever_sure` |
| MF7 | `drop(photo)` → store the bytes | `find_privacy`: `nothing_of_the_photograph_is_stored` |

```bash
git add scripts/mut-fbp-api.sh && git commit -m "test(api): the batched must-run mutations for find by photo" && git push
w0-build feat/find-by-photo-api 'bash scripts/mut-fbp-api.sh; echo "EXIT=$?"'
```

Expected: six `RED (good)` lines and `EXIT=0`. MF4 re-runs `cargo sqlx prepare` inside its own step, because removing a predicate changes the query's offline data.

**Not run**, listed in the PR body: the `query_of` mutations (Task 13), `SURE_FLOOR` and the spread cuts (Task 14), the ordering and `deleted_at` mutations (Task 15), the prompt-reuse mutation (Task 16), MF8 (Task 17) — nine in all, each named with its test.

- [ ] **Step 3: Open the PR, watch, check the scope, merge**

```bash
gh pr create --base main --head feat/find-by-photo-api \
  --title "feat(api): find by photo — POST /inventories/{inv}/ai/find" \
  --body "<the measured sure rule and the fixture; the six RED lines; the nine not run;
           migration 0013 and why that number; no deploy/ change and no new env var>"
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
```

The name list must hold only `api/` paths and `scripts/mut-fbp-api.sh`. **No `api/openapi.json`, no `ui/`, no `app/`, no `deploy/`** — if `openapi.json` is in the list, a DTO moved and the contract PR is the place for it.

```bash
gh pr merge --squash <url>
```

- [ ] **Step 4: Verify it on staging**

Wait for the merge to reach staging (`GET https://staging.api.taldro.com/api/v1/server` reports the new `sha-*` version), then, as the staging seed owner, against the smoke inventory `Haushalt (AI slice 2 smoke)`:

```bash
# `ai.find` is on.
curl -s https://staging.api.taldro.com/api/v1/server | grep -o '"find":[a-z]*'
# A photograph of something the inventory holds, and one of something it does not.
# Both spend one AI action each (~0.01 USD); the owner is exempt from the taste and the cap.
```

Record, in the PR's merge comment: the two answers' `sure`, the top candidate's name and score for each, and the `matched` value. This is the first time the measured thresholds meet a real provider's real draft, and a `sure` that never fires or always fires on staging is a finding for the coordinator, not a lane's own decision to change a constant.

- [ ] **Step 5: Clean up**

```bash
cd ~/Sync/code/taldro && git worktree remove .claude/worktrees/fbp-api && git branch -D feat/find-by-photo-api
ssh w0 'dropdb -h localhost -U taldro taldro_fbp_api'
```

---

## Task 19: Web — the find entries in THE wording table, the pure state, and the call

**Files:**
- Create: `ui/web/src/ai/findState.ts`, `ui/web/src/ai/findState.test.ts`
- Modify: `ui/web/src/ai/copy.ts`, `ui/web/src/ai/copy.test.ts`, `ui/web/src/ai/useAi.ts`, `ui/web/src/ai/useAi.test.tsx`, `ui/web/test/fixtures.ts`
- Branch: `feat/ui-find-by-photo` (from the sha PR F1 merged at)

**Interfaces:**

```ts
// copy.ts — the 14 find entries of Decided question 1, plus:
export const AI_SPENDING_CONTROLS  // gains 'find.option': FIND_OPTION -> five entries

// findState.ts
export type FindState =
  | { kind: 'sure'; best: FindCandidate; others: FindCandidate[]; heading: string }
  | { kind: 'maybe'; candidates: FindCandidate[]; heading: string; note: string | null }
  | { kind: 'none'; heading: string; body: string }
export function findState(answer: FindAnswer): FindState

// useAi.ts
export function useFindByPhoto(inv: string): UseMutationResult<FindAnswer, unknown, ImageWrite>
```

- [ ] **Step 1: Cut the branch and check the contract is on `main`**

```bash
cd ~/Sync/code/taldro && git fetch origin main
git show origin/main:ui/web/src/api/schema.d.ts | grep -c 'ai/find'
git show origin/main:api/openapi.json | grep -c '"FindAnswer"'
```

Both must print a number greater than 0. Then:

```bash
git worktree add .claude/worktrees/ui-find -b feat/ui-find-by-photo origin/main
```

- [ ] **Step 2: The failing test**

Create `ui/web/src/ai/findState.test.ts`:

```ts
import { describe, expect, it } from 'vitest'

import {
  FIND_MAYBE,
  FIND_NONE_TITLE,
  FIND_WORDS_NOTE,
  findNoneBody,
  findSure,
} from '@/ai/copy'
import { findState } from '@/ai/findState'

import { findAnswer, findCandidate } from '../../test/fixtures'

describe('findState', () => {
  /**
   * `sure`: one item is named and the rest are behind "Not it?". The API decided this -- the
   * client never recomputes a threshold, because the two would drift and only one of them was
   * measured.
   * Mutation: `kind: 'sure'` when `candidates.length === 1` instead of when `answer.sure` ->
   * the second case below (one candidate, not sure) becomes 'sure' and fails.
   */
  it('names the one it is sure of, and keeps the rest behind Not it?', () => {
    const drill = findCandidate({ name: 'Bohrmaschine', score: 0.93 })
    const saw = findCandidate({ name: 'Handsaege', score: 0.84 })
    const s = findState(findAnswer({ sure: true, candidates: [drill, saw] }))
    expect(s.kind).toBe('sure')
    if (s.kind !== 'sure') throw new Error('narrow')
    expect(s.best).toBe(drill)
    expect(s.others).toEqual([saw])
    expect(s.heading).toBe(findSure('Bohrmaschine'))
  })

  it('offers one unsure candidate as a maybe and not as a claim', () => {
    const s = findState(findAnswer({ sure: false, candidates: [findCandidate({ name: 'Regal A' })] }))
    expect(s.kind).toBe('maybe')
    if (s.kind !== 'maybe') throw new Error('narrow')
    expect(s.heading).toBe(FIND_MAYBE)
    expect(s.candidates).toHaveLength(1)
  })

  /**
   * The word path says so, because it changes what the list means: no embeddings, so this is a
   * word match and not a judgement about the picture.
   * Mutation: return `note: null` for `matched: 'words'` -> this fails.
   */
  it('says when the server matched on words alone', () => {
    const s = findState(findAnswer({ sure: false, matched: 'words', candidates: [findCandidate()] }))
    if (s.kind !== 'maybe') throw new Error('narrow')
    expect(s.note).toBe(FIND_WORDS_NOTE)
    const m = findState(findAnswer({ sure: false, matched: 'meaning', candidates: [findCandidate()] }))
    if (m.kind !== 'maybe') throw new Error('narrow')
    expect(m.note).toBeNull()
  })

  /**
   * Nothing near: the drafted NAME is what the body says, because "nothing matches" without
   * naming what was looked for tells the person nothing about whether the photograph worked.
   */
  it('names what it looked for when nothing is near', () => {
    const s = findState(findAnswer({ sure: false, candidates: [], draft: { name: 'Espressomaschine' } }))
    expect(s.kind).toBe('none')
    if (s.kind !== 'none') throw new Error('narrow')
    expect(s.heading).toBe(FIND_NONE_TITLE)
    expect(s.body).toBe(findNoneBody('Espressomaschine'))
  })

  /**
   * `sure` with no candidates cannot happen -- the API answers `sure: false` for an empty list
   * -- and if it ever does, the honest reading is "nothing", not a claim about an item that is
   * not there.
   */
  it('trusts the list over the flag when they disagree', () => {
    expect(findState(findAnswer({ sure: true, candidates: [] })).kind).toBe('none')
  })
})
```

Append to `ui/web/src/ai/copy.test.ts`: change the spending-control count from `4` to `5` and add `expect(AI_SPENDING_CONTROLS['find.option']).toBe('AI photo')`.

Append to `ui/web/src/ai/useAi.test.tsx`:

```tsx
describe('useFindByPhoto', () => {
  /**
   * The call, and the one thing about it that is not obvious: it is a MUTATION and not a query.
   * A find spends money, so it must never be retried, refetched on focus, or replayed from a
   * cache when the component remounts -- all three of which a query does by default, and each
   * of which would be somebody's AI action.
   * Mutation: declare it with `useQuery` -> the `mutate`-only test below fails to compile, and
   * `calls` reaches 2 on the remount assertion.
   */
  it('spends nothing until it is asked to, and nothing twice', async () => {
    let calls = 0
    server.use(
      http.post('/api/v1/inventories/:inv/ai/find', () => {
        calls += 1
        return HttpResponse.json(findAnswer({}))
      }),
    )
    const { result, rerender, unmount } = renderHook(() => useFindByPhoto(INV), { wrapper })
    expect(calls).toBe(0)
    act(() => result.current.mutate(image()))
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(calls).toBe(1)
    rerender()
    unmount()
    renderHook(() => useFindByPhoto(INV), { wrapper })
    expect(calls).toBe(1)
  })
})
```

- [ ] **Step 3: Watch it fail**

```bash
git push -u origin feat/ui-find-by-photo
w0-build feat/ui-find-by-photo 'cd ui/web && npm ci && npm run test -- src/ai/findState.test.ts src/ai/copy.test.ts src/ai/useAi.test.tsx; echo "EXIT=$?"'
```

Expected `EXIT=1`: `Failed to resolve import "@/ai/findState"` and the fourteen copy constants unresolved.

- [ ] **Step 4: The copy entries**

In `ui/web/src/ai/copy.ts`, a new `// --- find by photo (#342) ---` section carrying the fourteen entries of Decided question 1 verbatim, each with the sentence that says why:

```ts
/** The Look up option. It SPENDS, so it says AI (owner rule, 2026-09-22). */
export const FIND_OPTION = 'AI photo'
/** Under the option, before anything is taken: what it does, in one line. */
export const FIND_HINT = 'Take a photo of the thing and taldro looks for it in this inventory.'
/** The result surface's own name. */
export const FIND_TITLE = 'Found with AI'
/** While the provider is thinking. `role="status"`. */
export const FIND_WORKING = 'Looking for it in this inventory…'
/**
 * The confident answer. It names the item, because that is the whole answer: the person is
 * holding the thing and wants to know what they called it and where it is.
 */
export function findSure(name: string): string {
  return `Looks like: ${name}`
}
/** What opens the rest of the candidates under a confident answer. */
export const FIND_NOT_IT = 'Not it?'
/** The unsure answer. A comparison, which is why the API never sends a list of one here. */
export const FIND_MAYBE = 'Could be one of these'
/** The list's accessible name. */
export const FIND_LIST_LABEL = 'Things this could be'
export const FIND_NONE_TITLE = 'Nothing you have matches'
/**
 * …and what it looked for, because "nothing matches" without naming the thing says nothing
 * about whether the photograph worked or the inventory is simply missing it.
 */
export function findNoneBody(name: string): string {
  return `Nothing in this inventory is close to ${name}.`
}
/**
 * The way forward, offered in EVERY state and not only the empty one (spec: with this model an
 * item you do not own still scores near the nearest thing you do, so "could be one of these"
 * is often the honest way of saying "none of these").
 */
export const FIND_CREATE = 'Create it from this photo'
export const FIND_AGAIN = 'Try another photo'
/** Every failure that is not an answerable refusal, through `failureLine`. */
export const FIND_FAILED = 'No match this time'
/** `matched === 'words'`: no embeddings here, so this is a word match and not a judgement. */
export const FIND_WORDS_NOTE = 'This server matches on words only, so this is a guess.'
```

and `'find.option': FIND_OPTION` joins `AI_SPENDING_CONTROLS`.

`findFailureLine` is **not** added: `failureLine` already answers every plan refusal, `ai_allowance_used` and `email_unverified`, and falls through to one sentence — which is `DRAFT_FAILED` today. Give it the find's sentence by parameter rather than by a second function:

```ts
/** The find's line. The same two answerable refusals as a draft, and its own fall-through. */
export function findFailureLine(error: ApiError): string {
  return answerableRefusal(error) ?? FIND_FAILED
}
```

(One three-line function beside `failureLine` and `askFailureLine`, which is what those two already are.)

- [ ] **Step 5: `findState.ts`**

```ts
import type { FindAnswer, FindCandidate } from '@/api/types'

import { FIND_MAYBE, FIND_NONE_TITLE, FIND_WORDS_NOTE, findNoneBody, findSure } from './copy'

/**
 * What the surface draws, from what the API answered. One pure function, unit-tested without a
 * DOM, so the three states are decided in one place and not spread across a component's JSX.
 *
 * It never recomputes a threshold. `sure` was measured on this server's own model against a
 * real inventory (spec, *The `sure` rule*); a client that second-guessed it would be a second,
 * unmeasured rule, and the two would disagree the first time either moved.
 */
export type FindState =
  | { kind: 'sure'; best: FindCandidate; others: FindCandidate[]; heading: string }
  | { kind: 'maybe'; candidates: FindCandidate[]; heading: string; note: string | null }
  | { kind: 'none'; heading: string; body: string }

export function findState(answer: FindAnswer): FindState {
  const [best, ...others] = answer.candidates
  // The list decides, not the flag: `sure` over an empty list cannot happen, and if it ever
  // does the honest reading is "nothing", never a claim about an item that is not there.
  if (best === undefined) {
    return { kind: 'none', heading: FIND_NONE_TITLE, body: findNoneBody(answer.draft.name) }
  }
  if (answer.sure) {
    return { kind: 'sure', best, others, heading: findSure(best.name) }
  }
  return {
    kind: 'maybe',
    candidates: answer.candidates,
    heading: FIND_MAYBE,
    note: answer.matched === 'words' ? FIND_WORDS_NOTE : null,
  }
}
```

- [ ] **Step 6: `useFindByPhoto` and the fixtures**

In `ui/web/src/ai/useAi.ts`, beside `useDraftFromPhoto`:

```ts
/**
 * One find, when the person asks for one.
 *
 * A MUTATION and never a query, and that is about money: a query retries on failure, refetches
 * on window focus and replays from cache on remount, and each of those is one AI action nobody
 * pressed a button for. `gcTime: 0` so the answer -- which carries a draft made from somebody's
 * photograph -- does not sit in the cache after the surface that asked for it has gone.
 */
export function useFindByPhoto(inv: string) {
  return useMutation({
    gcTime: 0,
    retry: false,
    mutationFn: async (image: ImageWrite) => {
      const { data, error } = await client.POST('/api/v1/inventories/{inv}/ai/find', {
        params: { path: { inv } },
        body: { image },
      })
      if (error !== undefined) throw fromResponse(error)
      return data
    },
  })
}
```

In `ui/web/test/fixtures.ts`: `findCandidate(over)` (an `ItemDto` fixture plus `path: []` and `score: 0.9`), `findAnswer(over)` (`{ draft: aiDraft(), candidates: [], sure: false, matched: 'meaning' }`), and `serverAi` gains `find: true`.

- [ ] **Step 7: Watch it pass**

```bash
git push
w0-build feat/ui-find-by-photo 'cd ui/web && npm ci && npm run test -- src/ai; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 8: The mutation**

```bash
perl -0pi -e "s/  if \(answer\.sure\) \{/  if (answer.candidates.length === 1) {/" ui/web/src/ai/findState.ts
git push -f
w0-build feat/ui-find-by-photo 'cd ui/web && npm ci && npm run test -- src/ai/findState.test.ts; echo "EXIT=$?"'
```

Expected `EXIT=1` on `offers one unsure candidate as a maybe and not as a claim`. Revert and push.

- [ ] **Step 9: Commit**

```bash
git add ui/web/src/ai/copy.ts ui/web/src/ai/copy.test.ts ui/web/src/ai/findState.ts \
        ui/web/src/ai/findState.test.ts ui/web/src/ai/useAi.ts ui/web/src/ai/useAi.test.tsx \
        ui/web/test/fixtures.ts
git commit -m "feat(ui): the find-by-photo wording, its states and its call"
```

---

## Task 20: Web — the **AI photo** option on Look up, and the three states

**Files:**
- Create: `ui/web/src/ai/FindByPhoto.tsx`, `ui/web/src/ai/FindByPhoto.test.tsx`
- Modify: `ui/web/src/routes/lookup/LookupView.tsx`, `ui/web/src/routes/lookup/LookupView.test.tsx`
- Branch: `feat/ui-find-by-photo` (continues Task 19)

**Interfaces:**

```tsx
export function FindByPhoto({
  inv, canWrite, generic, counter, inventoryName, onCreate,
}: {
  inv: string
  canWrite: boolean
  generic: boolean
  counter: AiCounter
  inventoryName?: string
  /** Given the draft that came back; the page navigates. Never makes a request. */
  onCreate: (draft: AiDraft) => void
}): ReactNode
```

- [ ] **Step 1: The failing test**

Create `ui/web/src/ai/FindByPhoto.test.tsx` with one case per state and one for the option's gate:

```tsx
describe('FindByPhoto', () => {
  it('takes a photo, says what it is doing, and names the one it is sure of', async () => {
    server.use(findHandler(findAnswer({ sure: true, candidates: [findCandidate({ name: 'Bohrmaschine' })] })))
    renderWithProviders(<FindByPhoto {...props()} />)
    await choosePhoto()
    expect(await screen.findByRole('status')).toHaveTextContent(FIND_WORKING)
    expect(await screen.findByRole('heading', { name: findSure('Bohrmaschine') })).toBeInTheDocument()
    // The others are there, and they are behind something.
    expect(screen.queryByText('Handsaege')).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: FIND_NOT_IT }))
  })

  it('lists them all when it is not sure, with the list named', async () => {
    server.use(findHandler(findAnswer({
      sure: false,
      candidates: [findCandidate({ name: 'Regal A' }), findCandidate({ name: 'Regal B' })],
    })))
    renderWithProviders(<FindByPhoto {...props()} />)
    await choosePhoto()
    expect(await screen.findByRole('heading', { name: FIND_MAYBE })).toBeInTheDocument()
    const list = screen.getByRole('list', { name: FIND_LIST_LABEL })
    expect(within(list).getAllByRole('listitem')).toHaveLength(2)
  })

  it('says so when nothing is near, and names what it looked for', async () => {
    server.use(findHandler(findAnswer({ candidates: [], draft: { name: 'Espressomaschine' } })))
    renderWithProviders(<FindByPhoto {...props()} />)
    await choosePhoto()
    expect(await screen.findByText(findNoneBody('Espressomaschine'))).toBeInTheDocument()
  })

  /**
   * The way forward is in EVERY state, not only the empty one. The measurement is why (spec):
   * an item this inventory does not hold still scores near the nearest thing it does, so
   * "could be one of these" is often the honest way of saying "none of these", and a person
   * looking at three rows that are not it needs the way forward on that screen.
   * Mutation: render `FIND_CREATE` only in the `none` branch -> the `sure` and `maybe` cases
   * below fail.
   */
  it.each([
    ['sure', findAnswer({ sure: true, candidates: [findCandidate()] })],
    ['maybe', findAnswer({ sure: false, candidates: [findCandidate(), findCandidate()] })],
    ['none', findAnswer({ candidates: [] })],
  ])('offers the way forward in the %s state', async (_name, answer) => {
    server.use(findHandler(answer))
    renderWithProviders(<FindByPhoto {...props()} />)
    await choosePhoto()
    expect(await screen.findByRole('button', { name: FIND_CREATE })).toBeInTheDocument()
  })

  /** A viewer may look something up and may not create; a control that is not offered is a 403
   *  that cannot happen, which is this app's rule everywhere. */
  it('offers a viewer the find and not the create', async () => {
    server.use(findHandler(findAnswer({ candidates: [] })))
    renderWithProviders(<FindByPhoto {...props({ canWrite: false })} />)
    await choosePhoto()
    expect(await screen.findByText(FIND_NONE_TITLE)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: FIND_CREATE })).not.toBeInTheDocument()
  })

  it('words a refusal in the plan’s own words, and everything else in one line', async () => {
    server.use(findFailing(403, 'forbidden', { reason: 'plan_allowance_used', resets_at: null }))
    renderWithProviders(<FindByPhoto {...props()} />)
    await choosePhoto()
    expect(await screen.findByRole('alert')).toHaveTextContent(/allowance/i)

    server.use(findFailing(501, 'not_implemented', null))
    await userEvent.click(screen.getByRole('button', { name: FIND_AGAIN }))
    await choosePhoto()
    expect(await screen.findByRole('alert')).toHaveTextContent(FIND_FAILED)
  })
})
```

Append to `ui/web/src/routes/lookup/LookupView.test.tsx`:

```tsx
  /**
   * Mutation (MF10): render the option without checking `ai.find` -> this fails, and a server
   * with no provider shows a button whose only possible answer is 503.
   */
  it('offers no AI photo on a server without it', () => {
    renderLookup({ ai: { drafts: false, ask: false, find: false, smart_search: false, generic: false } })
    expect(screen.queryByRole('button', { name: FIND_OPTION })).not.toBeInTheDocument()
  })

  it('offers AI photo beside the tag field when the server has it', () => {
    renderLookup({ ai: { drafts: true, ask: true, find: true, smart_search: true, generic: false } })
    expect(screen.getByRole('button', { name: FIND_OPTION })).toBeInTheDocument()
    expect(screen.getByText(FIND_HINT)).toBeInTheDocument()
  })
```

- [ ] **Step 2: Watch it fail**

```bash
git push
w0-build feat/ui-find-by-photo 'cd ui/web && npm ci && npm run test -- src/ai/FindByPhoto.test.tsx src/routes/lookup; echo "EXIT=$?"'
```

Expected `EXIT=1`: `Failed to resolve import "@/ai/FindByPhoto"`.

- [ ] **Step 3: The implementation**

`FindByPhoto.tsx` composes, in this order and no other: the `ImagePicker` the create form already uses (same resize, same limits, Decided question 5), `AiAction` from Task 4 with `label={FIND_OPTION}` and `runningLabel={FIND_WORKING}`, then the state from `findState`, then the way forward.

- **sure** — an `h3` carrying `findSure(best.name)`, the item row, then a Mantine `Accordion`/`Collapse` labelled `FIND_NOT_IT` holding the others as the same rows.
- **maybe** — an `h3` carrying `FIND_MAYBE`, `note` beneath it when it is not null, then `<Stack component="ul" aria-label={FIND_LIST_LABEL}>` of rows.
- **none** — `EmptyState` with `FIND_NONE_TITLE` and `findNoneBody(draft.name)`.

The row is the one `LookupView` already draws for a cross-inventory match (Decided question 3): `Box64` + `Photo` + `AnchorLink` to `/inv/$inv/items/$id` + `ItemNumberLine` + the place trail from `candidate.path`. Extract it from `LookupView` into a `CandidateRow` in the same file and use it from both, so there is one row and not two.

Under every state: **Create it from this photo** (`canWrite` only) and **Try another photo**. The failure line is `findFailureLine(error)` in `role="alert"`, in `AiAction`'s own slot.

In `LookupView.tsx`, under the tag form's `Paper`:

```tsx
{ai.find ? (
  <Paper withBorder radius="lg" p="md" bg="var(--taldro-surface)">
    <Stack gap="sm">
      <Button type="button" variant="default" onClick={() => setFinding(true)}>
        {FIND_OPTION}
      </Button>
      <Text size="sm" c="dimmed">{FIND_HINT}</Text>
      {finding ? (
        <FindByPhoto
          inv={inv}
          canWrite={canWrite}
          generic={ai.generic}
          counter={counter}
          {...(inventoryName === undefined ? {} : { inventoryName })}
          onCreate={(draft) => navigate({ to: '/inv/$inv/items/new', params: { inv }, state: { draft } })}
        />
      ) : null}
    </Stack>
  </Paper>
) : null}
```

`inv === null` (the cross-inventory `/scan` screen) never renders it: a find is scoped to one inventory, and `/scan` has none. The `ai.find` guard is what MF10 removes.

- [ ] **Step 4: Watch it pass**

```bash
git push
w0-build feat/ui-find-by-photo 'cd ui/web && npm ci && npm run test -- src/ai src/routes/lookup; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 5: The mutation (MF10)**

```bash
perl -0pi -e 's/\{ai\.find \? \(/{true ? (/' ui/web/src/routes/lookup/LookupView.tsx
git push -f
w0-build feat/ui-find-by-photo 'cd ui/web && npm ci && npm run test -- src/routes/lookup/LookupView.test.tsx; echo "EXIT=$?"'
```

Expected `EXIT=1` on `offers no AI photo on a server without it`. Revert and push.

- [ ] **Step 6: Commit**

```bash
git add ui/web/src/ai/FindByPhoto.tsx ui/web/src/ai/FindByPhoto.test.tsx \
        ui/web/src/routes/lookup/LookupView.tsx ui/web/src/routes/lookup/LookupView.test.tsx
git commit -m "feat(ui): AI photo on Look up — looks like, could be one of these, nothing matches"
```

---

## Task 21: Web — **Create it from this photo**, which spends nothing

**Files:**
- Modify: `ui/web/src/routes/items/NewPage.tsx`, `ui/web/src/routes/items/NewPage.test.tsx`, `ui/web/src/routes/items/routes.tsx`, `ui/web/src/ai/FindByPhoto.test.tsx`
- Branch: `feat/ui-find-by-photo` (continues Task 20)

- [ ] **Step 1: The failing test**

Append to `ui/web/src/ai/FindByPhoto.test.tsx`:

```tsx
  /**
   * THE money rule of this client (MF9, MUST-RUN). The draft came back WITH the answer -- one
   * provider call, already paid for -- so the hand-off is a navigation carrying an object and
   * not a second request. A second call here would double the cost of every find that ends in
   * a create, which is the flow this feature exists for.
   * Mutation: `onCreate` calls `useDraftFromPhoto` -> `draftCalls` reaches 1 and this fails.
   */
  it('creating from the photo makes no second AI call', async () => {
    let findCalls = 0
    let draftCalls = 0
    server.use(
      http.post('/api/v1/inventories/:inv/ai/find', () => {
        findCalls += 1
        return HttpResponse.json(findAnswer({ candidates: [], draft: { name: 'Espressomaschine' } }))
      }),
      http.post('/api/v1/inventories/:inv/ai/draft', () => {
        draftCalls += 1
        return HttpResponse.json(aiDraft({}))
      }),
    )
    const onCreate = vi.fn()
    renderWithProviders(<FindByPhoto {...props({ onCreate })} />)
    await choosePhoto()
    await userEvent.click(await screen.findByRole('button', { name: FIND_CREATE }))

    expect(findCalls).toBe(1)
    expect(draftCalls).toBe(0)
    expect(onCreate).toHaveBeenCalledTimes(1)
    expect(onCreate.mock.calls[0]?.[0]).toMatchObject({ name: 'Espressomaschine' })
  })
```

Append to `ui/web/src/routes/items/NewPage.test.tsx`:

```tsx
  /**
   * The other half: the form has to APPLY what it was handed, marks and all, and it must not
   * draft again on arrival even though a photo is present and the automatic switch is on.
   * Mutation: drop the `state.draft` branch from the mount effect -> the name assertion fails.
   */
  it('opens prefilled from a find, and drafts nothing on arrival', async () => {
    let draftCalls = 0
    server.use(http.post('/api/v1/inventories/:inv/ai/draft', () => { draftCalls += 1; return HttpResponse.json(aiDraft({})) }))
    renderNewPage({ state: { draft: aiDraft({ name: 'Espressomaschine', description: 'A black espresso machine.' }) } })

    expect(await screen.findByLabelText('Name')).toHaveValue('Espressomaschine')
    expect(screen.getByLabelText('Description')).toHaveValue('A black espresso machine.')
    expect(screen.getAllByText(DRAFTED).length).toBeGreaterThan(0)
    expect(draftCalls).toBe(0)
  })
```

- [ ] **Step 2: Watch it fail**

```bash
git push
w0-build feat/ui-find-by-photo 'cd ui/web && npm ci && npm run test -- src/ai/FindByPhoto.test.tsx src/routes/items/NewPage.test.tsx; echo "EXIT=$?"'
```

Expected `EXIT=1` on both new cases.

- [ ] **Step 3: The implementation**

`routes.tsx`: the `/inv/$inv/items/new` route's `validateSearch` is untouched — **the draft travels in the router's `state`, not in the search string** (Decided question 4). A draft is prose; a URL carrying it would be unreadable, would be in the history, and would be in every log the browser keeps. `state` is in memory and goes when the tab does.

`NewPage.tsx`: read it once, on mount, into the same place `useDraftFromPhoto`'s answer goes:

```tsx
  const handed = useRouterState({ select: (s) => s.location.state as { draft?: AiDraft } | undefined })
  const [applied, setApplied] = useState(false)
  useEffect(() => {
    const d = handed?.draft
    // Once. `applied` and not a ref, because a second apply after the person has edited would
    // put the model's words back over theirs -- and `state` survives a re-render.
    if (d !== undefined && !applied) {
      setApplied(true)
      setState((s) => applyDraft(s, d))
    }
  }, [handed, applied])
```

`applyDraft` is the function `useDraftFromPhoto`'s `onSuccess` already calls, so the marks, the property rules and the tag acceptance are identical — there is exactly one way a draft reaches this form.

The automatic draft is not triggered on arrival: `runDraft` is called only from `ImagePicker`'s `onPicked` and from the AI action, and neither fires on a mount. The test asserts it, because a form that redrafted a handed draft would spend a second action for a worse copy of the one it already has.

- [ ] **Step 4: Watch it pass**

```bash
git push
w0-build feat/ui-find-by-photo 'cd ui/web && npm ci && npm run test -- src/ai src/routes/items src/routes/lookup; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 5: The mutation (MF9, MUST-RUN)**

**Not a `perl` one-liner**, because the one that reads well (`onClick={() => draftAgain.mutate(image)}`) does not compile and would fail the run for the wrong reason. It is a two-line edit, applied by hand, that compiles and changes only behaviour: add `const draftAgain = useDraftFromPhoto(inv)` beside the find mutation (the hook is already exported from `./useAi`), and change the create button's handler to `onClick={() => { draftAgain.mutate(photo!); onCreate(answer.draft) }}` — so the hand-off still happens and a second provider call happens with it. That is the realistic defect: nobody deletes the hand-off, somebody adds a "refresh the draft" call beside it.

```bash
git push -f
w0-build feat/ui-find-by-photo 'cd ui/web && npm ci && npm run test -- src/ai/FindByPhoto.test.tsx; echo "EXIT=$?"'
```

Expected `EXIT=1` on `creating from the photo makes no second AI call`, at `expect(draftCalls).toBe(0)` — received `1`.

**Why nothing else keeps that assertion true.** The `onCreate` spy assertion in the same test would still pass if the component called `onCreate` *as well*, which is why the call COUNT on the draft endpoint is the assertion and not the navigation. No other test in the suite installs a handler for `POST …/ai/draft` while rendering `FindByPhoto`, so an extra call is silent everywhere else; and the counter beside the action reads from `GET /me/ai`, which MSW answers from a fixture, so a spent action would not show there either.

Revert and push.

- [ ] **Step 6: Commit**

```bash
git add ui/web/src/ai/FindByPhoto.tsx ui/web/src/ai/FindByPhoto.test.tsx \
        ui/web/src/routes/items/NewPage.tsx ui/web/src/routes/items/NewPage.test.tsx
git commit -m "feat(ui): create it from this photo — the draft is handed over, not asked for twice"
```

---

## Task 22: PR F3 — the whole gate, the must-run mutation, the merge

- [ ] **Step 1: The web gate**

```bash
git push
w0-build feat/ui-find-by-photo 'cd ui/web && npm ci && npm run lint && npm run typecheck && npm run test && npm run build; echo "EXIT=$?"'
```

Expected `EXIT=0`. Prettier comes back through `w0-fmt` as `style(ui): prettier`.

- [ ] **Step 2: The must-run mutation, batched**

`scripts/mut-ui-find.sh` on the branch with MF9 and MF10, in Task 3's shape. Two `RED (good)` lines, `EXIT=0`.

- [ ] **Step 3: Open the PR, watch, check the scope, merge**

```bash
gh pr create --base main --head feat/ui-find-by-photo \
  --title "feat(ui): find by photo — AI photo on Look up, and the way forward in every state" \
  --body "<the 14 wording entries; the three states; MF9 and MF10 RED; not run: the findState
           and copy mutations, named; 'the route answers 501 until API PR F2 merges, and that
           is worded as No match this time'>"
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
gh pr merge --squash <url>
cd ~/Sync/code/taldro && git worktree remove .claude/worktrees/ui-find && git branch -D feat/ui-find-by-photo
```

Only `ui/web/` paths and `scripts/mut-ui-find.sh`. **No `api/`, no `app/`, and not `ui/web/src/api/schema.d.ts`** — that file belongs to PR F1 and a diff touching it here means the lane regenerated something it should not have.

---

## Task 23: Android — the copy mapping, the capability, the repository and the view model

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/repo/FindRepository.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/vm/FindViewModel.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ai/FindStateTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/FindViewModelTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyMappingTest.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/net/ServerCapabilities.kt`
- Branch: `feat/app-find-by-photo` (from the sha PR F1 merged at)

**Interfaces:**

```kotlin
object AiCopy {
    const val FIND_OPTION / FIND_HINT / FIND_TITLE / FIND_WORKING / FIND_NOT_IT / FIND_MAYBE
    const val FIND_LIST_LABEL / FIND_NONE_TITLE / FIND_CREATE / FIND_AGAIN / FIND_FAILED / FIND_WORDS_NOTE: String
    fun findSure(name: String): String
    fun findNoneBody(name: String): String
    fun noticeForFind(error: TaldroError): String
}

sealed interface FindState {
    data class Sure(val best: FindCandidate, val others: List<FindCandidate>, val heading: String) : FindState
    data class Maybe(val candidates: List<FindCandidate>, val heading: String, val note: String?) : FindState
    data class None(val heading: String, val body: String) : FindState
}
fun findState(answer: FindAnswer): FindState

class FindRepository(private val client: TaldroClient) {
    suspend fun find(inventoryId: String, image: ImageWrite): ApiResult<FindAnswer>
}

class FindViewModel(...) {
    val state: StateFlow<FindUiState>
    fun findFrom(image: ImageWrite)
    fun createFromPhoto()      // hands the draft on; makes NO request
    fun tryAnother()
}
```

- [ ] **Step 1: Cut the branch and check the generated client is on `main`**

```bash
cd ~/Sync/code/taldro && git fetch origin main
git show origin/main:app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/models/FindAnswer.kt | head -5
git worktree add .claude/worktrees/app-find -b feat/app-find-by-photo origin/main
```

- [ ] **Step 2: The failing tests**

`FindStateTest.kt` mirrors `ui/web/src/ai/findState.test.ts` case for case — the sure case with its others, the single unsure candidate that is a maybe and not a claim, the `words` note, the named `none` body, and the list-over-flag rule — asserting `AiCopy.findSure("Bohrmaschine")` and the rest by their constants.

`FindViewModelTest.kt`:

```kotlin
    /**
     * MF11, MUST-RUN. The draft came back WITH the answer, so the hand-off is an object and not
     * a second request. A second provider call here would double the cost of every find that
     * ends in a create, which is the flow this feature exists for.
     * Mutation: `createFromPhoto` calls the draft endpoint -> `fake.draftCalls` reaches 1.
     */
    @Test
    fun creating_from_the_photo_makes_no_second_ai_call() = runTest {
        val fake = FakeTaldroClient().apply { findAnswer = answer(candidates = emptyList(), draftName = "Espressomaschine") }
        val vm = FindViewModel(FindRepository(fake), INV)
        vm.findFrom(image())
        advanceUntilIdle()
        assertEquals(1, fake.findCalls)

        var handed: AiDraft? = null
        vm.onCreate = { handed = it }
        vm.createFromPhoto()
        advanceUntilIdle()

        assertEquals(1, fake.findCalls)
        assertEquals(0, fake.draftCalls)
        assertEquals("Espressomaschine", handed?.name)
    }

    /** One call per press, and never a retry: a retry is somebody's AI action. */
    @Test
    fun a_find_is_never_retried_on_its_own() = runTest {
        val fake = FakeTaldroClient().apply { findFailure = TaldroError.BadGateway("ai_provider") }
        val vm = FindViewModel(FindRepository(fake), INV)
        vm.findFrom(image())
        advanceUntilIdle()
        assertEquals(1, fake.findCalls)
        assertEquals(AiCopy.FIND_FAILED, vm.state.value.notice)
    }

    /** Every refusal the two clients share, through the path they share. */
    @Test
    fun a_plan_refusal_is_worded_by_the_plan() = runTest {
        val fake = FakeTaldroClient().apply { findFailure = TaldroError.Forbidden(reason = "plan_no_ai") }
        val vm = FindViewModel(FindRepository(fake), INV)
        vm.findFrom(image())
        advanceUntilIdle()
        assertEquals(PlanCopy.planRefusalLine(TaldroError.Forbidden(reason = "plan_no_ai"), PlanContext.AI), vm.state.value.notice)
    }
```

Append the fourteen find entries to `AiCopyMappingTest.kt` as `assertEquals("<web string>", AiCopy.<CONST>)`, the web's strings verbatim, plus `"find.option" to "AI photo"` in the `AI_SPENDING_CONTROLS` expected map (which becomes five entries, as the web's did in Task 19).

- [ ] **Step 3: Watch it fail**

```bash
git push -u origin feat/app-find-by-photo
w0-build feat/app-find-by-photo 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ai.*" --tests "com.taldro.app.vm.FindViewModelTest"; echo "EXIT=$?"'
```

Expected `EXIT=1`: unresolved references to the fourteen constants, `findState`, `FindRepository` and `FindViewModel`.

- [ ] **Step 4: The implementation**

`AiCopy.kt` gains the fourteen entries with the web's own doc sentences, plus:

```kotlin
    /** The find's line. The same two answerable refusals a draft has, and its own fall-through. */
    fun noticeForFind(error: TaldroError): String =
        PlanCopy.planRefusalLine(error, PlanContext.AI)
            ?: when {
                error is TaldroError.Forbidden && error.reason == REASON_ALLOWANCE_USED -> EXHAUSTED
                error is TaldroError.Forbidden && error.reason == REASON_EMAIL_UNVERIFIED -> UNVERIFIED
                else -> FIND_FAILED
            }
```

`ServerCapabilities.kt` gains `val aiFind: Boolean`, read from `server.ai.find`, defaulting to **false** when the field is absent — an older server has no such route and a client that guessed `true` would draw a button that 404s.

`findState` is the web's `findState`, branch for branch, in `app/shared/src/commonMain/kotlin/com/taldro/app/ai/FindState.kt`.

`FindRepository.find` is one call through the generated `AiApi`, with no retry and no cache. `FindViewModel` holds `FindUiState(photo, working, answer, notice)`, exposes `findFrom`, `createFromPhoto` (which invokes `onCreate` with `answer.draft` and **makes no request**) and `tryAnother`.

- [ ] **Step 5: Watch it pass**

```bash
git push
w0-build feat/app-find-by-photo 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ai.*" --tests "com.taldro.app.vm.FindViewModelTest"; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 6: The mutation (MF11, MUST-RUN)**

**Not a `perl` one-liner**, for the reason the web's twin gives: a body calling a `repo.draft` that does not exist fails to compile, and a mutation that fails the build is not a mutation. It is a two-line edit by hand that compiles and changes only behaviour: give `FindRepository` a one-line `suspend fun draft(inventoryId, image) = client.aiDraft(...)` passthrough, and make `createFromPhoto` launch it **before** invoking `onCreate` — so the hand-off still happens and a second provider call happens with it. Both lines are reverted together.

```bash
git push -f
w0-build feat/app-find-by-photo 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.FindViewModelTest"; echo "EXIT=$?"'
```

Expected `EXIT=1` on `creating_from_the_photo_makes_no_second_ai_call`, at `assertEquals(0, fake.draftCalls)`.

**Why nothing else keeps that assertion true.** `handed` would be null too, and that assertion is in the same test — but it would ALSO be null if the view model simply did nothing, which is a different defect; the draft-call count is what distinguishes "did nothing" from "paid twice". No other test in the module counts `draftCalls` while exercising `FindViewModel`, and the fake client answers the draft endpoint successfully, so nothing fails on an error path either.

Revert and push.

- [ ] **Step 7: Format and commit**

```bash
w0-fmt feat/app-find-by-photo <the six paths> | git apply
git add app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ai/FindState.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/repo/FindRepository.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/vm/FindViewModel.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/net/ServerCapabilities.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ai/FindStateTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyMappingTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/vm/FindViewModelTest.kt
git commit -m "feat(app): the find-by-photo wording, states, call and view model"
```

---

## Task 24: Android — **AI photo** in the lookup panel, and the three states

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/FindPanel.kt`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/FindPanelTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/LookupPanel.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/LookupPanelTest.kt`
- Branch: `feat/app-find-by-photo` (continues Task 23)

**Interfaces:** `Tags.FIND_OPTION = "find.option"`, `FIND_ROOT`, `FIND_SHUTTER`, `FIND_PREVIEW`, `FIND_HEADING`, `FIND_LIST`, `fun findRow(i: Int) = "find.row.$i"`, `FIND_NOT_IT`, `FIND_CREATE`, `FIND_AGAIN`, `FIND_NOTICE`, `FIND_NOTICE_CODE`.

- [ ] **Step 1: The failing test**

`FindPanelTest.kt` composes `FindPanel` from fixed `FindUiState` — no view model, no server — and asserts the same five things the web asserts: the named sure heading with the others behind `FIND_NOT_IT`; the list with `FIND_LIST_LABEL` when unsure; the named body when nothing is near; **Create it from this photo** present in all three states and absent for a viewer; and the notice's code node for a refusal.

Append to `LookupPanelTest.kt`:

```kotlin
    /**
     * Mutation (MF12): compose the option without `caps.aiFind` -> this fails, and a server with
     * no provider shows a control whose only possible answer is a 503 (or a 404 on an older one).
     */
    @Test
    fun offers_no_ai_photo_on_a_server_without_it() {
        rule.setContent { LookupPanelForTest(aiFind = false) }
        rule.onNodeWithTag(Tags.FIND_OPTION).assertDoesNotExist()
    }

    @Test
    fun offers_ai_photo_beside_the_field_when_the_server_has_it() {
        rule.setContent { LookupPanelForTest(aiFind = true) }
        rule.onNodeWithTag(Tags.FIND_OPTION).assertIsDisplayed().assertTextContains(AiCopy.FIND_OPTION)
    }
```

- [ ] **Step 2: Watch it fail**

```bash
git push
w0-build feat/app-find-by-photo 'cd app && ./gradlew --no-daemon :androidApp:compileDebugAndroidTestKotlin; echo "EXIT=$?"'
```

Expected `EXIT=1`: `Unresolved reference: FindPanel`, `Unresolved reference: FIND_OPTION`.

- [ ] **Step 3: The implementation**

`LookupPanel.kt` gains, beneath the **Look up** button and its field, an `OutlinedButton` tagged `Tags.FIND_OPTION` carrying `AiCopy.FIND_OPTION`, with `AiCopy.FIND_HINT` beneath it, composed only when `caps.aiFind`. Pressing it opens `FindPanel` as an in-composition overlay of the lookup panel (Decided question 2) — the same shape `LookupPanel` itself is of Home, with the same `BackHandler`, the same scrim and the same `ScanContext.dirty` discipline, because a camera over a lookup must not let a queued NFC scan land underneath it.

`FindPanel.kt` composes: the camera capture `DraftScreen` already uses (`CameraPanel` + `ImageCompress`, Decided question 5), then `DraftAiBlock` from Task 7 with `AiCopy.FIND_OPTION`, then the state from `findState` — the sure heading and one row with the others behind an expandable `FIND_NOT_IT`; the named list; or the empty panel — then **Create it from this photo** (composed only when the caller may write) and **Try another photo**.

The row is `ResolveSheet`'s own item row (Decided question 3), extracted into a shared composable and used from both, so there is one row and not two.

- [ ] **Step 4: Compile the instrumented tests**

```bash
git push
w0-build feat/app-find-by-photo 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ui.TagsTest" :androidApp:compileDebugAndroidTestKotlin; echo "EXIT=$?"'
```

Expected `EXIT=0`. They **run** in Task 25's one emulator run.

- [ ] **Step 5: Format and commit**

```bash
w0-fmt feat/app-find-by-photo app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/FindPanel.kt \
       app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/LookupPanel.kt \
       app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt | git apply
git add app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/FindPanel.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/LookupPanel.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt \
        app/androidApp/src/androidTest/kotlin/com/taldro/app/android/FindPanelTest.kt \
        app/androidApp/src/androidTest/kotlin/com/taldro/app/android/LookupPanelTest.kt
git commit -m "feat(app): AI photo in the lookup panel, and the three states"
```

---

## Task 25: Android — the hand-off to the draft screen, and PR F4's gate and merge

**Files:**
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/vm/FindViewModel.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Routes.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/DraftScreen.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/FindViewModelTest.kt`
- Branch: `feat/app-find-by-photo` (continues Task 24)

- [ ] **Step 1: The failing test**

Append to `FindViewModelTest.kt`:

```kotlin
    /**
     * The draft screen opens with the draft ALREADY applied and does not draft again, even
     * though a photo is present and the automatic switch is on. `applyDraft` is the function
     * the draft screen's own success path calls, so the marks, the property rules and the tag
     * acceptance are identical: there is exactly one way a draft reaches that form.
     * Mutation: the draft screen re-runs `draftNow` on arrival with a handed draft -> the
     * `draftCalls` assertion fails.
     */
    @Test
    fun the_draft_screen_opens_prefilled_and_drafts_nothing_on_arrival() = runTest {
        val fake = FakeTaldroClient().apply { findAnswer = answer(draftName = "Espressomaschine") }
        val nav = RecordingNavigator()
        val vm = FindViewModel(FindRepository(fake), INV, navigator = nav)
        vm.findFrom(image())
        advanceUntilIdle()
        vm.createFromPhoto()
        advanceUntilIdle()

        val route = nav.last as Routes.Draft
        assertEquals("Espressomaschine", route.seedDraft?.name)
        assertEquals(0, fake.draftCalls)
    }
```

- [ ] **Step 2: Watch it fail, implement, watch it pass**

`Routes.Draft` gains `seedDraft: AiDraft?` — a **seed and not a binding**, the treatment `Routes.kt:103` already gives `threadId`: the draft screen reads it once on first composition into `applyDraft` and never again, so a rotation does not put the model's words back over the person's edits. The route's argument is held in memory by the navigator and is not serialised into a deep link; a draft is prose and belongs in no URL.

```bash
git push
w0-build feat/app-find-by-photo 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.FindViewModelTest"; echo "EXIT=$?"'
```

- [ ] **Step 3: The app gate**

```bash
w0-build feat/app-find-by-photo 'mise run app:check && mise run app:client:check && cd app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 4: The must-run mutations and the one emulator run, in one call**

`scripts/mut-app-find.sh` on the branch applies MF11 (a unit test) and MF12 (an instrumented test), records RED for each and reverts; the instrumented half runs inside the same emulator boot as the flows below.

```bash
git push
w0-build feat/app-find-by-photo 'bash scripts/mut-app-find.sh && cd app && ./gradlew --no-daemon :androidApp:connectedDebugAndroidTest --tests "*FindPanelTest*" --tests "*LookupPanelTest*" && cd .. && app/e2e/run.sh --flows 06,07,22; echo "EXIT=$?"'
```

Expected: two `RED (good)` lines and `EXIT=0`. Flows 06 and 07 are the lookup flows this PR's panel sits inside; 22 is the draft screen, which Task 25 gives a new entry point. **The new flow 24 is NOT run here** — it needs API PR F2 on staging, and it belongs to PR F5.

- [ ] **Step 5: Open the PR, watch, check the scope, merge**

```bash
gh pr create --base main --head feat/app-find-by-photo \
  --title "feat(app): find by photo — AI photo in Look up, and the way forward in every state" \
  --body "<the mapping test's 14 entries; the three states; MF11 and MF12 RED; flows 06,07,22
           green; not run: the FindState mutations, named; 'the route answers 501 until API PR F2
           merges, worded as No match this time'>"
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
gh pr merge --squash <url>
cd ~/Sync/code/taldro && git worktree remove .claude/worktrees/app-find && git branch -D feat/app-find-by-photo
```

Only `app/` paths and `scripts/mut-app-find.sh`. **Nothing under `app/shared/.../api/generated/`** — that belongs to PR F1.

---

## Task 26: Captures, light and dark, on both clients, and the parity rows

**Files:**
- Create: `ui/web/scripts/find-screenshots.mjs`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/FindShotsTest.kt`, `docs/superpowers/specs/web-parity-shots/find-by-photo.md`, 24 PNGs
- Modify: `docs/superpowers/specs/web-parity-checklist.md`
- Branch: `docs/find-by-photo-captures` (from `origin/main`, after PRs F2, F3 and F4 merged)

- [ ] **Step 0: Cut the branch**

```bash
cd ~/Sync/code/taldro && git fetch origin main
git worktree add .claude/worktrees/fbp-captures -b docs/find-by-photo-captures origin/main
git -C .claude/worktrees/fbp-captures log origin/main --oneline -3    # PRs F2, F3 and F4 must be in
```

**The six surfaces**, captured on both clients in both schemes — `FP01`…`FP06`, `<row>-<platform>-<scheme>.png` in `docs/superpowers/specs/web-parity-shots/`, which is the naming `web-parity-checklist.md` fixes:

| Row | Surface |
|---|---|
| FP01 | Look up with the **AI photo** option and its hint |
| FP02 | The find working: the photo, the action saying `FIND_WORKING` |
| FP03 | **Looks like: Bohrmaschine**, the row, and **Not it?** closed |
| FP04 | **Could be one of these**, two rows, the list named |
| FP05 | **Nothing you have matches**, the named body, **Create it from this photo** |
| FP06 | A refusal: the plan's own sentence where the action is |

- [ ] **Step 1: The web captures**

`find-screenshots.mjs`, in the shape of `ai-ask-screenshots.mjs`: the production bundle, the API stubbed by route interception, `PLAYWRIGHT_MODULE` / `PW`, both schemes, no server and no AI key.

```bash
git push -u origin docs/find-by-photo-captures
w0-build docs/find-by-photo-captures 'cd ui/web && npm ci && npm run build && PW=1 node scripts/find-screenshots.mjs; echo "EXIT=$?"'
```

- [ ] **Step 2: The Android captures**

`FindShotsTest` composes `FindPanel` and the lookup panel's option from fixed state under `TaldroTheme(darkTheme = …)` — no view model, no server, no provider — exactly as `AskShotsTest` does.

```bash
w0-build docs/find-by-photo-captures 'cd app && ./gradlew --no-daemon :androidApp:connectedDebugAndroidTest --tests "*FindShotsTest*"; echo "EXIT=$?"'
```

- [ ] **Step 3: Bring the 24 PNGs back through stdout**

```bash
w0-build docs/find-by-photo-captures 'for f in <the 24 paths>; do echo "== $f"; base64 -w0 "$f"; echo; done; echo "EXIT=$?"'
```

Decode locally into the worktree. **Never copy a tree back from the build host.**

- [ ] **Step 4: The parity rows**

A new section in `docs/superpowers/specs/web-parity-checklist.md` — *Find by photo — `FindPanel.kt` ↔ `ui/web/src/ai/FindByPhoto.tsx`* — with one row per difference, in the table's own format (Android, Web, Difference, Fix, Task). Where the two are identical the row says `=` and stays, because a later edit to either side has to be noticed. Expected `intentional:` rows: the web has no camera permission dialog and no in-composition overlay; Android has no URL to carry a hand-off and uses a route seed instead.

`find-by-photo.md` beside the PNGs says what each of the six shows, in one line each.

- [ ] **Step 5: Commit**

```bash
git add docs/superpowers/specs/web-parity-shots/FP0{1,2,3,4,5,6}-{web,android}-{light,dark}.png \
        docs/superpowers/specs/web-parity-shots/find-by-photo.md \
        docs/superpowers/specs/web-parity-checklist.md \
        ui/web/scripts/find-screenshots.mjs \
        app/androidApp/src/androidTest/kotlin/com/taldro/app/android/FindShotsTest.kt
git commit -m "docs: find-by-photo captures and parity rows"
```

---

## Task 27: The opt-in e2e flow, and the web's real-browser pass

**Files:**
- Create: `app/e2e/flows/24-find-by-photo.yaml`
- Modify: `app/e2e/run.sh`, `app/e2e/lib.ios.sh`, `ui/web/scripts/csp-smoke.mjs`
- Branch: `docs/find-by-photo-captures` (continues Task 26)

- [ ] **Step 1: The flow**

`24-find-by-photo.yaml`, with flow 22's header and flow 22's rules (Decided question 16): Android only; it calls a real provider and costs about a cent; it signs in through `subflows/sign-in-owner.yaml` because that account is exempt from the taste and the daily cap; it asserts **structure and never wording**.

```yaml
appId: ${APP_ID}
# THIS FLOW CALLS A REAL AI PROVIDER (see 22-photo-draft.yaml for the whole argument). Android
# only: an iOS simulator has no camera.
#
# IT ASSERTS STRUCTURE AND NEVER WORDING. What comes back is a model's words about whatever the
# emulator's camera is pointed at, and the inventory it is matched against is a fresh e2e one, so
# neither the drafted name nor which state the answer lands in can be asserted. What it asserts:
#   - one of the two answer states appeared -- a candidate row OR the "nothing matches" panel --
#     which is the assertion that the route answered at all;
#   - the photograph is still on screen whatever the answer was;
#   - **Create it from this photo** reaches the draft screen with a NAME already in it
#     (`draft.markName` is composed only for a non-empty drafted name), which is the assertion
#     that the draft travelled with the answer and was not asked for a second time.
env:
  FORCE_NO_INDEX: "false"
---
- runFlow: subflows/sign-in-owner.yaml
- tapOn: { id: "home.lookup" }
- extendedWaitUntil: { visible: { id: "find.option" }, timeout: 10000 }
- tapOn: { id: "find.option" }
- runFlow:
    when: { visible: { id: "com.android.permissioncontroller:id/permission_allow_foreground_only_button" } }
    commands: [ { tapOn: { id: "com.android.permissioncontroller:id/permission_allow_foreground_only_button" } } ]
- extendedWaitUntil: { visible: { id: "find.shutter" }, timeout: 20000 }
- tapOn: { id: "find.shutter" }
# 90 s: TALDRO_AI_TIMEOUT is 25 s, plus the emulator's own compression and a hierarchy dump
# under load -- the same budget flow 22 arrived at.
- extendedWaitUntil:
    visible: { id: "find.heading" }
    timeout: 90000
- assertVisible: { id: "find.preview" }
- takeScreenshot: app/e2e/out/${RUN_ID}/find-answered
- tapOn: { id: "find.create" }
- extendedWaitUntil: { visible: { id: "draft.root" }, timeout: 20000 }
- extendedWaitUntil: { visible: { id: "draft.markName" }, timeout: 20000 }
- takeScreenshot: app/e2e/out/${RUN_ID}/find-handed-off
- back
```

`find.heading` is composed in all three states (it is the state's own heading), which is why it and not a candidate row is what the flow waits for.

- [ ] **Step 2: The opt-in**

`run.sh`: `24` joins `21,22` everywhere the owner-credential gate names them — the default-selection exclusion, the one loud line, and the explicit-`--flows` failure. `lib.ios.sh`: `24` joins `IOS_SKIP_FLOWS`. Both changes are one list entry each and the PR body quotes the two diffs.

- [ ] **Step 3: The web's real browser, under the real CSP (MF13, MUST-RUN)**

jsdom enforces no policy, so a green suite says nothing about whether this surface mounts and posts an image under the proxy's own headers. `csp-smoke.mjs` gains a find pass, in the shape #225 established for the mail pages: sign in, open `/inv/{inv}/lookup`, press **AI photo**, attach a fixture image, let a stubbed route answer, and then assert **no console CSP violation** and **nothing of the photograph in page storage**:

```js
// The photograph is a person's own picture of their own home. It goes to the provider in one
// request body and must reach no storage this browser keeps: `localStorage`, `sessionStorage`
// and IndexedDB all survive the tab, and the app's bearer already lives only in the proxy's
// sealed cookie for exactly this reason.
// Mutation (MF13): write the data URL to sessionStorage and rebuild -> `the photograph reached
// page storage` fails.
const leaked = await page.evaluate(() => {
  const all = [localStorage, sessionStorage].flatMap((s) => Object.keys(s).map((k) => s.getItem(k) ?? ''))
  return all.some((v) => v.includes('data:image') || v.length > 4096)
})
assert(!leaked, 'the photograph reached page storage')
```

```bash
git push
w0-build docs/find-by-photo-captures 'cd ui/web && npm ci && npm run build && PW=1 node scripts/csp-smoke.mjs; echo "EXIT=$?"'
```

Expected `EXIT=0`.

- [ ] **Step 4: Commit**

```bash
git add app/e2e/flows/24-find-by-photo.yaml app/e2e/run.sh app/e2e/lib.ios.sh ui/web/scripts/csp-smoke.mjs
git commit -m "test(app): the opt-in find-by-photo flow, and the web's CSP pass"
```

---

## Task 28: PR F5 — the whole gate, the emulator, the adversary's scope, the merge

- [ ] **Step 1: The three gates**

```bash
git push
w0-build docs/find-by-photo-captures 'cd ui/web && npm ci && npm run lint && npm run typecheck && npm run test && npm run build; echo "EXIT=$?"'
w0-build docs/find-by-photo-captures 'mise run app:check && mise run app:client:check && cd app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64; echo "EXIT=$?"'
w0-build docs/find-by-photo-captures 'mise run api:lint && mise run api:openapi:check; echo "EXIT=$?"'
```

All three `EXIT=0`. The API gate is run although this PR changes no Rust: `api/openapi.json` must still be fresh after three merged PRs touched the tree.

- [ ] **Step 2: The one emulator run**

```bash
w0-build docs/find-by-photo-captures 'app/e2e/run.sh --flows 24,22; echo "EXIT=$?"'
```

Expected `EXIT=0`, with the two screenshots in the run's output directory. This needs API PR F2 **deployed to staging** — check `GET https://staging.api.taldro.com/api/v1/server` reports `"find":true` and a `sha-*` at or after F2's merge before starting. If `.env.e2e` carries no owner credentials the run refuses `--flows 24` loudly; that is the designed behaviour and the PR body quotes the line.

Budget: two provider calls, about 0.02 USD, against the staging owner, which is exempt from the taste and the daily cap.

- [ ] **Step 3: The must-run mutation (MF13), batched**

`scripts/mut-fbp-captures.sh` on the branch: apply the `sessionStorage` write, `npm run build`, run `csp-smoke.mjs`, record RED, revert, rebuild. One `RED (good)` line.

- [ ] **Step 4: The parity and ban checks**

```bash
# Every user-visible string of this work is in the one table and nowhere else.
w0-build docs/find-by-photo-captures 'cd ui/web && ! grep -rn "AI photo\|Found with AI\|Could be one of these\|Nothing you have matches\|Create it from this photo" src --include=*.tsx | grep -v "copy.ts"; echo "EXIT=$?"'
w0-build docs/find-by-photo-captures 'cd app && ! grep -rn "\"AI photo\"\|\"Found with AI\"\|\"Could be one of these\"" shared/src/commonMain --include=*.kt | grep -v AiCopy.kt; echo "EXIT=$?"'
# No configuration was added anywhere.
git diff origin/main --name-only | grep -c "^deploy/"     # must print 0
git log origin/main..HEAD --oneline -- deploy             # must print nothing
```

- [ ] **Step 5: The adversary's scope, for the coordinator**

This task does **not** dispatch it (Global Constraints). It writes the scope into the PR body and the final message, so the coordinator can dispatch one adversary against `main` after this merges:

- **Money.** Is an AI action counted for every provider call this route makes, under `kind = 'find'`, for every outcome — including a client that hangs up mid-call (`abandoned`), a body that is not a draft (`unparsed`), and a name-less draft? Is there any path that both dials the provider and returns without a settled row? Does **Create it from this photo** ever make a second provider call, on either client, including after a rotation, a back-navigation or a double press?
- **Privacy.** Does the photograph reach any table, any file, any log line, any metric label, any error body, or any page storage on either client? Does a failure path echo the provider's prose? Does the `ai_usage` row carry anything of the image or of the draft?
- **Isolation.** Can a candidate ever be an item of an inventory the caller is not a member of — through `meaning_scored`, through `hydrate`, through a misfiled `item_embeddings` row, through a trashed item, or through the word fallback? Can the route be used to learn that an inventory exists?
- **Cross-feature questions the adversary should carry**, because they cross a boundary this plan's own tests do not:
  1. **`find` × the plan allowance.** PR 7 of the plans API plan (`plan::charge`) shipped after this plan was written. Does a `find` reservation take the same lock, the same period and the same seat check a `draft` does, and can two concurrent finds both see the last action free?
  2. **`find` × the taste.** `taste_remaining` on `GET /me/ai` counts rows with no `outcome` filter; a `find` row is a new `kind` in that count. Does the counter both clients show still agree with what the next call will do?
  3. **`find` × import.** A large import enqueues an embedding refresh per item. Can a find during an import answer from a half-written `item_embeddings` table with a stale `model`, and is that a wrong answer or merely a thin one?
  4. **`find` × the item limit.** MF8 asserts the guard does not gate this route. Is there any other route table, extractor or middleware that gates it by accident?

- [ ] **Step 6: Open the PR, watch, check the scope, merge**

```bash
gh pr create --base main --head docs/find-by-photo-captures \
  --title "docs: find-by-photo captures, parity rows, the opt-in e2e flow and the CSP pass" \
  --body "<the 24 captures; the parity section; flow 24's opt-in; MF13 RED; the emulator run;
           the ban greps; the adversary's scope above>"
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
gh pr diff <n> --name-only
gh pr merge --squash <url>
cd ~/Sync/code/taldro && git worktree remove .claude/worktrees/fbp-captures && git branch -D docs/find-by-photo-captures
```

Only `docs/superpowers/specs/web-parity-*`, `ui/web/scripts/`, `app/androidApp/src/androidTest/.../FindShotsTest.kt`, `app/e2e/` and `scripts/mut-fbp-captures.sh`. **No `api/src/`, no `ui/web/src/`, no `app/shared/src/commonMain/`.**

- [ ] **Step 7: The PR checklist, for every PR of this plan**

Before any `gh pr merge --squash` in this plan, all of these are true and the PR body says so:

- [ ] the gate ran on the build host on the **pushed sha** (the `w0-build: <ref> = <sha>` line matches) and printed `EXIT=0`, unpiped;
- [ ] every must-run mutation for this PR printed `RED (good)`, in one batched call, and every mutation not run is listed by name with its test;
- [ ] `gh pr diff <n> --name-only` lists only the paths this PR's tasks name;
- [ ] every commit staged explicit paths — no `git add -A`, no `git add .`, no `git commit -a`;
- [ ] nothing under `deploy/` changed and no environment variable was added;
- [ ] every user-visible string is in `ui/web/src/ai/copy.ts` and mapped in `AiCopy.kt`, and the ban greps found nothing inline;
- [ ] the emulator ran once for this PR, for the flows named, or the PR says why it ran none;
- [ ] `gh pr checks <url> --watch --fail-fast` ran in the **foreground** and printed `EXIT=0`;
- [ ] the PR body names the issue (#342) and links this plan.

---

## Find by photo — Android ↔ the web's table

Every Android string in this plan maps onto an id of Decided question 1 and Android writes none of its own. `AiCopyMappingTest.kt` asserts the mapping; this table is what a reviewer reads.

| id | `ui/web/src/ai/copy.ts` | `AiCopy.kt` | Where it is composed (web ↔ Android) |
|---|---|---|---|
| `find.option` | `FIND_OPTION` | `FIND_OPTION` | `LookupView.tsx` ↔ `LookupPanel.kt` |
| `find.hint` | `FIND_HINT` | `FIND_HINT` | `LookupView.tsx` ↔ `LookupPanel.kt` |
| `find.title` | `FIND_TITLE` | `FIND_TITLE` | `FindByPhoto.tsx` ↔ `FindPanel.kt` |
| `find.working` | `FIND_WORKING` | `FIND_WORKING` | `AiAction.tsx` ↔ `DraftAiBlock` |
| `find.sure` | `findSure(name)` | `findSure(name)` | `FindByPhoto.tsx` ↔ `FindPanel.kt` |
| `find.not_it` | `FIND_NOT_IT` | `FIND_NOT_IT` | `FindByPhoto.tsx` ↔ `FindPanel.kt` |
| `find.maybe` | `FIND_MAYBE` | `FIND_MAYBE` | `FindByPhoto.tsx` ↔ `FindPanel.kt` |
| `find.list_label` | `FIND_LIST_LABEL` | `FIND_LIST_LABEL` | the list's accessible name, both |
| `find.none_title` | `FIND_NONE_TITLE` | `FIND_NONE_TITLE` | `EmptyState` ↔ the empty panel |
| `find.none_body` | `findNoneBody(name)` | `findNoneBody(name)` | the same |
| `find.create` | `FIND_CREATE` | `FIND_CREATE` | every state, `canWrite` only, both |
| `find.again` | `FIND_AGAIN` | `FIND_AGAIN` | every state, both |
| `find.failed` | `FIND_FAILED` | `FIND_FAILED` | `findFailureLine` ↔ `noticeForFind` |
| `find.words_note` | `FIND_WORDS_NOTE` | `FIND_WORDS_NOTE` | the `maybe` state, `matched === 'words'` |
| `draft.action` | `DRAFT_ACTION` | `ACTION` | `AiAction.tsx` ↔ `DraftAiBlock` |
| `draft.switch` | `AUTO_DRAFT_LABEL` | `SWITCH` | `AiSettings.tsx` ↔ `SettingsScreen.kt` |
| `draft.clear` | `draftedClear(field)` | `draftedClear(field)` | `DraftedChip.tsx` ↔ `DraftedChip.kt` |
| `ask.entry` | `ASK_NAV` | `ASK_NAV` | `AppShell.tsx` ↔ the hub entry |
| `ask.heading` | `ASK_HEADING` | `ASK_HEADING` | `AskPage.tsx` ↔ `AskScreen.kt` |
| `ask.send` | `ASK_SEND` | `ASK_SEND` | `AskPage.tsx` ↔ `AskScreen.kt` |
| `newitem.photo` | `SECTION_PHOTO` | `SECTION_PHOTO` | `NewPage.tsx` ↔ `DraftScreen.kt` |
| `newitem.what` | `SECTION_WHAT` | `SECTION_WHAT` | the same |
| `newitem.where` | `SECTION_WHERE` | `SECTION_WHERE` | the same |
| `newitem.details` | `SECTION_DETAILS` | `SECTION_DETAILS` | the same |

**24 entries: 19 new, 5 changed.**

---

## Spec coverage

| Spec section | Where this plan carries it |
|---|---|
| *The flow*, the three states | Tasks 19, 20, 24; Decided questions 2, 3 |
| *The route*, the DTOs | Task 10; `api/src/ai/find.rs` |
| *What the server does, in order* | Task 16, the handler's own comment |
| *From the draft to a search term* | Task 13 |
| *Matching*, `meaning_scored` | Task 15 |
| *The `sure` rule*, the measured numbers | Task 14, and `api/tests/fixtures/find_calibration.json` |
| *Money, limits and refusals* | Tasks 16, 17; migration `0013`; Decided question 9 |
| *Privacy* | Task 16 (`find_privacy.rs`), Task 27 (MF13) |
| *Naming: call AI if it's AI* | Tasks 1, 2, 3; Decided question 1 |
| *New item*, the visual pass | Tasks 4–9; Decided questions 14, 15 |
| *Testing* | every task's test step; Tasks 26, 27 |
| *Rollout* | the PR/lane graph; Tasks 18 (staging), 28 (adversary scope) |
| *Follow-ups* | Decided question 12 and Task 13's comments record them in the code |

**Not carried by this plan, and deliberately:** image-to-image similarity, the barcode short-circuit, tags in the search term, and the `degenerate` outcome for a nameless draft. Each is in the spec's *Follow-ups* and each wants an issue of its own; the coordinator files them.
