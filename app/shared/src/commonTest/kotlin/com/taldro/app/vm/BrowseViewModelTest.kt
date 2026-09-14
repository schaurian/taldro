package com.taldro.app.vm

import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.Feedback
import com.taldro.app.scan.ScanContext
import com.taldro.app.scan.ScanHost
import com.taldro.app.scan.ScanState
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowStatus
import com.taldro.app.ui.nav.BrowseRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

// detekt's LargeClass threshold is a production-code size rule and 1.23.x excludes no test source set; the two
// regression cases added for Plan defects 8 and 9 carry this class past it. Every case here drives one `Shelf`
// through the same `settle` / `record` / `onTop` helpers, so splitting the class would duplicate that fixture
// rather than simplify anything — the same call `SessionTest` makes for the same reason (task 4).
@Suppress("LargeClass")
class BrowseViewModelTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    /** The e2e shelf of spec 9.5 in memory, signed in as its owner, with the index built. */
    private class Shelf(
        val g: TestGraph,
        val s: Seeded,
    ) {
        val inv: String get() = s.inventory.id

        fun browse(route: BrowseRoute = BrowseRoute()): BrowseViewModel =
            BrowseViewModel(
                route = route,
                items = g.items,
                trashRepo = g.trash,
                cache = g.cache,
                index = g.index,
                lists = g.lists,
                active = g.active,
                pipeline = g.pipeline,
                controllers = g.controllers,
                tape = g.tape,
            )

        /** Recorded requests as (method, path after `/inventories/{inv}`), in order. */
        fun calls(): List<Pair<String, String>> =
            g.server.requests.map { it.method to it.path.substringAfter("/inventories/$inv") }

        fun listings(): List<FakeTaldroServer.Recorded> =
            g.server.requests.filter { it.method == "GET" && it.path.endsWith("/items") }
    }

    private suspend fun TestScope.shelf(): Shelf {
        // The pickers read the index (the descendant guard), so this graph builds it: TestGraph's default is off.
        val g = TestGraph(scheduler = testScheduler, forceNoIndex = false)
        val owner = g.server.addUser("owner@example.com")
        val seeded = g.server.seedInventory(owner, "Home")
        g.signedIn(owner, seeded.inventory.id)
        g.server.clearRequests()
        return Shelf(g, seeded)
    }

    /**
     * What `BrowseScreen` does while its back-stack entry is RESUMED, and only then: the picker the user is
     * looking at records scan-to-pick selections. A picker that is not handed to this is a covered entry.
     */
    private fun TestScope.onTop(vm: BrowseViewModel) {
        backgroundScope.launch { vm.collectPicks() }
        runCurrent()
    }

    /** Collects the view model's events for the rest of the test. */
    private fun TestScope.record(vm: BrowseViewModel): List<BrowseEvent> {
        val events = mutableListOf<BrowseEvent>()
        backgroundScope.launch { vm.events.collect { events += it } }
        runCurrent()
        return events
    }

    /**
     * Waits until [vm] has no fetch and no write in flight and [until] holds, then runs what that landing queued
     * on the scheduler (ListCache's writer, the collector of [record]). A case names the state an answer lands
     * in rather than waiting for the scheduler to go idle, so the wait says what it is for and still holds while
     * a `Gate` keeps a request out.
     */
    private suspend fun TestScope.settle(
        vm: BrowseViewModel,
        until: (BrowseUiState) -> Boolean = { true },
    ): BrowseUiState {
        vm.state.first { !it.loading && !it.busy && until(it) }
        runCurrent()
        return vm.state.value
    }

    // --- levels, crumbs, search ---

    @Test
    fun root_level_lists_live_root_items_with_the_root_crumb_only() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse()
            val st = settle(vm)
            assertEquals(setOf(sh.s.boxA.id, sh.s.itemA.id, sh.s.itemD.id), st.rows.map { it.item.id }.toSet())
            assertTrue(st.crumbs.isEmpty())
            assertEquals("Home", st.inventoryName)
            assertTrue(st.rows.single { it.item.id == sh.s.boxA.id }.enterable)
            assertFalse(st.rows.single { it.item.id == sh.s.itemA.id }.enterable)
            assertNull(st.capped)
            assertNull(st.error)
            assertTrue(st.canEdit)
            val listing = sh.listings().single { it.query["parent"] == "root" }
            assertEquals("1000", listing.query["limit"])
        }

    @Test
    fun a_level_builds_crumbs_from_the_box_path_and_reuses_a_cached_path() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse(BrowseRoute(parentId = sh.s.boxB.id))
            val st = settle(vm) { it.crumbs.isNotEmpty() }
            assertEquals(listOf(sh.s.boxA.id, sh.s.boxB.id), st.crumbs.map { it.id })
            assertEquals(listOf("e2e box A", "e2e box B"), st.crumbs.map { it.name })
            assertEquals(listOf(sh.s.itemInB.id), st.rows.map { it.item.id })
            val gets =
                sh.g.server.requests
                    .count { it.path.endsWith("/items/${sh.s.boxB.id}") }
            assertEquals(1, gets, "one GET for the level box's path")
            assertEquals(sh.s.boxB.id, sh.listings().single().query["parent"])

            sh.g.server.clearRequests()
            val again = sh.browse(BrowseRoute(parentId = sh.s.boxB.id))
            settle(again) { it.crumbs.isNotEmpty() }
            assertEquals(st.crumbs, again.state.value.crumbs)
            assertEquals(
                0,
                sh.g.server.requests
                    .count { it.path.endsWith("/items/${sh.s.boxB.id}") },
                "the path came from the ListCache memo the first level stored",
            )
        }

    @Test
    fun a_stale_cached_level_renders_before_the_refetch_lands() =
        runTest(dispatcher) {
            val sh = shelf()
            val first = sh.browse()
            assertEquals(3, settle(first).rows.size)
            sh.g.clock.advance(31.seconds)
            sh.g.server.addItem(sh.inv, "late arrival")
            val gate = sh.g.server.gate("GET", "/inventories/${sh.inv}/items")
            val second = sh.browse()
            gate.arrived.await()
            runCurrent()
            assertEquals(3, second.state.value.rows.size, "the cached page renders while the fetch is gated")
            assertTrue(second.state.value.loading)
            gate.release.complete(Unit)
            val st = settle(second)
            assertEquals(4, st.rows.size)
            assertFalse(st.loading)
        }

    @Test
    fun a_failed_level_fetch_shows_the_error_and_retry_reloads() =
        runTest(dispatcher) {
            val sh = shelf()
            // TaldroClient retries a GET once on IOException (6.1): two failures make one visible error.
            sh.g.server.failNetwork("GET", "/inventories/${sh.inv}/items", times = 2)
            val vm = sh.browse()
            val failed = settle(vm)
            assertIs<TaldroError.Network>(failed.error)
            assertTrue(failed.rows.isEmpty())
            vm.retry()
            val st = settle(vm)
            assertNull(st.error)
            assertEquals(3, st.rows.size)
        }

    @Test
    fun search_is_debounced_250ms_and_sent_verbatim() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse()
            settle(vm)
            sh.g.server.clearRequests()
            vm.setQuery("e2e")
            vm.setQuery("e2e%_b")
            assertEquals("e2e%_b", vm.state.value.query)
            advanceTimeBy(200)
            runCurrent()
            assertTrue(
                sh.g.server.requests
                    .none { it.query.containsKey("q") },
                "nothing is sent before 250 ms",
            )
            advanceTimeBy(100)
            runCurrent()
            settle(vm)
            val searches = sh.listings().filter { it.query.containsKey("q") }
            assertEquals(1, searches.size)
            assertEquals("e2e%_b", searches.single().query["q"], "escaping is the server's job")
            assertEquals("50", searches.single().query["limit"])
            assertFalse(searches.single().query.containsKey("parent"))
        }

    @Test
    fun search_results_are_capped_at_50_and_the_cursor_is_not_followed() =
        runTest(dispatcher) {
            val sh = shelf()
            repeat(60) { sh.g.server.addItem(sh.inv, "many $it") }
            val vm = sh.browse()
            vm.setQuery("many")
            // While a query is set the rows are the search results only, so they are empty until the search lands.
            val st = settle(vm) { it.rows.isNotEmpty() }
            assertEquals(50, st.rows.size)
            assertEquals(50, st.capped)
            val searches = sh.listings().filter { it.query.containsKey("q") }
            assertEquals(1, searches.size)
            assertFalse(searches.single().query.containsKey("cursor"))
            vm.setQuery("")
            advanceUntilIdle()
            assertEquals(63, vm.state.value.rows.size, "clearing the query shows the level again")
            assertNull(vm.state.value.capped)
        }

    // --- navigation events ---

    @Test
    fun row_body_opens_the_item_and_enter_drills_one_level_keeping_the_pick_mode() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse()
            settle(vm)
            val events = record(vm)
            vm.open(sh.s.itemA.id)
            vm.enter(sh.s.boxA.id)
            runCurrent()
            assertEquals(
                listOf(
                    BrowseEvent.OpenItem(sh.s.itemA.id),
                    BrowseEvent.EnterLevel(BrowseRoute(parentId = sh.s.boxA.id)),
                ),
                events,
            )
            val picker = sh.browse(BrowseRoute(pickMoveOf = sh.s.itemD.id))
            settle(picker) { it.movedItem != null }
            val pickerEvents = record(picker)
            picker.enter(sh.s.boxA.id)
            runCurrent()
            assertEquals(
                listOf(BrowseEvent.EnterLevel(BrowseRoute(parentId = sh.s.boxA.id, pickMoveOf = sh.s.itemD.id))),
                pickerEvents,
            )
        }

    @Test
    fun crumbs_and_up_pop_to_the_level_that_shows_them() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse(BrowseRoute(parentId = sh.s.boxB.id))
            settle(vm) { it.crumbs.isNotEmpty() }
            val events = record(vm)
            vm.crumb(sh.s.boxB.id)
            runCurrent()
            assertTrue(events.isEmpty(), "the crumb of the open level is a no-op")
            vm.crumb(sh.s.boxA.id)
            vm.crumb(null)
            vm.up()
            runCurrent()
            assertEquals(
                listOf(
                    BrowseEvent.PopToLevel(BrowseRoute(parentId = sh.s.boxA.id)),
                    // Redesign step 4: the ROOT crumb leaves Browse. Home is the top level, and
                    // `BrowseRoute(parentId = null)` is not an entry anybody pushes any more, so popping to it
                    // matched nothing and the tap was a guaranteed no-op.
                    BrowseEvent.PopToHome,
                    BrowseEvent.PopBack,
                ),
                events,
            )

            // In a picker the levels are picker entries, so the route a crumb pops to carries the pick mode.
            val picker = sh.browse(BrowseRoute(parentId = sh.s.boxB.id, pickMoveOf = sh.s.itemD.id))
            settle(picker) { it.crumbs.isNotEmpty() && it.movedItem != null }
            val pickerEvents = record(picker)
            picker.crumb(sh.s.boxA.id)
            picker.crumb(null)
            runCurrent()
            assertEquals(
                listOf(
                    BrowseEvent.PopToLevel(BrowseRoute(parentId = sh.s.boxA.id, pickMoveOf = sh.s.itemD.id)),
                    BrowseEvent.PopToLevel(BrowseRoute(pickMoveOf = sh.s.itemD.id)),
                ),
                pickerEvents,
            )
        }

    // --- trash ---

    @Test
    fun trash_tab_lists_entries_and_refetches_after_restore() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse()
            vm.setTab(BrowseTab.Trash)
            assertEquals(listOf(sh.s.trashed.id), settle(vm) { it.trash.isNotEmpty() }.trash.map { it.item.id })
            sh.g.server.clearRequests()
            vm.restore(sh.s.trashed.id)
            val st = settle(vm)
            assertEquals(listOf("POST" to "/items/${sh.s.trashed.id}/restore", "GET" to "/trash"), sh.calls())
            assertTrue(st.trash.isEmpty())
            assertNull(
                sh.g.server
                    .item(sh.inv, sh.s.trashed.id)!!
                    .deletedAt,
            )
            assertNull(st.error)
            assertFalse(st.busy)
        }

    @Test
    fun purge_and_empty_trash_refetch_the_listing() =
        runTest(dispatcher) {
            val sh = shelf()
            val extra = sh.g.server.addItem(sh.inv, "e2e trashed for browse", tags = listOf("e2e-item-trashed-browse"))
            sh.g.server.trashItem(sh.inv, extra.id)
            val vm = sh.browse()
            vm.setTab(BrowseTab.Trash)
            val listed = settle(vm) { it.trash.isNotEmpty() }
            assertEquals(setOf(sh.s.trashed.id, extra.id), listed.trash.map { it.item.id }.toSet())

            sh.g.server.clearRequests()
            vm.purge(extra.id)
            val purged = settle(vm)
            assertEquals(listOf("DELETE" to "/trash/${extra.id}", "GET" to "/trash"), sh.calls())
            assertNull(sh.g.server.item(sh.inv, extra.id))
            assertEquals(listOf(sh.s.trashed.id), purged.trash.map { it.item.id })

            sh.g.server.clearRequests()
            vm.emptyTrash()
            val emptied = settle(vm)
            assertEquals(listOf("DELETE" to "/trash", "GET" to "/trash"), sh.calls())
            assertTrue(emptied.trash.isEmpty())
            assertNull(sh.g.server.item(sh.inv, sh.s.trashed.id))
        }

    @Test
    fun not_trashed_on_restore_refreshes_silently() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse()
            vm.setTab(BrowseTab.Trash)
            settle(vm) { it.trash.isNotEmpty() }
            sh.g.server.fail("POST", "/inventories/${sh.inv}/items/${sh.s.trashed.id}/restore", 409, "not_trashed")
            sh.g.server.clearRequests()
            vm.restore(sh.s.trashed.id)
            val st = settle(vm)
            assertNull(st.error)
            val calls = sh.calls()
            assertEquals(
                listOf("POST" to "/items/${sh.s.trashed.id}/restore", "GET" to "/trash"),
                calls.take(2),
                "the 409 is swallowed and the listing is refetched",
            )
            // 6.4 runs TagIndex.refresh() for the 409 too; its debounce and its paged listing land afterwards.
            assertTrue(calls.drop(2).all { it == "GET" to "/items" }, "only the index rebuild follows: $calls")
            assertEquals(listOf(sh.s.trashed.id), st.trash.map { it.item.id }, "nothing was restored")
        }

    @Test
    fun a_viewer_gets_no_trash_actions() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler, forceNoIndex = false)
            val owner = g.server.addUser("owner@example.com")
            val seeded = g.server.seedInventory(owner, "Home")
            val viewer = g.server.addUser("viewer@example.com")
            g.server.addMember(seeded.inventory.id, viewer, "viewer")
            g.signedIn(viewer, seeded.inventory.id)
            val vm = Shelf(g, seeded).browse()
            assertFalse(settle(vm).canEdit)
            assertFalse(vm.state.value.canShowCreate)
            // Drive the panel, do not merely read the flag: `creating` is false by default, so a case that only
            // asserts `canShowCreate` passes even if `create()` forgot its guard.
            g.server.clearRequests()
            vm.toggleCreate()
            vm.setCreateName("x")
            vm.create()
            advanceUntilIdle()
            assertTrue(g.server.requests.none { it.method == "POST" }, "a viewer writes nothing")
        }

    // --- MoveTarget ---

    @Test
    fun move_target_disables_the_moved_item_and_its_descendants_and_selects_a_row() =
        runTest(dispatcher) {
            val sh = shelf()
            val root = sh.browse(BrowseRoute(pickMoveOf = sh.s.boxA.id))
            settle(root) { it.movedItem != null }
            assertTrue(
                root.state.value.rows
                    .single { it.item.id == sh.s.boxA.id }
                    .disabled,
            )
            assertFalse(
                root.state.value.rows
                    .single { it.item.id == sh.s.itemA.id }
                    .disabled,
            )
            root.select(sh.s.boxA.id)
            assertEquals(PickSelection.None, root.state.value.selection, "a disabled row cannot be selected")
            root.select(sh.s.itemA.id)
            assertEquals(PickSelection.Target(sh.s.itemA.id), root.state.value.selection)
            assertTrue(
                root.state.value.rows
                    .single { it.item.id == sh.s.itemA.id }
                    .selected,
            )
            assertEquals("e2e item A", root.state.value.targetName)
            root.select(sh.s.itemA.id)
            assertEquals(PickSelection.None, root.state.value.selection, "tapping it again clears the selection")
            assertEquals("Top level", root.state.value.targetName)
            root.selectRoot()
            assertEquals(PickSelection.Root, root.state.value.selection)

            val inA = sh.browse(BrowseRoute(parentId = sh.s.boxA.id, pickMoveOf = sh.s.boxA.id))
            val st = settle(inA) { it.crumbs.isNotEmpty() }
            assertEquals(setOf(sh.s.boxB.id, sh.s.itemC.id), st.rows.map { it.item.id }.toSet())
            assertTrue(st.rows.all { it.disabled }, "everything inside the moved box is a descendant")
        }

    @Test
    fun move_here_performs_a_move_row_and_pops_on_done() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse(BrowseRoute(pickMoveOf = sh.s.itemD.id))
            val ready = settle(vm) { it.movedItem != null }
            assertEquals(sh.s.itemD.id, ready.movedItem?.id)
            assertTrue(ready.canPickHere, "with nothing selected the target is the open level")
            val events = record(vm)
            vm.select(sh.s.boxA.id)
            vm.pickHere()
            val st = settle(vm)
            assertEquals(listOf(BrowseEvent.PopPickers), events)
            assertEquals(
                sh.s.boxA.id,
                sh.g.server
                    .item(sh.inv, sh.s.itemD.id)!!
                    .parentId,
            )
            val row =
                sh.g.tape.rows.value
                    .first()
            assertEquals(JobRef.Move(sh.s.itemD.id, sh.s.boxA.id), row.job)
            assertEquals(RowStatus.Done, row.status)
            assertFalse(st.busy)
        }

    /**
     * Item D › **Move…** › Enter box A › Enter box B › **Move here**. Every picker `enter()` pushed is still on
     * the stack, and each one holds a `movedItem` read *before* this move — `MoveController`'s "already there"
     * guard reads that stale parent, so a second tap on the picker one level up performed a real second move.
     * A single `PopBack` left the user standing on exactly that picker; the pick asks for all of them to go.
     */
    @Test
    fun a_move_from_a_drilled_in_picker_ends_every_picker_level_of_that_pick() =
        runTest(dispatcher) {
            val sh = shelf()
            val deep = sh.browse(BrowseRoute(parentId = sh.s.boxB.id, pickMoveOf = sh.s.itemD.id))
            settle(deep) { it.movedItem != null && it.crumbs.isNotEmpty() }
            val events = record(deep)

            deep.pickHere()
            settle(deep)

            assertEquals(
                sh.s.boxB.id,
                sh.g.server
                    .item(sh.inv, sh.s.itemD.id)!!
                    .parentId,
            )
            assertEquals(
                listOf(BrowseEvent.PopPickers),
                events,
                "one PopBack lands the user back on a live picker holding a pre-move movedItem",
            )
            assertNull(
                deep.state.value.movedItem
                    ?.parentId,
                "the picker's own copy still reads the pre-move parent — which is why none may stay reachable",
            )
        }

    @Test
    fun move_here_with_nothing_selected_targets_the_open_level_or_the_root() =
        runTest(dispatcher) {
            val sh = shelf()
            val inB = sh.browse(BrowseRoute(parentId = sh.s.boxB.id, pickMoveOf = sh.s.itemD.id))
            settle(inB) { it.movedItem != null && it.crumbs.isNotEmpty() }
            inB.pickHere()
            settle(inB)
            assertEquals(
                sh.s.boxB.id,
                sh.g.server
                    .item(sh.inv, sh.s.itemD.id)!!
                    .parentId,
            )

            val root = sh.browse(BrowseRoute(pickMoveOf = sh.s.itemC.id))
            settle(root) { it.movedItem != null }
            sh.g.server.clearRequests()
            root.pickHere()
            settle(root)
            val patch =
                sh.g.server.requests
                    .single { it.method == "PATCH" }
            assertEquals(JsonNull, patch.body!!.jsonObject["parent_id"], "a move to the root is an explicit null")
            assertNull(
                sh.g.server
                    .item(sh.inv, sh.s.itemC.id)!!
                    .parentId,
            )
        }

    @Test
    fun move_here_refused_by_the_server_keeps_the_picker_with_the_error() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse(BrowseRoute(pickMoveOf = sh.s.boxA.id))
            settle(vm) { it.movedItem != null }
            val events = record(vm)
            sh.g.server.fail("PATCH", "/inventories/${sh.inv}/items/${sh.s.boxA.id}", 409, "cycle")
            vm.select(sh.s.itemA.id)
            vm.pickHere()
            val st = settle(vm)
            assertTrue(events.isEmpty())
            assertIs<TaldroError.Cycle>(st.error)
            assertFalse(st.busy)
            assertIs<RowStatus.Refused>(
                sh.g.tape.rows.value
                    .first()
                    .status,
            )
        }

    @Test
    fun a_pick_whose_tape_row_is_cleared_away_releases_the_screen() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse(BrowseRoute(pickMoveOf = sh.s.itemD.id))
            settle(vm) { it.movedItem != null }
            val events = record(vm)
            val gate = sh.g.server.gate("PATCH", "/inventories/${sh.inv}/items/${sh.s.itemD.id}", exact = true)
            vm.select(sh.s.boxA.id)
            vm.pickHere()
            gate.arrived.await() // the row is on the Tape, Pending, and the bar is busy
            assertTrue(vm.state.value.busy)

            // 11.4: an inventory switch or a sign-out pairs `ScanPipeline.reset()` with `Tape.clear()`, which
            // *removes* the row instead of finishing it. Waiting for a status alone never ended, and the whole
            // thumb bar stayed disabled for the life of the entry with Cancel the only way out.
            sh.g.tape.clear()
            advanceUntilIdle()
            val st = vm.state.value
            assertFalse(st.busy, "a row that was cleared away must not strand the picker")
            assertTrue(st.canPickHere, "Move here, the trash writes and New item are usable again")
            assertNull(st.error, "nothing failed: there is no outcome to report")
            assertTrue(events.isEmpty(), "and nothing popped")
            gate.release.complete(Unit)
        }

    // --- AttachTarget ---

    @Test
    fun attach_here_links_the_tag_through_read_modify_write_and_pops() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse(BrowseRoute(pickAttachTag = "e2e-new-tag"))
            assertFalse(settle(vm).canPickHere, "the root level with nothing selected has no target")
            val events = record(vm)
            vm.select(sh.s.itemA.id)
            assertTrue(vm.state.value.canPickHere)
            sh.g.server.clearRequests()
            vm.pickHere()
            settle(vm)
            assertEquals(listOf(BrowseEvent.PopPickers), events)
            val calls = sh.calls()
            val patchAt = calls.indexOf("PATCH" to "/items/${sh.s.itemA.id}")
            assertTrue(patchAt >= 1, "a PATCH carrying tags was sent: $calls")
            assertEquals("GET" to "/items/${sh.s.itemA.id}", calls[patchAt - 1], "GET right before the PATCH (5.8)")
            assertTrue(
                sh.g.server
                    .item(sh.inv, sh.s.itemA.id)!!
                    .tags
                    .contains("e2e-new-tag"),
            )
            assertEquals(
                JobRef.Link(sh.s.itemA.id),
                sh.g.tape.rows.value
                    .first()
                    .job,
            )
        }

    @Test
    fun attach_here_defaults_to_the_open_box_and_a_taken_tag_is_refused() =
        runTest(dispatcher) {
            val sh = shelf()
            val inA = sh.browse(BrowseRoute(parentId = sh.s.boxA.id, pickAttachTag = "e2e-another"))
            assertTrue(settle(inA) { it.crumbs.isNotEmpty() }.canPickHere)
            inA.pickHere()
            settle(inA)
            assertTrue(
                sh.g.server
                    .item(sh.inv, sh.s.boxA.id)!!
                    .tags
                    .contains("e2e-another"),
            )

            val taken = sh.browse(BrowseRoute(pickAttachTag = "e2e-item-a"))
            settle(taken)
            val events = record(taken)
            taken.select(sh.s.itemD.id)
            taken.pickHere()
            val st = settle(taken)
            assertTrue(events.isEmpty())
            val err = assertIs<TaldroError.TagTaken>(st.error)
            assertEquals(sh.s.itemA.id, err.itemId)
            assertFalse(st.busy)
        }

    // --- scan-to-pick (section 4: a qualifying Here on Browse in a pick mode selects the target) ---

    @Test
    fun scan_to_pick_in_move_target_selects_a_qualifying_here_and_refuses_a_descendant() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse(BrowseRoute(pickMoveOf = sh.s.boxA.id))
            settle(vm) { it.movedItem != null }
            onTop(vm)
            sh.g.scanContext(ScanContext(ScanHost.Browse, null, false, sh.s.boxA.id, null))
            sh.g.scanner.emit("e2e-item-a")
            settle(vm) { it.selection == PickSelection.Target(sh.s.itemA.id) }
            assertEquals(ScanState.Idle, sh.g.pipeline.state.value, "no sheet opens in a pick mode")

            // A descendant of the moved box, then a qualifying item. The pipeline drains one scan at a time, so the
            // second selection landing is the barrier for the first: had the descendant been picked, it would show.
            sh.g.haptics.clear()
            sh.g.scanner.emit("e2e-item-in-b")
            sh.g.scanner.emit("e2e-item-d")
            settle(vm) { it.selection == PickSelection.Target(sh.s.itemD.id) }
            // The pipeline plays both, not the view model: NEUTRAL for the refused scan, RESOLVED for the pick (4.7).
            assertEquals(listOf(Feedback.NEUTRAL, Feedback.RESOLVED), sh.g.haptics.playedFeedback())
        }

    @Test
    fun scan_to_pick_in_attach_target_selects_any_here() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse(BrowseRoute(pickAttachTag = "e2e-x"))
            settle(vm)
            onTop(vm)
            sh.g.scanContext(ScanContext(ScanHost.Browse, null, false, null, "e2e-x"))
            sh.g.scanner.emit("e2e-item-d")
            val st = settle(vm) { it.selection == PickSelection.Target(sh.s.itemD.id) }
            assertEquals("e2e item D", st.targetName)
        }

    @Test
    fun only_the_picker_on_top_records_a_scan_to_pick() =
        runTest(dispatcher) {
            val sh = shelf()
            // One pick, two entries: the root picker, and the level `enter()` pushed above it. `enter` leaves
            // the entry below alive, and `ScanPipeline.navigation` is a SharedFlow every live collector reads,
            // so a view model that subscribed in its own `init` recorded the pick on both. The covered one then
            // offered "Move here — e2e item C" for a row that is not in its list and is highlighted nowhere.
            val outer = sh.browse(BrowseRoute(pickMoveOf = sh.s.itemD.id))
            settle(outer) { it.movedItem != null }
            val inner = sh.browse(BrowseRoute(parentId = sh.s.boxA.id, pickMoveOf = sh.s.itemD.id))
            settle(inner) { it.movedItem != null && it.crumbs.isNotEmpty() }
            onTop(inner)

            sh.g.scanContext(ScanContext(ScanHost.Browse, null, false, sh.s.itemD.id, null))
            sh.g.scanner.emit("e2e-item-c")
            val top = settle(inner) { it.selection == PickSelection.Target(sh.s.itemC.id) }
            assertEquals("e2e item C", top.targetName)
            val covered = outer.state.value
            assertEquals(PickSelection.None, covered.selection, "the covered picker records nothing")
            assertEquals(
                BrowseViewModel.TOP_LEVEL,
                covered.targetName,
                "and still offers only the level it is actually showing",
            )
        }

    // --- new item (4.7) ---

    @Test
    fun a_new_item_is_created_in_the_open_level_with_no_tags() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse(BrowseRoute(parentId = sh.s.boxB.id))
            settle(vm)
            val events = record(vm)
            sh.g.server.clearRequests()
            vm.toggleCreate()
            vm.setCreateName(" lamp ")
            vm.create()
            val st = settle(vm) { !it.creating }
            val post =
                sh.g.server.requests
                    .single { it.method == "POST" && it.path.endsWith("/items") }
            assertEquals(JsonPrimitive("lamp"), post.body!!.jsonObject["name"], "the name is trimmed")
            assertEquals(JsonPrimitive(sh.s.boxB.id), post.body!!.jsonObject["parent_id"])
            assertFalse("tags" in post.body!!.jsonObject, "a tagless create sends no tags key at all")
            val opened = assertIs<BrowseEvent.OpenItem>(events.single())
            // The level refetched (items.create invalidated children:<parentId>), so the new row is here to
            // compare the pushed id against.
            val created = st.rows.single { it.item.name == "lamp" }
            assertEquals(created.item.id, opened.id, "the app pushes the item it just created")
            assertEquals("", st.createName)
            assertFalse(st.busy)
        }

    @Test
    fun a_new_item_at_the_top_level_carries_a_null_parent() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse()
            settle(vm)
            sh.g.server.clearRequests()
            vm.toggleCreate()
            vm.setCreateName("lamp")
            vm.create()
            settle(vm) { !it.creating }
            val post =
                sh.g.server.requests
                    .single { it.method == "POST" && it.path.endsWith("/items") }
            assertFalse("parent_id" in post.body!!.jsonObject, "explicitNulls = false omits the root parent")
        }

    @Test
    fun a_blank_name_creates_nothing() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse()
            settle(vm)
            sh.g.server.clearRequests()
            vm.toggleCreate()
            vm.setCreateName("  ")
            assertFalse(vm.state.value.canCreate)
            vm.create()
            advanceUntilIdle()
            assertTrue(
                sh.g.server.requests
                    .none { it.method == "POST" },
            )
            assertTrue(vm.state.value.creating, "the panel stays open")
        }

    @Test
    fun a_failed_create_keeps_the_panel_and_its_text() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse()
            settle(vm)
            sh.g.server.fail("POST", "/inventories/${sh.inv}/items", 500, "internal")
            val events = record(vm)
            vm.toggleCreate()
            vm.setCreateName("lamp")
            vm.create()
            val st = settle(vm)
            assertTrue(st.creating, "the panel is still open")
            assertEquals("lamp", st.createName, "the typed name survives")
            assertIs<TaldroError.Server>(st.error)
            assertFalse(st.busy)
            assertTrue(events.isEmpty(), "nothing is pushed when nothing was created")
        }

    @Test
    fun a_create_while_searching_resets_the_search_so_the_same_term_searches_again() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse()
            settle(vm)
            vm.setQuery("zzz")
            advanceTimeBy(300)
            settle(vm) { it.searching }
            sh.g.server.clearRequests()
            vm.toggleCreate()
            vm.setCreateName("lamp")
            vm.create()
            val st = settle(vm) { !it.creating }
            assertEquals("", st.query, "setQuery(\"\") reset the state, the private query flow and the results")
            assertFalse(st.searching)
            // The identical term again: a state-only reset would be swallowed by the collector's distinctUntilChanged.
            sh.g.server.clearRequests()
            vm.setQuery("zzz")
            advanceTimeBy(300)
            settle(vm) { it.searching }
            assertTrue(
                sh.listings().any { it.query["q"] == "zzz" },
                "the same term searches again after a create",
            )
        }
}
