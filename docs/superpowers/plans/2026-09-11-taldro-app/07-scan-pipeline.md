# Task 7: Scan machine, pipeline, Tape, Scan screen, sheet host

**Files:**
- Create (`commonMain`, `shared/job/`): `JobKind.kt`, `RefusalReason.kt`, `RowOutcome.kt`, `JobController.kt`, `ControllerFactory.kt`
- Create (`commonMain`, `shared/tape/`): `RowEffect.kt`, `RowStatus.kt`, `JobRef.kt`, `TapeRow.kt`, `Tape.kt`, `TapeUndo.kt`
- Create (`commonMain`, `shared/scan/`): `ScanContext.kt`, `ScanState.kt`, `ScanInput.kt`, `ScanEffect.kt`, `ScanMachine.kt`, `ScanEvent.kt`, `ScanPipeline.kt`
- Create (`commonMain`, `shared/vm/`): `ScanViewModel.kt`
- Create (`commonMain`, `shared/ui/components/`): `ThumbBar.kt`, `StateBackdrop.kt`, `ProgressHairline.kt`, `QueuedChip.kt`, `ErrorBanner.kt`, `TapeRowView.kt`, `TapeStrip.kt`
- Modify (`androidApp`): `build.gradle.kts` (`androidTestImplementation(libs.ktor.client.mock)` — `SmokeApi` uses `MockEngine` and no earlier task puts that artifact on the instrumented configuration), `src/main/kotlin/com/taldro/app/android/TaldroApplication.kt` (`graph(extras)` builds one graph per distinct `Extras`, so each instrumented class that installs `DebugGraph.engineOverride` gets a graph over its own engine — `DebugInjectorTest` launches `MainActivity` too; see step 15)
- Modify (`commonMain`): `shared/ui/screens/ScanScreen.kt` (placeholder from task 1, chip **and notice line** from task 4 → idle mode), `shared/ui/TaldroApp.kt` (`ScanContextProvider`, sheet host slot, the hoisted `NavHostController`), `shared/ui/nav/TaldroNavHost.kt` (`MainNavHost` takes the hoisted `nav` and `navigator`; its `ScanRoute` destination composes the idle screen — see "Plan defects found" 8), `shared/ui/TestTags.kt` (`scan.*`, `tape.*`), `shared/di/AppGraph.kt` (`tape`, `undo`, `controllers`, `scanContext`, `machine`, `pipeline`, `scanViewModel`; `SessionParts.pipeline` and `.tape`)
- Test (`commonTest/`): `tape/TapeTest.kt`, `tape/TapeUndoTest.kt`, `scan/ScanMachineTest.kt`, `scan/ScanPipelineTest.kt`; modify `fake/TestGraph.kt` (the `pipeline`, `tape`, `controllers` shortcuts and the `scanContext(ctx)` helper the README's Test harness interface declares), `auth/SessionTest.kt` (one appended case)
- Test (`androidApp/src/androidTest/`): `kotlin/com/taldro/app/android/SmokeTest.kt` (v2), `kotlin/com/taldro/app/android/SmokeApi.kt` + (a `MockEngine` for the instrumented classpath — see "Plan defects found" 5)

**Interfaces:**
- Consumes:
  - task 1 — `Tags`, `AppGraph`, `TaldroApp(graph)`, `TaldroTheme`, `MaterialTheme.extended` (`live`, `trashed`, `unknown`, `refused` + containers), `Typography.itemName` / `.body` / `.scanStatus` / `.tagMono`, `ScanScreen`, `MainActivity`, `TaldroApplication.graph(extras)` (memoised for the process: `built ?: AppGraph(…)`), `Extras` (a `data class`), `SmokeTest` v1, the catalog aliases `libs.kotlin.test`, `libs.kotlinx.coroutines.test`, `libs.turbine`, `libs.ktor.client.mock`, `libs.androidx.compose.ui.test.junit4`.
  - task 2 — `ApiResult` (`Ok`, `Err`, `onOk`), `TaldroError` (`message`, `code`; `Overflow`, `Network`, `Timeout`, `Server`, `Validation`, `Cycle`, `Forbidden`, `NotFound.resource`, `Unauthorized`), `ErrorParser.RESOURCE_INVENTORY`, `TaldroClient`; the generated models `ItemDto` (`id`, `name`, `parentId`, `quantity: Int`, `tags`, `deletedAt`, `childCount: Long` — `child_count` is `int64` — `updatedAt: kotlinx.datetime.Instant`, the typealias of `kotlin.time.Instant`, `image?.thumbUrl`), `ItemDetail` (`ItemDto`'s fields flattened plus `path: List<PathEntry>`), `PathEntry(id, name)`, `InventorySummary`, `LookupMatch(inventory, item)`, `UpdateItem(name = …)` in `com.taldro.app.api.generated.models`.
  - task 3 — `AppClock`, `SystemClock`, `ScannedTag`, `ScanSource`, `ActiveInventory` (`current`, `id`), `SessionCommand.SwitchInventory(inventoryId, resubmit)`, the top-level part seams `PipelinePart` (`suspend fun reset()`, `fun submit(tag: ScannedTag)`) and `ClearablePart` (`suspend fun clear()`) — there is no `SessionPart` namespace — `SessionParts`, `SessionNotice`, `SignOutReason`, `Session` (`signOut`, `current`, `active`), `Navigator` (`openItemFromScan`, `openInventories`, `popToScan`, `onEntryChanged(entry)`), `LocalNavigator`, `Routes` (`ScanRoute`, `ItemRoute`, `BrowseRoute`, `SettingsRoute`, …), `MainNavHost`, `SignInNavHost`, `Tags.SIGNIN_ROOT` / `SIGNIN_EMAIL` / `SIGNIN_PASSWORD` / `SIGNIN_SUBMIT`, `FakeClock`, `FakeTokenStore`, `TestGraph` (`forceNoIndex` defaults to `true`, so a case that reads the index passes `forceNoIndex = false`), `AppGraph.navigatorFactory`.
  - task 4 — `ListCache`, `Role`, `InventorySummary.role()`, `Role.canEdit`, `Session.selectInventory`, `Session.notice` / `Session.clearNotice()`, `Session.mustPickInventory: StateFlow<Boolean>`, `Tags.SCAN_INVENTORY_CHIP` and `Tags.SCAN_NOTICE` (both already in `Tags.all`), the inventory chip and the notice line on `Scan`, and `MainNavHost`'s `InventoriesRoute` destination (`AppGraph.inventoriesViewModel()`, `InventoriesScreen`) and its must-pick navigation (`LaunchedEffect(mustPick, entry)`, which keeps Inventories on top while `mustPickInventory` is true, with the `NavDestination.Companion.hasRoute` import it needs).
  - task 5 — `TagScanner` (`tags`, `state`, `arm`), `ScannerState`, `CodeScanner`, `TagHygiene.check` / `MAX_LENGTH` / `TOO_LONG`, `Haptics`, `Feedback`, `KeepScreenOn`, `ArmScannerWhileResumed`, `DebugGraph.engineOverride`, `BuildHooks.httpEngine()` (debug: `DebugGraph.engineOverride ?: httpEngine()`, read when `TaldroApplication.graph` builds the graph) and `BuildHooks.tagScanner(nfc)`, `DebugScanReceiver.ACTION` / `EXTRA_TAG`, `DebugInjectorTest` (six cases; `broadcastReachesTheInjectorWhileANonScanRouteIsOnTop` launches `MainActivity` with no extras), `FakeTagScanner`, `FakeHaptics`, and the instrumented dependency `libs.androidx.test.core.ktx` task 5 put on `:androidApp` (`ActivityScenario`, `ApplicationProvider`).
  - task 6 — `TagIndex` (`state`, `lookup`, `byId`, `isDescendant`), `IndexEntry` (`childCount: Int`), `IndexState`, `ItemCache`, `ItemRepository` (`get(id): ApiResult<ItemDetail>`, `move`, `trash`, `restore`, `patch`, `setQuantity`, `addTag`, `removeTag`), `fun ItemDetail.toItem(): ItemDto` (`com.taldro.app.repo`, a field-by-field copy with no `Json`), `ImageRef`, `Resolution`, `Resolution.variantName`, `ResolveStep`, `ScanResolver.resolve`, `AppGraph.stateDispatcher`, `AppGraph.images: ImageLoader?` (which `TaldroApplication.graph` builds through its `imageLoaderFactory` argument and installs with `SingletonImageLoader.setSafe`), `FakeTaldroServer` (`engine` — its `MockEngine` answers on `Dispatchers.Unconfined`, which task 3 set and task 6 keeps, so a request made on the test dispatcher is answered inside the virtual instant it is made and `runCurrent()` is enough to see the answer, while `advanceUntilIdle()` also runs every armed timer to its end —, `requests`, `clearRequests`, `addUser`, `addInventory`, `addItem`, `item`, `trashItem`, `fail`, `failNetwork`, and `gate(method, pathPrefix)` returning a `Gate` whose `arrived` completes when the request reaches it and whose `release` lets it go), `seedInventory` → `Seeded(inventory, boxA, boxB, itemInB, itemA, itemC, itemD, trashed)`, `TestGraph.signedIn(user, inventoryId)`, `.items`, `.index`.
- **Generated model names are pinned, not guessed.** The README's Global Constraints now fix them from the API plan's handlers: `ItemDto` (list / lookup / write responses), `ItemDetail` (`ItemDto` + `path`, the separate schema `GET …/items/{id}` answers), `ItemsPage`, `CreateItem` (POST body), `UpdateItem` (PATCH body), `PathEntry`, `InventorySummary`, `MemberDto`, `InviteDto`, `InvitePreview`, `LookupMatch`, `LookupResponse`, `TrashEntry`, `UserDto`, `TokenDto`, `AuthResponse`, `RegisterResponse`, `ErrorBody`; apis `AuthApi`, `AccountApi`, `InventoriesApi`, `MembersApi`, `InvitesApi`, `ItemsApi`, `TrashApi`, `LookupApi`; models in `com.taldro.app.api.generated.models`. Every Kotlin block below is written with these names; where a value came from `ItemRepository.get` it is an `ItemDetail`, and the one reader here (`ScanEffect.FetchPath`) takes `detail.path` off it before converting with `detail.toItem()` (task 6). Step 1 greps the committed client and the PR records any name that still differs.

- Produces:
  - `package com.taldro.app.job`: `enum class JobKind { Stow, Move, CheckOut, Restore, Link, Create, Quantity }`; `sealed interface RefusalReason { Self, AlreadyThere, Cycle, Foreign(matches), Viewer, TagTaken(holderId) }`; `data class RowOutcome(status, effects, label, itemId, thumbUrl)`; `interface JobController { val ref: JobRef; suspend fun onResolution(r: Resolution): RowOutcome }`; `open class ControllerFactory(items, index, active) { open fun from(ref: JobRef): JobController }` — `open` is this task's (tests substitute a factory; tasks 8 and 9 replace the arms).
  - `package com.taldro.app.tape`: `RowId`, `SessionId` (+ `SessionId.PENDING`), `RowStatus` (+ `RowStatus.className`), `RowEffect`, `JobRef` (+ `kind`), `TapeRow`, `TapeRow.counts`, `List<TapeRow>.countingRows()`, `class Tape(dispatcher, clock = SystemClock, activeInventory) : ClearablePart`, `class TapeUndo(items)`.
  - `package com.taldro.app.scan`: `ScanHost`, `ScanContext` (+ `INITIAL`), `BoxRef`, `ScanState` (+ `name`), `ScanInput`, `ScanEffect`, `Transition`, `ScanMachine(clock)`, `ScanEvent`, `ScanPipeline` (the constructor below) implementing `PipelinePart`, with `state`, `status`, `navigation`, `submit`, `retry`, `undo`, `perform`, `input`, `reset`; constants `CHANNEL_CAPACITY = 16`, `DEDUPE_MS = 1500`, `SKELETON_MS = 150`, `AUTO_DISMISS_MS = 8000`, `QUANTITY_COALESCE_MS = 400`, `MAX_QUANTITY = 1_000_000`, and the status-line copy `TOO_FAST`.
  - `package com.taldro.app.vm`: `class ScanViewModel(pipeline, scanner, codeScanner, tape, index, active, items, clock, scope) : ViewModel()` with `state`, `status`, `scanner`, `index`, `inventory`, `tape`, `stowRows`, `stowCount`, `sessionCount`, `sheet`, `banner`, `navigation`, `input`, `submitManual`, `retryRow`, `undoRow`, `rename`, and the `internal` accessors `codeScannerOrNull()`, `repository()`, `role()`; `data class SheetModel(state, path, writesEnabled, viewer, error)`.
  - `package com.taldro.app.ui`: `@Composable fun ScanContextProvider(graph, nav)` — writes the host half of `AppGraph.scanContext` from the back-stack entry, with `dirty = false` for each new top entry **except an `ItemRoute` one**, whose editor lives in a retained `ItemViewModel` and reports the flag itself, and sends every change of the context to the pipeline as `ContextChanged`; a screen with unsaved input writes `dirty` itself and sends `FieldSettled` (the README's rule) — and `@Composable fun ResolveSheetHost(sheet, vm)` (the slot task 8 fills).
  - `package com.taldro.app.ui.components`: `ThumbBar(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit)` with `THUMB_FRACTION`, `PRIMARY_TARGET_DP`, `SECONDARY_TARGET_DP`; `StateBackdrop(color, dimmed, modifier, content)` with `DIM_ALPHA`, `DIM_AFTER_MS`; `ProgressHairline(visible: Boolean, modifier: Modifier = Modifier)`; `QueuedChip(modifier)`; `ErrorBanner(error: TaldroError, tag: String, codeTag: String, modifier: Modifier = Modifier, retryTag: String? = null, onRetry: (() -> Unit)? = null)`; `TapeRowView(row: TapeRow, position: Int, onUndo: (RowId) -> Unit, onRetry: (RowId) -> Unit, onOpen: (String) -> Unit, modifier: Modifier = Modifier)`; `TapeStrip(rows, count, expanded, onToggle, onUndo, onRetry, onOpen, modifier)`.
  - `package com.taldro.app.ui.screens`: `ScanScreen(vm, navigator, debug, notice, onDismissNotice, modifier, onCamera, onBrowse, onSettings, onOpenItem)` and `ScanIdleContent(vm, navigator, debug, notice, onDismissNotice, onCamera, onBrowse, onSettings, onOpenItem)` — `notice: SessionNotice?` and `onDismissNotice: () -> Unit` are task 4's parameters, kept verbatim so the `scan.notice` line of 6.2/6.8 survives the rewrite. `ScanIdleContent` composes `QueuedChip()` **guarded**: only while the `Queued` state's `resume` is not a `ScanState.Resolved`, because the sheet task 8 keeps up over this screen is the surface the scan resumes into and draws the chip itself, and `scan.queuedChip` stays on one node.
  - `package com.taldro.app.ui.nav`: `@Composable fun MainNavHost(graph: AppGraph, nav: NavHostController, navigator: Navigator)` — the controller is hoisted into `TaldroApp` so the sheet host and `ScanContextProvider` can see it; `SignInNavHost(graph)` is untouched. This is the signature tasks 8, 10 and 11 already call (see "Plan defects found" 8).
  - `Tags`: `SCAN_STATUS`, `SCAN_CAMERA`, `SCAN_BROWSE`, `SCAN_SETTINGS`, `SCAN_MANUAL_ENTRY`, `SCAN_MANUAL_SUBMIT`, `SCAN_BANNER`, `SCAN_BANNER_CODE`, `SCAN_BANNER_RETRY`, `SCAN_TAPE_STRIP`, `SCAN_QUEUED_CHIP`, `SCAN_NOTICE_DISMISS` (the tag task 4's Dismiss button lacks), and the builders `tapeRow(n)`, `tapeRowStatus(n)`, `tapeRowUndo(n)`, `tapeRowRetry(n)`, `tapeRowOpen(n)`.
  - `AppGraph`: `tape`, `undo`, `controllers`, `scanContext`, `machine`, `pipeline`, `scanViewModel`; `SessionParts(pipeline = pipeline, tape = tape, …)`.
  - `package com.taldro.app.android`: `TaldroApplication.graph(extras)` builds one `AppGraph` per distinct `Extras` — a launch whose extras differ from the ones the graph in hand was built with gets a new graph, over the `DebugGraph.engineOverride` installed at that moment. Task 14's audit relies on it.
  - `commonTest/fake`: `TestGraph.pipeline`, `.tape`, `.controllers` and `fun scanContext(ctx: ScanContext)` — the last is the README's Test harness entry, and it can only be written here because `ScanContext` is a task-7 type.
  - Not produced here, on purpose: `ResolveSheet` and the five one-shot controllers (task 8), `StowController` and `StowPanel` (task 9), `CameraPanel` (task 12), the `scan.camera*` permission tags (task 12), `Settings › Haptics` (task 13).
- Deviations from the README's Shared interfaces, all additive and listed again under "Plan defects found": `ScanState.Resolving` gains `skeleton: Boolean = false` and `ScanState.Resolved` gains `path: List<String>? = null`; `ScanInput.Scanned` gains `guess`, `Confirmed` gains `context`, `ItemRefreshed` gains `inventory` and `path: List<String>? = null`; `ScanEffect.BeginRow(tag, ref: JobRef?)` re-enqueues a released scan and `ScanEffect.Rename(row, name)` drops the `itemId` the reducer cannot know; `ScanEvent.Perform` carries the row, `Undo` carries the `TapeRow` snapshot, and a `Rename` variant is added; `ScanPipeline` takes five trailing constructor parameters (`index`, `items`, `undo`, `scanner`, `active`); `ControllerFactory` is `open`; `MainNavHost` takes the hoisted `nav` and `navigator`, and `ScanScreen` keeps task 4's `notice` and `onDismissNotice` beside the new `vm` and `navigator`.

- [ ] **Step 1: Worktree, base check, SDK location**

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/app-07-scan-pipeline -b app-07-scan-pipeline origin/main
cd .claude/worktrees/app-07-scan-pipeline
test -f app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanResolver.kt &&
  test -f app/shared/src/commonMain/kotlin/com/taldro/app/index/TagIndex.kt &&
  test -f app/shared/src/commonMain/kotlin/com/taldro/app/scan/TagHygiene.kt &&
  test -f app/shared/src/commonTest/kotlin/com/taldro/app/fake/Fixtures.kt &&
  echo "base ok: tasks 5 and 6 are on main" || echo "STOP: merge tasks 5 and 6 first"
grep -n 'lifecycle.viewmodel' app/shared/build.gradle.kts || echo "STOP: no lifecycle-viewmodel dependency"
grep -nE 'interface (PipelinePart|ClearablePart)|suspend fun reset\(\)|fun submit\(tag: ScannedTag\)|suspend fun clear\(\)' \
  app/shared/src/commonMain/kotlin/com/taldro/app/auth/SessionParts.kt
```

Expected: `base ok: tasks 5 and 6 are on main`, a `lifecycle.viewmodel` line (task 3 added it for `SignInViewModel`; `ScanViewModel` extends `ViewModel` and cannot compile without it, so a `STOP` there means task 3 is not on `main`), and **five** lines from `SessionParts.kt` — `interface PipelinePart` with `suspend fun reset()` and `fun submit(tag: ScannedTag)`, and `fun interface ClearablePart` with `suspend fun clear()`. Task 3 ships those two seams **top level**, with no `SessionPart` namespace and no `SessionPart` type at all: `ScanPipeline` implements `PipelinePart` and `Tape` implements `ClearablePart`, which is how `SessionParts` already compiles. Grep for the full names, not for `interface Pipeline` / `interface Clearable` — both are substrings of the real names, so a loose pattern passes whatever the file says.

`ANDROID_HOME` is not exported by any shell profile on this machine, so make the SDK location explicit once; `app/local.properties` is already gitignored:

```bash
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
grep -q '^sdk.dir=' app/local.properties 2>/dev/null ||
  printf 'sdk.dir=%s\n' "$ANDROID_HOME" > app/local.properties
cat app/local.properties
"$ANDROID_HOME/platform-tools/adb" version | head -1
```

Expected: `sdk.dir=/home/schaurian/Android/Sdk` and `Android Debug Bridge version 1.0.41`. Boot the AVD now so step 15 does not wait for it:

```bash
"$ANDROID_HOME/emulator/emulator" -avd taldro-e2e -no-window -no-audio -no-boot-anim \
  -gpu swiftshader_indirect -camera-back virtualscene >/tmp/taldro-avd.log 2>&1 &
```

- [ ] **Step 2: Failing tests — the Tape**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/tape/TapeTest.kt`:

```kotlin
package com.taldro.app.tape

import com.taldro.app.auth.ActiveInventory
import com.taldro.app.fake.FakeClock
import com.taldro.app.job.RefusalReason
import com.taldro.app.job.RowOutcome
import com.taldro.app.net.TaldroError
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class TapeTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)
    private val clock = FakeClock()
    private val active = ActiveInventory()

    private fun tape() = Tape(dispatcher = dispatcher, clock = clock, activeInventory = active)

    private fun done(label: String, effects: List<RowEffect>) =
        RowOutcome(RowStatus.Done, effects, label, effects.itemId(), null)

    private fun List<RowEffect>.itemId(): String? =
        when (val first = firstOrNull()) {
            is RowEffect.Moved -> first.itemId
            is RowEffect.Created -> first.itemId
            is RowEffect.Restored -> first.itemId
            is RowEffect.Linked -> first.itemId
            is RowEffect.Quantity -> first.itemId
            null -> null
        }

    @Test
    fun begin_inserts_a_pending_row_at_the_top_before_any_call() = runTest(dispatcher) {
        val tape = tape()
        val first = tape.begin("e2e-item-a", JobRef.Restore("i1"), "e2e item A", null)
        clock.advance(1.seconds)
        val second = tape.begin("e2e-item-c", JobRef.Restore("i2"), "e2e item C", "/thumb")
        val rows = tape.rows.value
        assertEquals(listOf(second, first), rows.map { it.id }, "newest first")
        assertEquals(RowStatus.Pending, rows[0].status)
        assertTrue(rows[0].effects.isEmpty())
        assertEquals("e2e-item-c", rows[0].tag)
        assertEquals("/thumb", rows[0].thumbUrl)
        assertNull(rows[0].itemId)
        assertEquals(clock.now(), rows[0].at)
        assertEquals(RowId(1), first)
        assertEquals(RowId(2), second)
    }

    @Test
    fun finish_overwrites_the_projection_and_stores_the_effects() = runTest(dispatcher) {
        val tape = tape()
        val row = tape.begin("e2e-new", JobRef.Create("Untitled", "box"), "e2e-new", null)
        tape.finish(row, done("Untitled", listOf(RowEffect.Created("i9"))))
        val stored = tape.rows.value.single()
        assertEquals(RowStatus.Done, stored.status)
        assertEquals(listOf(RowEffect.Created("i9")), stored.effects)
        assertEquals("Untitled", stored.label)
        assertEquals("i9", stored.itemId)
        tape.rename(row, "Drill")
        assertEquals("Drill", tape.rows.value.single().label)
    }

    @Test
    fun sessions_group_rows_and_the_count_is_per_session() = runTest(dispatcher) {
        val tape = tape()
        val first = tape.beginSession()
        val a = tape.begin("a", JobRef.Restore("i1"), "a", null)
        val b = tape.begin("b", JobRef.Restore("i2"), "b", null)
        tape.finish(a, done("a", listOf(RowEffect.Restored("i1", null))))
        tape.finish(b, RowOutcome(RowStatus.Refused(RefusalReason.Self), emptyList(), "b", null, null))
        assertEquals(1, tape.rows.value.filter { it.session == first }.countingRows())

        val second = tape.beginSession()
        assertEquals(second, tape.currentSession.value)
        val c = tape.begin("c", JobRef.Restore("i3"), "c", null)
        assertEquals(0, tape.rows.value.filter { it.session == second }.countingRows())
        tape.finish(c, done("c", listOf(RowEffect.Restored("i3", null))))
        assertEquals(1, tape.rows.value.filter { it.session == second }.countingRows())
        assertEquals(listOf(c), tape.rows.value.filter { it.session == second }.map { it.id })
        assertEquals(2, tape.rows.value.countingRows(), "the strip counts the whole Tape")
    }

    @Test
    fun an_undo_counts_out_only_when_the_server_has_answered() = runTest(dispatcher) {
        val tape = tape()
        tape.beginSession()
        val row = tape.begin("a", JobRef.Restore("i1"), "a", null)
        tape.finish(row, done("a", listOf(RowEffect.Restored("i1", null))))
        assertEquals(1, tape.rows.value.countingRows())
        tape.beginUndo(row)
        assertEquals(RowStatus.Undoing, tape.rows.value.single().status)
        assertEquals(1, tape.rows.value.countingRows(), "Undoing still counts")
        tape.finishUndo(row, RowStatus.Undone)
        assertEquals(0, tape.rows.value.countingRows())
        tape.finishUndo(row, RowStatus.UndoFailed(TaldroError.Overflow, retryable = true, undone = 0))
        assertEquals(0, tape.rows.value.countingRows(), "UndoFailed counts out conservatively")
    }

    @Test
    fun restart_and_begin_undo_only_move_the_statuses_they_are_allowed_to() = runTest(dispatcher) {
        val tape = tape()
        val row = tape.begin("a", JobRef.Restore("i1"), "a", null)
        tape.restart(row)
        assertEquals(RowStatus.Pending, tape.rows.value.single().status, "Pending is left alone")
        tape.beginUndo(row)
        assertEquals(RowStatus.Pending, tape.rows.value.single().status, "a Pending row cannot be undone")

        val effects = listOf(RowEffect.Moved("i1", null, "box"))
        tape.finish(row, RowOutcome(RowStatus.Failed(TaldroError.Overflow, true), effects, "a", "i1", null))
        tape.restart(row)
        val restarted = tape.rows.value.single()
        assertEquals(RowStatus.Pending, restarted.status)
        assertEquals(effects, restarted.effects, "effects and label survive until the next finish")
        assertEquals("i1", restarted.itemId)

        tape.finish(row, done("a", effects))
        tape.beginUndo(row)
        assertEquals(RowStatus.Undoing, tape.rows.value.single().status)
        tape.finishUndo(row, RowStatus.UndoFailed(TaldroError.Overflow, retryable = true, undone = 1))
        tape.beginUndo(row)
        assertEquals(RowStatus.Undoing, tape.rows.value.single().status, "a retryable UndoFailed may resume")
    }

    @Test
    fun rows_of_a_session_is_a_flow_and_clear_empties_the_tape() = runTest(dispatcher) {
        val tape = tape()
        val session = tape.beginSession()
        tape.begin("a", JobRef.Restore("i1"), "a", null)
        assertEquals(1, tape.rowsOf(session).first().size)
        tape.clear()
        assertTrue(tape.rows.value.isEmpty())
        assertEquals(SessionId.PENDING, tape.currentSession.value)
    }

    @Test
    fun the_row_records_the_active_inventory() = runTest(dispatcher) {
        val tape = tape()
        val row = tape.begin("a", JobRef.Restore("i1"), "a", null)
        assertEquals("", tape.rows.value.single { it.id == row }.inventoryId, "no inventory selected yet")
        assertIs<JobRef.Restore>(tape.rows.value.single().job)
        assertEquals(com.taldro.app.job.JobKind.Restore, tape.rows.value.single().job.kind)
    }
}
```

- [ ] **Step 3: Failing tests — `TapeUndo` and the undo-failure table of 5.6**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/tape/TapeUndoTest.kt`:

```kotlin
package com.taldro.app.tape

import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.job.RowOutcome
import com.taldro.app.net.TaldroError
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TapeUndoTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)

    private class Shelf(val g: TestGraph, val s: Seeded) {
        val inv: String get() = s.inventory.id
        val undo: TapeUndo get() = TapeUndo(g.items)

        /** A finished row with the given effects, as the pipeline would have left it. */
        suspend fun row(effects: List<RowEffect>, job: JobRef, status: RowStatus = RowStatus.Done): TapeRow {
            val id = g.tape.begin("e2e-tag", job, "label", null)
            g.tape.finish(id, RowOutcome(status, effects, "label", null, null))
            return g.tape.rows.value.single { it.id == id }
        }

        fun calls(): List<Pair<String, String>> =
            g.server.requests.map { it.method to it.path.substringAfter("/inventories/$inv") }

        /** A fresh live item's id. */
        fun live(name: String): String = g.server.addItem(inv, name).id
    }

    private suspend fun TestScope.shelf(): Shelf {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@example.com")
        val seeded = g.server.seedInventory(owner, "Home")
        g.signedIn(owner, seeded.inventory.id)
        g.server.clearRequests()
        return Shelf(g, seeded)
    }

    @Test
    fun every_effect_is_inverted_in_reverse_order() = runTest(dispatcher) {
        val sh = shelf()
        val item = sh.s.itemA
        val row = sh.row(
            listOf(
                RowEffect.Restored(item.id, null),
                RowEffect.Moved(item.id, null, sh.s.boxA.id),
            ),
            JobRef.Stow(com.taldro.app.scan.BoxRef(sh.s.boxA.id, "e2e box A", emptyList())),
        )
        assertEquals(RowStatus.Undone, sh.undo.undo(row))
        assertEquals(
            listOf("PATCH" to "/items/${item.id}", "DELETE" to "/items/${item.id}"),
            sh.calls(),
            "the move is undone first, then the restore",
        )
        assertNotNull(sh.g.server.item(sh.inv, item.id)!!.deletedAt, "undoing the restore puts it back in the trash")
    }

    @Test
    fun each_row_effect_has_its_inverse_call() = runTest(dispatcher) {
        val sh = shelf()
        // One live item per case. An inverse aimed at an item an earlier case trashed answers 404 (a trashed item
        // is gone to GET, PATCH and DELETE alike), which ends the undo as `Undone` without the call under test.
        val moved = sh.live("e2e moved")
        val created = sh.live("e2e created")
        val restored = sh.live("e2e restored")
        val counted = sh.live("e2e counted")
        val cases = listOf(
            RowEffect.Moved(moved, sh.s.boxA.id, null) to ("PATCH" to moved),
            RowEffect.Created(created) to ("DELETE" to created),
            RowEffect.Restored(restored, null) to ("DELETE" to restored),
            RowEffect.Quantity(counted, 3, 7) to ("PATCH" to counted),
        )
        cases.forEach { (effect, expected) ->
            val (method, id) = expected
            sh.g.server.clearRequests()
            val row = sh.row(listOf(effect), JobRef.Restore(id))
            assertEquals(RowStatus.Undone, sh.undo.undo(row), "$effect")
            assertEquals(listOf(method to "/items/$id"), sh.calls(), "$effect")
        }
        val tagged = sh.g.server.addItem(sh.inv, "e2e linked", tags = listOf("e2e-extra"))
        sh.g.server.clearRequests()
        val linked = sh.row(listOf(RowEffect.Linked(tagged.id, "e2e-extra")), JobRef.Link(tagged.id))
        assertEquals(RowStatus.Undone, sh.undo.undo(linked))
        assertEquals(
            listOf("GET" to "/items/${tagged.id}", "PATCH" to "/items/${tagged.id}"),
            sh.calls(),
            "removeTag is read-modify-write (5.8)",
        )
        assertTrue(sh.g.server.item(sh.inv, tagged.id)!!.tags.none { it == "e2e-extra" })
    }

    @Test
    fun a_404_on_the_item_ends_the_undo_as_undone() = runTest(dispatcher) {
        val sh = shelf()
        val id = sh.s.itemA.id
        sh.g.server.fail("PATCH", "/inventories/${sh.inv}/items/$id", 404, "not_found",
            details = buildJsonObject { put("resource", JsonPrimitive("item")) })
        val row = sh.row(
            listOf(RowEffect.Restored(id, null), RowEffect.Moved(id, null, sh.s.boxA.id)),
            JobRef.Restore(id),
        )
        assertEquals(RowStatus.Undone, sh.undo.undo(row))
        assertEquals(1, sh.calls().size, "the remaining inverses address nothing")
    }

    @Test
    fun a_422_on_parent_id_and_a_409_cycle_are_not_retryable() = runTest(dispatcher) {
        val sh = shelf()
        val id = sh.s.itemA.id
        sh.g.server.fail("PATCH", "/inventories/${sh.inv}/items/$id", 422, "validation_failed",
            details = buildJsonArray {
                add(buildJsonObject {
                    put("field", JsonPrimitive("parent_id"))
                    put("message", JsonPrimitive("must reference a live item"))
                })
            })
        val moved = sh.row(listOf(RowEffect.Moved(id, "gone-box", null)), JobRef.Move(id, null))
        val first = sh.undo.undo(moved)
        assertIs<RowStatus.UndoFailed>(first)
        assertEquals(false, first.retryable)
        assertEquals(0, first.undone)
        assertIs<TaldroError.Validation>(first.error)

        sh.g.server.fail("PATCH", "/inventories/${sh.inv}/items/$id", 409, "cycle")
        val second = sh.undo.undo(moved)
        assertIs<RowStatus.UndoFailed>(second)
        assertEquals(false, second.retryable)
        assertIs<TaldroError.Cycle>(second.error)
    }

    @Test
    fun a_403_is_not_retryable_and_transport_failures_are() = runTest(dispatcher) {
        val sh = shelf()
        val id = sh.s.itemA.id
        sh.g.server.fail("PATCH", "/inventories/${sh.inv}/items/$id", 403, "forbidden")
        val row = sh.row(listOf(RowEffect.Moved(id, null, sh.s.boxA.id)), JobRef.Move(id, null))
        val forbidden = sh.undo.undo(row)
        assertIs<RowStatus.UndoFailed>(forbidden)
        assertEquals(false, forbidden.retryable)

        sh.g.server.failNetwork("PATCH", "/inventories/${sh.inv}/items/$id")
        val offline = sh.undo.undo(row)
        assertIs<RowStatus.UndoFailed>(offline)
        assertTrue(offline.retryable)
        assertIs<TaldroError.Network>(offline.error)

        sh.g.server.fail("PATCH", "/inventories/${sh.inv}/items/$id", 503, "unavailable")
        val down = sh.undo.undo(row)
        assertIs<RowStatus.UndoFailed>(down)
        assertTrue(down.retryable)
    }

    @Test
    fun retry_undo_resumes_at_the_inverse_that_failed() = runTest(dispatcher) {
        val sh = shelf()
        val id = sh.s.itemC.id
        // restore-then-move: the move is undone first and succeeds, the restore's DELETE fails on the network.
        sh.g.server.failNetwork("DELETE", "/inventories/${sh.inv}/items/$id")
        val row = sh.row(
            listOf(RowEffect.Restored(id, null), RowEffect.Moved(id, null, sh.s.boxA.id)),
            JobRef.Stow(com.taldro.app.scan.BoxRef(sh.s.boxA.id, "e2e box A", emptyList())),
        )
        val half = sh.undo.undo(row)
        assertIs<RowStatus.UndoFailed>(half)
        assertEquals(1, half.undone, "the move is already reversed")
        assertTrue(half.retryable)
        assertNull(sh.g.server.item(sh.inv, id)!!.parentId, "moved back out of the box, still live")
        assertNull(sh.g.server.item(sh.inv, id)!!.deletedAt)

        sh.g.server.clearRequests()
        val resumed = sh.undo.undo(row.copy(status = half))
        assertEquals(RowStatus.Undone, resumed)
        assertEquals(listOf("DELETE" to "/items/$id"), sh.calls(), "the successful inverse is not replayed")
    }
}
```

`FakeTaldroServer.fail` takes `details` as a `JsonElement?`; `buildJsonObject`/`buildJsonArray` need `kotlinx.serialization.json.add` and `put` imports.

- [ ] **Step 4: Failing tests — the reducer**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/scan/ScanMachineTest.kt`:

```kotlin
package com.taldro.app.scan

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.LookupMatch
import com.taldro.app.auth.SessionCommand
import com.taldro.app.fake.FakeClock
import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.index.IndexEntry
import com.taldro.app.job.RefusalReason
import com.taldro.app.job.RowOutcome
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.Feedback
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowEffect
import com.taldro.app.tape.RowId
import com.taldro.app.tape.RowStatus
import com.taldro.app.tape.SessionId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class ScanMachineTest {
    private val clock = FakeClock()
    private val machine = ScanMachine(clock)
    private val server = FakeTaldroServer(clock = FakeClock())
    private val owner = server.addUser("owner@example.com")
    private val home = server.addInventory("Home", owner)
    private val other = server.addInventory("Shed", owner)
    private val drill = server.addItem(home.id, "Drill", tags = listOf("t-drill"))
    private val box = server.addItem(home.id, "Box A", tags = listOf("t-box"))
    private val foreign = server.addItem(other.id, "Drill", tags = listOf("t-drill2"))

    private val tag = ScannedTag("t-drill", ScanSource.NFC, clock.now())
    private val guess = entry(drill)
    private val onScan = ScanContext(ScanHost.Scan, null, false, null, null)
    private val onItem = ScanContext(ScanHost.Item, drill.id, false, null, null)
    private val dirty = onScan.copy(dirty = true)

    private fun entry(item: ItemDto) =
        IndexEntry(item.id, item.name, item.parentId, null, item.childCount.toInt(), item.tags, item.updatedAt)

    private fun here(item: ItemDto = drill, elsewhere: List<LookupMatch> = emptyList()) =
        Resolution.Here(tag.value, item, home, elsewhere)

    private fun scanned(
        context: ScanContext = onScan,
        guess: IndexEntry? = null,
        seq: Long = 1,
        tag: ScannedTag = this.tag,
    ) = ScanInput.Scanned(seq, tag, context, null, guess)

    private fun confirmed(
        resolution: Resolution,
        corrected: Boolean = false,
        seq: Long = 1,
        context: ScanContext = onScan,
    ) = ScanInput.Confirmed(seq, resolution, corrected, context)

    private fun resolved(resolution: Resolution = here()) = ScanState.Resolved(tag, resolution)

    // --- routing by ScanContext (section 4) ---

    @Test
    fun a_scan_on_an_inert_screen_is_dropped_with_neutral() {
        listOf(ScanState.Idle, resolved(), ScanState.Linking(drill.id, null)).forEach { state ->
            val t = machine.reduce(state, scanned(ScanContext(ScanHost.Inert, null, false, null, null)))
            assertEquals(state, t.state, "$state")
            assertEquals(listOf(ScanEffect.Haptic(Feedback.NEUTRAL)), t.effects, "$state")
        }
    }

    @Test
    fun an_index_hit_opens_the_provisional_sheet_and_confirms() {
        val t = machine.reduce(ScanState.Idle, scanned(guess = guess))
        assertEquals(ScanState.Provisional(1, tag, guess, silent = false), t.state)
        assertEquals(
            listOf(ScanEffect.CancelAutoDismiss, ScanEffect.Resolve(1, tag)),
            t.effects,
            "no haptic before the server has answered (5.4)",
        )
    }

    @Test
    fun an_index_miss_resolves_with_a_skeleton_timer_unless_item_is_on_top() {
        val onSurface = machine.reduce(ScanState.Idle, scanned())
        assertEquals(ScanState.Resolving(1, tag, skeleton = false), onSurface.state)
        assertTrue(ScanEffect.StartSkeletonTimer(1) in onSurface.effects)

        val overItem = machine.reduce(ScanState.Idle, scanned(context = onItem.copy(itemOnTop = box.id)))
        assertEquals(ScanState.Resolving(1, tag, skeleton = false), overItem.state)
        assertTrue(overItem.effects.none { it is ScanEffect.StartSkeletonTimer }, "the header shows the hairline")
    }

    @Test
    fun the_skeleton_timer_only_fires_for_its_own_scan() {
        val state = ScanState.Resolving(7, tag, skeleton = false)
        assertEquals(state, machine.reduce(state, ScanInput.SkeletonElapsed(6)).state)
        assertEquals(state.copy(skeleton = true), machine.reduce(state, ScanInput.SkeletonElapsed(7)).state)
    }

    @Test
    fun a_scan_of_the_item_on_top_flashes_and_opens_no_sheet() {
        val t = machine.reduce(ScanState.Idle, scanned(context = onItem, guess = guess))
        assertEquals(ScanState.Provisional(1, tag, guess, silent = true), t.state)
        assertTrue(ScanEffect.Haptic(Feedback.RESOLVED) in t.effects)
        assertTrue(ScanEffect.Flash(drill.id) in t.effects)
        assertTrue(ScanEffect.Resolve(1, tag) in t.effects, "the confirmation still runs")
    }

    @Test
    fun the_three_silent_provisional_rows() {
        val silent = ScanState.Provisional(1, tag, guess, silent = true)
        val agreed = machine.reduce(silent, confirmed(here(), corrected = false, context = onItem))
        assertEquals(ScanState.Idle, agreed.state)
        assertTrue(agreed.effects.isEmpty(), "nothing is shown")

        val failed = machine.reduce(silent, confirmed(Resolution.Failed(tag.value, TaldroError.Overflow, guess)))
        assertEquals(ScanState.Idle, failed.state)
        assertTrue(failed.effects.isEmpty(), "the open item is the best answer available")

        val corrected = machine.reduce(silent, confirmed(here(box), corrected = true))
        assertEquals(ScanState.Resolved(tag, here(box)), corrected.state)
        assertTrue(ScanEffect.Haptic(Feedback.CORRECTED) in corrected.effects)
        assertTrue(ScanEffect.FetchPath(box.id) in corrected.effects)
    }

    @Test
    fun a_confirmation_naming_the_item_on_top_flashes_instead_of_opening_a_sheet() {
        val state = ScanState.Resolving(1, tag, skeleton = true)
        val t = machine.reduce(state, confirmed(here(), context = onItem))
        assertEquals(ScanState.Idle, t.state)
        assertEquals(
            listOf(ScanEffect.Haptic(Feedback.RESOLVED), ScanEffect.Flash(drill.id)),
            t.effects,
        )
    }

    @Test
    fun a_confirmation_with_a_stale_seq_is_ignored() {
        val state = ScanState.Provisional(4, tag, guess, silent = false)
        assertEquals(state, machine.reduce(state, confirmed(here(), seq = 3)).state)
        assertTrue(machine.reduce(state, confirmed(here(), seq = 3)).effects.isEmpty())
    }

    @Test
    fun a_confirmation_resolves_the_sheet_and_fetches_the_path() {
        val state = ScanState.Provisional(1, tag, guess, silent = false)
        val t = machine.reduce(state, confirmed(here(), corrected = true))
        assertEquals(ScanState.Resolved(tag, here()), t.state)
        assertEquals("Resolved.Here", t.state.name)
        assertEquals(
            listOf(
                ScanEffect.Haptic(Feedback.CORRECTED),
                ScanEffect.FetchPath(drill.id),
                ScanEffect.StartAutoDismiss,
            ),
            t.effects,
        )

        val plain = machine.reduce(state, confirmed(Resolution.Unknown(tag.value)))
        assertEquals("Resolved.Unknown", plain.state.name)
        assertEquals(
            listOf(ScanEffect.Haptic(Feedback.RESOLVED), ScanEffect.StartAutoDismiss),
            plain.effects,
            "only a Here fetches a path",
        )
    }

    @Test
    fun a_failed_lookup_becomes_the_failed_sheet_and_retry_resolves_again() {
        val state = ScanState.Provisional(1, tag, guess, silent = false)
        val error = TaldroError.Network(IllegalStateException("offline"))
        val t = machine.reduce(state, confirmed(Resolution.Failed(tag.value, error, guess)))
        assertEquals(ScanState.Failed(tag, error, guess), t.state)
        assertEquals(listOf(ScanEffect.Haptic(Feedback.ERROR)), t.effects)

        clock.advance(5.seconds)
        val retry = machine.reduce(t.state, ScanInput.Retry)
        assertEquals(ScanState.Idle, retry.state)
        assertEquals(listOf(ScanEffect.BeginRow(tag.copy(at = clock.now()), null)), retry.effects)
    }

    @Test
    fun open_on_a_provisional_sheet_navigates_and_leaves_the_confirmation_running() {
        val state = ScanState.Provisional(1, tag, guess, silent = false)
        val t = machine.reduce(state, ScanInput.Open)
        assertEquals(ScanState.Idle, t.state)
        assertEquals(listOf(ScanEffect.OpenItem(drill.id)), t.effects)
    }

    // --- sheet actions ---

    @Test
    fun the_here_actions_perform_their_controllers() {
        val open = machine.reduce(resolved(), ScanInput.Open)
        assertEquals(ScanState.Idle, open.state)
        assertTrue(ScanEffect.OpenItem(drill.id) in open.effects)

        val checkOut = machine.reduce(resolved(), ScanInput.CheckOut)
        assertEquals(resolved(), checkOut.state, "the sheet stays, the item is refreshed from the response")
        assertTrue(ScanEffect.Perform(JobRef.Move(drill.id, null), here(), null) in checkOut.effects)

        val putInBox = machine.reduce(resolved(), ScanInput.PutInBox)
        assertEquals(ScanState.Idle, putInBox.state)
        assertTrue(ScanEffect.PickMoveTarget(drill.id) in putInBox.effects)
    }

    @Test
    fun stow_into_enters_stowing_with_a_pending_session_and_fetches_the_box_path() {
        val t = machine.reduce(ScanState.Resolved(tag, here(box)), ScanInput.StowInto)
        val stowing = assertIs<ScanState.Stowing>(t.state)
        assertEquals(BoxRef(box.id, "Box A", emptyList()), stowing.box)
        assertEquals(SessionId.PENDING, stowing.session)
        assertEquals("Stowing", stowing.name)
        assertEquals(
            listOf(
                ScanEffect.CancelAutoDismiss,
                ScanEffect.BeginTapeSession(stowing),
                ScanEffect.FetchPath(box.id),
            ),
            t.effects,
        )
    }

    @Test
    fun quantity_steps_coalesce_and_flush_once() {
        val start = ScanState.Resolved(tag, here(drill))
        val first = machine.reduce(start, ScanInput.Quantity(1))
        assertEquals(drill.quantity + 1, assertIs<ScanState.Resolved>(first.state).pendingQuantity)
        assertTrue(ScanEffect.StartQuantityTimer in first.effects)
        val second = machine.reduce(first.state, ScanInput.Quantity(1))
        assertEquals(drill.quantity + 2, assertIs<ScanState.Resolved>(second.state).pendingQuantity)

        val flush = machine.reduce(second.state, ScanInput.QuantityFlush)
        assertEquals(null, assertIs<ScanState.Resolved>(flush.state).pendingQuantity)
        assertTrue(
            ScanEffect.Perform(
                JobRef.Quantity(drill.id, drill.quantity, drill.quantity + 2),
                here(drill),
                null,
            ) in flush.effects,
        )
    }

    @Test
    fun the_quantity_stepper_is_clamped_to_the_api_range() {
        val start = ScanState.Resolved(tag, here(drill), pendingQuantity = 0)
        val floored = machine.reduce(start, ScanInput.Quantity(-1)).state
        assertEquals(0, assertIs<ScanState.Resolved>(floored).pendingQuantity)
        val top = ScanState.Resolved(tag, here(drill), pendingQuantity = MAX_QUANTITY)
        val capped = machine.reduce(top, ScanInput.Quantity(1)).state
        assertEquals(MAX_QUANTITY, assertIs<ScanState.Resolved>(capped).pendingQuantity)
    }

    @Test
    fun restore_create_and_attach() {
        val trashed = ScanState.Resolved(tag, Resolution.TrashedHere(tag.value, drill, home))
        val restore = machine.reduce(trashed, ScanInput.Restore)
        assertTrue(ScanEffect.Perform(JobRef.Restore(drill.id), trashed.resolution, null) in restore.effects)

        val unknown = ScanState.Resolved(tag, Resolution.Unknown(tag.value))
        val create = machine.reduce(unknown, ScanInput.Create("Drill"))
        assertTrue(ScanEffect.Perform(JobRef.Create("Drill", null), unknown.resolution, null) in create.effects)

        val attach = machine.reduce(unknown, ScanInput.Attach)
        assertEquals(ScanState.Idle, attach.state)
        assertTrue(ScanEffect.PickAttachTarget(tag.value) in attach.effects)
    }

    @Test
    fun switch_and_pick_send_a_session_command_and_return_to_idle() {
        val match = LookupMatch(inventory = other, item = foreign)
        val elsewhere = ScanState.Resolved(tag, Resolution.Elsewhere(tag.value, match))
        val switch = machine.reduce(elsewhere, ScanInput.Switch)
        assertEquals(ScanState.Idle, switch.state)
        assertTrue(
            ScanEffect.SendCommand(SessionCommand.SwitchInventory(other.id, tag)) in switch.effects,
            "the pipeline never calls Session (6.2)",
        )

        val several = ScanState.Resolved(tag, Resolution.Several(tag.value, listOf(match, match)))
        val pick = machine.reduce(several, ScanInput.Pick(1))
        assertEquals(ScanState.Idle, pick.state)
        assertTrue(ScanEffect.SendCommand(SessionCommand.SwitchInventory(other.id, tag)) in pick.effects)
        assertEquals(several, machine.reduce(several, ScanInput.Pick(9)).state, "an absent row is ignored")
    }

    @Test
    fun a_finished_sheet_write_refreshes_the_item_and_restarts_the_timer() {
        // The created item carries the scanned tag, as a quick-create's does.
        val outcome = RowOutcome(RowStatus.Done, listOf(RowEffect.Created(drill.id)), "Drill", drill.id, null)
        val unknown = ScanState.Resolved(tag, Resolution.Unknown(tag.value))
        val t = machine.reduce(unknown, ScanInput.Performed(RowId(1), outcome))
        assertEquals(listOf(ScanEffect.FetchPath(drill.id), ScanEffect.StartAutoDismiss), t.effects)

        val refreshed = machine.reduce(t.state, ScanInput.ItemRefreshed(drill, home, path = listOf("Garage")))
        assertEquals(
            ScanState.Resolved(tag, Resolution.Here(tag.value, drill, home, emptyList()), path = listOf("Garage")),
            refreshed.state,
            "the sheet renders the path the single-item GET brought",
        )
    }

    @Test
    fun a_refreshed_trashed_item_renders_the_trashed_variant() {
        server.trashItem(home.id, drill.id)
        val gone = server.item(home.id, drill.id)!!
        val t = machine.reduce(resolved(), ScanInput.ItemRefreshed(gone, home))
        assertEquals("Resolved.TrashedHere", t.state.name)
    }

    @Test
    fun dismiss_back_and_the_eight_second_timer_close_the_sheet() {
        listOf(ScanInput.Dismiss, ScanInput.Back, ScanInput.AutoDismissElapsed).forEach { input ->
            assertEquals(ScanState.Idle, machine.reduce(resolved(), input).state, "$input")
            assertEquals(
                ScanState.Idle,
                machine.reduce(ScanState.Failed(tag, TaldroError.Overflow, null), input).state,
                "$input",
            )
        }
    }

    // --- Queued ---

    @Test
    fun a_scan_over_a_dirty_field_queues_and_resumes_its_job() {
        val fromIdle = machine.reduce(ScanState.Idle, scanned(context = dirty))
        assertEquals(ScanState.Queued(tag, ScanState.Idle), fromIdle.state)
        assertEquals("Queued", fromIdle.state.name)

        val stowing = ScanState.Stowing(BoxRef(box.id, "Box A", emptyList()), SessionId(1), null)
        val fromStow = machine.reduce(stowing, scanned(context = dirty))
        assertEquals(ScanState.Queued(tag, stowing), fromStow.state)
        assertTrue(fromStow.effects.isEmpty(), "no row is begun for a queued scan (5.6)")

        clock.advance(3.seconds)
        val settled = machine.reduce(fromStow.state, ScanInput.FieldSettled)
        assertEquals(stowing, settled.state)
        assertEquals(listOf(ScanEffect.BeginRow(tag.copy(at = clock.now()), null)), settled.effects)
    }

    @Test
    fun a_second_scan_replaces_the_queued_one_with_neutral() {
        val second = ScannedTag("t-box", ScanSource.NFC, clock.now())
        val t = machine.reduce(ScanState.Queued(tag, ScanState.Idle), scanned(tag = second))
        assertEquals(ScanState.Queued(second, ScanState.Idle), t.state)
        assertEquals(listOf(ScanEffect.Haptic(Feedback.NEUTRAL)), t.effects)
    }

    @Test
    fun a_context_change_that_would_end_the_resumed_job_downgrades_it_to_idle() {
        val stowing = ScanState.Stowing(BoxRef(box.id, "Box A", emptyList()), SessionId(1), null)
        val queued = ScanState.Queued(tag, stowing)
        val left = machine.reduce(queued, ScanInput.ContextChanged(onItem))
        assertEquals(ScanState.Queued(tag, ScanState.Idle), left.state)
        assertEquals(queued, machine.reduce(queued, ScanInput.ContextChanged(onScan)).state)

        val linking = ScanState.Queued(tag, ScanState.Linking(drill.id, null))
        assertEquals(linking, machine.reduce(linking, ScanInput.ContextChanged(onItem)).state)
        assertEquals(
            ScanState.Queued(tag, ScanState.Idle),
            machine.reduce(linking, ScanInput.ContextChanged(onItem.copy(itemOnTop = box.id))).state,
        )
    }

    @Test
    fun done_while_a_scan_waits_releases_it_and_ends_the_stow_session() {
        val stowing = ScanState.Stowing(BoxRef(box.id, "Box A", emptyList()), SessionId(1), null)
        val queued = ScanState.Queued(tag, stowing)
        clock.advance(2.seconds)

        // 4.3: the Tape row's **Open** settles the field and sends `Done`. The release carries no `JobRef`,
        // so the scan re-enters against `Idle` and takes the sheet path instead of a `StowController` the
        // user can no longer see; dropping the `Done` here would stow it from a screen they have left.
        val t = machine.reduce(queued, ScanInput.Done)
        assertEquals(ScanState.Idle, t.state)
        assertEquals(listOf(ScanEffect.BeginRow(tag.copy(at = clock.now()), null)), t.effects)

        // A sheet sends no `Done`, so a queued scan behind one is left exactly as it is (task 8's resume).
        val sheet = ScanState.Queued(tag, ScanState.Resolved(tag, Resolution.Unknown(tag.value)))
        val untouched = machine.reduce(sheet, ScanInput.Done)
        assertEquals(sheet, untouched.state)
        assertTrue(untouched.effects.isEmpty())
    }

    // --- Stowing and Linking ---

    @Test
    fun a_scan_in_stowing_begins_a_row_for_the_box() {
        val stowing = ScanState.Stowing(BoxRef(box.id, "Box A", emptyList()), SessionId(1), null)
        val t = machine.reduce(stowing, scanned())
        assertEquals(stowing, t.state)
        assertEquals(listOf(ScanEffect.BeginRow(tag, JobRef.Stow(stowing.box))), t.effects)
    }

    @Test
    fun stowing_ends_on_done_back_and_a_context_change_and_rearms_after_a_row() {
        val stowing = ScanState.Stowing(BoxRef(box.id, "Box A", emptyList()), SessionId(1), RowId(3))
        assertEquals(ScanState.Idle, machine.reduce(stowing, ScanInput.Done).state)
        assertEquals(ScanState.Idle, machine.reduce(stowing, ScanInput.Back).state)
        assertEquals(ScanState.Idle, machine.reduce(stowing, ScanInput.ContextChanged(onItem)).state)
        assertEquals(stowing, machine.reduce(stowing, ScanInput.ContextChanged(onScan)).state)

        val outcome = RowOutcome(RowStatus.Refused(RefusalReason.Self), emptyList(), "Box A", box.id, null)
        val performed = machine.reduce(stowing, ScanInput.Performed(RowId(3), outcome))
        assertEquals(stowing.copy(activeRow = null), performed.state)
        assertEquals(listOf(ScanEffect.Arm), performed.effects, "gesture platforms re-arm per row (7.1)")
    }

    @Test
    fun stowing_renames_a_row_and_switches_inventory_through_a_command() {
        val stowing = ScanState.Stowing(BoxRef(box.id, "Box A", emptyList()), SessionId(1), null)
        val renamed = machine.reduce(stowing, ScanInput.Rename(RowId(2), "Drill"))
        assertEquals(stowing, renamed.state)
        assertEquals(listOf(ScanEffect.Rename(RowId(2), "Drill")), renamed.effects)

        val switched = machine.reduce(stowing, ScanInput.SwitchInventory(other.id))
        assertEquals(ScanState.Idle, switched.state)
        assertEquals(
            listOf(ScanEffect.SendCommand(SessionCommand.SwitchInventory(other.id, null))),
            switched.effects,
        )
    }

    @Test
    fun the_box_path_arrives_through_item_refreshed() {
        val stowing = ScanState.Stowing(BoxRef(box.id, "Box A", emptyList()), SessionId(1), null)
        val t = machine.reduce(stowing, ScanInput.ItemRefreshed(box, home, path = listOf("Garage", "Shelf")))
        assertEquals(listOf("Garage", "Shelf"), assertIs<ScanState.Stowing>(t.state).box.path, "root first")
        assertEquals(box.id, assertIs<ScanState.Stowing>(t.state).box.id)
    }

    @Test
    fun add_tag_by_scan_enters_linking_and_every_exit_returns_to_idle() {
        val entered = machine.reduce(ScanState.Idle, ScanInput.AddTagByScan(drill.id))
        val linking = assertIs<ScanState.Linking>(entered.state)
        assertEquals(drill.id, linking.itemId)
        assertEquals("Linking", linking.name)
        assertEquals(listOf(ScanEffect.BeginTapeSession(linking), ScanEffect.Arm), entered.effects)

        val scan = machine.reduce(linking, scanned(context = onItem))
        assertEquals(ScanState.Idle, scan.state)
        assertEquals(listOf(ScanEffect.BeginRow(tag, JobRef.Link(drill.id))), scan.effects)

        assertEquals(ScanState.Idle, machine.reduce(linking, ScanInput.Cancel).state)
        assertEquals(ScanState.Idle, machine.reduce(linking, ScanInput.Back).state)
        assertEquals(linking, machine.reduce(linking, ScanInput.ContextChanged(onItem)).state)
        assertEquals(
            ScanState.Idle,
            machine.reduce(linking, ScanInput.ContextChanged(onItem.copy(itemOnTop = box.id))).state,
        )
    }

    @Test
    fun every_state_renders_its_name_verbatim() {
        assertEquals("Idle", ScanState.Idle.name)
        assertEquals("Resolving", ScanState.Resolving(1, tag).name)
        assertEquals("Provisional", ScanState.Provisional(1, tag, guess, false).name)
        assertEquals("Failed", ScanState.Failed(tag, TaldroError.Overflow, null).name)
        val match = LookupMatch(inventory = other, item = foreign)
        assertEquals("Resolved.Elsewhere", resolved(Resolution.Elsewhere(tag.value, match)).name)
        assertEquals("Resolved.Several", resolved(Resolution.Several(tag.value, listOf(match))).name)
        assertEquals("Resolved.TrashedHere", resolved(Resolution.TrashedHere(tag.value, drill, home)).name)
    }

    @Test
    fun an_input_a_state_does_not_handle_changes_nothing() {
        val pairs = listOf(
            ScanState.Idle to ScanInput.Open,
            ScanState.Idle to ScanInput.Done,
            ScanState.Idle to ScanInput.QuantityFlush,
            resolved() to ScanInput.Restore,
            resolved() to ScanInput.Cancel,
            ScanState.Failed(tag, TaldroError.Overflow, null) to ScanInput.StowInto,
            ScanState.Linking(drill.id, null) to ScanInput.CheckOut,
        )
        pairs.forEach { (state, input) ->
            val t = machine.reduce(state, input)
            assertEquals(state, t.state, "$state × $input")
            assertTrue(t.effects.isEmpty(), "$state × $input")
        }
    }
}
```

- [ ] **Step 5: Failing tests — the pipeline and the session reset**

The six controllers arrive in tasks 8 and 9, so the test builds its own `ScanPipeline` over the graph's
parts with a substituted `ControllerFactory` and its own command channel.

Which pump a case uses is a rule, not a preference, and it is the one task 3's two `FakeTaldroServerTest` cases
pin. The fake's engine answers on `Dispatchers.Unconfined`, so a request made on the test dispatcher is answered
inside the instant it is made and `runCurrent()` returns with the answer in hand — **and `advanceUntilIdle()`
also runs every armed timer to its end.** Every `Resolved.*` transition arms one: `StartAutoDismiss`, 8 s, after
which `Resolved × AutoDismissElapsed` closes the sheet and leaves the state `Idle`. So a pump that has to observe
a `Resolved.*` state pumps with `runCurrent()` — `stowing(rig)`'s first and the `Switch` case's are the two that
do — while a pump after a `StowInto`, a `Switch` or a `Dismiss` may be `advanceUntilIdle()`, because each of
those transitions emits `CancelAutoDismiss` and no `Stowing` row arms a timer of its own.

Create `app/shared/src/commonTest/kotlin/com/taldro/app/scan/ScanPipelineTest.kt`:

```kotlin
package com.taldro.app.scan

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.auth.SessionCommand
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.job.ControllerFactory
import com.taldro.app.job.JobController
import com.taldro.app.job.RefusalReason
import com.taldro.app.job.RowOutcome
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.Feedback
import com.taldro.app.repo.ItemRepository
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowEffect
import com.taldro.app.tape.RowStatus
import com.taldro.app.tape.TapeUndo
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class ScanPipelineTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)

    /** Stands in for tasks 8 and 9: moves what it is handed into `boxId`, refuses anything else. */
    private class TestController(
        override val ref: JobRef,
        private val items: ItemRepository,
        private val boxId: String?,
        val seen: MutableList<Resolution> = mutableListOf(),
    ) : JobController {
        override suspend fun onResolution(r: Resolution): RowOutcome {
            seen += r
            val item = (r as? Resolution.Here)?.item
                ?: return RowOutcome(RowStatus.Refused(RefusalReason.Self), emptyList(), r.tag, null, null)
            if (item.id == boxId) {
                return RowOutcome(RowStatus.Refused(RefusalReason.Self), emptyList(), item.name, item.id, null)
            }
            return when (val answer = items.move(item.id, boxId)) {
                is ApiResult.Ok ->
                    RowOutcome(
                        RowStatus.Done,
                        listOf(RowEffect.Moved(item.id, item.parentId, boxId)),
                        answer.value.name,
                        item.id,
                        null,
                    )
                is ApiResult.Err ->
                    RowOutcome(
                        RowStatus.Failed(answer.error, retryable = true),
                        emptyList(),
                        item.name,
                        item.id,
                        null,
                    )
            }
        }
    }

    private class TestControllers(
        items: ItemRepository,
        index: com.taldro.app.index.TagIndex,
        active: com.taldro.app.auth.ActiveInventory,
    ) : ControllerFactory(items, index, active) {
        val built = mutableListOf<JobController>()

        override fun from(ref: JobRef): JobController {
            val box = when (ref) {
                is JobRef.Stow -> ref.box.id
                is JobRef.Move -> ref.targetParentId
                else -> null
            }
            return TestController(ref, items, box).also { built += it }
        }
    }

    private class Rig(
        val g: TestGraph,
        val s: Seeded,
        val other: InventorySummary,
        val controllers: TestControllers,
        val commands: Channel<SessionCommand>,
        val pipeline: ScanPipeline,
    ) {
        val inv: String get() = s.inventory.id

        fun tag(value: String) = ScannedTag(value, ScanSource.NFC, g.clock.now())

        /** Advances the clock past the dedupe window, so a burst is never taken for a repeat. */
        fun freshTag(value: String): ScannedTag {
            g.clock.advance((DEDUPE_MS + 1).milliseconds)
            return tag(value)
        }

        fun context(ctx: ScanContext) {
            g.graph.scanContext.value = ctx
            pipeline.input(ScanInput.ContextChanged(ctx))
        }

        fun writes(): List<Pair<String, String>> =
            g.server.requests
                .filter { it.method != "GET" }
                .map { it.method to it.path.substringAfterLast('/') }

        fun statuses() = g.tape.rows.value.sortedBy { it.id.value }.map { it.status }
    }

    /**
     * The pipeline reads the index — the provisional sheet, the row labels, the `MoveTarget` descendant guard —
     * so the rig opts in to it; `TestGraph` suppresses it by default. `signedIn` waits for the rebuild.
     */
    private suspend fun TestScope.rig(): Rig {
        val g = TestGraph(scheduler = testScheduler, forceNoIndex = false)
        val owner = g.server.addUser("owner@example.com")
        val seeded = g.server.seedInventory(owner, "Home")
        val other = g.server.addInventory("e2e other", owner)
        g.server.addItem(other.id, "e2e other", tags = listOf("e2e-item-other"))
        g.signedIn(owner, seeded.inventory.id)
        val controllers = TestControllers(g.items, g.index, g.active)
        val commands = Channel<SessionCommand>(Channel.UNLIMITED)
        val pipeline = ScanPipeline(
            machine = ScanMachine(g.clock),
            resolver = g.graph.resolver,
            tape = g.tape,
            haptics = g.haptics,
            controllers = controllers,
            scanContext = g.graph.scanContext,
            sessionCommands = commands,
            scope = g.scope,
            dispatcher = g.dispatcher,
            index = g.index,
            items = g.items,
            undo = TapeUndo(g.items),
            scanner = g.scanner,
            active = g.active,
        )
        val rig = Rig(g, seeded, other, controllers, commands, pipeline)
        rig.context(ScanContext(ScanHost.Scan, null, false, null, null))
        runCurrent()
        g.server.clearRequests()
        g.haptics.clear()
        return rig
    }

    /** Drives the machine into `Stowing(box A)` the way the sheet does, then clears what that cost. */
    private suspend fun TestScope.stowing(rig: Rig) {
        rig.pipeline.submit(rig.tag("e2e-box-a"))
        // `runCurrent()`: the fake answers inside this instant, while `advanceUntilIdle()` would also run the
        // 8 s auto-dismiss `Resolved.Here` arms and close the sheet before `StowInto` is sent.
        runCurrent()
        assertEquals("Resolved.Here", rig.pipeline.state.value.name)
        rig.pipeline.input(ScanInput.StowInto)
        // Safe: `stowInto` emits `CancelAutoDismiss`, and no `Stowing` row arms a timer.
        advanceUntilIdle()
        val state = assertIs<ScanState.Stowing>(rig.pipeline.state.value)
        assertEquals(rig.s.boxA.id, state.box.id)
        assertEquals(rig.g.tape.currentSession.value, state.session)
        rig.g.server.clearRequests()
        rig.g.haptics.clear()
    }

    // --- submit: hygiene, dedupe, rows ---

    @Test
    fun a_rejected_code_creates_no_event_and_no_row() = runTest(dispatcher) {
        val rig = rig()
        stowing(rig)
        listOf("", "   ", "x".repeat(TagHygiene.MAX_LENGTH + 1)).forEach { rig.pipeline.submit(rig.tag(it)) }
        advanceUntilIdle()
        assertTrue(rig.g.tape.rows.value.isEmpty(), "hygiene runs before a row exists (5.6)")
        assertTrue(rig.g.server.requests.isEmpty())
        assertEquals(List(3) { Feedback.REFUSED }, rig.g.haptics.playedFeedback())
        assertEquals(TagHygiene.TOO_LONG, rig.pipeline.status.value)
    }

    @Test
    fun the_same_tag_inside_the_dedupe_window_is_neutral_and_creates_nothing() = runTest(dispatcher) {
        val rig = rig()
        stowing(rig)
        rig.pipeline.submit(rig.freshTag("e2e-item-a"))
        advanceUntilIdle()
        assertEquals(1, rig.g.tape.rows.value.size)
        rig.g.haptics.clear()

        rig.g.clock.advance((DEDUPE_MS - 1).milliseconds)
        rig.pipeline.submit(rig.tag("e2e-item-a"))
        advanceUntilIdle()
        assertEquals(1, rig.g.tape.rows.value.size, "a duplicate never gets a row")
        assertEquals(listOf(Feedback.NEUTRAL), rig.g.haptics.playedFeedback())

        rig.pipeline.submit(rig.freshTag("e2e-item-a"))
        advanceUntilIdle()
        assertEquals(2, rig.g.tape.rows.value.size, "past the window it is a fresh scan")
    }

    @Test
    fun a_burst_keeps_scan_order_and_shows_every_pending_row_at_once() = runTest(dispatcher) {
        val rig = rig()
        stowing(rig)
        val gate = rig.g.server.gate("PATCH", "/inventories/${rig.inv}/items")
        rig.pipeline.submit(rig.freshTag("e2e-item-a"))
        advanceTimeBy(1)
        rig.pipeline.submit(rig.freshTag("e2e-item-c"))
        rig.pipeline.submit(rig.freshTag("e2e-item-d"))
        runCurrent()
        assertEquals(
            listOf("e2e-item-a", "e2e-item-c", "e2e-item-d"),
            rig.g.tape.rows.value.sortedBy { it.id.value }.map { it.tag },
            "every accepted scan is a Pending row the moment it is accepted (5.6)",
        )
        assertEquals(List(3) { RowStatus.Pending }, rig.statuses())

        gate.arrived.await()
        gate.release.complete(Unit)
        advanceUntilIdle()
        assertEquals(List(3) { RowStatus.Done }, rig.statuses())
        assertEquals(
            listOf(rig.s.itemA.id, rig.s.itemC.id, rig.s.itemD.id),
            rig.g.tape.rows.value.sortedBy { it.id.value }.map { it.itemId },
        )
    }

    @Test
    fun a_full_channel_fails_the_row_as_overflow_inside_stow() = runTest(dispatcher) {
        val rig = rig()
        stowing(rig)
        val gate = rig.g.server.gate("GET", "/lookup/")
        repeat(CHANNEL_CAPACITY + 4) { i ->
            rig.pipeline.submit(rig.freshTag("e2e-burst-$i"))
            if (i == 0) advanceTimeBy(1)
        }
        runCurrent()
        val failed = rig.g.tape.rows.value.filter { it.status is RowStatus.Failed }
        assertEquals(3, failed.size, "one is in flight, sixteen are buffered, three overflow")
        failed.forEach {
            val status = assertIs<RowStatus.Failed>(it.status)
            assertEquals(TaldroError.Overflow, status.error)
            assertTrue(status.retryable, "the row keeps Retry (11.1)")
        }
        assertEquals(CHANNEL_CAPACITY + 4, rig.g.tape.rows.value.size, "no accepted scan is lost")
        assertTrue(Feedback.REFUSED in rig.g.haptics.playedFeedback())
        gate.arrived.await()
        gate.release.complete(Unit)
        advanceUntilIdle()
        assertTrue(rig.g.tape.rows.value.none { it.status == RowStatus.Pending }, "no row outlives its event")
    }

    @Test
    fun a_full_channel_outside_stow_drops_the_scan_without_a_row() = runTest(dispatcher) {
        val rig = rig()
        val gate = rig.g.server.gate("GET", "/lookup/")
        repeat(CHANNEL_CAPACITY + 4) { i ->
            rig.pipeline.submit(rig.freshTag("e2e-burst-$i"))
            if (i == 0) advanceTimeBy(1)
        }
        runCurrent()
        assertTrue(rig.g.tape.rows.value.isEmpty(), "outside Stow a dropped scan has no row")
        assertEquals(TOO_FAST, rig.pipeline.status.value)
        assertTrue(Feedback.REFUSED in rig.g.haptics.playedFeedback())
        gate.arrived.await()
        gate.release.complete(Unit)
        advanceUntilIdle()
    }

    @Test
    fun a_tap_waits_for_a_channel_slot_instead_of_dropping() = runTest(dispatcher) {
        val rig = rig()
        stowing(rig)
        val gate = rig.g.server.gate("GET", "/lookup/")
        repeat(CHANNEL_CAPACITY + 1) { i ->
            rig.pipeline.submit(rig.freshTag("e2e-fill-$i"))
            if (i == 0) advanceTimeBy(1)
        }
        runCurrent()
        val controller = TestController(JobRef.Move(rig.s.itemD.id, null), rig.g.items, null)
        val here = Resolution.Here("e2e-item-d", rig.s.itemD, rig.s.inventory, emptyList())
        rig.pipeline.perform(controller, here)
        runCurrent()
        assertEquals(
            RowStatus.Pending,
            rig.g.tape.rows.value.first().status,
            "the marked row is exactly what the user sees while the tap waits",
        )
        gate.arrived.await()
        gate.release.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(here), controller.seen, "the tap was never dropped")
    }

    // --- one writer ---

    @Test
    fun no_two_writes_are_ever_in_flight_together() = runTest(dispatcher) {
        val rig = rig()
        stowing(rig)
        listOf("e2e-item-a", "e2e-item-c", "e2e-item-d").forEach { rig.pipeline.submit(rig.freshTag(it)) }
        advanceUntilIdle()
        assertEquals(
            listOf("PATCH" to rig.s.itemA.id, "PATCH" to rig.s.itemC.id, "PATCH" to rig.s.itemD.id),
            rig.writes(),
            "the drain serialises every write, in scan order",
        )
    }

    @Test
    fun a_dismiss_during_a_lookup_is_reduced_first_and_the_confirmation_is_dropped() = runTest(dispatcher) {
        val rig = rig()
        val gate = rig.g.server.gate("GET", "/inventories/${rig.inv}/lookup/")
        rig.pipeline.submit(rig.tag("e2e-item-a"))
        advanceUntilIdle()
        assertIs<ScanState.Provisional>(rig.pipeline.state.value)

        rig.pipeline.input(ScanInput.Dismiss)
        advanceUntilIdle()
        assertEquals(ScanState.Idle, rig.pipeline.state.value)
        gate.arrived.await()
        gate.release.complete(Unit)
        advanceUntilIdle()
        assertEquals(ScanState.Idle, rig.pipeline.state.value, "the state no longer holds that seq")
    }

    @Test
    fun reset_mid_write_leaves_no_state_and_forgets_the_dedupe_memory() = runTest(dispatcher) {
        val rig = rig()
        stowing(rig)
        val gate = rig.g.server.gate("PATCH", "/inventories/${rig.inv}/items")
        rig.pipeline.submit(rig.freshTag("e2e-item-a"))
        gate.arrived.await()
        assertEquals(1, rig.g.tape.rows.value.size, "the PATCH is in flight")

        rig.pipeline.reset()
        advanceUntilIdle()
        assertEquals(ScanState.Idle, rig.pipeline.state.value)
        assertNull(rig.pipeline.status.value)
        gate.release.complete(Unit)
        advanceUntilIdle()

        rig.g.tape.clear()
        rig.g.server.clearRequests()
        rig.pipeline.submit(rig.tag("e2e-item-a"))
        advanceUntilIdle()
        assertTrue(
            rig.g.server.requests.any { it.path.endsWith("/lookup/e2e-item-a") },
            "the same tag resolves again immediately after a reset",
        )
    }

    // --- retry, undo, commands, haptics ---

    @Test
    fun retry_re_resolves_the_tag_against_a_controller_rebuilt_from_the_row() = runTest(dispatcher) {
        val rig = rig()
        stowing(rig)
        rig.g.server.fail("PATCH", "/inventories/${rig.inv}/items/${rig.s.itemA.id}", 503, "unavailable")
        rig.pipeline.submit(rig.freshTag("e2e-item-a"))
        advanceUntilIdle()
        val row = rig.g.tape.rows.value.single()
        assertIs<RowStatus.Failed>(row.status)

        rig.g.server.clearRequests()
        rig.controllers.built.clear()
        rig.pipeline.retry(row.id)
        runCurrent()
        assertEquals(RowStatus.Pending, rig.g.tape.rows.value.single().status)
        advanceUntilIdle()
        assertEquals(RowStatus.Done, rig.g.tape.rows.value.single().status)
        assertTrue(
            rig.g.server.requests.any { it.path.endsWith("/lookup/e2e-item-a") },
            "Retry re-resolves rather than replaying a stored resolution (5.6)",
        )
        assertEquals(
            JobRef.Stow(BoxRef(rig.s.boxA.id, rig.s.boxA.name, emptyList())),
            rig.controllers.built.single().ref,
        )
    }

    @Test
    fun undo_runs_the_inverse_and_ignores_a_row_that_may_not_be_undone() = runTest(dispatcher) {
        val rig = rig()
        stowing(rig)
        rig.pipeline.submit(rig.freshTag("e2e-item-a"))
        advanceUntilIdle()
        val row = rig.g.tape.rows.value.single()
        assertEquals(RowStatus.Done, row.status)

        rig.pipeline.undo(row.id)
        runCurrent()
        assertEquals(RowStatus.Undoing, rig.g.tape.rows.value.single().status)
        advanceUntilIdle()
        assertEquals(RowStatus.Undone, rig.g.tape.rows.value.single().status)
        assertNull(rig.g.server.item(rig.inv, rig.s.itemA.id)!!.parentId)

        rig.pipeline.undo(row.id)
        advanceUntilIdle()
        assertEquals(RowStatus.Undone, rig.g.tape.rows.value.single().status, "an Undone row is ignored")
    }

    @Test
    fun switch_sends_a_session_command_and_never_touches_session() = runTest(dispatcher) {
        val rig = rig()
        rig.pipeline.submit(rig.tag("e2e-item-other"))
        // `runCurrent()` again: `Resolved.Elsewhere` arms the 8 s auto-dismiss, which a full pump would fire.
        runCurrent()
        assertEquals("Resolved.Elsewhere", rig.pipeline.state.value.name)

        rig.pipeline.input(ScanInput.Switch)
        // Safe: the `Switch` reduction is due now, so it runs before the 8 s timer and cancels it.
        advanceUntilIdle()
        assertEquals(ScanState.Idle, rig.pipeline.state.value)
        assertEquals(
            SessionCommand.SwitchInventory(rig.other.id, rig.tag("e2e-item-other")),
            rig.commands.tryReceive().getOrNull(),
        )
        assertEquals(rig.inv, rig.g.active.id, "Session performs the switch on its own scope (6.2)")
    }

    @Test
    fun every_row_outcome_plays_its_haptic() = runTest(dispatcher) {
        val rig = rig()
        stowing(rig)
        rig.pipeline.submit(rig.freshTag("e2e-item-a"))
        advanceUntilIdle()
        assertEquals(listOf(Feedback.ADDED), rig.g.haptics.playedFeedback())

        rig.g.haptics.clear()
        rig.pipeline.submit(rig.freshTag("e2e-box-a"))
        advanceUntilIdle()
        assertEquals(listOf(Feedback.REFUSED), rig.g.haptics.playedFeedback(), "the box refuses itself")

        rig.g.haptics.clear()
        rig.g.server.fail("PATCH", "/inventories/${rig.inv}/items/${rig.s.itemC.id}", 500, "internal")
        rig.pipeline.submit(rig.freshTag("e2e-item-c"))
        advanceUntilIdle()
        assertEquals(listOf(Feedback.ERROR), rig.g.haptics.playedFeedback())
    }

    @Test
    fun a_queued_scan_gets_its_row_when_the_field_settles() = runTest(dispatcher) {
        val rig = rig()
        stowing(rig)
        rig.context(ScanContext(ScanHost.Scan, null, dirty = true, null, null))
        advanceUntilIdle()
        rig.pipeline.submit(rig.freshTag("e2e-item-a"))
        advanceUntilIdle()
        assertIs<ScanState.Queued>(rig.pipeline.state.value)
        assertTrue(rig.g.tape.rows.value.isEmpty(), "a queued scan has no row until it is released")

        rig.context(ScanContext(ScanHost.Scan, null, dirty = false, null, null))
        rig.pipeline.input(ScanInput.FieldSettled)
        advanceUntilIdle()
        assertIs<ScanState.Stowing>(rig.pipeline.state.value)
        assertEquals(RowStatus.Done, rig.g.tape.rows.value.single().status)
        assertEquals(rig.s.boxA.id, rig.g.server.item(rig.inv, rig.s.itemA.id)!!.parentId)
    }

    @Test
    fun a_scan_queued_behind_a_write_is_still_released_by_a_settled_field() = runTest(dispatcher) {
        val rig = rig()
        stowing(rig)
        val gate = rig.g.server.gate("PATCH", "/inventories/${rig.inv}/items")
        rig.pipeline.submit(rig.freshTag("e2e-item-a"))
        gate.arrived.await()

        // The drain is inside that PATCH. The second scan is enqueued while the field is dirty and is reduced
        // only when the write finishes, so `FieldSettled` has to wait behind it in the same channel: reduced
        // ahead of it, it would find no `Queued` state to release and the scan would queue against the stale
        // snapshot for good (5.6, 5.9).
        rig.context(ScanContext(ScanHost.Scan, null, dirty = true, null, null))
        rig.pipeline.submit(rig.freshTag("e2e-item-c"))
        runCurrent()
        rig.context(ScanContext(ScanHost.Scan, null, dirty = false, null, null))
        rig.pipeline.input(ScanInput.FieldSettled)
        runCurrent()

        gate.release.complete(Unit)
        advanceUntilIdle()
        assertIs<ScanState.Stowing>(rig.pipeline.state.value, "the queued scan was released, not left waiting")
        assertEquals(List(2) { RowStatus.Done }, rig.statuses())
    }

    @Test
    fun done_while_a_scan_waits_ends_stow_and_the_scan_takes_the_sheet_path() = runTest(dispatcher) {
        val rig = rig()
        stowing(rig)
        rig.context(ScanContext(ScanHost.Scan, null, dirty = true, null, null))
        advanceUntilIdle()
        rig.pipeline.submit(rig.freshTag("e2e-item-a"))
        advanceUntilIdle()
        assertIs<ScanState.Queued>(rig.pipeline.state.value)

        // The Tape row's **Open** (task 9): the rename field is settled, then `Done`. `FieldSettled` goes onto
        // the event channel while `Done` is reduced straight away, so `Done` is reduced against `Queued` —
        // where it releases the scan and ends the session together (4.3). Settling first is what makes the
        // context clean before the release is enqueued, so the scan does not queue a second time.
        rig.context(ScanContext(ScanHost.Scan, null, dirty = false, null, null))
        rig.pipeline.input(ScanInput.FieldSettled)
        rig.pipeline.input(ScanInput.Done)
        // `runCurrent()`: the released scan resolves inside this instant, and a full pump would also run the
        // 8 s auto-dismiss the sheet it opens arms.
        runCurrent()
        assertEquals("Resolved.Here", rig.pipeline.state.value.name, "released, not dropped")
        assertTrue(rig.g.tape.rows.value.isEmpty(), "and not stowed into the session `Done` ended")
        assertTrue(rig.writes().isEmpty(), "no StowController ran behind the panel the user left")
    }

    @Test
    fun rows_begun_before_done_still_finish() = runTest(dispatcher) {
        val rig = rig()
        stowing(rig)
        val gate = rig.g.server.gate("PATCH", "/inventories/${rig.inv}/items")
        rig.pipeline.submit(rig.freshTag("e2e-item-a"))
        advanceTimeBy(1)
        rig.pipeline.submit(rig.freshTag("e2e-item-c"))
        runCurrent()
        rig.pipeline.input(ScanInput.Done)
        advanceUntilIdle()
        assertEquals(ScanState.Idle, rig.pipeline.state.value)
        gate.arrived.await()
        gate.release.complete(Unit)
        advanceUntilIdle()
        assertEquals(List(2) { RowStatus.Done }, rig.statuses(), "Done during a burst finishes its rows")
    }

    @Test
    fun a_pick_context_selects_the_target_and_leaves_the_state_idle() = runTest(dispatcher) {
        val rig = rig()
        val picked = mutableListOf<ScanEffect>()
        backgroundScope.launch { rig.pipeline.navigation.collect { picked += it } }
        runCurrent()
        rig.context(ScanContext(ScanHost.Browse, null, false, pickMoveOf = rig.s.boxA.id, null))
        advanceUntilIdle()

        rig.pipeline.submit(rig.freshTag("e2e-item-c"))
        advanceUntilIdle()
        assertEquals(ScanState.Idle, rig.pipeline.state.value, "a pick never opens a sheet (4.7)")
        assertEquals(emptyList(), picked, "item C is inside box A, so it cannot be its own target")
        assertTrue(Feedback.NEUTRAL in rig.g.haptics.playedFeedback())

        rig.pipeline.submit(rig.freshTag("e2e-item-d"))
        advanceUntilIdle()
        assertEquals(listOf(ScanEffect.PickedInBrowse(rig.s.itemD.id)), picked)
        assertTrue(rig.g.tape.rows.value.isEmpty())
    }
}
```

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/auth/SessionTest.kt` (task 3's class; the
imports it needs are `com.taldro.app.scan.ScanContext`, `ScanHost`, `ScanState`, `com.taldro.app.tape.JobRef`,
`com.taldro.app.fake.seedInventory`). The class has no dispatcher field — every case in it is a plain
`runTest { }` — so this one builds its graph on `testScheduler` the same way:

```kotlin
    @Test
    fun sign_out_resets_a_real_pipeline_before_the_tape_and_the_caches_go() = runTest {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@example.com")
        val seeded = g.server.seedInventory(owner, "Home")
        g.signedIn(owner, seeded.inventory.id)
        g.scanContext(ScanContext(ScanHost.Scan, null, false, null, null))
        g.tape.begin("e2e-item-a", JobRef.Restore(seeded.itemA.id), "e2e item A", null)
        advanceUntilIdle()
        assertEquals(1, g.tape.rows.value.size)

        g.session.signOut(SignOutReason.UserRequested)
        advanceUntilIdle()
        assertEquals(ScanState.Idle, g.pipeline.state.value)
        assertTrue(g.tape.rows.value.isEmpty(), "there is no Retry after sign-out because there is no row")
        assertNull(g.session.current.value)

        g.session.signOut(SignOutReason.UserRequested)
        advanceUntilIdle()
        assertNull(g.session.current.value, "signOut stays idempotent with a real pipeline part")
    }
```

- [ ] **Step 6: Run to verify failure**

Run from `app/`:

```bash
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.tape.*' \
  --tests 'com.taldro.app.scan.ScanMachineTest' --tests 'com.taldro.app.scan.ScanPipelineTest'
```

Expected: `BUILD FAILED` on `:shared:compileDebugUnitTestKotlinAndroid` with, among others,
`e: … TapeTest.kt:… Unresolved reference 'Tape'.`, `… 'JobRef'.`, `… 'RowStatus'.`,
`e: … ScanMachineTest.kt:… Unresolved reference 'ScanMachine'.`, `… 'ScanState'.`, `… 'ScanInput'.`,
`e: … ScanPipelineTest.kt:… Unresolved reference 'ControllerFactory'.`, `… 'ScanPipeline'.` — nothing in
`tape/`, `job/` or the machine exists yet.

- [ ] **Step 7: The job contracts**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/job/JobKind.kt`:

```kotlin
package com.taldro.app.job

/** What a Tape row did (spec 5.7). `CheckOut` is a move whose target is the root. */
enum class JobKind { Stow, Move, CheckOut, Restore, Link, Create, Quantity }
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/job/RefusalReason.kt`:

```kotlin
package com.taldro.app.job

import com.taldro.app.api.generated.models.LookupMatch

/** Why a controller refused a resolution without writing anything (spec 5.7). */
sealed interface RefusalReason {
    data object Self : RefusalReason

    data object AlreadyThere : RefusalReason

    data object Cycle : RefusalReason

    /** The banner names `matches[0].inventory` and offers Switch; `Several` lists them all (11.1). */
    data class Foreign(val matches: List<LookupMatch>) : RefusalReason

    data object Viewer : RefusalReason

    /** `details.item_id` from a 409 `tag_taken`, or the local holder's id. */
    data class TagTaken(val holderId: String) : RefusalReason
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/job/RowOutcome.kt`:

```kotlin
package com.taldro.app.job

import com.taldro.app.tape.RowEffect
import com.taldro.app.tape.RowStatus

/**
 * What a [JobController] finished with. `Tape.finish` overwrites the row's projection from it, which is
 * where a quick-created "Untitled" gets its id (spec 5.6).
 */
data class RowOutcome(
    val status: RowStatus,
    val effects: List<RowEffect>,
    val label: String,
    val itemId: String?,
    val thumbUrl: String?,
)
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/job/JobController.kt`:

```kotlin
package com.taldro.app.job

import com.taldro.app.scan.Resolution
import com.taldro.app.tape.JobRef

interface JobController {
    val ref: JobRef

    /** Exactly one call sequence per invocation; returns the finished row data. Never throws. */
    suspend fun onResolution(r: Resolution): RowOutcome
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/job/ControllerFactory.kt`:

```kotlin
package com.taldro.app.job

import com.taldro.app.auth.ActiveInventory
import com.taldro.app.index.TagIndex
import com.taldro.app.repo.ItemRepository
import com.taldro.app.tape.JobRef

/**
 * Rebuilds a controller from a row's [JobRef], for Retry and for a row-carrying event (spec 5.6). Total
 * over `JobRef` once tasks 8 and 9 have replaced their arms; `open` so `commonTest` can substitute a
 * factory before they have.
 */
open class ControllerFactory(
    protected val items: ItemRepository,
    protected val index: TagIndex,
    protected val active: ActiveInventory,
) {
    open fun from(ref: JobRef): JobController =
        when (ref) {
            is JobRef.Stow -> unbuilt(ref) // task 9: StowController(ref.box, items, index, active)
            is JobRef.Move -> unbuilt(ref) // task 8: MoveController(ref.itemId, ref.targetParentId, …)
            is JobRef.Restore -> unbuilt(ref) // task 8: RestoreController(ref.itemId, …)
            is JobRef.Link -> unbuilt(ref) // task 8: LinkTagController(ref.itemId, …)
            is JobRef.Create -> unbuilt(ref) // task 8: CreateController(ref.name, ref.parentId, …)
            is JobRef.Quantity -> unbuilt(ref) // task 8: QuantityController(ref.itemId, ref.from, ref.to, …)
        }

    private fun unbuilt(ref: JobRef): Nothing =
        error("no JobController for ${ref.kind}: tasks 8 and 9 replace this arm")
}
```

- [ ] **Step 8: The Tape**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/tape/RowEffect.kt`:

```kotlin
package com.taldro.app.tape

/** What a finished row changed on the server, in the order it was applied; undone in reverse (spec 5.6). */
sealed interface RowEffect {
    data class Moved(val itemId: String, val fromParentId: String?, val toParentId: String?) : RowEffect

    data class Created(val itemId: String) : RowEffect

    /** `parentAfterRestore` is the parent the restore response returned, never the pre-trash one (11.1). */
    data class Restored(val itemId: String, val parentAfterRestore: String?) : RowEffect

    data class Linked(val itemId: String, val tag: String) : RowEffect

    data class Quantity(val itemId: String, val from: Int, val to: Int) : RowEffect
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/tape/RowStatus.kt`:

```kotlin
package com.taldro.app.tape

import com.taldro.app.job.RefusalReason
import com.taldro.app.net.TaldroError

/** The row lifecycle of spec 5.6. `tape.row.status.<n>` renders [className] verbatim. */
sealed interface RowStatus {
    data object Pending : RowStatus

    data object Done : RowStatus

    /** `TaldroError.Overflow` is the client-side "Too fast" failure of 5.6. */
    data class Failed(val error: TaldroError, val retryable: Boolean) : RowStatus

    data class Refused(val reason: RefusalReason) : RowStatus

    /** An Undo is in flight; no buttons. */
    data object Undoing : RowStatus

    /** An inverse call failed. `undone` effects, counted from the end of `effects`, are already reversed. */
    data class UndoFailed(val error: TaldroError, val retryable: Boolean, val undone: Int) : RowStatus

    data object Undone : RowStatus
}

val RowStatus.className: String get() = this::class.simpleName!!
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/tape/JobRef.kt`:

```kotlin
package com.taldro.app.tape

import com.taldro.app.job.JobKind
import com.taldro.app.scan.BoxRef

/**
 * Enough to rebuild the controller for Retry: each variant carries exactly its controller's constructor
 * arguments (spec 5.7), so `ControllerFactory.from(ref)` is total. Never an `ItemDto`.
 */
sealed interface JobRef {
    val kind: JobKind

    data class Stow(val box: BoxRef) : JobRef {
        override val kind: JobKind get() = JobKind.Stow
    }

    data class Move(val itemId: String, val targetParentId: String?) : JobRef {
        override val kind: JobKind get() = if (targetParentId == null) JobKind.CheckOut else JobKind.Move
    }

    data class Restore(val itemId: String) : JobRef {
        override val kind: JobKind get() = JobKind.Restore
    }

    data class Link(val itemId: String) : JobRef {
        override val kind: JobKind get() = JobKind.Link
    }

    data class Create(val name: String, val parentId: String?) : JobRef {
        override val kind: JobKind get() = JobKind.Create
    }

    /** `from` is the quantity Undo restores (spec 5.7). */
    data class Quantity(val itemId: String, val from: Int, val to: Int) : JobRef {
        override val kind: JobKind get() = JobKind.Quantity
    }
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/tape/TapeRow.kt`:

```kotlin
package com.taldro.app.tape

import kotlin.jvm.JvmInline
import kotlin.time.Instant

@JvmInline
value class RowId(val value: Int)

@JvmInline
value class SessionId(val value: Int) {
    companion object {
        /** What `ScanMachine` puts in `Stowing` until `Tape.beginSession()` has answered (5.6). */
        val PENDING = SessionId(0)
    }
}

/** A projection: ids, a label and a thumbnail URL. A 300-item Stow session retains 300 of these, not 300 items. */
data class TapeRow(
    val id: RowId,
    val session: SessionId,
    val at: Instant,
    val tag: String,
    val inventoryId: String,
    val itemId: String?,
    val label: String,
    val thumbUrl: String?,
    val job: JobRef,
    val status: RowStatus,
    val effects: List<RowEffect>,
)

/** A row counts while the server has said `Done`, and while an undo of it is in flight (5.6). */
val TapeRow.counts: Boolean get() = status == RowStatus.Done || status == RowStatus.Undoing

fun List<TapeRow>.countingRows(): Int = count { it.counts }
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/tape/Tape.kt`:

```kotlin
package com.taldro.app.tape

import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.ClearablePart
import com.taldro.app.job.RowOutcome
import com.taldro.app.platform.AppClock
import com.taldro.app.platform.SystemClock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * The ordered session log of spec 5.6. Every mutation runs on `dispatcher` — the one writer of 5.1 — and
 * `withContext` on the dispatcher the caller is already on does not re-dispatch, so a row begun inside
 * `ScanPipeline.submit` is inserted before the next scan is accepted.
 */
class Tape(
    private val dispatcher: CoroutineDispatcher,
    private val clock: AppClock = SystemClock,
    private val activeInventory: ActiveInventory,
) : ClearablePart {
    private val _rows = MutableStateFlow<List<TapeRow>>(emptyList())

    /** Newest first, the whole session. */
    val rows: StateFlow<List<TapeRow>> = _rows.asStateFlow()

    private val _currentSession = MutableStateFlow(SessionId.PENDING)
    val currentSession: StateFlow<SessionId> = _currentSession.asStateFlow()

    private var nextRow = 0
    private var nextSession = 0

    fun rowsOf(session: SessionId): Flow<List<TapeRow>> =
        _rows.map { all -> all.filter { it.session == session } }.distinctUntilChanged()

    /** On entering `Stowing` or `Linking`; rows created while that state holds carry this id. */
    suspend fun beginSession(): SessionId =
        withContext(dispatcher) {
            val id = SessionId(++nextSession)
            _currentSession.value = id
            id
        }

    suspend fun begin(tag: String, job: JobRef, label: String, thumbUrl: String?): RowId =
        withContext(dispatcher) {
            val row =
                TapeRow(
                    id = RowId(++nextRow),
                    session = _currentSession.value,
                    at = clock.now(),
                    tag = tag,
                    inventoryId = activeInventory.id.orEmpty(),
                    itemId = null,
                    label = label,
                    thumbUrl = thumbUrl,
                    job = job,
                    status = RowStatus.Pending,
                    effects = emptyList(),
                )
            _rows.value = listOf(row) + _rows.value
            row.id
        }

    suspend fun finish(id: RowId, outcome: RowOutcome) =
        update(id) {
            it.copy(
                status = outcome.status,
                effects = outcome.effects,
                label = outcome.label,
                itemId = outcome.itemId,
                thumbUrl = outcome.thumbUrl,
            )
        }

    /** `Failed | UndoFailed` to `Pending`, for Retry; effects and label are kept until the next `finish`. */
    suspend fun restart(id: RowId) =
        update(id) {
            if (it.status is RowStatus.Failed || it.status is RowStatus.UndoFailed) {
                it.copy(status = RowStatus.Pending)
            } else {
                it
            }
        }

    suspend fun beginUndo(id: RowId) =
        update(id) {
            val undoable = it.status == RowStatus.Done ||
                (it.status as? RowStatus.UndoFailed)?.retryable == true
            if (undoable) it.copy(status = RowStatus.Undoing) else it
        }

    suspend fun finishUndo(id: RowId, status: RowStatus) = update(id) { it.copy(status = status) }

    suspend fun rename(id: RowId, label: String) = update(id) { it.copy(label = label) }

    /** On inventory switch and sign-out only (11.4). */
    override suspend fun clear() {
        withContext(dispatcher) {
            _rows.value = emptyList()
            _currentSession.value = SessionId.PENDING
        }
    }

    private suspend fun update(id: RowId, change: (TapeRow) -> TapeRow) {
        withContext(dispatcher) {
            _rows.value = _rows.value.map { if (it.id == id) change(it) else it }
        }
    }
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/tape/TapeUndo.kt`:

```kotlin
package com.taldro.app.tape

import com.taldro.app.net.ApiResult
import com.taldro.app.net.ErrorParser
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.ItemRepository

/**
 * Runs the inverse of each effect in reverse order, resuming at `effects.size - undone - 1` so a **Retry
 * undo** never replays an inverse that succeeded, and answers per the undo-failure table of spec 5.6.
 * An error inside an undo never leaves the row.
 */
class TapeUndo(private val items: ItemRepository) {
    suspend fun undo(row: TapeRow): RowStatus {
        var undone = (row.status as? RowStatus.UndoFailed)?.undone ?: 0
        var index = row.effects.size - undone - 1
        while (index >= 0) {
            val answer = invert(row.effects[index])
            if (answer is ApiResult.Err) return outcomeFor(answer.error, undone)
            undone++
            index--
        }
        return RowStatus.Undone
    }

    private suspend fun invert(effect: RowEffect): ApiResult<*> =
        when (effect) {
            is RowEffect.Moved -> items.move(effect.itemId, effect.fromParentId)
            is RowEffect.Created -> items.trash(effect.itemId)
            is RowEffect.Restored -> items.trash(effect.itemId)
            is RowEffect.Linked -> items.removeTag(effect.itemId, effect.tag)
            is RowEffect.Quantity -> items.setQuantity(effect.itemId, effect.from)
        }

    private fun outcomeFor(error: TaldroError, undone: Int): RowStatus =
        when {
            // The item is gone, so every remaining inverse addresses nothing; 6.4 invalidation already ran.
            error is TaldroError.NotFound && error.resource != ErrorParser.RESOURCE_INVENTORY -> RowStatus.Undone
            // 408, 5xx, network and client timeouts keep **Retry undo**; everything else (422 on parent_id,
            // 409 cycle, 403 forbidden, 401 unauthorized, a gone inventory) is final.
            error is TaldroError.Timeout || error is TaldroError.Server || error is TaldroError.Network ->
                RowStatus.UndoFailed(error, retryable = true, undone = undone)
            else -> RowStatus.UndoFailed(error, retryable = false, undone = undone)
        }
}
```

- [ ] **Step 9: The machine**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanContext.kt`:

```kotlin
package com.taldro.app.scan

/**
 * Where a scan arrives (spec section 4). `ScanContextProvider` derives the host from the back stack; a screen with
 * unsaved input sets `dirty` itself.
 */
enum class ScanHost { Scan, Item, Browse, Inert }

data class ScanContext(
    val host: ScanHost,
    val itemOnTop: String?,
    val dirty: Boolean,
    val pickMoveOf: String?,
    val pickAttachTag: String?,
) {
    companion object {
        val INITIAL = ScanContext(ScanHost.Inert, null, false, null, null)
    }
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanState.kt`:

```kotlin
package com.taldro.app.scan

import com.taldro.app.index.IndexEntry
import com.taldro.app.net.TaldroError
import com.taldro.app.tape.RowId
import com.taldro.app.tape.SessionId

/** The Stow box as a projection, never an `ItemDto` (spec 5.2). */
data class BoxRef(val id: String, val name: String, val path: List<String>)

/** The largest quantity the API accepts (API section 10). */
const val MAX_QUANTITY: Int = 1_000_000

/** Spec 5.2. [name] is the string the debug-only `scan.state` node renders verbatim. */
sealed interface ScanState {
    val name: String

    data object Idle : ScanState {
        override val name: String get() = "Idle"
    }

    /** `skeleton` turns true 150 ms in, which is when the sheet's skeleton may be composed (5.9). */
    data class Resolving(val seq: Long, val tag: ScannedTag, val skeleton: Boolean = false) : ScanState {
        override val name: String get() = "Resolving"
    }

    /** `silent` is a re-scan of the item on top of `Item`: the header flashed and no sheet opens (5.9). */
    data class Provisional(
        val seq: Long,
        val tag: ScannedTag,
        val guess: IndexEntry,
        val silent: Boolean,
    ) : ScanState {
        override val name: String get() = "Provisional"
    }

    /**
     * `pendingQuantity` is the coalesced stepper value not yet sent (5.7); null when nothing is pending. `path` is
     * the ancestors' names, root first, that the last `ItemRefreshed` carried; null until the single-item GET of
     * `FetchPath` has answered (4.4).
     */
    data class Resolved(
        val tag: ScannedTag,
        val resolution: Resolution,
        val pendingQuantity: Int? = null,
        val path: List<String>? = null,
    ) : ScanState {
        override val name: String get() = "Resolved." + resolution.variantName
    }

    data class Failed(val tag: ScannedTag, val error: TaldroError, val guess: IndexEntry?) : ScanState {
        override val name: String get() = "Failed"
    }

    data class Stowing(val box: BoxRef, val session: SessionId, val activeRow: RowId?) : ScanState {
        override val name: String get() = "Stowing"
    }

    data class Linking(val itemId: String, val activeRow: RowId?) : ScanState {
        override val name: String get() = "Linking"
    }

    /**
     * Remembers the state it interrupted, so the surface the scan arrived over survives it (5.2): `Stowing`
     * and `Linking` here, and a `Resolved` sheet once task 8 keeps that up too.
     */
    data class Queued(val tag: ScannedTag, val resume: ScanState) : ScanState {
        override val name: String get() = "Queued"
    }
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanInput.kt`:

```kotlin
package com.taldro.app.scan

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.index.IndexEntry
import com.taldro.app.job.RowOutcome
import com.taldro.app.tape.RowId

/** Resolver steps, UI actions, timers and `ContextChanged` (spec 5.9). Every one is reduced on `stateDispatcher`. */
sealed interface ScanInput {
    // from the drain

    /** `guess` is `index.lookup(tag.value)` read by the drain; null is a miss, `Disabled` or a `Partial` miss. */
    data class Scanned(
        val seq: Long,
        val tag: ScannedTag,
        val context: ScanContext,
        val row: RowId?,
        val guess: IndexEntry?,
    ) : ScanInput

    /** Ignored when the state no longer holds `seq`. `context` is read when the confirmation lands. */
    data class Confirmed(
        val seq: Long,
        val resolution: Resolution,
        val corrected: Boolean,
        val context: ScanContext,
    ) : ScanInput

    /**
     * A `GET …/items/{id}` for `path`, or the item a write returned; `inventory` is `ActiveInventory.current`.
     * `GET …/items/{id}` answers an `ItemDetail`: the pipeline reads its `path` names here, root first, and converts
     * the rest with `toItem()`. A write response carries no path, so `path` is null for one.
     */
    data class ItemRefreshed(
        val item: ItemDto,
        val inventory: InventorySummary?,
        val path: List<String>? = null,
    ) : ScanInput

    /** A Perform, Retry or Undo finished; the pipeline has already updated the Tape. */
    data class Performed(val row: RowId, val outcome: RowOutcome) : ScanInput

    // sheet actions
    data object Open : ScanInput

    data object CheckOut : ScanInput

    data object PutInBox : ScanInput

    data object StowInto : ScanInput

    data class Quantity(val delta: Int) : ScanInput

    data object Restore : ScanInput

    data object Switch : ScanInput

    data class Pick(val n: Int) : ScanInput

    data class Create(val name: String) : ScanInput

    data object Attach : ScanInput

    data object Retry : ScanInput

    data object Dismiss : ScanInput

    data object Back : ScanInput

    // Stow and Linking
    data object Done : ScanInput

    data class Rename(val row: RowId, val name: String) : ScanInput

    /** The foreign banner's `HoldToConfirm` (task 9). */
    data class SwitchInventory(val inventoryId: String) : ScanInput

    data class AddTagByScan(val itemId: String) : ScanInput

    data object Cancel : ScanInput

    // screens and timers

    /** Save or cancel of a dirty field. */
    data object FieldSettled : ScanInput

    data class ContextChanged(val context: ScanContext) : ScanInput

    data class SkeletonElapsed(val seq: Long) : ScanInput

    data object AutoDismissElapsed : ScanInput

    data object QuantityFlush : ScanInput
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanEffect.kt`:

```kotlin
package com.taldro.app.scan

import com.taldro.app.auth.SessionCommand
import com.taldro.app.platform.Feedback
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowId

/** Performed by `ScanPipeline`; none of them calls `Session` (spec 5.9). */
sealed interface ScanEffect {
    data class Haptic(val feedback: Feedback) : ScanEffect

    /** Collect `resolver.resolve(tag.value)`; the `Provisional` step is already known, `Confirmed` is fed back. */
    data class Resolve(val seq: Long, val tag: ScannedTag) : ScanEffect

    data class StartSkeletonTimer(val seq: Long) : ScanEffect

    data object StartAutoDismiss : ScanEffect

    data object CancelAutoDismiss : ScanEffect

    data object StartQuantityTimer : ScanEffect

    /** `GET …/items/{id}` for `path`, fed back as `ItemRefreshed`. */
    data class FetchPath(val itemId: String) : ScanEffect

    /** `controllers.from(ref)`; `row == null` means `tape.begin` first (5.7). */
    data class Perform(val ref: JobRef, val resolution: Resolution, val row: RowId?) : ScanEffect

    data class Retry(val row: RowId) : ScanEffect

    data class Undo(val row: RowId) : ScanEffect

    /** `PATCH {"name"}` on the row's item, then `tape.rename` (the reducer cannot know the item id). */
    data class Rename(val row: RowId, val name: String) : ScanEffect

    /** `Tape.beginSession()` on entering `Stowing` or `Linking`; the id is stamped into `forState`. */
    data class BeginTapeSession(val forState: ScanState) : ScanEffect

    /**
     * Re-enter a scan that has already passed hygiene and dedupe (5.6): a released `Queued` scan, or the
     * `Failed` sheet's **Retry**. A non-null `ref` begins its `Pending` row first.
     */
    data class BeginRow(val tag: ScannedTag, val ref: JobRef?) : ScanEffect

    data class Flash(val itemId: String) : ScanEffect

    data class OpenItem(val itemId: String) : ScanEffect

    data class PickMoveTarget(val itemId: String) : ScanEffect

    data class PickAttachTarget(val tag: String) : ScanEffect

    /** A Browse pick mode: a qualifying `Here` selects the target (4.7). */
    data class PickedInBrowse(val itemId: String?) : ScanEffect

    data class SendCommand(val command: SessionCommand) : ScanEffect

    data class Status(val message: String) : ScanEffect

    /** `TagScanner.arm()` on gesture platforms (7.1). */
    data object Arm : ScanEffect
}

data class Transition(val state: ScanState, val effects: List<ScanEffect> = emptyList())
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanMachine.kt`:

```kotlin
package com.taldro.app.scan

import com.taldro.app.auth.SessionCommand
import com.taldro.app.index.IndexEntry
import com.taldro.app.platform.AppClock
import com.taldro.app.platform.Feedback
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowStatus
import com.taldro.app.tape.SessionId

/**
 * The transition table of spec 5.9 as a pure reducer. Performs nothing; every pair the table does not name
 * returns the state unchanged. The `when` blocks are long on purpose — one table, one place.
 */
class ScanMachine(private val clock: AppClock) {
    @Suppress("CyclomaticComplexMethod")
    fun reduce(state: ScanState, input: ScanInput): Transition {
        // A scan on an inert screen is dropped wherever the machine is (5.9, first row).
        if (input is ScanInput.Scanned && input.context.host == ScanHost.Inert) {
            return Transition(state, listOf(ScanEffect.Haptic(Feedback.NEUTRAL)))
        }
        return when (state) {
            ScanState.Idle -> idle(state, input)
            is ScanState.Resolving -> resolving(state, input)
            is ScanState.Provisional -> provisional(state, input)
            is ScanState.Resolved -> resolved(state, input)
            is ScanState.Failed -> failed(state, input)
            is ScanState.Stowing -> stowing(state, input)
            is ScanState.Linking -> linking(state, input)
            is ScanState.Queued -> queued(state, input)
        }
    }

    private fun idle(state: ScanState, input: ScanInput): Transition =
        when (input) {
            is ScanInput.Scanned -> scan(input)
            is ScanInput.AddTagByScan -> {
                val linking = ScanState.Linking(input.itemId, null)
                Transition(linking, listOf(ScanEffect.BeginTapeSession(linking), ScanEffect.Arm))
            }
            else -> Transition(state)
        }

    /** The four `Scanned` rows of the sheet states: dirty, the item on top, an index hit, a miss. */
    private fun scan(input: ScanInput.Scanned): Transition {
        if (input.context.dirty) return Transition(ScanState.Queued(input.tag, ScanState.Idle))
        val guess = input.guess
        val onItem = input.context.host == ScanHost.Item
        return when {
            guess != null && onItem && guess.itemId == input.context.itemOnTop ->
                Transition(
                    ScanState.Provisional(input.seq, input.tag, guess, silent = true),
                    listOf(
                        ScanEffect.CancelAutoDismiss,
                        ScanEffect.Haptic(Feedback.RESOLVED),
                        ScanEffect.Flash(guess.itemId),
                        ScanEffect.Resolve(input.seq, input.tag),
                    ),
                )
            guess != null ->
                Transition(
                    ScanState.Provisional(input.seq, input.tag, guess, silent = false),
                    listOf(ScanEffect.CancelAutoDismiss, ScanEffect.Resolve(input.seq, input.tag)),
                )
            else ->
                Transition(
                    ScanState.Resolving(input.seq, input.tag),
                    buildList {
                        add(ScanEffect.CancelAutoDismiss)
                        add(ScanEffect.Resolve(input.seq, input.tag))
                        // Over `Item` the header shows the hairline instead and nothing opens (5.9).
                        if (!onItem) add(ScanEffect.StartSkeletonTimer(input.seq))
                    },
                )
        }
    }

    private fun resolving(state: ScanState.Resolving, input: ScanInput): Transition =
        when (input) {
            is ScanInput.Scanned -> scan(input)
            is ScanInput.Confirmed ->
                if (input.seq != state.seq) Transition(state) else confirmed(state.tag, null, input)
            is ScanInput.SkeletonElapsed ->
                if (input.seq == state.seq) Transition(state.copy(skeleton = true)) else Transition(state)
            ScanInput.Dismiss, ScanInput.Back, ScanInput.AutoDismissElapsed -> closeSheet()
            else -> Transition(state)
        }

    private fun provisional(state: ScanState.Provisional, input: ScanInput): Transition =
        when (input) {
            is ScanInput.Scanned -> scan(input)
            is ScanInput.Confirmed ->
                when {
                    input.seq != state.seq -> Transition(state)
                    state.silent -> silentConfirmed(state, input)
                    else -> confirmed(state.tag, state.guess, input)
                }
            // A read; the confirmation continues and its result reaches the cache only (5.9).
            ScanInput.Open -> Transition(ScanState.Idle, listOf(ScanEffect.OpenItem(state.guess.itemId)))
            ScanInput.Dismiss, ScanInput.Back, ScanInput.AutoDismissElapsed -> closeSheet()
            else -> Transition(state)
        }

    private fun confirmed(tag: ScannedTag, guess: IndexEntry?, input: ScanInput.Confirmed): Transition {
        val resolution = input.resolution
        if (resolution is Resolution.Failed) {
            return Transition(
                ScanState.Failed(tag, resolution.error, guess),
                listOf(ScanEffect.Haptic(Feedback.ERROR)),
            )
        }
        val here = resolution as? Resolution.Here
        if (here != null && input.context.host == ScanHost.Item && here.item.id == input.context.itemOnTop) {
            return Transition(
                ScanState.Idle,
                listOf(ScanEffect.Haptic(Feedback.RESOLVED), ScanEffect.Flash(here.item.id)),
            )
        }
        return Transition(
            ScanState.Resolved(tag, resolution),
            buildList {
                add(ScanEffect.Haptic(if (input.corrected) Feedback.CORRECTED else Feedback.RESOLVED))
                if (here != null) add(ScanEffect.FetchPath(here.item.id))
                add(ScanEffect.StartAutoDismiss)
            },
        )
    }

    /** The three `Provisional(silent)` rows: only a server that named another item opens a sheet. */
    private fun silentConfirmed(state: ScanState.Provisional, input: ScanInput.Confirmed): Transition {
        val resolution = input.resolution
        val sameItem = (resolution as? Resolution.Here)?.item?.id == state.guess.itemId
        return when {
            resolution is Resolution.Failed -> Transition(ScanState.Idle)
            !input.corrected || sameItem -> Transition(ScanState.Idle)
            else ->
                Transition(
                    ScanState.Resolved(state.tag, resolution),
                    buildList {
                        add(ScanEffect.Haptic(Feedback.CORRECTED))
                        (resolution as? Resolution.Here)?.let { add(ScanEffect.FetchPath(it.item.id)) }
                        add(ScanEffect.StartAutoDismiss)
                    },
                )
        }
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private fun resolved(state: ScanState.Resolved, input: ScanInput): Transition {
        val resolution = state.resolution
        val here = resolution as? Resolution.Here
        return when (input) {
            is ScanInput.Scanned -> scan(input)
            is ScanInput.ItemRefreshed -> refreshed(state, input)
            is ScanInput.Performed -> performed(state, input)
            ScanInput.Open ->
                here?.let {
                    Transition(
                        ScanState.Idle,
                        listOf(ScanEffect.CancelAutoDismiss, ScanEffect.OpenItem(it.item.id)),
                    )
                } ?: Transition(state)
            ScanInput.CheckOut ->
                here?.let { perform(state, JobRef.Move(it.item.id, null), resolution) } ?: Transition(state)
            ScanInput.PutInBox ->
                here?.let {
                    Transition(
                        ScanState.Idle,
                        listOf(ScanEffect.CancelAutoDismiss, ScanEffect.PickMoveTarget(it.item.id)),
                    )
                } ?: Transition(state)
            ScanInput.StowInto -> here?.let { stowInto(it) } ?: Transition(state)
            is ScanInput.Quantity -> quantity(state, here, input.delta)
            ScanInput.QuantityFlush -> quantityFlush(state, here)
            ScanInput.Restore ->
                (resolution as? Resolution.TrashedHere)
                    ?.let { perform(state, JobRef.Restore(it.item.id), resolution) } ?: Transition(state)
            ScanInput.Switch ->
                (resolution as? Resolution.Elsewhere)?.let { switchTo(state, it.match.inventory.id) }
                    ?: Transition(state)
            is ScanInput.Pick ->
                (resolution as? Resolution.Several)?.matches?.getOrNull(input.n)
                    ?.let { switchTo(state, it.inventory.id) } ?: Transition(state)
            is ScanInput.Create ->
                (resolution as? Resolution.Unknown)
                    ?.let { perform(state, JobRef.Create(input.name, null), resolution) } ?: Transition(state)
            ScanInput.Attach ->
                (resolution as? Resolution.Unknown)?.let {
                    Transition(
                        ScanState.Idle,
                        listOf(ScanEffect.CancelAutoDismiss, ScanEffect.PickAttachTarget(it.tag)),
                    )
                } ?: Transition(state)
            ScanInput.Dismiss, ScanInput.Back, ScanInput.AutoDismissElapsed -> closeSheet()
            else -> Transition(state)
        }
    }

    private fun perform(state: ScanState.Resolved, ref: JobRef, resolution: Resolution): Transition =
        Transition(state, listOf(ScanEffect.CancelAutoDismiss, ScanEffect.Perform(ref, resolution, null)))

    private fun stowInto(here: Resolution.Here): Transition {
        val stowing = ScanState.Stowing(
            BoxRef(here.item.id, here.item.name, emptyList()),
            SessionId.PENDING,
            null,
        )
        return Transition(
            stowing,
            listOf(
                ScanEffect.CancelAutoDismiss,
                ScanEffect.BeginTapeSession(stowing),
                ScanEffect.FetchPath(here.item.id),
            ),
        )
    }

    private fun switchTo(state: ScanState.Resolved, inventoryId: String): Transition =
        Transition(
            ScanState.Idle,
            listOf(
                ScanEffect.CancelAutoDismiss,
                ScanEffect.SendCommand(SessionCommand.SwitchInventory(inventoryId, state.tag)),
            ),
        )

    private fun quantity(state: ScanState.Resolved, here: Resolution.Here?, delta: Int): Transition {
        if (here == null) return Transition(state)
        val from = state.pendingQuantity ?: here.item.quantity
        val to = (from + delta).coerceIn(0, MAX_QUANTITY)
        return Transition(
            state.copy(pendingQuantity = to),
            listOf(ScanEffect.CancelAutoDismiss, ScanEffect.StartQuantityTimer),
        )
    }

    private fun quantityFlush(state: ScanState.Resolved, here: Resolution.Here?): Transition {
        val pending = state.pendingQuantity ?: return Transition(state)
        if (here == null) return Transition(state.copy(pendingQuantity = null))
        return Transition(
            state.copy(pendingQuantity = null),
            listOf(
                ScanEffect.Perform(
                    JobRef.Quantity(here.item.id, here.item.quantity, pending),
                    state.resolution,
                    null,
                ),
                ScanEffect.StartAutoDismiss,
            ),
        )
    }

    private fun refreshed(state: ScanState.Resolved, input: ScanInput.ItemRefreshed): Transition {
        val current = when (val r = state.resolution) {
            is Resolution.Here -> r.item.id
            is Resolution.TrashedHere -> r.item.id
            else -> null
        }
        if (current != null && current != input.item.id) return Transition(state)
        val inventory = when (val r = state.resolution) {
            is Resolution.Here -> r.inventory
            is Resolution.TrashedHere -> r.inventory
            else -> input.inventory
        } ?: return Transition(state)
        val elsewhere = (state.resolution as? Resolution.Here)?.elsewhere.orEmpty()
        val next =
            if (input.item.deletedAt == null) {
                Resolution.Here(state.tag.value, input.item, inventory, elsewhere)
            } else {
                Resolution.TrashedHere(state.tag.value, input.item, inventory)
            }
        return Transition(state.copy(resolution = next, path = input.path))
    }

    /** A sheet write answered: the item is re-fetched so the sheet re-renders with a fresh `path`. */
    private fun performed(state: ScanState.Resolved, input: ScanInput.Performed): Transition {
        val id = input.outcome.itemId
        return if (input.outcome.status == RowStatus.Done && id != null) {
            Transition(state, listOf(ScanEffect.FetchPath(id), ScanEffect.StartAutoDismiss))
        } else {
            Transition(state, listOf(ScanEffect.StartAutoDismiss))
        }
    }

    private fun failed(state: ScanState.Failed, input: ScanInput): Transition =
        when (input) {
            is ScanInput.Scanned -> scan(input)
            // Retry re-enters the same tag past hygiene and dedupe; the row for `resume` decides what it does.
            ScanInput.Retry ->
                Transition(
                    ScanState.Idle,
                    listOf(ScanEffect.BeginRow(state.tag.copy(at = clock.now()), null)),
                )
            ScanInput.Dismiss, ScanInput.Back, ScanInput.AutoDismissElapsed -> closeSheet()
            else -> Transition(state)
        }

    private fun stowing(state: ScanState.Stowing, input: ScanInput): Transition =
        when (input) {
            is ScanInput.Scanned ->
                if (input.context.dirty) {
                    Transition(ScanState.Queued(input.tag, state))
                } else {
                    // `submit` begins the row for a scan it accepts; a released `Queued` scan gets it here.
                    Transition(state, listOf(ScanEffect.BeginRow(input.tag, JobRef.Stow(state.box))))
                }
            is ScanInput.ItemRefreshed ->
                if (input.item.id == state.box.id) {
                    Transition(state.copy(box = state.box.copy(path = input.path.orEmpty())))
                } else {
                    Transition(state)
                }
            is ScanInput.Performed -> Transition(state.copy(activeRow = null), listOf(ScanEffect.Arm))
            is ScanInput.Rename -> Transition(state, listOf(ScanEffect.Rename(input.row, input.name)))
            is ScanInput.SwitchInventory ->
                Transition(
                    ScanState.Idle,
                    // The pipeline fills `resubmit` from the newest refused foreign row (task 9).
                    listOf(ScanEffect.SendCommand(SessionCommand.SwitchInventory(input.inventoryId, null))),
                )
            ScanInput.Done, ScanInput.Back -> Transition(ScanState.Idle)
            // Stowing cannot outlive the Stow panel (5.9); rows already begun still finish (5.6).
            is ScanInput.ContextChanged ->
                if (input.context.host != ScanHost.Scan) Transition(ScanState.Idle) else Transition(state)
            else -> Transition(state)
        }

    private fun linking(state: ScanState.Linking, input: ScanInput): Transition =
        when (input) {
            is ScanInput.Scanned ->
                if (input.context.dirty) {
                    Transition(ScanState.Queued(input.tag, state))
                } else {
                    Transition(ScanState.Idle, listOf(ScanEffect.BeginRow(input.tag, JobRef.Link(state.itemId))))
                }
            ScanInput.Cancel, ScanInput.Back -> Transition(ScanState.Idle)
            is ScanInput.ContextChanged ->
                if (input.context.itemOnTop != state.itemId) Transition(ScanState.Idle) else Transition(state)
            else -> Transition(state)
        }

    private fun queued(state: ScanState.Queued, input: ScanInput): Transition =
        when (input) {
            is ScanInput.Scanned ->
                Transition(state.copy(tag = input.tag), listOf(ScanEffect.Haptic(Feedback.NEUTRAL)))
            ScanInput.FieldSettled ->
                Transition(
                    state.resume,
                    listOf(ScanEffect.BeginRow(state.tag.copy(at = clock.now()), null)),
                )
            // The user leaving Stow with a scan still waiting (4.3). The Tape row's **Open** settles the field
            // and then sends `Done`; `FieldSettled` travels the event channel while `Done` is reduced straight
            // away, so `Done` normally reaches this state first and has to answer it. It releases the scan and
            // ends the session in the one transition: the scan is not dropped, and it is not left to a
            // `StowController` running behind a panel the user has walked out of. The release carries no
            // `JobRef`, so the drain reduces it against the state this transition leaves — `Idle` — with the
            // context of the moment it is enqueued, and the scan takes the ordinary sheet path, which is what
            // 4.3 asks for. The `FieldSettled` behind it is then reduced against a state that is no longer
            // `Queued` and does nothing, so exactly one `BeginRow` goes out whichever order the two arrive in.
            ScanInput.Done ->
                if (state.resume is ScanState.Stowing) {
                    Transition(
                        ScanState.Idle,
                        listOf(ScanEffect.BeginRow(state.tag.copy(at = clock.now()), null)),
                    )
                } else {
                    // No other surface sends `Done`: the sheet has none and `Linking` cancels (5.9).
                    Transition(state)
                }
            is ScanInput.ContextChanged ->
                if (endsResume(state.resume, input.context)) {
                    Transition(state.copy(resume = ScanState.Idle))
                } else {
                    Transition(state)
                }
            ScanInput.Dismiss, ScanInput.Back -> Transition(ScanState.Idle)
            else -> Transition(state)
        }

    private fun endsResume(resume: ScanState, context: ScanContext): Boolean =
        when (resume) {
            is ScanState.Stowing -> context.host != ScanHost.Scan
            is ScanState.Linking -> context.itemOnTop != resume.itemId
            else -> false
        }

    private fun closeSheet(): Transition = Transition(ScanState.Idle, listOf(ScanEffect.CancelAutoDismiss))
}
```

- [ ] **Step 10: The serial pipeline**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanEvent.kt`:

```kotlin
package com.taldro.app.scan

import com.taldro.app.job.JobController
import com.taldro.app.tape.RowId
import com.taldro.app.tape.TapeRow

/**
 * What the single drain coroutine executes, in order (spec 5.6). Internal to `ScanPipeline`: `Perform`
 * carries the row the tap already marked, `Undo` carries the row snapshot whose `UndoFailed.undone` says
 * where to resume, `Rename` is the one write that is not a controller call, and `FieldSettled` is the one UI
 * action that travels the queue instead of being reduced straight away.
 */
sealed interface ScanEvent {
    data class Scanned(
        val seq: Long,
        val tag: ScannedTag,
        val context: ScanContext,
        val row: RowId?,
    ) : ScanEvent

    data class Perform(val controller: JobController, val resolution: Resolution, val row: RowId) : ScanEvent

    data class Retry(val rowId: RowId) : ScanEvent

    data class Undo(val row: TapeRow) : ScanEvent

    data class Rename(val row: RowId, val itemId: String, val name: String) : ScanEvent

    /**
     * `ScanInput.FieldSettled` in the queue. It releases the scan that is waiting behind a dirty field, and a
     * scan accepted while the field was dirty may still be in this channel behind a write — reduced ahead of
     * it, the release would find no `Queued` state and the scan would then queue against a snapshot that is
     * already stale (5.9).
     */
    data object FieldSettled : ScanEvent
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanPipeline.kt`:

```kotlin
package com.taldro.app.scan

import com.taldro.app.api.generated.models.UpdateItem
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.PipelinePart
import com.taldro.app.auth.SessionCommand
import com.taldro.app.index.TagIndex
import com.taldro.app.job.ControllerFactory
import com.taldro.app.job.JobController
import com.taldro.app.job.RefusalReason
import com.taldro.app.job.RowOutcome
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.Feedback
import com.taldro.app.platform.Haptics
import com.taldro.app.repo.ItemRepository
import com.taldro.app.repo.toItem
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowId
import com.taldro.app.tape.RowStatus
import com.taldro.app.tape.SessionId
import com.taldro.app.tape.Tape
import com.taldro.app.tape.TapeUndo
import com.taldro.app.tape.countingRows
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val CHANNEL_CAPACITY: Int = 16
const val DEDUPE_MS: Long = 1500
const val SKELETON_MS: Long = 150
const val AUTO_DISMISS_MS: Long = 8000
const val QUANTITY_COALESCE_MS: Long = 400
const val TOO_FAST: String = "Too fast — scan that one again"

/**
 * The one place that owns the scan channel, the single drain coroutine and the single-threaded
 * `stateDispatcher` every reduction runs on (spec 5.6). It performs the reducer's effects and is the only
 * caller of a [JobController]. It never holds or calls `Session`: a switch leaves as a [SessionCommand].
 *
 * The five parameters after `dispatcher` are this plan's: the pipeline reads the index guess itself, fetches
 * a `path`, renames a row, runs an undo, and re-arms a gesture scanner after each finished row (7.1).
 */
@Suppress("LongParameterList")
class ScanPipeline(
    private val machine: ScanMachine,
    private val resolver: ScanResolver,
    private val tape: Tape,
    private val haptics: Haptics,
    private val controllers: ControllerFactory,
    private val scanContext: StateFlow<ScanContext>,
    private val sessionCommands: SendChannel<SessionCommand>,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val index: TagIndex,
    private val items: ItemRepository,
    private val undo: TapeUndo,
    private val scanner: TagScanner,
    private val active: ActiveInventory,
) : PipelinePart {
    private val events = Channel<ScanEvent>(CHANNEL_CAPACITY)

    private val _state = MutableStateFlow<ScanState>(ScanState.Idle)
    val state: StateFlow<ScanState> = _state.asStateFlow()

    /** The status line: set by `Status` effects and by `submit`'s rejections. */
    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status.asStateFlow()

    /** `OpenItem`, `Flash`, `PickMoveTarget`, `PickAttachTarget`, `PickedInBrowse`; the pipeline holds no Navigator. */
    private val _navigation =
        MutableSharedFlow<ScanEffect>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val navigation: SharedFlow<ScanEffect> = _navigation.asSharedFlow()

    // Touched on `dispatcher` only.
    private var seq = 0L
    private var lastAccepted: ScannedTag? = null

    private var drainJob: Job = startDrain()
    private var resolveJob: Job? = null
    private var skeletonJob: Job? = null
    private var dismissJob: Job? = null
    private var quantityJob: Job? = null

    // --- the accepting side ---

    /** Hygiene, dedupe, then — in `Stowing` and not dirty — `tape.begin`, then `trySend` (5.6). */
    override fun submit(tag: ScannedTag) {
        scope.launch(dispatcher) { accept(tag) }
    }

    private suspend fun accept(tag: ScannedTag) {
        when (val checked = TagHygiene.check(tag.value)) {
            is TagHygiene.Result.Rejected -> {
                haptics.play(Feedback.REFUSED)
                _status.value = checked.message
            }
            is TagHygiene.Result.Accepted -> {
                val clean = tag.copy(value = checked.value)
                val last = lastAccepted
                if (last != null && last.value == clean.value && (clean.at - last.at).inWholeMilliseconds < DEDUPE_MS) {
                    haptics.play(Feedback.NEUTRAL)
                    return
                }
                lastAccepted = clean
                _status.value = null
                val stowing = _state.value as? ScanState.Stowing
                val ref = if (stowing != null && !scanContext.value.dirty) JobRef.Stow(stowing.box) else null
                enqueue(clean, ref, burst = true)
            }
        }
    }

    /**
     * Mints the `seq`, begins the row when `ref` says the state takes rows, and enqueues. A burst uses
     * `trySend` and fails its row as `Overflow`; a released scan or a tap uses `send` and waits for a slot.
     */
    private suspend fun enqueue(tag: ScannedTag, ref: JobRef?, burst: Boolean) {
        val context = scanContext.value
        val generation = ++seq
        val row = ref?.let { tape.begin(tag.value, it, labelFor(tag), thumbFor(tag)) }
        val event = ScanEvent.Scanned(generation, tag, context, row)
        if (!burst) {
            sendLater(event)
            return
        }
        if (events.trySend(event).isSuccess) return
        haptics.play(Feedback.REFUSED)
        if (row == null) {
            _status.value = TOO_FAST
            return
        }
        tape.finish(
            row,
            RowOutcome(
                RowStatus.Failed(TaldroError.Overflow, retryable = true),
                emptyList(),
                labelFor(tag),
                null,
                thumbFor(tag),
            ),
        )
    }

    /** A user tap: the row is marked first, so it is exactly what the user sees while the tap waits. */
    fun retry(rowId: RowId) {
        scope.launch(dispatcher) {
            tape.restart(rowId)
            events.send(ScanEvent.Retry(rowId))
        }
    }

    fun undo(rowId: RowId) {
        scope.launch(dispatcher) {
            val row = tape.rows.value.firstOrNull { it.id == rowId } ?: return@launch
            val undoable =
                row.status == RowStatus.Done || (row.status as? RowStatus.UndoFailed)?.retryable == true
            if (!undoable) return@launch
            tape.beginUndo(rowId)
            events.send(ScanEvent.Undo(row))
        }
    }

    fun perform(controller: JobController, r: Resolution) {
        scope.launch(dispatcher) {
            val row = tape.begin(r.tag, controller.ref, labelOf(r), thumbOf(r))
            events.send(ScanEvent.Perform(controller, r, row))
        }
    }

    /**
     * UI actions and `ContextChanged`: reduced on `dispatcher`, never on the caller's thread. `FieldSettled`
     * is the exception — it goes through the event channel, so it is ordered behind the scans it releases
     * (a scan accepted while the field was dirty can still be queued behind a write).
     */
    fun input(input: ScanInput) {
        if (input is ScanInput.FieldSettled) {
            scope.launch(dispatcher) { events.send(ScanEvent.FieldSettled) }
            return
        }
        scope.launch(dispatcher) { reduce(input) }
    }

    /** Called only by `Session` (6.2), always from the application scope, never from a pipeline effect. */
    override suspend fun reset() {
        drainJob.cancelAndJoin()
        resolveJob?.cancelAndJoin()
        skeletonJob?.cancel()
        dismissJob?.cancel()
        quantityJob?.cancel()
        var drained = events.tryReceive()
        while (drained.isSuccess) drained = events.tryReceive()
        withContext(dispatcher) {
            lastAccepted = null
            _state.value = ScanState.Idle
            _status.value = null
        }
        drainJob = startDrain()
    }

    // --- the draining side ---

    private fun startDrain(): Job =
        scope.launch(dispatcher) {
            for (event in events) execute(event)
        }

    private suspend fun execute(event: ScanEvent) {
        when (event) {
            is ScanEvent.Scanned -> scanned(event)
            is ScanEvent.Perform -> runRow(event.row, event.resolution.tag, event.controller, event.resolution)
            is ScanEvent.Retry -> {
                val row = tape.rows.value.firstOrNull { it.id == event.rowId } ?: return
                // Retry re-resolves the row's tag and hands the fresh resolution to a rebuilt controller (5.6).
                runRow(row.id, row.tag, controllers.from(row.job))
            }
            is ScanEvent.Undo -> {
                val status = undo.undo(event.row)
                tape.finishUndo(event.row.id, status)
                haptics.play(
                    when {
                        status == RowStatus.Undone -> Feedback.ADDED
                        (status as? RowStatus.UndoFailed)?.retryable == true -> Feedback.ERROR
                        else -> Feedback.REFUSED
                    },
                )
            }
            is ScanEvent.Rename -> rename(event)
            // The release runs in the drain's own slice, after every scan that was accepted before it (5.9).
            ScanEvent.FieldSettled -> reduce(ScanInput.FieldSettled)
        }
    }

    private suspend fun scanned(event: ScanEvent.Scanned) {
        val row = event.row
        when {
            // A row-carrying event runs against its own JobRef whatever the state is, and opens no sheet (5.6).
            row != null -> {
                val stored = tape.rows.value.firstOrNull { it.id == row } ?: return
                runRow(row, event.tag.value, controllers.from(stored.job))
            }
            isPick(event.context) -> pick(event.tag, event.context)
            else ->
                reduce(
                    ScanInput.Scanned(event.seq, event.tag, event.context, null, index.lookup(event.tag.value)),
                )
        }
    }

    /** The one place a [JobController] is called; the drain holds the dispatcher only between suspensions. */
    private suspend fun runRow(row: RowId, tag: String, controller: JobController, given: Resolution? = null) {
        val resolution = given ?: resolveOnce(tag)
        val outcome = controller.onResolution(resolution)
        tape.finish(row, outcome)
        haptics.play(feedbackFor(outcome.status), intensityFor(outcome.status))
        reduce(ScanInput.Performed(row, outcome))
    }

    private suspend fun rename(event: ScanEvent.Rename) {
        when (val answer = items.patch(event.itemId, UpdateItem(name = event.name))) {
            is ApiResult.Ok -> tape.rename(event.row, answer.value.name)
            is ApiResult.Err -> {
                haptics.play(Feedback.ERROR)
                _status.value = answer.error.message
            }
        }
    }

    private fun isPick(context: ScanContext): Boolean =
        context.host == ScanHost.Browse && (context.pickMoveOf != null || context.pickAttachTag != null)

    /** 4.7: a qualifying `Here` selects the target, anything else is `NEUTRAL`; the state stays `Idle`. */
    private suspend fun pick(tag: ScannedTag, context: ScanContext) {
        val id = (resolveOnce(tag.value) as? Resolution.Here)?.item?.id
        val moving = context.pickMoveOf
        val qualifies =
            id != null && (moving == null || (id != moving && !index.isDescendant(id, ofId = moving)))
        if (qualifies) {
            haptics.play(Feedback.RESOLVED)
            _navigation.tryEmit(ScanEffect.PickedInBrowse(id))
        } else {
            haptics.play(Feedback.NEUTRAL)
        }
    }

    /** The resolver emits exactly one `Confirmed` (5.4); the fallback keeps a broken flow off the drain. */
    private suspend fun resolveOnce(tag: String): Resolution {
        var confirmed: Resolution? = null
        resolver.resolve(tag).collect { step ->
            if (step is ResolveStep.Confirmed) confirmed = step.resolution
        }
        return confirmed
            ?: Resolution.Failed(tag, TaldroError.Network(IllegalStateException("no confirmation")), null)
    }

    // --- reduction and effects ---

    private suspend fun reduce(input: ScanInput) {
        val transition = machine.reduce(_state.value, input)
        _state.value = transition.state
        transition.effects.forEach { run(it) }
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private suspend fun run(effect: ScanEffect) {
        when (effect) {
            is ScanEffect.Haptic -> haptics.play(effect.feedback)
            is ScanEffect.Status -> _status.value = effect.message
            is ScanEffect.Resolve -> startResolve(effect)
            is ScanEffect.StartSkeletonTimer -> {
                skeletonJob?.cancel()
                skeletonJob = timer(SKELETON_MS) { ScanInput.SkeletonElapsed(effect.seq) }
            }
            ScanEffect.StartAutoDismiss -> {
                dismissJob?.cancel()
                dismissJob = timer(AUTO_DISMISS_MS) { ScanInput.AutoDismissElapsed }
            }
            ScanEffect.CancelAutoDismiss -> {
                dismissJob?.cancel()
                dismissJob = null
            }
            ScanEffect.StartQuantityTimer -> {
                quantityJob?.cancel()
                quantityJob = timer(QUANTITY_COALESCE_MS) { ScanInput.QuantityFlush }
            }
            is ScanEffect.FetchPath ->
                scope.launch(dispatcher) {
                    val answer = items.get(effect.itemId)
                    if (answer is ApiResult.Ok) {
                        // An `ItemDetail`: the path is read off it before it is converted (spec 4.4).
                        val detail = answer.value
                        val path = detail.path.map { it.name }
                        reduce(ScanInput.ItemRefreshed(detail.toItem(), active.current.value, path))
                    }
                }
            is ScanEffect.Perform ->
                scope.launch(dispatcher) {
                    val controller = controllers.from(effect.ref)
                    val row =
                        effect.row ?: tape.begin(
                            effect.resolution.tag,
                            effect.ref,
                            labelOf(effect.resolution),
                            thumbOf(effect.resolution),
                        )
                    events.send(ScanEvent.Perform(controller, effect.resolution, row))
                }
            is ScanEffect.Retry -> retry(effect.row)
            is ScanEffect.Undo -> undo(effect.row)
            is ScanEffect.Rename ->
                tape.rows.value.firstOrNull { it.id == effect.row }?.itemId?.let { itemId ->
                    sendLater(ScanEvent.Rename(effect.row, itemId, effect.name))
                }
            is ScanEffect.BeginTapeSession -> beginSession(effect.forState)
            is ScanEffect.BeginRow -> {
                // Hygiene and dedupe already ran for this tag; it is re-entered as it stands (5.6).
                lastAccepted = effect.tag
                enqueue(effect.tag, effect.ref, burst = false)
            }
            is ScanEffect.SendCommand -> sessionCommands.trySend(effect.command)
            ScanEffect.Arm -> scope.launch { scanner.arm() }
            is ScanEffect.Flash,
            is ScanEffect.OpenItem,
            is ScanEffect.PickMoveTarget,
            is ScanEffect.PickAttachTarget,
            is ScanEffect.PickedInBrowse,
            -> _navigation.tryEmit(effect)
        }
    }

    private fun startResolve(effect: ScanEffect.Resolve) {
        resolveJob?.cancel()
        resolveJob =
            scope.launch(dispatcher) {
                resolver.resolve(effect.tag.value).collect { step ->
                    if (step is ResolveStep.Confirmed) {
                        reduce(
                            ScanInput.Confirmed(effect.seq, step.resolution, step.corrected, scanContext.value),
                        )
                    }
                }
            }
    }

    private fun timer(millis: Long, input: () -> ScanInput): Job =
        scope.launch(dispatcher) {
            delay(millis)
            reduce(input())
        }

    private fun beginSession(forState: ScanState) {
        scope.launch(dispatcher) {
            val id = tape.beginSession()
            val current = _state.value
            if (current == forState && current is ScanState.Stowing && current.session == SessionId.PENDING) {
                _state.value = current.copy(session = id)
            }
        }
    }

    /** The drain must never block on its own channel, so an enqueue from a reduction is launched. */
    private fun sendLater(event: ScanEvent) {
        scope.launch(dispatcher) { events.send(event) }
    }

    // --- projections ---

    private fun labelFor(tag: ScannedTag): String = index.lookup(tag.value)?.name ?: tag.value

    private fun thumbFor(tag: ScannedTag): String? = index.lookup(tag.value)?.thumbUrl

    private fun labelOf(r: Resolution): String =
        when (r) {
            is Resolution.Here -> r.item.name
            is Resolution.TrashedHere -> r.item.name
            is Resolution.Elsewhere -> r.match.item.name
            is Resolution.Several -> r.matches.firstOrNull()?.item?.name ?: r.tag
            is Resolution.Unknown -> index.lookup(r.tag)?.name ?: r.tag
            is Resolution.Failed -> r.guess?.name ?: r.tag
        }

    private fun thumbOf(r: Resolution): String? =
        when (r) {
            is Resolution.Here -> r.item.image?.thumbUrl
            is Resolution.TrashedHere -> r.item.image?.thumbUrl
            else -> index.lookup(r.tag)?.thumbUrl
        }

    private fun feedbackFor(status: RowStatus): Feedback =
        when {
            status == RowStatus.Done -> Feedback.ADDED
            status is RowStatus.Refused && status.reason == RefusalReason.AlreadyThere -> Feedback.NEUTRAL
            status is RowStatus.Refused -> Feedback.REFUSED
            status is RowStatus.Failed -> Feedback.ERROR
            else -> Feedback.NEUTRAL
        }

    /** `ADDED` rises from 0.4 to 0.9 with the session count (spec 3.4). */
    private fun intensityFor(status: RowStatus): Float {
        if (status != RowStatus.Done) return 1f
        val session = tape.currentSession.value
        val done = tape.rows.value.filter { it.session == session }.countingRows()
        return minOf(0.9f, 0.4f + 0.05f * done)
    }
}
```

- [ ] **Step 11: The app-scoped view model, the graph and the test graph**

This comes before any test runs green. `TapeUndoTest`, `ScanPipelineTest` and the appended `SessionTest` case reach
the Tape, the pipeline and the scan context through `TestGraph.tape`, `.pipeline`, `.scanContext(ctx)` and
`AppGraph.scanContext`, and `commonTest` compiles as one source set: until those exist, no class in it compiles.

Create `app/shared/src/commonMain/kotlin/com/taldro/app/vm/ScanViewModel.kt`:

```kotlin
package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.Role
import com.taldro.app.auth.role
import com.taldro.app.index.IndexState
import com.taldro.app.index.TagIndex
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.AppClock
import com.taldro.app.repo.ItemRepository
import com.taldro.app.scan.CodeScanner
import com.taldro.app.scan.ScanEffect
import com.taldro.app.scan.ScanInput
import com.taldro.app.scan.ScanPipeline
import com.taldro.app.scan.ScanSource
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannedTag
import com.taldro.app.scan.ScannerState
import com.taldro.app.scan.TagScanner
import com.taldro.app.tape.RowId
import com.taldro.app.tape.RowStatus
import com.taldro.app.tape.Tape
import com.taldro.app.tape.TapeRow
import com.taldro.app.tape.countingRows
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What the sheet host renders; task 8 composes `ResolveSheet` from it. */
data class SheetModel(
    val state: ScanState,
    val path: List<String>?,
    val writesEnabled: Boolean,
    val viewer: Boolean,
    val error: TaldroError?,
)

/**
 * App-scoped (it lives in `AppGraph`), because the sheet is hosted above the `NavHost` (spec 5.1). It owns
 * the one collection of `TagScanner.tags` for the life of the graph and forwards UI actions as `ScanInput`.
 */
@Suppress("LongParameterList")
class ScanViewModel(
    private val pipeline: ScanPipeline,
    private val tagScanner: TagScanner,
    private val codeScanner: CodeScanner?,
    private val tapeStore: Tape,
    private val tagIndex: TagIndex,
    private val active: ActiveInventory,
    private val items: ItemRepository,
    private val clock: AppClock,
    private val scope: CoroutineScope,
) : ViewModel() {
    val state: StateFlow<ScanState> = pipeline.state
    val status: StateFlow<String?> = pipeline.status
    val navigation: SharedFlow<ScanEffect> = pipeline.navigation
    val scanner: StateFlow<ScannerState> = tagScanner.state
    val index: StateFlow<IndexState> = tagIndex.state
    val inventory: StateFlow<InventorySummary?> = active.current
    val tape: StateFlow<List<TapeRow>> = tapeStore.rows

    /** The current Stow session's rows, newest first; `stow.count` counts `Done` and `Undoing` in it. */
    val stowRows: StateFlow<List<TapeRow>> =
        combine(tapeStore.rows, tapeStore.currentSession) { rows, session ->
            rows.filter { it.session == session }
        }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    val stowCount: StateFlow<Int> =
        stowRows.map { it.countingRows() }.stateIn(scope, SharingStarted.Eagerly, 0)

    /** The strip on `Scan` idle counts the same statuses across the whole Tape (5.6). */
    val sessionCount: StateFlow<Int> =
        tapeStore.rows.map { it.countingRows() }.stateIn(scope, SharingStarted.Eagerly, 0)

    /** The newest failed row, which is what the idle banner and its Retry address. */
    val banner: StateFlow<TapeRow?> =
        tapeStore.rows
            .map { rows -> rows.firstOrNull { it.status is RowStatus.Failed } }
            .stateIn(scope, SharingStarted.Eagerly, null)

    val sheet: StateFlow<SheetModel?> =
        combine(pipeline.state, active.current, banner) { state, inventory, failed ->
            model(state, inventory, (failed?.status as? RowStatus.Failed)?.error)
        }.stateIn(scope, SharingStarted.Eagerly, null)

    init {
        // The one collection of the scanner for the life of AppGraph (7.1); the camera feeds task 12.
        scope.launch { tagScanner.tags.collect { pipeline.submit(it) } }
    }

    fun input(i: ScanInput) = pipeline.input(i)

    fun submitManual(value: String) = pipeline.submit(ScannedTag(value, ScanSource.MANUAL, clock.now()))

    fun retryRow(id: RowId) = pipeline.retry(id)

    fun undoRow(id: RowId) = pipeline.undo(id)

    fun rename(id: RowId, name: String) = pipeline.input(ScanInput.Rename(id, name))

    private fun model(state: ScanState, inventory: InventorySummary?, error: TaldroError?): SheetModel? {
        val viewer = inventory?.role()?.canEdit == false
        return when (state) {
            // Nothing opens for a re-scan of the item on top (5.9); a provisional sheet cannot write (5.4).
            is ScanState.Provisional ->
                if (state.silent) {
                    null
                } else {
                    SheetModel(state, parentPath(state.guess.parentId), writesEnabled = false, viewer, null)
                }
            is ScanState.Resolving ->
                if (state.skeleton) SheetModel(state, null, writesEnabled = false, viewer, null) else null
            // `path` is null until `FetchPath` has answered; the sheet renders it once the reducer holds it.
            is ScanState.Resolved -> SheetModel(state, state.path, !viewer, viewer, error)
            is ScanState.Failed -> SheetModel(state, null, writesEnabled = false, viewer, state.error)
            else -> null
        }
    }

    /** The parent's name from the index, rendered until the single-item GET brings the full path (4.4). */
    private fun parentPath(parentId: String?): List<String>? =
        parentId?.let { id -> tagIndex.byId(id)?.name?.let { listOf(it) } }

    /** Kept so task 12 can bind the camera without changing the constructor. */
    internal fun codeScannerOrNull(): CodeScanner? = codeScanner

    /** Kept so task 8's sheet can read an item the machine has not folded in yet. */
    internal fun repository(): ItemRepository = items

    /** Kept so task 13's Settings can report the role the sheet hides controls for. */
    internal fun role(): Role? = active.current.value?.role()
}
```

`Role`, `InventorySummary.role()` and `canEdit` are task 4's; `codeScannerOrNull`, `repository` and `role`
exist so the constructor the README fixes keeps every dependency it names without an unused-parameter
warning from detekt.

In `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, add the properties in the order of
spec section 8, after `val resolver: ScanResolver` and before `val images: ImageLoader?` — both task 6's, and both
above `session`, which is built last and must find `pipeline` and `tape` already initialised:

```kotlin
    val tape: Tape = Tape(dispatcher = stateDispatcher, clock = clock, activeInventory = activeInventory)
    val undo: TapeUndo = TapeUndo(items)
    val controllers: ControllerFactory = ControllerFactory(items, index, activeInventory)
    val machine: ScanMachine = ScanMachine(clock)

    /** `ScanContextProvider` writes the host from the back stack; a screen with unsaved input writes `dirty` (4). */
    val scanContext: MutableStateFlow<ScanContext> = MutableStateFlow(ScanContext.INITIAL)

    val pipeline: ScanPipeline =
        ScanPipeline(
            machine = machine,
            resolver = resolver,
            tape = tape,
            haptics = haptics,
            controllers = controllers,
            scanContext = scanContext,
            sessionCommands = sessionCommands,
            scope = scope,
            dispatcher = stateDispatcher,
            index = index,
            items = items,
            undo = undo,
            scanner = scanner,
            active = activeInventory,
        )

    val scanViewModel: ScanViewModel =
        ScanViewModel(pipeline, scanner, codeScanner, tape, index, activeInventory, items, clock, scope)
```

with the imports `com.taldro.app.job.ControllerFactory`, `com.taldro.app.scan.ScanContext`,
`com.taldro.app.scan.ScanMachine`, `com.taldro.app.scan.ScanPipeline`, `com.taldro.app.tape.Tape`,
`com.taldro.app.tape.TapeUndo`, `com.taldro.app.vm.ScanViewModel` and `kotlinx.coroutines.flow.MutableStateFlow`.

**Add** the two named arguments to the `SessionParts(…)` call in the `session` property. Do not replace the
argument list: `listCache` is task 4's, `scanner` task 5's, and `itemCache`, `index` and `images` task 6's. The
`images` argument is task 6's `object : ImageCachePart` adapter around the nullable Coil loader, not the
`ImageLoader?` property itself, so a rewritten list either fails to compile or silently stops `Session.signOut`
clearing a part:

```kotlin
        parts = SessionParts(
            // …every argument already here stays: listCache, scanner, itemCache, index, images (tasks 4–6)…
            pipeline = pipeline,
            tape = tape,
        ),
```

`sessionCommands` is a `Channel<SessionCommand>(UNLIMITED)`; the pipeline takes the send side and `Session`
the receive side, so passing the channel itself is enough — no change to `Session`.

In `app/shared/src/commonTest/kotlin/com/taldro/app/fake/TestGraph.kt`, add the shortcuts the tests use and the
`scanContext` helper the README's Test harness interface declares on `TestGraph` — it can only be written here,
because `ScanContext` is a task-7 type and tasks 3–6 cannot name it:

```kotlin
    val pipeline get() = graph.pipeline
    val tape get() = graph.tape
    val controllers get() = graph.controllers

    /**
     * Sets the host context and tells the pipeline about it, exactly as `ScanContextProvider` does (section 4).
     * `ScanPipelineTest` inlines the same two lines in its own rig, because it builds its own pipeline.
     */
    fun scanContext(ctx: ScanContext) {
        graph.scanContext.value = ctx
        graph.pipeline.input(ScanInput.ContextChanged(ctx))
    }
```

with the imports `com.taldro.app.scan.ScanContext` and `com.taldro.app.scan.ScanInput`.

- [ ] **Step 12: Run the shared tests green**

Run from `app/`:

```bash
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.tape.*' \
  --tests 'com.taldro.app.scan.ScanMachineTest' --tests 'com.taldro.app.scan.ScanPipelineTest'
```

Expected: `BUILD SUCCESSFUL`. Count them:

```bash
for f in TEST-com.taldro.app.tape.TapeTest TEST-com.taldro.app.tape.TapeUndoTest \
  TEST-com.taldro.app.scan.ScanMachineTest TEST-com.taldro.app.scan.ScanPipelineTest; do
  grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
    shared/build/test-results/testDebugUnitTest/$f.xml | head -1 | sed "s|^|$f |"
done
```

Expected: `TapeTest tests="7"`, `TapeUndoTest tests="6"`, `ScanMachineTest tests="31"`,
`ScanPipelineTest tests="18"`, each with `failures="0" errors="0"`. If
`a_scan_queued_behind_a_write_is_still_released_by_a_settled_field` ends on `Queued` rather than `Stowing`,
`ScanPipeline.input` is still reducing `FieldSettled` itself instead of sending `ScanEvent.FieldSettled`. If
`done_while_a_scan_waits_ends_stow_and_the_scan_takes_the_sheet_path` ends on `Stowing` with one `Done` row,
`queued()` has no `Done` arm: the `Done` was dropped and the scan was stowed by the release behind it. Then
the whole shared suite:

```bash
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.*'
```

Expected: `BUILD SUCCESSFUL`, with `SessionTest` one case longer than task 4 left it.

- [ ] **Step 13: testTags and the idle-mode components**

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, add to `object Tags` (and append every
constant below to `all`; the builders are not listed, per task 1's rule). `SCAN_INVENTORY_CHIP` and `SCAN_NOTICE`
are task 4's and are already declared and listed — declaring either again is a `Conflicting declarations` error, and
listing it twice fails `TagsTest.noConstantIsDuplicated`:

```kotlin
    const val SCAN_STATUS = "scan.status"
    const val SCAN_CAMERA = "scan.camera"
    const val SCAN_BROWSE = "scan.browse"
    const val SCAN_SETTINGS = "scan.settings"
    const val SCAN_MANUAL_ENTRY = "scan.manualEntry"
    const val SCAN_MANUAL_SUBMIT = "scan.manualSubmit"
    const val SCAN_BANNER = "scan.banner"
    const val SCAN_BANNER_CODE = "scan.bannerCode"
    const val SCAN_BANNER_RETRY = "scan.bannerRetry"
    const val SCAN_TAPE_STRIP = "scan.tapeStrip"
    const val SCAN_QUEUED_CHIP = "scan.queuedChip"

    /**
     * The Dismiss control beside task 4's `scan.notice` line. Task 4 composed that button without a tag,
     * which the Global Constraint "every interactive element has one" forbids and task 14's audit fails on;
     * the notice line moves into this task's screen, so the missing tag is closed here.
     */
    const val SCAN_NOTICE_DISMISS = "scan.noticeDismiss"

    /** `<n>` indexes the list that is visible: the Stow session's rows, or the whole Tape in the strip (4.3). */
    fun tapeRow(n: Int) = "tape.row.$n"

    fun tapeRowStatus(n: Int) = "tape.row.status.$n"

    fun tapeRowUndo(n: Int) = "tape.row.undo.$n"

    fun tapeRowRetry(n: Int) = "tape.row.retry.$n"

    fun tapeRowOpen(n: Int) = "tape.row.open.$n"
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/ThumbBar.kt`:

```kotlin
package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * The bottom 40 % of every screen (spec 3.3). Every primary and every destructive action lives here; it
 * scrolls internally rather than overflow, so text at 200 % never clips.
 */
@Composable
fun ThumbBar(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .fillMaxHeight(THUMB_FRACTION)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
        content = content,
    )
}

const val THUMB_FRACTION: Float = 0.40f

/** Primary targets are 56 dp, secondary 48 dp (spec 3.3). */
const val PRIMARY_TARGET_DP: Int = 56

const val SECONDARY_TARGET_DP: Int = 48
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/StateBackdrop.kt`:

```kotlin
package com.taldro.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/** The full-bleed backdrop that carries the scan state colour; it dims to 30 % after 30 s idle (3.3). */
@Composable
fun StateBackdrop(
    color: Color,
    dimmed: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val shown by animateColorAsState(
        targetValue = if (dimmed) color.copy(alpha = DIM_ALPHA) else color,
        label = "backdrop",
    )
    Box(modifier = modifier.fillMaxSize().background(shown), content = content)
}

const val DIM_ALPHA: Float = 0.30f

const val DIM_AFTER_MS: Long = 30_000
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/ProgressHairline.kt`:

```kotlin
package com.taldro.app.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * The hairline under a provisional name and under stale content; a spinner never covers content (6.3). Composed
 * only while [visible], so a caller passes its loading flag rather than wrapping the call in an `if`.
 */
@Composable
fun ProgressHairline(
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    if (visible) {
        LinearProgressIndicator(modifier = modifier.fillMaxWidth().height(2.dp))
    }
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/QueuedChip.kt`:

```kotlin
package com.taldro.app.ui.components

import androidx.compose.material3.AssistChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.taldro.app.ui.Tags

/**
 * "1 scan waiting" while a scan is held behind a dirty field (5.9); the visible twin of `NEUTRAL`.
 *
 * One surface composes it at a time, so `scan.queuedChip` stays on one node: the sheet while the `Queued`
 * state's `resume` is a `Resolved` (task 8), the Stow panel inside Stow (task 9), and `ScanIdleContent`
 * otherwise.
 */
@Composable
fun QueuedChip(modifier: Modifier = Modifier) {
    AssistChip(
        onClick = {},
        enabled = false,
        label = { Text("1 scan waiting") },
        modifier = modifier.testTag(Tags.SCAN_QUEUED_CHIP),
    )
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/ErrorBanner.kt`:

```kotlin
package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.taldro.app.net.TaldroError

/**
 * Errors are banners in the thumb zone, never dialogs (3.3). Every one carries the API `code` in a sibling
 * node so a flow asserts on codes, not copy (6.7). The caller passes its screen's tags and the [TaldroError]
 * itself, so the message and the code on screen always come from the same error. **Retry** is composed only
 * when both [retryTag] and [onRetry] are given.
 */
@Composable
fun ErrorBanner(
    error: TaldroError,
    tag: String,
    codeTag: String,
    modifier: Modifier = Modifier,
    retryTag: String? = null,
    onRetry: (() -> Unit)? = null,
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = modifier.fillMaxWidth().testTag(tag),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(text = error.message, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = error.code,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag(codeTag),
            )
            if (onRetry != null && retryTag != null) {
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

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/TapeRowView.kt`:

```kotlin
package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.taldro.app.images.ImageRef
import com.taldro.app.tape.RowId
import com.taldro.app.tape.RowStatus
import com.taldro.app.tape.TapeRow
import com.taldro.app.tape.className
import com.taldro.app.ui.Tags

/**
 * One Tape row (4.3). **Undo** is composed on `Done` rows with effects and, labelled *Retry undo*, on a
 * retryable `UndoFailed`; **Retry** on a retryable `Failed`; neither on `Pending`, `Undoing`, `Undone` or
 * `Refused`. Every haptic has this visible twin.
 */
@Composable
fun TapeRowView(
    row: TapeRow,
    position: Int,
    onUndo: (RowId) -> Unit,
    onRetry: (RowId) -> Unit,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val status = row.status
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 6.dp).testTag(Tags.tapeRow(position)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = row.thumbUrl?.let { ImageRef(it) },
            contentDescription = null,
            modifier = Modifier.size(44.dp),
        )
        Column(modifier = Modifier.padding(horizontal = 12.dp)) {
            Text(text = row.label, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = status.className,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag(Tags.tapeRowStatus(position)),
            )
        }
        val undoable = (status == RowStatus.Done && row.effects.isNotEmpty()) ||
            (status as? RowStatus.UndoFailed)?.retryable == true
        if (undoable) {
            TextButton(
                onClick = { onUndo(row.id) },
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.tapeRowUndo(position)),
            ) {
                Text(if (status is RowStatus.UndoFailed) "Retry undo" else "Undo")
            }
        }
        if ((status as? RowStatus.Failed)?.retryable == true) {
            TextButton(
                onClick = { onRetry(row.id) },
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.tapeRowRetry(position)),
            ) {
                Text("Retry")
            }
        }
        row.itemId?.let { id ->
            TextButton(
                onClick = { onOpen(id) },
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.tapeRowOpen(position)),
            ) {
                Text("Open")
            }
        }
    }
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/TapeStrip.kt`:

```kotlin
package com.taldro.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.taldro.app.tape.RowId
import com.taldro.app.tape.TapeRow
import com.taldro.app.ui.Tags

/** "3 changes this session"; tapping expands the whole Tape with per-row Undo / Retry / Open (4.3). */
@Composable
fun TapeStrip(
    rows: List<TapeRow>,
    count: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    onUndo: (RowId) -> Unit,
    onRetry: (RowId) -> Unit,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "$count changes this session",
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = SECONDARY_TARGET_DP.dp)
                .padding(8.dp)
                .clickable(onClick = onToggle)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag(Tags.SCAN_TAPE_STRIP),
        )
        if (expanded) {
            rows.forEachIndexed { index, row ->
                TapeRowView(row, index, onUndo, onRetry, onOpen)
            }
        }
    }
}
```

- [ ] **Step 14: `ScanScreen` idle mode and the `TaldroApp` host**

Replace `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ScanScreen.kt` (task 1's placeholder,
with **both** of task 4's additions folded in: the inventory chip and the `SessionNotice` line). The notice is
not this task's to delete — spec 6.2 and 6.8 put `AccessLost` and `Offline` on `Scan`, task 4's `SessionTest`
asserts "the notice shows on Scan", and `Tags.SCAN_NOTICE` would otherwise be an orphan in `Tags.all` that
task 14's audit still walks. Task 4's two parameters keep their names and their order relative to each other;
only the chip moves from `active`/`onInventoryChip` to `vm.inventory` + `navigator`, because the view model
now owns the active inventory:

```kotlin
package com.taldro.app.ui.screens

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.auth.SessionNotice
import com.taldro.app.auth.role
import com.taldro.app.platform.KeepScreenOn
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannerState
import com.taldro.app.tape.RowStatus
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.DIM_AFTER_MS
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.QueuedChip
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.components.StateBackdrop
import com.taldro.app.ui.components.TapeStrip
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.nav.Navigator
import com.taldro.app.ui.theme.extended
import com.taldro.app.vm.ScanViewModel
import kotlinx.coroutines.delay

/**
 * The armed surface (spec 4.3). Idle mode only in this task: task 9 adds the `Stowing` branch and task 12
 * the camera. The four lambdas are the wiring points for later tasks — `MainNavHost` has no `Browse`,
 * `Settings` or `Item` destination yet, so `TaldroApp` leaves them at their defaults. `notice` and
 * `onDismissNotice` are task 4's, carried through unchanged: the `SessionNotice` line of 6.2 and 6.8 lives
 * on this screen and nowhere else.
 */
@Composable
fun ScanScreen(
    vm: ScanViewModel,
    navigator: Navigator,
    debug: Boolean,
    notice: SessionNotice?,
    onDismissNotice: () -> Unit,
    modifier: Modifier = Modifier,
    onCamera: () -> Unit = {},
    onBrowse: () -> Unit = {},
    onSettings: () -> Unit = {},
    onOpenItem: (String) -> Unit = {},
) {
    Box(modifier = modifier.fillMaxSize().testTag(Tags.SCAN_ROOT)) {
        ScanIdleContent(
            vm, navigator, debug, notice, onDismissNotice,
            onCamera, onBrowse, onSettings, onOpenItem,
        )
    }
}

@Composable
@Suppress("LongMethod")
fun ScanIdleContent(
    vm: ScanViewModel,
    navigator: Navigator,
    debug: Boolean,
    notice: SessionNotice?,
    onDismissNotice: () -> Unit,
    onCamera: () -> Unit = {},
    onBrowse: () -> Unit = {},
    onSettings: () -> Unit = {},
    onOpenItem: (String) -> Unit = {},
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val scanner by vm.scanner.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val inventory by vm.inventory.collectAsStateWithLifecycle()
    val rows by vm.tape.collectAsStateWithLifecycle()
    val count by vm.sessionCount.collectAsStateWithLifecycle()
    val banner by vm.banner.collectAsStateWithLifecycle()
    var expanded by remember { mutableStateOf(false) }
    var manual by remember { mutableStateOf<String?>(null) }
    var dimmed by remember { mutableStateOf(false) }

    // Keep the screen on while Scan is visible; task 13 turns the setting into the argument (3.3).
    KeepScreenOn(enabled = true)

    LaunchedEffect(state) {
        dimmed = false
        delay(DIM_AFTER_MS)
        dimmed = true
    }

    StateBackdrop(color = backdropOf(state), dimmed = dimmed) {
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            AssistChip(
                onClick = { navigator.openInventories() },
                label = { Text(chipLabel(inventory?.name, inventory?.role()?.name)) },
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SCAN_INVENTORY_CHIP),
            )
            // Task 4's line, kept verbatim: AccessLost / Offline on Scan, dismissed through clearNotice (6.2, 6.8).
            noticeText(notice)?.let { line ->
                Text(text = line, modifier = Modifier.testTag(Tags.SCAN_NOTICE))
                TextButton(
                    onClick = onDismissNotice,
                    modifier = Modifier
                        .heightIn(min = SECONDARY_TARGET_DP.dp)
                        .testTag(Tags.SCAN_NOTICE_DISMISS),
                ) {
                    Text("Dismiss")
                }
            }
            if (debug) {
                // Renders ScanState.name verbatim; not composed in release builds (9.1).
                Text(text = state.name, modifier = Modifier.testTag(Tags.SCAN_STATE))
            }
            Text(
                text = statusLine(state, scanner, status),
                style = MaterialTheme.typography.displaySmall,
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onClick = {},
                        onLongClick = { manual = "" },
                    )
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag(Tags.SCAN_STATUS),
            )
            manual?.let { typed ->
                OutlinedTextField(
                    value = typed,
                    onValueChange = { manual = it },
                    keyboardActions = KeyboardActions(onDone = { vm.submitManual(typed); manual = null }),
                    modifier = Modifier.fillMaxWidth().testTag(Tags.SCAN_MANUAL_ENTRY),
                )
                TextButton(
                    onClick = {
                        vm.submitManual(typed)
                        manual = null
                    },
                    modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SCAN_MANUAL_SUBMIT),
                ) {
                    // This field resolves a code and never creates: it submits a `ScannedTag` like any other,
                    // so a create through it is still the `Unknown` sheet's, with the typed string bound as the
                    // tag. Creating an item with no tag is `Browse`'s **New item** (task 10) and giving one a
                    // tag by hand is the **Tag** field on `Item` (task 11).
                    Text("Look up")
                }
            }
            // The chip belongs to the surface the scan will resume into, and `scan.queuedChip` is on one node
            // per screen (task 14's audit fails on a duplicate). A `Resolved` resume is a sheet that stays up
            // and draws the chip itself (task 8's `SheetModel.queued`), and step 14 composes that sheet as a
            // sibling of `MainNavHost` inside one `Box` rather than in a popup — so this screen is still in
            // the tree underneath it and must not draw a second one. `Idle` and `Stowing` resumes keep it
            // here; task 9's Stow branch composes its own. In this task `model()` answers null for every
            // `Queued`, so the guard suppresses nothing yet and every `Queued` still shows the chip.
            // `state` is a delegated property and is never smart-cast, hence `as?` rather than `is`.
            (state as? ScanState.Queued)?.takeIf { it.resume !is ScanState.Resolved }?.let { QueuedChip() }
            TapeStrip(
                rows = rows,
                count = count,
                expanded = expanded,
                onToggle = { expanded = !expanded },
                onUndo = vm::undoRow,
                onRetry = vm::retryRow,
                onOpen = onOpenItem,
            )
            Box(modifier = Modifier.weight(1f))
            ThumbBar {
                // `banner` is the newest `Failed` row; the cast only narrows its status to reach the error.
                banner?.let { row ->
                    (row.status as? RowStatus.Failed)?.let { failed ->
                        ErrorBanner(
                            error = failed.error,
                            tag = Tags.SCAN_BANNER,
                            codeTag = Tags.SCAN_BANNER_CODE,
                            retryTag = Tags.SCAN_BANNER_RETRY,
                            onRetry = { vm.retryRow(row.id) },
                        )
                    }
                }
                Button(
                    onClick = onCamera,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = PRIMARY_TARGET_DP.dp)
                        .testTag(Tags.SCAN_CAMERA),
                ) {
                    Text("Camera")
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // 4.3: "& add" because Browse is also the only way to create an item with no tag
                    // (task 10's **New item**). The constant `Tags.SCAN_BROWSE` is unchanged.
                    TextButton(
                        onClick = onBrowse,
                        modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SCAN_BROWSE),
                    ) {
                        Text("Browse & add")
                    }
                    TextButton(
                        onClick = onSettings,
                        modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SCAN_SETTINGS),
                    ) {
                        Text("Settings")
                    }
                }
            }
        }
    }
}

private fun chipLabel(name: String?, role: String?): String =
    listOfNotNull(name, role).joinToString(" · ").ifEmpty { "No inventory" }

/** Task 4's copy, moved with the line it belongs to. `SignedOut` belongs to SignIn (6.2). */
private fun noticeText(notice: SessionNotice?): String? =
    when (notice) {
        is SessionNotice.AccessLost -> "You no longer have access to ${notice.inventoryName}"
        SessionNotice.Offline -> "No connection"
        else -> null
    }

/** Every haptic has a visible twin; this line is the scanner's (3.4, 11.5). */
@Composable
private fun statusLine(state: ScanState, scanner: ScannerState, status: String?): String =
    when {
        status != null -> status
        scanner == ScannerState.Unavailable -> "This phone has no NFC — use the camera"
        scanner == ScannerState.Disabled -> "NFC is off"
        scanner == ScannerState.RequiresGesture -> "Tap to scan"
        state is ScanState.Resolving -> "Looking up…"
        else -> "Hold a tag to the back of the phone"
    }

@Composable
private fun backdropOf(state: ScanState): Color =
    when {
        state is ScanState.Failed -> MaterialTheme.extended.refusedContainer
        state !is ScanState.Resolved -> MaterialTheme.colorScheme.surface
        state.name == "Resolved.Here" -> MaterialTheme.extended.liveContainer
        state.name == "Resolved.TrashedHere" -> MaterialTheme.extended.trashedContainer
        else -> MaterialTheme.extended.unknownContainer
    }
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TaldroApp.kt`, add the `ScanContext` provider and the
sheet host, and compose them around the `MainNavHost` rewritten below. `AppGraph.scanContext` has two writers
with one rule each (section 4, and the README's "Reporting `ScanContext.dirty`"): the provider owns the host
half and writes it on every back-stack change, with `dirty = false` for every new top entry but `Item`, because
the screen that had unsaved input is no longer the visible one; a screen with unsaved input writes `dirty` itself
and sends `FieldSettled` when it settles, so the flag is already clean when the queued scan is released. `Item`
is the one entry the provider leaves the flag alone for, and `keepsDirty` below says why: its unsaved edit lives
in a retained `ItemViewModel`, so an `Item` that comes back to the top with its editor still open is still dirty,
re-reports it, and must not be raced to false. The provider also forwards every change of the flow, from either
writer, as `ContextChanged` — the spec's "receives every change of it":

```kotlin
/**
 * Writes the host half of `AppGraph.scanContext` from the current back-stack entry, and feeds every change of the
 * context to the pipeline as `ContextChanged` — which is what ends a job whose screen has left the top
 * (section 4, 5.9). `dirty` is the visible screen's to set.
 */
@Composable
fun ScanContextProvider(graph: AppGraph, nav: NavHostController) {
    val entry by nav.currentBackStackEntryAsState()
    LaunchedEffect(entry) {
        val next = scanContextOf(entry)
        // `update`, not `value =`: the flag's own writer may be running in the same frame (task 8's sheet
        // field, task 9's rename field, task 11's editor), and only the host half is the provider's.
        graph.scanContext.update { current ->
            if (keepsDirty(entry)) next.copy(dirty = current.dirty) else next
        }
    }
    LaunchedEffect(graph) {
        graph.scanContext.collect { graph.pipeline.input(ScanInput.ContextChanged(it)) }
    }
}

/**
 * Whether the entry now on top reports `dirty` itself, so the provider must not write the flag for it.
 *
 * Only `Item` does. Its unsaved edit lives in a retained `ItemViewModel`, so an entry that is covered and then
 * returns to the top still holds it and re-reports it (task 11); a `dirty = false` written here would race that
 * report. Every other surface with unsaved input — the resolve sheet's name field (task 8), the Stow rename
 * field (task 9) — keeps its text in composition state that dies with the screen and reports clean from its own
 * `DisposableEffect`, so writing `false` for those entries is redundant rather than wrong. Writing it is also
 * the only thing that clears the flag when an `Item` is left: `ItemScreen` reports no change on disposal.
 */
private fun keepsDirty(entry: NavBackStackEntry?): Boolean =
    entry?.destination?.hasRoute<ItemRoute>() == true

private fun scanContextOf(entry: NavBackStackEntry?): ScanContext {
    val destination = entry?.destination ?: return ScanContext.INITIAL
    return when {
        destination.hasRoute<ScanRoute>() -> ScanContext(ScanHost.Scan, null, false, null, null)
        destination.hasRoute<ItemRoute>() ->
            ScanContext(ScanHost.Item, entry.toRoute<ItemRoute>().id, false, null, null)
        destination.hasRoute<BrowseRoute>() ->
            entry.toRoute<BrowseRoute>().let {
                ScanContext(ScanHost.Browse, null, false, it.pickMoveOf, it.pickAttachTag)
            }
        // Inventories, Settings, Members and Photo are scan-inert: a scan is dropped with NEUTRAL (4).
        else -> ScanContext(ScanHost.Inert, null, false, null, null)
    }
}

/**
 * The sheet slot, composed above the `NavHost` so it opens over `Scan`, `Item` and `Browse` alike
 * (section 4). Task 8 replaces the body with `ResolveSheet`, which is what reads `vm`; until then nothing is
 * composed and `SheetModel` is only computed.
 */
@Composable
@Suppress("UnusedParameter")
fun ResolveSheetHost(sheet: SheetModel?, vm: ScanViewModel) {
    if (sheet == null) return
    // Task 8: an in-tree sheet at 45 % height (no popup window), six variants, resolve.* tags, paused auto-dismiss.
}
```

and, as the whole body of the `Main` branch of `TaldroApp` — replacing task 5's `ArmScannerWhileResumed(graph.scanner)`
and the one-argument `MainNavHost(graph)` beneath it (task 3 owns the graph switch, task 5 the arming):

```kotlin
        val nav = rememberNavController()
        val navigator = remember(nav) { graph.navigatorFactory(nav) }
        ArmScannerWhileResumed(graph.scanner)
        ScanContextProvider(graph, nav)
        Box(modifier = Modifier.fillMaxSize()) {
            MainNavHost(graph, nav, navigator)
            val sheet by graph.scanViewModel.sheet.collectAsStateWithLifecycle()
            ResolveSheetHost(sheet, graph.scanViewModel)
        }
```

`TaldroApp.kt` gains the imports `androidx.compose.runtime.LaunchedEffect`, `remember`,
`androidx.navigation.NavBackStackEntry`, `androidx.navigation.NavDestination.Companion.hasRoute`,
`androidx.navigation.NavHostController`, `androidx.navigation.compose.currentBackStackEntryAsState`,
`androidx.navigation.compose.rememberNavController`, `androidx.navigation.toRoute`,
`kotlinx.coroutines.flow.update`, `com.taldro.app.scan.ScanContext`,
`ScanHost`, `ScanInput`, `com.taldro.app.ui.nav.BrowseRoute`, `ItemRoute`, `ScanRoute`,
`com.taldro.app.vm.ScanViewModel` and `SheetModel` beside task 3's (`Box`, `fillMaxSize`, `Modifier`, `getValue` and
`collectAsStateWithLifecycle` are already there); `ArmScannerWhileResumed` is in the same package.

`ResolveSheetHost` takes `vm` so task 8 adds no parameter. detekt's `UnusedParameter` reports a parameter the
body never reads on any function that is not `open`, `override`, `expect` or `actual` — `@Composable` and public
change nothing, and the project config (`app/config/detekt/detekt.yml`) does not relax it — so the one suppression
above is what keeps `detekt` green until task 8 fills the body.

That fragment calls `MainNavHost` with three arguments, so `MainNavHost` has to stop making its own
controller. In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt`, replace the
`MainNavHost` task 4 left (`SignInNavHost` is untouched and keeps its own `rememberNavController()`):

```kotlin
/**
 * Starts on Scan and never pops it. While `Session.mustPickInventory` is true — a restore or a login that left
 * nothing selected, or 6.8 phase three with zero or several inventories left — Inventories is kept on top.
 *
 * The `NavHostController` and the `Navigator` are parameters, not locals: `TaldroApp` hoists them so
 * `ScanContextProvider` and the sheet host — both composed *above* this NavHost — read and navigate the same back
 * stack (section 4, spec 5.1). Tasks 8, 10, 11 and 13 add destinations to the body; none of them touches the
 * signature again.
 */
@Composable
fun MainNavHost(graph: AppGraph, nav: NavHostController, navigator: Navigator) {
    val active by graph.session.active.collectAsStateWithLifecycle()
    val notice by graph.session.notice.collectAsStateWithLifecycle()
    val mustPick by graph.session.mustPickInventory.collectAsStateWithLifecycle()
    val entry by nav.currentBackStackEntryAsState()
    LaunchedEffect(entry) { navigator.onEntryChanged(entry) }

    // Task 4's must-pick navigation, exactly as task 4 wrote it: the live value decides, so the pop to Scan that
    // follows a selection never reopens Inventories.
    LaunchedEffect(mustPick, entry) {
        val top = entry?.destination ?: return@LaunchedEffect
        if (graph.session.mustPickInventory.value && !top.hasRoute(InventoriesRoute::class)) {
            navigator.popToScan()
            navigator.openInventories()
        }
    }

    CompositionLocalProvider(LocalNavigator provides navigator) {
        NavHost(navController = nav, startDestination = ScanRoute) {
            composable<ScanRoute> {
                ScanScreen(
                    vm = graph.scanViewModel,
                    navigator = navigator,
                    debug = graph.debug,
                    notice = notice,
                    onDismissNotice = graph.session::clearNotice,
                )
            }
            composable<InventoriesRoute> {
                val vm = viewModel { graph.inventoriesViewModel() }
                InventoriesScreen(vm = vm, canGoBack = active != null, onDone = navigator::popToScan)
            }
        }
    }
}
```

The only changes are the signature, the two deleted locals (`rememberNavController()` and
`remember(nav) { graph.navigatorFactory(nav) }`, which move into `TaldroApp`) and the `ScanRoute`
destination; keep every other line the merged file actually has. Task 4's `mustPick` collection and its
`LaunchedEffect(mustPick, entry)` are written out above as task 4 ships them; where the merged file's differ, the
merged file's win. Task 3's `val entry by nav.currentBackStackEntryAsState()` /
`LaunchedEffect(entry) { navigator.onEntryChanged(entry) }` pair is written out above whether or not the merged file
still has it: `onEntryChanged` is the only writer of `Navigator.itemOnTop`, which `openItemFromScan`'s same-item
guard reads, and task 4's effect keys on the same `entry`. Imports: add `androidx.navigation.NavHostController`;
`rememberNavController`, `remember` and `currentBackStackEntryAsState` stay, `SignInNavHost` still uses all three,
and task 4's `NavDestination.Companion.hasRoute` stays.

Run from `app/`:

```bash
./gradlew --no-daemon :shared:compileDebugKotlinAndroid :shared:compileCommonMainKotlinMetadata
```

Expected: `BUILD SUCCESSFUL` for both — the iOS compilation is what proves no JVM-only API leaked into
`commonMain`.

- [ ] **Step 15: `SmokeTest` v2 on the emulator**

`FakeTaldroServer` lives in `:shared`'s `commonTest` and is not on `:androidApp`'s instrumented classpath,
so the smoke test hands `DebugGraph.engineOverride` its own `MockEngine` with the five canned bodies the
run needs (see "Plan defects found" 5).

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/SmokeApi.kt`:

```kotlin
package com.taldro.app.android

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf

/**
 * The smallest API the smoke test needs: sign in, one inventory, an empty index, and a global lookup that
 * knows nothing — which is what makes the broadcast resolve as `Resolved.Unknown` (spec 9.3).
 */
object SmokeApi {
    const val INVENTORY_ID = "11111111-1111-7111-8111-111111111111"
    const val USER_ID = "22222222-2222-7222-8222-222222222222"

    private val json = headersOf("Content-Type", ContentType.Application.Json.toString())

    private val user =
        """{"id":"$USER_ID","email":"smoke@taldro.test","display_name":"Smoke",
           |"created_at":"2026-09-11T00:00:00Z"}""".trimMargin().replace("\n", "")

    private val inventory =
        """{"id":"$INVENTORY_ID","name":"Smoke","role":"owner","item_count":0,
           |"created_at":"2026-09-11T00:00:00Z","updated_at":"2026-09-11T00:00:00Z"}"""
            .trimMargin().replace("\n", "")

    fun engine(): MockEngine =
        MockEngine { request ->
            val path = request.url.encodedPath.substringAfter("/api/v1")
            when {
                path == "/auth/login" ->
                    respond("""{"token":"tal_smoke","user":$user}""", HttpStatusCode.OK, json)
                path == "/me" -> respond(user, HttpStatusCode.OK, json)
                path == "/inventories" -> respond("[$inventory]", HttpStatusCode.OK, json)
                path.endsWith("/items") ->
                    respond("""{"items":[],"next_cursor":null}""", HttpStatusCode.OK, json)
                path.startsWith("/lookup/") -> respond("""{"matches":[]}""", HttpStatusCode.OK, json)
                else -> respond("""{"items":[],"next_cursor":null}""", HttpStatusCode.OK, json)
            }
        }
}
```

Replace `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/SmokeTest.kt`:

```kotlin
package com.taldro.app.android

import android.content.Context
import android.content.Intent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.taldro.app.android.debug.DebugGraph
import com.taldro.app.android.debug.DebugScanReceiver
import com.taldro.app.ui.Tags
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Second form (spec 9.3): sign in against the canned engine, then resolve one broadcast scan as
 * `Resolved.Unknown`. Task 8 adds `resolve.sheet`.
 *
 * The engine must be installed *before* `MainActivity` exists, because `TaldroApplication.graph(extras)`
 * reads `DebugGraph.engineOverride` while it builds the graph. JUnit4 runs `@Rule`s **outside** `@Before`
 * (`withRules(withAfters(withBefores(method)))`), so task 1's `createAndroidComposeRule<MainActivity>()` would
 * launch the Activity first and the app would talk to the real OkHttp engine at `BaseUrl.DEFAULT`.
 * `createEmptyComposeRule()` plus an explicit `ActivityScenario.launch` in `@Before` is the order that works —
 * the pattern task 14's `TestTagAuditTest` uses for the same reason.
 */
@RunWith(AndroidJUnit4::class)
class SmokeTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun launchAgainstTheCannedApi() {
        DebugGraph.engineOverride = SmokeApi.engine()
        // A base_url no earlier launch has used does two things. It matches no stored session, so the
        // `tal_smoke` token the last run left in DataStore is dropped and this test always starts on SignIn
        // (spec 9.3); without it the second connectedDebugAndroidTest restores that session, opens straight on
        // Scan and never sees signin.root. And it differs from every earlier launch's extras, so
        // TaldroApplication.graph builds a fresh graph over the engine installed above, even when another class
        // (DebugInjectorTest) launched MainActivity first in this process.
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("base_url", "https://smoke-${System.nanoTime()}.taldro.test")
        scenario = ActivityScenario.launch(intent)
    }

    @After
    fun close() {
        scenario.close()
        DebugGraph.engineOverride = null
    }

    @Test
    fun signs_in_and_a_broadcast_scan_resolves_as_unknown() {
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodesWithTag(Tags.SIGNIN_ROOT).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(Tags.SIGNIN_ROOT).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_EMAIL).performTextInput("smoke@taldro.test")
        compose.onNodeWithTag(Tags.SIGNIN_PASSWORD).performTextInput("correct horse")
        compose.onNodeWithTag(Tags.SIGNIN_SUBMIT).performClick()

        // One inventory, so the Main graph opens straight on Scan (4.2).
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodesWithTag(Tags.SCAN_ROOT).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(Tags.SCAN_STATE).assertTextEquals("Idle")

        InstrumentationRegistry.getInstrumentation().targetContext.sendBroadcast(
            Intent(DebugScanReceiver.ACTION)
                .setPackage(context.packageName)
                .putExtra(DebugScanReceiver.EXTRA_TAG, "smoke-unknown-tag"),
        )
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodesWithTag(Tags.SCAN_STATE)
                .fetchSemanticsNodes()
                .any { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Resolved.Unknown" } == true
                }
        }
        // The sheet node is task 8's; this gate asserts the state only.
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
```

`ActivityScenario` and `ApplicationProvider` resolve because task 5 put
`androidTestImplementation(libs.androidx.test.core.ktx)` on `:androidApp`. **`MockEngine` does not**: no task
before this one puts `ktor-client-mock` on the instrumented configuration, so `SmokeApi.kt` fails
`:androidApp:compileDebugAndroidTestKotlin` with `Unresolved reference 'mock'`. Add the one line to
`app/androidApp/build.gradle.kts`, in the `dependencies { }` block beside the other `androidTestImplementation`
entries (the alias is already in the catalog from task 1 — no version moves):

```kotlin
    androidTestImplementation(libs.ktor.client.mock)
```

Task 14 step 4(a) builds on this line when it publishes `shared`'s fakes to `androidTest`: it adds the three
artefacts the fakes import after it, and `SmokeApi` compiles unchanged beside them.

**One graph per distinct launch extras.** `TaldroApplication.graph(extras)` is memoised for the process —
`built ?: AppGraph(…)`, written by task 1 and kept by tasks 3, 5 and 6 — so the first `MainActivity` of the
process fixes the engine for every later launch, whatever that launch's `@Before` installed. `SmokeTest` is not
the only class that launches it: `DebugInjectorTest.broadcastReachesTheInjectorWhileANonScanRouteIsOnTop`
(task 5) calls `ActivityScenario.launch(MainActivity::class.java)` with no override installed, and
`connectedDebugAndroidTest` runs every instrumented class in one process, in the order the dex lists them —
which is what `app/e2e/run.sh` step 2 does in every gate from task 8 on. When `DebugInjectorTest` goes first,
the graph is built over the real OkHttp engine, the override above is never read, and `SmokeTest` talks to the
network instead of `SmokeApi` and fails at one of its `waitUntil`s. So the graph is rebuilt whenever a launch's
extras differ from the ones it was built with. In
`app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt`, add the second field, replace task
1's KDoc on `graph()` (it describes the hazard this closes), change the `?:` guard and record the extras beside
the graph. The argument list and the rest of the `.also { … }` below are what tasks 3, 5 and 6 leave there; keep
whatever the merged file actually has, because only the KDoc, the guard, the second field and the
`builtFrom = extras` line are this task's change:

```kotlin
    private var built: AppGraph? = null
    private var builtFrom: Extras? = null

    /**
     * Built once per distinct `Extras`. `base_url` and `force_no_index` arrive with the launch intent, not with the
     * process, and `BuildHooks.httpEngine()` reads `DebugGraph.engineOverride` at build time — so a launch whose
     * extras differ from the ones in force gets a graph over the engine that is installed now. In release
     * `LaunchExtras.read` always answers `Extras(null, false)`, so the graph is still built exactly once there.
     */
    fun graph(extras: Extras): AppGraph =
        synchronized(lock) {
            built?.takeIf { builtFrom == extras } ?: AppGraph(
                engine = BuildHooks.httpEngine(),
                tokenStore = tokenStore(),
                scanner = BuildHooks.tagScanner(nfc),
                codeScanner = null,
                haptics = haptics(),
                clock = SystemClock,
                scope = scope,
                debug = BuildConfig.DEBUG,
                forceNoIndex = extras.forceNoIndex,
                launchBaseUrl = extras.baseUrl,
                imageLoaderFactory = { client, baseUrl ->
                    imageLoader(this, client, baseUrl, cacheDir.resolve("taldro_images").absolutePath.toPath())
                },
            ).also { graph ->
                built = graph
                builtFrom = extras
                graph.images?.let { loader -> SingletonImageLoader.setSafe { loader } }
            }
        }
```

`Extras` is a `data class` (task 1), so `==` is the comparison the rule needs, and no import changes. A rebuild
leaves the previous graph's coroutines on the application scope, its `ScanViewModel` still collecting
`DebugGraph.injector`. For the length of an instrumented run that is harmless: a graph whose `Main` branch was
never composed still holds `ScanContext.INITIAL`, which is `Inert`, so its pipeline drops an injected scan with
`NEUTRAL`, and a graph that was signed in only reaches the engine it was built over. In release there is only
ever one graph. A rebuild also leaves Coil's singleton where it was: `SingletonImageLoader.setSafe` does nothing
once one is set, so after a rebuild the composables that take `graph.images` get the new graph's loader and those
that read the singleton (`TapeRowView`'s `AsyncImage`) keep the first graph's — thumbnails only. The unique
`base_url` in the `@Before` above is what forces the rebuild; `DebugInjectorTest`'s launch carries no extras and
gets a graph over no override, which is all it needs, because it asserts on the injector and never on the
network.

Run from `app/`, with the AVD booted (step 1 started it):

```bash
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
"$ANDROID_HOME/platform-tools/adb" wait-for-device shell getprop sys.boot_completed
./gradlew --no-daemon :androidApp:installDebug :androidApp:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.taldro.app.android.SmokeTest
```

Expected: `BUILD SUCCESSFUL`, and the report names one passing test:

```bash
grep -o 'tests="[0-9]*" failures="[0-9]*"' \
  androidApp/build/outputs/androidTest-results/connected/**/*.xml | head -2
```

Expected: `tests="1" failures="0"` (the AGP output directory has moved between versions; if the glob finds
nothing, `find androidApp/build -name 'TEST-*.xml'`).

Then both instrumented classes in one process, `DebugInjectorTest` first. The runner keeps the order of the
`class` list, and this is the order in which a memoised graph hands `SmokeTest` the wrong engine:

```bash
./gradlew --no-daemon :androidApp:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.taldro.app.android.DebugInjectorTest,com.taldro.app.android.SmokeTest
grep -o 'tests="[0-9]*" failures="[0-9]*"' \
  androidApp/build/outputs/androidTest-results/connected/**/*.xml | head -2
```

Expected: `BUILD SUCCESSFUL` and `tests="7" failures="0"` — `DebugInjectorTest`'s six cases and `SmokeTest`. A
`SmokeTest` failure here that the single-class run did not show means `graph(extras)` still hands back the
first graph of the process.

- [ ] **Step 16: Lints, release manifest, commits**

Run from `app/`:

```bash
./gradlew --no-daemon ktlintFormat --no-build-cache
./gradlew --no-daemon ktlintCheck detekt :androidApp:verifyReleaseManifest
```

Expected: `BUILD SUCCESSFUL` for both. `ktlintFormat` runs alone because nothing orders it before `ktlintCheck`
under `org.gradle.parallel=true`, and with `--no-build-cache` because `org.gradle.caching=true` would otherwise
let it restore its outputs from the cache without rewriting a source file.

The commits run from the worktree root; every path below is root-relative:

```bash
cd ..
git add app/shared/src/commonMain/kotlin/com/taldro/app/job \
        app/shared/src/commonMain/kotlin/com/taldro/app/tape \
        app/shared/src/commonMain/kotlin/com/taldro/app/scan \
        app/shared/src/commonTest/kotlin/com/taldro/app/tape \
        app/shared/src/commonTest/kotlin/com/taldro/app/scan \
        app/shared/src/commonTest/kotlin/com/taldro/app/auth
git commit -m "feat(app): scan state machine, serial pipeline and the Tape"

git add app/shared/src/commonMain/kotlin/com/taldro/app/vm \
        app/shared/src/commonMain/kotlin/com/taldro/app/di \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui \
        app/shared/src/commonTest/kotlin/com/taldro/app/fake
git commit -m "feat(app): app-scoped ScanViewModel, Scan idle surface and the sheet host"

git add app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt
git commit -m "fix(app): build one AppGraph per distinct launch extras"

git add app/androidApp/build.gradle.kts app/androidApp/src/androidTest
git commit -m "test(app): smoke test resolves a broadcast scan as Resolved.Unknown"

git status --short
git diff --name-only origin/main -- '*.kt' '*.kts' | xargs awk 'length > 120 {print FILENAME": "FNR}'
```

Expected: four commits, and no output from either of the last two lines. `git status --short` is empty because
every file this task touched is committed (`app/local.properties` is gitignored). The `awk` line checks that no
line in any of those files exceeds the 120 characters `app/.editorconfig` sets; it runs after the commits because
`git diff` against `origin/main` does not list a file that was never added.

- [ ] **Step 17: The gate**

Every command of the README's task-7 gate, in one run, from `app/` (step 16 ends in the worktree root) with the
AVD booted. `mise run app:check` is the one Gradle build of everything the CI `app` job runs short of the two
Apple-target compiles: ktlint, detekt, the three unit-test tasks (`:androidApp:testReleaseUnitTest` included), the
iOS metadata compile, the debug APK, the release manifest guard, and — since task 4 appended it, in the same
commit as the matching CI step — `:androidApp:compileDebugAndroidTestKotlin`, so `SmokeTest` and
`DebugInjectorTest` are type-checked here before the emulator run below ever starts:

```bash
cd app
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
mise run app:check
./gradlew --no-daemon :androidApp:installDebug :androidApp:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.taldro.app.android.DebugInjectorTest,com.taldro.app.android.SmokeTest
```

Expected, and what the PR description pastes:

- `mise run app:check` — `BUILD SUCCESSFUL`, with `ScanMachineTest` (31), `ScanPipelineTest` (18),
  `TapeTest` (7), `TapeUndoTest` (6) and `SessionTest` (task 4's cases plus the real-pipeline reset) green in
  `:shared:testDebugUnitTest`, no ktlint or detekt finding, `:shared:compileCommonMainKotlinMetadata`,
  `:androidApp:compileDebugAndroidTestKotlin` (task 4's addition) and
  `:androidApp:assembleDebug` built, and a release manifest that still carries neither `com.taldro.app.debug.SCAN`
  nor `taldro-debug`.
- `connectedDebugAndroidTest` — `tests="7" failures="0"`: `DebugInjectorTest`'s six cases, then `SmokeTest` in
  the same process on the graph rebuilt for its extras. The debug build signs in against the mock engine,
  reports `scan.state` = `Idle`, and after one `com.taldro.app.debug.SCAN` broadcast reports
  `scan.state` = `Resolved.Unknown`. The sheet node belongs to task 8, so this gate does not name it.

No Maestro flow is part of this gate: task 7 composes no flow-reachable screen that an earlier flow does not
already cover, and the README's task index names none. `app/e2e/run.sh` is untouched.

The PR description says what is deliberately left out: the six `JobController`s (tasks 8 and 9) — so
`ControllerFactory.from` throws for every `JobRef` and only a `commonTest` factory builds one; `ResolveSheet`
(task 8); the Stow panel (task 9); the camera (task 12); and the fact that the physical NFC read path stays
untested, as every app test report says.

Then open the PR from the worktree root and wait the checks out in the form CLAUDE.md names as the merge gate:

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-07-scan-pipeline
git push -u origin app-07-scan-pipeline
gh pr create --title "feat(app): scan machine, pipeline, Tape and the Scan surface" --body-file - <<EOF
## What
Task 7 of docs/superpowers/plans/2026-09-11-taldro-app: the \`ScanMachine\` reducer (every row of spec 5.9), the serial \`ScanPipeline\` with its one drain and one \`stateDispatcher\`, the \`Tape\` and \`TapeUndo\`, the job contracts (\`JobController\`, \`RowOutcome\`, the \`open ControllerFactory\` whose arms tasks 8 and 9 fill), the app-scoped \`ScanViewModel\`, the idle \`ScanScreen\` with its components (\`ThumbBar\`, \`StateBackdrop\`, \`ProgressHairline\`, \`QueuedChip\`, \`ErrorBanner\`, \`TapeRowView\`, \`TapeStrip\`), \`ScanContextProvider\` and the \`ResolveSheetHost\` slot with the \`NavHostController\` hoisted into \`TaldroApp\`, one \`AppGraph\` per distinct launch \`Extras\`, and \`SmokeTest\` v2.

## Verified
- \`mise run app:check\` — BUILD SUCCESSFUL; ScanMachineTest 31, ScanPipelineTest 18, TapeTest 7, TapeUndoTest 6, SessionTest one case longer, 0 failures; ktlint and detekt clean; \`:shared:compileCommonMainKotlinMetadata\` and \`:androidApp:assembleDebug\` built; the release manifest still carries neither \`com.taldro.app.debug.SCAN\` nor \`taldro-debug\`
- \`connectedDebugAndroidTest\` with \`DebugInjectorTest,SmokeTest\` in one process — \`tests="7" failures="0"\`: the debug build signs in against the mock engine, reports \`scan.state\` = \`Idle\`, and after one broadcast reports \`scan.state\` = \`Resolved.Unknown\`

## Left out
The six \`JobController\`s (tasks 8 and 9), so \`ControllerFactory.from\` throws for every \`JobRef\` and only a \`commonTest\` factory builds one; \`ResolveSheet\` (task 8); the Stow panel (task 9); the camera (task 12). No Maestro flow is part of this gate — task 7 composes no flow-reachable screen an earlier flow does not already cover, and \`app/e2e/run.sh\` is untouched. Physical NFC stays untested: every scan here comes through the debug injector.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
EOF
gh pr checks "$(gh pr view --json url -q .url)" --watch --fail-fast
```

Expected: the `app` job green on the PR. That command is CLAUDE.md's merge gate — it fails on the first red
check rather than watching the rest out, and `gh pr view` on this branch supplies the URL the gate takes. The
task is done when it exits 0; only then `gh pr merge <url> --squash`.

## Plan defects found

1. **The README gives task 7 `ControllerFactory` but every controller it builds lands in tasks 8 and 9.**
   `ControllerFactory.from(ref)` is declared total over `JobRef`, and the README's own task 9 file says it
   *modifies* `job/ControllerFactory.kt` to add "the `JobRef.Stow` arm". So the class must exist here with
   no arm it can honour. This task ships it `open`, with one `error` arm per variant naming the task
   that replaces it, and drives the pipeline's `Perform`/`Retry` paths from a `commonTest` subclass. The
   README's Shared interfaces should say `open class ControllerFactory` and note that the arms are filled in
   tasks 8 and 9.

2. **The README's `ScanPipeline` constructor cannot perform the effects the README's own `ScanEffect` list
   names.** `FetchPath` needs `ItemRepository`, `Scanned.guess` needs `TagIndex`, `Undo` needs `TapeUndo`,
   `Arm` needs `TagScanner`, and `ItemRefreshed` needs `ActiveInventory` for the inventory a rebuilt
   `Resolution.Here` carries. This task adds those five as trailing parameters after `dispatcher`. The
   README should list them, the way it already lists `ScanResolver`'s trailing repositories.

3. **Four reducer types in the README are short of what the transitions of 5.9 need.** `ScanInput.Confirmed`
   must carry the `ScanContext` (the row "`Confirmed(Here)`, `host == Item`, `item.id == itemOnTop`" is
   otherwise undecidable in a pure reducer); `ScanInput.ItemRefreshed` must carry the `InventorySummary`
   (`Unknown × Create` becomes `Resolved.Here`, and `Unknown` has no inventory); `ScanState.Resolving` needs
   the `skeleton` flag `SkeletonElapsed` sets, or the 150 ms row has no visible effect; and
   `ScanEffect.Rename` cannot carry an `itemId` the reducer never sees — the pipeline reads it from the row.
   All four are additive and are listed under "Deviations" above.

4. **`ScanEvent` is the pipeline's private queue, and the README's four variants cannot carry a row.**
   `perform` and `retry` mark their row *before* sending (5.6), so the row id has to travel with the event;
   `Undo` has to carry the row snapshot because `Tape.beginUndo` overwrites the `UndoFailed.undone` that says
   where to resume; the `Rename` write needs a variant of its own, since it is the one write that is not
   a controller call; and `FieldSettled` needs one because it releases a scan that may still be sitting in
   this channel behind a write — reduced off the channel, it would run against a state that has not seen that
   scan yet, and the scan would then queue against a dirty snapshot the user has already settled. The README
   should show `ScanEvent` as this task writes it, or drop it from the shared interfaces — nothing outside
   `ScanPipeline` ever constructs one.

5. **`SmokeTest` cannot use `FakeTaldroServer`.** Spec 9.3 and the README both say the instrumented smoke
   test "launches against `FakeTaldroServer` through the same hook", but the fake lives in `:shared`'s
   `commonTest` source set, which is not on `:androidApp`'s `androidTest` classpath and is not published as
   a test fixture by any task. This task uses a small `MockEngine` in `androidTest` instead. Either task 2
   should publish the fake (a `sharedTest` source set, or `java-test-fixtures` on the Android target) or the
   spec should say the instrumented tests carry their own canned engine.

6. **The README assigns the same reducer rows to tasks 7, 9 and 11.** Task 7's gate is "every row of 5.9",
   while task 9 claims `Resolved × StowInto` and the `Stowing` rows and task 11 claims `Linking`, the
   same-item flash and the silent provisional. Because every `ScanInput` and every `ScanEffect` is a task-7
   type, the whole table is implementable here and this task implements it; tasks 9 and 11 then only extend
   `ScanMachineTest`. Their "Modify `scan/ScanMachine.kt`" lines should be re-read as "assert", and the
   `SessionId.PENDING` task 9 lists under Produces is declared here, because `ScanState.Stowing` is.

7. **`scan.browse`, `scan.settings` and `tape.row.open.<n>` have no destination in this task.** The README's
   testTag catalogue puts all three on task 7's `Scan` idle screen, but `BrowseRoute` arrives in task 10,
   `SettingsRoute` in task 13 and `ItemRoute` in task 11, and `NavHostController.navigate` throws for a
   destination the graph does not declare. `ScanScreen` therefore takes `onBrowse`, `onSettings`,
   `onOpenItem` and `onCamera` as defaulted lambdas that `TaldroApp` leaves empty until those tasks pass
   them. The README should note the wiring point in the rows for tasks 10, 11, 12 and 13.

8. **`MainNavHost`'s arity is settled here, and tasks 8, 10 and 11 already assume the new one.** Tasks 3 and
   4 ship `@Composable fun MainNavHost(graph: AppGraph)`, which builds its own `NavHostController` and
   publishes the `Navigator` only through `LocalNavigator`; tasks 8, 10 and 11 all call
   `MainNavHost(graph, nav, navigator)`. The hoist has to happen in the first task that composes anything
   *above* the `NavHost` — the sheet host and `ScanContextProvider`, both this task's, which need the same
   controller the graph navigates — so step 14 rewrites `ui/nav/TaldroNavHost.kt` and this task's Modify list
   names the file. The README's task-3 row should say the controller is hoisted in task 7, and tasks 3 and 4
   should mark their `MainNavHost(graph)` as provisional.

9. **Two spellings of the `SessionParts` seams are in the plan, and `03` wins.** `03-session-signin.md` — the
   task that creates `auth/SessionParts.kt` — ships six **top-level** interfaces (`PipelinePart`,
   `ClearablePart`, `IndexPart`, `ListCachePart`, `ImageCachePart`, `ScannerPart`), while `04` and `05` used to
   write `SessionPart.Pipeline`, `SessionPart.Clearable`, `SessionPart.Index`, `SessionPart.Lists`,
   `SessionPart.ImageCaches` and `SessionPart.Scanner` for the same six seams, and the README's `auth` block
   types the fields with the concrete classes instead. The file that declares a type decides its name, so
   `Tape` implements `ClearablePart` and `ScanPipeline` implements `PipelinePart` here; `04`, `05`, `06` and
   the README all need the same correction. Step 1's guard greps the full interface names because
   `interface Pipeline` and `interface Clearable` are substrings of the `*Part` names — a loose pattern
   reports success whichever spelling is on disk.

10. **Task 4's `scan.notice` Dismiss button carries no testTag.** The notice line (task 4, spec 6.2 and 6.8)
    moves into this task's `ScanScreen`, and its Dismiss control violates the Global Constraint "every
    interactive element has one" — which task 14's audit fails on. `Tags.SCAN_NOTICE_DISMISS` is added in
    step 13; the testTag catalogue should list it beside `scan.notice`, which task 4's defect 8 already flags
    as missing from spec 4.3.

11. **The `path` a sheet and the Stow header render comes off an `ItemDetail`, and the README's reducer types
    have nowhere to put it.** `ScanEffect.FetchPath` runs `ItemRepository.get`, which answers `ItemDetail`;
    `Resolution.Here.item` and `ItemRefreshed.item` stay `ItemDto` (task 6), and the bridge
    `ItemDetail.toItem()` is a field-by-field copy that drops `path`. So the pipeline reads `detail.path` before
    converting and hands the names over beside the item, as `ItemRefreshed.path`; `refreshed()` keeps them on
    `ScanState.Resolved.path`, which `SheetModel.path` renders, and the `Stowing` arm writes them into
    `BoxRef.path`. Both fields are defaulted, so every existing two-argument `ItemRefreshed(item, inventory)` and
    every `Resolved(tag, resolution)` still compiles. The README's `ScanInput` and `ScanState` blocks should show
    them.

12. **`Queued × Done` had to be answered.** Spec 4.3 has the Stow Tape row's **Open** send `Done` before it
    navigates, so `Stowing` has ended and "no scan is re-parented by a `StowController` the user can no
    longer see". With
    `FieldSettled` on the event channel and `Done` reduced directly, the `Done` of that pair reaches `Queued`
    first; dropped there — which is what 4.3 and 5.9's old joint row said when this brief was written —
    it left the release behind it to resume `Stowing` and stow the waiting scan from a screen the user
    had left, the opposite of the rule 4.3 states. `queued()` therefore answers it, releasing with
    `BeginRow(tag, null)`: the scan re-enters against the `Idle` this transition leaves and takes the
    ordinary sheet path, so the outcome does not depend on which of `Done` and `FieldSettled` is reduced
    first. Settled in the spec since: 4.3 now says a Tape row's **Open** stays enabled and why, and 5.9's
    joint row is split into `Queued(resume = Stowing) × Done` — answered here, and "the release carries no
    `JobRef`" in so many words — and `× SwitchInventory`, which is still dropped. Task 9 is written against
    the same reading, in its step-1 grep, its `doneWhileAScanWaitsReleasesItAndEndsTheSession`, its
    `ScanViewModelTest` case and its step-12 emulator check; the panel composing **Done** disabled
    while a scan waits (task 9) is unaffected, because the `Done` that matters comes from **Open**, which
    stays enabled.
