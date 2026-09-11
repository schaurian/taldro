# Task 9: Stow

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/job/StowController.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/StowPanel.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/job/ControllerFactory.kt` (the `JobRef.Stow` arm), `scan/ScanInput.kt` (`SessionStarted`), `scan/ScanMachine.kt` (`Resolved × StowInto`, the `Stowing` rows this task owns, `Queued × ContextChanged`), `scan/ScanPipeline.kt` (`BeginTapeSession`, `BeginRow`, `Arm`, `SendCommand` with the refused tag, `rowScans`, `rowErrors`, the row feedback table), `vm/ScanViewModel.kt` (`rename`, `switchInventory`, `holderName`, `renameError`, the gesture re-arm collector), `ui/screens/ScanScreen.kt` (the `Stowing` branch), `ui/TestTags.kt` (`stow.*`, `tapeRowRename`)
- Not modified, though an earlier draft of this file claimed them: `tape/TapeRow.kt` (task 7 already declares `SessionId.PENDING`), `scan/ScanEffect.kt` (task 7 already ships `Rename(row, name)` without the `itemId`) and `di/AppGraph.kt` (task 7's `ScanPipeline` constructor already takes `items: ItemRepository`, and the graph already passes it). Step 1 greps for all three and stops if any is missing.
- Create: `app/e2e/flows/08-rapid-add.yaml`
- Create (per machine, never committed; `.gitignore` line 6 already carries `/app/local.properties`): `app/local.properties` (`sdk.dir`, step 1) — a fresh worktree has none and `ANDROID_HOME` is exported by no shell profile on this machine, so without it every Gradle run below stops at AGP's `SDK location not found`
- Test: `app/shared/src/commonTest/kotlin/com/taldro/app/job/StowControllerTest.kt` (new); append to `job/ControllerMatrixTest.kt`, `scan/ScanMachineTest.kt` (class `ScanMachineStowTest`), `scan/ScanPipelineTest.kt` (class `ScanPipelineStowTest`); `vm/ScanViewModelTest.kt` (new, plan-named — the README's file structure lists no `ScanViewModelTest`; see Plan defects found 2)

**Interfaces:**
- Consumes (README Shared interfaces, verbatim): `JobController`, `JobRef.Stow(box)`, `RowOutcome`, `RowStatus`, `RowEffect`, `RefusalReason`, `ControllerFactory` (task 7); `MoveController`, `RestoreController`, `LinkTagController`, `CreateController`, `QuantityController`, `HoldToConfirm` (task 8); `BoxRef`, `ScanState.Stowing(box, session, activeRow)`, `ScanState.Queued`, `ScanInput.StowInto / Done / Back / SwitchInventory / ContextChanged / Performed / ItemRefreshed / FieldSettled`, `ScanEffect.BeginTapeSession / BeginRow / FetchPath / CancelAutoDismiss / SendCommand / Arm`, `ScanPipeline` (`state`, `submit`, `retry`, `undo`, `input`, `navigation`), `ScanContext`, `ScanHost` (task 7); `Tape` (`rows`, `currentSession`, `rowsOf`, `beginSession`, `begin`, `rename`), `TapeRow`, `SessionId`, `RowId` (task 7); `ItemRepository.move / restore / create / patch / get` (task 6); `TagIndex.isDescendant / byId` (task 6); `ActiveInventory.current`, `InventorySummary.role()`, `Role.canEdit` (tasks 3, 4); `SessionCommand.SwitchInventory(inventoryId, resubmit)` (task 3); `ItemDto.thumbRef()` (task 6); `Navigator.openItemFromScan` (task 3); `TestGraph`, `FakeTaldroServer` (`addUser`, `addInventory`, `addMember`, `addItem`, `item`, `requests`, `clearRequests`, `fail`, `failNetwork`, `gate`), `seedInventory` / `Seeded`, `FakeTagScanner` (`state`, `armCalls`), `FakeHaptics.playedFeedback()`, `FakeClock`; generated models `ItemDto` (`id`, `name`, `parentId`, `tags`), `ItemDetail` (`ItemDto`'s fields flattened plus `path`, what `ItemRepository.get` answers), `CreateItem(name, parentId, tags)` for `create` and `UpdateItem(name)` for `patch` — there is no `ItemWrite`, `InventorySummary`, `LookupMatch(inventory, item)` in `com.taldro.app.api.generated.models`.
- Consumes, **assumed not asserted** (the README fixes none of these and `07-scan-pipeline.md` / `08-resolve-sheet.md` are not written yet, so step 1 reads them off `main` and step 12 follows whatever it finds — Plan defects found 1): `@Composable fun ThumbBar(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit)`; `@Composable fun TapeRowView(row: TapeRow, position: Int, onUndo: (RowId) -> Unit, onRetry: (RowId) -> Unit, onOpen: (String) -> Unit, modifier: Modifier = Modifier)` (composes `tape.row.<n>`, `tape.row.status.<n>`, `tape.row.undo.<n>`, `tape.row.retry.<n>`, `tape.row.open.<n>`, and **not** `tape.row.rename.<n>`, which the panel adds); `@Composable fun HoldToConfirm(label: String, onConfirm: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true)`; `@Composable fun ErrorBanner(message: String, code: String, modifier: Modifier = Modifier)`; `@Composable fun ScanScreen(vm: ScanViewModel, navigator: Navigator, debug: Boolean, modifier: Modifier = Modifier)` with its idle body in `@Composable fun ScanIdleContent(vm: ScanViewModel, navigator: Navigator, debug: Boolean)`; the `ScanContext` provider task 7 installs in `TaldroApp`, read as `LocalScanContext.current` and carrying `fun setDirty(dirty: Boolean)`; `ScanViewModel` keeps its constructor's `TagScanner` and `TagIndex` in `private val tagScanner` / `private val tagIndex` (its public `scanner` / `index` properties are the state flows of `ScannerState` / `IndexState`, so the constructor parameters cannot keep those names).
- **Generated model names are pinned, not guessed.** The README's Global Constraints now fix them from the API plan's handlers: `ItemDto` (list / lookup / write responses), `ItemDetail` (`ItemDto` + `path`, the separate schema `GET …/items/{id}` answers), `ItemsPage`, `CreateItem` (POST body), `UpdateItem` (PATCH body), `PathEntry`, `InventorySummary`, `MemberDto`, `InviteDto`, `InvitePreview`, `LookupMatch`, `LookupResponse`, `TrashEntry`, `UserDto`, `TokenDto`, `AuthResponse`, `RegisterResponse`, `ErrorBody`; apis `AuthApi`, `AccountApi`, `InventoriesApi`, `MembersApi`, `InvitesApi`, `ItemsApi`, `TrashApi`, `LookupApi`; models in `com.taldro.app.api.generated.models`. Every Kotlin block below is written with these names; where a value came from `ItemRepository.get` it is an `ItemDetail` (`detail.path`, `detail.toItem(json)` for the cache and the index — task 6). Step 1 greps the committed client and the PR records any name that still differs.

- Produces: `class StowController(val box: BoxRef, items: ItemRepository, index: TagIndex, active: ActiveInventory) : JobController` with `ref = JobRef.Stow(box)` and `onResolution` implementing the eleven rows of spec 5.7; `internal fun TaldroError.retryable(): Boolean` (`job/StowController.kt`, one copy in `job/`); `ControllerFactory.from(JobRef.Stow(box))` → `StowController`; `ScanInput.SessionStarted(val session: SessionId)`; `ScanPipeline`'s `val rowErrors: SharedFlow<RowError>` with `data class RowError(val row: RowId, val error: TaldroError)` and its private `rowScans: MutableMap<RowId, ScannedTag>` (`SessionId.PENDING` and the pipeline's `items: ItemRepository` parameter are task 7's, not this task's); `@Composable fun StowPanel(state: ScanState.Stowing, rows: List<TapeRow>, count: Int, renameError: TaldroError?, holderName: (String) -> String?, onDone: () -> Unit, onUndo: (RowId) -> Unit, onRetry: (RowId) -> Unit, onOpen: (String) -> Unit, onRename: (RowId, String) -> Unit, onSwitch: (String) -> Unit, onDirtyChanged: (Boolean) -> Unit, modifier: Modifier = Modifier)`; `ScanViewModel.rename(id: RowId, name: String)`, `switchInventory(inventoryId: String)`, `holderName(itemId: String): String?`, `val renameError: StateFlow<TaldroError?>`; `Tags.STOW_HEADER`, `STOW_BOX_NAME`, `STOW_BOX_PATH`, `STOW_COUNT`, `STOW_DONE`, `STOW_BANNER`, `STOW_BANNER_SWITCH`, `Tags.tapeRowRename(n: Int)`; the reducer rows `Resolved.Here × StowInto → Stowing(BoxRef(item), SessionId.PENDING, null) + [CancelAutoDismiss, BeginTapeSession, FetchPath]`, `Stowing(session = PENDING) × SessionStarted(s) → Stowing(session = s)`, `Stowing × SwitchInventory(inv) → Idle + [SendCommand(SwitchInventory(inv, null))]`, `Stowing × ContextChanged(host ≠ Scan) → Idle`, `Stowing × Done | Back → Idle`, `Stowing × Performed → activeRow = null + [Arm]`, `Stowing × ItemRefreshed(box) → box.name and box.path filled`, `Queued(resume = Stowing) × ContextChanged(host ≠ Scan) → Queued(resume = Idle)`; the pipeline performs `BeginTapeSession` inline and feeds `SessionStarted` back in the same `stateDispatcher` slice, and fills `SessionCommand.SwitchInventory.resubmit` with `rowScans[row]` of the newest `Refused(Foreign)` row of the current session whose matches name that inventory; flow `08-rapid-add.yaml`.

- [ ] **Step 1: Worktree, SDK pointer, and the symbols this task builds on**

Tasks 7 and 8 must be on `main`: their one-shot controllers, `HoldToConfirm`, `TapeRowView`, `ThumbBar`, the `ScanContext` provider and the sheet are consumed here. Their task files do not exist yet (`plans/2026-09-11-taldro-app/` holds 01, 03, 04, 05, 09, 10 on 2026-09-11), so the precondition is not "task 8 is written" but "these symbols compile on `main`" — the `grep` below is the check, and step 12 follows the signatures it prints rather than the ones this file assumed. If a file is missing, stop: this task cannot start.

`app/local.properties` is per machine and gitignored (`.gitignore` line 6), so a newly added worktree has none, and `ANDROID_HOME` is exported by no shell profile on this machine — write the pointer before the first Gradle run or every one of them fails with `SDK location not found` instead of the failure the TDD checkpoints expect. `mise run app:*` carries `ANDROID_HOME` from `.mise.toml [env]` (task 1), a bare `./gradlew` does not.

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/app-09-stow -b app-09-stow origin/main
cd .claude/worktrees/app-09-stow
printf 'sdk.dir=%s\n' "${ANDROID_HOME:-$HOME/Android/Sdk}" > app/local.properties
cat app/local.properties && git check-ignore -v app/local.properties
ls app/shared/src/commonMain/kotlin/com/taldro/app/job/
grep -rn "fun ThumbBar\|fun TapeRowView\|fun HoldToConfirm\|fun ErrorBanner\|fun ScanIdleContent\|fun ScanScreen" \
  app/shared/src/commonMain/kotlin/com/taldro/app/ui/components app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ScanScreen.kt
grep -n "class ScanViewModel" -A 12 app/shared/src/commonMain/kotlin/com/taldro/app/vm/ScanViewModel.kt
grep -rn "LocalScanContext\|setDirty" app/shared/src/commonMain/kotlin/com/taldro/app/ui/TaldroApp.kt
```

Expected: `sdk.dir=/home/schaurian/Android/Sdk`, then `.gitignore:6:/app/local.properties	app/local.properties`; then `ControllerFactory.kt CreateController.kt JobController.kt JobKind.kt LinkTagController.kt MoveController.kt QuantityController.kt RefusalReason.kt RestoreController.kt RowOutcome.kt` — no `StowController.kt` yet; then the five composable signatures and the `ScanViewModel` constructor. Write down what the last three commands print: every difference from the Interfaces block above is a signature step 12 must follow, and a difference in `ScanViewModel`'s private names (`tagScanner` / `tagIndex`) is one step 11 must follow. A shell block's `export` does not survive into the next block of this file; later blocks that address an SDK binary re-read the one line with `ANDROID_HOME="$(sed -n 's/^sdk\.dir=//p' app/local.properties)"`.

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
import kotlinx.serialization.json.JsonNull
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
        assertEquals(listOf("POST", "GET", "PATCH"), c.g.server.requests.map { it.method })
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
        assertEquals(JsonNull, JsonNull) // keeps the import used when the undo body assertion moves to the pipeline test
    }
}
```

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/job/ControllerMatrixTest.kt`, in the list of controller constructors the matrix iterates (task 8 built the list as lambdas over `TestGraph` and the seeded shelf; whatever the element type, this is the Stow entry):

```kotlin
        // task 9: Stow joins the matrix
        { g: TestGraph, s: Seeded -> StowController(BoxRef(s.boxA.id, s.boxA.name, emptyList()), g.items, g.index, g.active) },
```

- [ ] **Step 3: Run to verify failure**

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow/app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.job.StowControllerTest'
```

Expected: `BUILD FAILED` on `:shared:compileDebugUnitTestKotlinAndroid` with `e: … StowControllerTest.kt:… Unresolved reference 'StowController'` (and the same in `ControllerMatrixTest.kt`). If it instead stops during configuration with `SDK location not found. Define a valid SDK location with an ANDROID_HOME environment variable or by setting the sdk.dir path in your project's local.properties file`, step 1's `app/local.properties` was not written into this worktree — write it and run again; that message is not the failure this checkpoint is looking for.

- [ ] **Step 4: `StowController` and the factory arm**

`SessionId.PENDING` — the sentinel a `Stowing` state carries between entering the state and the `SessionStarted`
that follows it in the same dispatcher slice (step 7) — is **task 7's**, declared in
`app/shared/src/commonMain/kotlin/com/taldro/app/tape/TapeRow.kt` as `val PENDING = SessionId(0)`; `Tape.beginSession()`
counts up from 1 and never returns it, so no row can carry it and `rowsOf(PENDING)` is always empty. Do not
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

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.CreateItem
import com.taldro.app.api.generated.models.UpdateItem
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.images.thumbRef
import com.taldro.app.index.TagIndex
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.ItemRepository
import com.taldro.app.scan.BoxRef
import com.taldro.app.scan.Resolution
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowEffect
import com.taldro.app.tape.RowOutcome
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
        if (active.current.value?.role()?.canEdit != true) return refused(RefusalReason.Viewer, r)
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
                is TaldroError.NotTrashed -> return when (val live = items.get(item.id)) {
                    is ApiResult.Ok -> stow(live.value)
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
                else -> RowOutcome(RowStatus.Failed(e, e.retryable()), emptyList(), tag, null, null)
            }
        }
    }

    private fun refused(reason: RefusalReason, r: Resolution): RowOutcome =
        RowOutcome(RowStatus.Refused(reason), emptyList(), labelOf(r), itemIdOf(r), null)

    private fun refused(reason: RefusalReason, item: ItemDto): RowOutcome =
        RowOutcome(RowStatus.Refused(reason), emptyList(), item.name, item.id, item.thumbRef()?.path)

    private fun failed(error: TaldroError, item: ItemDto, effects: List<RowEffect>): RowOutcome =
        RowOutcome(RowStatus.Failed(error, error.retryable()), effects, item.name, item.id, null)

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

/**
 * Retry replays the same body against the same item, so only a transport or server-side failure can succeed
 * on a second run; 422, 403, 404 and 400 cannot (5.7: `CreateController`'s 422 is `retryable = false`).
 * Task 8 may already have needed this in `job/`; keep one copy and delete the other.
 */
internal fun TaldroError.retryable(): Boolean = when (this) {
    is TaldroError.Network, is TaldroError.Timeout, is TaldroError.Server, TaldroError.Overflow -> true
    else -> false
}
```

Modify `job/ControllerFactory.kt` — the arm the README declares total over `JobRef`:

```kotlin
    fun from(ref: JobRef): JobController = when (ref) {
        is JobRef.Stow -> StowController(ref.box, items, index, active)          // task 9
        is JobRef.Move -> MoveController(ref.itemId, ref.targetParentId, items, index, active)
        // …the task-8 arms, unchanged
    }
```

- [ ] **Step 5: Run the controller tests green**

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow/app
./gradlew --no-daemon :shared:testDebugUnitTest \
  --tests 'com.taldro.app.job.StowControllerTest' --tests 'com.taldro.app.job.ControllerMatrixTest'
```

Expected: `BUILD SUCCESSFUL`, 17 tests in `StowControllerTest` and the matrix (now six controllers × every `Resolution`) with 0 failures. Two failures worth naming before debugging blindly:

- `aBoxInsideTheScannedItemIsRefusedCycleFromTheIndex` failing with one `PATCH` recorded means the argument order of `TagIndex.isDescendant(itemId, ofId)` was read backwards: the *box* must be the descendant of the *scanned item* for the move to be a cycle.
- `unknownWhoseTagIsTakenIsRefusedTagTakenWithTheHolder` failing on `label` means `TagIndex.byId` returned null — the fixture's index has not been built; `TestGraph.signedIn` joins the rebuild, so check it was called before `clearRequests()`.

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/job app/shared/src/commonMain/kotlin/com/taldro/app/tape \
  app/shared/src/commonTest/kotlin/com/taldro/app/job
git commit -m "feat(app): StowController with the eleven rows of the stow table"
```

- [ ] **Step 6: Failing test — the reducer rows (`ScanMachineStowTest`)**

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/scan/ScanMachineTest.kt` (one file, two classes; add the imports the new class needs at the top). The reducer is pure, so the only fixture needed is a handful of generated models; `FakeTaldroServer` mints them without any HTTP.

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

    @Test
    fun doneAndBackEndStow() {
        assertEquals(ScanState.Idle, machine.reduce(stowing, ScanInput.Done).state)
        assertEquals(ScanState.Idle, machine.reduce(stowing, ScanInput.Back).state)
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
    fun itemRefreshedFillsTheBoxNameAndPath() {
        val inner = server.addItem(inv.id, "e2e box B", parentId = boxItem.id, tags = listOf("e2e-box-b"))
        val refreshed = server.item(inv.id, inner.id)!!
        val state = stowing.copy(box = BoxRef(inner.id, inner.name, path = emptyList()))
        val t = machine.reduce(state, ScanInput.ItemRefreshed(refreshed))
        assertEquals(refreshed.path.orEmpty().map { it.name }, assertIs<ScanState.Stowing>(t.state).box.path)
        assertEquals(state, machine.reduce(state, ScanInput.ItemRefreshed(boxItem)).state, "another item: unchanged")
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

- [ ] **Step 7: `ScanInput.SessionStarted` and the `ScanMachine` rows**

Modify `scan/ScanInput.kt`:

```kotlin
    /** The id `BeginTapeSession` produced. The pipeline performs that effect inline and feeds this back in the
     *  same `stateDispatcher` slice (5.6, One writer), so `Stowing.session` is `PENDING` for one reduction and
     *  nothing — not `submit`, not a collector — can observe a `Stowing` without its session. Task 9. */
    data class SessionStarted(val session: SessionId) : ScanInput
```

Modify `scan/ScanMachine.kt`. The rows, written the way the rest of the reducer is (the file's `when (state)` over `when (input)`); nothing here performs anything:

```kotlin
        is ScanState.Resolved -> when (input) {
            // …the sheet actions of tasks 7 and 8
            ScanInput.StowInto -> {
                val here = state.resolution as? Resolution.Here ?: return Transition(state)
                val box = BoxRef(here.item.id, here.item.name, here.item.path.orEmpty().map { it.name })
                val next = ScanState.Stowing(box, SessionId.PENDING, activeRow = null)
                Transition(
                    next,
                    listOf(
                        ScanEffect.CancelAutoDismiss,          // Stow has no 8 s auto-dismiss; it ends on Done
                        ScanEffect.BeginTapeSession(next),
                        ScanEffect.FetchPath(here.item.id),    // the header's ancestor path (4.3)
                    ),
                )
            }
            else -> Transition(state)
        }

        is ScanState.Stowing -> when (input) {
            is ScanInput.SessionStarted ->
                if (state.session == SessionId.PENDING) Transition(state.copy(session = input.session))
                else Transition(state)
            is ScanInput.SwitchInventory -> Transition(
                ScanState.Idle,
                // The refused tag is filled in by the pipeline, which has the row that carries it (5.9).
                listOf(ScanEffect.SendCommand(SessionCommand.SwitchInventory(input.inventoryId, resubmit = null))),
            )
            is ScanInput.ContextChanged ->
                if (input.context.host != ScanHost.Scan) Transition(ScanState.Idle) else Transition(state)
            ScanInput.Done, ScanInput.Back -> Transition(ScanState.Idle)
            is ScanInput.Performed -> Transition(state.copy(activeRow = null), listOf(ScanEffect.Arm))
            is ScanInput.ItemRefreshed ->
                if (input.item.id == state.box.id) {
                    val path = input.item.path.orEmpty().map { it.name }
                    Transition(state.copy(box = state.box.copy(name = input.item.name, path = path)))
                } else {
                    Transition(state)
                }
            is ScanInput.Rename -> Transition(state, listOf(ScanEffect.Rename(input.row, input.name)))
            // …`Scanned`, `Retry`, `Undo` and the dirty-field row are task 7's, unchanged
            else -> Transition(state)
        }
```

and, in the `Queued` arm, the row that lets a queued scan outlive the job it interrupted:

```kotlin
            is ScanInput.ContextChanged ->
                if (endsStowOrLinking(state.resume, input.context)) Transition(state.copy(resume = ScanState.Idle))
                else Transition(state)

// private fun endsStowOrLinking(resume: ScanState, c: ScanContext): Boolean = when (resume) {
//     is ScanState.Stowing -> c.host != ScanHost.Scan
//     is ScanState.Linking -> c.itemOnTop != resume.itemId
//     else -> false
// }
```

Run:

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow/app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.scan.ScanMachine*'
```

Expected: `BUILD SUCCESSFUL`; `ScanMachineStowTest` 8 tests and task 7's `ScanMachineTest` still green — if a task-7 case that asserted `Stowing(box, session, …)` now fails on `PENDING`, it was written against the old row and must assert `SessionId.PENDING` plus the `SessionStarted` follow-up, not a real id.

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/scan app/shared/src/commonTest/kotlin/com/taldro/app/scan
git commit -m "feat(app): stow transitions, SessionStarted and the queued-resume rule"
```

- [ ] **Step 8: Failing test — the pipeline in Stow (`ScanPipelineStowTest`)**

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/scan/ScanPipelineTest.kt` (one file, two classes). Every case runs the real graph over `FakeTaldroServer`: the resolver, the index, the Tape, the controllers and `Session`'s command handler all take part. This class carries the four gate items of the task index (retry and undo in Stow, the `Pending`-row rules of `submit`, rows finishing after `Done`, the `Overflow` row under a 20-scan burst) plus the wiring this task adds.

```kotlin
/** Spec 5.6, 5.9 and 11.1 inside a Stow session (task 9). */
class ScanPipelineStowTest {
    private class Ctx(val g: TestGraph, val s: Seeded, val owner: FakeTaldroServer.FakeUser) {
        fun tagOf(item: ItemDto, at: Instant) = ScannedTag(item.tags.first(), ScanSource.NFC, at)
        fun rows() = g.tape.rows.value
        fun row(n: Int) = rows()[n]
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

    /** Scans the box tag and taps Stow into, exactly as the sheet does. */
    private suspend fun TestScope.enterStow(c: Ctx): ScanState.Stowing {
        c.g.pipeline.submit(c.tagOf(c.s.boxA, c.g.clock.now()))
        advanceUntilIdle()
        c.g.pipeline.input(ScanInput.StowInto)
        advanceUntilIdle()
        return assertIs<ScanState.Stowing>(c.g.pipeline.state.value)
    }

    private fun TestScope.scan(c: Ctx, value: String) {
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
        advanceUntilIdle()
        assertEquals(RowStatus.Pending, c.row(0).status, "the row exists before the server answers")
        assertEquals(state.session, c.row(0).session)
        assertEquals(0, c.g.tape.rowsOf(state.session).first().count { it.status == RowStatus.Done })
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(RowStatus.Done, c.row(0).status)
        assertEquals(listOf(Feedback.ADDED), c.g.haptics.playedFeedback(), "RESOLVED is not played in Stowing")
    }

    @Test
    fun aDuplicateARejectedCodeAndAQueuedScanCreateNoRow() = runTest {
        val c = ctx()
        enterStow(c)
        val tag = c.s.itemA.tags.first()
        scan(c, tag)
        advanceUntilIdle()
        assertEquals(1, c.rows().size)
        c.g.haptics.clear()

        c.g.pipeline.submit(ScannedTag(tag, ScanSource.NFC, c.g.clock.now()))    // inside 1500 ms
        advanceUntilIdle()
        assertEquals(1, c.rows().size, "a duplicate ends in submit")
        assertEquals(listOf(Feedback.NEUTRAL), c.g.haptics.playedFeedback())
        c.g.haptics.clear()

        scan(c, "x".repeat(TagHygiene.MAX_LENGTH + 1))
        advanceUntilIdle()
        assertEquals(1, c.rows().size, "a rejected code ends in submit")
        assertEquals(listOf(Feedback.REFUSED), c.g.haptics.playedFeedback())
        assertNotNull(c.g.pipeline.status.value)

        c.g.scanContext(ScanContext(ScanHost.Scan, null, dirty = true, pickMoveOf = null, pickAttachTag = null))
        scan(c, c.s.itemD.tags.first())
        advanceUntilIdle()
        assertIs<ScanState.Queued>(c.g.pipeline.state.value)
        assertEquals(1, c.rows().size, "a scan behind a dirty field has no row yet")
    }

    @Test
    fun fieldSettledReleasesTheQueuedScanWithItsRow() = runTest {
        val c = ctx()
        val state = enterStow(c)
        c.g.scanContext(ScanContext(ScanHost.Scan, null, dirty = true, pickMoveOf = null, pickAttachTag = null))
        scan(c, c.s.itemA.tags.first())
        advanceUntilIdle()
        assertEquals(0, c.rows().size)

        c.g.scanContext(ScanContext(ScanHost.Scan, null, dirty = false, pickMoveOf = null, pickAttachTag = null))
        c.g.pipeline.input(ScanInput.FieldSettled)
        advanceUntilIdle()
        assertEquals(1, c.rows().size, "BeginRow gave the released scan its row")
        assertEquals(state.session, c.row(0).session)
        assertEquals(RowStatus.Done, c.row(0).status)
        assertEquals(c.s.boxA.id, c.g.server.item(c.s.inventory.id, c.s.itemA.id)!!.parentId)
    }

    @Test
    fun aTwentyScanBurstOverflowsIntoRetryableRowsAndNeverLosesOne() = runTest {
        val c = ctx()
        enterStow(c)
        val gate = c.g.server.gate("POST", "/inventories/${c.s.inventory.id}/items")
        repeat(20) { n -> scan(c, "e2e-burst-$n") }
        advanceUntilIdle()
        assertEquals(20, c.rows().size, "every accepted scan has a row; none is silently dropped")
        val overflow = c.rows().filter { (it.status as? RowStatus.Failed)?.error == TaldroError.Overflow }
        assertTrue(overflow.isNotEmpty(), "a full channel (capacity 16) fails the extra rows as Overflow")
        assertTrue(overflow.all { (it.status as RowStatus.Failed).retryable }, "Retry re-resolves the tag")
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(c.rows().none { it.status == RowStatus.Pending }, "no Pending row outlives its event")
    }

    @Test
    fun doneDoesNotCancelTheRowsTheBurstAlreadyBegan() = runTest {
        val c = ctx()
        val gate = c.g.server.gate("PATCH", "/inventories/${c.s.inventory.id}/items/")
        enterStow(c)
        scan(c, c.s.itemA.tags.first())
        scan(c, c.s.itemD.tags.first())
        advanceUntilIdle()
        c.g.pipeline.input(ScanInput.Done)
        advanceUntilIdle()
        assertEquals(ScanState.Idle, c.g.pipeline.state.value)
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(c.rows().all { it.status == RowStatus.Done }, "rows begun before Done still finish (11.1)")
        assertEquals(c.s.boxA.id, c.g.server.item(c.s.inventory.id, c.s.itemD.id)!!.parentId)
    }

    @Test
    fun retryReResolvesTheRowsTagAndFinishesIt() = runTest {
        val c = ctx()
        enterStow(c)
        c.g.server.fail("PATCH", "/inventories/${c.s.inventory.id}/items/", 503, "unavailable")
        scan(c, c.s.itemA.tags.first())
        advanceUntilIdle()
        val failed = assertIs<RowStatus.Failed>(c.row(0).status)
        assertTrue(failed.retryable)
        assertEquals(listOf(Feedback.ERROR), c.g.haptics.playedFeedback())
        c.g.server.clearRequests()

        c.g.pipeline.retry(c.row(0).id)
        advanceUntilIdle()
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
        advanceUntilIdle()
        assertEquals(1, c.g.tape.rowsOf(state.session).first().count { it.status == RowStatus.Done })

        c.g.pipeline.undo(c.row(0).id)
        advanceUntilIdle()
        assertEquals(RowStatus.Undone, c.row(0).status)
        assertNull(c.g.server.item(c.s.inventory.id, c.s.itemA.id)!!.parentId, "moved back out of the box")
        assertEquals(0, c.g.tape.rowsOf(state.session).first().count { it.status == RowStatus.Done })
    }

    @Test
    fun anItemAlreadyInTheBoxIsNeutralAndNeverCalls() = runTest {
        val c = ctx()
        enterStow(c)
        c.g.server.clearRequests()
        scan(c, c.s.itemC.tags.first())                    // itemC is already inside box A
        advanceUntilIdle()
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
        advanceUntilIdle()
        val refused = assertIs<RowStatus.Refused>(c.row(0).status)
        assertIs<RefusalReason.Foreign>(refused.reason)

        c.g.pipeline.input(ScanInput.SwitchInventory(other.id))
        advanceUntilIdle()
        assertEquals(other.id, c.g.active.current.value?.id, "Session ran the command after the pipeline let go")
        assertTrue(c.g.tape.rows.value.isEmpty(), "selectInventory reset the pipeline and cleared the Tape")
        val state = assertIs<ScanState.Resolved>(c.g.pipeline.state.value)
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

Expected: `BUILD FAILED` — the class names nothing that does not exist yet, so it compiles and fails at runtime, which is the point: `enteringStowBeginsARealSessionBeforeAnyRowCanExist` fails with `illegal value: SessionId(value=-1)` because nothing performs `BeginTapeSession`, `fieldSettledReleasesTheQueuedScanWithItsRow` finds 0 rows because nothing performs `BeginRow`, and `theSwitchCommandCarriesTheRefusedTagAndItResolvesOnTheNewInventory` ends on `Resolution.Unknown` because the command went out with `resubmit = null`.

- [ ] **Step 9: `ScanPipeline`: session start, released rows, the command fill, re-arm, row feedback**

Modify `scan/ScanPipeline.kt`. Five additions; the drain, `submit` and `reset` of task 7 are untouched except where named.

**1.** The scan behind every row, so Retry and the Switch command can replay the scan and not merely its value — `TapeRow` keeps `tag: String` and no `ScanSource`:

```kotlin
    /** Written wherever a row is begun (`submit` and `BeginRow`), read by Retry and by `SendCommand`,
     *  cleared by `reset()` — which the callers of 6.2 always pair with `Tape.clear()`, so this map and the
     *  Tape have exactly the same lifetime and neither can outlive the other's rows. */
    private val rowScans = mutableMapOf<RowId, ScannedTag>()
```

**2.** `BeginTapeSession` and `BeginRow`, performed where the other effects are performed — `BeginTapeSession` **inline, in the reduction's own dispatcher slice**, so no scan and no input can observe a `Stowing` whose session is still `PENDING`:

```kotlin
            is ScanEffect.BeginTapeSession -> {
                val session = tape.beginSession()
                reduce(ScanInput.SessionStarted(session))      // same slice; `reduce` is the drain's own helper
            }
            is ScanEffect.BeginRow -> {
                val guess = index.lookup(effect.tag.value)     // the read `submit` uses for a row's label (5.6)
                val row = tape.begin(effect.tag.value, effect.ref, guess?.name ?: effect.tag.value, guess?.thumbUrl)
                rowScans[row] = effect.tag
                events.send(ScanEvent.Scanned(nextSeq(), effect.tag, scanContext.value, row))
            }
```

**3.** The `SwitchInventory` fill. The machine names the inventory; only the Tape knows which tag was refused for it:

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

**4.** `Arm` and the row feedback table. The pipeline holds no `TagScanner`, so `Arm` goes out on the `navigation` flow the view models already collect (task 7); the haptics are the pipeline's, played after `tape.finish` (5.7):

```kotlin
            ScanEffect.Arm -> navigation.tryEmit(ScanEffect.Arm)

    /** 3.4 and 5.7: the row's own feedback replaces RESOLVED inside a job. */
    private fun playFor(status: RowStatus, sessionCount: Int) = when (status) {
        RowStatus.Done -> haptics.play(Feedback.ADDED, addedIntensity(sessionCount))
        is RowStatus.Refused ->
            if (status.reason == RefusalReason.AlreadyThere) haptics.play(Feedback.NEUTRAL)
            else haptics.play(Feedback.REFUSED)
        is RowStatus.Failed -> haptics.play(Feedback.ERROR)
        else -> Unit
    }

    /** ADDED rises from 0.4 to 0.9 with the session count (3.4). */
    private fun addedIntensity(count: Int): Float = 0.4f + 0.05f * count.coerceAtMost(10)
```

**5.** `Rename`, and the one error surface a renamed row needs. The rename is a write, so it runs on the drain like every other write (One writer); the machine cannot know the row's item, so the pipeline reads it from the Tape, and the constructor already takes the `ItemRepository` this needs — task 7 added it as one of the pipeline's five trailing parameters, so nothing here changes the constructor:

```kotlin
    /** A server refusal of an inline rename: the row keeps its label and the panel shows the banner. */
    data class RowError(val row: RowId, val error: TaldroError)

    private val _rowErrors = MutableSharedFlow<RowError>(replay = 0, extraBufferCapacity = 4)
    val rowErrors: SharedFlow<RowError> = _rowErrors.asSharedFlow()

            is ScanEffect.Rename -> {
                val row = tape.rows.value.firstOrNull { it.id == effect.row }
                val itemId = row?.itemId
                if (itemId != null) {
                    when (val res = items.patch(itemId, UpdateItem(name = effect.name))) {
                        is ApiResult.Ok -> tape.rename(effect.row, res.value.name)
                        is ApiResult.Err -> _rowErrors.tryEmit(RowError(effect.row, res.error))
                    }
                }
            }
```

Run:

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow/app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.scan.ScanPipeline*'
```

Expected: `BUILD SUCCESSFUL`; `ScanPipelineStowTest` 10 tests and task 7's `ScanPipelineTest` still green. If `aTwentyScanBurstOverflows…` sees 20 `Done` rows instead of a few `Overflow` ones, the gate is not holding the drain — the `POST` prefix must match the create path the quick-create uses (`/inventories/{inv}/items`, no trailing id).

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/scan app/shared/src/commonTest/kotlin/com/taldro/app/scan \
  app/shared/src/commonMain/kotlin/com/taldro/app/di
git commit -m "feat(app): stow pipeline wiring — tape sessions, released rows, switch resubmission, row feedback"
```

- [ ] **Step 10: Failing test — `ScanViewModelTest`**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/ScanViewModelTest.kt`. The view model is app-scoped and built by `AppGraph`, so the test uses `TestGraph.graph.scanViewModel` and points `viewModelScope` at the test scheduler.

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
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** The Stow surface of ScanViewModel (task 9): rename, switchInventory, holderName, renameError, re-arm. */
class ScanViewModelTest {
    @BeforeTest fun main() = Dispatchers.setMain(kotlinx.coroutines.test.StandardTestDispatcher())
    @AfterTest fun reset() = Dispatchers.resetMain()

    private class Ctx(val g: TestGraph, val s: Seeded, val owner: FakeTaldroServer.FakeUser) {
        val vm get() = g.graph.scanViewModel
    }

    private suspend fun TestScope.ctx(scannerState: ScannerState = ScannerState.Armed): Ctx {
        val g = TestGraph(scheduler = testScheduler)
        g.scanner.state.value = scannerState
        val owner = g.server.addUser("owner@example.com")
        val s = g.server.seedInventory(owner)
        g.signedIn(owner, s.inventory.id)
        g.scanContext(ScanContext(ScanHost.Scan, null, dirty = false, pickMoveOf = null, pickAttachTag = null))
        g.server.clearRequests()
        return Ctx(g, s, owner)
    }

    private suspend fun TestScope.stowAndScan(c: Ctx, value: String): ScanState.Stowing {
        c.g.pipeline.submit(ScannedTag(c.s.boxA.tags.first(), ScanSource.NFC, c.g.clock.now()))
        advanceUntilIdle()
        c.vm.input(ScanInput.StowInto)
        advanceUntilIdle()
        c.g.clock.advance(2.seconds)
        c.g.pipeline.submit(ScannedTag(value, ScanSource.NFC, c.g.clock.now()))
        advanceUntilIdle()
        return assertIs<ScanState.Stowing>(c.vm.state.value)
    }

    @Test
    fun stowRowsAndCountFollowTheSessionThatWasJustBegun() = runTest {
        val c = ctx()
        val state = stowAndScan(c, "e2e-new-vm-1")
        assertNotEquals(SessionId.PENDING, state.session)
        assertEquals(1, c.vm.stowRows.value.size, "rowsOf(session) sees the row, so the session id is real")
        assertEquals(1, c.vm.stowCount.value)
        c.vm.undoRow(c.vm.stowRows.value.first().id)
        advanceUntilIdle()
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
        advanceUntilIdle()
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
        advanceUntilIdle()
        val error = assertIs<TaldroError.Validation>(c.vm.renameError.value)
        assertEquals("validation_failed", error.code)
        assertEquals("Untitled", c.vm.stowRows.value.first().label, "the row keeps what the server has")

        c.vm.rename(row.id, "Blue drill")            // a fresh attempt clears the banner before it starts
        assertNull(c.vm.renameError.value)
    }

    @Test
    fun holderNameNamesTheHolderOfATakenTag() = runTest {
        val c = ctx()
        val state = stowAndScan(c, c.s.itemA.tags.first())      // the tag is taken: a quick-create is refused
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
        advanceUntilIdle()
        assertEquals(other.id, c.g.active.current.value?.id)
        assertTrue(c.vm.stowRows.value.isEmpty(), "the Tape was cleared with the switch")
    }

    @Test
    fun theGestureRearmCollectorArmsAfterEveryFinishedRow() = runTest {
        val c = ctx(scannerState = ScannerState.RequiresGesture)
        val before = c.g.scanner.armCalls
        stowAndScan(c, "e2e-new-vm-4")
        advanceUntilIdle()
        assertTrue(c.g.scanner.armCalls > before, "Performed emits Arm; the view model calls arm()")
    }
}
```

- [ ] **Step 11: `ScanViewModel`: rename, switchInventory, holderName, renameError, re-arm**

Modify `vm/ScanViewModel.kt`. Nothing here writes: every mutation goes through `pipeline.input`, which reduces on `stateDispatcher`.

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

    init {
        // …task 7's collectors
        scope.launch { pipeline.rowErrors.collect { _renameError.value = it.error } }
        // 5.9 `Stowing × Performed → [Arm]`: gesture platforms need one arm() per scan; Android ignores it
        // because the reader mode is already ambient (7.1).
        scope.launch {
            pipeline.navigation.filterIsInstance<ScanEffect.Arm>().collect {
                if (tagScanner.state.value == ScannerState.RequiresGesture) tagScanner.arm()
            }
        }
    }
```

Run:

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow/app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.vm.ScanViewModelTest'
```

Expected: `BUILD SUCCESSFUL`, 6 tests, 0 failures. `stowRows` / `stowCount` are task 7's declarations; if they were written as `tape.rowsOf(tape.currentSession)` rather than off the `Stowing` state's own session, the first case fails the moment a second session starts — fix them to follow `state.session`.

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/vm app/shared/src/commonTest/kotlin/com/taldro/app/vm
git commit -m "feat(app): stow surface on ScanViewModel — rename, switch, holder name, gesture re-arm"
```

- [ ] **Step 12: testTags, `StowPanel`, the `ScanScreen` Stowing branch**

Modify `ui/TestTags.kt` — the Stow row of the README's testTag catalogue, plus the rename builder the panel composes (the catalogue lists `tape.row.rename.<n>` under "Tape rows (7)", but `TapeRowView` does not compose it: the field belongs to the Stow list, so the builder lands here. If task 7 already added it, keep its copy):

```kotlin
    const val STOW_HEADER = "stow.header"
    const val STOW_BOX_NAME = "stow.boxName"
    const val STOW_BOX_PATH = "stow.boxPath"
    const val STOW_COUNT = "stow.count"
    const val STOW_DONE = "stow.done"
    const val STOW_BANNER = "stow.banner"
    const val STOW_BANNER_SWITCH = "stow.bannerSwitch"
    fun tapeRowRename(n: Int) = "tape.row.rename.$n"
```

Create `ui/screens/StowPanel.kt`. Spec 4.3, Stow: a sticky header with the box name and its ancestor path, the running count, this session's rows newest first with an inline rename field on rows that created an item, the banner slot, and **Done** in the thumb zone. Every mutating control is composed only for an editor — Stow cannot be entered as a viewer, so the panel does not re-check the role; it is the sheet's `stowInto` that is hidden (task 8).

```kotlin
package com.taldro.app.ui.screens

@Composable
fun StowPanel(
    state: ScanState.Stowing,
    rows: List<TapeRow>,
    count: Int,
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
                        RenameField(position = n, row = row, onRename = onRename, onDirtyChanged = onDirtyChanged)
                    }
                }
            }
        }
        ThumbBar {
            when {
                renameError != null -> ErrorBanner(
                    message = "That name was refused",
                    code = renameError.code,
                    modifier = Modifier.testTag(Tags.STOW_BANNER),
                )
                foreign != null -> ForeignBanner(foreign.first, foreign.second, onSwitch)
            }
            Button(onClick = onDone, modifier = Modifier.testTag(Tags.STOW_DONE)) { Text("Done") }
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

/** 11.1: the API cannot move an item between inventories, so the only offer is to switch and scan again. */
@Composable
private fun ForeignBanner(row: TapeRow, reason: RefusalReason.Foreign, onSwitch: (String) -> Unit) {
    val match = reason.matches.first()
    Column(Modifier.fillMaxWidth().testTag(Tags.STOW_BANNER)) {
        Text("${row.label} is in ${match.inventory.name}")
        HoldToConfirm(
            label = "Switch",
            onConfirm = { onSwitch(match.inventory.id) },
            modifier = Modifier.testTag(Tags.STOW_BANNER_SWITCH),
        )
    }
}

/** The optional inline rename of a quick-created row (4.3). While it holds input the ScanContext is dirty,
 *  so a scan queues instead of racing the keyboard (5.9); `onDirtyChanged(false)` on save, cancel and loss. */
@Composable
private fun RenameField(
    position: Int,
    row: TapeRow,
    onRename: (RowId, String) -> Unit,
    onDirtyChanged: (Boolean) -> Unit,
) {
    var text by rememberSaveable(row.id.value) { mutableStateOf("") }
    DisposableEffect(row.id.value) { onDispose { onDirtyChanged(false) } }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it; onDirtyChanged(it.isNotEmpty()) },
        label = { Text("Name it") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(
            onDone = {
                if (text.isNotBlank()) onRename(row.id, text)
                onDirtyChanged(false)
            },
        ),
        modifier = Modifier.fillMaxWidth().testTag(Tags.tapeRowRename(position)),
    )
}
```

Modify `ui/screens/ScanScreen.kt` — the third mode of 4.3. `Open` inside Stow sends `Done` first, so `Stowing` ends before the navigation and a scan on the opened item takes the ordinary sheet path:

```kotlin
@Composable
fun ScanScreen(vm: ScanViewModel, navigator: Navigator, debug: Boolean, modifier: Modifier = Modifier) {
    val state by vm.state.collectAsStateWithLifecycle()
    val scanContext = LocalScanContext.current
    when (val s = state) {
        is ScanState.Stowing -> {
            val rows by vm.stowRows.collectAsStateWithLifecycle()
            val count by vm.stowCount.collectAsStateWithLifecycle()
            val renameError by vm.renameError.collectAsStateWithLifecycle()
            StowPanel(
                state = s,
                rows = rows,
                count = count,
                renameError = renameError,
                holderName = vm::holderName,
                onDone = { vm.input(ScanInput.Done) },
                onUndo = vm::undoRow,
                onRetry = vm::retryRow,
                onOpen = { id -> vm.input(ScanInput.Done); navigator.openItemFromScan(id) },   // 4.3
                onRename = vm::rename,
                onSwitch = vm::switchInventory,
                onDirtyChanged = scanContext::setDirty,
                modifier = modifier,
            )
        }
        else -> ScanIdleContent(vm, navigator, debug)
    }
}
```

`scan.state` keeps rendering `ScanState.name` at the root (task 1), so it reads `Stowing` here with no change. Build and check the tags by hand on the emulator before the flow does it:

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow/app
./gradlew --no-daemon ktlintFormat :androidApp:installDebug
ANDROID_HOME="$(sed -n 's/^sdk\.dir=//p' local.properties)"
"$ANDROID_HOME/platform-tools/adb" shell am start -n com.taldro.app.debug/com.taldro.app.android.MainActivity
```

Expected: `BUILD SUCCESSFUL`, the app on the emulator. Sign in by hand, scan a box tag through
`"$ANDROID_HOME/platform-tools/adb" shell am broadcast -a com.taldro.app.debug.SCAN --es tag e2e-box-a -p com.taldro.app.debug`,
tap **Stow into**, and confirm the header, the count and **Done** appear. Anything missing here is a wiring bug the flow would only report as a timeout.

```bash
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
./gradlew --no-daemon ktlintFormat ktlintCheck detekt
./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:testDebugUnitTest :shared:compileCommonMainKotlinMetadata
```

Expected: `BUILD SUCCESSFUL` four times. ktlint reads `app/.editorconfig` (`max_line_length = 120`) for `.kt` **and** `.kts`, so a wrapped-by-hand line that `ktlintFormat` cannot fix is reported by `ktlintCheck` with its file and column — fix it rather than raising the limit. No Gradle script is edited by this task; if one is, no line in it may exceed 120 characters either.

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

Expected, in `app/e2e/out/<RUN_ID>/`: the instrumented tests green, `08-rapid-add` passing in pass 1 and again in pass 2, screenshots for both, and `[e2e] run <RUN_ID>: OK`. What each mode proves: pass 1 runs every scan through the local `TagIndex` (the `Self`, `AlreadyThere` and `Cycle` guards answer without a call), pass 2 disables it, so the same six rows must come back from the server — the cycle row then arrives as the API's 409 `cycle`, which is the row-5 path `StowControllerTest` covers with `forceNoIndex = true`.

Then the four unit gates, each named in the task index row:

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-09-stow/app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.job.StowControllerTest' \
  --tests 'com.taldro.app.job.ControllerMatrixTest' --tests 'com.taldro.app.scan.ScanMachineStowTest' \
  --tests 'com.taldro.app.scan.ScanPipelineStowTest' --tests 'com.taldro.app.vm.ScanViewModelTest'
./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:testDebugUnitTest
```

Expected: `BUILD SUCCESSFUL`; `StowControllerTest` 17, `ScanMachineStowTest` 8, `ScanPipelineStowTest` 10, `ScanViewModelTest` 6 and the extended matrix, 0 failures, and the whole suite green afterwards. Open the PR:

```bash
git push -u origin app-09-stow
RUN_ID_DONE="$(ls app/e2e/out | tail -1)"
gh pr create --title "feat(app): stow" --body-file - <<EOF
## What
Task 9 of docs/superpowers/plans/2026-09-11-taldro-app: \`StowController\` (the eleven rows of spec 5.7), the \`ControllerFactory\` arm, \`SessionId.PENDING\` with \`ScanInput.SessionStarted\`, the \`Stowing\` transitions (enter, session start, Switch, Done/back, \`ContextChanged\` exit, \`Performed\` re-arm, path fill, queued resume), the pipeline wiring (tape session begun inline, rows for released scans, the refused tag resubmitted with the Switch command, the row feedback table, inline rename), \`ScanViewModel.rename\` / \`switchInventory\` / \`holderName\` / \`renameError\` and the gesture re-arm collector, \`StowPanel\` with the Stow mode of \`ScanScreen\`, the \`stow.*\` testTags, and \`app/e2e/flows/08-rapid-add.yaml\`.

## Verified
- \`:shared:testDebugUnitTest\` — StowControllerTest 17, ControllerMatrixTest (six controllers), ScanMachineStowTest 8, ScanPipelineStowTest 10, ScanViewModelTest 6; whole suite 0 failures
- \`ktlintCheck\`, \`detekt\`, \`:shared:compileCommonMainKotlinMetadata\` — BUILD SUCCESSFUL
- \`app/e2e/run.sh --flows 08\` RUN_ID ${RUN_ID_DONE} against staging: pass 1 (index on) and pass 2 (\`FORCE_NO_INDEX=true\`) both green; screenshots attached from app/e2e/out/${RUN_ID_DONE}/
- session 1: \`stow.count\` 4, rows Refused/Done/Refused/Done/Done/Done, no Retry on any row, undo of row 1 → count 3; session 2: cycle Refused, count 0

## Left out
The camera mode of \`ScanScreen\` (task 12) and Browse's scan-to-pick (task 10). Physical NFC is untested: every scan here comes through the debug injector.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
EOF
gh pr checks --watch
```

Expected: the `app` job green on the PR. The task is done when it is.

## Plan defects found

1. **Tasks 7 and 8 have no task files, and the README fixes no composable signature.** `plans/2026-09-11-taldro-app/` holds 01, 03, 04, 05, 09 and 10 only, so "task 8 must be on `main`" cannot be checked against a written task, and `ThumbBar`, `TapeRowView`, `HoldToConfirm`, `ErrorBanner`, `ScanIdleContent`, `ScanScreen` and the `ScanContext` provider's setter appear in no README section — the Shared interfaces block gives `ScanViewModel`'s members but not one composable. Step 1 therefore reads them off `main` and step 12 follows what it finds. Either 07 and 08 are written before this task starts, or those seven signatures (and `ScanViewModel`'s private `tagScanner` / `tagIndex`, forced by the public `scanner` / `index` state flows) belong in the README's Shared interfaces so tasks 7, 8 and 9 are bound by the same text.
2. **`vm/ScanViewModelTest.kt` is missing from the README file structure.** The `commonTest` tree lists `SignInViewModelTest`, `InventoriesViewModelTest`, `BrowseViewModelTest`, `ItemViewModelTest`, `PhotoViewModelTest`, `SettingsViewModelTest` and `MembersViewModelTest`, but no `ScanViewModelTest`, although task 7 builds `ScanViewModel` and this task grows it. The file belongs in that list, marked `(9)`.
3. **`ScanEffect.Rename(row, itemId, name)` could not be emitted by a pure reducer, and the README's `ScanPipeline` could not perform it.** The machine never sees a row's `itemId` — only the Tape has it — and the README's pipeline constructor (copied from spec 5.6) held no `ItemRepository`. **Task 7 fixed both** — it ships `ScanEffect.Rename(row, name)` and takes `items: ItemRepository` as one of five trailing constructor parameters — and the README's `scan` block now records that shape. An earlier draft of this file claimed the same two changes as its own, which would have been a second, conflicting edit to two files task 7 owns; this task only *performs* the effect. Likewise `SessionId.PENDING`: task 7 declares it as `SessionId(0)` in `tape/TapeRow.kt`, and this file's earlier `SessionId(-1)` was a second declaration of one constant with two values.
4. **`ScanEffect.Arm` has no performer in the README's pipeline either.** `Arm` means `TagScanner.arm()`, the pipeline holds no scanner, and the README exposes only "navigation effects" on `ScanPipeline.navigation`. This task emits `Arm` on that same flow and collects it in `ScanViewModel`, which does hold the scanner. The README's line "Navigation effects (OpenItem, PickMoveTarget, PickAttachTarget, PickedInBrowse, Flash) are exposed as `val navigation`" should add `Arm`.
5. **`TapeRow` keeps no `ScanSource`, so no row can rebuild the `ScannedTag` the plan asks for twice.** `SessionCommand.SwitchInventory.resubmit` is a `ScannedTag`, and 5.6 says Retry "re-resolves the row's `tag`" while the README's `ScanState` note says Retry "keeps the source"; `TapeRow` stores `tag: String` and `at: Instant` only. This task keeps the accepted `ScannedTag` in the pipeline's own `rowScans` map, which lives and dies with the Tape (both are cleared by `reset()`). The alternative — a `source: ScanSource` field on `TapeRow` and a `ScannedTag` parameter on `Tape.begin` — is task 7's to take; if it does, delete `rowScans` and read the row.
6. **`Tags.tapeRowRename(n)` is claimed twice.** The README's testTag catalogue puts `tape.row.rename.<n>` in the "Tape rows (7)" row, while this task's Files and Produces claim the builder — consistently with `TapeRowView`, which does not compose it, and with 4.3, where the field exists only inside Stow. One owner: this task, or task 7 with the panel composing the tag task 7 declares.
7. **The generated models' package differs between task files.** This file imports `com.taldro.app.api.generated.models.ItemDto`; `04-inventories.md` imports `com.taldro.app.api.generated.models.InventorySummary`; the README says twice that the package is `com.taldro.app.api.generated`. Task 2 records what the generator actually emits and the README's Global Constraints line should be corrected to it once, rather than each task file guessing.
8. **The e2e fixture shelf has three trashed items, `Seeded` exposes one.** Spec 9.5 seeds `e2e-item-trashed-stow`, `e2e-item-trashed` and `e2e-item-trashed-browse`; the README's `Seeded(inventory, boxA, boxB, itemInB, itemA, itemC, itemD, trashed)` collapses them into `trashed`. `StowControllerTest` uses `s.trashed` (at the root, so `parentAfterRestore` and `fromParentId` are both null, matching API section 9's re-parenting rule) and the flow uses `${E2E_TAG_TRASHED_STOW}`; the README's Fixture-helpers sentence should say that `seedInventory` collapses the three, so task 6 is not read as contradicting 9.5.
9. **`StowController` was defaulted to `ItemDto`, and three `path` readers are left short.** `stow`, `localRefusal`, `restoreThenStow`, `refused` and `failed` all take the item out of a `Resolution` or a write response, so they take `ItemDto`; the one exception is the `not_trashed` fallback, which calls `items.get(item.id)` — an `ItemDetail` (task 6) — and passes it straight into `stow`. It needs `detail.toItem(json)` and the controller holds no `Json`. The same split leaves `here.item.path` (the `StowInto` row), `input.item.path` (the `ItemRefreshed` row) and the test's `refreshed.path` reading a field `ItemDto` does not carry. Tasks 6 and 7 own both decisions; this is recorded, not guessed at.
