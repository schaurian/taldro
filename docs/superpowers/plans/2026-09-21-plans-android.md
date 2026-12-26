# taldro Android — Plans and capacity: Settings → Plan, the About line, the refusals, key entry and removal, and flow 24 — Implementation Plan

> **Superseded 2026-12-22: no paid plans; open source, self-hosted only.** The plan surfaces this describes were
> removed (migration `0027_drop_paid_plans`). Kept as history.

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give the Android app everything issue #186 shows a person, with the web's words: a **Plan** group in Settings that carries the About line ("Licensed to Acme GmbH — Teams, 8 seats" or "Free, for personal use") and the way to a new **Your plan** screen; the same About line in Settings' **About** block; a plan screen that tells the truth about the status (active, in grace, lapsed, not yet valid), the seats, the items against their limit with a bar and a plain warning when over it, and the AI actions left; an **Enter a plan key** field that removes the spaces and line breaks a mail client put into the key, words every refusal by its reason, and keeps the key in no saved state, no preference, no log and no printed state; **Remove key…** behind an inline confirmation that says the plan can be pasted back and is confirmed by this app's press-and-hold; on the screens that already exist, the item-limit, seat and allowance refusals shown where the action is, in the plan's own words; the AI counters beside **Draft from photo**, **Ask** and in the Settings AI block telling what the covering plan has left; light and dark captures of every new surface; and the Maestro flow `24-plan-key`, which redeems a real key on staging, sees the About line change, sees the AI counter, meets the item limit where the create is, and removes the key again. Every string is an entry of the web plan's wording table, mapped one to one.

**Architecture:** A new package `app/shared/src/commonMain/kotlin/com/taldro/app/plan/`. `PlanCopy.kt` is **the web's wording table in Kotlin**, id for id and name for name with `ui/web/src/plan/copy.ts`: every plan string, `formatCount`, `planView`, `planRefusalLine`, `offersPlanLink`, `keyRefusalLine`, `releaseFailureLine`, `heldLine`, `keyAccepted`, pure and tested without a device. `PlanKey.kt` is the typed key: a value class whose `toString()` prints nothing of it, and `normalizeKey`. `PlanRepository.kt` holds the three calls of the contract behind a `PlanCalls` interface, so an instrumented test can drive the real screen without a server. Two new `TaldroError` variants carry what the contract added: `Conflict` (the API's first generic `409`) and `PlanRefused` (a `403 forbidden` with one of the five plan reasons and its numbers), whose `message` **is the plan's sentence** — so every surface of this app that prints `error.message` (the `ErrorBanner` on Home, Browse, Item, the draft form, the Stow panel and the resolve sheet; Trash; the photo screen; the label sheet; Settings' own banner) speaks the plan's words by construction, and a write surface added later cannot forget them. `ErrorBanner` learns the one thing a sentence cannot carry: the **See your plan** link (to `PlanRoute`, through a `LocalOpenPlan` that only the signed-in graph provides) and no **Retry** on a refusal that would only be refused again. The four surfaces whose wording depends on where the refusal happened — joining with an invite, registering with one, changing a role, and the two AI actions — ask `PlanCopy.planRefusalLine(error, context)` themselves; the import panel appends its own "Nothing was created". `PlanViewModel` owns the plan, the key being typed, the refusal line, the one result line, and the inline confirmation; `PlanScreen` (stateless) and `PlanDestination` (its stateful host) render it; `SettingsPlanBlock` is the Settings group. `AiCopy.aiCounter` is the web's `aiCounter`, and `AiRepository.allowanceHere()` asks `GET /me/ai?inventory=` so a counter inside an inventory is what pays there. No new Gradle dependency, no version change, nothing under `api/` or `ui/`.

**Tech Stack:** Kotlin 2.2.20 Multiplatform (`kotlin.time.ExperimentalTime` opted in module-wide in `app/shared/build.gradle.kts`), Compose Multiplatform (`androidx.navigation` typed routes, `androidx.lifecycle` ViewModels, `collectAsStateWithLifecycle`, `LocalSaveableStateRegistry`), Ktor 3.3.0 client with `ContentNegotiation`, `HttpTimeout`, `HttpRequestRetry` and `Logging`, kotlinx.serialization, the committed OpenAPI-generated client under `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/`, `kotlinx.datetime` 0.7 (`kotlinx.datetime.Instant` is `kotlin.time.Instant`); `kotlin.test` + `kotlinx-coroutines-test` + Ktor `MockEngine` (`FakeTaldroServer`) for `commonTest`; `androidx.compose.ui.test` with JUnit4 (`createComposeRule`) for the instrumented tests; Robolectric for `androidUnitTest`; Maestro 1.41 for the flow; ktlint + detekt (`app/config/detekt/detekt.yml`, max line length 120).

**Spec:** `docs/superpowers/specs/2026-09-18-plans-and-keys-design.md`, *Implementation plans* item **10**, and the sections it rests on: *Clients*, *API*, *Expiry and grace*, *Item limits*, *Seats*, *Allowances*, *Security notes*, *Testing* ("component tests for each plan-page state … and for the paste-and-trim; screenshots light and dark on both clients for every new surface"; the Android e2e flow). The contract is **PR 1 of `docs/superpowers/plans/2026-09-21-plans-api.md`** (Tasks 1–4) exactly as that plan specifies it; the generated Kotlin names below were read from its branch `feat/plans-contract` at `85000e95`. **The wording reference is `docs/superpowers/plans/2026-09-21-plans-web.md`, decided question 1 (95 entries, `ui/web/src/plan/copy.ts`)**, and its decided questions 2–16 and contract assumptions A1–A12 apply here unless decided question 2 below says how. Format and foundation: `docs/superpowers/plans/2026-09-18-ai-slice2-android.md` and the code on `main` it produced. Working rules: `CLAUDE.md`, *How lanes work*.

## Coordinator rulings

*(left empty for the coordinator)*

---

## Global Constraints

Every task inherits these. They are not repeated in the tasks.

- **Contract first: this lane starts only when the API plan's PR 1 is on `main`.** The Kotlin client is generated from `api/openapi.json` by `scripts/app-client.sh` (`mise run app:client`), committed by the API lane in its Task 4, and `mise run app:client:check` fails the build when it has drifted. **No task of this plan runs `mise run app:client` and no task edits a generated file.** Before Task 1 begins, every one of these must print something:

  ```bash
  git fetch origin main
  git show origin/main:app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/apis/PlanApi.kt \
    | grep -n "suspend fun getPlan\|suspend fun redeemPlan\|suspend fun releasePlan"
  git show origin/main:app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/apis/AiApi.kt \
    | grep -n "suspend fun myAi(inventory"
  git show origin/main:app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/models/MyAi.kt \
    | grep -n "planStatus\|allowance\|seat"
  git ls-tree --name-only origin/main app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/models/ \
    | grep -E "PlanDto|HeldPlanDto|PlanAiDto|AllowanceDto|AiSeatDto|SeatsDto|ItemsDto|PlanName|PlanStatus|SeatCount|BillingPeriod"
  ```

  When this plan was written (`origin/main` = `1321ac71`) they printed nothing: the contract was being built on `feat/plans-contract`. The lane waits.
- **The generated shapes this plan consumes** (read from `feat/plans-contract` at `85000e95`; where the merged generator differs, the generator is right and only `PlanRepository`, `PlanCopy` and the fixtures change):
  - `PlanApi.getPlan(): HttpResponse<PlanDto>`, `PlanApi.redeemPlan(redeemRequest: RedeemRequest): HttpResponse<PlanDto>`, `PlanApi.releasePlan(keyId: String? = null): HttpResponse<Unit>`; `RedeemRequest(key: String)`.
  - `PlanDto(held: List<HeldPlanDto>, items: ItemsDto, plan: PlanName, redeemable: Boolean, source: PlanSource, status: PlanStatus, ai: PlanAiDto? = null, expiresAt: Instant? = null, graceUntil: Instant? = null, keyId: String? = null, licensee: String? = null, seats: SeatsDto? = null, startsAt: Instant? = null)`.
  - `HeldPlanDto(expiresAt: Instant, keyId: String, licensee: String, plan: PlanName, status: PlanStatus)`; `ItemsDto(limit: Int, readOnly: Boolean, used: Long)`; `SeatsDto(counts: SeatCount, of: Int, used: Long)`; `PlanAiDto(perSeat: Int, period: BillingPeriod, periodEnd: Instant, periodStart: Instant, pooled: Boolean, granted: Long? = null, remaining: Long? = null, resetsAt: Instant? = null, rolledOver: Long? = null)`.
  - Enums: `PlanName.FREE|HOME|TEAMS|ENTERPRISE`, `PlanSource.INSTANCE|ACCOUNT|NONE`, `PlanStatus.ACTIVE|GRACE|LAPSED|NOT_YET_VALID|NONE`, `SeatCount.MEMBERS|AI_USERS`, `BillingPeriod.MONTH|YEAR`, `PlanMode.INSTANCE|ACCOUNT`.
  - `AiApi.myAi(inventory: String? = null): HttpResponse<MyAi>`; `MyAi(access: AiAccess, allowance: AllowanceDto? = null, plan: PlanName? = null, planStatus: PlanStatus? = null, seat: AiSeatDto? = null, tasteRemaining: Long? = null)`; `AllowanceDto(periodEnd: Instant, periodStart: Instant, pooled: Boolean, granted: Long? = null, remaining: Long? = null, resetsAt: Instant? = null, rolledOver: Long? = null)`; `AiSeatDto(held: Boolean, of: Int, used: Long)`.
  - `ServerInfo.plans: PlansInfo? = null` — **not read by this app** (decided question 12).
  - Errors, from the API plan's Global Constraints and the web plan's: `POST /me/plan/redeem` → `400 bad_request` `plan_key_malformed`; `403 forbidden` `plan_key_signature` | `plan_key_unknown_version` | `plan_key_not_yet_valid`; **`409 conflict`** (a new top-level code) `plan_key_claimed` | `plan_key_superseded` | `plan_instance_key`; `413 payload_too_large`; `429 rate_limited` with `details.retry_after_seconds`; `501 not_implemented` until API PR 4. `DELETE /me/plan?key_id=` → `204`; `404 not_found` for a key the caller does not hold; `409 conflict` `plan_instance_key`; `501` until API PR 4. `GET /me/plan` → `501` until API PR 3. New refusals on existing routes, all `403 forbidden` with `details.reason`: `plan_items_exceeded` (`limit`, `used`, and `adding` on an import); `plan_seats_used` (`seats`, `used`) on invite accept, register-with-invite, a promotion and the AI routes; `plan_allowance_used` (`resets_at`, RFC 3339 or `null`), `plan_expired` (`expired_at`), `plan_no_ai` on `ai/draft` and `ai/ask`. The import's server cap `plan_item_limit` is unchanged and still worded by `ImportCopy.TOO_MANY_ITEMS`.
- **The wording is the web's, mapped one to one.** Every user-visible plan string lives in `app/shared/src/commonMain/kotlin/com/taldro/app/plan/PlanCopy.kt` (or, for the AI counter, is returned by `AiCopy.aiCounter` from `PlanCopy`'s entries) and nowhere else; decided question 1 is the mapping, `PlanCopyMappingTest` pins all 95 entries character for character, and the gate task greps for strays and diffs against `ui/web/src/plan/copy.ts`. **No task of this plan writes a wording.** A string that must change changes in the web plan's table first, in `copy.ts` and `PlanCopy.kt` in the same week.
- **The plan key is never kept by the app.** It exists in `PlanUiState.key` while it is being typed, as a `PlanKey` whose `toString()` is `PlanKey(hidden)`, and travels **only in the body of `POST /me/plan/redeem`**. It is cleared from the state the moment a `200` lands; it is never in `rememberSaveable` (the instance-state `Bundle` the system may write to disk), never in SharedPreferences, `NSUserDefaults`, a file or the token store, never in a query or a path, and never in a log line — the debug build's Ktor `Logging` stays at `LogLevel.INFO`, which logs no bodies. Must-run mutations MB1, MB2 and MB3; the gate task greps for the rest.
- **Refusals are shown where the action is, in the plan's words, never as a toast and never as the API's message.** Through the surfaces the screens already have: `ErrorBanner`, the screens' own error lines, `AiCopy.noticeFor` / `noticeForAsk`, `ImportCopy.failure` (decided question 6). A plan refusal is an explanation in the `pending` palette the web uses — on Android the `trashedContainer` / `onTrashedContainer` pair of `ExtendedColors` (pending[1] / pending[9]) — never `errorContainer`.
- **There are no dialogs and no snackbars in this app** (`HoldToConfirm`'s KDoc; spec 3.3). The web's confirmation dialog becomes an inline confirmation confirmed by `HoldToConfirm` (decided question 4); the web's toasts become one result line on the screen that acted (decided question 5).
- **Nothing heavy runs on the workstation.** Every Gradle, emulator and script gate runs on the build host: `git push`, then `w0-build <git-ref> '<command>; echo "EXIT=$?"'`, read the sha line it prints (it must be the commit you pushed) and the `EXIT=` line. **The app gate** is `mise run app:check && mise run app:client:check && cd app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64` (the two Apple compile tasks are CI's PR gate for shared code and `app:check` does not run them). Never pipe a gate into `tail`, `head` or `grep` — a pipe exits 0 when the build died. Formatting is `w0-fmt <git-ref> <path>… | git apply`, committed as `style(app): ktlint format`. Only `git`, `gh`, `scp`, `base64` and editors run locally. If `w0-build` answers "all 3 build slots busy, queueing", wait for it in the **foreground**, in bounded chunks; never background a gate.
- **The emulator runs once per PR, for the flows that PR can affect, at the end of the PR's work — never per task.** Every instrumented step goes through `app/e2e/run.sh`, which takes `/tmp/taldro-e2e.lock` itself — **never wrap it in `flock`**, that deadlocks silently for the whole timeout (the block comment at the top of `app/e2e/run.sh`). `run.sh` boots the AVD, installs, runs the **whole** instrumented suite as its step 2, then the named flows. The flows target staging (`TALDRO_E2E_BASE_URL`). Flow `24-plan-key` runs against staging once API PRs 3–7 are deployed there and gate GA is done (decided question 15).
- **Every rule ships with a test that fails when the rule is removed.** Each task names its mutation and quotes the assertion it must break; for every must-run mutation it says why nothing else keeps that assertion true. Per PR the lane RUNS the ones marked **MUST-RUN** — money, data, privacy, a security boundary; the app has no nightly mutation net, so these err on the generous side — batched into ONE script and ONE `w0-build` call (the instrumented ones inside ONE `run.sh` boot within that call), and lists the rest in the PR body as "not run". A `perl` substitution that no longer matches (ktlint moved a line) is applied by hand, and the PR body says so.

  | # | Rule | Task | PR | Mutation | Test it must break |
  |---|---|---|---|---|---|
  | **MA1** | A plan-key 409 keeps its own code | 1 | 1 | delete the `"conflict" ->` arm of `ErrorParser.parse` | `ErrorParserTest.a_plan_key_409_is_a_conflict_that_keeps_its_reason` |
  | **MA2** | A forged key never reads as a claimed one | 3 | 1 | the `plan_key_signature` arm of `keyRefusalLine` returns `KEY_CLAIMED` | `PlanCopyTest.words_every_key_refusal_by_its_reason_and_a_forged_key_never_reads_as_a_claimed_one` |
  | **MA3** | A lapsed plan is shown as lapsed, not as licensed | 3 | 1 | `val inForce = p.licensee != null` in `planView` | `PlanCopyTest.shows_a_lapsed_key_as_free_and_says_whose_plan_expired` |
  | **MA4** | A removal releases the key it names | 2 | 1 | `plan.releasePlan()` without `keyId` in `PlanRepository.release` | `PlanRepositoryTest.names_the_key_it_releases` |
  | **MB1** | The key is in no saved state | 7 | 2 | hold the field's text in `rememberSaveable` in `PlanDestination` | `PlanKeyNotKeptTest.the_key_is_in_no_saved_state` (instrumented) |
  | **MB2** | The key leaves the state once accepted, and the state never prints it | 7 | 2 | delete `key = PlanKey.EMPTY` from `redeem`'s `Ok` branch | `PlanKeyTest.the_key_leaves_the_state_once_it_is_accepted_and_never_prints` |
  | **MB3** | The key reaches no log line | 7 | 2 | `level = LogLevel.BODY` in `TaldroClient`'s `Logging` | `PlanKeyLogTest.a_redemption_logs_no_key` |
  | **MB4** | A removal happens only through the hold, after the sentence that says it can be pasted back | 8 | 2 | the confirmation's `HoldToConfirm` becomes a `Button(onClick = { actions.onRemove(h.keyId) })` | `PlanRemoveSurfaceTest.removes_a_key_only_through_the_hold_under_the_sentence_that_says_it_can_be_pasted_back` (instrumented) |
  | **MB5** | A removal releases the key of the row, never the one the page shows | 8 | 2 | `plans.release(snapshot.plan?.keyId ?: keyId)` in `PlanViewModel.remove` | `PlanRemoveTest.removes_the_key_of_its_row_and_not_the_one_the_page_shows` |
  | **MC1** | A plan refusal in a banner offers the way to the plan and no Retry | 10 | 3 | `ErrorBanner` treats `PlanRefused` like any other error | `PlanRefusalBannerTest.explains_the_item_limit_where_the_create_is_with_a_way_to_the_plan` (instrumented) |
  | **MC2** | A plan refusal never reads as "You can only view this inventory" | 10 | 3 | `ErrorParser` parses every `forbidden` as `Forbidden` (the `PlanRefused` arm dropped) | `PlanRefusalSurfacesTest.a_restore_refused_at_the_limit_says_so_in_the_plan_s_words` |
  | **MC3** | A lapsed plan is lapsed on the AI surfaces too | 12 | 3 | delete the `LAPSED` branch of `AiCopy.aiCounter` | `AiCounterTest.says_the_plan_lapsed_rather_than_counting_a_taste_the_next_action_would_refuse` |
  | **MC4** | Inside an inventory the counter is the covering plan's | 12 | 3 | `allowanceHere()` calls `ai.myAi()` without `inventory` | `AiAllowanceHereTest.inside_an_inventory_the_counter_is_what_pays_there` |

- **Stage by explicit path.** Never `git add -A`, `git add .` or `git commit -a`; every commit in this plan names its paths. Never copy a tree back from the build host — the only binaries that come back are the 22 named PNGs of Task 14, base64 through `w0-build`'s stdout. Before every `gh pr merge --squash`, `gh pr diff <n> --name-only` must list only the paths that PR's tasks name (all under `app/` and `docs/`); anything else is rebased out, not merged. **Merge gate:** `gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"` in the **foreground**, then `gh pr merge --squash <url>`. No auto-merge.
- **Lanes.** Builders do not dispatch subagents; a lane reads what it needs and reports in its final message. Android lanes count against the project's cap of **three build lanes at once**, API and web lanes included (see *PRs, lanes and the order they merge*).
- **iOS is parked.** The shared code must compile for the Apple targets; no new `expect` is added by this plan, so there are no new iOS actuals. Flow 24 joins `IOS_SKIP_FLOWS`.
- **Test tags** follow `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`: `<screen>.<element>[.<qualifier>]`, lower camel after the dot, every plain constant appended to `Tags.all` (`TagsTest.everyConstantFollowsTheConvention` and `noConstantIsDuplicated` are the gate), qualified tags built by functions and left out of `all`; a qualifier is a zero-based position here, never a key id or a name.
- **Design tokens and components only**: `ui/theme/Color.kt`, `ExtendedColors.kt`, `Type.kt` and the components in `ui/components/` — `ErrorBanner`, `HoldToConfirm`, `ProgressHairline`, `ScreenHeader`, `PRIMARY_TARGET_DP` (56) / `SECONDARY_TARGET_DP` (48) / `COMPACT_TARGET_DP` (34). No new colour, and state is never carried by colour alone.
- **One adversary pass on the plan work before R2** (ruling of 2026-09-21 on #186: release R2 waits for both clients, so **this plan gates R2**). Task 16 hands the coordinator the Android half of that pass's scope, to be run with the API plan's Task 30; the coordinator dispatches it, not a lane.
- PRs against `main` with conventional titles, squash merge. Four PRs, each leaving `main` green.

---

## PRs, lanes and the order they merge

```
   API PR 1 (contract) on main  ──────────────────────────────┐
            │                                                  │
            ▼                                                  │
   ┌──────────────────────────────┐                            │
   │ Android PR 1  Tasks 1–5       │  1 lane  feat/app-plans-foundation
   │ the two errors, the calls,    │  the wording table, the model, the route,
   │ the About line in Settings    │  the Plan group and the About row
   └──────────────┬───────────────┘
                  │ merged
         ┌────────┴──────────┐
         ▼                   ▼
┌──────────────────┐  ┌────────────────────┐   2 lanes, side by side only while
│ Android PR 2     │  │ Android PR 3       │   at most ONE other lane (API, web
│ Tasks 6–9        │  │ Tasks 10–13        │   or Android) is running
│ the plan screen, │  │ the refusals where │
│ the key, removal │  │ the action is, the │
│                  │  │ AI counters        │
└────────┬─────────┘  └─────────┬──────────┘
         └──────────┬───────────┘ both merged
                    ▼
   ┌──────────────────────────────┐
   │ Android PR 4  Tasks 14–16     │  1 lane  test/app-plans-e2e
   │ captures, flow 24, close-out  │── flow 24 on staging needs API PRs 3–7 deployed and gate GA
   └──────────────┬───────────────┘   the parity column needs Web PR D merged
                  ▼
   adversary pass (with the API plan's Task 30) → R2, together with Web PR D
```

| Android PR | Branch | Needs merged first | Real behaviour on staging needs | Web prerequisite | Must-run |
|---|---|---|---|---|---|
| 1 | `feat/app-plans-foundation` | API PR 1 | API PR 3 (`GET /me/plan` answers); before it the Settings group is absent and the plan screen says "not available yet" | none: the wording table is decided question 1 of the web plan, already on `main` | MA1–MA4 |
| 2 | `feat/app-plan-screen` | Android PR 1 | API PR 3 (the screen), API PR 4 (redeem, release); API PR 7 fills `ai` and Home `seats.used` | none | MB1–MB5 |
| 3 | `feat/app-plan-refusals` | Android PR 1 | API PR 5 (items), PR 6 (seats), PR 7 (allowances, `plan_expired`, `plan_no_ai`, real `/me/ai`) | none | MC1–MC4 |
| 4 | `test/app-plans-e2e` | Android PRs 2 and 3 | flow 24: API PRs 3, 4, 5 and 7 deployed on staging, gate GA done (decided question 15) | Web PR D (`docs/ui-plan-captures`) for the checklist's *Plans* section (decided question 16); Web PR A for the character-for-character diff against `ui/web/src/plan/copy.ts` in Task 16 | none (no rule added; see Task 16) |

**No Android PR waits for an API implementation PR to merge**: every one is built and tested against `FakeTaldroServer` and hand-written `PlanCalls` from the published contract, and each answers the contract's `501` window honestly (decided question 10). **Lane cap in practice:** while the API plan's wave C (PRs 4, 5, 6) holds all three lanes, no Android lane runs; Android PR 1 fits beside API PR 3 or beside Web PR A; PR 2 and PR 3 run together only when at most one other lane is live, otherwise one after the other (PR 2 first: it is what flow 24 drives). **R2 waits for Android PR 4 merged, flow 24 green against staging, and the adversary's findings merged.**

**Task count:** 16 — Tasks 1–5 (PR 1), 6–9 (PR 2), 10–13 (PR 3), 14–16 (PR 4).

---

## File structure

Every path is relative to the repository root. The number is the task that creates or changes it.

**Created**

- `app/shared/src/commonMain/kotlin/com/taldro/app/net/PlanRefusal.kt` — `PlanReason`, `PlanRefusal` (1).
- `app/shared/src/commonMain/kotlin/com/taldro/app/plan/PlanKey.kt` — `PlanKey`, `normalizeKey` (2).
- `app/shared/src/commonMain/kotlin/com/taldro/app/plan/PlanRepository.kt` — `PlanCalls`, `PlanRepository` (2).
- `app/shared/src/commonMain/kotlin/com/taldro/app/plan/PlanCopy.kt` — THE mapping of the web table: `PlanCopy`, `PlanView`, `PlanContext` (3).
- `app/shared/src/commonMain/kotlin/com/taldro/app/vm/PlanViewModel.kt` — `PlanUiState`, `PlanViewModel` (4; key 7; removal 8).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/PlanScreen.kt` — `PlanActions`, `PlanScreen`, `PlanDestination` (4; sections 6; key 7; keys held 8).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/PlanBlock.kt` — `SettingsPlanBlock` (4).
- `app/shared/src/commonTest/kotlin/com/taldro/app/fake/PlanFixtures.kt` — `KEY_ID`, `HOME_KEY_ID`, `PLAN_KEY`, `NOW`, `at`, `freePlan`, `teamsPlan`, `lapsedPlan`, `heldPlan`, `planAi`, `PlanDto.body()`, `planRefusalDetails` (2).
- `app/shared/src/commonTest/kotlin/com/taldro/app/plan/PlanRepositoryTest.kt` (2), `PlanCopyTest.kt` (3), `PlanCopyMappingTest.kt` (3), `PlanKeyLogTest.kt` (7).
- `app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlanViewModelTest.kt` (4), `PlanKeyTest.kt` (7), `PlanRemoveTest.kt` (8), `PlanRefusalSurfacesTest.kt` (10), `AiAllowanceHereTest.kt` (12).
- `app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCounterTest.kt` (12).
- `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanFixtures.kt` — the instrumented tests' own fixtures and `FakePlanCalls` (4; 7).
- `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanSettingsTest.kt` (4), `PlanScreenStatesTest.kt` (6), `PlanKeyNotKeptTest.kt` (7), `PlanRemoveSurfaceTest.kt` (8), `PlanRefusalBannerTest.kt` (10), `PlanShotsTest.kt` (14).
- `app/e2e/flows/24-plan-key.yaml`, `app/e2e/flows/subflows/sign-in-plan.yaml` (15).
- `docs/superpowers/specs/web-parity-shots/plans-android.md` and 22 PNGs `docs/superpowers/specs/web-parity-shots/PL01`–`PL11-android-{light,dark}.png` (14).

**Modified**

- `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroError.kt` — `Conflict`, `PlanRefused`, `BadRequest.reason` (1); `PlanRefused.message` from `PlanCopy` (3).
- `app/shared/src/commonMain/kotlin/com/taldro/app/net/ErrorParser.kt` — `conflict`, the plan arm of `forbidden`, the reason of `bad_request` (1).
- `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt` — `GeneratedApis.plan` (2); the `logger` parameter (7).
- `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt` — `plans`, `planViewModel()` (2, 4).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Routes.kt`, `ui/nav/Navigator.kt`, `ui/nav/TaldroNavHost.kt` — `PlanRoute`, `openPlan`, the destination (4); `LocalOpenPlan` (10).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt` — the Plan group, the About row (4).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TaldroApp.kt` — provides `LocalOpenPlan` over the signed-in graph (10).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt` — the new tags (4, 6, 7, 8, 10).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/ErrorBanner.kt` — the plan branch (10).
- `app/shared/src/commonMain/kotlin/com/taldro/app/vm/MembersViewModel.kt`, `vm/InventoriesViewModel.kt`, `vm/SignInViewModel.kt`, `ui/text/ImportCopy.kt` — the context-worded refusals (11).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt` — `AiCounter`, `AiWhere`, `NO_COUNTER`, `aiCounter`, the plan arms of `noticeFor`/`noticeForAsk` (12).
- `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiRepository.kt` — `allowanceHere()` (12).
- `app/shared/src/commonMain/kotlin/com/taldro/app/vm/DraftViewModel.kt`, `vm/AskViewModel.kt`, `vm/SettingsViewModel.kt`, `ui/screens/DraftScreen.kt`, `ui/screens/AskScreen.kt`, `ui/screens/SettingsScreen.kt` — `myAi` replaces `tasteRemaining`, the counter (12).
- `app/shared/src/commonTest/kotlin/com/taldro/app/net/ErrorParserTest.kt` (1); `fake/AiBodies.kt` (12); `vm/MembersViewModelTest.kt`, `vm/InventoriesViewModelTest.kt`, `vm/SignInViewModelTest.kt`, `ui/text/ImportCopyTest.kt` (11); every `tasteRemaining` hit Task 12's grep finds (12).
- `app/shared/src/androidUnitTest/kotlin/com/taldro/app/ui/ScanContextOfTest.kt` (4).
- `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AiScreenshotTest.kt`, `AskShotsTest.kt`, `DraftFormTest.kt`, `SettingsAiBlockTest.kt` — `myAi` (12).
- `app/e2e/seed.sh`, `app/e2e/lib.sh`, `app/e2e/lib.ios.sh`, `app/e2e/run.sh`, `app/e2e/test-lib.sh` — the plan account, the opt-in selection, the iOS skip list (15).
- `docs/superpowers/specs/web-parity-checklist.md` — the Android column of *Plans* (16).

**Not modified, deliberately:** anything under `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/` (generated by the API lane), `app/gradle/libs.versions.toml`, every `build.gradle.kts`, everything under `api/`, `ui/`, `deploy/`, and `ui/web/src/plan/copy.ts` (the web lane's).

## Conventions for every task

- **Branches.** Tasks 1–5 share `feat/app-plans-foundation` and Task 5 opens **PR 1**. Tasks 6–9 share `feat/app-plan-screen`, Task 9 opens **PR 2**. Tasks 10–13 share `feat/app-plan-refusals`, Task 13 opens **PR 3**. Tasks 14–16 share `test/app-plans-e2e`, Task 16 opens **PR 4**. Each branch starts in the lane's own worktree from a freshly fetched `main`: `git fetch origin main && git switch -c <branch> origin/main`. Tasks on a branch are sequential commits.
- **TDD exactly as written:** the failing test first, push, run it on the build host and see it fail for the stated reason, implement, push, run it again and see it pass, then format and commit. Mutations are named per task and RUN in the PR's last task, the must-run ones batched. Test code here is complete; adjust only what does not compile, and say so in the PR body.
- **Unit tests on the build host:** `git push`, then `w0-build <branch> 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "<pattern>"; echo "EXIT=$?"'`.
- **Instrumented tests compile** with `w0-build <branch> 'cd app && ./gradlew --no-daemon :androidApp:compileDebugAndroidTestKotlin; echo "EXIT=$?"'` in the task that writes them, and **run** only in the PR's one emulator run.
- **Test shape**, as in `app/shared/src/commonTest/kotlin/com/taldro/app/vm/TokensViewModelTest.kt`: a KDoc on every non-obvious test ending in a `Mutation:` line; snake_case names in `commonTest`; `TestGraph` over `FakeTaldroServer` for anything that touches the wire; instrumented tests compose the **stateless** half of a screen from fixed state, as `SettingsAiBlockTest` does.
- **Dates in tests.** Pure tests pass the fixed `NOW` (2026-10-20T12:00:00Z) and instants at **12:00 UTC**, so `formatDate` prints the same day in every zone from UTC−11 to UTC+11 and "14 Nov" (same year as `NOW`) or "1 Oct 2027" (another year). A test that goes through a view model with the real clock asserts only sentences without a date.
- **Lines are at most 120 characters** (detekt `MaxLineLength`, and ktlint). Where a line of code in this plan is longer once indented, break it: a call at its arguments, a string literal only with `+` at a space — **never changing a character of a string** — and say so in the PR body. `w0-fmt` wraps code, never literals.
- **Commits** are conventional with scope `app`: `feat(app): …`, `test(app): …`, `style(app): …`, `docs(app): …`, and name their paths.
- Doc comments in this codebase explain *why*, at length, and name the defect they prevent. Keep that voice.

---

## Decided questions

Every one of these was open when the plan was written and is closed by it. Do not reopen one in a task; raise it with the coordinator if the code says otherwise.

### 1. The wording is the web's table, mapped one to one

`docs/superpowers/plans/2026-09-21-plans-web.md`, decided question 1, is the one table for both clients: 95 entries, one stable id each. This plan maps **every one** onto `com.taldro.app.plan.PlanCopy` under **the same name the web uses in `copy.ts`** — constant for constant, function for function — so the two files can be read side by side and any difference is a defect. The English is not repeated here: it is the web table's, and `PlanCopyMappingTest` (Task 3) spells every entry out and pins it character for character, U+00A0, U+2019 and U+2014 included. The **Android surface** column is where the entry is drawn on this client.

Three mechanical differences, none of which changes a rendered character:

- **Dates are `Instant`, not ISO strings.** The generated DTOs carry `kotlinx.datetime.Instant` (= `kotlin.time.Instant`), and `app/shared/src/commonMain/kotlin/com/taldro/app/ui/text/Dates.kt`'s `formatDate(instant, now)` is the function the web's `formatDate` mirrors ("14 Nov", "1 Oct 2027"). Every function below that takes a date takes an `Instant` and a `now: Instant = Clock.System.now()`.
- **`PLAN_NAMES` is a `Map<PlanName, String>`**, the web's `Record<PlanName, string>`.
- **`planRefusalLine(error, context)` takes a `TaldroError` and a `PlanContext`** (`NONE`, `AI`, `JOIN`, `REGISTER`, `PROMOTE`) — the web's `ApiError` and `'ai' | 'join' | 'register' | 'promote' | null`. The sentence itself is `refusalSentence(refusal, context)`, which `TaldroError.PlanRefused.message` also calls (decided question 6).

| # | Id | Web `copy.ts` | Android `PlanCopy` | Android surface |
|---|---|---|---|---|
| 1 | `plan.name.free` | `PLAN_NAMES.free` | `PLAN_NAMES[PlanName.FREE]` | inside `licensedLine`, `heldLine`, `removeBody` |
| 2 | `plan.name.home` | `PLAN_NAMES.home` | `PLAN_NAMES[PlanName.HOME]` | the same |
| 3 | `plan.name.teams` | `PLAN_NAMES.teams` | `PLAN_NAMES[PlanName.TEAMS]` | the same |
| 4 | `plan.name.enterprise` | `PLAN_NAMES.enterprise` | `PLAN_NAMES[PlanName.ENTERPRISE]` | the same |
| 5 | `plan.about.free` | `FREE_ABOUT` | `FREE_ABOUT` | `plan.about`; `settings.planAbout`; `settings.aboutPlan` |
| 6 | `plan.about.licensed` | `licensedLine` | `licensedLine(licensee, plan, seats)` | the same three |
| 7 | `plan.about.licensed_one_seat` | `licensedLine` | `licensedLine` | the same three |
| 8 | `plan.about.licensed_no_seat_limit` | `licensedLine` | `licensedLine` | the same three |
| 9 | `plan.about.grace_suffix` | `graceSuffix` | `graceSuffix(graceUntil, now)` | appended to the licensed line |
| 10 | `plan.about.lapsed_note` | `lapsedNote` | `lapsedNote(licensee, expiresAt, now)` | `plan.aboutNote`; `settings.planAboutNote` |
| 11 | `plan.about.not_yet_valid_note` | `notYetValidNote` | `notYetValidNote(licensee, startsAt, now)` | the same two |
| 12 | `plan.status.active` | `activeStatus` | `activeStatus(expiresAt, now)` | `plan.status` |
| 13 | `plan.status.grace` | `graceStatus` | `graceStatus(expiresAt, graceUntil, now)` | `plan.status` |
| 14 | `plan.status.lapsed` | `lapsedStatus` | `lapsedStatus(lapsedOn, freeLimit, now)` | `plan.status` |
| 15 | `plan.status.not_yet_valid` | `notYetValidStatus` | `notYetValidStatus(startsAt, now)` | `plan.status` |
| 16 | `plan.seats.heading` | `SEATS_HEADING` | `SEATS_HEADING` | the Seats section heading |
| 17 | `plan.seats.members` | `membersSeats` | `membersSeats(used, of)` | `plan.seats` |
| 18 | `plan.seats.members_note` | `SEATS_MEMBERS_NOTE` | `SEATS_MEMBERS_NOTE` | `plan.seatsNote` |
| 19 | `plan.seats.members_no_limit` | `membersNoLimit` | `membersNoLimit(used)` | `plan.seats` |
| 20 | `plan.seats.members_no_limit_one` | `membersNoLimit` | `membersNoLimit(1)` | `plan.seats` |
| 21 | `plan.seats.over` | `seatsOver` | `seatsOver(of)` | `plan.seatsNote` |
| 22 | `plan.seats.ai_users` | `aiUsersSeats` | `aiUsersSeats(used, of, period)` | `plan.seats` |
| 23 | `plan.seats.ai_users_one_seat` | `aiUsersSeats` | `aiUsersSeats(used, 1, period)` | `plan.seats` |
| 24 | `plan.seats.ai_users_note` | `aiUsersNote` | `aiUsersNote(period)` | `plan.seatsNote` |
| 25 | `plan.period.this_month` | `THIS_MONTH` | `THIS_MONTH` | inside the two above |
| 26 | `plan.period.this_year` | `THIS_YEAR` | `THIS_YEAR` | inside the two above |
| 27 | `plan.items.heading` | `ITEMS_HEADING` | `ITEMS_HEADING` | the Items section heading |
| 28 | `plan.items.count` | `itemsCount` | `itemsCount(used, limit)` | `plan.items` |
| 29 | `plan.items.no_limit` | `itemsNoLimit` | `itemsNoLimit(used)` | `plan.items` |
| 30 | `plan.items.no_limit_one` | `itemsNoLimit` | `itemsNoLimit(1)` | `plan.items` |
| 31 | `plan.items.bar_label` | `ITEMS_BAR_LABEL` | `ITEMS_BAR_LABEL` | `plan.itemsBar`'s `contentDescription` |
| 32 | `plan.items.full` | `ITEMS_FULL` | `ITEMS_FULL` | `plan.itemsWarning` |
| 33 | `plan.items.over` | `itemsOver` | `itemsOver(limit)` | `plan.itemsWarning` |
| 34 | `plan.ai.heading` | `AI_HEADING` | `AI_HEADING` | the AI section heading |
| 35 | `plan.ai.left` | `actionsLeft` | `actionsLeft(n, resetsAt, now)` | `plan.ai`; `draft.counter`; `ask.counter`; `settings.aiCounter` |
| 36 | `plan.ai.left_one` | `actionsLeft` | `actionsLeft(1, resetsAt, now)` | the same four |
| 37 | `plan.ai.left_no_reset` | `actionsLeft` | `actionsLeft(n, null, now)` | the same four |
| 38 | `plan.ai.left_one_no_reset` | `actionsLeft` | `actionsLeft(1, null, now)` | the same four |
| 39 | `plan.ai.none_left` | `noActionsLeft` | `noActionsLeft(resetsAt, now)` | the same four; `draft.notice`, `ask.notice` on `plan_allowance_used` |
| 40 | `plan.ai.none_left_no_reset` | `noActionsLeft` | `noActionsLeft(null, now)` | the same |
| 41 | `plan.ai.unlimited` | `AI_UNLIMITED` | `AI_UNLIMITED` | `plan.ai` only; the counters show nothing |
| 42 | `plan.ai.pooled` | `AI_POOLED` | `AI_POOLED` | `plan.aiNote` |
| 43 | `plan.ai.per_person` | `AI_PER_PERSON` | `AI_PER_PERSON` | `plan.aiNote` |
| 44 | `plan.ai.lapsed` | `AI_LAPSED` | `AI_LAPSED` | `draft.counter`, `ask.counter`; `plan_expired` without a date on `draft.notice`, `ask.notice` |
| 45 | `plan.ai.lapsed_account` | `AI_LAPSED_ACCOUNT` | `AI_LAPSED_ACCOUNT` | `settings.aiCounter` |
| 46 | `plan.ai.expired` | `aiExpired` | `aiExpired(expiredAt, now)` | `draft.notice`, `ask.notice` |
| 47 | `plan.ai.seats_taken` | `AI_SEATS_TAKEN` | `AI_SEATS_TAKEN` | the counters; `plan_seats_used` on `draft.notice`, `ask.notice` |
| 48 | `plan.ai.not_included` | `AI_NOT_INCLUDED` | `AI_NOT_INCLUDED` | `draft.counter`, `ask.counter`; `plan_no_ai` on the notices |
| 49 | `plan.ai.not_included_account` | `AI_NOT_INCLUDED_ACCOUNT` | `AI_NOT_INCLUDED_ACCOUNT` | `settings.aiCounter` |
| 50 | `plan.refusal.items_full` | `itemsFullRefused` | `itemsFullRefused(limit)` | `home.error`, `browse.error`, `draft.error`, `trash.error` — every `error.message` at the limit |
| 51 | `plan.refusal.items_over` | `itemsOverRefused` | `itemsOverRefused(limit, used)` | every `error.message` over the limit: `item.error`, `stow.banner`, `resolve.error`, the photo screen, the label sheet, `settings.error`, `trash.error` |
| 52 | `plan.refusal.items_import` | `itemsImportRefused` | `itemsImportRefused(adding, limit, used)` | the import line on Inventories, followed by `ImportCopy.NOTHING_KEPT` |
| 53 | `plan.refusal.items` | `ITEMS_REFUSED` | `ITEMS_REFUSED` | the same surfaces, a body without its numbers |
| 54 | `plan.refusal.seats_join` | `SEATS_JOIN_REFUSED` | `SEATS_JOIN_REFUSED` | Inventories' error line after **Join** |
| 55 | `plan.refusal.seats_register` | `SEATS_REGISTER_REFUSED` | `SEATS_REGISTER_REFUSED` | `signin.error` after **Create account** with an invite |
| 56 | `plan.refusal.seats_promote` | `seatsPromoteRefused` | `seatsPromoteRefused(seats, used)` | Members' error line after a role change |
| 57 | `plan.refusal.seats` | `SEATS_REFUSED` | `SEATS_REFUSED` | every other `error.message` |
| 58 | `plan.refusal.link` | `PLAN_LINK` | `PLAN_LINK` | the `<banner tag>Plan` button inside `ErrorBanner`, signed-in only |
| 59 | `plan.page.title` | `PLAN_TITLE` | `PLAN_TITLE` | the plan screen's `ScreenHeader` |
| 60 | `plan.page.unavailable` | `PLAN_UNAVAILABLE` | `PLAN_UNAVAILABLE` | `plan.unavailable` |
| 61 | `plan.card.title` | `PLAN_CARD_TITLE` | `PLAN_CARD_TITLE` | the Settings group heading; the label of the About row |
| 62 | `plan.card.link` | `PLAN_CARD_LINK` | `PLAN_CARD_LINK` | `settings.planOpen` |
| 63 | `plan.key.heading` | `KEY_HEADING` | `KEY_HEADING` | the key form's heading, only when `redeemable` |
| 64 | `plan.key.label` | `KEY_LABEL` | `KEY_LABEL` | `plan.keyField`'s label |
| 65 | `plan.key.description` | `KEY_DESCRIPTION` | `KEY_DESCRIPTION` | `plan.keyField`'s supporting text |
| 66 | `plan.key.placeholder` | `KEY_PLACEHOLDER` | `KEY_PLACEHOLDER` | `plan.keyField`'s placeholder |
| 67 | `plan.key.submit` | `KEY_SUBMIT` | `KEY_SUBMIT` | `plan.keySubmit` |
| 68 | `plan.key.submitting` | `KEY_SUBMITTING` | `KEY_SUBMITTING` | `plan.keySubmit` while the request is in flight |
| 69 | `plan.key.hint_free` | `KEY_HINT_FREE` | `KEY_HINT_FREE` | `plan.keyHint`, nothing held |
| 70 | `plan.key.hint_renewal` | `KEY_HINT_RENEWAL` | `KEY_HINT_RENEWAL` | `plan.keyHint`, a key held |
| 71 | `plan.key.accepted` | `KEY_ACCEPTED` | `KEY_ACCEPTED` | `plan.result` (decided question 5) |
| 72 | `plan.key.accepted_lapsed` | `keyAcceptedLapsed` | `keyAcceptedLapsed(licensee, expiresAt, now)` | `plan.result` |
| 73 | `plan.key.instance` | `INSTANCE_NOTE` | `INSTANCE_NOTE` | `plan.instance` instead of the form; `plan.keyRefusal` / `plan.removeFailure` on `plan_instance_key` |
| 74 | `plan.key.refusal.malformed` | `KEY_MALFORMED` | `KEY_MALFORMED` | `plan.keyRefusal` |
| 75 | `plan.key.refusal.signature` | `KEY_SIGNATURE` | `KEY_SIGNATURE` | `plan.keyRefusal` |
| 76 | `plan.key.refusal.unknown_version` | `KEY_UNKNOWN_VERSION` | `KEY_UNKNOWN_VERSION` | `plan.keyRefusal` |
| 77 | `plan.key.refusal.not_yet_valid` | `KEY_NOT_YET_VALID` | `KEY_NOT_YET_VALID` | `plan.keyRefusal` |
| 78 | `plan.key.refusal.claimed` | `KEY_CLAIMED` | `KEY_CLAIMED` | `plan.keyRefusal` |
| 79 | `plan.key.refusal.superseded` | `KEY_SUPERSEDED` | `KEY_SUPERSEDED` | `plan.keyRefusal` |
| 80 | `plan.key.refusal.rate_limited` | `keyRateLimited` | `keyRateLimited(seconds)` | `plan.keyRefusal` |
| 81 | `plan.key.refusal.unavailable` | `KEY_UNAVAILABLE` | `KEY_UNAVAILABLE` | `plan.keyRefusal`; `plan.removeFailure` |
| 82 | `plan.key.refusal.failed` | `KEY_FAILED` | `KEY_FAILED` | `plan.keyRefusal` |
| 83 | `plan.held.heading` | `HELD_HEADING` | `HELD_HEADING` | `plan.heldList`'s heading |
| 84 | `plan.held.row` | `heldLine` | `heldLine(h, now)` | `plan.held.<n>` |
| 85 | `plan.held.status.grace` | `heldLine` | `heldLine` | the same row |
| 86 | `plan.held.status.lapsed` | `heldLine` | `heldLine` | the same row |
| 87 | `plan.held.status.not_yet_valid` | `heldLine` | `heldLine` | the same row |
| 88 | `plan.remove.action` | `REMOVE_ACTION` | `REMOVE_ACTION` | `plan.heldRemove.<n>`, which opens the row's inline confirmation (decided question 4) |
| 89 | `plan.remove.action_label` | `removeActionLabel` | `removeActionLabel(h)` | that button's `contentDescription` |
| 90 | `plan.remove.title` | `REMOVE_TITLE` | `REMOVE_TITLE` | the inline confirmation's heading |
| 91 | `plan.remove.body` | `removeBody` | `removeBody(h)` | `plan.heldBody.<n>`, the sentence above the hold |
| 92 | `plan.remove.confirm` | `REMOVE_CONFIRM` | `REMOVE_CONFIRM` | `plan.heldConfirm.<n>`, the `HoldToConfirm` label |
| 93 | `plan.remove.done` | `KEY_REMOVED` | `KEY_REMOVED` | `plan.result` |
| 94 | `plan.remove.already` | `KEY_ALREADY_REMOVED` | `KEY_ALREADY_REMOVED` | `plan.result` |
| 95 | `plan.remove.failed` | `REMOVE_FAILED` | `REMOVE_FAILED` | `plan.removeFailure`, inside the confirmation |

**95 of 95 mapped one to one. Android-only additions: none, so no web follow-up is owed.** Each candidate was checked and is not one:

- *The Settings group heading and the About row label* are `plan.card.title` (`Plan`), the web card's own heading; *the way in* is `plan.card.link`.
- *The inline confirmation's Cancel* is the app's existing `Cancel` (as in `TokensBlock`'s create panel), exactly as the web reuses `ConfirmDialog`'s `Cancel` and keeps it out of the table.
- *The hold's screen-reader activation* is `HoldToConfirm`'s existing "Double tap to confirm".
- *Loading* is `ProgressHairline`, which has no words; *a load that failed* is `ErrorBanner` with the error's own message and **Retry**, as every screen here; the web's page says why in its own shell too.
- *The error code under a banner* (`forbidden`, `bad_request`) is the API code the app already renders beside every error (app spec 6.7), not a sentence.
- *A paste button* was considered and not added: Android's long-press **Paste** is the platform's own, needs no word from this app, and a second control would be a string the web does not have.

### 2. The web plan's decisions and A1–A12 are adopted, not re-decided

- **A1, decided q. 3** — no per-inventory plan state: an inventory screen says nothing about the plan until a write is refused, then says it where the write was made.
- **A2, decided q. 4** — `plan_items_exceeded`: `adding` → the import sentence; `used > limit` → read-only; otherwise at the limit; no numbers → `ITEMS_REFUSED`. In `PlanCopy.refusalSentence`.
- **A3, decided q. 5** — `plan_seats_used` is worded by the screen: `PlanContext` (decided question 6).
- **A4** — `/me/ai`'s `plan_status: "lapsed"` carries no date: the AI surfaces say `AI_LAPSED` / `AI_LAPSED_ACCOUNT`; the plan screen has the dates.
- **A5** — on a `taste` server, a plan in force with `allowance: null` sold no AI (`AI_NOT_INCLUDED*`); on `all` nothing is said.
- **A6** — `resets_at` null on a yearly term and in grace: the "no reset" sentences.
- **A7, decided q. 9** — the success line does not name the plan: `200` is the account's strongest plan. `keyAccepted` says `Plan key accepted.`, or `keyAcceptedLapsed` when even the strongest is lapsed.
- **A8, decided q. 10** — `DELETE /me/plan` always carries `key_id`; `404` means already removed (`KEY_ALREADY_REMOVED`, the list refreshes).
- **A9** — `HeldPlanDto` has no `starts_at`: a held key that has not started reads `(not started yet)` without a date.
- **A10** — the five new `MyAi` fields are optional: absent `plan` is `FREE`, absent `plan_status` is `NONE`, absent `allowance` / `seat` are null — which the generated defaults already are.
- **A11** — Home `seats.used` is 0 and `ai` is null until API PR 7: the screen renders what the API says; the Home seat line appears when `ai` does.
- **A12** — instance mode with a lapsed key: About and status follow `status`, `redeemable: false` hides the form.
- **Decided q. 11** — `conflict` joins the codes with no status fallback: here a `TaldroError.Conflict` (decided question 7).
- **Decided q. 12** — the `501` window is answered honestly (decided question 10).
- **Decided q. 13** — `formatCount` and the existing `formatDate`: "14 Nov", not the spec's "14 November" (decided question 11).
- **Decided q. 14** — the plan screen leaves out a Home seat line when `ai` is null, a seat line on a Home key with `of: 0`, `granted`, `rolled_over`, `per_seat` and `period_start`.
- **Decided q. 15** — `plans.mode` on `GET /server` is not read (decided question 12).

### 3. Where plans live on Android: a Plan group in Settings, the About row, and a screen of their own

The spec says *Settings → Plan*, and the issuing tool's mail tells the customer exactly that ("Settings → Plan → Enter plan key"). Settings on this app is one scrolling screen of groups, so **Plan is a group**, placed directly below **Your account** and above **API tokens** (the plan belongs to the account, like both of its neighbours). It is the web's account-page card, word for word: the `plan.card.title` heading, the About line, its second line when there is one, and `plan.card.link` (**Plan details and key**), which pushes `PlanRoute`. The group is composed only once `GET /me/plan` has answered; while loading, on `501` and on a failure it is absent, as the web's card is.

The spec also says *About on both clients gains the one line*. The web has no About section (parity row S12), which is why its card carries the line; **this app does** — Settings' **About** block (`Connected to`, `Version`). It gains a third row, labelled `plan.card.title`, whose value is the same About line (`settings.aboutPlan`). The sentence therefore appears twice on one long screen, a group near the top and a reference row at the bottom; both come from one `planView` call, so they cannot disagree.

**`PlanRoute`** is an `object` route, pushed over Settings (or over whatever screen's **See your plan** was tapped). It falls through `scanContextOf`'s `else` to `ScanHost.Inert` like the hub, Trash and the ask screens: a tag waved at the phone while a key is being pasted is dropped with NEUTRAL. `ScanContextOfTest` pins it. The screen is a `ScreenHeader` (`PLAN_TITLE`) over one scrolling column, in the web's order — About and status, Seats, Items, AI, **Your plan keys**, **Enter a plan key** — and has **no `ThumbBar`**: its one primary action belongs beside the field it acts on. The column ends in a 48 dp spacer tagged `plan.end`, the Maestro anchor under the last control (decided question 15); the app already carries such a terminator on Home (`home.terminator`).

### 4. Removing a key: an inline confirmation, confirmed by the hold

The web opens a dialog. This app has none, and its destructive actions are a 600 ms `HoldToConfirm` (spec 3.3; parity row E5). The web's four removal strings map onto an **inline confirmation in the row**, which keeps every one of them honest:

- **Remove key…** (`REMOVE_ACTION`, a `TextButton`, `contentDescription = removeActionLabel(h)`) does not remove anything: it opens the confirmation **under its own row** — the ellipsis means "opens something", and here it does. One row's confirmation at a time (`PlanUiState.confirmingKeyId`); opening another closes the first.
- The confirmation is `REMOVE_TITLE` as its heading, `removeBody(h)` — the sentence that says nothing is deleted or reset and the key can be pasted back — then **`HoldToConfirm(label = REMOVE_CONFIRM, destructive = true)`**, then the app's `Cancel`. A failure other than `404` is `releaseFailureLine(error)` inside it (`plan.removeFailure`), and it stays open.
- A single tap on the hold does nothing (`HoldToConfirm` advertises no click outside touch exploration), so no single tap and no single injected click can release a key. `PlanViewModel.remove(keyId)` also refuses unless that row's confirmation is open, so a stray call from anywhere else releases nothing.

The alternative — the hold directly in the row, with the body always visible beside it, as `THREADS_DELETE_ALL` does — was rejected: with two keys held it prints the long body twice on a screen that also has to fit the key form, and it would leave `REMOVE_ACTION` and `REMOVE_TITLE` unused, i.e. two entries of the table this plan maps with no Android counterpart. Must-run mutations MB4 and MB5.

### 5. The web's toasts are one result line on the screen that acted

This app has no snackbar host (spec 3.3), and `Session.announce` (#297) exists for a screen that **navigates away** before it can speak — `InventoriesViewModel.importInventory`, whose success lands on Home. The plan screen does not navigate: a redemption and a removal both land where they were made. So the web's four toasts — `KEY_ACCEPTED`, `keyAcceptedLapsed`, `KEY_REMOVED`, `KEY_ALREADY_REMOVED` — are **one line, `plan.result`**, under the key form, in a polite live region so TalkBack reads it once. It stays until the next redemption, removal or refusal replaces it, as the export's status line does (`SettingsScreen.ExportRow`'s KDoc): a message that removes itself after a few seconds is one nobody who looked away can read and no Maestro flow can assert. A new refusal clears it; a new result replaces it.

### 6. One refusal surface: `TaldroError.PlanRefused`, whose message is the plan's sentence

The web teaches `ErrorBanner` the plan reasons once, because every web form renders its failure through it. This app has no such single component: `ErrorBanner` covers Home, Browse, Item, the draft form, the Stow panel and the resolve sheet, but Trash, Settings, Members, Inventories, the photo screen and the label sheet each keep an error line of their own — and three of those map **every** `Forbidden` to a sentence that would be false for a plan refusal ("You can only view this inventory" in `TrashViewModel` and `SettingsViewModel`, "Only an owner can do that" in `MembersViewModel`).

What all of them share is `TaldroError.message`: every one of those mappers falls through to it. So the Android chokepoint is **the error itself**:

- `ErrorParser` turns a `403 forbidden` whose `details.reason` is one of the five plan reasons into **`TaldroError.PlanRefused(refusal, status, apiMessage, requestId)`** — a new variant, not a `Forbidden`, so no existing `is TaldroError.Forbidden ->` arm can catch it and misreport it. Its `code` is still `forbidden` (every `*.errorCode` node and every flow keep reading the API code), and its `refusal: PlanRefusal` carries the reason and the numbers (`limit`, `used`, `adding`, `seats`, `resets_at`, `expired_at`).
- **`PlanRefused.message` is `PlanCopy.refusalSentence(refusal)`** — the plan's sentence with no screen context. Every surface that prints `error.message` therefore speaks the plan's words by construction, including a write surface added after this plan: the Android twin of the web's "a new write route cannot forget it". The API's own message stays on the object as `apiMessage` and is shown nowhere.
- **`ErrorBanner`** adds what a sentence cannot carry: **See your plan** (`PLAN_LINK`) when `PlanCopy.offersPlanLink(error)` (items and AI reasons; never a seat, which only an owner of the inventory can change) and a `LocalOpenPlan` is provided — which only `TaldroApp`'s signed-in branch does (over the nav host and the resolve sheet both), so a signed-out screen never offers it; **no Retry** for a plan refusal (the same request would be refused again, and `isRetryable()` already says so for the tape); and the `pending` palette instead of `errorContainer`. The link's tag is derived from the banner's: `Tags.planLinkOf("home.error") == "home.errorPlan"`.
- **Where the wording depends on the screen**, the screen asks for it: `InventoriesViewModel.join` → `PlanContext.JOIN`, `SignInViewModel.register` → `REGISTER`, `MembersViewModel.cycleRole` → `PROMOTE`, `AiCopy.noticeFor` / `noticeForAsk` → `AI`. `ImportCopy.failure` renders `error.message` for a `PlanRefused` (the import sentence, from `adding`) and appends its own `NOTHING_KEPT`, as the web's import panel does.

Every refusal and the surface it lands on:

| Refusal | Screen, and the control | Surface | Words |
|---|---|---|---|
| `plan_items_exceeded` at the limit | **New item** on Home (`HomeViewModel.create`) and on a Place (`BrowseViewModel.create`); a create from the sheet (`CreateController`, the Home `scan.banner`); **Add** on the draft form | `ErrorBanner` | `itemsFullRefused` + **See your plan** |
| `plan_items_exceeded` at the limit | **Restore** on Trash (`TrashViewModel.restore`) | `trash.error` | `itemsFullRefused` (message) |
| `plan_items_exceeded` over the limit | every item, tag, image and move write: Item, Stow, the resolve sheet, the photo screen, the label sheet (tag generation), Settings' rename and numbering, Trash | `ErrorBanner` or the screen's own line | `itemsOverRefused` (+ **See your plan** in a banner) |
| `plan_items_exceeded` with `adding` | **Import an inventory** (`InventoriesViewModel.importInventory`) | `importError` | `itemsImportRefused` + `NOTHING_KEPT` |
| `plan_items_exceeded` on a draft | **Draft from photo** | `draft.notice` | `planRefusalLine(…, AI)` |
| `plan_seats_used` | **Join** on Inventories | Inventories' error line | `SEATS_JOIN_REFUSED` |
| `plan_seats_used` | **Create account** with an invite | `signin.error` | `SEATS_REGISTER_REFUSED` |
| `plan_seats_used` | a role change on Members | Members' error line | `seatsPromoteRefused(seats, used)` |
| `plan_seats_used`, `plan_allowance_used`, `plan_expired`, `plan_no_ai` | **Draft from photo**, **Ask** | `draft.notice`, `ask.notice` | `planRefusalLine(…, AI)` |

Must-run mutations MC1 and MC2.

### 7. `conflict` is its own variant, with no status fallback; `bad_request` keeps its reason

Without `TaldroError.Conflict`, a `409 conflict` falls to `TaldroError.Server(409)`, whose `code` is the word `server`, and "this key belongs to another account" reads as "the key could not be checked just now". No status is mapped to `Conflict`: a `409` without the envelope is an ingress, not the API, and a fallback would keep MA1's assertion true with the arm removed. `Conflict` is not retryable (`isRetryable()` names only `Network`, `Timeout`, `Server` and `Overflow`).

`TaldroError.BadRequest` gains `reason: String? = null`, last and defaulted so every positional construction still reads: `plan_key_malformed` is a `400 bad_request` with a reason, and without it a malformed key would read `KEY_FAILED`.

### 8. The key: typed, trimmed, sent once, kept nowhere

- **`PlanKey`** is a value class over the text being typed, with `toString() = "PlanKey(hidden)"` — the device `TokenSecret` already uses for the one bearer this app displays: a `data class` UI state prints every field, and that is what a crash report, the layout inspector or a `println` would reach for. `reveal()` has two callers: the field's `value` and `PlanRepository.redeem`.
- **`normalizeKey`** removes every whitespace character, not only the ends (web decided question 8): mail clients wrap lines inside the key. `setKey` stores the normalized text, so the field shows what will be sent; `PlanRepository.redeem` normalizes again, because the API contract is the body and not the field.
- **Kept nowhere.** The field's text is `PlanUiState.key` and nothing else: no `rememberSaveable` (the instance-state `Bundle` Android may write to disk when the process is killed in the background), no preference, no file, no query, no path. It is cleared the moment a `200` lands, and kept after a refusal so that fixing a truncated paste is one edit. The debug build's Ktor `Logging` is `LogLevel.INFO`, which logs the request line and the status, never a body; release builds install no logging at all. Must-run mutations MB1, MB2, MB3.
- **Keyboard hints, not rules.** The field is `KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Done)`, multi-line (`minLines = 3`) so the whole key can be checked by eye. **Not** `KeyboardType.Password`: a password field invites the system's autofill service to offer to *save* what was typed, which would put the key in a third party's store — the opposite of the rule. What a keyboard app learns from typed text is outside this app's control; a key arrives by paste, and the spec is explicit that a plan key is not an API credential.
- **No `SecureSurface`.** Its KDoc limits it to the one place a live bearer is on screen, and the spec says a plan key is not one ("it can be mailed in plain text"); a secure window would also blank captures PL01–PL08.

### 9. The AI counter is the web's `aiCounter`, and inside an inventory it asks about that inventory

`AiCopy.aiCounter(mine: MyAi?, where: AiWhere, now)` is `ui/web/src/ai/copy.ts`'s `aiCounter`, branch for branch: a lapsed plan (`AI_LAPSED` / `AI_LAPSED_ACCOUNT`) → an AI seat taken by others (`AI_SEATS_TAKEN`) → the plan's allowance (`actionsLeft`, `noActionsLeft` at zero, nothing when unbounded) → a plan in force with no allowance on a counting server (`AI_NOT_INCLUDED*`) → the taste counter exactly as slice 1 wrote it. It returns `AiCounter(text, exhausted)`; the web's third field, `alert`, has no Android counterpart because this app's slice 1 never raised the spent taste as an alert before an attempt, and this plan adds no behaviour the web table does not word. `DraftUiState`, `AskUiState` and `SettingsUiState` replace `tasteRemaining: Long?` with `myAi: MyAi?`; **Draft from photo** is disabled on `counter.exhausted` exactly as it was on a spent taste; **Ask** stays enabled, as it does today.

`AiRepository.allowanceHere()` asks `GET /me/ai?inventory=<active>` for the draft form and the ask screen — an AI action is charged to the plan covering the inventory it happens in, which may be somebody else's plan. The Settings AI block keeps `allowance()` (no inventory): the account's strongest plan, like the web's account card. Must-run mutations MC3 and MC4.

### 10. The contract's 501 window is answered honestly

Between API PR 1 and PR 3 `GET /me/plan` answers `501`; between PR 1 and PR 4 redeem and release do. The Settings group and the About row are absent; the plan screen says `PLAN_UNAVAILABLE`; the key form says `KEY_UNAVAILABLE`; a removal says `KEY_UNAVAILABLE` inside its confirmation. `TaldroError.Server(501).code` is already `not_implemented` (slice 2 added it). One refresh is one request: nothing retries a `501`.

### 11. Numbers and dates

`PlanCopy.formatCount` groups by three with U+00A0 NO-BREAK SPACE, the whole rule, identical to the web's. Dates use the existing `formatDate` (decided question 1). The web's `keyRateLimited` rounds a fractional `retry_after_seconds` up; `TaldroError.RateLimited.retryAfterSeconds` is a `Long` (the API sends whole seconds), so this client's tests use whole seconds only.

### 12. `plans.mode` on `GET /server` is not read

`PlanDto.redeemable` is what the spec says the clients draw the field from, and it arrives with the screen. Nothing on this app's signed-out screens is about plans. `ServerCapabilities` is unchanged.

### 13. Settings asks for the plan each time it is shown

Settings and the plan screen each hold a `PlanViewModel`, and each screen calls `refresh()` from a `LaunchedEffect` as it enters composition — so returning from the plan screen after a redemption re-reads the plan, and the About line in the group and the About row is the new one. No cache: `GET /me/plan` is one small authenticated read, and a cached plan is a plan that can disagree with the one just redeemed. `PlanViewModel` does not load in `init`, so a screen shown once asks once.

### 14. The captures: instrumented, named like the web's, beside the web's

`docs/superpowers/specs/web-parity-checklist.md` names parity captures `<row>-<platform>-<scheme>.png` in `docs/superpowers/specs/web-parity-shots/`. The web captures `PL01`–`PL11`; this plan captures the same eleven surfaces with the same states as `PL01`–`PL11-android-{light,dark}.png`, from `PlanShotsTest`, which composes the **stateless** halves (`PlanScreen`, `SettingsPlanBlock`, `ErrorBanner`, `AskScreen`) from fixed state under `TaldroTheme(darkTheme = …)` — no view model, no server, no account, no real key — exactly as `AskShotsTest` does. They are pulled with `adb exec-out run-as … | base64` through `w0-build`'s stdout, never as a tree. `docs/superpowers/specs/web-parity-shots/plans-android.md` says what each shows; it is a separate file from the web's `plans.md` so the two lanes never edit one file.

### 15. Flow `24-plan-key`: a fixed plan account, a key issued for it, and the Settings rules of #295

The spec's flow ("redeem a key the test fixture issues, see the About line change, see the AI counter, hit the item limit in a seeded inventory and see the read-only explanation") needs a key the **staging** API trusts, and staging trusts only the built-in public keys: the signing key lives in Bitwarden and is never on the build host (spec, *The private key*). So the key is issued once, by the coordinator, on the workstation — **gate GA** — and the flow redeems that one key every run:

- **Gate GA (coordinator, once, after API PR 4 is deployed):** `./plan_key issue --kid 2026a --plan home --name "taldro e2e" --seats 1 --items 3 --ai-per-seat 100 --period year --start <today>`, following the key plan's coordinator ruling 1 (binary built on the build host, private key read from Bitwarden in one pipeline, never echoed). A new Bitwarden item "taldro staging e2e plan account" in the "AI Access" collection of the Lobster organisation holds the address `e2e-plan@taldro.com`, a generated password and the key; the three become `TALDRO_E2E_PLAN_EMAIL`, `TALDRO_E2E_PLAN_PASSWORD` and `TALDRO_E2E_PLAN_KEY` in the build host's `.env.e2e`. The key is not a secret in the API's threat model and names no customer (its licensee is "taldro e2e"); it rides with the other e2e credentials anyway.
- **A fixed account, not the throwaway user.** A key is claimed at most once per server; a run that died after redeeming would leave it claimed by a throwaway user nobody can sign in as again, and every later run would read `plan_key_claimed`. A fixed account re-redeems its own key idempotently and releases it itself. `seed.sh pass1` signs in as it (registering it once, with the run's `-other` invite, on a server that has never seen it), **releases every key it holds** (so a dead run's claim is undone), makes sure it owns an inventory named `e2e plan account` holding **at least four live items**, makes it a member of the run's `-other` inventory (so the picker always shows two rows, as for user a), and signs out. `seed.sh teardown` releases the key again. The inventory's name does not start with `e2e-`, so neither `prune_old` nor the teardown of the seed owner's inventories can match it.
- **What the flow asserts**, against the real API: Settings' Plan group reads `Free, for personal use`; a malformed key is refused with `bad_request` (`plan.keyRefusalCode`); the real key is accepted (`plan.result`) and the About line becomes `Licensed to … — Home, 1 seat`; the items section warns that the plan is read-only (four items on a three-item key: the spec's "read-only explanation"); the AI line is there (`plan.ai`, a yearly Home key: `1 200 AI actions left`); on Home, **New item** is refused with `forbidden` and the banner offers **See your plan**, which opens the plan screen; **Remove key…** and the hold release it and the About line is Free again. It asserts codes and structure, and copy only where the copy **is** the fact (the About line, as flow 17 asserts "Read-only").
- **Opt-in, like 21 and 22.** Without the three variables `select_flows` leaves 24 out of the default selection with one loud line, and an explicit `--flows 24` fails. So merging the flow cannot turn another lane's run red, and the coordinator adds the variables once API PRs 3–7 are on staging.
- **The Settings rules of #295, as rules of this flow.** On Settings (and on the plan screen), Compose reports a control below the fold as a 32 px sliver under the bottom bar and Maestro taps it: **every tap is preceded by a `scrollUntilVisible` to an element more than 32 px BELOW the target** (the plan screen's `plan.end` exists for the last control), never to the target itself; and **`hideKeyboard` — an unconditional BACK on Android — is sent only after waiting for the keyboard to be visible**, followed by an `assertVisible` on the field as the tripwire; a navigation `back` is preceded by an `assertNotVisible` on the keyboard.

### 16. The parity checklist's *Plans* section is the web's; this plan fills its Android column

Web PR D inserts the *Plans* section (rows PL1–PL11) into `docs/superpowers/specs/web-parity-checklist.md` with the Android column `pending`. Task 16 fills that column. If Web PR D has not merged when Android PR 4 is otherwise ready, PR 4 merges without the checklist edit and the column is a one-file `docs:` PR after Web PR D — listed in Task 16's close-out, never done by inserting a second copy of the section.

---

# PR 1 — the foundation (`feat/app-plans-foundation`)

## Task 1: The two new errors — `Conflict` and `PlanRefused` — and the reason a `bad_request` carries

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/net/PlanRefusal.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroError.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/net/ErrorParser.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/net/ErrorParserTest.kt`
- Branch: `feat/app-plans-foundation` (start it here, after the four greps in Global Constraints print something: `git fetch origin main && git switch -c feat/app-plans-foundation origin/main`)

**Interfaces:**

```kotlin
// net/PlanRefusal.kt
enum class PlanReason(val wire: String) { ITEMS_EXCEEDED, SEATS_USED, ALLOWANCE_USED, EXPIRED, NO_AI; companion object { fun fromWire(wire: String?): PlanReason? } }
data class PlanRefusal(val reason: PlanReason, val limit: Long? = null, val used: Long? = null, val adding: Long? = null, val seats: Long? = null, val resetsAt: Instant? = null, val expiredAt: Instant? = null)

// net/TaldroError.kt
data class Conflict(val reason: String?, override val status: Int?, override val message: String, override val requestId: String?) : TaldroError   // code "conflict"
data class PlanRefused(val refusal: PlanRefusal, override val status: Int?, val apiMessage: String, override val requestId: String?) : TaldroError  // code "forbidden"
data class BadRequest(override val status: Int?, override val message: String, override val requestId: String?, val reason: String? = null) : TaldroError
```

- [ ] **Step 1: The failing tests**

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/net/ErrorParserTest.kt`, inside `class ErrorParserTest` (add `import kotlin.time.Instant` to its imports):

```kotlin
    /**
     * **MUST-RUN mutation MA1.** The plans contract brings the API's first generic `409 conflict`: a good key
     * that cannot be redeemed HERE -- claimed by another account, older than the one this account holds, or on
     * a server whose plan the operator sets. Without its own variant the 409 parses as `Server(409)`, whose
     * code is the word "server", and "this key belongs to another account" reads as "could not be checked".
     * Mutation: delete the `"conflict" ->` arm of `ErrorParser.parse` -> `assertIs<TaldroError.Conflict>` fails
     * on a `Server`. Nothing else produces a `Conflict`: no status is mapped to it (plan decided question 7),
     * and `Server` carries a reason only for `unavailable`.
     */
    @Test
    fun a_plan_key_409_is_a_conflict_that_keeps_its_reason() {
        val body = envelope("conflict", "the plan key cannot be redeemed on this account", """{"reason":"plan_key_claimed"}""")
        val claimed = assertIs<TaldroError.Conflict>(ErrorParser.parse(409, body, null))
        assertEquals("conflict", claimed.code)
        assertEquals("plan_key_claimed", claimed.reason)
        assertEquals("req-1", claimed.requestId)
        assertEquals(409, claimed.status)
        assertNull(assertIs<TaldroError.Conflict>(ErrorParser.parse(409, envelope("conflict", "no reason"), null)).reason)
    }

    /**
     * `plan_key_malformed` is a `400 bad_request` WITH a reason, and the reason is the only thing that tells it
     * from every other malformed request.
     * Mutation: drop `reason = details.string("reason")` from the `bad_request` arm -> the first assertion reads null.
     */
    @Test
    fun a_bad_request_keeps_its_reason() {
        val bad = ErrorParser.parse(400, envelope("bad_request", "not a key", """{"reason":"plan_key_malformed"}"""), null)
        assertEquals("plan_key_malformed", assertIs<TaldroError.BadRequest>(bad).reason)
        assertNull(assertIs<TaldroError.BadRequest>(ErrorParser.parse(400, envelope("bad_request", "Malformed JSON"), null)).reason)
    }

    /**
     * A plan refusal on an existing route is its OWN variant, carrying its reason and its numbers, and its code is
     * still the API's `forbidden` -- every `*.errorCode` node and every flow go on reading the wire code. Every
     * other 403 stays a `Forbidden`, the key refusals included: they are worded by `keyRefusalLine`, not here.
     * Mutation: return `Forbidden` for every `forbidden` (drop the `planRefusal(details)?.let`) -> the first
     * `assertIs<TaldroError.PlanRefused>` fails.
     */
    @Test
    fun a_plan_refusal_carries_its_reason_and_its_numbers_and_keeps_the_code_forbidden() {
        val items =
            ErrorParser.parse(
                403,
                envelope("forbidden", "over", """{"reason":"plan_items_exceeded","limit":2000,"used":2104,"adding":600}"""),
                null,
            )
        val refused = assertIs<TaldroError.PlanRefused>(items)
        assertEquals("forbidden", refused.code)
        assertEquals("over", refused.apiMessage)
        assertEquals(PlanRefusal(PlanReason.ITEMS_EXCEEDED, limit = 2000, used = 2104, adding = 600), refused.refusal)

        val seats = ErrorParser.parse(403, envelope("forbidden", "x", """{"reason":"plan_seats_used","seats":8,"used":8}"""), null)
        assertEquals(PlanRefusal(PlanReason.SEATS_USED, used = 8, seats = 8), assertIs<TaldroError.PlanRefused>(seats).refusal)

        val spent =
            ErrorParser.parse(403, envelope("forbidden", "x", """{"reason":"plan_allowance_used","resets_at":"2026-11-14T12:00:00Z"}"""), null)
        assertEquals(Instant.parse("2026-11-14T12:00:00Z"), assertIs<TaldroError.PlanRefused>(spent).refusal.resetsAt)
        val never = ErrorParser.parse(403, envelope("forbidden", "x", """{"reason":"plan_allowance_used","resets_at":null}"""), null)
        assertNull(assertIs<TaldroError.PlanRefused>(never).refusal.resetsAt)
        val garbled = ErrorParser.parse(403, envelope("forbidden", "x", """{"reason":"plan_expired","expired_at":"not a date"}"""), null)
        assertNull(assertIs<TaldroError.PlanRefused>(garbled).refusal.expiredAt)
        assertEquals(
            PlanReason.NO_AI,
            assertIs<TaldroError.PlanRefused>(ErrorParser.parse(403, envelope("forbidden", "x", """{"reason":"plan_no_ai"}"""), null))
                .refusal.reason,
        )

        val readOnly = ErrorParser.parse(403, envelope("forbidden", "x", """{"reason":"token_read_only"}"""), null)
        assertEquals("token_read_only", assertIs<TaldroError.Forbidden>(readOnly).reason)
        val forged = ErrorParser.parse(403, envelope("forbidden", "x", """{"reason":"plan_key_signature"}"""), null)
        assertEquals("plan_key_signature", assertIs<TaldroError.Forbidden>(forged).reason)
        assertIs<TaldroError.Forbidden>(ErrorParser.parse(403, envelope("forbidden", "View only"), null))
    }
```

- [ ] **Step 2: Run them, see them fail**

Run: `git add app/shared/src/commonTest/kotlin/com/taldro/app/net/ErrorParserTest.kt && git commit -m "test(app): the plans contract's two new errors, red first" && git push -u origin feat/app-plans-foundation`

Run: `w0-build feat/app-plans-foundation 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.net.ErrorParserTest"; echo "EXIT=$?"'`

Expected: `EXIT=1` — the test source does not compile: `Unresolved reference 'Conflict'`, `'PlanRefused'`, `'PlanRefusal'`, `'PlanReason'`, and `No parameter with name 'reason'` for `BadRequest`.

- [ ] **Step 3: The reasons and their numbers**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/net/PlanRefusal.kt`:

```kotlin
package com.taldro.app.net

import kotlin.time.Instant

/**
 * The five `details.reason` values with which the plans contract (#186) refuses a write, an invite, a
 * registration or an AI action on a route that EXISTED before plans. All five are `403 forbidden`, never a new
 * top-level code (spec, *New refusals on existing routes*). The key refusals of `POST /me/plan/redeem` are not
 * here: they are answers on the plan's own route and `PlanCopy.keyRefusalLine` words them from `Forbidden`,
 * `BadRequest` and `Conflict`.
 */
enum class PlanReason(
    val wire: String,
) {
    ITEMS_EXCEEDED("plan_items_exceeded"),
    SEATS_USED("plan_seats_used"),
    ALLOWANCE_USED("plan_allowance_used"),
    EXPIRED("plan_expired"),
    NO_AI("plan_no_ai"),
    ;

    companion object {
        fun fromWire(wire: String?): PlanReason? = entries.firstOrNull { it.wire == wire }
    }
}

/**
 * One plan refusal and the numbers it carries, exactly as the API sent them: `limit`, `used` and `adding` for
 * the item limit, `seats` and `used` for a seat, `resets_at` for a spent allowance, `expired_at` for a lapse.
 * A number or a date the body does not carry -- or carries garbled -- is null, and the wording falls back to
 * the sentence that needs none (`PlanCopy.refusalSentence`).
 */
data class PlanRefusal(
    val reason: PlanReason,
    val limit: Long? = null,
    val used: Long? = null,
    val adding: Long? = null,
    val seats: Long? = null,
    val resetsAt: Instant? = null,
    val expiredAt: Instant? = null,
)
```

- [ ] **Step 4: The variants**

In `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroError.kt`, replace

```kotlin
    data class BadRequest(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "bad_request"
    }
```

with

```kotlin
    data class BadRequest(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
        /**
         * `details.reason`, which the plans contract gives one 400: `plan_key_malformed` (#186), the only thing
         * that tells a pasted string that is not a plan key from any other malformed request. Last, with a
         * default, so every existing positional construction still reads.
         */
        val reason: String? = null,
    ) : TaldroError {
        override val code: String get() = "bad_request"
    }

    /**
     * `409 conflict` (#186): a good plan key that cannot be redeemed HERE -- claimed by another account
     * (`plan_key_claimed`), older than the key this account already holds for the same customer
     * (`plan_key_superseded`), or on a server whose plan its operator sets (`plan_instance_key`). The API's
     * first GENERIC 409; its other 409s are specific codes with variants of their own above. No status is mapped
     * to it: a 409 without the envelope is an ingress, not the API (plans plan, decided question 7).
     */
    data class Conflict(
        val reason: String?,
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "conflict"
    }

    /**
     * `403 forbidden` with one of the plan's five reasons (#186), on a route that existed before plans: an item
     * write over the limit, an invite with no seat left, an AI action with nothing left to spend.
     *
     * Its own variant and NOT a [Forbidden], on purpose. Three screens map every `Forbidden` to a sentence of
     * their own -- "You can only view this inventory" on Trash and Settings, "Only an owner can do that" on
     * Members -- and every one of those sentences is false for a plan refusal. A separate variant cannot fall
     * into those arms; it falls through to `message`, which is where the plan's words are. The API's own words
     * stay on [apiMessage] and are shown nowhere. [code] is still the wire's `forbidden`, so every `*.errorCode`
     * node and every flow go on asserting what the API said.
     *
     * Until Task 3 of `docs/superpowers/plans/2026-09-21-plans-android.md` lands the wording table, [message] is
     * the API's message; Task 3 makes it the plan's sentence.
     */
    data class PlanRefused(
        val refusal: PlanRefusal,
        override val status: Int?,
        val apiMessage: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "forbidden"
        override val message: String get() = apiMessage
    }
```

- [ ] **Step 5: The parser**

In `app/shared/src/commonMain/kotlin/com/taldro/app/net/ErrorParser.kt`, add `import kotlin.time.Instant` to the imports, then replace the three arms

```kotlin
            "forbidden" -> TaldroError.Forbidden(status, message, id, reason = details.string("reason"))
```

```kotlin
            "bad_request" -> TaldroError.BadRequest(status, message, id)
```

with

```kotlin
            // A plan refusal is its own variant (#186): see `TaldroError.PlanRefused` for why it must not be a
            // `Forbidden`. Every other 403 -- the key refusals of `POST /me/plan/redeem` included -- is unchanged.
            "forbidden" ->
                planRefusal(details)?.let { TaldroError.PlanRefused(it, status, message, id) }
                    ?: TaldroError.Forbidden(status, message, id, reason = details.string("reason"))
            // The API's first generic 409 (#186). No status maps here: a 409 without the envelope is not the API.
            "conflict" -> TaldroError.Conflict(details.string("reason"), status, message, id)
```

```kotlin
            "bad_request" -> TaldroError.BadRequest(status, message, id, reason = details.string("reason"))
```

and add, after `fromThrowable`:

```kotlin
    /** The plan's five reasons and their numbers (#186); null for every other 403, which stays a `Forbidden`. */
    private fun planRefusal(details: JsonElement?): PlanRefusal? {
        val reason = PlanReason.fromWire(details.string("reason")) ?: return null
        return PlanRefusal(
            reason = reason,
            limit = details.long("limit"),
            used = details.long("used"),
            adding = details.long("adding"),
            seats = details.long("seats"),
            resetsAt = details.instant("resets_at"),
            expiredAt = details.instant("expired_at"),
        )
    }

    /** RFC 3339 or null. A date the client cannot read is a sentence without a date, never a crash. */
    private fun JsonElement?.instant(name: String): Instant? =
        string(name)?.let { runCatching { Instant.parse(it) }.getOrNull() }
```

- [ ] **Step 6: Run them, see them pass**

Run: `git add app/shared/src/commonMain/kotlin/com/taldro/app/net/PlanRefusal.kt app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroError.kt app/shared/src/commonMain/kotlin/com/taldro/app/net/ErrorParser.kt && git commit -m "feat(app): the plan refusals and the 409 as errors of their own" && git push`

Run: `w0-build feat/app-plans-foundation 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.net.ErrorParserTest"; echo "EXIT=$?"'`

Expected: `EXIT=0`, every existing `ErrorParserTest` case green beside the three new ones.

- [ ] **Step 7: The mutations** (run in Task 5)

1. **MUST-RUN MA1** — delete the `"conflict" -> TaldroError.Conflict(…)` arm → `a_plan_key_409_is_a_conflict_that_keeps_its_reason` fails on `assertIs<TaldroError.Conflict>` (a `Server` came back).
2. Not run — drop `reason = details.string("reason")` from the `bad_request` arm → `a_bad_request_keeps_its_reason` fails on its first assertion.
3. Not run — drop the `planRefusal(details)?.let { … } ?:` prefix of the `forbidden` arm → `a_plan_refusal_carries_its_reason_and_its_numbers_and_keeps_the_code_forbidden` fails on the first `assertIs<TaldroError.PlanRefused>`. (Its effect on a screen is must-run MC2 in PR 3.)

- [ ] **Step 8: Format and commit**

Run: `w0-fmt feat/app-plans-foundation app/shared/src/commonMain/kotlin/com/taldro/app/net/PlanRefusal.kt app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroError.kt app/shared/src/commonMain/kotlin/com/taldro/app/net/ErrorParser.kt app/shared/src/commonTest/kotlin/com/taldro/app/net/ErrorParserTest.kt | git apply`

If it printed a diff: `git add` those four paths, `git commit -m "style(app): ktlint format"`, `git push`.

---

## Task 2: The three calls, the key, and the fixtures

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/plan/PlanKey.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/plan/PlanRepository.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/fake/PlanFixtures.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/plan/PlanRepositoryTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt` (`GeneratedApis.plan`), `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt` (`plans`)
- Branch: `feat/app-plans-foundation` (continues Task 1)

**Interfaces:**

```kotlin
// plan/PlanKey.kt
fun normalizeKey(raw: String): String
@JvmInline value class PlanKey(private val text: String) { fun reveal(): String; fun isBlank(): Boolean; override fun toString(): String /* "PlanKey(hidden)" */; companion object { val EMPTY: PlanKey; fun of(raw: String): PlanKey } }

// plan/PlanRepository.kt
interface PlanCalls { suspend fun plan(): ApiResult<PlanDto>; suspend fun redeem(key: PlanKey): ApiResult<PlanDto>; suspend fun release(keyId: String): ApiResult<Unit> }
class PlanRepository(client: TaldroClient) : PlanCalls

// net/TaldroClient.kt — GeneratedApis
val plan: PlanApi

// di/AppGraph.kt
val plans: PlanRepository
```

- [ ] **Step 1: The fixtures (no behaviour, so no test of their own)**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/fake/PlanFixtures.kt`:

```kotlin
package com.taldro.app.fake

import com.taldro.app.api.generated.models.BillingPeriod
import com.taldro.app.api.generated.models.HeldPlanDto
import com.taldro.app.api.generated.models.ItemsDto
import com.taldro.app.api.generated.models.PlanAiDto
import com.taldro.app.api.generated.models.PlanDto
import com.taldro.app.api.generated.models.PlanName
import com.taldro.app.api.generated.models.PlanSource
import com.taldro.app.api.generated.models.PlanStatus
import com.taldro.app.api.generated.models.SeatCount
import com.taldro.app.api.generated.models.SeatsDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Instant

// --- Plans and capacity (#186) ---

/** The spec's example key id, and a second one for "the account holds two keys". Never a key. */
const val KEY_ID: String = "01K6M3F0RS5T7V9XZB2D4G6H8J"
const val HOME_KEY_ID: String = "01K6M3F0RS5T7V9XZB2D4G6H9K"

/**
 * A plan key's SHAPE and nothing more: the payload decodes to `{"jti":"app-test"}` and the "signature" is the
 * words "not-a-real-signature". A fixture that looked like a real key is a fixture somebody eventually pastes
 * somewhere -- the reason `createdTokenBody` says EXAMPLE_ONLY.
 */
const val PLAN_KEY: String = "taldro-plan-v1.eyJqdGkiOiJhcHAtdGVzdCJ9.bm90LWEtcmVhbC1zaWduYXR1cmU"

/** Every pure test's clock. Noon UTC, so `formatDate` prints the same day in every zone from UTC-11 to UTC+11. */
val NOW: Instant = Instant.parse("2026-10-20T12:00:00Z")

fun at(iso: String): Instant = Instant.parse(iso)

/** Free, nothing held, on a server that redeems keys: what every account has until it pastes one. */
fun freePlan(): PlanDto =
    PlanDto(
        held = emptyList(),
        items = ItemsDto(limit = 2000, readOnly = false, used = 1204),
        plan = PlanName.FREE,
        redeemable = true,
        source = PlanSource.NONE,
        status = PlanStatus.NONE,
    )

fun heldPlan(
    keyId: String = KEY_ID,
    plan: PlanName = PlanName.TEAMS,
    licensee: String = "Acme GmbH",
    status: PlanStatus = PlanStatus.ACTIVE,
    expiresAt: Instant = at("2027-10-01T12:00:00Z"),
): HeldPlanDto = HeldPlanDto(expiresAt = expiresAt, keyId = keyId, licensee = licensee, plan = plan, status = status)

/** The spec's own example: 2 400 this month, 300 carried over, 1 741 left, the next grant on 14 Nov. */
fun planAi(
    pooled: Boolean = true,
    period: BillingPeriod = BillingPeriod.MONTH,
    remaining: Long? = 1741,
    resetsAt: Instant? = at("2026-11-14T12:00:00Z"),
    granted: Long? = 2400,
    rolledOver: Long? = 300,
): PlanAiDto =
    PlanAiDto(
        perSeat = 300,
        period = period,
        periodEnd = at("2026-11-14T12:00:00Z"),
        periodStart = at("2026-10-14T12:00:00Z"),
        pooled = pooled,
        granted = granted,
        remaining = remaining,
        resetsAt = resetsAt,
        rolledOver = rolledOver,
    )

/** The spec's `GET /me/plan` example: a Teams key this account redeemed, in force. */
fun teamsPlan(): PlanDto =
    PlanDto(
        held = listOf(heldPlan()),
        items = ItemsDto(limit = 20000, readOnly = false, used = 18432),
        plan = PlanName.TEAMS,
        redeemable = true,
        source = PlanSource.ACCOUNT,
        status = PlanStatus.ACTIVE,
        ai = planAi(),
        expiresAt = at("2027-10-01T12:00:00Z"),
        graceUntil = at("2027-10-15T12:00:00Z"),
        keyId = KEY_ID,
        licensee = "Acme GmbH",
        seats = SeatsDto(counts = SeatCount.MEMBERS, of = 8, used = 6),
        startsAt = at("2026-10-01T12:00:00Z"),
    )

/** The same key after its term: Free WITH whose plan it was (API Task 12), the key still listed. */
fun lapsedPlan(): PlanDto =
    freePlan().copy(
        status = PlanStatus.LAPSED,
        source = PlanSource.ACCOUNT,
        licensee = "Acme GmbH",
        startsAt = at("2025-10-01T12:00:00Z"),
        expiresAt = at("2026-10-01T12:00:00Z"),
        graceUntil = at("2026-10-15T12:00:00Z"),
        keyId = KEY_ID,
        held = listOf(heldPlan(status = PlanStatus.LAPSED, expiresAt = at("2026-10-01T12:00:00Z"))),
    )

private val planJson = Json { explicitNulls = false }

/**
 * The body the fake server answers with: the DTO through the GENERATED serializer, so what the client decodes
 * in a test is what it would decode from the API, and a fixture can never drift from the contract's shape.
 */
fun PlanDto.body(): JsonElement = planJson.encodeToJsonElement(PlanDto.serializer(), this)

/** `details` of a plan refusal on an existing route: the reason and whichever numbers it carries. */
fun planRefusalDetails(
    reason: String,
    vararg numbers: Pair<String, Long>,
): JsonObject =
    buildJsonObject {
        put("reason", JsonPrimitive(reason))
        numbers.forEach { (name, value) -> put(name, JsonPrimitive(value)) }
    }
```

- [ ] **Step 2: The failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/plan/PlanRepositoryTest.kt`:

```kotlin
package com.taldro.app.plan

import com.taldro.app.fake.HOME_KEY_ID
import com.taldro.app.fake.PLAN_KEY
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.body
import com.taldro.app.fake.teamsPlan
import com.taldro.app.net.ApiResult
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The three calls of the plans contract (#186), over the generated `PlanApi` and the fake server. Each case names
 * the request it expects on the wire, because two of the three rules here are about what LEAVES the device: the
 * key only in one body, and a release that always says which key.
 */
class PlanRepositoryTest {
    private suspend fun signedIn(g: TestGraph) {
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.clearRequests()
    }

    /** The body decodes into exactly the DTO it was made from: the fixtures and the generated client agree. */
    @Test
    fun reads_the_plan_the_contract_describes() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            signedIn(g)
            g.server.respond("GET", "/me/plan", 200, teamsPlan().body())

            val read = assertIs<ApiResult.Ok<*>>(g.graph.plans.plan())

            assertEquals(teamsPlan(), read.value)
            assertEquals(listOf("GET /me/plan"), g.server.calls())
            g.close()
        }

    /**
     * A key arrives by mail and mail clients wrap lines INSIDE it: every whitespace character goes, and the key
     * travels once, in the body, and in nothing else -- no query, no path.
     * Mutation: send `key.reveal()` without `normalizeKey` -> the body reads the wrapped key.
     */
    @Test
    fun sends_the_key_once_in_the_body_with_every_space_and_line_break_removed() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            signedIn(g)
            g.server.respond("POST", "/me/plan/redeem", 200, teamsPlan().body())
            val wrapped = "  " + PLAN_KEY.chunked(24).joinToString("\r\n  ") + "\n"

            g.graph.plans.redeem(PlanKey(wrapped))

            val sent = g.server.requests.single()
            assertEquals("POST", sent.method)
            assertEquals("/me/plan/redeem", sent.path)
            assertEquals(buildJsonObject { put("key", JsonPrimitive(PLAN_KEY)) }, sent.body)
            assertTrue(sent.query.isEmpty(), "the key never rides in a query")
            g.close()
        }

    /**
     * **MUST-RUN mutation MA4.** One person may hold several plans (API decided question 1), and `DELETE /me/plan`
     * WITHOUT `key_id` releases "the one `GET /me/plan` shows" -- the strongest. A removal pressed beside the Home
     * key must never release the Teams one.
     * Mutation: `plan.releasePlan()` without `keyId` in `PlanRepository.release` -> `query["key_id"]` reads null.
     * Nothing else puts a `key_id` on the request: the generated `releasePlan` adds the parameter only when it is
     * given one.
     */
    @Test
    fun names_the_key_it_releases() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            signedIn(g)
            g.server.respond("DELETE", "/me/plan", 204, null)

            assertIs<ApiResult.Ok<Unit>>(g.graph.plans.release(HOME_KEY_ID))

            val sent = g.server.requests.single()
            assertEquals("DELETE", sent.method)
            assertEquals("/me/plan", sent.path)
            assertEquals(HOME_KEY_ID, sent.query["key_id"])
            g.close()
        }

    /** The contract's 501 window is an answer with its own code, asked once (plan decided question 10). */
    @Test
    fun the_contract_window_answers_not_implemented() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            signedIn(g)
            g.server.fail("GET", "/me/plan", 501, "not_implemented")

            val refused = assertIs<ApiResult.Err>(g.graph.plans.plan())

            assertEquals("not_implemented", refused.error.code)
            assertEquals(1, g.server.count("GET", "/me/plan"))
            g.close()
        }
}
```

- [ ] **Step 3: Run them, see them fail**

Run: `git add app/shared/src/commonTest/kotlin/com/taldro/app/fake/PlanFixtures.kt app/shared/src/commonTest/kotlin/com/taldro/app/plan/PlanRepositoryTest.kt && git commit -m "test(app): the three plan calls, red first" && git push`

Run: `w0-build feat/app-plans-foundation 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.plan.PlanRepositoryTest"; echo "EXIT=$?"'`

Expected: `EXIT=1` — `Unresolved reference 'plans'` on `g.graph.plans`, and `'PlanKey'`.

- [ ] **Step 4: The key and the repository**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/plan/PlanKey.kt`:

```kotlin
package com.taldro.app.plan

import kotlin.jvm.JvmInline

/**
 * Every whitespace character, anywhere in the string -- not only the ends. A key arrives by mail, and mail
 * clients wrap long lines INSIDE it; the API removes the same characters, and doing it here as well means the
 * field shows exactly what will be sent (web plan, decided question 8).
 */
fun normalizeKey(raw: String): String = raw.filterNot { it.isWhitespace() }

/**
 * The plan key while it is being typed, wrapped so that it cannot print itself.
 *
 * A plan key is not an API credential (spec, *Security notes*), but it buys AI actions and names a customer, so
 * this app keeps it nowhere (plans plan, decided question 8). It sits in a `data class` UI state, and a
 * `data class` prints every field in its generated `toString()` -- which is what a crash report, the Compose
 * layout inspector and a `println` during a debugging session would all reach for. `TokenSecret` does the same
 * for the one bearer this app ever displays. [reveal] has two callers: the field's value and
 * `PlanRepository.redeem`.
 */
@JvmInline
value class PlanKey(
    private val text: String,
) {
    fun reveal(): String = text

    fun isBlank(): Boolean = text.isBlank()

    override fun toString(): String = "PlanKey(hidden)"

    companion object {
        val EMPTY: PlanKey = PlanKey("")

        /** What the field stores: the pasted text with every space and line break gone. */
        fun of(raw: String): PlanKey = PlanKey(normalizeKey(raw))
    }
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/plan/PlanRepository.kt`:

```kotlin
package com.taldro.app.plan

import com.taldro.app.api.generated.models.PlanDto
import com.taldro.app.api.generated.models.RedeemRequest
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient

/**
 * The three calls of the plans contract (#186). An interface so that an instrumented test can drive the REAL
 * plan screen with answers of its own, without a server: `PlanKeyNotKeptTest` needs the stateful screen, and
 * the fake server lives in `commonTest`, where an instrumented test cannot reach it.
 */
interface PlanCalls {
    /** `GET /me/plan`: the plan this account is under, and every key it holds. */
    suspend fun plan(): ApiResult<PlanDto>

    /** `POST /me/plan/redeem`: the account's plan AFTER redeeming -- its strongest key, not necessarily this one. */
    suspend fun redeem(key: PlanKey): ApiResult<PlanDto>

    /** `DELETE /me/plan?key_id=`: always names the key (web plan, decided question 10). */
    suspend fun release(keyId: String): ApiResult<Unit>
}

/**
 * Over the generated `PlanApi`. It caches nothing: a plan is one small authenticated read, and a cached plan is
 * a plan that can disagree with the key just redeemed (plans plan, decided question 13).
 */
class PlanRepository(
    private val client: TaldroClient,
) : PlanCalls {
    override suspend fun plan(): ApiResult<PlanDto> = client.call { plan.getPlan() }

    /** The key travels here and nowhere else: in the body of one POST, never in a query, a path or a log line. */
    override suspend fun redeem(key: PlanKey): ApiResult<PlanDto> =
        client.call { plan.redeemPlan(RedeemRequest(key = normalizeKey(key.reveal()))) }

    /**
     * Without `key_id` the API releases "the one `GET /me/plan` shows", which is the STRONGEST key; a person
     * with a Teams and a Home key who removes the Home one must never lose Teams.
     */
    override suspend fun release(keyId: String): ApiResult<Unit> = client.call { plan.releasePlan(keyId = keyId) }
}
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt`, add `import com.taldro.app.api.generated.apis.PlanApi` and, in `class GeneratedApis` after the `ai` property:

```kotlin
    /** `GET/POST/DELETE /me/plan[/redeem]` (#186); `PlanRepository` is its only caller. */
    val plan: PlanApi get() = PlanApi(baseUrl(), http)
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, add `import com.taldro.app.plan.PlanRepository` and, directly after `val aiRepo: AiRepository = AiRepository(client, activeInventory)`:

```kotlin
    /** `GET/POST/DELETE /me/plan[/redeem]` (#186): shared by Settings' Plan group and the plan screen. */
    val plans: PlanRepository = PlanRepository(client)
```

- [ ] **Step 5: Run them, see them pass**

Run: `git add app/shared/src/commonMain/kotlin/com/taldro/app/plan/PlanKey.kt app/shared/src/commonMain/kotlin/com/taldro/app/plan/PlanRepository.kt app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt && git commit -m "feat(app): the three plan calls and the key that cannot print itself" && git push`

Run: `w0-build feat/app-plans-foundation 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.plan.PlanRepositoryTest"; echo "EXIT=$?"'`

Expected: `EXIT=0`.

- [ ] **Step 6: The mutations** (run in Task 5)

1. **MUST-RUN MA4** — `override suspend fun release(keyId: String): ApiResult<Unit> = client.call { plan.releasePlan() }` → `names_the_key_it_releases` fails on `assertEquals(HOME_KEY_ID, sent.query["key_id"])` (null). The generated `releasePlan` adds `key_id` only from its argument, so nothing else can put it back.
2. Not run — `RedeemRequest(key = key.reveal())` → `sends_the_key_once_in_the_body_with_every_space_and_line_break_removed` fails on the body.

- [ ] **Step 7: Format and commit**

Run: `w0-fmt feat/app-plans-foundation app/shared/src/commonMain/kotlin/com/taldro/app/plan/PlanKey.kt app/shared/src/commonMain/kotlin/com/taldro/app/plan/PlanRepository.kt app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt app/shared/src/commonTest/kotlin/com/taldro/app/fake/PlanFixtures.kt app/shared/src/commonTest/kotlin/com/taldro/app/plan/PlanRepositoryTest.kt | git apply`

If it printed a diff: `git add` those six paths, `git commit -m "style(app): ktlint format"`, `git push`.

---

## Task 3: THE wording table in Kotlin — `plan/PlanCopy.kt`

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/plan/PlanCopy.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/plan/PlanCopyTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/plan/PlanCopyMappingTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroError.kt` (`PlanRefused.message`)
- Branch: `feat/app-plans-foundation` (continues Task 2)

**Interfaces:** every constant and function named in decided question 1, under the web's names, plus:

```kotlin
enum class PlanContext { NONE, AI, JOIN, REGISTER, PROMOTE }
data class PlanView(val about: String, val aboutNote: String?, val status: String?, val seats: String?, val seatsNote: String?, val items: String, val itemsPercent: Int?, val itemsWarning: String?, val ai: String?, val aiNote: String?)
object PlanCopy {
    fun formatCount(n: Long): String
    fun planView(p: PlanDto, now: Instant = Clock.System.now()): PlanView
    fun refusalSentence(r: PlanRefusal, context: PlanContext = PlanContext.NONE, now: Instant = Clock.System.now()): String
    fun planRefusalLine(error: TaldroError, context: PlanContext = PlanContext.NONE, now: Instant = Clock.System.now()): String?
    fun offersPlanLink(error: TaldroError): Boolean
    fun keyRefusalLine(error: TaldroError): String
    fun releaseFailureLine(error: TaldroError): String
    fun keyAccepted(p: PlanDto, now: Instant = Clock.System.now()): String
    fun heldLine(h: HeldPlanDto, now: Instant = Clock.System.now()): String
}
```

- [ ] **Step 1: The failing tests — behaviour**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/plan/PlanCopyTest.kt`:

```kotlin
package com.taldro.app.plan

import com.taldro.app.api.generated.models.BillingPeriod
import com.taldro.app.api.generated.models.ItemsDto
import com.taldro.app.api.generated.models.PlanName
import com.taldro.app.api.generated.models.PlanSource
import com.taldro.app.api.generated.models.PlanStatus
import com.taldro.app.api.generated.models.SeatCount
import com.taldro.app.api.generated.models.SeatsDto
import com.taldro.app.fake.NOW
import com.taldro.app.fake.at
import com.taldro.app.fake.freePlan
import com.taldro.app.fake.heldPlan
import com.taldro.app.fake.lapsedPlan
import com.taldro.app.fake.planAi
import com.taldro.app.fake.teamsPlan
import com.taldro.app.net.PlanReason
import com.taldro.app.net.PlanRefusal
import com.taldro.app.net.TaldroError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The decisions of the wording table: which entry, for which state, with which numbers. `PlanCopyMappingTest`
 * pins every entry's characters; this file pins the choosing. It is `ui/web/src/plan/copy.test.ts`, case for
 * case, so the two clients decide alike as well as speak alike.
 *
 * Every date is at 12:00 UTC and every call passes [NOW] (2026-10-20T12:00:00Z), so `formatDate` gives the
 * same day in every zone and "1 Oct 2027" versus "1 Oct" is decided by the year alone.
 */
class PlanCopyTest {
    private val nbsp = " "

    private fun refused(
        reason: PlanReason,
        limit: Long? = null,
        used: Long? = null,
        adding: Long? = null,
        seats: Long? = null,
        resetsAt: String? = null,
        expiredAt: String? = null,
    ): TaldroError =
        TaldroError.PlanRefused(
            PlanRefusal(reason, limit, used, adding, seats, resetsAt?.let(::at), expiredAt?.let(::at)),
            403,
            "the API said this",
            "r1",
        )

    /**
     * One rule, and both clients print it: groups of three joined by a NO-BREAK SPACE, so a number never wraps.
     * Mutation: join with a plain space -> the `2 000` assertion fails on the character.
     */
    @Test
    fun groups_thousands_with_a_no_break_space() {
        assertEquals("0", PlanCopy.formatCount(0))
        assertEquals("999", PlanCopy.formatCount(999))
        assertEquals("2${nbsp}000", PlanCopy.formatCount(2000))
        assertEquals("18${nbsp}432", PlanCopy.formatCount(18432))
        assertEquals("1${nbsp}000${nbsp}000", PlanCopy.formatCount(1_000_000))
    }

    @Test
    fun says_free_for_personal_use_without_a_key() {
        val v = PlanCopy.planView(freePlan(), NOW)
        assertEquals(PlanCopy.FREE_ABOUT, v.about)
        assertNull(v.aboutNote)
        assertNull(v.status)
    }

    /**
     * The spec's own sentence, its singular and its Enterprise: one seat is "1 seat", and Enterprise's `0` is no
     * limit -- which the About line says by saying nothing.
     * Mutation: always print `, {n} seats` -> the Home assertion reads "1 seats".
     */
    @Test
    fun names_the_licensee_the_plan_and_its_seats_while_the_key_is_in_force() {
        assertEquals("Licensed to Acme GmbH — Teams, 8 seats", PlanCopy.planView(teamsPlan(), NOW).about)
        val home = teamsPlan().copy(plan = PlanName.HOME, seats = SeatsDto(counts = SeatCount.AI_USERS, of = 1, used = 0))
        assertEquals("Licensed to Acme GmbH — Home, 1 seat", PlanCopy.planView(home, NOW).about)
        val enterprise =
            teamsPlan().copy(plan = PlanName.ENTERPRISE, seats = SeatsDto(counts = SeatCount.MEMBERS, of = 0, used = 12))
        assertEquals("Licensed to Acme GmbH — Enterprise", PlanCopy.planView(enterprise, NOW).about)
        assertEquals("Active. Renews on 1 Oct 2027.", PlanCopy.planView(teamsPlan(), NOW).status)
    }

    /** In grace nothing changes, and the line says until when (spec, *Expiry and grace*). */
    @Test
    fun adds_the_grace_to_the_line_and_says_the_plan_renews_when_the_invoice_is_paid() {
        val grace =
            teamsPlan().copy(
                status = PlanStatus.GRACE,
                expiresAt = at("2026-10-01T12:00:00Z"),
                graceUntil = at("2026-10-15T12:00:00Z"),
            )
        val v = PlanCopy.planView(grace, NOW)
        assertEquals("Licensed to Acme GmbH — Teams, 8 seats — expired, grace until 15 Oct", v.about)
        assertEquals(
            "Your plan expired on 1 Oct; it renews when the invoice is paid. Nothing changes until 15 Oct.",
            v.status,
        )
    }

    /**
     * **MUST-RUN mutation MA3.** A lapsed key arrives as plan "free" WITH its licensee, so a client can say whose
     * plan it was. The About line follows the STATUS: Free, and a second line saying whose plan expired -- never
     * "Licensed to …" for a plan that no longer applies.
     * Mutation: `val inForce = p.licensee != null` in `planView` -> `about` reads "Licensed to Acme GmbH — Free"
     * and the first assertion fails. Nothing else sets `about`: `FREE_ABOUT` is replaced only inside the
     * `inForce` branch, and only `status` tells this body apart from one in force.
     */
    @Test
    fun shows_a_lapsed_key_as_free_and_says_whose_plan_expired() {
        val v = PlanCopy.planView(lapsedPlan(), NOW)
        assertEquals("Free, for personal use", v.about)
        assertEquals("Acme GmbH’s plan expired on 1 Oct.", v.aboutNote)
        assertEquals(
            "This plan lapsed on 15 Oct. AI is paused and the Free limit of 2${nbsp}000 items applies. " +
                "Nothing has been deleted.",
            v.status,
        )
        assertNull(v.seats)
    }

    @Test
    fun shows_a_key_that_has_not_started_as_free_with_when_it_starts() {
        val early =
            freePlan().copy(
                status = PlanStatus.NOT_YET_VALID,
                source = PlanSource.INSTANCE,
                redeemable = false,
                licensee = "Acme GmbH",
                startsAt = at("2026-11-01T12:00:00Z"),
                expiresAt = at("2027-11-01T12:00:00Z"),
                graceUntil = at("2027-11-15T12:00:00Z"),
            )
        val v = PlanCopy.planView(early, NOW)
        assertEquals(PlanCopy.FREE_ABOUT, v.about)
        assertEquals("Acme GmbH’s plan starts on 1 Nov.", v.aboutNote)
        assertEquals("This plan starts on 1 Nov. Until then the Free tier applies.", v.status)
    }

    @Test
    fun counts_members_who_can_edit_and_says_viewers_are_free() {
        val v = PlanCopy.planView(teamsPlan(), NOW)
        assertEquals("6 of 8 seats taken", v.seats)
        assertEquals(PlanCopy.SEATS_MEMBERS_NOTE, v.seatsNote)
    }

    /** Over is reachable only by a downgrade; it is reported, not punished (spec, *Seats*). */
    @Test
    fun says_so_when_more_can_edit_than_the_plan_has_seats() {
        val v = PlanCopy.planView(teamsPlan().copy(seats = SeatsDto(counts = SeatCount.MEMBERS, of = 8, used = 10)), NOW)
        assertEquals("10 of 8 seats taken", v.seats)
        assertEquals(
            "More members can edit than the plan has seats. Nobody has lost access, and nobody new can be made " +
                "an editor until fewer than 8 can edit.",
            v.seatsNote,
        )
    }

    @Test
    fun has_no_seat_limit_on_enterprise_and_a_singular_for_one() {
        fun enterprise(used: Long) =
            teamsPlan().copy(plan = PlanName.ENTERPRISE, seats = SeatsDto(counts = SeatCount.MEMBERS, of = 0, used = used))
        assertEquals("1 member who can edit, no seat limit", PlanCopy.planView(enterprise(1), NOW).seats)
        assertEquals("12 members who can edit, no seat limit", PlanCopy.planView(enterprise(12), NOW).seats)
    }

    /**
     * A Home seat is a person who uses AI, and it resets with the plan's period. Where AI is not counted, "0 of 2
     * people using AI" is false.
     * Mutation: drop the `ai == null` guard in `seatsOf` -> the last assertion reads a sentence.
     */
    @Test
    fun counts_the_people_who_use_ai_on_home_in_the_period_that_resets_it() {
        fun home(
            of: Int = 2,
            used: Long = 2,
            period: BillingPeriod = BillingPeriod.MONTH,
            withAi: Boolean = true,
        ) = teamsPlan().copy(
            plan = PlanName.HOME,
            seats = SeatsDto(counts = SeatCount.AI_USERS, of = of, used = used),
            ai = if (withAi) planAi(pooled = false, period = period) else null,
        )
        assertEquals("2 of 2 people using AI this month", PlanCopy.planView(home(), NOW).seats)
        assertEquals("A person takes a seat with their first AI action this month.", PlanCopy.planView(home(), NOW).seatsNote)
        assertEquals("2 of 2 people using AI this year", PlanCopy.planView(home(period = BillingPeriod.YEAR), NOW).seats)
        assertEquals("0 of 1 person using AI this month", PlanCopy.planView(home(of = 1, used = 0), NOW).seats)
        assertNull(PlanCopy.planView(home(withAi = false), NOW).seats)
    }

    @Test
    fun counts_the_items_against_the_limit_with_a_bar() {
        val v = PlanCopy.planView(teamsPlan(), NOW)
        assertEquals("18${nbsp}432 of 20${nbsp}000 items", v.items)
        assertEquals(92, v.itemsPercent)
        assertNull(v.itemsWarning)
    }

    /**
     * Exactly at the limit edits still work and creates do not; over it the server says `read_only`. Two
     * different warnings, and the server's flag -- not a recount -- decides the second.
     * Mutation: ignore `readOnly` and warn "full" whenever `used >= limit` -> the over assertion reads ITEMS_FULL.
     */
    @Test
    fun warns_at_the_limit_and_says_what_read_only_means_over_it() {
        val full = teamsPlan().copy(items = ItemsDto(limit = 20000, readOnly = false, used = 20000))
        assertEquals(PlanCopy.ITEMS_FULL, PlanCopy.planView(full, NOW).itemsWarning)
        val over = PlanCopy.planView(teamsPlan().copy(items = ItemsDto(limit = 20000, readOnly = true, used = 20412)), NOW)
        assertEquals(100, over.itemsPercent)
        assertEquals(
            "Over the limit, so everything on this plan is read-only: nothing can be added or changed until there " +
                "are 20${nbsp}000 or fewer. Nothing has been deleted, and export still works. Deleting items and " +
                "emptying the trash brings the count down.",
            over.itemsWarning,
        )
    }

    @Test
    fun draws_no_bar_where_there_is_no_limit() {
        val v = PlanCopy.planView(teamsPlan().copy(items = ItemsDto(limit = 0, readOnly = false, used = 18432)), NOW)
        assertEquals("18${nbsp}432 items, no limit", v.items)
        assertNull(v.itemsPercent)
        assertEquals(
            "1 item, no limit",
            PlanCopy.planView(teamsPlan().copy(items = ItemsDto(limit = 0, readOnly = false, used = 1)), NOW).items,
        )
    }

    /**
     * The spec's three answers: what is left and when more arrives, "No AI actions left until …" instead of a
     * zero, and nothing at all when the plan sells no AI.
     * Mutation: print `actionsLeft(0, …)` at zero -> the second assertion reads "0 AI actions left until 14 Nov".
     */
    @Test
    fun says_what_is_left_and_when_more_arrives_and_never_says_zero() {
        assertEquals("1${nbsp}741 AI actions left until 14 Nov", PlanCopy.planView(teamsPlan(), NOW).ai)
        assertEquals("No AI actions left until 14 Nov", PlanCopy.planView(teamsPlan().copy(ai = planAi(remaining = 0)), NOW).ai)
        assertEquals("1 AI action left until 14 Nov", PlanCopy.planView(teamsPlan().copy(ai = planAi(remaining = 1)), NOW).ai)
        assertNull(PlanCopy.planView(freePlan(), NOW).ai)
    }

    /** A yearly term and the grace have no next grant: `resets_at` is null (API decided question 27). */
    @Test
    fun names_no_date_when_no_more_arrives_this_term() {
        assertEquals("1${nbsp}741 AI actions left", PlanCopy.planView(teamsPlan().copy(ai = planAi(resetsAt = null)), NOW).ai)
        assertEquals(
            "No AI actions left on this plan",
            PlanCopy.planView(teamsPlan().copy(ai = planAi(remaining = 0, resetsAt = null)), NOW).ai,
        )
    }

    @Test
    fun says_whose_the_actions_are_and_that_an_unbounded_pool_is_not_counted() {
        assertEquals(PlanCopy.AI_POOLED, PlanCopy.planView(teamsPlan(), NOW).aiNote)
        assertEquals(PlanCopy.AI_PER_PERSON, PlanCopy.planView(teamsPlan().copy(ai = planAi(pooled = false)), NOW).aiNote)
        val unbounded = PlanCopy.planView(teamsPlan().copy(ai = planAi(remaining = null, granted = null, rolledOver = null)), NOW)
        assertEquals(PlanCopy.AI_UNLIMITED, unbounded.ai)
        assertNull(unbounded.aiNote)
    }

    /**
     * **MUST-RUN mutation MA2.** Each refusal is worded by its reason, and the spec names the pair that must never
     * read the same: a key this server cannot verify and a key another account holds are different problems
     * with different fixes.
     * Mutation: the `plan_key_signature` arm of `keyRefusalLine` returns `KEY_CLAIMED` -> the signature row fails
     * on `assertEquals(PlanCopy.KEY_SIGNATURE, …)`. Nothing else produces `KEY_SIGNATURE`: it is returned by that
     * arm and no other.
     */
    @Test
    fun words_every_key_refusal_by_its_reason_and_a_forged_key_never_reads_as_a_claimed_one() {
        val cases: List<Pair<TaldroError, String>> =
            listOf(
                TaldroError.BadRequest(400, "x", "r", reason = "plan_key_malformed") to PlanCopy.KEY_MALFORMED,
                TaldroError.Forbidden(403, "x", "r", reason = "plan_key_signature") to PlanCopy.KEY_SIGNATURE,
                TaldroError.Forbidden(403, "x", "r", reason = "plan_key_unknown_version") to PlanCopy.KEY_UNKNOWN_VERSION,
                TaldroError.Forbidden(403, "x", "r", reason = "plan_key_not_yet_valid") to PlanCopy.KEY_NOT_YET_VALID,
                TaldroError.Conflict("plan_key_claimed", 409, "x", "r") to PlanCopy.KEY_CLAIMED,
                TaldroError.Conflict("plan_key_superseded", 409, "x", "r") to PlanCopy.KEY_SUPERSEDED,
                TaldroError.Conflict("plan_instance_key", 409, "x", "r") to PlanCopy.INSTANCE_NOTE,
                TaldroError.PayloadTooLarge(413, "x", "r") to PlanCopy.KEY_MALFORMED,
                TaldroError.Server(501, "x", "r") to PlanCopy.KEY_UNAVAILABLE,
                TaldroError.BadRequest(400, "x", "r") to PlanCopy.KEY_FAILED,
                TaldroError.Forbidden(403, "x", "r", reason = "token_read_only") to PlanCopy.KEY_FAILED,
                TaldroError.Conflict("something_new", 409, "x", "r") to PlanCopy.KEY_FAILED,
                TaldroError.Server(502, "x", "r") to PlanCopy.KEY_FAILED,
                TaldroError.Network(IllegalStateException("offline")) to PlanCopy.KEY_FAILED,
                TaldroError.Timeout(null, "slow", null) to PlanCopy.KEY_FAILED,
                TaldroError.RateLimited(1800, 429, "x", "r") to "Too many tries from here. Try again in 30 minutes.",
            )
        cases.forEach { (error, line) -> assertEquals(line, PlanCopy.keyRefusalLine(error), "${error.code} $error") }
        assertNotEquals(PlanCopy.KEY_SIGNATURE, PlanCopy.KEY_CLAIMED)
    }

    /**
     * The redemption limit is per address and an hour long by default, so the wait is minutes: "in 1800 seconds"
     * is a sum, not an answer.
     * Mutation: always print seconds -> the 1800 assertion reads "in 1800 seconds".
     */
    @Test
    fun says_how_long_to_wait_in_words_a_person_reads() {
        assertEquals("Too many tries from here. Try again shortly.", PlanCopy.keyRateLimited(null))
        assertEquals("Too many tries from here. Try again shortly.", PlanCopy.keyRateLimited(0))
        assertEquals("Too many tries from here. Try again in 1 second.", PlanCopy.keyRateLimited(1))
        assertEquals("Too many tries from here. Try again in 42 seconds.", PlanCopy.keyRateLimited(42))
        assertEquals("Too many tries from here. Try again in a minute.", PlanCopy.keyRateLimited(60))
        assertEquals("Too many tries from here. Try again in 2 minutes.", PlanCopy.keyRateLimited(61))
        assertEquals("Too many tries from here. Try again in 30 minutes.", PlanCopy.keyRateLimited(1800))
    }

    @Test
    fun reads_a_failed_removal_the_same_way_and_a_lapsed_key_accepted_says_so() {
        assertEquals(PlanCopy.INSTANCE_NOTE, PlanCopy.releaseFailureLine(TaldroError.Conflict("plan_instance_key", 409, "x", "r")))
        assertEquals(PlanCopy.KEY_UNAVAILABLE, PlanCopy.releaseFailureLine(TaldroError.Server(501, "x", "r")))
        assertEquals(PlanCopy.REMOVE_FAILED, PlanCopy.releaseFailureLine(TaldroError.Server(500, "x", "r")))
        assertEquals(PlanCopy.REMOVE_FAILED, PlanCopy.releaseFailureLine(TaldroError.Network(IllegalStateException("x"))))
        assertEquals(PlanCopy.KEY_ACCEPTED, PlanCopy.keyAccepted(teamsPlan(), NOW))
        assertEquals("Plan key accepted, but Acme GmbH’s plan expired on 1 Oct.", PlanCopy.keyAccepted(lapsedPlan(), NOW))
    }

    /**
     * One reason, three situations, told apart by the numbers the refusal carries: an import says what it would
     * add, over the limit says read-only, at the limit says there is no room.
     * Mutation: drop the `used > limit` branch -> the over assertion reads the "no room" sentence.
     */
    @Test
    fun words_the_item_limit_from_the_numbers_it_carries() {
        assertEquals(
            "No room for more items: the plan covering this inventory allows 2${nbsp}000, and all of them are in " +
                "use. Deleting items and emptying the trash makes room.",
            PlanCopy.planRefusalLine(refused(PlanReason.ITEMS_EXCEEDED, limit = 2000, used = 2000), now = NOW),
        )
        assertEquals(
            "This inventory is read-only for now: its plan allows 2${nbsp}000 items and 2${nbsp}104 are in use. " +
                "Nothing has been deleted, and export still works. Deleting items and emptying the trash makes it " +
                "editable again.",
            PlanCopy.planRefusalLine(refused(PlanReason.ITEMS_EXCEEDED, limit = 2000, used = 2104), now = NOW),
        )
        assertEquals(
            "This archive holds 600 items, and your plan allows 2${nbsp}000 with 1${nbsp}500 already in use.",
            PlanCopy.planRefusalLine(refused(PlanReason.ITEMS_EXCEEDED, limit = 2000, used = 1500, adding = 600), now = NOW),
        )
        assertEquals(PlanCopy.ITEMS_REFUSED, PlanCopy.planRefusalLine(refused(PlanReason.ITEMS_EXCEEDED), now = NOW))
    }

    /**
     * The same `plan_seats_used` from four routes means four things, and only the screen knows which (web plan,
     * decided question 5).
     * Mutation: ignore `context` -> every row but the last two reads `SEATS_REFUSED`.
     */
    @Test
    fun words_a_seat_refusal_by_the_screen_it_happened_on() {
        val seats = refused(PlanReason.SEATS_USED, seats = 8, used = 8)
        assertEquals(PlanCopy.AI_SEATS_TAKEN, PlanCopy.planRefusalLine(seats, PlanContext.AI, NOW))
        assertEquals(PlanCopy.SEATS_JOIN_REFUSED, PlanCopy.planRefusalLine(seats, PlanContext.JOIN, NOW))
        assertEquals(PlanCopy.SEATS_REGISTER_REFUSED, PlanCopy.planRefusalLine(seats, PlanContext.REGISTER, NOW))
        assertEquals(
            "Every seat on this inventory’s plan is taken (8 of 8). Make someone a viewer or remove them to free a " +
                "seat, or add seats to the plan.",
            PlanCopy.planRefusalLine(seats, PlanContext.PROMOTE, NOW),
        )
        assertEquals(PlanCopy.SEATS_REFUSED, PlanCopy.planRefusalLine(seats, PlanContext.NONE, NOW))
        assertEquals(PlanCopy.SEATS_REFUSED, PlanCopy.planRefusalLine(refused(PlanReason.SEATS_USED), PlanContext.PROMOTE, NOW))
    }

    @Test
    fun words_the_three_ai_refusals_and_leaves_every_other_failure_alone() {
        assertEquals(
            "No AI actions left until 14 Nov",
            PlanCopy.planRefusalLine(refused(PlanReason.ALLOWANCE_USED, resetsAt = "2026-11-14T12:00:00Z"), PlanContext.AI, NOW),
        )
        assertEquals(
            "No AI actions left on this plan",
            PlanCopy.planRefusalLine(refused(PlanReason.ALLOWANCE_USED), PlanContext.AI, NOW),
        )
        assertEquals(
            "The plan that paid for AI here expired on 1 Oct, so AI is paused.",
            PlanCopy.planRefusalLine(refused(PlanReason.EXPIRED, expiredAt = "2026-10-01T12:00:00Z"), PlanContext.AI, NOW),
        )
        assertEquals(PlanCopy.AI_LAPSED, PlanCopy.planRefusalLine(refused(PlanReason.EXPIRED), PlanContext.AI, NOW))
        assertEquals(PlanCopy.AI_NOT_INCLUDED, PlanCopy.planRefusalLine(refused(PlanReason.NO_AI), PlanContext.AI, NOW))
        assertNull(PlanCopy.planRefusalLine(TaldroError.Forbidden(403, "x", "r", reason = "ai_allowance_used"), PlanContext.AI, NOW))
        assertNull(PlanCopy.planRefusalLine(TaldroError.Forbidden(403, "x", "r", reason = "plan_item_limit"), now = NOW))
        assertNull(PlanCopy.planRefusalLine(TaldroError.Conflict("plan_key_claimed", 409, "x", "r"), now = NOW))
    }

    /** The reader's own plan is the lever for items and AI, never for a seat on somebody else's plan. */
    @Test
    fun offers_the_way_to_the_plan_only_where_the_plan_is_the_lever() {
        assertTrue(PlanCopy.offersPlanLink(refused(PlanReason.ITEMS_EXCEEDED)))
        assertTrue(PlanCopy.offersPlanLink(refused(PlanReason.ALLOWANCE_USED)))
        assertTrue(PlanCopy.offersPlanLink(refused(PlanReason.EXPIRED)))
        assertTrue(PlanCopy.offersPlanLink(refused(PlanReason.NO_AI)))
        assertFalse(PlanCopy.offersPlanLink(refused(PlanReason.SEATS_USED)))
        assertFalse(PlanCopy.offersPlanLink(TaldroError.Forbidden(403, "x", "r", reason = "token_read_only")))
    }

    @Test
    fun names_each_key_by_its_plan_licensee_and_term_and_its_state_when_it_is_not_in_force() {
        assertEquals("Teams — Acme GmbH, until 1 Oct 2027", PlanCopy.heldLine(heldPlan(), NOW))
        assertEquals(
            "Teams — Acme GmbH, until 1 Oct (expired, in grace)",
            PlanCopy.heldLine(heldPlan(status = PlanStatus.GRACE, expiresAt = at("2026-10-01T12:00:00Z")), NOW),
        )
        assertEquals(
            "Teams — Acme GmbH, until 1 Oct (expired)",
            PlanCopy.heldLine(heldPlan(status = PlanStatus.LAPSED, expiresAt = at("2026-10-01T12:00:00Z")), NOW),
        )
        assertEquals(
            "Home — Acme GmbH, until 1 Nov 2027 (not started yet)",
            PlanCopy.heldLine(
                heldPlan(plan = PlanName.HOME, status = PlanStatus.NOT_YET_VALID, expiresAt = at("2027-11-01T12:00:00Z")),
                NOW,
            ),
        )
    }

    /** The confirmation says the one thing that makes removing safe: it can be pasted back. */
    @Test
    fun names_the_key_a_removal_is_about_and_says_it_can_be_pasted_back() {
        val h = heldPlan(plan = PlanName.HOME, licensee = "The Schauers")
        assertEquals("Remove the Home key for The Schauers", PlanCopy.removeActionLabel(h))
        assertEquals(
            "This account stops using Home for The Schauers on this server. Nothing is deleted and nothing is " +
                "reset: paste the same key again at any time and the plan picks up where it left off.",
            PlanCopy.removeBody(h),
        )
    }

    /**
     * Every surface that prints `error.message` speaks the plan's words because the message IS the sentence
     * (plans plan, decided question 6). The API's words stay on `apiMessage` and nothing shows them.
     * Mutation: `override val message: String get() = apiMessage` in `PlanRefused` -> the first assertion reads
     * "the API said this".
     */
    @Test
    fun a_plan_refusal_s_message_is_the_plan_s_sentence() {
        val over = refused(PlanReason.ITEMS_EXCEEDED, limit = 2000, used = 2104)
        assertEquals(PlanCopy.itemsOverRefused(2000, 2104), over.message)
        assertEquals("the API said this", (over as TaldroError.PlanRefused).apiMessage)
        assertEquals(PlanCopy.SEATS_REFUSED, refused(PlanReason.SEATS_USED, seats = 8, used = 8).message)
        assertEquals("forbidden", over.code)
    }
}
```

- [ ] **Step 2: The failing tests — every entry, character for character**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/plan/PlanCopyMappingTest.kt`:

```kotlin
package com.taldro.app.plan

import com.taldro.app.api.generated.models.PlanName
import com.taldro.app.api.generated.models.PlanStatus
import com.taldro.app.fake.NOW
import com.taldro.app.fake.at
import com.taldro.app.fake.heldPlan
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * All 95 entries of the wording table (`docs/superpowers/plans/2026-09-21-plans-web.md`, decided question 1),
 * pinned against `PlanCopy` by id, in the table's order, character for character: U+00A0 in numbers, U+2019 in
 * "Acme GmbH’s", U+2014 in the About line.
 *
 * This file is the reason the two clients are one product. The strings were written once, in the web lane's
 * plan, and are copied here; a test that merely asserted "some message appears" would let the two drift apart,
 * and the drift would be invisible on either client alone. A string that has to change changes in that table
 * and in `ui/web/src/plan/copy.ts` in the same week, or it does not change.
 * Mutation: change any one character of any entry in `PlanCopy` -> the assertion under its id fails.
 */
class PlanCopyMappingTest {
    private val nbsp = " "
    private val oct1 = at("2026-10-01T12:00:00Z")
    private val oct15 = at("2026-10-15T12:00:00Z")
    private val nov1 = at("2026-11-01T12:00:00Z")
    private val nov14 = at("2026-11-14T12:00:00Z")
    private val oct1next = at("2027-10-01T12:00:00Z")

    @Test
    fun plan_names_and_the_about_line() {
        assertEquals("Free", PlanCopy.PLAN_NAMES[PlanName.FREE]) // plan.name.free
        assertEquals("Home", PlanCopy.PLAN_NAMES[PlanName.HOME]) // plan.name.home
        assertEquals("Teams", PlanCopy.PLAN_NAMES[PlanName.TEAMS]) // plan.name.teams
        assertEquals("Enterprise", PlanCopy.PLAN_NAMES[PlanName.ENTERPRISE]) // plan.name.enterprise
        assertEquals("Free, for personal use", PlanCopy.FREE_ABOUT) // plan.about.free
        assertEquals("Licensed to Acme GmbH — Teams, 8 seats", PlanCopy.licensedLine("Acme GmbH", PlanName.TEAMS, 8)) // plan.about.licensed
        assertEquals("Licensed to Acme GmbH — Home, 1 seat", PlanCopy.licensedLine("Acme GmbH", PlanName.HOME, 1)) // plan.about.licensed_one_seat
        assertEquals("Licensed to Acme GmbH — Enterprise", PlanCopy.licensedLine("Acme GmbH", PlanName.ENTERPRISE, 0)) // plan.about.licensed_no_seat_limit
        assertEquals("Licensed to Acme GmbH — Enterprise", PlanCopy.licensedLine("Acme GmbH", PlanName.ENTERPRISE, null)) // plan.about.licensed_no_seat_limit
        assertEquals(" — expired, grace until 15 Oct", PlanCopy.graceSuffix(oct15, NOW)) // plan.about.grace_suffix
        assertEquals("Acme GmbH’s plan expired on 1 Oct.", PlanCopy.lapsedNote("Acme GmbH", oct1, NOW)) // plan.about.lapsed_note
        assertEquals("Acme GmbH’s plan starts on 1 Nov.", PlanCopy.notYetValidNote("Acme GmbH", nov1, NOW)) // plan.about.not_yet_valid_note
    }

    @Test
    fun the_status_line() {
        assertEquals("Active. Renews on 1 Oct 2027.", PlanCopy.activeStatus(oct1next, NOW)) // plan.status.active
        assertEquals(
            "Your plan expired on 1 Oct; it renews when the invoice is paid. Nothing changes until 15 Oct.",
            PlanCopy.graceStatus(oct1, oct15, NOW),
        ) // plan.status.grace
        assertEquals(
            "This plan lapsed on 15 Oct. AI is paused and the Free limit of 2${nbsp}000 items applies. Nothing has been deleted.",
            PlanCopy.lapsedStatus(oct15, 2000, NOW),
        ) // plan.status.lapsed
        assertEquals("This plan starts on 1 Nov. Until then the Free tier applies.", PlanCopy.notYetValidStatus(nov1, NOW)) // plan.status.not_yet_valid
    }

    @Test
    fun seats() {
        assertEquals("Seats", PlanCopy.SEATS_HEADING) // plan.seats.heading
        assertEquals("6 of 8 seats taken", PlanCopy.membersSeats(6, 8)) // plan.seats.members
        assertEquals("A seat is a member who can edit. Viewers are free.", PlanCopy.SEATS_MEMBERS_NOTE) // plan.seats.members_note
        assertEquals("12 members who can edit, no seat limit", PlanCopy.membersNoLimit(12)) // plan.seats.members_no_limit
        assertEquals("1 member who can edit, no seat limit", PlanCopy.membersNoLimit(1)) // plan.seats.members_no_limit_one
        assertEquals(
            "More members can edit than the plan has seats. Nobody has lost access, and nobody new can be made an editor until fewer than 8 can edit.",
            PlanCopy.seatsOver(8),
        ) // plan.seats.over
        assertEquals("2 of 2 people using AI this month", PlanCopy.aiUsersSeats(2, 2, PlanCopy.THIS_MONTH)) // plan.seats.ai_users
        assertEquals("0 of 1 person using AI this month", PlanCopy.aiUsersSeats(0, 1, PlanCopy.THIS_MONTH)) // plan.seats.ai_users_one_seat
        assertEquals("A person takes a seat with their first AI action this year.", PlanCopy.aiUsersNote(PlanCopy.THIS_YEAR)) // plan.seats.ai_users_note
        assertEquals("this month", PlanCopy.THIS_MONTH) // plan.period.this_month
        assertEquals("this year", PlanCopy.THIS_YEAR) // plan.period.this_year
    }

    @Test
    fun items() {
        assertEquals("Items", PlanCopy.ITEMS_HEADING) // plan.items.heading
        assertEquals("18${nbsp}432 of 20${nbsp}000 items", PlanCopy.itemsCount(18432, 20000)) // plan.items.count
        assertEquals("18${nbsp}432 items, no limit", PlanCopy.itemsNoLimit(18432)) // plan.items.no_limit
        assertEquals("1 item, no limit", PlanCopy.itemsNoLimit(1)) // plan.items.no_limit_one
        assertEquals("Items used", PlanCopy.ITEMS_BAR_LABEL) // plan.items.bar_label
        assertEquals(
            "At the limit: new items cannot be added until some are deleted and the trash is emptied.",
            PlanCopy.ITEMS_FULL,
        ) // plan.items.full
        assertEquals(
            "Over the limit, so everything on this plan is read-only: nothing can be added or changed until there are 20${nbsp}000 or fewer. Nothing has been deleted, and export still works. Deleting items and emptying the trash brings the count down.",
            PlanCopy.itemsOver(20000),
        ) // plan.items.over
    }

    @Test
    fun ai() {
        assertEquals("AI", PlanCopy.AI_HEADING) // plan.ai.heading
        assertEquals("1${nbsp}741 AI actions left until 14 Nov", PlanCopy.actionsLeft(1741, nov14, NOW)) // plan.ai.left
        assertEquals("1 AI action left until 14 Nov", PlanCopy.actionsLeft(1, nov14, NOW)) // plan.ai.left_one
        assertEquals("1${nbsp}741 AI actions left", PlanCopy.actionsLeft(1741, null, NOW)) // plan.ai.left_no_reset
        assertEquals("1 AI action left", PlanCopy.actionsLeft(1, null, NOW)) // plan.ai.left_one_no_reset
        assertEquals("No AI actions left until 14 Nov", PlanCopy.noActionsLeft(nov14, NOW)) // plan.ai.none_left
        assertEquals("No AI actions left on this plan", PlanCopy.noActionsLeft(null, NOW)) // plan.ai.none_left_no_reset
        assertEquals("AI actions are not counted on this plan.", PlanCopy.AI_UNLIMITED) // plan.ai.unlimited
        assertEquals("Shared by everyone on this plan.", PlanCopy.AI_POOLED) // plan.ai.pooled
        assertEquals("Each person on this plan has their own.", PlanCopy.AI_PER_PERSON) // plan.ai.per_person
        assertEquals("The plan that paid for AI here has expired, so AI is paused.", PlanCopy.AI_LAPSED) // plan.ai.lapsed
        assertEquals("Your plan has expired, so AI is paused.", PlanCopy.AI_LAPSED_ACCOUNT) // plan.ai.lapsed_account
        assertEquals("The plan that paid for AI here expired on 1 Oct, so AI is paused.", PlanCopy.aiExpired(oct1, NOW)) // plan.ai.expired
        assertEquals("Every AI seat on this plan is taken by someone else.", PlanCopy.AI_SEATS_TAKEN) // plan.ai.seats_taken
        assertEquals("The plan covering this inventory does not include AI.", PlanCopy.AI_NOT_INCLUDED) // plan.ai.not_included
        assertEquals("Your plan does not include AI.", PlanCopy.AI_NOT_INCLUDED_ACCOUNT) // plan.ai.not_included_account
    }

    @Test
    fun refusals_on_existing_screens() {
        assertEquals(
            "No room for more items: the plan covering this inventory allows 2${nbsp}000, and all of them are in use. Deleting items and emptying the trash makes room.",
            PlanCopy.itemsFullRefused(2000),
        ) // plan.refusal.items_full
        assertEquals(
            "This inventory is read-only for now: its plan allows 2${nbsp}000 items and 2${nbsp}104 are in use. Nothing has been deleted, and export still works. Deleting items and emptying the trash makes it editable again.",
            PlanCopy.itemsOverRefused(2000, 2104),
        ) // plan.refusal.items_over
        assertEquals(
            "This archive holds 600 items, and your plan allows 2${nbsp}000 with 1${nbsp}500 already in use.",
            PlanCopy.itemsImportRefused(600, 2000, 1500),
        ) // plan.refusal.items_import
        assertEquals("No room for more items on the plan covering this inventory.", PlanCopy.ITEMS_REFUSED) // plan.refusal.items
        assertEquals(
            "Every seat on this inventory’s plan is taken, so you cannot join as someone who can edit. Ask an owner to free a seat, or to invite you as a viewer.",
            PlanCopy.SEATS_JOIN_REFUSED,
        ) // plan.refusal.seats_join
        assertEquals(
            "Every seat on that inventory’s plan is taken, so this invite cannot be used right now and no account was created. Ask whoever invited you to free a seat, or to send a viewer invite.",
            PlanCopy.SEATS_REGISTER_REFUSED,
        ) // plan.refusal.seats_register
        assertEquals(
            "Every seat on this inventory’s plan is taken (8 of 8). Make someone a viewer or remove them to free a seat, or add seats to the plan.",
            PlanCopy.seatsPromoteRefused(8, 8),
        ) // plan.refusal.seats_promote
        assertEquals("Every seat on this inventory’s plan is taken.", PlanCopy.SEATS_REFUSED) // plan.refusal.seats
        assertEquals("See your plan", PlanCopy.PLAN_LINK) // plan.refusal.link
    }

    @Test
    fun the_plan_screen_and_the_settings_group() {
        assertEquals("Your plan", PlanCopy.PLAN_TITLE) // plan.page.title
        assertEquals("Plans are not available on this server yet.", PlanCopy.PLAN_UNAVAILABLE) // plan.page.unavailable
        assertEquals("Plan", PlanCopy.PLAN_CARD_TITLE) // plan.card.title
        assertEquals("Plan details and key", PlanCopy.PLAN_CARD_LINK) // plan.card.link
    }

    @Test
    fun entering_a_key() {
        assertEquals("Enter a plan key", PlanCopy.KEY_HEADING) // plan.key.heading
        assertEquals("Plan key", PlanCopy.KEY_LABEL) // plan.key.label
        assertEquals("Paste the key from your mail. Spaces and line breaks are removed.", PlanCopy.KEY_DESCRIPTION) // plan.key.description
        assertEquals("taldro-plan-v1.…", PlanCopy.KEY_PLACEHOLDER) // plan.key.placeholder
        assertEquals("Use this key", PlanCopy.KEY_SUBMIT) // plan.key.submit
        assertEquals("Checking the key…", PlanCopy.KEY_SUBMITTING) // plan.key.submitting
        assertEquals(
            "Bought Home or Teams? The key arrives by mail. Paste it here to use the plan on this account.",
            PlanCopy.KEY_HINT_FREE,
        ) // plan.key.hint_free
        assertEquals(
            "A renewal arrives as a new key. Paste it here and it takes over from the one it renews.",
            PlanCopy.KEY_HINT_RENEWAL,
        ) // plan.key.hint_renewal
        assertEquals("Plan key accepted.", PlanCopy.KEY_ACCEPTED) // plan.key.accepted
        assertEquals("Plan key accepted, but Acme GmbH’s plan expired on 1 Oct.", PlanCopy.keyAcceptedLapsed("Acme GmbH", oct1, NOW)) // plan.key.accepted_lapsed
        assertEquals(
            "This server’s plan is set by its operator and covers every account here. There is no key to enter.",
            PlanCopy.INSTANCE_NOTE,
        ) // plan.key.instance
    }

    @Test
    fun key_refusals() {
        assertEquals(
            "That is not a plan key. Paste the whole key from your mail; it starts with taldro-plan-v1.",
            PlanCopy.KEY_MALFORMED,
        ) // plan.key.refusal.malformed
        assertEquals(
            "This key could not be verified. Check that the whole key was pasted exactly as it arrived.",
            PlanCopy.KEY_SIGNATURE,
        ) // plan.key.refusal.signature
        assertEquals("This key needs a newer version of taldro than this server runs.", PlanCopy.KEY_UNKNOWN_VERSION) // plan.key.refusal.unknown_version
        assertEquals("This key’s term has not started yet. Enter it on or after its start date.", PlanCopy.KEY_NOT_YET_VALID) // plan.key.refusal.not_yet_valid
        assertEquals(
            "This key is already in use by another account. If that is a mistake, reply to the mail the key came in.",
            PlanCopy.KEY_CLAIMED,
        ) // plan.key.refusal.claimed
        assertEquals(
            "This account already uses a newer key for the same plan, so this older one was not applied.",
            PlanCopy.KEY_SUPERSEDED,
        ) // plan.key.refusal.superseded
        assertEquals("Too many tries from here. Try again in 42 seconds.", PlanCopy.keyRateLimited(42)) // plan.key.refusal.rate_limited
        assertEquals("Plan keys cannot be entered on this server yet.", PlanCopy.KEY_UNAVAILABLE) // plan.key.refusal.unavailable
        assertEquals("The key could not be checked just now. Try again in a moment.", PlanCopy.KEY_FAILED) // plan.key.refusal.failed
    }

    @Test
    fun keys_held_and_removing_one() {
        val teams = heldPlan(expiresAt = oct1next)
        assertEquals("Your plan keys", PlanCopy.HELD_HEADING) // plan.held.heading
        assertEquals("Teams — Acme GmbH, until 1 Oct 2027", PlanCopy.heldLine(teams, NOW)) // plan.held.row
        assertEquals(
            "Teams — Acme GmbH, until 1 Oct (expired, in grace)",
            PlanCopy.heldLine(heldPlan(status = PlanStatus.GRACE, expiresAt = oct1), NOW),
        ) // plan.held.status.grace
        assertEquals(
            "Teams — Acme GmbH, until 1 Oct (expired)",
            PlanCopy.heldLine(heldPlan(status = PlanStatus.LAPSED, expiresAt = oct1), NOW),
        ) // plan.held.status.lapsed
        assertEquals(
            "Teams — Acme GmbH, until 1 Nov (not started yet)",
            PlanCopy.heldLine(heldPlan(status = PlanStatus.NOT_YET_VALID, expiresAt = nov1), NOW),
        ) // plan.held.status.not_yet_valid
        assertEquals("Remove key…", PlanCopy.REMOVE_ACTION) // plan.remove.action
        assertEquals("Remove the Teams key for Acme GmbH", PlanCopy.removeActionLabel(teams)) // plan.remove.action_label
        assertEquals("Remove this plan key?", PlanCopy.REMOVE_TITLE) // plan.remove.title
        assertEquals(
            "This account stops using Teams for Acme GmbH on this server. Nothing is deleted and nothing is reset: paste the same key again at any time and the plan picks up where it left off.",
            PlanCopy.removeBody(teams),
        ) // plan.remove.body
        assertEquals("Remove key", PlanCopy.REMOVE_CONFIRM) // plan.remove.confirm
        assertEquals("Plan key removed. Paste it again at any time to use the plan here.", PlanCopy.KEY_REMOVED) // plan.remove.done
        assertEquals("That key was already removed.", PlanCopy.KEY_ALREADY_REMOVED) // plan.remove.already
        assertEquals("The key could not be removed just now. Try again in a moment.", PlanCopy.REMOVE_FAILED) // plan.remove.failed
    }
}
```

Several of these lines pass 120 characters once indented: break them as *Conventions for every task* says — a literal only with `+` at a space, the `// plan.…` id comment kept on the assertion it names.

- [ ] **Step 3: Run them, see them fail**

Run: `git add app/shared/src/commonTest/kotlin/com/taldro/app/plan/PlanCopyTest.kt app/shared/src/commonTest/kotlin/com/taldro/app/plan/PlanCopyMappingTest.kt && git commit -m "test(app): the plans wording table, mapped from the web's, red first" && git push`

Run: `w0-build feat/app-plans-foundation 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.plan.PlanCopy*"; echo "EXIT=$?"'`

Expected: `EXIT=1` — `Unresolved reference 'PlanCopy'`, `'PlanContext'`.

- [ ] **Step 4: The table**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/plan/PlanCopy.kt`:

```kotlin
package com.taldro.app.plan

import com.taldro.app.api.generated.models.BillingPeriod
import com.taldro.app.api.generated.models.HeldPlanDto
import com.taldro.app.api.generated.models.PlanDto
import com.taldro.app.api.generated.models.PlanName
import com.taldro.app.api.generated.models.PlanStatus
import com.taldro.app.api.generated.models.SeatCount
import com.taldro.app.net.PlanReason
import com.taldro.app.net.PlanRefusal
import com.taldro.app.net.TaldroError
import com.taldro.app.ui.text.formatDate
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Which screen a `plan_seats_used` came from: the body cannot say (web plan, decided question 5). `AI` is a draft
 * or a question; `NONE` is any other screen.
 */
enum class PlanContext { NONE, AI, JOIN, REGISTER, PROMOTE }

/** `GET /me/plan` as the lines the plan screen and the Settings group print. */
data class PlanView(
    val about: String,
    val aboutNote: String?,
    val status: String?,
    val seats: String?,
    val seatsNote: String?,
    val items: String,
    /** 0-100 for the bar; null where there is no limit and so no bar. */
    val itemsPercent: Int?,
    val itemsWarning: String?,
    val ai: String?,
    val aiNote: String?,
)

/**
 * Every user-visible word about plans, seats, item limits, AI allowances and plan keys, in one object.
 *
 * **Nothing here is written on this side.** This is the wording table of issue #186 --
 * `docs/superpowers/plans/2026-09-21-plans-web.md`, decided question 1, 95 entries -- under the SAME names
 * `ui/web/src/plan/copy.ts` uses, so the two files can be read side by side and every difference is a defect.
 * `PlanCopyMappingTest` pins every entry by id. A change here is a change to that table and to the web's file,
 * in the same week.
 *
 * Numbers go through [formatCount] and dates through `ui/text/Dates.kt`'s `formatDate`, which the web's
 * `formatDate` mirrors, so both clients print the same characters for the same value.
 */
@Suppress("TooManyFunctions", "LargeClass") // One table; splitting it would split what the mapping test reads as one.
object PlanCopy {
    // --- numbers ---

    /** Groups of three joined by a NO-BREAK SPACE (U+00A0): "18 432", "2 000". Never wraps across two lines. */
    fun formatCount(n: Long): String = n.toString().reversed().chunked(3).joinToString(" ").reversed()

    // --- plan names and the About line ---

    val PLAN_NAMES: Map<PlanName, String> =
        mapOf(
            PlanName.FREE to "Free",
            PlanName.HOME to "Home",
            PlanName.TEAMS to "Teams",
            PlanName.ENTERPRISE to "Enterprise",
        )

    private fun name(plan: PlanName): String = PLAN_NAMES.getValue(plan)

    /** Every plan not in force: none, lapsed, not yet valid. The strategy's own words. */
    const val FREE_ABOUT: String = "Free, for personal use"

    /** `seats` 0 (Enterprise) or null says nothing about seats: there is no limit to state. */
    fun licensedLine(
        licensee: String,
        plan: PlanName,
        seats: Int?,
    ): String {
        val head = "Licensed to $licensee — ${name(plan)}"
        if (seats == null || seats == 0) return head
        return if (seats == 1) "$head, 1 seat" else "$head, ${formatCount(seats.toLong())} seats"
    }

    /** Appended to the licensed line in grace: nothing has changed yet, and this says until when. */
    fun graceSuffix(
        graceUntil: Instant,
        now: Instant = Clock.System.now(),
    ): String = " — expired, grace until ${formatDate(graceUntil, now)}"

    fun lapsedNote(
        licensee: String,
        expiresAt: Instant,
        now: Instant = Clock.System.now(),
    ): String = "$licensee’s plan expired on ${formatDate(expiresAt, now)}."

    fun notYetValidNote(
        licensee: String,
        startsAt: Instant,
        now: Instant = Clock.System.now(),
    ): String = "$licensee’s plan starts on ${formatDate(startsAt, now)}."

    // --- the status line ---

    fun activeStatus(
        expiresAt: Instant,
        now: Instant = Clock.System.now(),
    ): String = "Active. Renews on ${formatDate(expiresAt, now)}."

    /** The spec's own sentence for the grace, and the date the grace ends. */
    fun graceStatus(
        expiresAt: Instant,
        graceUntil: Instant,
        now: Instant = Clock.System.now(),
    ): String =
        "Your plan expired on ${formatDate(expiresAt, now)}; it renews when the invoice is paid. " +
            "Nothing changes until ${formatDate(graceUntil, now)}."

    /** When it lapsed and what changed: AI pauses, the Free limit applies, nothing is deleted. */
    fun lapsedStatus(
        lapsedOn: Instant,
        freeLimit: Long,
        now: Instant = Clock.System.now(),
    ): String =
        "This plan lapsed on ${formatDate(lapsedOn, now)}. AI is paused and the Free limit of " +
            "${formatCount(freeLimit)} items applies. Nothing has been deleted."

    fun notYetValidStatus(
        startsAt: Instant,
        now: Instant = Clock.System.now(),
    ): String = "This plan starts on ${formatDate(startsAt, now)}. Until then the Free tier applies."

    // --- seats ---

    const val SEATS_HEADING: String = "Seats"
    const val SEATS_MEMBERS_NOTE: String = "A seat is a member who can edit. Viewers are free."
    const val THIS_MONTH: String = "this month"
    const val THIS_YEAR: String = "this year"

    fun membersSeats(
        used: Long,
        of: Long,
    ): String = "${formatCount(used)} of ${formatCount(of)} seats taken"

    fun membersNoLimit(used: Long): String =
        if (used == 1L) "1 member who can edit, no seat limit" else "${formatCount(used)} members who can edit, no seat limit"

    /** Reachable only by a downgrade or a reissue with fewer seats. Reported, never punished. */
    fun seatsOver(of: Long): String =
        "More members can edit than the plan has seats. Nobody has lost access, and nobody new can be made an " +
            "editor until fewer than ${formatCount(of)} can edit."

    fun aiUsersSeats(
        used: Long,
        of: Long,
        period: String,
    ): String =
        if (of == 1L) {
            "${formatCount(used)} of 1 person using AI $period"
        } else {
            "${formatCount(used)} of ${formatCount(of)} people using AI $period"
        }

    fun aiUsersNote(period: String): String = "A person takes a seat with their first AI action $period."

    // --- items ---

    const val ITEMS_HEADING: String = "Items"
    const val ITEMS_BAR_LABEL: String = "Items used"

    /** Exactly at the limit: edits still work, creates do not (API decided question 13). */
    const val ITEMS_FULL: String =
        "At the limit: new items cannot be added until some are deleted and the trash is emptied."

    fun itemsCount(
        used: Long,
        limit: Long,
    ): String = "${formatCount(used)} of ${formatCount(limit)} items"

    fun itemsNoLimit(used: Long): String = if (used == 1L) "1 item, no limit" else "${formatCount(used)} items, no limit"

    /** The spec's "plain warning": what stops, until when, that nothing was deleted, and that export works. */
    fun itemsOver(limit: Long): String =
        "Over the limit, so everything on this plan is read-only: nothing can be added or changed until there are " +
            "${formatCount(limit)} or fewer. Nothing has been deleted, and export still works. Deleting items and " +
            "emptying the trash brings the count down."

    // --- AI ---

    const val AI_HEADING: String = "AI"
    const val AI_UNLIMITED: String = "AI actions are not counted on this plan."
    const val AI_POOLED: String = "Shared by everyone on this plan."
    const val AI_PER_PERSON: String = "Each person on this plan has their own."
    const val AI_LAPSED: String = "The plan that paid for AI here has expired, so AI is paused."
    const val AI_LAPSED_ACCOUNT: String = "Your plan has expired, so AI is paused."
    const val AI_SEATS_TAKEN: String = "Every AI seat on this plan is taken by someone else."
    const val AI_NOT_INCLUDED: String = "The plan covering this inventory does not include AI."
    const val AI_NOT_INCLUDED_ACCOUNT: String = "Your plan does not include AI."

    /** `resetsAt` null -- a yearly term, or the grace -- has no "until": nothing more arrives this term. */
    fun actionsLeft(
        n: Long,
        resetsAt: Instant?,
        now: Instant = Clock.System.now(),
    ): String {
        val count = if (n == 1L) "1 AI action left" else "${formatCount(n)} AI actions left"
        return if (resetsAt == null) count else "$count until ${formatDate(resetsAt, now)}"
    }

    /** Where a counter would say zero, and what `plan_allowance_used` says: a pause, not an error. */
    fun noActionsLeft(
        resetsAt: Instant?,
        now: Instant = Clock.System.now(),
    ): String =
        if (resetsAt == null) "No AI actions left on this plan" else "No AI actions left until ${formatDate(resetsAt, now)}"

    fun aiExpired(
        expiredAt: Instant,
        now: Instant = Clock.System.now(),
    ): String = "The plan that paid for AI here expired on ${formatDate(expiredAt, now)}, so AI is paused."

    // --- the plan screen, as lines ---

    const val PLAN_TITLE: String = "Your plan"
    const val PLAN_UNAVAILABLE: String = "Plans are not available on this server yet."
    const val PLAN_CARD_TITLE: String = "Plan"
    const val PLAN_CARD_LINK: String = "Plan details and key"

    /**
     * `GET /me/plan` as the lines the plan screen and the Settings group print.
     *
     * `status` decides, never `plan` or `licensee`: a lapsed or not-yet-valid key arrives as plan "free" WITH its
     * licensee (so a client can say whose plan it was), and a branch on the licensee would print "Licensed to
     * Acme GmbH — Free" for a plan that no longer applies.
     */
    fun planView(
        p: PlanDto,
        now: Instant = Clock.System.now(),
    ): PlanView {
        val inForce = p.status == PlanStatus.ACTIVE || p.status == PlanStatus.GRACE
        val licensee = p.licensee
        val expires = p.expiresAt
        val grace = p.graceUntil
        var about = FREE_ABOUT
        var aboutNote: String? = null
        var status: String? = null
        if (inForce && licensee != null) {
            about = licensedLine(licensee, p.plan, p.seats?.of)
            if (p.status == PlanStatus.GRACE && grace != null) about += graceSuffix(grace, now)
        }
        when (p.status) {
            PlanStatus.ACTIVE -> if (expires != null) status = activeStatus(expires, now)
            PlanStatus.GRACE -> if (expires != null && grace != null) status = graceStatus(expires, grace, now)
            PlanStatus.LAPSED ->
                if (licensee != null && expires != null) {
                    aboutNote = lapsedNote(licensee, expires, now)
                    status = lapsedStatus(grace ?: expires, p.items.limit.toLong(), now)
                }
            PlanStatus.NOT_YET_VALID -> {
                val starts = p.startsAt
                if (licensee != null && starts != null) {
                    aboutNote = notYetValidNote(licensee, starts, now)
                    status = notYetValidStatus(starts, now)
                }
            }
            PlanStatus.NONE -> Unit
        }
        val (seats, seatsNote) = seatsOf(p)
        val (items, percent, warning) = itemsOf(p)
        val (ai, aiNote) = aiOf(p, now)
        return PlanView(about, aboutNote, status, seats, seatsNote, items, percent, warning, ai, aiNote)
    }

    private fun seatsOf(p: PlanDto): Pair<String?, String?> {
        val s = p.seats ?: return null to null
        val of = s.of.toLong()
        if (s.counts == SeatCount.MEMBERS) {
            if (of == 0L) return membersNoLimit(s.used) to SEATS_MEMBERS_NOTE
            return membersSeats(s.used, of) to (if (s.used > of) seatsOver(of) else SEATS_MEMBERS_NOTE)
        }
        // A Home seat is taken by USING AI. Where AI is not counted (`ai` null: an `all` server, or a key sold
        // without AI) the number means nothing, and a key with no seat limit has nothing to say.
        val ai = p.ai
        if (ai == null || of == 0L) return null to null
        val period = if (ai.period == BillingPeriod.YEAR) THIS_YEAR else THIS_MONTH
        return aiUsersSeats(s.used, of, period) to aiUsersNote(period)
    }

    private fun itemsOf(p: PlanDto): Triple<String, Int?, String?> {
        val limit = p.items.limit.toLong()
        val used = p.items.used
        if (limit == 0L) return Triple(itemsNoLimit(used), null, null)
        // `readOnly` is the server's statement and is not recomputed here. "Full" is the one case it does not
        // flag: exactly at the limit, where edits still work and creates do not.
        val warning =
            when {
                p.items.readOnly -> itemsOver(limit)
                used >= limit -> ITEMS_FULL
                else -> null
            }
        return Triple(itemsCount(used, limit), min(PERCENT, (used * PERCENT.toDouble() / limit).roundToInt()), warning)
    }

    private fun aiOf(
        p: PlanDto,
        now: Instant,
    ): Pair<String?, String?> {
        val a = p.ai ?: return null to null
        val remaining = a.remaining ?: return AI_UNLIMITED to null
        val line = if (remaining == 0L) noActionsLeft(a.resetsAt, now) else actionsLeft(remaining, a.resetsAt, now)
        return line to (if (a.pooled) AI_POOLED else AI_PER_PERSON)
    }

    // --- refusals on the screens that already exist ---

    const val ITEMS_REFUSED: String = "No room for more items on the plan covering this inventory."
    const val SEATS_JOIN_REFUSED: String =
        "Every seat on this inventory’s plan is taken, so you cannot join as someone who can edit. " +
            "Ask an owner to free a seat, or to invite you as a viewer."
    const val SEATS_REGISTER_REFUSED: String =
        "Every seat on that inventory’s plan is taken, so this invite cannot be used right now and no account " +
            "was created. Ask whoever invited you to free a seat, or to send a viewer invite."
    const val SEATS_REFUSED: String = "Every seat on this inventory’s plan is taken."
    const val PLAN_LINK: String = "See your plan"

    fun itemsFullRefused(limit: Long): String =
        "No room for more items: the plan covering this inventory allows ${formatCount(limit)}, and all of them " +
            "are in use. Deleting items and emptying the trash makes room."

    fun itemsOverRefused(
        limit: Long,
        used: Long,
    ): String =
        "This inventory is read-only for now: its plan allows ${formatCount(limit)} items and ${formatCount(used)} " +
            "are in use. Nothing has been deleted, and export still works. Deleting items and emptying the trash " +
            "makes it editable again."

    fun itemsImportRefused(
        adding: Long,
        limit: Long,
        used: Long,
    ): String =
        "This archive holds ${formatCount(adding)} items, and your plan allows ${formatCount(limit)} with " +
            "${formatCount(used)} already in use."

    fun seatsPromoteRefused(
        seats: Long,
        used: Long,
    ): String =
        "Every seat on this inventory’s plan is taken (${formatCount(used)} of ${formatCount(seats)}). Make " +
            "someone a viewer or remove them to free a seat, or add seats to the plan."

    /**
     * The plan's sentence for one refusal. [context] decides only a seat refusal; every other reason is worded
     * from its numbers, and a number the body did not carry falls back to the sentence that needs none.
     * `TaldroError.PlanRefused.message` calls this with no context (plans plan, decided question 6).
     */
    fun refusalSentence(
        r: PlanRefusal,
        context: PlanContext = PlanContext.NONE,
        now: Instant = Clock.System.now(),
    ): String =
        when (r.reason) {
            PlanReason.ITEMS_EXCEEDED -> itemsRefused(r)
            PlanReason.SEATS_USED -> seatsRefused(r, context)
            PlanReason.ALLOWANCE_USED -> noActionsLeft(r.resetsAt, now)
            PlanReason.EXPIRED -> r.expiredAt?.let { aiExpired(it, now) } ?: AI_LAPSED
            PlanReason.NO_AI -> AI_NOT_INCLUDED
        }

    private fun itemsRefused(r: PlanRefusal): String {
        val limit = r.limit ?: return ITEMS_REFUSED
        val used = r.used ?: return ITEMS_REFUSED
        val adding = r.adding
        return when {
            adding != null -> itemsImportRefused(adding, limit, used)
            used > limit -> itemsOverRefused(limit, used)
            else -> itemsFullRefused(limit)
        }
    }

    private fun seatsRefused(
        r: PlanRefusal,
        context: PlanContext,
    ): String {
        val seats = r.seats
        val used = r.used
        return when (context) {
            PlanContext.AI -> AI_SEATS_TAKEN
            PlanContext.JOIN -> SEATS_JOIN_REFUSED
            PlanContext.REGISTER -> SEATS_REGISTER_REFUSED
            PlanContext.PROMOTE -> if (seats != null && used != null) seatsPromoteRefused(seats, used) else SEATS_REFUSED
            PlanContext.NONE -> SEATS_REFUSED
        }
    }

    /** The web's `planRefusalLine`: the plan's sentence for [error], or null when it is not a plan refusal. */
    fun planRefusalLine(
        error: TaldroError,
        context: PlanContext = PlanContext.NONE,
        now: Instant = Clock.System.now(),
    ): String? = (error as? TaldroError.PlanRefused)?.let { refusalSentence(it.refusal, context, now) }

    /** Whether the reader's OWN plan is the lever: items and AI yes, a seat on somebody else's plan no. */
    fun offersPlanLink(error: TaldroError): Boolean =
        error is TaldroError.PlanRefused && error.refusal.reason != PlanReason.SEATS_USED

    // --- entering a key ---

    const val KEY_HEADING: String = "Enter a plan key"
    const val KEY_LABEL: String = "Plan key"
    const val KEY_DESCRIPTION: String = "Paste the key from your mail. Spaces and line breaks are removed."
    const val KEY_PLACEHOLDER: String = "taldro-plan-v1.…"
    const val KEY_SUBMIT: String = "Use this key"
    const val KEY_SUBMITTING: String = "Checking the key…"
    const val KEY_HINT_FREE: String =
        "Bought Home or Teams? The key arrives by mail. Paste it here to use the plan on this account."
    const val KEY_HINT_RENEWAL: String =
        "A renewal arrives as a new key. Paste it here and it takes over from the one it renews."
    const val KEY_ACCEPTED: String = "Plan key accepted."
    const val INSTANCE_NOTE: String =
        "This server’s plan is set by its operator and covers every account here. There is no key to enter."

    const val KEY_MALFORMED: String =
        "That is not a plan key. Paste the whole key from your mail; it starts with taldro-plan-v1."
    const val KEY_SIGNATURE: String =
        "This key could not be verified. Check that the whole key was pasted exactly as it arrived."
    const val KEY_UNKNOWN_VERSION: String = "This key needs a newer version of taldro than this server runs."
    const val KEY_NOT_YET_VALID: String = "This key’s term has not started yet. Enter it on or after its start date."
    const val KEY_CLAIMED: String =
        "This key is already in use by another account. If that is a mistake, reply to the mail the key came in."
    const val KEY_SUPERSEDED: String =
        "This account already uses a newer key for the same plan, so this older one was not applied."
    const val KEY_UNAVAILABLE: String = "Plan keys cannot be entered on this server yet."
    const val KEY_FAILED: String = "The key could not be checked just now. Try again in a moment."

    fun keyAcceptedLapsed(
        licensee: String,
        expiresAt: Instant,
        now: Instant = Clock.System.now(),
    ): String = "Plan key accepted, but $licensee’s plan expired on ${formatDate(expiresAt, now)}."

    /**
     * The line after a redemption. It does not name a plan: the answer is the account's STRONGEST key, not
     * necessarily the one just pasted (web plan, decided question 9). If even the strongest is lapsed, the
     * pasted one is too, and that is worth saying.
     */
    fun keyAccepted(
        p: PlanDto,
        now: Instant = Clock.System.now(),
    ): String {
        val licensee = p.licensee
        val expires = p.expiresAt
        return if (p.status == PlanStatus.LAPSED && licensee != null && expires != null) {
            keyAcceptedLapsed(licensee, expires, now)
        } else {
            KEY_ACCEPTED
        }
    }

    /** The redemption limit is per address and an hour by default: minutes, not a sum of seconds. */
    fun keyRateLimited(seconds: Long?): String {
        val head = "Too many tries from here. Try again"
        if (seconds == null || seconds <= 0) return "$head shortly."
        if (seconds < MINUTE) return "$head in ${if (seconds == 1L) "1 second" else "$seconds seconds"}."
        val minutes = (seconds + MINUTE - 1) / MINUTE
        return "$head in ${if (minutes == 1L) "a minute" else "$minutes minutes"}."
    }

    /**
     * One line for a refused key, always. A wrong signature and an already-claimed key never read the same
     * (spec, *Clients*): they are different problems with different fixes. Branches on the error's type and
     * its reason, never on the status and never on the API's own message.
     */
    fun keyRefusalLine(error: TaldroError): String =
        when (error) {
            is TaldroError.BadRequest -> if (error.reason == REASON_MALFORMED) KEY_MALFORMED else KEY_FAILED
            // A key is about 380 characters. Whatever was pasted, it was not one.
            is TaldroError.PayloadTooLarge -> KEY_MALFORMED
            is TaldroError.Forbidden ->
                when (error.reason) {
                    REASON_SIGNATURE -> KEY_SIGNATURE
                    REASON_UNKNOWN_VERSION -> KEY_UNKNOWN_VERSION
                    REASON_NOT_YET_VALID -> KEY_NOT_YET_VALID
                    else -> KEY_FAILED
                }
            is TaldroError.Conflict ->
                when (error.reason) {
                    REASON_CLAIMED -> KEY_CLAIMED
                    REASON_SUPERSEDED -> KEY_SUPERSEDED
                    REASON_INSTANCE -> INSTANCE_NOTE
                    else -> KEY_FAILED
                }
            is TaldroError.RateLimited -> keyRateLimited(error.retryAfterSeconds)
            else -> if (error.code == NOT_IMPLEMENTED) KEY_UNAVAILABLE else KEY_FAILED
        }

    // --- the keys held, and removing one ---

    const val HELD_HEADING: String = "Your plan keys"
    const val REMOVE_ACTION: String = "Remove key…"
    const val REMOVE_TITLE: String = "Remove this plan key?"
    const val REMOVE_CONFIRM: String = "Remove key"
    const val KEY_REMOVED: String = "Plan key removed. Paste it again at any time to use the plan here."
    const val KEY_ALREADY_REMOVED: String = "That key was already removed."
    const val REMOVE_FAILED: String = "The key could not be removed just now. Try again in a moment."

    private fun heldStatus(status: PlanStatus): String? =
        when (status) {
            PlanStatus.ACTIVE, PlanStatus.NONE -> null
            PlanStatus.GRACE -> "expired, in grace"
            PlanStatus.LAPSED -> "expired"
            PlanStatus.NOT_YET_VALID -> "not started yet"
        }

    fun heldLine(
        h: HeldPlanDto,
        now: Instant = Clock.System.now(),
    ): String {
        val line = "${name(h.plan)} — ${h.licensee}, until ${formatDate(h.expiresAt, now)}"
        return heldStatus(h.status)?.let { "$line ($it)" } ?: line
    }

    /** The button's accessible name, as the token list names its revoke controls. */
    fun removeActionLabel(h: HeldPlanDto): String = "Remove the ${name(h.plan)} key for ${h.licensee}"

    /** Says the one thing that makes removing safe: nothing is lost, and it can be pasted back. */
    fun removeBody(h: HeldPlanDto): String =
        "This account stops using ${name(h.plan)} for ${h.licensee} on this server. Nothing is deleted and nothing " +
            "is reset: paste the same key again at any time and the plan picks up where it left off."

    /** A removal that failed. A 404 is not here: it means "already removed" (web plan, decided question 10). */
    fun releaseFailureLine(error: TaldroError): String =
        when {
            error is TaldroError.Conflict && error.reason == REASON_INSTANCE -> INSTANCE_NOTE
            error.code == NOT_IMPLEMENTED -> KEY_UNAVAILABLE
            else -> REMOVE_FAILED
        }

    private const val PERCENT = 100
    private const val MINUTE = 60L
    private const val NOT_IMPLEMENTED = "not_implemented"
    private const val REASON_MALFORMED = "plan_key_malformed"
    private const val REASON_SIGNATURE = "plan_key_signature"
    private const val REASON_UNKNOWN_VERSION = "plan_key_unknown_version"
    private const val REASON_NOT_YET_VALID = "plan_key_not_yet_valid"
    private const val REASON_CLAIMED = "plan_key_claimed"
    private const val REASON_SUPERSEDED = "plan_key_superseded"
    private const val REASON_INSTANCE = "plan_instance_key"
}
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroError.kt`, add `import com.taldro.app.plan.PlanCopy`, and in `PlanRefused` replace

```kotlin
     * Until Task 3 of `docs/superpowers/plans/2026-09-21-plans-android.md` lands the wording table, [message] is
     * the API's message; Task 3 makes it the plan's sentence.
     */
```

with

```kotlin
     * [message] is `PlanCopy.refusalSentence` with no screen context: the one place the `net` package reads a
     * copy object, on purpose -- it is what makes a write surface added later speak the plan's words without
     * knowing plans exist (plans plan, decided question 6).
     */
```

and `override val message: String get() = apiMessage` with `override val message: String get() = PlanCopy.refusalSentence(refusal)`.

- [ ] **Step 5: Run them, see them pass**

Run: `git add app/shared/src/commonMain/kotlin/com/taldro/app/plan/PlanCopy.kt app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroError.kt && git commit -m "feat(app): the plans wording table, mapped one to one from the web's" && git push`

Run: `w0-build feat/app-plans-foundation 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.plan.*" --tests "com.taldro.app.net.ErrorParserTest"; echo "EXIT=$?"'`

Expected: `EXIT=0`.

- [ ] **Step 6: The mutations** (run in Task 5)

1. **MUST-RUN MA2** — `REASON_SIGNATURE -> KEY_CLAIMED` → `words_every_key_refusal_by_its_reason_and_a_forged_key_never_reads_as_a_claimed_one` fails on the signature row (`expected KEY_SIGNATURE`). No other arm returns `KEY_SIGNATURE`.
2. **MUST-RUN MA3** — `val inForce = p.licensee != null` → `shows_a_lapsed_key_as_free_and_says_whose_plan_expired` fails on `assertEquals("Free, for personal use", v.about)` (reads `Licensed to Acme GmbH — Free`).
3. Not run — `joinToString(" ")` in `formatCount` → `groups_thousands_with_a_no_break_space`.
4. Not run — always `", $n seats"` in `licensedLine` → the Home assertion reads `1 seats`.
5. Not run — drop the `ai == null` guard in `seatsOf` → the Home test's last assertion.
6. Not run — warn `ITEMS_FULL` whenever `used >= limit`, ignoring `readOnly` → the over assertion.
7. Not run — `actionsLeft(remaining, …)` at zero in `aiOf` → `says_what_is_left_and_when_more_arrives_and_never_says_zero`.
8. Not run — seconds only in `keyRateLimited` → the 1800 assertion.
9. Not run — ignore `context` in `seatsRefused` → the seat rows.
10. Not run — drop `used > limit` in `itemsRefused` → the over row.
11. Not run — `override val message: String get() = apiMessage` in `PlanRefused` → `a_plan_refusal_s_message_is_the_plan_s_sentence` (and must-run MC2 in PR 3 depends on this line).
12. Not run — change one character of any constant → the `PlanCopyMappingTest` assertion under its id.

- [ ] **Step 7: Format and commit**

Run: `w0-fmt feat/app-plans-foundation app/shared/src/commonMain/kotlin/com/taldro/app/plan/PlanCopy.kt app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroError.kt app/shared/src/commonTest/kotlin/com/taldro/app/plan/PlanCopyTest.kt app/shared/src/commonTest/kotlin/com/taldro/app/plan/PlanCopyMappingTest.kt | git apply`

If it printed a diff: `git add` those four paths, `git commit -m "style(app): ktlint format"`, `git push`. **ktlint never changes a string literal; if a diff touches one, reject it and say so.**

---

## Task 4: The model, the route, the About line on the plan screen, the Plan group and the About row

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/vm/PlanViewModel.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/PlanScreen.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/PlanBlock.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlanViewModelTest.kt`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanFixtures.kt`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanSettingsTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Routes.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Navigator.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, `app/shared/src/androidUnitTest/kotlin/com/taldro/app/ui/ScanContextOfTest.kt`
- Branch: `feat/app-plans-foundation` (continues Task 3)

**Interfaces:**

```kotlin
// vm/PlanViewModel.kt
data class PlanUiState(val loading: Boolean = false, val plan: PlanDto? = null, val unavailable: Boolean = false, val loadError: TaldroError? = null)
class PlanViewModel(plans: PlanCalls, scope: CoroutineScope? = null) : ViewModel() { val state: StateFlow<PlanUiState>; fun refresh() }

// ui/screens/PlanScreen.kt
class PlanActions(val onBack: () -> Unit, val onRetry: () -> Unit, val onKey: (String) -> Unit = {}, val onRedeem: () -> Unit = {}, val onAskRemove: (String) -> Unit = {}, val onCancelRemove: () -> Unit = {}, val onRemove: (String) -> Unit = {})
@Composable fun PlanScreen(state: PlanUiState, actions: PlanActions, modifier: Modifier = Modifier, now: Instant = Clock.System.now())
@Composable fun PlanDestination(vm: PlanViewModel, onBack: () -> Unit)

// ui/screens/PlanBlock.kt
@Composable fun SettingsPlanBlock(plan: PlanDto, onOpen: () -> Unit, now: Instant = Clock.System.now())

// ui/nav
@Serializable object PlanRoute
fun Navigator.openPlan()
// di/AppGraph.kt
fun planViewModel(): PlanViewModel
// ui/screens/SettingsScreen.kt
fun SettingsScreen(vm, tokens, plan: PlanViewModel, onPlan: () -> Unit, onBack, onHub, onMembers, onSwitch, onLeft, modifier, section)
```

Tags added to `Tags` and to `Tags.all`: `PLAN_ROOT = "plan.root"`, `PLAN_BACK = "plan.back"`, `PLAN_PROGRESS = "plan.progress"`, `PLAN_UNAVAILABLE = "plan.unavailable"`, `PLAN_ERROR = "plan.error"`, `PLAN_ERROR_CODE = "plan.errorCode"`, `PLAN_ERROR_RETRY = "plan.errorRetry"`, `PLAN_ABOUT = "plan.about"`, `PLAN_ABOUT_NOTE = "plan.aboutNote"`, `PLAN_STATUS = "plan.status"`, `PLAN_END = "plan.end"`, `SETTINGS_PLAN_BLOCK = "settings.planBlock"`, `SETTINGS_PLAN_ABOUT = "settings.planAbout"`, `SETTINGS_PLAN_ABOUT_NOTE = "settings.planAboutNote"`, `SETTINGS_PLAN_OPEN = "settings.planOpen"`, `SETTINGS_ABOUT_PLAN = "settings.aboutPlan"`.

- [ ] **Step 1: The failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlanViewModelTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.body
import com.taldro.app.fake.teamsPlan
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the plan screen and the Settings group know about the plan, and when they ask (#186). */
class PlanViewModelTest {
    private suspend fun TestScope.rig(): TestGraph {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.clearRequests()
        return g
    }

    private fun TestGraph.planVm() = PlanViewModel(plans = graph.plans, scope = scope)

    private suspend fun TestScope.settle(vm: PlanViewModel): PlanUiState {
        advanceUntilIdle()
        val state = vm.state.first { !it.loading }
        advanceUntilIdle()
        return state
    }

    /**
     * A screen asks as it is shown, and a view model built for a screen that was never shown asks nothing: the
     * plan is read where it is drawn, once per showing (plans plan, decided question 13).
     * Mutation: call `refresh()` from `init` -> the first assertion reads 1.
     */
    @Test
    fun reads_the_plan_when_a_screen_asks_and_not_before() =
        runTest {
            val g = rig()
            g.server.respond("GET", "/me/plan", 200, teamsPlan().body())
            val vm = g.planVm()
            advanceUntilIdle()
            assertEquals(0, g.server.count("GET", "/me/plan"))

            vm.refresh()
            val state = settle(vm)

            assertEquals(teamsPlan(), state.plan)
            assertEquals(1, g.server.count("GET", "/me/plan"))
            assertFalse(state.unavailable)
            assertNull(state.loadError)
            g.close()
        }

    /**
     * Between the contract and API PR 3 the route answers 501: that is "not available on this server yet", said
     * once, and not a failure to retry (web plan, decided question 12).
     * Mutation: treat `not_implemented` like any other failure -> `assertTrue(state.unavailable)` fails.
     */
    @Test
    fun answers_the_contract_window_honestly() =
        runTest {
            val g = rig()
            g.server.fail("GET", "/me/plan", 501, "not_implemented")
            val vm = g.planVm()

            vm.refresh()
            val state = settle(vm)

            assertTrue(state.unavailable)
            assertNull(state.loadError)
            assertNull(state.plan)
            assertEquals(1, g.server.count("GET", "/me/plan"))
            g.close()
        }

    /**
     * A refresh that fails keeps the plan the screen already shows: the About line does not blink to nothing
     * because a second read timed out.
     * Mutation: set `plan = null` in the `Err` branch -> `assertEquals(teamsPlan(), state.plan)` fails.
     */
    @Test
    fun a_failed_refresh_keeps_the_plan_it_had_and_says_why() =
        runTest {
            val g = rig()
            g.server.respond("GET", "/me/plan", 200, teamsPlan().body())
            val vm = g.planVm()
            vm.refresh()
            settle(vm)

            g.server.fail("GET", "/me/plan", 500, "internal")
            vm.refresh()
            val state = settle(vm)

            assertEquals(teamsPlan(), state.plan)
            assertEquals("internal", state.loadError?.code)
            g.close()
        }
}
```

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanFixtures.kt`:

```kotlin
package com.taldro.app.android

import com.taldro.app.api.generated.models.BillingPeriod
import com.taldro.app.api.generated.models.HeldPlanDto
import com.taldro.app.api.generated.models.ItemsDto
import com.taldro.app.api.generated.models.PlanAiDto
import com.taldro.app.api.generated.models.PlanDto
import com.taldro.app.api.generated.models.PlanName
import com.taldro.app.api.generated.models.PlanSource
import com.taldro.app.api.generated.models.PlanStatus
import com.taldro.app.api.generated.models.SeatCount
import com.taldro.app.api.generated.models.SeatsDto
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * The instrumented tests' plans, the same states and numbers as `commonTest`'s `fake/PlanFixtures.kt` (which an
 * instrumented test cannot reach). Fixed instants at noon UTC and a fixed [NOW], so every date on screen is
 * the one the assertion names.
 */
@OptIn(ExperimentalTime::class)
object PlanSamples {
    const val KEY_ID: String = "01K6M3F0RS5T7V9XZB2D4G6H8J"
    const val HOME_KEY_ID: String = "01K6M3F0RS5T7V9XZB2D4G6H9K"

    /** A plan key's SHAPE only: `{"jti":"app-test"}` and the words "not-a-real-signature". */
    const val PLAN_KEY: String = "taldro-plan-v1.eyJqdGkiOiJhcHAtdGVzdCJ9.bm90LWEtcmVhbC1zaWduYXR1cmU"

    val NOW: Instant = Instant.parse("2026-10-20T12:00:00Z")

    fun at(iso: String): Instant = Instant.parse(iso)

    fun held(
        keyId: String = KEY_ID,
        plan: PlanName = PlanName.TEAMS,
        licensee: String = "Acme GmbH",
        status: PlanStatus = PlanStatus.ACTIVE,
        expiresAt: Instant = at("2027-10-01T12:00:00Z"),
    ): HeldPlanDto = HeldPlanDto(expiresAt = expiresAt, keyId = keyId, licensee = licensee, plan = plan, status = status)

    fun ai(
        remaining: Long? = 1741,
        pooled: Boolean = true,
        period: BillingPeriod = BillingPeriod.MONTH,
        resetsAt: Instant? = at("2026-11-14T12:00:00Z"),
    ): PlanAiDto =
        PlanAiDto(
            perSeat = 300,
            period = period,
            periodEnd = at("2026-11-14T12:00:00Z"),
            periodStart = at("2026-10-14T12:00:00Z"),
            pooled = pooled,
            granted = if (remaining == null) null else 2400,
            remaining = remaining,
            resetsAt = resetsAt,
            rolledOver = if (remaining == null) null else 300,
        )

    fun free(): PlanDto =
        PlanDto(
            held = emptyList(),
            items = ItemsDto(limit = 2000, readOnly = false, used = 1204),
            plan = PlanName.FREE,
            redeemable = true,
            source = PlanSource.NONE,
            status = PlanStatus.NONE,
        )

    fun teams(): PlanDto =
        PlanDto(
            held = listOf(held()),
            items = ItemsDto(limit = 20000, readOnly = false, used = 18432),
            plan = PlanName.TEAMS,
            redeemable = true,
            source = PlanSource.ACCOUNT,
            status = PlanStatus.ACTIVE,
            ai = ai(),
            expiresAt = at("2027-10-01T12:00:00Z"),
            graceUntil = at("2027-10-15T12:00:00Z"),
            keyId = KEY_ID,
            licensee = "Acme GmbH",
            seats = SeatsDto(counts = SeatCount.MEMBERS, of = 8, used = 6),
            startsAt = at("2026-10-01T12:00:00Z"),
        )

    fun grace(): PlanDto =
        teams().copy(
            status = PlanStatus.GRACE,
            expiresAt = at("2026-10-01T12:00:00Z"),
            graceUntil = at("2026-10-15T12:00:00Z"),
            ai = ai(resetsAt = null),
            held = listOf(held(status = PlanStatus.GRACE, expiresAt = at("2026-10-01T12:00:00Z"))),
        )

    fun lapsed(): PlanDto =
        free().copy(
            status = PlanStatus.LAPSED,
            source = PlanSource.ACCOUNT,
            licensee = "Acme GmbH",
            startsAt = at("2025-10-01T12:00:00Z"),
            expiresAt = at("2026-10-01T12:00:00Z"),
            graceUntil = at("2026-10-15T12:00:00Z"),
            keyId = KEY_ID,
            held = listOf(held(status = PlanStatus.LAPSED, expiresAt = at("2026-10-01T12:00:00Z"))),
        )

    fun over(): PlanDto = teams().copy(items = ItemsDto(limit = 20000, readOnly = true, used = 20412))

    fun instance(): PlanDto =
        teams().copy(source = PlanSource.INSTANCE, redeemable = false, held = emptyList(), keyId = null)
}
```

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanSettingsTest.kt`:

```kotlin
package com.taldro.app.android

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.PlanActions
import com.taldro.app.ui.screens.PlanScreen
import com.taldro.app.ui.screens.SettingsPlanBlock
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.PlanUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Settings' Plan group and the top of the plan screen: the About line in the words the web prints, the way in,
 * and the contract's 501 window said honestly. Stateless halves from fixed state, as `SettingsAiBlockTest`.
 */
@RunWith(AndroidJUnit4::class)
class PlanSettingsTest {
    @get:Rule
    val compose = createComposeRule()

    /**
     * The mail says "Settings → Plan → Enter plan key", so the group carries the About line and the way to the
     * key. Mutation: drop the `TextButton` from `SettingsPlanBlock` -> the click finds no node.
     */
    @Test
    fun the_settings_group_carries_the_about_line_and_the_way_to_the_plan() {
        var opened = 0
        compose.setContent {
            TaldroTheme {
                Column(Modifier.fillMaxWidth()) {
                    SettingsPlanBlock(PlanSamples.teams(), onOpen = { opened += 1 }, now = PlanSamples.NOW)
                }
            }
        }
        compose.onNodeWithTag(Tags.SETTINGS_PLAN_ABOUT).assertTextEquals("Licensed to Acme GmbH — Teams, 8 seats")
        compose.onNodeWithTag(Tags.SETTINGS_PLAN_ABOUT_NOTE).assertDoesNotExist()
        compose.onNodeWithTag(Tags.SETTINGS_PLAN_OPEN).assertTextEquals("Plan details and key").performClick()
        assertEquals(1, opened)
    }

    /** A lapsed key is Free with a second line, never "Licensed to …" (web plan, MA3's rule on this surface). */
    @Test
    fun a_lapsed_plan_reads_free_with_whose_plan_it_was() {
        compose.setContent {
            TaldroTheme {
                Column(Modifier.fillMaxWidth()) { SettingsPlanBlock(PlanSamples.lapsed(), onOpen = {}, now = PlanSamples.NOW) }
            }
        }
        compose.onNodeWithTag(Tags.SETTINGS_PLAN_ABOUT).assertTextEquals("Free, for personal use")
        compose.onNodeWithTag(Tags.SETTINGS_PLAN_ABOUT_NOTE).assertTextEquals("Acme GmbH’s plan expired on 1 Oct.")
    }

    /** Mutation: render the About section while `unavailable` -> `PLAN_ABOUT` exists. */
    @Test
    fun the_plan_screen_says_plans_are_not_available_in_the_contract_window() {
        compose.setContent {
            TaldroTheme {
                PlanScreen(state = PlanUiState(unavailable = true), actions = PlanActions(onBack = {}, onRetry = {}))
            }
        }
        compose.onNodeWithTag(Tags.PLAN_UNAVAILABLE).assertTextEquals("Plans are not available on this server yet.")
        compose.onNodeWithTag(Tags.PLAN_ABOUT).assertDoesNotExist()
    }

    @Test
    fun the_plan_screen_starts_with_the_about_line_and_the_status() {
        compose.setContent {
            TaldroTheme {
                PlanScreen(
                    state = PlanUiState(plan = PlanSamples.teams()),
                    actions = PlanActions(onBack = {}, onRetry = {}),
                    now = PlanSamples.NOW,
                )
            }
        }
        compose.onNodeWithTag(Tags.PLAN_ABOUT).assertTextEquals("Licensed to Acme GmbH — Teams, 8 seats")
        compose.onNodeWithTag(Tags.PLAN_STATUS).assertTextEquals("Active. Renews on 1 Oct 2027.")
        compose.onNodeWithTag(Tags.PLAN_ROOT).assertIsDisplayed()
    }
}
```

Append to `app/shared/src/androidUnitTest/kotlin/com/taldro/app/ui/ScanContextOfTest.kt` — add `import com.taldro.app.ui.nav.PlanRoute`, add `composable<PlanRoute> { }` beside `composable<ThreadsRoute> { }` in `setUp`, and inside the class:

```kotlin
    /**
     * The plan screen falls through the same `else`: a tag waved at the phone while a key is being pasted is
     * dropped with NEUTRAL -- nothing on that screen is an item.
     * Mutation: give `PlanRoute` a `ScanHost.Scan` arm in `scanContextOf` -> this fails.
     */
    @Test
    fun the_plan_screen_is_scan_inert() {
        nav.navigate(PlanRoute)
        assertEquals(ScanHost.Inert, contextOnTop().host)
    }
```

- [ ] **Step 2: Run them, see them fail**

Run: `git add app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlanViewModelTest.kt app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanFixtures.kt app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanSettingsTest.kt app/shared/src/androidUnitTest/kotlin/com/taldro/app/ui/ScanContextOfTest.kt && git commit -m "test(app): the plan model, the plan screen's top and the Settings group, red first" && git push`

Run: `w0-build feat/app-plans-foundation 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.PlanViewModelTest" --tests "com.taldro.app.ui.ScanContextOfTest"; echo "EXIT=$?"'`

Expected: `EXIT=1` — `Unresolved reference 'PlanViewModel'`, `'PlanRoute'`.

- [ ] **Step 3: The model**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/vm/PlanViewModel.kt`:

```kotlin
package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.PlanDto
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.plan.PlanCalls
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlanUiState(
    val loading: Boolean = false,
    /** `GET /me/plan`'s answer. Null until the first one lands; kept through a refresh that fails. */
    val plan: PlanDto? = null,
    /** `501 not_implemented`: the contract is published and this server does not answer it yet. */
    val unavailable: Boolean = false,
    /** A read that failed for any other reason. Shown only while there is no plan to show instead. */
    val loadError: TaldroError? = null,
)

/**
 * The plan as Settings' Plan group and the plan screen know it (#186).
 *
 * Nothing loads in `init`: each screen calls [refresh] as it is shown, so returning to Settings after a
 * redemption re-reads the plan, and a view model built for a screen that was never shown asks nothing (plans
 * plan, decided question 13).
 */
class PlanViewModel(
    private val plans: PlanCalls,
    scope: CoroutineScope? = null,
) : ViewModel() {
    private val work: CoroutineScope = scope ?: viewModelScope

    private val mutable = MutableStateFlow(PlanUiState())
    val state: StateFlow<PlanUiState> = mutable.asStateFlow()

    fun refresh() {
        work.launch {
            mutable.update { it.copy(loading = true) }
            when (val result = plans.plan()) {
                is ApiResult.Ok ->
                    mutable.update {
                        it.copy(loading = false, plan = result.value, unavailable = false, loadError = null)
                    }

                is ApiResult.Err ->
                    mutable.update {
                        // The contract's 501 window is an answer, not a fault: said once, never retried (web
                        // plan, decided question 12). Any other failure keeps whatever plan is on screen.
                        if (result.error.code == NOT_IMPLEMENTED) {
                            it.copy(loading = false, unavailable = true, loadError = null)
                        } else {
                            it.copy(loading = false, loadError = result.error)
                        }
                    }
            }
        }
    }

    private companion object {
        const val NOT_IMPLEMENTED = "not_implemented"
    }
}
```

- [ ] **Step 4: The screen, the group, the route**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/PlanScreen.kt`:

```kotlin
package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.api.generated.models.PlanDto
import com.taldro.app.plan.PlanCopy
import com.taldro.app.plan.PlanView
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.ProgressHairline
import com.taldro.app.ui.components.ScreenHeader
import com.taldro.app.vm.PlanUiState
import com.taldro.app.vm.PlanViewModel
import kotlin.time.Clock
import kotlin.time.Instant

/** Every control the plan screen offers, as lambdas: the screen decides nothing, as `AskActions`. */
class PlanActions(
    val onBack: () -> Unit,
    val onRetry: () -> Unit,
    val onKey: (String) -> Unit = {},
    val onRedeem: () -> Unit = {},
    val onAskRemove: (String) -> Unit = {},
    val onCancelRemove: () -> Unit = {},
    val onRemove: (String) -> Unit = {},
)

/**
 * **Your plan** (#186): the About line and the status, the seats, the items, the AI, the keys held and the key
 * form, in the web page's order (plans plan, decided question 3). Stateless: [PlanDestination] holds the view
 * model, and `PlanShotsTest` composes this from fixed state.
 *
 * No `ThumbBar`: the one primary action on this screen belongs beside the field it acts on. The column ends in
 * [Tags.PLAN_END], a spacer that is the Maestro anchor under the last control -- flow 17 (#295) measured what
 * happens to a tap aimed at a control with nothing under it.
 */
@Composable
fun PlanScreen(
    state: PlanUiState,
    actions: PlanActions,
    modifier: Modifier = Modifier,
    now: Instant = Clock.System.now(),
) {
    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .testTag(Tags.PLAN_ROOT),
    ) {
        ScreenHeader(title = PlanCopy.PLAN_TITLE, backTag = Tags.PLAN_BACK, onBack = actions.onBack)
        ProgressHairline(visible = state.loading, modifier = Modifier.testTag(Tags.PLAN_PROGRESS))
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = GUTTER_DP.dp),
            verticalArrangement = Arrangement.spacedBy(SECTION_GAP_DP.dp),
        ) {
            if (state.unavailable) {
                Text(
                    PlanCopy.PLAN_UNAVAILABLE,
                    Modifier.testTag(Tags.PLAN_UNAVAILABLE),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            val error = state.loadError
            if (error != null && state.plan == null) {
                ErrorBanner(
                    error = error,
                    tag = Tags.PLAN_ERROR,
                    codeTag = Tags.PLAN_ERROR_CODE,
                    retryTag = Tags.PLAN_ERROR_RETRY,
                    onRetry = actions.onRetry,
                )
            }
            state.plan?.let { plan -> PlanBody(plan, state, actions, now) }
            Spacer(Modifier.fillMaxWidth().height(END_DP.dp).testTag(Tags.PLAN_END))
        }
    }
}

/** The sections of a plan that has been read. Tasks 6 to 8 of the plans plan add the rest in this order. */
@Composable
private fun PlanBody(
    plan: PlanDto,
    state: PlanUiState,
    actions: PlanActions,
    now: Instant,
) {
    val view = PlanCopy.planView(plan, now)
    AboutSection(view)
}

@Composable
private fun AboutSection(view: PlanView) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(view.about, Modifier.testTag(Tags.PLAN_ABOUT), style = MaterialTheme.typography.titleMedium)
        view.aboutNote?.let {
            Text(
                it,
                Modifier.testTag(Tags.PLAN_ABOUT_NOTE),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        view.status?.let {
            Text(it, Modifier.testTag(Tags.PLAN_STATUS), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** The stateful host: the view model, and a read each time the screen is shown (decided question 13). */
@Composable
fun PlanDestination(
    vm: PlanViewModel,
    onBack: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(vm) { vm.refresh() }
    PlanScreen(state = state, actions = PlanActions(onBack = onBack, onRetry = vm::refresh))
}

private const val GUTTER_DP = 16
private const val SECTION_GAP_DP = 24
private const val END_DP = 48
```

`state` and `actions` are unused in `PlanBody` until Tasks 7 and 8; if detekt's `UnusedParameter` flags them, add `@Suppress("UnusedParameter") // Tasks 7 and 8 of the plans plan render the key form and the keys held from these.` on `PlanBody` and remove it in Task 8.

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/PlanBlock.kt`:

```kotlin
package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.taldro.app.api.generated.models.PlanDto
import com.taldro.app.plan.PlanCopy
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Settings › **Plan** (#186): the web's account-page card, word for word -- the About line, its second line when
 * there is one, and the way to the plan screen. The group the mail names ("Settings → Plan → Enter plan key");
 * composed by `SettingsScreen` only once `GET /me/plan` has answered (plans plan, decided question 3).
 */
@Composable
fun SettingsPlanBlock(
    plan: PlanDto,
    onOpen: () -> Unit,
    now: Instant = Clock.System.now(),
) {
    val view = PlanCopy.planView(plan, now)
    Text(view.about, Modifier.testTag(Tags.SETTINGS_PLAN_ABOUT), style = MaterialTheme.typography.titleMedium)
    view.aboutNote?.let {
        Text(
            it,
            Modifier.testTag(Tags.SETTINGS_PLAN_ABOUT_NOTE),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    TextButton(
        onClick = onOpen,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_PLAN_OPEN),
    ) { Text(PlanCopy.PLAN_CARD_LINK) }
}
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Routes.kt`, append:

```kotlin
/**
 * **Your plan** (#186): the About line, the numbers, the keys held and the key form. An `object`, so it falls
 * through `scanContextOf`'s `else` to `ScanHost.Inert` like the hub and Trash; `ScanContextOfTest` pins that.
 * Reached from Settings' Plan group and from **See your plan** under a plan refusal.
 */
@Serializable
object PlanRoute
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Navigator.kt`, after `openThreads()`:

```kotlin
    /** From Settings' Plan group, and from **See your plan** in a banner that explains a plan refusal. */
    fun openPlan() {
        nav.navigate(PlanRoute)
    }
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, add `import com.taldro.app.vm.PlanViewModel` and after `tokensViewModel()`:

```kotlin
    /** Settings' Plan group and the plan screen, one each: both read the plan as they are shown. */
    fun planViewModel(): PlanViewModel = PlanViewModel(plans = plans)
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt`, add `import com.taldro.app.ui.screens.PlanDestination`; in `composable<SettingsRoute>` add `val plan = viewModel { graph.planViewModel() }` after `val tokens = …` and pass `plan = plan,` and `onPlan = { navigator.openPlan() },` to `SettingsScreen`; and after `composable<ThreadsRoute> { … }` add:

```kotlin
            composable<PlanRoute> {
                val plan = viewModel { graph.planViewModel() }
                PlanDestination(vm = plan, onBack = { navigator.back() })
            }
```

- [ ] **Step 5: Settings — the group and the About row**

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt`:

- add imports `com.taldro.app.plan.PlanCopy` and `com.taldro.app.vm.PlanViewModel`;
- add the parameters `plan: PlanViewModel,` after `tokens: TokensViewModel,` and `onPlan: () -> Unit,` after `onBack: () -> Unit,`; extend the KDoc's first paragraph with the sentence "A **Plan** group sits under *Your account* (#186) and the About block names the plan (plans plan, decided question 3).";
- after `val tokenState by tokens.state.collectAsStateWithLifecycle()` add:

```kotlin
    val planState by plan.state.collectAsStateWithLifecycle()
    // Each time Settings is shown, including on the way back from the plan screen after a redemption: the About
    // line below must be the plan the server holds now (plans plan, decided question 13).
    LaunchedEffect(plan) { plan.refresh() }
```

- between the `SettingsGroup("Your account", …) { AccountBlock(state, vm) }` call and `SettingsGroup(AuthCopy.TOKENS_HEADING)`, add:

```kotlin
            // Only once `GET /me/plan` has answered: while loading, in the contract's 501 window and after a
            // failure there is no About line to show, and a heading over nothing is a promise.
            planState.plan?.let { current ->
                SettingsGroup(PlanCopy.PLAN_CARD_TITLE, modifier = Modifier.testTag(Tags.SETTINGS_PLAN_BLOCK)) {
                    SettingsPlanBlock(current, onOpen = onPlan)
                }
            }
```

- replace `SettingsGroup("About") { AboutBlock(state) }` with `SettingsGroup("About") { AboutBlock(state, planState.plan?.let { PlanCopy.planView(it).about }) }`, and replace `AboutBlock` with:

```kotlin
/**
 * Two labelled values in two columns, instead of two orphaned strings at the bottom of a scroll (3.7) -- and,
 * since #186, the plan: the spec's "About on both clients gains the one line". [planAbout] is the same About line
 * the Plan group shows, from the same `planView`, so the two cannot disagree; null composes no row.
 */
@Composable
private fun AboutBlock(
    state: SettingsUiState,
    planAbout: String?,
) {
    AboutRow("Connected to", state.baseUrl, Tags.SETTINGS_BASE_URL)
    AboutRow("Version", state.version, Tags.SETTINGS_VERSION)
    planAbout?.let { AboutRow(PlanCopy.PLAN_CARD_TITLE, it, Tags.SETTINGS_ABOUT_PLAN) }
}
```

- [ ] **Step 6: The tags**

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, after the `SETTINGS_*` constants add:

```kotlin
    // Plans and capacity (#186): Settings' Plan group, the About row, and the plan screen.
    const val SETTINGS_PLAN_BLOCK = "settings.planBlock"
    const val SETTINGS_PLAN_ABOUT = "settings.planAbout"
    const val SETTINGS_PLAN_ABOUT_NOTE = "settings.planAboutNote"
    const val SETTINGS_PLAN_OPEN = "settings.planOpen"
    const val SETTINGS_ABOUT_PLAN = "settings.aboutPlan"
    const val PLAN_ROOT = "plan.root"
    const val PLAN_BACK = "plan.back"
    const val PLAN_PROGRESS = "plan.progress"
    const val PLAN_UNAVAILABLE = "plan.unavailable"
    const val PLAN_ERROR = "plan.error"
    const val PLAN_ERROR_CODE = "plan.errorCode"
    const val PLAN_ERROR_RETRY = "plan.errorRetry"
    const val PLAN_ABOUT = "plan.about"
    const val PLAN_ABOUT_NOTE = "plan.aboutNote"
    const val PLAN_STATUS = "plan.status"

    /** The spacer that ends the plan screen's column: the Maestro anchor under its last control (#295). */
    const val PLAN_END = "plan.end"
```

and append all sixteen to `Tags.all`, after `LABELS_ERROR,`.

- [ ] **Step 7: Run them, see them pass; compile the instrumented half**

Run: `git add app/shared/src/commonMain/kotlin/com/taldro/app/vm/PlanViewModel.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/PlanScreen.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/PlanBlock.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Routes.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Navigator.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt && git commit -m "feat(app): the plan screen's About line, the Plan group in Settings and the About row" && git push`

Run: `w0-build feat/app-plans-foundation 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.PlanViewModelTest" --tests "com.taldro.app.ui.ScanContextOfTest" --tests "com.taldro.app.ui.TagsTest" :androidApp:compileDebugAndroidTestKotlin; echo "EXIT=$?"'`

Expected: `EXIT=0`. `PlanSettingsTest` runs in Task 5's one emulator run.

- [ ] **Step 8: The mutations** (run in Task 5; none is must-run)

1. Not run — `refresh()` called from `init` → `reads_the_plan_when_a_screen_asks_and_not_before` reads 1.
2. Not run — treat `not_implemented` like any failure → `answers_the_contract_window_honestly`.
3. Not run — `plan = null` on `Err` → `a_failed_refresh_keeps_the_plan_it_had_and_says_why`.
4. Not run — drop the `TextButton` from `SettingsPlanBlock` → `the_settings_group_carries_the_about_line_and_the_way_to_the_plan`.
5. Not run — a `ScanHost.Scan` arm for `PlanRoute` → `the_plan_screen_is_scan_inert`.

- [ ] **Step 9: Format and commit**

Run: `w0-fmt feat/app-plans-foundation app/shared/src/commonMain/kotlin/com/taldro/app/vm/PlanViewModel.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/PlanScreen.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/PlanBlock.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Routes.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Navigator.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlanViewModelTest.kt app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanFixtures.kt app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanSettingsTest.kt app/shared/src/androidUnitTest/kotlin/com/taldro/app/ui/ScanContextOfTest.kt | git apply`

If it printed a diff: `git add` exactly those paths, `git commit -m "style(app): ktlint format"`, `git push`.

---

## Task 5: PR 1 — the whole gate, the must-run mutations, the emulator once, the merge

**Files:** none new. **Branch:** `feat/app-plans-foundation` — **opens and merges PR 1.**

- [ ] **Step 1: Rebase and the whole gate on the pushed sha**

Run: `git fetch origin main && git rebase origin/main && git push --force-with-lease`

Run: `w0-build feat/app-plans-foundation 'mise run app:check && mise run app:client:check && cd app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64; echo "EXIT=$?"'`

Expected: the sha line names the commit you pushed, and `EXIT=0`.

- [ ] **Step 2: The must-run mutations, in one build-host call**

Write `/tmp/mut-feat-app-plans-foundation.sh`:

```bash
#!/usr/bin/env bash
# PR 1's must-run mutations (docs/superpowers/plans/2026-09-21-plans-android.md): apply, run the ONE test it
# must break, record, revert. Expect four "RED (good)" lines and an empty `git status` at the end.
set -u
cd "$(git rev-parse --show-toplevel)"
mutate() { # <id> <file> <perl expression> <test filter>
  local id="$1" file="$2" expr="$3" filter="$4"
  perl -0pi -e "$expr" "$file"
  if git diff --quiet -- "$file"; then echo "$id: NOT APPLIED -- the expression matched nothing; apply by hand"; return; fi
  if (cd app && ./gradlew --no-daemon -q :shared:testDebugUnitTest --tests "$filter" >/dev/null 2>&1); then
    echo "$id: GREEN (bad)"
  else
    echo "$id: RED (good)"
  fi
  git checkout -- "$file"
}
S=app/shared/src/commonMain/kotlin/com/taldro/app
mutate MA1 "$S/net/ErrorParser.kt" \
  's/\n[^\n]*"conflict" -> TaldroError\.Conflict\(details\.string\("reason"\), status, message, id\)//' \
  'com.taldro.app.net.ErrorParserTest.a_plan_key_409_is_a_conflict_that_keeps_its_reason'
mutate MA2 "$S/plan/PlanCopy.kt" \
  's/REASON_SIGNATURE -> KEY_SIGNATURE/REASON_SIGNATURE -> KEY_CLAIMED/' \
  'com.taldro.app.plan.PlanCopyTest.words_every_key_refusal_by_its_reason_and_a_forged_key_never_reads_as_a_claimed_one'
mutate MA3 "$S/plan/PlanCopy.kt" \
  's/val inForce = p\.status == PlanStatus\.ACTIVE \|\| p\.status == PlanStatus\.GRACE/val inForce = p.licensee != null/' \
  'com.taldro.app.plan.PlanCopyTest.shows_a_lapsed_key_as_free_and_says_whose_plan_expired'
mutate MA4 "$S/plan/PlanRepository.kt" \
  's/plan\.releasePlan\(keyId = keyId\)/plan.releasePlan()/' \
  'com.taldro.app.plan.PlanRepositoryTest.names_the_key_it_releases'
git status --short
```

Run: `scp /tmp/mut-feat-app-plans-foundation.sh w0:/tmp/mut-feat-app-plans-foundation.sh`

Run: `w0-build feat/app-plans-foundation 'bash /tmp/mut-feat-app-plans-foundation.sh; echo "EXIT=$?"'`

Expected: `MA1: RED (good)`, `MA2: RED (good)`, `MA3: RED (good)`, `MA4: RED (good)`, no `git status` output, `EXIT=0`. A `GREEN (bad)` stops the PR: the test does not defend its rule; fix the test, not the mutation.

- [ ] **Step 3: The emulator, once, for the flows this PR can affect**

Settings gained a group above **API tokens** and a row in **About**: flows 12, 17 and 18 open Settings.

Run: `w0-build feat/app-plans-foundation 'app/e2e/run.sh --flows 12,17,18; echo "EXIT=$?"'`

Expected: `EXIT=0`; the instrumented suite (step 2 of `run.sh`) includes `PlanSettingsTest`'s four cases, green. Before API PR 3 is on staging `GET /me/plan` answers 501 there, so the group is absent in these flows; after it, the group is present and flow 17's anchors (`settings.(aiBlock|theme)`, below the tokens card) still sit below every control it taps.

- [ ] **Step 4: PR 1**

```bash
gh pr create --title "feat(app): plans — the two new errors, the wording table, and the About line in Settings" --body "$(cat <<'BODY'
PR 1 of docs/superpowers/plans/2026-09-21-plans-android.md (issue #186, spec plan 10): the foundation.

- `TaldroError.Conflict` (the API's first generic 409) and `TaldroError.PlanRefused` (a 403 with one of the five plan reasons and its numbers, whose message is the plan's sentence); `BadRequest` keeps its reason.
- `plan/PlanCopy.kt`: the web plan's wording table (decided question 1), 95 entries mapped one to one under the web's names; `PlanCopyMappingTest` pins every one by id. No Android-only string.
- `PlanRepository` over the generated `PlanApi`; `PlanKey`, a value class that cannot print itself.
- `PlanViewModel`, `PlanRoute` and the top of the plan screen; Settings' **Plan** group under *Your account* and a plan row in **About**.

**How it was verified**
- The app gate on the build host, on this branch's sha: EXIT=0.
- `app/e2e/run.sh --flows 12,17,18` (instrumented suite included): EXIT=0.

**Mutations run:** MA1, MA2, MA3, MA4 — all RED.
**Not run:** Task 1's 2–3, Task 2's 2, Task 3's 3–12, Task 4's 1–5 (listed in the plan).

🤖 Generated with [Claude Code](https://claude.com/claude-code)
BODY
)"
gh pr diff <n> --name-only
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
```

Expected `gh pr diff --name-only`, exactly: `app/shared/src/commonMain/kotlin/com/taldro/app/net/PlanRefusal.kt`, `…/net/TaldroError.kt`, `…/net/ErrorParser.kt`, `…/net/TaldroClient.kt`, `…/plan/PlanKey.kt`, `…/plan/PlanRepository.kt`, `…/plan/PlanCopy.kt`, `…/di/AppGraph.kt`, `…/vm/PlanViewModel.kt`, `…/ui/screens/PlanScreen.kt`, `…/ui/screens/PlanBlock.kt`, `…/ui/screens/SettingsScreen.kt`, `…/ui/nav/Routes.kt`, `…/ui/nav/Navigator.kt`, `…/ui/nav/TaldroNavHost.kt`, `…/ui/TestTags.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/net/ErrorParserTest.kt`, `…/commonTest/…/fake/PlanFixtures.kt`, `…/commonTest/…/plan/PlanRepositoryTest.kt`, `…/plan/PlanCopyTest.kt`, `…/plan/PlanCopyMappingTest.kt`, `…/commonTest/…/vm/PlanViewModelTest.kt`, `app/shared/src/androidUnitTest/kotlin/com/taldro/app/ui/ScanContextOfTest.kt`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanFixtures.kt`, `…/android/PlanSettingsTest.kt`. Anything else: stop and rebase it out. Then `gh pr merge --squash <url>`.

---

# PR 2 — the plan screen, the key, the removal (`feat/app-plan-screen`)

## Task 6: The seats, the items with their bar, and the AI on the plan screen

**Files:**
- Create: `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanScreenStatesTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/PlanScreen.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`
- Branch: `feat/app-plan-screen` (start it here, after PR 1 merged: `git fetch origin main && git switch -c feat/app-plan-screen origin/main`)

**Interfaces:** `PlanScreen` gains three sections, drawn from `PlanView` alone; tags `PLAN_SEATS = "plan.seats"`, `PLAN_SEATS_NOTE = "plan.seatsNote"`, `PLAN_ITEMS = "plan.items"`, `PLAN_ITEMS_BAR = "plan.itemsBar"`, `PLAN_ITEMS_WARNING = "plan.itemsWarning"`, `PLAN_AI = "plan.ai"`, `PLAN_AI_NOTE = "plan.aiNote"`, appended to `Tags.all`.

- [ ] **Step 1: The failing tests**

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanScreenStatesTest.kt`:

```kotlin
package com.taldro.app.android

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.api.generated.models.ItemsDto
import com.taldro.app.plan.PlanCopy
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.PlanActions
import com.taldro.app.ui.screens.PlanScreen
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.PlanUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.ExperimentalTime

/**
 * Each plan state on the screen (spec, *Testing*: "component tests for each plan-page state"): the words are
 * pinned by `PlanCopyTest`; these pin that the screen draws the right ones, and draws nothing where the web
 * draws nothing. Nodes below the fold are composed (the column is not lazy), so text assertions need no scroll.
 */
@OptIn(ExperimentalTime::class)
@RunWith(AndroidJUnit4::class)
class PlanScreenStatesTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(state: PlanUiState) {
        compose.setContent {
            TaldroTheme { PlanScreen(state = state, actions = PlanActions(onBack = {}, onRetry = {}), now = PlanSamples.NOW) }
        }
    }

    /** A Teams key in force: the spec's example, every section drawn. */
    @Test
    fun a_key_in_force_shows_its_seats_its_items_with_a_bar_and_its_ai() {
        show(PlanUiState(plan = PlanSamples.teams()))
        compose.onNodeWithTag(Tags.PLAN_SEATS).assertTextEquals("6 of 8 seats taken")
        compose.onNodeWithTag(Tags.PLAN_SEATS_NOTE).assertTextEquals(PlanCopy.SEATS_MEMBERS_NOTE)
        compose.onNodeWithTag(Tags.PLAN_ITEMS).assertTextEquals(PlanCopy.itemsCount(18432, 20000))
        compose
            .onNodeWithTag(Tags.PLAN_ITEMS_BAR)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(PlanCopy.ITEMS_BAR_LABEL)))
        compose.onNodeWithTag(Tags.PLAN_ITEMS_WARNING).assertDoesNotExist()
        compose
            .onNodeWithTag(Tags.PLAN_AI)
            .assertTextEquals(PlanCopy.actionsLeft(1741, PlanSamples.at("2026-11-14T12:00:00Z"), PlanSamples.NOW))
        compose.onNodeWithTag(Tags.PLAN_AI_NOTE).assertTextEquals(PlanCopy.AI_POOLED)
    }

    /** Over the limit the server says `read_only`, and the warning says what that means. */
    @Test
    fun over_the_limit_it_says_what_read_only_means() {
        show(PlanUiState(plan = PlanSamples.over()))
        compose.onNodeWithTag(Tags.PLAN_ITEMS_WARNING).assertTextEquals(PlanCopy.itemsOver(20000))
    }

    /**
     * No limit, no bar: a bar with nothing to fill it against would be a picture of a number that does not exist.
     * Mutation: draw the bar whenever the items section is drawn -> `assertDoesNotExist` fails.
     */
    @Test
    fun without_a_limit_there_is_no_bar() {
        show(PlanUiState(plan = PlanSamples.teams().copy(items = ItemsDto(limit = 0, readOnly = false, used = 18432))))
        compose.onNodeWithTag(Tags.PLAN_ITEMS).assertTextEquals(PlanCopy.itemsNoLimit(18432))
        compose.onNodeWithTag(Tags.PLAN_ITEMS_BAR).assertDoesNotExist()
    }

    /** Free has items and nothing else: no seats, no AI section (its AI is the taste, on the AI surfaces). */
    @Test
    fun free_shows_its_items_and_no_seats_and_no_ai() {
        show(PlanUiState(plan = PlanSamples.free()))
        compose.onNodeWithTag(Tags.PLAN_ITEMS).assertTextEquals(PlanCopy.itemsCount(1204, 2000))
        compose.onNodeWithTag(Tags.PLAN_SEATS).assertDoesNotExist()
        compose.onNodeWithTag(Tags.PLAN_AI).assertDoesNotExist()
    }

    /** An unbounded pool is "not counted", and says whose it is not. */
    @Test
    fun an_unbounded_pool_says_ai_is_not_counted() {
        show(PlanUiState(plan = PlanSamples.teams().copy(ai = PlanSamples.ai(remaining = null))))
        compose.onNodeWithTag(Tags.PLAN_AI).assertTextEquals(PlanCopy.AI_UNLIMITED)
        compose.onNodeWithTag(Tags.PLAN_AI_NOTE).assertDoesNotExist()
    }
}
```

- [ ] **Step 2: Run them, see them fail**

Run: `git add app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanScreenStatesTest.kt && git commit -m "test(app): each plan state on the plan screen, red first" && git push -u origin feat/app-plan-screen`

Run: `w0-build feat/app-plan-screen 'cd app && ./gradlew --no-daemon :androidApp:compileDebugAndroidTestKotlin; echo "EXIT=$?"'`

Expected: `EXIT=1` — `Unresolved reference 'PLAN_SEATS'` (and the other six tags).

- [ ] **Step 3: The sections**

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, after `PLAN_STATUS`:

```kotlin
    const val PLAN_SEATS = "plan.seats"
    const val PLAN_SEATS_NOTE = "plan.seatsNote"
    const val PLAN_ITEMS = "plan.items"

    /** The bar under the item count; its `contentDescription` is `PlanCopy.ITEMS_BAR_LABEL`. */
    const val PLAN_ITEMS_BAR = "plan.itemsBar"
    const val PLAN_ITEMS_WARNING = "plan.itemsWarning"
    const val PLAN_AI = "plan.ai"
    const val PLAN_AI_NOTE = "plan.aiNote"
```

and append the seven to `Tags.all`.

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/PlanScreen.kt`, add the imports `androidx.compose.foundation.layout.ColumnScope`, `androidx.compose.material3.LinearProgressIndicator`, `androidx.compose.material3.Surface`, `androidx.compose.ui.semantics.contentDescription`, `androidx.compose.ui.semantics.semantics`, `com.taldro.app.ui.theme.extended`; in `PlanBody`, after `AboutSection(view)`:

```kotlin
    view.seats?.let { seats ->
        Section(PlanCopy.SEATS_HEADING) {
            Line(seats, Tags.PLAN_SEATS)
            view.seatsNote?.let { Note(it, Tags.PLAN_SEATS_NOTE) }
        }
    }
    ItemsSection(view)
    view.ai?.let { ai ->
        Section(PlanCopy.AI_HEADING) {
            Line(ai, Tags.PLAN_AI)
            view.aiNote?.let { Note(it, Tags.PLAN_AI_NOTE) }
        }
    }
```

and after `AboutSection`:

```kotlin
/** One section: a 14/600 heading and its lines, as Settings' groups (redesign spec 3.7). */
@Composable
private fun Section(
    heading: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(heading, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable
private fun Line(
    text: String,
    tag: String,
) {
    Text(text, Modifier.testTag(tag), style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun Note(
    text: String,
    tag: String,
) {
    Text(
        text,
        Modifier.testTag(tag),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * The items: the count, the bar where there is a limit, and the warning. The warning is in the `pending`
 * palette the web uses (on this app `trashedContainer`), because being at or over the limit is a pause and not
 * an error -- and it is a sentence, so it is never carried by the colour alone.
 */
@Composable
private fun ItemsSection(view: PlanView) {
    Section(PlanCopy.ITEMS_HEADING) {
        Line(view.items, Tags.PLAN_ITEMS)
        view.itemsPercent?.let { percent ->
            LinearProgressIndicator(
                progress = { percent / PERCENT },
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = PlanCopy.ITEMS_BAR_LABEL }
                        .testTag(Tags.PLAN_ITEMS_BAR),
            )
        }
        view.itemsWarning?.let { warning ->
            Surface(
                color = MaterialTheme.extended.trashedContainer,
                contentColor = MaterialTheme.extended.onTrashedContainer,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    warning,
                    Modifier.padding(12.dp).testTag(Tags.PLAN_ITEMS_WARNING),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}
```

and beside the other constants at the end of the file: `private const val PERCENT = 100f`.

- [ ] **Step 4: Compile it; it runs in Task 9**

Run: `git add app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/PlanScreen.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt && git commit -m "feat(app): the seats, the items with their bar, and the AI on the plan screen" && git push`

Run: `w0-build feat/app-plan-screen 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ui.TagsTest" :androidApp:compileDebugAndroidTestKotlin; echo "EXIT=$?"'`

Expected: `EXIT=0`.

- [ ] **Step 5: The mutations** (none is must-run; listed in PR 2 as not run)

1. Draw the bar whenever the section is drawn (`LinearProgressIndicator(progress = { (view.itemsPercent ?: 0) / PERCENT }, …)` outside the `let`) → `without_a_limit_there_is_no_bar`.
2. Drop `view.itemsWarning?.let { … }` → `over_the_limit_it_says_what_read_only_means`.
3. Draw the AI section when `view.ai` is null with an empty line → `free_shows_its_items_and_no_seats_and_no_ai`.

- [ ] **Step 6: Format and commit**

Run: `w0-fmt feat/app-plan-screen app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/PlanScreen.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanScreenStatesTest.kt | git apply`

If it printed a diff: `git add` those three paths, `git commit -m "style(app): ktlint format"`, `git push`.

---

## Task 7: Entering a key — paste, trim, redeem, the refusal line, the result line, and nothing kept

**Files:**
- Create: `app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlanKeyTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/plan/PlanKeyLogTest.kt`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanKeyNotKeptTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/vm/PlanViewModel.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/PlanScreen.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanFixtures.kt`
- Branch: `feat/app-plan-screen` (continues Task 6)

**Interfaces:**

```kotlin
// vm/PlanViewModel.kt
data class PlanUiState(…, val key: PlanKey = PlanKey.EMPTY, val redeeming: Boolean = false, val keyRefusal: String? = null, val keyRefusalCode: String? = null, val result: String? = null) { val canRedeem: Boolean }
class PlanViewModel(plans: PlanCalls, clock: AppClock = SystemClock, scope: CoroutineScope? = null) { fun setKey(raw: String); fun redeem() }
// net/TaldroClient.kt
class TaldroClient(baseUrl, token, engine, debug, logger: Logger = Logger.DEFAULT)
// androidTest PlanFixtures.kt
class FakePlanCalls(plan: PlanDto = PlanSamples.free(), redeemAnswer: ApiResult<PlanDto> = …, releaseAnswer: ApiResult<Unit> = …) : PlanCalls { val redeemed: List<String>; val released: List<String> }
```

Tags added to `Tags` and `Tags.all`: `PLAN_KEY_HINT = "plan.keyHint"`, `PLAN_KEY_FIELD = "plan.keyField"`, `PLAN_KEY_SUBMIT = "plan.keySubmit"`, `PLAN_KEY_REFUSAL = "plan.keyRefusal"`, `PLAN_KEY_REFUSAL_CODE = "plan.keyRefusalCode"`, `PLAN_INSTANCE = "plan.instance"`, `PLAN_RESULT = "plan.result"`.

- [ ] **Step 1: The failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlanKeyTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.fake.PLAN_KEY
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.body
import com.taldro.app.fake.lapsedPlan
import com.taldro.app.fake.planRefusalDetails
import com.taldro.app.fake.teamsPlan
import com.taldro.app.plan.PlanCopy
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * The key form's rules (#186; plans plan, decided question 8): what the field holds, what is sent and how often,
 * what a refusal leaves behind, and that the key does not outlive its request.
 */
class PlanKeyTest {
    private suspend fun TestScope.rig(): TestGraph {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.clearRequests()
        return g
    }

    private fun TestGraph.planVm() = PlanViewModel(plans = graph.plans, clock = clock, scope = scope)

    /**
     * A key arrives by mail, wrapped: the field holds it without a single space or line break, so what is on
     * screen is what will be sent.
     * Mutation: `PlanKey(raw)` instead of `PlanKey.of(raw)` in `setKey` -> the field keeps the line breaks.
     */
    @Test
    fun the_field_holds_the_key_without_the_spaces_and_line_breaks_a_mail_client_put_in() =
        runTest {
            val g = rig()
            val vm = g.planVm()

            vm.setKey("  " + PLAN_KEY.chunked(24).joinToString("\n  ") + "\n")

            assertEquals(PLAN_KEY, vm.state.value.key.reveal())
            g.close()
        }

    /**
     * **MUST-RUN mutation MB2.** The key lives in the state while it is typed and not one frame longer than its
     * request: gone the moment a 200 lands. And the state never PRINTS it -- a crash report or a `println` of the
     * state reads `PlanKey(hidden)`.
     * Mutation: delete `key = PlanKey.EMPTY,` from `redeem`'s `Ok` branch -> `assertEquals("", …)` reads the key.
     * Nothing else clears it: `setKey` is the only other writer, and nothing calls it after the 200.
     */
    @Test
    fun the_key_leaves_the_state_once_it_is_accepted_and_never_prints() =
        runTest {
            val g = rig()
            g.server.respond("POST", "/me/plan/redeem", 200, teamsPlan().body())
            val vm = g.planVm()
            vm.setKey(PLAN_KEY)
            assertEquals(PLAN_KEY, vm.state.value.key.reveal())
            assertFalse(vm.state.value.toString().contains(PLAN_KEY), "the typing state printed the key")

            vm.redeem()
            advanceUntilIdle()

            val state = vm.state.value
            assertEquals("", state.key.reveal())
            assertEquals(PlanCopy.KEY_ACCEPTED, state.result)
            assertEquals(teamsPlan(), state.plan)
            assertFalse(state.toString().contains(PLAN_KEY), "the accepted state printed the key")
            g.close()
        }

    /**
     * A refusal is one line in the words of its reason, with the API code beside it for flows, and the key stays
     * in the field: fixing a truncated paste is one edit (web plan, decided question 8).
     * Mutation: clear the key in the `Err` branch -> `assertEquals(PLAN_KEY, …)` fails.
     */
    @Test
    fun a_refused_key_stays_in_the_field_and_the_refusal_names_its_reason() =
        runTest {
            val g = rig()
            g.server.fail("POST", "/me/plan/redeem", 409, "conflict", details = planRefusalDetails("plan_key_claimed"))
            val vm = g.planVm()
            vm.setKey(PLAN_KEY)

            vm.redeem()
            advanceUntilIdle()

            val state = vm.state.value
            assertEquals(PlanCopy.KEY_CLAIMED, state.keyRefusal)
            assertEquals("conflict", state.keyRefusalCode)
            assertEquals(PLAN_KEY, state.key.reveal())
            assertNull(state.result)
            assertFalse(state.redeeming)
            g.close()
        }

    /** A lapsed key is accepted and reported (API decided question 7's twin): the line says whose plan expired. */
    @Test
    fun a_lapsed_key_is_accepted_and_says_whose_plan_expired() =
        runTest {
            val g = rig()
            g.server.respond("POST", "/me/plan/redeem", 200, lapsedPlan().body())
            val vm = g.planVm()
            vm.setKey(PLAN_KEY)

            vm.redeem()
            advanceUntilIdle()

            assertEquals(PlanCopy.keyAccepted(lapsedPlan(), g.clock.now()), vm.state.value.result)
            g.close()
        }

    /**
     * An empty field sends nothing, and one tap sends one request even if a second tap lands before the answer.
     * Mutation: drop the `canRedeem` guard in `redeem` -> the first count reads 1.
     */
    @Test
    fun nothing_is_sent_for_an_empty_field_and_one_request_for_two_quick_taps() =
        runTest {
            val g = rig()
            g.server.respond("POST", "/me/plan/redeem", 200, teamsPlan().body())
            val vm = g.planVm()
            vm.setKey(" \n\t ")
            vm.redeem()
            advanceUntilIdle()
            assertEquals(0, g.server.count("POST", "/me/plan/redeem"))

            vm.setKey(PLAN_KEY)
            vm.redeem()
            vm.redeem()
            advanceUntilIdle()
            assertEquals(1, g.server.count("POST", "/me/plan/redeem"))
            g.close()
        }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/plan/PlanKeyLogTest.kt`:

```kotlin
package com.taldro.app.plan

import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.PLAN_KEY
import com.taldro.app.fake.body
import com.taldro.app.fake.planRefusalDetails
import com.taldro.app.fake.teamsPlan
import com.taldro.app.net.TaldroClient
import io.ktor.client.plugins.logging.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The key reaches no log line (plans plan, decided question 8). The debug build installs Ktor's `Logging`, and a
 * level that logs bodies would print the key into logcat on every redemption, where any app with log access on
 * a debug device -- and every bug report -- reads it.
 */
class PlanKeyLogTest {
    /**
     * **MUST-RUN mutation MB3.**
     * Mutation: `level = LogLevel.BODY` in `TaldroClient`'s `Logging` -> the request body `{"key":"taldro-plan-v1…"}`
     * is logged and the second assertion fails. Nothing else logs a body: `INFO` writes the request line and the
     * status only, and the key is never in a URL (`PlanRepositoryTest` pins that).
     */
    @Test
    fun a_redemption_logs_no_key() =
        runTest {
            val server = FakeTaldroServer()
            val owner = server.addUser("owner@taldro.test")
            val lines = mutableListOf<String>()
            val client =
                TaldroClient(
                    baseUrl = MutableStateFlow("https://api.example.test"),
                    token = { owner.token },
                    engine = server.engine,
                    debug = true,
                    logger =
                        object : Logger {
                            override fun log(message: String) {
                                lines += message
                            }
                        },
                )
            val plans = PlanRepository(client)
            server.respond("POST", "/me/plan/redeem", 200, teamsPlan().body())
            plans.redeem(PlanKey(PLAN_KEY))
            server.fail("POST", "/me/plan/redeem", 409, "conflict", details = planRefusalDetails("plan_key_claimed"))
            plans.redeem(PlanKey(PLAN_KEY))

            assertTrue(lines.isNotEmpty(), "the debug client logs nothing, so this test would prove nothing")
            assertTrue(lines.none { PLAN_KEY in it }, "a log line carried the key: ${lines.filter { PLAN_KEY in it }}")
        }
}
```

Append to `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanFixtures.kt` (add the imports `com.taldro.app.net.ApiResult`, `com.taldro.app.net.TaldroError`, `com.taldro.app.plan.PlanCalls`, `com.taldro.app.plan.PlanKey`):

```kotlin
/** Answers of its own, no server: an instrumented test cannot reach `commonTest`'s fake. Records what was asked. */
class FakePlanCalls(
    private val plan: PlanDto = PlanSamples.free(),
    private val redeemAnswer: ApiResult<PlanDto> =
        ApiResult.Err(TaldroError.Conflict("plan_key_claimed", 409, "claimed", "r1")),
    private val releaseAnswer: ApiResult<Unit> = ApiResult.Ok(Unit, null),
) : PlanCalls {
    val redeemed = mutableListOf<String>()
    val released = mutableListOf<String>()

    override suspend fun plan(): ApiResult<PlanDto> = ApiResult.Ok(plan, null)

    override suspend fun redeem(key: PlanKey): ApiResult<PlanDto> {
        redeemed += key.reveal()
        return redeemAnswer
    }

    override suspend fun release(keyId: String): ApiResult<Unit> {
        released += keyId
        return releaseAnswer
    }
}
```

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanKeyNotKeptTest.kt`:

```kotlin
package com.taldro.app.android

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.plan.PlanCopy
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.PlanActions
import com.taldro.app.ui.screens.PlanDestination
import com.taldro.app.ui.screens.PlanScreen
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.PlanUiState
import com.taldro.app.vm.PlanViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The key form on a real composition: the web's words, the refusal line, and the one place a key could be KEPT
 * by the platform without anybody writing it -- the saved instance state, which Android may write to disk when
 * the process is killed in the background.
 */
@RunWith(AndroidJUnit4::class)
class PlanKeyNotKeptTest {
    @get:Rule
    val compose = createComposeRule()

    /**
     * **MUST-RUN mutation MB1.** The REAL stateful screen, over a recording `SaveableStateRegistry`: type the key,
     * send it, be refused, and save -- the registry holds the scroll position and nothing of the key.
     * Mutation: hold the field's text in `rememberSaveable` in `PlanDestination` (fed to `PlanScreen` and to
     * `vm.setKey`) -> the key is in `performSave()`'s map and the last assertion fails. Nothing else writes the
     * registry: the view model is not saveable state, and `rememberScrollState` saves an Int.
     */
    @Test
    fun the_key_is_in_no_saved_state() {
        val registry = SaveableStateRegistry(restoredValues = null, canBeSaved = { true })
        val calls = FakePlanCalls()
        val vm = PlanViewModel(plans = calls)
        compose.setContent {
            CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                TaldroTheme { PlanDestination(vm = vm, onBack = {}) }
            }
        }
        compose.onNodeWithTag(Tags.PLAN_KEY_FIELD).performScrollTo().performTextInput(PlanSamples.PLAN_KEY)
        compose.onNodeWithTag(Tags.PLAN_KEY_FIELD).assertTextContains(PlanSamples.PLAN_KEY, substring = true)
        compose.onNodeWithTag(Tags.PLAN_KEY_SUBMIT).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(Tags.PLAN_KEY_REFUSAL).assertTextEquals(PlanCopy.KEY_CLAIMED)
        assertEquals(listOf(PlanSamples.PLAN_KEY), calls.redeemed)

        val saved = compose.runOnIdle { registry.performSave() }

        assertTrue("the screen saves nothing at all, so this test would prove nothing", saved.isNotEmpty())
        assertFalse("the plan key reached the saved instance state: $saved", saved.toString().contains(PlanSamples.PLAN_KEY))
    }

    /** The web's words on the form, and the free hint while nothing is held. */
    @Test
    fun the_form_speaks_the_web_s_words() {
        compose.setContent {
            TaldroTheme {
                PlanScreen(state = PlanUiState(plan = PlanSamples.free()), actions = PlanActions(onBack = {}, onRetry = {}))
            }
        }
        compose.onNodeWithText(PlanCopy.KEY_HEADING).assertExists()
        compose.onNodeWithTag(Tags.PLAN_KEY_HINT).assertTextEquals(PlanCopy.KEY_HINT_FREE)
        compose.onNodeWithText(PlanCopy.KEY_LABEL).assertExists()
        compose.onNodeWithText(PlanCopy.KEY_DESCRIPTION).assertExists()
        compose.onNodeWithTag(Tags.PLAN_KEY_SUBMIT).assertTextEquals(PlanCopy.KEY_SUBMIT).assertIsNotEnabled()
    }

    /**
     * An instance-mode server has no key to enter: the operator's note stands where the form would.
     * Mutation: compose the form regardless of `redeemable` -> `PLAN_KEY_FIELD` exists.
     */
    @Test
    fun an_instance_server_offers_no_field() {
        compose.setContent {
            TaldroTheme {
                PlanScreen(state = PlanUiState(plan = PlanSamples.instance()), actions = PlanActions(onBack = {}, onRetry = {}))
            }
        }
        compose.onNodeWithTag(Tags.PLAN_INSTANCE).assertTextEquals(PlanCopy.INSTANCE_NOTE)
        compose.onNodeWithTag(Tags.PLAN_KEY_FIELD).assertDoesNotExist()
    }
}
```

- [ ] **Step 2: Run them, see them fail**

Run: `git add app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlanKeyTest.kt app/shared/src/commonTest/kotlin/com/taldro/app/plan/PlanKeyLogTest.kt app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanFixtures.kt app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanKeyNotKeptTest.kt && git commit -m "test(app): the key form and the key kept nowhere, red first" && git push`

Run: `w0-build feat/app-plan-screen 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.PlanKeyTest" --tests "com.taldro.app.plan.PlanKeyLogTest"; echo "EXIT=$?"'`

Expected: `EXIT=1` — `Unresolved reference 'setKey'`, `'redeem'`, `No parameter with name 'clock'`, `No parameter with name 'logger'`.

- [ ] **Step 3: The client's logger**

In `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt`, add the imports `io.ktor.client.plugins.logging.DEFAULT` and `io.ktor.client.plugins.logging.Logger`; add the constructor parameter after `debug: Boolean,`:

```kotlin
    /**
     * Where the debug build's `Logging` writes. A parameter so `PlanKeyLogTest` can read every line and prove the
     * plan key is in none of them (#186); every production caller keeps the default.
     */
    private val logger: Logger = Logger.DEFAULT,
```

and in `client(...)`, inside `install(Logging) { … }`, add `logger = this@TaldroClient.logger` after `level = LogLevel.INFO`, and extend the block's comment with: "`INFO` and never a body level: a body level would log the plan key of every redemption (#186; `PlanKeyLogTest`)."

- [ ] **Step 4: The model**

In `app/shared/src/commonMain/kotlin/com/taldro/app/vm/PlanViewModel.kt`, add the imports `com.taldro.app.plan.PlanCopy`, `com.taldro.app.plan.PlanKey`, `com.taldro.app.platform.AppClock`, `com.taldro.app.platform.SystemClock`; add to `PlanUiState` after `loadError`:

```kotlin
    /** The key being typed. A `PlanKey`, so this state's `toString()` prints `PlanKey(hidden)`, never the key. */
    val key: PlanKey = PlanKey.EMPTY,
    val redeeming: Boolean = false,
    /** One line in the words of the refusal's reason (`PlanCopy.keyRefusalLine`), and the API code beside it. */
    val keyRefusal: String? = null,
    val keyRefusalCode: String? = null,
    /** The one line after a redemption or a removal: this app's version of the web's toast (decided question 5). */
    val result: String? = null,
) {
    val canRedeem: Boolean get() = !redeeming && !key.isBlank()
}
```

(replacing the `)` that closed the class); add `private val clock: AppClock = SystemClock,` to the constructor between `plans` and `scope`; and add after `refresh()`:

```kotlin
    /** What was pasted, without a space or a line break: the field shows exactly what will be sent. */
    fun setKey(raw: String) {
        mutable.update { it.copy(key = PlanKey.of(raw)) }
    }

    /**
     * `POST /me/plan/redeem`, once per tap. On 200 the key LEAVES the state at once (plans plan, decided question
     * 8) and the plan on screen becomes the answer -- the account's strongest plan, which is why the result line
     * does not name one. On a refusal the key stays, so a truncated paste is one edit away from fixed.
     */
    fun redeem() {
        val snapshot = mutable.value
        if (!snapshot.canRedeem) return
        mutable.update { it.copy(redeeming = true, keyRefusal = null, keyRefusalCode = null, result = null) }
        work.launch {
            when (val result = plans.redeem(snapshot.key)) {
                is ApiResult.Ok ->
                    mutable.update {
                        it.copy(
                            redeeming = false,
                            key = PlanKey.EMPTY,
                            plan = result.value,
                            unavailable = false,
                            loadError = null,
                            result = PlanCopy.keyAccepted(result.value, clock.now()),
                        )
                    }

                is ApiResult.Err ->
                    mutable.update {
                        it.copy(
                            redeeming = false,
                            keyRefusal = PlanCopy.keyRefusalLine(result.error),
                            keyRefusalCode = result.error.code,
                        )
                    }
            }
        }
    }
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, `planViewModel()` becomes `PlanViewModel(plans = plans, clock = clock)`.

- [ ] **Step 5: The form**

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, after `PLAN_AI_NOTE`:

```kotlin
    const val PLAN_KEY_HINT = "plan.keyHint"
    const val PLAN_KEY_FIELD = "plan.keyField"
    const val PLAN_KEY_SUBMIT = "plan.keySubmit"
    const val PLAN_KEY_REFUSAL = "plan.keyRefusal"

    /** Sibling of [PLAN_KEY_REFUSAL]: the API `code`, so flows assert on codes and not on copy (9.3). */
    const val PLAN_KEY_REFUSAL_CODE = "plan.keyRefusalCode"
    const val PLAN_INSTANCE = "plan.instance"

    /** The one line after a redemption or a removal (plans plan, decided question 5). */
    const val PLAN_RESULT = "plan.result"
```

and append the seven to `Tags.all`.

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/PlanScreen.kt`, add the imports `androidx.compose.foundation.layout.heightIn`, `androidx.compose.foundation.text.KeyboardOptions`, `androidx.compose.material3.Button`, `androidx.compose.material3.OutlinedTextField`, `androidx.compose.ui.semantics.LiveRegionMode`, `androidx.compose.ui.semantics.liveRegion`, `androidx.compose.ui.text.input.ImeAction`, `androidx.compose.ui.text.input.KeyboardCapitalization`, `androidx.compose.ui.text.input.KeyboardType`, `com.taldro.app.ui.components.PRIMARY_TARGET_DP`; remove the `@Suppress("UnusedParameter")` on `PlanBody` if Task 4 added it (both parameters are used from here on); at the end of `PlanBody`, after the AI section:

```kotlin
    KeySection(plan, state, actions)
    state.result?.let {
        Text(
            it,
            Modifier.testTag(Tags.PLAN_RESULT).semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyLarge,
        )
    }
```

and after `ItemsSection`:

```kotlin
/**
 * **Enter a plan key** (#186), only where `redeemable`; the operator's note in its place otherwise. The field is
 * `PlanUiState.key` and nothing else -- no `rememberSaveable`, which Android may write to disk (plans plan,
 * decided question 8). Multi-line so the whole key can be checked by eye. `KeyboardType.Ascii` with
 * autocorrect off, and deliberately NOT `KeyboardType.Password`: a password field invites the autofill service
 * to offer to SAVE what was typed, which would put the key in a third party's store.
 */
@Composable
private fun KeySection(
    plan: PlanDto,
    state: PlanUiState,
    actions: PlanActions,
) {
    if (!plan.redeemable) {
        Text(
            PlanCopy.INSTANCE_NOTE,
            Modifier.testTag(Tags.PLAN_INSTANCE),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Section(PlanCopy.KEY_HEADING) {
        Note(if (plan.held.isEmpty()) PlanCopy.KEY_HINT_FREE else PlanCopy.KEY_HINT_RENEWAL, Tags.PLAN_KEY_HINT)
        OutlinedTextField(
            value = state.key.reveal(),
            onValueChange = actions.onKey,
            label = { Text(PlanCopy.KEY_LABEL) },
            placeholder = { Text(PlanCopy.KEY_PLACEHOLDER) },
            supportingText = { Text(PlanCopy.KEY_DESCRIPTION) },
            minLines = KEY_MIN_LINES,
            maxLines = KEY_MAX_LINES,
            keyboardOptions =
                KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.Done,
                ),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().testTag(Tags.PLAN_KEY_FIELD),
        )
        state.keyRefusal?.let { line ->
            Text(
                line,
                Modifier.testTag(Tags.PLAN_KEY_REFUSAL).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
            Text(
                state.keyRefusalCode.orEmpty(),
                Modifier.testTag(Tags.PLAN_KEY_REFUSAL_CODE),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Button(
            onClick = actions.onRedeem,
            enabled = state.canRedeem,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().heightIn(min = PRIMARY_TARGET_DP.dp).testTag(Tags.PLAN_KEY_SUBMIT),
        ) { Text(if (state.redeeming) PlanCopy.KEY_SUBMITTING else PlanCopy.KEY_SUBMIT) }
    }
}
```

with `private const val KEY_MIN_LINES = 3` and `private const val KEY_MAX_LINES = 6` beside the other constants; and in `PlanDestination` replace the `PlanScreen(…)` call with:

```kotlin
    PlanScreen(
        state = state,
        actions =
            PlanActions(
                onBack = onBack,
                onRetry = vm::refresh,
                onKey = vm::setKey,
                onRedeem = vm::redeem,
            ),
    )
```

- [ ] **Step 6: Run them, see them pass; compile the instrumented half**

Run: `git add app/shared/src/commonMain/kotlin/com/taldro/app/vm/PlanViewModel.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/PlanScreen.kt app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt && git commit -m "feat(app): enter a plan key — trimmed, sent once, kept nowhere" && git push`

Run: `w0-build feat/app-plan-screen 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.PlanKeyTest" --tests "com.taldro.app.plan.*" --tests "com.taldro.app.vm.PlanViewModelTest" --tests "com.taldro.app.ui.TagsTest" :androidApp:compileDebugAndroidTestKotlin; echo "EXIT=$?"'`

Expected: `EXIT=0`.

- [ ] **Step 7: The mutations** (run in Task 9)

1. **MUST-RUN MB1** (instrumented) — in `PlanDestination`, `val typed = androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf("") }` before `PlanScreen(`, `state = state.copy(key = com.taldro.app.plan.PlanKey(typed.value))`, and `onKey = { typed.value = it; vm.setKey(it) }` → `the_key_is_in_no_saved_state` fails on its last assertion. Only `rememberSaveable` writes the registry; the view model is not saved state.
2. **MUST-RUN MB2** — delete `key = PlanKey.EMPTY,` from `redeem`'s `Ok` branch → `the_key_leaves_the_state_once_it_is_accepted_and_never_prints` fails on `assertEquals("", state.key.reveal())`.
3. **MUST-RUN MB3** — `level = LogLevel.BODY` in `TaldroClient` → `a_redemption_logs_no_key` fails on its second assertion.
4. Not run — `PlanKey(raw)` in `setKey` → `the_field_holds_the_key_without_the_spaces_and_line_breaks_a_mail_client_put_in`.
5. Not run — clear the key on `Err` → `a_refused_key_stays_in_the_field_and_the_refusal_names_its_reason`.
6. Not run — drop the `canRedeem` guard → `nothing_is_sent_for_an_empty_field_and_one_request_for_two_quick_taps`.
7. Not run — `val key: String` in `PlanUiState` (a plain string) → `the_key_leaves_the_state_once_it_is_accepted_and_never_prints` fails on the first `toString()` assertion.
8. Not run — compose the form regardless of `redeemable` → `an_instance_server_offers_no_field`.

- [ ] **Step 8: Format and commit**

Run: `w0-fmt feat/app-plan-screen app/shared/src/commonMain/kotlin/com/taldro/app/vm/PlanViewModel.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/PlanScreen.kt app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlanKeyTest.kt app/shared/src/commonTest/kotlin/com/taldro/app/plan/PlanKeyLogTest.kt app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanFixtures.kt app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanKeyNotKeptTest.kt | git apply`

If it printed a diff: `git add` exactly those paths, `git commit -m "style(app): ktlint format"`, `git push`.

---

## Task 8: The keys held, and removing one behind an inline confirmation and the hold

**Files:**
- Create: `app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlanRemoveTest.kt`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanRemoveSurfaceTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/vm/PlanViewModel.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/PlanScreen.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`
- Branch: `feat/app-plan-screen` (continues Task 7)

**Interfaces:**

```kotlin
// vm/PlanViewModel.kt
data class PlanUiState(…, val confirmingKeyId: String? = null, val removingKeyId: String? = null, val removeFailure: String? = null)
fun askRemove(keyId: String); fun cancelRemove(); fun remove(keyId: String)
// ui/TestTags.kt
const val PLAN_HELD_LIST = "plan.heldList"; const val PLAN_REMOVE_FAILURE = "plan.removeFailure"
fun planHeld(n: Int): String; fun planHeldRemove(n: Int): String; fun planHeldBody(n: Int): String; fun planHeldConfirm(n: Int): String; fun planHeldCancel(n: Int): String
```

- [ ] **Step 1: The failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlanRemoveTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.api.generated.models.PlanName
import com.taldro.app.fake.HOME_KEY_ID
import com.taldro.app.fake.KEY_ID
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.body
import com.taldro.app.fake.heldPlan
import com.taldro.app.fake.planRefusalDetails
import com.taldro.app.fake.teamsPlan
import com.taldro.app.plan.PlanCopy
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Removing a key (#186; plans plan, decided question 4): which key goes, when anything goes at all, and what the
 * screen says afterwards. The account in these cases holds TWO keys, Teams (shown: the strongest) and Home.
 */
class PlanRemoveTest {
    private val two =
        teamsPlan().copy(
            held = listOf(heldPlan(), heldPlan(keyId = HOME_KEY_ID, plan = PlanName.HOME, licensee = "The Schauers")),
        )

    private suspend fun TestScope.ready(): Pair<TestGraph, PlanViewModel> {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.respond("GET", "/me/plan", 200, two.body())
        val vm = PlanViewModel(plans = g.graph.plans, clock = g.clock, scope = g.scope)
        vm.refresh()
        advanceUntilIdle()
        g.server.clearRequests()
        return g to vm
    }

    private fun TestGraph.releasedKeys(): List<String?> =
        server.requests.filter { it.method == "DELETE" && it.path == "/me/plan" }.map { it.query["key_id"] }

    /**
     * **MUST-RUN mutation MB5.** The hold under the Home row releases the Home key -- never the Teams key the page
     * shows at the top, which is what `DELETE /me/plan` without a key, or with the shown key, would take.
     * Mutation: `plans.release(snapshot.plan?.keyId ?: keyId)` in `remove` -> the recorded `key_id` is `KEY_ID`
     * and the first assertion fails. `remove` is the only caller of `release`.
     */
    @Test
    fun removes_the_key_of_its_row_and_not_the_one_the_page_shows() =
        runTest {
            val (g, vm) = ready()
            g.server.respond("DELETE", "/me/plan", 204, null)

            vm.askRemove(HOME_KEY_ID)
            vm.remove(HOME_KEY_ID)
            advanceUntilIdle()

            assertEquals(listOf<String?>(HOME_KEY_ID), g.releasedKeys())
            assertEquals(PlanCopy.KEY_REMOVED, vm.state.value.result)
            assertNull(vm.state.value.confirmingKeyId)
            assertEquals(1, g.server.count("GET", "/me/plan"), "the keys held are read again after a removal")
            g.close()
        }

    /**
     * A removal needs its row's confirmation open: a stray call from anywhere else, or for another row, releases
     * nothing.
     * Mutation: drop the `confirmingKeyId != keyId` guard in `remove` -> the first count reads 1.
     */
    @Test
    fun nothing_is_released_without_its_row_s_confirmation_open() =
        runTest {
            val (g, vm) = ready()
            g.server.respond("DELETE", "/me/plan", 204, null)

            vm.remove(KEY_ID)
            advanceUntilIdle()
            assertEquals(emptyList(), g.releasedKeys())

            vm.askRemove(KEY_ID)
            vm.remove(HOME_KEY_ID)
            advanceUntilIdle()
            assertEquals(emptyList(), g.releasedKeys())
            g.close()
        }

    /**
     * A 404 is a key another device already removed: the reader's intent is true, so the confirmation closes and
     * says so (web plan, decided question 10).
     * Mutation: treat `NotFound` like any other failure -> `result` is null and the confirmation stays open.
     */
    @Test
    fun a_key_already_removed_elsewhere_closes_the_confirmation_and_says_so() =
        runTest {
            val (g, vm) = ready()
            g.server.fail("DELETE", "/me/plan", 404, "not_found")

            vm.askRemove(KEY_ID)
            vm.remove(KEY_ID)
            advanceUntilIdle()

            assertEquals(PlanCopy.KEY_ALREADY_REMOVED, vm.state.value.result)
            assertNull(vm.state.value.confirmingKeyId)
            assertNull(vm.state.value.removeFailure)
            g.close()
        }

    /** Any other failure stays inside the confirmation, in words, so the hold is one step from another try. */
    @Test
    fun a_failed_removal_stays_in_its_confirmation_and_says_why() =
        runTest {
            val (g, vm) = ready()
            g.server.fail("DELETE", "/me/plan", 409, "conflict", details = planRefusalDetails("plan_instance_key"))

            vm.askRemove(KEY_ID)
            vm.remove(KEY_ID)
            advanceUntilIdle()
            assertEquals(PlanCopy.INSTANCE_NOTE, vm.state.value.removeFailure)
            assertEquals(KEY_ID, vm.state.value.confirmingKeyId)

            g.server.fail("DELETE", "/me/plan", 500, "internal")
            vm.remove(KEY_ID)
            advanceUntilIdle()
            assertEquals(PlanCopy.REMOVE_FAILED, vm.state.value.removeFailure)

            vm.cancelRemove()
            assertNull(vm.state.value.confirmingKeyId)
            assertNull(vm.state.value.removeFailure)
            g.close()
        }
}
```

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanRemoveSurfaceTest.kt`:

```kotlin
package com.taldro.app.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.api.generated.models.PlanName
import com.taldro.app.plan.PlanCopy
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.PlanActions
import com.taldro.app.ui.screens.PlanScreen
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.PlanUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * **Remove key…** on a real composition (plans plan, decided question 4): the ellipsis opens the row's inline
 * confirmation, the confirmation says the key can be pasted back, and only the 600 ms hold releases anything.
 */
@RunWith(AndroidJUnit4::class)
class PlanRemoveSurfaceTest {
    @get:Rule
    val compose = createComposeRule()

    /**
     * **MUST-RUN mutation MB4.**
     * Mutation: the confirmation's `HoldToConfirm` becomes `Button(onClick = { actions.onRemove(h.keyId) }, modifier
     * = <the same tagged modifier>) { Text(PlanCopy.REMOVE_CONFIRM) }` -> the single tap on `planHeldConfirm(0)`
     * releases, and `assertEquals(emptyList<String>(), removed)` after it fails. Nothing else calls `onRemove`:
     * **Remove key…** calls `onAskRemove`, and `HoldToConfirm` advertises no click outside touch exploration.
     * (A second mutation this test also catches: **Remove key…** calling `onRemove` directly -> the first
     * `assertEquals(emptyList<String>(), removed)` fails.)
     */
    @Test
    fun removes_a_key_only_through_the_hold_under_the_sentence_that_says_it_can_be_pasted_back() {
        val removed = mutableListOf<String>()
        var state by mutableStateOf(PlanUiState(plan = PlanSamples.teams()))
        compose.setContent {
            TaldroTheme {
                PlanScreen(
                    state = state,
                    actions =
                        PlanActions(
                            onBack = {},
                            onRetry = {},
                            onAskRemove = { id -> state = state.copy(confirmingKeyId = id) },
                            onCancelRemove = { state = state.copy(confirmingKeyId = null) },
                            onRemove = { id -> removed += id },
                        ),
                    now = PlanSamples.NOW,
                )
            }
        }
        compose.onNodeWithTag(Tags.planHeld(0)).performScrollTo().assertTextEquals("Teams — Acme GmbH, until 1 Oct 2027")
        compose.onNodeWithTag(Tags.planHeldRemove(0)).performScrollTo().assertTextEquals(PlanCopy.REMOVE_ACTION).performClick()
        assertEquals(emptyList<String>(), removed)

        compose.onNodeWithText(PlanCopy.REMOVE_TITLE).assertExists()
        compose.onNodeWithTag(Tags.planHeldBody(0)).performScrollTo().assertTextEquals(PlanCopy.removeBody(PlanSamples.held()))
        compose.onNodeWithTag(Tags.planHeldConfirm(0)).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(emptyList<String>(), removed)

        compose.onNodeWithTag(Tags.planHeldConfirm(0)).performTouchInput { longClick(durationMillis = 1_000) }
        compose.waitForIdle()
        assertEquals(listOf(PlanSamples.KEY_ID), removed)
    }

    /** The button names the key it is about, for a screen reader, as the token list names its revoke controls. */
    @Test
    fun each_remove_button_names_its_key_and_cancel_closes_without_removing() {
        val removed = mutableListOf<String>()
        val two = PlanSamples.teams().copy(held = listOf(PlanSamples.held(), PlanSamples.held(keyId = PlanSamples.HOME_KEY_ID, plan = PlanName.HOME, licensee = "The Schauers")))
        var state by mutableStateOf(PlanUiState(plan = two))
        compose.setContent {
            TaldroTheme {
                PlanScreen(
                    state = state,
                    actions =
                        PlanActions(
                            onBack = {},
                            onRetry = {},
                            onAskRemove = { id -> state = state.copy(confirmingKeyId = id) },
                            onCancelRemove = { state = state.copy(confirmingKeyId = null) },
                            onRemove = { id -> removed += id },
                        ),
                    now = PlanSamples.NOW,
                )
            }
        }
        compose.onNodeWithContentDescription("Remove the Home key for The Schauers").performScrollTo().performClick()
        compose.onNodeWithTag(Tags.planHeldBody(1)).assertExists()
        compose.onNodeWithTag(Tags.planHeldBody(0)).assertDoesNotExist()
        compose.onNodeWithTag(Tags.planHeldCancel(1)).performScrollTo().performClick()
        compose.onNodeWithTag(Tags.planHeldBody(1)).assertDoesNotExist()
        assertEquals(emptyList<String>(), removed)
    }
}
```

- [ ] **Step 2: Run them, see them fail**

Run: `git add app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlanRemoveTest.kt app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanRemoveSurfaceTest.kt && git commit -m "test(app): removing a plan key, red first" && git push`

Run: `w0-build feat/app-plan-screen 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.PlanRemoveTest"; echo "EXIT=$?"'`

Expected: `EXIT=1` — `Unresolved reference 'askRemove'`, `'remove'`, `'cancelRemove'`, `'confirmingKeyId'`.

- [ ] **Step 3: The model**

In `app/shared/src/commonMain/kotlin/com/taldro/app/vm/PlanViewModel.kt`, add to `PlanUiState` after `result`:

```kotlin
    /** The held key whose inline confirmation is open; at most one (plans plan, decided question 4). */
    val confirmingKeyId: String? = null,
    val removingKeyId: String? = null,
    /** `PlanCopy.releaseFailureLine`, inside the open confirmation. */
    val removeFailure: String? = null,
```

and after `redeem()`:

```kotlin
    /** **Remove key…**: opens that row's confirmation, and closes any other. Releases nothing. */
    fun askRemove(keyId: String) {
        mutable.update { it.copy(confirmingKeyId = keyId, removeFailure = null) }
    }

    fun cancelRemove() {
        mutable.update { it.copy(confirmingKeyId = null, removeFailure = null) }
    }

    /**
     * The hold's confirm. `DELETE /me/plan?key_id=` for [keyId] -- the ROW's key, never the one the page shows at
     * the top -- and only while that row's confirmation is open, once. A 404 means another device removed it
     * already: the reader's intent is true (web plan, decided question 10). The keys held are read again after
     * either, because the strongest plan may have changed.
     */
    fun remove(keyId: String) {
        val snapshot = mutable.value
        if (snapshot.confirmingKeyId != keyId || snapshot.removingKeyId != null) return
        mutable.update {
            it.copy(removingKeyId = keyId, removeFailure = null, result = null, keyRefusal = null, keyRefusalCode = null)
        }
        work.launch {
            val answer = plans.release(keyId)
            val error = (answer as? ApiResult.Err)?.error
            if (error == null || error is TaldroError.NotFound) {
                val line = if (error == null) PlanCopy.KEY_REMOVED else PlanCopy.KEY_ALREADY_REMOVED
                mutable.update { it.copy(removingKeyId = null, confirmingKeyId = null, result = line) }
                refresh()
            } else {
                mutable.update { it.copy(removingKeyId = null, removeFailure = PlanCopy.releaseFailureLine(error)) }
            }
        }
    }
```

- [ ] **Step 4: The list, the confirmation, the hold**

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, after `PLAN_RESULT`:

```kotlin
    const val PLAN_HELD_LIST = "plan.heldList"
    const val PLAN_REMOVE_FAILURE = "plan.removeFailure"
```

append both to `Tags.all`, and beside the other builders:

```kotlin
    /** Row `n` of the keys held, by position: a key id is not a qualifier this catalogue allows. */
    fun planHeld(n: Int): String = "plan.held.$n"

    fun planHeldRemove(n: Int): String = "plan.heldRemove.$n"

    fun planHeldBody(n: Int): String = "plan.heldBody.$n"

    fun planHeldConfirm(n: Int): String = "plan.heldConfirm.$n"

    fun planHeldCancel(n: Int): String = "plan.heldCancel.$n"
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/PlanScreen.kt`, add the imports `androidx.compose.material3.TextButton`, `com.taldro.app.api.generated.models.HeldPlanDto`, `com.taldro.app.ui.components.HoldToConfirm`, `com.taldro.app.ui.components.SECONDARY_TARGET_DP`; in `PlanBody` insert `HeldSection(plan, state, actions, now)` directly **before** `KeySection(plan, state, actions)` (the web's order: the keys held above the key form); and add:

```kotlin
/** **Your plan keys**: one row per key, each with **Remove key…**, which opens its own confirmation. */
@Composable
private fun HeldSection(
    plan: PlanDto,
    state: PlanUiState,
    actions: PlanActions,
    now: Instant,
) {
    if (plan.held.isEmpty()) return
    Section(PlanCopy.HELD_HEADING, Modifier.testTag(Tags.PLAN_HELD_LIST)) {
        plan.held.forEachIndexed { n, h ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(PlanCopy.heldLine(h, now), Modifier.testTag(Tags.planHeld(n)), style = MaterialTheme.typography.bodyLarge)
                if (state.confirmingKeyId == h.keyId) {
                    RemoveConfirmation(n, h, state, actions)
                } else {
                    TextButton(
                        onClick = { actions.onAskRemove(h.keyId) },
                        enabled = state.removingKeyId == null,
                        shape = MaterialTheme.shapes.medium,
                        modifier =
                            Modifier
                                .heightIn(min = SECONDARY_TARGET_DP.dp)
                                .semantics { contentDescription = PlanCopy.removeActionLabel(h) }
                                .testTag(Tags.planHeldRemove(n)),
                    ) { Text(PlanCopy.REMOVE_ACTION) }
                }
            }
        }
    }
}

/**
 * The web's confirmation dialog, inline: this app has no dialogs, and a destructive action here is a 600 ms hold
 * (spec 3.3). The sentence that makes removing safe -- nothing is deleted, it can be pasted back -- stands
 * directly above the hold, so it is read before the hold is pressed.
 */
@Composable
private fun RemoveConfirmation(
    n: Int,
    h: HeldPlanDto,
    state: PlanUiState,
    actions: PlanActions,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(PlanCopy.REMOVE_TITLE, style = MaterialTheme.typography.titleSmall)
            Text(PlanCopy.removeBody(h), Modifier.testTag(Tags.planHeldBody(n)), style = MaterialTheme.typography.bodyMedium)
            state.removeFailure?.let {
                Text(
                    it,
                    Modifier.testTag(Tags.PLAN_REMOVE_FAILURE),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            HoldToConfirm(
                label = PlanCopy.REMOVE_CONFIRM,
                onConfirm = { actions.onRemove(h.keyId) },
                enabled = state.removingKeyId == null,
                destructive = true,
                modifier = Modifier.fillMaxWidth().testTag(Tags.planHeldConfirm(n)),
            )
            TextButton(
                onClick = actions.onCancelRemove,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.planHeldCancel(n)),
            ) { Text("Cancel") }
        }
    }
}
```

Keep the `HoldToConfirm(` call exactly in that shape — six lines, `label` first and `modifier` last — because Task 9's MB4 substitution matches it. In `PlanDestination`, add `onAskRemove = vm::askRemove,`, `onCancelRemove = vm::cancelRemove,` and `onRemove = vm::remove,` to the `PlanActions(…)`.

- [ ] **Step 5: Run them, see them pass; compile the instrumented half**

Run: `git add app/shared/src/commonMain/kotlin/com/taldro/app/vm/PlanViewModel.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/PlanScreen.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt && git commit -m "feat(app): the keys held, and Remove key… behind an inline confirmation and the hold" && git push`

Run: `w0-build feat/app-plan-screen 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.Plan*" --tests "com.taldro.app.ui.TagsTest" :androidApp:compileDebugAndroidTestKotlin; echo "EXIT=$?"'`

Expected: `EXIT=0`.

- [ ] **Step 6: The mutations** (run in Task 9)

1. **MUST-RUN MB4** (instrumented) — the `HoldToConfirm(…)` in `RemoveConfirmation` becomes `androidx.compose.material3.Button(onClick = { actions.onRemove(h.keyId) }, modifier = Modifier.fillMaxWidth().testTag(Tags.planHeldConfirm(n))) { Text(PlanCopy.REMOVE_CONFIRM) }` → `removes_a_key_only_through_the_hold_under_the_sentence_that_says_it_can_be_pasted_back` fails on the second `assertEquals(emptyList<String>(), removed)`.
2. **MUST-RUN MB5** — `plans.release(snapshot.plan?.keyId ?: keyId)` in `remove` → `removes_the_key_of_its_row_and_not_the_one_the_page_shows` fails on `assertEquals(listOf<String?>(HOME_KEY_ID), g.releasedKeys())`.
3. Not run — drop the `confirmingKeyId != keyId` guard → `nothing_is_released_without_its_row_s_confirmation_open`.
4. Not run — treat `NotFound` as a failure → `a_key_already_removed_elsewhere_closes_the_confirmation_and_says_so`.
5. Not run — `onClick = { actions.onRemove(h.keyId) }` on **Remove key…** → the first `assertEquals(emptyList<String>(), removed)` of MB4's test.
6. Not run — drop the `contentDescription` → `each_remove_button_names_its_key_and_cancel_closes_without_removing`.

- [ ] **Step 7: Format and commit**

Run: `w0-fmt feat/app-plan-screen app/shared/src/commonMain/kotlin/com/taldro/app/vm/PlanViewModel.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/PlanScreen.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlanRemoveTest.kt app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanRemoveSurfaceTest.kt | git apply`

If it printed a diff: `git add` exactly those paths, `git commit -m "style(app): ktlint format"`, `git push`. If ktlint reshaped the `HoldToConfirm(` call, adjust Task 9's MB4 expression to the new shape rather than the code.

---

## Task 9: PR 2 — the whole gate, the must-run mutations, the emulator once, the merge

**Files:** none new. **Branch:** `feat/app-plan-screen` — **opens and merges PR 2.**

- [ ] **Step 1: Rebase and the whole gate on the pushed sha**

Run: `git fetch origin main && git rebase origin/main && git push --force-with-lease`

Run: `w0-build feat/app-plan-screen 'mise run app:check && mise run app:client:check && cd app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64; echo "EXIT=$?"'` → `EXIT=0` on the pushed sha.

- [ ] **Step 2: The emulator, once**

No existing flow reaches the plan screen (it is new and only Settings opens it), so the run carries the instrumented suite — `PlanScreenStatesTest`, `PlanKeyNotKeptTest`, `PlanRemoveSurfaceTest`, `PlanSettingsTest` — and flow 01, the cheapest, because the script wants one.

Run: `w0-build feat/app-plan-screen 'app/e2e/run.sh --flows 01; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 3: The must-run mutations, in one build-host call**

Write `/tmp/mut-feat-app-plan-screen.sh`:

```bash
#!/usr/bin/env bash
# PR 2's must-run mutations. MB2, MB3, MB5: unit tests, one each. MB1 and MB4: instrumented, applied TOGETHER
# (they touch different composables and different tests) inside ONE run.sh boot, and read from the JUnit XML.
# Expect five "RED (good)" lines and an empty `git status` at the end.
set -u
cd "$(git rev-parse --show-toplevel)"
S=app/shared/src/commonMain/kotlin/com/taldro/app
unit() { # <id> <file> <perl expression> <test filter>
  local id="$1" file="$2" expr="$3" filter="$4"
  perl -0pi -e "$expr" "$file"
  if git diff --quiet -- "$file"; then echo "$id: NOT APPLIED -- apply by hand"; return; fi
  if (cd app && ./gradlew --no-daemon -q :shared:testDebugUnitTest --tests "$filter" >/dev/null 2>&1); then
    echo "$id: GREEN (bad)"
  else
    echo "$id: RED (good)"
  fi
  git checkout -- "$file"
}
unit MB2 "$S/vm/PlanViewModel.kt" 's/\n\s*key = PlanKey\.EMPTY,//' \
  'com.taldro.app.vm.PlanKeyTest.the_key_leaves_the_state_once_it_is_accepted_and_never_prints'
unit MB3 "$S/net/TaldroClient.kt" 's/level = LogLevel\.INFO/level = LogLevel.BODY/' \
  'com.taldro.app.plan.PlanKeyLogTest.a_redemption_logs_no_key'
unit MB5 "$S/vm/PlanViewModel.kt" 's/plans\.release\(keyId\)/plans.release(snapshot.plan?.keyId ?: keyId)/' \
  'com.taldro.app.vm.PlanRemoveTest.removes_the_key_of_its_row_and_not_the_one_the_page_shows'

F="$S/ui/screens/PlanScreen.kt"
# MB1: the field's text in rememberSaveable, in PlanDestination.
perl -0pi -e 's/\n(\s*)PlanScreen\(\n(\s*)state = state,/\n$1val typed = androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf("") }\n$1PlanScreen(\n$2state = state.copy(key = com.taldro.app.plan.PlanKey(typed.value)),/; s/onKey = vm::setKey,/onKey = { typed.value = it; vm.setKey(it) },/' "$F"
# MB4: the hold becomes a button that releases on a single tap.
perl -0pi -e 's/HoldToConfirm\(\n\s*label = PlanCopy\.REMOVE_CONFIRM,\n\s*onConfirm = \{ actions\.onRemove\(h\.keyId\) \},\n\s*enabled = state\.removingKeyId == null,\n\s*destructive = true,\n\s*modifier = (Modifier\.fillMaxWidth\(\)\.testTag\(Tags\.planHeldConfirm\(n\)\)),\n\s*\)/androidx.compose.material3.Button(onClick = { actions.onRemove(h.keyId) }, modifier = $1) { Text(PlanCopy.REMOVE_CONFIRM) }/' "$F"
if [ "$(git diff --numstat -- "$F" | awk '{print $1}')" -lt 3 ]; then echo "MB1/MB4: NOT APPLIED -- apply by hand"; fi
app/e2e/run.sh --flows 01 >/tmp/mut-feat-app-plan-screen-run.log 2>&1
R=app/androidApp/build/outputs/androidTest-results/connected
failed() { grep -rA4 "testcase name=\"$1\"" "$R" 2>/dev/null | grep -q '<failure'; }
failed the_key_is_in_no_saved_state && echo "MB1: RED (good)" || echo "MB1: GREEN (bad)"
failed removes_a_key_only_through_the_hold_under_the_sentence_that_says_it_can_be_pasted_back \
  && echo "MB4: RED (good)" || echo "MB4: GREEN (bad)"
git checkout -- "$F"
git status --short
```

Run: `scp /tmp/mut-feat-app-plan-screen.sh w0:/tmp/mut-feat-app-plan-screen.sh`

Run: `w0-build feat/app-plan-screen 'bash /tmp/mut-feat-app-plan-screen.sh; echo "EXIT=$?"'`

Expected: `MB2`, `MB3`, `MB5`, `MB1`, `MB4` each `RED (good)`, no `git status` output, `EXIT=0`. If the JUnit XML is elsewhere on this AGP, read the run's `app/e2e/out/<RUN_ID>/instrumented/` report for the two test names and record the result by hand in the PR body.

- [ ] **Step 4: PR 2**

```bash
gh pr create --title "feat(app): plans — the plan screen, entering a key, and removing one" --body "$(cat <<'BODY'
PR 2 of docs/superpowers/plans/2026-09-21-plans-android.md (issue #186, spec plan 10).

- The plan screen's seats, items (with a bar, and the read-only warning), and AI — every string from `PlanCopy`.
- **Enter a plan key**: every space and line break removed, sent once in the body of one POST, refused in the words of its reason with the API code beside it, and kept nowhere — not in saved instance state, not in a preference, not in a log line, and not printed by the state (`PlanKey(hidden)`).
- **Your plan keys** with **Remove key…**, which opens an inline confirmation — the sentence that says it can be pasted back, then the 600 ms hold. No dialog, as everywhere in this app.
- The web's toasts are one result line on the screen that acted.

**How it was verified**
- The app gate on the build host, on this branch's sha: EXIT=0.
- `app/e2e/run.sh --flows 01` (the instrumented suite with the four plan screen tests): EXIT=0.

**Mutations run:** MB1, MB2, MB3, MB4, MB5 — all RED (MB1 and MB4 in one instrumented boot).
**Not run:** Task 6's 1–3, Task 7's 4–8, Task 8's 3–6.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
BODY
)"
gh pr diff <n> --name-only
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
```

Expected `gh pr diff --name-only`, exactly: `app/shared/src/commonMain/kotlin/com/taldro/app/vm/PlanViewModel.kt`, `…/ui/screens/PlanScreen.kt`, `…/ui/TestTags.kt`, `…/net/TaldroClient.kt`, `…/di/AppGraph.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlanKeyTest.kt`, `…/vm/PlanRemoveTest.kt`, `…/plan/PlanKeyLogTest.kt`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanFixtures.kt`, `…/PlanScreenStatesTest.kt`, `…/PlanKeyNotKeptTest.kt`, `…/PlanRemoveSurfaceTest.kt`. Anything else: stop and rebase it out. Then `gh pr merge --squash <url>`.

---

# PR 3 — the refusals where the action is, and the AI counters (`feat/app-plan-refusals`)

## Task 10: `ErrorBanner` learns the plan — the way to it, no Retry, the pending palette

**Files:**
- Create: `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanRefusalBannerTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlanRefusalSurfacesTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/ErrorBanner.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Navigator.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TaldroApp.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`
- Branch: `feat/app-plan-refusals` (start it here, after PR 1 merged: `git fetch origin main && git switch -c feat/app-plan-refusals origin/main`)

**Interfaces:**

```kotlin
// ui/nav/Navigator.kt
val LocalOpenPlan: ProvidableCompositionLocal<(() -> Unit)?>   // null outside the signed-in graph
// ui/TestTags.kt
fun planLinkOf(bannerTag: String): String   // "home.error" -> "home.errorPlan"
// ui/components/ErrorBanner.kt — signature unchanged
```

Where each refusal lands is decided question 6's table. This task is the `ErrorBanner` half and the proof that the screens with their own `Forbidden` sentence no longer misreport a plan refusal; Task 11 is the four surfaces that word it by context; Task 12 is the AI.

- [ ] **Step 1: The failing tests**

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanRefusalBannerTest.kt`:

```kotlin
package com.taldro.app.android

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.net.PlanReason
import com.taldro.app.net.PlanRefusal
import com.taldro.app.net.TaldroError
import com.taldro.app.plan.PlanCopy
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.nav.LocalOpenPlan
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The banner every create, edit, tag and photo write shows its failure in -- Home, a Place, Item, the draft form,
 * the Stow panel, the resolve sheet -- meeting a plan refusal (plans plan, decided question 6).
 */
@RunWith(AndroidJUnit4::class)
class PlanRefusalBannerTest {
    @get:Rule
    val compose = createComposeRule()

    private fun refused(
        reason: PlanReason,
        limit: Long? = null,
        used: Long? = null,
        seats: Long? = null,
    ) = TaldroError.PlanRefused(PlanRefusal(reason, limit = limit, used = used, seats = seats), 403, "the API said this", "r1")

    private fun show(
        error: TaldroError,
        openPlan: (() -> Unit)?,
        onRetry: () -> Unit = {},
    ) {
        compose.setContent {
            TaldroTheme {
                CompositionLocalProvider(LocalOpenPlan provides openPlan) {
                    ErrorBanner(
                        error = error,
                        tag = Tags.HOME_ERROR,
                        codeTag = Tags.HOME_ERROR_CODE,
                        retryTag = Tags.HOME_ERROR_RETRY,
                        onRetry = onRetry,
                    )
                }
            }
        }
    }

    /**
     * **MUST-RUN mutation MC1.** The item limit, where the create is: the plan's sentence (never the API's), the
     * wire code beside it, **See your plan**, and no Retry -- the same request would be refused again.
     * Mutation: `val plan: TaldroError.PlanRefused? = null` in `ErrorBanner` (it treats a plan refusal like any
     * other error) -> Retry is composed and `assertDoesNotExist()` on it fails first; the link is gone too. Only
     * the plan branch composes a node tagged `planLinkOf(tag)` or leaves Retry out.
     */
    @Test
    fun explains_the_item_limit_where_the_create_is_with_a_way_to_the_plan() {
        var opened = 0
        var retried = 0
        show(refused(PlanReason.ITEMS_EXCEEDED, limit = 2000, used = 2000), openPlan = { opened += 1 }, onRetry = { retried += 1 })

        compose.onNodeWithText(PlanCopy.itemsFullRefused(2000)).assertIsDisplayed()
        compose.onNodeWithText("the API said this").assertDoesNotExist()
        compose.onNodeWithTag(Tags.HOME_ERROR_CODE).assertTextEquals("forbidden")
        compose.onNodeWithTag(Tags.HOME_ERROR_RETRY).assertDoesNotExist()
        compose.onNodeWithTag(Tags.planLinkOf(Tags.HOME_ERROR)).assertTextEquals(PlanCopy.PLAN_LINK).performClick()
        assertEquals(1, opened)
        assertEquals(0, retried)
    }

    /** A seat is on somebody else's plan: only an owner of that inventory can change it, so no link is offered. */
    @Test
    fun a_seat_refusal_offers_no_way_to_the_plan() {
        show(refused(PlanReason.SEATS_USED, seats = 8, used = 8), openPlan = {})
        compose.onNodeWithText(PlanCopy.SEATS_REFUSED).assertIsDisplayed()
        compose.onNodeWithTag(Tags.planLinkOf(Tags.HOME_ERROR)).assertDoesNotExist()
    }

    /** Signed out there is no plan to see: `LocalOpenPlan` is provided only by the signed-in graph. */
    @Test
    fun without_a_signed_in_graph_there_is_no_link() {
        show(refused(PlanReason.ITEMS_EXCEEDED, limit = 2000, used = 2104), openPlan = null)
        compose.onNodeWithText(PlanCopy.itemsOverRefused(2000, 2104)).assertIsDisplayed()
        compose.onNodeWithTag(Tags.planLinkOf(Tags.HOME_ERROR)).assertDoesNotExist()
    }

    /** Every other failure reads exactly as before, Retry included. */
    @Test
    fun every_other_failure_reads_as_before_with_its_retry() {
        var retried = 0
        show(TaldroError.Server(500, "Something broke", "r2"), openPlan = {}, onRetry = { retried += 1 })
        compose.onNodeWithText("Something broke").assertIsDisplayed()
        compose.onNodeWithTag(Tags.planLinkOf(Tags.HOME_ERROR)).assertDoesNotExist()
        compose.onNodeWithTag(Tags.HOME_ERROR_RETRY).performClick()
        assertEquals(1, retried)
    }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlanRefusalSurfacesTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.planRefusalDetails
import com.taldro.app.fake.seedInventory
import com.taldro.app.plan.PlanCopy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The screens that keep an error line of their own, and map every `Forbidden` to a sentence of their own, meeting
 * a plan refusal (plans plan, decided question 6). Trash said "You can only view this inventory" to an OWNER whose
 * restore met the item limit -- false, and no help.
 */
class PlanRefusalSurfacesTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    /**
     * **MUST-RUN mutation MC2.** A restore at the limit, on Trash, in the plan's words.
     * Mutation: parse every `forbidden` as a `Forbidden` in `ErrorParser` (`planRefusal(details)?.takeIf { false }`)
     * -> Trash's `is TaldroError.Forbidden ->` arm catches it and the first assertion reads "You can only view this
     * inventory". Nothing else produces the plan's sentence here: `TrashViewModel` has no plan code of its own,
     * the words reach it only through `PlanRefused.message`.
     */
    @Test
    fun a_restore_refused_at_the_limit_says_so_in_the_plan_s_words() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val shelf = g.server.seedInventory(owner, "Home")
            g.signedIn(owner, shelf.inventory.id)
            g.server.fail(
                "POST",
                "/inventories/${shelf.inventory.id}/items/${shelf.trashed.id}/restore",
                403,
                "forbidden",
                details = planRefusalDetails("plan_items_exceeded", "limit" to 2000L, "used" to 2000L),
            )
            val vm = TrashViewModel(items = g.items, trash = g.trash, active = g.active, scope = g.scope)
            advanceUntilIdle()
            vm.state.first { it.loaded }

            vm.restore(shelf.trashed.id)
            advanceUntilIdle()
            val state = vm.state.first { !it.busy && it.error != null }

            assertEquals(PlanCopy.itemsFullRefused(2000), state.errorMessage)
            assertEquals("forbidden", state.error?.code)
            g.close()
        }
}
```

- [ ] **Step 2: Run them, see them fail**

Run: `git add app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanRefusalBannerTest.kt app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlanRefusalSurfacesTest.kt && git commit -m "test(app): plan refusals where the action is, red first" && git push -u origin feat/app-plan-refusals`

Run: `w0-build feat/app-plan-refusals 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.PlanRefusalSurfacesTest" :androidApp:compileDebugAndroidTestKotlin; echo "EXIT=$?"'`

Expected: `EXIT=1` — the unit test PASSES already (PR 1's `PlanRefused` fell through Trash's `else -> error.message`: that is the design working), and the instrumented source fails to compile on `Unresolved reference 'LocalOpenPlan'` and `'planLinkOf'`. Record the green unit test in the PR body: it is the proof that PR 1's variant fixed Trash, and MC2 is what keeps it fixed.

- [ ] **Step 3: The link's way in, and its tag**

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Navigator.kt`, after `LocalNavigator`:

```kotlin
/**
 * **See your plan** (#186): how a banner that explains a plan refusal reaches the plan screen without knowing
 * the navigator. Provided by `TaldroApp` over the signed-in graph ONLY -- the nav host and the resolve sheet both
 * -- so a signed-out screen, where there is no plan to see, never offers the link. Null elsewhere.
 */
val LocalOpenPlan: ProvidableCompositionLocal<(() -> Unit)?> = staticCompositionLocalOf { null }
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TaldroApp.kt`, add the imports `androidx.compose.runtime.CompositionLocalProvider` (if absent) and `com.taldro.app.ui.nav.LocalOpenPlan`; in the `else ->` (signed-in) branch, after `val navigator = remember(nav) { graph.navigatorFactory(nav) }` add `val openPlan: () -> Unit = remember(navigator) { { navigator.openPlan() } }`, and wrap the `Box(modifier = Modifier.fillMaxSize()) { … }` in `CompositionLocalProvider(LocalOpenPlan provides openPlan) { … }`.

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, beside the other builders:

```kotlin
    /** **See your plan** inside the banner tagged [bannerTag]: `home.error` -> `home.errorPlan` (#186). */
    fun planLinkOf(bannerTag: String): String = "${bannerTag}Plan"
```

- [ ] **Step 4: The banner**

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/ErrorBanner.kt`, add the imports `com.taldro.app.plan.PlanCopy`, `com.taldro.app.ui.Tags`, `com.taldro.app.ui.nav.LocalOpenPlan` and `com.taldro.app.ui.theme.extended`; keep the existing KDoc and append this paragraph to it:

```kotlin
 *
 * A plan refusal (#186) is an explanation, not a fault: its text is already the plan's sentence
 * (`TaldroError.PlanRefused.message`), and the banner adds what a sentence cannot carry -- **See your plan** where
 * the reader's own plan is the lever and a signed-in graph provides the way ([LocalOpenPlan]), no **Retry** (the
 * same request would be refused again), and the `pending` palette the web uses instead of `errorContainer`.
```

and replace the function itself with:

```kotlin
@Composable
fun ErrorBanner(
    error: TaldroError,
    tag: String,
    codeTag: String,
    modifier: Modifier = Modifier,
    retryTag: String? = null,
    onRetry: (() -> Unit)? = null,
) {
    val plan = error as? TaldroError.PlanRefused
    val openPlan = LocalOpenPlan.current
    Surface(
        color = if (plan != null) MaterialTheme.extended.trashedContainer else MaterialTheme.colorScheme.errorContainer,
        contentColor =
            if (plan != null) MaterialTheme.extended.onTrashedContainer else MaterialTheme.colorScheme.onErrorContainer,
        modifier = modifier.fillMaxWidth().testTag(tag),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(text = error.message, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = error.code,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag(codeTag),
            )
            if (plan != null && openPlan != null && PlanCopy.offersPlanLink(plan)) {
                TextButton(
                    onClick = openPlan,
                    modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.planLinkOf(tag)),
                ) { Text(PlanCopy.PLAN_LINK) }
            }
            if (plan == null && onRetry != null && retryTag != null) {
                TextButton(
                    onClick = onRetry,
                    modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(retryTag),
                ) {
                    Text("Retry")
                }
            }
        }
    }
}
```

- [ ] **Step 5: Run them, see them pass; compile the instrumented half**

Run: `git add app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/ErrorBanner.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Navigator.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/TaldroApp.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt && git commit -m "feat(app): a plan refusal in a banner offers the way to the plan and no Retry" && git push`

Run: `w0-build feat/app-plan-refusals 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.PlanRefusalSurfacesTest" --tests "com.taldro.app.ui.TagsTest" :androidApp:compileDebugAndroidTestKotlin; echo "EXIT=$?"'`

Expected: `EXIT=0`. `PlanRefusalBannerTest` runs in Task 13's emulator run.

- [ ] **Step 6: The mutations** (run in Task 13)

1. **MUST-RUN MC1** (instrumented) — `val plan: TaldroError.PlanRefused? = null` in `ErrorBanner` → `explains_the_item_limit_where_the_create_is_with_a_way_to_the_plan` fails on `onNodeWithTag(Tags.HOME_ERROR_RETRY).assertDoesNotExist()`.
2. **MUST-RUN MC2** — `planRefusal(details)?.takeIf { false }?.let { TaldroError.PlanRefused(it, status, message, id) }` in `ErrorParser` → `a_restore_refused_at_the_limit_says_so_in_the_plan_s_words` fails on the first assertion (reads "You can only view this inventory").
3. Not run — drop `&& PlanCopy.offersPlanLink(plan)` → `a_seat_refusal_offers_no_way_to_the_plan`.
4. Not run — `staticCompositionLocalOf { {} }` as the default of `LocalOpenPlan` → `without_a_signed_in_graph_there_is_no_link`.

- [ ] **Step 7: Format and commit**

Run: `w0-fmt feat/app-plan-refusals app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/ErrorBanner.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Navigator.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/TaldroApp.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanRefusalBannerTest.kt app/shared/src/commonTest/kotlin/com/taldro/app/vm/PlanRefusalSurfacesTest.kt | git apply`

If it printed a diff: `git add` exactly those paths, `git commit -m "style(app): ktlint format"`, `git push`.

---

## Task 11: The four surfaces that word a refusal by where it happened — join, register, a role change, the import

**Files:**
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/vm/MembersViewModel.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/vm/InventoriesViewModel.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SignInViewModel.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/text/ImportCopy.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/MembersViewModelTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/InventoriesViewModelTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SignInViewModelTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ui/text/ImportCopyTest.kt`
- Branch: `feat/app-plan-refusals` (continues Task 10)

**Interfaces:** no new public symbol. `InventoriesUiState.withError(error, context: PlanContext = PlanContext.NONE)` (private) gains the context.

- [ ] **Step 1: The failing tests**

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/vm/MembersViewModelTest.kt` (imports `com.taldro.app.fake.planRefusalDetails`, `com.taldro.app.plan.PlanCopy`):

```kotlin
    /**
     * A promotion past the plan's seats says how many are taken and what frees one: the owner reading it is the one
     * person who can act on it (web plan, decided question 5).
     * Mutation: drop the `PlanRefused` arm of `withError` -> the line reads the context-free `SEATS_REFUSED`.
     */
    @Test
    fun a_promotion_past_the_seats_says_how_many_are_taken() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val mate = g.server.addUser("mate@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.server.addMember(home.id, mate, "viewer")
            g.signedIn(owner, home.id)
            g.server.respond(
                "GET",
                "/inventories/${home.id}/members",
                200,
                bodies(memberBody(owner.id, owner.email, "owner"), memberBody(mate.id, mate.email, "viewer")),
            )
            g.server.respond("GET", "/inventories/${home.id}/invites", 200, bodies())
            val vm = members(g)
            awaitState(vm.state) { !it.loading }
            g.server.fail(
                "PATCH",
                "/inventories/${home.id}/members/${mate.id}",
                403,
                "forbidden",
                details = planRefusalDetails("plan_seats_used", "seats" to 8L, "used" to 8L),
            )

            vm.cycleRole(mate.id)
            awaitState(vm.state) { it.busyUserId == null && it.error != null }

            assertEquals(PlanCopy.seatsPromoteRefused(8, 8), vm.state.value.errorMessage)
            assertEquals("forbidden", vm.state.value.error?.code)
            g.close()
        }
```

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/vm/InventoriesViewModelTest.kt` (imports `com.taldro.app.fake.planRefusalDetails`, `com.taldro.app.plan.PlanCopy`):

```kotlin
    /**
     * Joining as someone who can edit, with every seat of the inventory's plan taken: the joiner is not the plan's
     * holder, so no numbers -- what they can ask for instead.
     * Mutation: `withError(result.error)` without `PlanContext.JOIN` in `join` -> the line reads `SEATS_REFUSED`.
     */
    @Test
    fun joiningWithEverySeatTakenSaysWhatToAskFor() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = viewModelOver(g, "inv-a" to "A")
            g.server.fail(
                "POST",
                "/invites/FULL/accept",
                403,
                "forbidden",
                details = planRefusalDetails("plan_seats_used", "seats" to 8L, "used" to 8L),
            )

            vm.toggleJoin()
            vm.setJoinCode("full")
            awaitUi(vm) { it.preview != null || it.error != null }
            vm.join()
            awaitUi(vm) { !it.busy && it.error?.code == "forbidden" }

            assertEquals(PlanCopy.SEATS_JOIN_REFUSED, vm.uiState.value.errorMessage)
            g.close()
        }
```

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SignInViewModelTest.kt` (imports `com.taldro.app.fake.planRefusalDetails`, `com.taldro.app.plan.PlanCopy`):

```kotlin
    /**
     * A registration whose invite would take a seat that does not exist is refused WHOLE -- no account was created
     * (API decided question 19) -- and the sentence says so, and what to ask the inviter for.
     * Mutation: drop the `PlanRefused` arm of `message` -> the line reads the generic "Something went wrong".
     */
    @Test
    fun aRegistrationWithEverySeatTakenCreatesNothingAndSaysSo() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.fail(
                "POST",
                "/auth/register",
                403,
                "forbidden",
                details = planRefusalDetails("plan_seats_used", "seats" to 1L, "used" to 1L),
            )
            val vm = viewModel(g)
            fillRegister(vm, code = "invite-1")

            vm.register()
            awaitState(vm) { !it.busy }

            assertEquals(PlanCopy.SEATS_REGISTER_REFUSED, vm.state.value.errorMessage)
            assertEquals("forbidden", vm.state.value.error?.code)
            assertNull(g.session.current.value)
            g.close()
        }
```

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/ui/text/ImportCopyTest.kt` (imports `com.taldro.app.net.PlanReason`, `com.taldro.app.net.PlanRefusal`, `com.taldro.app.net.TaldroError`, `com.taldro.app.plan.PlanCopy`):

```kotlin
    /**
     * An archive past the plan's item limit says what it would add against what the plan allows -- and, as every
     * import failure, that nothing was created. The server's own cap is unchanged.
     * Mutation: drop the `PlanRefused` arm of `failure` -> the plan refusal reads "The import did not finish."
     */
    @Test
    fun anArchivePastThePlansLimitSaysWhatItWouldAdd() {
        val refused =
            TaldroError.PlanRefused(
                PlanRefusal(PlanReason.ITEMS_EXCEEDED, limit = 2000, used = 1500, adding = 600),
                403,
                "api words",
                "r1",
            )
        assertEquals(PlanCopy.itemsImportRefused(600, 2000, 1500) + " " + ImportCopy.NOTHING_KEPT, ImportCopy.failure(refused))
        assertEquals(
            ImportCopy.TOO_MANY_ITEMS + " " + ImportCopy.NOTHING_KEPT,
            ImportCopy.failure(TaldroError.Forbidden(403, "x", "r", reason = "plan_item_limit")),
        )
    }
```

If a test file's helper names differ from these (`members`, `awaitState`, `viewModelOver`, `awaitUi`, `viewModel`, `fillRegister`, `bodies`, `memberBody`), use the file's own and say so in the PR body.

- [ ] **Step 2: Run them, see them fail**

Run: `git add app/shared/src/commonTest/kotlin/com/taldro/app/vm/MembersViewModelTest.kt app/shared/src/commonTest/kotlin/com/taldro/app/vm/InventoriesViewModelTest.kt app/shared/src/commonTest/kotlin/com/taldro/app/vm/SignInViewModelTest.kt app/shared/src/commonTest/kotlin/com/taldro/app/ui/text/ImportCopyTest.kt && git commit -m "test(app): the plan refusals worded by where they happened, red first" && git push`

Run: `w0-build feat/app-plan-refusals 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.MembersViewModelTest" --tests "com.taldro.app.vm.InventoriesViewModelTest" --tests "com.taldro.app.vm.SignInViewModelTest" --tests "com.taldro.app.ui.text.ImportCopyTest"; echo "EXIT=$?"'`

Expected: `EXIT=1` — four failures: Members and Inventories read `SEATS_REFUSED` (the context-free message), SignIn reads `Something went wrong`, the import reads `The import did not finish. Nothing was created — an import is all or nothing.`

- [ ] **Step 3: The four surfaces**

In `app/shared/src/commonMain/kotlin/com/taldro/app/vm/MembersViewModel.kt` (imports `com.taldro.app.plan.PlanContext`, `com.taldro.app.plan.PlanCopy`), make the first arm of the `when` in `withError`:

```kotlin
                    // #186: a promotion past the plan's seats. With its numbers, because the owner reading it is
                    // the one person who can free a seat (web plan, decided question 5).
                    is TaldroError.PlanRefused -> PlanCopy.refusalSentence(error.refusal, PlanContext.PROMOTE)
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/vm/InventoriesViewModel.kt` (same two imports), replace

```kotlin
    private fun InventoriesUiState.withError(error: TaldroError) = copy(error = error, errorMessage = error.message)
```

with

```kotlin
    /**
     * [context] words a plan refusal by where it happened (#186): only **Join** passes one. Everything else keeps
     * the error's own message, which for a plan refusal is already the plan's context-free sentence.
     */
    private fun InventoriesUiState.withError(
        error: TaldroError,
        context: PlanContext = PlanContext.NONE,
    ) = copy(error = error, errorMessage = PlanCopy.planRefusalLine(error, context) ?: error.message)
```

and in `join()`, `is ApiResult.Err -> _uiState.update { it.withError(result.error) }` becomes `is ApiResult.Err -> _uiState.update { it.withError(result.error, PlanContext.JOIN) }`.

In `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SignInViewModel.kt` (same two imports), make the first arm of the `when` in `message`:

```kotlin
            // #186: the invite would take a seat that does not exist, so no account was created. Only a
            // registration can meet this here; a login never does.
            error is TaldroError.PlanRefused -> PlanCopy.refusalSentence(error.refusal, PlanContext.REGISTER)
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/text/ImportCopy.kt`, in `failure`, directly before the `is TaldroError.Forbidden ->` arm:

```kotlin
                // #186: the archive would take the plan past its item limit. The message is already the plan's
                // sentence with the numbers (`adding`, `limit`, `used`); NOTHING_KEPT follows it like every
                // other import failure.
                is TaldroError.PlanRefused -> error.message
```

and add one sentence to `ImportCopy`'s KDoc: "A plan refusal (#186) is worded by `PlanCopy`, the plans wording table, and only followed here by [NOTHING_KEPT]."

- [ ] **Step 4: Run them, see them pass**

Run: `git add app/shared/src/commonMain/kotlin/com/taldro/app/vm/MembersViewModel.kt app/shared/src/commonMain/kotlin/com/taldro/app/vm/InventoriesViewModel.kt app/shared/src/commonMain/kotlin/com/taldro/app/vm/SignInViewModel.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/text/ImportCopy.kt && git commit -m "feat(app): join, register, a role change and the import word the plan refusal by where it happened" && git push`

Run: the same `w0-build` as Step 2 → `EXIT=0`.

- [ ] **Step 5: The mutations** (none must-run; listed in PR 3 as not run)

1. Drop the `PlanRefused` arm in `MembersViewModel.withError` → `a_promotion_past_the_seats_says_how_many_are_taken`.
2. `withError(result.error)` in `join` → `joiningWithEverySeatTakenSaysWhatToAskFor`.
3. Drop the `PlanRefused` arm in `SignInViewModel.message` → `aRegistrationWithEverySeatTakenCreatesNothingAndSaysSo`.
4. Drop the `PlanRefused` arm in `ImportCopy.failure` → `anArchivePastThePlansLimitSaysWhatItWouldAdd`.

- [ ] **Step 6: Format and commit**

Run: `w0-fmt feat/app-plan-refusals app/shared/src/commonMain/kotlin/com/taldro/app/vm/MembersViewModel.kt app/shared/src/commonMain/kotlin/com/taldro/app/vm/InventoriesViewModel.kt app/shared/src/commonMain/kotlin/com/taldro/app/vm/SignInViewModel.kt app/shared/src/commonMain/kotlin/com/taldro/app/ui/text/ImportCopy.kt app/shared/src/commonTest/kotlin/com/taldro/app/vm/MembersViewModelTest.kt app/shared/src/commonTest/kotlin/com/taldro/app/vm/InventoriesViewModelTest.kt app/shared/src/commonTest/kotlin/com/taldro/app/vm/SignInViewModelTest.kt app/shared/src/commonTest/kotlin/com/taldro/app/ui/text/ImportCopyTest.kt | git apply`

If it printed a diff: `git add` exactly those paths, `git commit -m "style(app): ktlint format"`, `git push`.

---

## Task 12: The AI surfaces — one counter, the covering plan's, and the plan's refusals

**Files:**
- Create: `app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCounterTest.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/AiAllowanceHereTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiRepository.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/vm/DraftViewModel.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/vm/AskViewModel.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/DraftScreen.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/AskScreen.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/fake/AiBodies.kt`, and every other file Step 1's grep finds
- Branch: `feat/app-plan-refusals` (continues Task 11)

**Interfaces:**

```kotlin
// ai/AiCopy.kt (top level beside the object)
enum class AiWhere { ACCOUNT, INVENTORY }
data class AiCounter(val text: String?, val exhausted: Boolean)
// in object AiCopy
val NO_COUNTER: AiCounter
fun aiCounter(mine: MyAi?, where: AiWhere, now: Instant = Clock.System.now()): AiCounter
// ai/AiRepository.kt
suspend fun allowanceHere(): ApiResult<MyAi>      // GET /me/ai?inventory=<active>
// the three UI states: `tasteRemaining: Long?` becomes `myAi: MyAi?`
DraftUiState.counter: AiCounter; AskUiState.counter: AiCounter; SettingsUiState.aiCounter: String?
// fake/AiBodies.kt
fun myAiBody(access: String = "taste", tasteRemaining: Int? = null, plan: String? = null, planStatus: String? = null, allowance: JsonObject? = null, seat: JsonObject? = null): JsonObject
fun allowanceBody(remaining: Long?, resetsAt: String? = null, pooled: Boolean = true): JsonObject
```

- [ ] **Step 1: Find every `tasteRemaining` the rename touches**

Run, locally: `git grep -n "tasteRemaining" -- app ':!app/shared/src/commonMain/kotlin/com/taldro/app/api/generated'`

On the day this plan was written the hits were in `vm/AskViewModel.kt`, `vm/DraftViewModel.kt`, `vm/SettingsViewModel.kt`, `commonTest/…/fake/AiBodies.kt`, `vm/AskSpeakTest.kt`, `vm/AskViewModelTest.kt`, `vm/AskVoiceTest.kt`, `vm/SettingsAiTest.kt`, `vm/ThreadsViewModelTest.kt`, and the instrumented `AiScreenshotTest.kt`, `AskShotsTest.kt`, `DraftFormTest.kt`, `SettingsAiBlockTest.kt`. Write the list into the PR body; every hit outside the generated client is rewritten by the rules in Step 5, whatever the list is on the day.

- [ ] **Step 2: The failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCounterTest.kt`:

```kotlin
package com.taldro.app.ai

import com.taldro.app.api.generated.models.AiAccess
import com.taldro.app.api.generated.models.AiSeatDto
import com.taldro.app.api.generated.models.AllowanceDto
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.api.generated.models.PlanName
import com.taldro.app.api.generated.models.PlanStatus
import com.taldro.app.fake.NOW
import com.taldro.app.fake.at
import com.taldro.app.net.PlanReason
import com.taldro.app.net.PlanRefusal
import com.taldro.app.net.TaldroError
import com.taldro.app.plan.PlanCopy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/**
 * What stands where the taste counter stood (web plan, Task 9; plans plan, decided question 9): the web's
 * `aiCounter`, case for case, so a person meets the same line beside **Draft from photo** on both clients.
 */
class AiCounterTest {
    private fun allowance(
        remaining: Long?,
        resetsAt: Instant? = at("2026-11-14T12:00:00Z"),
        pooled: Boolean = true,
    ) = AllowanceDto(
        periodEnd = at("2026-11-14T12:00:00Z"),
        periodStart = at("2026-10-14T12:00:00Z"),
        pooled = pooled,
        granted = 2400,
        remaining = remaining,
        resetsAt = resetsAt,
        rolledOver = 300,
    )

    private fun onPlan(
        plan: PlanName = PlanName.TEAMS,
        allowance: AllowanceDto? = null,
        seat: AiSeatDto? = null,
        access: AiAccess = AiAccess.TASTE,
    ) = MyAi(access = access, allowance = allowance, plan = plan, planStatus = PlanStatus.ACTIVE, seat = seat)

    /** On Free nothing changes: the taste counter is slice 1's, character for character. */
    @Test
    fun keeps_the_taste_counter_exactly_as_it_was() {
        assertEquals(
            AiCounter("3 free AI actions left", exhausted = false),
            AiCopy.aiCounter(MyAi(access = AiAccess.TASTE, tasteRemaining = 3), AiWhere.INVENTORY, NOW),
        )
        assertEquals(
            AiCounter("0 free AI actions left", exhausted = true),
            AiCopy.aiCounter(MyAi(access = AiAccess.TASTE, tasteRemaining = 0), AiWhere.INVENTORY, NOW),
        )
        assertEquals(AiCopy.NO_COUNTER, AiCopy.aiCounter(MyAi(access = AiAccess.ALL), AiWhere.ACCOUNT, NOW))
        assertEquals(AiCopy.NO_COUNTER, AiCopy.aiCounter(null, AiWhere.ACCOUNT, NOW))
    }

    /**
     * A plan's allowance stands where the taste counter stood, and at zero it says when more arrive instead of a
     * zero (spec, *Clients*). Unbounded is no counter at all.
     * Mutation: `actionsLeft(0, …)` at zero -> the second assertion reads "0 AI actions left until 14 Nov".
     */
    @Test
    fun counts_a_plan_s_allowance_and_says_when_more_arrive_instead_of_a_zero() {
        assertEquals(
            AiCounter("1 741 AI actions left until 14 Nov", exhausted = false),
            AiCopy.aiCounter(onPlan(allowance = allowance(1741)), AiWhere.INVENTORY, NOW),
        )
        assertEquals(
            AiCounter("No AI actions left until 14 Nov", exhausted = true),
            AiCopy.aiCounter(onPlan(allowance = allowance(0)), AiWhere.INVENTORY, NOW),
        )
        assertEquals(
            AiCopy.NO_COUNTER,
            AiCopy.aiCounter(onPlan(plan = PlanName.ENTERPRISE, allowance = allowance(null)), AiWhere.INVENTORY, NOW),
        )
    }

    /**
     * **MUST-RUN mutation MC3.** A lapsed plan answers `plan_expired`, not the taste (API decided question 24), so
     * the counter says the plan lapsed rather than offering an action the API would refuse.
     * Mutation: delete the `LAPSED` branch of `aiCounter` -> this body has no seat, no allowance, plan `FREE` and
     * no taste, so it falls through to `NO_COUNTER` and the first assertion fails. Nothing else returns
     * `AI_LAPSED`.
     */
    @Test
    fun says_the_plan_lapsed_rather_than_counting_a_taste_the_next_action_would_refuse() {
        val lapsed = MyAi(access = AiAccess.TASTE, plan = PlanName.FREE, planStatus = PlanStatus.LAPSED)
        assertEquals(AiCounter(PlanCopy.AI_LAPSED, exhausted = true), AiCopy.aiCounter(lapsed, AiWhere.INVENTORY, NOW))
        assertEquals(PlanCopy.AI_LAPSED_ACCOUNT, AiCopy.aiCounter(lapsed, AiWhere.ACCOUNT, NOW).text)
    }

    @Test
    fun says_a_home_seat_is_taken_by_others_and_that_a_plan_without_ai_has_none() {
        val home = allowance(80, resetsAt = null, pooled = false)
        assertEquals(
            AiCounter(PlanCopy.AI_SEATS_TAKEN, exhausted = true),
            AiCopy.aiCounter(onPlan(PlanName.HOME, home, AiSeatDto(held = false, of = 2, used = 2)), AiWhere.INVENTORY, NOW),
        )
        assertEquals(
            "80 AI actions left",
            AiCopy.aiCounter(onPlan(PlanName.HOME, home, AiSeatDto(held = true, of = 2, used = 2)), AiWhere.INVENTORY, NOW).text,
        )
        assertEquals(AiCounter(PlanCopy.AI_NOT_INCLUDED, exhausted = true), AiCopy.aiCounter(onPlan(), AiWhere.INVENTORY, NOW))
        assertEquals(PlanCopy.AI_NOT_INCLUDED_ACCOUNT, AiCopy.aiCounter(onPlan(), AiWhere.ACCOUNT, NOW).text)
        // Under `all` nothing is counted and AI works: there is nothing to say.
        assertEquals(AiCopy.NO_COUNTER, AiCopy.aiCounter(onPlan(access = AiAccess.ALL), AiWhere.INVENTORY, NOW))
    }

    /**
     * Both notices read the plan's reasons before their own two. A draft is a create, so the item limit can
     * refuse one too.
     * Mutation: drop `PlanCopy.planRefusalLine(error, PlanContext.AI) ?:` from `noticeForAsk` -> the first
     * assertion reads "No answer this time".
     */
    @Test
    fun the_two_notices_word_the_plan_s_refusals() {
        fun refused(
            reason: PlanReason,
            limit: Long? = null,
            used: Long? = null,
        ) = TaldroError.PlanRefused(PlanRefusal(reason, limit = limit, used = used), 403, "x", "r")
        assertEquals(PlanCopy.AI_NOT_INCLUDED, AiCopy.noticeForAsk(refused(PlanReason.NO_AI)))
        assertEquals(PlanCopy.AI_SEATS_TAKEN, AiCopy.noticeFor(refused(PlanReason.SEATS_USED)))
        assertEquals("No AI actions left on this plan", AiCopy.noticeForAsk(refused(PlanReason.ALLOWANCE_USED)))
        assertEquals(
            PlanCopy.itemsFullRefused(2000),
            AiCopy.noticeFor(refused(PlanReason.ITEMS_EXCEEDED, limit = 2000, used = 2000)),
        )
        assertEquals(
            AiCopy.EXHAUSTED,
            AiCopy.noticeFor(TaldroError.Forbidden(403, "x", "r", reason = AiCopy.REASON_ALLOWANCE_USED)),
        )
    }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/AiAllowanceHereTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.allowanceBody
import com.taldro.app.fake.myAiBody
import com.taldro.app.fake.seedInventory
import com.taldro.app.fake.serverBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * An AI action is charged to the plan covering the inventory it happens in, which may be somebody else's plan
 * (spec, *Which inventories a plan covers*). So the counter beside **Ask** asks about THIS inventory.
 */
class AiAllowanceHereTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    /**
     * **MUST-RUN mutation MC4.**
     * Mutation: `allowanceHere()` calls `ai.myAi()` without `inventory` -> the recorded query has no `inventory`
     * and the first assertion fails. Nothing else puts an `inventory` on `GET /me/ai`: `allowance()` (Settings)
     * deliberately asks about the account, and the generated `myAi` adds the parameter only from its argument.
     */
    @Test
    fun inside_an_inventory_the_counter_is_what_pays_there() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            val user = g.server.addUser("owner@example.com")
            val shelf = g.server.seedInventory(user, "Home")
            g.server.respond("GET", "/server", 200, serverBody(ask = true, smartSearch = true))
            g.server.respond(
                "GET",
                "/me/ai",
                200,
                myAiBody(plan = "teams", planStatus = "active", allowance = allowanceBody(remaining = 80)),
            )
            g.signedIn(user, shelf.inventory.id)
            g.server.clearRequests()

            val vm = g.graph.askViewModel(null)
            advanceUntilIdle()

            assertEquals(shelf.inventory.id, g.server.lastRequest("GET", "/me/ai").query["inventory"])
            assertEquals("80 AI actions left", vm.state.value.counter.text)
            g.close()
        }
}
```

In `app/shared/src/commonTest/kotlin/com/taldro/app/fake/AiBodies.kt` (imports `kotlinx.serialization.json.JsonNull`), replace `myAiBody` with:

```kotlin
/**
 * `GET /me/ai`. `taste_remaining` absent is "no counter applies to you", never "none left". The plan fields
 * (#186) are optional in the contract and absent unless a test names them, so every older caller is unchanged.
 */
fun myAiBody(
    access: String = "taste",
    tasteRemaining: Int? = null,
    plan: String? = null,
    planStatus: String? = null,
    allowance: JsonObject? = null,
    seat: JsonObject? = null,
): JsonObject =
    buildJsonObject {
        put("access", JsonPrimitive(access))
        tasteRemaining?.let { put("taste_remaining", JsonPrimitive(it)) }
        plan?.let { put("plan", JsonPrimitive(it)) }
        planStatus?.let { put("plan_status", JsonPrimitive(it)) }
        allowance?.let { put("allowance", it) }
        seat?.let { put("seat", it) }
    }

/** `MyAi.allowance`: the spec's month, with [remaining] null meaning an unbounded pool. */
fun allowanceBody(
    remaining: Long?,
    resetsAt: String? = null,
    pooled: Boolean = true,
): JsonObject =
    buildJsonObject {
        put("remaining", remaining?.let { JsonPrimitive(it) } ?: JsonNull)
        put("granted", JsonPrimitive(2400))
        put("rolled_over", JsonPrimitive(300))
        put("pooled", JsonPrimitive(pooled))
        put("period_start", JsonPrimitive("2026-10-14T12:00:00Z"))
        put("period_end", JsonPrimitive("2026-11-14T12:00:00Z"))
        put("resets_at", resetsAt?.let { JsonPrimitive(it) } ?: JsonNull)
    }
```

- [ ] **Step 3: Run them, see them fail**

Run: `git add app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCounterTest.kt app/shared/src/commonTest/kotlin/com/taldro/app/vm/AiAllowanceHereTest.kt app/shared/src/commonTest/kotlin/com/taldro/app/fake/AiBodies.kt && git commit -m "test(app): the AI counter is the covering plan's, red first" && git push`

Run: `w0-build feat/app-plan-refusals 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ai.AiCounterTest" --tests "com.taldro.app.vm.AiAllowanceHereTest"; echo "EXIT=$?"'`

Expected: `EXIT=1` — `Unresolved reference 'AiCounter'`, `'AiWhere'`, `'aiCounter'`, `'NO_COUNTER'`, and `'counter'` has no `text`.

- [ ] **Step 4: The counter and the notices**

In `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt`, add the imports `com.taldro.app.api.generated.models.AiAccess`, `com.taldro.app.api.generated.models.MyAi`, `com.taldro.app.api.generated.models.PlanName`, `com.taldro.app.api.generated.models.PlanStatus`, `com.taldro.app.plan.PlanContext`, `com.taldro.app.plan.PlanCopy`, `kotlin.time.Clock`, `kotlin.time.Instant`; above `object AiCopy`:

```kotlin
/** Which answer a counter stands for: the account's strongest plan (Settings) or the plan paying here. */
enum class AiWhere { ACCOUNT, INVENTORY }

/**
 * The line beside an AI action, and whether the action is worth offering. [text] null is "no counter", never
 * "none left"; [exhausted] is "the next action can only be refused" -- the draft form disables **Draft from
 * photo** on it, as it did on a spent taste. The web's third field, `alert`, has no counterpart here: this app's
 * slice 1 never raised a spent taste as an alert before an attempt (plans plan, decided question 9).
 */
data class AiCounter(
    val text: String?,
    val exhausted: Boolean,
)
```

inside `object AiCopy`, after `aiActionsLeft`:

```kotlin
    // --- Plans and capacity (#186): what stands where the taste counter stood ---

    val NO_COUNTER: AiCounter = AiCounter(text = null, exhausted = false)

    private fun blocked(text: String): AiCounter = AiCounter(text, exhausted = true)

    /**
     * `GET /me/ai` as the line beside an AI action: `ui/web/src/ai/copy.ts`'s `aiCounter`, branch for branch.
     *
     * In order: a lapsed plan (it answers `plan_expired`, so a taste counter would offer an action the API
     * refuses) → an AI seat taken by others → the plan's allowance → a plan in force with no allowance on a
     * counting server, which sold no AI (the contract has no flag for it; this is the one case of the three
     * `allowance: null` means under `taste`) → the taste, as slice 1 wrote it. Under `all` nothing is counted.
     */
    fun aiCounter(
        mine: MyAi?,
        where: AiWhere,
        now: Instant = Clock.System.now(),
    ): AiCounter {
        if (mine == null) return NO_COUNTER
        val status = mine.planStatus ?: PlanStatus.NONE
        if (status == PlanStatus.LAPSED) {
            return blocked(if (where == AiWhere.ACCOUNT) PlanCopy.AI_LAPSED_ACCOUNT else PlanCopy.AI_LAPSED)
        }
        val seat = mine.seat
        if (seat != null && !seat.held && seat.of > 0 && seat.used >= seat.of) return blocked(PlanCopy.AI_SEATS_TAKEN)
        val allowance = mine.allowance
        if (allowance != null) {
            val remaining = allowance.remaining ?: return NO_COUNTER
            if (remaining == 0L) return blocked(PlanCopy.noActionsLeft(allowance.resetsAt, now))
            return AiCounter(PlanCopy.actionsLeft(remaining, allowance.resetsAt, now), exhausted = false)
        }
        val plan = mine.plan ?: PlanName.FREE
        val inForce = status == PlanStatus.ACTIVE || status == PlanStatus.GRACE
        if (mine.access == AiAccess.TASTE && plan != PlanName.FREE && inForce) {
            return blocked(if (where == AiWhere.ACCOUNT) PlanCopy.AI_NOT_INCLUDED_ACCOUNT else PlanCopy.AI_NOT_INCLUDED)
        }
        val n = mine.tasteRemaining ?: return NO_COUNTER
        return AiCounter(aiActionsLeft(n), exhausted = n == 0L)
    }
```

and make both notices read the plan first — `noticeFor` becomes

```kotlin
    fun noticeFor(error: TaldroError): String =
        // A plan's refusal first (#186): the allowance paused until a date, a seat, a lapse, a plan without AI,
        // or a draft at the item limit -- each the plan's own sentence.
        PlanCopy.planRefusalLine(error, PlanContext.AI)
            ?: when {
                error is TaldroError.Forbidden && error.reason == REASON_ALLOWANCE_USED -> EXHAUSTED
                error is TaldroError.Forbidden && error.reason == REASON_EMAIL_UNVERIFIED -> UNVERIFIED
                else -> FAILED
            }
```

and `noticeForAsk` the same with `ASK_FAILED` in its `else`.

In `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiRepository.kt`, after `allowance()`:

```kotlin
    /**
     * `GET /me/ai?inventory=<active>`: what pays for AI in the inventory on screen (#186) -- an AI action is
     * charged to the plan covering the inventory it happens in, which may be somebody else's plan. The draft
     * form and the ask screen ask this; Settings asks [allowance], the account's strongest plan.
     */
    suspend fun allowanceHere(): ApiResult<MyAi> {
        val inv = active.id ?: return noInventory()
        return client.call { ai.myAi(inventory = inv) }
    }
```

- [ ] **Step 5: The three states, and the rename**

Apply these rules to every hit of Step 1's grep:

- `DraftUiState`, `AskUiState`, `SettingsUiState`: the field `val tasteRemaining: Long? = null` (and its KDoc) becomes

  ```kotlin
      /** `GET /me/ai`, whole (#186): the counter is decided from all of it, not from the taste alone. */
      val myAi: MyAi? = null,
  ```

- `DraftUiState.counter` becomes `val counter: AiCounter get() = AiCopy.aiCounter(myAi, AiWhere.INVENTORY)`, and `canDraftNow`'s `tasteRemaining != 0L` becomes `!counter.exhausted` (its KDoc: "and an allowance that is not spent — `counter.exhausted`, which a spent taste, a spent plan allowance, a lapsed plan, a seat taken by others and a plan without AI all set"). `AskUiState.counter` becomes `val counter: AiCounter get() = AiCopy.aiCounter(myAi, AiWhere.INVENTORY)`; `AskUiState.canSend` is unchanged (Ask stays enabled, as today). `SettingsUiState.aiCounter` becomes `val aiCounter: String? get() = AiCopy.aiCounter(myAi, AiWhere.ACCOUNT).text`.
- `refreshAllowance()` in `DraftViewModel` and `AskViewModel` calls `ai.allowanceHere()` and stores `copy(myAi = result.value)`; in `SettingsViewModel` it keeps `ai.allowance()` and stores `copy(myAi = result.value)`. Any other `tasteRemaining = it.tasteRemaining` in those view models becomes `myAi = it.myAi`.
- `DraftScreen.kt`: `state.counter?.let {` becomes `state.counter.text?.let {`. `AskScreen.kt`: `state.counter?.let { counter ->` becomes `state.counter.text?.let { counter ->`.
- In tests and instrumented tests: a state built with `tasteRemaining = N` becomes `myAi = MyAi(access = AiAccess.TASTE, tasteRemaining = N)` (imports `com.taldro.app.api.generated.models.MyAi`, `…AiAccess`); an assertion on `state.tasteRemaining` becomes one on `state.myAi?.tasteRemaining`; a local `myAi(remaining)` JSON helper stays as it is (it builds bodies, not states).

- [ ] **Step 6: Run them, see them pass — the whole AI suite with them**

Run: `git add` every file Steps 4 and 5 changed, by path (the list is the PR body's list from Step 1 plus `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt` and `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiRepository.kt`), then `git commit -m "feat(app): the AI counters are the covering plan's, and the notices speak the plan's refusals" && git push`

Run: `w0-build feat/app-plan-refusals 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ai.*" --tests "com.taldro.app.vm.Ask*" --tests "com.taldro.app.vm.Draft*" --tests "com.taldro.app.vm.Settings*" --tests "com.taldro.app.vm.Threads*" --tests "com.taldro.app.vm.AiAllowanceHereTest" :androidApp:compileDebugAndroidTestKotlin; echo "EXIT=$?"'`

Expected: `EXIT=0` — the new cases and every existing AI case (the taste counter unchanged, character for character).

- [ ] **Step 7: The mutations** (run in Task 13)

1. **MUST-RUN MC3** — delete the `if (status == PlanStatus.LAPSED) { … }` block of `aiCounter` → `says_the_plan_lapsed_rather_than_counting_a_taste_the_next_action_would_refuse` fails on its first assertion (`NO_COUNTER`).
2. **MUST-RUN MC4** — `return client.call { ai.myAi(inventory = inv) }` becomes `return client.call { ai.myAi() }` in `allowanceHere` → `inside_an_inventory_the_counter_is_what_pays_there` fails on `query["inventory"]` (null).
3. Not run — `actionsLeft(0, …)` at zero → `counts_a_plan_s_allowance_and_says_when_more_arrive_instead_of_a_zero`.
4. Not run — drop the plan line from `noticeForAsk` → `the_two_notices_word_the_plan_s_refusals`.

- [ ] **Step 8: Format and commit**

Run: `w0-fmt feat/app-plan-refusals <every path committed in Step 6> app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCounterTest.kt app/shared/src/commonTest/kotlin/com/taldro/app/vm/AiAllowanceHereTest.kt app/shared/src/commonTest/kotlin/com/taldro/app/fake/AiBodies.kt | git apply`

If it printed a diff: `git add` exactly those paths, `git commit -m "style(app): ktlint format"`, `git push`.

---

## Task 13: PR 3 — the whole gate, the must-run mutations, the emulator once, the merge

**Files:** none new. **Branch:** `feat/app-plan-refusals` — **opens and merges PR 3.**

- [ ] **Step 1: Rebase and the whole gate on the pushed sha**

Run: `git fetch origin main && git rebase origin/main && git push --force-with-lease` (if PR 2 merged first, `PlanScreen.kt` and `TestTags.kt` rebase cleanly: this PR touches different lines of `TestTags.kt` and none of `PlanScreen.kt`).

Run: `w0-build feat/app-plan-refusals 'mise run app:check && mise run app:client:check && cd app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64; echo "EXIT=$?"'` → `EXIT=0` on the pushed sha.

- [ ] **Step 2: The emulator, once, for the flows this PR can affect**

`ErrorBanner` (Home, a Place, Item, the draft form, the sheet), Trash, Members, Inventories (join and import), SignIn (register), the photo screen and the three AI counters changed. The flows over them: 02 (register with an invite), 04 (create, properties), 05 (photo), 11a (restore), 13 (create and tag), 14 (Trash), 23 (import), and 21 and 22 (ask, draft — the counters; about two cents, and skipped with one loud line without the owner's credentials).

Run: `w0-build feat/app-plan-refusals 'app/e2e/run.sh --flows 02,04,05,11a,13,14,21,22,23; echo "EXIT=$?"'` → `EXIT=0`, with `PlanRefusalBannerTest`'s four cases in the instrumented suite. On staging no e2e inventory meets a plan refusal (the seed owner holds an Enterprise key after the API plan's gate G1), so these flows prove nothing regressed; the refusals themselves are proved by the tests above.

- [ ] **Step 3: The must-run mutations, in one build-host call**

Write `/tmp/mut-feat-app-plan-refusals.sh`:

```bash
#!/usr/bin/env bash
# PR 3's must-run mutations. MC2, MC3, MC4: unit tests. MC1: instrumented, in one run.sh boot.
# Expect four "RED (good)" lines and an empty `git status` at the end.
set -u
cd "$(git rev-parse --show-toplevel)"
S=app/shared/src/commonMain/kotlin/com/taldro/app
unit() { # <id> <file> <perl expression> <test filter>
  local id="$1" file="$2" expr="$3" filter="$4"
  perl -0pi -e "$expr" "$file"
  if git diff --quiet -- "$file"; then echo "$id: NOT APPLIED -- apply by hand"; return; fi
  if (cd app && ./gradlew --no-daemon -q :shared:testDebugUnitTest --tests "$filter" >/dev/null 2>&1); then
    echo "$id: GREEN (bad)"
  else
    echo "$id: RED (good)"
  fi
  git checkout -- "$file"
}
unit MC2 "$S/net/ErrorParser.kt" 's/planRefusal\(details\)\?\.let \{ TaldroError\.PlanRefused/planRefusal(details)?.takeIf { false }?.let { TaldroError.PlanRefused/' \
  'com.taldro.app.vm.PlanRefusalSurfacesTest.a_restore_refused_at_the_limit_says_so_in_the_plan_s_words'
unit MC3 "$S/ai/AiCopy.kt" 's/if \(status == PlanStatus\.LAPSED\) \{\n.*?\n\s*\}\n//s' \
  'com.taldro.app.ai.AiCounterTest.says_the_plan_lapsed_rather_than_counting_a_taste_the_next_action_would_refuse'
unit MC4 "$S/ai/AiRepository.kt" 's/ai\.myAi\(inventory = inv\)/ai.myAi()/' \
  'com.taldro.app.vm.AiAllowanceHereTest.inside_an_inventory_the_counter_is_what_pays_there'

F="$S/ui/components/ErrorBanner.kt"
perl -0pi -e 's/val plan = error as\? TaldroError\.PlanRefused/val plan: TaldroError.PlanRefused? = null/' "$F"
if git diff --quiet -- "$F"; then echo "MC1: NOT APPLIED -- apply by hand"; fi
app/e2e/run.sh --flows 01 >/tmp/mut-feat-app-plan-refusals-run.log 2>&1
R=app/androidApp/build/outputs/androidTest-results/connected
grep -rA4 'testcase name="explains_the_item_limit_where_the_create_is_with_a_way_to_the_plan"' "$R" 2>/dev/null |
  grep -q '<failure' && echo "MC1: RED (good)" || echo "MC1: GREEN (bad)"
git checkout -- "$F"
git status --short
```

Run: `scp /tmp/mut-feat-app-plan-refusals.sh w0:/tmp/mut-feat-app-plan-refusals.sh`

Run: `w0-build feat/app-plan-refusals 'bash /tmp/mut-feat-app-plan-refusals.sh; echo "EXIT=$?"'`

Expected: `MC2`, `MC3`, `MC4`, `MC1` each `RED (good)`, no `git status` output, `EXIT=0`.

- [ ] **Step 4: PR 3**

```bash
gh pr create --title "feat(app): plans — the refusals where the action is, and the AI counters" --body "$(cat <<'BODY'
PR 3 of docs/superpowers/plans/2026-09-21-plans-android.md (issue #186, spec plan 10).

- A plan refusal is its own error (PR 1) whose message is the plan's sentence, so every surface that prints `error.message` speaks the plan's words; Trash no longer tells an owner at the item limit "You can only view this inventory".
- `ErrorBanner`: **See your plan** where the reader's own plan is the lever (never for a seat, never signed out), no Retry for a refusal, in the pending palette.
- Join, register, a role change and the import word the refusal by where it happened.
- The AI counters are the web's `aiCounter`, and beside Draft and Ask they ask `GET /me/ai?inventory=` — what pays there.

`tasteRemaining` → `myAi` touched: <the list from Task 12, Step 1>.

**How it was verified**
- The app gate on the build host, on this branch's sha: EXIT=0.
- `app/e2e/run.sh --flows 02,04,05,11a,13,14,21,22,23` (instrumented suite included): EXIT=0.

**Mutations run:** MC1, MC2, MC3, MC4 — all RED.
**Not run:** Task 10's 3–4, Task 11's 1–4, Task 12's 3–4.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
BODY
)"
gh pr diff <n> --name-only
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
```

Expected `gh pr diff --name-only`: `…/ui/components/ErrorBanner.kt`, `…/ui/nav/Navigator.kt`, `…/ui/TaldroApp.kt`, `…/ui/TestTags.kt`, `…/vm/MembersViewModel.kt`, `…/vm/InventoriesViewModel.kt`, `…/vm/SignInViewModel.kt`, `…/ui/text/ImportCopy.kt`, `…/ai/AiCopy.kt`, `…/ai/AiRepository.kt`, `…/vm/DraftViewModel.kt`, `…/vm/AskViewModel.kt`, `…/vm/SettingsViewModel.kt`, `…/ui/screens/DraftScreen.kt`, `…/ui/screens/AskScreen.kt`, the commonTest files of Tasks 10–12 and of Task 12's grep, and the instrumented `PlanRefusalBannerTest.kt` plus the four instrumented files Task 12's grep names — all under `app/`. Anything else: stop and rebase it out. Then `gh pr merge --squash <url>`.

---

# PR 4 — the captures, flow 24, the close-out (`test/app-plans-e2e`)

## Task 14: Light and dark captures of every new surface, beside the web's

**Files:**
- Create: `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanShotsTest.kt`, `docs/superpowers/specs/web-parity-shots/plans-android.md`, and 22 PNGs `docs/superpowers/specs/web-parity-shots/PL01`–`PL11-android-{light,dark}.png`
- Branch: `test/app-plans-e2e` (start it here, after PRs 2 and 3 merged: `git fetch origin main && git switch -c test/app-plans-e2e origin/main`)

**Interfaces:** consumes `PlanScreen(state, actions, now)`, `SettingsPlanBlock(plan, onOpen, now)`, `ErrorBanner(…)` under `LocalOpenPlan`, `AskScreen(state, actions, voice)`. No production code.

- [ ] **Step 1: The capture test**

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanShotsTest.kt`:

```kotlin
package com.taldro.app.android

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.api.generated.models.AiAccess
import com.taldro.app.api.generated.models.AllowanceDto
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.api.generated.models.PlanName
import com.taldro.app.api.generated.models.PlanStatus
import com.taldro.app.net.PlanReason
import com.taldro.app.net.PlanRefusal
import com.taldro.app.net.TaldroError
import com.taldro.app.plan.PlanCopy
import com.taldro.app.plan.PlanKey
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.nav.LocalOpenPlan
import com.taldro.app.ui.screens.AskActions
import com.taldro.app.ui.screens.AskScreen
import com.taldro.app.ui.screens.PlanActions
import com.taldro.app.ui.screens.PlanScreen
import com.taldro.app.ui.screens.SettingsPlanBlock
import com.taldro.app.ui.screens.VoiceState
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.AskUiState
import com.taldro.app.vm.PlanUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.ExperimentalTime

/**
 * `PL01`–`PL11`, light and dark: the eleven surfaces the web captures in `ui/web/scripts/plans-screenshots.mjs`,
 * in the same states, so `web-parity-shots/` holds each pair side by side (plans plan, decided question 14).
 * Evidence, not assertions. Every case composes a STATELESS half from fixed state -- no view model, no server,
 * no account, and a key that is a key's shape and nothing more.
 */
@OptIn(ExperimentalTime::class)
@RunWith(AndroidJUnit4::class)
class PlanShotsTest {
    @get:Rule
    val compose = createComposeRule()

    private val plain = PlanActions(onBack = {}, onRetry = {})

    private fun shoot(
        name: String,
        scrollTo: String? = null,
        content: @Composable () -> Unit,
    ) {
        val dark = mutableStateOf(false)
        compose.setContent { TaldroTheme(darkTheme = dark.value) { content() } }
        scrollTo?.let { compose.onNodeWithTag(it).performScrollTo() }
        save("$name-android-light")
        compose.runOnIdle { dark.value = true }
        scrollTo?.let { compose.onNodeWithTag(it).performScrollTo() }
        save("$name-android-dark")
    }

    private fun plan(
        state: PlanUiState,
        scrollTo: String? = null,
        name: String,
    ) = shoot(name, scrollTo) { PlanScreen(state = state, actions = plain, now = PlanSamples.NOW) }

    /** Free: the About line, the items with a bar, no seats, no AI, and **Enter a plan key** with the free hint. */
    @Test
    fun pl01_free() = plan(PlanUiState(plan = PlanSamples.free()), name = "PL01")

    /** Teams: seats, items at 92 %, the AI line; scrolled to the key held and the renewal hint. */
    @Test
    fun pl02_teams() = plan(PlanUiState(plan = PlanSamples.teams()), scrollTo = Tags.PLAN_KEY_HINT, name = "PL02")

    /** In grace: "— expired, grace until …", "it renews when the invoice is paid", no "until" on the AI line. */
    @Test
    fun pl03_grace() = plan(PlanUiState(plan = PlanSamples.grace()), name = "PL03")

    /** Lapsed: Free, whose plan expired, what changed, the key "(expired)". */
    @Test
    fun pl04_lapsed() = plan(PlanUiState(plan = PlanSamples.lapsed()), scrollTo = Tags.planHeld(0), name = "PL04")

    /** Over the limit: the bar full and the read-only warning. */
    @Test
    fun pl05_over() = plan(PlanUiState(plan = PlanSamples.over()), scrollTo = Tags.PLAN_ITEMS_WARNING, name = "PL05")

    /** A claimed key: the refusal in its own words, the code beside it, the key still in the field. */
    @Test
    fun pl06_claimed() =
        plan(
            PlanUiState(
                plan = PlanSamples.free(),
                key = PlanKey(PlanSamples.PLAN_KEY),
                keyRefusal = PlanCopy.KEY_CLAIMED,
                keyRefusalCode = "conflict",
            ),
            scrollTo = Tags.PLAN_KEY_REFUSAL_CODE,
            name = "PL06",
        )

    /** Removing a key: the inline confirmation, the sentence that says it can be pasted back, the hold. */
    @Test
    fun pl07_removing() =
        plan(
            PlanUiState(plan = PlanSamples.teams(), confirmingKeyId = PlanSamples.KEY_ID),
            scrollTo = Tags.planHeldConfirm(0),
            name = "PL07",
        )

    /** Instance mode: the operator's note, no field, no keys. */
    @Test
    fun pl08_instance() = plan(PlanUiState(plan = PlanSamples.instance()), scrollTo = Tags.PLAN_INSTANCE, name = "PL08")

    /** Settings' Plan group: the web's account card, word for word. */
    @Test
    fun pl09_settings_group() =
        shoot("PL09") {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    SettingsPlanBlock(PlanSamples.teams(), onOpen = {}, now = PlanSamples.NOW)
                }
            }
        }

    /** **New item** refused at the limit on Home: the plan's sentence, the code, **See your plan**, no Retry. */
    @Test
    fun pl10_refused_create() =
        shoot("PL10") {
            CompositionLocalProvider(LocalOpenPlan provides {}) {
                ErrorBanner(
                    error =
                        TaldroError.PlanRefused(
                            PlanRefusal(PlanReason.ITEMS_EXCEEDED, limit = 2000, used = 2000),
                            403,
                            "limit",
                            "req-7f3a",
                        ),
                    tag = Tags.HOME_ERROR,
                    codeTag = Tags.HOME_ERROR_CODE,
                    retryTag = Tags.HOME_ERROR_RETRY,
                    onRetry = {},
                )
            }
        }

    /** **Ask** with the plan's allowance spent: "No AI actions left until …" where the counter stands. */
    @Test
    fun pl11_ask_spent() =
        shoot("PL11") {
            AskScreen(
                state =
                    AskUiState(
                        canAsk = true,
                        myAi =
                            MyAi(
                                access = AiAccess.TASTE,
                                plan = PlanName.TEAMS,
                                planStatus = PlanStatus.ACTIVE,
                                allowance =
                                    AllowanceDto(
                                        periodEnd = PlanSamples.at("2026-11-14T12:00:00Z"),
                                        periodStart = PlanSamples.at("2026-10-14T12:00:00Z"),
                                        pooled = true,
                                        granted = 2400,
                                        remaining = 0,
                                        resetsAt = PlanSamples.at("2026-11-14T12:00:00Z"),
                                        rolledOver = 300,
                                    ),
                            ),
                    ),
                actions =
                    AskActions(onBack = {}, onTyped = {}, onSend = {}, onNewConversation = {}, onThreads = {}, onOpenItem = {}),
                voice = VoiceState(micAvailable = false),
            )
        }

    private fun save(name: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.filesDir, "brand-screenshots").apply { mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
```

If `AskActions` or `VoiceState` take different arguments on `main` by then, use `AskShotsTest`'s construction of them and say so in the PR body.

- [ ] **Step 2: Compile it**

Run: `git add app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanShotsTest.kt && git commit -m "test(app): light and dark captures of the plan surfaces" && git push -u origin test/app-plans-e2e`

Run: `w0-build test/app-plans-e2e 'cd app && ./gradlew --no-daemon :androidApp:compileDebugAndroidTestKotlin; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 3: Run the suite and pull the 22 files in the same call**

The files are in the debug app's private storage; another lane's install would wipe them, so they are read back in the SAME `w0-build` call as the run, the moment it ends — never as a tree, 22 named files as base64:

```bash
w0-build test/app-plans-e2e 'app/e2e/run.sh --flows 01; echo "RUN_EXIT=$?"; for n in 01 02 03 04 05 06 07 08 09 10 11; do for s in light dark; do echo "==== PL$n-android-$s"; "$ANDROID_HOME"/platform-tools/adb -s emulator-5554 exec-out run-as com.taldro.app.debug cat files/brand-screenshots/PL$n-android-$s.png | base64 -w0; echo; done; done; echo "EXIT=$?"'
```

If flow 24's prerequisites (Task 16, Step 5) are already met when this step runs, run `--flows 12,17,24` here instead of `--flows 01`: that boot is then both the captures and PR 4's one flow run, and Task 16's Step 5 is done by it.

Expected: `RUN_EXIT=0`, then 22 blocks. Locally, decode each block into exactly `docs/superpowers/specs/web-parity-shots/PL<nn>-android-<scheme>.png`. Open all 22 and check by eye: every string is legible in both schemes; the warning of PL05 is in the pending palette, not red; the hold of PL07 is outlined in `error`; PL10 has **See your plan** and no **Retry**; PL11's counter reads "No AI actions left until …".

- [ ] **Step 4: Say what each one shows**

Create `docs/superpowers/specs/web-parity-shots/plans-android.md`:

```markdown
# Plans and capacity on Android — captures

The Android half of the plan surfaces' parity pairs: the same eleven surfaces, in the same states, as the web's
`plans.md`, named `PL<nn>-android-<scheme>.png` beside the web's `PL<nn>-web-<scheme>.png`. Composed by
`app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanShotsTest.kt` from fixed state -- no view model,
no server, no account, and a key that is a key's shape and nothing more -- under `TaldroTheme` light and dark, on
the build host's AVD (Pixel 6 profile, 1080 × 2400). A capture is the screen's viewport, not the whole page; where
the surface under test is below the fold, the case scrolls to it first, and the table says where.

Produced with (see Task 14 of `docs/superpowers/plans/2026-09-21-plans-android.md` for the read-back):

    app/e2e/run.sh --flows 01

| Capture | Surface | What it has to show |
|---|---|---|
| `PL01` | the plan screen, Free | "Free, for personal use"; "1 204 of 2 000 items" with a bar; no Seats, no AI; **Enter a plan key** with the free hint. |
| `PL02` | the plan screen, Teams, scrolled to the key form | the AI line, **Your plan keys** with **Remove key…**, the renewal hint. |
| `PL03` | the plan screen, in grace | "— expired, grace until 15 Oct"; "it renews when the invoice is paid"; no "until" on the AI line. |
| `PL04` | the plan screen, lapsed, scrolled to the key held | "Free, for personal use"; "Acme GmbH’s plan expired on 1 Oct."; the key "(expired)". |
| `PL05` | the plan screen, over the limit | the bar full and the read-only warning in the pending palette. |
| `PL06` | the plan screen, a claimed key | "This key is already in use by another account. …", `conflict` beside it, the key still in the field. |
| `PL07` | the plan screen, removing a key | "Remove this plan key?", the sentence that says it can be pasted back, the hold **Remove key**, **Cancel**. |
| `PL08` | the plan screen, instance mode | the operator's note; no field, no keys. |
| `PL09` | Settings, the Plan group | the About line and **Plan details and key** (the web's account card). |
| `PL10` | Home, **New item** refused | "No room for more items: …" in the banner, `forbidden`, **See your plan**, no **Retry**. |
| `PL11` | **Ask**, allowance spent | "No AI actions left until 14 Nov" where the counter stands. |

Deliberately not captured, as on the web: the seat refusals on **Join**, **Create account** and a role change
(PL10's banner with another sentence and no link; each sentence is pinned by a test), and a Home plan's seat line
(pinned in `PlanCopyTest`).
```

- [ ] **Step 5: Commit**

```bash
git add docs/superpowers/specs/web-parity-shots/plans-android.md
for n in 01 02 03 04 05 06 07 08 09 10 11; do
  git add "docs/superpowers/specs/web-parity-shots/PL$n-android-light.png" \
          "docs/superpowers/specs/web-parity-shots/PL$n-android-dark.png"
done
git commit -m "docs(app): light and dark captures of the plan surfaces, beside the web's"
git push
```

---

## Task 15: The Maestro flow `24-plan-key`, its account, and its opt-in

**Files:**
- Create: `app/e2e/flows/24-plan-key.yaml`, `app/e2e/flows/subflows/sign-in-plan.yaml`
- Modify: `app/e2e/seed.sh`, `app/e2e/lib.sh`, `app/e2e/lib.ios.sh`, `app/e2e/run.sh` (usage text only), `app/e2e/test-lib.sh`
- Branch: `test/app-plans-e2e` (continues Task 14)

**Interfaces:**
- `.env.e2e` (build host, gate GA): `TALDRO_E2E_PLAN_EMAIL`, `TALDRO_E2E_PLAN_PASSWORD`, `TALDRO_E2E_PLAN_KEY`.
- `env.pass1` gains `E2E_PLAN_EMAIL`, `E2E_PLAN_PASSWORD`, `E2E_PLAN_KEY`, `E2E_PLAN_INVENTORY_ID` — only when the three variables are set.
- `lib.sh`: `plan_account_present()`; `select_flows` leaves 24 out of the default selection without it, loudly, and refuses `--flows 24`.

**The rules of this flow, from flow 17's fix (#295) — not optional, and written into the flow's header:**

1. On Settings and on the plan screen, Compose reports a control below the fold as a 32 px sliver under the bottom edge, and Maestro taps the sliver. So **every `tapOn` is preceded by a `scrollUntilVisible` to an element more than 32 px BELOW the target — never to the target itself**: `settings.tokenCreate` under the Plan group; `plan.end`, the 48 dp spacer that ends the plan screen, under the key form; `plan.keyField` under the keys held and their confirmation.
2. `hideKeyboard` on Android is an unconditional BACK. **It is sent only after waiting for the keyboard to be visible** (`extendedWaitUntil` on `com.google.android.inputmethod.latin:id/.*`), and followed by an `assertVisible` on the field it typed into — the tripwire if a BACK ever reaches the app.
3. A navigation `back` is preceded by an `assertNotVisible` on the keyboard, so it can only ever leave a screen.

- [ ] **Step 1: The failing test — the opt-in**

Append to `app/e2e/test-lib.sh`, before the `run_case` lines:

```bash
# Flow 24 redeems a real plan key on the target instance, as a fixed account, so it runs only where the build
# host's .env.e2e carries that account and its key (docs/superpowers/plans/2026-09-21-plans-android.md, decided
# question 15). Without the three variables the default selection leaves 24 out and SAYS so; asked for by name it
# is an error, because a silent skip would be a green run that never redeemed anything.
#
# Mutation: drop the `grep -vE '/24-'` line from `select_flows` -> the first assertion fails.
the_plan_flow_is_opt_in() {
  E2E_DIR="$PWD"
  TALDRO_E2E_PLAN_EMAIL="" TALDRO_E2E_PLAN_PASSWORD="" TALDRO_E2E_PLAN_KEY="" \
    select_flows "" 2>/dev/null | grep -q "/24-" && return 1
  TALDRO_E2E_PLAN_EMAIL=plan@taldro.test TALDRO_E2E_PLAN_PASSWORD=secret TALDRO_E2E_PLAN_KEY=k \
    select_flows "" 2>/dev/null | grep -q "/24-" || return 1

  local status=0
  ( TALDRO_E2E_PLAN_EMAIL="" TALDRO_E2E_PLAN_PASSWORD="" TALDRO_E2E_PLAN_KEY="" select_flows 24 >/dev/null 2>&1 ) ||
    status=$?
  [ "$status" -ne 0 ] || return 1

  # The skip is LOUD, as the AI flows' is: `select_flows` logs to stderr, so the line is captured from there.
  local said
  said="$(TALDRO_E2E_PLAN_EMAIL="" TALDRO_E2E_PLAN_PASSWORD="" TALDRO_E2E_PLAN_KEY="" select_flows "" 2>&1 >/dev/null)"
  case "$said" in
    *"flow 24 SKIPPED"*) return 0 ;;
    *) return 1 ;;
  esac
}
```

and `run_case the_plan_flow_is_opt_in` after `run_case the_ai_flow_is_opt_in`. It is shaped exactly like `the_ai_flow_is_opt_in`, which calls `select_flows` in the current shell with the variables set for that one call.

Run: `git add app/e2e/test-lib.sh && git commit -m "test(e2e): flow 24 is opt-in, red first" && git push`

Run: `w0-build test/app-plans-e2e 'cd app && bash e2e/test-lib.sh; echo "EXIT=$?"'`

Expected: `EXIT=1` — `the_plan_flow_is_opt_in` fails on its second assertion: with the variables set, no `/24-` file is selected, because neither the flow nor its selection rule exists yet.

- [ ] **Step 2: The selection**

In `app/e2e/lib.sh`, after `owner_credentials_present()`:

```bash
# True when .env.e2e carries the plan account and its key, which is what flow 24 signs in as and redeems
# (docs/superpowers/plans/2026-09-21-plans-android.md, decided question 15; the coordinator's gate GA).
plan_account_present() {
  [ -n "${TALDRO_E2E_PLAN_EMAIL:-}" ] && [ -n "${TALDRO_E2E_PLAN_PASSWORD:-}" ] && [ -n "${TALDRO_E2E_PLAN_KEY:-}" ]
}
```

and replace the default branch of `select_flows` (the `if [ -z "$csv" ]; then … return 0; fi` block) with:

```bash
  if [ -z "$csv" ]; then
    local all
    all="$(printf '%s\n' "$E2E_DIR"/flows/[0-9]*.yaml)"
    # Flows 21 and 22 call a real AI provider and cost money, so they are NOT in the default selection
    # unless this host has the owner's credentials. A provider outage or a spend limit must not be able to
    # turn every other lane's full-suite run red for a reason that is nothing to do with their change; the
    # lane that owns the AI slice, and the release gate, set the two variables and get them.
    if ! owner_credentials_present; then
      log "flows 21 and 22 SKIPPED: no owner credentials in .env.e2e (TALDRO_E2E_OWNER_EMAIL/PASSWORD)"
      all="$(printf '%s\n' "$all" | grep -vE '/(21|22)-')"
    fi
    # Flow 24 redeems a real plan key as a fixed account (#186); without that account there is nothing to redeem.
    if ! plan_account_present; then
      log "flow 24 SKIPPED: no plan account in .env.e2e (TALDRO_E2E_PLAN_EMAIL/PASSWORD/KEY)"
      all="$(printf '%s\n' "$all" | grep -vE '/24-')"
    fi
    printf '%s\n' "$all"
    return 0
  fi
```

and, beside the `21`/`22` check in the named branch:

```bash
    if [ "$number" = "24" ] && ! plan_account_present; then
      die "flow 24 needs TALDRO_E2E_PLAN_EMAIL, TALDRO_E2E_PLAN_PASSWORD and TALDRO_E2E_PLAN_KEY in .env.e2e (Bitwarden: taldro staging e2e plan account)"
    fi
```

In `app/e2e/lib.ios.sh`, `IOS_SKIP_FLOWS="${IOS_SKIP_FLOWS:-05,09,18,19,21,22,23}"` becomes `…:-05,09,18,19,21,22,23,24}` with the comment above it extended by "24 relies on Android's BACK-based `hideKeyboard` rule and has never run on a simulator". In `app/e2e/run.sh`'s `usage`, the `IOS_SKIP_FLOWS (default 05,09,18,19,21,22,23 …` line gains `,24`, and after the owner-credentials sentence add: "TALDRO_E2E_PLAN_EMAIL / TALDRO_E2E_PLAN_PASSWORD / TALDRO_E2E_PLAN_KEY (the staging e2e plan account and its key, for flow 24; without them 24 is left out of the default selection and an explicit --flows 24 fails)."

- [ ] **Step 3: The account, in `seed.sh`**

In `app/e2e/seed.sh`, extend the header's `Environment:` sentence with "and optionally TALDRO_E2E_PLAN_EMAIL / TALDRO_E2E_PLAN_PASSWORD / TALDRO_E2E_PLAN_KEY for flow 24 (see `plan_prepare`)"; after `OWNER_PASSWORD=…` add:

```bash
# The plan account, for flow 24 only (docs/superpowers/plans/2026-09-21-plans-android.md, decided question 15).
# A FIXED account, not the throwaway user: a key is claimed at most once per server, and a run that died after
# redeeming would leave it claimed by a user nobody can sign in as again. Its inventory's name does not start
# with "e2e-", so neither prune_old nor the teardown of the seed owner's inventories can ever match it.
PLAN_EMAIL="${TALDRO_E2E_PLAN_EMAIL:-}"
PLAN_PASSWORD="${TALDRO_E2E_PLAN_PASSWORD:-}"
PLAN_KEY="${TALDRO_E2E_PLAN_KEY:-}"
PLAN_INVENTORY_NAME="e2e plan account"
```

after `trash_item()`:

```bash
plan_account_present() { [ -n "$PLAN_EMAIL" ] && [ -n "$PLAN_PASSWORD" ] && [ -n "$PLAN_KEY" ]; }

# plan_login <invite code> -> token: sign in, or -- on a server that has never seen the account -- register it
# once with the invite, which also makes it a member of that invite's inventory.
plan_login() {
  local body
  if body="$(api_try POST /auth/login - "$(jq -nc --arg e "$PLAN_EMAIL" --arg p "$PLAN_PASSWORD" \
    '{email:$e,password:$p,token_name:"e2e runner"}')")"; then
    printf '%s' "$body" | jq -r .token
    return 0
  fi
  api POST /auth/register - "$(jq -nc --arg e "$PLAN_EMAIL" --arg p "$PLAN_PASSWORD" --arg c "$1" \
    '{email:$e,password:$p,display_name:"e2e plan account",invite_code:$c,token_name:"e2e runner"}')" | jq -r .token
}

# plan_release <token>: every key the account holds, released -- so every run starts from Free, whatever the
# last one left behind. The key string is never printed: only key ids travel here.
plan_release() {
  local id
  { api_try GET /me/plan "$1" || true; } | jq -r '.held[]?.key_id' 2>/dev/null | while read -r id; do
    [ -n "$id" ] && { api_try DELETE "/me/plan?key_id=$id" "$1" >/dev/null || log "could not release plan key $id"; }
  done
}

# plan_prepare <the run's -other invite> -> the KEY=VALUE lines flow 24 reads.
plan_prepare() {
  local token inv count i id
  token="$(plan_login "$1")"
  # A member of this run's -other inventory as well as of its own, so its picker always shows two rows and
  # sign-in-plan.yaml can pick by id, exactly as sign-in.yaml does for user a. A second accept is refused,
  # harmlessly, on the run that registered with this invite.
  api_try POST "/invites/$1/accept" "$token" >/dev/null || true
  plan_release "$token"
  inv="$(api GET /inventories "$token" | jq -r --arg n "$PLAN_INVENTORY_NAME" \
    '[.[] | select(.role == "owner" and .name == $n)][0].id // empty')"
  [ -n "$inv" ] || inv="$(api POST /inventories "$token" "$(jq -nc --arg n "$PLAN_INVENTORY_NAME" '{name:$n}')" | jq -r .id)"
  # At least FOUR live items: the e2e key allows three, so the redeemed plan is over its limit and read-only --
  # the spec's "read-only explanation" -- and removing the key makes it Free, and writable, again.
  count="$(api GET /inventories "$token" | jq -r --arg id "$inv" '.[] | select(.id == $id) | .item_count')"
  count="${count:-0}"
  for ((i = count; i < 4; i++)); do
    api POST "/inventories/$inv/items" "$token" "$(jq -nc --arg n "e2e plan item $i" '{name:$n}')" >/dev/null
  done
  # Every token but this one. The app signs in afresh on every run (`clearState`), and a FIXED account would
  # otherwise collect one device row per run until Settings' tokens card pushed the Plan group -- which flow 24
  # reads above that card -- out of the scroll the flow makes.
  api GET /me/tokens "$token" | jq -r '.[] | select(.current | not) | .id' | while read -r id; do
    api_try DELETE "/me/tokens/$id" "$token" >/dev/null || log "could not revoke plan account token $id"
  done
  api_try POST /auth/logout "$token" >/dev/null || true
  log "pass 1: plan account ready, inventory $inv"
  echo "E2E_PLAN_EMAIL=$PLAN_EMAIL"
  echo "E2E_PLAN_PASSWORD=$PLAN_PASSWORD"
  echo "E2E_PLAN_KEY=$PLAN_KEY"
  echo "E2E_PLAN_INVENTORY_ID=$inv"
}
```

in `pass1`, inside the `{ … } >"$OUT_DIR/env.pass1"` block, after `seed_fixtures "$token" "$inv"`:

```bash
    ! plan_account_present || plan_prepare "$invite_other"
```

and in `teardown`, before `log "teardown: done"`:

```bash
  # 4. the plan account: release its key, whatever flow 24 left. The account and its inventory stay.
  if plan_account_present && token="$(login "$PLAN_EMAIL" "$PLAN_PASSWORD" 2>/dev/null)"; then
    plan_release "$token"
    api_try POST /auth/logout "$token" >/dev/null || true
  fi
```

- [ ] **Step 4: The sign-in and the flow**

Create `app/e2e/flows/subflows/sign-in-plan.yaml`:

```yaml
appId: ${APP_ID}
---
# The PLAN ACCOUNT (flow 24 only; docs/superpowers/plans/2026-09-21-plans-android.md, decided question 15): a
# fixed account that redeems the e2e plan key and releases it again, so a key claimed once per server is never
# stranded on a throwaway user. seed.sh makes it a member of this run's -other inventory as well as the owner of
# its own "e2e plan account", so the picker always shows two rows and this picks by id, as sign-in.yaml does.
- launchApp:
    clearState: true
    arguments:
      base_url: ${BASE_URL}
      force_no_index: ${FORCE_NO_INDEX}
- extendedWaitUntil:
    visible:
      id: "signin.root"
    timeout: 15000
- tapOn:
    id: "signin.email"
- inputText: ${E2E_PLAN_EMAIL}
- tapOn:
    id: "signin.password"
- inputText: ${E2E_PLAN_PASSWORD}
- hideKeyboard
- tapOn:
    id: "signin.submit"
# Two round trips before the picker, as subflows/sign-in.yaml explains at length.
- extendedWaitUntil:
    visible:
      id: "inventories.root"
    timeout: 40000
- scrollUntilVisible:
    element:
      id: "inventories.row.${E2E_PLAN_INVENTORY_ID}"
    direction: DOWN
    timeout: 20000
- tapOn:
    id: "inventories.row.${E2E_PLAN_INVENTORY_ID}"
- extendedWaitUntil:
    visible:
      id: "scan.root"
    timeout: 15000
```

Create `app/e2e/flows/24-plan-key.yaml`:

```yaml
appId: ${APP_ID}
env:
  FORCE_NO_INDEX: "false"
---
# A plan key, redeemed against the real API and removed again (#186; spec, *Testing*).
#
# WHAT THIS PROVES: Settings' Plan group says Free; a pasted string that is not a key is refused as a
# `bad_request`; the real e2e key is accepted and the About line becomes the licensed one; over its three-item
# limit the plan screen says the plan is read-only and shows the AI line; on Home, New item is refused as
# `forbidden` with a way to the plan, which opens it; and Remove key… with the hold makes the account Free again.
#
# WHO: the plan account (subflows/sign-in-plan.yaml), never the throwaway user. seed.sh released every key it
# held before this flow and releases it again at teardown; its inventory holds at least four items.
#
# NEEDS: API PRs 3, 4, 5 and 7 of docs/superpowers/plans/2026-09-21-plans-api.md deployed on the target, and the
# coordinator's gate GA (the account's three variables in .env.e2e). Opt-in without them: see lib.sh.
#
# THE TWO RULES OF #295, applied to every step below. (1) Compose reports a control below the fold as a 32 px
# sliver under the bottom edge and Maestro taps that sliver: so EVERY tap is preceded by a scrollUntilVisible to
# an element MORE THAN 32 px BELOW the target, never to the target itself -- `settings.tokenCreate` under the
# Plan group, `plan.end` (a 48 dp spacer that exists for this) under the key form, `plan.keyField` under the keys
# held. (2) `hideKeyboard` on Android is an unconditional BACK: it is sent only after WAITING for the keyboard to
# be visible, and followed by an assertVisible on the field -- the tripwire if a BACK ever escapes. A navigation
# `back` is preceded by an assertNotVisible on the keyboard, so it can only ever leave a screen.
- runFlow: subflows/sign-in-plan.yaml
- tapOn:
    id: "home.hub"
- extendedWaitUntil:
    visible:
      id: "hub.root"
    timeout: 10000
- tapOn:
    id: "hub.settings"
- extendedWaitUntil:
    visible:
      id: "settings.root"
    timeout: 10000
# Free before anything is pasted. The anchor is the tokens card's create button, under the whole Plan group.
- scrollUntilVisible:
    element:
      id: "settings.tokenCreate"
    direction: DOWN
    timeout: 20000
- assertVisible:
    id: "settings.planAbout"
    text: "Free, for personal use"
- tapOn:
    id: "settings.planOpen"
- extendedWaitUntil:
    visible:
      id: "plan.about"
      text: "Free, for personal use"
    timeout: 15000

# 1. Not a key: the real 400, worded and coded.
- scrollUntilVisible:
    element:
      id: "plan.end"
    direction: DOWN
    timeout: 20000
- tapOn:
    id: "plan.keyField"
- inputText: "taldro-plan-v1.bm90.a2V5"
- runFlow:
    when:
      platform: Android
    commands:
      - extendedWaitUntil:
          visible:
            id: "com.google.android.inputmethod.latin:id/.*"
          timeout: 10000
      - hideKeyboard
- assertVisible:
    id: "plan.keyField"
- scrollUntilVisible:
    element:
      id: "plan.end"
    direction: DOWN
    timeout: 20000
- tapOn:
    id: "plan.keySubmit"
- extendedWaitUntil:
    visible:
      id: "plan.keyRefusalCode"
      text: "bad_request"
    timeout: 20000

# 2. The real key. The refused string is still in the field (a truncated paste is one edit away): clear it.
- scrollUntilVisible:
    element:
      id: "plan.end"
    direction: DOWN
    timeout: 20000
- tapOn:
    id: "plan.keyField"
- eraseText: 64
- inputText: ${E2E_PLAN_KEY}
- runFlow:
    when:
      platform: Android
    commands:
      - extendedWaitUntil:
          visible:
            id: "com.google.android.inputmethod.latin:id/.*"
          timeout: 10000
      - hideKeyboard
- assertVisible:
    id: "plan.keyField"
- scrollUntilVisible:
    element:
      id: "plan.end"
    direction: DOWN
    timeout: 20000
- tapOn:
    id: "plan.keySubmit"
- extendedWaitUntil:
    visible:
      id: "plan.result"
    timeout: 30000
# The About line changed. Copy is asserted here because it IS the fact under test, as flow 17 asserts "Read-only".
- scrollUntilVisible:
    element:
      id: "plan.about"
    direction: UP
    timeout: 20000
- assertVisible:
    id: "plan.about"
    text: "Licensed to .* — Home, 1 seat"
# Over the three-item limit: the read-only explanation. And the AI line (a yearly Home key: no "until").
- assertVisible:
    id: "plan.itemsWarning"
- assertVisible:
    id: "plan.ai"

# 3. The item limit where the create is. Back to Home: plan -> Settings -> hub -> Home.
- assertNotVisible:
    id: "com.google.android.inputmethod.latin:id/.*"
- back
- extendedWaitUntil:
    visible:
      id: "settings.root"
    timeout: 10000
- back
- extendedWaitUntil:
    visible:
      id: "hub.root"
    timeout: 10000
- back
- extendedWaitUntil:
    visible:
      id: "scan.root"
    timeout: 10000
- tapOn:
    id: "browse.create"
- extendedWaitUntil:
    visible:
      id: "browse.createConfirm"
    timeout: 10000
- tapOn:
    id: "browse.createName"
- inputText: "e2e over the limit ${RUN_ID}"
- runFlow:
    when:
      platform: Android
    commands:
      - extendedWaitUntil:
          visible:
            id: "com.google.android.inputmethod.latin:id/.*"
          timeout: 10000
      - hideKeyboard
- assertVisible:
    id: "browse.createName"
- tapOn:
    id: "browse.createConfirm"
- extendedWaitUntil:
    visible:
      id: "home.errorCode"
      text: "forbidden"
    timeout: 20000
- assertNotVisible:
    id: "home.errorRetry"
- tapOn:
    id: "home.errorPlan"
- extendedWaitUntil:
    visible:
      id: "plan.root"
    timeout: 15000

# 4. Remove it again: Remove key… opens the row's confirmation, the hold releases. The anchor under both is the
# key field, which the keys held stand above.
- scrollUntilVisible:
    element:
      id: "plan.keyField"
    direction: DOWN
    timeout: 20000
- tapOn:
    id: "plan.heldRemove.0"
- scrollUntilVisible:
    element:
      id: "plan.keyField"
    direction: DOWN
    timeout: 20000
- assertVisible:
    id: "plan.heldBody.0"
- longPressOn:
    id: "plan.heldConfirm.0"
- extendedWaitUntil:
    visible:
      id: "plan.result"
    timeout: 20000
- scrollUntilVisible:
    element:
      id: "plan.about"
    direction: UP
    timeout: 20000
- extendedWaitUntil:
    visible:
      id: "plan.about"
      text: "Free, for personal use"
    timeout: 20000
```

- [ ] **Step 5: Run the device-free tests**

Run: `git add app/e2e/flows/24-plan-key.yaml app/e2e/flows/subflows/sign-in-plan.yaml app/e2e/seed.sh app/e2e/lib.sh app/e2e/lib.ios.sh app/e2e/run.sh && git commit -m "test(e2e): flow 24 redeems a plan key and removes it again, as a fixed account" && git push`

Run: `w0-build test/app-plans-e2e 'cd app && bash e2e/test-lib.sh && bash -n e2e/seed.sh && bash -n e2e/lib.sh; echo "EXIT=$?"'`

Expected: `EXIT=0` — every case green, `the_plan_flow_is_opt_in` and `every_runflow_reference_resolves` (which now sees `subflows/sign-in-plan.yaml`) included.

- [ ] **Step 6: The mutations** (none must-run: this task adds no rule to the app; listed in PR 4 as not run)

1. Drop the `grep -vE '/24-'` line from `select_flows` → `the_plan_flow_is_opt_in` fails on its first assertion.
2. Drop the `24` check in the named branch → its third assertion.
3. Flow 24 itself is the check of the real wire: its staging run is Task 16, Step 5.

- [ ] **Step 7: Format and commit**

Shell and YAML are not formatted by `w0-fmt`; `bash -n` above is their syntax check. Nothing to commit here if Step 5 committed.

---

## Task 16: The whole gate, the bans, the parity column, PR 4, the staging run of flow 24, the close-out

**Files:**
- Modify: `docs/superpowers/specs/web-parity-checklist.md` (only if Web PR D has merged; decided question 16)
- Branch: `test/app-plans-e2e` (continues Task 15) — **opens and merges PR 4**

- [ ] **Step 1: Rebase and the whole gate**

Run: `git fetch origin main && git rebase origin/main && git push --force-with-lease`

Run: `w0-build test/app-plans-e2e 'mise run app:check && mise run app:client:check && cd app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64 && bash e2e/test-lib.sh; echo "EXIT=$?"'` → `EXIT=0` on the pushed sha.

- [ ] **Step 2: The bans, re-checked by grep rather than by memory**

```bash
cat > /tmp/bans-test-app-plans-e2e.sh <<'SH'
set -u
S=app/shared/src/commonMain/kotlin/com/taldro/app
echo "--- a plan string outside plan/PlanCopy.kt (expect nothing)"
grep -rnE '"(Licensed to|Free, for personal use|Plan key|Use this key|Remove key|See your plan|Your plan|No room for more items|Every seat on|No AI actions left|AI actions left|Plan details and key)' "$S" | grep -v "$S/plan/PlanCopy.kt" ; echo "grep=$?"
echo "--- the key near a preference, a file, a log or saved state (expect nothing)"
grep -rnE "rememberSaveable|SharedPreferences|NSUserDefaults|DataStore|println|FileSink|SavedStateHandle" "$S/plan" "$S/vm/PlanViewModel.kt" "$S/ui/screens/PlanScreen.kt" "$S/ui/screens/PlanBlock.kt" ; echo "grep=$?"
echo "--- the debug client logs no bodies (expect exactly one line, LogLevel.INFO)"
grep -rn "LogLevel\." "$S/net/TaldroClient.kt"
echo "--- only PlanRepository reaches the plan routes (expect plan/PlanRepository.kt only)"
grep -rln "redeemPlan\|releasePlan\|getPlan" "$S" | grep -v "/api/generated/"
echo "--- the key's value class is the only holder of the typed key (expect PlanKey only)"
grep -rn "val key: " "$S/vm/PlanViewModel.kt"
echo "--- the generated client was not hand-edited (expect nothing)"
git diff origin/main --stat -- "$S/api/generated"
SH
scp /tmp/bans-test-app-plans-e2e.sh w0:/tmp/bans-test-app-plans-e2e.sh
w0-build test/app-plans-e2e 'bash /tmp/bans-test-app-plans-e2e.sh; echo "EXIT=$?"'
```

Expected: `grep=1` twice (nothing found — which is the answer), one `LogLevel.INFO` line, exactly `…/plan/PlanRepository.kt`, one line `val key: PlanKey = PlanKey.EMPTY,`, no diff stat, `EXIT=0`. `git diff origin/main` here is after the rebase, so it covers this PR only; the two earlier PRs ran the same check implicitly through `mise run app:client:check`.

- [ ] **Step 3: The words match the web's, character for character**

If Web PR A has merged:

```bash
git show origin/main:ui/web/src/plan/copy.ts > /tmp/copy-test-app-plans-e2e.ts
grep -oE "(export const [A-Z_]+ =|'[^']{4,}'|\`[^\`]{4,}\`)" /tmp/copy-test-app-plans-e2e.ts > /tmp/web-words-test-app-plans-e2e.txt
grep -oE '(const val [A-Z_]+|"[^"]{4,}")' app/shared/src/commonMain/kotlin/com/taldro/app/plan/PlanCopy.kt > /tmp/app-words-test-app-plans-e2e.txt
```

Read the two lists side by side, constant by constant: every web constant has an Android constant of the same name, and every literal is the same string (the web's `${formatCount(n)}` is Android's `${formatCount(n)}`; the web's `formatDate(iso, now)` is Android's `formatDate(instant, now)`). `PlanCopyMappingTest` already pins the Android side against the web plan's table; a difference here means `copy.ts` drifted from that table, and the fix belongs in whichever file left it. If Web PR A has not merged, say so in the checklist and re-run this step when it has.

- [ ] **Step 4: The spec's client clauses, one by one**

Read `docs/superpowers/specs/2026-09-18-plans-and-keys-design.md`, *Clients* and *Testing*, and tick each against `main` plus this branch:

| Spec clause | Where | Proved by |
|---|---|---|
| "The About line: 'Licensed to Acme GmbH — Teams, 8 seats' or 'Free, for personal use'" | `PlanCopy.planView`, `PlanScreen`, `SettingsPlanBlock`, the About row | `PlanCopyTest`, `PlanSettingsTest`, MA3 |
| "Status: active with the renewal date; in grace …; lapsed, the date it lapsed and what changed" | `activeStatus`, `graceStatus`, `lapsedStatus` | `PlanCopyTest` (four cases) |
| "Seats: '6 of 8 members' (Teams) or '2 of 2 people using AI this month' (Home), from `seats.counts`" | `seatsOf` | `PlanCopyTest`, `PlanScreenStatesTest` |
| "Items: '18 432 of 20 000', a bar, and when over the limit a plain warning …" | `itemsOf`, `ItemsSection` | `PlanCopyTest`, `PlanScreenStatesTest` |
| "AI: '1 741 actions left until …', or 'No AI actions left until …', or nothing when `ai` is null" | `aiOf` | `PlanCopyTest` ("14 Nov": decided question 11) |
| "Account mode only (`redeemable`): an Enter plan key field that trims whitespace and newlines on paste, with each refusal reason worded specifically" | `KeySection`, `PlanKey.of`, `keyRefusalLine` | `PlanKeyTest`, `PlanKeyNotKeptTest`, MA2 |
| "Remove plan key behind a confirmation that says the plan can be pasted back" | `HeldSection`, `RemoveConfirmation`, `PlanViewModel.remove` | MB4, MB5 |
| "About on both clients gains the one line" | Settings' About row | `PlanSettingsTest` (the group), Task 4's About row |
| "the item-limit refusal is shown where the create action is, as an explanation and a link to Settings → Plan, not as an error toast" | `PlanRefused.message`, `ErrorBanner` | MC1, MC2 |
| "The AI surfaces show the remaining count where they show the taste counter today, and the 'no actions left until …' line instead of an error" | `AiCopy.aiCounter`, `allowanceHere` | MC3, MC4, `AiCounterTest` |
| *Testing*: "component tests for each plan-page state (free, active, grace, lapsed, over-limit, no allowance, not redeemable) and for the paste-and-trim" | `PlanScreenStatesTest`, `PlanSettingsTest`, `PlanKeyNotKeptTest`, `PlanKeyTest` | the suite |
| *Testing*: "screenshots light and dark on both clients for every new surface" | `PlanShotsTest` | the 22 PNGs of Task 14 |
| *Testing*: the Android e2e flow | `24-plan-key.yaml` | Step 5 below |
| *Security notes*: "The key never appears in a log line … `GET /me/plan` returns `key_id`, never `key`" | the client half: kept nowhere | MB1, MB2, MB3 |

Anything without a green test is not done; go back to its task.

- [ ] **Step 5: Flow 24 against staging — once API PRs 3–7 are deployed and gate GA is done**

Check the prerequisites, locally: `curl -sS https://staging.api.taldro.com/api/v1/server` shows `"plans":{"mode":"account"}`; the API plan's PRs 3, 4, 5 and 7 are merged and their `sha-*` image is the one staging runs (`curl -sS https://staging.api.taldro.com/api/v1/server | jq -r .version`, against the version of `main` at PR 7's merge); and the coordinator confirms gate GA (the three `TALDRO_E2E_PLAN_*` variables are in the build host's `.env.e2e`).

Then, once and only once:

Run: `w0-build test/app-plans-e2e 'app/e2e/run.sh --flows 12,17,24; echo "EXIT=$?"'` → `EXIT=0` — 12 and 17 because the Plan group now carries a real About line on staging and sits above the tokens card they scroll through; 24 is this plan's own. The instrumented suite runs first, `PlanShotsTest` included.

If the prerequisites are not met when the rest of PR 4 is ready, merge PR 4 without this run — flow 24 is opt-in, so no other lane's run can turn red on it — and say so in the PR body; run this step on `main` (`w0-build main '…'`) the day they are met, and record the date and the `EXIT=` line on issue #186. **R2 does not ship before this run is green.**

- [ ] **Step 6: The parity column**

If Web PR D has merged, the *Plans* section of `docs/superpowers/specs/web-parity-checklist.md` exists with the Android column `pending`. Fill it:

| Row | Android |
|---|---|
| PL1 | `PlanScreen.kt`, Free (`PL01`) — `=` |
| PL2 | `PlanScreen.kt`, a key in force: seats, items, AI, keys held (`PL02`) — `=` |
| PL3 | `PlanScreen.kt`, in grace (`PL03`) — `=` |
| PL4 | `PlanScreen.kt`, lapsed (`PL04`) — `=` |
| PL5 | `PlanScreen.kt`, over the item limit (`PL05`) — `=` |
| PL6 | `PlanScreen.kt` key form, each key refusal (`PL06`) — `=` |
| PL7 | `PlanScreen.kt`, the inline confirmation and the hold (`PL07`) — difference `gesture`, fix none, `intentional: this app has no dialogs; a destructive action is a hold (row E5)` |
| PL8 | `PlanScreen.kt`, instance mode (`PL08`) — `=` |
| PL9 | Settings' **Plan** group (`PlanBlock.kt`) and the **About** row (`SettingsScreen.kt`) (`PL09`) — difference `location`, fix none, `intentional: the app has an About block, and the spec's "About gains the one line" lands there as well as in the group` |
| PL10 | `ErrorBanner.kt` for a `PlanRefused`, and the error lines of Trash, Settings, Members, Inventories, SignIn (`PL10`) — difference `content`: the app shows the API code where the web shows the request id (row E1), `intentional` |
| PL11 | `AiCopy.aiCounter` on the draft form, **Ask** and the Settings AI block (`PL11`) — `=` |

Run: `git add docs/superpowers/specs/web-parity-checklist.md && git commit -m "docs(app): the Android column of the plans parity rows" && git push`

If Web PR D has not merged, skip this step; the close-out lists the one-file follow-up.

- [ ] **Step 7: PR 4**

```bash
gh pr create --title "test(app): plans — captures beside the web's, flow 24, and the close-out" --body "$(cat <<'BODY'
PR 4 of docs/superpowers/plans/2026-09-21-plans-android.md (issue #186, spec plan 10): the captures, the e2e flow, the close-out.

- `PlanShotsTest`: PL01–PL11, light and dark, beside the web's in `web-parity-shots/` (`plans-android.md` says what each shows).
- Flow `24-plan-key`: a fixed plan account redeems the e2e key on staging, sees the About line change, the read-only explanation and the AI line, meets the item limit on Home with a way to the plan, and removes the key with the hold. Opt-in (like 21 and 22) on the three `TALDRO_E2E_PLAN_*` variables; `seed.sh` releases the key before and after every run. The #295 rules are in the flow: every tap anchored more than 32 px below its target, BACK only after the keyboard is seen.
- The parity column of *Plans* <filled | left for the follow-up: Web PR D had not merged>.

**How it was verified**
- The app gate and `e2e/test-lib.sh` on the build host, on this branch's sha: EXIT=0.
- The bans by grep: no plan string outside `PlanCopy.kt`; no saved state, preference, file or print near the key; the debug client at `LogLevel.INFO`; the plan routes reached from `PlanRepository.kt` only; the generated client untouched.
- The words against `ui/web/src/plan/copy.ts`: <identical | Web PR A not merged yet>.
- `app/e2e/run.sh --flows 12,17,24` against staging: <EXIT=0 on <date> | not yet: API PRs 3–7 / gate GA pending — flow 24 is opt-in; the run is owed before R2>.
- All 22 captures opened and read in both schemes.

**Mutations run in this plan:** MA1–MA4 (PR 1), MB1–MB5 (PR 2), MC1–MC4 (PR 3), all RED. **Not run here:** Task 15's 1–2.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
BODY
)"
gh pr diff <n> --name-only
gh pr checks <url> --watch --fail-fast; echo "EXIT=$?"
```

Expected `gh pr diff --name-only`, exactly: `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/PlanShotsTest.kt`, `docs/superpowers/specs/web-parity-shots/plans-android.md`, the 22 `PL*-android-*.png`, `app/e2e/flows/24-plan-key.yaml`, `app/e2e/flows/subflows/sign-in-plan.yaml`, `app/e2e/seed.sh`, `app/e2e/lib.sh`, `app/e2e/lib.ios.sh`, `app/e2e/run.sh`, `app/e2e/test-lib.sh`, and `docs/superpowers/specs/web-parity-checklist.md` when Step 6 ran. Anything else: stop and rebase it out. Then `gh pr merge --squash <url>`.

- [ ] **Step 8: The close-out checklist**

- [ ] `git fetch origin main`, then the app gate on the build host from `main`: `EXIT=0`.
- [ ] Nothing under `api/`, `ui/` or `deploy/` was touched by any of the four PRs, and no generated file: `git log --oneline origin/main --not <sha before PR 1> --name-only -- api/ ui/ deploy/ app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/` prints no files.
- [ ] The thirteen must-run mutations were each run once, seen RED and reverted; every other mutation is listed as "not run" in the PR it belongs to.
- [ ] The emulator ran once per PR (12, 17, 18 / the suite / 02, 04, 05, 11a, 13, 14, 21, 22, 23 / 12, 17, 24), plus the one instrumented boot of each PR's mutation batch — never per task.
- [ ] Flow 24 is green against staging, or the day it is owed is on issue #186 and R2 waits for it.
- [ ] The parity column is filled, or the one-file `docs:` follow-up after Web PR D is filed on issue #186 by link.
- [ ] **The Android half of the adversary pass**, handed to the coordinator for the ONE pass before R2, to run with the API plan's Task 30 and the web plan's list: (1) find any path by which the pasted key reaches saved instance state, a preference, a file, a log line (debug or release), a crash report, the layout inspector, a query, a path or another request, or survives a `200` in any state; (2) find a write surface on which a plan refusal reads as the API's message, as "You can only view this inventory" or "Only an owner can do that", or as another reason's sentence; (3) find a state in which a lapsed or not-yet-valid plan is shown as licensed — the Settings group, the About row, the plan screen — or a lapsed plan's AI surface offers a counter; (4) find a way to release a key other than the one chosen, without the hold, twice, or through a confirmation left open while the list changed underneath it; (5) find a surface where **See your plan** appears signed out or under a seat refusal, or where **Retry** re-sends a write the plan refused; (6) find a way for flow 24's plan account to strand the e2e key (a claim no run can release) or for `seed.sh` or Maestro's output to print more than the key's id.
- [ ] Issue #186 carries a comment linking PRs 1–4 and this plan. Decisions are not recorded in the comment; they are in this plan.

---

## Spec coverage

| Spec (plan 10 and what it rests on) | Task |
|---|---|
| Settings → Plan | 4 (the group, the route), 6, 7, 8 (the screen) |
| The About line, and "About on both clients gains the one line" | 3, 4 |
| Status: active, grace, lapsed (and not yet valid) | 3, 4 |
| Seats from `seats.counts` | 3, 6 |
| Items, the bar, the over-limit warning | 3, 6 |
| AI: the count, "no actions left until", nothing when `ai` is null | 3, 6 |
| Enter plan key: trim on paste, each refusal worded, account mode only | 2, 3, 7 |
| Remove plan key behind a confirmation that says it can be pasted back | 3, 8 |
| The item-limit refusal where the create action is, with a link, not a toast | 1, 3, 10 |
| Seat refusals on invite accept, register, promotion | 3, 11 |
| The import's plan refusal | 3, 11 |
| The AI surfaces: the plan's count where the taste counter is, the pause line, the plan's refusals | 3, 12 |
| The key never logged or kept (client half) | 2, 7 |
| The web's wording table, mapped one to one | decided question 1, 3 |
| Screenshots light and dark for every new surface | 14 |
| The Android e2e flow (`24-plan-key`) | 15, 16 |
| Rollout: R2 waits for both clients | *PRs, lanes and the order they merge*; 16 |
