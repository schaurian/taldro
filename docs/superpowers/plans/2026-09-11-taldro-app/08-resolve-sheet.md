# Task 8: ResolveSheet and one-shot controllers

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/job/MoveController.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/job/RestoreController.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/job/CreateController.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/job/QuantityController.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/job/LinkTagController.kt`
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ResolveSheet.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/QuantityStepper.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/HoldToConfirm.kt`
- Create: `app/e2e/flows/06-link-unknown-tag.yaml`
- Modify: `app/gradle/libs.versions.toml` (one `[libraries]` alias, `compose-ui-backhandler`), `app/shared/build.gradle.kts` (one `commonMain` dependency line), `app/shared/src/commonMain/kotlin/com/taldro/app/job/ControllerFactory.kt` (the five one-shot arms of the `open class` task 7 shipped, plus the outcome helpers every controller shares), `app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanMachine.kt` (only the six sheet-row amendments task 7 left open: `TrashedHere × Open`, the `Create` trim and blank guard, the `Unknown → Here` tag check, `Unknown × ContextChanged`, `Resolved.* × Scanned` over a dirty context, and `Queued(resume = Resolved.Unknown) × Create`), `app/shared/src/commonMain/kotlin/com/taldro/app/vm/ScanViewModel.kt` (only `SheetModel.queued` and the one `Queued` arm of the private `model()`), `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt` (the `resolve.*` constants and `resolveMatch`), `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TaldroApp.kt` (the body and parameters of task 7's `ResolveSheetHost`, its `BackHandler` and drag handle, the `ScanContext.dirty` report it makes, and the scan navigation collector)
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanPipeline.kt` — one field, one guard and one `try/finally`, so `StartAutoDismiss` cannot re-arm the 8 s timer while a sheet write is running (spec 4.4). Task 7's `Perform`, `FetchPath` and `SendCommand` arms are verified and left alone; step 10 does both.
- Modify only if task 7 merged without it (step 1 greps): `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ScanScreen.kt` — the single `QueuedChip()` call in `ScanIdleContent`, guarded so the screen underneath draws no chip while the queued scan resumes into a sheet. The sheet owns that chip (step 13), and `scan.queuedChip` belongs to one node.
- Test: `app/shared/src/commonTest/kotlin/com/taldro/app/job/ControllerMatrixTest.kt` (new), `app/shared/src/commonTest/kotlin/com/taldro/app/job/LinkTagControllerTest.kt` (new); append `class ScanMachineSheetTest` to `app/shared/src/commonTest/kotlin/com/taldro/app/scan/ScanMachineTest.kt`, `class ScanPipelineSheetTest` to `app/shared/src/commonTest/kotlin/com/taldro/app/scan/ScanPipelineTest.kt`, one case to `app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt`, three assertions to `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/SmokeTest.kt`

**Interfaces:**
- Consumes (names exactly as the README's Shared interfaces and Test harness interface give them; where task 2's generated client differs from a model name below, the generated name wins and this file is corrected):
  - `scan` (tasks 5–7): `Resolution.Here(tag, item, inventory, elsewhere)`, `TrashedHere(tag, item, inventory)`, `Elsewhere(tag, match)`, `Several(tag, matches)`, `Unknown(tag)`, `Failed(tag, error, guess)`, `val Resolution.variantName`; `ScannedTag(value, source, at)`, `ScanSource`; `ScanState.Idle / Resolving / Provisional(seq, tag, guess, silent) / Resolved(tag, resolution, pendingQuantity) / Failed(tag, error, guess) / Queued(tag, resume: ScanState)`; `ScanInput.Open / CheckOut / PutInBox / StowInto / Quantity(delta) / QuantityFlush / Restore / Switch / Pick(n) / Create(name) / Attach / Retry / Dismiss / Back / Scanned(seq, tag, context, row, guess) / Performed(row, outcome) / ItemRefreshed(item, inventory: InventorySummary?, path: List<String>? = null) / ContextChanged(context) / FieldSettled` — `ItemRefreshed` carries the active inventory because task 7 added it (its "Deviations" line), and the ancestor names the pipeline reads off the single-item GET's `ItemDetail` before `toItem()`; `item` and `inventory` have no default, so both are always passed, and this task never passes `path`; `ScanEffect.Perform(ref, resolution, row) / FetchPath(itemId) / SendCommand(command) / BeginRow(tag, ref: JobRef?) / OpenItem(itemId) / PickMoveTarget(itemId) / PickAttachTarget(tag) / StartAutoDismiss / CancelAutoDismiss / StartQuantityTimer / Haptic(feedback)`; `Transition(state, effects)`; `ScanMachine.reduce(state, input)`; `ScanPipeline.state`, `status`, `submit`, `input`, `perform`, `navigation: SharedFlow<ScanEffect>`; `ScanContext(host, itemOnTop, dirty, pickMoveOf, pickAttachTag)`, `ScanHost`.
  - `tape` / `job` (task 7): `JobController { val ref; suspend fun onResolution(r): RowOutcome }`, `open class ControllerFactory(protected val items, protected val index, protected val active) { open fun from(ref): JobController }` — `open`, `protected` and the `open fun` are load-bearing: task 7's `ScanPipelineTest.TestControllers` subclasses it and reads `items`, so this task keeps all three; `JobKind`, `RefusalReason.Self / AlreadyThere / Cycle / Foreign(matches) / Viewer / TagTaken(holderId)`, `RowOutcome(status, effects, label, itemId, thumbUrl)`, `RowStatus.Pending / Done / Failed(error, retryable) / Refused(reason) / Undoing / UndoFailed / Undone`, `RowEffect.Moved / Created / Restored / Linked / Quantity`, `JobRef.Move(itemId, targetParentId) / Restore(itemId) / Link(itemId) / Create(name, parentId) / Quantity(itemId, from, to) / Stow(box)`, `RowId`, `Tape.rows`.
  - `repo` / `index` / `images` (task 6): `ItemRepository.get(id): ApiResult<ItemDetail>`, `move(id, parentId)`, `create(body: CreateItem)`, `setQuantity(id, quantity)`, `addTag(id, tag)`, `restore(id)` — every write answers `ApiResult<ItemDto>`; `fun ItemDetail.toItem(): ItemDto` in `com.taldro.app.repo`, a field-by-field copy that takes no `Json`; `TagIndex.byId(itemId): IndexEntry?`, `isDescendant(itemId, ofId): Boolean`; `ItemDto.thumbRef(): ImageRef?` and `ImageRef(path)` in `com.taldro.app.images`.
  - `auth` (tasks 3, 4): `ActiveInventory.current: StateFlow<InventorySummary?>`; `val InventorySummary?.canEdit: Boolean`; `SessionCommand.SwitchInventory(inventoryId, resubmit: ScannedTag?)`.
  - `net` (task 2): `ApiResult.Ok(value, requestId)` / `Err(error)`; `TaldroError.Cycle / TagTaken(tag, itemId, …) / NotTrashed / NotFound(resource, …) / Validation(fields, …) / Timeout / Network / Server / Overflow`, `TaldroError.code`.
  - `ui` (tasks 1, 4, 7): `Tags` with `all`; `Typography.itemName`, `.body`, `.tagMono`; `MaterialTheme.extended` (`live`, `trashed`, `unknown`, `refused`, and their containers); `@Composable fun ErrorBanner(error: TaldroError, tag: String, codeTag: String, modifier: Modifier = Modifier, retryTag: String? = null, onRetry: (() -> Unit)? = null)` — the caller passes the error whole; the banner renders its message and, on the `codeTag` node, its `code`; `@Composable fun ProgressHairline(visible: Boolean, modifier: Modifier = Modifier)` — the sheet composes it only where it shows, always with `visible = true`; `@Composable fun QueuedChip(modifier: Modifier = Modifier)` ("1 scan waiting"), which tags itself `scan.queuedChip` — the sheet reuses it for a scan waiting behind the surface it interrupted, and it is the only node that carries the tag while a sheet is up: task 7's `ScanIdleContent` composes the chip only while the `Queued` state's `resume` is **not** a `ScanState.Resolved`, because the sheet sits over that screen in the same `Box` and is the surface the scan will resume into, and the Stow panel that also composes it (task 9) never shares the screen with the sheet (step 1 checks the guard); `ScanViewModel.sheet: StateFlow<SheetModel?>` and `SheetModel(state, path, writesEnabled, viewer, error)`, whose private `model(state, inventory, error)` step 9g gives its one `Queued` arm, `ScanViewModel.input(i)`; `@Composable fun ResolveSheetHost(sheet: SheetModel?, vm: ScanViewModel)` in `com.taldro.app.ui` (`TaldroApp.kt`), whose empty body this task replaces, and `ScanContextProvider(graph, nav)` beside it, which writes the half of `AppGraph.scanContext` the back stack decides (`host`, `itemOnTop`, the pick modes) and forwards every change of the context, whoever wrote it, as `ContextChanged`; `AppGraph.scanViewModel`, `.pipeline`, `.images: ImageLoader?`, `.scanContext: MutableStateFlow<ScanContext>` — the README's rule for reporting `ScanContext.dirty`: a screen with unsaved input writes the flag there itself, then sends `FieldSettled` when it clears (task 11's `ItemViewModel` does the same); `BrowseRoute(parentId, pickMoveOf, pickAttachTag)` (task 3's route; its destination is task 10's). This task calls no `Navigator` method: `MainNavHost` declares no `ItemRoute` destination before task 11 and no `BrowseRoute` one before task 10, so tasks 11 and 10 hand `openItemFromScan` and `openBrowse` to the collector this task produces.
  - Generated models (task 2): `ItemDto` (`id`, `name`, `parentId`, `quantity`, `tags`, `deletedAt`), `ItemDetail` (`ItemDto`'s fields flattened plus `path`, what `ItemRepository.get` answers), `CreateItem(name, parentId, tags)` (POST) and `UpdateItem(name, parentId, tags, quantity)` (PATCH) — there is no `ItemWrite`, `InventorySummary` (`id`, `name`, `role`), `LookupMatch(inventory, item)`.
  - Test harness (tasks 2–7): `TestGraph(scheduler, forceNoIndex)` — `forceNoIndex` defaults to `true`, so a case that reads the index (a label from `byId`, the `Cycle` guard) passes `false` — with `graph` (the `AppGraph`, whose `controllers` the matrix rebuilds from), `server`, `clock`, `haptics`, `items`, `index`, `active`, `pipeline`, `tape`, `signedIn(user, inventoryId)`, `scanContext(ctx)`; `FakeTaldroServer()` (its `clock` defaulted; its `MockEngine` answers on `Dispatchers.Unconfined`, so a request is answered within the virtual instant it is made — `runCurrent()` is enough to see every answer, while `advanceUntilIdle()` also runs every timer the pipeline has armed, the 8 s auto-dismiss included), `FakeTaldroServer.FakeUser`, `addUser`, `addInventory`, `addMember`, `addItem`, `trashItem`, `item`, `requests` (`Recorded.method`, `.path` — the `/api/v1` prefix dropped, the leading slash kept — and `.body`), `clearRequests`, `fail`, `failNetwork`; `FakeTaldroServer.seedInventory(owner): Seeded` (`inventory`, `boxA`, `boxB`, `itemInB`, `itemA`, `itemC`, `itemD`, `trashed`); `FakeHaptics.playedFeedback()`; `FakeClock`.
  - Runner (tasks 1, 3, 4): `app/e2e/run.sh --flows 06`, `flows/subflows/sign-in.yaml`, the exports `BASE_URL`, `FORCE_NO_INDEX`, `E2E_EMAIL`, `E2E_PASSWORD`, `E2E_INVENTORY_ID`.
  - `build` (task 1): `app/gradle/libs.versions.toml`, whose `[versions]` block already carries `compose-multiplatform = "1.9.0"`, and `app/shared/build.gradle.kts` with its `commonMain.dependencies { … }` block. Step 4 adds one alias and one dependency line to them and touches nothing else in either file.
- **Generated model names are pinned, not guessed.** The README's Global Constraints now fix them from the API plan's handlers: `ItemDto` (list / lookup / write responses), `ItemDetail` (`ItemDto` + `path`, the separate schema `GET …/items/{id}` answers), `ItemsPage`, `CreateItem` (POST body), `UpdateItem` (PATCH body), `PathEntry`, `InventorySummary`, `MemberDto`, `InviteDto`, `InvitePreview`, `LookupMatch`, `LookupResponse`, `TrashEntry`, `UserDto`, `TokenDto`, `AuthResponse`, `RegisterResponse`, `ErrorBody`; apis `AuthApi`, `AccountApi`, `InventoriesApi`, `MembersApi`, `InvitesApi`, `ItemsApi`, `TrashApi`, `LookupApi`; models in `com.taldro.app.api.generated.models`. Every Kotlin block below is written with these names; where a value came from `ItemRepository.get` it is an `ItemDetail` (`detail.path`, and `detail.toItem()` wherever an `ItemDto` is wanted — task 6). Step 1 greps the committed client and the PR records any name that still differs.

- Produces:
  - `package com.taldro.app.job`: `class MoveController(val itemId: String, val targetParentId: String?, items: ItemRepository, index: TagIndex, active: ActiveInventory) : JobController`; `class RestoreController(val itemId: String, items, index, active) : JobController`; `class CreateController(val name: String, val parentId: String?, items, index, active) : JobController`; `class QuantityController(val itemId: String, val from: Int, val to: Int, items, index, active) : JobController` with `companion object { const val MIN = 0; const val MAX = 1_000_000 }`; `class LinkTagController(val itemId: String, items, index, active) : JobController`; `ControllerFactory.from(ref)` total over every `JobRef` but `JobRef.Stow` (task 9); the shared helpers `internal fun TaldroError.isRetryable(): Boolean`, `internal fun TagIndex.labelFor(itemId: String?, tag: String): String`, `internal fun ActiveInventory.canWrite(): Boolean`, `internal fun doneOutcome(item: ItemDto, effects: List<RowEffect>): RowOutcome`, `internal fun refusedOutcome(reason: RefusalReason, label: String, itemId: String?): RowOutcome`, `internal fun failedOutcome(error: TaldroError, label: String, itemId: String?, retryable: Boolean = error.isRetryable()): RowOutcome`.
  - `package com.taldro.app.scan`: **no new class and no new constructor parameter** — `ScanMachine(clock: AppClock)` stays as task 7 declared it (see Plan defects 1). Task 7 already ships every sheet row of 5.9 (`Provisional × Open`, `Resolved.Here × Open / CheckOut / PutInBox / StowInto / Quantity(δ) / QuantityFlush`, `TrashedHere × Restore`, `Elsewhere × Switch`, `Several × Pick(n)`, `Unknown × Create / Attach`, `Resolved.* × Performed`, `× ItemRefreshed`); this task amends exactly six of them, in place, inside task 7's own `resolved()`, `refreshed()` and `queued()`: (1) `Resolved.TrashedHere × Open → Idle + [CancelAutoDismiss, OpenItem(item.id)]` (task 7 handles `Here` only); (2) `Resolved.Unknown × Create(name)` trims the name and, when the trim is empty, returns the state with **no** effects (API section 10 rejects a blank name); (3) `refreshed()` flips `Unknown → Here` only when the refreshed item actually carries the scanned tag; (4) `Resolved.Unknown × ContextChanged` emits `[CancelAutoDismiss]` while `context.dirty` and `[StartAutoDismiss]` when it clears (spec 4.4); (5) `Resolved.* × Scanned` while `context.dirty` → `Queued(tag, resume = that Resolved state)`, not task 7's `Queued(tag, Idle)`, whichever variant the sheet shows, so the scan waits behind the sheet instead of closing it and taking the unsaved input with it — the name being typed on `Unknown`, the `Item` editor's draft under any other variant (controller ruling N7, ruled for every `Resolved.*` sheet: a queued scan resumes into the surface it interrupted); (6) `Queued(resume = Resolved.Unknown) × Create(name)` performs the create **and** releases the waiting scan in one transition (spec 4.4 and the 5.9 table), so the release never depends on which side of the tap the field's own `FieldSettled` lands on. Everything else in the reducer is left byte-for-byte alone.
  - `package com.taldro.app.vm` (in `ScanViewModel.kt`, task 7's file): one trailing field on `data class SheetModel(state, path, writesEnabled, viewer, error, queued: Boolean = false)` — defaulted, so task 7's four `SheetModel(…)` call sites stay as they are — and one arm in the private `model()`, which maps `ScanState.Queued(tag, resume)` whose `resume` is a `Resolved` to that resume's own model with `queued = true`, so the sheet stays up with the queued chip while a scan waits behind it (N7). No other line of the file changes; task 9 appends `setDirty`, `switchInventory`, `holderName` and `renameError` to it afterwards.
  - `build`: the catalog alias `compose-ui-backhandler = { module = "org.jetbrains.compose.ui:ui-backhandler", version.ref = "compose-multiplatform" }` and `implementation(libs.compose.ui.backhandler)` in `commonMain.dependencies`, with the `@OptIn(ExperimentalComposeUiApi::class)` at the one call site rather than a module-wide opt-in. `compose.ui` carries `androidx.compose.ui.backhandler` into the common metadata, but on Android it resolves to Google's `androidx.compose.ui:ui`, which does not: without the artifact `:shared:compileCommonMainKotlinMetadata` passes and `:shared:compileDebugKotlinAndroid` fails with *Unresolved reference 'backhandler'*. This task is the first to need a common `BackHandler` and owns all three (controller ruling N3); tasks 11 and 12 consume them and add none.
  - `package com.taldro.app.ui.components`: `@Composable fun QuantityStepper(value: Int, onDelta: (Int) -> Unit, minusTag: String, plusTag: String, valueTag: String, modifier: Modifier = Modifier, enabled: Boolean = true)` with `const val MIN_QUANTITY = 0`, `const val MAX_QUANTITY = 1_000_000`; `@Composable fun HoldToConfirm(onConfirmed: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, holdMillis: Long = 600L, content: @Composable RowScope.() -> Unit)` and the convenience overload `@Composable fun HoldToConfirm(label: String, onConfirm: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true)` (both forms, because tasks 9 and 10 assume different ones — Plan defects 2).
  - `package com.taldro.app.ui.screens`: `@Composable fun ResolveSheet(model: SheetModel, images: ImageLoader?, onInput: (ScanInput) -> Unit, onDirtyChanged: (Boolean) -> Unit, modifier: Modifier = Modifier)` — the sheet **body** only. There is no `ResolveSheetHost` in this package: the host is task 7's, and creating a second one in a package `TaldroApp.kt` already imports from would shadow it (see Plan defects 4).
  - `package com.taldro.app.ui` (all in `TaldroApp.kt`, the file task 7 declared the host in): the filled-in body of `@Composable fun ResolveSheetHost(sheet: SheetModel?, vm: ScanViewModel, images: ImageLoader?, scanContext: MutableStateFlow<ScanContext>)` — task 7's signature plus the two parameters the body cannot get otherwise (the thumb's loader, and the `AppGraph.scanContext` the `Unknown` name field reports its unsaved input to), with its single call site updated in the same file; the `BackHandler` that dismisses the sheet to `Idle` (spec 4.3 and 4.4) and the private `SheetHandle(expanded, onExpandedChange)` that carries `resolve.handle` — a vertical drag on it snaps the sheet between 45 % and full height (spec 3.3) and it exposes the same move as an accessibility `expand` / `collapse` action, so the gesture is not the only way; the private `reportDirty(scanContext, vm, dirty)` the dirty report goes through; and `@Composable fun ScanNavigationCollector(navigation: SharedFlow<ScanEffect>, onOpenItem: (String) -> Unit = {}, onOpenBrowse: (BrowseRoute) -> Unit = {})`, composed beside the host rather than inside it, because `OpenItem` arrives in the same transition that closes the sheet. It hands `OpenItem`'s id to `onOpenItem` and each picker's `BrowseRoute(pickMoveOf = …)` / `BrowseRoute(pickAttachTag = …)` to `onOpenBrowse`, and this task leaves both lambdas at their no-op defaults: `NavHostController.navigate` throws for a route the graph does not declare, and `main` — what staging runs — must never do that between merges. Task 10 passes `onOpenBrowse = navigator::openBrowse` when it declares `BrowseRoute`, and task 11 `onOpenItem = navigator::openItemFromScan` when it declares `ItemRoute` (Plan defects 14).
  - `Tags`: `RESOLVE_SHEET`, `RESOLVE_SCRIM`, `RESOLVE_HANDLE`, `RESOLVE_VARIANT`, `RESOLVE_NAME`, `RESOLVE_PATH`, `RESOLVE_THUMB`, `RESOLVE_QTY_MINUS`, `RESOLVE_QTY_PLUS`, `RESOLVE_QTY_VALUE`, `RESOLVE_PRIMARY`, `RESOLVE_OPEN`, `RESOLVE_CHECK_OUT`, `RESOLVE_PUT_IN_BOX`, `RESOLVE_STOW_INTO`, `RESOLVE_RESTORE`, `RESOLVE_SWITCH`, `RESOLVE_ELSEWHERE_CHIP`, `RESOLVE_CREATE_NAME`, `RESOLVE_CREATE`, `RESOLVE_ATTACH`, `RESOLVE_RETRY`, `RESOLVE_DISMISS`, `RESOLVE_VIEWER_NOTE`, `RESOLVE_PROGRESS`, `RESOLVE_ERROR`, `RESOLVE_ERROR_CODE`; the builder `fun resolveMatch(n: Int)`.
  - `app/e2e/flows/06-link-unknown-tag.yaml`.

- [ ] **Step 1: Worktree, SDK location, and what task 7 left**

Task 7 must be on `main`: this task's reducer rows, sheet model and pipeline effects all sit on it.

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/app-08-resolve-sheet -b app-08-resolve-sheet origin/main
cd .claude/worktrees/app-08-resolve-sheet
```

`app/local.properties` is gitignored, so every fresh worktree needs its own before Gradle can configure the Android plugin (`ANDROID_HOME` is not exported by any shell profile on this machine):

```bash
printf 'sdk.dir=%s\n' "${ANDROID_HOME:-$HOME/Android/Sdk}" > app/local.properties
ls "${ANDROID_HOME:-$HOME/Android/Sdk}/platform-tools/adb" "${ANDROID_HOME:-$HOME/Android/Sdk}/build-tools/36.0.0/aapt2"
```

Expected: both paths print. Then read what task 7 actually left open. Every line below is a *contract check*: this
task amends task 7's code and must not re-declare any of it, so a mismatch here means the snippets in the later
steps need adjusting, not that task 7 is wrong.

```bash
ls app/shared/src/commonMain/kotlin/com/taldro/app/job/
grep -n 'open class ControllerFactory\|protected val\|open fun from\|unbuilt' \
  app/shared/src/commonMain/kotlin/com/taldro/app/job/ControllerFactory.kt
grep -n 'TestControllers' app/shared/src/commonTest/kotlin/com/taldro/app/scan/ScanPipelineTest.kt
grep -n 'ScanEffect\.Perform ->\|ScanEffect\.FetchPath ->\|ScanEffect\.SendCommand ->\|fun runRow\|fun feedbackFor' \
  app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanPipeline.kt
grep -n 'class ScanMachine\|fun resolved\|fun refreshed\|fun queued\|fun scan(' \
  app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanMachine.kt
grep -n 'ScanInput.Open ->\|is ScanInput.Create ->\|fun endsResume' \
  app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanMachine.kt
grep -n 'data class ItemRefreshed\|data object FieldSettled\|data class ContextChanged\|data class Scanned' \
  app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanInput.kt
grep -n 'data class Queued' app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanState.kt
grep -n 'data class SheetModel' -A 7 app/shared/src/commonMain/kotlin/com/taldro/app/vm/ScanViewModel.kt
grep -n 'private fun model(' -A 16 app/shared/src/commonMain/kotlin/com/taldro/app/vm/ScanViewModel.kt
grep -n 'fun QueuedChip' app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/QueuedChip.kt
grep -n 'QueuedChip' app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ScanScreen.kt
grep -n 'backhandler' app/gradle/libs.versions.toml app/shared/build.gradle.kts
grep -n 'fun ResolveSheetHost\|fun ScanContextProvider\|UnusedParameter\|scanContext.collect' \
  app/shared/src/commonMain/kotlin/com/taldro/app/ui/TaldroApp.kt
grep -n 'val scanContext' app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt
grep -n 'composable<' app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt
grep -n 'fun ErrorBanner' -A 9 app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/ErrorBanner.kt
grep -n 'fun ProgressHairline' app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/ProgressHairline.kt
grep -n 'leaveApksInstalledAfterRun' app/e2e/run.sh
```

Expected, and each one matters for a later step:

- `job/` holds `ControllerFactory.kt`, `JobController.kt`, `JobKind.kt`, `RefusalReason.kt`, `RowOutcome.kt` and no
  controller implementation.
- `ControllerFactory` is `open class ControllerFactory(protected val items…, protected val index…, protected val
  active…)` with `open fun from(ref: JobRef)` whose six arms all call `unbuilt(ref)`. `ScanPipelineTest` declares
  `private class TestControllers(…) : ControllerFactory(items, index, active)` and reads the `items` field — so
  step 5 fills the arms and touches nothing else about the declaration.
- `ScanPipeline` already runs all three of `ScanEffect.Perform`, `ScanEffect.FetchPath` and
  `ScanEffect.SendCommand`, and already has `runRow(...)` and `feedbackFor(...)`. Step 10 only verifies this.
- `ScanMachine` is `class ScanMachine(private val clock: AppClock)` and already has `scan()`, `resolved()`,
  `refreshed()`, `perform()`, `quantity()`, `quantityFlush()`, `switchTo()`, `stowInto()`, `performed()`,
  `queued()` and `endsResume()`. Step 9 edits a handful of lines inside `resolved()`, `refreshed()` and
  `queued()` and adds four small private functions (`openable`, `create`, `queuedCreate`, `release`); it adds no
  constructor parameter and no second reducer.
  `resolved()` answers `Scanned` with `scan(input)`, and `scan()`'s first line sends every dirty-context scan to
  `Queued(tag, ScanState.Idle)` — the line step 9e leaves alone for every state that is not a sheet.
  `queued()` answers `FieldSettled` with `resume + [BeginRow(tag, null)]`, `Dismiss` and `Back` with `Idle`, and
  drops everything else. It may also answer `Done` — the Stow exit of 4.3, which leaves a queued sheet untouched
  because no sheet sends `Done`; that arm is task 7's if it is there and task 9's if it is not, and either way
  this task neither writes nor removes it. Step 9f gives `queued()` a `Create` arm and lifts its `FieldSettled`
  body into a shared `release()`.
- `ScanState.Queued(val tag: ScannedTag, val resume: ScanState)` — the resume is a whole state, which is what
  lets a queued scan come back to the sheet it interrupted.
- `SheetModel(state, path, writesEnabled, viewer, error)` with a private `model(state, inventory, error)` whose
  `else -> null` arm swallows `Queued`; step 9g adds the trailing `queued` field and the arm before that `else`.
- `QueuedChip(modifier: Modifier = Modifier)` exists in `ui/components/QueuedChip.kt` and tags itself
  `scan.queuedChip`; the sheet composes it (step 13), and the Stow panel that also composes it (task 9) never
  shares the screen with the sheet.
- `ScanScreen.kt`'s `ScanIdleContent` composes `QueuedChip()` **guarded**, so it draws nothing while the `Queued`
  state's `resume` is a `ScanState.Resolved`. That guard is what keeps `scan.queuedChip` on one node: step 14
  composes the sheet as a sibling of `MainNavHost` inside one `Box`, not in a popup, so the screen underneath is
  still in the tree while the sheet is up, and the sheet — the surface the scan resumes into — is the one that
  draws the chip. If the line is the unguarded `if (state is ScanState.Queued) QueuedChip()`, task 7 merged
  without the guard: replace it with
  `(state as? ScanState.Queued)?.takeIf { it.resume !is ScanState.Resolved }?.let { QueuedChip() }` — `state` is
  a delegated property, so it is never smart-cast — as this task's first commit
  (`fix(app): one queued chip while the sheet is up`), and say so in the PR. Otherwise the chip is drawn twice,
  the lower one through the scrim, and the plan's one-node-per-tag rule is broken — quietly, because flow 06's
  `assertVisible` is happy with either node and task 14's audit has no queued-sheet leg.
- `backhandler` prints **nothing**: no catalog alias and no `commonMain` dependency yet. Step 4 adds both. If it
  does print, a later task landed them first — keep the lines that are there and skip step 4's build half.
- `run.sh` prints one `-Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true`, on the
  `connectedDebugAndroidTest` line. AGP 8.13.0 uninstalls both APKs after that task without it, and step 16's
  Maestro run would fail at its first `launchApp`. Task 3 owns that line (controller ruling N1); if it is
  missing, add it there and say so in the PR rather than working around it in the flow.
- `ItemRefreshed` is `data class ItemRefreshed(val item: ItemDto, val inventory: InventorySummary?, val path:
  List<String>? = null)` — `item` and `inventory` without a default, `path` defaulted. Every call site in this task
  passes the first two and leaves `path` out. Beside it, `data object FieldSettled` and `data class
  ContextChanged(val context: ScanContext)`.
- `TaldroApp.kt` declares `ResolveSheetHost(sheet: SheetModel?, vm: ScanViewModel)` with an empty body under
  `@Suppress("UnusedParameter")`, and `ScanContextProvider(graph: AppGraph, nav: NavHostController)`, which writes
  the back-stack half of `AppGraph.scanContext` and forwards every change of it to the pipeline —
  `graph.scanContext.collect { graph.pipeline.input(ScanInput.ContextChanged(it)) }`. Step 14 fills the host's
  body in place. If the provider forwards only the changes it writes itself, step 14's `reportDirty` must send
  `vm.input(ScanInput.ContextChanged(scanContext.value))` after its write, or step 9d's arm never hears the name
  field; record it in the PR.
- `AppGraph` declares `val scanContext: MutableStateFlow<ScanContext>`. With `FieldSettled` it is how step 14's
  host reports the `Unknown` name field's unsaved input.
- `TaldroNavHost.kt` composes `ScanRoute` and `InventoriesRoute` and has no `composable<BrowseRoute>` and no
  `composable<ItemRoute>` — task 10 declares the first, task 11 the second — which is why step 14's collector
  leaves its two navigation lambdas at their no-op defaults.
- `ErrorBanner(error: TaldroError, tag, codeTag, modifier, retryTag, onRetry)` and
  `ProgressHairline(visible: Boolean, modifier)` — the banner takes the error whole, not a message and a code, and
  the hairline takes its visibility first, so neither accepts a `Modifier` as its first positional argument.

- [ ] **Step 2: Failing tests — the one-shot controllers**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/job/ControllerMatrixTest.kt`. Every case runs the real `ItemRepository` and `TagIndex` over `FakeTaldroServer` with the e2e shelf of spec 9.5 (`seedInventory`), and builds the resolutions by hand exactly as `ScanResolver` hands them to a controller.

```kotlin
package com.taldro.app.job

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.LookupMatch
import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.net.TaldroError
import com.taldro.app.scan.Resolution
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowEffect
import com.taldro.app.tape.RowStatus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Spec 5.7, the five one-shot controllers: the matrix (every `Resolution` × every controller answers with a
 * finished row and never throws) plus one case per behaviour row of Move, Restore, Create and Quantity.
 * `LinkTagController` has its own file.
 */
class ControllerMatrixTest {
    private class Ctx(val g: TestGraph, val s: Seeded, val owner: FakeTaldroServer.FakeUser) {
        val inventory get() = g.active.current.value!!

        fun here(item: ItemDto) = Resolution.Here(item.tags.first(), item, inventory, elsewhere = emptyList())

        fun trashedHere(item: ItemDto) = Resolution.TrashedHere(item.tags.first(), item, inventory)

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

    /** One entry per one-shot controller; task 9 appends the Stow entry to this list. */
    private val controllers: List<(TestGraph, Seeded) -> JobController> =
        listOf(
            { g, s -> MoveController(s.itemD.id, s.boxA.id, g.items, g.index, g.active) },
            { g, s -> MoveController(s.itemC.id, null, g.items, g.index, g.active) },
            { g, s -> RestoreController(s.trashed.id, g.items, g.index, g.active) },
            { g, s -> LinkTagController(s.itemD.id, g.items, g.index, g.active) },
            { g, s -> CreateController("matrix item", null, g.items, g.index, g.active) },
            { g, s -> QuantityController(s.itemD.id, 1, 4, g.items, g.index, g.active) },
        )

    @Test
    fun everyControllerAnswersEveryResolutionWithAFinishedRow() =
        runTest {
            for (build in controllers) {
                val c = ctx()
                val other = c.g.server.addInventory("other", c.owner)
                val foreign = c.g.server.addItem(other.id, "e2e other", tags = listOf("e2e-item-other"))
                val match = LookupMatch(inventory = other, item = foreign)
                val error = TaldroError.Server(status = 500, message = "internal", requestId = "r1")
                val resolutions =
                    listOf(
                        c.here(c.s.itemA),
                        c.trashedHere(c.s.trashed),
                        Resolution.Elsewhere("e2e-item-other", match),
                        Resolution.Several("e2e-item-other", listOf(match, match)),
                        Resolution.Unknown("t-matrix"),
                        Resolution.Failed("t-failed", error, guess = null),
                    )
                for (r in resolutions) {
                    val controller = build(c.g, c.s)
                    val name = "${controller::class.simpleName} × ${r::class.simpleName}"
                    val out = controller.onResolution(r)
                    assertTrue(
                        out.status is RowStatus.Done || out.status is RowStatus.Failed ||
                            out.status is RowStatus.Refused,
                        "$name left the row unfinished: ${out.status}",
                    )
                    assertTrue(out.label.isNotBlank(), "$name produced a blank label")
                    assertEquals(controller.ref, c.g.graph.controllers.from(controller.ref).ref, name)
                }
            }
        }

    @Test
    fun moveSendsOnlyParentIdAndRecordsThePreviousParent() =
        runTest {
            val c = ctx()
            val out = MoveController(c.s.itemD.id, c.s.boxA.id, c.g.items, c.g.index, c.g.active)
                .onResolution(c.here(c.s.itemD))
            assertEquals(RowStatus.Done, out.status)
            assertEquals(listOf(RowEffect.Moved(c.s.itemD.id, null, c.s.boxA.id)), out.effects)
            val patch = c.requests("PATCH").single()
            assertEquals(setOf("parent_id"), patch.body!!.jsonObject.keys)
            assertEquals(c.s.boxA.id, patch.body!!.jsonObject["parent_id"]!!.jsonPrimitive.content)
            assertEquals(c.s.boxA.id, c.g.server.item(c.s.inventory.id, c.s.itemD.id)!!.parentId)
        }

    @Test
    fun checkOutSendsAnExplicitNullParent() =
        runTest {
            val c = ctx()
            val out = MoveController(c.s.itemC.id, null, c.g.items, c.g.index, c.g.active)
                .onResolution(c.here(c.s.itemC))
            assertEquals(RowStatus.Done, out.status)
            assertEquals(listOf(RowEffect.Moved(c.s.itemC.id, c.s.boxA.id, null)), out.effects)
            assertEquals(JsonNull, c.requests("PATCH").single().body!!.jsonObject["parent_id"])
            assertNull(c.g.server.item(c.s.inventory.id, c.s.itemC.id)!!.parentId)
        }

    @Test
    fun movingIntoItselfIsRefusedSelfWithoutACall() =
        runTest {
            val c = ctx()
            val out = MoveController(c.s.boxA.id, c.s.boxA.id, c.g.items, c.g.index, c.g.active)
                .onResolution(c.here(c.s.boxA))
            assertEquals(RowStatus.Refused(RefusalReason.Self), out.status)
            assertTrue(c.g.server.requests.isEmpty())
        }

    @Test
    fun movingIntoItsOwnDescendantIsRefusedCycleFromTheIndex() =
        runTest {
            val c = ctx()
            val out = MoveController(c.s.boxA.id, c.s.boxB.id, c.g.items, c.g.index, c.g.active)
                .onResolution(c.here(c.s.boxA))
            assertEquals(RowStatus.Refused(RefusalReason.Cycle), out.status)
            assertTrue(c.g.server.requests.isEmpty(), "the index guard saves the round trip")
        }

    @Test
    fun aServerCycleIsRefusedCycle() =
        runTest {
            val c = ctx(forceNoIndex = true)
            val out = MoveController(c.s.boxA.id, c.s.boxB.id, c.g.items, c.g.index, c.g.active)
                .onResolution(c.here(c.s.boxA))
            assertEquals(RowStatus.Refused(RefusalReason.Cycle), out.status)
            assertEquals(1, c.requests("PATCH").size, "a disabled index cannot guard; the server answers 409")
        }

    @Test
    fun checkOutOfAnItemAlreadyAtTheRootIsRefusedAlreadyThere() =
        runTest {
            val c = ctx()
            val out = MoveController(c.s.itemD.id, null, c.g.items, c.g.index, c.g.active)
                .onResolution(c.here(c.s.itemD))
            assertEquals(RowStatus.Refused(RefusalReason.AlreadyThere), out.status)
            assertTrue(c.g.server.requests.isEmpty())
        }

    @Test
    fun aTransportFailureIsRetryableAndAValidationFailureIsNot() =
        runTest {
            val c = ctx()
            c.g.server.failNetwork("PATCH", "/inventories/${c.s.inventory.id}/items/")
            val first = MoveController(c.s.itemD.id, c.s.boxA.id, c.g.items, c.g.index, c.g.active)
                .onResolution(c.here(c.s.itemD))
            val failed = assertIs<RowStatus.Failed>(first.status)
            assertIs<TaldroError.Network>(failed.error)
            assertTrue(failed.retryable)
            assertTrue(first.effects.isEmpty())

            c.g.server.fail("PATCH", "/inventories/${c.s.inventory.id}/items/", 422, "validation_failed")
            val second = MoveController(c.s.itemD.id, c.s.boxA.id, c.g.items, c.g.index, c.g.active)
                .onResolution(c.here(c.s.itemD))
            assertTrue(!assertIs<RowStatus.Failed>(second.status).retryable)
        }

    @Test
    fun restoreRecordsTheParentTheServerGaveBack() =
        runTest {
            val c = ctx()
            val out = RestoreController(c.s.trashed.id, c.g.items, c.g.index, c.g.active)
                .onResolution(c.trashedHere(c.s.trashed))
            assertEquals(RowStatus.Done, out.status)
            val restored = assertIs<RowEffect.Restored>(out.effects.single())
            assertEquals(c.s.trashed.id, restored.itemId)
            assertEquals(c.g.server.item(c.s.inventory.id, c.s.trashed.id)!!.parentId, restored.parentAfterRestore)
            assertNull(c.g.server.item(c.s.inventory.id, c.s.trashed.id)!!.deletedAt)
            assertEquals(listOf("POST"), c.g.server.requests.map { it.method })
        }

    @Test
    fun notTrashedIsDoneWithNoEffectsAndASilentRefresh() =
        runTest {
            val c = ctx()
            c.g.server.fail(
                "POST",
                "/inventories/${c.s.inventory.id}/items/${c.s.itemD.id}/restore",
                409,
                "not_trashed",
            )
            val out = RestoreController(c.s.itemD.id, c.g.items, c.g.index, c.g.active)
                .onResolution(c.trashedHere(c.s.itemD))
            assertEquals(RowStatus.Done, out.status)
            assertTrue(out.effects.isEmpty(), "someone restored it first (5.7)")
            // The 409 also runs 6.4's index rebuild, whose listing GET can land in `requests` before this line.
            val onItem = c.g.server.requests.filter { c.s.itemD.id in it.path }
            assertEquals(listOf("POST", "GET"), onItem.map { it.method }, "the restore, then the silent refresh")
            assertEquals(c.s.itemD.name, out.label)
        }

    @Test
    fun createSendsNameParentAndTheScannedTag() =
        runTest {
            val c = ctx()
            val out = CreateController("Drill", c.s.boxA.id, c.g.items, c.g.index, c.g.active)
                .onResolution(Resolution.Unknown("e2e-new-8"))
            assertEquals(RowStatus.Done, out.status)
            val created = assertIs<RowEffect.Created>(out.effects.single())
            assertEquals("Drill", out.label)
            assertEquals(created.itemId, out.itemId)
            val body = c.requests("POST").single().body!!.jsonObject
            assertEquals("Drill", body["name"]!!.jsonPrimitive.content)
            assertEquals(c.s.boxA.id, body["parent_id"]!!.jsonPrimitive.content)
            assertEquals(listOf("e2e-new-8"), body["tags"]!!.jsonArray.map { it.jsonPrimitive.content })
            assertEquals(listOf("e2e-new-8"), c.g.server.item(c.s.inventory.id, created.itemId)!!.tags)
        }

    @Test
    fun createOnATagThisInventoryAlreadyHoldsIsRefusedWithoutACall() =
        runTest {
            val c = ctx()
            val out = CreateController("Drill", null, c.g.items, c.g.index, c.g.active)
                .onResolution(c.here(c.s.itemA))
            assertEquals(RowStatus.Refused(RefusalReason.TagTaken(c.s.itemA.id)), out.status)
            assertEquals(c.s.itemA.id, out.itemId, "Open on the row opens the holder")
            assertTrue(c.g.server.requests.isEmpty())
        }

    @Test
    fun createRefusedByTheServerCarriesDetailsItemId() =
        runTest {
            val c = ctx()
            val out = CreateController("Drill", null, c.g.items, c.g.index, c.g.active)
                .onResolution(Resolution.Unknown(c.s.itemA.tags.first()))
            assertEquals(RowStatus.Refused(RefusalReason.TagTaken(c.s.itemA.id)), out.status)
            assertEquals(c.s.itemA.name, out.label, "the holder's name comes from the index")
            assertEquals(1, c.requests("POST").size)
        }

    @Test
    fun createRefusedByValidationIsNotRetryable() =
        runTest {
            val c = ctx()
            c.g.server.fail("POST", "/inventories/${c.s.inventory.id}/items", 422, "validation_failed")
            val out = CreateController("Drill", null, c.g.items, c.g.index, c.g.active)
                .onResolution(Resolution.Unknown("e2e-new-9"))
            val failed = assertIs<RowStatus.Failed>(out.status)
            assertIs<TaldroError.Validation>(failed.error)
            assertTrue(!failed.retryable)
            assertNull(out.itemId)
        }

    @Test
    fun quantityClampsToTheApiLimitAndKeepsFromForUndo() =
        runTest {
            val c = ctx()
            val out =
                QuantityController(c.s.itemD.id, from = 1, to = 1_000_005, c.g.items, c.g.index, c.g.active)
                    .onResolution(c.here(c.s.itemD))
            assertEquals(RowStatus.Done, out.status)
            assertEquals(listOf(RowEffect.Quantity(c.s.itemD.id, 1, 1_000_000)), out.effects)
            val body = c.requests("PATCH").single().body!!.jsonObject
            assertEquals(setOf("quantity"), body.keys)
            assertEquals("1000000", body["quantity"]!!.jsonPrimitive.content)
        }

    @Test
    fun quantityWithNothingToChangeMakesNoCall() =
        runTest {
            val c = ctx()
            val out =
                QuantityController(c.s.itemD.id, from = 3, to = 3, c.g.items, c.g.index, c.g.active)
                    .onResolution(c.here(c.s.itemD))
            assertEquals(RowStatus.Done, out.status)
            assertTrue(out.effects.isEmpty())
            assertTrue(c.g.server.requests.isEmpty())
        }

    @Test
    fun aViewerIsRefusedByEveryOneShotControllerWithoutACall() =
        runTest {
            val c = ctx()
            val viewer = c.g.server.addUser("viewer@example.com")
            c.g.server.addMember(c.s.inventory.id, viewer, "viewer")
            c.g.signedIn(viewer, c.s.inventory.id)
            c.g.server.clearRequests()
            for (build in controllers) {
                val out = build(c.g, c.s).onResolution(c.here(c.s.itemA))
                assertEquals(RowStatus.Refused(RefusalReason.Viewer), out.status)
            }
            assertTrue(c.g.server.requests.isEmpty(), "403 is unreachable by design (6.7)")
        }

    @Test
    fun theFactoryRebuildsEveryOneShotControllerFromItsRef() =
        runTest {
            val c = ctx()
            val refs =
                listOf(
                    JobRef.Move("i1", "p1"),
                    JobRef.Move("i1", null),
                    JobRef.Restore("i1"),
                    JobRef.Link("i1"),
                    JobRef.Create("n", null),
                    JobRef.Quantity("i1", 1, 2),
                )
            for (ref in refs) {
                assertEquals(ref, c.g.graph.controllers.from(ref).ref, ref.toString())
            }
        }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/job/LinkTagControllerTest.kt`:

```kotlin
package com.taldro.app.job

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.LookupMatch
import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.net.TaldroError
import com.taldro.app.scan.Resolution
import com.taldro.app.tape.RowEffect
import com.taldro.app.tape.RowStatus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Spec 5.7 LinkTagController and the read-modify-write rule of 5.8. */
class LinkTagControllerTest {
    private class Ctx(val g: TestGraph, val s: Seeded, val owner: FakeTaldroServer.FakeUser) {
        val inventory get() = g.active.current.value!!

        fun here(item: ItemDto) = Resolution.Here(item.tags.first(), item, inventory, elsewhere = emptyList())

        fun controller(itemId: String) = LinkTagController(itemId, g.items, g.index, g.active)
    }

    private suspend fun TestScope.ctx(): Ctx {
        // The index is on: a refused or failed row keeps the name the index holds for the item (5.7).
        val g = TestGraph(scheduler = testScheduler, forceNoIndex = false)
        val owner = g.server.addUser("owner@example.com")
        val s = g.server.seedInventory(owner)
        g.signedIn(owner, s.inventory.id)
        g.server.clearRequests()
        return Ctx(g, s, owner)
    }

    @Test
    fun linkingReadsTheItemImmediatelyBeforeItWritesTheTags() =
        runTest {
            val c = ctx()
            val out = c.controller(c.s.itemD.id).onResolution(Resolution.Unknown("e2e-new-link"))
            assertEquals(RowStatus.Done, out.status)
            assertEquals(listOf(RowEffect.Linked(c.s.itemD.id, "e2e-new-link")), out.effects)
            assertEquals(listOf("GET", "PATCH"), c.g.server.requests.map { it.method })
            val patch = c.g.server.requests.last()
            assertEquals(setOf("tags"), patch.body!!.jsonObject.keys, "only tags; 5.8 forbids anything else")
            val sent = patch.body!!.jsonObject["tags"]!!.jsonArray.map { it.jsonPrimitive.content }
            assertEquals(c.s.itemD.tags + "e2e-new-link", sent, "the union of the freshly fetched tags")
            assertTrue(c.g.server.item(c.s.inventory.id, c.s.itemD.id)!!.tags.contains("e2e-new-link"))
        }

    @Test
    fun aTagHeldByAnotherLiveItemIsRefusedLocallyWithTheHolder() =
        runTest {
            val c = ctx()
            val out = c.controller(c.s.itemD.id).onResolution(c.here(c.s.itemA))
            assertEquals(RowStatus.Refused(RefusalReason.TagTaken(c.s.itemA.id)), out.status)
            assertEquals(c.s.itemA.id, out.itemId, "Open goes to the holder")
            assertTrue(c.g.server.requests.isEmpty(), "no call for a locally known conflict")
        }

    @Test
    fun aTagAlreadyOnThisItemIsRefusedAlreadyThere() =
        runTest {
            val c = ctx()
            val out = c.controller(c.s.itemD.id).onResolution(c.here(c.s.itemD))
            assertEquals(RowStatus.Refused(RefusalReason.AlreadyThere), out.status)
            assertEquals(c.s.itemD.id, out.itemId)
            assertTrue(c.g.server.requests.isEmpty())
        }

    @Test
    fun aTrashedHolderIsRefusedTagTaken() =
        runTest {
            val c = ctx()
            val trashed = c.s.trashed
            val r = Resolution.TrashedHere(trashed.tags.first(), trashed, c.inventory)
            val out = c.controller(c.s.itemD.id).onResolution(r)
            assertEquals(RowStatus.Refused(RefusalReason.TagTaken(trashed.id)), out.status)
            assertTrue(c.g.server.requests.isEmpty(), "uniqueness holds across live and trashed rows")
        }

    @Test
    fun aTagHeldInAnotherInventoryIsLinkedAnyway() =
        runTest {
            val c = ctx()
            val other = c.g.server.addInventory("other", c.owner)
            val foreign = c.g.server.addItem(other.id, "e2e other", tags = listOf("e2e-item-other"))
            val match = LookupMatch(inventory = other, item = foreign)

            val one = c.controller(c.s.itemD.id).onResolution(Resolution.Elsewhere("e2e-item-other", match))
            assertEquals(RowStatus.Done, one.status)
            assertEquals(listOf(RowEffect.Linked(c.s.itemD.id, "e2e-item-other")), one.effects)

            val several = c.controller(c.s.itemC.id)
                .onResolution(Resolution.Several("e2e-item-other", listOf(match, match)))
            assertEquals(RowStatus.Done, several.status, "tag uniqueness is per inventory (5.7)")
        }

    @Test
    fun serverTagTakenIsRefusedWithDetailsItemId() =
        runTest {
            val c = ctx()
            c.g.server.fail(
                method = "PATCH",
                pathPrefix = "/inventories/${c.s.inventory.id}/items/",
                status = 409,
                code = "tag_taken",
                details =
                    buildJsonObject {
                        put("tag", "e2e-race")
                        put("item_id", c.s.itemA.id)
                    },
            )
            val out = c.controller(c.s.itemD.id).onResolution(Resolution.Unknown("e2e-race"))
            assertEquals(RowStatus.Refused(RefusalReason.TagTaken(c.s.itemA.id)), out.status)
            assertEquals(c.s.itemA.id, out.itemId)
            assertEquals(listOf("GET", "PATCH"), c.g.server.requests.map { it.method })
        }

    @Test
    fun aViewerIsRefusedWithoutACall() =
        runTest {
            val c = ctx()
            val viewer = c.g.server.addUser("viewer@example.com")
            c.g.server.addMember(c.s.inventory.id, viewer, "viewer")
            c.g.signedIn(viewer, c.s.inventory.id)
            c.g.server.clearRequests()
            val out = c.controller(c.s.itemD.id).onResolution(Resolution.Unknown("e2e-viewer"))
            assertEquals(RowStatus.Refused(RefusalReason.Viewer), out.status)
            assertTrue(c.g.server.requests.isEmpty())
        }

    @Test
    fun aTransportFailureOnTheWriteIsRetryable() =
        runTest {
            val c = ctx()
            c.g.server.failNetwork("PATCH", "/inventories/${c.s.inventory.id}/items/")
            val out = c.controller(c.s.itemD.id).onResolution(Resolution.Unknown("e2e-net"))
            val failed = assertIs<RowStatus.Failed>(out.status)
            assertIs<TaldroError.Network>(failed.error)
            assertTrue(failed.retryable)
            assertTrue(out.effects.isEmpty())
            assertEquals(c.s.itemD.name, out.label, "the index name survives a failure")
        }

    @Test
    fun aFailedResolutionFailsTheRowWithoutACall() =
        runTest {
            val c = ctx()
            val error = TaldroError.Timeout(status = 408, message = "timed out", requestId = "r2")
            val out = c.controller(c.s.itemD.id).onResolution(Resolution.Failed("e2e-x", error, guess = null))
            assertEquals(RowStatus.Failed(error, retryable = true), out.status)
            assertTrue(c.g.server.requests.isEmpty())
        }
}
```

- [ ] **Step 3: Run to verify failure**

```bash
cd app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.job.*'
```

Expected: `BUILD FAILED` on `:shared:compileDebugUnitTestKotlinAndroid` with `e: … ControllerMatrixTest.kt:… Unresolved reference 'MoveController'` (and `RestoreController`, `CreateController`, `QuantityController`, `LinkTagController`). Nothing runs yet.

- [ ] **Step 4: The `ui-backhandler` artifact, and the sheet's testTags**

The sheet's Back (spec 4.3 and 4.4) goes through `androidx.compose.ui.backhandler.BackHandler`, Compose
Multiplatform's common back handler. `compose.ui` carries that package into the common metadata, but on Android
`compose.ui` resolves to Google's `androidx.compose.ui:ui`, which does not carry it: without the artifact below
`:shared:compileCommonMainKotlinMetadata` passes and `:shared:compileDebugKotlinAndroid` fails with *Unresolved
reference 'backhandler'*. This is the first task that needs it, so it owns the two build lines and tasks 11 and
12 consume them (controller ruling N3). Add to `[libraries]` in `app/gradle/libs.versions.toml`, beside the other
Compose entries:

```toml
compose-ui-backhandler = { module = "org.jetbrains.compose.ui:ui-backhandler", version.ref = "compose-multiplatform" }
```

`compose-multiplatform` is already in `[versions]` (1.9.0); no version is added. Then one line in
`app/shared/build.gradle.kts`, inside the existing `commonMain.dependencies { … }` block, under
`implementation(compose.ui)`:

```kotlin
            // BackHandler for Android too: compose.ui's Android variant is Google's, which has none.
            implementation(libs.compose.ui.backhandler)
```

```bash
cd app
./gradlew --no-daemon :shared:dependencies --configuration debugRuntimeClasspath | grep backhandler
```

Expected: `org.jetbrains.compose.ui:ui-backhandler:1.9.0` with `ui-backhandler-android-debug:1.9.0` under it.
Compose Multiplatform 1.9.0 marks `BackHandler` `@ExperimentalComposeUiApi`; step 14 opts in at the one call
site with `@OptIn(ExperimentalComposeUiApi::class)` rather than opting the whole module in, which is the form
tasks 11 and 12 are written against.

Then append to `object Tags` in `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, and add every constant to `all` (the builder is not listed, per the file's own rule):

```kotlin
    // --- ResolveSheet (task 8; spec 4.4) ---

    const val RESOLVE_SHEET = "resolve.sheet"

    /** The scrim behind the sheet: a tap on it dismisses (4.4), so it is an interactive node and carries a tag. */
    const val RESOLVE_SCRIM = "resolve.scrim"

    /** The drag handle: a vertical drag expands the sheet to full height (3.3), so it too is interactive. */
    const val RESOLVE_HANDLE = "resolve.handle"

    /** Renders the `Resolution` class name verbatim (spec 3.2); `Provisional` renders `Here`. */
    const val RESOLVE_VARIANT = "resolve.variant"
    const val RESOLVE_NAME = "resolve.name"
    const val RESOLVE_PATH = "resolve.path"
    const val RESOLVE_THUMB = "resolve.thumb"
    const val RESOLVE_QTY_MINUS = "resolve.qtyMinus"
    const val RESOLVE_QTY_PLUS = "resolve.qtyPlus"
    const val RESOLVE_QTY_VALUE = "resolve.qtyValue"

    /** The slot that holds the variant's primary action; the button inside it carries its own tag. */
    const val RESOLVE_PRIMARY = "resolve.primary"
    const val RESOLVE_OPEN = "resolve.open"
    const val RESOLVE_CHECK_OUT = "resolve.checkOut"
    const val RESOLVE_PUT_IN_BOX = "resolve.putInBox"
    const val RESOLVE_STOW_INTO = "resolve.stowInto"
    const val RESOLVE_RESTORE = "resolve.restore"
    const val RESOLVE_SWITCH = "resolve.switch"
    const val RESOLVE_ELSEWHERE_CHIP = "resolve.elsewhereChip"
    const val RESOLVE_CREATE_NAME = "resolve.createName"
    const val RESOLVE_CREATE = "resolve.create"
    const val RESOLVE_ATTACH = "resolve.attach"
    const val RESOLVE_RETRY = "resolve.retry"
    const val RESOLVE_DISMISS = "resolve.dismiss"
    const val RESOLVE_VIEWER_NOTE = "resolve.viewerNote"
    const val RESOLVE_PROGRESS = "resolve.progress"
    const val RESOLVE_ERROR = "resolve.error"
    const val RESOLVE_ERROR_CODE = "resolve.errorCode"

    /** One row per `Resolution.Several` match, zero-based in the order the lookup returned them. */
    fun resolveMatch(n: Int) = "resolve.match.$n"
```

Append one case to `app/shared/src/commonTest/kotlin/com/taldro/app/ui/TagsTest.kt`:

```kotlin
    @Test
    fun taskEightComposesTheResolveSheet() {
        assertEquals("resolve.sheet", Tags.RESOLVE_SHEET)
        assertEquals("resolve.scrim", Tags.RESOLVE_SCRIM)
        assertEquals("resolve.handle", Tags.RESOLVE_HANDLE)
        assertEquals("resolve.createName", Tags.RESOLVE_CREATE_NAME)
        assertEquals("resolve.match.2", Tags.resolveMatch(2))
        assertTrue(
            Tags.all.containsAll(
                listOf(
                    Tags.RESOLVE_SHEET,
                    Tags.RESOLVE_SCRIM,
                    Tags.RESOLVE_HANDLE,
                    Tags.RESOLVE_VARIANT,
                    Tags.RESOLVE_PRIMARY,
                    Tags.RESOLVE_ERROR_CODE,
                ),
            ),
        )
    }
```

- [ ] **Step 5: The five one-shot controllers and the factory**

Replace `app/shared/src/commonMain/kotlin/com/taldro/app/job/ControllerFactory.kt` with the complete file below.
It keeps task 7's declaration **exactly** — `open class`, three `protected val`s, `open fun from` — because task 7's
`ScanPipelineTest` subclasses the factory and reads `items`; only the five one-shot arms change, plus the helpers
every controller (including task 9's `StowController`) shares. The `JobRef.Stow` arm stays loud until task 9
replaces it.

```kotlin
package com.taldro.app.job

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.canEdit
import com.taldro.app.images.thumbRef
import com.taldro.app.index.TagIndex
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.ItemRepository
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowEffect
import com.taldro.app.tape.RowStatus

/**
 * Rebuilds a controller from the `JobRef` a Tape row carries (5.6, 5.7), for Retry and for a row-carrying
 * `Scanned` event. Total over `JobRef` once task 9 lands `StowController`. `open`, `protected` and the
 * `open fun` are task 7's and stay: `ScanPipelineTest.TestControllers` subclasses this and reads `items`.
 */
open class ControllerFactory(
    protected val items: ItemRepository,
    protected val index: TagIndex,
    protected val active: ActiveInventory,
) {
    open fun from(ref: JobRef): JobController =
        when (ref) {
            is JobRef.Move -> MoveController(ref.itemId, ref.targetParentId, items, index, active)
            is JobRef.Restore -> RestoreController(ref.itemId, items, index, active)
            is JobRef.Link -> LinkTagController(ref.itemId, items, index, active)
            is JobRef.Create -> CreateController(ref.name, ref.parentId, items, index, active)
            is JobRef.Quantity -> QuantityController(ref.itemId, ref.from, ref.to, items, index, active)
            is JobRef.Stow -> error("StowController lands with task 9; nothing enters Stowing before it")
        }
}

/** Transport failures, 408 and 5xx (503 `unavailable` included) are worth a **Retry**; a refused body is not (6.7). */
internal fun TaldroError.isRetryable(): Boolean =
    this is TaldroError.Network ||
        this is TaldroError.Timeout ||
        this is TaldroError.Server ||
        this === TaldroError.Overflow

/** The label a refused or failed row keeps: the index name of the item the job addresses, else the raw tag. */
internal fun TagIndex.labelFor(
    itemId: String?,
    tag: String,
): String = itemId?.let { byId(it)?.name } ?: tag

/** Mutating controls are hidden for viewers (6.7); a controller that is reached anyway refuses locally. */
internal fun ActiveInventory.canWrite(): Boolean = current.value.canEdit

internal fun doneOutcome(
    item: ItemDto,
    effects: List<RowEffect>,
): RowOutcome = RowOutcome(RowStatus.Done, effects, item.name, item.id, item.thumbRef()?.path)

internal fun refusedOutcome(
    reason: RefusalReason,
    label: String,
    itemId: String?,
): RowOutcome = RowOutcome(RowStatus.Refused(reason), emptyList(), label, itemId, null)

internal fun failedOutcome(
    error: TaldroError,
    label: String,
    itemId: String?,
    retryable: Boolean = error.isRetryable(),
): RowOutcome = RowOutcome(RowStatus.Failed(error, retryable), emptyList(), label, itemId, null)
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/job/MoveController.kt`. Its `onResolution` carries
`@Suppress("CyclomaticComplexMethod")`: the local guards and the two answer tables score 17 against detekt's
default threshold of 15, which `app/config/detekt/detekt.yml` leaves in force — the same trade task 7's `resolved()`
makes.

```kotlin
package com.taldro.app.job

import com.taldro.app.auth.ActiveInventory
import com.taldro.app.index.TagIndex
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.ItemRepository
import com.taldro.app.scan.Resolution
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowEffect

/**
 * Spec 5.7. One-shot: *Put in box…*, *Item › Move…* and *Take out of box* (`targetParentId == null`, which
 * `JobRef.Move` reports as `JobKind.CheckOut`). Guards `Self` and `Cycle` from the index, then one PATCH
 * carrying `parent_id` only — the explicit-null body of 6.1 when the target is the root.
 */
class MoveController(
    val itemId: String,
    val targetParentId: String?,
    private val items: ItemRepository,
    private val index: TagIndex,
    private val active: ActiveInventory,
) : JobController {
    override val ref: JobRef = JobRef.Move(itemId, targetParentId)

    @Suppress("CyclomaticComplexMethod")
    override suspend fun onResolution(r: Resolution): RowOutcome {
        val scanned = (r as? Resolution.Here)?.item?.takeIf { it.id == itemId }
        val label = scanned?.name ?: index.labelFor(itemId, r.tag)
        if (r is Resolution.Failed) return failedOutcome(r.error, label, itemId, retryable = true)
        if (!active.canWrite()) return refusedOutcome(RefusalReason.Viewer, label, itemId)
        if (targetParentId == itemId) return refusedOutcome(RefusalReason.Self, label, itemId)
        if (targetParentId != null && index.isDescendant(targetParentId, ofId = itemId)) {
            return refusedOutcome(RefusalReason.Cycle, label, itemId)
        }
        val entry = index.byId(itemId)
        val previous = scanned?.parentId ?: entry?.parentId
        if ((scanned != null || entry != null) && previous == targetParentId) {
            return refusedOutcome(RefusalReason.AlreadyThere, label, itemId)
        }
        return when (val res = items.move(itemId, targetParentId)) {
            is ApiResult.Ok -> doneOutcome(res.value, listOf(RowEffect.Moved(itemId, previous, targetParentId)))
            is ApiResult.Err ->
                when (val e = res.error) {
                    is TaldroError.Cycle -> refusedOutcome(RefusalReason.Cycle, label, itemId)
                    is TaldroError.Validation -> failedOutcome(e, label, itemId, retryable = false)
                    is TaldroError.NotFound -> failedOutcome(e, label, itemId, retryable = false)
                    else -> failedOutcome(e, label, itemId)
                }
        }
    }
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/job/RestoreController.kt`:

```kotlin
package com.taldro.app.job

import com.taldro.app.auth.ActiveInventory
import com.taldro.app.index.TagIndex
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.ItemRepository
import com.taldro.app.repo.toItem
import com.taldro.app.scan.Resolution
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowEffect

/**
 * Spec 5.7. `POST …/items/{id}/restore`; the effect records the parent the server gave back, because restore
 * re-parents to the nearest live ancestor (API section 9). 409 `not_trashed` means someone restored it first:
 * `Done` with no effects and a silent refresh, per 6.7. That refresh is a `GET` of an item the server has just
 * called live, so it answers `ItemDetail`; `toItem()` copies it into the `ItemDto` the outcome is built from.
 */
class RestoreController(
    val itemId: String,
    private val items: ItemRepository,
    private val index: TagIndex,
    private val active: ActiveInventory,
) : JobController {
    override val ref: JobRef = JobRef.Restore(itemId)

    override suspend fun onResolution(r: Resolution): RowOutcome {
        val scanned = (r as? Resolution.TrashedHere)?.item?.takeIf { it.id == itemId }
        val label = scanned?.name ?: index.labelFor(itemId, r.tag)
        if (r is Resolution.Failed) return failedOutcome(r.error, label, itemId, retryable = true)
        if (!active.canWrite()) return refusedOutcome(RefusalReason.Viewer, label, itemId)
        return when (val res = items.restore(itemId)) {
            is ApiResult.Ok ->
                doneOutcome(res.value, listOf(RowEffect.Restored(itemId, res.value.parentId)))
            is ApiResult.Err ->
                when (val e = res.error) {
                    is TaldroError.NotTrashed -> {
                        when (val fresh = items.get(itemId)) {
                            is ApiResult.Ok -> doneOutcome(fresh.value.toItem(), emptyList())
                            is ApiResult.Err -> failedOutcome(fresh.error, label, itemId)
                        }
                    }
                    is TaldroError.NotFound -> failedOutcome(e, label, itemId, retryable = false)
                    else -> failedOutcome(e, label, itemId)
                }
        }
    }
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/job/CreateController.kt`:

```kotlin
package com.taldro.app.job

import com.taldro.app.api.generated.models.CreateItem
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.index.TagIndex
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.ItemRepository
import com.taldro.app.scan.Resolution
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowEffect

/**
 * Spec 5.7, the `Unknown` variant's *Create*: `POST …/items` with the name, the parent and the scanned tag.
 * A resolution that already names a holder in this inventory is refused without a call; the server's 409
 * `tag_taken` is the guard for the race, and a 422 is not retryable (the same body would be refused again).
 */
class CreateController(
    val name: String,
    val parentId: String?,
    private val items: ItemRepository,
    private val index: TagIndex,
    private val active: ActiveInventory,
) : JobController {
    override val ref: JobRef = JobRef.Create(name, parentId)

    override suspend fun onResolution(r: Resolution): RowOutcome {
        val label = name.ifBlank { r.tag }
        if (r is Resolution.Failed) return failedOutcome(r.error, label, null, retryable = true)
        if (!active.canWrite()) return refusedOutcome(RefusalReason.Viewer, label, null)
        val holder =
            when (r) {
                is Resolution.Here -> r.item
                is Resolution.TrashedHere -> r.item
                else -> null
            }
        if (holder != null) return refusedOutcome(RefusalReason.TagTaken(holder.id), holder.name, holder.id)
        val body = CreateItem(name = name, parentId = parentId, tags = listOf(r.tag))
        return when (val res = items.create(body)) {
            is ApiResult.Ok -> doneOutcome(res.value, listOf(RowEffect.Created(res.value.id)))
            is ApiResult.Err ->
                when (val e = res.error) {
                    is TaldroError.TagTaken ->
                        refusedOutcome(RefusalReason.TagTaken(e.itemId), index.labelFor(e.itemId, label), e.itemId)
                    is TaldroError.Validation -> failedOutcome(e, label, null, retryable = false)
                    else -> failedOutcome(e, label, null)
                }
        }
    }
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/job/QuantityController.kt`:

```kotlin
package com.taldro.app.job

import com.taldro.app.auth.ActiveInventory
import com.taldro.app.index.TagIndex
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.ItemRepository
import com.taldro.app.scan.Resolution
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowEffect
import com.taldro.app.tape.RowStatus

/**
 * Spec 5.7. The stepper's 400 ms coalescing happens in the reducer; this controller sends the one PATCH.
 * `from` is what the sheet showed before the first step, so Undo restores it and a Retry rebuilt from
 * `JobRef.Quantity(itemId, from, to)` sends the same target again.
 */
class QuantityController(
    val itemId: String,
    val from: Int,
    val to: Int,
    private val items: ItemRepository,
    private val index: TagIndex,
    private val active: ActiveInventory,
) : JobController {
    override val ref: JobRef = JobRef.Quantity(itemId, from, to)

    override suspend fun onResolution(r: Resolution): RowOutcome {
        val scanned = (r as? Resolution.Here)?.item?.takeIf { it.id == itemId }
        val label = scanned?.name ?: index.labelFor(itemId, r.tag)
        if (r is Resolution.Failed) return failedOutcome(r.error, label, itemId, retryable = true)
        if (!active.canWrite()) return refusedOutcome(RefusalReason.Viewer, label, itemId)
        val target = to.coerceIn(MIN, MAX)
        // Nothing to write: the stepper landed back where it started, or the clamp swallowed the last step.
        if (target == from) return RowOutcome(RowStatus.Done, emptyList(), label, itemId, null)
        return when (val res = items.setQuantity(itemId, target)) {
            is ApiResult.Ok -> doneOutcome(res.value, listOf(RowEffect.Quantity(itemId, from, target)))
            is ApiResult.Err ->
                when (val e = res.error) {
                    is TaldroError.Validation -> failedOutcome(e, label, itemId, retryable = false)
                    is TaldroError.NotFound -> failedOutcome(e, label, itemId, retryable = false)
                    else -> failedOutcome(e, label, itemId)
                }
        }
    }

    companion object {
        /** API section 10. */
        const val MIN = 0

        const val MAX = 1_000_000
    }
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/job/LinkTagController.kt`:

```kotlin
package com.taldro.app.job

import com.taldro.app.auth.ActiveInventory
import com.taldro.app.index.TagIndex
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.ItemRepository
import com.taldro.app.scan.Resolution
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowEffect

/**
 * Spec 5.7 and the read-modify-write rule of 5.8: `ItemRepository.addTag` GETs the item and PATCHes the union,
 * so nothing but a freshly fetched list is ever sent. A holder in this inventory refuses locally; a holder in
 * another one does not, because tag uniqueness is per inventory.
 */
class LinkTagController(
    val itemId: String,
    private val items: ItemRepository,
    private val index: TagIndex,
    private val active: ActiveInventory,
) : JobController {
    override val ref: JobRef = JobRef.Link(itemId)

    override suspend fun onResolution(r: Resolution): RowOutcome {
        val label = index.labelFor(itemId, r.tag)
        if (r is Resolution.Failed) return failedOutcome(r.error, label, itemId, retryable = true)
        if (!active.canWrite()) return refusedOutcome(RefusalReason.Viewer, label, itemId)
        when (r) {
            is Resolution.Here ->
                return if (r.item.id == itemId) {
                    refusedOutcome(RefusalReason.AlreadyThere, r.item.name, itemId)
                } else {
                    refusedOutcome(RefusalReason.TagTaken(r.item.id), r.item.name, r.item.id)
                }
            is Resolution.TrashedHere ->
                return refusedOutcome(RefusalReason.TagTaken(r.item.id), r.item.name, r.item.id)
            else -> Unit
        }
        return when (val res = items.addTag(itemId, r.tag)) {
            is ApiResult.Ok -> doneOutcome(res.value, listOf(RowEffect.Linked(itemId, r.tag)))
            is ApiResult.Err ->
                when (val e = res.error) {
                    is TaldroError.TagTaken ->
                        refusedOutcome(RefusalReason.TagTaken(e.itemId), index.labelFor(e.itemId, label), e.itemId)
                    is TaldroError.Validation -> failedOutcome(e, label, itemId, retryable = false)
                    is TaldroError.NotFound -> failedOutcome(e, label, itemId, retryable = false)
                    else -> failedOutcome(e, label, itemId)
                }
        }
    }
}
```

- [ ] **Step 6: Run the controller tests until green**

```bash
cd app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.job.*' --tests 'com.taldro.app.ui.TagsTest'
```

Expected: `BUILD SUCCESSFUL`, and `app/shared/build/reports/tests/testDebugUnitTest/index.html` lists 31 tests with 0 failures: 18 in `ControllerMatrixTest`, 9 in `LinkTagControllerTest` and the four `TagsTest` cases. If `everyControllerAnswersEveryResolutionWithAFinishedRow` reports `Unresolved reference 'controllers'` on `g.graph.controllers`, task 7 named the `AppGraph` property differently — use the name it has and record it in the PR.

- [ ] **Step 7: Failing tests — the sheet-row amendments, over task 7's rows as regression cover**

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/scan/ScanMachineTest.kt` (a second class in the same file, as task 9 does for Stow):

```kotlin
/**
 * Spec 5.9, the rows the sheet drives (task 8). The reducer is pure: every case is one `reduce` call on a state
 * built by hand, and the inventory the create and restore flips need arrives on `ItemRefreshed.inventory`,
 * which task 7 added for exactly this. Ten of these cases already pass against task 7's reducer and are
 * regression cover; the six this task turns green are named in step 8.
 */
class ScanMachineSheetTest {
    private class Fx(val server: FakeTaldroServer, val s: Seeded) {
        val clock = FakeClock()
        val inventory get() = s.inventory
        val machine = ScanMachine(clock)

        fun tag(value: String) = ScannedTag(value, ScanSource.NFC, clock.now())

        fun here(item: ItemDto) =
            ScanState.Resolved(
                tag(item.tags.first()),
                Resolution.Here(item.tags.first(), item, inventory, elsewhere = emptyList()),
            )

        fun trashed(item: ItemDto) =
            ScanState.Resolved(
                tag(item.tags.first()),
                Resolution.TrashedHere(item.tags.first(), item, inventory),
            )

        fun unknown(value: String) = ScanState.Resolved(tag(value), Resolution.Unknown(value))
    }

    private fun fx(): Fx {
        val server = FakeTaldroServer()
        val owner = server.addUser("owner@example.com")
        return Fx(server, server.seedInventory(owner))
    }

    @Test
    fun openOnHereOpensTheItemAndClosesTheSheet() {
        val f = fx()
        val t = f.machine.reduce(f.here(f.s.itemA), ScanInput.Open)
        assertEquals(ScanState.Idle, t.state)
        assertTrue(ScanEffect.OpenItem(f.s.itemA.id) in t.effects)
        assertTrue(ScanEffect.CancelAutoDismiss in t.effects)
    }

    @Test
    fun openOnAProvisionalGuessOpensTheGuessedItem() {
        val f = fx()
        val guess =
            IndexEntry(
                itemId = f.s.itemA.id,
                name = f.s.itemA.name,
                parentId = null,
                thumbUrl = null,
                childCount = 0,
                tags = f.s.itemA.tags,
                updatedAt = f.clock.now(),
            )
        val state = ScanState.Provisional(seq = 1, tag = f.tag(f.s.itemA.tags.first()), guess = guess, silent = false)
        val t = f.machine.reduce(state, ScanInput.Open)
        assertEquals(ScanState.Idle, t.state)
        assertTrue(ScanEffect.OpenItem(f.s.itemA.id) in t.effects, "Open is a read, allowed on a guess (5.4)")
    }

    @Test
    fun checkOutPerformsAMoveToTheRootAndPausesTheTimer() {
        val f = fx()
        val state = f.here(f.s.itemC)
        val t = f.machine.reduce(state, ScanInput.CheckOut)
        assertEquals(state, t.state, "the sheet stays open until the item comes back")
        assertTrue(ScanEffect.CancelAutoDismiss in t.effects)
        val perform = t.effects.filterIsInstance<ScanEffect.Perform>().single()
        assertEquals(JobRef.Move(f.s.itemC.id, null), perform.ref)
        assertNull(perform.row, "the sheet's own row is begun by the pipeline")
    }

    @Test
    fun putInBoxNavigatesToTheMovePicker() {
        val f = fx()
        val t = f.machine.reduce(f.here(f.s.itemC), ScanInput.PutInBox)
        assertEquals(ScanState.Idle, t.state)
        assertTrue(ScanEffect.PickMoveTarget(f.s.itemC.id) in t.effects)
    }

    @Test
    fun quantityStepsCoalesceIntoOnePerformAndAreClamped() {
        val f = fx()
        val start = f.here(f.s.itemD)
        val quantity = f.s.itemD.quantity
        val one = f.machine.reduce(start, ScanInput.Quantity(1))
        val two = f.machine.reduce(one.state, ScanInput.Quantity(1))
        assertEquals(quantity + 2, (two.state as ScanState.Resolved).pendingQuantity)
        assertTrue(ScanEffect.StartQuantityTimer in two.effects)
        assertTrue(two.effects.none { it is ScanEffect.Perform }, "nothing is sent before the 400 ms flush")

        val flushed = f.machine.reduce(two.state, ScanInput.QuantityFlush)
        assertNull((flushed.state as ScanState.Resolved).pendingQuantity)
        val perform = flushed.effects.filterIsInstance<ScanEffect.Perform>().single()
        assertEquals(JobRef.Quantity(f.s.itemD.id, quantity, quantity + 2), perform.ref)

        var down = f.machine.reduce(start, ScanInput.Quantity(-1))
        repeat(quantity + 3) { down = f.machine.reduce(down.state, ScanInput.Quantity(-1)) }
        assertEquals(0, (down.state as ScanState.Resolved).pendingQuantity, "clamped at 0 (API section 10)")
    }

    @Test
    fun restorePerformsARestoreAndTheFreshItemFlipsTheVariantToHere() {
        val f = fx()
        val state = f.trashed(f.s.trashed)
        val started = f.machine.reduce(state, ScanInput.Restore)
        val perform = started.effects.filterIsInstance<ScanEffect.Perform>().single()
        assertEquals(JobRef.Restore(f.s.trashed.id), perform.ref)

        val trashedItem = f.s.trashed
        val outcome =
            RowOutcome(
                status = RowStatus.Done,
                effects = listOf(RowEffect.Restored(trashedItem.id, null)),
                label = trashedItem.name,
                itemId = trashedItem.id,
                thumbUrl = null,
            )
        val performed = f.machine.reduce(started.state, ScanInput.Performed(RowId(1), outcome))
        assertTrue(ScanEffect.FetchPath(f.s.trashed.id) in performed.effects)
        assertTrue(
            ScanEffect.StartAutoDismiss in performed.effects,
            "the 8 s timer restarts when the write answers, not when the refresh lands",
        )

        val live = f.server.item(f.s.inventory.id, f.s.trashed.id)!!.copy(deletedAt = null)
        val refreshed = f.machine.reduce(performed.state, ScanInput.ItemRefreshed(live, f.inventory))
        val resolution = (refreshed.state as ScanState.Resolved).resolution
        assertEquals("Here", resolution.variantName)
        assertTrue(refreshed.effects.isEmpty(), "a refresh only re-renders; it starts no timer")
    }

    @Test
    fun openOnATrashedItemOpensItWithoutRestoringIt() {
        val f = fx()
        val t = f.machine.reduce(f.trashed(f.s.trashed), ScanInput.Open)
        assertEquals(ScanState.Idle, t.state)
        assertTrue(ScanEffect.OpenItem(f.s.trashed.id) in t.effects, "3.2 gives TrashedHere a read-only Open")
        assertTrue(ScanEffect.CancelAutoDismiss in t.effects)
        assertTrue(t.effects.none { it is ScanEffect.Perform })
    }

    @Test
    fun createPerformsWithTheTypedNameAndABlankNameIsIgnored() {
        val f = fx()
        val state = f.unknown("e2e-new-06")
        val t = f.machine.reduce(state, ScanInput.Create("  Drill  "))
        assertEquals(state, t.state)
        val perform = t.effects.filterIsInstance<ScanEffect.Perform>().single()
        assertEquals(JobRef.Create("Drill", null), perform.ref)
        assertEquals(Resolution.Unknown("e2e-new-06"), perform.resolution)

        // API section 10 rejects a blank name with 422, so nothing may be sent — not even a row.
        val blank = f.machine.reduce(state, ScanInput.Create("   "))
        assertEquals(state, blank.state)
        assertTrue(blank.effects.isEmpty())
    }

    @Test
    fun aFinishedCreateFlipsUnknownToHere() {
        val f = fx()
        val created = f.server.addItem(f.s.inventory.id, "Drill", tags = listOf("e2e-new-06"))
        val state = f.unknown("e2e-new-06")
        val outcome = RowOutcome(RowStatus.Done, listOf(RowEffect.Created(created.id)), "Drill", created.id, null)
        val performed = f.machine.reduce(state, ScanInput.Performed(RowId(2), outcome))
        assertTrue(ScanEffect.FetchPath(created.id) in performed.effects)

        val refreshed = f.machine.reduce(performed.state, ScanInput.ItemRefreshed(created, f.inventory))
        val resolution = (refreshed.state as ScanState.Resolved).resolution
        assertEquals("Here", resolution.variantName)
        assertEquals(created.id, (resolution as Resolution.Here).item.id)

        // The flip is the scanned tag arriving on an item, not any refresh that happens to land (5.9).
        val other = f.server.addItem(f.s.inventory.id, "unrelated", tags = listOf("e2e-other-06"))
        val ignored = f.machine.reduce(state, ScanInput.ItemRefreshed(other, f.inventory))
        assertEquals(state, ignored.state)
    }

    @Test
    fun attachNavigatesToTheAttachPicker() {
        val f = fx()
        val t = f.machine.reduce(f.unknown("e2e-new-06"), ScanInput.Attach)
        assertEquals(ScanState.Idle, t.state)
        assertTrue(ScanEffect.PickAttachTarget("e2e-new-06") in t.effects)
    }

    @Test
    fun switchSendsSwitchInventoryWithTheScannedTagAndReturnsToIdle() {
        val f = fx()
        val owner = f.server.addUser("second@example.com")
        val other = f.server.addInventory("other", owner)
        val foreign = f.server.addItem(other.id, "e2e other", tags = listOf("e2e-item-other"))
        val tag = f.tag("e2e-item-other")
        val state = ScanState.Resolved(tag, Resolution.Elsewhere(tag.value, LookupMatch(other, foreign)))
        val t = f.machine.reduce(state, ScanInput.Switch)
        assertEquals(ScanState.Idle, t.state)
        val command = t.effects.filterIsInstance<ScanEffect.SendCommand>().single().command
        assertEquals(SessionCommand.SwitchInventory(other.id, resubmit = tag), command)
    }

    @Test
    fun pickSendsTheChosenInventoryAndAnOutOfRangeIndexIsIgnored() {
        val f = fx()
        val owner = f.server.addUser("third@example.com")
        val a = f.server.addInventory("a", owner)
        val b = f.server.addInventory("b", owner)
        val matches =
            listOf(
                LookupMatch(a, f.server.addItem(a.id, "in a", tags = listOf("e2e-shared"))),
                LookupMatch(b, f.server.addItem(b.id, "in b", tags = listOf("e2e-shared"))),
            )
        val tag = f.tag("e2e-shared")
        val state = ScanState.Resolved(tag, Resolution.Several(tag.value, matches))

        val picked = f.machine.reduce(state, ScanInput.Pick(1))
        assertEquals(ScanState.Idle, picked.state)
        val command = picked.effects.filterIsInstance<ScanEffect.SendCommand>().single().command
        assertEquals(SessionCommand.SwitchInventory(b.id, resubmit = tag), command)

        val out = f.machine.reduce(state, ScanInput.Pick(9))
        assertEquals(state, out.state)
        assertTrue(out.effects.none { it is ScanEffect.SendCommand })
    }

    @Test
    fun typingInTheUnknownNameFieldPausesAndResumesTheAutoDismiss() {
        val f = fx()
        val state = f.unknown("e2e-new-06")
        val dirty = ScanContext(ScanHost.Scan, itemOnTop = null, dirty = true, pickMoveOf = null, pickAttachTag = null)
        val paused = f.machine.reduce(state, ScanInput.ContextChanged(dirty))
        assertEquals(state, paused.state)
        assertEquals(listOf(ScanEffect.CancelAutoDismiss), paused.effects)

        val resumed = f.machine.reduce(state, ScanInput.ContextChanged(dirty.copy(dirty = false)))
        assertEquals(listOf(ScanEffect.StartAutoDismiss), resumed.effects)
    }

    @Test
    fun aScanOverADirtyContextWaitsBehindWhicheverSheetIsUp() {
        val f = fx()
        val state = f.unknown("e2e-new-06")
        val dirty = ScanContext(ScanHost.Scan, itemOnTop = null, dirty = true, pickMoveOf = null, pickAttachTag = null)
        val second = f.tag("e2e-new-06b")
        val queued =
            f.machine.reduce(
                state,
                ScanInput.Scanned(seq = 7, tag = second, context = dirty, row = null, guess = null),
            )
        // Not task 7's `Queued(tag, Idle)`: the sheet is the surface the scan interrupted, and it keeps the name.
        assertEquals(ScanState.Queued(second, state), queued.state)

        val released = f.machine.reduce(queued.state, ScanInput.FieldSettled)
        assertEquals(state, released.state, "the sheet comes back, then the waiting scan re-enters")
        assertEquals(second.value, released.effects.filterIsInstance<ScanEffect.BeginRow>().single().tag.value)

        // Every `Resolved.*` sheet, not only `Unknown`: over a dirty `Item` editor a `Here` sheet is the surface
        // the scan interrupted just as much, and the editor's draft is what the wait protects.
        val hereSheet = f.here(f.s.itemA)
        val overItem = dirty.copy(host = ScanHost.Item, itemOnTop = f.s.itemA.id)
        val behindHere =
            f.machine.reduce(
                hereSheet,
                ScanInput.Scanned(seq = 8, tag = second, context = overItem, row = null, guess = null),
            )
        assertEquals(ScanState.Queued(second, hereSheet), behindHere.state)
        assertEquals(hereSheet, f.machine.reduce(behindHere.state, ScanInput.FieldSettled).state)
    }

    @Test
    fun createWhileAScanIsQueuedWritesAndReleasesItInOneTransition() {
        val f = fx()
        val state = f.unknown("e2e-new-06")
        val waiting = f.tag("e2e-new-06b")
        val queued = ScanState.Queued(waiting, state)

        val t = f.machine.reduce(queued, ScanInput.Create("  Drill  "))
        assertEquals(state, t.state, "the sheet the scan interrupted is back, and the create is on its way")
        assertEquals(JobRef.Create("Drill", null), t.effects.filterIsInstance<ScanEffect.Perform>().single().ref)
        assertEquals(waiting.value, t.effects.filterIsInstance<ScanEffect.BeginRow>().single().tag.value)

        val blank = f.machine.reduce(queued, ScanInput.Create("   "))
        assertEquals(queued, blank.state, "a blank name sends nothing and the scan keeps waiting")
        assertTrue(blank.effects.isEmpty())

        // The `FieldSettled` the same tap sends arrives afterwards, against a state that is no longer `Queued`:
        // it must not send the scan a second time (5.6, one row per scan).
        val late = f.machine.reduce(t.state, ScanInput.FieldSettled)
        assertEquals(t.state, late.state)
        assertTrue(late.effects.isEmpty())
    }

    @Test
    fun aRefusedPerformKeepsTheSheetAndRestartsTheTimer() {
        val f = fx()
        val state = f.here(f.s.itemD)
        val outcome =
            RowOutcome(RowStatus.Refused(RefusalReason.AlreadyThere), emptyList(), f.s.itemD.name, f.s.itemD.id, null)
        val t = f.machine.reduce(state, ScanInput.Performed(RowId(3), outcome))
        assertEquals(state, t.state)
        assertEquals(listOf(ScanEffect.StartAutoDismiss), t.effects)
    }
}
```

The new class needs these imports at the top of `ScanMachineTest.kt`. The machine's own types share its package,
and task 7's cases already import twelve of the fifteen (`ItemDto`, `LookupMatch`, `SessionCommand`, `FakeClock`,
`FakeTaldroServer`, `IndexEntry`, `RefusalReason`, `RowOutcome`, `JobRef`, `RowEffect`, `RowId`, `RowStatus`);
`Seeded`, `seedInventory` and `assertNull` are the new ones. Add only the lines the file does not already carry —
ktlint reports a repeated import:

```kotlin
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.LookupMatch
import com.taldro.app.auth.SessionCommand
import com.taldro.app.fake.FakeClock
import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.seedInventory
import com.taldro.app.index.IndexEntry
import com.taldro.app.job.RefusalReason
import com.taldro.app.job.RowOutcome
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowEffect
import com.taldro.app.tape.RowId
import com.taldro.app.tape.RowStatus
import kotlin.test.assertNull
```

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/scan/ScanPipelineTest.kt`:

```kotlin
/**
 * Spec 5.9 through the real pipeline: the sheet's two writing paths, and the scan that waits behind its name
 * field. `Switch` must reach `Session` only through the command channel — the pipeline never holds it — and a
 * `Create` must leave exactly one POST behind.
 *
 * Every step is pumped with `runCurrent()`, not `advanceUntilIdle()`. The fake answers inline, so each request the
 * pipeline makes is answered within the current virtual instant; `advanceUntilIdle()` would go on to run the 8 s
 * auto-dismiss that a resolved sheet arms (`StartAutoDismiss`), and the state would be `Idle` by the assertion.
 */
class ScanPipelineSheetTest {
    private fun scanOnScan() =
        ScanContext(ScanHost.Scan, itemOnTop = null, dirty = false, pickMoveOf = null, pickAttachTag = null)

    @Test
    fun switchFromTheSheetSwitchesTheInventoryAndResubmitsTheTag() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val home = g.server.seedInventory(owner)
            val other = g.server.addInventory("e2e-other", owner)
            val foreign = g.server.addItem(other.id, "e2e other", tags = listOf("e2e-item-other"))
            g.signedIn(owner, home.inventory.id)
            g.scanContext(scanOnScan())
            g.server.clearRequests()

            g.pipeline.submit(ScannedTag("e2e-item-other", ScanSource.NFC, g.clock.now()))
            runCurrent()
            assertEquals("Elsewhere", (g.pipeline.state.value as ScanState.Resolved).resolution.variantName)

            g.pipeline.input(ScanInput.Switch)
            runCurrent()
            assertEquals(other.id, g.active.current.value!!.id, "Session ran the command off the channel")
            val resolved = assertIs<ScanState.Resolved>(g.pipeline.state.value)
            assertEquals("Here", resolved.resolution.variantName, "the tag was resubmitted on the new inventory")
            assertEquals(foreign.id, (resolved.resolution as Resolution.Here).item.id)
            assertTrue(g.tape.rows.value.isEmpty(), "switching clears the Tape (6.2)")
        }

    @Test
    fun createFromTheSheetWritesOneItemAndLeavesTheSheetOnHere() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val home = g.server.seedInventory(owner)
            g.signedIn(owner, home.inventory.id)
            g.scanContext(scanOnScan())
            g.server.clearRequests()

            g.pipeline.submit(ScannedTag("e2e-new-06", ScanSource.NFC, g.clock.now()))
            runCurrent()
            assertEquals("Unknown", (g.pipeline.state.value as ScanState.Resolved).resolution.variantName)

            g.pipeline.input(ScanInput.Create("Drill"))
            runCurrent()
            assertEquals(1, g.server.requests.count { it.method == "POST" }, "exactly one write")
            val row = g.tape.rows.value.single()
            assertEquals(RowStatus.Done, row.status)
            assertIs<RowEffect.Created>(row.effects.single())
            val resolved = assertIs<ScanState.Resolved>(g.pipeline.state.value)
            assertEquals("Here", resolved.resolution.variantName)
            assertEquals("Drill", (resolved.resolution as Resolution.Here).item.name)
            assertTrue(Feedback.ADDED in g.haptics.playedFeedback())
        }

    @Test
    fun aScanArrivingWhileTheNameFieldHasTextWaitsAndTheSheetStaysUp() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val home = g.server.seedInventory(owner)
            g.signedIn(owner, home.inventory.id)
            g.scanContext(scanOnScan())
            g.server.clearRequests()

            g.pipeline.submit(ScannedTag("e2e-new-06", ScanSource.NFC, g.clock.now()))
            runCurrent()
            assertEquals("Unknown", (g.pipeline.state.value as ScanState.Resolved).resolution.variantName)

            // What step 14's `reportDirty` does when the name field takes its first character.
            g.scanContext(scanOnScan().copy(dirty = true))
            g.pipeline.submit(ScannedTag("e2e-new-06b", ScanSource.NFC, g.clock.now()))
            runCurrent()
            val queued = assertIs<ScanState.Queued>(g.pipeline.state.value)
            val resumed = assertIs<ScanState.Resolved>(queued.resume)
            assertIs<Resolution.Unknown>(resumed.resolution)
            val model = assertNotNull(g.graph.scanViewModel.sheet.value, "the sheet stays up while the scan waits")
            assertEquals(resumed, model.state, "and it renders the resolution the scan interrupted")
            // `model.queued` — the chip — is not asserted here: the field does not exist until step 9g, and this
            // suite must compile against task 7's types. Flow 06 asserts the chip on the device instead.

            // Clearing the field settles it, which releases the waiting scan (5.9).
            g.scanContext(scanOnScan())
            g.pipeline.input(ScanInput.FieldSettled)
            runCurrent()
            val released = assertIs<ScanState.Resolved>(g.pipeline.state.value)
            assertEquals("e2e-new-06b", released.tag.value)
            assertEquals("Unknown", released.resolution.variantName)
        }
}
```

The new class needs these seven imports in `ScanPipelineTest.kt`. Task 7's own cases already import most of
them, so check before adding any — ktlint reports a repeated import:

```kotlin
import com.taldro.app.platform.Feedback
import com.taldro.app.tape.RowEffect
import com.taldro.app.tape.RowStatus
import kotlinx.coroutines.test.runCurrent
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
```

- [ ] **Step 8: Run to verify failure**

```bash
cd app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.scan.ScanMachineSheetTest' \
  --tests 'com.taldro.app.scan.ScanPipelineSheetTest'
```

Expected: the suites **compile** — every type they touch is task 7's — and `BUILD FAILED` with
`19 tests completed, 7 failed`:

- `openOnATrashedItemOpensItWithoutRestoringIt` — `expected:<Idle> but was:<Resolved(…TrashedHere…)>`; task 7's
  `Open` arm answers for `Here` only.
- `createPerformsWithTheTypedNameAndABlankNameIsIgnored` — `expected:<Create(name=Drill, parentId=null)> but
  was:<Create(name=  Drill  , parentId=null)>`; task 7's arm passes the typed name through untrimmed, and it would
  send the blank one too.
- `aFinishedCreateFlipsUnknownToHere` — the final assertion fails: today any refreshed item flips `Unknown`.
- `typingInTheUnknownNameFieldPausesAndResumesTheAutoDismiss` — `expected:<[CancelAutoDismiss]> but was:<[]>`.
- `aScanOverADirtyContextWaitsBehindWhicheverSheetIsUp` — `expected:<Queued(tag=…, resume=Resolved(…Unknown…))>
  but was:<Queued(tag=…, resume=Idle)>`; task 7's `scan()` sends every dirty scan to `Queued(tag, Idle)`.
- `createWhileAScanIsQueuedWritesAndReleasesItInOneTransition` — `expected:<Resolved(…Unknown…)> but
  was:<Queued(…)>`; task 7's `queued()` drops `Create`.
- `aScanArrivingWhileTheNameFieldHasTextWaitsAndTheSheetStaysUp` — fails on
  `the sheet stays up while the scan waits`: `model()` has no `Queued` arm, so `sheet.value` is null.

The other ten `ScanMachineSheetTest` cases and the two older `ScanPipelineSheetTest` cases pass on the first run.
That is the point: they cover rows task 7 already owns and this task must not break, and they are the reason
step 9 is a handful of small edits rather than a second reducer. If any of them is red, stop — something in task
7 regressed.

- [ ] **Step 9: The sheet-row amendments in `ScanMachine`, and the queued sheet in `ScanViewModel`**

Task 7 owns the transition table of 5.9 and already ships every sheet row: `resolved()` handles `Open`,
`CheckOut`, `PutInBox`, `StowInto`, `Quantity`, `QuantityFlush`, `Restore`, `Switch`, `Pick`, `Create`,
`Attach`, `ItemRefreshed`, `Performed` and `Dismiss / Back / AutoDismissElapsed`, `provisional()` handles
`Open`, and `refreshed()` already flips `TrashedHere → Here`. **Do not add a second reducer, a `sheetAction`
helper, a `?:` fall-through or a constructor parameter** — a parallel arm placed in front of task 7's would
shadow rows that already work (`Provisional × Open` would gain a `CancelAutoDismiss`, `Performed` would lose
its `StartAutoDismiss`, and `StowInto`, which task 7 implements as `here?.let { stowInto(it) }`, would go dead
before task 9 ever touched it).

Seven edits inside `app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanMachine.kt` (9a–9f) and two inside
`app/shared/src/commonMain/kotlin/com/taldro/app/vm/ScanViewModel.kt` (9g). Nothing else in either file changes, and
the class header stays `class ScanMachine(private val clock: AppClock)`.

**9a. `Resolved.TrashedHere × Open`.** Spec 3.2 gives the trashed variant a read-only **Open** beside **Restore**
— the sheet composes `resolve.open` for it, and task 14's audit taps it to reach the trashed `Item` variant of
4.5 — but 5.9's table carries no `TrashedHere × Open` row, so task 7 answers `Open` for `Here` only. In
`resolved()`, replace

```kotlin
            ScanInput.Open ->
                here?.let {
                    Transition(
                        ScanState.Idle,
                        listOf(ScanEffect.CancelAutoDismiss, ScanEffect.OpenItem(it.item.id)),
                    )
                } ?: Transition(state)
```

with

```kotlin
            // Open is a read: `Here` and `TrashedHere` both have an item to open (3.2).
            ScanInput.Open ->
                openable(resolution)?.let { id ->
                    Transition(
                        ScanState.Idle,
                        listOf(ScanEffect.CancelAutoDismiss, ScanEffect.OpenItem(id)),
                    )
                } ?: Transition(state)
```

and add beside `perform()`:

```kotlin
    private fun openable(resolution: Resolution): String? =
        when (resolution) {
            is Resolution.Here -> resolution.item.id
            is Resolution.TrashedHere -> resolution.item.id
            else -> null
        }
```

**9b. `Resolved.Unknown × Create(name)` trims, and a blank name does nothing.** The sheet disables its
**Create** button on a blank field, but a paste of whitespace and `submitManual`-style callers reach the
reducer, and API section 10 (`name`: trimmed, 1–200) answers 422. Replace

```kotlin
            is ScanInput.Create ->
                (resolution as? Resolution.Unknown)
                    ?.let { perform(state, JobRef.Create(input.name, null), resolution) } ?: Transition(state)
```

with

```kotlin
            is ScanInput.Create -> create(state, resolution, input.name)
```

and add:

```kotlin
    /** API section 10 rejects a blank name; nothing is sent and no Tape row is begun (5.7). */
    private fun create(
        state: ScanState.Resolved,
        resolution: Resolution,
        typed: String,
    ): Transition {
        if (resolution !is Resolution.Unknown) return Transition(state)
        val name = typed.trim()
        if (name.isEmpty()) return Transition(state)
        return perform(state, JobRef.Create(name, null), resolution)
    }
```

**9c. `Unknown → Here` only on the scanned tag.** Task 7's `refreshed()` lets any `ItemRefreshed` turn an
`Unknown` sheet into `Here`, so an unrelated `FetchPath` answer arriving while the sheet is open would
re-label it. Guard it: in `refreshed()`, directly under the existing `if (current != null && current !=
input.item.id) return Transition(state)`, add

```kotlin
        // `Unknown` has no item yet: only the item that now carries the scanned tag may flip it (5.9).
        if (current == null && state.tag.value !in input.item.tags) return Transition(state)
```

**9d. `Resolved.Unknown × ContextChanged` pauses and resumes the auto-dismiss.** Spec 4.4: while a name is
being typed into an `Unknown` sheet the 8 s timer is held. `ScanContext.dirty` is the flag (the same one that
makes a scan arriving mid-typing `Queued`, 5.9): the sheet host of step 14 writes it into `AppGraph.scanContext`,
and `ScanContextProvider` feeds that change in as `ContextChanged`. Add this arm to `resolved()`, above the final
`else`:

```kotlin
            // 4.4: the Unknown sheet's name field holds the 8 s timer open while it has text.
            is ScanInput.ContextChanged ->
                if (resolution !is Resolution.Unknown) {
                    Transition(state)
                } else if (input.context.dirty) {
                    Transition(state, listOf(ScanEffect.CancelAutoDismiss))
                } else {
                    Transition(state, listOf(ScanEffect.StartAutoDismiss))
                }
```

**9e. `Resolved.* × Scanned` over a dirty context waits behind the sheet.** Task 7's `resolved()`
answers every `Scanned` with `scan(input)`, whose first line sends a dirty-context scan to
`Queued(input.tag, ScanState.Idle)` — which closes the sheet and loses whatever unsaved input made the context
dirty, while the body's disposal reports clean and releases the scan a frame later. A queued scan resumes into
the surface it interrupted (controller ruling N7, ruled for every `Resolved.*` sheet and not only for
`Unknown`), and while a sheet is up that surface is the sheet: on `Unknown` the input at stake is the name being
typed into the sheet itself, on every other variant it is the `Item` editor's draft underneath it (task 11). In
`resolved()`, replace

```kotlin
            is ScanInput.Scanned -> scan(input)
```

with

```kotlin
            // 5.9: a scan arriving over a dirty context waits behind *this* sheet, whichever variant it shows,
            // so the chip explains the wait and the unsaved input survives it (N7). Every state that is not a
            // sheet keeps `scan()`'s own `Queued(tag, Idle)`.
            is ScanInput.Scanned ->
                if (input.context.dirty) {
                    Transition(ScanState.Queued(input.tag, state))
                } else {
                    scan(input)
                }
```

`scan()` itself is not touched: `Idle`, `Resolving`, `Provisional`, `Failed`, `Stowing` and `Linking` keep the
rows task 7 wrote for them — `Provisional` included, whose guess is still being resolved and which N7's ruling
does not name. While the state is `Queued`, `queued()` drops `AutoDismissElapsed` with everything else it does
not name, so the sheet stays up until the field settles, until **Create** (9f), or until the user dismisses it.
`Dismiss` and the scrim are the user asking for the surface to go away, so `queued()`'s `Idle` takes the waiting
scan with it — the one place a scan is dropped on purpose (5.9) — and Back does the same on every variant but
`Unknown`, whose own field it discards instead (step 14).

**9f. `Queued(resume = Resolved.Unknown) × Create(name)`.** While the scan waits, the sheet still shows the name
field and **Create** (step 13), and spec 4.4 and 5.9 say that tapping it performs the create *and* releases the
scan in the same transition. It has to be one transition, not two: the tap also settles the field, and after
N12 that settle reaches the reducer through the events channel while `Create` is reduced directly, so `Create`
normally arrives first — against `Queued`, where task 7 drops it. Add this arm to `queued()`, above its
`Dismiss, Back` row:

```kotlin
            // 5.9: the sheet's Create while a scan waits performs the write and releases the scan together,
            // so the release never depends on which side of the tap `FieldSettled` lands (N7, N12).
            is ScanInput.Create -> queuedCreate(state, input.name)
```

and add beside `endsResume()`:

```kotlin
    private fun queuedCreate(
        state: ScanState.Queued,
        typed: String,
    ): Transition {
        val resume = state.resume
        if (resume !is ScanState.Resolved) return Transition(state)
        val created = create(resume, resume.resolution, typed)
        // A blank name sends nothing (9b), and then the scan just keeps waiting.
        if (created.effects.isEmpty()) return Transition(state)
        return Transition(created.state, created.effects + release(state).effects)
    }
```

`create()` is 9b's; it returns the state with no effects for anything but an `Unknown` resolution, which is what
makes the `resume !is Resolved.Unknown` case fall through to "the scan keeps waiting". `release()` is the one
line task 7's `FieldSettled` arm already builds, extracted so both rows say it once — replace that arm's body
with a call to it:

```kotlin
            ScanInput.FieldSettled -> release(state)
```

```kotlin
    /** The waiting scan re-enters past hygiene and dedupe, and the surface it interrupted comes back (5.6). */
    private fun release(state: ScanState.Queued): Transition =
        Transition(
            state.resume,
            listOf(ScanEffect.BeginRow(state.tag.copy(at = clock.now()), null)),
        )
```

Since 9e now queues behind every variant, `resume` is a `Resolved` that is not `Unknown` whenever the dirty
surface was the screen underneath; `create()`'s own guard is what turns that tap — which those variants do not
compose anyway — into "the scan keeps waiting". A `Done` arm already in `queued()` is left exactly as it is: it
is the Stow exit of 4.3, it releases into `Idle` rather than into the surface `release()` restores, and no sheet
sends `Done`, so a queued sheet is untouched by it.

The `FieldSettled` that the same tap sends arrives afterwards, against a state that is no longer `Queued`, and
`resolved()` has no `FieldSettled` row — so exactly one `BeginRow` goes out however the two are ordered. The
released scan is enqueued with the context the host has already written clean (step 13), so 9e does not queue it
again.

`resolved()` already carries `@Suppress("CyclomaticComplexMethod", "LongMethod")` and gains one branch;
`queued()` gains one and stays far under the threshold; the four new private functions (`openable`, `create`,
`queuedCreate`, `release`) are small, so detekt stays quiet. `ScanMachine.kt`'s imports do not change: `JobRef`,
`RowStatus` and `SessionCommand` are already there, and no new type is referenced.

**9g. The sheet stays up while the scan waits (`ScanViewModel`).** `model()` answers `null` for every state its
`when` does not name, `Queued` among them, so without this the sheet would still close — and 9e's `Queued` would
hold a `Resolved` nobody renders. Two edits in `app/shared/src/commonMain/kotlin/com/taldro/app/vm/ScanViewModel.kt`,
and nothing else in the file: one trailing field on `SheetModel`,

```kotlin
data class SheetModel(
    val state: ScanState,
    val path: List<String>?,
    val writesEnabled: Boolean,
    val viewer: Boolean,
    val error: TaldroError?,
    /** A scan is waiting behind this sheet (5.9); the body shows the queued chip and disables what it must. */
    val queued: Boolean = false,
)
```

— defaulted, so task 7's four `SheetModel(…)` call sites need no change — and one arm in `model()`, directly
above its `else -> null`:

```kotlin
            // A queued scan keeps the sheet it interrupted, whichever variant that is (5.9, N7).
            is ScanState.Queued ->
                (state.resume as? ScanState.Resolved)
                    ?.let { model(it, inventory, error)?.copy(queued = true) }
```

`ScanState` is already imported by the file, and the recursive call reuses the `Resolved` arm above it, so the
path, the viewer flag and the error are computed exactly once and in one place. A `Queued` whose resume is
`Idle`, `Stowing` or `Linking` still answers `null`, as it does today: the Stow panel, not the sheet, renders
those (task 9).

**Not in this task:** `Resolved.Here × StowInto` builds `ScanState.Stowing` today — task 7's row — but the
`StowController` it eventually needs lands in task 9, so `ControllerFactory` still throws for `JobRef.Stow`.
Nothing in this task enters `Stowing`: the sheet composes `resolve.stowInto` and flow 06 never taps it.

- [ ] **Step 10: Verify the pipeline arms, and hold the auto-dismiss while a sheet write runs**

Task 7's `ScanPipeline` already runs all three effects the sheet produces, and runs them better than a
hand-rolled arm would: `Perform` goes through the single `events` channel, which is what enforces "no two
writes in flight" (Global Constraints, One writer); `FetchPath` feeds back an `ItemRefreshed` carrying both the
item and `active.current.value`; `SendCommand` is a `trySend` on the session channel. `runRow`, `feedbackFor` (with the
`AlreadyThere → NEUTRAL` rule of 3.4) and `intensityFor` exist. **Write none of that again** — a second
`feedbackFor` is a redeclaration, and a `Perform` arm that calls the controller inline breaks the one-writer
rule. The only edit this step makes is the auto-dismiss guard at the end of it; the four greps come first.

```bash
grep -n 'is ScanEffect.Perform ->' -A 12 app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanPipeline.kt
grep -n 'is ScanEffect.FetchPath ->' -A 8 app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanPipeline.kt
grep -n 'is ScanEffect.SendCommand ->' app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanPipeline.kt
grep -c 'private fun feedbackFor' app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanPipeline.kt
grep -n 'private var dismissJob\|AUTO_DISMISS_MS\|private suspend fun runRow' \
  app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanPipeline.kt
```

Expected: the `Perform` arm builds `controllers.from(effect.ref)`, begins the row when `effect.row` is null and
`events.send(ScanEvent.Perform(...))`s it; the `FetchPath` arm calls `items.get`, reads the path names off the
`ItemDetail` and reduces `ScanInput.ItemRefreshed(detail.toItem(), active.current.value, path)`; the
`SendCommand` arm is a single
`sessionCommands.trySend`; `feedbackFor` is declared exactly once; `dismissJob`, `AUTO_DISMISS_MS` and
`runRow(row, tag, controller, given)` are all there, which is what the guard below edits. Every one of these was dead before this task only because
`ControllerFactory.from` threw — step 5 is what brings them to life, which is what `ScanPipelineSheetTest`
proves. If an arm is genuinely missing, add it in the shape above (through `events`, never inline) and say so
in the PR.

**The one edit here: `StartAutoDismiss` does not re-arm a timer a write is holding.** Spec 4.4 and 5.9's timer
table: the 8 s auto-dismiss is *paused while a sheet write is in flight*. Every sheet write reaches the pipeline
as `[CancelAutoDismiss, Perform(…)]`, and while it runs the `Unknown` sheet's settle produces a
`ContextChanged(dirty = false)` whose 9d arm answers `StartAutoDismiss` — behind the tap, always, because that
change travels through a `StateFlow` and a collector. No ordering in the UI and no pair of inputs in the reducer
can tell that clean context from a cleared field's, so the rule belongs where the timer and the running row are
both known: the pipeline. `runRow` is the one place a row is in flight, and it shares the single
`stateDispatcher` with every reduction, so a plain counter is enough — the same treatment `lastAccepted` gets.
Add the field beside `dismissJob`:

```kotlin
    /** Rows the drain is running. While one is, the 8 s auto-dismiss stays down (4.4); `Performed` arms it. */
    private var rowsInFlight = 0
```

guard the arm in `run`:

```kotlin
            ScanEffect.StartAutoDismiss -> {
                dismissJob?.cancel()
                dismissJob =
                    if (rowsInFlight > 0) null else timer(AUTO_DISMISS_MS) { ScanInput.AutoDismissElapsed }
            }
```

and count the row in `runRow`, releasing it in a `finally` **before** the `Performed` that re-arms the timer, so
a controller that throws cannot leave the sheet unable to dismiss itself:

```kotlin
    private suspend fun runRow(row: RowId, tag: String, controller: JobController, given: Resolution? = null) {
        rowsInFlight++
        val outcome =
            try {
                controller.onResolution(given ?: resolveOnce(tag))
            } finally {
                rowsInFlight--
            }
        tape.finish(row, outcome)
        haptics.play(feedbackFor(outcome.status), intensityFor(outcome.status))
        reduce(ScanInput.Performed(row, outcome))
    }
```

Nothing else in the file changes, and no test's end state moves: every row this plan runs finishes, and its
`Performed` arms the timer on the way out (`performed()` emits `StartAutoDismiss` for every outcome). What the
guard removes is the window in which a sheet could dismiss itself — and drop the name field with it — in the
middle of its own POST.

- [ ] **Step 11: Run the machine and pipeline tests until green**

```bash
cd app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.scan.*' --tests 'com.taldro.app.job.*'
```

Expected: `BUILD SUCCESSFUL`, `0 failed`, with the 16 `ScanMachineSheetTest` cases and the 3 `ScanPipelineSheetTest` cases listed beside task 7's own classes — `ScanMachineTest` and `ScanPipelineTest` included, which is the check that the four amendments changed no row task 7 owns. If `switchFromTheSheetSwitchesTheInventoryAndResubmitsTheTag` fails on "Session ran the command off the channel" with the old inventory still active, check `Session`'s `SwitchInventory` handler (task 4) first: a handler that takes `sessionMutex` and then calls a `selectInventory` that takes it again suspends forever, and `runCurrent()` returns with the command unapplied — fix it there, not here.

- [ ] **Step 12: `QuantityStepper` and `HoldToConfirm`**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/QuantityStepper.kt`:

```kotlin
package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.theme.itemName

/** API section 10: a quantity never leaves 0…1 000 000, so neither does the stepper. */
const val MIN_QUANTITY = 0

const val MAX_QUANTITY = 1_000_000

/**
 * The ± stepper of spec 4.4. The caller passes the three testTags (the sheet's are `resolve.qty*`), so the control
 * names no screen of its own and each of its nodes carries exactly one tag.
 */
@Composable
fun QuantityStepper(
    value: Int,
    onDelta: (Int) -> Unit,
    minusTag: String,
    plusTag: String,
    valueTag: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        FilledTonalButton(
            onClick = { onDelta(-1) },
            enabled = enabled && value > MIN_QUANTITY,
            modifier =
                Modifier
                    .size(48.dp)
                    .semantics { contentDescription = "One fewer" }
                    .testTag(minusTag),
        ) {
            Text("−")
        }
        Text(
            text = value.toString(),
            style = MaterialTheme.typography.itemName,
            modifier = Modifier.padding(horizontal = 16.dp).testTag(valueTag),
        )
        FilledTonalButton(
            onClick = { onDelta(1) },
            enabled = enabled && value < MAX_QUANTITY,
            modifier =
                Modifier
                    .size(48.dp)
                    .semantics { contentDescription = "One more" }
                    .testTag(plusTag),
        ) {
            Text("+")
        }
    }
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/HoldToConfirm.kt`. Spec 3.3 and section 10: 600 ms with a progress ring, no dialogs, and a double tap instead of a hold while touch exploration is on — `AccessibilityManager.calculateRecommendedTimeoutMillis` is the one commonMain-safe signal that a screen reader is running (it extends the timeout it is given).

```kotlin
package com.taldro.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private const val HOLD_PROBE_MS = 1_000L

/**
 * A destructive action (spec 3.3): press and hold for [holdMillis] while a ring fills. There are no confirmation
 * dialogs anywhere in this app. With touch exploration on, a double tap confirms instead, because a screen
 * reader consumes the long press.
 */
@Composable
fun HoldToConfirm(
    onConfirmed: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    holdMillis: Long = 600L,
    content: @Composable RowScope.() -> Unit,
) {
    val manager = LocalAccessibilityManager.current
    val exploring =
        (
            manager?.calculateRecommendedTimeoutMillis(
                originalTimeoutMillis = HOLD_PROBE_MS,
                containsIcons = true,
                containsText = true,
                containsControls = true,
            ) ?: HOLD_PROBE_MS
        ) > HOLD_PROBE_MS
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Box(
        modifier =
            modifier
                .heightIn(min = 56.dp)
                .semantics(mergeDescendants = true) {
                    onClick(label = if (exploring) "Double tap to confirm" else "Hold to confirm") { false }
                }
                .pointerInput(enabled, exploring, holdMillis) {
                    if (!enabled) return@pointerInput
                    detectTapGestures(
                        onDoubleTap = { if (exploring) onConfirmed() },
                        onPress = {
                            if (exploring) {
                                tryAwaitRelease()
                            } else {
                                val fill =
                                    scope.launch {
                                        progress.animateTo(
                                            targetValue = 1f,
                                            animationSpec = tween(holdMillis.toInt(), easing = LinearEasing),
                                        )
                                    }
                                tryAwaitRelease()
                                fill.cancel()
                                val reached = progress.value >= 1f
                                scope.launch { progress.snapTo(0f) }
                                if (reached) onConfirmed()
                            }
                        },
                    )
                },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
        if (progress.value > 0f) {
            CircularProgressIndicator(
                progress = { progress.value },
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(end = 16.dp).align(Alignment.CenterEnd),
            )
        }
    }
}

/** The label-only form, for a bar button whose whole body is one word (task 9's Stow banner uses it). */
@Composable
fun HoldToConfirm(
    label: String,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    HoldToConfirm(onConfirmed = onConfirm, modifier = modifier, enabled = enabled) {
        OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
            Text(label)
        }
    }
}
```

- [ ] **Step 13: `ResolveSheet`**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ResolveSheet.kt`. Six variants plus the
skeleton, the provisional rendering with every mutating control disabled, and the **Dismiss** control; the sheet
body is the thumb zone itself, so it holds its own actions rather than nesting a screen-level `ThumbBar`. The
drag handle of 3.3 belongs to the host (step 14), because the height it changes is the host's. A sheet with a
scan waiting behind it (`model.queued`, step 9g) shows the queued chip and disables every control the reducer
drops while `Queued`; the `Unknown` name field, **Create** and **Dismiss** stay live, because those are the
three that end the wait. Only a `Resolved` sheet is ever queued (9e queues from `resolved()` alone), so
`ProvisionalBody` takes no such flag.

**The body only.** The host is task 7's `com.taldro.app.ui.ResolveSheetHost`, whose body step 14 fills in; this
file declares no host, because a second `ResolveSheetHost` in `com.taldro.app.ui.screens` — a package
`TaldroApp.kt` already imports from — would shadow it at the one call site. `ResolveSheet` is a plain `Column`:
it is not a `ModalBottomSheet` and opens no window of its own (step 14 and Plan defects 3 say why), so it also
takes no `SheetState` and collects no navigation flow.

```kotlin
package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import com.taldro.app.images.ImageRef
import com.taldro.app.images.thumbRef
import com.taldro.app.scan.Resolution
import com.taldro.app.scan.ScanInput
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.variantName
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.ProgressHairline
import com.taldro.app.ui.components.QuantityStepper
import com.taldro.app.ui.components.QueuedChip
import com.taldro.app.ui.theme.body
import com.taldro.app.ui.theme.extended
import com.taldro.app.ui.theme.itemName
import com.taldro.app.ui.theme.tagMono
import com.taldro.app.vm.SheetModel

/** The sheet body. Pure rendering of [SheetModel]: every action is one [ScanInput]. */
@Composable
fun ResolveSheet(
    model: SheetModel,
    images: ImageLoader?,
    onInput: (ScanInput) -> Unit,
    onDirtyChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val writes = model.writesEnabled && !model.viewer
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .testTag(Tags.RESOLVE_SHEET)
                .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetTopRow(model, onInput)
        // A scan is waiting behind this sheet (5.9); the chip is task 7's, tagged `scan.queuedChip`. It is the
        // only node carrying that tag: `ScanIdleContent` draws none while the resume is a sheet (step 1), and
        // the Stow panel that also composes it is never on screen with the sheet.
        if (model.queued) QueuedChip()
        if (model.viewer) {
            Text(
                text = "Viewer in this inventory",
                style = MaterialTheme.typography.body,
                modifier = Modifier.testTag(Tags.RESOLVE_VIEWER_NOTE),
            )
        }
        // The Failed body renders its own resolve.error beside Retry; a second banner would repeat both tags.
        model.error?.takeUnless { showsOwnError(model.state) }?.let { error ->
            ErrorBanner(
                error = error,
                tag = Tags.RESOLVE_ERROR,
                codeTag = Tags.RESOLVE_ERROR_CODE,
            )
        }
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (val state = model.state) {
                is ScanState.Resolving ->
                    ProgressHairline(visible = true, modifier = Modifier.testTag(Tags.RESOLVE_PROGRESS))
                is ScanState.Provisional -> ProvisionalBody(state, model, images, onInput)
                is ScanState.Resolved -> ResolvedBody(state, model, images, writes, onInput, onDirtyChanged)
                is ScanState.Failed -> FailedBody(state, model.queued, onInput)
                else -> Unit
            }
        }
    }
}

@Composable
private fun SheetTopRow(
    model: SheetModel,
    onInput: (ScanInput) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val variant = variantOf(model.state)
        if (variant != null) {
            Text(
                text = variant,
                style = MaterialTheme.typography.labelLarge,
                color = variantColor(model.state),
                modifier = Modifier.testTag(Tags.RESOLVE_VARIANT),
            )
        } else {
            Text(text = "Reading…", style = MaterialTheme.typography.labelLarge)
        }
        TextButton(
            onClick = { onInput(ScanInput.Dismiss) },
            modifier = Modifier.testTag(Tags.RESOLVE_DISMISS),
        ) {
            Text("Dismiss")
        }
    }
}

/**
 * `SheetModel.error` is the state's own error on a `Failed` sheet and the newest failed Tape row's on a resolved one
 * (task 7). A `Failed` body shows its error itself, so the sheet-level banner stands down for it.
 */
private fun showsOwnError(state: ScanState): Boolean =
    state is ScanState.Failed || (state is ScanState.Resolved && state.resolution is Resolution.Failed)

/** `resolve.variant` renders the `Resolution` class name verbatim (spec 3.2); a provisional sheet is a `Here`. */
private fun variantOf(state: ScanState): String? =
    when (state) {
        is ScanState.Provisional -> "Here"
        is ScanState.Resolved -> state.resolution.variantName
        is ScanState.Failed -> "Failed"
        else -> null
    }

@Composable
private fun variantColor(state: ScanState): Color =
    when (state) {
        is ScanState.Provisional -> MaterialTheme.extended.live
        is ScanState.Failed -> MaterialTheme.extended.refused
        is ScanState.Resolved ->
            when (state.resolution) {
                is Resolution.Here -> MaterialTheme.extended.live
                is Resolution.TrashedHere -> MaterialTheme.extended.trashed
                is Resolution.Failed -> MaterialTheme.extended.refused
                else -> MaterialTheme.extended.unknown
            }
        else -> MaterialTheme.colorScheme.onSurface
    }

@Composable
private fun SheetHeader(
    name: String,
    path: List<String>?,
    thumb: Any?,
    images: ImageLoader?,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AsyncImage(
            model = thumb,
            imageLoader = images ?: SingletonImageLoader.get(LocalPlatformContext.current),
            contentDescription = null,
            modifier = Modifier.size(64.dp).testTag(Tags.RESOLVE_THUMB),
        )
        Column {
            Text(
                text = name,
                style = MaterialTheme.typography.itemName,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag(Tags.RESOLVE_NAME),
            )
            Text(
                text = path.orEmpty().joinToString(" › "),
                style = MaterialTheme.typography.body,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag(Tags.RESOLVE_PATH),
            )
        }
    }
}

/** The slot every variant's primary action sits in, so a flow can tap `resolve.primary` whatever the variant. */
@Composable
private fun PrimarySlot(content: @Composable () -> Unit) {
    Box(modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_PRIMARY)) { content() }
}

@Composable
private fun ProvisionalBody(
    state: ScanState.Provisional,
    model: SheetModel,
    images: ImageLoader?,
    onInput: (ScanInput) -> Unit,
) {
    SheetHeader(state.guess.name, model.path, state.guess.thumbUrl?.let { ImageRef(it) }, images)
    ProgressHairline(visible = true, modifier = Modifier.testTag(Tags.RESOLVE_PROGRESS))
    PrimarySlot {
        Button(
            onClick = { onInput(ScanInput.Open) },
            modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_OPEN),
        ) {
            Text("Open")
        }
    }
    // No mutating control on an unconfirmed guess (5.4): the writing buttons arrive with the confirmation.
}

@Composable
private fun ResolvedBody(
    state: ScanState.Resolved,
    model: SheetModel,
    images: ImageLoader?,
    writes: Boolean,
    onInput: (ScanInput) -> Unit,
    onDirtyChanged: (Boolean) -> Unit,
) {
    // While a scan waits behind the sheet the reducer answers `Create`, `Dismiss` and `Back` and drops every
    // other input (9f), so each variant shows its controls disabled rather than live and inert — N6's rule for
    // the Stow panel, applied to the sheet. `Unknown`'s name field and **Create** stay live: they are what
    // releases the waiting scan.
    when (val r = state.resolution) {
        is Resolution.Here -> HereBody(state, r, model, images, writes, onInput)
        is Resolution.TrashedHere -> TrashedBody(r, model, images, writes, onInput)
        is Resolution.Elsewhere -> ElsewhereBody(r, model.queued, onInput)
        is Resolution.Several -> SeveralBody(r, model.queued, onInput)
        is Resolution.Unknown -> UnknownBody(r, writes, model.queued, onInput, onDirtyChanged)
        is Resolution.Failed -> FailedBody(ScanState.Failed(state.tag, r.error, r.guess), model.queued, onInput)
    }
}

@Composable
private fun HereBody(
    state: ScanState.Resolved,
    r: Resolution.Here,
    model: SheetModel,
    images: ImageLoader?,
    writes: Boolean,
    onInput: (ScanInput) -> Unit,
) {
    // Every control here is one the reducer drops while a scan waits, so they are disabled together (5.9).
    val actionsEnabled = !model.queued
    SheetHeader(r.item.name, model.path, r.item.thumbRef(), images)
    QuantityStepper(
        value = state.pendingQuantity ?: r.item.quantity,
        onDelta = { onInput(ScanInput.Quantity(it)) },
        minusTag = Tags.RESOLVE_QTY_MINUS,
        plusTag = Tags.RESOLVE_QTY_PLUS,
        valueTag = Tags.RESOLVE_QTY_VALUE,
        enabled = writes && actionsEnabled,
    )
    PrimarySlot {
        Button(
            onClick = { onInput(ScanInput.Open) },
            enabled = actionsEnabled,
            modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_OPEN),
        ) {
            Text("Open")
        }
    }
    if (writes) {
        if (r.item.parentId != null) {
            OutlinedButton(
                onClick = { onInput(ScanInput.CheckOut) },
                enabled = actionsEnabled,
                modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_CHECK_OUT),
            ) {
                Text("Take out of box")
            }
        }
        OutlinedButton(
            onClick = { onInput(ScanInput.PutInBox) },
            enabled = actionsEnabled,
            modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_PUT_IN_BOX),
        ) {
            Text("Put in box…")
        }
        OutlinedButton(
            onClick = { onInput(ScanInput.StowInto) },
            enabled = actionsEnabled,
            modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_STOW_INTO),
        ) {
            Text("Put things in this")
        }
    }
    if (r.elsewhere.isNotEmpty()) {
        AssistChip(
            onClick = { },
            label = { Text("Also in ${r.elsewhere.first().inventory.name}") },
            modifier = Modifier.testTag(Tags.RESOLVE_ELSEWHERE_CHIP),
        )
    }
}

@Composable
private fun TrashedBody(
    r: Resolution.TrashedHere,
    model: SheetModel,
    images: ImageLoader?,
    writes: Boolean,
    onInput: (ScanInput) -> Unit,
) {
    val actionsEnabled = !model.queued
    SheetHeader(r.item.name, model.path, r.item.thumbRef(), images)
    Text(text = "In trash", style = MaterialTheme.typography.body, color = MaterialTheme.extended.trashed)
    if (writes) {
        PrimarySlot {
            Button(
                onClick = { onInput(ScanInput.Restore) },
                enabled = actionsEnabled,
                modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_RESTORE),
            ) {
                Text("Restore")
            }
        }
    }
    OutlinedButton(
        onClick = { onInput(ScanInput.Open) },
        enabled = actionsEnabled,
        modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_OPEN),
    ) {
        Text("Open")
    }
}

@Composable
private fun ElsewhereBody(
    r: Resolution.Elsewhere,
    queued: Boolean,
    onInput: (ScanInput) -> Unit,
) {
    Text(
        text = r.match.item.name,
        style = MaterialTheme.typography.itemName,
        modifier = Modifier.testTag(Tags.RESOLVE_NAME),
    )
    PrimarySlot {
        Button(
            onClick = { onInput(ScanInput.Switch) },
            enabled = !queued,
            modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_SWITCH),
        ) {
            Text("Switch to ${r.match.inventory.name}")
        }
    }
}

@Composable
private fun SeveralBody(
    r: Resolution.Several,
    queued: Boolean,
    onInput: (ScanInput) -> Unit,
) {
    Text(
        text = "Found in ${r.matches.size} inventories",
        style = MaterialTheme.typography.itemName,
        modifier = Modifier.testTag(Tags.RESOLVE_NAME),
    )
    r.matches.forEachIndexed { n, match ->
        OutlinedButton(
            onClick = { onInput(ScanInput.Pick(n)) },
            enabled = !queued,
            modifier = Modifier.fillMaxWidth().testTag(Tags.resolveMatch(n)),
        ) {
            Text("${match.inventory.name} › ${match.item.name}")
        }
    }
}

@Composable
private fun UnknownBody(
    r: Resolution.Unknown,
    writes: Boolean,
    queued: Boolean,
    onInput: (ScanInput) -> Unit,
    onDirtyChanged: (Boolean) -> Unit,
) {
    var name by remember(r.tag) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    DisposableEffect(r.tag) { onDispose { onDirtyChanged(false) } }
    Text(
        text = "New tag",
        style = MaterialTheme.typography.itemName,
        modifier = Modifier.testTag(Tags.RESOLVE_NAME),
    )
    Text(text = r.tag, style = MaterialTheme.typography.tagMono)
    if (writes) {
        // Inside the branch: a viewer's sheet has no field, and requesting focus with nothing attached throws.
        LaunchedEffect(r.tag) { focus.requestFocus() }
        OutlinedTextField(
            value = name,
            onValueChange = {
                name = it
                onDirtyChanged(it.isNotBlank())
            },
            singleLine = true,
            label = { Text("Name") },
            modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag(Tags.RESOLVE_CREATE_NAME),
        )
        PrimarySlot {
            // The field is settled *before* the input goes out, so `AppGraph.scanContext` is already clean when
            // the reducer releases a scan waiting behind it (9f) and it is not queued a second time. The
            // `ContextChanged(dirty = false)` this produces reaches the reducer behind the tap's own
            // `CancelAutoDismiss` — it travels through a `StateFlow` and `ScanContextProvider`, so it always
            // does — and 9d answers it with `StartAutoDismiss`; the pipeline is what refuses to re-arm while
            // this create is in flight (step 10), because no ordering here can.
            Button(
                onClick = {
                    onDirtyChanged(false)
                    onInput(ScanInput.Create(name))
                },
                enabled = name.isNotBlank(),
                modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_CREATE),
            ) {
                Text("Create item")
            }
        }
        OutlinedButton(
            onClick = { onInput(ScanInput.Attach) },
            // Attach leaves the sheet, which a waiting scan would outlive with nowhere to land; the chip above
            // says why it is inert until the field settles (5.9).
            enabled = !queued,
            modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_ATTACH),
        ) {
            Text("Attach to an existing item…")
        }
    }
}

@Composable
private fun FailedBody(
    state: ScanState.Failed,
    queued: Boolean,
    onInput: (ScanInput) -> Unit,
) {
    Text(
        text = state.guess?.name ?: "Could not read that tag",
        style = MaterialTheme.typography.itemName,
        modifier = Modifier.testTag(Tags.RESOLVE_NAME),
    )
    ErrorBanner(
        error = state.error,
        tag = Tags.RESOLVE_ERROR,
        codeTag = Tags.RESOLVE_ERROR_CODE,
    )
    PrimarySlot {
        Button(
            onClick = { onInput(ScanInput.Retry) },
            enabled = !queued,
            modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_RETRY),
        ) {
            Text("Retry")
        }
    }
}
```

- [ ] **Step 14: Fill in task 7's `ResolveSheetHost`, in `TaldroApp.kt`**

Task 7 declared the host and its call site; this step replaces the body, adds the two parameters the body needs,
and adds the navigation collector beside it. Everything happens in
`app/shared/src/commonMain/kotlin/com/taldro/app/ui/TaldroApp.kt`, package `com.taldro.app.ui` — **no second
`ResolveSheetHost` is created anywhere**, because `TaldroApp.kt` would then hold a same-package declaration and
an import of another one with the same name.

Four decisions this step makes; step 15 verifies the first on the device:

1. **The sheet is composed in the tree, not in a popup.** `ModalBottomSheet` hosts its content in a window of
   its own — a second Compose root — which does not inherit the root semantics `Box` in `MainActivity`, where
   the Global Constraints set `testTagsAsResourceId = true` exactly once. No `resource-id` would then be emitted
   for `resolve.sheet`, `resolve.variant`, `resolve.createName`, `resolve.create` or `resolve.dismiss`, and
   Maestro selects by `id:` only, so every assertion in flow 06 (step 16) and every `resolve.*` row of the
   testTag catalogue would fail to resolve. An in-tree scrim plus a bottom-aligned `Surface` gives the same
   modal behaviour — 45 % height, tap-outside to dismiss, content above the `NavHost` on `Scan`, `Item` and
   `Browse` alike — inside the one semantics tree the constraint names. It is what the README's Navigation
   constraint prescribes: an in-tree modal sheet above the `NavHost`, not a `ModalBottomSheet` (Plan defects 3).
   The scrim is a real control — the tap-outside of 4.4 — so it carries `resolve.scrim`: task 14's audit fails
   any interactive node without a tag, and clearing its semantics would hide the control instead of naming it.
2. **The `Unknown` name field writes `AppGraph.scanContext` itself.** This is the README's rule for reporting
   `ScanContext.dirty`, the one task 11's `ItemViewModel` follows: `reportDirty` puts the flag into
   `scanContext` and, when it clears, sends `FieldSettled`. A scan that arrives while the field holds text reads
   `dirty` from `scanContext` as it is enqueued and waits as `Queued`, behind this very sheet (5.9, step 9e);
   whenever the field settles — **Create**, a field cleared back to blank, Back with a scan waiting, or the body
   leaving the composition — the flag is already clean when the scan is released, so it is never queued again.
   That is why **Create** reports the settle before it sends its input, and why the reducer, not the ordering,
   is what releases the scan (9f). A flag forwarded through the
   composition, a holder a provider folds in on its next run, would reach the pipeline a frame after the
   `FieldSettled` the same tap sends, which is the race the rule exists to prevent. The reducer hears the change
   the way it hears every change of the context: task 7's `ScanContextProvider` collects `scanContext` and
   forwards each value as `ContextChanged`, which is what step 9d's arm pauses and resumes the 8 s auto-dismiss
   on. `reportDirty` changes nothing but `dirty` (`copy(dirty = …)`), so the half `ScanContextProvider` derives
   from the back stack survives it, and it sends no `ContextChanged` of its own — the provider's would arrive as
   a duplicate. The field calls back on every keystroke, so only a change is written.
3. **The collector reaches `Item` and `Browse` through defaulted lambdas.** `ScanNavigationCollector` hands
   `OpenItem`'s id to `onOpenItem` and each picker's `BrowseRoute` to `onOpenBrowse`, and this task leaves both at
   their `{}` defaults: `MainNavHost` declares no `ItemRoute` destination until task 11 and no `BrowseRoute` one
   until task 10, and `NavHostController.navigate` throws for a route the graph does not declare — `main`, which
   staging runs, must never do that between merges. Until then **Open**, **Put in box…** and **Attach to an
   existing item…** close the sheet and open nothing. Task 10 passes `onOpenBrowse = navigator::openBrowse` and
   task 11 `onOpenItem = navigator::openItemFromScan`, each in the step that declares its destination — the
   pattern task 7 set for `ScanScreen`'s `onBrowse` and `onOpenItem`.
4. **Back and the drag handle belong to the host, because the sheet's presence and height are the host's.**
   Spec 4.3 and 4.4: Back with the sheet open dismisses it and the state returns to `Idle`. The handler is
   composed only inside the early-returned body, so it is registered exactly while a sheet is up and hands Back
   back to whatever screen is underneath the moment the sheet closes; being composed after `MainNavHost` in the
   same `Box`, its callback is added to the dispatcher later and therefore runs first, which is why an open
   sheet — and not the screen below it — answers Back (step 16's flow asserts that on the device). It sends
   `ScanInput.Back`, which task 7's `resolving()`, `provisional()`, `resolved()`, `failed()` and `queued()` all
   already answer with `Idle` — except while a scan is waiting behind the sheet's own name field, which only the
   `Unknown` body has, where 4.4 makes Back discard the typed name rather than the scan: the handler settles the
   field instead, which releases the scan through `FieldSettled`, and the sheet follows it. Sending `Back` there
   would close the sheet *and* drop the scan, which is the one outcome that section rules out. Behind every
   other variant the unsaved input is the screen's underneath, not the sheet's, so Back stays 4.3's dismiss:
   `queued()` answers it with `Idle` and the waiting scan goes with the sheet, exactly as **Dismiss** and the
   scrim do (5.9). Spec 3.3: the sheet opens at 45 % so the primary action lands under the thumb,
   and a vertical drag on its handle expands it to full height. The handle is a control, so it carries
   `resolve.handle` (task 14's audit fails an interactive node without a tag), and it exposes `expand` /
   `collapse` semantics actions so a screen reader — for which a drag is not available — reaches the same
   state. The expanded flag lives in the host's composition and nowhere else: when `sheet` goes null the whole
   subtree leaves the composition, so the next sheet opens at 45 % again.

Replace task 7's empty host — its KDoc, its `@Suppress("UnusedParameter")`, which nothing needs once every
parameter is read, and its body — with:

```kotlin
/** Spec 3.3: the sheet occupies 45 % of the screen, and the thumb zone is its own body. */
private const val SHEET_FRACTION = 0.45f

/** …and a drag on the handle takes it there, in either direction, once it is past the handle's threshold. */
private const val EXPANDED_FRACTION = 1f

/**
 * The sheet slot, composed above the `NavHost` so it opens over `Scan`, `Item` and `Browse` alike (section 4).
 * It is a scrim and a `Surface` in this composition, not a `ModalBottomSheet`: a popup would open a second
 * Compose root, which `MainActivity`'s `testTagsAsResourceId` node does not reach, and Maestro selects by
 * `id:` only (9.3, and the testTag Global Constraint). [scanContext] is `AppGraph.scanContext`, where the
 * `Unknown` name field reports its unsaved input through [reportDirty].
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ResolveSheetHost(
    sheet: SheetModel?,
    vm: ScanViewModel,
    images: ImageLoader?,
    scanContext: MutableStateFlow<ScanContext>,
) {
    val model = sheet ?: return
    // Only while a sheet is up: 4.3's "Back with the sheet open → dismiss the sheet". The moment it closes
    // this whole subtree leaves the composition, so Back belongs to the screen below again — and `expanded`
    // is discarded with it, which is why the next sheet opens at 45 % (3.3). With a scan waiting behind the
    // sheet's *own* name field, 4.4 makes Back discard the typed name instead: settling the field releases
    // that scan, the sheet follows it, and the field is re-keyed empty by the resolution that arrives
    // (step 13). Only the `Unknown` body has a field: behind any other variant the dirty surface is the screen
    // underneath — task 11's `Item` editor — whose flag is not this sheet's to clear, so there Back is 4.3's
    // dismiss and the waiting scan goes with the sheet (5.9, `Queued × Back`).
    val ownsTheDirtyField =
        model.queued && (model.state as? ScanState.Resolved)?.resolution is Resolution.Unknown
    BackHandler(enabled = true) {
        if (ownsTheDirtyField) reportDirty(scanContext, vm, dirty = false) else vm.input(ScanInput.Back)
    }
    var expanded by remember { mutableStateOf(false) }
    val fraction by animateFloatAsState(
        targetValue = if (expanded) EXPANDED_FRACTION else SHEET_FRACTION,
        label = "resolveSheetHeight",
    )
    Box(modifier = Modifier.fillMaxSize()) {
        // Tap outside dismisses (4.4): a real control, so the scrim carries its own tag.
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .testTag(Tags.RESOLVE_SCRIM)
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { vm.input(ScanInput.Dismiss) },
        )
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 3.dp,
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .fillMaxHeight(fraction),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SheetHandle(expanded = expanded, onExpandedChange = { expanded = it })
                ResolveSheet(
                    model = model,
                    images = images,
                    onInput = vm::input,
                    onDirtyChanged = { dirty -> reportDirty(scanContext, vm, dirty) },
                )
            }
        }
    }
}

/**
 * Spec 3.3: the sheet expands to full height only when the user drags it. The bar is small; the node that
 * carries the gesture is a 48 dp row, and it also answers the `expand` / `collapse` accessibility actions,
 * because a drag is not available to a screen reader. It is a control, so it carries `resolve.handle`.
 */
@Composable
private fun SheetHandle(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
) {
    // A short drag is noise; past this much travel the sheet snaps to the other height.
    val threshold = with(LocalDensity.current) { 24.dp.toPx() }
    var travel by remember { mutableStateOf(0f) }
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag(Tags.RESOLVE_HANDLE)
                .semantics(mergeDescendants = true) {
                    contentDescription = "Sheet handle"
                    if (expanded) {
                        collapse {
                            onExpandedChange(false)
                            true
                        }
                    } else {
                        expand {
                            onExpandedChange(true)
                            true
                        }
                    }
                }
                .draggable(
                    orientation = Orientation.Vertical,
                    state = rememberDraggableState { delta -> travel += delta },
                    onDragStopped = {
                        // Up past the threshold expands, down past it collapses; anything shorter is noise.
                        if (travel <= -threshold) onExpandedChange(true)
                        if (travel >= threshold) onExpandedChange(false)
                        travel = 0f
                    },
                ),
    ) {
        Box(
            modifier =
                Modifier
                    .size(width = 32.dp, height = 4.dp)
                    .background(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        shape = MaterialTheme.shapes.extraLarge,
                    ),
        )
    }
}

/**
 * The README's rule for `ScanContext.dirty`, as task 11's `ItemViewModel` follows it: the flag is in
 * `AppGraph.scanContext` before `FieldSettled` is sent, so a scan that arrives meanwhile reads it and waits as
 * `Queued` (5.9), and `FieldSettled` never releases that scan into a context that is still dirty.
 * `ScanContextProvider` forwards the change as `ContextChanged`, which the `Resolved.Unknown` row pauses and
 * resumes the 8 s auto-dismiss on (4.4). The field calls back on every keystroke; only a change is written.
 */
private fun reportDirty(
    scanContext: MutableStateFlow<ScanContext>,
    vm: ScanViewModel,
    dirty: Boolean,
) {
    if (scanContext.value.dirty == dirty) return
    scanContext.update { it.copy(dirty = dirty) }
    if (!dirty) vm.input(ScanInput.FieldSettled)
}

/**
 * The pipeline's navigation effects, handed to the caller. Composed beside the host, never inside it: `OpenItem`
 * arrives in the same transition that closes the sheet, so a collector that lived in the host would be gone
 * before the effect landed. Both lambdas default to doing nothing, because `NavHostController.navigate` throws
 * for a route the graph does not declare: task 10 passes `navigator::openBrowse` when it declares `BrowseRoute`,
 * and task 11 `navigator::openItemFromScan` (which pops to `Scan` first, so sheet-opened items never stack) when
 * it declares `ItemRoute`.
 */
@Composable
fun ScanNavigationCollector(
    navigation: SharedFlow<ScanEffect>,
    onOpenItem: (String) -> Unit = {},
    onOpenBrowse: (BrowseRoute) -> Unit = {},
) {
    val openItem by rememberUpdatedState(onOpenItem)
    val openBrowse by rememberUpdatedState(onOpenBrowse)
    LaunchedEffect(navigation) {
        navigation.collect { effect ->
            when (effect) {
                is ScanEffect.OpenItem -> openItem(effect.itemId)
                is ScanEffect.PickMoveTarget -> openBrowse(BrowseRoute(pickMoveOf = effect.itemId))
                is ScanEffect.PickAttachTarget -> openBrowse(BrowseRoute(pickAttachTag = effect.tag))
                else -> Unit
            }
        }
    }
}
```

`rememberUpdatedState` keeps the one collection alive for the life of the `Main` graph while still calling the
lambdas the latest composition passed: keying the effect on the lambdas would restart the collection whenever a
caller's lambda changed identity, and `navigation` replays nothing to a new collector.

Then update the two lines of task 7's `Main` branch — the collector beside the host, with no navigation lambda
yet, and the host given `images` and `scanContext`:

```kotlin
            Box(modifier = Modifier.fillMaxSize()) {
                MainNavHost(graph, nav, navigator)
                ScanNavigationCollector(graph.pipeline.navigation)
                val sheet by graph.scanViewModel.sheet.collectAsStateWithLifecycle()
                ResolveSheetHost(sheet, graph.scanViewModel, graph.images, graph.scanContext)
            }
```

`navigator` and `nav` are the locals task 7's branch already holds, and `MainNavHost` still takes both;
`ScanContextProvider` stays exactly as task 7 wrote it. The new code needs
`androidx.compose.animation.core.animateFloatAsState`, `androidx.compose.foundation.background`,
`androidx.compose.foundation.clickable`, `androidx.compose.foundation.gestures.Orientation`,
`androidx.compose.foundation.gestures.draggable`, `androidx.compose.foundation.gestures.rememberDraggableState`,
`androidx.compose.foundation.interaction.MutableInteractionSource`,
`androidx.compose.foundation.layout.Column`, `androidx.compose.foundation.layout.fillMaxHeight`,
`androidx.compose.foundation.layout.fillMaxWidth`, `androidx.compose.foundation.layout.height`,
`androidx.compose.foundation.layout.size`,
`androidx.compose.material3.MaterialTheme`, `androidx.compose.material3.Surface`,
`androidx.compose.runtime.getValue`, `androidx.compose.runtime.mutableStateOf`,
`androidx.compose.runtime.remember`, `androidx.compose.runtime.rememberUpdatedState`,
`androidx.compose.runtime.setValue`, `androidx.compose.ui.Alignment`,
`androidx.compose.ui.ExperimentalComposeUiApi`, `androidx.compose.ui.backhandler.BackHandler`,
`androidx.compose.ui.platform.LocalDensity`, `androidx.compose.ui.platform.testTag`,
`androidx.compose.ui.semantics.collapse`, `androidx.compose.ui.semantics.contentDescription`,
`androidx.compose.ui.semantics.expand`, `androidx.compose.ui.semantics.semantics`,
`androidx.compose.ui.unit.dp`, `coil3.ImageLoader`,
`com.taldro.app.scan.Resolution`, `com.taldro.app.scan.ScanContext`, `com.taldro.app.scan.ScanEffect`,
`com.taldro.app.scan.ScanInput`, `com.taldro.app.scan.ScanState`,
`com.taldro.app.ui.nav.BrowseRoute`, `com.taldro.app.ui.screens.ResolveSheet`,
`kotlinx.coroutines.flow.MutableStateFlow`, `kotlinx.coroutines.flow.SharedFlow` and
`kotlinx.coroutines.flow.update`; add each one `TaldroApp.kt` does not already import (task 7's
`ScanContextProvider` and `scanContextOf` already bring several). `Tags` is in this package. Nothing here names
`Navigator`: the collector hands its caller an id or a `BrowseRoute`, and tasks 10 and 11 pass the `Navigator`
methods. `BackHandler` is the one import that comes from step 4's artifact rather than from `compose.ui`, and
the `@OptIn(ExperimentalComposeUiApi::class)` on the host is what Compose Multiplatform 1.9.0 asks for; without
it `:shared:compileCommonMainKotlinMetadata` fails with *This API is experimental and is likely to change in the
future*, and without the artifact `:shared:compileDebugKotlinAndroid` fails with *Unresolved reference
'backhandler'*.

```bash
cd app
./gradlew --no-daemon :shared:compileDebugKotlinAndroid :shared:compileCommonMainKotlinMetadata
grep -rn 'fun ResolveSheetHost' shared/src/commonMain/kotlin/
```

Expected: `BUILD SUCCESSFUL` — `compileCommonMainKotlinMetadata` compiles `commonMain` against the common
libraries alone, which is what proves the sheet uses nothing JVM-only — and exactly one `fun ResolveSheetHost`, in
`ui/TaldroApp.kt`.

**Left out on purpose:** swipe-to-dismiss, and the predictive-back preview `PredictiveBackHandler` offers. The
sheet dismisses by Back, by `resolve.dismiss`, by a tap on the scrim (`resolve.scrim`), and by the 8 s
auto-dismiss; the handle only changes its height.

- [ ] **Step 15: `SmokeTest` v3 on the emulator**

In `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/SmokeTest.kt`, task 7's test broadcasts one tag and waits until `scan.state` reads `Resolved.Unknown`. Its `signs_in_and_a_broadcast_scan_resolves_as_unknown` ends with that `compose.waitUntil { … }` and the comment
`// The sheet node is task 8's; this gate asserts the state only.` — replace the comment with four assertions
(`assertIsDisplayed`, `assertTextEquals` and `onNodeWithTag` are already imported):

```kotlin
        compose.onNodeWithTag(Tags.RESOLVE_SHEET).assertIsDisplayed()
        compose.onNodeWithTag(Tags.RESOLVE_HANDLE).assertIsDisplayed()
        compose.onNodeWithTag(Tags.RESOLVE_VARIANT).assertTextEquals("Unknown")
        compose.onNodeWithTag(Tags.RESOLVE_CREATE_NAME).assertIsDisplayed()
```

Boot the AVD (the SDK is not on `PATH`; address every tool through its root) and run the instrumented suite:

```bash
"$HOME/Android/Sdk/emulator/emulator" -avd taldro-e2e -no-window -no-audio -no-boot-anim \
  -gpu swiftshader_indirect -camera-back virtualscene > /tmp/taldro-emulator.log 2>&1 &
"$HOME/Android/Sdk/platform-tools/adb" wait-for-device
"$HOME/Android/Sdk/platform-tools/adb" shell 'while [ "$(getprop sys.boot_completed)" != "1" ]; do sleep 1; done'
cd app
./gradlew --no-daemon :androidApp:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.taldro.app.android.SmokeTest
```

Expected: `BUILD SUCCESSFUL`, and the connected report under `app/androidApp/build/outputs/androidTest-results/connected/` carries `tests="1" failures="0"` for `SmokeTest`.

Then the check the whole gate depends on: **a `resource-id` really is emitted for the sheet's nodes.** Compose
writes one only for nodes under a semantics node carrying `testTagsAsResourceId`, which `MainActivity` sets once
on the root `Box` (Global Constraints); a sheet rendered in a popup window would be a second Compose root and
carry none, and Maestro selects by `id:` only. Step 14 made the sheet in-tree; prove it from the device, with
the app installed by the run above:

```bash
SDK="$HOME/Android/Sdk"
"$SDK/platform-tools/adb" shell am force-stop com.taldro.app.debug
"$SDK/platform-tools/adb" shell am start -n com.taldro.app.debug/com.taldro.app.android.MainActivity
"$SDK/platform-tools/adb" shell am broadcast -a com.taldro.app.debug.SCAN --es tag e2e-hierarchy-08 \
  -p com.taldro.app.debug
"$SDK/platform-tools/adb" shell uiautomator dump /sdcard/taldro-sheet.xml
"$SDK/platform-tools/adb" shell cat /sdcard/taldro-sheet.xml | tr '>' '\n' | grep -o 'resource-id="resolve[^"]*"'
```

Expected: `resource-id="resolve.scrim"`, `resource-id="resolve.sheet"`, `resource-id="resolve.handle"`,
`resource-id="resolve.variant"`,
`resource-id="resolve.createName"`, `resource-id="resolve.create"` and `resource-id="resolve.dismiss"` all print
(the debug build signs in against whatever session is stored; an unsigned-in device shows `signin.root` instead —
sign in through the runner's sign-in subflow first, or run this after step 16's flow has signed in and left the app
installed). If the dump
holds the sheet's text but no `resolve.*` `resource-id`, the sheet is rendering in its own window again — do
**not** weaken flow 06 to text selectors; go back to step 14 and keep it in the tree.

- [ ] **Step 16: `flows/06-link-unknown-tag.yaml`**

Create `app/e2e/flows/06-link-unknown-tag.yaml`. The flow needs tags no earlier run bound, and the runner exports none for it (flow `04` consumes `E2E_TAG_NEW` by creating that item), so it makes its own from the clock. A second scan of the *same* tag is injected with `delay_ms=2000`, which puts it outside the 1500 ms dedupe window without a sleep step; distinct tags need no delay. After the create path the flow covers the three behaviours the sheet owns that no unit test can see: a scan that waits behind the name field (5.9), the drag that expands the sheet (3.3), and Back (4.3).

```yaml
appId: com.taldro.app.debug
env:
  FORCE_NO_INDEX: "false"
---
- runFlow: subflows/sign-in.yaml
- evalScript: ${output.tag = 'e2e-06-' + Date.now()}
- evalScript: ${output.tagQueued = 'e2e-06q-' + Date.now()}
- evalScript: ${output.tagWaiting = 'e2e-06w-' + Date.now()}

# An unknown tag opens the sheet on the Unknown variant.
- openLink: "taldro-debug://scan?tag=${output.tag}"
- extendedWaitUntil:
    visible:
      id: "resolve.sheet"
    timeout: 10000
- assertVisible:
    id: "resolve.variant"
    text: "Unknown"

# Create the item from the sheet; the create response turns the same sheet into the Here variant.
- tapOn:
    id: "resolve.createName"
- inputText: "e2e link ${output.tag}"
- tapOn:
    id: "resolve.create"
- extendedWaitUntil:
    visible:
      id: "resolve.variant"
      text: "Here"
    timeout: 15000
- assertVisible:
    id: "resolve.name"
- assertVisible:
    id: "resolve.open"

# Dismiss, then scan the same tag again: it now resolves as a live item in this inventory.
- tapOn:
    id: "resolve.dismiss"
- assertNotVisible:
    id: "resolve.sheet"
- assertVisible:
    id: "scan.root"
- openLink: "taldro-debug://scan?tag=${output.tag}&delay_ms=2000"
- extendedWaitUntil:
    visible:
      id: "resolve.variant"
      text: "Here"
    timeout: 15000
- assertVisible:
    id: "resolve.name"
- tapOn:
    id: "resolve.dismiss"

# A scan arriving while the name field holds text waits behind the sheet: the chip shows, the sheet stays,
# and the typed name survives (5.9).
- openLink: "taldro-debug://scan?tag=${output.tagQueued}"
- extendedWaitUntil:
    visible:
      id: "resolve.variant"
      text: "Unknown"
    timeout: 10000
- tapOn:
    id: "resolve.createName"
- inputText: "e2e queued ${output.tagQueued}"
- openLink: "taldro-debug://scan?tag=${output.tagWaiting}"
- extendedWaitUntil:
    visible:
      id: "scan.queuedChip"
    timeout: 10000
- assertVisible:
    id: "resolve.sheet"
- assertVisible:
    id: "resolve.createName"
    text: "e2e queued ${output.tagQueued}"

# Create writes and releases the waiting scan in the same transition (5.9): the chip goes and that scan
# resolves as an Unknown of its own, while the create lands on the Tape.
- tapOn:
    id: "resolve.create"
- extendedWaitUntil:
    notVisible:
      id: "scan.queuedChip"
    timeout: 15000
- extendedWaitUntil:
    visible:
      id: "resolve.variant"
      text: "Unknown"
    timeout: 15000
- tapOn:
    id: "resolve.dismiss"

# The item created while that scan waited is live: its tag now resolves Here.
- openLink: "taldro-debug://scan?tag=${output.tagQueued}&delay_ms=2000"
- extendedWaitUntil:
    visible:
      id: "resolve.variant"
      text: "Here"
    timeout: 15000

# 3.3: a drag on the handle expands the sheet; it stays up and keeps its actions.
- swipe:
    from:
      id: "resolve.handle"
    direction: UP
- assertVisible:
    id: "resolve.open"

# 4.3: Back dismisses the sheet and the state returns to Idle.
- back
- assertNotVisible:
    id: "resolve.sheet"
- assertVisible:
    id: "scan.root"
```

Run it against staging (source `.env.e2e` first; the runner boots the AVD if it is not already up):

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-08-resolve-sheet
set -a && . ./.env.e2e && set +a
app/e2e/run.sh --flows 06
```

Expected: `[e2e] run <RUN_ID>: OK`, with `06-link-unknown-tag` passing in the Maestro report and screenshots under `app/e2e/out/<RUN_ID>/`. A failure on a `Here` with the sheet showing `Unknown` means the injected scan landed inside the dedupe window — raise `delay_ms`, do not weaken the assertion. If the sheet is gone by the time the queued chip is looked for, the reducer took task 7's `Queued(tag, Idle)` route: step 9e is missing or `model()` has no `Queued` arm (9g). If `assertVisible: id: resolve.createName, text: …` fails, `uiautomator dump` the screen and read what the field node actually exposes as `text` — Compose puts the field's value there, and the label is a node of its own — then assert on that; the point of the line is that the typed name survived the scan, so do not delete it. If a `tapOn: resolve.dismiss` fails because the 8 s auto-dismiss got there first, give that tap `optional: true`: the `assertNotVisible` after it is the assertion that matters. The last three steps are the Back rule of 4.3, and the pair discriminates: a Back the sheet did not answer would leave the app, and `scan.root` would not be visible either.

- [ ] **Step 17: Lints and commits**

```bash
cd app
./gradlew --no-daemon ktlintFormat --no-build-cache
./gradlew --no-daemon ktlintCheck detekt
```

Expected: `BUILD SUCCESSFUL` for both (no line over 120 characters, in `.kt` or `.kts`). `ktlintFormat` runs
alone and uncached so it rewrites the sources before anything checks them: in one invocation
`org.gradle.parallel` can schedule `ktlintCheck` first, and from the build cache `ktlintFormat` is restored without
touching a file.

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-08-resolve-sheet
git add app/gradle/libs.versions.toml app/shared app/androidApp
git commit -m "feat(app): resolve sheet, quantity stepper, hold-to-confirm and the one-shot job controllers"
git add app/e2e/flows/06-link-unknown-tag.yaml
git commit -m "test(app): flow 06 — create an item from the sheet and re-scan its tag"
```

- [ ] **Step 18: Gate**

The gate of the task index, executed and pasted into the PR description:

```bash
cd app
./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:testDebugUnitTest :androidApp:testReleaseUnitTest
./gradlew --no-daemon ktlintCheck detekt :shared:compileCommonMainKotlinMetadata :androidApp:verifyReleaseManifest
./gradlew --no-daemon :androidApp:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.taldro.app.android.SmokeTest
cd ..
set -a && . ./.env.e2e && set +a
app/e2e/run.sh --flows 06
```

Expected, in order: `BUILD SUCCESSFUL` with `0 failed` across `ControllerMatrixTest` (18), `LinkTagControllerTest` (9), `ScanMachineSheetTest` (16), `ScanPipelineSheetTest` (3) and every class tasks 1–7 left green — `ScanMachineTest`, `ScanPipelineTest` and `TapeUndoTest` included, which is what proves the six reducer amendments, the pipeline's auto-dismiss guard, the `SheetModel` field and the filled-in `ControllerFactory` arms broke none of task 7's rows; `BUILD SUCCESSFUL` with `verifyReleaseManifest: AndroidManifest.xml is clean`; `SmokeTest` `tests="1" failures="0"` asserting `resolve.sheet`; step 15's `uiautomator dump` printing a `resource-id` for every `resolve.*` node the flow selects, `resolve.handle` included; `[e2e] run <RUN_ID>: OK` for `06-link-unknown-tag` against `https://staging.api.taldro.com`.

```bash
git push -u origin app-08-resolve-sheet
RUN_ID_DONE="$(ls app/e2e/out | tail -1)"
gh pr create --title "feat(app): resolve sheet and one-shot controllers" --body-file - <<EOF
## What
Task 8 of docs/superpowers/plans/2026-09-11-taldro-app: \`ResolveSheet\` in all six variants with the provisional
rendering and the paused auto-dismiss, \`QuantityStepper\` (clamped 0…1 000 000) and \`HoldToConfirm\`
(600 ms hold, double tap under TalkBack); the one-shot controllers \`MoveController\`, \`RestoreController\`,
\`CreateController\`, \`QuantityController\` and \`LinkTagController\` with \`ControllerFactory\` total over every
\`JobRef\` but \`Stow\`; six amendments to task 7's reducer rows of 5.9 (\`TrashedHere × Open\`, the \`Create\`
trim and blank guard, the \`Unknown → Here\` tag check, \`Unknown × ContextChanged\` pausing the auto-dismiss,
\`Resolved.* × Scanned\` over a dirty context queueing behind the sheet rather than closing it, and
\`Queued × Create\` writing and releasing the waiting scan in one transition) plus \`SheetModel.queued\`, the
\`model()\` arm that keeps the sheet up behind that scan and the disabled controls it draws while it waits, with task 7's
\`ScanMachineTest\` and \`ScanPipelineTest\` re-run unchanged as proof nothing else moved; the sheet's Back and
its drag-to-expand handle (\`resolve.handle\`, with \`expand\` / \`collapse\` accessibility actions), which bring
the catalog alias \`compose-ui-backhandler\` and one \`commonMain\` dependency with them; the pipeline's
\`StartAutoDismiss\` guard, so the 8 s timer stays down while a sheet write runs (4.4);
\`ScanNavigationCollector\`, which hands the pipeline's \`OpenItem\` to \`onOpenItem\` and the two pickers'
\`BrowseRoute\`s to \`onOpenBrowse\`; \`flows/06-link-unknown-tag.yaml\`. The sheet is an in-tree scrim
(\`resolve.scrim\`) and \`Surface\`, not a \`ModalBottomSheet\`, so its \`resolve.*\` nodes carry a \`resource-id\`
(Plan defects 3). The \`Unknown\` name field writes \`ScanContext.dirty\` into \`AppGraph.scanContext\` itself and
sends \`FieldSettled\` when it clears, the README's rule for unsaved input.

## Verified
- \`:shared:testDebugUnitTest\`, \`:androidApp:testDebugUnitTest\`, \`:androidApp:testReleaseUnitTest\` — ControllerMatrixTest 18, LinkTagControllerTest 9, ScanMachineSheetTest 16, ScanPipelineSheetTest 3, 0 failures
- \`ktlintCheck\`, \`detekt\`, \`:shared:compileCommonMainKotlinMetadata\`, \`:androidApp:verifyReleaseManifest\` — BUILD SUCCESSFUL
- \`:shared:dependencies --configuration debugRuntimeClasspath\` — \`org.jetbrains.compose.ui:ui-backhandler:1.9.0\`, which is what makes \`BackHandler\` resolve on Android
- \`SmokeTest\` on \`taldro-e2e\`: \`scan.state\` = \`Resolved.Unknown\` and \`resolve.sheet\` / \`resolve.handle\` / \`resolve.variant\` = \`Unknown\` — 1 test, 0 failures
- \`uiautomator dump\` on the booted AVD: a \`resource-id\` for \`resolve.scrim\`, \`resolve.sheet\`, \`resolve.handle\`, \`resolve.variant\`, \`resolve.createName\`, \`resolve.create\` and \`resolve.dismiss\` — the sheet is in the root semantics tree, so Maestro's \`id:\` selectors resolve
- \`app/e2e/run.sh --flows 06\` against staging, RUN_ID ${RUN_ID_DONE}: 06-link-unknown-tag passed — create from the sheet, the queued chip with the typed name kept while a second scan waits, the create releasing it, the handle drag, and Back dismissing the sheet; screenshots attached from app/e2e/out/${RUN_ID_DONE}/

## Left out
\`StowController\` and the Stow panel (task 9). Task 7's reducer already answers \`Resolved.Here × StowInto\`
with \`ScanState.Stowing\`, so the sheet composes \`resolve.stowInto\` and nothing in this task taps it:
\`ControllerFactory\` still throws for \`JobRef.Stow\` until task 9. The \`BrowseRoute\` and \`ItemRoute\`
destinations (tasks 10 and 11): \`NavHostController.navigate\` throws for a route the graph does not declare, so
\`ScanNavigationCollector\`'s \`onOpenBrowse\` and \`onOpenItem\` stay at their no-op defaults and
\`resolve.putInBox\`, \`resolve.attach\` and \`resolve.open\` close the sheet and open nothing until task 10 passes
\`navigator::openBrowse\` and task 11 \`navigator::openItemFromScan\`. The physical NFC read path is untested (no
phone); the flow drives the debug injector.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
EOF
gh pr checks "$(gh pr view --json url --jq .url)" --watch --fail-fast
```

Expected: the `app` job green on the PR — that command is the merge gate CLAUDE.md names. The task is done when
it is.

## Plan defects found

1. **The reducer already gets its `InventorySummary`, so this task adds no constructor parameter.** 5.9's
   `Resolved.Unknown × Create(name) → Resolved.Here (from the create response)` needs an `InventorySummary` to
   build `Resolution.Here`, and an earlier draft of this task gave `ScanMachine` a trailing
   `activeInventory: () -> InventorySummary? = { null }` for it. That was both unnecessary and dangerous:
   unnecessary because task 7 already extended the input to `ItemRefreshed(item, inventory: InventorySummary?)`
   and the pipeline already fills it with `active.current.value`; dangerous because the trailing default meant a
   graph that never passed the lambda would ship `{ null }` and silently stop flipping `Unknown → Here` — the
   exact assertion flow 06 makes — while every reducer unit test passed. The README's `scan` block records task
   7's two-parameter `ItemRefreshed`, which is what makes the snapshot reach the reducer.

2. **`HoldToConfirm` has two incompatible signatures in the plan.** `09-stow.md` calls `HoldToConfirm(label, onConfirm, modifier, enabled)`; `10-browse.md` calls `HoldToConfirm(onConfirmed, modifier, enabled, content)`. This task ships both (the content form is primary, the label form delegates to it) so neither sibling task has to change; the README's `ui.components` block records both forms and names the slot form as the one a new call site uses.
3. **The sheet cannot be a `ModalBottomSheet` and still be Maestro-addressable.** Two Global Constraints
   collide: "the sheet is a `ModalBottomSheet` hosted in `TaldroApp`" (Navigation) and "`testTagsAsResourceId =
   true` is set **once**, in `androidApp`'s `MainActivity`, on a root semantics `Box` … no `expect` seam exists
   for it" (testTags). A `ModalBottomSheet` renders in a window of its own — a second Compose root — which that
   single semantics node cannot reach, so no `resource-id` is emitted for any `resolve.*` node, and Maestro
   selects by `id:` only. Every assertion in flow 06 and every `resolve.*` row of the testTag catalogue would
   fail to resolve. This task resolves it by composing the sheet in the tree (scrim plus a bottom-aligned
   `Surface` at 45 %, step 14) and verifying a real `resource-id` on the device before the flow runs (step 15).
   The README's Navigation constraint takes that way out — an in-tree modal sheet above the `NavHost`, not a
   `ModalBottomSheet` — rather than a second semantics node for popup windows, and tasks 9–13 follow the same rule
   for every dialog-like surface they add.
4. **`ResolveSheetHost` has an owner but not a signature.** Task 7 declares
   `ResolveSheetHost(sheet: SheetModel?, vm: ScanViewModel)` in `com.taldro.app.ui` with an empty body and says
   task 8 "replaces the body" and "adds no parameter" — but the body needs the `ImageLoader` for the thumb and
   the `AppGraph.scanContext` the `Unknown` name field reports its unsaved input to, and neither is reachable
   through `ScanViewModel`. An earlier draft of this task instead created a six-parameter
   `ResolveSheetHost` in `com.taldro.app.ui.screens`, a package `TaldroApp.kt` imports from, leaving two
   same-named composables and one dead declaration. This task keeps task 7's function, in task 7's file, and
   adds exactly `images` and `scanContext`. The README's Shared interfaces name both composables, with
   `ResolveSheet` as the body and the host as the only composable that touches `ScanViewModel`.
5. **Ownership of the `ScanMachine` rows and the `ControllerFactory` arms is stated twice and differently.** The
   task index gives task 7 "`ScanMachineTest` (every row of 5.9)" and task 8 "`ScanMachineTest` extended (sheet
   actions)", while this file's own Delivers line reads "`ResolveSheet` … the sheet rows of 5.9" — which an
   earlier draft took literally and re-implemented rows task 7 had already shipped, in a parallel arm that
   shadowed them. The same double statement covers `ControllerFactory.from`: the README's `job` block calls it
   "total over `JobRef`" in task 7, though five of its six arms land here and the sixth in task 9, and task 7
   fills them with a throwing `unbuilt(ref)`. The rule that resolves both, and that this file now follows: the
   task that ships a *file* owns its shape; a later task *amends named rows or arms inside it* and re-runs the
   earlier task's suite unchanged as proof. The README's `job` block states that rule beside `open class
   ControllerFactory`, so the task index's "extended" reads as the rule applied, never as "re-implemented".
6. **The auto-dismiss pause has no input in the README's `ScanInput` union.** Spec 4.4 pauses the 8 s timer while an `Unknown` sheet has text typed, and the union has no "typing" input. This task routes it through `ScanContext.dirty`, which is the same flag that makes a scan during typing `Queued` (5.9) — one mechanism, both behaviours — so no input is added. The flag travels the way the README's rule for reporting `ScanContext.dirty` prescribes for every screen with unsaved input: the host writes it into `AppGraph.scanContext` itself and sends `FieldSettled` when it clears — so a scan queued behind the field is released into a clean context rather than queued again — and `ScanContextProvider` forwards the change as `ContextChanged`, which the `Resolved.Unknown` row pauses and resumes the timer on. The README's rule records that the sheet's name field participates.
7. **Flow 06 has no tag exported for it.** Spec 9.4 says flow 06 opens "a random tag", and the runner's variable table exports only `E2E_TAG_NEW`, which flow 04 turns into a live item, so a shared value would make 06 fail whenever 04 ran first in the same inventory. This flow generates `e2e-06-<epoch>` with `evalScript`; alternatively `seed.sh` could export an `E2E_TAG_06`. The README's variable table should name whichever is chosen.
8. **`resolve.primary` and the variant-specific primary tags collide under the one-tag rule.** The catalogue lists `resolve.primary` beside `resolve.open`, `resolve.restore`, `resolve.switch`, `resolve.create` and `resolve.retry`, each of which *is* the primary action of its variant, while the Global Constraints say a node carries exactly one testTag and no screen repeats one. This task makes `resolve.primary` the slot that wraps the variant's primary button, so both selectors resolve and neither node carries two tags; the README's catalogue says so, and `TestTagAuditTest` (task 14) expects the nesting.
9. **`SheetModel.error` has two sources, and the README states neither.** The README gives `ScanViewModel.sheet: StateFlow<SheetModel?>` an `error` field without saying where it comes from once the sheet's own write fails — the reducer keeps the state and the outcome lives on the Tape row the pipeline just finished. Task 7 fills it with the newest failed Tape row's error on a resolved sheet, whichever job that row belongs to, and with the state's own error on a `Failed` sheet. The second is also what the `Failed` body renders beside **Retry**, so `ResolveSheet` composes the sheet-level banner only when the body shows no error of its own: at most one `resolve.error` and one `resolve.errorCode` on any variant.
10. **`RestoreController`'s `not_trashed` fallback is the one outcome built from an `ItemDetail`.** `doneOutcome` takes `ItemDto` because four of its five call sites pass a write response; the fifth passes `items.get(itemId)`, which answers `ItemDetail` (task 6), so it goes through `detail.toItem()`. The bridge takes no `Json`: `ItemDetail` carries `ItemDto`'s fields plus `path`, so the copy is field by field and nothing is serialised — which is why no controller needs the client's `json`. The `GET` itself addresses an item the server has just reported live; the API answers 404 for a trashed one, and nothing in this task fetches a trashed item.
11. **Back and drag-to-expand were specified and owned by nobody.** Spec 4.3 and 4.4 give Back a rule with the
   sheet open (dismiss it; state → `Idle`) and 3.3 gives the sheet a drag that expands it to full height, and no
   task implemented either; an earlier draft of this file said so out loud ("there is no `commonMain` back
   handler in this plan's stack") while tasks 11 and 12 were already importing
   `androidx.compose.ui.backhandler.BackHandler` with no artifact behind it — `:shared:compileDebugKotlinAndroid`
   would have failed on task 11 with *Unresolved reference 'backhandler'*. This task is the first to need a
   common back handler, so it owns the catalog alias, the `commonMain` dependency and the opt-in (controller
   ruling N3), and it implements both behaviours: step 14's `BackHandler` inside the early-returned host body,
   and the `resolve.handle` drag with `expand` / `collapse` semantics actions beside it. Tasks 11 and 12 consume
   the three build lines and add none; task 9 puts the Stow handler on top of the same artifact. The README's
   catalogue and spec 4.4's testTag list gain `resolve.handle`.
12. **A queued scan closed the `Unknown` sheet and took the typed name with it.** Spec 5.9 sent every scan
   arriving over a dirty context to `Queued(tag, Idle)`, which closes the sheet; its body's disposal then
   reported clean, so `FieldSettled` released the scan a frame later and the name the user was typing was gone —
   `Queued` lasted one frame and explained nothing. S8 had already fixed the same hole for the Stow panel.
   Controller ruling N7 generalises it: a queued scan resumes into the surface it interrupted — every
   `Resolved.*` sheet, as the controller ruled, not only `Unknown`, since a `Here` sheet over a dirty `Item`
   editor is just as much the surface the scan interrupted. Steps 9e to 9g are that rule for the sheet —
   `Queued(resume = the Resolved sheet)`, a `Queued × Create` row that writes and releases in one transition,
   and a `model()` arm so the sheet stays up with the chip. The sheet keeps the `Unknown` name field and
   **Create** live and shows every other control disabled, because `queued()` drops the inputs behind them
   (N6's rule for the Stow panel, applied here); clearing the field, creating the item, or Back on that variant
   (which discards the typed name, 4.4) all release the scan, while **Dismiss**, the scrim and Back on any other
   variant drop it on purpose. The chip is the sheet's alone: task 7's `ScanIdleContent` composes `QueuedChip`
   only while the `Queued` resume is *not* a `Resolved`, so `scan.queuedChip` stays on one node even though the
   screen underneath is still in the tree behind an in-tree sheet (step 1 checks that guard).
13. **Tapping Create re-armed the auto-dismiss in the middle of its own write, and no ordering could fix it.**
   The sheet reports the field clean before sending `Create` — it has to, so the scan the reducer releases in
   that same transition is not queued straight back by 9e — but that report travels through
   `AppGraph.scanContext` and `ScanContextProvider` while `Create` is reduced directly, so the
   `ContextChanged(dirty = false)` always lands *behind* the tap's `CancelAutoDismiss`, and 9d answers it with
   `StartAutoDismiss` while the POST is in flight. Spec 4.4 and 5.9's timer table pause the timer for exactly
   that interval. Swapping the two calls in the click handler changes nothing (one is a direct `pipeline.input`,
   the other a `StateFlow` and a collector), and the reducer cannot tell that clean context from a cleared
   field's, which is the case that *must* re-arm. The rule therefore lives where both facts are known: the
   pipeline refuses to arm the timer while a row is running and `Performed` arms it when the row lands
   (step 10). That also closes the same window for the other sheet writes — Move, Restore, Quantity.
14. **The sheet's navigation effects have no destination until tasks 10 and 11.** `ScanEffect.OpenItem` needs `ItemRoute`, which task 11 declares, and `PickMoveTarget` / `PickAttachTarget` need `BrowseRoute`, which task 10 declares; `NavHostController.navigate` throws for a route the graph does not declare. A collector that called `Navigator.openItemFromScan` and `openBrowse` itself would crash **Open**, **Put in box…** and **Attach to an existing item…** on `main` — and so on staging — from this merge until task 11's, and no gate would catch it, because flow 06 only asserts that `resolve.open` is visible. `ScanNavigationCollector` therefore takes `onOpenItem` and `onOpenBrowse` as defaulted no-op lambdas, the pattern task 7 set for `ScanScreen`'s `onBrowse` and `onOpenItem`, and names no `Navigator`; tasks 10 and 11 pass `navigator::openBrowse` and `navigator::openItemFromScan` in the steps that declare the destinations. The README's `ScanNavigationCollector` line and this task's row of the task index say the same.
