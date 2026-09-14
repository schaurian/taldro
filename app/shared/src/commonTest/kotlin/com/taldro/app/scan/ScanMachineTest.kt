package com.taldro.app.scan

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.LookupMatch
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.auth.SessionCommand
import com.taldro.app.fake.FakeClock
import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.seedInventory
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
import kotlin.test.assertNull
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
            listOf(ScanEffect.Haptic(Feedback.RESOLVED)),
            plain.effects,
            "only a Here fetches a path, and Unknown arms no timer (4.4)",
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

        val garage = listOf(PathEntry(id = "garage", name = "Garage"))
        val refreshed = machine.reduce(t.state, ScanInput.ItemRefreshed(drill, home, path = garage))
        assertEquals(
            ScanState.Resolved(tag, Resolution.Here(tag.value, drill, home, emptyList()), path = garage),
            refreshed.state,
            "the sheet renders the path the single-item GET brought, ids included so a crumb can open its level",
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
        val chain = listOf(PathEntry(id = "garage", name = "Garage"), PathEntry(id = "shelf", name = "Shelf"))
        val t = machine.reduce(stowing, ScanInput.ItemRefreshed(box, home, path = chain))
        assertEquals(chain, assertIs<ScanState.Stowing>(t.state).box.path, "root first")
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

/**
 * Spec 5.9, the rows the sheet drives (task 8). The reducer is pure: every case is one `reduce` call on a state
 * built by hand, and the inventory the create and restore flips need arrives on `ItemRefreshed.inventory`,
 * which task 7 added for exactly this. Ten of these cases already pass against task 7's reducer and are
 * regression cover; the six this task turns green are named in step 8.
 */
class ScanMachineSheetTest {
    private class Fx(
        val server: FakeTaldroServer,
        val s: Seeded,
    ) {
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
        val state =
            ScanState.Provisional(
                seq = 1,
                tag =
                    f.tag(
                        f.s.itemA.tags
                            .first(),
                    ),
                guess = guess,
                silent = false,
            )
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

    // --- redesign 10.5: a trashed holder yields its tag, and the app stops refusing it client-side ---

    /**
     * `create()` accepted `Unknown` and nothing else, so **Create a new item on this tag** on a trashed sheet
     * was a no-op that sent nothing — the owner's scenario dying one layer above the two controllers.
     */
    @Test
    fun createOnATrashedSheetPerformsLikeAnUnknownOneDoes() {
        val f = fx()
        val state = f.trashed(f.s.trashed)
        val t = f.machine.reduce(state, ScanInput.Create("  Drill  "))
        assertEquals(state, t.state, "the sheet stays put for the whole POST")
        val perform = t.effects.filterIsInstance<ScanEffect.Perform>().single()
        assertEquals(JobRef.Create("Drill", null), perform.ref)
        assertEquals(state.resolution, perform.resolution, "the controller sees the trashed holder")

        // A blank name is still rejected before anything is sent (API section 10).
        val blank = f.machine.reduce(state, ScanInput.Create("   "))
        assertTrue(blank.effects.isEmpty())
    }

    /**
     * The created item is a DIFFERENT item, so the guard "the refresh must name the item this sheet is about"
     * silently kept the trashed record on screen after a successful create. The sheet follows the TAG.
     */
    @Test
    fun aFinishedCreateOnATrashedTagMovesTheSheetToTheNewItem() {
        val f = fx()
        val tagValue =
            f.s.trashed.tags
                .first()
        val state = f.trashed(f.s.trashed)
        val created = f.server.addItem(f.s.inventory.id, "Drill", tags = listOf(tagValue))
        val outcome = RowOutcome(RowStatus.Done, listOf(RowEffect.Created(created.id)), "Drill", created.id, null)
        val performed = f.machine.reduce(state, ScanInput.Performed(RowId(3), outcome))
        assertTrue(ScanEffect.FetchPath(created.id) in performed.effects)

        val refreshed = f.machine.reduce(performed.state, ScanInput.ItemRefreshed(created, f.inventory))
        val resolution = assertIs<Resolution.Here>((refreshed.state as ScanState.Resolved).resolution)
        assertEquals(created.id, resolution.item.id, "the tag resolves to the new item from now on")
    }

    /**
     * …and nothing else may replace the item under a sheet: only a LIVE item carrying THIS tag, and only from a
     * TRASHED sheet. Each refresh below differs from the one that is followed in exactly one of those three.
     */
    @Test
    fun onlyALiveItemTakingTheTagFromATrashedSheetReplacesIt() {
        val f = fx()
        val state = f.trashed(f.s.trashed)
        val tagValue =
            f.s.trashed.tags
                .first()
        val other = f.server.addItem(f.s.inventory.id, "unrelated", tags = listOf("e2e-other-105"))
        val onOther = f.machine.reduce(state, ScanInput.ItemRefreshed(other, f.inventory))
        assertEquals(state, onOther.state, "no tag")

        // It carries the scanned tag, but it is in the trash itself: nothing took the tag from anyone.
        val stillTrashed = f.server.addItem(f.s.inventory.id, "also trashed", tags = listOf(tagValue))
        f.server.trashItem(f.s.inventory.id, stillTrashed.id)
        val trashedBody = f.server.item(f.s.inventory.id, stillTrashed.id)!!
        val onTrashed = f.machine.reduce(state, ScanInput.ItemRefreshed(trashedBody, f.inventory))
        assertEquals(state, onTrashed.state, "not live")

        // A LIVE sheet is never swapped for another item, whatever tags that item carries.
        val here = f.here(f.s.itemA)
        val sameTag =
            f.server.addItem(
                f.s.inventory.id,
                "same tag",
                tags =
                    f.s.itemA.tags
                        .take(1),
            )
        val onHere = f.machine.reduce(here, ScanInput.ItemRefreshed(sameTag, f.inventory))
        assertEquals(here, onHere.state, "not trashed")
    }

    /**
     * The trashed sheet grew a name field, and unlike `Unknown` it DOES arm the 8 s auto-dismiss when it opens.
     * Without this the sheet closed under the user while they were typing the new item's name.
     */
    @Test
    fun aTrashedSheetCancelsItsAutoDismissWhileTheNameFieldIsDirty() {
        val f = fx()
        val state = f.trashed(f.s.trashed)
        val dirty =
            ScanContext(ScanHost.Scan, itemOnTop = null, dirty = true, pickMoveOf = null, pickAttachTag = null)
        val typed = f.machine.reduce(state, ScanInput.ContextChanged(dirty))
        assertEquals(state, typed.state)
        assertEquals(listOf(ScanEffect.CancelAutoDismiss), typed.effects)

        // A variant with no field of its own keeps its timer: nothing on it takes typing.
        val here = f.here(f.s.itemA)
        val untouched = f.machine.reduce(here, ScanInput.ContextChanged(dirty))
        assertTrue(untouched.effects.isEmpty())
    }

    // --- redesign 4.1: the place block and the place strip are ScanInputs like every other sheet action ---

    @Test
    fun aCrumbClosesTheSheetAndOpensThatLevel() {
        val f = fx()
        val t = f.machine.reduce(f.here(f.s.itemInB), ScanInput.OpenCrumb(f.s.boxB.id))
        assertEquals(ScanState.Idle, t.state)
        assertTrue(ScanEffect.CancelAutoDismiss in t.effects)
        assertTrue(ScanEffect.OpenPlace(f.s.boxB.id) in t.effects)
        assertTrue(t.effects.none { it is ScanEffect.OpenItem }, "a crumb opens the LEVEL, not the item")
    }

    /** "Top level" is a level like any other: `BrowseRoute(parentId = null)`. */
    @Test
    fun theTopLevelChipOpensTheRootLevel() {
        val f = fx()
        val t = f.machine.reduce(f.here(f.s.itemA), ScanInput.OpenCrumb(null))
        assertEquals(ScanState.Idle, t.state)
        assertTrue(ScanEffect.OpenPlace(null) in t.effects)
    }

    @Test
    fun aStripTileClosesTheSheetAndOpensThatItem() {
        val f = fx()
        val t = f.machine.reduce(f.here(f.s.itemC), ScanInput.OpenNeighbour(f.s.boxB.id))
        assertEquals(ScanState.Idle, t.state)
        assertTrue(ScanEffect.CancelAutoDismiss in t.effects)
        assertTrue(ScanEffect.OpenItem(f.s.boxB.id) in t.effects)
    }

    /**
     * The provisional sheet draws the index's chain and strip before the server has confirmed (4.2), so a tap on
     * them has to go somewhere; the reducer used to drop both there, and the crumb looked live and did nothing.
     */
    @Test
    fun aProvisionalSheetsCrumbsAndTilesOpenWhereTheyPoint() {
        val f = fx()
        val guess =
            IndexEntry(
                itemId = f.s.itemC.id,
                name = f.s.itemC.name,
                parentId = f.s.boxA.id,
                thumbUrl = null,
                childCount = 0,
                tags = f.s.itemC.tags,
                updatedAt = f.clock.now(),
            )
        val tagValue =
            f.s.itemC.tags
                .first()
        val state = ScanState.Provisional(seq = 1, tag = f.tag(tagValue), guess = guess, silent = false)
        val crumb = f.machine.reduce(state, ScanInput.OpenCrumb(f.s.boxA.id))
        assertEquals(ScanState.Idle, crumb.state)
        assertTrue(ScanEffect.OpenPlace(f.s.boxA.id) in crumb.effects)
        val tile = f.machine.reduce(state, ScanInput.OpenNeighbour(f.s.boxB.id))
        assertEquals(ScanState.Idle, tile.state)
        assertTrue(ScanEffect.OpenItem(f.s.boxB.id) in tile.effects)
    }

    /** Both are dropped while a scan waits, like every other action but `Create` (5.9, 9f). */
    @Test
    fun theCrumbsAndTheStripAreInertWhileAScanIsQueued() {
        val f = fx()
        val queued = ScanState.Queued(f.tag("e2e-queued-105"), f.here(f.s.itemInB))
        assertEquals(queued, f.machine.reduce(queued, ScanInput.OpenCrumb(f.s.boxB.id)).state)
        assertEquals(queued, f.machine.reduce(queued, ScanInput.OpenNeighbour(f.s.boxB.id)).state)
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
        val command =
            t.effects
                .filterIsInstance<ScanEffect.SendCommand>()
                .single()
                .command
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
        val command =
            picked.effects
                .filterIsInstance<ScanEffect.SendCommand>()
                .single()
                .command
        assertEquals(SessionCommand.SwitchInventory(b.id, resubmit = tag), command)

        val out = f.machine.reduce(state, ScanInput.Pick(9))
        assertEquals(state, out.state)
        assertTrue(out.effects.none { it is ScanEffect.SendCommand })
    }

    @Test
    fun theUnknownSheetArmsNoAutoDismissAndASettledFieldDoesNotResumeOne() {
        val f = fx()
        val state = f.unknown("e2e-new-06")
        // 4.4: naming a thing takes longer than 8 s, so this sheet waits for the user. Nothing arms the timer
        // when it opens (`a_confirmation_resolves_the_sheet_and_fetches_the_path`), and nothing arms it after.
        val dirty = ScanContext(ScanHost.Scan, itemOnTop = null, dirty = true, pickMoveOf = null, pickAttachTag = null)
        // Still cancels: `performed` arms the timer when a create answers, and a refused one leaves it armed
        // over a sheet whose name the user is about to retype.
        val typed = f.machine.reduce(state, ScanInput.ContextChanged(dirty))
        assertEquals(state, typed.state)
        assertEquals(listOf(ScanEffect.CancelAutoDismiss), typed.effects)

        val settled = f.machine.reduce(state, ScanInput.ContextChanged(dirty.copy(dirty = false)))
        assertEquals(state, settled.state)
        assertTrue(settled.effects.isEmpty(), "and there is no timer to resume")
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
        assertEquals(
            second.value,
            released.effects
                .filterIsInstance<ScanEffect.BeginRow>()
                .single()
                .tag.value,
        )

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
        assertEquals(
            JobRef.Create("Drill", null),
            t.effects
                .filterIsInstance<ScanEffect.Perform>()
                .single()
                .ref,
        )
        assertEquals(
            waiting.value,
            t.effects
                .filterIsInstance<ScanEffect.BeginRow>()
                .single()
                .tag.value,
        )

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

    private fun onScan(
        host: ScanHost = ScanHost.Scan,
        dirty: Boolean = false,
    ) = ScanContext(host, itemOnTop = null, dirty = dirty, pickMoveOf = null, pickAttachTag = null)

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

    /**
     * 4.3, task 7's `Queued × Done`: a `Done` while a scan waits — a Tape row's **Open** sends one (step 12) —
     * ends the session and releases the scan into what is left, instead of dropping it.
     */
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

/**
 * The rows of 5.9 that only fire while `Item` is on top: `Linking`, the silent provisional, the same-item
 * flash, the suppressed skeleton, and `Put things in this` from `Item` (task 11).
 */
class ScanMachineItemTest {
    private val clock = FakeClock()
    private val machine = ScanMachine(clock)
    private val server = FakeTaldroServer(clock = FakeClock())
    private val owner = server.addUser("owner@example.com")
    private val home = server.addInventory("Home", owner)
    private val itemC = server.addItem(home.id, "e2e item C", tags = listOf("e2e-item-c"))
    private val itemD = server.addItem(home.id, "e2e item D", tags = listOf("e2e-item-d"))

    private val tag = ScannedTag("e2e-item-c", ScanSource.NFC, clock.now())
    private val onItem = ScanContext(ScanHost.Item, itemC.id, false, null, null)

    /** `ItemDto.childCount` is the API's `i64`, `IndexEntry.childCount` an `Int`: the projection task 6 applies. */
    private fun entry(item: ItemDto) =
        IndexEntry(item.id, item.name, item.parentId, null, item.childCount.toInt(), item.tags, item.updatedAt)

    private fun scanned(
        context: ScanContext,
        guess: IndexEntry?,
    ) = ScanInput.Scanned(seq = 1L, tag = tag, context = context, row = null, guess = guess)

    /** Task 7's `Confirmed` carries the context the confirmation lands in; every row here lands over `Item`. */
    private fun confirmed(
        resolution: Resolution,
        corrected: Boolean = false,
        context: ScanContext = onItem,
    ) = ScanInput.Confirmed(seq = 1L, resolution = resolution, corrected = corrected, context = context)

    private fun here(item: ItemDto) = Resolution.Here(tag.value, item, home, emptyList())

    @Test
    fun add_tag_by_scan_enters_linking_and_opens_a_tape_session() {
        val t = machine.reduce(ScanState.Idle, ScanInput.AddTagByScan(itemC.id))

        assertEquals(ScanState.Linking(itemC.id, null), t.state)
        assertTrue(t.effects.any { it is ScanEffect.BeginTapeSession })
    }

    @Test
    fun a_scan_in_linking_hands_the_tag_to_the_link_row_and_ends_idle() {
        val t = machine.reduce(ScanState.Linking(itemC.id, null), scanned(onItem, null))

        assertEquals(ScanState.Idle, t.state)
        val begin = t.effects.filterIsInstance<ScanEffect.BeginRow>().single()
        assertEquals(JobRef.Link(itemC.id), begin.ref)
        assertEquals(tag, begin.tag)
    }

    @Test
    fun linking_ends_on_cancel_on_back_and_when_the_item_leaves_the_top() {
        val start = ScanState.Linking(itemC.id, null)

        assertEquals(ScanState.Idle, machine.reduce(start, ScanInput.Cancel).state)
        assertEquals(ScanState.Idle, machine.reduce(start, ScanInput.Back).state)
        val left = ScanContext(ScanHost.Item, itemD.id, false, null, null)
        assertEquals(ScanState.Idle, machine.reduce(start, ScanInput.ContextChanged(left)).state)
    }

    @Test
    fun a_scan_of_the_item_on_top_is_a_silent_provisional_that_flashes() {
        val t = machine.reduce(ScanState.Idle, scanned(onItem, entry(itemC)))

        val state = t.state
        assertIs<ScanState.Provisional>(state)
        assertTrue(state.silent)
        assertTrue(t.effects.any { it is ScanEffect.Flash && it.itemId == itemC.id })
        assertTrue(t.effects.any { it is ScanEffect.Haptic && it.feedback == Feedback.RESOLVED })
    }

    @Test
    fun a_silent_provisional_confirmed_unchanged_shows_nothing() {
        val provisional = ScanState.Provisional(1L, tag, entry(itemC), silent = true)

        val t = machine.reduce(provisional, confirmed(here(itemC)))

        assertEquals(ScanState.Idle, t.state)
    }

    @Test
    fun a_silent_provisional_that_the_server_corrects_opens_the_sheet() {
        val provisional = ScanState.Provisional(1L, tag, entry(itemC), silent = true)

        val t = machine.reduce(provisional, confirmed(here(itemD), corrected = true))

        assertIs<ScanState.Resolved>(t.state)
        assertTrue(t.effects.any { it is ScanEffect.Haptic && it.feedback == Feedback.CORRECTED })
    }

    @Test
    fun a_silent_provisional_whose_lookup_fails_stays_silent() {
        val provisional = ScanState.Provisional(1L, tag, entry(itemC), silent = true)
        val failed = Resolution.Failed(tag.value, TaldroError.Network(RuntimeException("offline")), entry(itemC))

        val t = machine.reduce(provisional, confirmed(failed))

        assertEquals(ScanState.Idle, t.state)
    }

    @Test
    fun a_confirmed_here_for_the_item_on_top_flashes_and_opens_no_sheet() {
        val t = machine.reduce(ScanState.Resolving(1L, tag), confirmed(here(itemC)))

        assertEquals(ScanState.Idle, t.state)
        assertTrue(t.effects.any { it is ScanEffect.Flash && it.itemId == itemC.id })
    }

    @Test
    fun an_index_miss_over_item_starts_no_skeleton_timer() {
        val t = machine.reduce(ScanState.Idle, scanned(onItem, null))

        assertIs<ScanState.Resolving>(t.state)
        assertTrue(t.effects.none { it is ScanEffect.StartSkeletonTimer })
    }

    @Test
    fun put_things_in_this_from_item_enters_stowing_with_that_box() {
        val box = BoxRef(itemC.id, itemC.name, listOf(PathEntry(id = "box-a", name = "e2e box A")))

        val t = machine.reduce(ScanState.Idle, ScanInput.StowIntoItem(box))

        val state = t.state
        assertIs<ScanState.Stowing>(state)
        assertEquals(box, state.box)
        assertEquals(SessionId.PENDING, state.session)
        assertTrue(t.effects.any { it is ScanEffect.BeginTapeSession })
        assertTrue(t.effects.any { it is ScanEffect.CancelAutoDismiss })
    }

    /**
     * **Put things in this** is not a scan: it is a button on a screen the user is looking at, and `ItemScreen`
     * leaves for the Stow panel on the same tap. The row used to name `Idle | Resolved.* | Failed` and let every
     * other state fall through unchanged — so a tap while a tag lookup was resolving (`Resolving` /
     * `Provisional`, the state `Item` renders a hairline for) took the user off the screen and gave them no Stow
     * panel, with nothing saying why; `Linking` and `Queued` swallowed it just as quietly. Every state, one
     * answer, and from `Stowing` it re-targets — the panel is about to name a different box either way.
     */
    @Test
    fun put_things_in_this_reaches_stowing_from_every_state() {
        val box = BoxRef(itemC.id, itemC.name, listOf(PathEntry(id = "box-a", name = "e2e box A")))
        val lookupFailed = TaldroError.Server(503, "unavailable", requestId = null)
        val states =
            listOf(
                ScanState.Idle,
                ScanState.Resolving(1L, tag),
                ScanState.Provisional(1L, tag, entry(itemC), silent = false),
                ScanState.Provisional(1L, tag, entry(itemC), silent = true),
                ScanState.Resolved(tag, here(itemC)),
                ScanState.Resolved(tag, Resolution.Unknown(tag.value)),
                ScanState.Failed(tag, lookupFailed, null),
                ScanState.Linking(itemC.id, null),
                ScanState.Queued(tag, ScanState.Linking(itemC.id, null)),
                ScanState.Stowing(BoxRef(itemD.id, itemD.name, emptyList()), SessionId(7), null),
            )

        states.forEach { from ->
            val t = machine.reduce(from, ScanInput.StowIntoItem(box))

            val state = assertIs<ScanState.Stowing>(t.state, "from ${from.name}")
            assertEquals(box, state.box, "from ${from.name}")
            assertEquals(SessionId.PENDING, state.session, "from ${from.name}")
            assertTrue(t.effects.any { it is ScanEffect.BeginTapeSession }, "from ${from.name}")
            assertTrue(t.effects.any { it is ScanEffect.CancelAutoDismiss }, "from ${from.name}")
        }
    }
}
