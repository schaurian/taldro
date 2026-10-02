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
            assertTrue(st.rows.single { it.item.id == sh.s.boxA.id }.hasChildren)
            assertFalse(st.rows.single { it.item.id == sh.s.itemA.id }.hasChildren)
            assertFalse(st.morePages)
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
            // Step 6: the top level is a Place too, and a Place searches its own level by default, so the root's
            // `parent=root` travels with the term. Before, Browse search was everywhere-only and sent no parent.
            assertEquals("root", searches.single().query["parent"])
        }

    /**
     * Redesign spec 3.9: `SEARCH_LIMIT` stays 50 per PAGE but is no longer a CEILING. The dead-end "First 50
     * matches" footer becomes a real second request for the cursor the first answer carried, and an honest
     * terminator once the listing is exhausted.
     */
    @Test
    fun search_pages_past_fifty_on_the_cursor_and_then_says_it_is_all_of_them() =
        runTest(dispatcher) {
            val sh = shelf()
            repeat(60) { sh.g.server.addItem(sh.inv, "many $it") }
            val vm = sh.browse()
            vm.setScope(BrowseScope.Everywhere)
            vm.setQuery("many")
            // While a query is set the rows are the search results only, so they are empty until the search lands.
            val first = settle(vm) { it.rows.isNotEmpty() }
            assertEquals(50, first.rows.size)
            assertTrue(first.morePages, "the first page carried a cursor")
            assertNull(first.terminator, "a listing with a page still out terminates nothing")

            val firstSearch = sh.listings().single { it.query.containsKey("q") }
            assertNull(firstSearch.query["cursor"], "the FIRST page is fetched without one")

            vm.loadMore()
            val all = settle(vm) { it.rows.size > 50 }
            assertEquals(60, all.rows.size, "the second page is appended, not swapped in")
            assertFalse(all.morePages)
            assertEquals("60 matches. That's all of them.", all.terminator)
            val searches = sh.listings().filter { it.query.containsKey("q") }
            assertEquals(2, searches.size)
            assertEquals(1, searches.count { it.query["cursor"] != null }, "exactly one page followed a cursor")

            vm.setQuery("")
            advanceUntilIdle()
            assertEquals(63, vm.state.value.rows.size, "clearing the query shows the level again")
            assertFalse(vm.state.value.morePages)
        }

    /** The sentinel fires on every relayout; one page in flight must not become a dozen identical requests. */
    @Test
    fun a_second_load_more_while_the_first_is_in_flight_sends_nothing() =
        runTest(dispatcher) {
            val sh = shelf()
            repeat(60) { sh.g.server.addItem(sh.inv, "many $it") }
            val vm = sh.browse()
            vm.setScope(BrowseScope.Everywhere)
            vm.setQuery("many")
            settle(vm) { it.rows.isNotEmpty() }
            sh.g.server.clearRequests()
            val gate = sh.g.server.gate("GET", "/inventories/${sh.inv}/items")
            vm.loadMore()
            gate.arrived.await()
            runCurrent()
            vm.loadMore()
            vm.loadMore()
            runCurrent()
            gate.release.complete(Unit)
            settle(vm) { it.rows.size > 50 }
            assertEquals(1, sh.listings().size, "three calls, one request: ${sh.calls()}")
        }

    /**
     * The request the client had never made. `api/src/items/handlers.rs` composes its two predicates, so
     * `parent` AND `q` in one call is "search inside THIS box" — before this the field searched the whole
     * inventory from inside a level and showed hits that were not in it.
     *
     * The mutation this kills: send `search(q)` instead of `searchIn(parentId, q)` and the `parent` assertion
     * below fails outright.
     */
    @Test
    fun a_search_inside_a_place_sends_parent_and_q_in_one_request() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse(BrowseRoute(parentId = sh.s.boxA.id))
            settle(vm) { it.crumbs.isNotEmpty() }
            assertEquals(BrowseScope.ThisLevel, vm.state.value.scope, "a Place defaults to This level")
            sh.g.server.clearRequests()
            vm.setQuery("e2e")
            advanceTimeBy(BrowseViewModel.SEARCH_DEBOUNCE_MS + 50)
            settle(vm)
            val search = sh.listings().single { it.query.containsKey("q") }
            assertEquals("e2e", search.query["q"])
            assertEquals(sh.s.boxA.id, search.query["parent"], "the level is sent with the term")
            assertEquals("50", search.query["limit"])
        }

    /**
     * **Search everywhere** drops the parent, and re-runs AT ONCE rather than waiting out the 250 ms debounce:
     * the term is already typed and the user is answering a question about it.
     *
     * The mutation this kills: have `setScope` only store the scope and leave the re-run to the debounce — the
     * second listing never arrives inside `settle` and the `parent`-free assertion fails.
     */
    @Test
    fun search_everywhere_drops_the_parent_and_re_runs_without_waiting_for_the_debounce() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse(BrowseRoute(parentId = sh.s.boxA.id))
            settle(vm) { it.crumbs.isNotEmpty() }
            vm.setQuery("e2e")
            advanceTimeBy(BrowseViewModel.SEARCH_DEBOUNCE_MS + 50)
            settle(vm)
            sh.g.server.clearRequests()
            vm.setScope(BrowseScope.Everywhere)
            runCurrent()
            settle(vm)
            val search = sh.listings().single { it.query.containsKey("q") }
            assertFalse(search.query.containsKey("parent"), "the parent is dropped: ${search.query}")
            assertNull(vm.state.value.scopeCaveat, "a typed query under Everything needs no caveat")
            assertTrue(
                vm.state.value.rows
                    .map { it.item.id }
                    .contains(sh.s.itemA.id),
                "a hit outside the level is now reachable",
            )
        }

    /**
     * The identity row is what lets every card below it drop its locate line, so the count it carries has to be
     * true: things and boxes, over what is LOADED, and "so far" while a page is still out.
     *
     * The mutation this kills: count every row as a box (`hasChildren = true`) and the "1 of them is a box"
     * assertion fails; drop the "so far" and the paged assertion fails.
     */
    @Test
    fun the_identity_row_counts_the_things_and_the_boxes_of_the_level() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse()
            val st = settle(vm)
            // The seeded root holds box A (which has children) and two leaves.
            assertEquals(3, st.rows.size)
            assertEquals(1, st.boxCount)
            assertEquals("3 things · 1 of them is a box", st.contentsLine)
            assertEquals("Home", st.levelName, "at the root the identity row is the inventory")

            val inside = sh.browse(BrowseRoute(parentId = sh.s.boxA.id))
            val level = settle(inside) { it.crumbs.isNotEmpty() }
            assertEquals("e2e box A", level.levelName)
            assertEquals(sh.s.boxA.id, level.levelItem?.id, "the place's own item, for its photo")
        }

    /**
     * **Everything** with nothing typed still shows the level, so the screen says so in words.
     *
     * The mutation this kills: return null from `scopeCaveat` unconditionally and the first assertion fails.
     */
    @Test
    fun everything_with_a_blank_query_says_it_only_steers_the_search() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse(BrowseRoute(parentId = sh.s.boxA.id))
            settle(vm) { it.crumbs.isNotEmpty() }
            assertNull(vm.state.value.scopeCaveat, "This level is the default and needs no caveat")
            vm.setScope(BrowseScope.Everywhere)
            val st = settle(vm)
            assertEquals("Type to search the whole inventory.", st.scopeCaveat)
            assertEquals(
                setOf(sh.s.boxB.id, sh.s.itemC.id),
                st.rows.map { it.item.id }.toSet(),
                "the list is still the level",
            )
        }

    /**
     * A count that is still paging says so, rather than claiming a total it cannot know.
     *
     * Read off a constructed state rather than driven through the fake. This branch belongs to a LEVEL with a
     * page still out, and a level pages at `LEVEL_LIMIT` = 1000, not at the search's 50 — seeding a thousand
     * items to reach one string is a minute of fixture for nothing. A search cannot reach the line at all any
     * more (see [the_identity_row_is_silent_while_a_search_is_running]), which is why the old version of this
     * case — which typed a query — stopped meaning what its name says.
     */
    @Test
    fun a_level_with_a_page_still_out_counts_so_far() =
        runTest(dispatcher) {
            val sh = shelf()
            val box = BrowseRow(item = sh.s.boxA, hasChildren = true, disabled = false, selected = false)
            val leaf = BrowseRow(item = sh.s.itemA, hasChildren = false, disabled = false, selected = false)
            val loaded = List(3) { box } + List(47) { leaf }
            assertEquals(
                "50 things so far · 3 of them are boxes",
                BrowseUiState(rows = loaded, morePages = true).contentsLine,
            )
            assertEquals(
                "50 things · 3 of them are boxes",
                BrowseUiState(rows = loaded, morePages = false).contentsLine,
                "and it drops the hedge once the last page is in",
            )
        }

    /**
     * The identity row names WHERE YOU ARE. `rows` becomes the result set while a query is typed, so counting it
     * there made the header say "1 thing" over a place holding three — a plain falsehood about the place, and a
     * duplicate of the terminator, which reports matches in its own words.
     */
    @Test
    fun the_identity_row_is_silent_while_a_search_is_running() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse()
            val before = settle(vm)
            assertEquals("3 things · 1 of them is a box", before.contentsLine)

            vm.setQuery("box A")
            val searching = settle(vm) { it.searching && it.rows.size == 1 }
            assertNull(searching.contentsLine, "the place did not shrink to one thing because you typed")
            assertEquals("1 match. That's all of them.", searching.terminator)
        }

    /**
     * The debounce window, which the screen used to fill with an answer it did not have. `setQuery` renders at
     * once and the request leaves 250 ms later, so for those 250 ms `rows` was the empty result set and the
     * footer composed **No matches** under a level the user could still see a moment earlier — on the FIRST
     * character typed, every time.
     *
     * MUTATION: drop `searchPending` from `loading` in `render()` and the first assertion fails; render `results`
     * instead of `results ?: level` and the second does.
     */
    @Test
    fun the_first_keystroke_keeps_the_level_on_screen_until_the_search_lands() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse()
            assertEquals(3, settle(vm).rows.size)

            vm.setQuery("b")
            runCurrent()

            val typing = vm.state.value
            assertTrue(typing.loading, "a listing that has not answered yet is loading, so nothing calls it empty")
            assertEquals(3, typing.rows.size, "the level stays on screen until the matches replace it")

            val landed = settle(vm)
            assertEquals(setOf(sh.s.boxA.id), landed.rows.map { it.item.id }.toSet())
            assertFalse(landed.loading)
        }

    /**
     * The race the review found. `collectLatest` on the debounce cancels one search when the next KEYSTROKE
     * arrives, and that is the only thing it cancels: [BrowseViewModel.setScope] launches its own search
     * outside that collector, so a slow level search and the **Search everywhere** that replaced it were both
     * in flight, and whichever landed last won. The generation guard drops the loser.
     *
     * MUTATION: delete the `if (gen != generation) return` in `search` and this fails with the level's answer
     * (no rows) showing under the Everywhere chip.
     */
    @Test
    fun a_slow_level_search_does_not_overwrite_the_everywhere_results_it_lost_the_race_to() =
        runTest(dispatcher) {
            val sh = shelf()
            // Lives at the root, so it is invisible to a search scoped to box A and found by one that is not.
            sh.g.server.addItem(sh.inv, "target far away")
            val vm = sh.browse(BrowseRoute(parentId = sh.s.boxA.id))
            settle(vm) { it.crumbs.isNotEmpty() }

            val slow = sh.g.server.gate("GET", "/inventories/${sh.inv}/items")
            vm.setQuery("target")
            slow.arrived.await()
            runCurrent()

            // The level search is out. Switch scope; its request is not gated and lands first.
            vm.setScope(BrowseScope.Everywhere)
            settle(vm) { it.rows.isNotEmpty() }
            // Now let the loser answer.
            slow.release.complete(Unit)
            advanceUntilIdle()

            // And then RE-RENDER. The loser's `finally` is generation-guarded too, so a stale write to
            // `results` leaves the state object untouched until the next render — latent, not absent. Any
            // later interaction pays for it, so the assertion has to look after one rather than at the
            // moment of the write; cycling the sort is the cheapest render this screen has.
            vm.cycleSort()
            advanceUntilIdle()

            val st = vm.state.value
            assertEquals(BrowseScope.Everywhere, st.scope)
            assertEquals(
                listOf("target far away"),
                st.rows.map { it.item.name },
                "the level search answered last and overwrote the Everywhere results",
            )
        }

    /**
     * M4: a page belongs to the listing that asked for it. **Load more** on a level-scoped search followed by
     * **Search everywhere** appended the first listing's page two to the second listing's page one.
     *
     * MUTATION: delete the `if (gen != generation)` guard in `loadMore` and the row count comes back 60.
     */
    @Test
    fun load_more_does_not_append_its_page_to_the_listing_that_replaced_it() =
        runTest(dispatcher) {
            val sh = shelf()
            repeat(60) { sh.g.server.addItem(sh.inv, "many $it", parentId = sh.s.boxA.id) }
            val vm = sh.browse(BrowseRoute(parentId = sh.s.boxA.id))
            settle(vm) { it.crumbs.isNotEmpty() }
            vm.setQuery("many")
            val page1 = settle(vm) { it.rows.isNotEmpty() }
            assertEquals(50, page1.rows.size)
            assertTrue(page1.morePages)

            val slow = sh.g.server.gate("GET", "/inventories/${sh.inv}/items")
            vm.loadMore()
            slow.arrived.await()
            runCurrent()

            // The new listing must land BEFORE the page the old one asked for, or there is nothing for the
            // stale page to corrupt: appended to a null listing it is simply ten rows that the new answer then
            // replaces, and the bug hides. `settle` returns on `!loading`, which the gated page does not hold.
            vm.setScope(BrowseScope.Everywhere)
            val fresh = settle(vm) { it.rows.size == 50 }
            assertEquals(BrowseScope.Everywhere, fresh.scope)

            slow.release.complete(Unit)
            advanceUntilIdle()

            val st = vm.state.value
            assertEquals(50, st.rows.size, "the page the level search paged for was appended to the new listing")
        }

    /** An empty level: the `EmptyState` panel says it, so the header does not say "0 things" above it. */
    @Test
    fun the_identity_row_is_silent_on_an_empty_level() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse(BrowseRoute(parentId = sh.s.itemC.id))
            val st = settle(vm) { it.crumbs.isNotEmpty() }
            assertTrue(st.rows.isEmpty())
            assertNull(st.contentsLine)
        }

    /** One thing is "it", never "them": the plural branch used to read "1 thing · 1 of them is a box". */
    @Test
    fun a_level_holding_one_thing_says_it_rather_than_them() =
        runTest(dispatcher) {
            val sh = shelf()
            // box B holds exactly one leaf.
            val leafLevel = sh.browse(BrowseRoute(parentId = sh.s.boxB.id))
            assertEquals("1 thing · it is not a box", settle(leafLevel) { it.rows.size == 1 }.contentsLine)

            // And one level holding exactly one BOX, which is the case that read worst.
            val onlyBox = sh.g.server.addItem(sh.inv, "only a box", parentId = sh.s.itemD.id)
            sh.g.server.addItem(sh.inv, "inside the only box", parentId = onlyBox.id)
            val boxLevel = sh.browse(BrowseRoute(parentId = sh.s.itemD.id))
            assertEquals("1 thing · it is a box", settle(boxLevel) { it.rows.size == 1 }.contentsLine)
        }

    /**
     * Sorting is client-side over the loaded pages, and the caveat that says so is composed ONLY while a page
     * is actually out — it is not a permanent apology line (3.1).
     *
     * The mutation this kills: make `sortCaveat` unconditional on `morePages` and the exhausted-listing
     * assertion fails; make `sorted` a no-op for `NameAZ` and the order assertion fails.
     */
    @Test
    fun sort_reorders_the_loaded_pages_and_the_caveat_is_composed_only_while_one_is_out() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse()
            val asAdded = settle(vm)
            assertEquals(BrowseSort.AsAdded, asAdded.sort, "the server's own order is the default")
            assertNull(asAdded.sortCaveat, "an exhausted listing has nothing to apologise for")

            vm.cycleSort()
            val byName = vm.state.value
            assertEquals(BrowseSort.NameAZ, byName.sort)
            assertEquals(
                byName.rows.map { it.item.name.lowercase() }.sorted(),
                byName.rows.map { it.item.name.lowercase() },
            )
            assertNull(byName.sortCaveat, "still exhausted, still no caveat")

            // Now with a page genuinely out.
            repeat(60) { sh.g.server.addItem(sh.inv, "many $it") }
            val paged = sh.browse()
            paged.setScope(BrowseScope.Everywhere)
            paged.setQuery("many")
            settle(paged) { it.rows.isNotEmpty() }
            paged.cycleSort()
            assertEquals("Sorting applies to the 50 items loaded.", paged.state.value.sortCaveat)
        }

    /**
     * Parity #7: Browse offers the web's **Number** and **Quantity** after the first three, decided by Home's
     * comparators. MUTATION (MS2): `BrowseSort.Quantity -> items` (the server's order) -> the quantities read
     * 1, 5, 3 and this fails; `BrowseSort.Number -> items` likewise for the numbers.
     */
    @Test
    fun the_level_sorts_by_number_and_by_quantity() =
        runTest(dispatcher) {
            val sh = shelf()
            sh.g.server.addItem(sh.inv, "qty one", quantity = 1, number = "10")
            sh.g.server.addItem(sh.inv, "qty five", quantity = 5, number = "9")
            sh.g.server.addItem(sh.inv, "qty three", quantity = 3)
            val vm = sh.browse()
            vm.setScope(BrowseScope.Everywhere)
            vm.setQuery("qty")
            settle(vm) { it.rows.size == 3 }
            repeat(3) { vm.cycleSort() }
            assertEquals(BrowseSort.Number, vm.state.value.sort)
            assertEquals(
                listOf("qty five", "qty one", "qty three"),
                vm.state.value.rows
                    .map { it.item.name },
            )
            vm.cycleSort()
            assertEquals(BrowseSort.Quantity, vm.state.value.sort)
            assertEquals(
                listOf(5, 3, 1),
                vm.state.value.rows
                    .map { it.item.quantity },
            )
        }

    /**
     * **Scan things into this** — the strongest workflow in the app, reachable before this only from a text
     * button near the bottom of `Item`'s scroll. The session is started for the OPEN LEVEL, and then the entry
     * pops to `ScanRoute`, in that order: `ScanMachine` reads `host == ScanHost.Scan` as "the Stow panel is
     * composed", and the panel lives inside that route.
     *
     * The mutation this kills: emit `PopToScan` without the `StowIntoItem` input (the session never starts), or
     * pass the wrong id (the box the panel names is not the one the user was standing in).
     */
    @Test
    fun scan_things_into_this_starts_a_session_for_the_open_level_and_pops_to_scan() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse(BrowseRoute(parentId = sh.s.boxB.id))
            settle(vm) { it.crumbs.isNotEmpty() }
            val events = record(vm)
            vm.stowIntoLevel()
            runCurrent()
            val pipeline = sh.g.pipeline
            val stowing = pipeline.state.value
            assertIs<ScanState.Stowing>(stowing)
            assertEquals(sh.s.boxB.id, stowing.box.id)
            assertEquals("e2e box B", stowing.box.name)
            assertEquals(listOf(sh.s.boxA.id), stowing.box.path.map { it.id }, "the box's ancestors, not itself")
            assertEquals(listOf(BrowseEvent.PopToScan), events)
        }

    /** At the top level there is no box to stow into, so the control is not composed and the call is inert. */
    @Test
    fun scan_things_into_this_does_nothing_at_the_top_level() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse()
            settle(vm)
            val events = record(vm)
            vm.stowIntoLevel()
            runCurrent()
            assertTrue(events.isEmpty())
            val pipeline = sh.g.pipeline
            assertIs<ScanState.Idle>(pipeline.state.value)
        }

    /** Cards inside a Place (owner's decision on 9.4), rows inside a picker: a picker is a list you choose from. */
    @Test
    fun a_place_defaults_to_cards_and_a_picker_to_rows() =
        runTest(dispatcher) {
            val sh = shelf()
            val place = sh.browse()
            val picker = sh.browse(BrowseRoute(pickMoveOf = sh.s.itemD.id))
            assertEquals(BrowseView.Cards, place.state.value.view)
            assertEquals(BrowseView.Rows, picker.state.value.view)
            val vm = sh.browse()
            vm.toggleView()
            assertEquals(BrowseView.Rows, vm.state.value.view)
            vm.toggleView()
            assertEquals(BrowseView.Cards, vm.state.value.view)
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

    // --- roles ---

    @Test
    fun a_viewer_gets_no_create_control() =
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

    /**
     * Spec "Printing": the label pick. The one MULTIPLE pick in the app, so it keeps its own set instead of
     * `PickSelection`, and its primary is inert until something is on the sheet.
     */
    @Test
    fun a_label_pick_collects_ids_and_toggles_them_off_again() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse(BrowseRoute(pickLabels = true))
            settle(vm)
            assertEquals(PickMode.Labels, vm.state.value.pickMode)
            assertFalse(vm.state.value.canPickHere, "an empty sheet is not printable")

            vm.toggleLabelPick(sh.s.itemA.id)
            vm.toggleLabelPick(sh.s.boxA.id)
            assertEquals(listOf(sh.s.itemA.id, sh.s.boxA.id), vm.state.value.labelPicks)
            assertTrue(vm.state.value.canPickHere)
            assertTrue(
                vm.state.value.rows
                    .filter { it.selected }
                    .map { it.item.id }
                    .containsAll(listOf(sh.s.itemA.id, sh.s.boxA.id)),
                "a picked row is drawn as picked",
            )

            vm.toggleLabelPick(sh.s.itemA.id)
            assertEquals(listOf(sh.s.boxA.id), vm.state.value.labelPicks, "a second tap takes it back off")

            val events = record(vm)
            vm.pickHere()
            runCurrent()
            assertEquals(
                listOf(BrowseEvent.PrintLabels(listOf(sh.s.boxA.id))),
                events,
                "the pick ends by opening the sheet, and writes nothing",
            )
        }

    /**
     * A label pick is a picker, so `Navigator.popPickers` has to recognise it. Mutation: leave `isPicker()`
     * unchanged in `Navigator` and `NavigatorTest`'s pick-cleanup case fails; here, the route a deeper level
     * pushes would lose the flag and the level below would stop being part of the same pick.
     */
    @Test
    fun entering_a_level_during_a_label_pick_keeps_the_pick() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse(BrowseRoute(pickLabels = true))
            settle(vm)
            val events = record(vm)
            vm.enter(sh.s.boxA.id)
            runCurrent()
            assertEquals(
                listOf(BrowseEvent.EnterLevel(BrowseRoute(parentId = sh.s.boxA.id, pickLabels = true))),
                events,
            )
        }

    @Test
    fun print_labels_re_opens_this_level_as_a_label_pick() =
        runTest(dispatcher) {
            val sh = shelf()
            val vm = sh.browse(BrowseRoute(parentId = sh.s.boxA.id))
            settle(vm)
            val events = record(vm)
            vm.startLabelPick()
            runCurrent()
            assertEquals(
                listOf(BrowseEvent.EnterLevel(BrowseRoute(parentId = sh.s.boxA.id, pickLabels = true))),
                events,
            )
        }
}
