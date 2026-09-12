package com.taldro.app.index

import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class TagIndexTest {
    private class Fixture(
        val graph: TestGraph,
        val owner: FakeTaldroServer.FakeUser,
        val seeded: Seeded,
    ) {
        val inv get() = seeded.inventory.id
        val server get() = graph.server
        val index get() = graph.index
    }

    private suspend fun fixture(graph: TestGraph): Fixture {
        val owner = graph.server.addUser("owner@taldro.test")
        val seeded = graph.server.seedInventory(owner)
        graph.signedIn(owner, seeded.inventory.id)
        return Fixture(graph, owner, seeded)
    }

    private fun listingCalls(f: Fixture): List<FakeTaldroServer.Recorded> =
        f.server.requests.filter { it.method == "GET" && it.path == "/inventories/${f.inv}/items" }

    @Test
    fun a_rebuild_pages_through_the_listing_indexes_every_tag_and_warns_above_two_thousand() =
        runTest {
            val graph = TestGraph(scheduler = testScheduler, forceNoIndex = false)
            val owner = graph.server.addUser("owner@taldro.test")
            val inventory = graph.server.addInventory("Home", owner)
            repeat(2_500) { n -> graph.server.addItem(inventory.id, "item $n", tags = listOf("tag-$n")) }
            graph.signedIn(owner, inventory.id)

            val state = graph.index.state.value
            assertTrue(state is IndexState.Ready, "state was $state")
            assertEquals(2_500, state.itemCount)
            val listingPath = "/inventories/${inventory.id}/items"
            val listings = graph.server.requests.filter { it.method == "GET" && it.path == listingPath }
            assertEquals(3, listings.size, "1000 per page, so 2500 items are three pages")
            assertNull(listings[0].query["cursor"])
            assertEquals("1000", listings[0].query["limit"])
            assertNotNull(listings[1].query["cursor"], "the second page follows next_cursor")
            assertNotNull(listings[2].query["cursor"])
            assertEquals("item 0", graph.index.lookup("tag-0")?.name)
            assertEquals("item 2499", graph.index.lookup("tag-2499")?.name)
            assertNotNull(graph.index.warning.value, "a debug build warns above 2000 entries")
        }

    @Test
    fun below_the_warning_threshold_nothing_is_logged() =
        runTest {
            val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            assertNull(f.index.warning.value)
        }

    @Test
    fun past_the_cap_the_index_is_Partial_and_the_rest_take_the_network_path() =
        runTest {
            val graph = TestGraph(scheduler = testScheduler, forceNoIndex = false)
            val owner = graph.server.addUser("owner@taldro.test")
            val inventory = graph.server.addInventory("Home", owner)
            repeat(25) { n -> graph.server.addItem(inventory.id, "item $n", tags = listOf("tag-$n")) }
            graph.signedIn(owner, inventory.id)
            val small =
                TagIndex(
                    api = graph.graph.client,
                    active = graph.active,
                    dispatcher = graph.dispatcher,
                    debug = true,
                    clock = graph.clock,
                    maxItems = 10,
                )

            small.rebuild()

            val state = small.state.value
            assertTrue(state is IndexState.Partial, "state was $state")
            assertEquals(10, state.itemCount)
            assertNotNull(small.lookup("tag-0"))
            assertNull(small.lookup("tag-24"), "past the cap the tag misses and 5.4's network path answers")
            assertEquals(5_000, graph.index.maxItems, "the shipped cap is 5000 (5.5)")
        }

    @Test
    fun isDescendant_walks_parents_and_says_no_when_a_link_is_missing() =
        runTest {
            val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))

            assertTrue(f.index.isDescendant(f.seeded.itemInB.id, ofId = f.seeded.boxA.id), "in B, B in A")
            assertTrue(f.index.isDescendant(f.seeded.boxB.id, ofId = f.seeded.boxA.id))
            assertFalse(f.index.isDescendant(f.seeded.boxA.id, ofId = f.seeded.itemInB.id))
            assertFalse(
                f.index.isDescendant(f.seeded.boxA.id, ofId = f.seeded.boxA.id),
                "an item is not its own descendant",
            )
            assertFalse(f.index.isDescendant("i-unknown", ofId = f.seeded.boxA.id), "a missing link is advisory: false")
        }

    @Test
    fun apply_honours_updated_at_and_drops_the_tags_the_item_lost() =
        runTest {
            val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val boxA = f.seeded.boxA

            f.index.apply(boxA.copy(tags = listOf("e2e-box-a", "extra"), updatedAt = boxA.updatedAt + 1.seconds))
            assertEquals(boxA.id, f.index.lookup("extra")?.itemId)

            f.index.apply(
                boxA.copy(name = "stale", tags = listOf("stale-tag"), updatedAt = boxA.updatedAt - 1.seconds),
            )
            assertEquals("e2e box A", f.index.byId(boxA.id)?.name, "an older body is a no-op")
            assertNull(f.index.lookup("stale-tag"))

            f.index.apply(boxA.copy(tags = listOf("e2e-box-a"), updatedAt = boxA.updatedAt + 2.seconds))
            assertNull(f.index.lookup("extra"), "a tag removed on Item stops resolving immediately")
            assertEquals(boxA.id, f.index.lookup("e2e-box-a")?.itemId)
        }

    @Test
    fun remove_and_a_trashed_body_drop_the_entry_with_every_tag() =
        runTest {
            val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))

            f.index.remove(f.seeded.itemA.id)
            assertNull(f.index.lookup("e2e-item-a"))
            assertNull(f.index.byId(f.seeded.itemA.id))

            val trashedC =
                f.seeded.itemC.copy(
                    deletedAt = f.graph.clock.now(),
                    updatedAt = f.seeded.itemC.updatedAt + 1.seconds,
                )
            f.index.apply(trashedC)
            assertNull(f.index.lookup("e2e-item-c"), "the index holds live items only, as a rebuild would")
        }

    @Test
    fun writes_during_a_rebuild_are_replayed_onto_the_new_snapshot() =
        runTest {
            val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val gate = f.server.gate("GET", "/inventories/${f.inv}/items")
            val rebuild = async { f.index.rebuild() }

            gate.arrived.await()
            val boxA = f.seeded.boxA
            val tags = listOf("e2e-box-a", "landed-mid-rebuild")
            f.index.apply(boxA.copy(tags = tags, updatedAt = boxA.updatedAt + 5.seconds))
            gate.release.complete(Unit)
            rebuild.await()

            assertEquals(
                boxA.id,
                f.index.lookup("landed-mid-rebuild")?.itemId,
                "no write applied during a rebuild is lost",
            )
            assertEquals(boxA.id, f.index.lookup("e2e-box-a")?.itemId)
            assertTrue(f.index.state.value is IndexState.Ready)
        }

    @Test
    fun force_no_index_reports_Disabled_and_every_lookup_misses() =
        runTest {
            val graph = TestGraph(scheduler = testScheduler, forceNoIndex = true)
            val f = fixture(graph)

            assertEquals(IndexState.Disabled, f.index.state.value)
            assertNull(f.index.lookup("e2e-box-a"))
            assertNull(f.index.byId(f.seeded.boxA.id))
            assertTrue(listingCalls(f).isEmpty(), "a disabled index never lists")

            // A write-through from the miss path lands in the snapshot and still never answers a lookup.
            f.index.apply(f.seeded.boxA)
            assertNotNull(f.index.byId(f.seeded.boxA.id), "apply is not disabled; nothing has to know about the flag")
            assertNull(f.index.lookup("e2e-box-a"), "every scan of the session takes the miss path (5.5)")
        }

    @Test
    fun refresh_is_debounced_and_a_request_after_the_window_builds_again() =
        runTest {
            val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            f.server.clearRequests()

            val first = f.server.gate("GET", "/inventories/${f.inv}/items")
            f.index.refresh()
            first.arrived.await()
            first.release.complete(Unit)
            f.index.state.first { it is IndexState.Ready }

            f.index.refresh()
            advanceUntilIdle()
            assertEquals(1, listingCalls(f).size, "a second request inside 5 s is dropped without a call")

            f.graph.clock.advance(6.seconds)
            val second = f.server.gate("GET", "/inventories/${f.inv}/items")
            f.index.refresh()
            second.arrived.await()
            second.release.complete(Unit)
            f.index.state.first { it is IndexState.Ready }
            assertEquals(2, listingCalls(f).size)
        }

    @Test
    fun a_rebuild_that_404s_on_the_inventory_reports_it_gone_and_keeps_the_old_snapshot() =
        runTest {
            val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val gone = mutableListOf<String>()
            val collector =
                launch {
                    f.graph.active.gone
                        .toList(gone)
                }
            f.server.fail(
                method = "GET",
                pathPrefix = "/inventories/${f.inv}/items",
                status = 404,
                code = "not_found",
                details = buildJsonObject { put("resource", "inventory") },
                times = 1,
            )

            f.index.rebuild()

            assertEquals(listOf(f.inv), gone, "6.8 takes over; the index does not")
            assertEquals(
                f.seeded.boxA.id,
                f.index.lookup("e2e-box-a")?.itemId,
                "a failed rebuild keeps the old snapshot",
            )
            collector.cancel()
        }

    @Test
    fun a_rebuild_that_finishes_after_a_switch_never_republishes_the_inventory_it_paged() =
        runTest {
            val graph = TestGraph(scheduler = testScheduler, forceNoIndex = false)
            val owner = graph.server.addUser("owner@taldro.test")
            val home = graph.server.addInventory("Home", owner)
            val kettle = graph.server.addItem(home.id, "kettle", tags = listOf("tag-home"))
            val shed = graph.server.addInventory("Shed", owner)
            val spade = graph.server.addItem(shed.id, "spade", tags = listOf("tag-shed"))
            graph.signedIn(owner, home.id)
            val homePage = graph.server.gate("GET", "/inventories/${home.id}/items", exact = true)
            graph.index.refresh()
            homePage.arrived.await()

            val shedPage = graph.server.gate("GET", "/inventories/${shed.id}/items", exact = true)
            graph.session.selectInventory(shed.id)
            homePage.release.complete(Unit) // the build in flight answers, if the switch did not cancel it
            shedPage.arrived.await() // the switch's own rebuild holds the lock, so the older build is over

            assertNull(graph.index.lookup("tag-home"), "a scan never answers with an item of the inventory left")
            assertNull(graph.index.byId(kettle.id))

            shedPage.release.complete(Unit)
            graph.session.indexRebuild?.join()
            assertEquals(spade.id, graph.index.lookup("tag-shed")?.itemId, "the inventory on screen is indexed")
        }

    @Test
    fun a_rebuild_in_flight_when_the_index_is_cleared_is_dropped_not_republished() =
        runTest {
            val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val page = f.server.gate("GET", "/inventories/${f.inv}/items", exact = true)
            f.index.refresh()
            page.arrived.await()

            f.index.clear() // the wipe of 11.4; `active` still names the inventory, as it does in Session
            page.release.complete(Unit)
            advanceUntilIdle()

            assertNull(f.index.lookup("e2e-box-a"), "sign-out is final: the account's names never come back")
            assertNull(f.index.byId(f.seeded.boxA.id))
            assertEquals(IndexState.Empty, f.index.state.value)
        }

    @Test
    fun clear_empties_both_maps() =
        runTest {
            val f = fixture(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            f.index.clear()
            assertNull(f.index.lookup("e2e-box-a"))
            assertNull(f.index.byId(f.seeded.boxA.id))
            assertEquals(IndexState.Empty, f.index.state.value)
        }
}
