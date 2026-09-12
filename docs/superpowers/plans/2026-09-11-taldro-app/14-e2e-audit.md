# Task 14: End-to-end suite completion and audit

**Files:**
- Create: `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/TestTagAuditTest.kt`
- Create: `app/e2e/README.md`
- Modify: `app/e2e/run.sh` (final form: steps 3–7 of spec 9.5 fully wired — full pass 1 **including task 12's step-4a `set_scene_image` block**, pass 2 with `07` and `08` together against `e2e-<RUN_ID>-p2`, the `out/<RUN_ID>/` collection, `report.md`, the teardown of user b)
- Modify: `app/androidApp/build.gradle.kts` (the `androidTest` source set: the `commonTest` fakes of `com/taldro/app/fake` without that package's own `*Test.kt`, the `kotlin.time.ExperimentalTime` opt-in they need, and the three dependencies they import that the instrumented configuration does not declare yet)
- Modify: the screen and component files the audit names as carrying an untagged interactive node, plus `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt` when a name from spec section 4 is missing a constant. The list is whatever Step 4's first run prints; it is empty for a screen whose task tagged everything.
- Test: `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/TestTagAuditTest.kt` (the audit is the test), and the whole Maestro suite through `app/e2e/run.sh`.

**Interfaces:**
- Consumes (every name as the README's Shared interfaces, Test harness interface and testTag catalogue give it):
  - Runner (task 1): `app/e2e/run.sh` steps 1, 2 and 6 — step 2 carrying the `-Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true` task 3 put on it, without which AGP uninstalls the app before Maestro launches it — its `--flows` / `--skip-build` parsing, `.env.e2e` sourcing, `RUN_ID` and `OUT_DIR`; `app/e2e/lib.sh` — `log`, `die`, `ensure_sdk` (sets `SDK`, `ADB`, `EMULATOR_BIN`, `AVDMANAGER`, exports `ANDROID_HOME`), `ensure_avd`, `ensure_emulator`, `kill_emulator`, `set_scene_image`, `AVD_NAME`, `ANDROID_SERIAL`; the mise tasks `app:e2e`, `app:test`, `app:lint`, `app:build` and, from task 2, `app:client`; the catalog aliases `libs.androidx.test.runner`, `libs.androidx.test.ext.junit` and `libs.androidx.compose.ui.test.junit4`; already on the instrumented configuration, `libs.androidx.test.core.ktx` (`ActivityScenario`, `ApplicationProvider`) from task 5 and `libs.ktor.client.mock` from task 7 (for its `SmokeApi`), beside the module's own `implementation` dependencies, which the `androidTest` compile classpath inherits; for the fakes this task adds `libs.ktor.client.core`, `libs.kotlinx.serialization.json` and `libs.kotlinx.coroutines.test`, all already in the catalog (Global Constraints: no task moves a version).
  - Seeding (task 3): `app/e2e/seed.sh pass1 | pass2 | teardown`, writing `out/<RUN_ID>/env.pass1` and `out/<RUN_ID>/env.pass2` as `KEY=VALUE` lines holding every variable of the README's "Maestro and runner variables" table; `run_maestro` and `select_flows` in `run.sh` (this task replaces both with their final form, keeping the names).
  - Poster (task 12): `seed.sh pass1` renders `app/e2e/qr/<RUN_ID>.png`, and task 12 added to `run.sh`, immediately before the pass-1 `run_maestro` call, the step-4a block `set_scene_image "$E2E_DIR/qr/$RUN_ID.png"` guarded by `[ -z "$FLOWS" ] || printf ',%s,' "$FLOWS" | grep -q ',09,'`. Step 6's replacement keeps that block verbatim: without it `09-qr-virtual-scene.yaml` scans an unset virtual scene and the Step 8 and Step 9 full runs cannot pass.
  - Flows (tasks 3, 4, 8–13): `flows/subflows/sign-in.yaml`, `01-login.yaml`, `02-register-invite.yaml`, `03-create-inventory.yaml`, `04-create-item-properties.yaml`, `05-photo.yaml`, `06-link-unknown-tag.yaml`, `07-open-known-tag.yaml`, `08-rapid-add.yaml`, `09-qr-virtual-scene.yaml`, `10-move-item.yaml`, `11a-restore.yaml`, `11b-trash-item.yaml`, `12-logout.yaml`, `13-create-and-tag.yaml` (task 11).
  - Debug hooks (tasks 1, 5, 7): `MainActivity` with the root semantics node (`testTagsAsResourceId = true`); `BuildHooks.httpEngine()` (debug: `DebugGraph.engineOverride ?: httpEngine()`); `TaldroApplication.graph(extras)`, which task 7 made build **one graph per distinct `Extras`** — a launch whose extras differ from the ones the graph in hand was built with gets a new graph, over the engine `BuildHooks.httpEngine()` answers at that moment, so each instrumented class that installs `DebugGraph.engineOverride` and launches with a `base_url` no other launch has used runs against its own engine in the shared process; `DebugGraph.engineOverride: HttpClientEngine?`; `DebugScanInjector.inject(context: Context, tag: String, source: String?, delayMs: Long?)`; the launch extra `base_url`.
  - Test harness (tasks 2, 3, 6): `FakeTaldroServer()` with `engine`, `addUser(email, password, displayName)`, `addInventory(name, owner)`, `addItem(inventoryId, name, parentId, tags, quantity, properties, withImage)`, `failNetwork(method, pathPrefix, times)` — the prefix is matched against the path with `/api/v1` dropped and the leading slash kept (`/lookup/`), and `TaldroClient` retries a GET once on a transport failure, so a fault on a GET takes `times = 2`; `FakeTaldroServer.seedInventory(owner, name): Seeded` with `inventory`, `boxA`, `boxB`, `itemInB`, `itemA`, `itemC`, `itemD`, `trashed`. No task before this one puts `shared`'s `commonTest` on `androidApp`'s instrumented classpath (task 7's `SmokeTest` uses its own `SmokeApi` `MockEngine` instead), so **this task publishes the fakes itself**, in Step 4; task 7's `SmokeApi` compiles unchanged beside them, on the `ktor-client-mock` task 7 already added.
  - testTag constants (tasks 1, 3, 4, 7–13), in `object Tags` in `shared/ui/TestTags.kt`, screaming-snake of the tag with builders for the qualified ones: `SIGNIN_ROOT`, `SIGNIN_EMAIL`, `SIGNIN_PASSWORD`, `SIGNIN_SUBMIT`, `SIGNIN_REGISTER_TOGGLE`, `SIGNIN_REGISTER`; `INVENTORIES_ROOT`, `INVENTORIES_CREATE`, `INVENTORIES_CREATE_CONFIRM`, `INVENTORIES_JOIN`, `INVENTORIES_JOIN_CONFIRM`, `inventoriesRow(id)`; `SCAN_ROOT`, `SCAN_STATE`, `SCAN_CAMERA`, `SCAN_CAMERA_CLOSE`, `SCAN_BROWSE`, `SCAN_SETTINGS`, `SCAN_INVENTORY_CHIP`, `SCAN_TAPE_STRIP`; `tapeRowStatus(n)`, `tapeRowRename(n)`, `tapeRowRetry(n)`; `STOW_DONE`, `STOW_BANNER_SWITCH`; `RESOLVE_SHEET`, `RESOLVE_HANDLE`, `RESOLVE_OPEN`, `RESOLVE_STOW_INTO`, `RESOLVE_RESTORE`, `RESOLVE_CREATE`, `RESOLVE_ATTACH`, `RESOLVE_SWITCH`, `RESOLVE_ELSEWHERE_CHIP`, `RESOLVE_RETRY`, `resolveMatch(n)`, `RESOLVE_DISMISS`; `ITEM_ROOT`, `ITEM_NAME`, `ITEM_SAVE`, `ITEM_CANCEL`, `ITEM_IMAGE`, `ITEM_ADD_PHOTO`, `ITEM_MOVE`, `ITEM_TAG_FIELD`, `ITEM_TAG_ADD_BY_SCAN`, `ITEM_TAG_CAMERA`, `ITEM_BROWSE_CHILDREN`, `ITEM_LINKING_CANCEL`, `ITEM_TRASHED_BANNER`; `PHOTO_SHUTTER`, `PHOTO_CONFIRM`, `PHOTO_RETAKE`, `PHOTO_CLOSE`; `BROWSE_ROOT`, `BROWSE_UP`, `BROWSE_TAB_TRASH`, `BROWSE_CREATE`, `BROWSE_CREATE_NAME`, `BROWSE_CREATE_CONFIRM`, `BROWSE_PICK_HERE`, `BROWSE_PICK_CANCEL`, `browseEnter(id)`, `browseRestore(id)`; `SETTINGS_ROOT`, `SETTINGS_MEMBERS`; `MEMBERS_ROOT`, `MEMBERS_INVITE_CREATE`, `MEMBERS_INVITE_CONFIRM`. `RESOLVE_HANDLE` (task 8) is the sheet's drag handle: spec 3.3 opens the sheet at a fixed 45 % height and a vertical drag on the handle snaps it to full height, and because a gesture may not be the only way the handle also carries the accessibility action `SemanticsActions.Expand`. The audit performs that action — no gesture — and walks the expanded sheet as a second screen, so a handle that loses its tag or its action is named here. Two more tagged interactive nodes this test never taps: `RESOLVE_SCRIM` (task 8), on the scrim behind the sheet — a tap outside the sheet dismisses it, and every sheet leg below walks it — and `INVENTORIES_REASON_DISMISS` (task 4), on the **Dismiss** of the Inventories reason line, which no leg composes. All three are spec section 4 names (`resolve.handle` is spec 3.3's drag-to-expand, listed in 4.4), so a merge that loses any one of them is a class-1 fix in Step 4, never a control to delete. `item.tagAddByScan`, `item.tagCamera` and `item.browseChildren` need no leg of their own: all three are composed in the plain `audit("Item")` state, because the **Tag** field is empty there and `item.tagCamera` is gated on `state.editable` rather than on `AppGraph.codeScanner`, which by this task is a real `MlKitCodeScanner`. `SCAN_QUEUED_CHIP` is deliberately **not** in the list above: no leg injects a scan while a field is dirty, so the node `ItemThumbBar` composes for a held read is exercised by `ItemViewModelTest` only, and listing a constant this test never reaches would be a claim the test does not back.
  - API (spec sections 7, 8, 11), used by the teardown and the leftover check only: `POST /auth/login` `{email, password, token_name}` → `{token, user}`, 401 `invalid_credentials` for an account that no longer exists; `DELETE /me` `{password}` → 204, 409 `last_owner` with `details.inventory_ids`; `GET /inventories` → a bare array of `InventorySummary` (`id`, `name`, `role`, `item_count`, …); `DELETE /inventories/{inv}` → 204. Any of them answers 503 `unavailable` with a `Retry-After` header (whole seconds) while the server is at capacity (API 0.2.0, API design section 11), which is a wait, never a refusal. Every path is prefixed with `/api/v1`.
- Produces:
  - `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/TestTagAuditTest.kt`: `class TestTagAuditTest` with `@Test fun everyRouteCarriesATestTagOnEveryInteractiveNode()` — visits SignIn, Inventories (list, create, join), Scan (idle, expanded Tape, camera, Stow with a created row's rename field, a `Failed` row's Retry and the foreign refusal banner), **all six ResolveSheet variants of spec 3.2** (`Here` plain — at the 45 % height and again expanded through `resolve.handle` — and once more with the also-elsewhere chip, `TrashedHere`, `Elsewhere`, `Several`, `Unknown` with its `resolve.attach`, `Failed`), Item (read — the **Tag** field, its **Scan NFC tag** / **Scan QR code** peers and **Browse & add inside** are all composed in this state — typing a tag, editing a field, `Linking`, the trashed variant), Browse (root level, the **New item** panel, a level, Trash tab, `MoveTarget`, `AttachTarget`), Photo (capture with `photo.pick`, after the shutter with `photo.confirm` / `photo.retake`, view), Settings and Members, and after each walks every semantics root.
  - `app/e2e/run.sh` in its final form: `select_flows`, `run_maestro <label> <env-file> <flow-file>…`, `pass2_wanted`, `ran_flow_02`, `flow_summary <junit.xml>`, `curl_status <body-file> <curl-args>…`, `teardown_user_b`, `seed_owner_inventories`, `note <line>`, `write_report <leftovers>`; the artefacts `out/<RUN_ID>/report.md`, `out/<RUN_ID>/maestro/pass1/`, `out/<RUN_ID>/maestro/pass2/`, `out/<RUN_ID>/logcat.txt`, `out/<RUN_ID>/instrumented/`, `out/<RUN_ID>/notes.txt`, `out/<RUN_ID>/teardown-user-b.json`.
  - `app/e2e/README.md`: how to run, the prerequisites, the flow table, the two passes, the output layout, the PR convention (attach `app/e2e/out/<RUN_ID>/report.md` and the screenshots, name the `RUN_ID`), and what this suite does not test.

- [ ] **Step 1: Worktree, the SDK location, preconditions**

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/app-14-e2e-audit -b app-14-e2e-audit origin/main
cd .claude/worktrees/app-14-e2e-audit
ls app/e2e/flows app/e2e/flows/subflows
git log --oneline -1 -- app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/MembersScreen.kt
grep -n '?: AppGraph(' app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt
```

Expected: the fourteen numbered flow files and `subflows/sign-in.yaml`; one commit for `MembersScreen.kt` (task 13 is merged — this task needs all fourteen); and one line, task 7's guard, which hands back the graph in hand only while the extras it was built with equal the ones passed in (`built?.takeIf { builtFrom == extras } ?: AppGraph(`). A bare `built ?: AppGraph(` is task 1's memoisation for the whole process: then the first class `connectedDebugAndroidTest` launches fixes the engine for all three and Step 5 cannot pass, so stop and get task 7's rule onto `main` first. If `api/openapi.json` changed since the last app task: `mise run app:client` and commit `chore(app): regenerate client from api/openapi.json` first.

`ANDROID_HOME` is not exported by any shell profile on this machine, and every command below runs Gradle. Write the SDK location into the build (the file is already gitignored by the root `.gitignore`; it is machine-local and never committed):

```bash
printf 'sdk.dir=%s\n' "$HOME/Android/Sdk" > app/local.properties
cat app/local.properties
git status --porcelain app/local.properties
```

Expected: `sdk.dir=/home/schaurian/Android/Sdk`, and `git status` prints nothing. See "Plan defects found", item 2.

- [ ] **Step 2: Failing test — the testTag audit over every route**

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/TestTagAuditTest.kt`:

```kotlin
package com.taldro.app.android

import android.Manifest
import android.content.Context
import android.content.Intent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.taldro.app.android.debug.DebugGraph
import com.taldro.app.android.debug.DebugScanInjector
import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.seedInventory
import com.taldro.app.ui.Tags
import org.junit.After
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Spec 9.3: visit every route with fixture data and walk `onRoot().fetchSemanticsNode()`. A node carrying `OnClick`,
 * `SetText`, `SetProgress`, `Expand`, `Collapse`, `ToggleableState` or `Role` Button / Checkbox / Switch / Tab without
 * a `TestTag` fails the test with its merged text, and so does a `TestTag` that appears twice on one screen.
 * `Expand` and `Collapse` are in that list for the sheet's drag handle (spec 3.3): its accessibility action is the
 * only semantics a drag gesture leaves behind, and the handle is a control. A node inside a tagged control
 * is part of that control (the disabled button inside a `HoldToConfirm`) and passes; a node that is only inside a
 * tagged container does not, because every screen sits under a tagged `*.root` that carries no action.
 * Hidden controls (the viewer variants) are not composed and are therefore not audited.
 *
 * It runs against `FakeTaldroServer` through `DebugGraph.engineOverride`, the hook `SmokeTest` uses, and it drives the
 * app the way a Maestro flow does: by testTag only. Every screen is reported, so one run gives the whole work list.
 *
 * The fixtures are chosen so that all six `Resolution` variants of spec 3.2 are composed — three inventories give
 * `Elsewhere` and `Several`, a tag created after the index was built gives a `Here` from the global lookup and with it
 * the also-elsewhere chip, and `FakeTaldroServer.failNetwork` gives `Failed` — because a variant that is never
 * composed is never walked.
 */
@RunWith(AndroidJUnit4::class)
class TestTagAuditTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private lateinit var server: FakeTaldroServer
    private lateinit var seeded: Seeded
    private lateinit var scenario: ActivityScenario<MainActivity>

    private val failures = mutableListOf<String>()

    @Before
    fun launchAgainstTheFake() {
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .grantRuntimePermission(context.packageName, Manifest.permission.CAMERA)
        server = FakeTaldroServer()
        val user = server.addUser(EMAIL, PASSWORD, "Audit")
        seeded = server.seedInventory(user, "Audit inventory")
        // Three inventories: more than one makes Inventories the screen after sign-in, and the two extra ones are
        // where the global lookup finds the matches that make `Elsewhere` (one) and `Several` (two) — spec 5.3.
        val second = server.addInventory("Audit second", user)
        val third = server.addInventory("Audit third", user)
        server.addItem(inventoryId = second.id, name = "audit foreign", tags = listOf(FOREIGN_TAG))
        server.addItem(inventoryId = second.id, name = "audit elsewhere", tags = listOf(ELSEWHERE_TAG))
        server.addItem(inventoryId = second.id, name = "audit several", tags = listOf(SEVERAL_TAG))
        server.addItem(inventoryId = third.id, name = "audit several", tags = listOf(SEVERAL_TAG))
        server.addItem(inventoryId = second.id, name = "audit both", tags = listOf(BOTH_TAG))
        server.addItem(
            inventoryId = seeded.inventory.id,
            name = "audit photo",
            tags = listOf(PHOTO_TAG),
            withImage = true,
        )
        DebugGraph.engineOverride = server.engine
        // A base_url no other launch in this process has used does two things: it differs from the Extras the
        // graph in hand was built with, so TaldroApplication rebuilds over the engine just installed (task 7),
        // and it matches no stored session, so whatever SmokeTest left behind is wiped and this test always
        // starts on SignIn (spec 9.3).
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("base_url", "https://audit-${System.nanoTime()}.taldro.test")
        scenario = ActivityScenario.launch(intent)
    }

    @After
    fun close() {
        scenario.close()
        DebugGraph.engineOverride = null
    }

    // One method, not one per screen: each leg starts where the last one left the app, and the test fails only
    // after every screen has been walked, so one run prints the whole work list.
    @Suppress("LongMethod")
    @Test
    fun everyRouteCarriesATestTagOnEveryInteractiveNode() {
        // SignIn, both halves
        awaitTag(Tags.SIGNIN_ROOT)
        audit("SignIn")
        compose.onNodeWithTag(Tags.SIGNIN_REGISTER_TOGGLE).performClick()
        awaitTag(Tags.SIGNIN_REGISTER)
        audit("SignIn register")
        compose.onNodeWithTag(Tags.SIGNIN_REGISTER_TOGGLE).performClick()
        compose.onNodeWithTag(Tags.SIGNIN_EMAIL).performTextReplacement(EMAIL)
        compose.onNodeWithTag(Tags.SIGNIN_PASSWORD).performTextReplacement(PASSWORD)
        compose.onNodeWithTag(Tags.SIGNIN_SUBMIT).performClick()

        // Inventories, list and both panels. Opening Join closes Create (task 4), so each is walked on its own.
        awaitTag(Tags.INVENTORIES_ROOT)
        audit("Inventories")
        compose.onNodeWithTag(Tags.INVENTORIES_CREATE).performClick()
        awaitTag(Tags.INVENTORIES_CREATE_CONFIRM)
        audit("Inventories create")
        compose.onNodeWithTag(Tags.INVENTORIES_JOIN).performClick()
        awaitTag(Tags.INVENTORIES_JOIN_CONFIRM)
        audit("Inventories join")
        compose.onNodeWithTag(Tags.inventoriesRow(seeded.inventory.id)).performClick()

        // Scan idle
        awaitTag(Tags.SCAN_ROOT)
        audit("Scan idle")

        // ResolveSheet: Here, then Stow with all four row shapes of 5.7, then the expanded Tape on Idle.
        // An index hit shows the provisional guess first, which has Open only (5.4): wait for the confirmed body.
        inject(tagOf(seeded.boxA))
        awaitTag(Tags.RESOLVE_STOW_INTO)
        audit("ResolveSheet Here")
        // Spec 3.3: the sheet opens at a fixed 45 % height and a drag on `resolve.handle` snaps it to full
        // height. The handle exposes that move as an accessibility action too (task 8), so the expanded sheet
        // is walked without a gesture — and a control only the full-height layout composes is audited.
        compose.onNodeWithTag(Tags.RESOLVE_HANDLE).performSemanticsAction(SemanticsActions.Expand)
        audit("ResolveSheet Here expanded")
        compose.onNodeWithTag(Tags.RESOLVE_STOW_INTO).performClick()
        awaitTag(Tags.STOW_DONE)
        inject(tagOf(seeded.itemA))
        awaitTag(Tags.tapeRowStatus(0))
        audit("Scan stow")
        // `Unknown` in Stow creates the item, so the row carries the inline rename field (5.7)
        inject(STOW_NEW_TAG)
        awaitTag(Tags.tapeRowRename(0))
        audit("Scan stow with a created row")
        // A failed lookup is `Failed(retryable = true)`, so the row carries Retry (5.7, 4.3). An index miss asks
        // `GET /lookup/{tag}` (5.4), and TaldroClient retries a GET once on a transport failure: fail both attempts.
        server.failNetwork("GET", "/lookup/", times = 2)
        inject(STOW_FAILED_TAG)
        awaitTag(Tags.tapeRowRetry(0))
        audit("Scan stow with a failed row")
        // A match in another inventory is `Refused(Foreign)` and raises the banner with the HoldToConfirm Switch
        inject(FOREIGN_TAG)
        awaitTag(Tags.STOW_BANNER_SWITCH)
        audit("Scan stow refusal banner")
        compose.onNodeWithTag(Tags.STOW_DONE).performClick()
        awaitTag(Tags.SCAN_TAPE_STRIP)
        compose.onNodeWithTag(Tags.SCAN_TAPE_STRIP).performClick()
        audit("Scan idle with the Tape expanded")
        compose.onNodeWithTag(Tags.SCAN_TAPE_STRIP).performClick()

        // Camera mode
        compose.onNodeWithTag(Tags.SCAN_CAMERA).performClick()
        awaitTag(Tags.SCAN_CAMERA_CLOSE, timeoutMs = 20_000)
        audit("Scan camera")
        compose.onNodeWithTag(Tags.SCAN_CAMERA_CLOSE).performClick()
        awaitTag(Tags.SCAN_CAMERA)

        // ResolveSheet: the five remaining variants of 3.2, plus the Attach route and the trashed Item
        inject(UNKNOWN_TAG)
        awaitTag(Tags.RESOLVE_CREATE)
        audit("ResolveSheet Unknown")
        // "Attach to an existing item…" opens Browse in AttachTarget mode (4.7); no Maestro flow drives that route
        compose.onNodeWithTag(Tags.RESOLVE_ATTACH).performClick()
        awaitTag(Tags.BROWSE_PICK_CANCEL)
        audit("Browse AttachTarget")
        compose.onNodeWithTag(Tags.BROWSE_PICK_CANCEL).performClick()
        awaitTag(Tags.SCAN_ROOT)

        // Elsewhere: one match, in "Audit second". Its own tag, so nothing here depends on the 1500 ms
        // dedupe window having passed since the refusal above (5.6).
        inject(ELSEWHERE_TAG)
        awaitTag(Tags.RESOLVE_SWITCH)
        audit("ResolveSheet Elsewhere")
        compose.onNodeWithTag(Tags.RESOLVE_DISMISS).performClick()

        // Several: the same tag value in the two other inventories (uniqueness is per inventory)
        inject(SEVERAL_TAG)
        awaitTag(Tags.resolveMatch(0))
        audit("ResolveSheet Several")
        compose.onNodeWithTag(Tags.RESOLVE_DISMISS).performClick()

        // The also-elsewhere chip needs a `Here` that came from the global lookup (5.4), so the active
        // inventory's copy is created now — after the index was built, which makes the tag an index miss.
        server.addItem(inventoryId = seeded.inventory.id, name = "audit both", tags = listOf(BOTH_TAG))
        inject(BOTH_TAG)
        awaitTag(Tags.RESOLVE_ELSEWHERE_CHIP)
        audit("ResolveSheet Here with the also-elsewhere chip")
        compose.onNodeWithTag(Tags.RESOLVE_DISMISS).performClick()

        // Failed: the lookup itself fails, so the sheet offers Retry beside resolve.error / resolve.errorCode.
        // Both attempts again, or the client's one GET retry answers the scan and the sheet reads Unknown.
        server.failNetwork("GET", "/lookup/", times = 2)
        inject(FAILED_TAG)
        awaitTag(Tags.RESOLVE_RETRY)
        audit("ResolveSheet Failed")
        compose.onNodeWithTag(Tags.RESOLVE_DISMISS).performClick()

        // TrashedHere, then its read-only Open into the trashed Item variant (4.5)
        inject(tagOf(seeded.trashed))
        awaitTag(Tags.RESOLVE_RESTORE)
        audit("ResolveSheet TrashedHere")
        compose.onNodeWithTag(Tags.RESOLVE_OPEN).performClick()
        awaitTag(Tags.ITEM_TRASHED_BANNER)
        audit("Item trashed")
        back()
        awaitTag(Tags.SCAN_ROOT)

        // Item: read, editing a field, Linking, the Move picker, the Photo capture route
        inject(tagOf(seeded.itemC))
        awaitTag(Tags.RESOLVE_OPEN)
        compose.onNodeWithTag(Tags.RESOLVE_OPEN).performClick()
        awaitTag(Tags.ITEM_ROOT)
        audit("Item")
        compose.onNodeWithTag(Tags.ITEM_NAME).performClick()
        awaitTag(Tags.ITEM_SAVE)
        audit("Item editing a field")
        compose.onNodeWithTag(Tags.ITEM_CANCEL).performClick()
        // The Tag field is composed as soon as no other editor is open — nothing opens it (4.5). Typing in it
        // is what brings item.save / item.cancel back, so this leg gets its own cancel.
        compose.onNodeWithTag(Tags.ITEM_TAG_FIELD).performTextInput("audit-tag")
        awaitTag(Tags.ITEM_SAVE)
        audit("Item typing a tag")
        compose.onNodeWithTag(Tags.ITEM_CANCEL).performClick()
        compose.onNodeWithTag(Tags.ITEM_TAG_ADD_BY_SCAN).performClick()
        awaitTag(Tags.ITEM_LINKING_CANCEL)
        audit("Item linking")
        compose.onNodeWithTag(Tags.ITEM_LINKING_CANCEL).performClick()
        compose.onNodeWithTag(Tags.ITEM_MOVE).performClick()
        awaitTag(Tags.BROWSE_PICK_HERE)
        audit("Browse MoveTarget")
        compose.onNodeWithTag(Tags.BROWSE_PICK_CANCEL).performClick()
        awaitTag(Tags.ITEM_ROOT)
        compose.onNodeWithTag(Tags.ITEM_ADD_PHOTO).performClick()
        awaitTag(Tags.PHOTO_SHUTTER, timeoutMs = 20_000)
        audit("Photo capture") // photo.pick sits beside the shutter in this state (4.6)
        // The shutter swaps the capture controls for confirm / retake; Retake goes back rather than uploading.
        compose.onNodeWithTag(Tags.PHOTO_SHUTTER).performClick()
        awaitTag(Tags.PHOTO_CONFIRM, timeoutMs = 20_000)
        audit("Photo after the shutter")
        compose.onNodeWithTag(Tags.PHOTO_RETAKE).performClick()
        awaitTag(Tags.PHOTO_SHUTTER, timeoutMs = 20_000)
        back()
        awaitTag(Tags.ITEM_ROOT)
        back()

        // Photo view, from the fixture that has an image
        awaitTag(Tags.SCAN_ROOT)
        inject(PHOTO_TAG)
        awaitTag(Tags.RESOLVE_OPEN)
        compose.onNodeWithTag(Tags.RESOLVE_OPEN).performClick()
        awaitTag(Tags.ITEM_IMAGE)
        compose.onNodeWithTag(Tags.ITEM_IMAGE).performClick()
        awaitTag(Tags.PHOTO_CLOSE)
        audit("Photo view")
        compose.onNodeWithTag(Tags.PHOTO_CLOSE).performClick()
        awaitTag(Tags.ITEM_ROOT)
        back()

        // Browse: root level, one level down, the Trash tab
        awaitTag(Tags.SCAN_ROOT)
        compose.onNodeWithTag(Tags.SCAN_BROWSE).performClick()
        awaitTag(Tags.BROWSE_ROOT)
        audit("Browse items")
        compose.onNodeWithTag(Tags.BROWSE_CREATE).performClick()
        awaitTag(Tags.BROWSE_CREATE_CONFIRM)
        audit("Browse create")
        compose.onNodeWithTag(Tags.BROWSE_CREATE).performClick() // the toggle closes the panel
        compose.onNodeWithTag(Tags.browseEnter(seeded.boxA.id)).performClick()
        awaitTag(Tags.BROWSE_UP)
        audit("Browse level")
        compose.onNodeWithTag(Tags.BROWSE_UP).performClick()
        awaitTag(Tags.BROWSE_TAB_TRASH)
        compose.onNodeWithTag(Tags.BROWSE_TAB_TRASH).performClick()
        awaitTag(Tags.browseRestore(seeded.trashed.id))
        audit("Browse trash")
        back()

        // Settings and Members
        awaitTag(Tags.SCAN_ROOT)
        compose.onNodeWithTag(Tags.SCAN_SETTINGS).performClick()
        awaitTag(Tags.SETTINGS_ROOT)
        audit("Settings")
        compose.onNodeWithTag(Tags.SETTINGS_MEMBERS).performClick()
        awaitTag(Tags.MEMBERS_ROOT)
        audit("Members")
        compose.onNodeWithTag(Tags.MEMBERS_INVITE_CREATE).performClick()
        awaitTag(Tags.MEMBERS_INVITE_CONFIRM)
        audit("Members create invite")

        if (failures.isNotEmpty()) {
            fail("testTag audit failed on ${failures.size} screen(s):\n\n${failures.joinToString("\n\n")}")
        }
    }

    /**
     * Walks every semantics root on screen. The sheet is composed in the Activity's own tree (task 8), so that is
     * usually one; a dialog or a popup window would add its own, and it is walked too.
     */
    private fun audit(screen: String) {
        compose.waitForIdle()
        val seen = mutableMapOf<String, Int>()
        val untagged = mutableListOf<String>()
        compose.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach { root ->
            walk(root, false, seen, untagged)
        }
        val duplicates = seen.filterValues { it > 1 }.keys.sorted()
        if (untagged.isEmpty() && duplicates.isEmpty()) return
        failures += buildString {
            append("screen \"").append(screen).append('"')
            untagged.forEach { append("\n  untagged interactive node: ").append(it) }
            duplicates.forEach { append("\n  testTag used ").append(seen[it]).append(" times: ").append(it) }
        }
    }

    /**
     * [covered] is true below a tagged interactive node: whatever Compose composes inside a control is pressed as
     * that control. A tag on a node without an action — `*.root`, `resolve.sheet`, a list — covers nothing, or
     * every node under a screen's root would pass.
     */
    private fun walk(
        node: SemanticsNode,
        covered: Boolean,
        seen: MutableMap<String, Int>,
        untagged: MutableList<String>,
    ) {
        val own = node.config.getOrNull(SemanticsProperties.TestTag)
        if (own != null) seen[own] = (seen[own] ?: 0) + 1
        val interactive = isInteractive(node)
        if (interactive && own == null && !covered) untagged += describe(node)
        node.children.forEach { walk(it, covered || (interactive && own != null), seen, untagged) }
    }

    private fun isInteractive(node: SemanticsNode): Boolean {
        val config = node.config
        if (config.contains(SemanticsActions.OnClick)) return true
        if (config.contains(SemanticsActions.SetText)) return true
        if (config.contains(SemanticsActions.SetProgress)) return true
        if (config.contains(SemanticsActions.Expand)) return true
        if (config.contains(SemanticsActions.Collapse)) return true
        if (config.getOrNull(SemanticsProperties.ToggleableState) != null) return true
        return config.getOrNull(SemanticsProperties.Role) in INTERACTIVE_ROLES
    }

    private fun describe(node: SemanticsNode): String {
        val actions = buildList {
            if (node.config.contains(SemanticsActions.OnClick)) add("onClick")
            if (node.config.contains(SemanticsActions.SetText)) add("setText")
            if (node.config.contains(SemanticsActions.SetProgress)) add("setProgress")
            if (node.config.contains(SemanticsActions.Expand)) add("expand")
            if (node.config.contains(SemanticsActions.Collapse)) add("collapse")
            if (node.config.getOrNull(SemanticsProperties.ToggleableState) != null) add("toggleable")
        }
        val role = node.config.getOrNull(SemanticsProperties.Role)
        return "node=${node.id} role=$role actions=$actions bounds=${node.boundsInRoot} text=\"${textOf(node)}\""
    }

    private fun textOf(node: SemanticsNode): String {
        val own = node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text }
        val description = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(" ")
        val here = listOf(own, description).filter { it.isNotBlank() }.joinToString(" / ")
        if (here.isNotBlank()) return here
        return node.children.asSequence().map { textOf(it) }.firstOrNull { it.isNotBlank() }.orEmpty()
    }

    private fun tagOf(item: com.taldro.app.api.generated.models.ItemDto): String =
        item.tags.firstOrNull() ?: error("fixture ${item.name} has no tag")

    private fun inject(tag: String) {
        DebugScanInjector.inject(context, tag, "nfc", null)
        compose.waitForIdle()
    }

    private fun awaitTag(tag: String, timeoutMs: Long = 10_000) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun back() {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private companion object {
        const val EMAIL = "audit@taldro.test"
        const val PASSWORD = "correct horse"
        const val PHOTO_TAG = "audit-photo"
        const val UNKNOWN_TAG = "audit-unknown"
        const val FOREIGN_TAG = "audit-foreign" // only in "Audit second": Refused(Foreign) inside Stow
        const val ELSEWHERE_TAG = "audit-elsewhere" // only in "Audit second": the Elsewhere sheet
        const val SEVERAL_TAG = "audit-several" // in both other inventories: Several
        const val BOTH_TAG = "audit-both" // in the active inventory and in one other: Here with the chip
        const val FAILED_TAG = "audit-failed" // scanned while the lookup is failing: Failed
        const val STOW_NEW_TAG = "audit-stow-new" // Unknown inside Stow: a created row with a rename field
        const val STOW_FAILED_TAG = "audit-stow-fail" // Failed inside Stow: a row with Retry
        val INTERACTIVE_ROLES = setOf(Role.Button, Role.Checkbox, Role.Switch, Role.Tab)
    }
}
```

Some names in this file are the constant convention applied to a catalogue row rather than a signature the README spells out: `Tags.SIGNIN_REGISTER` (spec 4.1), `Tags.tapeRowStatus(n)`, `Tags.tapeRowRename(n)`, `Tags.tapeRowRetry(n)` and `Tags.STOW_BANNER_SWITCH` (4.3), `Tags.RESOLVE_ATTACH`, `Tags.RESOLVE_SWITCH`, `Tags.RESOLVE_ELSEWHERE_CHIP`, `Tags.RESOLVE_RETRY`, `Tags.resolveMatch(n)` and `Tags.RESOLVE_HANDLE` (4.4, the drag handle of 3.3), `Tags.ITEM_TRASHED_BANNER` (4.5), `Tags.PHOTO_CONFIRM` and `Tags.PHOTO_RETAKE` (4.6). If the merged `TestTags.kt` spells any of them differently, the compiler names it and this file follows `TestTags.kt` — the constants are the authority, not this task file. A name that is missing from `TestTags.kt` altogether is Step 4's class-1 fix, not a reason to drop the leg: the control exists in spec section 4 either way.

The one behaviour this file assumes beyond a name is the handle's expansion: task 8's private `SheetHandle(expanded, onExpandedChange)` in `TaldroApp.kt` gives the drag an `expand` / `collapse` accessibility action, and `expand { … }` is `SemanticsActions.Expand`. If the merged `SheetHandle` exposes the expansion some other way, `performSemanticsAction` fails with *SemanticsAction Expand not found* and the line follows what the handle declares: an `onClick` takes `performClick()`, and a gesture with no action at all takes `performTouchInput { swipeUp() }` — but that last case is a class-1 fix in task 8's file, because spec 3.3 requires the gesture not to be the only way and `isInteractive` in the test above would not see the handle as a control either.

- [ ] **Step 3: Run to verify failure**

Boot the AVD the runner uses, through the SDK root (`ANDROID_HOME` is not exported; `lib.sh` resolves it):

```bash
cd "$(git rev-parse --show-toplevel)"
bash -c '. app/e2e/lib.sh; OUT_DIR=$(mktemp -d); ensure_sdk; ensure_avd; ensure_emulator'
"$HOME/Android/Sdk/platform-tools/adb" -s emulator-5554 shell getprop sys.boot_completed
```

Expected: `[e2e] emulator emulator-5554 booted after 45s` (or `already running`), then `1`.

```bash
cd app
./gradlew --no-daemon :androidApp:compileDebugAndroidTestKotlin
```

Expected: `BUILD FAILED` on `:androidApp:compileDebugAndroidTestKotlin`, one error per `com.taldro.app.fake` import and per use of what they name:

```
e: …/TestTagAuditTest.kt:(…) Unresolved reference 'fake'.
e: …/TestTagAuditTest.kt:(…) Unresolved reference 'FakeTaldroServer'.
e: …/TestTagAuditTest.kt:(…) Unresolved reference 'Seeded'.
e: …/TestTagAuditTest.kt:(…) Unresolved reference 'seedInventory'.
```

(The line and column are this file's; match on the message, not on the position.) `app/shared/src/commonTest/` is `:shared`'s own test source set and is on no other module's compile classpath, and no task before this one publishes it — task 7's `SmokeTest` hand-rolls a `SmokeApi` `MockEngine` in `androidTest` precisely because of that. Step 4 owns the arrangement; nothing here is blocked on another task.

`SmokeApi.kt` (task 7) is not in that list: task 7 put `ktor-client-mock` on this configuration for its `MockEngine`, and Step 4(a) builds on that line rather than adding a second one.

`androidx.test.core.app.ActivityScenario` and `ApplicationProvider` must already resolve: task 5 put `androidTestImplementation(libs.androidx.test.core.ktx)` on this module for `DebugInjectorTest`. Confirm which lines are there before writing any:

```bash
grep -n 'androidTestImplementation' androidApp/build.gradle.kts
```

Expected seven lines: `androidx.test.runner`, `androidx.test.ext.junit`, `androidx.compose.ui.test.junit4` (task 1), `androidx.test.core.ktx` (task 5), `navigation.compose` and `lifecycle.viewmodel.compose` (task 3, for `GraphScopeTest`), `ktor.client.mock` (task 7). `kotlinx-coroutines-core` is deliberately not here: it is the module's own `implementation`, which the instrumented classpath inherits. If `core.ktx` is missing, the compiler also reports `Unresolved reference 'core'` above and Step 4 adds it with the rest; if `ktor.client.mock` is missing, `SmokeApi.kt` reports `Unresolved reference 'mock'` and Step 4(a) adds that line too.

- [ ] **Step 4: The fakes on the instrumented classpath, then the audit**

**(a) Publish the `commonTest` fakes to `androidTest`.** In `app/androidApp/build.gradle.kts`, inside `android { … }` after the `packaging { … }` block:

```kotlin
    sourceSets.getByName("androidTest") {
        // FakeTaldroServer and the fixtures are the instrumented tests' API (spec 9.3, 12.1). Only the `fake`
        // package is taken: the rest of commonTest is JVM test code and must never be run by AndroidJUnitRunner.
        // Kotlin does not require the directory to mirror the package, so the package's own directory is the root.
        kotlin.srcDir("../shared/src/commonTest/kotlin/com/taldro/app/fake")
    }
```

(If this AGP/KGP pair has no `kotlin` set on an Android source set, `java.srcDir` with the same path works: the Kotlin compile task reads the variant's `java` directories too.)

The `fake` package holds one JVM test of its own, task 2's `FakeTaldroServerTest.kt`. Taken along, it fails this compile on `kotlin.test`, and given that dependency it would run under `AndroidJUnitRunner` as a fourth class. Keep it out in the module's existing top-level `kotlin { … }` block, and add there the opt-in the fakes need: `FakeClock` and the fake's timestamps are `kotlin.time.Instant`, still experimental on Kotlin 2.2, and the `optIn` task 2 put in `:shared`'s `compilerOptions` does not travel with a `srcDir`. The block becomes:

```kotlin
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        optIn.add("kotlin.time.ExperimentalTime")
    }
    sourceSets.getByName("androidTest") {
        // No `**/`: the pattern matches a file at the root of a source directory only, which is the fake
        // package's own tests and never a class under src/androidTest/kotlin/com/taldro/app/android/.
        kotlin.exclude("*Test.kt")
    }
}
```

and in `dependencies { … }`, after task 7's `androidTestImplementation(libs.ktor.client.mock)`, the three artefacts the fakes import that this configuration does not declare yet:

```kotlin
    androidTestImplementation(libs.ktor.client.core)
    androidTestImplementation(libs.kotlinx.serialization.json)
    androidTestImplementation(libs.kotlinx.coroutines.test)
```

`ktor-client-core` and `kotlinx-serialization-json` already reach this classpath through `:shared`'s `api` Ktor bundle (task 2), and `kotlinx-coroutines-test` (`TestGraph`'s `StandardTestDispatcher`) through `compose.ui.test.junit4`, whose `ui-test` exposes it; the fakes import all three directly, so they are declared rather than borrowed. Every alias is already in `app/gradle/libs.versions.toml` (task 1), so no version moves outside the catalog, and no line comes near the 120 characters `app/.editorconfig` caps `.kts` at. Add whatever further alias the compiler then names.

```bash
./gradlew --no-daemon :androidApp:compileDebugAndroidTestKotlin
find androidApp/build/tmp/kotlin-classes/debugAndroidTest -name 'FakeTaldroServer*.class' | sort
```

Expected: `BUILD SUCCESSFUL`, `SmokeApi.kt` (task 7) compiling beside the fakes on task 7's `ktor-client-mock` — it is a different class in a different package and nothing here replaces it — and `find` listing `FakeTaldroServer.class` and its nested classes (`FakeTaldroServer$Gate.class`, …) but no `FakeTaldroServerTest.class`.

**(b) Run the audit alone.** `--tests` does not filter an instrumented run; the runner argument does:

```bash
./gradlew --no-daemon :androidApp:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.taldro.app.android.TestTagAuditTest
```

Expected: the test walks every screen and reports every untagged node it met in one failure — `BUILD FAILED`, and in the console (and in `androidApp/build/reports/androidTests/connected/index.html`) a list of this shape:

```
com.taldro.app.android.TestTagAuditTest > everyRouteCarriesATestTagOnEveryInteractiveNode[emulator-5554] FAILED
    java.lang.AssertionError: testTag audit failed on 2 screen(s):

    screen "Settings"
      untagged interactive node: node=214 role=Button actions=[onClick] bounds=Rect.fromLTRB(48.0, 1620.0, 432.0, 1668.0) text="Change password"

    screen "Members create invite"
      untagged interactive node: node=337 role=Button actions=[onClick] bounds=Rect.fromLTRB(48.0, 900.0, 432.0, 948.0) text="7 days"
```

The list the run prints is this task's work list; the screens, the node ids and the bounds are this machine's. `PASSED` on this first run is possible too: it means every task tagged every control the audit composes, and the work list is empty.

Either way, before fixing anything, see the audit fail on a control **inside** a screen, so that a green run later means something. Take the tag off Inventories' **Refresh**, run the audit, then put the file back:

```bash
grep -c 'testTag(Tags.INVENTORIES_REFRESH)' shared/src/commonMain/kotlin/com/taldro/app/ui/screens/InventoriesScreen.kt
sed -i 's/\.testTag(Tags\.INVENTORIES_REFRESH)//' shared/src/commonMain/kotlin/com/taldro/app/ui/screens/InventoriesScreen.kt
./gradlew --no-daemon :androidApp:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.taldro.app.android.TestTagAuditTest
git restore shared/src/commonMain/kotlin/com/taldro/app/ui/screens/InventoriesScreen.kt
git status --porcelain shared/src/commonMain/kotlin/com/taldro/app/ui/screens/InventoriesScreen.kt
```

Expected: `1`; then `BUILD FAILED` with the first run's list plus, under each of `screen "Inventories"`, `screen "Inventories create"` and `screen "Inventories join"`, the line

```
      untagged interactive node: node=… role=Button actions=[onClick] bounds=… text="Refresh"
```

and `git status` printing nothing after the restore. The button sits directly under `inventories.root`, which is exactly the case the audit exists for: a tag on a container with no action covers none of its children (the `walk` KDoc). If `Refresh` is not named, stop: the walk is not reaching the inside of a screen, and a green run would prove nothing.

Fix every line of the first run's list by its class, then re-run until the test passes:

1. **A control spec section 4 names but the screen never tagged.** Put the modifier on the control, and when the constant itself is missing add it to `object Tags` (and to `Tags.all`, which `TagsTest` checks). Spec 4.8's `settings.passwordSave` is the shape:

```kotlin
// shared/ui/TestTags.kt, beside the other Settings constants, when it is not there yet
const val SETTINGS_PASSWORD_SAVE = "settings.passwordSave"
```

```kotlin
// shared/ui/screens/SettingsScreen.kt
Button(
    onClick = vm::savePassword,
    enabled = !state.passwordBusy,
    modifier = Modifier.fillMaxWidth().height(56.dp).testTag(Tags.SETTINGS_PASSWORD_SAVE),
) { Text("Change password") }
```

2. **A control spec section 4 does not name.** It is a control the design did not intend: either it belongs to a row (`<screen>.<element>.<qualifier>`, the qualifier a server id or a zero-based position, never a tag value or a name) and gets a builder in `Tags`, or it duplicates a `ThumbBar` action and must go — the thumb rules of spec 3.3 put every primary and destructive action in the bar. Record which of the two the fix was in the PR description. A control the spec describes never lands here because its tag went missing: the scrim behind the sheet, whose tap dismisses it, is `resolve.scrim`, the sheet's drag handle, whose drag and whose `Expand` action take the sheet to full height (3.3), is `resolve.handle`, and the Inventories reason line's **Dismiss** is `inventories.reasonDismiss` — all three class 1.

3. **A Compose-provided node that is interactive but is not a control**, for example a clickable `Card` wrapping an already-tagged row: the `Card` carries the `OnClick`, and the tag sits on a `Row` the user never presses by itself. Tag the outermost node the user actually presses (then the inner one inherits it), and delete the inner `clickable` if it is redundant:

```kotlin
// Before: the Card's OnClick has no tag, and no tagged control encloses it.
Card(onClick = { onOpen(item.id) }) {
    Row(Modifier.testTag(Tags.browseRow(item.id))) { Text(item.name) }
}

// After: the tag is on the node that takes the press, and the Row inherits it.
Card(onClick = { onOpen(item.id) }, modifier = Modifier.testTag(Tags.browseRow(item.id))) {
    Row { Text(item.name) }
}
```

4. **A duplicate testTag on one screen.** Two nodes carry the same string: keep it on the one the flows tap and give the other its own name from spec section 4, or remove it. A node carries exactly one tag (Global Constraints), so a positional and an id-qualified tag on the same node is never the answer.

Re-run the command above after each round. Expected when the list is empty:

```
com.taldro.app.android.TestTagAuditTest > everyRouteCarriesATestTagOnEveryInteractiveNode[emulator-5554] PASSED
BUILD SUCCESSFUL
```

- [ ] **Step 5: The whole instrumented suite, then commit**

```bash
./gradlew --no-daemon :androidApp:connectedDebugAndroidTest
```

Expected: `BUILD SUCCESSFUL`, and

```bash
grep -ho 'tests="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
  androidApp/build/outputs/androidTest-results/connected/debug/*.xml
grep -ho 'classname="[^"]*"' \
  androidApp/build/outputs/androidTest-results/connected/debug/*.xml | sort -u
```

prints `failures="0" errors="0"` and **four** `classname=` values — `SmokeTest` (task 1), `DebugInjectorTest` (task 5), `GraphScopeTest` (task 3, `leavingAGraphClearsItsDestinationsViewModels`) and this task's `TestTagAuditTest` — and not `FakeTaldroServerTest`, which Step 4(a) keeps off this source set. Do not pin the `tests="N"` total: the JUnit attribute counts `@Test` **methods**, not classes, and earlier tasks grow their classes without telling this one (`DebugInjectorTest` is at eight methods on `main` today, not the six an older draft of this file assumed, because task 5 added `delay_ms` as a string extra and as an int extra). What the gate asserts is `failures="0" errors="0"` and those four `classname=` values, each present and green.

This is the run Step 4(b) cannot stand in for: the four classes share one process and one `TaldroApplication`, in whatever order the runner finds them. `SmokeTest` and the audit each install their own `DebugGraph.engineOverride` and launch with a `base_url` no other launch has used; `DebugInjectorTest` launches with no extras and no override. Each gets a graph over its own engine only because task 7's `graph(extras)` builds a new graph whenever the extras change (Step 1's grep). If the audit passes alone and fails here on `awaitTag(Tags.SIGNIN_ROOT)` or right after sign-in, look there first.

```bash
./gradlew --no-daemon ktlintFormat --no-build-cache
./gradlew --no-daemon ktlintCheck detekt :androidApp:verifyReleaseManifest
cd ..
git add app/androidApp app/shared
git commit -m "test(app): testTag audit over every route"
```

Expected: `BUILD SUCCESSFUL` from both, the second with `verifyReleaseManifest: AndroidManifest.xml is clean`, then one commit. `ktlintFormat` runs alone because nothing orders it before `ktlintCheck`, and the test file above is not in `ktlint_official` layout throughout (chained calls, multiline expressions), so in one invocation the check can run first and fail on what the format would have rewritten. It runs without the build cache because a cache hit restores the format task's report without rewriting a single file.

- [ ] **Step 6: The runner's final form**

Replace `app/e2e/run.sh` with the version below. It keeps task 1's steps 1 and 6, step 2 with the `leaveApksInstalledAfterRun` property task 3 put on it, task 3's exports, `select_flows`, `run_maestro` (with its `--device`) and `seed.sh` calls by name **and task 12's step-4a `set_scene_image` block verbatim**, and completes them: pass 1 over every flow (or the `--flows` subset), pass 2 with `07` and `08` together against `e2e-<RUN_ID>-p2` at `FORCE_NO_INDEX=true`, the collection into `out/<RUN_ID>/`, `report.md`, and the teardown including user b. Before overwriting, `diff` the merged file against the version below and check that nothing the merged file has is missing here — a wholesale replacement is how a line an earlier task appended (task 12's step 4a is exactly that) gets lost without anything failing loudly.

```bash
#!/usr/bin/env bash
# The end-to-end runner (spec 9.5), invoked by `mise run app:e2e`.
#   app/e2e/run.sh [--flows 04,07] [--skip-build]
# 1 emulator, 2 install + instrumented tests, 3 seed pass 1, 4 Maestro pass 1 (4a: the virtual scene poster when
# flow 09 runs), 5 seed pass 2 + Maestro pass 2
# (FORCE_NO_INDEX=true over flows 07 and 08), 6 collect, 7 teardown; then out/<RUN_ID>/report.md.
# On any failure nothing is torn down: the inventories and both throwaway users are left and named in the report.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
E2E_DIR="$ROOT/app/e2e"
# shellcheck source=lib.sh
. "$E2E_DIR/lib.sh"

FLOWS=""
SKIP_BUILD=0

usage() {
  cat <<'EOF'
usage: app/e2e/run.sh [--flows LIST] [--skip-build]
  --flows LIST   comma-separated flow numbers for pass 1 (e.g. 04,07); default: every flow.
                 Pass 2 (FORCE_NO_INDEX=true) runs when the list is empty or names 07 or 08.
  --skip-build   reuse the installed debug APK: skip Gradle (install and instrumented tests)
Environment: TALDRO_E2E_BASE_URL (origin), TALDRO_E2E_SEED_TOKEN (both from .env.e2e),
             RUN_ID (default: UTC timestamp). Output: app/e2e/out/<RUN_ID>/ (report.md first).
EOF
}

while [ $# -gt 0 ]; do
  case "$1" in
    --flows) FLOWS="$2"; shift 2 ;;
    --flows=*) FLOWS="${1#--flows=}"; shift ;;
    --skip-build) SKIP_BUILD=1; shift ;;
    -h|--help) usage; exit 0 ;;
    *) usage; die "unknown argument: $1" ;;
  esac
done

if [ -f "$ROOT/.env.e2e" ]; then
  set -a
  # shellcheck disable=SC1091
  . "$ROOT/.env.e2e"
  set +a
fi

RUN_ID="${RUN_ID:-$(date -u +%Y%m%dT%H%M%SZ)}"
export RUN_ID
OUT_DIR="$E2E_DIR/out/$RUN_ID"
mkdir -p "$OUT_DIR/maestro"
log "run $RUN_ID (flows: ${FLOWS:-all}, skip-build: $SKIP_BUILD) -> $OUT_DIR"

: "${TALDRO_E2E_BASE_URL:?set TALDRO_E2E_BASE_URL — see .env.e2e.example}"
: "${TALDRO_E2E_SEED_TOKEN:?set TALDRO_E2E_SEED_TOKEN — see .env.e2e.example}"
export TALDRO_E2E_BASE_URL TALDRO_E2E_SEED_TOKEN OUT_DIR # seed.sh reads these three and RUN_ID
API="$TALDRO_E2E_BASE_URL/api/v1"
for tool in curl jq python3 maestro qrencode; do
  command -v "$tool" >/dev/null 2>&1 || die "$tool is not on PATH (prerequisites: app/e2e/README.md)"
done

STATUS=0
PASS1_FILES=()
PASS2_RAN=0

note() { printf '%s\n' "$*" >>"$OUT_DIR/notes.txt"; }

# The pass-1 flow files in file-name order: every numbered flow, or only the ones --flows names.
select_flows() {
  local dir="$E2E_DIR/flows" number match
  if [ -z "$FLOWS" ]; then
    find "$dir" -maxdepth 1 -name '[0-9]*.yaml' | sort
    return 0
  fi
  for number in $(printf '%s' "$FLOWS" | tr ',' ' '); do
    match="$(find "$dir" -maxdepth 1 -name "${number}-*.yaml" | sort)"
    [ -n "$match" ] || die "no flow file matches '${number}-*.yaml' in $dir"
    printf '%s\n' "$match"
  done
}

# run_maestro <label> <env-file> <flow-file>...
# Maestro takes variables as -e pairs, so the seed exports are read from the env file rather than the shell.
# MAESTRO_EXTRA_ENV holds space-separated KEY=VALUE pairs appended after them (pass 2's FORCE_NO_INDEX).
run_maestro() {
  local label="$1" env_file="$2"
  shift 2
  [ -f "$env_file" ] || die "$env_file does not exist (seed.sh did not write it)"
  local args=() line key value extra
  while IFS= read -r line; do
    line="${line#export }"
    case "$line" in ''|'#'*) continue ;; esac
    key="${line%%=*}"
    value="${line#*=}"
    value="${value%\"}"
    value="${value#\"}"
    args+=(-e "${key}=${value}")
  done <"$env_file"
  for extra in ${MAESTRO_EXTRA_ENV:-}; do
    args+=(-e "$extra")
  done
  local shots="$OUT_DIR/maestro/$label"
  mkdir -p "$shots/debug"
  log "$label: maestro test over $# flow file(s)"
  # Run from the screenshot directory so takeScreenshot lands there; the flow paths are absolute.
  (cd "$shots" && maestro --device "$ANDROID_SERIAL" test "${args[@]}" --format junit \
    --output "$shots/report.xml" --debug-output "$shots/debug" "$@")
}

# Pass 2 exists for the two index-sensitive flows only (spec 9.4).
pass2_wanted() {
  [ -z "$FLOWS" ] && return 0
  case ",$FLOWS," in
    *,07,*|*,08,*) return 0 ;;
  esac
  return 1
}

ran_flow_02() {
  local file
  for file in ${PASS1_FILES[@]+"${PASS1_FILES[@]}"}; do
    case "$file" in */02-*.yaml) return 0 ;; esac
  done
  return 1
}

# One markdown bullet per flow, from Maestro's JUnit report: one <testsuite> for the device and one <testcase> per
# flow, named by the flow's `name:` or else by its file name without `.yaml`.
flow_summary() {
  local xml="$1"
  if [ ! -f "$xml" ]; then
    printf -- '- not run\n'
    return 0
  fi
  python3 - "$xml" <<'PY'
import sys
import xml.etree.ElementTree as ET

root = ET.parse(sys.argv[1]).getroot()
for case in root.iter('testcase'):
    failed = case.find('failure') is not None or case.get('status') in ('ERROR', 'CANCELED', 'STOPPED')
    print(f"- {'FAIL' if failed else 'PASS'} {case.get('name', '?')}")
PY
}

# Every inventory the seed owner can see whose name starts with e2e-, one "<name> <id>" per line. An empty answer is
# what "nothing left behind" looks like, so a call that does not end in 200 returns 1 instead of printing nothing.
seed_owner_inventories() {
  local body code status=0
  body="$(mktemp)"
  code="$(curl_status "$body" "$API/inventories" -H "authorization: Bearer $TALDRO_E2E_SEED_TOKEN")"
  if [ "$code" != "200" ]; then
    log "leftover check: GET /inventories answered $code"
    rm -f "$body"
    return 1
  fi
  jq -r '.[] | select(.name | startswith("e2e-")) | "\(.name) \(.id)"' "$body" || status=$?
  rm -f "$body"
  return "$status"
}

# curl_status <body-file> <curl-args>...: one API call; prints its HTTP status and leaves the body in <body-file>.
# Any call can answer 503 `unavailable` with Retry-After while the server is at capacity (API 0.2.0) — the teardown's
# POST /auth/login, DELETE /me and GET /inventories included. That is a wait, not a refusal: sleep as long as it
# says and ask again, five attempts in all.
curl_status() {
  local out="$1" code delay attempt
  shift
  for attempt in 1 2 3 4 5; do
    code="$(curl -sS -o "$out" -D "$out.headers" -w '%{http_code}' "$@")" || code="000"
    if [ "$code" != "503" ] || [ "$attempt" -eq 5 ]; then break; fi
    delay="$(tr -d '\r' <"$out.headers" | awk 'tolower($1) == "retry-after:" { print $2 }' | tail -n 1)"
    log "teardown: 503 unavailable (attempt $attempt of 5); asking again in ${delay:-1}s"
    sleep "${delay:-1}"
  done
  rm -f "$out.headers"
  printf '%s' "$code"
}

# Spec 9.5 step 7: the account flow 02 registered. Idempotent — a 401 on login means it is already gone.
# A failure returns 1 rather than dying, so step 7 notes it and the report is still written.
teardown_user_b() {
  local email="${E2E_EMAIL_B:-}" password="${E2E_PASSWORD:-}" body token code
  if ! ran_flow_02; then
    log "teardown: flow 02 did not run; no user b was registered"
    return 0
  fi
  if [ -z "$email" ] || [ -z "$password" ]; then
    log "teardown: E2E_EMAIL_B / E2E_PASSWORD missing from env.pass1"
    return 1
  fi
  body="$(mktemp)" # the login answer carries a token: keep it out of out/<RUN_ID>/
  code="$(curl_status "$body" -X POST "$API/auth/login" -H 'content-type: application/json' \
    -d "$(jq -nc --arg e "$email" --arg p "$password" '{email:$e,password:$p,token_name:"e2e teardown"}')")"
  token="$(jq -r '.token // empty' "$body" 2>/dev/null || true)"
  rm -f "$body"
  case "$code" in
    200) ;;
    401)
      log "teardown: $email is already gone (login refused)"
      return 0
      ;;
    *)
      log "teardown: POST /auth/login for $email answered $code"
      return 1
      ;;
  esac
  if [ -z "$token" ]; then
    log "teardown: POST /auth/login for $email answered 200 without a token"
    return 1
  fi
  code="$(curl_status "$OUT_DIR/teardown-user-b.json" -X DELETE "$API/me" \
    -H "authorization: Bearer $token" -H 'content-type: application/json' \
    -d "$(jq -nc --arg p "$password" '{password:$p}')")"
  if [ "$code" != "204" ]; then
    log "teardown: DELETE /me for $email answered $code (body: $OUT_DIR/teardown-user-b.json)"
    return 1
  fi
  log "teardown: deleted $email"
}

write_report() {
  local leftovers="$1" result="PASS" aapt2 apk badging="unknown"
  [ "$STATUS" -eq 0 ] || result="FAIL (exit $STATUS)"
  apk="$ROOT/app/androidApp/build/outputs/apk/debug/androidApp-debug.apk"
  aapt2="$(find "$SDK/build-tools" -maxdepth 2 -name aapt2 | sort -V | tail -n 1)"
  if [ -n "$aapt2" ] && [ -f "$apk" ]; then
    badging="$("$aapt2" dump badging "$apk" |
      sed -n "1s/.*name='\([^']*\)'.*versionName='\([^']*\)'.*/\1 \2/p")"
  fi
  {
    printf '# taldro app e2e run %s\n\n' "$RUN_ID"
    printf '| | |\n|---|---|\n'
    printf '| result | %s |\n' "$result"
    printf '| base URL | %s |\n' "$TALDRO_E2E_BASE_URL"
    printf '| commit | %s |\n' "$(git -C "$ROOT" rev-parse --short HEAD)"
    printf '| debug APK | %s |\n' "$badging"
    printf '| emulator | %s on %s |\n' "$AVD_NAME" "$ANDROID_SERIAL"
    printf '| pass 1 flows | %s |\n' "${FLOWS:-all}"
    printf '| pass 2 | %s |\n' "$([ "$PASS2_RAN" -eq 1 ] && echo 'flows 07 and 08, FORCE_NO_INDEX=true' || echo 'not run')"
    # `tests` counts @Test methods, not classes, and earlier tasks grow their classes: the heading names
    # the classes and the line below carries failures/errors, so no method total is baked in here.
    printf '\n## Instrumented tests (SmokeTest, DebugInjectorTest, GraphScopeTest, TestTagAuditTest)\n\n'
    { grep -ho 'tests="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
      "$ROOT/app/androidApp/build/outputs/androidTest-results/connected/debug/"*.xml 2>/dev/null ||
      printf 'not run (--skip-build)\n'; } | sed 's/^/    /'
    printf '\n## Pass 1\n\n'
    flow_summary "$OUT_DIR/maestro/pass1/report.xml"
    printf '\n## Pass 2 (FORCE_NO_INDEX=true, e2e-%s-p2)\n\n' "$RUN_ID"
    flow_summary "$OUT_DIR/maestro/pass2/report.xml"
    printf '\n## Teardown\n\n'
    if [ -z "$leftovers" ]; then
      printf 'No `e2e-*` inventory is left on %s.\n' "$TALDRO_E2E_BASE_URL"
    else
      printf 'Left in place for inspection:\n\n%s\n' "$(printf '%s\n' "$leftovers" | sed 's/^/    /')"
    fi
    if [ -f "$OUT_DIR/notes.txt" ]; then
      printf '\n## Notes\n\n%s\n' "$(sed 's/^/    /' "$OUT_DIR/notes.txt")"
    fi
    printf '\n## Not covered by this run\n\n'
    printf '%s\n' \
      '- The physical NFC read path. NFC cannot be emulated: every tag in this run was injected through' \
      '  `taldro-debug://scan` or the debug broadcast, which enters `InjectedTagScanner` and from there the same' \
      '  pipeline as a tap. The read path stays untested until a phone exists.' \
      '- The camera permission rationale (flow 05 answers the system dialog; the denied branch is not driven).' \
      '- No flow drives the `Elsewhere`, `Several` or `Failed` sheet, the also-elsewhere chip,' \
      '  attach-to-existing (`Browse` in `AttachTarget` mode) or `photo.retake` / `photo.pick`; none drags' \
      '  `resolve.handle` to take the sheet to full height (`TestTagAuditTest` expands it through the' \
      '  accessibility action, so the drag itself is what stays untested); and none taps' \
      '  `tape.row.rename.<n>` or `tape.row.retry.<n>`. `TestTagAuditTest` composes and audits every one of' \
      '  them and `commonTest` covers the behaviour (spec 9.4): what is missing is the on-device path.' \
      '- Members beyond opening the screen and the invite panel, covered by `MembersViewModelTest`.'
    printf '\nArtefacts: `%s` (screenshots under `maestro/pass1/`, `maestro/pass2/`).\n' "$OUT_DIR"
  } >"$OUT_DIR/report.md"
  log "report: $OUT_DIR/report.md"
}

# 1. Emulator
ensure_sdk
ensure_avd
ensure_emulator

# 2. Build, install, instrumented tests (SmokeTest, DebugInjectorTest, TestTagAuditTest). AGP uninstalls the app a
# connected run tested once the run is over unless leaveApksInstalledAfterRun is set, and the Maestro passes below
# launch that installed app.
if [ "$SKIP_BUILD" -eq 0 ]; then
  log "step 2: installDebug + connectedDebugAndroidTest on $ANDROID_SERIAL"
  (cd "$ROOT/app" && ./gradlew --no-daemon :androidApp:installDebug :androidApp:connectedDebugAndroidTest \
    -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true) ||
    { STATUS=$?; note "step 2 (instrumented tests) failed with exit $STATUS"; }
else
  log "step 2 skipped (--skip-build)"
fi

# 3. Seed pass 1
if [ "$STATUS" -eq 0 ]; then
  log "step 3: seed.sh pass1"
  "$E2E_DIR/seed.sh" pass1 || { STATUS=$?; note "step 3 (seed pass 1) failed with exit $STATUS"; }
fi

# 4. Maestro pass 1
if [ "$STATUS" -eq 0 ]; then
  set -a
  # shellcheck disable=SC1091
  . "$OUT_DIR/env.pass1"
  set +a
  FLOW_LIST="$(select_flows)" # select_flows dies on an unknown number, and set -e propagates that here
  while IFS= read -r flow_file; do
    [ -n "$flow_file" ] && PASS1_FILES+=("$flow_file")
  done <<<"$FLOW_LIST"
  # 4a. The virtual scene poster (task 12). Setting it restarts the emulator, so only do it for flow 09.
  if [ -z "$FLOWS" ] || printf ',%s,' "$FLOWS" | grep -q ',09,'; then
    set_scene_image "$E2E_DIR/qr/$RUN_ID.png"
  fi
  log "step 4: pass 1 over ${#PASS1_FILES[@]} flow file(s)"
  MAESTRO_EXTRA_ENV="" run_maestro pass1 "$OUT_DIR/env.pass1" "${PASS1_FILES[@]}" ||
    { STATUS=$?; note "step 4 (Maestro pass 1) failed with exit $STATUS"; }
fi

# 5. Seed pass 2 and run the two index-sensitive flows against it with the index disabled
if [ "$STATUS" -eq 0 ] && pass2_wanted; then
  log "step 5: seed.sh pass2, then flows 07 and 08 with FORCE_NO_INDEX=true"
  "$E2E_DIR/seed.sh" pass2 || { STATUS=$?; note "step 5 (seed pass 2) failed with exit $STATUS"; }
  if [ "$STATUS" -eq 0 ]; then
    set -a
    # shellcheck disable=SC1091
    . "$OUT_DIR/env.pass2"
    set +a
    MAESTRO_EXTRA_ENV="FORCE_NO_INDEX=true" run_maestro pass2 "$OUT_DIR/env.pass2" \
      "$E2E_DIR/flows/07-open-known-tag.yaml" "$E2E_DIR/flows/08-rapid-add.yaml" ||
      { STATUS=$?; note "step 5 (Maestro pass 2) failed with exit $STATUS"; }
    PASS2_RAN=1
  fi
fi

# 6. Collect
log "step 6: collecting logcat, the instrumented report and the Maestro output"
"$ADB" -s "$ANDROID_SERIAL" logcat -d >"$OUT_DIR/logcat.txt" || true
if [ -d "$ROOT/app/androidApp/build/reports/androidTests/connected" ]; then
  mkdir -p "$OUT_DIR/instrumented"
  cp -r "$ROOT/app/androidApp/build/reports/androidTests/connected/." "$OUT_DIR/instrumented/"
fi
if [ -d "$HOME/.maestro/tests" ]; then
  for run_dir in $(find "$HOME/.maestro/tests" -maxdepth 1 -mindepth 1 -type d -newer "$OUT_DIR" | sort); do
    cp -r "$run_dir" "$OUT_DIR/maestro/$(basename "$run_dir")"
  done
fi

# 7. Teardown, unless something failed
LEFTOVERS=""
if [ "$STATUS" -eq 0 ]; then
  log "step 7: teardown"
  "$E2E_DIR/seed.sh" teardown || { STATUS=$?; note "step 7 (seed.sh teardown) failed with exit $STATUS"; }
  teardown_user_b || { STATUS=$?; note "step 7 (user b teardown) failed with exit $STATUS"; }
  if ! LEFTOVERS="$(seed_owner_inventories)"; then
    STATUS=1
    LEFTOVERS="unknown: GET /inventories failed, so the leftover check did not run"
    note "step 7 (leftover check) could not list the seed owner's inventories"
  elif [ -n "$LEFTOVERS" ]; then
    STATUS=1
    note "teardown left inventories behind:"
    note "$LEFTOVERS"
  fi
else
  LEFTOVERS="$(seed_owner_inventories)" ||
    LEFTOVERS="unknown: GET /inventories failed, so the leftover check did not run"
  log "a step failed: leaving every e2e-$RUN_ID* inventory and both throwaway users in place"
  note "nothing was torn down; the users e2e-$RUN_ID-a@taldro.test and e2e-$RUN_ID-b@taldro.test also remain"
fi

write_report "$LEFTOVERS"

if [ "$STATUS" -eq 0 ]; then
  log "run $RUN_ID: OK"
else
  log "run $RUN_ID: FAILED (exit $STATUS); see $OUT_DIR/report.md"
fi
exit "$STATUS"
```

```bash
chmod +x app/e2e/run.sh
bash -n app/e2e/run.sh && shellcheck app/e2e/run.sh || true
```

Expected: `bash -n` prints nothing. `shellcheck` is pinned by `.mise.toml` (for `workflows:lint`), so `mise install` put it on `PATH`; expect no warnings above `info` (the `# shellcheck disable=SC1091` comments cover the sourced env files).

- [ ] **Step 7: `app/e2e/README.md`**

Create `app/e2e/README.md`:

````markdown
# app/e2e — the end-to-end suite

Maestro flows driving the **debug** app (`com.taldro.app.debug`) on the headless
`taldro-e2e` emulator against a real API, plus the instrumented tests that run
before them. It runs on a developer machine before an app PR merges, never in
CI: the CI runners have no KVM (delivery design section 7).

## Prerequisites

- The Android SDK with `platform-tools`, `cmdline-tools;latest`,
  `platforms;android-36`, `build-tools;36.0.0`, `emulator` and
  `system-images;android-36;google_apis_playstore;x86_64`, plus `/dev/kvm`.
  `ANDROID_HOME` is not exported by any profile here: `lib.sh` falls back to
  `~/Android/Sdk` and exports it for Gradle, and `app/local.properties`
  (`sdk.dir=…`, gitignored) makes a bare `./gradlew` work.
- The AVD, created once:
  `echo no | "$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager" create avd -n taldro-e2e -k "system-images;android-36;google_apis_playstore;x86_64" -d pixel_6`
- `mise install` (java, ktlint, maestro), and on `PATH`: `curl`, `jq`,
  `python3`, and `qrencode` for the QR poster flow 09 scans.
- `.env.e2e` at the repository root, copied from `.env.e2e.example`:
  `TALDRO_E2E_BASE_URL` (an origin, no `/api/v1`) and `TALDRO_E2E_SEED_TOKEN`
  (Bitwarden item "taldro staging seed owner", AI Access collection).
  Optional `RUN_ID` names the run; the default is a UTC timestamp.

## Running it

```bash
mise run app:e2e                       # everything: both passes, then teardown
app/e2e/run.sh --flows 04,07           # one task's gate: those pass-1 flows
app/e2e/run.sh --flows 07,08           # …and pass 2, which 07 and 08 trigger
app/e2e/run.sh --skip-build            # reuse the installed APK: no Gradle
```

`app/e2e/verify-lookup-encoding.sh` is the one script that is not part of a
run and takes no `RUN_ID`: spec 11.6's standalone check that a QR payload with
`/`, `?`, `#` and a space round-trips through both `GET …/lookup/{tag}` routes
as one percent-encoded segment. Source `.env.e2e` first; it creates one
`client-spike-<stamp>` inventory and deletes it again unless a check failed.

`--skip-build` needs `com.taldro.app.debug` on the emulator. A run of
`connectedDebugAndroidTest` outside `run.sh` uninstalls it when it finishes
(AGP's default), so after one, `./gradlew :androidApp:installDebug` first.

Staging (`TALDRO_E2E_BASE_URL=https://staging.api.taldro.com`) is what a green
run means. The fallback is a local API: `docker compose -f compose.test.yml up
-d`, `TALDRO_E2E_BASE_URL=http://10.0.2.2:8090`, and the seed token is the one
`POST /auth/register` returns for the first user of that fresh database. A run
against a local API is reported as such, never as a staging run.

## What a run does (spec 9.5)

1. Boots `taldro-e2e` headless (`-no-window -no-audio -no-boot-anim -gpu
   swiftshader_indirect -camera-back virtualscene`) unless it is already up.
2. `:androidApp:installDebug :androidApp:connectedDebugAndroidTest` —
   `SmokeTest`, `DebugInjectorTest` and `TestTagAuditTest`, all against
   `FakeTaldroServer`; no API needed. It passes
   `android.injected.androidTest.leaveApksInstalledAfterRun=true`, so the
   app the flows launch is still installed afterwards.
3. `seed.sh pass1`: sweeps `e2e-*` inventories older than a day, creates
   `e2e-<RUN_ID>` and `e2e-<RUN_ID>-other`, invites and registers the
   throwaway user, seeds the fixture shelf, renders `qr/<RUN_ID>.png`, writes
   `out/<RUN_ID>/env.pass1`.
4. Pass 1: when flow `09` is in the run, `set_scene_image` points the virtual
   scene at `qr/<RUN_ID>.png` (which restarts the emulator, so it happens
   once, before the flows); then `maestro test` over the flow files, each
   variable handed over as `-e KEY=VALUE` from `env.pass1`.
5. `seed.sh pass2`: `e2e-<RUN_ID>-p2` with the same fixtures, then flows `07`
   and `08` together with `-e FORCE_NO_INDEX=true`, so the local tag index and
   the pure network path are both exercised on every run.
6. Collects the Maestro screenshots and report, the instrumented report and
   `adb logcat -d` into `out/<RUN_ID>/`, and writes `report.md`.
7. Teardown, only when everything passed: the throwaway user's owned
   inventories, then that account, then user b's account when flow 02 ran,
   then every `e2e-<RUN_ID>*` inventory as the seed owner. **On any failure
   nothing is deleted** and `report.md` names what is left.

## The flows

| File | Covers |
|---|---|
| `subflows/sign-in.yaml` | `launchApp clearState` with `base_url` / `force_no_index`, sign in, pick `E2E_INVENTORY_ID`, assert `scan.state` = `Idle`. Every flow but `01` and `02` starts with it. |
| `01-login.yaml` | SignIn → Inventories → Scan |
| `02-register-invite.yaml` | registration with an invite code (creates user b) |
| `03-create-inventory.yaml` | the inventory chip, create, switch back |
| `04-create-item-properties.yaml` | unknown tag → create → Item → a property |
| `05-photo.yaml` | camera permission, shutter, confirm, the image header |
| `06-link-unknown-tag.yaml` | create from the sheet, re-scan resolves `Here` |
| `07-open-known-tag.yaml` | `Here` → Open, the crumb, the double-read flash (index and no-index) |
| `08-rapid-add.yaml` | Stow: six scans, the refusal rows, Undo, the cycle refusal (index and no-index) |
| `09-qr-virtual-scene.yaml` | the real camera pipeline against the poster QR |
| `10-move-item.yaml` | Move through the Browse picker, the crumb after the re-fetch |
| `11a-restore.yaml` | Browse trash restore and the `TrashedHere` sheet |
| `11b-trash-item.yaml` | Trash from Item, restore, the trash tab |
| `12-logout.yaml` | Settings → Sign out → SignIn |
| `13-create-and-tag.yaml` | create an item with no tag from Browse, type a tag on Item, scan it back |

Flows select by `id:` only and assert on `scan.state`, `resolve.variant`,
`tape.row.status.*`, `*.errorCode` and the ids the runner exports — never on
copy. Tags are injected with `openLink: taldro-debug://scan?tag=…`; Maestro
has no shell step, so the deep link, not the broadcast, is what a flow uses.

## Output

```
app/e2e/out/<RUN_ID>/
  report.md          result, commit, APK, per-flow pass/fail, teardown, what is untested
  notes.txt          which step failed and what teardown left, repeated under report.md's Notes
  env.pass1 env.pass2  the seeded ids and credentials handed to Maestro
  maestro/pass1/     report.xml, debug/ (commands, screenshots), takeScreenshot output
  maestro/pass2/     the same for the FORCE_NO_INDEX pass
  maestro/<timestamp>/  Maestro's own ~/.maestro/tests/ directories from this run, copied in
  instrumented/      the connectedDebugAndroidTest HTML report
  teardown-user-b.json  the DELETE /me answer, when flow 02 ran and user b was still there
  logcat.txt         adb logcat -d after the passes
  emulator.log emulator.pid  when this run booted the emulator itself
```

## PR convention

An app PR is merged only after a green run. Put in the description:

- the `RUN_ID` and the base URL (say so when it was a local API);
- the `report.md` table, pasted;
- the screenshots from `app/e2e/out/<RUN_ID>/maestro/pass1/` (and `pass2/`)
  for the flows the task touches, attached to the PR;
- for a task with a flow gate, the exact `run.sh --flows …` command.

`out/` and `qr/` are gitignored; attach the files, never commit them.

## What this suite does not test

- **The physical NFC read path.** NFC cannot be emulated. Every tag is
  injected and enters `InjectedTagScanner`, from there the same
  `CompositeTagScanner`, pipeline, hygiene, routing and dedupe as a tap — but
  `NfcTagScanner`'s reader mode itself is untested until a phone exists. Every
  report repeats this.
- The camera permission **denied** branch (`scan.cameraPermission`,
  `scan.cameraSettings`); flow 05 answers the system dialog with allow.
- **Controls no flow drives.** `TestTagAuditTest` composes and audits every
  one of them (so none can lose its testTag unnoticed) and `commonTest`
  covers the behaviour, but nothing exercises them against a real API: the
  `Elsewhere` (`resolve.switch`), `Several` (`resolve.match.<n>`) and
  `Failed` (`resolve.retry`, `resolve.errorCode`) sheet variants; the
  also-elsewhere chip (`resolve.elsewhereChip`); attach-to-existing
  (`resolve.attach` → `Browse` in `AttachTarget` mode); and `photo.retake` /
  `photo.pick` (flow `05` shutters and confirms).
- **The drag on `resolve.handle`** that takes the sheet from its 45 % height
  to full height (spec 3.3). `TestTagAuditTest` expands the sheet through the
  handle's accessibility action and audits it expanded, so the tag and the
  action are covered; the gesture itself is not driven by anything.
- **Controls a flow composes but never touches.** Flow `08` raises the Stow
  refusal banner (`stow.banner`, `stow.bannerSwitch`) with the foreign tag
  and creates a row with a rename field, but asserts only on
  `tape.row.status.*`; `tape.row.rename.<n>` and `tape.row.retry.<n>` are
  never tapped by any flow.
- `Members` beyond opening the screen and the invite panel, covered by
  `MembersViewModelTest` in v1.
- Viewer role variants: those controls are not composed, so neither the flows
  nor `TestTagAuditTest` see them.
````

```bash
git add app/e2e
git commit -m "chore(app): complete the e2e runner with both passes, the report and teardown"
```

- [ ] **Step 8: Gate, part 1 — the audit through the runner**

```bash
(cd app && ./gradlew --no-daemon :androidApp:installDebug)
mise run app:e2e -- --skip-build
```

(`--skip-build` reuses the installed APK and the audit itself already ran in step 5, so this checks the wiring. Step 5's `connectedDebugAndroidTest` uninstalled the app it tested when it finished — AGP's default, which `run.sh`'s step 2 overrides — hence the `installDebug` first.) Then the real thing:

```bash
cd "$(git rev-parse --show-toplevel)"
"$HOME/Android/Sdk/platform-tools/adb" -s emulator-5554 uninstall com.taldro.app.debug || true
RUN_ID=audit-$(date -u +%H%M%S) mise run app:e2e
```

Expected, on the console, among `seed.sh`'s own lines and Gradle's and Maestro's output:

```
[e2e] run audit-140000 (flows: all, skip-build: 0) -> …/app/e2e/out/audit-140000
[e2e] emulator emulator-5554 already running
[e2e] step 2: installDebug + connectedDebugAndroidTest on emulator-5554
[e2e] step 3: seed.sh pass1
[e2e] restarting the emulator with poster …/app/e2e/qr/audit-140000.png
[e2e] booting taldro-e2e headless (log: …/app/e2e/out/audit-140000/emulator.log)
[e2e] emulator emulator-5554 booted after 40s
[e2e] step 4: pass 1 over 14 flow file(s)
[e2e] pass1: maestro test over 14 flow file(s)
[e2e] step 5: seed.sh pass2, then flows 07 and 08 with FORCE_NO_INDEX=true
[e2e] pass2: maestro test over 2 flow file(s)
[e2e] step 6: collecting logcat, the instrumented report and the Maestro output
[e2e] step 7: teardown
[e2e] teardown: e2e-audit-140000-b@taldro.test is already gone (login refused)
[e2e] report: …/app/e2e/out/audit-140000/report.md
[e2e] run audit-140000: OK
```

```bash
sed -n '1,45p' app/e2e/out/audit-*/report.md
```

Expected: `| result | PASS |`, `failures="0" errors="0"` under the instrumented heading (the `tests="N"` total is whatever the four classes add up to that day — Step 5), fourteen `- PASS` bullets under "Pass 1", two under "Pass 2", and "No `e2e-*` inventory is left". The `09-qr-virtual-scene` bullet is the one that proves the step-4a poster survived the `run.sh` replacement; if it reads `- FAIL`, check that the poster exists (`ls app/e2e/qr/audit-*.png`) and that the console carried the `restarting the emulator with poster` line above before looking at the camera pipeline.

- [ ] **Step 9: Gate, part 2 — green twice in a row from a clean emulator**

```bash
bash -c '. app/e2e/lib.sh; OUT_DIR=$(mktemp -d); ensure_sdk; kill_emulator'
RUN_ID=twice-1 mise run app:e2e; echo "exit $?"
bash -c '. app/e2e/lib.sh; OUT_DIR=$(mktemp -d); ensure_sdk; kill_emulator'
RUN_ID=twice-2 mise run app:e2e; echo "exit $?"
grep -h '| result |' app/e2e/out/twice-1/report.md app/e2e/out/twice-2/report.md
```

Expected: both runs boot the AVD themselves (`[e2e] booting taldro-e2e headless`), both end `OK` with `exit 0`, and both report lines read `| result | PASS |`. Nothing from run one may be needed by run two: each seeds its own `e2e-twice-N` inventories and every flow clears state.

- [ ] **Step 10: Gate, part 3 — teardown leaves nothing on success and everything on a forced failure**

Success is already shown by step 9. Confirm it against the API as the seed owner:

```bash
set -a; . .env.e2e; set +a
curl -fsS "$TALDRO_E2E_BASE_URL/api/v1/inventories" \
  -H "authorization: Bearer $TALDRO_E2E_SEED_TOKEN" | jq -r '[.[] | select(.name | startswith("e2e-"))] | length'
```

Expected: `0`.

Now force a failure. Write a flow that cannot pass, run it, and check that nothing is deleted:

```bash
cat > app/e2e/flows/99-force-fail.yaml <<'EOF'
appId: com.taldro.app.debug
env:
  FORCE_NO_INDEX: "false"
---
- runFlow: subflows/sign-in.yaml
- assertVisible:
    id: "scan.thisNodeDoesNotExist"
EOF
RUN_ID=forced mise run app:e2e -- --flows 99; echo "exit $?"
```

Expected: `exit 1`, the log line `[e2e] a step failed: leaving every e2e-forced* inventory and both throwaway users in place`, and in `app/e2e/out/forced/report.md` a `| result | FAIL (exit 1) |` row, a `- FAIL 99-force-fail` bullet and a "Left in place for inspection" block naming `e2e-forced` and `e2e-forced-other`. Confirm and clean up by hand:

```bash
curl -fsS "$TALDRO_E2E_BASE_URL/api/v1/inventories" \
  -H "authorization: Bearer $TALDRO_E2E_SEED_TOKEN" | jq -r '.[] | select(.name | startswith("e2e-forced")) | .name'
RUN_ID=forced app/e2e/seed.sh teardown
curl -fsS "$TALDRO_E2E_BASE_URL/api/v1/inventories" \
  -H "authorization: Bearer $TALDRO_E2E_SEED_TOKEN" | jq -r '[.[] | select(.name | startswith("e2e-"))] | length'
rm app/e2e/flows/99-force-fail.yaml
```

Expected: `e2e-forced` and `e2e-forced-other` before the teardown; `0` after it; the temporary flow file is removed and never committed (`git status --porcelain app/e2e/flows` prints nothing).

- [ ] **Step 11: Lints, commit, PR**

```bash
cd app
./gradlew --no-daemon ktlintFormat --no-build-cache
./gradlew --no-daemon ktlintCheck detekt :androidApp:verifyReleaseManifest
cd ..
mise run app:test
mise run app:lint
git status --porcelain
```

Expected: `BUILD SUCCESSFUL` from each, and `git status` clean apart from `app/local.properties` being absent from the output (it is gitignored).

```bash
git push -u origin app-14-e2e-audit
gh pr create --title "test(app): end-to-end suite completion and testTag audit" --body "$(cat <<EOF
Task 14 of docs/superpowers/plans/2026-09-11-taldro-app: \`TestTagAuditTest\` over every route, the full pass 1 + pass 2 wiring in \`app/e2e/run.sh\`, the \`out/<RUN_ID>/\` collection and \`report.md\`, the teardown of user b, and \`app/e2e/README.md\` with the PR screenshot convention.

Verified:
- \`./gradlew --no-daemon :androidApp:connectedDebugAndroidTest\` on \`taldro-e2e\`: failures="0" errors="0" across all four classes — SmokeTest, DebugInjectorTest, GraphScopeTest and TestTagAuditTest — each present and green.
- The audit named these untagged nodes on its first run and they are fixed here: <paste the list from step 4, or "none">.
- The audit fails on a control inside a screen: with \`inventories.refresh\` removed it named Refresh on the three Inventories screens (step 4), and the file was restored.
- The \`commonTest\` fakes are now on the instrumented classpath (\`androidTest\` source set without the package's own \`FakeTaldroServerTest\`, three catalog aliases and the \`ExperimentalTime\` opt-in).
- \`mise run app:e2e\` green twice in a row from a killed emulator: RUN_IDs \`twice-1\` and \`twice-2\`, 13 pass-1 flows and 2 pass-2 flows PASS in both.
- Teardown: \`GET /inventories\` as the seed owner lists 0 \`e2e-*\` inventories after a green run; the forced-failure run \`forced\` left \`e2e-forced\` and \`e2e-forced-other\` in place and named them in \`report.md\`.
- \`mise run app:test\`, \`mise run app:lint\` green.

Screenshots: \`app/e2e/out/twice-2/maestro/pass1/\` attached; report table pasted below.

Deliberately left out: the physical NFC read path (no device), the camera-permission-denied branch, and CI execution of the flows (no KVM on the runners).

🤖 Generated with [Claude Code](https://claude.com/claude-code)
EOF
)"
gh pr checks "$(gh pr view --json url -q .url)" --watch --fail-fast
```

Expected: the `app` job green on the PR. That command is CLAUDE.md's merge gate — it fails on the first red check rather than watching the rest out, and `gh pr view` on this branch supplies the URL the gate takes. Since task 4 the `app` job also runs `:androidApp:compileDebugAndroidTestKotlin`, so the source set Step 4(a) widened is compiled in CI too (no emulator is needed for that); a green gate is what the local `compileDebugAndroidTestKotlin` there predicted. The task is done when it is green.

Attach the screenshots from `app/e2e/out/twice-2/maestro/pass1/` and paste the `report.md` table, as `app/e2e/README.md` now requires of every app PR.

## Plan defects found

1. **`FakeTaldroServer` had no path from `commonTest` to `androidApp`'s `androidTest`; this task builds it.** Spec section 8 and the README's file structure put the fakes in `app/shared/src/commonTest/kotlin/com/taldro/app/fake/`; task 1's `androidApp/build.gradle.kts` gives the instrumented source set only `androidx.test.runner`, `androidx.test.ext.junit` and `compose.ui.test.junit4`, task 5 adds `androidx.test.core.ktx`, task 7 adds `ktor-client-mock` for its own `SmokeApi` `MockEngine`, and no task before this one publishes `shared`'s test source set. Spec 9.3 and 12.2 nonetheless say both `SmokeTest` and `TestTagAuditTest` run "against `FakeTaldroServer`", and task 7 worked around it with that `SmokeApi` in `androidTest`. Step 4(a) here adds the arrangement — `kotlin.srcDir("../shared/src/commonTest/kotlin/com/taldro/app/fake")` on the `androidTest` source set, `kotlin.exclude("*Test.kt")` so that task 2's `FakeTaldroServerTest` stays a JVM test, the `kotlin.time.ExperimentalTime` opt-in the fakes' `Instant`s need, and `ktor-client-core`, `kotlinx-serialization-json` and `kotlinx-coroutines-test`. The README's Test harness interface names this task as the one that publishes the fakes, and task 7's `SmokeApi` becomes redundant once it lands.
2. **`ANDROID_HOME` is exported by no shell profile on this machine.** Task 1 step 11 already puts `ANDROID_HOME` in `.mise.toml`'s `[env]` block, so `mise run app:build|test|lint|e2e` and `mise run check` carry the SDK root in every worktree; an earlier draft of this file said the entry was missing, which was true of the draft of task 1 it was written against and is not true of the task 1 on disk. What is still per-worktree is `app/local.properties`, which is gitignored and so absent from every fresh `git worktree add` and is what a bare `./gradlew` from `app/` reads. The README's "Conventions for every task" now states both once, for every Gradle-running task, so Step 1 here is the convention rather than this task's discovery.
3. **`jq` and `qrencode` are not pinned.** `seed.sh` (task 3) needs `curl` and `jq`; the poster rendering (task 12) needs `qrencode`; `.mise.toml`'s `[tools]` pins java, ktlint, maestro and shellcheck but neither `jq` nor `qrencode`. `qrencode` is installed on the development machine by hand when task 12 is dispatched (the package is `qrencode` on Debian), so it is there by the time this task runs, but an unpinned tool is one a fresh machine does not have. `run.sh` now fails early with a named prerequisite and `app/e2e/README.md` lists them, but the pins belong in `.mise.toml` alongside the others.
4. **The teardown of user b was assigned twice and is now assigned once.** Task 3's gate says its run leaves nothing behind, which is what `seed.sh`'s teardown must already do for flow `02` to be re-runnable; spec section 13 and the README's row for this task also claimed "the teardown of user b". The split that holds: **task 3 writes the user-b teardown in `seed.sh`** (flow `02` is its gate and nothing else can leave a user b behind), and **this task only asserts it** — idempotently, so a 401 on login reads as "already gone" and a 503 as a wait — as part of the full-run sweep. The README's row 14 was corrected to "asserts the teardown of user b".
5. **Nothing delivers the "clean emulator" the gate names.** The task-index gate for this task reads "`mise run app:e2e` green on staging twice in a row from a clean emulator". `lib.sh` has `kill_emulator`, but no script calls it and `run.sh` reuses a running AVD by design (that is what makes `--skip-build` fast). Step 9 therefore kills the AVD between the two runs by sourcing `lib.sh` by hand; if "clean" was meant as `-wipe-data`, the plan needs a `--fresh-emulator` flag on `run.sh` and the gate should name it.
6. **`app/e2e/run.sh` is written by four tasks and this one replaces it wholesale.** Tasks 1 (steps 1, 2, 6), 3 (steps 3–5, 7), 12 (step 4a, the virtual scene poster) and 14 (the final form) all edit the same file, and only 14 replaces it rather than appending. Task 12's `set_scene_image` block is the piece a replacement silently drops, and nothing fails loudly when it does: flow 09 just scans an unset scene. The final form in Step 6 carries it, and Step 6 says to diff before replacing — but a plan whose last task retypes a file three earlier tasks wrote should either say "append these functions" or make task 14 the only author of `run.sh`, with tasks 1, 3 and 12 writing the stubs they need into `lib.sh` and `seed.sh`.
7. **Flow 03's created inventory is only swept through the throwaway user.** The seed owner's sweep matches `e2e-*`, and spec 9.5 step 7 deletes the inventories flow 03 created through the throwaway user's own `role == owner` listing before `DELETE /me` (which would otherwise be refused with `last_owner`). That works, but it makes the ordering load-bearing and invisible: task 4's `03-create-inventory.yaml` should type a name beginning with `e2e-${RUN_ID}` so both sweeps catch it and a half-finished teardown cannot orphan it.
8. **Spec 9.3's audit rule, read literally, flags nodes Compose composes inside a control.** "Any node carrying `OnClick` … without `TestTag`" would report the disabled `OutlinedButton` that task 8's label-only `HoldToConfirm` draws inside its own tagged, clickable `Box`. The opposite reading, "a tag on the node or on any ancestor", passes everything: every screen sits under a tagged `*.root`, so no control inside a screen could ever be reported. `walk` draws the line between the two — a tag covers the nodes inside the interactive node that carries it, and a tag on a node without an action covers nothing — and Step 4(b) proves it on a real control. Spec 9.3's sentence should say which nodes a tag covers.
9. **`connectedDebugAndroidTest` uninstalls the app it tested, and `run.sh` runs Maestro right after it.** AGP 8.13 runs connected tests through UTP, which uninstalls the test APK and the tested APK when the run is over unless `android.injected.androidTest.leaveApksInstalledAfterRun` is true, and it is false by default (`BooleanOption.ANDROID_TEST_LEAVE_APKS_INSTALLED_AFTER_RUN`; UTP's installer config takes `uninstallAfterTest` as its negation). Task 1's step 2, `:androidApp:installDebug :androidApp:connectedDebugAndroidTest` in one invocation, therefore leaves the emulator without `com.taldro.app.debug`, and the first `launchApp` of pass 1 fails. The final form in Step 6 passes the property. Every earlier `run.sh` would carry task 1's line unchanged, so every Maestro gate from task 3's flow `02` on would hit the same failure; the property belongs in step 2 from the first task that runs a flow, and that is where it now goes — **task 3 puts it on step 2** (it owns `run.sh` next and its own flow-`02` gate needs it), or task 4 adds it as its first commit if task 3 merged without it. Step 6's final form keeps it, so this task's only duty is not to drop it in the replacement.
