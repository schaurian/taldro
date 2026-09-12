package com.taldro.app.scan

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.SessionCommand
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.index.TagIndex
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
            val item =
                (r as? Resolution.Here)?.item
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
        index: TagIndex,
        active: ActiveInventory,
    ) : ControllerFactory(items, index, active) {
        val built = mutableListOf<JobController>()

        override fun from(ref: JobRef): JobController {
            val box =
                when (ref) {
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

        fun statuses() =
            g.tape.rows.value
                .sortedBy { it.id.value }
                .map { it.status }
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
        val pipeline =
            ScanPipeline(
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
    fun a_rejected_code_creates_no_event_and_no_row() =
        runTest(dispatcher) {
            val rig = rig()
            stowing(rig)
            listOf("", "   ", "x".repeat(TagHygiene.MAX_LENGTH + 1)).forEach { rig.pipeline.submit(rig.tag(it)) }
            advanceUntilIdle()
            assertTrue(
                rig.g.tape.rows.value
                    .isEmpty(),
                "hygiene runs before a row exists (5.6)",
            )
            assertTrue(
                rig.g.server.requests
                    .isEmpty(),
            )
            assertEquals(List(3) { Feedback.REFUSED }, rig.g.haptics.playedFeedback())
            assertEquals(TagHygiene.TOO_LONG, rig.pipeline.status.value)
        }

    @Test
    fun the_same_tag_inside_the_dedupe_window_is_neutral_and_creates_nothing() =
        runTest(dispatcher) {
            val rig = rig()
            stowing(rig)
            val first = rig.freshTag("e2e-item-a")
            rig.pipeline.submit(first)
            advanceUntilIdle()
            assertEquals(1, rig.g.tape.rows.value.size)
            rig.g.haptics.clear()

            // Timed off the instant that was accepted, not off `now()`: the fake advances the shared clock by a
            // millisecond on every write, so the PATCH this row made has already moved it.
            rig.pipeline.submit(first.copy(at = first.at + (DEDUPE_MS - 1).milliseconds))
            advanceUntilIdle()
            assertEquals(1, rig.g.tape.rows.value.size, "a duplicate never gets a row")
            assertEquals(listOf(Feedback.NEUTRAL), rig.g.haptics.playedFeedback())

            rig.pipeline.submit(rig.freshTag("e2e-item-a"))
            advanceUntilIdle()
            assertEquals(2, rig.g.tape.rows.value.size, "past the window it is a fresh scan")
        }

    @Test
    fun a_burst_keeps_scan_order_and_shows_every_pending_row_at_once() =
        runTest(dispatcher) {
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
                rig.g.tape.rows.value
                    .sortedBy { it.id.value }
                    .map { it.tag },
                "every accepted scan is a Pending row the moment it is accepted (5.6)",
            )
            assertEquals(List(3) { RowStatus.Pending }, rig.statuses())

            gate.arrived.await()
            gate.release.complete(Unit)
            advanceUntilIdle()
            assertEquals(List(3) { RowStatus.Done }, rig.statuses())
            assertEquals(
                listOf(rig.s.itemA.id, rig.s.itemC.id, rig.s.itemD.id),
                rig.g.tape.rows.value
                    .sortedBy { it.id.value }
                    .map { it.itemId },
            )
        }

    @Test
    fun a_full_channel_fails_the_row_as_overflow_inside_stow() =
        runTest(dispatcher) {
            val rig = rig()
            stowing(rig)
            val gate = rig.g.server.gate("GET", "/lookup/")
            repeat(CHANNEL_CAPACITY + 4) { i ->
                rig.pipeline.submit(rig.freshTag("e2e-burst-$i"))
                if (i == 0) advanceTimeBy(1)
            }
            runCurrent()
            val failed =
                rig.g.tape.rows.value
                    .filter { it.status is RowStatus.Failed }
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
            assertTrue(
                rig.g.tape.rows.value
                    .none { it.status == RowStatus.Pending },
                "no row outlives its event",
            )
        }

    @Test
    fun a_full_channel_outside_stow_drops_the_scan_without_a_row() =
        runTest(dispatcher) {
            val rig = rig()
            val gate = rig.g.server.gate("GET", "/lookup/")
            repeat(CHANNEL_CAPACITY + 4) { i ->
                rig.pipeline.submit(rig.freshTag("e2e-burst-$i"))
                if (i == 0) advanceTimeBy(1)
            }
            runCurrent()
            assertTrue(
                rig.g.tape.rows.value
                    .isEmpty(),
                "outside Stow a dropped scan has no row",
            )
            assertEquals(TOO_FAST, rig.pipeline.status.value)
            assertTrue(Feedback.REFUSED in rig.g.haptics.playedFeedback())
            gate.arrived.await()
            gate.release.complete(Unit)
            advanceUntilIdle()
        }

    @Test
    fun a_tap_waits_for_a_channel_slot_instead_of_dropping() =
        runTest(dispatcher) {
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
                rig.g.tape.rows.value
                    .first()
                    .status,
                "the marked row is exactly what the user sees while the tap waits",
            )
            gate.arrived.await()
            gate.release.complete(Unit)
            advanceUntilIdle()
            assertEquals(listOf<Resolution>(here), controller.seen, "the tap was never dropped")
        }

    // --- one writer ---

    @Test
    fun no_two_writes_are_ever_in_flight_together() =
        runTest(dispatcher) {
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
    fun a_dismiss_during_a_lookup_is_reduced_first_and_the_confirmation_is_dropped() =
        runTest(dispatcher) {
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
    fun reset_mid_write_leaves_no_state_and_forgets_the_dedupe_memory() =
        runTest(dispatcher) {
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
                rig.g.server.requests
                    .any { it.path.endsWith("/lookup/e2e-item-a") },
                "the same tag resolves again immediately after a reset",
            )
        }

    @Test
    fun a_tap_dispatched_just_before_a_reset_leaves_no_row_and_sends_nothing() =
        runTest(dispatcher) {
            val rig = rig()
            stowing(rig)
            val controller = TestController(JobRef.Move(rig.s.itemD.id, null), rig.g.items, null)
            val here = Resolution.Here("e2e-item-d", rig.s.itemD, rig.s.inventory, emptyList())

            // Dispatched onto the pipeline's own work, not yet run: `reset()` cancels every launch the class
            // makes, not only its drain, so nothing of this tap survives the sign-out or the switch (6.2).
            rig.pipeline.perform(controller, here)
            rig.pipeline.reset()
            advanceUntilIdle()

            assertTrue(
                rig.g.tape.rows.value
                    .isEmpty(),
                "a reset cancels a tap that had not begun its row",
            )
            assertTrue(
                rig.g.server.requests
                    .isEmpty(),
                "and the write it would have made never reaches the API",
            )
            assertTrue(controller.seen.isEmpty(), "the controller is never called across a reset")
        }

    // --- retry, undo, commands, haptics ---

    @Test
    fun retry_re_resolves_the_tag_against_a_controller_rebuilt_from_the_row() =
        runTest(dispatcher) {
            val rig = rig()
            stowing(rig)
            rig.g.server.fail("PATCH", "/inventories/${rig.inv}/items/${rig.s.itemA.id}", 503, "unavailable")
            rig.pipeline.submit(rig.freshTag("e2e-item-a"))
            advanceUntilIdle()
            val row =
                rig.g.tape.rows.value
                    .single()
            assertIs<RowStatus.Failed>(row.status)

            rig.g.server.clearRequests()
            rig.controllers.built.clear()
            // Held at the re-resolve, so the `Pending` the tap marks before the event is sent is observable.
            val gate = rig.g.server.gate("GET", "/inventories/${rig.inv}/lookup/")
            rig.pipeline.retry(row.id)
            runCurrent()
            assertEquals(
                RowStatus.Pending,
                rig.g.tape.rows.value
                    .single()
                    .status,
            )
            gate.arrived.await()
            gate.release.complete(Unit)
            advanceUntilIdle()
            assertEquals(
                RowStatus.Done,
                rig.g.tape.rows.value
                    .single()
                    .status,
            )
            assertTrue(
                rig.g.server.requests
                    .any { it.path.endsWith("/lookup/e2e-item-a") },
                "Retry re-resolves rather than replaying a stored resolution (5.6)",
            )
            assertEquals(
                JobRef.Stow(BoxRef(rig.s.boxA.id, rig.s.boxA.name, emptyList())),
                rig.controllers.built
                    .single()
                    .ref,
            )
        }

    @Test
    fun undo_runs_the_inverse_and_ignores_a_row_that_may_not_be_undone() =
        runTest(dispatcher) {
            val rig = rig()
            stowing(rig)
            rig.pipeline.submit(rig.freshTag("e2e-item-a"))
            advanceUntilIdle()
            val row =
                rig.g.tape.rows.value
                    .single()
            assertEquals(RowStatus.Done, row.status)

            // The inverse is held open: `runCurrent()` on its own runs the PATCH to completion, and the mark the
            // tap leaves before the event is sent is exactly what the user sees while the call is in flight.
            val gate = rig.g.server.gate("PATCH", "/inventories/${rig.inv}/items")
            rig.pipeline.undo(row.id)
            runCurrent()
            assertEquals(
                RowStatus.Undoing,
                rig.g.tape.rows.value
                    .single()
                    .status,
            )
            gate.arrived.await()
            gate.release.complete(Unit)
            advanceUntilIdle()
            assertEquals(
                RowStatus.Undone,
                rig.g.tape.rows.value
                    .single()
                    .status,
            )
            assertNull(
                rig.g.server
                    .item(rig.inv, rig.s.itemA.id)!!
                    .parentId,
            )

            rig.pipeline.undo(row.id)
            advanceUntilIdle()
            assertEquals(
                RowStatus.Undone,
                rig.g.tape.rows.value
                    .single()
                    .status,
                "an Undone row is ignored",
            )
        }

    @Test
    fun switch_sends_a_session_command_and_never_touches_session() =
        runTest(dispatcher) {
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
    fun every_row_outcome_plays_its_haptic() =
        runTest(dispatcher) {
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
    fun a_queued_scan_gets_its_row_when_the_field_settles() =
        runTest(dispatcher) {
            val rig = rig()
            stowing(rig)
            rig.context(ScanContext(ScanHost.Scan, null, dirty = true, null, null))
            advanceUntilIdle()
            rig.pipeline.submit(rig.freshTag("e2e-item-a"))
            advanceUntilIdle()
            assertIs<ScanState.Queued>(rig.pipeline.state.value)
            assertTrue(
                rig.g.tape.rows.value
                    .isEmpty(),
                "a queued scan has no row until it is released",
            )

            rig.context(ScanContext(ScanHost.Scan, null, dirty = false, null, null))
            rig.pipeline.input(ScanInput.FieldSettled)
            advanceUntilIdle()
            assertIs<ScanState.Stowing>(rig.pipeline.state.value)
            assertEquals(
                RowStatus.Done,
                rig.g.tape.rows.value
                    .single()
                    .status,
            )
            assertEquals(
                rig.s.boxA.id,
                rig.g.server
                    .item(rig.inv, rig.s.itemA.id)!!
                    .parentId,
            )
        }

    @Test
    fun a_scan_queued_behind_a_write_is_still_released_by_a_settled_field() =
        runTest(dispatcher) {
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
    fun done_while_a_scan_waits_ends_stow_and_the_scan_takes_the_sheet_path() =
        runTest(dispatcher) {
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
            assertTrue(
                rig.g.tape.rows.value
                    .isEmpty(),
                "and not stowed into the session `Done` ended",
            )
            assertTrue(rig.writes().isEmpty(), "no StowController ran behind the panel the user left")
        }

    @Test
    fun rows_begun_before_done_still_finish() =
        runTest(dispatcher) {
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
    fun a_pick_context_selects_the_target_and_leaves_the_state_idle() =
        runTest(dispatcher) {
            val rig = rig()
            val picked = mutableListOf<ScanEffect>()
            backgroundScope.launch { rig.pipeline.navigation.collect { picked += it } }
            runCurrent()
            rig.context(ScanContext(ScanHost.Browse, null, false, pickMoveOf = rig.s.boxA.id, null))
            advanceUntilIdle()

            rig.pipeline.submit(rig.freshTag("e2e-item-c"))
            advanceUntilIdle()
            // `advanceUntilIdle()` stops as soon as no *foreground* task is left, and the collector above runs in
            // `backgroundScope`: its resumption is still queued at this instant, so `runCurrent()` delivers it.
            runCurrent()
            assertEquals(ScanState.Idle, rig.pipeline.state.value, "a pick never opens a sheet (4.7)")
            assertEquals(emptyList(), picked, "item C is inside box A, so it cannot be its own target")
            assertTrue(Feedback.NEUTRAL in rig.g.haptics.playedFeedback())

            rig.pipeline.submit(rig.freshTag("e2e-item-d"))
            advanceUntilIdle()
            runCurrent()
            assertEquals(listOf<ScanEffect>(ScanEffect.PickedInBrowse(rig.s.itemD.id)), picked)
            assertTrue(
                rig.g.tape.rows.value
                    .isEmpty(),
            )
        }
}
