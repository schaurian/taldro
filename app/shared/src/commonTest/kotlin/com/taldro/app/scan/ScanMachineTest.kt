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

    private fun here(
        item: ItemDto = drill,
        elsewhere: List<LookupMatch> = emptyList(),
    ) = Resolution.Here(tag.value, item, home, elsewhere)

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
        val pairs =
            listOf(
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
