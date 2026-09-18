# taldro AI slice 1, Android: draft an item from its photo — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give the Android app its first AI feature — a photograph of a thing you do not own yet becomes a filled-in new-item form that you correct and save. The app learns to read `GET /api/v1/server`'s new `ai` object (it has never asked that route before), hides every trace of AI when the server has none, gains one Settings switch with its privacy copy, gains one new destination where a photo for a **new** item drafts the item automatically, marks every field the draft wrote with the word "drafted" and drops the mark the moment the person edits it, shows what is left of the free allowance beside the action and in Settings, keeps the photograph whatever the provider does, and saves nothing until **Add** — which is one `POST …/items` carrying the text and the photograph together. The shared code compiles for the Apple targets; no iOS work is done.

**Architecture:** One new package `app/shared/src/commonMain/kotlin/com/taldro/app/ai/` owns everything about AI, mirroring the API's own `api/src/ai/`: `AiCapability.kt` is what `GET /server` said and the one rule that resolves the Settings switch; `AiCopy.kt` is every word the AI surfaces say, in one object, so the web client's copy file has exactly one counterpart to match; `ServerCapabilities.kt` is the seam that asks `GET /server` and publishes the answer as a `StateFlow`; `AiRepository.kt` is the two operations (`draft`, `my_ai`) over the generated client, caching nothing and invalidating nothing, because a draft is not a write. `DraftViewModel` holds the whole new-item form — the photograph, the fields, the marks, the offered tags, the notice line and the counter — and is the only place that decides which of the API's answers becomes which sentence. `DraftScreen` renders it and decides nothing. The capability reaches Home's and Place's create panels as a plain `Boolean` parameter from `MainNavHost`, which is composed only once a session exists, so a boot with no session still asks nothing. Nothing is written before **Add**, and **Add** is a single `ItemRepository.create` with `CreateItem.image` — the field the app has never used.

**Tech Stack:** Kotlin 2.x Multiplatform, Compose Multiplatform 1.9 (androidx.navigation typed routes, `androidx.lifecycle` ViewModels), Ktor client + kotlinx.serialization, the committed OpenAPI-generated client under `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/`, coil3, CameraX through the existing `ImageSource`/`CodeScanner` seams, `kotlin.io.encoding.Base64`, SharedPreferences on Android and `NSUserDefaults` on iOS for the preference actuals; ktlint + detekt (`app/config/detekt/detekt.yml`, max line length 120); `androidx.compose.ui.test` with JUnit4 for the instrumented tests; Maestro for the e2e flows.

**Spec:** `docs/superpowers/specs/2026-09-17-ai-first-release-design.md`, sections *Goals*, *Autofill from photo*, *Privacy copy*, *Testing*. API contract: `.claude/plans/2026-09-18-ai-slice1-api.md`, Tasks 2, 6, 7 and 8.

## Coordinator rulings (2026-09-18) — these win over the task text below

1. **Flow 22 must not be able to turn an unrelated lane's e2e run red.** It calls a real provider and costs money,
   so a provider outage or a spend limit would fail every full-suite run of every lane. Therefore, against Task 8:
   `TALDRO_E2E_OWNER_EMAIL` and `TALDRO_E2E_OWNER_PASSWORD` are **optional** in `seed.sh`. When either is unset, the
   default selection of `run.sh` leaves flow 22 out and the run summary says so in one loud line
   (`flow 22 SKIPPED: no owner credentials in .env.e2e`); an explicit `--flows 22` without them fails with the
   `:?` message. This lane, and the release gate, set them. The test for the rule is a case in `app/e2e/test-lib.sh`
   (the device-free harness tests) that runs the selection with and without the two variables.
3. **`ServerCapabilities` is created in `app/shared/src/commonMain/kotlin/com/taldro/app/net/`, not in `…/ai/`.** The
   auth screens plan (`2026-09-18-auth-screens-android.md`) extends the same file with the `auth` half, and a
   neutral package means neither plan has to move it.
2. **The lane starts only when the API lane's regenerated Kotlin client (operations `draft` and `my_ai`) is on
   main.** Check with `git grep -n "myAi\|fun draft" origin/main -- app/shared/src/commonMain/kotlin/com/taldro/app/api/generated`.

## Global Constraints

- **This lane starts only once the API lane's `draft` and `my_ai` are on `main`.** The Kotlin client is generated from `api/openapi.json` by `scripts/app-client.sh` (`mise run app:client`) and committed under `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/`; `mise run app:client:check` fails the build when it has drifted. **This plan never runs `mise run app:client` and never edits a generated file.** Before Task 1, check out `main` and confirm all four exist: `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated/apis/AiApi.kt` with `draft` and `myAi`, `…/models/AiDraft.kt`, `…/models/MyAi.kt`, `…/models/AiInfo.kt`, and `ai: AiInfo` on `…/models/ServerInfo.kt`. If any is missing, stop and wait for the API lane.
- The generated shapes this plan consumes, exactly as the API lane produces them:
  - `AiApi.draft(inv: kotlin.String, draftRequest: DraftRequest): HttpResponse<AiDraft>` — operationId `draft`, `POST /api/v1/inventories/{inv}/ai/draft`, editor role or above.
  - `AiApi.myAi(): HttpResponse<MyAi>` — operationId `my_ai`, `GET /api/v1/me/ai`.
  - `DraftRequest(image: ImageWrite)`; `ImageWrite(base64, mime)` is the object item create and update already take, so the app sends the same compressed JPEG `ItemRepository.setImage` sends.
  - `AiDraft(name: String, description: String, properties: Map<String, String>, tags: List<String>, serial: String?, barcode: String?, confidence: Double, fromImage: List<String>, model: String, generic: Boolean)` — at most five properties, at most three tags, decided by the API.
  - `MyAi(access: AiAccess, tasteRemaining: Long?)`; `AiAccess.ALL` / `AiAccess.TASTE`; `null` means "no counter", never "none left".
  - `ServerInfo.ai: AiInfo(drafts: Boolean, ask: Boolean, generic: Boolean)`; `ask` is `false` in this release and nothing in this plan reads it.
  - Errors: `503 unavailable` + `details.reason` `ai_disabled` | `ai_busy`; `502 bad_gateway` + reason `ai_provider`; `429 rate_limited` + `details.retry_after_seconds`; `403 forbidden` + reason `ai_allowance_used` | `email_unverified`.
- **AI is invisible when `ai.drafts` is false.** No control in the create panels, no destination reachable, no block in Settings, no request to `/ai/*`. Task 3 and Task 7 each ship a test that goes red when that rule is removed.
- **Nothing heavy runs on the workstation.** Every Gradle gate runs on the build host: `git push`, then `w0-build <git-ref> '<command>; echo "EXIT=$?"'`, and read the `EXIT=` line. Only `git`, `gh` and editors run locally.
- **Emulator runs take the build host exclusively and one at a time.** `app/e2e/run.sh` takes `/tmp/taldro-e2e.lock` itself — **never wrap it in `flock`**, that deadlocks silently for the whole timeout (see the block comment at the top of `app/e2e/run.sh`). A bare `connectedDebugAndroidTest` is not run in this plan at all: every instrumented step goes through `run.sh`, which boots the AVD, installs and runs the whole instrumented suite as its step 2. A lane may `adb kill-server` only for a hang it can see is its own run.
- **Stage by explicit path.** Never `git add -A`, `git add .`, `git commit -a`. Never copy a tree back from the build host — the only binaries that come back are the four named screenshot PNGs of Task 7, base64 through `w0-build`'s stdout. Before `gh pr merge --squash`, `gh pr diff <n> --name-only` must show only `app/` and `docs/` paths.
- **Every rule ships with a test that fails when the rule is removed.** Each task names its mutation and quotes the assertion text it must break; the PR body says which mutations were run.
- **Android and web say the same words.** Every string the person can read lives in `com.taldro.app.ai.AiCopy` and nowhere else; the web lane ships the identical strings from its own copy file. Changing one without the other is the defect that object exists to prevent.
- Exact copy, verbatim, no variation: switch `Draft items from photos automatically`; manual action `Draft from photo`; progress `Drafting from the photo…`; field mark `drafted`; any failure `No draft this time`; counter `{n} free AI drafts left` / `1 free AI draft left`; exhausted `Your free AI drafts are used up.`; unverified `Confirm your email address to use AI drafts.`; generic label `generic model`; privacy `Photos and questions are sent to the configured AI provider to draft items and answer questions. Nothing is stored there. Provider: Anthropic.` with `your own endpoint` in place of `Anthropic` when `generic` is true.
- **iOS is parked.** The shared code must compile for the Apple targets — `:shared:compileKotlinIosArm64` and `:shared:compileKotlinIosSimulatorArm64`, which CI's `app` job runs and `mise run app:check` does not, so every gate step in this plan names them explicitly beside `mise run app:check`. Every new `expect` gets its `iosMain` actual. No simulator is booted, no iOS flow is added, and `22` joins `IOS_SKIP_FLOWS`.
- Test tags follow `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`: `<screen>.<element>[.<qualifier>]`, lower camel after the dot, every constant appended to `Tags.all` (`TagsTest.everyConstantFollowsTheConvention` and `noConstantIsDuplicated` are the gate), qualified tags built by functions and left out of `all`.
- Design tokens and components only: `ui/theme/Color.kt`, `ExtendedColors.kt`, `Type.kt`, and the components in `ui/components/` — `ErrorBanner`, `ProgressHairline`, `TagBadge`/`TagBadges`, `ScreenHeader`, `ThumbBar`, `PRIMARY_TARGET_DP` (56) / `SECONDARY_TARGET_DP` (48). No new colour is invented; state is never carried by colour alone.
- PRs against `main`, conventional titles, squash merge, merge gate `gh pr checks <url> --watch --fail-fast` in the foreground. Three PRs, each leaving `main` green.

---

## Which flows get the draft in this slice, and which do not

The Android app has no multi-field "new item" form today and no way at all to give a photograph to an item that does not exist yet. These are the four real surfaces, read before anything was designed:

| Surface | Where | Gets the draft? |
|---|---|---|
| **New item** panel, Home (`ScanRoute` → `HomeScreen`, tags `browse.create*`) and Place (`BrowseScreen`) | Name + optional number, then `POST …/items`, then the new item opens | **Yes** — through a new destination `DraftRoute(parentId)` opened by a camera control in the panel. |
| **Photo** (`PhotoRoute` → `PhotoScreen`/`PhotoViewModel`) | A photograph for an item that **already exists**; `PATCH …/items/{id}` with `image` | **No.** Every field of that item is already saved. Filling them from a draft would be overwriting saved text without being asked, which is the exact opposite of "nothing is saved unsaid". |
| **Resolve sheet** create-on-unknown-tag (`ResolveSheet`, `CreateController`) | A scanned tag nothing holds; type a name, **Create** | **No.** The sheet is a transient scan surface with a documented eight-second auto-dismiss on the `Here` variant, and it has no camera at all. A provider round trip of up to 25 s inside it would race its own dismissal. |
| **Rapid add / Stow** (`StowController`, flow `08-rapid-add`) | A scan loop that creates `Untitled` items inside a box, one per tag, hands-free | **No.** There is no camera and no form in that loop; a provider call per scan would spend a lifetime allowance at scanning speed and put a 25 s wait between two taps of a hands-free flow. |
| **Camera mode** (`CameraPanel`, flow `09-camera-mode`) | The QR/barcode decoder bound to ML Kit | **No.** It is a decoder, not a still camera; it produces tags, not photographs. |

So: **one flow gets the draft — a photograph taken or picked for a new item, from Home or from a Place.** That flow does not exist today and this plan creates it. The person lands in a form that is filled and unsaved; **Add** is one `POST …/items` carrying the name, the description, the properties, the accepted tags **and the photograph** in a single request, because `CreateItem.image` has always accepted one and no caller has ever used it. The parent is the level the person started from — Home means the top level, a Place means that box — exactly as **New item** decides it today. **The draft never proposes a location**, and the prompt on the server side forbids it.

**Tags are offered, never applied.** A tag in taldro is unique across the whole inventory and shares its namespace with item numbers (API section 9): a guessed tag another live item holds answers `409 tag_taken` and would refuse the whole create, and a tag is how a scan finds this thing later — not a guess to make on someone's behalf. So `AiDraft.tags` render as outlined suggestion chips that become tags on a tap, each first passed through `CodePayload.normalise` so a suggestion the app could never store is dropped rather than offered. `AiDraft.barcode` joins those suggestions, because a code printed on the thing is precisely what the tag namespace is for. `AiDraft.serial` goes into the **properties** editor as a `serial` row, filled and marked, because that is where text about the thing lives. `AiDraft.confidence` is not rendered in this slice: the mark already says "a machine wrote this", and a number beside it would be a second, weaker claim.

**Every field the draft filled carries the mark**, not only the ones `from_image` names. `from_image` is the subset the model read off the photograph rather than inferred; a person correcting a form needs to know every word they did not type, however the model arrived at it. `from_image` is therefore a subset of the marked set and needs no separate treatment; Task 4 pins that with a test.

---

## File structure

Every path is relative to the repository root.

**Created**

- `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCapability.kt` — `AiCapability`, `AiInfo.toCapability()`, `autoDraftEnabled`.
- `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt` — every word the AI surfaces say, and `noticeFor`.
- `app/shared/src/commonMain/kotlin/com/taldro/app/ai/ServerCapabilities.kt` — the `GET /api/v1/server` seam.
- `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiRepository.kt` — `draft` and `allowance`.
- `app/shared/src/commonMain/kotlin/com/taldro/app/platform/AiPreference.kt` — the tri-state stored switch, `expect fun aiPreference()`.
- `app/shared/src/androidMain/kotlin/com/taldro/app/platform/AiPreference.android.kt` — SharedPreferences actual.
- `app/shared/src/iosMain/kotlin/com/taldro/app/platform/AiPreference.ios.kt` — `NSUserDefaults` actual.
- `app/shared/src/commonMain/kotlin/com/taldro/app/vm/DraftViewModel.kt` — the whole new-item-from-photo form.
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/DraftScreen.kt` — its rendering.
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/DraftedMark.kt` — the "drafted" chip and the field modifier that announces it.
- `app/shared/src/commonTest/kotlin/com/taldro/app/ai/ServerCapabilitiesTest.kt`
- `app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyTest.kt`
- `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsAiTest.kt`
- `app/shared/src/commonTest/kotlin/com/taldro/app/vm/DraftViewModelTest.kt`
- `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/SettingsAiBlockTest.kt`
- `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/DraftFormTest.kt`
- `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AiScreenshotTest.kt`
- `app/e2e/flows/22-photo-draft.yaml`, `app/e2e/flows/subflows/sign-in-owner.yaml`
- `docs/brand/screenshots/android-draft-light.png`, `android-draft-dark.png`, `android-settings-ai-light.png`, `android-settings-ai-dark.png`

**Modified**

- `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroError.kt` — `Forbidden.reason`; `Server.code` learns `502 -> "bad_gateway"`.
- `app/shared/src/commonMain/kotlin/com/taldro/app/net/ErrorParser.kt` — `details.reason` on `forbidden`.
- `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt` — `GeneratedApis.server` and `GeneratedApis.ai`.
- `app/shared/src/commonMain/kotlin/com/taldro/app/platform/ScannerPreferences.kt` — `autoDraftChoice`, `setAutoDraft`.
- `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt` — `aiPreference` parameter, `capabilities`, `aiRepo`, `draftViewModel`.
- `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt` — the AI block's state and `setAutoDraft`.
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt` — the AI group.
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/HomeScreen.kt`, `ui/screens/BrowseScreen.kt` — the `Draft from photo` control in the create panel.
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Routes.kt`, `ui/nav/Navigator.kt`, `ui/nav/TaldroNavHost.kt`, `ui/TaldroApp.kt` — `DraftRoute`, `openDraft`, the destination, `scanContextOf`.
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt` — the new tags.
- `app/shared/src/commonTest/kotlin/com/taldro/app/fake/TestGraph.kt` — the `aiPreference` seam.
- `app/shared/src/commonTest/kotlin/com/taldro/app/net/ErrorParserTest.kt`, `ui/TagsTest.kt`, `ui/nav/ScanContextOfTest.kt` — appended.
- `app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt`, `app/shared/src/iosMain/kotlin/com/taldro/app/di/IosAppHost.kt` — pass `aiPreference()`.
- `app/e2e/seed.sh`, `app/e2e/run.sh`, `app/e2e/lib.ios.sh` — the owner credentials, the usage text, the iOS skip list.
- `docs/brand/validation.md` — the new captures.

## Conventions for every task

- **Branches:** Tasks 1–4 → `feat/app-ai-capability-and-settings` (PR 1). Tasks 5–7 → `feat/app-draft-from-photo` (PR 2). Task 8 → `test/app-photo-draft-e2e` (PR 3). Task 9 is the gate. Start a PR's first task with `git switch main && git pull && git switch -c <branch>`; a continuing task stays on the branch.
- **TDD exactly as written:** the failing test first, run it on the build host and see it fail for the stated reason, implement, run again, then the mutation, then the commit. Test code here is complete; adjust only what does not compile.
- **Unit tests:** `w0-build <branch> 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "<pattern>"; echo "EXIT=$?"'` after `git push`.
- **Instrumented tests and flows:** `w0-build <branch> 'app/e2e/run.sh --flows <n>; echo "EXIT=$?"'` — run.sh boots the AVD, installs, runs the whole instrumented suite, then the named flow. One at a time on the host; never under `flock`.
- **Lint and the Apple compile:** `w0-build <branch> 'cd app && ./gradlew --no-daemon ktlintCheck detekt :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64; echo "EXIT=$?"'`.
- Doc comments in this codebase explain *why*, at length, and name the defect they prevent. Keep that voice.

---

## Task 1: `GET /server`, the capability, and the two error reasons

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCapability.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ai/ServerCapabilities.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ai/ServerCapabilitiesTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt` (`GeneratedApis`, the eight `val`s at the end of the file), `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroError.kt` (`Forbidden`, `Server.code`), `app/shared/src/commonMain/kotlin/com/taldro/app/net/ErrorParser.kt` (the `"forbidden"` arm), `app/shared/src/commonTest/kotlin/com/taldro/app/net/ErrorParserTest.kt` (append)
- Branch: `feat/app-ai-capability-and-settings` — **opens PR 1**

**Interfaces:**
- Produces `com.taldro.app.ai.AiCapability(val drafts: Boolean, val generic: Boolean)` with `AiCapability.NONE`, `fun AiInfo.toCapability(): AiCapability`, and `fun autoDraftEnabled(choice: Boolean?, capability: AiCapability): Boolean`.
- Produces `class ServerCapabilities(client: TaldroClient, baseUrl: BaseUrl)` with `val ai: StateFlow<AiCapability>` and `suspend fun refresh(force: Boolean = false)`.
- Produces `TaldroError.Forbidden(status, message, requestId, reason: String? = null)` and `TaldroError.Server.code == "bad_gateway"` for 502.
- Produces `GeneratedApis.server: ServerApi` and `GeneratedApis.ai: AiApi`.
- Consumes the generated `ServerApi.serverInfo(): HttpResponse<ServerInfo>`, `ServerInfo.ai: AiInfo`, `AiApi`.

- [ ] **Step 1: The failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/ai/ServerCapabilitiesTest.kt`:

```kotlin
package com.taldro.app.ai

import com.taldro.app.fake.TestGraph
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `GET /api/v1/server` is the one route this app has had a generated client for since task 2 and never
 * called. These tests are about the seam, not about a screen: what it publishes, when it asks again, and
 * what it does when it cannot ask at all.
 */
class ServerCapabilitiesTest {
    private lateinit var sh: TestGraph

    private fun serverBody(
        drafts: Boolean,
        generic: Boolean,
    ) = buildJsonObject {
        put("version", JsonPrimitive("0.9.0"))
        put("registration", JsonPrimitive("open"))
        put("email", JsonPrimitive(true))
        putJsonObject("ai") {
            put("drafts", JsonPrimitive(drafts))
            put("ask", JsonPrimitive(false))
            put("generic", JsonPrimitive(generic))
        }
    }

    @AfterTest
    fun tearDown() {
        if (::sh.isInitialized) sh.close()
    }

    /**
     * Before anything is asked the app holds [AiCapability.NONE], and that is not a placeholder: it is the
     * state in which no AI control is composed anywhere. A default of "drafts = true" would draw a button
     * against a server that answers 503.
     * Mutation: start `mutable` at `AiCapability(drafts = true, generic = false)` -> the first assertion fails.
     */
    @Test
    fun nothing_is_offered_before_the_server_has_been_asked() = runTest {
        sh = TestGraph(scheduler = testScheduler)
        assertEquals(AiCapability.NONE, sh.graph.capabilities.ai.value)
        assertTrue(sh.server.calls().isEmpty(), "asking is explicit; construction asks nothing")
    }

    /**
     * The three booleans become the two the app uses. `ask` is deliberately dropped: it is false in this
     * release and a field that only ever says no is a field somebody will one day read as a promise.
     * Mutation: read `generic = false` in `toCapability` -> the `generic` assertion fails.
     */
    @Test
    fun the_ai_object_becomes_the_capability() = runTest {
        sh = TestGraph(scheduler = testScheduler)
        sh.server.respond("GET", "/server", 200, serverBody(drafts = true, generic = true))
        sh.graph.capabilities.refresh()
        advanceUntilIdle()
        assertEquals(AiCapability(drafts = true, generic = true), sh.graph.capabilities.ai.value)
    }

    /**
     * A second screen on the same server does not ask again -- the answer is configuration, and one
     * anonymous round trip per session is the budget. `force` is for Settings, which is where a person goes
     * after the operator has turned something on.
     * Mutation: drop the `origin == asked` guard -> `assertEquals(1, ...)` reads 2.
     */
    @Test
    fun the_same_server_is_asked_once_and_force_asks_again() = runTest {
        sh = TestGraph(scheduler = testScheduler)
        sh.server.respond("GET", "/server", 200, serverBody(drafts = true, generic = false))
        sh.graph.baseUrl.set("https://api.example")
        sh.graph.capabilities.refresh()
        sh.graph.capabilities.refresh()
        advanceUntilIdle()
        assertEquals(1, sh.server.calls().count { it == "GET /server" })
        sh.graph.capabilities.refresh(force = true)
        advanceUntilIdle()
        assertEquals(2, sh.server.calls().count { it == "GET /server" })
    }

    /**
     * A server that cannot be asked offers no AI. Not an error banner, not a retry loop, not a remembered
     * "yes" from the last server: the safe half of "AI is invisible when no provider is configured" is the
     * half that has to hold when the network is the thing that is missing.
     * Mutation: leave `mutable.value` alone in the `Err` arm -> the second assertion still reads `drafts = true`.
     */
    @Test
    fun a_server_that_cannot_be_asked_offers_nothing() = runTest {
        sh = TestGraph(scheduler = testScheduler)
        sh.server.respond("GET", "/server", 200, serverBody(drafts = true, generic = false))
        sh.graph.baseUrl.set("https://api.example")
        sh.graph.capabilities.refresh()
        advanceUntilIdle()
        assertTrue(sh.graph.capabilities.ai.value.drafts)
        sh.server.failNetwork("GET", "/server")
        sh.graph.capabilities.refresh(force = true)
        advanceUntilIdle()
        assertEquals(AiCapability.NONE, sh.graph.capabilities.ai.value)
    }

    /**
     * The Settings switch resolved. Never chosen means ON, but only where there is AI to turn on: a server
     * without it must not be left showing a switch that promises something it cannot do.
     * Mutation: return `choice ?: true` without the `capability.drafts &&` -> the first assertion fails.
     */
    @Test
    fun the_switch_defaults_on_only_where_the_server_has_ai() {
        assertEquals(false, autoDraftEnabled(choice = null, capability = AiCapability.NONE))
        assertEquals(true, autoDraftEnabled(choice = null, capability = AiCapability(true, false)))
        assertEquals(false, autoDraftEnabled(choice = false, capability = AiCapability(true, false)))
        assertEquals(true, autoDraftEnabled(choice = true, capability = AiCapability(true, false)))
        assertEquals(false, autoDraftEnabled(choice = true, capability = AiCapability.NONE))
    }
}
```

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/net/ErrorParserTest.kt`:

```kotlin
    /**
     * The two 403s the AI routes answer are ANSWERS, not faults, and the only thing that tells them apart is
     * `details.reason` (API "Errors"). Without it a client can say "you may not" and nothing more, which is
     * the one 403 in this app a person can actually act on.
     * Mutation: drop `reason = details.string("reason")` from the `"forbidden"` arm -> the first
     * `assertEquals("ai_allowance_used", ...)` fails.
     */
    @Test
    fun a_forbidden_keeps_the_reason_the_ai_routes_send() {
        val used =
            ErrorParser.parse(403, envelope("forbidden", "no", """{"reason":"ai_allowance_used"}"""), null)
        assertIs<TaldroError.Forbidden>(used)
        assertEquals("ai_allowance_used", used.reason)
        val unverified =
            ErrorParser.parse(403, envelope("forbidden", "no", """{"reason":"email_unverified"}"""), null)
        assertIs<TaldroError.Forbidden>(unverified)
        assertEquals("email_unverified", unverified.reason)
        val plain = ErrorParser.parse(403, envelope("forbidden", "no"), null)
        assertIs<TaldroError.Forbidden>(plain)
        assertEquals(null, plain.reason, "a 403 with no reason keeps none")
    }

    /**
     * 502 is the provider being down, and every `*.errorCode` node in the app renders `TaldroError.code`.
     * "server" there says nothing at all; "bad_gateway" is the API's own code for it and is what a flow and
     * a bug report can be written against.
     * Mutation: remove the `502 -> "bad_gateway"` arm -> `assertEquals("bad_gateway", ...)` reads "server".
     */
    @Test
    fun a_502_is_named_bad_gateway() {
        val gateway = ErrorParser.parse(502, envelope("bad_gateway", "upstream"), null)
        assertIs<TaldroError.Server>(gateway)
        assertEquals("bad_gateway", gateway.code)
        assertEquals("unavailable", ErrorParser.parse(503, envelope("unavailable", "busy"), null).code)
    }
```

- [ ] **Step 2: Run them, see them fail**

Run: `git push -u origin feat/app-ai-capability-and-settings`, then

`w0-build feat/app-ai-capability-and-settings 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ai.*" --tests "com.taldro.app.net.ErrorParserTest"; echo "EXIT=$?"'`

Expected: compilation fails — `Unresolved reference: capabilities`, `Unresolved reference: AiCapability`, `Unresolved reference: autoDraftEnabled`, and `No value passed for parameter 'reason'` is absent because the field does not exist: `Cannot access 'reason'`. `EXIT=1`.

- [ ] **Step 3: Implement**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCapability.kt`:

```kotlin
package com.taldro.app.ai

import com.taldro.app.api.generated.models.AiInfo

/**
 * What `GET /api/v1/server` says this server's AI can do, as the app uses it. Two booleans out of the
 * document's three: `ask` is false in this release and nothing here reads it, so carrying it would be a field
 * that only ever says no -- and the day it says yes, somebody would read it as a promise this app cannot keep.
 *
 * [NONE] is what the app holds before it has asked and after an ask that failed. A server that cannot be
 * reached is indistinguishable from one with no provider, and both mean the same thing on screen: nothing.
 */
data class AiCapability(
    val drafts: Boolean,
    val generic: Boolean,
) {
    companion object {
        val NONE: AiCapability = AiCapability(drafts = false, generic = false)
    }
}

fun AiInfo.toCapability(): AiCapability = AiCapability(drafts = drafts, generic = generic)

/**
 * The Settings switch, resolved against the server.
 *
 * The stored choice is a tri-state on purpose: `null` is "never chosen", and the spec's default is ON. But it
 * is ON only where there is AI to turn on, or a self-hosted instance with no provider would show a switch,
 * already lit, promising to do something every request would answer 503 to.
 */
fun autoDraftEnabled(
    choice: Boolean?,
    capability: AiCapability,
): Boolean = capability.drafts && (choice ?: true)
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ai/ServerCapabilities.kt`:

```kotlin
package com.taldro.app.ai

import com.taldro.app.net.ApiResult
import com.taldro.app.net.BaseUrl
import com.taldro.app.net.TaldroClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * `GET /api/v1/server`, and what the app draws from it.
 *
 * The route has had a generated client since task 2 and has been called by nothing: this is the smallest seam
 * that answers "does this server have AI". It is anonymous, so it works before a session exists as well as
 * after, and it is asked EXPLICITLY -- by `MainNavHost` once a session is composed, by Settings when it opens,
 * by the draft screen when it opens -- and never from `AppGraph.init`. `LastBaseUrlTest` asserts that a boot
 * with no session asks nothing at all, and a request fired at construction would break that for every test in
 * the suite as well as for every cold start of the app.
 *
 * [asked] is the origin the published answer is about. A sign-in against another server, or a debug build
 * pointed somewhere new, makes the answer stale without any of the flows below noticing, so the origin is
 * compared rather than a boolean kept.
 */
class ServerCapabilities(
    private val client: TaldroClient,
    private val baseUrl: BaseUrl,
) {
    private val mutable = MutableStateFlow(AiCapability.NONE)
    val ai: StateFlow<AiCapability> = mutable.asStateFlow()

    private var asked: String? = null

    /** [force] re-asks whatever was asked before: Settings is where a person goes after the operator has changed something. */
    suspend fun refresh(force: Boolean = false) {
        val origin = baseUrl.value.value
        if (!force && origin.isNotEmpty() && origin == asked) return
        when (val result = client.call(auth = false) { server.serverInfo() }) {
            is ApiResult.Ok -> {
                mutable.value = result.value.ai.toCapability()
                asked = origin
            }
            // Nothing drawn, nothing reported, nothing remembered. There is no screen for "the server did not
            // say whether it has AI", and the honest rendering of not knowing is the same as the rendering of
            // no: an app with no AI in it.
            is ApiResult.Err -> {
                mutable.value = AiCapability.NONE
                asked = null
            }
        }
    }
}
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt`, add the two imports and the two properties to `GeneratedApis`, beside `items` and `trash`:

```kotlin
    /** `GET /api/v1/server`, anonymous: `ServerCapabilities` is its only caller (`auth = false`). */
    val server: ServerApi get() = ServerApi(baseUrl(), http)

    /** `POST …/ai/draft` and `GET /me/ai`; `AiRepository` is its only caller. */
    val ai: AiApi get() = AiApi(baseUrl(), http)
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroError.kt`, `Forbidden` gains a defaulted last field and `Server.code` learns 502:

```kotlin
    data class Forbidden(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
        /**
         * `details.reason`, which the AI routes carry: `ai_allowance_used` when a lifetime allowance is spent
         * and `email_unverified` when the address has not been confirmed (API "Errors"). Both are ANSWERS
         * rather than faults, and the reason is the only thing that separates them from "you may only view
         * this inventory" -- the one 403 in this app a person can act on. Last, with a default, so the
         * existing positional construction in `BrowseViewModel` still reads.
         */
        val reason: String? = null,
    ) : TaldroError {
        override val code: String get() = "forbidden"
    }
```

```kotlin
        override val code: String
            get() =
                when (status) {
                    500 -> "internal"
                    // The provider is down, not this server. Every `*.errorCode` node renders this string, and
                    // "server" there tells a reader -- and a Maestro flow, and a bug report -- nothing.
                    502 -> "bad_gateway"
                    503 -> "unavailable"
                    else -> "server"
                }
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/net/ErrorParser.kt`, the `"forbidden"` arm:

```kotlin
            "forbidden" -> TaldroError.Forbidden(status, message, id, reason = details.string("reason"))
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, after `val trash`:

```kotlin
    /**
     * What this server offers. Built here so one instance is shared by Settings, the create panels and the
     * draft screen; it asks nothing until somebody calls `refresh()` (see its KDoc for why that matters).
     */
    val capabilities: ServerCapabilities = ServerCapabilities(client, baseUrl)
```

- [ ] **Step 4: Run them, see them pass**

Run: `git push`, then

`w0-build feat/app-ai-capability-and-settings 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ai.*" --tests "com.taldro.app.net.ErrorParserTest"; echo "EXIT=$?"'`

Expected: `EXIT=0`, the five `ServerCapabilitiesTest` cases and the whole `ErrorParserTest` green.

- [ ] **Step 5: The mutations**

Run each, see red, revert.

1. Start `ServerCapabilities.mutable` at `AiCapability(drafts = true, generic = false)` → `nothing_is_offered_before_the_server_has_been_asked` fails on `assertEquals(AiCapability.NONE, sh.graph.capabilities.ai.value)`.
2. Drop the `origin == asked` guard in `refresh` → `the_same_server_is_asked_once_and_force_asks_again` fails on `assertEquals(1, sh.server.calls().count { it == "GET /server" })`.
3. Leave `mutable.value` alone in `refresh`'s `Err` arm → `a_server_that_cannot_be_asked_offers_nothing` fails on `assertEquals(AiCapability.NONE, sh.graph.capabilities.ai.value)`.
4. Remove `reason = details.string("reason")` from the `"forbidden"` arm → `a_forbidden_keeps_the_reason_the_ai_routes_send` fails on `assertEquals("ai_allowance_used", used.reason)`.
5. Remove the `502 -> "bad_gateway"` arm → `a_502_is_named_bad_gateway` fails on `assertEquals("bad_gateway", gateway.code)`.

- [ ] **Step 6: Commit**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCapability.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ai/ServerCapabilities.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroError.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/net/ErrorParser.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ai/ServerCapabilitiesTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/net/ErrorParserTest.kt
git commit -m "feat(app): read the server's ai capability and the two AI 403 reasons"
```

---

## Task 2: `AiCopy` — every word, once

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyTest.kt`
- Branch: `feat/app-ai-capability-and-settings` (continues Task 1)

**Interfaces:**
- Produces `object AiCopy` with `SWITCH`, `ACTION`, `PROGRESS`, `MARK`, `FAILED`, `EXHAUSTED`, `UNVERIFIED`, `GENERIC_MODEL`, `REASON_ALLOWANCE_USED`, `REASON_EMAIL_UNVERIFIED`, `fun counter(left: Long): String`, `fun privacy(generic: Boolean): String`, `fun noticeFor(error: TaldroError): String`.
- Consumes `TaldroError` and `TaldroError.Forbidden.reason` from Task 1.

- [ ] **Step 1: The failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyTest.kt`:

```kotlin
package com.taldro.app.ai

import com.taldro.app.net.TaldroError
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every string an AI surface can show, pinned character for character.
 *
 * This file exists because the web client ships the same sentences from its own copy file and the two are
 * written by two different lanes. A test that merely asserted "some message appears" would let the two drift
 * into two products, and the drift would be invisible on either one alone.
 */
class AiCopyTest {
    @Test
    fun the_fixed_strings_are_exactly_the_spec_s() {
        assertEquals("Draft items from photos automatically", AiCopy.SWITCH)
        assertEquals("Draft from photo", AiCopy.ACTION)
        assertEquals("Drafting from the photo…", AiCopy.PROGRESS)
        assertEquals("drafted", AiCopy.MARK)
        assertEquals("No draft this time", AiCopy.FAILED)
        assertEquals("Your free AI drafts are used up.", AiCopy.EXHAUSTED)
        assertEquals("Confirm your email address to use AI drafts.", AiCopy.UNVERIFIED)
        assertEquals("generic model", AiCopy.GENERIC_MODEL)
    }

    /**
     * One is a draft, not drafts. The plural form was a `"$left free AI drafts left"` everywhere in the first
     * sketch of this screen, and the last one a person has is exactly the moment the sentence is read closely.
     * Mutation: drop the `left == 1L` branch -> the "1 free AI draft left" assertion fails.
     */
    @Test
    fun the_counter_says_one_draft_in_the_singular() {
        assertEquals("1 free AI draft left", AiCopy.counter(1))
        assertEquals("0 free AI drafts left", AiCopy.counter(0))
        assertEquals("12 free AI drafts left", AiCopy.counter(12))
    }

    /**
     * The privacy paragraph names the provider, and names it differently for a self-hosted instance -- which
     * is the whole point of `generic`: "Anthropic" on somebody's own Ollama would be a false statement about
     * where their photographs go.
     * Mutation: return the Anthropic form unconditionally -> the second assertion fails.
     */
    @Test
    fun the_privacy_paragraph_names_the_provider_it_actually_is() {
        assertEquals(
            "Photos and questions are sent to the configured AI provider to draft items and answer " +
                "questions. Nothing is stored there. Provider: Anthropic.",
            AiCopy.privacy(generic = false),
        )
        assertEquals(
            "Photos and questions are sent to the configured AI provider to draft items and answer " +
                "questions. Nothing is stored there. Provider: your own endpoint.",
            AiCopy.privacy(generic = true),
        )
    }

    /**
     * Every way a draft can fail, and the one line each of them gets. Only the two 403 reasons are their own
     * sentence, because only they say something the person can do; the provider being down, the instance
     * being busy, the limiter, a timeout and a phone with no signal are one fact from where they stand, and
     * five different sentences for it would be five different guesses about what to try next.
     * Mutation: return `AiCopy.FAILED` for every case -> the `EXHAUSTED` assertion fails.
     */
    @Test
    fun every_failure_gets_its_line() {
        val used = TaldroError.Forbidden(403, "no", null, reason = AiCopy.REASON_ALLOWANCE_USED)
        val unverified = TaldroError.Forbidden(403, "no", null, reason = AiCopy.REASON_EMAIL_UNVERIFIED)
        assertEquals(AiCopy.EXHAUSTED, AiCopy.noticeFor(used))
        assertEquals(AiCopy.UNVERIFIED, AiCopy.noticeFor(unverified))
        val failures =
            listOf(
                TaldroError.Server(502, "upstream", null),
                TaldroError.Server(503, "busy", null),
                TaldroError.RateLimited(41, 429, "slow down", null),
                TaldroError.Timeout(null, "took too long", null),
                TaldroError.Network(IllegalStateException("no route")),
                TaldroError.Forbidden(403, "viewer", null),
            )
        failures.forEach { assertEquals(AiCopy.FAILED, AiCopy.noticeFor(it), it.code) }
    }
}
```

- [ ] **Step 2: Run it, see it fail**

Run: `git push`, then

`w0-build feat/app-ai-capability-and-settings 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ai.AiCopyTest"; echo "EXIT=$?"'`

Expected: compilation fails — `Unresolved reference: AiCopy`. `EXIT=1`.

- [ ] **Step 3: Implement**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt`:

```kotlin
package com.taldro.app.ai

import com.taldro.app.net.TaldroError

/**
 * Every word the AI surfaces say, in one object.
 *
 * The web client ships the same sentences from its own copy file; these are written once here and once there
 * and nowhere else. A screen that spells its own "No draft this time" is the defect this object exists to
 * prevent: two clients of one product, saying two things about the same failure, with nothing anywhere that
 * compares them.
 */
object AiCopy {
    const val SWITCH: String = "Draft items from photos automatically"
    const val ACTION: String = "Draft from photo"
    const val PROGRESS: String = "Drafting from the photo…"

    /** The word beside every field a draft wrote. Lower case: it is a state of the field, not a heading. */
    const val MARK: String = "drafted"

    /** 502, 503 `ai_busy`, 429, a timeout and a phone with no signal all say this. See [noticeFor]. */
    const val FAILED: String = "No draft this time"
    const val EXHAUSTED: String = "Your free AI drafts are used up."
    const val UNVERIFIED: String = "Confirm your email address to use AI drafts."

    /** Shown wherever an AI result is, when the operator configured a provider that is not Anthropic. */
    const val GENERIC_MODEL: String = "generic model"

    /** `details.reason` of the two 403s that are answers rather than faults (API "Errors"). */
    const val REASON_ALLOWANCE_USED: String = "ai_allowance_used"
    const val REASON_EMAIL_UNVERIFIED: String = "email_unverified"

    fun counter(left: Long): String = if (left == 1L) "1 free AI draft left" else "$left free AI drafts left"

    fun privacy(generic: Boolean): String =
        "Photos and questions are sent to the configured AI provider to draft items and answer questions. " +
            "Nothing is stored there. Provider: ${if (generic) "your own endpoint" else "Anthropic"}."

    /**
     * One line for every way a draft can fail.
     *
     * Only the two 403 reasons get a sentence of their own, because only they tell the person something they
     * can do about it -- wait for the allowance to matter, or confirm an address. Everything else is, from
     * where they are standing, the same fact: the draft did not happen, the photograph is still there, try
     * again. Five different sentences for it would be five different guesses about what to try next.
     */
    fun noticeFor(error: TaldroError): String =
        when {
            error is TaldroError.Forbidden && error.reason == REASON_ALLOWANCE_USED -> EXHAUSTED
            error is TaldroError.Forbidden && error.reason == REASON_EMAIL_UNVERIFIED -> UNVERIFIED
            else -> FAILED
        }
}
```

- [ ] **Step 4: Run it, see it pass**

Run: `git push`, then

`w0-build feat/app-ai-capability-and-settings 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ai.AiCopyTest"; echo "EXIT=$?"'` → `EXIT=0`, four tests green.

- [ ] **Step 5: The mutations**

1. Drop the `left == 1L` branch of `counter` → `the_counter_says_one_draft_in_the_singular` fails on `assertEquals("1 free AI draft left", AiCopy.counter(1))`.
2. Return the Anthropic form unconditionally from `privacy` → `the_privacy_paragraph_names_the_provider_it_actually_is` fails on the assertion ending `Provider: your own endpoint.`.
3. Collapse `noticeFor` to `= FAILED` → `every_failure_gets_its_line` fails on `assertEquals(AiCopy.EXHAUSTED, AiCopy.noticeFor(used))`.

- [ ] **Step 6: Commit**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ai/AiCopyTest.kt
git commit -m "feat(app): one place for every word the AI surfaces say"
```

---

## Task 3: The stored switch, on both platforms

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/platform/AiPreference.kt`, `app/shared/src/androidMain/kotlin/com/taldro/app/platform/AiPreference.android.kt`, `app/shared/src/iosMain/kotlin/com/taldro/app/platform/AiPreference.ios.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/platform/ScannerPreferences.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt` (constructor), `app/shared/src/commonTest/kotlin/com/taldro/app/fake/TestGraph.kt`, `app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt` (lines 101–102 area), `app/shared/src/iosMain/kotlin/com/taldro/app/di/IosAppHost.kt` (lines 86–87 area)
- Create: `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsAiTest.kt` (the preference half; Task 4 appends the Settings half)
- Branch: `feat/app-ai-capability-and-settings` (continues Task 2)

**Interfaces:**
- Produces `interface AiPreference { fun read(): Boolean?; fun write(on: Boolean); class InMemory(stored: Boolean? = null); companion object { const val KEY = "ai_auto_draft"; const val ON = "on"; const val OFF = "off" } }` and `expect fun aiPreference(): AiPreference`.
- Produces `ScannerPreferences.autoDraftChoice: StateFlow<Boolean?>` and `ScannerPreferences.setAutoDraft(on: Boolean)`.
- Produces `AppGraph(..., aiPreference: AiPreference = AiPreference.InMemory())` and `TestGraph(..., aiPreference: AiPreference = AiPreference.InMemory())`.

- [ ] **Step 1: The failing test**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsAiTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.ai.AiCapability
import com.taldro.app.ai.autoDraftEnabled
import com.taldro.app.platform.AiPreference
import com.taldro.app.platform.ScannerPreferences
import com.taldro.app.fake.FakeHaptics
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The Settings switch: what it stores, what it answers before anybody has touched it, and how a value from a
 * future version degrades.
 */
class SettingsAiTest {
    /**
     * Never chosen is `null`, not `false`. The difference is the whole default rule: `false` would be a
     * person who turned it off, and a new install would arrive with the feature already declined.
     * Mutation: make `AiPreference.InMemory`'s default `false` -> `assertNull` fails.
     */
    @Test
    fun an_untouched_preference_has_no_value_at_all() {
        val store = AiPreference.InMemory()
        assertNull(store.read())
        val preferences = ScannerPreferences(FakeHaptics(), aiStore = store)
        assertNull(preferences.autoDraftChoice.value)
        assertEquals(true, autoDraftEnabled(preferences.autoDraftChoice.value, AiCapability(true, false)))
    }

    /**
     * A tap writes through to the store and publishes at once: the flow is what Settings renders and what the
     * draft screen reads on the way in, and a write that only reached the store would leave the switch
     * showing the old position until the screen was rebuilt.
     * Mutation: drop `aiState.value = on` from `setAutoDraft` -> the second assertion reads `null`.
     */
    @Test
    fun a_tap_is_stored_and_published() {
        val store = AiPreference.InMemory()
        val preferences = ScannerPreferences(FakeHaptics(), aiStore = store)
        preferences.setAutoDraft(false)
        assertEquals(false, store.read())
        assertEquals(false, preferences.autoDraftChoice.value)
        assertEquals(false, autoDraftEnabled(preferences.autoDraftChoice.value, AiCapability(true, false)))
        preferences.setAutoDraft(true)
        assertEquals(true, store.read())
        assertEquals(true, preferences.autoDraftChoice.value)
    }

    /**
     * The value is a WIRE STRING, like `ThemeChoice.wire` and `HomeScope.wire`, so a value a future version
     * writes degrades to "never chosen" instead of throwing on somebody's phone at launch.
     * Mutation: make `fromWire` return `false` for an unknown string -> the third assertion fails.
     */
    @Test
    fun an_unknown_stored_value_degrades_to_never_chosen() {
        assertEquals(true, AiPreference.fromWire(AiPreference.ON))
        assertEquals(false, AiPreference.fromWire(AiPreference.OFF))
        assertNull(AiPreference.fromWire("maybe"))
        assertNull(AiPreference.fromWire(null))
    }
}
```

- [ ] **Step 2: Run it, see it fail**

Run: `git push`, then

`w0-build feat/app-ai-capability-and-settings 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.SettingsAiTest"; echo "EXIT=$?"'`

Expected: compilation fails — `Unresolved reference: AiPreference`, `Cannot find a parameter with this name: aiStore`. `EXIT=1`.

- [ ] **Step 3: Implement**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/platform/AiPreference.kt`:

```kotlin
package com.taldro.app.platform

/**
 * Whether a photograph taken for a NEW item drafts that item by itself: Settings' "Draft items from photos
 * automatically", persisted per device beside [ThemePreference] and [HomePreference] and shaped exactly like
 * them -- one synchronous read at construction, one synchronous write per tap, a store of its own that no
 * sign-out wipe reaches. A preference about photographs is not a credential and has nothing to do with the
 * session record spec 6.2 pins.
 *
 * [read] answers a TRI-STATE, and that is the point of the file. `null` is "never chosen", which resolves to
 * ON wherever the server has AI (`autoDraftEnabled`); `false` is a person who turned it off. Storing a plain
 * boolean would make every new install arrive with the feature already declined.
 *
 * The stored value is a wire string, as `ThemeChoice.wire` and `HomeScope.wire` are, so a value a future
 * version writes degrades to "never chosen" rather than throwing at launch on somebody's phone.
 */
interface AiPreference {
    fun read(): Boolean?

    fun write(on: Boolean)

    /** What `AppGraph` builds unless the app shell passes one: nothing reaches disk, which is what a test wants. */
    class InMemory(
        private var stored: Boolean? = null,
    ) : AiPreference {
        override fun read(): Boolean? = stored

        override fun write(on: Boolean) {
            stored = on
        }
    }

    companion object {
        const val KEY: String = "ai_auto_draft"
        const val ON: String = "on"
        const val OFF: String = "off"

        fun fromWire(wire: String?): Boolean? =
            when (wire) {
                ON -> true
                OFF -> false
                else -> null
            }

        fun toWire(on: Boolean): String = if (on) ON else OFF
    }
}

expect fun aiPreference(): AiPreference
```

Create `app/shared/src/androidMain/kotlin/com/taldro/app/platform/AiPreference.android.kt`:

```kotlin
package com.taldro.app.platform

import android.content.Context

/** Its own `SharedPreferences` file, like the theme's and Home's: a sign-out never wipes it. */
private const val PREFS_FILE = "taldro_ai"

actual fun aiPreference(): AiPreference = AndroidAiPreference(PlatformContext.context)

private class AndroidAiPreference(
    context: Context,
) : AiPreference {
    private val prefs = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    override fun read(): Boolean? = AiPreference.fromWire(prefs.getString(AiPreference.KEY, null))

    override fun write(on: Boolean) {
        prefs.edit().putString(AiPreference.KEY, AiPreference.toWire(on)).apply()
    }
}
```

Create `app/shared/src/iosMain/kotlin/com/taldro/app/platform/AiPreference.ios.kt`:

```kotlin
package com.taldro.app.platform

import platform.Foundation.NSUserDefaults

actual fun aiPreference(): AiPreference = IosAiPreference

/**
 * A string and not `boolForKey`: `NSUserDefaults.boolForKey` answers `false` for a key that was never set, so
 * a boolean store could not tell "turned off" from "never chosen" -- which is the one distinction this
 * preference exists to make.
 */
private object IosAiPreference : AiPreference {
    override fun read(): Boolean? =
        AiPreference.fromWire(NSUserDefaults.standardUserDefaults.stringForKey(AiPreference.KEY))

    override fun write(on: Boolean) {
        NSUserDefaults.standardUserDefaults.setObject(AiPreference.toWire(on), AiPreference.KEY)
    }
}
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/platform/ScannerPreferences.kt`, add the constructor parameter and the flow:

```kotlin
class ScannerPreferences(
    private val haptics: Haptics,
    private val themeStore: ThemePreference = ThemePreference.InMemory(),
    private val homeStore: HomePreference = HomePreference.InMemory(),
    private val aiStore: AiPreference = AiPreference.InMemory(),
) {
```

and, beside `homeView`:

```kotlin
    /** Read once, at construction, like [theme]: Settings and the draft screen both compose from it at once. */
    private val aiState = MutableStateFlow(aiStore.read())

    /**
     * The stored answer to "Draft items from photos automatically", TRI-STATE: `null` is never chosen. Callers
     * resolve it against the server with `autoDraftEnabled`; nothing here knows whether this server has AI.
     */
    val autoDraftChoice: StateFlow<Boolean?> = aiState.asStateFlow()

    fun setAutoDraft(on: Boolean) {
        aiStore.write(on)
        aiState.value = on
    }
```

In `AppGraph`'s constructor, after `homePreference`:

```kotlin
    /** "Draft items from photos automatically", remembered across restarts; tri-state (see [AiPreference]). */
    aiPreference: AiPreference = AiPreference.InMemory(),
```

and pass it: `ScannerPreferences(haptics, themePreference, homePreference, aiPreference)`.

In `TestGraph`, the same parameter with the same default, passed through. In `TaldroApplication.kt` and `IosAppHost.kt`, add `aiPreference = aiPreference(),` beside `homePreference = homePreference(),`.

- [ ] **Step 4: Run it, see it pass**

Run: `git push`, then

`w0-build feat/app-ai-capability-and-settings 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.SettingsAiTest" && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64; echo "EXIT=$?"'`

Expected: `EXIT=0`, three tests green **and** both Apple targets compiling — that second half is what proves the `iosMain` actual exists and type-checks.

- [ ] **Step 5: The mutations**

1. Make `AiPreference.InMemory`'s `stored` default `false` → `an_untouched_preference_has_no_value_at_all` fails on `assertNull(store.read())`.
2. Drop `aiState.value = on` from `setAutoDraft` → `a_tap_is_stored_and_published` fails on `assertEquals(false, preferences.autoDraftChoice.value)`.
3. Make `fromWire`'s `else` arm return `false` → `an_unknown_stored_value_degrades_to_never_chosen` fails on `assertNull(AiPreference.fromWire("maybe"))`.

- [ ] **Step 6: Commit**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/platform/AiPreference.kt \
        app/shared/src/androidMain/kotlin/com/taldro/app/platform/AiPreference.android.kt \
        app/shared/src/iosMain/kotlin/com/taldro/app/platform/AiPreference.ios.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/platform/ScannerPreferences.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/fake/TestGraph.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsAiTest.kt \
        app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt \
        app/shared/src/iosMain/kotlin/com/taldro/app/di/IosAppHost.kt
git commit -m "feat(app): remember the draft-from-photo switch on both platforms"
```

---

## Task 4: The Settings block — switch, counter, privacy, and nothing at all without AI

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiRepository.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt` (`SettingsUiState`, the constructor, `init`), `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt` (the group list at lines 118–129 and a new `AiBlock`), `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt` (`aiRepo`, `settingsViewModel`), `app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt` (append), `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsAiTest.kt` (append)
- Branch: `feat/app-ai-capability-and-settings` (continues Task 3) — **closes PR 1**

**Interfaces:**
- Produces `class AiRepository(client: TaldroClient, active: ActiveInventory)` with `suspend fun draft(jpeg: ByteArray): ApiResult<AiDraft>` and `suspend fun allowance(): ApiResult<MyAi>`.
- Produces on `SettingsUiState`: `aiDrafts: Boolean`, `aiGeneric: Boolean`, `autoDraft: Boolean`, `tasteRemaining: Long?`, and the derived `aiCounter: String?` and `aiPrivacy: String`.
- Produces `SettingsViewModel(… , capabilities: ServerCapabilities, ai: AiRepository, …)` and `fun setAutoDraft(on: Boolean)`.
- Produces `Tags.SETTINGS_AI_BLOCK = "settings.aiBlock"`, `SETTINGS_AI_AUTODRAFT = "settings.aiAutodraft"`, `SETTINGS_AI_COUNTER = "settings.aiCounter"`, `SETTINGS_AI_PRIVACY = "settings.aiPrivacy"`, `SETTINGS_AI_GENERIC = "settings.aiGeneric"`.
- Consumes `AiCapability`, `autoDraftEnabled`, `AiCopy`, `ServerCapabilities`, the generated `MyAi`.

- [ ] **Step 1: The failing tests**

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsAiTest.kt` (and add the imports the cases need: `com.taldro.app.fake.TestGraph`, `kotlinx.coroutines.test.advanceUntilIdle`, `kotlinx.coroutines.test.runTest`, `kotlinx.serialization.json.*`, `kotlin.test.AfterTest`, `kotlin.test.assertFalse`, `kotlin.test.assertTrue`):

```kotlin
    private fun serverBody(drafts: Boolean, generic: Boolean) =
        buildJsonObject {
            put("version", JsonPrimitive("0.9.0"))
            put("registration", JsonPrimitive("open"))
            put("email", JsonPrimitive(true))
            putJsonObject("ai") {
                put("drafts", JsonPrimitive(drafts))
                put("ask", JsonPrimitive(false))
                put("generic", JsonPrimitive(generic))
            }
        }

    private fun myAi(remaining: Long?) =
        buildJsonObject {
            put("access", JsonPrimitive(if (remaining == null) "all" else "taste"))
            put("taste_remaining", remaining?.let { JsonPrimitive(it) } ?: JsonNull)
        }

    /**
     * A server with no AI has no AI in Settings: no switch, no counter, no privacy paragraph, and -- because
     * the block is composed from `aiDrafts` -- no heading either. This is "AI is invisible when no provider is
     * configured" at the only place in this app where a person goes looking for a setting.
     * Mutation: hard-code `aiDrafts = true` in the ambient collector -> `assertFalse(state.aiDrafts)` fails.
     */
    @Test
    fun a_server_without_ai_shows_no_ai_settings() = runTest {
        val sh = TestGraph(scheduler = testScheduler)
        sh.server.respond("GET", "/server", 200, serverBody(drafts = false, generic = false))
        sh.signIn()
        val vm = sh.graph.settingsViewModel()
        advanceUntilIdle()
        val state = vm.state.value
        assertFalse(state.aiDrafts)
        assertNull(state.aiCounter)
        assertFalse(state.autoDraft, "a switch that cannot be honoured is never on")
        sh.close()
    }

    /**
     * With AI: the switch is on by default, the counter says what is left, and the privacy paragraph names
     * the endpoint the operator configured.
     * Mutation: read `AiCopy.privacy(false)` unconditionally -> the `your own endpoint` assertion fails.
     */
    @Test
    fun a_server_with_ai_shows_the_switch_the_counter_and_the_paragraph() = runTest {
        val sh = TestGraph(scheduler = testScheduler)
        sh.server.respond("GET", "/server", 200, serverBody(drafts = true, generic = true))
        sh.server.respond("GET", "/me/ai", 200, myAi(3))
        sh.signIn()
        val vm = sh.graph.settingsViewModel()
        advanceUntilIdle()
        val state = vm.state.value
        assertTrue(state.aiDrafts)
        assertTrue(state.autoDraft)
        assertTrue(state.aiGeneric)
        assertEquals("3 free AI drafts left", state.aiCounter)
        assertTrue(state.aiPrivacy.endsWith("Provider: your own endpoint."), state.aiPrivacy)
        sh.close()
    }

    /**
     * `taste_remaining: null` means "no counter applies to you" -- an `all` server, or an address the operator
     * exempted -- and never "none left". A client that rendered "0 free AI drafts left" there would tell an
     * unlimited account it had run out.
     * Mutation: render `AiCopy.counter(tasteRemaining ?: 0)` -> `assertNull(state.aiCounter)` fails.
     */
    @Test
    fun no_allowance_means_no_counter_and_not_a_zero() = runTest {
        val sh = TestGraph(scheduler = testScheduler)
        sh.server.respond("GET", "/server", 200, serverBody(drafts = true, generic = false))
        sh.server.respond("GET", "/me/ai", 200, myAi(null))
        sh.signIn()
        val vm = sh.graph.settingsViewModel()
        advanceUntilIdle()
        assertNull(vm.state.value.aiCounter)
        assertTrue(vm.state.value.aiDrafts)
        sh.close()
    }

    /**
     * The tap reaches the store through the view model, so the position survives the next launch.
     * Mutation: make `setAutoDraft` update only the state -> `assertEquals(false, store.read())` fails.
     */
    @Test
    fun the_settings_tap_is_written_through_to_the_store() = runTest {
        val store = AiPreference.InMemory()
        val sh = TestGraph(scheduler = testScheduler, aiPreference = store)
        sh.server.respond("GET", "/server", 200, serverBody(drafts = true, generic = false))
        sh.server.respond("GET", "/me/ai", 200, myAi(9))
        sh.signIn()
        val vm = sh.graph.settingsViewModel()
        advanceUntilIdle()
        vm.setAutoDraft(false)
        advanceUntilIdle()
        assertEquals(false, store.read())
        assertFalse(vm.state.value.autoDraft)
        sh.close()
    }
```

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt`:

```kotlin
    /** AI slice 1: the Settings block, and the draft destination Task 6 composes. */
    @Test
    fun theAiSurfacesAreInTheCatalogue() {
        assertEquals("settings.aiBlock", Tags.SETTINGS_AI_BLOCK)
        assertEquals("settings.aiAutodraft", Tags.SETTINGS_AI_AUTODRAFT)
        assertEquals("settings.aiCounter", Tags.SETTINGS_AI_COUNTER)
        assertEquals("settings.aiPrivacy", Tags.SETTINGS_AI_PRIVACY)
        assertEquals("settings.aiGeneric", Tags.SETTINGS_AI_GENERIC)
        assertTrue(
            Tags.all.containsAll(
                listOf(
                    Tags.SETTINGS_AI_BLOCK,
                    Tags.SETTINGS_AI_AUTODRAFT,
                    Tags.SETTINGS_AI_COUNTER,
                    Tags.SETTINGS_AI_PRIVACY,
                    Tags.SETTINGS_AI_GENERIC,
                ),
            ),
        )
    }
```

`TestGraph` needs the two helpers these cases call, if it does not have them: `suspend fun signIn()` (an existing helper that seeds a user and selects an inventory — reuse whatever `SettingsViewModelTest` already calls) and `fun close()` (cancel the scope). Use exactly the helper names `SettingsViewModelTest` uses today rather than inventing new ones.

- [ ] **Step 2: Run them, see them fail**

Run: `git push`, then

`w0-build feat/app-ai-capability-and-settings 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.SettingsAiTest" --tests "com.taldro.app.ui.TagsTest"; echo "EXIT=$?"'`

Expected: compilation fails — `Unresolved reference: aiDrafts`, `Unresolved reference: setAutoDraft`, `Unresolved reference: SETTINGS_AI_BLOCK`. `EXIT=1`.

- [ ] **Step 3: Implement**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiRepository.kt`:

```kotlin
package com.taldro.app.ai

import com.taldro.app.api.generated.models.AiDraft
import com.taldro.app.api.generated.models.DraftRequest
import com.taldro.app.api.generated.models.ImageWrite
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * The two AI operations this slice uses.
 *
 * It caches nothing and invalidates nothing, and that is not an omission: a draft is not a write. There is no
 * item, no level listing and no index entry for it to touch -- which is exactly why it can be offered before
 * anything has been created, and why the create that follows it is an ordinary `ItemRepository.create`.
 */
class AiRepository(
    private val client: TaldroClient,
    private val active: ActiveInventory,
) {
    /**
     * The JPEG is the one `ItemRepository.setImage` sends -- 2048 px, quality 85, base64 (spec 6.5) -- because
     * the API's draft route takes the same `image` object item create and update take. The photograph the
     * provider looks at is byte for byte the photograph the item will carry.
     */
    @OptIn(ExperimentalEncodingApi::class)
    suspend fun draft(jpeg: ByteArray): ApiResult<AiDraft> {
        val inv = active.id ?: return noInventory()
        val body = DraftRequest(image = ImageWrite(base64 = Base64.Default.encode(jpeg), mime = JPEG))
        return client.call { ai.draft(inv, body) }
    }

    /** `GET /me/ai`: the caller's own allowance, asked before a photograph is taken and again after each draft. */
    suspend fun allowance(): ApiResult<MyAi> = client.call { ai.myAi() }

    private fun <T> noInventory(): ApiResult<T> =
        ApiResult.Err(TaldroError.BadRequest(null, "No inventory is selected", null))

    private companion object {
        const val JPEG = "image/jpeg"
    }
}
```

In `AppGraph`, after `capabilities`:

```kotlin
    /** `POST …/ai/draft` and `GET /me/ai`; shared by Settings and the draft screen. */
    val aiRepo: AiRepository = AiRepository(client, activeInventory)
```

and `settingsViewModel()` gains `capabilities = capabilities, ai = aiRepo,`.

In `SettingsUiState`, four fields and two derived values:

```kotlin
    /** `GET /server`'s `ai.drafts`. False composes NOTHING of the AI block -- not even its heading. */
    val aiDrafts: Boolean = false,
    /** `ai.generic`: the operator configured something other than Anthropic, and the copy has to say so. */
    val aiGeneric: Boolean = false,
    /** The switch, already resolved against the capability by `autoDraftEnabled`. */
    val autoDraft: Boolean = false,
    /** `GET /me/ai`'s `taste_remaining`; null is "no counter applies to you", never "none left". */
    val tasteRemaining: Long? = null,
```

```kotlin
    /** Null renders no line at all: see [tasteRemaining]. */
    val aiCounter: String? get() = tasteRemaining?.let { AiCopy.counter(it) }

    val aiPrivacy: String get() = AiCopy.privacy(aiGeneric)
```

`SettingsViewModel` gains two constructor parameters after `preferences`:

```kotlin
    private val capabilities: ServerCapabilities,
    private val ai: AiRepository,
```

and, in `init`, after `refreshTokens()`:

```kotlin
        // Its OWN collector rather than a sixth flow in the ambient `combine`: `combine` tops out at five
        // typed arguments, and folding these two in would cost the whole block its types for nothing.
        work.launch {
            combine(capabilities.ai, preferences.autoDraftChoice) { capability, choice ->
                capability to autoDraftEnabled(choice, capability)
            }.collect { (capability, on) ->
                mutable.update {
                    it.copy(aiDrafts = capability.drafts, aiGeneric = capability.generic, autoDraft = on)
                }
            }
        }
        // `force`: Settings is exactly where a person goes after the operator has turned something on, and a
        // cached "this server has no AI" from the moment the app started would make that trip pointless.
        work.launch {
            capabilities.refresh(force = true)
            refreshAllowance()
        }
```

and the two functions:

```kotlin
    fun setAutoDraft(on: Boolean) = preferences.setAutoDraft(on)

    /**
     * The counter. A failed read leaves the last number alone rather than putting a wrong one on screen: it is
     * decoration beside a switch that works without it, and an old number is less wrong than a zero.
     */
    private suspend fun refreshAllowance() {
        when (val result = ai.allowance()) {
            is ApiResult.Ok -> mutable.update { it.copy(tasteRemaining = result.value.tasteRemaining) }
            is ApiResult.Err -> Unit
        }
    }
```

In `SettingsScreen`, between the `Devices` and `Appearance` groups:

```kotlin
            if (state.aiDrafts) {
                SettingsGroup("AI", modifier = Modifier.testTag(Tags.SETTINGS_AI_BLOCK)) { AiBlock(state, vm) }
            }
```

and the block itself, beside `AppearanceBlock`:

```kotlin
/**
 * The AI block (spec "Privacy copy"). Composed only where the server has AI, so a self-hosted instance without
 * a provider has no heading, no switch and no paragraph about sending photographs anywhere -- because it does
 * not send them anywhere.
 *
 * The order is the order of the questions: what will happen automatically, how much of it is left, where the
 * photographs go. The paragraph is last because it is the longest and the least often read, and first it
 * pushed the switch off a short screen's first fold.
 */
@Composable
private fun AiBlock(
    state: SettingsUiState,
    vm: SettingsViewModel,
) {
    SwitchRow(AiCopy.SWITCH, state.autoDraft, Tags.SETTINGS_AI_AUTODRAFT, vm::setAutoDraft)
    state.aiCounter?.let { counter ->
        Text(
            counter,
            Modifier.testTag(Tags.SETTINGS_AI_COUNTER),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (state.aiGeneric) {
        Text(
            AiCopy.GENERIC_MODEL,
            Modifier.testTag(Tags.SETTINGS_AI_GENERIC),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    BlockDivider()
    Text(
        state.aiPrivacy,
        Modifier.testTag(Tags.SETTINGS_AI_PRIVACY),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
```

Add the five constants to `Tags`, each with a one-line KDoc, and append them to `Tags.all`.

- [ ] **Step 4: Run them, see them pass**

Run: `git push`, then

`w0-build feat/app-ai-capability-and-settings 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.*" --tests "com.taldro.app.ui.TagsTest" --tests "com.taldro.app.ai.*"; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 5: The mutations**

1. Hard-code `aiDrafts = true` in the AI collector → `a_server_without_ai_shows_no_ai_settings` fails on `assertFalse(state.aiDrafts)`.
2. Make `aiPrivacy` read `AiCopy.privacy(false)` → `a_server_with_ai_shows_the_switch_the_counter_and_the_paragraph` fails on `assertTrue(state.aiPrivacy.endsWith("Provider: your own endpoint."), state.aiPrivacy)`.
3. Make `aiCounter` read `AiCopy.counter(tasteRemaining ?: 0)` → `no_allowance_means_no_counter_and_not_a_zero` fails on `assertNull(vm.state.value.aiCounter)`.
4. Make `setAutoDraft` update only `mutable` → `the_settings_tap_is_written_through_to_the_store` fails on `assertEquals(false, store.read())`.

- [ ] **Step 6: Gate, commit and open PR 1**

Run: `git push`, then

`w0-build feat/app-ai-capability-and-settings 'cd app && ./gradlew --no-daemon ktlintCheck detekt :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64 && cd .. && mise run app:check && mise run app:client:check; echo "EXIT=$?"'` → `EXIT=0`.

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiRepository.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/vm/SettingsViewModel.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/vm/SettingsAiTest.kt
git commit -m "feat(app): the AI settings block, hidden entirely when the server has no AI"
git push
gh pr create --title "feat(app): read the server's AI capability and add the Settings block" --fill
gh pr diff <n> --name-only     # only app/ paths, no generated/ file
gh pr checks <url> --watch --fail-fast
gh pr merge --squash
```

PR body: the four commits; the mutations run (Task 1 step 5 items 1–5, Task 2 step 5 items 1–3, Task 3 step 5 items 1–3, Task 4 step 5 items 1–4); that no generated file is touched and `app:client:check` is green; that with `ai.drafts` false nothing about AI is composed anywhere, proved by `a_server_without_ai_shows_no_ai_settings`.

---

## Task 5: `DraftViewModel` — the form, the marks, the notice, the counter

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/vm/DraftViewModel.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/vm/DraftViewModelTest.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt` (`draftViewModel`)
- Branch: `feat/app-draft-from-photo` — **opens PR 2**, cut from `main` after PR 1 merged

**Interfaces:**
- Produces `data class DraftProperty(val key: String, val value: String, val drafted: Boolean = false)`.
- Produces `enum class DraftStage { Capturing, Editing }`.
- Produces `data class DraftUiState(parentId, stage, photo, name, nameDrafted, description, descriptionDrafted, properties, tags, suggestedTags, canDraft, autoDraft, generic, drafting, notice, noticeCode, tasteRemaining, busy, error)` with `val canSave: Boolean`, `val canDraftNow: Boolean`, `val counter: String?`.
- Produces `sealed interface DraftEvent { data class Created(val itemId: String) : DraftEvent }`.
- Produces `class DraftViewModel(parentId: String?, items: ItemRepository, ai: AiRepository, capabilities: ServerCapabilities, preferences: ScannerPreferences, active: ActiveInventory, haptics: Haptics, compress: suspend (ByteArray, Int, Int) -> ByteArray = ::compressForUpload-shaped lambda)` with `val state: StateFlow<DraftUiState>`, `val events: SharedFlow<DraftEvent>`, and `fun captured(bytes: ByteArray?)`, `fun captureFailed(failure: Throwable)`, `fun draftNow()`, `fun retake()`, `fun setName(text: String)`, `fun setDescription(text: String)`, `fun addProperty()`, `fun setPropertyKey(index: Int, key: String)`, `fun setPropertyValue(index: Int, value: String)`, `fun removeProperty(index: Int)`, `fun acceptTag(tag: String)`, `fun dismissTag(tag: String)`, `fun removeTag(tag: String)`, `fun clearError()`, `fun save()`.
- Produces `AppGraph.draftViewModel(parentId: String?): DraftViewModel`.
- Consumes `AiRepository`, `ServerCapabilities`, `AiCopy`, `autoDraftEnabled`, `ItemRepository.create`, `CreateItem`, `ImageWrite`, `CodePayload.normalise`, `compressForUpload`, `PhotoViewModel.MESSAGE_CAPTURE_FAILED`, `PhotoViewModel.ERROR_CODE_CAPTURE`.

- [ ] **Step 1: The failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/DraftViewModelTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.ai.AiCopy
import com.taldro.app.fake.TestGraph
import com.taldro.app.platform.AiPreference
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The new-item-from-photo form: what the draft fills, what it only offers, what survives a failure, and what
 * reaches the server and when.
 *
 * Every case drives the view model through a `TestGraph` over the fake API, so the generated client and its
 * (de)serialisation are exercised too -- an `AiDraft` field the app reads by the wrong name fails here rather
 * than on a phone.
 */
class DraftViewModelTest {
    private val shot = ByteArray(32) { it.toByte() }

    private fun serverBody(drafts: Boolean, generic: Boolean = false) =
        buildJsonObject {
            put("version", JsonPrimitive("0.9.0"))
            put("registration", JsonPrimitive("open"))
            put("email", JsonPrimitive(true))
            putJsonObject("ai") {
                put("drafts", JsonPrimitive(drafts))
                put("ask", JsonPrimitive(false))
                put("generic", JsonPrimitive(generic))
            }
        }

    private fun myAi(remaining: Long?) =
        buildJsonObject {
            put("access", JsonPrimitive(if (remaining == null) "all" else "taste"))
            put("taste_remaining", remaining?.let { JsonPrimitive(it) } ?: JsonNull)
        }

    /** A full draft: six properties would be five by the time it leaves the API, so this is what a client sees. */
    private fun draftBody() =
        buildJsonObject {
            put("name", JsonPrimitive("Cordless drill"))
            put("description", JsonPrimitive("Blue 18 V drill with a battery"))
            putJsonObject("properties") {
                put("brand", JsonPrimitive("Bosch"))
                put("colour", JsonPrimitive("blue"))
            }
            put("tags", buildJsonArray { add(JsonPrimitive("tool")); add(JsonPrimitive("power")) })
            put("serial", JsonPrimitive("SN-4711"))
            put("barcode", JsonPrimitive("4006381333931"))
            put("confidence", JsonPrimitive(0.82))
            put("from_image", buildJsonArray { add(JsonPrimitive("name")); add(JsonPrimitive("serial")) })
            put("model", JsonPrimitive("claude-sonnet-5"))
            put("generic", JsonPrimitive(false))
        }

    private suspend fun ready(
        sh: TestGraph,
        drafts: Boolean = true,
        generic: Boolean = false,
        remaining: Long? = 3,
    ): DraftViewModel {
        sh.server.respond("GET", "/server", 200, serverBody(drafts, generic))
        sh.server.respond("GET", "/me/ai", 200, myAi(remaining))
        sh.signIn()
        return sh.graph.draftViewModel(parentId = null)
    }

    private fun draftPath(sh: TestGraph) = "/inventories/${sh.active.id}/ai/draft"

    /**
     * The switch is on, so the photograph drafts by itself -- and everything the draft wrote carries the mark.
     * Note `description`: it is NOT in `from_image`, and it is marked all the same. `from_image` is the subset
     * the model read off the picture rather than inferred, and a person correcting a form needs to know every
     * word they did not type, however the model arrived at it.
     * Mutation: mark only the fields named in `from_image` -> `assertTrue(state.descriptionDrafted)` fails.
     */
    @Test
    fun a_photo_drafts_by_itself_and_every_filled_field_is_marked() = runTest {
        val sh = TestGraph(scheduler = testScheduler)
        val vm = ready(sh)
        advanceUntilIdle()
        sh.server.respond("POST", draftPath(sh), 200, draftBody())
        vm.captured(shot)
        advanceUntilIdle()
        val state = vm.state.value
        assertEquals(DraftStage.Editing, state.stage)
        assertEquals("Cordless drill", state.name)
        assertTrue(state.nameDrafted)
        assertEquals("Blue 18 V drill with a battery", state.description)
        assertTrue(state.descriptionDrafted)
        assertFalse(state.drafting)
        assertNull(state.notice)
    }

    /**
     * Properties land in the properties editor, sorted by key so the table does not reshuffle between two
     * drafts, and `serial` joins them as a row of its own -- that is where text about the thing lives.
     * Mutation: drop the `serial` row -> the key list assertion fails.
     */
    @Test
    fun properties_and_the_serial_fill_the_properties_editor_marked() = runTest {
        val sh = TestGraph(scheduler = testScheduler)
        val vm = ready(sh)
        advanceUntilIdle()
        sh.server.respond("POST", draftPath(sh), 200, draftBody())
        vm.captured(shot)
        advanceUntilIdle()
        val rows = vm.state.value.properties
        assertContentEquals(listOf("brand", "colour", "serial"), rows.map { it.key })
        assertContentEquals(listOf("Bosch", "blue", "SN-4711"), rows.map { it.value })
        assertTrue(rows.all { it.drafted }, "every drafted row carries the mark")
    }

    /**
     * Tags are OFFERED and never applied, and the barcode is offered with them. A tag is unique across the
     * whole inventory and shares its namespace with item numbers (API section 9): a guessed one another item
     * already holds is a 409 `tag_taken` that would refuse the whole create, and a tag is how a scan finds
     * this thing later. That is not a guess to make on somebody's behalf.
     * Mutation: assign the suggestions to `tags` as well -> `assertTrue(state.tags.isEmpty())` fails.
     */
    @Test
    fun tags_and_the_barcode_are_offered_and_not_applied() = runTest {
        val sh = TestGraph(scheduler = testScheduler)
        val vm = ready(sh)
        advanceUntilIdle()
        sh.server.respond("POST", draftPath(sh), 200, draftBody())
        vm.captured(shot)
        advanceUntilIdle()
        val state = vm.state.value
        assertTrue(state.tags.isEmpty(), "nothing is a tag until it is tapped")
        assertContentEquals(listOf("tool", "power", "4006381333931"), state.suggestedTags)
        vm.acceptTag("tool")
        assertContentEquals(listOf("tool"), vm.state.value.tags)
        assertContentEquals(listOf("power", "4006381333931"), vm.state.value.suggestedTags)
        vm.dismissTag("power")
        assertContentEquals(listOf("4006381333931"), vm.state.value.suggestedTags)
    }

    /**
     * Editing clears the mark, on the field that was edited and on nothing else. The mark means "a machine
     * wrote this and you have not touched it"; leaving it on a field somebody has retyped would make the one
     * signal on the screen a lie.
     * Mutation: keep `nameDrafted` in `setName` -> `assertFalse(after.nameDrafted)` fails.
     */
    @Test
    fun editing_a_field_clears_that_field_s_mark_and_no_other() = runTest {
        val sh = TestGraph(scheduler = testScheduler)
        val vm = ready(sh)
        advanceUntilIdle()
        sh.server.respond("POST", draftPath(sh), 200, draftBody())
        vm.captured(shot)
        advanceUntilIdle()
        vm.setName("Drill")
        vm.setPropertyValue(0, "Makita")
        val after = vm.state.value
        assertFalse(after.nameDrafted)
        assertTrue(after.descriptionDrafted, "the description was not touched")
        assertFalse(after.properties[0].drafted)
        assertTrue(after.properties[1].drafted, "the second row was not touched")
    }

    /**
     * Every failure: one line, the API's own code beside it, the photograph still there, the form still
     * usable, and the manual action still on offer. This is the "the form opens or stays usable, the photo is
     * always kept" rule, once per failure the API can answer with.
     * Mutation: null `photo` in the `Err` arm -> the `assertContentEquals(shot, ...)` assertion fails for
     * every case.
     */
    @Test
    fun every_failure_is_one_line_and_the_photo_is_kept() = runTest {
        val cases =
            listOf(
                Triple(502, "bad_gateway", AiCopy.FAILED),
                Triple(503, "unavailable", AiCopy.FAILED),
                Triple(429, "rate_limited", AiCopy.FAILED),
            )
        for ((status, code, line) in cases) {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = ready(sh)
            advanceUntilIdle()
            sh.server.fail("POST", draftPath(sh), status, code)
            vm.captured(shot)
            advanceUntilIdle()
            val state = vm.state.value
            assertEquals(line, state.notice, "$status")
            assertEquals(code, state.noticeCode, "$status")
            assertContentEquals(shot, state.photo, "the photo survives a $status")
            assertEquals(DraftStage.Editing, state.stage, "$status")
            assertTrue(state.canDraftNow, "the manual action is still there after a $status")
            sh.close()
        }
    }

    /**
     * The two 403s that are answers rather than faults, and the one that is neither: a viewer's plain 403 is
     * still "No draft this time", because there is nothing for them to do about it on this screen.
     * Mutation: return `AiCopy.FAILED` for `ai_allowance_used` -> the first assertion fails.
     */
    @Test
    fun the_two_ai_403s_say_what_to_do_about_them() = runTest {
        val reasons =
            listOf(
                "ai_allowance_used" to AiCopy.EXHAUSTED,
                "email_unverified" to AiCopy.UNVERIFIED,
            )
        for ((reason, line) in reasons) {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = ready(sh)
            advanceUntilIdle()
            sh.server.fail(
                "POST",
                draftPath(sh),
                403,
                "forbidden",
                details = buildJsonObject { put("reason", JsonPrimitive(reason)) },
            )
            vm.captured(shot)
            advanceUntilIdle()
            assertEquals(line, vm.state.value.notice, reason)
            assertEquals("forbidden", vm.state.value.noticeCode, reason)
            sh.close()
        }
    }

    /**
     * The counter is asked again after EVERY attempt, good or bad: a refused call is the clearest moment to
     * learn the allowance is spent, and a provider failure that consumed tokens still costs an action.
     * Mutation: refresh only in the `Ok` arm -> `assertEquals("1 free AI draft left", ...)` reads 3.
     */
    @Test
    fun the_counter_is_refreshed_after_every_attempt() = runTest {
        val sh = TestGraph(scheduler = testScheduler)
        val vm = ready(sh, remaining = 3)
        advanceUntilIdle()
        assertEquals("3 free AI drafts left", vm.state.value.counter)
        sh.server.fail("POST", draftPath(sh), 502, "bad_gateway")
        sh.server.respond("GET", "/me/ai", 200, myAi(1))
        vm.captured(shot)
        advanceUntilIdle()
        assertEquals("1 free AI draft left", vm.state.value.counter)
        sh.close()
    }

    /**
     * With the switch off nothing is asked at all, and the manual action is what the person reaches for. This
     * is the second half of the switch: on means automatic, off means the button is the only way.
     * Mutation: ignore `autoDraft` in `captured` -> `assertTrue(calls.none { ... })` fails.
     */
    @Test
    fun with_the_switch_off_the_photo_asks_nothing_until_the_action_is_tapped() = runTest {
        val sh = TestGraph(scheduler = testScheduler, aiPreference = AiPreference.InMemory(stored = false))
        val vm = ready(sh)
        advanceUntilIdle()
        sh.server.respond("POST", draftPath(sh), 200, draftBody())
        vm.captured(shot)
        advanceUntilIdle()
        assertTrue(sh.server.calls().none { it.endsWith("/ai/draft") }, "the switch is off")
        assertTrue(vm.state.value.canDraftNow)
        assertEquals("", vm.state.value.name)
        vm.draftNow()
        advanceUntilIdle()
        assertEquals("Cordless drill", vm.state.value.name)
        sh.close()
    }

    /**
     * Nothing is saved unsaid. A draft that landed has written NOTHING: no create, no patch, no tag, no
     * property. Saving is the confirmation, and until it is tapped this screen has only ever read.
     * Mutation: create the item in `apply` -> `assertTrue(calls.none { it.startsWith("POST") && ... })` fails.
     */
    @Test
    fun a_draft_writes_nothing_and_save_writes_once() = runTest {
        val sh = TestGraph(scheduler = testScheduler)
        val vm = ready(sh)
        advanceUntilIdle()
        sh.server.respond("POST", draftPath(sh), 200, draftBody())
        vm.captured(shot)
        advanceUntilIdle()
        val inv = sh.active.id
        assertTrue(
            sh.server.calls().none { it == "POST /inventories/$inv/items" },
            "a draft is not a write: ${sh.server.calls()}",
        )
        vm.acceptTag("tool")
        vm.save()
        advanceUntilIdle()
        val writes = sh.server.requests.filter { it.method == "POST" && it.path == "/inventories/$inv/items" }
        assertEquals(1, writes.size, "one create, carrying everything")
        val body = writes.single().body!!
        assertEquals("Cordless drill", body.jsonObject["name"]!!.jsonPrimitive.content)
        assertTrue(body.jsonObject.containsKey("image"), "the photograph travels with the create")
        assertEquals(
            listOf("tool"),
            body.jsonObject["tags"]!!.jsonArray.map { it.jsonPrimitive.content },
            "only the tag that was tapped",
        )
        assertEquals(
            setOf("brand", "colour", "serial"),
            body.jsonObject["properties"]!!.jsonObject.keys,
        )
        sh.close()
    }

    /**
     * A server with no AI drafts nothing and offers nothing, even here: this screen is unreachable in that
     * case, and if it were reached by a stale back stack it would still be an ordinary new-item form.
     * Mutation: drop `capability.drafts` from `canDraft` -> `assertFalse(state.canDraftNow)` fails.
     */
    @Test
    fun without_the_capability_the_screen_is_a_plain_new_item_form() = runTest {
        val sh = TestGraph(scheduler = testScheduler)
        val vm = ready(sh, drafts = false)
        advanceUntilIdle()
        vm.captured(shot)
        advanceUntilIdle()
        val state = vm.state.value
        assertFalse(state.canDraft)
        assertFalse(state.canDraftNow)
        assertTrue(sh.server.calls().none { it.endsWith("/ai/draft") })
        assertContentEquals(shot, state.photo, "the photograph is still the item's photograph")
        sh.close()
    }
}
```

(The fake compresses nothing: build the view model in `AppGraph.draftViewModel` with the real `compressForUpload`, and let `TestGraph` pass an identity `compress` so `shot` stays byte-identical. Add that seam as the last defaulted parameter of `draftViewModel`.)

- [ ] **Step 2: Run them, see them fail**

Run: `git push -u origin feat/app-draft-from-photo`, then

`w0-build feat/app-draft-from-photo 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.DraftViewModelTest"; echo "EXIT=$?"'`

Expected: compilation fails — `Unresolved reference: draftViewModel`, `Unresolved reference: DraftStage`, `Unresolved reference: DraftViewModel`. `EXIT=1`.

- [ ] **Step 3: Implement**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/vm/DraftViewModel.kt`:

```kotlin
package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.ai.AiCopy
import com.taldro.app.ai.AiRepository
import com.taldro.app.ai.ServerCapabilities
import com.taldro.app.ai.autoDraftEnabled
import com.taldro.app.api.generated.models.AiDraft
import com.taldro.app.api.generated.models.CreateItem
import com.taldro.app.api.generated.models.ImageWrite
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.role
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.Feedback
import com.taldro.app.platform.Haptics
import com.taldro.app.platform.ScannerPreferences
import com.taldro.app.platform.compressForUpload
import com.taldro.app.repo.ItemRepository
import com.taldro.app.scan.CodePayload
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * One row of the draft form's properties table. [drafted] is the mark, and any edit of the row clears it: the
 * mark means "a machine wrote this and you have not touched it", and a mark left on a field somebody has
 * retyped would make the only signal on the screen a lie.
 */
data class DraftProperty(
    val key: String,
    val value: String,
    val drafted: Boolean = false,
)

/** The screen is either taking the photograph or editing what the photograph produced. There is no third state. */
enum class DraftStage { Capturing, Editing }

@Suppress("LongParameterList")
data class DraftUiState(
    val parentId: String?,
    val stage: DraftStage = DraftStage.Capturing,
    /** The compressed JPEG. It is never dropped by anything but **Retake**: see [DraftViewModel.draftNow]. */
    val photo: ByteArray? = null,
    val name: String = "",
    val nameDrafted: Boolean = false,
    val description: String = "",
    val descriptionDrafted: Boolean = false,
    val properties: List<DraftProperty> = emptyList(),
    /** What the person has accepted. Empty until they tap a suggestion; the create sends exactly this. */
    val tags: List<String> = emptyList(),
    /** What the draft proposed and nobody has decided about yet. */
    val suggestedTags: List<String> = emptyList(),
    val canDraft: Boolean = false,
    val autoDraft: Boolean = false,
    val generic: Boolean = false,
    val drafting: Boolean = false,
    /** The one line a failed or refused draft leaves behind; `null` while nothing has gone wrong. */
    val notice: String? = null,
    /** The API `code` beside [notice], so a flow asserts on a code and never on copy (global testTag rule). */
    val noticeCode: String? = null,
    val tasteRemaining: Long? = null,
    val busy: Boolean = false,
    val error: TaldroError? = null,
) {
    val canSave: Boolean get() = photo != null && name.isNotBlank() && !busy

    /**
     * The manual **Draft from photo**: only with a photograph to draft from, never while one is in flight, and
     * never at a counter of exactly zero -- a button whose every press is a 403 is a button that lies.
     */
    val canDraftNow: Boolean get() = canDraft && photo != null && !drafting && tasteRemaining != 0L

    /** Null renders no line: `taste_remaining` null is "no counter applies to you", never "none left". */
    val counter: String? get() = tasteRemaining?.let { AiCopy.counter(it) }
}

sealed interface DraftEvent {
    /** The create landed: the screen pops and the caller opens the item it made. */
    data class Created(
        val itemId: String,
    ) : DraftEvent
}

/**
 * A new item, started from its photograph (spec "Autofill from photo").
 *
 * This is the only screen in the app where a photograph and a new item exist at the same time, and that is
 * what makes the confirmation honest: **Add** is ONE `POST …/items` carrying the name, the description, the
 * properties, the accepted tags AND the photograph, through `CreateItem.image` -- a field the document has
 * always had and no caller in this app has ever used. Until that tap this screen has only ever read. A draft
 * that failed costs the photograph nothing, because the photograph is in this state and travels with the
 * create either way.
 *
 * The parent is the level the person started from -- Home is the top level, a Place is that box -- exactly as
 * **New item** decides it today. Nothing here ever proposes a location, and the API's own prompt forbids the
 * model from trying.
 */
@Suppress("LongParameterList", "TooManyFunctions")
class DraftViewModel(
    parentId: String?,
    private val items: ItemRepository,
    private val ai: AiRepository,
    private val capabilities: ServerCapabilities,
    private val preferences: ScannerPreferences,
    private val active: ActiveInventory,
    private val haptics: Haptics,
    private val compress: suspend (ByteArray, Int, Int) -> ByteArray = { bytes, edge, quality ->
        compressForUpload(bytes, edge, quality)
    },
) : ViewModel() {
    private val mutable = MutableStateFlow(DraftUiState(parentId = parentId))
    val state: StateFlow<DraftUiState> = mutable.asStateFlow()

    private val channel = MutableSharedFlow<DraftEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<DraftEvent> = channel.asSharedFlow()

    init {
        viewModelScope.launch {
            capabilities.refresh()
            val capability = capabilities.ai.value
            mutable.update {
                it.copy(
                    // Editor or above, the same role gate the create panel that opened this screen uses, and
                    // the same one the API enforces: drafting spends the instance's money.
                    canDraft = capability.drafts && active.current.value?.role()?.canEdit == true,
                    autoDraft = autoDraftEnabled(preferences.autoDraftChoice.value, capability),
                    generic = capability.generic,
                )
            }
            refreshAllowance()
        }
    }

    /**
     * The shot, normalised at once -- the rule `PhotoViewModel.captured` established, for the same EXIF reason:
     * a CameraX capture carries its rotation in EXIF and the common decoder ignores it, so a preview that was
     * not normalised showed a sideways picture of what was uploaded upright. Here it buys a second thing: the
     * provider is handed exactly the bytes the item will carry.
     */
    fun captured(bytes: ByteArray?) {
        if (bytes == null) return
        viewModelScope.launch {
            mutable.update { it.copy(busy = true, notice = null, noticeCode = null) }
            val jpeg = runCatching { compress(bytes, MAX_EDGE, QUALITY) }.getOrNull()
            if (jpeg == null) {
                captureFailed(IllegalArgumentException("the capture could not be decoded"))
                return@launch
            }
            mutable.update { it.copy(photo = jpeg, stage = DraftStage.Editing, busy = false) }
            if (mutable.value.autoDraft && mutable.value.canDraftNow) draftNow()
        }
    }

    /** The camera or the picker refused. Nothing was sent, so nothing is retried; the form opens empty. */
    @Suppress("UnusedParameter") // The seam hands the failure over; the screen never shows its text.
    fun captureFailed(failure: Throwable) {
        haptics.play(Feedback.ERROR)
        mutable.update {
            it.copy(
                busy = false,
                stage = DraftStage.Editing,
                notice = PhotoViewModel.MESSAGE_CAPTURE_FAILED,
                noticeCode = PhotoViewModel.ERROR_CODE_CAPTURE,
            )
        }
    }

    /**
     * The manual **Draft from photo**, and what the switch runs by itself. One request, one answer, no write.
     * A second press while one is in flight is inert rather than a second paid call.
     */
    fun draftNow() {
        val photo = mutable.value.photo ?: return
        if (mutable.value.drafting || !mutable.value.canDraft) return
        mutable.update { it.copy(drafting = true, notice = null, noticeCode = null) }
        viewModelScope.launch {
            when (val result = ai.draft(photo)) {
                is ApiResult.Ok -> apply(result.value)
                is ApiResult.Err -> {
                    haptics.play(Feedback.ERROR)
                    mutable.update {
                        it.copy(
                            drafting = false,
                            notice = AiCopy.noticeFor(result.error),
                            noticeCode = result.error.code,
                        )
                    }
                }
            }
            // After EVERY attempt, not only a good one: a refusal is the clearest moment to learn the
            // allowance is spent, and a provider failure that consumed tokens still costs an action.
            refreshAllowance()
        }
    }

    /**
     * What a draft FILLS, and what it only OFFERS.
     *
     * Name, description and properties are filled: they are free text on one item, nobody else's inventory
     * sees them, and a wrong one is a tap to correct. `serial` joins the properties, because that is where
     * text about the thing lives.
     *
     * Tags are offered. A tag is unique across the whole inventory and shares its namespace with item numbers
     * (API section 9), so a guessed tag another live item holds answers 409 `tag_taken` and would refuse the
     * WHOLE create -- and a tag is how a scan finds this thing later, which is not a guess to make on
     * somebody's behalf. `barcode` is offered with them, because a code printed on the thing is exactly what
     * that namespace is for. Each suggestion goes through `CodePayload.normalise` first, so a string the app
     * could never store as a tag is dropped rather than offered and refused on save.
     *
     * Every field the draft filled carries the mark, not only the ones `from_image` names: `from_image` is the
     * subset the model read off the picture rather than inferred, and a person correcting a form needs to know
     * every word they did not type, however the model arrived at it.
     */
    private fun apply(draft: AiDraft) {
        val fromDraft =
            draft.properties
                .map { (key, value) -> DraftProperty(key, value, drafted = true) }
                .sortedBy { it.key }
        val serial = draft.serial?.trim()?.takeIf { it.isNotEmpty() }
        val properties = (fromDraft + listOfNotNull(serial?.let { DraftProperty(SERIAL, it, true) }))
            .distinctBy { it.key }
        val suggested =
            (draft.tags + listOfNotNull(draft.barcode?.trim()?.takeIf { it.isNotEmpty() }))
                .mapNotNull { (CodePayload.normalise(it) as? CodePayload.Result.Tag)?.value }
                .distinct()
        mutable.update { st ->
            st.copy(
                drafting = false,
                name = draft.name.ifBlank { st.name },
                nameDrafted = draft.name.isNotBlank(),
                description = draft.description.ifBlank { st.description },
                descriptionDrafted = draft.description.isNotBlank(),
                properties = properties,
                suggestedTags = suggested.filterNot { it in st.tags },
                notice = null,
                noticeCode = null,
            )
        }
        haptics.play(Feedback.ADDED)
    }

    // --- the form ---

    fun setName(text: String) = mutable.update { it.copy(name = text, nameDrafted = false) }

    fun setDescription(text: String) = mutable.update { it.copy(description = text, descriptionDrafted = false) }

    fun addProperty() = mutable.update { it.copy(properties = it.properties + DraftProperty("", "")) }

    fun setPropertyKey(
        index: Int,
        key: String,
    ) = editRow(index) { it.copy(key = key, drafted = false) }

    fun setPropertyValue(
        index: Int,
        value: String,
    ) = editRow(index) { it.copy(value = value, drafted = false) }

    fun removeProperty(index: Int) =
        mutable.update { st -> st.copy(properties = st.properties.filterIndexed { i, _ -> i != index }) }

    fun acceptTag(tag: String) =
        mutable.update { it.copy(tags = it.tags + tag, suggestedTags = it.suggestedTags - tag) }

    fun dismissTag(tag: String) = mutable.update { it.copy(suggestedTags = it.suggestedTags - tag) }

    fun removeTag(tag: String) = mutable.update { it.copy(tags = it.tags - tag) }

    fun clearError() = mutable.update { it.copy(error = null) }

    /** A new photograph is a new item: everything the old one produced goes, the ambient facts stay. */
    fun retake() =
        mutable.update {
            DraftUiState(
                parentId = it.parentId,
                canDraft = it.canDraft,
                autoDraft = it.autoDraft,
                generic = it.generic,
                tasteRemaining = it.tasteRemaining,
            )
        }

    /**
     * The confirmation. One `POST …/items` with everything on screen, the photograph included. Nothing was
     * written before this tap -- that is what "nothing is saved unsaid" means here -- and `busy` is raised
     * before the launch so two taps in one frame cannot make two items.
     */
    @OptIn(ExperimentalEncodingApi::class)
    fun save() {
        val st = mutable.value
        val photo = st.photo ?: return
        if (!st.canSave) return
        mutable.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val body =
                CreateItem(
                    name = st.name.trim(),
                    description = st.description,
                    image = ImageWrite(base64 = Base64.Default.encode(photo), mime = JPEG),
                    // Absent, never an explicit null: an `auto` inventory then gives the item the next number
                    // from its counter, which is the owner's "every item added gets a number" (API section 9).
                    // A custom number is typed on the item screen afterwards, where that editor already is.
                    number = null,
                    parentId = st.parentId,
                    properties =
                        st.properties
                            .filter { it.key.isNotBlank() }
                            .associate { it.key.trim() to it.value }
                            .ifEmpty { null },
                    tags = st.tags.ifEmpty { null },
                )
            when (val result = items.create(body)) {
                is ApiResult.Ok -> {
                    haptics.play(Feedback.ADDED)
                    mutable.update { it.copy(busy = false) }
                    channel.tryEmit(DraftEvent.Created(result.value.id))
                }
                is ApiResult.Err -> {
                    haptics.play(Feedback.ERROR)
                    mutable.update { it.copy(busy = false, error = result.error) }
                }
            }
        }
    }

    private fun editRow(
        index: Int,
        change: (DraftProperty) -> DraftProperty,
    ) = mutable.update { st ->
        st.copy(properties = st.properties.mapIndexed { i, row -> if (i == index) change(row) else row })
    }

    /**
     * The counter. A failed read leaves the last number alone rather than putting a wrong one on screen: it is
     * decoration beside an action that works without it, and a stale number is less wrong than a zero.
     */
    private suspend fun refreshAllowance() {
        when (val result = ai.allowance()) {
            is ApiResult.Ok -> mutable.update { it.copy(tasteRemaining = result.value.tasteRemaining) }
            is ApiResult.Err -> Unit
        }
    }

    companion object {
        /** The same JPEG the photo screen produces (spec 6.5), because the API takes the same `image` object. */
        const val MAX_EDGE = 2048
        const val QUALITY = 85
        const val SERIAL = "serial"
        private const val JPEG = "image/jpeg"
    }
}
```

In `AppGraph`:

```kotlin
    /**
     * One per `DraftRoute` entry. [compress] is the last parameter and defaulted so `commonTest` can pass an
     * identity function and assert on the bytes it handed in.
     */
    fun draftViewModel(
        parentId: String?,
        compress: suspend (ByteArray, Int, Int) -> ByteArray = { bytes, edge, quality ->
            compressForUpload(bytes, edge, quality)
        },
    ): DraftViewModel =
        DraftViewModel(
            parentId = parentId,
            items = items,
            ai = aiRepo,
            capabilities = capabilities,
            preferences = preferences,
            active = activeInventory,
            haptics = haptics,
            compress = compress,
        )
```

- [ ] **Step 4: Run them, see them pass**

Run: `git push`, then

`w0-build feat/app-draft-from-photo 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.vm.DraftViewModelTest"; echo "EXIT=$?"'` → `EXIT=0`, ten tests green.

- [ ] **Step 5: The mutations**

1. In `apply`, mark only the fields `draft.fromImage` names → `a_photo_drafts_by_itself_and_every_filled_field_is_marked` fails on `assertTrue(state.descriptionDrafted)`.
2. Drop the `serial` row from `apply` → `properties_and_the_serial_fill_the_properties_editor_marked` fails on `assertContentEquals(listOf("brand", "colour", "serial"), rows.map { it.key })`.
3. In `apply`, set `tags = suggested` as well → `tags_and_the_barcode_are_offered_and_not_applied` fails on `assertTrue(state.tags.isEmpty(), "nothing is a tag until it is tapped")`.
4. Keep `nameDrafted` unchanged in `setName` → `editing_a_field_clears_that_field_s_mark_and_no_other` fails on `assertFalse(after.nameDrafted)`.
5. Null `photo` in `draftNow`'s `Err` arm → `every_failure_is_one_line_and_the_photo_is_kept` fails on `assertContentEquals(shot, state.photo, "the photo survives a 502")`.
6. Collapse `noticeFor`'s allowance arm to `AiCopy.FAILED` → `the_two_ai_403s_say_what_to_do_about_them` fails on `assertEquals(line, vm.state.value.notice, reason)` for `ai_allowance_used`.
7. Move `refreshAllowance()` inside the `Ok` arm → `the_counter_is_refreshed_after_every_attempt` fails on `assertEquals("1 free AI draft left", vm.state.value.counter)`.
8. Drop the `mutable.value.autoDraft &&` guard in `captured` → `with_the_switch_off_the_photo_asks_nothing_until_the_action_is_tapped` fails on `assertTrue(sh.server.calls().none { it.endsWith("/ai/draft") }, "the switch is off")`.
9. Call `items.create(...)` at the end of `apply` → `a_draft_writes_nothing_and_save_writes_once` fails on `assertTrue(sh.server.calls().none { it == "POST /inventories/$inv/items" }, ...)`.
10. Drop `capability.drafts &&` from `canDraft` → `without_the_capability_the_screen_is_a_plain_new_item_form` fails on `assertFalse(state.canDraft)`.

- [ ] **Step 6: Commit**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/vm/DraftViewModel.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/vm/DraftViewModelTest.kt
git commit -m "feat(app): the new-item-from-photo form, its marks and its one confirmation"
```

---

## Task 6: `DraftScreen`, the destination, and the way in

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/DraftScreen.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/DraftedMark.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Routes.kt`, `ui/nav/Navigator.kt`, `ui/nav/TaldroNavHost.kt`, `ui/TaldroApp.kt` (`scanContextOf`), `ui/screens/HomeScreen.kt` (the create panel, lines 772–835), `ui/screens/BrowseScreen.kt` (the create panel, lines 694–745), `ui/TestTags.kt`, `app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt` (append), `app/shared/src/commonTest/kotlin/com/taldro/app/ui/nav/ScanContextOfTest.kt` (append)
- Branch: `feat/app-draft-from-photo` (continues Task 5)

**Interfaces:**
- Produces `@Serializable data class DraftRoute(val parentId: String? = null)`.
- Produces `Navigator.openDraft(parentId: String?)`.
- Produces `@Composable fun DraftScreen(vm: DraftViewModel, imageSource: ImageSource, codeScanner: CodeScanner?, onClose: () -> Unit, onCreated: (String) -> Unit, modifier: Modifier = Modifier)`.
- Produces `@Composable fun DraftedMark(modifier: Modifier = Modifier, tag: String)` and `fun Modifier.draftedField(drafted: Boolean): Modifier`.
- Produces `HomeScreen(..., aiDrafts: Boolean = false, onDraftFromPhoto: () -> Unit = {})` and the same two parameters on `BrowseScreen`, threaded from `MainNavHost`.
- Produces the tags `DRAFT_ROOT`, `DRAFT_BACK`, `DRAFT_PREVIEW`, `DRAFT_SHUTTER`, `DRAFT_PICK`, `DRAFT_RETAKE`, `DRAFT_ACTION`, `DRAFT_PROGRESS`, `DRAFT_NAME`, `DRAFT_MARK_NAME`, `DRAFT_DESCRIPTION`, `DRAFT_MARK_DESCRIPTION`, `DRAFT_PROP_ADD`, `DRAFT_SAVE`, `DRAFT_COUNTER`, `DRAFT_GENERIC`, `DRAFT_NOTICE`, `DRAFT_NOTICE_CODE`, `DRAFT_ERROR`, `DRAFT_ERROR_CODE`, `BROWSE_CREATE_PHOTO`, and the builders `draftProp(n)`, `draftPropKey(n)`, `draftPropValue(n)`, `draftPropRemove(n)`, `draftPropMark(n)`, `draftSuggestedTag(n)`.
- Consumes `DraftViewModel`, `AiCopy`, `ServerCapabilities`, `rememberImageSource`, `CameraPreview`, `ProgressHairline`, `ErrorBanner`, `ScreenHeader`, `ThumbBar`, `TagBadge`, `TaldroIcons.Camera`.

- [ ] **Step 1: The failing tests**

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/ui/nav/ScanContextOfTest.kt`:

```kotlin
    /**
     * The draft screen is scan-inert. It has a camera bound for stills, a form full of unsaved input and no
     * item to attach a tag to: a scan arriving there must be dropped with NEUTRAL, exactly as it is on Photo,
     * and the fall-through that makes that true is silent, which is why it is pinned here.
     * Mutation: give `DraftRoute` a branch returning `ScanHost.Scan` -> `assertEquals(ScanHost.Inert, ...)` fails.
     */
    @Test
    fun theDraftDestinationIsScanInert() {
        assertEquals(ScanHost.Inert, scanContextOf(entryFor(DraftRoute(parentId = null))).host)
        assertEquals(ScanHost.Inert, scanContextOf(entryFor(DraftRoute(parentId = "itm_1"))).host)
    }
```

(use whatever `entryFor`/fake-entry helper that file already has for `PhotoRoute`).

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt`:

```kotlin
    /** AI slice 1: the draft destination's own surface, and the way into it from the create panel. */
    @Test
    fun theDraftScreenIsInTheCatalogue() {
        assertEquals("draft.root", Tags.DRAFT_ROOT)
        assertEquals("draft.action", Tags.DRAFT_ACTION)
        assertEquals("draft.progress", Tags.DRAFT_PROGRESS)
        assertEquals("draft.markName", Tags.DRAFT_MARK_NAME)
        assertEquals("draft.notice", Tags.DRAFT_NOTICE)
        assertEquals("draft.noticeCode", Tags.DRAFT_NOTICE_CODE)
        assertEquals("draft.save", Tags.DRAFT_SAVE)
        assertEquals("browse.createPhoto", Tags.BROWSE_CREATE_PHOTO)
        assertEquals("draft.prop.0", Tags.draftProp(0))
        assertEquals("draft.propMark.2", Tags.draftPropMark(2))
        assertTrue(
            Tags.all.containsAll(
                listOf(
                    Tags.DRAFT_ROOT,
                    Tags.DRAFT_BACK,
                    Tags.DRAFT_PREVIEW,
                    Tags.DRAFT_SHUTTER,
                    Tags.DRAFT_PICK,
                    Tags.DRAFT_RETAKE,
                    Tags.DRAFT_ACTION,
                    Tags.DRAFT_PROGRESS,
                    Tags.DRAFT_NAME,
                    Tags.DRAFT_MARK_NAME,
                    Tags.DRAFT_DESCRIPTION,
                    Tags.DRAFT_MARK_DESCRIPTION,
                    Tags.DRAFT_PROP_ADD,
                    Tags.DRAFT_SAVE,
                    Tags.DRAFT_COUNTER,
                    Tags.DRAFT_GENERIC,
                    Tags.DRAFT_NOTICE,
                    Tags.DRAFT_NOTICE_CODE,
                    Tags.DRAFT_ERROR,
                    Tags.DRAFT_ERROR_CODE,
                    Tags.BROWSE_CREATE_PHOTO,
                ),
            ),
        )
    }
```

- [ ] **Step 2: Run them, see them fail**

Run: `git push`, then

`w0-build feat/app-draft-from-photo 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ui.TagsTest" --tests "com.taldro.app.ui.nav.ScanContextOfTest"; echo "EXIT=$?"'`

Expected: compilation fails — `Unresolved reference: DRAFT_ROOT`, `Unresolved reference: DraftRoute`. `EXIT=1`.

- [ ] **Step 3: Implement**

`Routes.kt`:

```kotlin
/**
 * A new item, started from its photograph (AI slice 1). [parentId] is the level the person started from --
 * null is the top level, an id is that box -- exactly as **New item** decides it today. There is no item id
 * here on purpose: nothing exists yet, and nothing will until **Add**.
 */
@Serializable
data class DraftRoute(
    val parentId: String? = null,
)
```

`Navigator.kt`, beside `openPhoto`:

```kotlin
    fun openDraft(parentId: String?) {
        nav.navigate(DraftRoute(parentId))
    }
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/DraftedMark.kt`:

```kotlin
package com.taldro.app.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.taldro.app.ai.AiCopy
import com.taldro.app.ui.theme.extended

/**
 * The word beside a field a draft wrote (spec "Autofill from photo").
 *
 * It is a WORD, in the `unknown` container of the extended palette -- the state colour that is none of ok,
 * pending or danger, because "a machine suggested this" is none of those. State is never carried by colour
 * alone in this app (spec section 10), and a mark that were only a tint would be invisible to a person who
 * cannot see the tint and to every screen reader.
 */
@Composable
fun DraftedMark(
    tag: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.extended.unknownContainer,
        contentColor = MaterialTheme.colorScheme.extended.onUnknownContainer,
        shape = MaterialTheme.shapes.small,
        modifier = modifier.testTag(tag),
    ) {
        Text(
            text = AiCopy.MARK,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = PAD_H_DP.dp, vertical = PAD_V_DP.dp),
        )
    }
}

/**
 * The same fact, said to the accessibility tree ON THE FIELD ITSELF.
 *
 * The visible mark sits beside the field, and a screen reader moving field by field would never read it: it
 * is a sibling node, not part of the field. `stateDescription` puts the word on the field's own semantics, so
 * "Name, drafted" is one announcement and the two channels say the same thing.
 */
fun Modifier.draftedField(drafted: Boolean): Modifier =
    if (drafted) this.semantics { stateDescription = AiCopy.MARK } else this

private const val PAD_H_DP = 6
private const val PAD_V_DP = 2
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/DraftScreen.kt` — the structure, with every node carrying its tag:

```kotlin
/**
 * A new item, started from its photograph (spec "Autofill from photo"). Pure rendering of [DraftUiState];
 * every action is one call on the view model, and the view model is what decides anything.
 *
 * Two stages, in the order a person moves through them. `Capturing` is the camera, reusing the same
 * `CodeScanner` preview and `ImageSource` the photo screen binds -- there is one CameraX session in this app
 * and this screen does not open a second. `Editing` is the form: the picture at the top, then the fields the
 * draft filled, then the properties table, then the tags it merely suggested, and the confirmation in the
 * thumb bar where every primary in this app lives.
 *
 * The progress line and the notice line are both `liveRegion = Polite`, as the tape strip is: they appear
 * without anybody having moved focus, and a line that is never announced is a line a screen reader user has
 * no way to know arrived.
 */
@Composable
fun DraftScreen(
    vm: DraftViewModel,
    imageSource: ImageSource,
    codeScanner: CodeScanner?,
    onClose: () -> Unit,
    onCreated: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val cameraState = codeScanner?.state?.collectAsState()?.value
    val scope = rememberCoroutineScope()

    LaunchedEffect(vm) {
        vm.events.collect { event -> if (event is DraftEvent.Created) onCreated(event.itemId) }
    }
    // The permission is asked for on entry and answered by CameraPreview's launcher, exactly as PhotoScreen
    // does it: the request goes into the scanner's BUFFERED channel and waits for that collector.
    LaunchedEffect(codeScanner, cameraState, state.stage) {
        if (state.stage == DraftStage.Capturing && cameraState == CodeScannerState.PermissionRequired) {
            codeScanner?.requestPermission()
        }
    }

    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .testTag(Tags.DRAFT_ROOT),
    ) {
        ScreenHeader(title = "New item", backTag = Tags.DRAFT_BACK, onBack = onClose)
        when (state.stage) {
            DraftStage.Capturing -> CaptureStage(state, cameraState, codeScanner, imageSource, vm, scope)
            DraftStage.Editing -> EditStage(state, vm, Modifier.weight(1f))
        }
        state.error?.let {
            ErrorBanner(error = it, tag = Tags.DRAFT_ERROR, codeTag = Tags.DRAFT_ERROR_CODE)
        }
        if (state.stage == DraftStage.Editing) {
            ThumbBar {
                if (state.canDraftNow && !state.autoDraft || state.canDraftNow && state.notice != null) {
                    Button(
                        onClick = vm::draftNow,
                        shape = MaterialTheme.shapes.medium,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = SECONDARY_TARGET_DP.dp)
                                .testTag(Tags.DRAFT_ACTION),
                    ) { Text(AiCopy.ACTION) }
                }
                Button(
                    onClick = vm::save,
                    enabled = state.canSave,
                    shape = MaterialTheme.shapes.medium,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = PRIMARY_TARGET_DP.dp)
                            .testTag(Tags.DRAFT_SAVE),
                ) { Text("Add") }
            }
        }
    }
}
```

`EditStage` composes, in order:

- the picture — `Image(bitmap = remember(photo) { photo.decodeToImageBitmap() }, contentDescription = null, modifier = Modifier.testTag(Tags.DRAFT_PREVIEW))` — and beside it a **Retake** `TextButton` tagged `Tags.DRAFT_RETAKE`;
- `ProgressHairline(visible = state.drafting)` and, when `state.drafting`, `Text(AiCopy.PROGRESS, Modifier.testTag(Tags.DRAFT_PROGRESS).semantics { liveRegion = LiveRegionMode.Polite })`;
- `state.notice?.let { Text(it, Modifier.testTag(Tags.DRAFT_NOTICE).semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error) }` with `Text(state.noticeCode.orEmpty(), Modifier.testTag(Tags.DRAFT_NOTICE_CODE), style = MaterialTheme.typography.bodySmall)`;
- `state.counter?.let { Text(it, Modifier.testTag(Tags.DRAFT_COUNTER), …) }` and, when `state.generic`, `Text(AiCopy.GENERIC_MODEL, Modifier.testTag(Tags.DRAFT_GENERIC), …)`;
- the **Name** `OutlinedTextField` — `Modifier.fillMaxWidth().draftedField(state.nameDrafted).testTag(Tags.DRAFT_NAME)` — with `if (state.nameDrafted) DraftedMark(Tags.DRAFT_MARK_NAME)` beside its label row;
- the **Description** field, the same pair with `Tags.DRAFT_DESCRIPTION` / `Tags.DRAFT_MARK_DESCRIPTION`;
- the properties table: one row per `state.properties` index `n` with `Tags.draftProp(n)`, `draftPropKey(n)`, `draftPropValue(n)`, `draftPropRemove(n)` and `if (row.drafted) DraftedMark(Tags.draftPropMark(n))`, then `Tags.DRAFT_PROP_ADD`;
- the accepted tags as `TagBadges(state.tags)`, then the suggestions as `OutlinedButton`s, one per index `n` tagged `Tags.draftSuggestedTag(n)`, each labelled with the tag itself and `contentDescription = "Add the tag ${tag}"`, calling `vm.acceptTag(tag)`.

`CaptureStage` composes `CameraPreview(codeScanner, Modifier.fillMaxSize().testTag(Tags.DRAFT_PREVIEW))` with **Gallery** (`Tags.DRAFT_PICK`, `imageSource.pick()`) and **Take photo** (`Tags.DRAFT_SHUTTER`, `imageSource.capture()`), both routed through the same `take {}` wrapper `PhotoScreen` uses so a cancel is `captured(null)` and a throw is `captureFailed`.

`TaldroNavHost`, after the `PhotoRoute` destination:

```kotlin
            composable<DraftRoute> { entry ->
                val route = entry.toRoute<DraftRoute>()
                val vm = viewModel(key = "draft:${route.parentId}") { graph.draftViewModel(route.parentId) }
                DraftScreen(
                    vm = vm,
                    imageSource = rememberImageSource(),
                    codeScanner = graph.codeScanner,
                    onClose = { navigator.back() },
                    // Back first, then the item: the draft entry must not stay under the item it made, or Back
                    // from the item would return to a camera with a photograph of something already created.
                    onCreated = { id ->
                        navigator.back()
                        navigator.pushItem(id)
                    },
                )
            }
```

and at the top of `MainNavHost`, beside the other hoisted state:

```kotlin
    // One anonymous `GET /server` per signed-in session. This host is composed only once `session.current` is
    // non-null (`TaldroApp`), so "a boot with no session asks nothing" still holds.
    val ai by graph.capabilities.ai.collectAsStateWithLifecycle()
    LaunchedEffect(graph) { graph.capabilities.refresh() }
```

threaded into `ScanScreen(..., aiDrafts = ai.drafts, onDraftFromPhoto = { navigator.openDraft(null) })` and `BrowseScreen(..., aiDrafts = ai.drafts, onDraftFromPhoto = { navigator.openDraft(route.parentId) })`.

In both create panels, a third child of the Name/Number `Row`, composed only when `aiDrafts`:

```kotlin
                    // A photograph is the third way to start an item, beside a name and a number, so it is the
                    // third control on the same line rather than a fourth stacked one: `ThumbBar` caps at 45 %
                    // of the screen and this panel already stacks Cancel, this row and the 56 dp primary -- a
                    // full-width fourth pushed **Add** off the bottom edge the last time one was added here.
                    // Icon-only, with the fixed copy as its accessible name, so the words and the action agree.
                    if (aiDrafts) {
                        IconButton(
                            onClick = onDraftFromPhoto,
                            modifier =
                                Modifier
                                    .size(SECONDARY_TARGET_DP.dp)
                                    .testTag(Tags.BROWSE_CREATE_PHOTO),
                        ) { Icon(TaldroIcons.Camera, contentDescription = AiCopy.ACTION) }
                    }
```

Add every tag constant and builder to `Tags` with a KDoc each, and append the constants to `Tags.all`.

- [ ] **Step 4: Run them, see them pass**

Run: `git push`, then

`w0-build feat/app-draft-from-photo 'cd app && ./gradlew --no-daemon :shared:testDebugUnitTest --tests "com.taldro.app.ui.*" --tests "com.taldro.app.vm.*" && ./gradlew --no-daemon ktlintCheck detekt :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 5: The mutations**

1. Give `scanContextOf` a `DraftRoute` branch returning `ScanHost.Scan` → `theDraftDestinationIsScanInert` fails on `assertEquals(ScanHost.Inert, scanContextOf(entryFor(DraftRoute(parentId = null))).host)`.
2. Remove `Tags.DRAFT_ROOT` from `Tags.all` → `theDraftScreenIsInTheCatalogue` fails on `assertTrue(Tags.all.containsAll(listOf(Tags.DRAFT_ROOT, …)))`.
3. Rename `DRAFT_MARK_NAME` to `"draft.mark.name"` → `everyConstantFollowsTheConvention` fails on `assertTrue(convention.matches(tag), "testTag 'draft.mark.name' breaks the convention")`.

- [ ] **Step 6: Commit**

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/DraftScreen.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/DraftedMark.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Routes.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Navigator.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/TaldroApp.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/HomeScreen.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/BrowseScreen.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/ui/nav/ScanContextOfTest.kt
git commit -m "feat(app): the draft-from-photo destination and the way into it"
```

---

## Task 7: Compose UI tests, and the screenshots light and dark

**Files:**
- Create: `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/DraftFormTest.kt`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/SettingsAiBlockTest.kt`, `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AiScreenshotTest.kt`, `docs/brand/screenshots/android-draft-light.png`, `android-draft-dark.png`, `android-settings-ai-light.png`, `android-settings-ai-dark.png`
- Modify: `docs/brand/validation.md`
- Branch: `feat/app-draft-from-photo` (continues Task 6) — **closes PR 2**

**Interfaces:**
- Consumes `DraftScreen`'s `EditStage` and `SettingsScreen`'s `AiBlock`. Both are private today; give each an `internal` seam the tests compose directly — `internal fun DraftForm(state: DraftUiState, actions: DraftFormActions)` and `internal fun SettingsAiBlock(state: SettingsUiState, onAutoDraft: (Boolean) -> Unit)` — the same pattern `ItemActionRowTest` uses against `ItemActionRow`.
- Produces `DraftFormActions` — a small data class of the eight lambdas the form needs, so a test composes the form without a view model.

- [ ] **Step 1: The failing tests**

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/DraftFormTest.kt`:

```kotlin
package com.taldro.app.android

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.ai.AiCopy
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.DraftForm
import com.taldro.app.ui.screens.DraftFormActions
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.DraftProperty
import com.taldro.app.vm.DraftStage
import com.taldro.app.vm.DraftUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The draft form as a person and a screen reader meet it.
 *
 * The state assertions live in `DraftViewModelTest`; what cannot be asserted there is whether the mark is on
 * the SCREEN and in the SEMANTICS TREE. A mark that were only a tint would pass every unit test in this
 * repository and be invisible to half the people using the app.
 */
@RunWith(AndroidJUnit4::class)
class DraftFormTest {
    @get:Rule
    val compose = createComposeRule()

    private fun drafted() =
        DraftUiState(
            parentId = null,
            stage = DraftStage.Editing,
            photo = ByteArray(8),
            name = "Cordless drill",
            nameDrafted = true,
            description = "Blue 18 V drill",
            descriptionDrafted = true,
            properties = listOf(DraftProperty("brand", "Bosch", drafted = true), DraftProperty("note", "mine")),
            suggestedTags = listOf("tool"),
            canDraft = true,
            tasteRemaining = 3,
        )

    private fun show(
        state: DraftUiState,
        dark: Boolean = false,
    ) {
        compose.setContent { TaldroTheme(darkTheme = dark) { DraftForm(state, DraftFormActions()) } }
    }

    private fun stateDescriptionOf(tag: String): String? =
        compose
            .onNodeWithTag(tag)
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.StateDescription)

    /**
     * The mark is a WORD, beside the field, and the same word is on the field's own semantics -- a sibling
     * node is never read by a screen reader moving field by field.
     * MUTATION: drop `.draftedField(state.nameDrafted)` from the name field -> `assertEquals("drafted", ...)`
     * reads null.
     */
    @Test
    fun aDraftedFieldSaysSoInWordsAndInSemantics() {
        show(drafted())
        compose.onNodeWithTag(Tags.DRAFT_MARK_NAME).assertIsDisplayed()
        compose.onNodeWithText(AiCopy.MARK, useUnmergedTree = true).assertIsDisplayed()
        assertEquals("drafted", stateDescriptionOf(Tags.DRAFT_NAME))
        assertEquals("drafted", stateDescriptionOf(Tags.DRAFT_DESCRIPTION))
        compose.onNodeWithTag(Tags.draftPropMark(0)).assertIsDisplayed()
    }

    /**
     * A field nobody drafted carries no mark and no state -- the mark has to mean something, and a mark on
     * every field would mean nothing.
     * MUTATION: compose `DraftedMark` unconditionally -> `assertDoesNotExist` on `draftPropMark(1)` fails.
     */
    @Test
    fun anUntouchedFieldCarriesNoMark() {
        show(drafted().copy(nameDrafted = false))
        compose.onNodeWithTag(Tags.DRAFT_MARK_NAME).assertDoesNotExist()
        compose.onNodeWithTag(Tags.draftPropMark(1)).assertDoesNotExist()
        assertNull(stateDescriptionOf(Tags.DRAFT_NAME))
    }

    /** The progress line is the exact sentence, and it is announced rather than merely drawn. */
    @Test
    fun theProgressLineIsTheSpecSSentence() {
        show(drafted().copy(drafting = true))
        compose.onNodeWithTag(Tags.DRAFT_PROGRESS).assertIsDisplayed()
        compose.onNodeWithText("Drafting from the photo…").assertIsDisplayed()
    }

    /**
     * A failure leaves the picture, the line, its code and the way to try again -- all four, on one screen.
     * MUTATION: compose the preview only while `!drafting && notice == null` -> the preview assertion fails.
     */
    @Test
    fun aFailureKeepsThePhotographAndOffersTheActionAgain() {
        show(drafted().copy(name = "", nameDrafted = false, notice = AiCopy.FAILED, noticeCode = "bad_gateway"))
        compose.onNodeWithTag(Tags.DRAFT_PREVIEW).assertIsDisplayed()
        compose.onNodeWithText("No draft this time").assertIsDisplayed()
        compose.onNodeWithTag(Tags.DRAFT_NOTICE_CODE).assertIsDisplayed()
        compose.onNodeWithTag(Tags.DRAFT_ACTION).assertIsDisplayed()
    }

    /** The counter sits where the action is, in the singular when there is one left. */
    @Test
    fun theCounterSitsBesideTheAction() {
        show(drafted().copy(tasteRemaining = 1))
        compose.onNodeWithTag(Tags.DRAFT_COUNTER).assertIsDisplayed()
        compose.onNodeWithText("1 free AI draft left").assertIsDisplayed()
    }

    /** Dark is the same screen, not a second one: the marks and the lines are all still there. */
    @Test
    fun theFormReadsTheSameInTheDark() {
        show(drafted().copy(drafting = false, generic = true), dark = true)
        compose.onNodeWithTag(Tags.DRAFT_MARK_NAME).assertIsDisplayed()
        compose.onNodeWithTag(Tags.DRAFT_GENERIC).assertIsDisplayed()
        compose.onNodeWithText("generic model").assertIsDisplayed()
    }
}
```

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/SettingsAiBlockTest.kt`:

```kotlin
package com.taldro.app.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.SettingsAiBlock
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.SettingsUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Settings block: the switch, the counter, the paragraph, and the tap that reaches the view model. */
@RunWith(AndroidJUnit4::class)
class SettingsAiBlockTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(
        state: SettingsUiState,
        dark: Boolean = false,
        onAutoDraft: (Boolean) -> Unit = {},
    ) {
        compose.setContent { TaldroTheme(darkTheme = dark) { SettingsAiBlock(state, onAutoDraft) } }
    }

    private fun withAi(generic: Boolean = false) =
        SettingsUiState(aiDrafts = true, aiGeneric = generic, autoDraft = true, tasteRemaining = 12)

    @Test
    fun theBlockSaysTheSpecSWordsAndNamesAnthropic() {
        show(withAi())
       compose.onNodeWithText("Draft items from photos automatically").assertIsDisplayed()
        compose.onNodeWithTag(Tags.SETTINGS_AI_AUTODRAFT).assertIsOn()
        compose.onNodeWithText("12 free AI drafts left").assertIsDisplayed()
        compose
            .onNodeWithText(
                "Photos and questions are sent to the configured AI provider to draft items and answer " +
                    "questions. Nothing is stored there. Provider: Anthropic.",
            ).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SETTINGS_AI_GENERIC).assertDoesNotExist()
    }

    /**
     * A generic provider says so twice: once as the label beside AI results, once in the paragraph that names
     * where the photographs go. "Anthropic" on somebody's own Ollama is a false statement about their data.
     * MUTATION: pass `generic = false` into `AiCopy.privacy` -> the `your own endpoint` assertion fails.
     */
    @Test
    fun aGenericProviderIsNamedAsOne() {
        show(withAi(generic = true))
        compose.onNodeWithTag(Tags.SETTINGS_AI_GENERIC).assertIsDisplayed()
        compose.onNodeWithText("generic model").assertIsDisplayed()
        compose
            .onNodeWithText(
                "Photos and questions are sent to the configured AI provider to draft items and answer " +
                    "questions. Nothing is stored there. Provider: your own endpoint.",
            ).assertIsDisplayed()
    }

    /** `taste_remaining: null` renders no line at all, and certainly not a zero. */
    @Test
    fun anUnlimitedAccountSeesNoCounter() {
        show(withAi().copy(tasteRemaining = null))
        compose.onNodeWithTag(Tags.SETTINGS_AI_COUNTER).assertDoesNotExist()
        compose.onNodeWithTag(Tags.SETTINGS_AI_AUTODRAFT).assertIsDisplayed()
    }

    /** The switch off is the switch off, and the tap carries the new position outward. */
    @Test
    fun theSwitchReportsItsTap() {
        var taken: Boolean? = null
        show(withAi().copy(autoDraft = false), onAutoDraft = { taken = it })
        compose.onNodeWithTag(Tags.SETTINGS_AI_AUTODRAFT).assertIsOff()
        compose.onNodeWithTag(Tags.SETTINGS_AI_AUTODRAFT).performClick()
        compose.waitForIdle()
        assertEquals(true, taken)
    }

    @Test
    fun theBlockReadsTheSameInTheDark() {
        show(withAi(generic = true), dark = true)
        compose.onNodeWithTag(Tags.SETTINGS_AI_AUTODRAFT).assertIsOn()
        compose.onNodeWithTag(Tags.SETTINGS_AI_PRIVACY).assertIsDisplayed()
    }
}
```

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AiScreenshotTest.kt`, following `BrandMarkTest`'s `save()` exactly:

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
import com.taldro.app.ui.screens.DraftForm
import com.taldro.app.ui.screens.DraftFormActions
import com.taldro.app.ui.screens.SettingsAiBlock
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.DraftProperty
import com.taldro.app.vm.DraftStage
import com.taldro.app.vm.DraftUiState
import com.taldro.app.vm.SettingsUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Light and dark captures of every surface this slice adds, written the way `BrandMarkTest` writes its own --
 * into the debug app's `files/brand-screenshots`, pulled with adb, committed under `docs/brand/screenshots/`
 * and recorded in `docs/brand/validation.md`.
 *
 * It asserts nothing. It is a capture, and the assertions about these two surfaces are in `DraftFormTest` and
 * `SettingsAiBlockTest`; a screenshot test that also asserted would fail for two unrelated reasons at once.
 */
@RunWith(AndroidJUnit4::class)
class AiScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun the_draft_form_in_both_themes() {
        val dark = mutableStateOf(false)
        compose.setContent {
            TaldroTheme(darkTheme = dark.value) {
                DraftForm(
                    DraftUiState(
                        parentId = null,
                        stage = DraftStage.Editing,
                        photo = ByteArray(8),
                        name = "Cordless drill",
                        nameDrafted = true,
                        description = "Blue 18 V drill with one battery and a charger",
                        descriptionDrafted = true,
                        properties =
                            listOf(
                                DraftProperty("brand", "Bosch", drafted = true),
                                DraftProperty("colour", "blue", drafted = true),
                                DraftProperty("serial", "SN-4711", drafted = true),
                            ),
                        suggestedTags = listOf("tool", "power", "4006381333931"),
                        canDraft = true,
                        tasteRemaining = 12,
                    ),
                    DraftFormActions(),
                )
            }
        }
        save("android-draft-light")
        compose.runOnIdle { dark.value = true }
        save("android-draft-dark")
    }

    @Test
    fun the_settings_ai_block_in_both_themes() {
        val dark = mutableStateOf(false)
        compose.setContent {
            TaldroTheme(darkTheme = dark.value) {
                SettingsAiBlock(
                    SettingsUiState(aiDrafts = true, aiGeneric = false, autoDraft = true, tasteRemaining = 12),
                ) {}
            }
        }
        save("android-settings-ai-light")
        compose.runOnIdle { dark.value = true }
        save("android-settings-ai-dark")
    }

    private fun save(name: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.filesDir, "brand-screenshots").apply { mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
```

- [ ] **Step 2: Run them, see them fail**

Run: `git push`, then

`w0-build feat/app-draft-from-photo 'cd app && ./gradlew --no-daemon :androidApp:compileDebugAndroidTestKotlin; echo "EXIT=$?"'`

Expected: compilation fails — `Unresolved reference: DraftForm`, `Unresolved reference: DraftFormActions`, `Unresolved reference: SettingsAiBlock`. `EXIT=1`. (Compiling the instrumented source set needs no emulator and is the fastest way to see this red.)

- [ ] **Step 3: Implement the two seams**

In `DraftScreen.kt`, lift the form out of the private `EditStage` into an `internal` composable with its callbacks in one value, the same shape `ItemActionRow` has for `ItemActionRowTest`:

```kotlin
/**
 * Every callback the form needs, in one value.
 *
 * A data class of lambdas rather than eleven parameters, because the only caller that passes real ones is
 * [DraftScreen] and the only callers that pass none are the instrumented tests -- and eleven defaulted
 * function parameters on a `@Composable` is a signature nobody can read and detekt would refuse.
 */
data class DraftFormActions(
    val onName: (String) -> Unit = {},
    val onDescription: (String) -> Unit = {},
    val onPropertyKey: (Int, String) -> Unit = { _, _ -> },
    val onPropertyValue: (Int, String) -> Unit = { _, _ -> },
    val onPropertyRemove: (Int) -> Unit = {},
    val onPropertyAdd: () -> Unit = {},
    val onAcceptTag: (String) -> Unit = {},
    val onRemoveTag: (String) -> Unit = {},
    val onRetake: () -> Unit = {},
    val onDraftNow: () -> Unit = {},
)

/** The editing half of [DraftScreen], composable on its own so the instrumented tests can hold it still. */
@Composable
internal fun DraftForm(
    state: DraftUiState,
    actions: DraftFormActions,
    modifier: Modifier = Modifier,
) { /* the body Task 6 described, verbatim */ }
```

`DraftScreen`'s `Editing` branch becomes `DraftForm(state, remember(vm) { DraftFormActions(vm::setName, vm::setDescription, vm::setPropertyKey, vm::setPropertyValue, vm::removeProperty, vm::addProperty, vm::acceptTag, vm::removeTag, vm::retake, vm::draftNow) }, Modifier.weight(1f))`.

In `SettingsScreen.kt`, rename the private `AiBlock` to `internal fun SettingsAiBlock(state: SettingsUiState, onAutoDraft: (Boolean) -> Unit)` and have the group call `SettingsAiBlock(state, vm::setAutoDraft)`. `SwitchRow` stays private; `SettingsAiBlock` is the only thing the test reaches.

- [ ] **Step 4: Run them, see them pass**

Run: `git push`, then

`w0-build feat/app-draft-from-photo 'app/e2e/run.sh --flows 01; echo "EXIT=$?"'`

Expected: `EXIT=0`. `run.sh` takes the emulator lock itself, boots the AVD, installs and runs the whole instrumented suite as its step 2 — `DraftFormTest` (6), `SettingsAiBlockTest` (5) and `AiScreenshotTest` (2) among it — then flow 01. Flow 01 is the cheapest existing flow and is here only so the run has something to do after step 2; nothing in this task depends on it.

- [ ] **Step 5: The mutations**

1. Drop `.draftedField(state.nameDrafted)` from the name field → `aDraftedFieldSaysSoInWordsAndInSemantics` fails on `assertEquals("drafted", stateDescriptionOf(Tags.DRAFT_NAME))`.
2. Compose `DraftedMark(Tags.draftPropMark(n))` for every row instead of `if (row.drafted)` → `anUntouchedFieldCarriesNoMark` fails on `compose.onNodeWithTag(Tags.draftPropMark(1)).assertDoesNotExist()`.
3. Compose the preview only while `!state.drafting && state.notice == null` → `aFailureKeepsThePhotographAndOffersTheActionAgain` fails on `compose.onNodeWithTag(Tags.DRAFT_PREVIEW).assertIsDisplayed()`.
4. Pass `generic = false` into `AiCopy.privacy` inside `SettingsAiBlock` → `aGenericProviderIsNamedAsOne` fails on the `assertIsDisplayed` of the text ending `Provider: your own endpoint.`.

- [ ] **Step 6: Pull the four screenshots back**

The emulator is still up from Step 4. Print them as base64, four named files and nothing else — no tree ever comes back from the build host:

```
w0-build feat/app-draft-from-photo 'for n in draft-light draft-dark settings-ai-light settings-ai-dark; do echo "==== android-$n"; "$ANDROID_HOME"/platform-tools/adb -s emulator-5554 exec-out run-as com.taldro.app.debug cat files/brand-screenshots/android-$n.png | base64 -w0; echo; done; echo "EXIT=$?"'
```

Locally, decode each block into exactly `docs/brand/screenshots/android-draft-light.png`, `android-draft-dark.png`, `android-settings-ai-light.png`, `android-settings-ai-dark.png`. Open all four and check by eye: the mark is legible in both themes, the privacy paragraph is not clipped, the counter is on screen.

- [ ] **Step 7: Record them**

In `docs/brand/validation.md`, extend the `screenshots/` paragraph so it describes what is now in the directory:

```
`screenshots/` contains the Android mark and label screens, the Android AI surfaces — the draft-from-photo
form with its "drafted" marks and the Settings AI block — plus the web header and label screens, in light and
dark themes. Web captures use fixture responses against the production bundle; Android captures come from
`BrandMarkTest` and `AiScreenshotTest` on the emulator, written to the debug app's `files/brand-screenshots`
directory and pulled with adb. They do not require production accounts or data, and the AI captures call no
provider: the form is composed from a fixed `DraftUiState`.
```

and add to the run list: `Android emulator: both brand rendering tests, both PDF QR decoding tests, and the AI surfaces (DraftFormTest, SettingsAiBlockTest, AiScreenshotTest) passed.`

- [ ] **Step 8: Gate, commit and open PR 2**

Run: `git push`, then

`w0-build feat/app-draft-from-photo 'cd app && ./gradlew --no-daemon ktlintCheck detekt :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64 && cd .. && mise run app:check && mise run app:client:check; echo "EXIT=$?"'` → `EXIT=0`.

```bash
git add app/androidApp/src/androidTest/kotlin/com/taldro/app/android/DraftFormTest.kt \
        app/androidApp/src/androidTest/kotlin/com/taldro/app/android/SettingsAiBlockTest.kt \
        app/androidApp/src/androidTest/kotlin/com/taldro/app/android/AiScreenshotTest.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/DraftScreen.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt \
        docs/brand/screenshots/android-draft-light.png \
        docs/brand/screenshots/android-draft-dark.png \
        docs/brand/screenshots/android-settings-ai-light.png \
        docs/brand/screenshots/android-settings-ai-dark.png \
        docs/brand/validation.md
git commit -m "test(app): the draft form and the AI settings block, light and dark"
git push
gh pr create --title "feat(app): draft an item from its photo" --fill
gh pr diff <n> --name-only     # only app/ and docs/ paths, no generated/ file
gh pr checks <url> --watch --fail-fast
gh pr merge --squash
```

PR body: the three commits; the mutations run (Task 5 step 5 items 1–10, Task 6 step 5 items 1–3, Task 7 step 5 items 1–4); which flows get the draft and which do not, with the reasons from the table at the top of this plan; that tags are offered and never applied, and why, against the tag namespace; that `mise run app:client:check` is green and no generated file is in the diff; that the Apple targets compile and no iOS work was done.

---

## Task 8: The Maestro flow `22-photo-draft.yaml`

**Files:**
- Create: `app/e2e/flows/22-photo-draft.yaml`, `app/e2e/flows/subflows/sign-in-owner.yaml`
- Modify: `app/e2e/seed.sh` (the header comment, the environment list, `pass1`), `app/e2e/run.sh` (the `usage` heredoc), `app/e2e/lib.ios.sh` (line 8–12 comment, `IOS_SKIP_FLOWS`)
- Branch: `test/app-photo-draft-e2e` — **PR 3**, cut from `main` after PR 2 merged

**Interfaces:**
- Consumes `TALDRO_E2E_OWNER_EMAIL` and `TALDRO_E2E_OWNER_PASSWORD` from `.env.e2e` (gitignored; Bitwarden: "taldro staging seed owner").
- Produces `E2E_OWNER_EMAIL` and `E2E_OWNER_PASSWORD` in `app/e2e/out/<RUN_ID>/env.pass1`, which `run.sh`'s `run_maestro` turns into `-e` flags.
- Produces `subflows/sign-in-owner.yaml`, the owner's counterpart of `subflows/sign-in.yaml`.
- Consumes the tags `browse.create`, `browse.createPhoto`, `draft.root`, `draft.shutter`, `draft.markName`, `draft.preview`, `draft.save`, `item.root`, `item.image`.

**Why the owner and not the throwaway user:** `seed.sh pass1` registers `e2e-<RUN_ID>-a@taldro.test` through an invite, and on staging that account is **unverified** — mail is configured there and nothing clicks the link. Under `TALDRO_AI_ACCESS=taste` an unverified account is `403 forbidden` with `details.reason = "email_unverified"`, so the flow would assert on the refusal copy rather than on a draft. The staging seed owner is in `TALDRO_AI_UNLIMITED_EMAILS`, is exempt from both the lifetime allowance and the instance-wide daily cap, and already owns every `e2e-<RUN_ID>` inventory `seed.sh` creates — so it can sign in and pick `E2E_INVENTORY_ID` with no extra seeding at all.

**What the flow asserts, and what it must never assert:** the target is **staging with the real provider**. A draft costs about one cent per run and its words are a model's words, different every time. The flow therefore asserts **structure only**: that `draft.markName` exists — which is composed only when a non-empty name came back from the draft, so its presence *is* the assertion that a name arrived — that the photograph is still on screen, and that **Add** makes an item that carries the photograph. It never asserts a name, a description, a property or a tag.

- [ ] **Step 1: The failing flow**

Create `app/e2e/flows/subflows/sign-in-owner.yaml`:

```yaml
appId: ${APP_ID}
---
# The STAGING OWNER, not the throwaway user `subflows/sign-in.yaml` uses. Only flow 22 needs this, and it
# needs it for one reason: the owner's address is in `TALDRO_AI_UNLIMITED_EMAILS`, so it is exempt from the
# lifetime taste allowance and from the instance-wide daily cap. The throwaway user is registered by
# `seed.sh` and never verifies its address, and a `taste` instance answers an unverified account
# `403 forbidden` with `details.reason = "email_unverified"` -- which is a refusal this flow would then be
# asserting instead of a draft.
#
# The owner owns every `e2e-<RUN_ID>` inventory (seed.sh creates them with SEED_TOKEN), so the picker below
# needs no extra seeding. It DOES need a scroll: the owner has accumulated inventories and the seeded one is
# rarely the first row, which the throwaway user's two-row picker never has to deal with.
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
- inputText: ${E2E_OWNER_EMAIL}
- tapOn:
    id: "signin.password"
- inputText: ${E2E_OWNER_PASSWORD}
- hideKeyboard
- tapOn:
    id: "signin.submit"
# Two round trips before the picker, as `subflows/sign-in.yaml` explains at length: `Session.signIn` publishes
# the session and only then calls `refreshInventories()`, and `mustPickInventory` is raised when that answer
# lands. 40 s covers both plus one hierarchy dump on this AVD.
- extendedWaitUntil:
    visible:
      id: "inventories.root"
    timeout: 40000
- scrollUntilVisible:
    element:
      id: "inventories.row.${E2E_INVENTORY_ID}"
    direction: DOWN
    timeout: 20000
- tapOn:
    id: "inventories.row.${E2E_INVENTORY_ID}"
- extendedWaitUntil:
    visible:
      id: "scan.root"
    timeout: 15000
- assertVisible:
    id: "scan.state"
    text: "Idle"
```

Create `app/e2e/flows/22-photo-draft.yaml`:

```yaml
appId: ${APP_ID}
# Android only (IOS_SKIP_FLOWS in app/e2e/lib.ios.sh): an iOS simulator has no camera at all, so the capture
# this whole flow is about cannot happen there. The same surface is verified on a device before a TestFlight
# build.
#
# THIS FLOW CALLS A REAL AI PROVIDER. The target is staging, the provider is the configured one, and a run
# costs about one cent. It signs in as the STAGING OWNER, whose address is in TALDRO_AI_UNLIMITED_EMAILS and
# is therefore exempt from the taste allowance and from the instance-wide daily cap -- see
# subflows/sign-in-owner.yaml for why the throwaway user cannot be used.
#
# IT ASSERTS STRUCTURE AND NEVER WORDING. A draft's name is a model's words and is different on every run;
# asserting one would make this flow fail for a reason that is not a defect. What it asserts instead:
#   - `draft.markName` exists -- that node is composed only when a NON-EMPTY name came back from the draft
#     (`DraftUiState.nameDrafted` is `draft.name.isNotBlank()`), so its presence IS the assertion that a name
#     arrived and that it carries the mark;
#   - `draft.preview` is still on screen -- the photograph is kept whatever the provider did;
#   - **Add** makes an item and that item carries the photograph -- one POST, the text and the picture.
env:
  FORCE_NO_INDEX: "false"
---
- runFlow: subflows/sign-in-owner.yaml
# The way in: **New item** opens the create panel, and the camera control inside it is composed only when
# `GET /server` said `ai.drafts` is true. If this tap fails, staging has no AI configured -- which is the
# other thing this flow is a gate for.
- tapOn:
    id: "browse.create"
- extendedWaitUntil:
    visible:
      id: "browse.createPhoto"
    timeout: 10000
- tapOn:
    id: "browse.createPhoto"
# Wait for the create panel's control to be GONE rather than for the draft screen to be visible: the draft
# screen asks for the camera permission the moment it opens, and while the system dialog is up the top window
# is the permission controller's, so `draft.root` is not in the hierarchy Maestro sees. This is the ordering
# flow 05 arrived at the hard way (05-photo.yaml).
- extendedWaitUntil:
    notVisible:
      id: "browse.createPhoto"
    timeout: 10000
# The one system control the flows touch (spec 9.4): the camera permission dialog's allow button.
- runFlow:
    when:
      visible:
        id: "com.android.permissioncontroller:id/permission_allow_foreground_only_button"
    commands:
      - tapOn:
          id: "com.android.permissioncontroller:id/permission_allow_foreground_only_button"
- runFlow:
    when:
      visible:
        id: "com.android.permissioncontroller:id/permission_allow_button"
    commands:
      - tapOn:
          id: "com.android.permissioncontroller:id/permission_allow_button"
- extendedWaitUntil:
    visible:
      id: "draft.root"
    timeout: 10000
- extendedWaitUntil:
    visible:
      id: "draft.shutter"
    timeout: 20000
- tapOn:
    id: "draft.shutter"
# The switch defaults ON where the server has AI, and `clearState: true` left no stored choice, so the draft
# starts by itself. 90 s: `TALDRO_AI_TIMEOUT` is 25 s per provider call, the emulator's own compression and a
# hierarchy dump under load account for the rest.
- extendedWaitUntil:
    visible:
      id: "draft.markName"
    timeout: 90000
- assertVisible:
    id: "draft.preview"
- takeScreenshot: app/e2e/out/${RUN_ID}/draft-filled
- tapOn:
    id: "draft.save"
- extendedWaitUntil:
    visible:
      id: "item.root"
    timeout: 30000
# The photograph travelled with the create: `CreateItem.image` in the same POST, so the item renders it on
# the first fetch rather than after a second write.
- extendedWaitUntil:
    visible:
      id: "item.image"
    timeout: 30000
- takeScreenshot: app/e2e/out/${RUN_ID}/draft-saved
- back
- assertVisible:
    id: "scan.root"
```

- [ ] **Step 2: Run it, see it fail**

Run: `git push -u origin test/app-photo-draft-e2e`, then

`w0-build test/app-photo-draft-e2e 'app/e2e/run.sh --flows 22 --skip-build; echo "EXIT=$?"'`

Expected: the flow fails inside `subflows/sign-in-owner.yaml` with an empty `${E2E_OWNER_EMAIL}` — `seed.sh` does not write it yet, so Maestro has no `-e` flag for it and types nothing into `signin.email`, and `inventories.root` never appears. `EXIT` is non-zero.

- [ ] **Step 3: Seed the owner's credentials**

In `app/e2e/seed.sh`, after the `E2E_PASSWORD` line:

```bash
# The staging OWNER, for flow 22 only. Its address is in TALDRO_AI_UNLIMITED_EMAILS, so it is exempt from the
# taste allowance and from the instance-wide daily cap; the throwaway user `pass1` registers below never
# verifies its address and a `taste` instance refuses it with `email_unverified`. Bitwarden: "taldro staging
# seed owner". Required, and not optional-with-a-warning: a run that silently skipped the AI flow would be a
# green run that never asked whether AI works.
OWNER_EMAIL="${TALDRO_E2E_OWNER_EMAIL:?set TALDRO_E2E_OWNER_EMAIL in .env.e2e (Bitwarden: taldro staging seed owner)}"
OWNER_PASSWORD="${TALDRO_E2E_OWNER_PASSWORD:?set TALDRO_E2E_OWNER_PASSWORD in .env.e2e (Bitwarden: taldro staging seed owner)}"
```

and in `pass1`'s env block, after `echo "E2E_PASSWORD=$E2E_PASSWORD"`:

```bash
    echo "E2E_OWNER_EMAIL=$OWNER_EMAIL"
    echo "E2E_OWNER_PASSWORD=$OWNER_PASSWORD"
```

Update the header comment's environment line to `Environment: TALDRO_E2E_BASE_URL, TALDRO_E2E_SEED_TOKEN, TALDRO_E2E_OWNER_EMAIL, TALDRO_E2E_OWNER_PASSWORD, RUN_ID, OUT_DIR`.

In `app/e2e/run.sh`'s `usage` heredoc, the Environment paragraph:

```
Environment: TALDRO_E2E_BASE_URL, TALDRO_E2E_SEED_TOKEN, TALDRO_E2E_OWNER_EMAIL, TALDRO_E2E_OWNER_PASSWORD
             (all from .env.e2e; the last two are the staging owner, which flow 22 signs in as because that
             account is exempt from the AI taste allowance), RUN_ID (default: UTC timestamp).
             ...
             IOS_SKIP_FLOWS (default 05,09,18,22 -- no camera and no document picker on a simulator).
Flow 22 calls the CONFIGURED AI PROVIDER against the target instance and costs about one cent per run.
```

In `app/e2e/lib.ios.sh`, lines 8–12:

```bash
# 05, 09 and 22 need a camera, which no simulator has; 18 needs a document picker, and iOS's
# `rememberFileExporter` is still the stub that answers "cancelled" (FileExport.ios.kt). 22 is the
# photo-draft flow and its whole subject is a capture, so there is nothing of it left on a simulator.
# All four stay Android-only, and the surfaces they stand in for are verified by hand on a device
# before a TestFlight build. iOS is parked at the owner's request; nothing in the AI slice is
# iOS-specific, and `:shared:compileKotlinIosArm64` is what proves the shared code still builds there.
IOS_SKIP_FLOWS="${IOS_SKIP_FLOWS:-05,09,18,22}"
```

Add `TALDRO_E2E_OWNER_EMAIL` and `TALDRO_E2E_OWNER_PASSWORD` to the local `.env.e2e` (gitignored — **never committed**, and the PR diff must not contain either value).

- [ ] **Step 4: Run it, see it pass**

Run: `git push`, then

`w0-build test/app-photo-draft-e2e 'app/e2e/run.sh --flows 22; echo "EXIT=$?"'`

Expected: `EXIT=0`; the log shows `selected 1 flow file(s): 22-photo-draft.yaml`, step 2's instrumented suite green, `step 4: pass 1 (1 flow file(s))` green, `step 5 skipped (no index-sensitive flow in this selection)`, and `run <RUN_ID>: OK`. Two screenshots land in `app/e2e/out/<RUN_ID>/`; open `draft-filled` and confirm by eye that a name and the mark are on screen and that the picture is above them. That inspection is not an assertion and nothing in the repository depends on it.

Then the whole set once, to prove the new flow costs the others nothing:

`w0-build test/app-photo-draft-e2e 'app/e2e/run.sh; echo "EXIT=$?"'` → `EXIT=0`.

- [ ] **Step 5: The mutations**

1. In `HomeScreen`'s create panel, drop the `if (aiDrafts)` guard around the camera control and point staging at no provider (or temporarily hard-code `aiDrafts = false` in `MainNavHost`) → flow 22 fails at `extendedWaitUntil: visible: id: "browse.createPhoto"`, which is the flow's own proof that the control is capability-gated.
2. In `DraftViewModel.apply`, set `nameDrafted = false` unconditionally → flow 22 fails at `extendedWaitUntil: visible: id: "draft.markName"` after 90 s — the mark is the only structural evidence the flow has that a name arrived, and this is the check that it really is.
3. Remove `22` from `IOS_SKIP_FLOWS` and run `app/e2e/run.sh --platform ios --flows 22` on a Mac → it dies in the capture; the skip list entry is what stops that. (Record this one as reasoned rather than run: no Mac is in this lane, and the entry is documented above.)

- [ ] **Step 6: Commit and open PR 3**

```bash
git add app/e2e/flows/22-photo-draft.yaml \
        app/e2e/flows/subflows/sign-in-owner.yaml \
        app/e2e/seed.sh app/e2e/run.sh app/e2e/lib.ios.sh
git commit -m "test(app): an end-to-end photo-draft flow against the real provider"
git push
gh pr create --title "test(app): end-to-end photo draft on staging" --fill
gh pr diff <n> --name-only     # only app/e2e paths; no .env.e2e, no credential
gh pr checks <url> --watch --fail-fast
gh pr merge --squash
```

PR body: what the flow asserts and — explicitly — what it never asserts, and why; that it signs in as the staging owner because that account is exempt from the taste; that it costs about one cent per run and that the default `run.sh` selection now includes it; the mutations run (step 5 items 1 and 2, with item 3 reasoned); that `22` is in `IOS_SKIP_FLOWS` with its reason; that the owner's credentials live in `.env.e2e` and Bitwarden and appear nowhere in the diff.

---

## Task 9: The whole gate, and the PR checklist

**Files:** none new; this task runs everything and fixes what it finds.
- Branch: `chore/app-ai-slice1-gate` (only if something needs fixing; otherwise no PR)

- [ ] **Step 1: The Kotlin gate**

Run: `git switch main && git pull && git push` (a no-op push to make the ref current on the build host), then

`w0-build main 'mise run app:client:check && mise run app:check; echo "EXIT=$?"'`

Expected: the committed client is not stale (this lane changed no generated file at all); ktlint and detekt clean; `:shared:testDebugUnitTest`, `:androidApp:testDebugUnitTest` and `:androidApp:testReleaseUnitTest` green with `ServerCapabilitiesTest`, `AiCopyTest`, `SettingsAiTest`, `DraftViewModelTest`, `TagsTest` and `ScanContextOfTest` among them; `:shared:compileCommonMainKotlinMetadata`, `:androidApp:assembleDebug`, `:androidApp:verifyReleaseManifest` and `:androidApp:compileDebugAndroidTestKotlin` all through. `EXIT=0`.

- [ ] **Step 2: The two Apple compile tasks**

They are in CI's `app` job and **not** in `mise run app:check`, so they are named here explicitly:

`w0-build main 'cd app && ./gradlew --no-daemon :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64; echo "EXIT=$?"'` → `EXIT=0`.

This is the only iOS gate this lane owes: it proves `AiPreference.ios.kt` exists and type-checks and that nothing in the new shared code reached for a JVM type. No simulator is booted, no iOS flow runs, and iOS stays parked.

- [ ] **Step 3: The emulator**

`w0-build main 'app/e2e/run.sh; echo "EXIT=$?"'` → `EXIT=0`: the whole instrumented suite (including `DraftFormTest`, `SettingsAiBlockTest`, `AiScreenshotTest`) and every flow, `22-photo-draft` included. One run of the emulator at a time; `run.sh` takes `/tmp/taldro-e2e.lock` itself and is never wrapped in `flock`. If it hangs, the only adb this lane may kill is its own run's.

- [ ] **Step 4: The mutation pass**

For each "Mutation:" line in Tasks 1–8, apply it, run the named test on the build host, see red, revert. Record any test that stayed green — that is a test to fix before the release. The four that matter most and must be run whatever else is skipped:

- Task 4 mutation 1, `aiDrafts = true` hard-coded → `a_server_without_ai_shows_no_ai_settings` fails on `assertFalse(state.aiDrafts)`. This is the "AI is invisible when the server has none" rule.
- Task 5 mutation 9, `items.create` inside `apply` → `a_draft_writes_nothing_and_save_writes_once` fails on `assertTrue(sh.server.calls().none { it == "POST /inventories/$inv/items" }, ...)`. This is "nothing is saved unsaid".
- Task 5 mutation 5, `photo = null` in the `Err` arm → `every_failure_is_one_line_and_the_photo_is_kept` fails on `assertContentEquals(shot, state.photo, "the photo survives a 502")`. This is "the photo is always kept".
- Task 7 mutation 1, `.draftedField(...)` removed → `aDraftedFieldSaysSoInWordsAndInSemantics` fails on `assertEquals("drafted", stateDescriptionOf(Tags.DRAFT_NAME))`. This is "announced, not colour alone".

- [ ] **Step 5: The spec sweep**

Walk the spec's *Autofill from photo* bullet list and tick each clause against a task:

| Clause | Where |
|---|---|
| a photo taken or picked for a new item triggers the draft when the switch is on | Task 5, `captured` → `draftNow`; `a_photo_drafts_by_itself_and_every_filled_field_is_marked` |
| default on when the server has AI | Task 1, `autoDraftEnabled`; Task 3, the tri-state store |
| the form fills | Task 5, `apply`; Task 6, `DraftForm` |
| each drafted field marked "drafted" | Task 5 marks, Task 6 `DraftedMark`, Task 7 semantics |
| editing clears the mark | Task 5, `setName`/`setDescription`/`editRow`; `editing_a_field_clears_that_field_s_mark_and_no_other` |
| saving is the confirmation | Task 5, `save`; `a_draft_writes_nothing_and_save_writes_once` |
| a "Draft from photo" action for the manual case | Task 5 `draftNow`, Task 6 `Tags.DRAFT_ACTION`; `with_the_switch_off_the_photo_asks_nothing_until_the_action_is_tapped` |
| provider slow or down: one line, the photo kept | Task 5; `every_failure_is_one_line_and_the_photo_is_kept` |
| 503 / 502 / 429 mapped | Task 1 `reason` + `bad_gateway`, Task 2 `noticeFor`; `every_failure_gets_its_line` |
| privacy copy in Settings | Task 4 `AiBlock`; `SettingsAiBlockTest` |
| the "generic model" label | Task 4 and Task 6; `aGenericProviderIsNamedAsOne`, `theFormReadsTheSameInTheDark` |
| the taste counter, refreshed after each draft | Task 4 Settings, Task 5 `refreshAllowance`; `the_counter_is_refreshed_after_every_attempt` |
| unit tests with fakes | Tasks 1–5 |
| Compose UI tests | Task 7 |
| `22-photo-draft` | Task 8 |
| screenshots light and dark | Task 7 |

**PR checklist** (every PR of this plan):
- Conventional title with the `app` scope; the body says what the task does, the command run and its `EXIT=` line, which mutations were run, and what is deliberately left out.
- **No generated file in the diff.** `gh pr diff <n> --name-only | grep api/generated` must print nothing; `mise run app:client:check` is green because this lane regenerates nothing.
- `gh pr diff <n> --name-only` shows only `app/` and `docs/` paths — no `api/`, no `ui/`, no `deploy/`.
- No secret in the diff: `git diff --cached | grep -i -E 'sk-ant|api[_-]?key|password|secret'` — the only allowed matches are the variable NAMES `TALDRO_E2E_OWNER_PASSWORD`, `E2E_OWNER_PASSWORD` and the existing `E2E_PASSWORD`, never a value; `.env.e2e` is gitignored and stays out.
- Every new `Tags` constant is in `Tags.all` and `TagsTest` is green; every new `expect` has its `iosMain` actual and both Apple compile tasks pass.
- `gh pr checks <url> --watch --fail-fast` green in the foreground, then `gh pr merge --squash`. Never push to `main`.

---

### Critical Files for Implementation

- `app/shared/src/commonMain/kotlin/com/taldro/app/vm/DraftViewModel.kt` (new — the whole form, the marks, the notice, the one confirmation)
- `app/shared/src/commonMain/kotlin/com/taldro/app/ai/ServerCapabilities.kt` (new — the `GET /server` seam the app has never had)
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/DraftScreen.kt` (new — the destination and its `DraftForm` seam)
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SettingsScreen.kt` (the AI block, hidden entirely without the capability)
- `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt` (the one place the capability is fetched and threaded into both create panels)
- `app/e2e/flows/22-photo-draft.yaml` (new — the staging gate, structure only)