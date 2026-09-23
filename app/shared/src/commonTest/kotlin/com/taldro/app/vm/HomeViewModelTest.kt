package com.taldro.app.vm

import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.fake.serverBody
import com.taldro.app.platform.HomeLayout
import com.taldro.app.platform.HomePreference
import com.taldro.app.platform.HomeScope
import com.taldro.app.platform.HomeSort
import com.taldro.app.ui.components.LocateLine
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
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Home (redesign spec 3.1, 5). The screen that answers "everything I own" with zero taps, which the app could
 * not express at any tap count before.
 *
 * The seeded shelf is the e2e fixture: six live items, three of them at the top level (box A, item A, item D),
 * with item-in-B two levels down.
 */
@Suppress("LargeClass")
class HomeViewModelTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    private class Shelf(
        val g: TestGraph,
        val s: Seeded,
    ) {
        val inv: String get() = s.inventory.id

        fun home(): HomeViewModel =
            HomeViewModel(
                items = g.items,
                index = g.index,
                active = g.active,
                preferences = g.preferences,
                capabilities = g.graph.capabilities,
            )

        fun listings(): List<FakeTaldroServer.Recorded> =
            g.server.requests.filter { it.method == "GET" && it.path.endsWith("/items") }
    }

    /** The e2e shelf in memory, signed in as its owner, with the tag index built (Home reads it for paths). */
    private suspend fun TestScope.shelf(
        forceNoIndex: Boolean = false,
        homePreference: HomePreference = HomePreference.InMemory(),
        extra: FakeTaldroServer.(String) -> Unit = {},
    ): Shelf {
        val g = TestGraph(scheduler = testScheduler, forceNoIndex = forceNoIndex, homePreference = homePreference)
        val owner = g.server.addUser("owner@example.com")
        val seeded = g.server.seedInventory(owner, "Home")
        g.server.extra(seeded.inventory.id)
        g.signedIn(owner, seeded.inventory.id)
        g.server.clearRequests()
        return Shelf(g, seeded)
    }

    private suspend fun TestScope.settle(
        vm: HomeViewModel,
        until: (HomeUiState) -> Boolean = { true },
    ): HomeUiState {
        vm.state.first { !it.loading && !it.loadingMore && !it.busy && until(it) }
        runCurrent()
        return vm.state.value
    }

    private fun TestScope.record(vm: HomeViewModel): List<HomeEvent> {
        val events = mutableListOf<HomeEvent>()
        backgroundScope.launch { vm.events.collect { events += it } }
        runCurrent()
        return events
    }

    // --- scope: the listing nobody has ever seen ---

    /**
     * The whole point of the screen. `Everything` is `GET …/items` with `parent` OMITTED — the listing the
     * OpenAPI document describes as "omitted for every live item" and which the app has only ever used to build
     * its own tag index. Six live items come back flat, two levels of tree and all.
     */
    @Test
    fun everything_lists_every_live_item_flat_and_sends_no_parent_at_all() =
        runTest(dispatcher) {
            val shelf = shelf()
            val vm = shelf.home()
            val state = settle(vm) { it.rows.isNotEmpty() }

            assertEquals(HomeScope.EVERYTHING, state.scope, "the first launch ever is Everything")
            assertEquals(6, state.rows.size)
            assertTrue(state.rows.any { it.item.id == shelf.s.itemInB.id }, "an item two levels down is listed")
            assertNull(shelf.listings().first().query["parent"], "Everything omits parent entirely")
            assertNull(shelf.listings().first().query["q"])
        }

    /** `This level` is the top of the tree — `parent=root` on the wire, exactly as a level listing spells it. */
    @Test
    fun this_level_lists_the_top_level_only_and_sends_parent_root() =
        runTest(dispatcher) {
            val shelf = shelf()
            val vm = shelf.home()
            settle(vm) { it.rows.isNotEmpty() }
            shelf.g.server.clearRequests()

            vm.setScope(HomeScope.LEVEL)
            val state = settle(vm) { it.scope == HomeScope.LEVEL && it.rows.isNotEmpty() }

            assertEquals(3, state.rows.size, "box A, item A and item D")
            assertEquals("root", shelf.listings().first().query["parent"])
        }

    /**
     * A scope change is a different listing, not more of the same one: the rows of the scope being left are
     * dropped whole. Appending them would show every top-level item twice.
     */
    @Test
    fun switching_scope_discards_the_rows_of_the_scope_it_left() =
        runTest(dispatcher) {
            val shelf = shelf()
            val vm = shelf.home()
            settle(vm) { it.rows.size == 6 }

            vm.setScope(HomeScope.LEVEL)
            assertEquals(
                0,
                vm.state.value.rows.size,
                "the rows of the scope being left go at once, not when the new listing lands",
            )
            val state = settle(vm) { it.scope == HomeScope.LEVEL && !it.loading }

            assertEquals(3, state.rows.size, "3, not 9: the Everything page must not survive the switch")
        }

    // --- the locate line ---

    /**
     * §1(a): every row that could have come from anywhere carries a locate line. The chain is root first and
     * complete; the row is what ellipsises it from the left.
     */
    @Test
    fun a_row_two_levels_down_carries_its_whole_chain_root_first() =
        runTest(dispatcher) {
            val shelf = shelf()
            val vm = shelf.home()
            val state = settle(vm) { it.rows.size == 6 }

            val deep = state.rows.first { it.item.id == shelf.s.itemInB.id }
            assertEquals(LocateLine.Chain("e2e box A › e2e box B"), deep.locate)
        }

    @Test
    fun a_top_level_row_says_top_level_and_not_an_empty_chain() =
        runTest(dispatcher) {
            val shelf = shelf()
            val vm = shelf.home()
            val state = settle(vm) { it.rows.size == 6 }

            assertEquals(LocateLine.TopLevel, state.rows.first { it.item.id == shelf.s.itemA.id }.locate)
        }

    /** Under `force_no_index` the index answers for nobody, and the rows say nothing rather than guessing. */
    @Test
    fun with_the_index_switched_off_every_row_says_nothing_about_where_it_is() =
        runTest(dispatcher) {
            val shelf = shelf(forceNoIndex = true)
            val vm = shelf.home()
            val state = settle(vm) { it.rows.size == 6 }

            assertTrue(state.rows.all { it.locate == LocateLine.Unknown })
        }

    // --- search ---

    /** 250 ms, as Browse's field already debounces: a burst of typing is one request, not one per keystroke. */
    @Test
    fun the_search_field_debounces_before_it_asks_the_server() =
        runTest(dispatcher) {
            val shelf = shelf()
            val vm = shelf.home()
            settle(vm) { it.rows.size == 6 }
            shelf.g.server.clearRequests()

            vm.setQuery("b")
            vm.setQuery("bo")
            vm.setQuery("box")
            advanceTimeBy(HomeViewModel.SEARCH_DEBOUNCE_MS - 1)
            runCurrent()
            assertEquals(0, shelf.listings().size, "nothing goes out inside the debounce window")

            advanceUntilIdle()
            assertEquals(1, shelf.listings().size, "one search for the whole burst")
            assertEquals("box", shelf.listings().first().query["q"])
        }

    /**
     * The capability the server has always had and the client never used: `parent` AND `q` in one request. It
     * is what makes "search inside this level" a server-side filter rather than a client-side one.
     */
    @Test
    fun searching_inside_this_level_sends_parent_and_q_together() =
        runTest(dispatcher) {
            val shelf = shelf()
            val vm = shelf.home()
            settle(vm) { it.rows.size == 6 }
            vm.setScope(HomeScope.LEVEL)
            settle(vm) { it.scope == HomeScope.LEVEL && !it.loading }
            shelf.g.server.clearRequests()

            vm.setQuery("box")
            advanceUntilIdle()

            val search = shelf.listings().first()
            assertEquals("root", search.query["parent"])
            assertEquals("box", search.query["q"])
            assertEquals(1, vm.state.value.rows.size, "box B is inside box A, so only box A matches here")
        }

    /** Everything + a query is the whole inventory: `q` alone, no parent. */
    @Test
    fun searching_everything_drops_the_parent_and_finds_the_nested_match() =
        runTest(dispatcher) {
            val shelf = shelf()
            val vm = shelf.home()
            settle(vm) { it.rows.size == 6 }
            shelf.g.server.clearRequests()

            vm.setQuery("box")
            advanceUntilIdle()

            assertNull(shelf.listings().first().query["parent"])
            assertEquals(2, vm.state.value.rows.size, "box A and box B, at two different levels")
        }

    // --- paging ---

    /**
     * The dead-end footers die here. `ItemsPage.next_cursor` was threaded by step 2 and thrown away by every
     * caller; Home pages on it and ends with a count instead of "first 50 matches".
     */
    @Test
    fun the_list_pages_on_the_cursor_and_then_states_the_count_it_holds() =
        runTest(dispatcher) {
            val shelf =
                shelf(extra = { inv -> repeat(60) { n -> addItem(inv, "bulk ${n.toString().padStart(3, '0')}") } })
            val vm = shelf.home()
            val first = settle(vm) { it.rows.isNotEmpty() }

            assertEquals(HomeViewModel.PAGE_SIZE, first.rows.size)
            assertTrue(first.hasMore, "66 items do not fit in one page of 50")
            assertNull(first.terminator, "a partial list must not claim to be all of them")

            vm.loadMore()
            val second = settle(vm) { !it.hasMore }

            assertEquals(66, second.rows.size, "the second page appended rather than replaced")
            assertEquals("66 items. That's all of them.", second.terminator)
            assertEquals(
                HomeViewModel.PAGE_SIZE.toString(),
                shelf.listings().first().query["limit"],
                "the page size is what is asked for, not a ceiling the user is told about",
            )
        }

    /**
     * The generation guard (`builtFor == generation`), which `load` argues for in a comment and nothing pinned:
     * the review's mutation that made it always true survived all 23 tests, because in every one of them the
     * stale page happened to land FIRST and the reset that followed overwrote it anyway.
     *
     * Here the stale page lands LAST. A gate holds `Everything`'s second page open; the scope switch starts and
     * finishes a whole new listing behind it; only then does the old page answer. Unguarded it appends
     * yesterday's scope under today's cursor, and the two page against each other from then on.
     */
    @Test
    fun a_page_from_a_listing_the_user_has_left_is_dropped_even_when_it_answers_last() =
        runTest(dispatcher) {
            val shelf =
                shelf(extra = { inv -> repeat(60) { n -> addItem(inv, "bulk ${n.toString().padStart(3, '0')}") } })
            val vm = shelf.home()
            settle(vm) { it.rows.isNotEmpty() }

            val stale = shelf.g.server.gate("GET", "/inventories/${shelf.inv}/items", exact = true)
            vm.loadMore()
            stale.arrived.await()

            // A different listing entirely, started and finished while the page above is still in flight.
            vm.setScope(HomeScope.LEVEL)
            val level = settle(vm) { !it.loading && it.scope == HomeScope.LEVEL }
            val thisLevel = level.rows.map { it.item.id }

            stale.release.complete(Unit)
            runCurrent()
            val after = settle(vm)

            val ids = after.rows.map { it.item.id }
            assertEquals(thisLevel, ids, "the page of a listing left behind landed")
            assertEquals(
                ids.toSet().size,
                ids.size,
                "a duplicate id in a LazyColumn key is a crash, not a cosmetic bug",
            )
        }

    /**
     * The `loadingMore` re-entrancy guard (`if (!hasMore || loadingMore || loading) return`). The scroll
     * sentinel and the keyboard-reachable **Load more** are the same call, and the sentinel fires on every
     * frame it is visible: without the guard one flick appends the same page twice, under the same cursor, and
     * the duplicated ids crash the LazyColumn on its key.
     */
    @Test
    fun two_load_more_calls_while_a_page_is_in_flight_append_exactly_one_page() =
        runTest(dispatcher) {
            val shelf =
                shelf(extra = { inv -> repeat(60) { n -> addItem(inv, "bulk ${n.toString().padStart(3, '0')}") } })
            val vm = shelf.home()
            val first = settle(vm) { it.rows.isNotEmpty() }
            shelf.g.server.clearRequests()

            vm.loadMore()
            vm.loadMore()
            vm.loadMore()
            val after = settle(vm) { !it.loadingMore }

            val ids = after.rows.map { it.item.id }
            assertEquals(1, shelf.listings().size, "one page was asked for, not three")
            assertEquals(66, after.rows.size)
            assertEquals(
                ids.toSet().size,
                ids.size,
                "a duplicate id in a LazyColumn key is a crash, not a cosmetic bug",
            )
            assertTrue(after.rows.size > first.rows.size)
        }

    /** A short list is exhausted by its first page and says so at once. */
    @Test
    fun a_list_that_fits_in_one_page_ends_immediately() =
        runTest(dispatcher) {
            val vm = shelf().home()
            val state = settle(vm) { it.rows.isNotEmpty() }

            assertFalse(state.hasMore)
            assertEquals("6 items. That's all of them.", state.terminator)
        }

    // --- sort ---

    /** "As added" IS the server's `order by id` over UUIDv7. Home passes it through and re-sorts nothing. */
    @Test
    fun as_added_is_the_servers_own_order_and_prints_no_caveat() =
        runTest(dispatcher) {
            val shelf =
                shelf(extra = { inv -> repeat(60) { n -> addItem(inv, "bulk ${n.toString().padStart(3, '0')}") } })
            val vm = shelf.home()
            val state = settle(vm) { it.rows.isNotEmpty() }

            assertEquals(HomeSort.ADDED, state.sort)
            assertTrue(state.hasMore)
            assertNull(state.sortCaveat, "the server's own order over a partial set is not an apology")
            val firstRow = state.rows.first().item
            assertEquals(shelf.s.boxA.id, firstRow.id, "the first row is the first item created")
        }

    /**
     * A client-side sort over a partial set is the one place the screen owes the user a sentence, and it is
     * composed only then — not as a permanent apology line.
     */
    @Test
    fun a_client_side_sort_over_a_partial_list_reorders_it_and_says_how_much_it_saw() =
        runTest(dispatcher) {
            val shelf =
                shelf(extra = { inv -> repeat(60) { n -> addItem(inv, "bulk ${n.toString().padStart(3, '0')}") } })
            val vm = shelf.home()
            settle(vm) { it.rows.isNotEmpty() }

            vm.setSort(HomeSort.NAME)
            val state = settle(vm) { it.sort == HomeSort.NAME }

            val names = state.rows.map { it.item.name.lowercase() }
            assertEquals(names.sorted(), names, "Name A–Z actually reorders the loaded pages")
            assertEquals("Sorting applies to the 50 items loaded.", state.sortCaveat)
        }

    @Test
    fun a_client_side_sort_over_a_complete_list_owes_no_caveat() =
        runTest(dispatcher) {
            val vm = shelf().home()
            settle(vm) { it.rows.isNotEmpty() }

            vm.setSort(HomeSort.NAME)
            val state = settle(vm) { it.sort == HomeSort.NAME }

            assertFalse(state.hasMore)
            assertNull(state.sortCaveat, "nothing is missing, so there is nothing to caveat")
        }

    /**
     * #167: the chip opens a menu of five and every one of them is a choice the screen can be put into. The
     * cycle it replaces could only ever reach the next one.
     */
    @Test
    fun every_sort_the_menu_offers_reaches_the_state_and_the_store() =
        runTest(dispatcher) {
            val store = HomePreference.InMemory()
            val vm = shelf(homePreference = store).home()
            settle(vm) { it.rows.isNotEmpty() }
            assertEquals(HomeSort.ADDED, vm.state.value.sort, "the first launch ever")

            HomeSort.entries.forEach { sort ->
                vm.setSort(sort)
                assertEquals(sort, vm.state.value.sort, "${sort.wire} reaches the screen")
                assertEquals(sort, store.read().sort, "and the store, not just the flow")
            }
        }

    /** Choosing the sort that is already on does not rewrite the store or re-render for nothing. */
    @Test
    fun choosing_the_sort_that_is_already_on_changes_nothing() =
        runTest(dispatcher) {
            val vm = shelf().home()
            settle(vm) { it.rows.isNotEmpty() }
            vm.setSort(HomeSort.NUMBER)
            val before = settle(vm) { it.sort == HomeSort.NUMBER }

            vm.setSort(HomeSort.NUMBER)

            assertEquals(
                before.rows.map { it.item.id },
                vm.state.value.rows
                    .map { it.item.id },
            )
        }

    // --- the persisted view ---

    /**
     * 3.1: the scope, sort and rows/cards choices persist PER DEVICE. A person who set the screen up gets that
     * screen back; only the first launch ever is Everything / As added / rows.
     */
    @Test
    fun the_scope_sort_and_layout_choices_survive_a_new_view_model() =
        runTest(dispatcher) {
            val store = HomePreference.InMemory()
            val shelf = shelf(homePreference = store)
            val first = shelf.home()
            settle(first) { it.rows.isNotEmpty() }

            first.setScope(HomeScope.LEVEL)
            first.setSort(HomeSort.NAME)
            first.toggleLayout()
            settle(first) { it.scope == HomeScope.LEVEL }

            val second = shelf.home()
            assertEquals(HomeScope.LEVEL, second.state.value.scope)
            assertEquals(HomeSort.NAME, second.state.value.sort)
            assertEquals(HomeLayout.CARDS, second.state.value.layout)
            assertEquals(HomeScope.LEVEL, store.read().scope, "and it reached the store, not just the flow")
        }

    // --- the place bar ---

    /** 3.1: the role as a WORD and the item count, both fetched today, the role previously a raw enum. */
    @Test
    fun the_place_bar_names_the_inventory_the_role_and_the_count() =
        runTest(dispatcher) {
            val vm = shelf().home()
            val state = settle(vm) { it.inventoryName.isNotEmpty() }

            assertEquals("Home", state.inventoryName)
            assertEquals("Owner · 6 items", state.inventoryLine)
        }

    /**
     * A restore that could not reach the server, or the moment between a sign-in and a pick, leaves no inventory
     * active. Home must not report that as a failure: it asks for nothing and raises no error banner, and says so
     * in `hasInventory` rather than inviting the user to add a first thing to an inventory that does not exist.
     */
    @Test
    fun with_no_inventory_active_home_lists_nothing_and_raises_no_error() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler, forceNoIndex = false)
            val owner = g.server.addUser("owner@example.com")
            g.server.seedInventory(owner, "Home")
            g.session.signIn(g.graph.baseUrl.value.value, owner.token, g.server.userDto(owner))
            g.server.clearRequests()
            val vm =
                HomeViewModel(
                    items = g.items,
                    index = g.index,
                    active = g.active,
                    preferences = g.preferences,
                    capabilities = g.graph.capabilities,
                )
            advanceUntilIdle()

            val state = vm.state.value
            assertNull(g.active.current.value, "precondition: signed in, nothing picked")
            assertFalse(state.hasInventory)
            assertNull(state.error, "no inventory is not an error to print")
            assertTrue(state.rows.isEmpty())
            assertFalse(state.loading)
            assertTrue(g.server.requests.none { it.path.endsWith("/items") })
        }

    // --- new item ---

    /**
     * 3.10 line 24: Home › New item is one of the two places `create_item` is reachable. Home has no level of
     * its own, so it creates at the TOP LEVEL and pushes the item it made.
     */
    @Test
    fun new_item_creates_at_the_top_level_and_opens_what_it_made() =
        runTest(dispatcher) {
            val shelf = shelf()
            val vm = shelf.home()
            val events = record(vm)
            settle(vm) { it.rows.isNotEmpty() }
            shelf.g.server.clearRequests()

            vm.toggleCreate()
            vm.setCreateName("  a new thing  ")
            vm.create()
            settle(vm) { !it.creating }

            val requests = shelf.g.server.requests
            val post = requests.single { it.method == "POST" && it.path.endsWith("/items") }
            val body = checkNotNull(post.body).jsonObject
            assertTrue(
                body["parent_id"] == null || body["parent_id"] == JsonNull,
                "Home creates at the top level, so it sends no parent",
            )
            val opened = events.filterIsInstance<HomeEvent.OpenItem>().single()
            assertIs<HomeEvent.OpenItem>(opened)
            val reloaded = settle(vm) { it.rows.size == 7 }
            assertEquals(7, reloaded.rows.size, "and the list reloaded behind the push")
        }

    /**
     * Item 1's rule at Home's create panel, and the helper line the panel needs to be honest about it.
     *
     * Mutation: send `number = st.createNumber.trim()` without the `.ifBlank { null }` — an empty box becomes
     * `"number": ""` on the wire, the counter is overridden with nothing, and the owner's "every item added
     * gets a number" stops being true for every item created from Home.
     *
     * The helper NAMES the number rather than promising one ("Next: 000-042", not "Gets the next number
     * automatically"): one short line, because three of them under the narrow box pushed **Add** off the
     * `ThumbBar` at 200 % text, and a number the reader can compare against the labels already on the shelf.
     * Mutation: go back to the promise and this assertion reads it back.
     */
    @Test
    fun the_create_panel_sends_a_typed_number_and_leaves_an_empty_one_absent() =
        runTest(dispatcher) {
            val shelf = shelf { setNumbering(it, numbering = "auto", nextNumber = 42, reuseNumbers = false) }
            val vm = shelf.home()
            settle(vm) { it.rows.isNotEmpty() }
            shelf.g.server.clearRequests()

            vm.toggleCreate()
            assertEquals(
                "Next: 000-042",
                vm.state.value.createNumberHint,
                "the counter's own next value, rendered as the number the owner will read off the label",
            )
            vm.setCreateName("unnumbered")
            vm.create()
            settle(vm) { !it.creating }

            val absent =
                shelf.g.server.requests
                    .single { it.method == "POST" && it.path.endsWith("/items") }
                    .body!!
                    .jsonObject
            assertTrue("number" !in absent.keys, "an empty box leaves the field absent, so the counter decides")

            shelf.g.server.clearRequests()
            vm.toggleCreate()
            vm.setCreateName("labelled")
            vm.setCreateNumber("  SN-1178  ")
            assertNull(vm.state.value.createNumberHint, "nothing is promised about a box with a number in it")
            vm.create()
            settle(vm) { !it.creating }

            val typed =
                shelf.g.server.requests
                    .single { it.method == "POST" && it.path.endsWith("/items") }
                    .body!!
                    .jsonObject
            assertEquals("SN-1178", typed["number"]!!.jsonPrimitive.content, "trimmed, and sent")
        }

    /** Every write affordance is hidden for a viewer, and the guard is in the view model as well as the UI. */
    @Test
    fun a_viewer_is_offered_no_create_and_cannot_post_one_anyway() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler, forceNoIndex = false)
            val owner = g.server.addUser("owner@example.com")
            val viewer = g.server.addUser("viewer@example.com")
            val seeded = g.server.seedInventory(owner, "Home")
            g.server.addMember(seeded.inventory.id, viewer, "viewer")
            g.signedIn(viewer, seeded.inventory.id)
            g.server.clearRequests()
            val vm =
                HomeViewModel(
                    items = g.items,
                    index = g.index,
                    active = g.active,
                    preferences = g.preferences,
                    capabilities = g.graph.capabilities,
                )
            settle(vm) { it.rows.isNotEmpty() }

            assertFalse(vm.state.value.canShowCreate)
            vm.toggleCreate()
            vm.setCreateName("nope")
            vm.create()
            advanceUntilIdle()

            assertTrue(
                g.server.requests.none { it.method == "POST" && it.path.endsWith("/items") },
                "a viewer's create never reaches the wire",
            )
        }

    // --- refresh ---

    /**
     * Arriving is one listing. `active.current` is a StateFlow that emits on collection, and that emission is
     * the load; the explicit load, the debounce's first "" and the arrival's own `ON_RESUME` must not each add
     * a request of their own on the first screen after launch.
     */
    @Test
    fun arriving_on_home_sends_exactly_one_listing() =
        runTest(dispatcher) {
            val shelf = shelf()
            val vm = shelf.home()
            vm.onResume() // the arrival's own ON_RESUME
            settle(vm) { it.rows.size == 6 }
            advanceUntilIdle() // past the debounce window, where a stray first emission would land

            assertEquals(1, shelf.listings().size)
        }

    /** 4.5's rule, applied to Home: coming back from Item re-reads the listing, so an edit shows up. */
    @Test
    fun coming_back_to_the_screen_re_reads_the_listing() =
        runTest(dispatcher) {
            val shelf = shelf()
            val vm = shelf.home()
            vm.onResume() // arrival
            settle(vm) { it.rows.size == 6 }
            shelf.g.server.clearRequests()
            shelf.g.server.addItem(shelf.inv, "added while away")

            vm.onResume() // back from Item
            val state = settle(vm) { it.rows.size == 7 }

            assertEquals(7, state.rows.size)
            assertEquals(1, shelf.listings().size)
        }

    /**
     * Coming back from an item must not cost the user their place in a long list. The refresh asks for as many
     * items as were loaded, in one request, and the rows stay on screen while it is out.
     */
    @Test
    fun a_refresh_keeps_every_page_the_user_had_scrolled_through_and_never_blanks_the_list() =
        runTest(dispatcher) {
            val shelf =
                shelf(extra = { inv -> repeat(60) { n -> addItem(inv, "bulk ${n.toString().padStart(3, '0')}") } })
            val vm = shelf.home()
            vm.onResume() // arrival
            settle(vm) { it.rows.isNotEmpty() }
            vm.loadMore()
            settle(vm) { it.rows.size == 66 }
            shelf.g.server.clearRequests()

            vm.onResume() // back from Item
            assertEquals(66, vm.state.value.rows.size, "the rows stay up while the refresh is out")
            val state = settle(vm) { !it.loading }

            assertEquals(66, state.rows.size, "a refresh must not fall back to the first page")
            assertEquals("66", shelf.listings().single().query["limit"])
        }

    /**
     * Home draws the way in to the chat only where the server has one. `canAsk` is the single flag both the
     * control and the destination read, so there is one guard and not two that can disagree.
     * Mutation: hard-code `canAsk = true` in the capability collector -> the first assertion fails.
     */
    @Test
    fun the_way_in_to_asking_is_drawn_only_where_the_server_has_it() =
        runTest {
            val off = homeRigWithServer(ask = false)
            advanceUntilIdle()
            assertFalse(off.second.state.value.canAsk)
            off.first.g.close()
            val on = homeRigWithServer(ask = true)
            advanceUntilIdle()
            assertTrue(on.second.state.value.canAsk)
            on.first.g.close()
        }

    /** A shelf whose `GET /server` says whether this instance has ask, already asked for. */
    private suspend fun TestScope.homeRigWithServer(ask: Boolean): Pair<Shelf, HomeViewModel> {
        val shelf = shelf(forceNoIndex = true) { respond("GET", "/server", 200, serverBody(ask = ask)) }
        val vm = shelf.home()
        shelf.g.graph.capabilities
            .refresh(force = true)
        return shelf to vm
    }
}
