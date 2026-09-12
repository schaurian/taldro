# Task 9: Stow

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/job/StowController.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/StowPanel.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/job/ControllerFactory.kt` (the `JobRef.Stow` arm task 8 left throwing), `scan/ScanInput.kt` (`SessionStarted`), `scan/ScanMachine.kt` (the `SessionStarted` row inside task 7's `stowing()`; its `queued()` gains a `Done` arm only if task 7 merged without one, step 1), `scan/ScanPipeline.kt` (`BeginTapeSession` performed inline, `rowScans`, `SendCommand` with the refused tag, `rowErrors`), `vm/ScanViewModel.kt` (`rename` trims and clears `renameError`; `switchInventory`, `holderName`, `renameError`; the trailing `scanContext` constructor parameter and `setDirty`), `di/AppGraph.kt` (the one `ScanViewModel(…)` call passes `scanContext`, and nothing else), `ui/screens/ScanScreen.kt` (the Stow branch, for `Stowing` and for `Queued(resume = Stowing)`), `ui/TestTags.kt` (`stow.*`, `tapeRowRename`)
- Modify only if task 8 merged without them (step 1 greps; task 8 owns the back-handler artifact): `app/gradle/libs.versions.toml` (`compose-ui-backhandler`), `app/shared/build.gradle.kts` (`libs.compose.ui.backhandler` in `commonMain`)
- Not modified, though an earlier draft of this file claimed them: `tape/TapeRow.kt` (task 7 already declares `SessionId.PENDING`), `scan/ScanEffect.kt` (task 7 already ships `Rename(row, name)` without the `itemId`) and the pipeline half of `di/AppGraph.kt` (task 7's `ScanPipeline` constructor already takes `items: ItemRepository`, and the graph already passes it). Nor is the Stow machinery task 7 ships written a second time: the reducer's Stow rows (`Resolved.Here × StowInto`, `Stowing × Scanned / ItemRefreshed / Performed / Rename / SwitchInventory / Done / Back / ContextChanged`, `Queued(resume = Stowing) × ContextChanged`), the pipeline's `BeginRow`, `Rename`, `FetchPath` and `Arm` performers, its row feedback (`feedbackFor` / `intensityFor`), and `ScanViewModel.stowRows` / `stowCount` are consumed as they stand. Steps 1 and 4 grep for them and stop if any is missing.
- Create: `app/e2e/flows/08-rapid-add.yaml`
- Create (per machine, never committed; `.gitignore` line 11 already carries `/app/local.properties`): `app/local.properties` (`sdk.dir`, step 1) — a fresh worktree has none and `ANDROID_HOME` is exported by no shell profile on this machine, so without it every Gradle run below stops at AGP's `SDK location not found`
- Test: `app/shared/src/commonTest/kotlin/com/taldro/app/job/StowControllerTest.kt` (new); append to `job/ControllerMatrixTest.kt`, `scan/ScanMachineTest.kt` (class `ScanMachineStowTest`), `scan/ScanPipelineTest.kt` (class `ScanPipelineStowTest`); `vm/ScanViewModelTest.kt` (new; the README's file structure lists it under task 9)

**Interfaces:**
- Consumes (the README's Shared interfaces and the shipped `07-scan-pipeline.md` and `08-resolve-sheet.md`, verbatim):
  - task 7, `job` and `tape`: `JobController { val ref: JobRef; suspend fun onResolution(r: Resolution): RowOutcome }`, `RowOutcome(status, effects, label, itemId, thumbUrl)`, `RefusalReason` (`Self`, `AlreadyThere`, `Cycle`, `Foreign(matches)`, `Viewer`, `TagTaken(holderId)`), `open class ControllerFactory(protected val items, protected val index, protected val active) { open fun from(ref: JobRef): JobController }`; `RowId`, `SessionId` with `SessionId.PENDING = SessionId(0)`, `RowStatus` (`Pending`, `Done`, `Failed(error, retryable)`, `Refused(reason)`, `Undoing`, `UndoFailed`, `Undone`), `RowEffect.Moved(itemId, fromParentId, toParentId) / Created(itemId) / Restored(itemId, parentAfterRestore)`, `JobRef.Stow(box)`, `TapeRow` (`id`, `session`, `tag`, `itemId`, `label`, `status`, `effects`), `Tape` (`rows` newest first, `currentSession`, `rowsOf`, `beginSession(): SessionId` — it counts up from 1, and its `withContext(dispatcher)` does not re-dispatch a caller already on `dispatcher` —, `begin`, `rename`).
  - task 7, `scan`: `BoxRef(id, name, path)`, `ScanState.Stowing(box, session, activeRow)`, `ScanState.Queued(tag, resume)`, `ScanState.Linking(itemId, activeRow)`, `ScanState.name`; `ScanInput.StowInto / Done / Back / SwitchInventory(inventoryId) / Rename(row, name) / Performed(row, outcome) / ContextChanged(context) / FieldSettled`; `ScanEffect.CancelAutoDismiss / BeginTapeSession(forState) / FetchPath(itemId) / SendCommand(command) / Arm`; `Transition(state, effects)`; `ScanMachine(clock)`, one private function per state, whose `stowInto`, `stowing()` and `endsResume` already carry every Stow row but `SessionStarted`, and whose `queued()` answers `FieldSettled` with `resume + [BeginRow(tag, null)]` — task 8 extracts those two lines into a private `release(state)` and calls them from its `Create` arm too — and drops the UI inputs it does not name: a `Rename` reduced while `Queued` is lost, task 8's `Create` arm performs the create and releases the scan together, and `Queued × Back` (as `Dismiss`) goes to `Idle`, dropping the queued scan and the Stow session both. `Done` is the exception task 7 answers for a `Stowing` resume: it releases the waiting scan and ends the session in the one transition, because the Tape rows' **Open** has to send a `Done` while a scan may be waiting (4.3) and the two are not ordered against each other. Step 1 greps for that arm and step 7 adds it if task 7 merged without it. That is what the panel is built around while a scan waits: **Done** and the banner's **Switch** are shown disabled, a rename is held until the field's release has put the machine back in `Stowing`, and the panel's `BackHandler` never sends `ScanInput.Back` — it discards the field's text instead (step 12); `ScanContext(host, itemOnTop, dirty, pickMoveOf, pickAttachTag)`, `ScanHost`; `ScanPipeline` — `state`, `status`, `navigation: SharedFlow<ScanEffect>`, `submit`, `retry`, `undo`, `input` — and inside it the private `enqueue(tag, ref, burst)`, which begins a row whenever `ref` is non-null (for `submit` and for `BeginRow` alike), `reduce(input)`, `run(effect)` with the arms `is ScanEffect.BeginTapeSession -> beginSession(effect.forState)` and `is ScanEffect.SendCommand -> sessionCommands.trySend(effect.command)`, `private fun beginSession(forState: ScanState)`, `private suspend fun rename(event: ScanEvent.Rename)` and `reset()`; `CHANNEL_CAPACITY = 16`, `DEDUPE_MS = 1500`.
  - task 7, `vm`, `di` and `ui`: `ScanViewModel(pipeline, tagScanner, codeScanner, tapeStore, tagIndex, active, items, clock, scope)` under `@Suppress("LongParameterList")` — the constructor keeps `private val pipeline`, `private val tagScanner` and `private val tagIndex`, because its public `scanner` / `index` are the `ScannerState` / `IndexState` flows — with `state` (the pipeline's own `StateFlow`), `stowRows` (the rows of `Tape.currentSession`), `stowCount`, `input`, `retryRow`, `undoRow` and `fun rename(id: RowId, name: String) = pipeline.input(ScanInput.Rename(id, name))`; `AppGraph.scanContext: MutableStateFlow<ScanContext>`, declared above `pipeline` and so initialised before the graph's one `ScanViewModel(pipeline, scanner, codeScanner, tape, index, activeInventory, items, clock, scope)` call; `@Composable fun ScanContextProvider(graph, nav)` in `TaldroApp.kt`, which writes the back-stack half of that context (`dirty = false` for each new top entry but `Item`, because the screen with unsaved input is no longer the visible one; `Item` is the one exception, since its unsaved edit lives in a retained `ItemViewModel` that reports the flag itself (task 11) — every surface of this task is a `Scan` entry, so the plain rule is what applies here) and forwards every change of it, from any writer, to the pipeline as `ContextChanged`; `@Composable fun QueuedChip(modifier: Modifier = Modifier)` ("1 scan waiting"), which tags itself `scan.queuedChip`; `@Composable fun ThumbBar(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit)`; `@Composable fun TapeRowView(row: TapeRow, position: Int, onUndo: (RowId) -> Unit, onRetry: (RowId) -> Unit, onOpen: (String) -> Unit, modifier: Modifier = Modifier)` (composes `tape.row.<n>`, `tape.row.status.<n>`, `tape.row.undo.<n>`, `tape.row.retry.<n>`, `tape.row.open.<n>`, and **not** `tape.row.rename.<n>`, which the panel adds); `@Composable fun ErrorBanner(error: TaldroError, tag: String, codeTag: String, modifier: Modifier = Modifier, retryTag: String? = null, onRetry: (() -> Unit)? = null)` (it renders `error.message`, and `error.code` on the `codeTag` node); `@Composable fun ScanScreen(vm: ScanViewModel, navigator: Navigator, debug: Boolean, notice: SessionNotice?, onDismissNotice: () -> Unit, modifier: Modifier = Modifier, onCamera: () -> Unit = {}, onBrowse: () -> Unit = {}, onSettings: () -> Unit = {}, onOpenItem: (String) -> Unit = {})`, a wrapper whose root `Box` carries `Tags.SCAN_ROOT` and whose only child is `ScanIdleContent(vm, navigator, debug, notice, onDismissNotice, onCamera, onBrowse, onSettings, onOpenItem)` — the idle body, which composes `Tags.SCAN_STATE` (debug builds only) and every idle control; `onOpenItem` is the Tape rows' **Open**, left at its `{}` default until task 11 gives `ItemRoute` a destination; `Tags.tapeRow(n)` … `Tags.tapeRowOpen(n)`; `TestGraph.pipeline`, `.tape` and `fun scanContext(ctx: ScanContext)`.
  - task 8: `MoveController`, `RestoreController`, `LinkTagController`, `CreateController`, `QuantityController`; `ControllerFactory.from` with its last arm `is JobRef.Stow -> error("StowController lands with task 9; nothing enters Stowing before it")`; the helpers in `job/ControllerFactory.kt` every controller shares — `internal fun TaldroError.isRetryable(): Boolean` (`Network`, `Timeout`, `Server`, `Overflow`) and `internal fun ActiveInventory.canWrite(): Boolean`; `@Composable fun HoldToConfirm(label: String, onConfirm: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true)`; `ControllerMatrixTest`'s `private val controllers: List<(TestGraph, Seeded) -> JobController>`; the `resolve.variant` and `resolve.stowInto` tags the flow taps; and the common back handler task 8 adds for the resolve sheet — the catalog alias `compose-ui-backhandler = { module = "org.jetbrains.compose.ui:ui-backhandler", version.ref = "compose-multiplatform" }`, `implementation(libs.compose.ui.backhandler)` in `commonMain.dependencies`, and `androidx.compose.ui.backhandler.BackHandler(enabled: Boolean = true, onBack: () -> Unit)` used under `@OptIn(ExperimentalComposeUiApi::class)`. Task 8 is the first task that needs it and owns both build-file lines; tasks 9, 11 and 12 consume them. The artifact is not optional: on Android `compose.ui` resolves to Google's `androidx.compose.ui:ui`, which carries no `backhandler` package, so without it `:shared:compileCommonMainKotlinMetadata` passes and `:shared:compileDebugKotlinAndroid` fails with *Unresolved reference 'backhandler'*; and Compose Multiplatform 1.9.0 marks `BackHandler` `@ExperimentalComposeUiApi`, so without the opt-in the metadata compile fails with *This API is experimental and is likely to change in the future.*
  - task 6: `ItemRepository.move / restore / create / patch / get` — `get(id): ApiResult<ItemDetail>`, the other four `ApiResult<ItemDto>` — and `fun ItemDetail.toItem(): ItemDto` in `com.taldro.app.repo` (a field-by-field copy; it takes no `Json`); `TagIndex.isDescendant(itemId, ofId) / byId(itemId) / lookup(tag)`, the last two answering an `IndexEntry` (`name`, `thumbUrl`); `ItemDto.thumbRef()`; `Resolution.Here(tag, item, inventory, elsewhere) / TrashedHere(tag, item, inventory) / Elsewhere(tag, match) / Several(tag, matches) / Unknown(tag) / Failed(tag, error, guess)`; `FakeTaldroServer` (`addUser`, `addInventory`, `addMember`, `addItem`, `item`, `requests`, `clearRequests`, `fail(method, pathPrefix, status, code, message = code, details = null, times = 1)`, `failNetwork`, and `gate(method, pathPrefix, exact = false): Gate`, whose `arrived` completes when the request reaches the fake and whose `release` lets it go; `Recorded.path` drops `/api/v1` and keeps its leading slash), `seedInventory` / `Seeded`, `TestGraph.items`, `.index` and `signedIn(user, inventoryId)`.
  - tasks 2 to 5: `ApiResult`, `TaldroError` (`code`, `message`, `Validation`, `TagTaken(tag, itemId, …)`, `Cycle`, `NotTrashed`, `Timeout`, `Server`, `Network`, `Overflow`); `ActiveInventory.current`; `SessionCommand.SwitchInventory(inventoryId, resubmit: ScannedTag?)`; `ScannedTag(value, source, at)`, `ScanSource`; `Navigator`, `SessionNotice`; `TagHygiene.MAX_LENGTH`, `ScannerState`, `Feedback`; `TestGraph(scheduler, forceNoIndex)` with `server`, `clock`, `active`, `graph`, `scanner`, `haptics` — `forceNoIndex` defaults to `true`, so a test that reads the index (`StowControllerTest`, `ScanViewModelTest`) passes `forceNoIndex = false`; `FakeTagScanner` (`state`, `armCalls`), `FakeHaptics` (`playedFeedback()`, `clear()`), `FakeClock`; the generated models `ItemDto` (`id`, `name`, `parentId`, `tags`, `deletedAt`), `ItemDetail` (`ItemDto`'s fields flattened plus `path`, what `ItemRepository.get` answers), `CreateItem(name, parentId, tags)` for `create` and `UpdateItem(name)` for `patch` — there is no `ItemWrite` —, `InventorySummary`, `LookupMatch(inventory, item)` in `com.taldro.app.api.generated.models`; and task 3's `seed.sh`, which writes the flow's variables into `env.pass1` and `env.pass2` — `E2E_TAG_OTHER` into both, since user a stays a member of the pass-1 `-other` inventory.
- **Generated model names are pinned, not guessed.** The README's Global Constraints now fix them from the API plan's handlers: `ItemDto` (list / lookup / write responses), `ItemDetail` (`ItemDto` + `path`, the separate schema `GET …/items/{id}` answers), `ItemsPage`, `CreateItem` (POST body), `UpdateItem` (PATCH body), `PathEntry`, `InventorySummary`, `MemberDto`, `InviteDto`, `InvitePreview`, `LookupMatch`, `LookupResponse`, `TrashEntry`, `UserDto`, `TokenDto`, `AuthResponse`, `RegisterResponse`, `ErrorBody`; apis `AuthApi`, `AccountApi`, `InventoriesApi`, `MembersApi`, `InvitesApi`, `ItemsApi`, `TrashApi`, `LookupApi`; models in `com.taldro.app.api.generated.models`. Every Kotlin block below is written with these names; where a value came from `ItemRepository.get` it is an `ItemDetail` — read `detail.path` off it, and `detail.toItem()` wherever an `ItemDto` is wanted (task 6). Step 1 greps the committed client and the PR records any name that still differs.

- Produces: `class StowController(val box: BoxRef, items: ItemRepository, index: TagIndex, active: ActiveInventory) : JobController` with `ref = JobRef.Stow(box)` and `onResolution` implementing the eleven rows of spec 5.7 (whether a failure is retryable is task 8's `isRetryable()`; this task adds no second predicate); `ControllerFactory.from(JobRef.Stow(box))` → `StowController`; `ScanInput.SessionStarted(val session: SessionId)` and its one reducer row, `Stowing(session = PENDING) × SessionStarted(s) → Stowing(session = s)`, which every other state ignores; the `Done` arm of `queued()` — `Queued(tag, resume = Stowing) × Done → Idle` carrying `BeginRow(tag, null)`, so leaving Stow while a scan waits ends the session and lets that scan resolve into what is left of the app rather than dropping it (4.3, the Tape rows' **Open**) — **only if task 7 merged without it**, which step 1 greps for; in `ScanPipeline`, `BeginTapeSession` performed inline — `reduce(ScanInput.SessionStarted(tape.beginSession()))` in the reduction's own `stateDispatcher` slice, in place of task 7's launched `beginSession(forState)` —, the private `rowScans: MutableMap<RowId, ScannedTag>` written where `enqueue` begins a row and cleared by `reset()`, the `SendCommand` fill of `SessionCommand.SwitchInventory.resubmit` with `rowScans[row]` of the newest `Refused(Foreign)` row of the current session whose matches name that inventory, and `val rowErrors: SharedFlow<RowError>` with `data class RowError(val row: RowId, val error: TaldroError)`, emitted by task 7's `rename(event)` when the server refuses a rename; `@Composable fun StowPanel(state: ScanState.Stowing, rows: List<TapeRow>, count: Int, queued: Boolean, renameError: TaldroError?, holderName: (String) -> String?, onDone: () -> Unit, onUndo: (RowId) -> Unit, onRetry: (RowId) -> Unit, onOpen: (String) -> Unit, onRename: (RowId, String) -> Unit, onSwitch: (String) -> Unit, onDirtyChanged: (Boolean) -> Unit, modifier: Modifier = Modifier)` and the Stow branch of `ScanScreen`, which composes the panel at one call site for `Stowing` and for `Queued(resume = Stowing)` — the latter with task 7's `QueuedChip` ("1 scan waiting") and `queued = true` — so a scan waiting behind the rename field is visible and the field's save or clear releases it (5.9); while it waits, **Done** and the banner's **Switch** are shown disabled — the reducer drops a `SwitchInventory` while `Queued`, and an exit tapped with a scan waiting would push that scan into a sheet on its way out — and the chip is what says why, while the rename field stays editable, because settling it is what lets the scan through; the panel's own `BackHandler` (spec 4.3, "Stow → Done → Idle"): with nothing queued, Back is **Done** — the session ends and the state returns to `Idle` — and with a scan queued it discards the rename field's unsaved text, which settles the field and releases the scan into `Stowing`, rather than dropping the scan and the session both; `ScanViewModel.switchInventory(inventoryId: String)`, `holderName(itemId: String): String?`, `val renameError: StateFlow<TaldroError?>`, task 7's `rename(id, name)` changed to trim the name and clear `renameError`, a trailing constructor parameter `scanContext: MutableStateFlow<ScanContext>` (the graph passes `AppGraph.scanContext`) and `fun setDirty(dirty: Boolean)`, which writes the dirty half of that context itself and, when clean, then sends `FieldSettled` — the README's one rule for reporting `ScanContext.dirty`, the one `ItemViewModel` follows (task 11), and what the panel's `onDirtyChanged` is wired to; task 7's `ScanContextProvider` forwards the write as `ContextChanged`, as it does every change of the context; `Tags.STOW_HEADER`, `STOW_BOX_NAME`, `STOW_BOX_PATH`, `STOW_COUNT`, `STOW_DONE`, `STOW_BANNER`, `STOW_BANNER_CODE`, `STOW_BANNER_SWITCH` (appended to `Tags.all`), `Tags.tapeRowRename(n: Int)`; flow `08-rapid-add.yaml`.

- [ ] **Step 1: Worktree, SDK pointer, and the symbols this task builds on**

Tasks 7 and 8 must be on `main`: the machine, the pipeline, the Tape, `ScanViewModel`, `AppGraph.scanContext`, the idle `ScanScreen`, `ThumbBar`, `TapeRowView`, `ErrorBanner`, `QueuedChip`, the one-shot controllers with their shared helpers, and `HoldToConfirm` are consumed here with the signatures the Interfaces block gives. The `grep`s below are the check; if a file is missing, stop: this task cannot start.

As of the newest `main` (app tasks 1-7 merged, `5ad4a88` the last app commit), task 7 is on `main` and **task 8 is not**: `job/` holds only `ControllerFactory.kt`, `JobController.kt`, `JobKind.kt`, `RefusalReason.kt` and `RowOutcome.kt`, every arm of `ControllerFactory.from` is still `unbuilt(ref)`, and `ui/components/HoldToConfirm.kt`, `ui/screens/ResolveSheet.kt` and the two `backhandler` build-file lines do not exist. So step 1's checks are expected to fail today and this task blocks on task 8's PR — including `app/e2e/flows/08-rapid-add.yaml`, which taps `resolve.variant` and `resolve.stowInto`, tags task 8 adds to `Tags`. Start once task 8 has merged, then run the `grep`s as written.

`app/local.properties` is per machine and gitignored (`.gitignore` line 11), so a newly added worktree has none, and `ANDROID_HOME` is exported by no shell profile on this machine — write the pointer before the first Gradle run or every one of them fails with `SDK location not found` instead of the failure the TDD checkpoints expect. `mise run app:*` carries `ANDROID_HOME` from `.mise.toml [env]` (task 1), a bare `./gradlew` does not.

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/app-09-stow -b app-09-stow origin/main
cd .claude/worktrees/app-09-stow
printf 'sdk.dir=%s\n' "${ANDROID_HOME:-$HOME/Android/Sdk}" > app/local.properties
cat app/local.properties && git check-ignore -v app/local.properties
ls app/shared/src/commonMain/kotlin/com/taldro/app/job/
grep -rn "fun ThumbBar\|fun TapeRowView\|fun HoldToConfirm\|fun ErrorBanner\|fun QueuedChip\|fun ScanIdleContent\|fun ScanScreen" \
  -A 11 app/shared/src/commonMain/kotlin/com/taldro/app/ui/components \
  app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ScanScreen.kt
grep -n -B 1 "class ScanViewModel" -A 12 app/shared/src/commonMain/kotlin/com/taldro/app/vm/ScanViewModel.kt
grep -n "val scanContext: MutableStateFlow<ScanContext>\|ScanViewModel(pipeline" \
  app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt
grep -n "is JobRef.Stow ->\|fun TaldroError.isRetryable\|fun ActiveInventory.canWrite" \
  app/shared/src/commonMain/kotlin/com/taldro/app/job/ControllerFactory.kt
grep -n "fun ItemDetail.toItem" app/shared/src/commonMain/kotlin/com/taldro/app/repo/ItemRepository.kt
grep -n "fun stowInto\|fun stowing\|fun queued\|fun endsResume\|fun release\|ScanInput.Done ->" app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanMachine.kt
grep -n "val stowRows\|val stowCount\|fun rename\|fun setDirty" app/shared/src/commonMain/kotlin/com/taldro/app/vm/ScanViewModel.kt
grep -n "fun enqueue\|lastAccepted = null\|suspend fun rename\|BeginTapeSession ->\|SendCommand ->\|fun beginSession" \
  app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanPipeline.kt
grep -n "BeginRow ->\|Arm ->\|fun feedbackFor" app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanPipeline.kt
grep -n "compose-ui-backhandler" app/gradle/libs.versions.toml
grep -n "libs.compose.ui.backhandler" app/shared/build.gradle.kts
grep -rn "backhandler.BackHandler" app/shared/src/commonMain/kotlin/com/taldro/app/ui
```

Expected: `sdk.dir=/home/schaurian/Android/Sdk`, then `.gitignore:11:/app/local.properties	app/local.properties`; then `ControllerFactory.kt CreateController.kt JobController.kt JobKind.kt LinkTagController.kt MoveController.kt QuantityController.kt RefusalReason.kt RestoreController.kt RowOutcome.kt` — no `StowController.kt` yet; then the composables with their parameter lists as the Interfaces block gives them (both `HoldToConfirm` forms, `ErrorBanner(error: TaldroError, tag: String, codeTag: String, …)`, `QueuedChip(modifier: Modifier = Modifier)`, the ten-parameter `ScanScreen` and the nine-parameter `ScanIdleContent`); `@Suppress("LongParameterList")` and the `ScanViewModel` constructor with `private val tagScanner` and `private val tagIndex`, ending at `private val scope: CoroutineScope`; `val scanContext: MutableStateFlow<ScanContext> = MutableStateFlow(ScanContext.INITIAL)` and the nine-argument `ScanViewModel(pipeline, scanner, codeScanner, tape, index, activeInventory, items, clock, scope)` in `AppGraph.kt` — the one line of that file step 11 edits; the `is JobRef.Stow -> error(…)` arm, `isRetryable` and `canWrite`; `fun ItemDetail.toItem(): ItemDto`; task 7's `stowInto`, `stowing`, `queued` and `endsResume` in `ScanMachine.kt`, with one `ScanInput.Done ->` inside `queued()` (task 7's arm: a `Done` over a `Stowing` resume releases the waiting scan and ends the session — `stowing()`'s own row reads `ScanInput.Done, ScanInput.Back ->` and does not match) and, from task 8, `private fun release`; and `stowRows`, `stowCount` and `rename` in `ScanViewModel.kt`, with no `setDirty` yet; in `ScanPipeline.kt`, `private suspend fun enqueue`, the `lastAccepted = null` line of `reset()`, `private suspend fun rename`, the `BeginTapeSession` and `SendCommand` arms of `run` and `private fun beginSession` — the six places step 9 edits — and then the `BeginRow` and `Arm` arms and `feedbackFor`, which it leaves alone; and finally task 8's back-handler lines — `compose-ui-backhandler = { module = "org.jetbrains.compose.ui:ui-backhandler", version.ref = "compose-multiplatform" }` in the catalog, `implementation(libs.compose.ui.backhandler)` in `commonMain.dependencies`, and one `androidx.compose.ui.backhandler.BackHandler` on the resolve sheet. A difference from the Interfaces block is a line the later steps must follow; a line that is missing means task 7 or 8 is not on `main` in the shape this task is written against, so stop and reconcile before writing one.

One exception is the pair of build-file lines, which the Stow panel's own `BackHandler` needs (step 12) and which cost nothing to re-add: if either of the two `backhandler` greps prints nothing, task 8 merged without it, so add exactly the missing line — the catalog alias above under `[libraries]`, the `implementation(libs.compose.ui.backhandler)` inside `commonMain.dependencies` — as this task's first commit (`build(app): common back handler for the Stow panel`), and say so in the PR. Confirm it before going on:

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow/app
./gradlew --no-daemon :shared:dependencies --configuration debugRuntimeClasspath | grep backhandler
```

Expected: `org.jetbrains.compose.ui:ui-backhandler:1.9.0` with `ui-backhandler-android-debug:1.9.0` resolved under it. Nothing printed means the dependency is not on the Android classpath and step 12 would fail with *Unresolved reference 'backhandler'*. A shell block's `export` does not survive into the next block of this file; later blocks that address an SDK binary re-read the one line with `ANDROID_HOME="$(sed -n 's/^sdk\.dir=//p' app/local.properties)"`.

The other exception is a missing `ScanInput.Done ->` inside `queued()`: the Tape rows' **Open** sends one while a scan may be waiting (step 12), so if that grep printed nothing, step 7 adds the arm instead of this task stopping.

- [ ] **Step 2: Failing test — the eleven rows of 5.7**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/job/StowControllerTest.kt`. Every case runs the real `ItemRepository` and `TagIndex` over `FakeTaldroServer`; the fixture is the e2e shelf of spec 9.5 (`seedInventory`: box A at the root, box B inside A, "e2e in B" inside B, items A and D at the root, C inside A, one trashed item). Resolutions are built by hand, exactly as `ScanResolver` would hand them to the controller.

```kotlin
package com.taldro.app.job

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.LookupMatch
import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.net.TaldroError
import com.taldro.app.scan.BoxRef
import com.taldro.app.scan.Resolution
import com.taldro.app.tape.RowEffect
import com.taldro.app.tape.RowStatus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Spec 5.7, StowController: one test per row of the table, plus the transport and half-way cases the rows imply. */
class StowControllerTest {
    private class Ctx(val g: TestGraph, val s: Seeded, val owner: FakeTaldroServer.FakeUser) {
        val inventory get() = g.active.current.value!!
        fun here(item: ItemDto) = Resolution.Here(item.tags.first(), item, inventory, elsewhere = emptyList())
        fun trashedHere(item: ItemDto) = Resolution.TrashedHere(item.tags.first(), item, inventory)
        fun box(item: ItemDto) = BoxRef(item.id, item.name, path = emptyList())
        fun controller(box: ItemDto) = StowController(box(box), g.items, g.index, g.active)
        fun requests(method: String) = g.server.requests.filter { it.method == method }
    }

    private suspend fun TestScope.ctx(forceNoIndex: Boolean = false): Ctx {
        val g = TestGraph(scheduler = testScheduler, forceNoIndex = forceNoIndex)
        val owner = g.server.addUser("owner@example.com")
        val s = g.server.seedInventory(owner)
        g.signedIn(owner, s.inventory.id)
        g.server.clearRequests()
        return Ctx(g, s, owner)
    }

    // Row 4: Here → PATCH parent_id → Done [Moved]
    @Test
    fun hereMovesTheItemIntoTheBox() = runTest {
        val c = ctx()
        val out = c.controller(c.s.boxA).onResolution(c.here(c.s.itemA))
        assertEquals(RowStatus.Done, out.status)
        assertEquals(listOf(RowEffect.Moved(c.s.itemA.id, fromParentId = null, toParentId = c.s.boxA.id)), out.effects)
        assertEquals(c.s.itemA.name, out.label)
        assertEquals(c.s.itemA.id, out.itemId)
        val patch = c.requests("PATCH").single()
        assertTrue(patch.path.endsWith("/items/${c.s.itemA.id}"), patch.path)
        assertEquals(c.s.boxA.id, patch.body!!.jsonObject["parent_id"]!!.jsonPrimitive.content)
        assertEquals(setOf("parent_id"), patch.body!!.jsonObject.keys)
        assertEquals(c.s.boxA.id, c.g.server.item(c.s.inventory.id, c.s.itemA.id)!!.parentId)
    }

    // Row 1: Here, item.id == box.id → Refused(Self), no call
    @Test
    fun scanningTheBoxItselfIsRefusedSelf() = runTest {
        val c = ctx()
        val out = c.controller(c.s.boxA).onResolution(c.here(c.s.boxA))
        assertEquals(RowStatus.Refused(RefusalReason.Self), out.status)
        assertTrue(out.effects.isEmpty())
        assertEquals(c.s.boxA.name, out.label)
        assertTrue(c.g.server.requests.isEmpty(), "no request for a local refusal")
    }

    // Row 2: Here, item.parent_id == box.id → Refused(AlreadyThere), no call
    @Test
    fun anItemAlreadyInTheBoxIsRefusedAlreadyThere() = runTest {
        val c = ctx()
        val out = c.controller(c.s.boxA).onResolution(c.here(c.s.itemC))
        assertEquals(RowStatus.Refused(RefusalReason.AlreadyThere), out.status)
        assertTrue(c.g.server.requests.isEmpty())
    }

    // Row 3: Here, index.isDescendant(box.id, ofId = item.id) → Refused(Cycle), no call
    @Test
    fun aBoxInsideTheScannedItemIsRefusedCycleFromTheIndex() = runTest {
        val c = ctx()
        val out = c.controller(c.s.boxB).onResolution(c.here(c.s.boxA))
        assertEquals(RowStatus.Refused(RefusalReason.Cycle), out.status)
        assertTrue(c.g.server.requests.isEmpty(), "the index guard saves the round trip")
    }

    // Row 5: Here, server 409 cycle → Refused(Cycle)
    @Test
    fun aServerCycleIsRefusedCycle() = runTest {
        val c = ctx(forceNoIndex = true)
        val out = c.controller(c.s.boxB).onResolution(c.here(c.s.boxA))
        assertEquals(RowStatus.Refused(RefusalReason.Cycle), out.status)
        assertTrue(out.effects.isEmpty())
        assertEquals(1, c.requests("PATCH").size, "the disabled index cannot guard; the server answers 409 cycle")
    }

    // Row 6: TrashedHere → POST restore, then PATCH parent_id → Done [Restored, Moved]
    @Test
    fun trashedHereRestoresThenMoves() = runTest {
        val c = ctx()
        val trashed = c.s.trashed
        val out = c.controller(c.s.boxA).onResolution(c.trashedHere(trashed))
        assertEquals(RowStatus.Done, out.status)
        assertEquals(
            listOf(
                RowEffect.Restored(trashed.id, parentAfterRestore = null),
                RowEffect.Moved(trashed.id, fromParentId = null, toParentId = c.s.boxA.id),
            ),
            out.effects,
        )
        val calls = c.g.server.requests.map { it.method to it.path.substringAfterLast("/items/") }
        assertEquals(listOf("POST" to "${trashed.id}/restore", "PATCH" to trashed.id), calls)
        val live = c.g.server.item(c.s.inventory.id, trashed.id)!!
        assertNull(live.deletedAt)
        assertEquals(c.s.boxA.id, live.parentId)
    }

    // Row 7: Elsewhere, Several → Refused(Foreign(matches)), no call
    @Test
    fun elsewhereAndSeveralAreRefusedForeign() = runTest {
        val c = ctx()
        val other = c.g.server.addInventory("other", c.owner)
        val otherItem = c.g.server.addItem(other.id, "e2e other", tags = listOf("e2e-item-other"))
        val match = LookupMatch(inventory = other, item = otherItem)
        val controller = c.controller(c.s.boxA)

        val one = controller.onResolution(Resolution.Elsewhere("e2e-item-other", match))
        assertEquals(RowStatus.Refused(RefusalReason.Foreign(listOf(match))), one.status)
        assertNull(one.itemId)

        val several = controller.onResolution(Resolution.Several("e2e-item-other", listOf(match, match)))
        assertEquals(RowStatus.Refused(RefusalReason.Foreign(listOf(match, match))), several.status)
        assertTrue(c.g.server.requests.isEmpty())
    }

    // Row 8: Unknown → POST {"name": "Untitled", "parent_id": box, "tags": [tag]} → Done [Created]
    @Test
    fun unknownQuickCreatesUntitledInTheBox() = runTest {
        val c = ctx()
        val out = c.controller(c.s.boxA).onResolution(Resolution.Unknown("e2e-new-1"))
        assertEquals(RowStatus.Done, out.status)
        val created = assertIs<RowEffect.Created>(out.effects.single())
        assertEquals("Untitled", out.label)
        assertEquals(created.itemId, out.itemId)
        val post = c.requests("POST").single()
        val body = post.body!!.jsonObject
        assertEquals("Untitled", body["name"]!!.jsonPrimitive.content)
        assertEquals(c.s.boxA.id, body["parent_id"]!!.jsonPrimitive.content)
        assertEquals(listOf("e2e-new-1"), body["tags"]!!.jsonArray.map { it.jsonPrimitive.content })
        val item = c.g.server.item(c.s.inventory.id, created.itemId)!!
        assertEquals(c.s.boxA.id, item.parentId)
        assertEquals(listOf("e2e-new-1"), item.tags)
    }

    // Row 9: Unknown, server 409 tag_taken → Refused(TagTaken(details.item_id)) with Open (itemId set)
    @Test
    fun unknownWhoseTagIsTakenIsRefusedTagTakenWithTheHolder() = runTest {
        val c = ctx()
        val takenTag = c.s.itemA.tags.first()
        val out = c.controller(c.s.boxA).onResolution(Resolution.Unknown(takenTag))
        assertEquals(RowStatus.Refused(RefusalReason.TagTaken(c.s.itemA.id)), out.status)
        assertEquals(c.s.itemA.id, out.itemId, "Open on a TagTaken row opens the holder")
        assertEquals(c.s.itemA.name, out.label, "the holder's name comes from the index")
        assertEquals(1, c.requests("POST").size)
    }

    // Row 10: Failed → Failed(error, retryable = true)
    @Test
    fun failedResolutionIsARetryableFailedRow() = runTest {
        val c = ctx()
        val error = TaldroError.Timeout(status = null, message = "timed out", requestId = null)
        val out = c.controller(c.s.boxA).onResolution(Resolution.Failed("t-x", error, guess = null))
        assertEquals(RowStatus.Failed(error, retryable = true), out.status)
        assertEquals("t-x", out.label)
        assertTrue(c.g.server.requests.isEmpty())
    }

    // Row 11: any, role viewer → Refused(Viewer), no call
    @Test
    fun viewerIsRefusedWithoutACall() = runTest {
        val c = ctx()
        val viewer = c.g.server.addUser("viewer@example.com")
        c.g.server.addMember(c.s.inventory.id, viewer, "viewer")
        c.g.signedIn(viewer, c.s.inventory.id)
        c.g.server.clearRequests()
        val controller = c.controller(c.s.boxA)
        for (r in listOf(c.here(c.s.itemA), c.trashedHere(c.s.trashed), Resolution.Unknown("t-viewer"))) {
            assertEquals(RowStatus.Refused(RefusalReason.Viewer), controller.onResolution(r).status, r.toString())
        }
        assertTrue(c.g.server.requests.isEmpty())
    }

    // Transport failure on the move: Failed(retryable = true), the item name kept as label
    @Test
    fun aTransportFailureOnTheMoveIsRetryable() = runTest {
        val c = ctx()
        c.g.server.failNetwork("PATCH", "/inventories/${c.s.inventory.id}/items/")
        val out = c.controller(c.s.boxA).onResolution(c.here(c.s.itemA))
        val failed = assertIs<RowStatus.Failed>(out.status)
        assertIs<TaldroError.Network>(failed.error)
        assertTrue(failed.retryable)
        assertTrue(out.effects.isEmpty())
        assertEquals(c.s.itemA.name, out.label)
        assertEquals(c.s.itemA.id, out.itemId)
    }

    // A 422 is not retryable: Retry would repeat the same refused body
    @Test
    fun aValidationFailureIsNotRetryable() = runTest {
        val c = ctx()
        c.g.server.fail("PATCH", "/inventories/${c.s.inventory.id}/items/", 422, "validation_failed")
        val failed = assertIs<RowStatus.Failed>(c.controller(c.s.boxA).onResolution(c.here(c.s.itemA)).status)
        assertIs<TaldroError.Validation>(failed.error)
        assertTrue(!failed.retryable)
    }

    // Restore succeeded, move failed: the Restored effect is recorded so the row is honest about the server state
    @Test
    fun aFailedMoveAfterARestoreKeepsTheRestoredEffect() = runTest {
        val c = ctx()
        c.g.server.fail("PATCH", "/inventories/${c.s.inventory.id}/items/", 503, "unavailable")
        val out = c.controller(c.s.boxA).onResolution(c.trashedHere(c.s.trashed))
        val failed = assertIs<RowStatus.Failed>(out.status)
        assertTrue(failed.retryable)
        assertEquals(listOf(RowEffect.Restored(c.s.trashed.id, parentAfterRestore = null)), out.effects)
        assertNull(c.g.server.item(c.s.inventory.id, c.s.trashed.id)!!.deletedAt, "the restore stood")
    }

    // 409 not_trashed on the restore: someone restored it first; the item is live, so it is moved like a Here
    @Test
    fun notTrashedOnRestoreFallsThroughToTheMove() = runTest {
        val c = ctx()
        c.g.server.fail("POST", "/inventories/${c.s.inventory.id}/items/${c.s.itemD.id}/restore", 409, "not_trashed")
        val out = c.controller(c.s.boxA).onResolution(c.trashedHere(c.s.itemD))
        assertEquals(RowStatus.Done, out.status)
        assertEquals(listOf(RowEffect.Moved(c.s.itemD.id, fromParentId = null, toParentId = c.s.boxA.id)), out.effects)
        // A 409 on a write asks the index for a rebuild (6.4), whose listing GETs may land in between: pin the calls
        // on this item, in order.
        val onItem = c.g.server.requests.filter { it.path.contains("/items/${c.s.itemD.id}") }
        assertEquals(listOf("POST", "GET", "PATCH"), onItem.map { it.method })
    }

    // The matrix: every Resolution variant yields a defined outcome, never an exception
    @Test
    fun everyResolutionHasADefinedOutcome() = runTest {
        val c = ctx()
        val other = c.g.server.addInventory("other", c.owner)
        val match = LookupMatch(inventory = other, item = c.g.server.addItem(other.id, "x", tags = listOf("t-o")))
        val error = TaldroError.Server(status = 500, message = "internal", requestId = "r1")
        val all = listOf(
            c.here(c.s.itemA),
            c.trashedHere(c.s.trashed),
            Resolution.Elsewhere("t-o", match),
            Resolution.Several("t-o", listOf(match, match)),
            Resolution.Unknown("t-matrix"),
            Resolution.Failed("t-f", error, guess = null),
        )
        val controller = c.controller(c.s.boxA)
        for (r in all) {
            val out = controller.onResolution(r)
            assertNotEquals(RowStatus.Pending, out.status, r::class.simpleName)
            assertNotEquals(RowStatus.Undoing, out.status, r::class.simpleName)
            assertNotEquals(RowStatus.Undone, out.status, r::class.simpleName)
            assertTrue(out.label.isNotBlank(), r::class.simpleName)
        }
    }

    @Test
    fun refIsStowOfTheBox() = runTest {
        val c = ctx()
        assertEquals(com.taldro.app.tape.JobRef.Stow(c.box(c.s.boxA)), c.controller(c.s.boxA).ref)
    }
}
```

Append the Stow entry to task 8's `private val controllers: List<(TestGraph, Seeded) -> JobController>` in `app/shared/src/commonTest/kotlin/com/taldro/app/job/ControllerMatrixTest.kt`, as the list's seventh element, and add `import com.taldro.app.scan.BoxRef`, which that file does not carry yet:

```kotlin
            // task 9: Stow joins the matrix
            { g, s -> StowController(BoxRef(s.boxA.id, s.boxA.name, emptyList()), g.items, g.index, g.active) },
```

- [ ] **Step 3: Run to verify failure**

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow/app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.job.StowControllerTest'
```

Expected: `BUILD FAILED` on `:shared:compileDebugUnitTestKotlinAndroid` with `e: … StowControllerTest.kt:… Unresolved reference 'StowController'` (and the same in `ControllerMatrixTest.kt`). If it instead stops during configuration with `SDK location not found. Define a valid SDK location with an ANDROID_HOME environment variable or by setting the sdk.dir path in your project's local.properties file`, step 1's `app/local.properties` was not written into this worktree — write it and run again; that message is not the failure this checkpoint is looking for.

- [ ] **Step 4: `StowController` and the factory arm**

`SessionId.PENDING` — the sentinel a `Stowing` state carries between entering the state and the `SessionStarted`
that follows it in the same dispatcher slice (steps 7 and 9) — is **task 7's**, declared in
`app/shared/src/commonMain/kotlin/com/taldro/app/tape/TapeRow.kt` as `val PENDING = SessionId(0)`; `Tape.beginSession()`
counts up from 1 and never returns it, so no row begun inside a session can carry it. Do not
re-declare it and do not change its value — an earlier draft of this file wrote `SessionId(-1)`, a second
declaration of the same constant with a different value. Confirm it instead:

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow/app
grep -n 'val PENDING' shared/src/commonMain/kotlin/com/taldro/app/tape/TapeRow.kt
grep -n 'data class Rename' shared/src/commonMain/kotlin/com/taldro/app/scan/ScanEffect.kt
grep -n 'items: ItemRepository' shared/src/commonMain/kotlin/com/taldro/app/scan/ScanPipeline.kt
```

Expected: `val PENDING = SessionId(0)`, `data class Rename(val row: RowId, val name: String) : ScanEffect` and
the `items: ItemRepository` constructor parameter — all three task 7's. A miss on any of them means task 7 is
not on `main` in the shape this task is written against; stop and reconcile before writing a line.

Create `app/shared/src/commonMain/kotlin/com/taldro/app/job/StowController.kt`. The table of 5.7 is the whole class; the three derived cases the test file pins (`not_trashed` falling through to the move, a failed move keeping the `Restored` effect, a 422 that Retry cannot fix) are written into its documentation so the contract lives with the code:

```kotlin
package com.taldro.app.job

import com.taldro.app.api.generated.models.CreateItem
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.images.thumbRef
import com.taldro.app.index.TagIndex
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.ItemRepository
import com.taldro.app.repo.toItem
import com.taldro.app.scan.BoxRef
import com.taldro.app.scan.Resolution
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowEffect
import com.taldro.app.tape.RowStatus

/**
 * Spec 5.7, the `StowController(box)` table. One instance per Stow session, one `onResolution` per accepted
 * scan, exactly one call sequence per invocation, never throws — an error inside a batch becomes a row.
 *
 * Beyond the eleven rows, three answers the table does not name and this controller fixes:
 *  - 409 `not_trashed` on the restore (someone restored it first): `GET` the live item and stow it like a
 *    `Here`, so the row ends `Done` with a single `Moved` effect and the batch is not interrupted.
 *  - the restore succeeded and the move failed: the row is `Failed` and **keeps** the `Restored` effect, so
 *    Undo reverses what really happened and the row is honest about the server state (5.6).
 *  - a 422 on either call is `retryable = false`: Retry would repeat the same body (as `CreateController`).
 *    Whether a failure is retryable is task 8's `isRetryable()`, shared by every controller in this package.
 */
class StowController(
    val box: BoxRef,
    private val items: ItemRepository,
    private val index: TagIndex,
    private val active: ActiveInventory,
) : JobController {

    override val ref: JobRef = JobRef.Stow(box)

    override suspend fun onResolution(r: Resolution): RowOutcome {
        // Row 11. Stow cannot be entered as a viewer, so reaching this is a bug signal (6.7), never a call.
        if (!active.canWrite()) return refused(RefusalReason.Viewer, r)
        return when (r) {
            is Resolution.Here -> stow(r.item)
            is Resolution.TrashedHere -> restoreThenStow(r.item)
            is Resolution.Elsewhere -> refused(RefusalReason.Foreign(listOf(r.match)), r)
            is Resolution.Several -> refused(RefusalReason.Foreign(r.matches), r)
            is Resolution.Unknown -> quickCreate(r.tag)
            // Row 10: the lookup itself failed, so nothing was attempted and Retry re-resolves the tag.
            is Resolution.Failed -> RowOutcome(
                status = RowStatus.Failed(r.error, retryable = true),
                effects = emptyList(),
                label = r.guess?.name ?: r.tag,
                itemId = r.guess?.itemId,
                thumbUrl = r.guess?.thumbUrl,
            )
        }
    }

    /** Rows 1-5. */
    private suspend fun stow(item: ItemDto): RowOutcome {
        localRefusal(item)?.let { return refused(it, item) }
        return when (val res = items.move(item.id, box.id)) {
            is ApiResult.Ok -> RowOutcome(
                status = RowStatus.Done,
                effects = listOf(RowEffect.Moved(item.id, fromParentId = item.parentId, toParentId = box.id)),
                label = res.value.name,
                itemId = item.id,
                thumbUrl = res.value.thumbRef()?.path,
            )
            is ApiResult.Err -> when (res.error) {
                is TaldroError.Cycle -> refused(RefusalReason.Cycle, item)      // row 5, the server's answer
                else -> failed(res.error, item, emptyList())
            }
        }
    }

    /** Rows 1, 2 and 3: the guards that save the round trip, in the order of the table. */
    private fun localRefusal(item: ItemDto): RefusalReason? = when {
        item.id == box.id -> RefusalReason.Self
        item.parentId == box.id -> RefusalReason.AlreadyThere
        index.isDescendant(box.id, ofId = item.id) -> RefusalReason.Cycle
        else -> null
    }

    /** Row 6 and the two half-way answers. `Moved.fromParentId` is the parent the restore returned (11.1). */
    private suspend fun restoreThenStow(item: ItemDto): RowOutcome {
        val restored: ItemDto = when (val res = items.restore(item.id)) {
            is ApiResult.Ok -> res.value
            is ApiResult.Err -> when (res.error) {
                // `get` answers an `ItemDetail`; `toItem()` (task 6) copies it into the `ItemDto` `stow` takes.
                is TaldroError.NotTrashed -> return when (val live = items.get(item.id)) {
                    is ApiResult.Ok -> stow(live.value.toItem())
                    is ApiResult.Err -> failed(live.error, item, emptyList())
                }
                else -> return failed(res.error, item, emptyList())
            }
        }
        val restoredEffect = RowEffect.Restored(item.id, parentAfterRestore = restored.parentId)
        localRefusal(restored)?.let { reason ->
            // The restore re-parented it into the box already (API section 9): nothing left to move.
            val status = if (reason == RefusalReason.AlreadyThere) RowStatus.Done else RowStatus.Refused(reason)
            return RowOutcome(status, listOf(restoredEffect), restored.name, item.id, restored.thumbRef()?.path)
        }
        return when (val res = items.move(item.id, box.id)) {
            is ApiResult.Ok -> RowOutcome(
                status = RowStatus.Done,
                effects = listOf(restoredEffect, RowEffect.Moved(item.id, restored.parentId, box.id)),
                label = res.value.name,
                itemId = item.id,
                thumbUrl = res.value.thumbRef()?.path,
            )
            is ApiResult.Err -> when (res.error) {
                is TaldroError.Cycle -> RowOutcome(
                    status = RowStatus.Refused(RefusalReason.Cycle),
                    effects = listOf(restoredEffect),
                    label = restored.name,
                    itemId = item.id,
                    thumbUrl = null,
                )
                else -> failed(res.error, item, listOf(restoredEffect))
            }
        }
    }

    /** Rows 8 and 9. The label stays "Untitled": the row's rename field is what names it (4.3, 11.1). */
    private suspend fun quickCreate(tag: String): RowOutcome {
        val body = CreateItem(name = UNTITLED, parentId = box.id, tags = listOf(tag))
        return when (val res = items.create(body)) {
            is ApiResult.Ok -> RowOutcome(
                status = RowStatus.Done,
                effects = listOf(RowEffect.Created(res.value.id)),
                label = res.value.name,
                itemId = res.value.id,
                thumbUrl = res.value.thumbRef()?.path,
            )
            is ApiResult.Err -> when (val e = res.error) {
                is TaldroError.TagTaken -> {
                    val holder = index.byId(e.itemId)      // Open on this row opens the holder, so itemId is set
                    RowOutcome(
                        status = RowStatus.Refused(RefusalReason.TagTaken(e.itemId)),
                        effects = emptyList(),
                        label = holder?.name ?: tag,
                        itemId = e.itemId,
                        thumbUrl = holder?.thumbUrl,
                    )
                }
                else -> RowOutcome(RowStatus.Failed(e, e.isRetryable()), emptyList(), tag, null, null)
            }
        }
    }

    private fun refused(reason: RefusalReason, r: Resolution): RowOutcome =
        RowOutcome(RowStatus.Refused(reason), emptyList(), labelOf(r), itemIdOf(r), null)

    private fun refused(reason: RefusalReason, item: ItemDto): RowOutcome =
        RowOutcome(RowStatus.Refused(reason), emptyList(), item.name, item.id, item.thumbRef()?.path)

    private fun failed(error: TaldroError, item: ItemDto, effects: List<RowEffect>): RowOutcome =
        RowOutcome(RowStatus.Failed(error, error.isRetryable()), effects, item.name, item.id, null)

    /** A refused or failed row keeps the index name or the raw tag as its label (5.6). */
    private fun labelOf(r: Resolution): String = when (r) {
        is Resolution.Here -> r.item.name
        is Resolution.TrashedHere -> r.item.name
        is Resolution.Elsewhere -> r.match.item.name
        is Resolution.Several -> r.matches.first().item.name
        is Resolution.Unknown -> index.lookup(r.tag)?.name ?: r.tag
        is Resolution.Failed -> r.guess?.name ?: r.tag
    }

    /** A foreign match names no item of this inventory, so Open must not offer one. */
    private fun itemIdOf(r: Resolution): String? = when (r) {
        is Resolution.Here -> r.item.id
        is Resolution.TrashedHere -> r.item.id
        else -> null
    }

    companion object { const val UNTITLED = "Untitled" }
}
```

`refused`, `failed` and `labelOf` stay private here rather than using task 8's `refusedOutcome` / `failedOutcome` / `labelFor`: a Stow row keeps the scanned item's thumbnail, which those helpers drop. The viewer guard and the retry rule are task 8's (`canWrite()`, `isRetryable()`), so there is one predicate for each across `job/`.

Modify `job/ControllerFactory.kt` — the one arm task 8 left throwing, so `from` is total over `JobRef` as the README declares. Replace that line and nothing else; `open class`, the three `protected val`s and `open fun from` stay exactly as they are, because task 7's `ScanPipelineTest.TestControllers` subclasses the factory:

```kotlin
            is JobRef.Stow -> StowController(ref.box, items, index, active)
```

in place of `is JobRef.Stow -> error("StowController lands with task 9; nothing enters Stowing before it")`.

- [ ] **Step 5: Run the controller tests green**

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow/app
./gradlew --no-daemon :shared:testDebugUnitTest \
  --tests 'com.taldro.app.job.StowControllerTest' --tests 'com.taldro.app.job.ControllerMatrixTest'
```

Expected: `BUILD SUCCESSFUL`, 17 tests in `StowControllerTest` and the matrix (now seven entries × every `Resolution`) with 0 failures. Two failures worth naming before debugging blindly:

- `aBoxInsideTheScannedItemIsRefusedCycleFromTheIndex` failing with one `PATCH` recorded means the argument order of `TagIndex.isDescendant(itemId, ofId)` was read backwards: the *box* must be the descendant of the *scanned item* for the move to be a cycle.
- `unknownWhoseTagIsTakenIsRefusedTagTakenWithTheHolder` failing on `label` means `TagIndex.byId` returned null — the fixture's index has not been built. `ctx()` builds the graph with `forceNoIndex = false` (`TestGraph`'s own default is `true`), and `TestGraph.signedIn` joins the rebuild, so check both: the flag, and that `signedIn` was called before `clearRequests()`.

The lefthook `pre-commit` job runs `ktlint` on every staged Kotlin file and refuses the commit while any of them is unformatted, so every commit of this task runs `ktlintFormat` first — in an invocation of its own, and with `--no-build-cache`, because a cache hit restores the format task's result without rewriting a single file:

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow
(cd app && ./gradlew --no-daemon ktlintFormat --no-build-cache)
git add app/shared/src/commonMain/kotlin/com/taldro/app/job app/shared/src/commonTest/kotlin/com/taldro/app/job
git commit -m "feat(app): StowController with the eleven rows of the stow table"
```

- [ ] **Step 6: Failing test — the reducer rows (`ScanMachineStowTest`)**

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/scan/ScanMachineTest.kt` (a further class in task 7's file; add at the top whichever of its imports the file does not carry yet — as task 7 ships it, only `kotlin.test.assertNull`). The reducer is pure, so the only fixture needed is a handful of generated models; `FakeTaldroServer` mints them without any HTTP. Only the `SessionStarted` row is new; the `Queued × Done` case below re-pins task 7's arm here because this task's **Open** is its only caller. Every other row the class pins is task 7's (`stowInto`, `stowing()`, `endsResume`), and is here because the task index names `SwitchInventory` leaving Stow and `ContextChanged` ending it among this task's gates. The class does not compile until step 7 adds `ScanInput.SessionStarted`.

```kotlin
/** Spec 5.9, the rows that enter, hold and leave `Stowing` (task 9). */
class ScanMachineStowTest {
    private val server = FakeTaldroServer()
    private val clock = server.clock
    private val machine = ScanMachine(clock)
    private val owner = server.addUser("owner@example.com")
    private val inv = server.addInventory("Home", owner)
    private val boxItem = server.addItem(inv.id, "e2e box A", tags = listOf("e2e-box-a"))
    private val box = BoxRef(boxItem.id, boxItem.name, path = emptyList())
    private val tag = ScannedTag("e2e-box-a", ScanSource.NFC, clock.now())
    private val stowing = ScanState.Stowing(box, SessionId(7), activeRow = null)
    private fun onScan(host: ScanHost = ScanHost.Scan, dirty: Boolean = false) =
        ScanContext(host, itemOnTop = null, dirty = dirty, pickMoveOf = null, pickAttachTag = null)

    @Test
    fun stowIntoEntersStowingWithAPendingSession() {
        val resolved = ScanState.Resolved(tag, Resolution.Here("e2e-box-a", boxItem, inv, elsewhere = emptyList()))
        val t = machine.reduce(resolved, ScanInput.StowInto)
        val state = assertIs<ScanState.Stowing>(t.state)
        assertEquals(box.id, state.box.id)
        assertEquals(boxItem.name, state.box.name)
        assertEquals(SessionId.PENDING, state.session, "the real id arrives with SessionStarted")
        assertNull(state.activeRow)
        assertEquals(
            listOf(ScanEffect.CancelAutoDismiss, ScanEffect.BeginTapeSession(state), ScanEffect.FetchPath(box.id)),
            t.effects,
        )
    }

    @Test
    fun sessionStartedFillsTheSessionOnceAndOnlyOnce() {
        val pending = stowing.copy(session = SessionId.PENDING)
        val first = machine.reduce(pending, ScanInput.SessionStarted(SessionId(3)))
        assertEquals(SessionId(3), assertIs<ScanState.Stowing>(first.state).session)
        assertTrue(first.effects.isEmpty())
        val second = machine.reduce(first.state, ScanInput.SessionStarted(SessionId(9)))
        assertEquals(SessionId(3), assertIs<ScanState.Stowing>(second.state).session, "a late answer is ignored")
    }

    /** The pipeline feeds `SessionStarted` for every `BeginTapeSession`, `Linking`'s included (step 9). */
    @Test
    fun sessionStartedLeavesEveryOtherStateAlone() {
        val linking = ScanState.Linking(boxItem.id, activeRow = null)
        for (state in listOf(ScanState.Idle, linking, ScanState.Queued(tag, stowing))) {
            val t = machine.reduce(state, ScanInput.SessionStarted(SessionId(5)))
            assertEquals(state, t.state, state.name)
            assertTrue(t.effects.isEmpty(), state.name)
        }
    }

    @Test
    fun switchInventoryLeavesStowAndSendsTheCommand() {
        val t = machine.reduce(stowing, ScanInput.SwitchInventory("inv-other"))
        assertEquals(ScanState.Idle, t.state)
        val send = assertIs<ScanEffect.SendCommand>(t.effects.single())
        val command = assertIs<SessionCommand.SwitchInventory>(send.command)
        assertEquals("inv-other", command.inventoryId)
        assertNull(command.resubmit, "the pipeline fills the tag from the refused row; the machine cannot")
    }

    @Test
    fun contextChangedOffScanEndsStowAndNothingElseDoes() {
        assertEquals(ScanState.Idle, machine.reduce(stowing, ScanInput.ContextChanged(onScan(ScanHost.Item))).state)
        assertEquals(ScanState.Idle, machine.reduce(stowing, ScanInput.ContextChanged(onScan(ScanHost.Browse))).state)
        assertEquals(stowing, machine.reduce(stowing, ScanInput.ContextChanged(onScan())).state)
        assertEquals(stowing, machine.reduce(stowing, ScanInput.ContextChanged(onScan(dirty = true))).state)
    }

    /** The panel's back handler sends `Done` (step 12); this pins task 7's `Back` row for any other sender. */
    @Test
    fun doneAndBackEndStow() {
        assertEquals(ScanState.Idle, machine.reduce(stowing, ScanInput.Done).state)
        assertEquals(ScanState.Idle, machine.reduce(stowing, ScanInput.Back).state)
    }

    /** 4.3, task 7's `Queued × Done`: a `Done` while a scan waits — a Tape row's **Open** sends one
     *  (step 12) — ends the session and releases the scan into what is left, instead of dropping it. */
    @Test
    fun doneWhileAScanWaitsReleasesItAndEndsTheSession() {
        val t = machine.reduce(ScanState.Queued(tag, resume = stowing), ScanInput.Done)
        assertEquals(ScanState.Idle, t.state, "a Done is the user leaving Stow, queued scan or not")
        assertEquals(listOf(ScanEffect.BeginRow(tag.copy(at = clock.now()), null)), t.effects)
    }

    @Test
    fun performedClearsTheActiveRowAndRearms() {
        val busy = stowing.copy(activeRow = RowId(4))
        val outcome = RowOutcome(RowStatus.Done, emptyList(), "e2e item A", "item-a", null)
        val t = machine.reduce(busy, ScanInput.Performed(RowId(4), outcome))
        assertNull(assertIs<ScanState.Stowing>(t.state).activeRow)
        assertEquals(listOf(ScanEffect.Arm), t.effects, "gesture platforms need one arm() per scan (7.1)")
    }

    @Test
    fun aQueuedStowLosesItsResumeWhenTheContextLeavesScan() {
        val queued = ScanState.Queued(tag, resume = stowing)
        val t = machine.reduce(queued, ScanInput.ContextChanged(onScan(ScanHost.Item)))
        val after = assertIs<ScanState.Queued>(t.state)
        assertEquals(ScanState.Idle, after.resume, "the Stow panel left the top; the tag still resolves")
        assertEquals(tag, after.tag)
        assertEquals(queued, machine.reduce(queued, ScanInput.ContextChanged(onScan())).state)
    }
}
```

The box's ancestor path (`Stowing × ItemRefreshed`) is task 7's row, and task 7's `ScanMachineTest` pins it; this class does not repeat it.

- [ ] **Step 7: `ScanInput.SessionStarted` and its `ScanMachine` row**

Modify `scan/ScanInput.kt`, in the `// Stow and Linking` group, and add `import com.taldro.app.tape.SessionId` — task 7's file does not import it:

```kotlin
    /** The id `BeginTapeSession` produced. The pipeline performs that effect inline and feeds this back in the
     *  same `stateDispatcher` slice (5.6, One writer), so `Stowing.session` is `PENDING` for one reduction and
     *  nothing — not `submit`, not a collector — can observe a `Stowing` without its session. Task 9. */
    data class SessionStarted(val session: SessionId) : ScanInput
```

Modify `scan/ScanMachine.kt`. Task 7's reducer is one private function per state, and its `stowing(state, input)` already answers every `Stowing` row of 5.9 but this one; add the branch there, before its `else -> Transition(state)` (`SessionId` is already imported). No other function answers `SessionStarted`: `Idle`, `Linking` and `Queued` reach their own `else` and keep the state, which is what the pipeline needs when a `Linking` session starts the same way (step 9), and nothing here performs anything:

```kotlin
            // 5.6: the Tape's answer to BeginTapeSession; a late second answer never re-stamps a session.
            is ScanInput.SessionStarted ->
                if (state.session == SessionId.PENDING) {
                    Transition(state.copy(session = input.session))
                } else {
                    Transition(state)
                }
```

`queued()` is task 7's and normally needs nothing here. Only if step 1's grep found no `ScanInput.Done ->` in it,
add the arm this task's **Open** depends on, above its `ScanInput.Dismiss, ScanInput.Back` row — a `Done` reduced
while a scan waits is the user leaving Stow, and dropping it lets the release that follows stow the scan into a
session whose panel the user has left, which spec 4.3 forbids:

```kotlin
            // 4.3: leaving Stow with a scan waiting releases it into the session that is ending — the release
            // carries no `JobRef`, so the scan re-enters against `Idle` and takes the ordinary sheet path —
            // rather than dropping it (5.6, "no accepted scan is lost"). No other resume sends a `Done`.
            ScanInput.Done ->
                if (state.resume is ScanState.Stowing) {
                    Transition(
                        ScanState.Idle,
                        listOf(ScanEffect.BeginRow(state.tag.copy(at = clock.now()), null)),
                    )
                } else {
                    Transition(state)
                }
```

Nothing else in `queued()` changes either way: `Back` and `Dismiss` keep task 7's row, which drops the scan with
the surface the user asked to close (5.9).

Run:

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow/app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.scan.ScanMachine*'
```

Expected: `BUILD SUCCESSFUL`; `ScanMachineStowTest` 9 tests, and every other class in the file (task 7's `ScanMachineTest`, task 8's `ScanMachineSheetTest`) still green — the new branch answers only `SessionStarted`, which nothing sent before this task. `doneWhileAScanWaitsReleasesItAndEndsTheSession` is green from the start when task 7 shipped its `Queued × Done` arm, and is the failure that sends you back to the repair above when it did not. A repair made here rides in this step's commit; say so in the PR, as the build-file repair does.

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow
(cd app && ./gradlew --no-daemon ktlintFormat --no-build-cache)
git add app/shared/src/commonMain/kotlin/com/taldro/app/scan app/shared/src/commonTest/kotlin/com/taldro/app/scan
git commit -m "feat(app): SessionStarted fills the pending Stow session"
```

- [ ] **Step 8: Failing test — the pipeline in Stow (`ScanPipelineStowTest`)**

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/scan/ScanPipelineTest.kt` (a further class in task 7's file), and add at the top whichever of these imports the file does not carry yet: `com.taldro.app.fake.FakeTaldroServer`, `com.taldro.app.tape.SessionId`, `com.taldro.app.tape.TapeRow`, `kotlinx.coroutines.flow.first`, `kotlin.test.assertNotEquals`, `kotlin.test.assertNotNull`, `kotlin.time.Duration.Companion.seconds`. Every case runs the real graph over `FakeTaldroServer`: the resolver, the index, the Tape, the controllers and `Session`'s command handler all take part. This class carries the four gate items of the task index (retry and undo in Stow, the `Pending`-row rules of `submit`, rows finishing after `Done`, the `Overflow` row under a 20-scan burst) plus the wiring this task adds.

Every wait for something a call produces is `Flow.first { … }`, `Gate.arrived.await()` or `settled(n)`, never `advanceUntilIdle()`. The fake is not the reason — its `MockEngine` answers on `Dispatchers.Unconfined` (task 3; task 6's fake keeps it), so `advanceUntilIdle()` is a barrier for it — but `advanceUntilIdle()` also runs every pending timer to its end, and the box scan `enterStow` makes opens a `Resolved` sheet whose 8 s auto-dismiss would put the machine back on `Idle` before **Stow into** is tapped. A wait that names its condition runs nothing past it. `runCurrent()` appears only where what follows is local — hygiene and dedupe, which end inside `submit`.

```kotlin
/** Spec 5.6, 5.9 and 11.1 inside a Stow session (task 9). */
class ScanPipelineStowTest {
    private class Ctx(val g: TestGraph, val s: Seeded, val owner: FakeTaldroServer.FakeUser) {
        fun tag(value: String) = ScannedTag(value, ScanSource.NFC, g.clock.now())
        fun rows() = g.tape.rows.value
        fun row(n: Int) = rows()[n]

        /** The drain finishes a row after the fake has answered: wait for [n] rows, none of them `Pending`. */
        suspend fun settled(n: Int): List<TapeRow> =
            g.tape.rows.first { rows -> rows.size == n && rows.none { it.status == RowStatus.Pending } }
    }

    private suspend fun TestScope.ctx(): Ctx {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@example.com")
        val s = g.server.seedInventory(owner)
        g.signedIn(owner, s.inventory.id)
        g.scanContext(ScanContext(ScanHost.Scan, null, dirty = false, pickMoveOf = null, pickAttachTag = null))
        g.server.clearRequests()
        return Ctx(g, s, owner)
    }

    /** Scans the box tag and taps Stow into, exactly as the sheet does, then clears what that cost. */
    private suspend fun enterStow(c: Ctx): ScanState.Stowing {
        c.g.pipeline.submit(c.tag(c.s.boxA.tags.first()))
        c.g.pipeline.state.first { it is ScanState.Resolved }
        c.g.pipeline.input(ScanInput.StowInto)
        val state = assertIs<ScanState.Stowing>(c.g.pipeline.state.first { it is ScanState.Stowing })
        c.g.server.clearRequests()
        c.g.haptics.clear()                                // the box scan's RESOLVED is not a Stow haptic
        return state
    }

    private fun scan(c: Ctx, value: String) {
        c.g.clock.advance(2.seconds)                       // outside the 1500 ms dedupe window
        c.g.pipeline.submit(ScannedTag(value, ScanSource.NFC, c.g.clock.now()))
    }

    @Test
    fun enteringStowBeginsARealSessionBeforeAnyRowCanExist() = runTest {
        val c = ctx()
        val state = enterStow(c)
        assertNotEquals(SessionId.PENDING, state.session, "BeginTapeSession answered in the same slice")
        assertEquals(c.g.tape.currentSession.value, state.session)
        assertTrue(c.g.tape.rowsOf(state.session).first().isEmpty())
    }

    @Test
    fun anAcceptedScanIsPendingBeforeTheCallAndDoneAfterIt() = runTest {
        val c = ctx()
        val state = enterStow(c)
        val gate = c.g.server.gate("PATCH", "/inventories/${c.s.inventory.id}/items/")
        scan(c, c.s.itemA.tags.first())
        gate.arrived.await()                               // the move is at the fake, and held there
        assertEquals(RowStatus.Pending, c.row(0).status, "the row exists before the server answers")
        assertEquals(state.session, c.row(0).session)
        assertEquals(0, c.g.tape.rowsOf(state.session).first().count { it.status == RowStatus.Done })
        gate.release.complete(Unit)
        c.settled(1)
        assertEquals(RowStatus.Done, c.row(0).status)
        assertEquals(listOf(Feedback.ADDED), c.g.haptics.playedFeedback(), "RESOLVED is not played in Stowing")
    }

    @Test
    fun aDuplicateARejectedCodeAndAQueuedScanCreateNoRow() = runTest {
        val c = ctx()
        enterStow(c)
        val tag = c.s.itemA.tags.first()
        scan(c, tag)
        c.settled(1)
        c.g.haptics.clear()

        c.g.pipeline.submit(ScannedTag(tag, ScanSource.NFC, c.g.clock.now()))    // inside 1500 ms
        runCurrent()
        assertEquals(1, c.rows().size, "a duplicate ends in submit")
        assertEquals(listOf(Feedback.NEUTRAL), c.g.haptics.playedFeedback())
        c.g.haptics.clear()

        scan(c, "x".repeat(TagHygiene.MAX_LENGTH + 1))
        runCurrent()
        assertEquals(1, c.rows().size, "a rejected code ends in submit")
        assertEquals(listOf(Feedback.REFUSED), c.g.haptics.playedFeedback())
        assertNotNull(c.g.pipeline.status.value)

        c.g.scanContext(ScanContext(ScanHost.Scan, null, dirty = true, pickMoveOf = null, pickAttachTag = null))
        scan(c, c.s.itemD.tags.first())
        c.g.pipeline.state.first { it is ScanState.Queued }
        assertEquals(1, c.rows().size, "a scan behind a dirty field has no row yet")
    }

    @Test
    fun fieldSettledReleasesTheQueuedScanWithItsRow() = runTest {
        val c = ctx()
        val state = enterStow(c)
        c.g.scanContext(ScanContext(ScanHost.Scan, null, dirty = true, pickMoveOf = null, pickAttachTag = null))
        scan(c, c.s.itemA.tags.first())
        c.g.pipeline.state.first { it is ScanState.Queued }
        assertEquals(0, c.rows().size)

        c.g.scanContext(ScanContext(ScanHost.Scan, null, dirty = false, pickMoveOf = null, pickAttachTag = null))
        c.g.pipeline.input(ScanInput.FieldSettled)
        val row = c.settled(1).single()
        assertEquals(state.session, row.session, "BeginRow gave the released scan its row in the Stow session")
        assertEquals(RowStatus.Done, row.status)
        assertEquals(c.s.boxA.id, c.g.server.item(c.s.inventory.id, c.s.itemA.id)!!.parentId)
    }

    @Test
    fun aTwentyScanBurstOverflowsIntoRetryableRowsAndNeverLosesOne() = runTest {
        val c = ctx()
        enterStow(c)
        val gate = c.g.server.gate("POST", "/inventories/${c.s.inventory.id}/items")
        repeat(20) { n -> scan(c, "e2e-burst-$n") }
        gate.arrived.await()                               // the first create is held; all 20 were accepted before it
        assertEquals(20, c.rows().size, "every accepted scan has a row; none is silently dropped")
        val overflow = c.rows().filter { (it.status as? RowStatus.Failed)?.error == TaldroError.Overflow }
        assertTrue(overflow.isNotEmpty(), "a full channel (capacity 16) fails the extra rows as Overflow")
        assertTrue(overflow.all { (it.status as RowStatus.Failed).retryable }, "Retry re-resolves the tag")
        gate.release.complete(Unit)
        val queued = 20 - overflow.size
        val rows = c.g.tape.rows.first { all -> all.count { it.status == RowStatus.Done } == queued }
        assertTrue(rows.none { it.status == RowStatus.Pending }, "no Pending row outlives its event")
    }

    @Test
    fun doneDoesNotCancelTheRowsTheBurstAlreadyBegan() = runTest {
        val c = ctx()
        val gate = c.g.server.gate("PATCH", "/inventories/${c.s.inventory.id}/items/")
        enterStow(c)
        scan(c, c.s.itemA.tags.first())
        scan(c, c.s.itemD.tags.first())
        gate.arrived.await()                               // item A's move is held; item D's row waits behind it
        assertEquals(2, c.rows().size)
        c.g.pipeline.input(ScanInput.Done)
        c.g.pipeline.state.first { it == ScanState.Idle }
        gate.release.complete(Unit)
        val rows = c.g.tape.rows.first { all -> all.none { it.status == RowStatus.Pending } }
        assertTrue(rows.all { it.status == RowStatus.Done }, "rows begun before Done still finish (11.1)")
        assertEquals(c.s.boxA.id, c.g.server.item(c.s.inventory.id, c.s.itemD.id)!!.parentId)
    }

    @Test
    fun retryReResolvesTheRowsTagAndFinishesIt() = runTest {
        val c = ctx()
        enterStow(c)
        c.g.server.fail("PATCH", "/inventories/${c.s.inventory.id}/items/", 503, "unavailable")
        scan(c, c.s.itemA.tags.first())
        c.settled(1)
        val failed = assertIs<RowStatus.Failed>(c.row(0).status)
        assertTrue(failed.retryable)
        assertEquals(listOf(Feedback.ERROR), c.g.haptics.playedFeedback())
        c.g.server.clearRequests()

        c.g.pipeline.retry(c.row(0).id)
        c.g.tape.rows.first { rows -> rows[0].status != RowStatus.Pending && rows[0].status !is RowStatus.Failed }
        assertEquals(RowStatus.Done, c.row(0).status)
        val methods = c.g.server.requests.map { it.method }
        assertTrue(methods.first() == "GET", "Retry re-resolves through the lookup, never a stored resolution")
        assertTrue(methods.contains("PATCH"))
    }

    @Test
    fun undoMovesTheItemBackAndTakesTheRowOutOfTheCount() = runTest {
        val c = ctx()
        val state = enterStow(c)
        scan(c, c.s.itemA.tags.first())
        c.settled(1)
        assertEquals(1, c.g.tape.rowsOf(state.session).first().count { it.status == RowStatus.Done })

        c.g.pipeline.undo(c.row(0).id)
        c.g.tape.rows.first { rows -> rows[0].status != RowStatus.Done && rows[0].status != RowStatus.Undoing }
        assertEquals(RowStatus.Undone, c.row(0).status)
        assertNull(c.g.server.item(c.s.inventory.id, c.s.itemA.id)!!.parentId, "moved back out of the box")
        assertEquals(0, c.g.tape.rowsOf(state.session).first().count { it.status == RowStatus.Done })
    }

    @Test
    fun anItemAlreadyInTheBoxIsNeutralAndNeverCalls() = runTest {
        val c = ctx()
        enterStow(c)
        scan(c, c.s.itemC.tags.first())                    // itemC is already inside box A
        c.settled(1)
        assertEquals(RowStatus.Refused(RefusalReason.AlreadyThere), c.row(0).status)
        assertEquals(listOf(Feedback.NEUTRAL), c.g.haptics.playedFeedback(), "3.4: AlreadyThere is NEUTRAL")
        assertTrue(c.g.server.requests.none { it.method == "PATCH" })
    }

    @Test
    fun theSwitchCommandCarriesTheRefusedTagAndItResolvesOnTheNewInventory() = runTest {
        val c = ctx()
        val other = c.g.server.addInventory("other", c.owner)
        val foreign = c.g.server.addItem(other.id, "e2e other", tags = listOf("e2e-item-other"))
        enterStow(c)
        scan(c, "e2e-item-other")
        c.settled(1)
        val refused = assertIs<RowStatus.Refused>(c.row(0).status)
        assertIs<RefusalReason.Foreign>(refused.reason)

        c.g.pipeline.input(ScanInput.SwitchInventory(other.id))
        // Session switches, rebuilds the index and only then resubmits: the new resolution is the proof.
        val state = assertIs<ScanState.Resolved>(c.g.pipeline.state.first { it is ScanState.Resolved })
        assertEquals(other.id, c.g.active.current.value?.id, "Session ran the command after the pipeline let go")
        assertTrue(c.g.tape.rows.value.isEmpty(), "selectInventory reset the pipeline and cleared the Tape")
        val here = assertIs<Resolution.Here>(state.resolution)
        assertEquals(foreign.id, here.item.id, "the refused tag was resubmitted and resolved on the new inventory")
    }
}
```

Run it and watch it fail:

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow/app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.scan.ScanPipelineStowTest'
```

Expected: `BUILD FAILED` — the class names nothing that does not exist after step 7, so it compiles and fails at runtime, which is the point. `enteringStowBeginsARealSessionBeforeAnyRowCanExist` fails with `Illegal value: <SessionId(value=0)>`: task 7 stamps the session from a coroutine it launches behind the reduction, so the first `Stowing` a collector sees still carries `PENDING`; `anAcceptedScanIsPendingBeforeTheCallAndDoneAfterIt`, `fieldSettledReleasesTheQueuedScanWithItsRow` and `undoMovesTheItemBackAndTakesTheRowOutOfTheCount` fail with it, because each compares the rows with that state's session; and `theSwitchCommandCarriesTheRefusedTagAndItResolvesOnTheNewInventory` never reaches `Resolved` and fails on `runTest`'s timeout, because the command went out with `resubmit = null`. The other five pass already: they exercise task 7's pipeline and this task's controller.

- [ ] **Step 9: `ScanPipeline`: the session start, the scan behind every row, the command fill, the rename error**

Modify `scan/ScanPipeline.kt`. Four changes to task 7's class; the drain, `submit`, `BeginRow`, `Rename`, `FetchPath`, `Arm` and the row feedback (`feedbackFor` / `intensityFor`, played after `tape.finish`) are task 7's and stay exactly as they are.

**1.** `BeginTapeSession`, performed **inline, in the reduction's own dispatcher slice**, so no scan and no input can observe a `Stowing` whose session is still `PENDING`. Task 7 launches `beginSession(forState)` behind the reduction and stamps `_state` from there, which leaves a window in which a `submit` already queued on `dispatcher` begins its row in the previous session. Replace task 7's arm in `run(effect)`:

```kotlin
            is ScanEffect.BeginTapeSession -> beginSession(effect.forState)
```

with

```kotlin
            // One slice: `Tape.beginSession` does not re-dispatch a caller already on `dispatcher` (5.6), and
            // `SessionStarted` is reduced before this reduction's next effect runs. `Linking` ignores it.
            is ScanEffect.BeginTapeSession -> reduce(ScanInput.SessionStarted(tape.beginSession()))
```

and delete `private fun beginSession(forState: ScanState)`, which nothing calls any more, together with the `com.taldro.app.tape.SessionId` import only it used.

**2.** The scan behind every row, so the Switch command can replay the scan and not merely its value — `TapeRow` keeps `tag: String` and no `ScanSource`. Add the map beside task 7's `lastAccepted`:

```kotlin
    /** Written where `enqueue` begins a row (for `submit` and for `BeginRow`), read by `SendCommand`, cleared by
     *  `reset()` — which the callers of 6.2 always pair with `Tape.clear()`, so this map and the Tape have exactly
     *  the same lifetime and neither can outlive the other's rows. Touched on `dispatcher` only. */
    private val rowScans = mutableMapOf<RowId, ScannedTag>()
```

In task 7's `enqueue`, directly after the line that begins the row (`val row = ref?.let { tape.begin(tag.value, it, labelFor(tag), thumbFor(tag)) }`):

```kotlin
        row?.let { rowScans[it] = tag }
```

and in `reset()`, inside its `withContext(dispatcher) { … }` block, beside `lastAccepted = null`:

```kotlin
            rowScans.clear()
```

**3.** The `SwitchInventory` fill. The machine names the inventory; only the Tape knows which tag was refused for it. Replace task 7's `is ScanEffect.SendCommand -> sessionCommands.trySend(effect.command)` with the first line below, and add the two functions to the class:

```kotlin
            is ScanEffect.SendCommand -> sessionCommands.trySend(fill(effect.command))   // UNLIMITED: never fails

    /** 5.9: the Stow banner's Switch resubmits the refused tag so it resolves again on the new inventory. */
    private fun fill(command: SessionCommand): SessionCommand = when (command) {
        is SessionCommand.SwitchInventory ->
            if (command.resubmit != null) command else command.copy(resubmit = refusedScan(command.inventoryId))
    }

    /** The newest row of the current session refused as `Foreign` for that inventory — the row the banner
     *  named. `rows` is newest first, so `firstOrNull` is the newest. Null when the row is gone: Session then
     *  switches without resubmitting rather than inventing a scan. */
    private fun refusedScan(inventoryId: String): ScannedTag? =
        tape.rows.value.firstOrNull { row ->
            row.session == tape.currentSession.value &&
                ((row.status as? RowStatus.Refused)?.reason as? RefusalReason.Foreign)
                    ?.matches?.any { it.inventory.id == inventoryId } == true
        }?.let { rowScans[it.id] }
```

The sheet's own `Switch` and `Pick(n)` already send a `resubmit` (task 7's `switchTo`), so `fill` passes them through untouched.

**4.** The one error surface a renamed row needs. The rename is a write, so task 7 already runs it on the drain (`ScanEffect.Rename` → `ScanEvent.Rename` → `private suspend fun rename(event)`); what the Stow panel lacks is a way to hear that the server refused it. Add the flow to the class:

```kotlin
    /** A server refusal of an inline rename: the row keeps its label and the Stow panel shows the banner. */
    data class RowError(val row: RowId, val error: TaldroError)

    private val _rowErrors = MutableSharedFlow<RowError>(replay = 0, extraBufferCapacity = 4)
    val rowErrors: SharedFlow<RowError> = _rowErrors.asSharedFlow()
```

and, in task 7's `rename(event)`, emit it from the `Err` branch after the two lines already there (the `ERROR` haptic and the status line stay):

```kotlin
            is ApiResult.Err -> {
                haptics.play(Feedback.ERROR)
                _status.value = answer.error.message
                _rowErrors.tryEmit(RowError(event.row, answer.error))
            }
```

Run:

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow/app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.scan.ScanPipeline*'
```

Expected: `BUILD SUCCESSFUL`; `ScanPipelineStowTest` 10 tests, and every other class in the file (task 7's `ScanPipelineTest`, task 8's `ScanPipelineSheetTest`) still green. If `aTwentyScanBurstOverflows…` sees 20 `Done` rows instead of a few `Overflow` ones, the gate is not holding the drain — the `POST` prefix must match the create path the quick-create uses (`/inventories/{inv}/items`, no trailing id).

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow
(cd app && ./gradlew --no-daemon ktlintFormat --no-build-cache)
git add app/shared/src/commonMain/kotlin/com/taldro/app/scan app/shared/src/commonTest/kotlin/com/taldro/app/scan
git commit -m "feat(app): stow pipeline wiring — session begun inline, switch resubmission, rename errors"
```

- [ ] **Step 10: Failing test — `ScanViewModelTest`**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/ScanViewModelTest.kt`. The view model is app-scoped and built by `AppGraph`, so the test uses `TestGraph.graph.scanViewModel` and points `Dispatchers.Main` at the test scheduler. The waits follow step 8's rule: `Flow.first { … }` for anything a call produces, then `runCurrent()` so the view model's own `stateIn` flows, which run on the test scheduler, have caught up before they are read.

```kotlin
package com.taldro.app.vm

import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.net.TaldroError
import com.taldro.app.scan.ScanContext
import com.taldro.app.scan.ScanHost
import com.taldro.app.scan.ScanInput
import com.taldro.app.scan.ScanSource
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannedTag
import com.taldro.app.scan.ScannerState
import com.taldro.app.tape.RowStatus
import com.taldro.app.tape.SessionId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** The Stow surface of ScanViewModel (task 9): rename, switchInventory, holderName, renameError, setDirty, re-arm. */
class ScanViewModelTest {
    @BeforeTest fun main() = Dispatchers.setMain(kotlinx.coroutines.test.StandardTestDispatcher())
    @AfterTest fun reset() = Dispatchers.resetMain()

    private class Ctx(val g: TestGraph, val s: Seeded, val owner: FakeTaldroServer.FakeUser) {
        val vm get() = g.graph.scanViewModel
    }

    private suspend fun TestScope.ctx(scannerState: ScannerState = ScannerState.Armed): Ctx {
        val g = TestGraph(scheduler = testScheduler, forceNoIndex = false)    // holderName reads the index
        g.scanner.state.value = scannerState
        val owner = g.server.addUser("owner@example.com")
        val s = g.server.seedInventory(owner)
        g.signedIn(owner, s.inventory.id)
        g.scanContext(ScanContext(ScanHost.Scan, null, dirty = false, pickMoveOf = null, pickAttachTag = null))
        g.server.clearRequests()
        return Ctx(g, s, owner)
    }

    /** Enters Stow on box A, scans [value] and waits for its row to finish. */
    private suspend fun TestScope.stowAndScan(c: Ctx, value: String): ScanState.Stowing {
        c.g.pipeline.submit(ScannedTag(c.s.boxA.tags.first(), ScanSource.NFC, c.g.clock.now()))
        c.vm.state.first { it is ScanState.Resolved }
        c.vm.input(ScanInput.StowInto)
        c.vm.state.first { it is ScanState.Stowing }
        c.g.clock.advance(2.seconds)
        c.g.pipeline.submit(ScannedTag(value, ScanSource.NFC, c.g.clock.now()))
        c.g.tape.rows.first { rows -> rows.size == 1 && rows.none { it.status == RowStatus.Pending } }
        runCurrent()
        return assertIs<ScanState.Stowing>(c.vm.state.value)
    }

    @Test
    fun stowRowsAndCountFollowTheSessionThatWasJustBegun() = runTest {
        val c = ctx()
        val state = stowAndScan(c, "e2e-new-vm-1")
        assertNotEquals(SessionId.PENDING, state.session)
        assertEquals(1, c.vm.stowRows.value.size, "the row carries the session that was just begun")
        assertEquals(1, c.vm.stowCount.value)
        c.vm.undoRow(c.vm.stowRows.value.first().id)
        c.g.tape.rows.first { rows -> rows[0].status != RowStatus.Done && rows[0].status != RowStatus.Undoing }
        runCurrent()
        assertEquals(0, c.vm.stowCount.value, "an undone row counts out (5.6)")
        assertEquals(1, c.vm.stowRows.value.size, "and the row stays")
    }

    @Test
    fun renameSendsOnePatchAndRelabelsTheRow() = runTest {
        val c = ctx()
        stowAndScan(c, "e2e-new-vm-2")
        val row = c.vm.stowRows.value.first()
        assertEquals("Untitled", row.label)
        c.g.server.clearRequests()

        c.vm.rename(row.id, "  Blue drill  ")
        c.g.tape.rows.first { rows -> rows[0].label != "Untitled" }
        runCurrent()
        val patch = c.g.server.requests.single { it.method == "PATCH" }
        assertEquals("Blue drill", patch.body!!.jsonObject["name"]!!.jsonPrimitive.content, "trimmed, one field")
        assertEquals(setOf("name"), patch.body!!.jsonObject.keys)
        assertEquals("Blue drill", c.vm.stowRows.value.first().label)
        assertNull(c.vm.renameError.value)
    }

    @Test
    fun aRefusedRenameSurfacesOnRenameErrorAndKeepsTheLabel() = runTest {
        val c = ctx()
        stowAndScan(c, "e2e-new-vm-3")
        val row = c.vm.stowRows.value.first()
        c.g.server.fail("PATCH", "/inventories/${c.s.inventory.id}/items/", 422, "validation_failed")

        c.vm.rename(row.id, "")
        val error = assertIs<TaldroError.Validation>(c.vm.renameError.first { it != null })
        assertEquals("validation_failed", error.code)
        assertEquals("Untitled", c.vm.stowRows.value.first().label, "the row keeps what the server has")

        c.vm.rename(row.id, "Blue drill")            // a fresh attempt clears the banner before it starts
        assertNull(c.vm.renameError.value)
    }

    @Test
    fun holderNameNamesTheHolderOfATakenTag() = runTest {
        val c = ctx()
        // Row 9 as a race produces it: the lookup answers Unknown, and the create loses the tag to item A.
        val details = buildJsonObject {
            put("tag", "e2e-raced-vm")
            put("item_id", c.s.itemA.id)
        }
        c.g.server.fail("POST", "/inventories/${c.s.inventory.id}/items", 409, "tag_taken", details = details)
        val state = stowAndScan(c, "e2e-raced-vm")
        val row = c.vm.stowRows.value.first()
        assertEquals(state.session, row.session)
        val refused = assertIs<RowStatus.Refused>(row.status)
        assertIs<com.taldro.app.job.RefusalReason.TagTaken>(refused.reason)
        assertEquals(c.s.itemA.name, c.vm.holderName(row.itemId!!))
        assertNull(c.vm.holderName("no-such-item"))
    }

    @Test
    fun switchInventoryLeavesStowAndSwitchesTheSession() = runTest {
        val c = ctx()
        val other = c.g.server.addInventory("other", c.owner)
        c.g.server.addItem(other.id, "e2e other", tags = listOf("e2e-item-other"))
        stowAndScan(c, "e2e-item-other")

        c.vm.switchInventory(other.id)
        c.g.active.current.first { it?.id == other.id }
        runCurrent()
        assertTrue(c.vm.stowRows.value.isEmpty(), "the Tape was cleared with the switch")
    }

    @Test
    fun aFinishedStowRowArmsTheScannerExactlyOnce() = runTest {
        val c = ctx(scannerState = ScannerState.RequiresGesture)
        val before = c.g.scanner.armCalls
        stowAndScan(c, "e2e-new-vm-4")
        assertEquals(before + 1, c.g.scanner.armCalls, "Performed emits Arm; the pipeline arms once")
    }

    /** 5.9 through the view model: the rename field holds text, a scan waits, and settling the field releases it. */
    @Test
    fun aScanBehindTheRenameFieldWaitsAndSettlingTheFieldReleasesItIntoTheSession() = runTest {
        val c = ctx()
        val state = stowAndScan(c, "e2e-new-vm-5")
        c.vm.setDirty(true)
        assertTrue(c.g.graph.scanContext.value.dirty, "written by the view model itself, not a frame later")

        c.g.clock.advance(2.seconds)
        c.g.pipeline.submit(ScannedTag(c.s.itemA.tags.first(), ScanSource.NFC, c.g.clock.now()))
        val queued = assertIs<ScanState.Queued>(c.vm.state.first { it is ScanState.Queued })
        assertEquals(state.session, assertIs<ScanState.Stowing>(queued.resume).session)
        assertEquals(1, c.g.tape.rows.value.size, "a scan behind a dirty field has no row yet (5.6)")

        c.vm.setDirty(false)
        // The context is clean before FieldSettled is reduced, so the released scan is not queued a second time.
        val rows = c.g.tape.rows.first { all -> all.size == 2 && all.none { it.status == RowStatus.Pending } }
        assertEquals(state.session, rows[0].session, "released into the Stow session it interrupted")
        assertEquals(RowStatus.Done, rows[0].status)
        assertIs<ScanState.Stowing>(c.vm.state.value)
        assertEquals(c.s.boxA.id, c.g.server.item(c.s.inventory.id, c.s.itemA.id)!!.parentId)
    }

    /** 4.3 through the view model: a Tape row's **Open** while a scan waits ends the session, and the released
     *  scan takes the ordinary sheet path instead of being stowed from a panel the user has left. */
    @Test
    fun openWhileAScanWaitsEndsTheSessionAndTheReleasedScanTakesTheSheet() = runTest {
        val c = ctx()
        stowAndScan(c, "e2e-new-vm-6")
        c.vm.setDirty(true)
        c.g.clock.advance(2.seconds)
        c.g.pipeline.submit(ScannedTag(c.s.itemA.tags.first(), ScanSource.NFC, c.g.clock.now()))
        c.vm.state.first { it is ScanState.Queued }

        // Exactly what the row's Open does, in the order it does it (step 12); the navigation itself is a no-op
        // until task 11 gives `ItemRoute` a destination, and this test composes nothing anyway.
        c.vm.setDirty(false)
        c.vm.input(ScanInput.Done)

        val resolved = assertIs<ScanState.Resolved>(c.vm.state.first { it is ScanState.Resolved })
        assertEquals(c.s.itemA.tags.first(), resolved.tag.value, "the released scan opened its own sheet")
        assertEquals(1, c.g.tape.rows.value.size, "no second row: the Stow session had ended")
        assertNull(c.g.server.item(c.s.inventory.id, c.s.itemA.id)!!.parentId, "and nothing was re-parented")
    }
}
```

Run it and watch it fail:

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow/app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.vm.ScanViewModelTest'
```

Expected: `BUILD FAILED` on `:shared:compileDebugUnitTestKotlinAndroid`, with `e: … ScanViewModelTest.kt:… Unresolved reference` for `renameError`, `holderName`, `switchInventory` and `setDirty` — the four members step 11 adds.

- [ ] **Step 11: `ScanViewModel`: rename, switchInventory, holderName, renameError, setDirty**

Modify `vm/ScanViewModel.kt`. Nothing here writes the machine's state: every mutation goes through `pipeline.input`, which reduces on `stateDispatcher`. The one thing the view model writes itself is the dirty half of `AppGraph.scanContext`, for the reason `setDirty` gives, so the constructor gains one trailing parameter after task 7's `scope` — the class already carries `@Suppress("LongParameterList")`, so the tenth parameter needs no suppression of its own:

```kotlin
    private val scope: CoroutineScope,
    private val scanContext: MutableStateFlow<ScanContext>,
) : ViewModel() {
```

Replace task 7's one-line `fun rename(id: RowId, name: String) = pipeline.input(ScanInput.Rename(id, name))` with the version below, add the rest to the class, and add the one collector to the `init` block beside task 7's (imports: `com.taldro.app.scan.ScanContext`, `kotlinx.coroutines.flow.MutableStateFlow`, `kotlinx.coroutines.flow.asStateFlow` and `kotlinx.coroutines.flow.update`; the file already has the others). There is no re-arm collector here: `Stowing × Performed → [Arm]` is performed by task 7's pipeline, which holds the `TagScanner`, and a second performer would arm twice per row.

```kotlin
    private val _renameError = MutableStateFlow<TaldroError?>(null)

    /** The last inline rename the server refused (`stow.banner`). Cleared when the user tries again. */
    val renameError: StateFlow<TaldroError?> = _renameError.asStateFlow()

    /** 5.9 `Stowing × Rename`. The PATCH runs on the drain, so it never overlaps a stow write. */
    fun rename(id: RowId, name: String) {
        _renameError.value = null
        pipeline.input(ScanInput.Rename(id, name.trim()))
    }

    /** The Stow banner's HoldToConfirm Switch (4.3). The pipeline attaches the refused tag (5.9). */
    fun switchInventory(inventoryId: String) = pipeline.input(ScanInput.SwitchInventory(inventoryId))

    /** The name behind a `Refused(TagTaken)` row's holder, for the row's Open line; null when unindexed. */
    fun holderName(itemId: String): String? = tagIndex.byId(itemId)?.name

    /**
     * Section 4 and 5.9: the Stow panel's rename field is this screen's unsaved input. The view model writes the
     * dirty half of `AppGraph.scanContext` itself, as `ItemViewModel` does, so the context is already clean when
     * `FieldSettled` releases a scan queued behind the field; a flag that reached the pipeline a frame later would
     * queue that scan again. `ScanContextProvider` forwards the change itself as `ContextChanged` (task 7).
     */
    fun setDirty(dirty: Boolean) {
        scanContext.update { it.copy(dirty = dirty) }
        if (!dirty) pipeline.input(ScanInput.FieldSettled)
    }

    init {
        // …task 7's collector of `tagScanner.tags`
        scope.launch { pipeline.rowErrors.collect { _renameError.value = it.error } }
    }
```

In `di/AppGraph.kt`, pass the graph's context to the one construction, in place of task 7's nine-argument call — `scanContext` is declared above `pipeline`, so it is initialised before this line runs:

```kotlin
    val scanViewModel: ScanViewModel =
        ScanViewModel(pipeline, scanner, codeScanner, tape, index, activeInventory, items, clock, scope, scanContext)
```

Run:

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow/app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.vm.ScanViewModelTest'
```

Expected: `BUILD SUCCESSFUL`, 8 tests, 0 failures. `stowRows` and `stowCount` are task 7's declarations and follow `Tape.currentSession`, which is what spec 5.6 has the panel list; `Tape.beginSession()` moves it to the new session in the same slice that enters `Stowing` (step 9), so they already show the session that was just begun. If `aScanBehindTheRenameField…` times out on its second wait, the released scan was reduced against a context that was still dirty and queued again: `setDirty(false)` must write `scanContext` itself, in the same call that sends `FieldSettled`, not leave the flag to anything that runs later. If `openWhileAScanWaits…` ends in `Stowing` with two rows, `queued()` has no `Done` arm: the `Done` was dropped against `Queued` and the release stowed the scan into a session the user had left — step 1's grep and step 7's repair.

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow
(cd app && ./gradlew --no-daemon ktlintFormat --no-build-cache)
git add app/shared/src/commonMain/kotlin/com/taldro/app/vm app/shared/src/commonTest/kotlin/com/taldro/app/vm \
  app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt
git commit -m "feat(app): stow surface on ScanViewModel — rename, switch, holder name, rename error, dirty flag"
```

- [ ] **Step 12: testTags, `StowPanel`, the `ScanScreen` Stow branch**

Modify `ui/TestTags.kt` — the Stow row of the README's testTag catalogue, the code node beside the banner, and the rename builder the panel composes (the catalogue lists `tape.row.rename.<n>` under "Tape rows", marked as this task's, because `TapeRowView` does not compose it: the field belongs to the Stow list). Add to `object Tags`, and append the eight constants to `all` (the builder is not listed, per task 1's rule):

```kotlin
    const val STOW_HEADER = "stow.header"
    const val STOW_BOX_NAME = "stow.boxName"
    const val STOW_BOX_PATH = "stow.boxPath"
    const val STOW_COUNT = "stow.count"
    const val STOW_DONE = "stow.done"
    const val STOW_BANNER = "stow.banner"

    /** The `code` of a refused rename, the sibling every error node carries (Global Constraints, testTags). */
    const val STOW_BANNER_CODE = "stow.bannerCode"
    const val STOW_BANNER_SWITCH = "stow.bannerSwitch"

    /** The inline rename of a quick-created row; composed by `StowPanel`, never by `TapeRowView` (4.3). */
    fun tapeRowRename(n: Int) = "tape.row.rename.$n"
```

Create `ui/screens/StowPanel.kt`. Spec 4.3, Stow: a sticky header with the box name and its ancestor path, the running count, this session's rows newest first with an inline rename field on rows that created an item, the banner slot, and **Done** in the thumb zone. Every mutating control is composed only for an editor — Stow cannot be entered as a viewer, so the panel does not re-check the role; it is the sheet's `stowInto` that is hidden (task 8).

Two things the panel owns besides the layout, both about the one moment a scan waits behind the rename field:

- **Back** (spec 4.3: Stow → Done → Idle). The panel carries the `BackHandler`, because the text Back has to discard lives in its rename fields. With nothing queued it calls `onDone`, the same `ScanInput.Done` the button sends, and `stowing()` answers `Idle`. With a scan queued it must not send `ScanInput.Back`: `queued()` answers that with `Idle` and drops the scan and the session both. Nor does it send the `Done` that `queued()` does answer: Back with text in a field is the user throwing that text away, not leaving Stow, so the session has to survive it. It bumps a discard counter every rename field watches — each empties itself and reports clean — and reports clean once itself, so the release does not depend on a field still being composed. Settling the field is what releases the scan (`Queued × FieldSettled`), so one Back always puts the machine back in `Stowing` with the scan's row begun, and a second Back ends the session. Nothing is lost silently: what the Back threw away is the text the user typed and did not save.
- **The controls that are inert while `Queued`.** `queued()` drops a `SwitchInventory`, so the banner's **Switch** is composed disabled rather than left looking live. **Done** is composed disabled too, though `queued()` does answer it (task 7's arm): that answer ends the session *and* pushes the waiting scan into a sheet on the way out, which is what a row's **Open** needs and a surprise for a user who only meant to finish the session — so the panel asks for the field first, and task 7's `QueuedChip` above the panel ("1 scan waiting") is what explains it. The Tape rows' **Open** is the one control the panel cannot disable (task 7's `TapeRowView` takes no `enabled`), and it is why that arm exists at all. The rename field is the other exception and stays editable — settling it is the way out — and its keyboard **Done** holds the name until `queued` is false again, because a `Rename` reduced while `Queued` would be dropped.

The `BackHandler` is not unit-tested: `commonTest` composes nothing (task 11 makes the same point about `ItemBackHandler`). What it calls is tested — `onDone` by `doneAndBackEndStow` and by the flow's `stow.done` tap, `onDirtyChanged(false)` by `aScanBehindTheRenameFieldWaitsAndSettlingTheFieldReleasesItIntoTheSession` — and the two paths are driven by hand on the emulator at the end of this step.

```kotlin
package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import com.taldro.app.job.RefusalReason
import com.taldro.app.net.TaldroError
import com.taldro.app.scan.BoxRef
import com.taldro.app.scan.ScanState
import com.taldro.app.tape.RowEffect
import com.taldro.app.tape.RowId
import com.taldro.app.tape.RowStatus
import com.taldro.app.tape.TapeRow
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.HoldToConfirm
import com.taldro.app.ui.components.TapeRowView
import com.taldro.app.ui.components.ThumbBar

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun StowPanel(
    state: ScanState.Stowing,
    rows: List<TapeRow>,
    count: Int,
    queued: Boolean,
    renameError: TaldroError?,
    holderName: (String) -> String?,
    onDone: () -> Unit,
    onUndo: (RowId) -> Unit,
    onRetry: (RowId) -> Unit,
    onOpen: (String) -> Unit,
    onRename: (RowId, String) -> Unit,
    onSwitch: (String) -> Unit,
    onDirtyChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    // The banner names the newest foreign refusal of this session — the same row the pipeline resubmits (5.9).
    val foreign = remember(rows) {
        rows.firstNotNullOfOrNull { row ->
            (((row.status as? RowStatus.Refused)?.reason) as? RefusalReason.Foreign)?.let { row to it }
        }
    }
    // 4.3, Back. With nothing waiting it is Done: the session ends and the state returns to Idle. With a scan
    // waiting it discards the rename field's unsaved text — the counter empties every field, and the clean report
    // settles the context even when no field is composed any more — which releases the scan into Stowing. It never
    // sends `ScanInput.Back`: `Queued × Back` answers Idle and drops the scan and the session both (5.9).
    // Saved, not merely remembered: the fields save the discard they answered, so a rotation must not take the
    // counter back behind them.
    var discard by rememberSaveable { mutableIntStateOf(0) }
    BackHandler(enabled = true) {
        if (queued) {
            discard++
            onDirtyChanged(false)
        } else {
            onDone()
        }
    }
    Column(modifier.fillMaxSize()) {
        StowHeader(state.box, count)
        LazyColumn(Modifier.weight(1f), reverseLayout = false) {
            itemsIndexed(rows, key = { _, row -> row.id.value }) { n, row ->
                Column {
                    TapeRowView(row = row, position = n, onUndo = onUndo, onRetry = onRetry, onOpen = onOpen)
                    val holder = (row.status as? RowStatus.Refused)?.reason
                    if (holder is RefusalReason.TagTaken) {
                        Text(holderName(holder.holderId) ?: row.label, style = MaterialTheme.typography.bodySmall)
                    }
                    if (row.effects.any { it is RowEffect.Created } && row.status == RowStatus.Done) {
                        RenameField(
                            position = n,
                            row = row,
                            queued = queued,
                            discard = discard,
                            onRename = onRename,
                            onDirtyChanged = onDirtyChanged,
                        )
                    }
                }
            }
        }
        ThumbBar {
            when {
                // `ErrorBanner` tags itself and its code node; a refused name is fixed in the field, not retried.
                renameError != null ->
                    ErrorBanner(error = renameError, tag = Tags.STOW_BANNER, codeTag = Tags.STOW_BANNER_CODE)
                foreign != null ->
                    ForeignBanner(foreign.first, foreign.second, enabled = !queued, onSwitch = onSwitch)
            }
            // Shown and disabled while a scan waits: finishing here would push that scan into a sheet as the
            // session ends (`Queued × Done`), so the panel asks for the field first and the chip says why (5.9).
            Button(
                onClick = onDone,
                enabled = !queued,
                modifier = Modifier.testTag(Tags.STOW_DONE),
            ) { Text("Done") }
        }
    }
}

/** "Scanning into <box>" with the ancestor path and the running count of 4.3; `count` is Done + Undoing. */
@Composable
private fun StowHeader(box: BoxRef, count: Int) {
    Column(Modifier.fillMaxWidth().testTag(Tags.STOW_HEADER)) {
        Text(box.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.testTag(Tags.STOW_BOX_NAME))
        Text(
            text = if (box.path.isEmpty()) "Top level" else box.path.joinToString(" › "),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag(Tags.STOW_BOX_PATH),
        )
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.displayMedium,
            modifier = Modifier.testTag(Tags.STOW_COUNT),
        )
    }
}

/** 11.1: the API cannot move an item between inventories, so the only offer is to switch and scan again.
 *  `enabled` is false while a scan waits: `queued()` drops a `SwitchInventory`, so the offer would do nothing. */
@Composable
private fun ForeignBanner(
    row: TapeRow,
    reason: RefusalReason.Foreign,
    enabled: Boolean,
    onSwitch: (String) -> Unit,
) {
    val match = reason.matches.first()
    Column(Modifier.fillMaxWidth().testTag(Tags.STOW_BANNER)) {
        Text("${row.label} is in ${match.inventory.name}")
        HoldToConfirm(
            label = "Switch",
            onConfirm = { onSwitch(match.inventory.id) },
            modifier = Modifier.testTag(Tags.STOW_BANNER_SWITCH),
            enabled = enabled,
        )
    }
}

/** The optional inline rename of a quick-created row (4.3). While it holds input the ScanContext is dirty,
 *  so a scan queues instead of racing the keyboard (5.9); `onDirtyChanged(false)` on save, cancel (the field
 *  emptied), Back and loss, and that is what releases a queued scan. It is the one control the panel leaves
 *  live while a scan waits, because settling it is the way out. */
@Composable
private fun RenameField(
    position: Int,
    row: TapeRow,
    queued: Boolean,
    discard: Int,
    onRename: (RowId, String) -> Unit,
    onDirtyChanged: (Boolean) -> Unit,
) {
    var text by rememberSaveable(row.id.value) { mutableStateOf("") }
    var pending by rememberSaveable(row.id.value) { mutableStateOf<String?>(null) }
    // The discard this field has already answered. It starts caught up, so a field composed after a Back — a row
    // the next scan creates — never wipes itself, and it is saved with the text, so a row scrolled out of the lazy
    // list and back keeps what was typed since.
    var discarded by rememberSaveable(row.id.value) { mutableIntStateOf(discard) }
    DisposableEffect(row.id.value) { onDispose { onDirtyChanged(false) } }
    // Back with a scan waiting: throw away what was typed and report clean.
    LaunchedEffect(discard) {
        if (discard > discarded) {
            discarded = discard
            text = ""
            pending = null
            onDirtyChanged(false)
        }
    }
    // `Queued` drops a `Rename` (5.9), so a saved name waits until the field's own release has put the machine back
    // in `Stowing`. With no scan waiting this runs on the next composition, so the ordinary save is unchanged.
    LaunchedEffect(queued, pending) {
        val name = pending
        if (!queued && name != null) {
            pending = null
            onRename(row.id, name)
        }
    }
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            onDirtyChanged(it.isNotEmpty())
        },
        label = { Text("Name it") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(
            onDone = {
                // Clean first, then the name: settling sends the queued scan back into `Stowing`, and the rename
                // rides on that state rather than on the `Queued` that would drop it.
                if (text.isNotBlank()) pending = text
                onDirtyChanged(false)
            },
        ),
        modifier = Modifier.fillMaxWidth().testTag(Tags.tapeRowRename(position)),
    )
}
```

Modify `ui/screens/ScanScreen.kt` — the third mode of 4.3. Task 7's `ScanScreen` is the wrapper that owns the root `Box` carrying `scan.root`; keep its signature and that `Box` exactly as they are, and replace only the `Box`'s content — the single `ScanIdleContent(...)` call — so the `Box` composes the Stow panel while Stow is on and the idle body otherwise. Stow is on in `Stowing` and in `Queued(resume = Stowing)`: a scan that arrives while the rename field holds text waits behind it with no row (5.6, 5.9), and the panel stays up with task 7's `QueuedChip` ("1 scan waiting"), so the waiting scan is visible and the field's save or clear releases it. Both states reach the panel through one `if`, at one call site: two `when` arms would be two composition groups, and moving from one to the other would dispose the panel — the rename field's text with it, and its `DisposableEffect` would release the scan the moment it queued. `scan.state` lives inside `ScanIdleContent`, so the Stow branch composes its own debug node (the two branches never share the screen, so the tag is still on one node); it renders the state itself, so it reads `Queued` while a scan waits. That same `state is ScanState.Queued` is the panel's `queued` flag, which disables **Done** and the banner's **Switch** and arms the panel's `BackHandler` on the discard path (the flag is read as a boolean, never smart-cast: `state` is a delegated property). **Open** inside Stow settles the field and then sends `Done`, so the session is over before the navigation and a scan on the opened item takes the ordinary sheet path — spec 4.3 requires exactly that, so no scan is re-parented by a `StowController` the user can no longer see. It is the one control the panel cannot disable while a scan waits (task 7's `TapeRowView` composes it and takes no `enabled`), so both of its calls have to be safe in either order. `FieldSettled` travels the pipeline's event channel while `Done` is reduced directly (task 7's `input`), so nothing orders the two against each other, and task 7's `Queued × Done` arm is what makes the order stop mattering: reduced first, the `Done` ends the session and releases the waiting scan in one transition; reduced after the release, it ends the `Stowing` that release restored. Either way the machine is `Idle` by the time the released scan reaches the drain, so it opens a sheet instead of being stowed. `vm.setDirty(false)` still goes first, because it is the call that writes the context clean: a scan released against a context still marked dirty would only queue again (step 11). The navigation itself is `onOpenItem`, the Tape rows' **Open** that task 7 left at its `{}` default until task 11 gives `ItemRoute` a destination (calling the navigator directly would throw in `NavHostController.navigate` until then). The dirty flag goes to `vm::setDirty` (step 11), which writes `AppGraph.scanContext` in the same call that sends `FieldSettled`. The body of `ScanScreen` becomes:

```kotlin
    val state by vm.state.collectAsStateWithLifecycle()
    // 5.9: a scan queued behind the rename field keeps the Stow session it interrupted, and so keeps the panel.
    val stow =
        when (val s = state) {
            is ScanState.Stowing -> s
            is ScanState.Queued -> s.resume as? ScanState.Stowing
            else -> null
        }
    Box(modifier = modifier.fillMaxSize().testTag(Tags.SCAN_ROOT)) {
        if (stow != null) {
            val rows by vm.stowRows.collectAsStateWithLifecycle()
            val count by vm.stowCount.collectAsStateWithLifecycle()
            val renameError by vm.renameError.collectAsStateWithLifecycle()
            Column(modifier = Modifier.fillMaxSize()) {
                if (debug) {
                    // Renders ScanState.name verbatim, as ScanIdleContent does in every other mode (9.1).
                    Text(text = state.name, modifier = Modifier.testTag(Tags.SCAN_STATE))
                }
                if (state is ScanState.Queued) QueuedChip()
                StowPanel(
                    state = stow,
                    rows = rows,
                    count = count,
                    queued = state is ScanState.Queued,
                    renameError = renameError,
                    holderName = vm::holderName,
                    onDone = { vm.input(ScanInput.Done) },
                    onUndo = vm::undoRow,
                    onRetry = vm::retryRow,
                    onOpen = { id ->
                        vm.setDirty(false)       // writes the context clean, then settles the field
                        vm.input(ScanInput.Done) // 4.3: ends the session, releasing the scan if one is waiting
                        onOpenItem(id)
                    },
                    onRename = vm::rename,
                    onSwitch = vm::switchInventory,
                    onDirtyChanged = vm::setDirty,
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            ScanIdleContent(
                vm = vm,
                navigator = navigator,
                debug = debug,
                notice = notice,
                onDismissNotice = onDismissNotice,
                onCamera = onCamera,
                onBrowse = onBrowse,
                onSettings = onSettings,
                onOpenItem = onOpenItem,
            )
        }
    }
```

with the import `com.taldro.app.scan.ScanInput`; `Box`, `Column`, `Text`, `fillMaxSize`, `testTag`, `getValue`, `collectAsStateWithLifecycle`, `ScanState` and `QueuedChip` are already imported by task 7's file, and `StowPanel` is in the same package. `ScanIdleContent` and every other function in the file stay as task 7 left them. Build and check the tags by hand on the emulator before the flow does it:

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow/app
./gradlew --no-daemon ktlintFormat --no-build-cache
./gradlew --no-daemon :androidApp:installDebug
ANDROID_HOME="$(sed -n 's/^sdk\.dir=//p' local.properties)"
"$ANDROID_HOME/platform-tools/adb" shell am start -n com.taldro.app.debug/com.taldro.app.android.MainActivity
```

Expected: `BUILD SUCCESSFUL` twice, the app on the emulator. Sign in by hand, scan a box tag through
`"$ANDROID_HOME/platform-tools/adb" shell am broadcast -a com.taldro.app.debug.SCAN --es tag e2e-box-a -p com.taldro.app.debug`,
tap **Stow into**, and confirm the header, the count and **Done** appear. Then scan an unknown tag the same way (`--es tag e2e-manual-1`), type a few letters into the rename field its row grows, and scan a second unknown tag (`--es tag e2e-manual-2`): the panel stays, `scan.state` reads `Queued`, the "1 scan waiting" chip shows, **Done** is greyed out and the rename field still takes typing; press the keyboard's **Done** and the chip goes, the second tag gets its row, and the first row takes the name. Anything missing here is a wiring bug the flow would only report as a timeout.

Then the two Back paths, which no unit test can reach (`"$ANDROID_HOME/platform-tools/adb" shell input keyevent 4`, or the emulator's Back). Queue a scan again — type into a rename field, scan `--es tag e2e-manual-3` — and press Back: the typed text goes, the chip goes, the queued tag gets its row and the panel is still up in `Stowing`. If the soft keyboard is up the first Back only closes it, as it does anywhere on Android, and the next one reaches the panel. Press Back once more with nothing queued: `scan.state` reads `Idle`, the panel is gone and the rows stay in the Tape — the same end the **Done** button reaches. A third Back leaves the app, which is the system's own behaviour and is handled by nothing in this task.

Last, a Tape row's **Open** with a scan queued — the path no unit test composes. The Back above ended the session, so enter Stow again (`--es tag e2e-box-a`, **Stow into**), scan `--es tag e2e-manual-4` for a row with a rename field, type into it, scan `--es tag e2e-manual-5` so the chip appears, and tap row 0's **Open**. `onOpenItem` is still `{}` here, so nothing navigates, but the panel must go: `scan.state` reads `Resolved.Unknown` — the released `e2e-manual-5` on its own sheet — and the Tape has no row for it. A panel that stays up, or a row that appears for `e2e-manual-5`, means `queued()` has no `Done` arm, which step 1 greps for and step 7 repairs.

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow
git add app/shared/src/commonMain/kotlin/com/taldro/app/ui
git commit -m "feat(app): stow panel with header, session rows, rename field and the foreign banner"
```

- [ ] **Step 13: `08-rapid-add.yaml`**

Create `app/e2e/flows/08-rapid-add.yaml`. The drive and the assertions are spec 9.4's row for `08`; the fixtures and variables are 9.5's. Rows are newest first, so `tape.row.status.0` is the last scan of the session. Each scan is followed by the assertion of its own row before the next `openLink`, which both makes the flow deterministic and keeps consecutive scans well outside the 1500 ms dedupe window.

```yaml
appId: com.taldro.app.debug
env:
  FORCE_NO_INDEX: "false"
---
- runFlow: subflows/sign-in.yaml

# Enter Stow on box A
- openLink: taldro-debug://scan?tag=${E2E_TAG_BOX_A}
- extendedWaitUntil:
    visible:
      id: "resolve.variant"
      text: "Here"
    timeout: 10000
- tapOn:
    id: "resolve.stowInto"
- extendedWaitUntil:
    visible:
      id: "stow.header"
    timeout: 10000
- assertVisible:
    id: "scan.state"
    text: "Stowing"
- assertVisible:
    id: "stow.count"
    text: "0"

# 1. a live item at the root -> Done
- openLink: taldro-debug://scan?tag=${E2E_TAG_ITEM_A}
- extendedWaitUntil:
    visible:
      id: "tape.row.status.0"
      text: "Done"
    timeout: 15000

# 2. an item two levels down -> Done (moving up into A is not a cycle)
- openLink: taldro-debug://scan?tag=${E2E_TAG_ITEM_IN_B}
- extendedWaitUntil:
    visible:
      id: "tape.row.status.0"
      text: "Done"
    timeout: 15000

# 3. an unknown tag -> quick-created "Untitled" in the box, with a rename field
- openLink: taldro-debug://scan?tag=e2e-stow-${RUN_ID}
- extendedWaitUntil:
    visible:
      id: "tape.row.status.0"
      text: "Done"
    timeout: 15000
- assertVisible:
    id: "tape.row.rename.0"

# 4. the box itself -> Refused(Self), no call
- openLink: taldro-debug://scan?tag=${E2E_TAG_BOX_A}
- extendedWaitUntil:
    visible:
      id: "tape.row.status.0"
      text: "Refused"
    timeout: 15000

# 5. a trashed item -> restored, then moved, in one row
- openLink: taldro-debug://scan?tag=${E2E_TAG_TRASHED_STOW}
- extendedWaitUntil:
    visible:
      id: "tape.row.status.0"
      text: "Done"
    timeout: 15000

# 6. an item in another inventory -> Refused(Foreign) with the Switch banner
- openLink: taldro-debug://scan?tag=${E2E_TAG_OTHER}
- extendedWaitUntil:
    visible:
      id: "tape.row.status.0"
      text: "Refused"
    timeout: 15000
- assertVisible:
    id: "stow.banner"
- assertVisible:
    id: "stow.bannerSwitch"

# The session: six rows, four of them Done; nothing failed, so no Retry anywhere
- assertVisible:
    id: "stow.count"
    text: "4"
- assertVisible:
    id: "tape.row.status.1"
    text: "Done"
- assertVisible:
    id: "tape.row.status.2"
    text: "Refused"
- assertVisible:
    id: "tape.row.status.3"
    text: "Done"
- assertVisible:
    id: "tape.row.status.4"
    text: "Done"
- assertVisible:
    id: "tape.row.status.5"
    text: "Done"
- assertNotVisible:
    id: "tape.row.retry.0"
- assertNotVisible:
    id: "tape.row.retry.1"
- assertNotVisible:
    id: "tape.row.retry.2"
- assertNotVisible:
    id: "tape.row.retry.3"
- assertNotVisible:
    id: "tape.row.retry.4"
- assertNotVisible:
    id: "tape.row.retry.5"

# Undo one Done row: the server answers before the count moves
- tapOn:
    id: "tape.row.undo.1"
- extendedWaitUntil:
    visible:
      id: "tape.row.status.1"
      text: "Undone"
    timeout: 15000
- assertVisible:
    id: "stow.count"
    text: "3"

# Done ends the session; the rows stay in the Tape
- tapOn:
    id: "stow.done"
- extendedWaitUntil:
    visible:
      id: "scan.state"
      text: "Idle"
    timeout: 10000
- assertNotVisible:
    id: "stow.header"

# A second session starts at 0, and box A inside box B is a cycle
- openLink: taldro-debug://scan?tag=${E2E_TAG_BOX_B}
- extendedWaitUntil:
    visible:
      id: "resolve.variant"
      text: "Here"
    timeout: 10000
- tapOn:
    id: "resolve.stowInto"
- extendedWaitUntil:
    visible:
      id: "stow.header"
    timeout: 10000
- openLink: taldro-debug://scan?tag=${E2E_TAG_BOX_A}
- extendedWaitUntil:
    visible:
      id: "tape.row.status.0"
      text: "Refused"
    timeout: 15000
- assertVisible:
    id: "stow.count"
    text: "0"
- takeScreenshot: stow-second-session
```

The flow asserts nothing on copy: every selector is an `id:`, and the texts asserted are the debug nodes' verbatim state (`ScanState.name`, the `RowStatus` class name) and the count. The `tape.row.rename.0` assertion is the one place the panel's own control is named; the rename itself is covered by `ScanViewModelTest`, because typing into that field makes the context dirty and would queue the next scan.

- [ ] **Step 14: Lint, the whole unit suite, commit**

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow/app
./gradlew --no-daemon ktlintFormat --no-build-cache
./gradlew --no-daemon ktlintCheck detekt
./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:testDebugUnitTest :shared:compileCommonMainKotlinMetadata
```

Expected: `BUILD SUCCESSFUL` three times. `ktlintFormat` runs alone because nothing orders it before `ktlintCheck` — under `org.gradle.parallel=true` one invocation can run the check first and fail on a line the format was about to rewrite — and without the build cache, because a cache hit restores the format task without rewriting a file. ktlint reads `app/.editorconfig` (`max_line_length = 120`) for `.kt` **and** `.kts`, so a wrapped-by-hand line that `ktlintFormat` cannot fix is reported by `ktlintCheck` with its file and column — fix it rather than raising the limit. No Gradle script is edited by this task; if one is, no line in it may exceed 120 characters either.

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow
git add app/e2e/flows/08-rapid-add.yaml
git commit -m "test(app): rapid-add flow over the stow session, undo and the cycle refusal"
```

- [ ] **Step 15: Gate**

The gate of the task index, executed and pasted into the PR description. `08` is one of the two flows the runner re-runs in pass 2 (`FORCE_NO_INDEX=true` against a freshly seeded inventory), so `--flows 08` runs both index modes on its own.

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow
app/e2e/run.sh --flows 08
```

Expected: the instrumented tests green, `08-rapid-add` passing in pass 1 and again in pass 2 — task 3's runner writes `app/e2e/out/<RUN_ID>/maestro-pass1.xml` and `maestro-pass2.xml`, with each pass's screenshots in `maestro-pass1/` and `maestro-pass2/` beside them — and `[e2e] run <RUN_ID>: OK`. What each mode proves: pass 1 runs every scan through the local `TagIndex` (the `Self`, `AlreadyThere` and `Cycle` guards answer without a call), pass 2 disables it, so the same six rows must come back from the server — the cycle row then arrives as the API's 409 `cycle`, which is the row-5 path `StowControllerTest` covers with `forceNoIndex = true`.

Then the four unit gates, each named in the task index row:

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow/app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.job.StowControllerTest' \
  --tests 'com.taldro.app.job.ControllerMatrixTest' --tests 'com.taldro.app.scan.ScanMachineStowTest' \
  --tests 'com.taldro.app.scan.ScanPipelineStowTest' --tests 'com.taldro.app.vm.ScanViewModelTest'
./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:testDebugUnitTest
```

Expected: `BUILD SUCCESSFUL`; `StowControllerTest` 17, `ScanMachineStowTest` 9, `ScanPipelineStowTest` 10, `ScanViewModelTest` 8 and the extended matrix, 0 failures, and the whole suite green afterwards. Open the PR from the worktree root, where `app/e2e/out` is:

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow
git push -u origin app-09-stow
RUN_ID_DONE="$(ls app/e2e/out | tail -1)"
gh pr create --title "feat(app): stow" --body-file - <<EOF
## What
Task 9 of docs/superpowers/plans/2026-09-11-taldro-app: \`StowController\` (the eleven rows of spec 5.7) and its \`ControllerFactory\` arm, \`ScanInput.SessionStarted\` with its \`Stowing\` row, the pipeline wiring on top of task 7's (the Tape session begun inline in the reduction that enters \`Stowing\`, the refused tag resubmitted with the Switch command, rename errors on \`rowErrors\`), \`ScanViewModel.switchInventory\` / \`holderName\` / \`renameError\`, the trimmed \`rename\` and \`setDirty\` (the rename field's dirty flag written into \`AppGraph.scanContext\` before \`FieldSettled\`), \`StowPanel\` with the Stow mode of \`ScanScreen\` (kept up while a scan waits behind the rename field — with the queued chip, with **Done** and the banner's **Switch** shown disabled, and with the field still editable) and the panel's \`BackHandler\` (Back ends the session through \`Done\`, then \`Idle\`; with a scan waiting it discards the field's unsaved text instead, which settles the field and releases the scan), the \`stow.*\` testTags, and \`app/e2e/flows/08-rapid-add.yaml\`.

## Verified
- \`:shared:testDebugUnitTest\` — StowControllerTest 17, ControllerMatrixTest (seven entries), ScanMachineStowTest 9, ScanPipelineStowTest 10, ScanViewModelTest 8; whole suite 0 failures
- \`ktlintCheck\`, \`detekt\`, \`:shared:compileCommonMainKotlinMetadata\` — BUILD SUCCESSFUL
- \`app/e2e/run.sh --flows 08\` RUN_ID ${RUN_ID_DONE} against staging: pass 1 (index on) and pass 2 (\`FORCE_NO_INDEX=true\`) both green; screenshots attached from app/e2e/out/${RUN_ID_DONE}/maestro-pass1/ and maestro-pass2/
- session 1: \`stow.count\` 4, rows Refused/Done/Refused/Done/Done/Done, no Retry on any row, undo of row 1 → count 3; session 2: cycle Refused, count 0
- by hand on the emulator (step 12; \`commonTest\` composes nothing, so the \`BackHandler\` has no unit test): a scan queued behind the rename field greys out **Done** and leaves the field live, Back discards the typed text and releases the scan into the session, a second Back ends the session at \`Idle\` with the rows kept, and a row's **Open** with a scan queued ends the session and leaves the released scan on its own sheet

## Left out
The camera mode of \`ScanScreen\` (task 12) and Browse's scan-to-pick (task 10). A Stow row's **Open** ends Stow — releasing a scan waiting behind the rename field in the same transition — and hands the id to \`ScanScreen\`'s \`onOpenItem\`, which navigates once task 11 gives \`ItemRoute\` its destination. Physical NFC is untested: every scan here comes through the debug injector.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
EOF
gh pr checks "$(gh pr view --json url -q .url)" --watch --fail-fast
```

Expected: the `app` job green on the PR. The task is done when it is.

## Plan defects found

1. **`ScanEffect.Rename(row, itemId, name)` could not be emitted by a pure reducer, and the README's `ScanPipeline` could not perform it.** The machine never sees a row's `itemId` — only the Tape has it — and the README's pipeline constructor (copied from spec 5.6) held no `ItemRepository`. **Task 7 fixed both** — it ships `ScanEffect.Rename(row, name)`, performs it on the drain, and takes `items: ItemRepository` as one of five trailing constructor parameters — and the README's `scan` block now records that shape. An earlier draft of this file claimed the same two changes as its own, which would have been a second, conflicting edit to two files task 7 owns; this task only adds the error surface (`rowErrors`) to task 7's performer. Likewise `SessionId.PENDING`: task 7 declares it as `SessionId(0)` in `tape/TapeRow.kt`, and this file's earlier `SessionId(-1)` was a second declaration of one constant with two values.
2. **`TapeRow` keeps no `ScanSource`, so no row can rebuild the `ScannedTag` the plan asks for twice.** `SessionCommand.SwitchInventory.resubmit` is a `ScannedTag`, and 5.6 says Retry "re-resolves the row's `tag`" while the README's `ScanState` note says Retry "keeps the source"; `TapeRow` stores `tag: String` and `at: Instant` only. This task keeps the accepted `ScannedTag` in the pipeline's own `rowScans` map, which lives and dies with the Tape (`reset()` clears it, and the callers of 6.2 always pair `reset()` with `Tape.clear()`). The alternative — a `source: ScanSource` field on `TapeRow` and a `ScannedTag` parameter on `Tape.begin` — is task 7's to take; if it does, delete `rowScans` and read the row.
3. **The README's `ScanViewModel` cannot report a dirty field the way the README requires.** Its rule for `ScanContext.dirty` is that a screen with unsaved input writes `AppGraph.scanContext` itself, so the flag is clean before `FieldSettled` is sent, and that `StowPanel`'s `onDirtyChanged` is wired the same way; but the `ScanViewModel` it declares holds no `scanContext`, and `ScanScreen`, which composes the panel, has nothing but `vm`. This task appends `scanContext: MutableStateFlow<ScanContext>` to the constructor, passes it from `AppGraph`, and adds `setDirty(dirty)` (step 11); the README's `vm` block should carry both. A scan that arrives while the rename field holds text reduces to `Queued(resume = Stowing)`, and the README's `ScanScreen` note gives that state no UI: a branch on `Stowing` alone would drop the panel, and the field with it, while the scan waits behind that field. The Stow branch covers both states at one call site, with the queued chip (step 12).
4. **Back was implemented by no task, and the row 5.9 would have sent it to is destructive.** Spec 4.3 has Back end Stow through `Done` and then `Idle`, but nothing in the plan ever composed a handler, so Back fell through to the NavHost and left the panel up; and task 7's `queued()` answers `ScanInput.Back` with `Idle`, which throws away the queued scan and the Stow session together — the opposite of 5.6's "no accepted scan is lost". This task composes the panel's `BackHandler` on task 8's `org.jetbrains.compose.ui:ui-backhandler` (step 12) and splits the two cases: nothing waiting → `Done` → `Idle`; a scan waiting → discard the rename field's unsaved text, which settles the field and releases the scan into `Stowing`, leaving Back to end the session on the next press. `ScanInput.Back` is never sent from the panel. The same `Queued` rows are why the banner's **Switch** is composed disabled and a saved rename is held until the state is `Stowing` again; **Done** is composed disabled for the reason defect 5 gives. Spec 4.3 and the 5.9 table now carry all three; the README's `ScanScreen` note should too.
5. **`queued()` dropped the `Done` that a Tape row's Open has to send.** Spec 4.3 has **Open** inside Stow end the session first, so nothing is re-parented by a controller the user can no longer see; task 7's `queued()` answered every input but `FieldSettled`, `Dismiss` and `Back` with the state unchanged, and its `FieldSettled` travels the pipeline's event channel while a `Done` is reduced directly — so the two calls **Open** makes are not ordered against each other, and the `Done` could be dropped against `Queued` while the release that followed stowed the waiting scan into a session whose panel had gone. Task 7 now answers it — `Queued(resume = Stowing) × Done → Idle` carrying `BeginRow(tag, null)`, so the scan resolves into a sheet whichever side of it the settle lands on — and this task greps for that arm in step 1 and repairs it in step 7 if it is missing; `ScanMachineStowTest.doneWhileAScanWaitsReleasesItAndEndsTheSession` and `ScanViewModelTest.openWhileAScanWaitsEndsTheSessionAndTheReleasedScanTakesTheSheet` pin both halves. Spec 5.9's old joint `Queued(tag, resume = Stowing) × Done, SwitchInventory` row has since been split, and 4.3 rewritten to match: `SwitchInventory` is dropped, `Done` is answered, and both controls stay composed disabled for the reason step 12 gives, while a Tape row's **Open** stays enabled.
