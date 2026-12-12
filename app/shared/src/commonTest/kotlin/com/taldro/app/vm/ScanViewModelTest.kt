package com.taldro.app.vm

import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.net.TaldroError
import com.taldro.app.scan.Resolution
import com.taldro.app.scan.ScanContext
import com.taldro.app.scan.ScanHost
import com.taldro.app.scan.ScanInput
import com.taldro.app.scan.ScanSource
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannedTag
import com.taldro.app.scan.ScannerState
import com.taldro.app.tape.RowStatus
import com.taldro.app.tape.SessionId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
    @BeforeTest
    fun main() = Dispatchers.setMain(kotlinx.coroutines.test.StandardTestDispatcher())

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    private class Ctx(
        val g: TestGraph,
        val s: Seeded,
        val owner: FakeTaldroServer.FakeUser,
    ) {
        val vm get() = g.graph.scanViewModel
    }

    private suspend fun TestScope.ctx(scannerState: ScannerState = ScannerState.Armed): Ctx {
        val g = TestGraph(scheduler = testScheduler, forceNoIndex = false) // holderName reads the index
        g.scanner.state.value = scannerState
        val owner = g.server.addUser("owner@example.com")
        val s = g.server.seedInventory(owner)
        g.signedIn(owner, s.inventory.id)
        g.scanContext(ScanContext(ScanHost.Scan, null, dirty = false, pickMoveOf = null, pickAttachTag = null))
        g.server.clearRequests()
        return Ctx(g, s, owner)
    }

    /** Enters Stow on box A, scans [value] and waits for its row to finish. */
    private suspend fun TestScope.stowAndScan(
        c: Ctx,
        value: String,
    ): ScanState.Stowing {
        c.g.pipeline.submit(
            ScannedTag(
                c.s.boxA.tags
                    .first(),
                ScanSource.NFC,
                c.g.clock.now(),
            ),
        )
        c.vm.state.first { it is ScanState.Resolved }
        c.vm.input(ScanInput.StowInto)
        c.vm.state.first { it is ScanState.Stowing }
        c.g.clock.advance(2.seconds)
        c.g.pipeline.submit(ScannedTag(value, ScanSource.NFC, c.g.clock.now()))
        c.g.tape.rows
            .first { rows -> rows.size == 1 && rows.none { it.status == RowStatus.Pending } }
        runCurrent()
        return assertIs<ScanState.Stowing>(c.vm.state.value)
    }

    @Test
    fun stowRowsAndCountFollowTheSessionThatWasJustBegun() =
        runTest {
            val c = ctx()
            val state = stowAndScan(c, "e2e-new-vm-1")
            assertNotEquals(SessionId.PENDING, state.session)
            assertEquals(1, c.vm.stowRows.value.size, "the row carries the session that was just begun")
            assertEquals(1, c.vm.stowCount.value)
            c.vm.undoRow(
                c.vm.stowRows.value
                    .first()
                    .id,
            )
            c.g.tape.rows
                .first { rows -> rows[0].status != RowStatus.Done && rows[0].status != RowStatus.Undoing }
            runCurrent()
            assertEquals(0, c.vm.stowCount.value, "an undone row counts out (5.6)")
            assertEquals(1, c.vm.stowRows.value.size, "and the row stays")
        }

    @Test
    fun renameSendsOnePatchAndRelabelsTheRow() =
        runTest {
            val c = ctx()
            stowAndScan(c, "e2e-new-vm-2")
            val row =
                c.vm.stowRows.value
                    .first()
            assertEquals("Untitled", row.label)
            c.g.server.clearRequests()

            c.vm.rename(row.id, "  Blue drill  ")
            c.g.tape.rows
                .first { rows -> rows[0].label != "Untitled" }
            runCurrent()
            val patch =
                c.g.server.requests
                    .single { it.method == "PATCH" }
            assertEquals(
                "Blue drill",
                patch.body!!
                    .jsonObject["name"]!!
                    .jsonPrimitive.content,
                "trimmed, one field",
            )
            assertEquals(setOf("name"), patch.body!!.jsonObject.keys)
            assertEquals(
                "Blue drill",
                c.vm.stowRows.value
                    .first()
                    .label,
            )
            assertNull(c.vm.renameError.value)
        }

    @Test
    fun aRefusedRenameSurfacesOnRenameErrorAndKeepsTheLabel() =
        runTest {
            val c = ctx()
            stowAndScan(c, "e2e-new-vm-3")
            val row =
                c.vm.stowRows.value
                    .first()
            c.g.server.fail("PATCH", "/inventories/${c.s.inventory.id}/items/", 422, "validation_failed")

            c.vm.rename(row.id, "")
            val error = assertIs<TaldroError.Validation>(c.vm.renameError.first { it != null })
            assertEquals("validation_failed", error.code)
            assertEquals(
                "Untitled",
                c.vm.stowRows.value
                    .first()
                    .label,
                "the row keeps what the server has",
            )

            c.vm.rename(row.id, "Blue drill") // a fresh attempt clears the banner before it starts
            assertNull(c.vm.renameError.value)
        }

    /** The banner belongs to its session: leaving Stow clears it, so the next session does not inherit it. */
    @Test
    fun leavingStowClearsARefusedRenameBanner() =
        runTest {
            val c = ctx()
            stowAndScan(c, "e2e-new-vm-7")
            val row =
                c.vm.stowRows.value
                    .first()
            c.g.server.fail("PATCH", "/inventories/${c.s.inventory.id}/items/", 422, "validation_failed")
            c.vm.rename(row.id, "")
            c.vm.renameError.first { it != null }

            c.vm.input(ScanInput.Done)
            c.vm.state.first { it == ScanState.Idle }
            runCurrent()
            assertNull(c.vm.renameError.value, "a later session does not open showing the refusal before it")
        }

    /**
     * The other ordering of the same hazard. **Done** answers `Idle` without cancelling anything, so a rename
     * PATCH already on the drain keeps going and its refusal lands after the session has ended. A banner raised
     * then would belong to no session, and the collector that clears one on the way out of Stow has already
     * run — so the next session would open showing it, behind which `StowPanel` would hide its own foreign
     * banner.
     */
    @Test
    fun aRenameRefusedAfterTheSessionEndedNeverRaisesTheBanner() =
        runTest {
            val c = ctx()
            stowAndScan(c, "e2e-new-vm-8")
            val row =
                c.vm.stowRows.value
                    .first()
            val path = "/inventories/${c.s.inventory.id}/items/"
            c.g.server.fail("PATCH", path, 422, "validation_failed")
            val gate = c.g.server.gate("PATCH", path)
            // Subscribed before the PATCH goes out, so this sees the same emission the view model's collector
            // does (replay is 0). Without it the assertion at the end would hold for the wrong reason: nothing
            // would have arrived yet.
            val refused = CompletableDeferred<Unit>()
            backgroundScope.launch {
                c.g.pipeline.rowErrors
                    .collect { refused.complete(Unit) }
            }
            runCurrent()

            c.vm.rename(row.id, "Blue drill")
            gate.arrived.await() // the PATCH is out, held by the fake server
            c.vm.input(ScanInput.Done) // the user finishes the session under it
            c.vm.state.first { it == ScanState.Idle }
            gate.release.complete(Unit) // and only now does the server refuse it

            refused.await()
            runCurrent()
            assertNull(c.vm.renameError.value, "the session the banner would have belonged to had ended")
        }

    @Test
    fun holderNameNamesTheHolderOfATakenTag() =
        runTest {
            val c = ctx()
            // Row 9 as a race produces it: the lookup answers Unknown, and the create loses the tag to item A.
            val details =
                buildJsonObject {
                    put("tag", "e2e-raced-vm")
                    put("item_id", c.s.itemA.id)
                }
            c.g.server.fail("POST", "/inventories/${c.s.inventory.id}/items", 409, "tag_taken", details = details)
            val state = stowAndScan(c, "e2e-raced-vm")
            val row =
                c.vm.stowRows.value
                    .first()
            assertEquals(state.session, row.session)
            val refused = assertIs<RowStatus.Refused>(row.status)
            assertIs<com.taldro.app.job.RefusalReason.TagTaken>(refused.reason)
            assertEquals(c.s.itemA.name, c.vm.holderName(row.itemId!!))
            assertNull(c.vm.holderName("no-such-item"))
        }

    @Test
    fun switchInventoryLeavesStowAndSwitchesTheSession() =
        runTest {
            val c = ctx()
            val other = c.g.server.addInventory("other", c.owner)
            c.g.server.addItem(other.id, "e2e other", tags = listOf("e2e-item-other"))
            stowAndScan(c, "e2e-item-other")

            c.vm.switchInventory(other.id)
            c.g.active.current
                .first { it?.id == other.id }
            runCurrent()
            assertTrue(
                c.vm.stowRows.value
                    .isEmpty(),
                "the Tape was cleared with the switch",
            )
        }

    @Test
    fun aFinishedStowRowArmsTheScannerExactlyOnce() =
        runTest {
            val c = ctx(scannerState = ScannerState.RequiresGesture)
            val before = c.g.scanner.armCalls
            stowAndScan(c, "e2e-new-vm-4")
            assertEquals(before + 1, c.g.scanner.armCalls, "Performed emits Arm; the pipeline arms once")
        }

    /** 5.9 through the view model: the rename field holds text, a scan waits, and settling the field releases it. */
    @Test
    fun aScanBehindTheRenameFieldWaitsAndSettlingTheFieldReleasesItIntoTheSession() =
        runTest {
            val c = ctx()
            val state = stowAndScan(c, "e2e-new-vm-5")
            c.vm.setDirty(true)
            assertTrue(c.g.graph.scanContext.value.dirty, "written by the view model itself, not a frame later")

            c.g.clock.advance(2.seconds)
            c.g.pipeline.submit(
                ScannedTag(
                    c.s.itemA.tags
                        .first(),
                    ScanSource.NFC,
                    c.g.clock.now(),
                ),
            )
            val queued = assertIs<ScanState.Queued>(c.vm.state.first { it is ScanState.Queued })
            assertEquals(state.session, assertIs<ScanState.Stowing>(queued.resume).session)
            assertEquals(1, c.g.tape.rows.value.size, "a scan behind a dirty field has no row yet (5.6)")

            c.vm.setDirty(false)
            // The context is clean before FieldSettled is reduced, so the released scan is not queued a second time.
            val rows =
                c.g.tape.rows
                    .first { all -> all.size == 2 && all.none { it.status == RowStatus.Pending } }
            assertEquals(state.session, rows[0].session, "released into the Stow session it interrupted")
            assertEquals(RowStatus.Done, rows[0].status)
            assertIs<ScanState.Stowing>(c.vm.state.value)
            assertEquals(
                c.s.boxA.id,
                c.g.server
                    .item(c.s.inventory.id, c.s.itemA.id)!!
                    .parentId,
            )
        }

    /**
     * 4.3 through the view model: a Tape row's **Open** while a scan waits ends the session, and the released
     * scan takes the ordinary sheet path instead of being stowed from a panel the user has left.
     */
    @Test
    fun openWhileAScanWaitsEndsTheSessionAndTheReleasedScanTakesTheSheet() =
        runTest {
            val c = ctx()
            stowAndScan(c, "e2e-new-vm-6")
            c.vm.setDirty(true)
            c.g.clock.advance(2.seconds)
            c.g.pipeline.submit(
                ScannedTag(
                    c.s.itemA.tags
                        .first(),
                    ScanSource.NFC,
                    c.g.clock.now(),
                ),
            )
            c.vm.state.first { it is ScanState.Queued }

            // Exactly what the row's Open does, in the order it does it (step 12); the navigation itself is a no-op
            // until task 11 gives `ItemRoute` a destination, and this test composes nothing anyway.
            c.vm.setDirty(false)
            c.vm.input(ScanInput.Done)

            val resolved = assertIs<ScanState.Resolved>(c.vm.state.first { it is ScanState.Resolved })
            assertEquals(
                c.s.itemA.tags
                    .first(),
                resolved.tag.value,
                "the released scan opened its own sheet",
            )
            assertEquals(1, c.g.tape.rows.value.size, "no second row: the Stow session had ended")
            assertNull(
                c.g.server
                    .item(c.s.inventory.id, c.s.itemA.id)!!
                    .parentId,
                "and nothing was re-parented",
            )
        }

    /**
     * Look up's **All inventories** reaches the resolver: a typed tag this inventory's index holds, also on an item
     * in a second inventory, resolves to `Here` WITH that inventory, from `GET /lookup/{tag}`.
     *
     * MUTATION: drop `effect.tag.everywhere` from `ScanPipeline.startResolve` -> the scoped path answers, the elsewhere
     * list is empty and this fails.
     */
    @Test
    fun aLookUpInAllInventoriesListsTheOtherInventoriesOfAHitHere() =
        runTest {
            val c = ctx()
            val tag =
                c.s.itemA.tags
                    .first()
            val other = c.g.server.addInventory("Other", c.owner)
            c.g.server.addItem(other.id, "twin", tags = listOf(tag))
            c.g.server.clearRequests()

            c.vm.submitEverywhere(tag)

            val resolved = assertIs<ScanState.Resolved>(c.vm.state.first { it is ScanState.Resolved })
            val here = assertIs<Resolution.Here>(resolved.resolution)
            assertEquals(listOf(other.id), here.elsewhere.map { it.inventory.id })
        }
}
