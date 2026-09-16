package com.taldro.app.scan

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.SessionCommand
import com.taldro.app.fake.FakeTaldroServer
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
import com.taldro.app.tape.SessionId
import com.taldro.app.tape.TapeRow
import com.taldro.app.tape.TapeUndo
import com.taldro.app.ui.sheetBack
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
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
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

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

    /**
     * A printed label carries `<public ui url>/t/<tag>`, and a camera hands the pipeline that whole URL. It is
     * the tag that has to be resolved — `CodePayload.normalise` in `accept` is what makes that true for every
     * reader at once. Mutation: put `TagHygiene.check` back in `accept` and the resolver is asked for the
     * percent-encoded URL instead.
     */
    @Test
    fun a_printed_label_scanned_by_the_camera_resolves_as_its_tag() =
        runTest(dispatcher) {
            val rig = rig()
            rig.pipeline.submit(rig.freshTag("https://ui.taldro.com/t/tt-abcdefghijklmn23"))
            advanceUntilIdle()
            val looked =
                rig.g.server.requests
                    .filter { "/lookup/" in it.path }
                    .map { it.path.substringAfterLast("/lookup/") }
            assertTrue(looked.isNotEmpty(), "the label was never looked up at all")
            assertEquals(
                setOf("tt-abcdefghijklmn23"),
                looked.toSet(),
                "a label's link is resolved as its tag, not as a URL",
            )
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
    fun theFetchedPathCarriesEveryAncestorsIdRootFirst() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val home = g.server.seedInventory(owner)
            g.signedIn(owner, home.inventory.id)
            g.scanContext(scanOnScan())

            g.pipeline.submit(ScannedTag("e2e-item-in-b", ScanSource.NFC, g.clock.now()))
            runCurrent()

            val resolved = assertIs<ScanState.Resolved>(g.pipeline.state.value)
            assertEquals("Here", resolved.resolution.variantName)
            assertEquals(
                listOf(PathEntry(home.boxA.id, "e2e box A"), PathEntry(home.boxB.id, "e2e box B")),
                resolved.path,
                "FetchPath hands the reducer `ItemDetail.path` whole: a crumb needs the id to open its level",
            )
        }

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
            assertEquals(
                other.id,
                g.active.current.value!!
                    .id,
                "Session ran the command off the channel",
            )
            val resolved = assertIs<ScanState.Resolved>(g.pipeline.state.value)
            assertEquals("Here", resolved.resolution.variantName, "the tag was resubmitted on the new inventory")
            assertEquals(foreign.id, (resolved.resolution as Resolution.Here).item.id)
            assertTrue(
                g.tape.rows.value
                    .isEmpty(),
                "switching clears the Tape (6.2)",
            )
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
            val row =
                g.tape.rows.value
                    .single()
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
            assertTrue(model.queued, "the sheet shows the queued chip and disables what the reducer drops (9g)")

            // Clearing the field settles it, which releases the waiting scan (5.9).
            g.scanContext(scanOnScan())
            g.pipeline.input(ScanInput.FieldSettled)
            runCurrent()
            val released = assertIs<ScanState.Resolved>(g.pipeline.state.value)
            assertEquals("e2e-new-06b", released.tag.value)
            assertEquals("Unknown", released.resolution.variantName)
            val free = assertNotNull(g.graph.scanViewModel.sheet.value, "and the released scan has its own sheet")
            assertFalse(free.queued, "which carries no chip and re-enables every control")
        }

    @Test
    fun theUnknownSheetIsStillUpAfterEightSecondsAndTheOthersAreNot() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val home = g.server.seedInventory(owner)
            g.signedIn(owner, home.inventory.id)
            g.scanContext(scanOnScan())
            g.server.clearRequests()

            g.pipeline.submit(ScannedTag("e2e-new-06d", ScanSource.NFC, g.clock.now()))
            runCurrent()
            assertEquals("Unknown", (g.pipeline.state.value as ScanState.Resolved).resolution.variantName)

            // 4.4 as amended: the user is holding an unlabelled box and has to invent a name for it. Under the
            // old rule this sheet armed the 8 s timer like every other variant and closed itself mid-thought.
            advanceTimeBy(AUTO_DISMISS_MS + 1)
            runCurrent()
            val waiting = assertIs<ScanState.Resolved>(g.pipeline.state.value, "the Unknown sheet waits")
            assertEquals("Unknown", waiting.resolution.variantName)
            assertNotNull(g.graph.scanViewModel.sheet.value, "with the name field and whatever is in it")

            // The other variants keep it: `Resolved.Here` closing itself is what makes rapid scanning bearable.
            g.pipeline.input(ScanInput.Dismiss)
            runCurrent()
            g.clock.advance((DEDUPE_MS + 1).milliseconds)
            g.pipeline.submit(ScannedTag("e2e-item-d", ScanSource.NFC, g.clock.now()))
            runCurrent()
            assertEquals("Here", (g.pipeline.state.value as ScanState.Resolved).resolution.variantName)
            advanceTimeBy(AUTO_DISMISS_MS + 1)
            runCurrent()
            assertEquals(ScanState.Idle, g.pipeline.state.value, "and Here still dismisses itself after 8 s")
        }

    @Test
    fun backOnAQueuedSheetThatOwnsNoFieldDismissesItAndLeavesTheFlagAlone() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val home = g.server.seedInventory(owner)
            g.signedIn(owner, home.inventory.id)
            g.scanContext(scanOnScan())
            g.server.clearRequests()

            g.pipeline.submit(ScannedTag("e2e-new-06e", ScanSource.NFC, g.clock.now()))
            runCurrent()
            // The unsaved input is the screen *below* — task 11's `Item` editor — so the next scan waits (5.9)
            // while this sheet's own name field is still empty.
            g.scanContext(scanOnScan().copy(dirty = true))
            g.pipeline.submit(ScannedTag("e2e-new-06f", ScanSource.NFC, g.clock.now()))
            runCurrent()
            assertTrue(assertNotNull(g.graph.scanViewModel.sheet.value).queued)

            // Back as `ResolveSheetHost` binds it. Gating on the `Resolved.Unknown` variant instead of on the
            // field would settle the editor's flag here — releasing the waiting scan on its behalf and losing
            // its claim — because the variant says nothing about who wrote the flag.
            sheetBack(g.graph.scanContext, g.graph.scanViewModel, ownsTheDirtyField = false)
            runCurrent()
            assertEquals(ScanState.Idle, g.pipeline.state.value, "4.3: Back dismisses, and the scan goes with it")
            assertNull(g.graph.scanViewModel.sheet.value)
            assertTrue(g.graph.scanContext.value.dirty, "and the flag is still its writer's to clear")
        }

    @Test
    fun backFallsThroughToTheDismissWhenThereIsNothingLeftToSettle() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val home = g.server.seedInventory(owner)
            g.signedIn(owner, home.inventory.id)
            g.scanContext(scanOnScan())
            g.server.clearRequests()

            g.pipeline.submit(ScannedTag("e2e-new-06g", ScanSource.NFC, g.clock.now()))
            runCurrent()
            g.scanContext(scanOnScan().copy(dirty = true))
            g.pipeline.submit(ScannedTag("e2e-new-06h", ScanSource.NFC, g.clock.now()))
            runCurrent()
            assertTrue(assertNotNull(g.graph.scanViewModel.sheet.value).queued)

            // The sheet typed a name and still believes it owns the flag, but the flag is already clean — the
            // editor underneath saved, or the body's own dispose got there first. `reportDirty` has nothing to
            // write and sends no `FieldSettled`, so without the fall-through this press does nothing at all:
            // the sheet stays, no `ScanInput` goes out, and the screen below never sees the press either.
            g.graph.scanContext.value = scanOnScan()
            sheetBack(g.graph.scanContext, g.graph.scanViewModel, ownsTheDirtyField = true)
            runCurrent()
            assertEquals(ScanState.Idle, g.pipeline.state.value, "Back is never a key that does nothing")
            assertNull(g.graph.scanViewModel.sheet.value)
        }

    @Test
    fun backOverATypedNameStillSettlesTheFieldAndReleasesTheWaitingScan() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val home = g.server.seedInventory(owner)
            g.signedIn(owner, home.inventory.id)
            g.scanContext(scanOnScan())
            g.server.clearRequests()

            g.pipeline.submit(ScannedTag("e2e-new-06i", ScanSource.NFC, g.clock.now()))
            runCurrent()
            g.scanContext(scanOnScan().copy(dirty = true))
            g.pipeline.submit(ScannedTag("e2e-new-06j", ScanSource.NFC, g.clock.now()))
            runCurrent()
            assertTrue(assertNotNull(g.graph.scanViewModel.sheet.value).queued)

            // 4.4's special case, unchanged: this sheet's own field holds the text, so Back discards it, and
            // settling it releases the scan that was waiting behind it.
            sheetBack(g.graph.scanContext, g.graph.scanViewModel, ownsTheDirtyField = true)
            runCurrent()
            assertFalse(g.graph.scanContext.value.dirty, "the sheet clears the flag it wrote")
            val released = assertIs<ScanState.Resolved>(g.pipeline.state.value)
            assertEquals("e2e-new-06j", released.tag.value, "and the waiting scan takes the sheet")
        }

    @Test
    fun theUnknownSheetStaysUpUnderItsCreateAndDismissesOnceItLands() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val home = g.server.seedInventory(owner)
            g.signedIn(owner, home.inventory.id)
            g.scanContext(scanOnScan())
            g.server.clearRequests()

            g.pipeline.submit(ScannedTag("e2e-new-06c", ScanSource.NFC, g.clock.now()))
            runCurrent()
            assertEquals("Unknown", (g.pipeline.state.value as ScanState.Resolved).resolution.variantName)

            // The tap, as `ResolveSheetHost` makes it: the field is reported clean *before* the input goes out,
            // so the `ContextChanged(dirty = false)` it produces is reduced behind `Create`'s own
            // `CancelAutoDismiss`. This case is 4.4's `Unknown` rule end to end — that sheet arms no timer at
            // all, and the create's own `Performed` is what first arms one — and not the in-flight guard, which
            // `theSheetCannotDismissItselfWhileItsQuantityWriteIsInFlight` below exercises on a sheet that arms.
            val gate = g.server.gate("POST", "/inventories/${home.inventory.id}/items")
            g.scanContext(scanOnScan().copy(dirty = true))
            runCurrent()
            g.pipeline.input(ScanInput.Create("Drill"))
            g.scanContext(scanOnScan())
            runCurrent()
            gate.arrived.await()

            advanceTimeBy(AUTO_DISMISS_MS + 1)
            runCurrent()
            assertIs<ScanState.Resolved>(g.pipeline.state.value, "no timer was ever armed on `Unknown` (4.4)")
            assertNotNull(g.graph.scanViewModel.sheet.value, "so the typed name is not dropped under the POST")

            gate.release.complete(Unit)
            runCurrent()
            val landed = assertIs<ScanState.Resolved>(g.pipeline.state.value)
            assertEquals("Here", landed.resolution.variantName, "the create response flipped the sheet")
            assertEquals(1, g.server.requests.count { it.method == "POST" }, "exactly one write")
            advanceTimeBy(AUTO_DISMISS_MS + 1)
            runCurrent()
            assertEquals(ScanState.Idle, g.pipeline.state.value, "and the sheet dismisses itself once it lands")
        }

    @Test
    fun theSheetCannotDismissItselfWhileItsQuantityWriteIsInFlight() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val home = g.server.seedInventory(owner)
            g.signedIn(owner, home.inventory.id)
            g.scanContext(scanOnScan())
            g.server.clearRequests()

            g.pipeline.submit(ScannedTag("e2e-item-a", ScanSource.NFC, g.clock.now()))
            runCurrent()
            assertEquals("Here", (g.pipeline.state.value as ScanState.Resolved).resolution.variantName)

            // The stepper is the sheet write that still arms the 8 s timer: `Quantity` cancels the sheet's own
            // timer and starts the 400 ms coalesce, and `QuantityFlush` answers with `Perform` **and then**
            // `StartAutoDismiss` — the exact pair the in-flight guard exists for (plan defect 13).
            val gate = g.server.gate("PATCH", "/inventories/${home.inventory.id}/items/")
            g.pipeline.input(ScanInput.Quantity(1))
            advanceTimeBy(QUANTITY_COALESCE_MS + 1)
            runCurrent()
            gate.arrived.await()

            // Nothing armed a timer over the open PATCH, and nothing may: the sheet is still up.
            advanceTimeBy(AUTO_DISMISS_MS + 1)
            runCurrent()
            assertIs<ScanState.Resolved>(g.pipeline.state.value, "the sheet cannot dismiss itself mid-write (4.4)")

            // …and the guard is not a one-way door: the row's own `Performed` arms the timer on the way out.
            gate.release.complete(Unit)
            runCurrent()
            assertEquals(
                RowStatus.Done,
                g.tape.rows.value
                    .single()
                    .status,
            )
            advanceTimeBy(AUTO_DISMISS_MS + 1)
            runCurrent()
            assertEquals(ScanState.Idle, g.pipeline.state.value, "and the sheet dismisses itself once it lands")
        }

    @Test
    fun stowIntoLandsARealRowAndLeavesTheDrainRunning() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val home = g.server.seedInventory(owner)
            g.signedIn(owner, home.inventory.id)
            g.scanContext(scanOnScan())
            g.server.clearRequests()

            // The scan below is what reaches `ControllerFactory` for a `JobRef.Stow` — from inside the drain,
            // which has no catch above it and no handler above that, so an arm that threw would end the drain
            // and take every later scan with it.
            g.pipeline.submit(ScannedTag("e2e-box-a", ScanSource.NFC, g.clock.now()))
            runCurrent()
            assertEquals("Here", (g.pipeline.state.value as ScanState.Resolved).resolution.variantName)
            g.pipeline.input(ScanInput.StowInto)
            advanceUntilIdle()
            assertIs<ScanState.Stowing>(g.pipeline.state.value)

            g.clock.advance((DEDUPE_MS + 1).milliseconds)
            g.pipeline.submit(ScannedTag("e2e-item-a", ScanSource.NFC, g.clock.now()))
            advanceUntilIdle()
            val row =
                g.tape.rows.value
                    .single()
            assertEquals(RowStatus.Done, row.status, "the row finishes rather than hanging")
            assertEquals(
                home.boxA.id,
                g.server
                    .item(home.inventory.id, home.itemA.id)!!
                    .parentId,
                "and the item is in the box",
            )

            // The point of the case: the next scan still resolves, which it cannot if the drain has died.
            g.pipeline.input(ScanInput.Done)
            runCurrent()
            g.clock.advance((DEDUPE_MS + 1).milliseconds)
            g.pipeline.submit(ScannedTag("e2e-item-d", ScanSource.NFC, g.clock.now()))
            runCurrent()
            val after = assertIs<ScanState.Resolved>(g.pipeline.state.value)
            assertEquals("Here", after.resolution.variantName, "the drain outlived the stow")
        }

    @Test
    fun aPerformHoldsTheAutoDismissWhileItsOwnWriteIsInFlight() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val home = g.server.seedInventory(owner)
            g.signedIn(owner, home.inventory.id)
            g.scanContext(scanOnScan())
            g.server.clearRequests()

            g.pipeline.submit(ScannedTag("e2e-item-a", ScanSource.NFC, g.clock.now()))
            runCurrent()
            assertEquals("Here", (g.pipeline.state.value as ScanState.Resolved).resolution.variantName)

            // `perform` is the pipeline's fourth producer of `ScanEvent.Perform`: the entry point a sheet
            // button uses when it brings a controller it built itself (tasks 9 and 11). It has to count its
            // row in like the other three, or the *stepper* row finishing below reads the guard as open and
            // arms the 8 s timer over a write that is still out.
            //
            // The stepper is the write that arms: `Quantity` cancels the sheet's own timer and `QuantityFlush`
            // answers with `Perform` and then `StartAutoDismiss`. Its row is held first, so that when it lands
            // the only row left in flight is the one `perform` dispatched.
            val stepper = g.server.gate("PATCH", "/inventories/${home.inventory.id}/items/${home.itemA.id}", true)
            val linked = g.server.gate("PATCH", "/inventories/${home.inventory.id}/items/${home.itemD.id}", true)
            g.pipeline.input(ScanInput.Quantity(1))
            advanceTimeBy(QUANTITY_COALESCE_MS + 1)
            runCurrent()
            stepper.arrived.await()

            g.pipeline.perform(g.controllers.from(JobRef.Link(home.itemD.id)), Resolution.Unknown("e2e-new-08a"))
            runCurrent()
            stepper.release.complete(Unit)
            // The stepper row landed — `performed` ran its `StartAutoDismiss` — and the drain has moved on to
            // the row `perform` handed it, which is now the only one out.
            linked.arrived.await()

            advanceTimeBy(AUTO_DISMISS_MS + 1)
            runCurrent()
            assertIs<ScanState.Resolved>(g.pipeline.state.value, "the sheet cannot dismiss itself mid-write")

            linked.release.complete(Unit)
            val rows = g.tape.rows.first { all -> all.size == 2 && all.all { it.status == RowStatus.Done } }
            assertEquals(2, rows.size, "both the stepper's row and the one `perform` dispatched finished")
        }

    @Test
    fun aFinishedPerformLeavesTheAutoDismissGuardBalanced() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val home = g.server.seedInventory(owner)
            g.signedIn(owner, home.inventory.id)
            g.scanContext(scanOnScan())
            g.server.clearRequests()

            // One `perform` run to completion. Counted in and out it leaves the guard at zero; counted only
            // out — `runRow`'s `finally` — it leaves it at -1, where every later write reads as "nothing in
            // flight" and the 8 s timer arms under an open PATCH for the life of the process.
            g.pipeline.perform(g.controllers.from(JobRef.Link(home.itemD.id)), Resolution.Unknown("e2e-new-08b"))
            advanceUntilIdle()
            assertEquals(
                RowStatus.Done,
                g.tape.rows.value
                    .single()
                    .status,
            )

            // The stepper, again, because it is the one sheet write whose transition arms the timer behind its
            // own `Perform` — the reading of the field that a -1 would corrupt.
            g.pipeline.submit(ScannedTag("e2e-item-a", ScanSource.NFC, g.clock.now()))
            runCurrent()
            assertEquals("Here", (g.pipeline.state.value as ScanState.Resolved).resolution.variantName)
            val gate = g.server.gate("PATCH", "/inventories/${home.inventory.id}/items/")
            g.pipeline.input(ScanInput.Quantity(1))
            advanceTimeBy(QUANTITY_COALESCE_MS + 1)
            runCurrent()
            gate.arrived.await()

            advanceTimeBy(AUTO_DISMISS_MS + 1)
            runCurrent()
            assertIs<ScanState.Resolved>(g.pipeline.state.value, "the earlier perform did not disarm the guard")

            // …and the guard still opens: the stepper's own `Performed` arms the timer on the way out.
            gate.release.complete(Unit)
            runCurrent()
            advanceTimeBy(AUTO_DISMISS_MS + 1)
            runCurrent()
            assertEquals(ScanState.Idle, g.pipeline.state.value, "and the sheet dismisses itself once it lands")
        }
}

/** Spec 5.6, 5.9 and 11.1 inside a Stow session (task 9). */
class ScanPipelineStowTest {
    private class Ctx(
        val g: TestGraph,
        val s: Seeded,
        val owner: FakeTaldroServer.FakeUser,
    ) {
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
        c.g.pipeline.submit(
            c.tag(
                c.s.boxA.tags
                    .first(),
            ),
        )
        c.g.pipeline.state
            .first { it is ScanState.Resolved }
        c.g.pipeline.input(ScanInput.StowInto)
        val state =
            assertIs<ScanState.Stowing>(
                c.g.pipeline.state
                    .first { it is ScanState.Stowing },
            )
        c.g.server.clearRequests()
        c.g.haptics.clear() // the box scan's RESOLVED is not a Stow haptic
        return state
    }

    private fun scan(
        c: Ctx,
        value: String,
    ) {
        c.g.clock.advance(2.seconds) // outside the 1500 ms dedupe window
        c.g.pipeline.submit(ScannedTag(value, ScanSource.NFC, c.g.clock.now()))
    }

    @Test
    fun enteringStowBeginsARealSessionBeforeAnyRowCanExist() =
        runTest {
            val c = ctx()
            val state = enterStow(c)
            assertNotEquals(SessionId.PENDING, state.session, "BeginTapeSession answered in the same slice")
            assertEquals(c.g.tape.currentSession.value, state.session)
            assertTrue(
                c.g.tape
                    .rowsOf(state.session)
                    .first()
                    .isEmpty(),
            )
        }

    @Test
    fun anAcceptedScanIsPendingBeforeTheCallAndDoneAfterIt() =
        runTest {
            val c = ctx()
            val state = enterStow(c)
            val gate = c.g.server.gate("PATCH", "/inventories/${c.s.inventory.id}/items/")
            scan(
                c,
                c.s.itemA.tags
                    .first(),
            )
            gate.arrived.await() // the move is at the fake, and held there
            assertEquals(RowStatus.Pending, c.row(0).status, "the row exists before the server answers")
            assertEquals(state.session, c.row(0).session)
            assertEquals(
                0,
                c.g.tape
                    .rowsOf(state.session)
                    .first()
                    .count { it.status == RowStatus.Done },
            )
            gate.release.complete(Unit)
            c.settled(1)
            assertEquals(RowStatus.Done, c.row(0).status)
            assertEquals(listOf(Feedback.ADDED), c.g.haptics.playedFeedback(), "RESOLVED is not played in Stowing")
        }

    @Test
    fun aDuplicateARejectedCodeAndAQueuedScanCreateNoRow() =
        runTest {
            val c = ctx()
            enterStow(c)
            val tag =
                c.s.itemA.tags
                    .first()
            scan(c, tag)
            c.settled(1)
            c.g.haptics.clear()

            c.g.pipeline.submit(ScannedTag(tag, ScanSource.NFC, c.g.clock.now())) // inside 1500 ms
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
            scan(
                c,
                c.s.itemD.tags
                    .first(),
            )
            c.g.pipeline.state
                .first { it is ScanState.Queued }
            assertEquals(1, c.rows().size, "a scan behind a dirty field has no row yet")
        }

    @Test
    fun fieldSettledReleasesTheQueuedScanWithItsRow() =
        runTest {
            val c = ctx()
            val state = enterStow(c)
            c.g.scanContext(ScanContext(ScanHost.Scan, null, dirty = true, pickMoveOf = null, pickAttachTag = null))
            scan(
                c,
                c.s.itemA.tags
                    .first(),
            )
            c.g.pipeline.state
                .first { it is ScanState.Queued }
            assertEquals(0, c.rows().size)

            c.g.scanContext(ScanContext(ScanHost.Scan, null, dirty = false, pickMoveOf = null, pickAttachTag = null))
            c.g.pipeline.input(ScanInput.FieldSettled)
            val row = c.settled(1).single()
            assertEquals(state.session, row.session, "BeginRow gave the released scan its row in the Stow session")
            assertEquals(RowStatus.Done, row.status)
            assertEquals(
                c.s.boxA.id,
                c.g.server
                    .item(c.s.inventory.id, c.s.itemA.id)!!
                    .parentId,
            )
        }

    @Test
    fun aTwentyScanBurstOverflowsIntoRetryableRowsAndNeverLosesOne() =
        runTest {
            val c = ctx()
            enterStow(c)
            val gate = c.g.server.gate("POST", "/inventories/${c.s.inventory.id}/items")
            repeat(20) { n -> scan(c, "e2e-burst-$n") }
            gate.arrived.await() // the first create is held; all 20 were accepted before it
            assertEquals(20, c.rows().size, "every accepted scan has a row; none is silently dropped")
            val overflow = c.rows().filter { (it.status as? RowStatus.Failed)?.error == TaldroError.Overflow }
            assertTrue(overflow.isNotEmpty(), "a full channel (capacity 16) fails the extra rows as Overflow")
            assertTrue(overflow.all { (it.status as RowStatus.Failed).retryable }, "Retry re-resolves the tag")
            gate.release.complete(Unit)
            val queued = 20 - overflow.size
            val rows =
                c.g.tape.rows
                    .first { all -> all.count { it.status == RowStatus.Done } == queued }
            assertTrue(rows.none { it.status == RowStatus.Pending }, "no Pending row outlives its event")
        }

    @Test
    fun doneDoesNotCancelTheRowsTheBurstAlreadyBegan() =
        runTest {
            val c = ctx()
            val gate = c.g.server.gate("PATCH", "/inventories/${c.s.inventory.id}/items/")
            enterStow(c)
            scan(
                c,
                c.s.itemA.tags
                    .first(),
            )
            scan(
                c,
                c.s.itemD.tags
                    .first(),
            )
            gate.arrived.await() // item A's move is held; item D's row waits behind it
            assertEquals(2, c.rows().size)
            c.g.pipeline.input(ScanInput.Done)
            c.g.pipeline.state
                .first { it == ScanState.Idle }
            gate.release.complete(Unit)
            val rows =
                c.g.tape.rows
                    .first { all -> all.none { it.status == RowStatus.Pending } }
            assertTrue(rows.all { it.status == RowStatus.Done }, "rows begun before Done still finish (11.1)")
            assertEquals(
                c.s.boxA.id,
                c.g.server
                    .item(c.s.inventory.id, c.s.itemD.id)!!
                    .parentId,
            )
        }

    @Test
    fun retryReResolvesTheRowsTagAndFinishesIt() =
        runTest {
            val c = ctx()
            enterStow(c)
            c.g.server.fail("PATCH", "/inventories/${c.s.inventory.id}/items/", 503, "unavailable")
            scan(
                c,
                c.s.itemA.tags
                    .first(),
            )
            c.settled(1)
            val failed = assertIs<RowStatus.Failed>(c.row(0).status)
            assertTrue(failed.retryable)
            assertEquals(listOf(Feedback.ERROR), c.g.haptics.playedFeedback())
            c.g.server.clearRequests()

            c.g.pipeline.retry(c.row(0).id)
            c.g.tape.rows
                .first { rows -> rows[0].status != RowStatus.Pending && rows[0].status !is RowStatus.Failed }
            assertEquals(RowStatus.Done, c.row(0).status)
            val methods =
                c.g.server.requests
                    .map { it.method }
            assertTrue(methods.first() == "GET", "Retry re-resolves through the lookup, never a stored resolution")
            assertTrue(methods.contains("PATCH"))
        }

    @Test
    fun undoMovesTheItemBackAndTakesTheRowOutOfTheCount() =
        runTest {
            val c = ctx()
            val state = enterStow(c)
            scan(
                c,
                c.s.itemA.tags
                    .first(),
            )
            c.settled(1)
            assertEquals(
                1,
                c.g.tape
                    .rowsOf(state.session)
                    .first()
                    .count { it.status == RowStatus.Done },
            )

            c.g.pipeline.undo(c.row(0).id)
            c.g.tape.rows
                .first { rows -> rows[0].status != RowStatus.Done && rows[0].status != RowStatus.Undoing }
            assertEquals(RowStatus.Undone, c.row(0).status)
            assertNull(
                c.g.server
                    .item(c.s.inventory.id, c.s.itemA.id)!!
                    .parentId,
                "moved back out of the box",
            )
            assertEquals(
                0,
                c.g.tape
                    .rowsOf(state.session)
                    .first()
                    .count { it.status == RowStatus.Done },
            )
        }

    @Test
    fun anItemAlreadyInTheBoxIsNeutralAndNeverCalls() =
        runTest {
            val c = ctx()
            enterStow(c)
            scan(
                c,
                c.s.itemC.tags
                    .first(),
            ) // itemC is already inside box A
            c.settled(1)
            assertEquals(RowStatus.Refused(RefusalReason.AlreadyThere), c.row(0).status)
            assertEquals(listOf(Feedback.NEUTRAL), c.g.haptics.playedFeedback(), "3.4: AlreadyThere is NEUTRAL")
            assertTrue(
                c.g.server.requests
                    .none { it.method == "PATCH" },
            )
        }

    @Test
    fun theSwitchCommandCarriesTheRefusedTagAndItResolvesOnTheNewInventory() =
        runTest {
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
            val state =
                assertIs<ScanState.Resolved>(
                    c.g.pipeline.state
                        .first { it is ScanState.Resolved },
                )
            assertEquals(
                other.id,
                c.g.active.current.value
                    ?.id,
                "Session ran the command after the pipeline let go",
            )
            assertTrue(
                c.g.tape.rows.value
                    .isEmpty(),
                "selectInventory reset the pipeline and cleared the Tape",
            )
            val here = assertIs<Resolution.Here>(state.resolution)
            assertEquals(foreign.id, here.item.id, "the refused tag was resubmitted and resolved on the new inventory")
        }
}
