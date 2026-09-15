package com.taldro.app.repo

import com.taldro.app.api.generated.models.CreateItem
import com.taldro.app.api.generated.models.ItemsPage
import com.taldro.app.api.generated.models.UpdateItem
import com.taldro.app.cache.ListKeys
import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ItemRepositoryTest {
    private class Fixture(
        val graph: TestGraph,
        val owner: FakeTaldroServer.FakeUser,
        val seeded: Seeded,
    ) {
        val inv get() = seeded.inventory.id
        val server get() = graph.server
        val items get() = graph.items

        /** Recorded (method, path after `/inventories/{inv}`), in order. */
        fun trace(): List<Pair<String, String>> =
            server.requests.map { it.method to it.path.substringAfter("/inventories/$inv") }
    }

    private suspend fun fixtureOf(graph: TestGraph): Fixture {
        val owner = graph.server.addUser("owner@taldro.test")
        val seeded = graph.server.seedInventory(owner)
        graph.signedIn(owner, seeded.inventory.id)
        graph.server.clearRequests()
        return Fixture(graph, owner, seeded)
    }

    @Test
    fun get_returns_the_path_and_applies_the_item_to_the_cache_and_the_index() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))

            val result = f.items.get(f.seeded.itemInB.id)

            val detail = (result as ApiResult.Ok).value
            assertEquals(
                listOf(f.seeded.boxA.id, f.seeded.boxB.id),
                detail.path.map { it.id },
                "root first, parent last",
            )
            assertEquals(
                "e2e in B",
                f.graph.cache
                    .get(f.seeded.itemInB.id)
                    ?.name,
            )
            assertEquals(
                f.seeded.itemInB.id,
                f.graph.index
                    .lookup("e2e-item-in-b")
                    ?.itemId,
            )
        }

    @Test
    fun get_on_a_trashed_item_is_a_404_naming_the_item() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val stillThere = f.server.item(f.inv, f.seeded.trashed.id)
            assertTrue(stillThere?.deletedAt != null, "the model still holds it, trashed")

            val result = f.items.get(f.seeded.trashed.id)

            val error = (result as ApiResult.Err).error as TaldroError.NotFound
            assertEquals("item", error.resource, "GET …/items/{id} is live-only; only the lookups include trashed")
            assertNull(f.graph.cache.get(f.seeded.trashed.id))
        }

    @Test
    fun children_stores_one_page_under_the_children_key() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))

            f.items.children(f.seeded.boxA.id)
            f.items.children(null)
            advanceUntilIdle() // ListCache stores on stateDispatcher, which the test scheduler runs

            assertEquals(
                setOf(f.seeded.boxB.id, f.seeded.itemC.id),
                f.graph.lists
                    .peek<ItemsPage>(ListKeys.children(f.seeded.boxA.id))
                    ?.value
                    ?.items
                    ?.map { it.id }
                    ?.toSet(),
            )
            assertEquals(
                setOf(f.seeded.boxA.id, f.seeded.itemA.id, f.seeded.itemD.id),
                f.graph.lists
                    .peek<ItemsPage>(ListKeys.children(null))
                    ?.value
                    ?.items
                    ?.map { it.id }
                    ?.toSet(),
                "children:root is the top level",
            )
            assertEquals(listOf("1000", "1000"), f.server.requests.map { it.query["limit"] })
            assertEquals(listOf(f.seeded.boxA.id, "root"), f.server.requests.map { it.query["parent"] })
        }

    @Test
    fun children_pages_through_a_level_with_the_cursor_and_stores_only_the_first_page() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val root = listOf(f.seeded.boxA.id, f.seeded.itemA.id, f.seeded.itemD.id) // id order = the server's

            val first = (f.items.children(null, limit = 2) as ApiResult.Ok).value
            assertEquals(root.take(2), first.items.map { it.id })
            val cursor = assertNotNull(first.nextCursor, "two of three: the page says there is more")

            val second = (f.items.children(null, limit = 2, cursor = cursor) as ApiResult.Ok).value
            advanceUntilIdle()
            assertEquals(root.drop(2), second.items.map { it.id }, "the cursor was sent, so the rest came back")
            assertNull(second.nextCursor, "and the level is exhausted")
            assertEquals(listOf(null, cursor), f.server.requests.map { it.query["cursor"] })
            assertEquals(
                root.take(2),
                f.graph.lists
                    .peek<ItemsPage>(ListKeys.children(null))
                    ?.value
                    ?.items
                    ?.map { it.id },
                "the cache keeps the FIRST page: a later page must never replace it",
            )
        }

    @Test
    fun search_pages_with_the_cursor_and_search_in_sends_parent_and_q_together() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val hits = listOf(f.seeded.itemA.id, f.seeded.itemC.id, f.seeded.itemD.id) // "e2e item …", live

            val first = (f.items.search("e2e item", limit = 2) as ApiResult.Ok).value
            assertEquals(hits.take(2), first.items.map { it.id })
            val cursor = assertNotNull(first.nextCursor, "no 50-hit ceiling: the page says there is more")
            val second = (f.items.search("e2e item", limit = 2, cursor = cursor) as ApiResult.Ok).value
            assertEquals(hits.drop(2), second.items.map { it.id })
            assertNull(second.nextCursor)
            assertEquals(listOf(null, cursor), f.server.requests.map { it.query["cursor"] })
            assertEquals(listOf(null, null), f.server.requests.map { it.query["parent"] }, "everywhere: no parent")

            f.server.clearRequests()
            val inBoxA = (f.items.searchIn(f.seeded.boxA.id, "e2e") as ApiResult.Ok).value
            assertEquals(
                listOf(f.seeded.boxB.id, f.seeded.itemC.id),
                inBoxA.items.map { it.id },
                "parent AND q: only box A's contents, not every 'e2e' item",
            )
            val atRoot = (f.items.searchIn(null, "box") as ApiResult.Ok).value
            assertEquals(listOf(f.seeded.boxA.id), atRoot.items.map { it.id }, "box B is inside A, not at the root")
            assertEquals(
                listOf(f.seeded.boxA.id to "e2e", "root" to "box"),
                f.server.requests.map { it.query["parent"] to it.query["q"] },
                "both predicates in one request; the top level is spelled `root` as children() spells it",
            )
            advanceUntilIdle()
            assertTrue(
                f.graph.lists
                    .keys()
                    .none { it.startsWith(ListKeys.CHILDREN) },
                "a search page is never stored as a level",
            )
        }

    /**
     * Home's default scope (redesign 5): `parent` OMITTED, which the OpenAPI document describes as "omitted for
     * every live item". It is flat — every level of the tree in one listing — it pages on the cursor, and it is
     * never stored as a level, because a flat listing is not one and would shadow the top level's page.
     */
    @Test
    fun everything_omits_parent_pages_on_the_cursor_and_is_never_stored_as_a_level() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val live =
                listOf(
                    f.seeded.boxA.id,
                    f.seeded.boxB.id,
                    f.seeded.itemInB.id,
                    f.seeded.itemA.id,
                    f.seeded.itemC.id,
                    f.seeded.itemD.id,
                )

            val first = (f.items.everything(limit = 4) as ApiResult.Ok).value
            assertEquals(live.take(4), first.items.map { it.id }, "every level of the tree, flat")
            val cursor = assertNotNull(first.nextCursor)
            val second = (f.items.everything(limit = 4, cursor = cursor) as ApiResult.Ok).value
            assertEquals(live.drop(4), second.items.map { it.id })
            assertNull(second.nextCursor, "and the trashed item is not in it")
            assertEquals(
                listOf(null to null, null to null),
                f.server.requests.map { it.query["parent"] to it.query["q"] },
                "no parent and no q: this is the listing the app only ever used to build its own index",
            )
            advanceUntilIdle()
            assertTrue(
                f.graph.lists
                    .keys()
                    .none { it.startsWith(ListKeys.CHILDREN) },
                "a flat listing is not a level and is never stored as one",
            )
        }

    @Test
    fun patch_refuses_a_body_carrying_tags_or_properties() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))

            assertFailsWith<IllegalArgumentException> {
                f.items.patch(f.seeded.itemA.id, UpdateItem(tags = listOf("x")))
            }
            assertFailsWith<IllegalArgumentException> {
                f.items.patch(f.seeded.itemA.id, UpdateItem(properties = mapOf("k" to "v")))
            }
            assertTrue(f.server.requests.isEmpty(), "the rule is enforced before any request")
        }

    @Test
    fun tags_and_properties_are_read_modify_write_with_the_GET_immediately_before_the_PATCH() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val id = f.seeded.itemA.id

            f.items.addTag(id, "second-tag")
            f.items.setProperty(id, "color", "red")
            f.items.setProperty(id, "size", "M")
            f.items.removeProperty(id, "color")
            f.items.removeTag(id, "e2e-item-a")

            assertEquals(
                List(5) { listOf("GET" to "/items/$id", "PATCH" to "/items/$id") }.flatten(),
                f.trace(),
                "every tags/properties write fetches first (5.8)",
            )
            val stored = f.server.item(f.inv, id)!!
            assertEquals(listOf("second-tag"), stored.tags)
            assertEquals(mapOf("size" to "M"), stored.properties)
            val lastBody =
                f.server.requests
                    .last()
                    .body!!
                    .jsonObject
            assertEquals(setOf("tags"), lastBody.keys, "a partial body carries only what changed")
        }

    @Test
    fun move_to_the_root_and_removeImage_send_explicit_nulls_and_nothing_else_is_ever_null() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val withImage = f.server.addItem(f.inv, "photographed", parentId = f.seeded.boxA.id, withImage = true)

            f.items.move(withImage.id, null)
            val moveBody =
                f.server.requests
                    .last()
                    .body!!
                    .jsonObject
            assertEquals(JsonNull, moveBody["parent_id"])
            assertEquals(setOf("parent_id"), moveBody.keys)

            f.items.removeImage(withImage.id)
            val imageBody =
                f.server.requests
                    .last()
                    .body!!
                    .jsonObject
            assertEquals(JsonNull, imageBody["image"])
            assertEquals(setOf("image"), imageBody.keys)

            f.items.patch(withImage.id, UpdateItem(name = "renamed"))
            f.items.setQuantity(withImage.id, 2_000_000)
            assertEquals(1_000_000, f.server.item(f.inv, withImage.id)!!.quantity, "clamped to 0…1 000 000 (API 10)")
            val protectedFields = listOf("name", "description", "quantity", "tags", "properties")
            val nulled =
                f.server.requests
                    .filter { it.method == "PATCH" }
                    .flatMap { req -> protectedFields.filter { req.body!!.jsonObject[it] == JsonNull } }
            assertEquals(emptyList(), nulled, "a null for these five is a 422 (API 9)")
        }

    @Test
    fun create_move_trash_and_restore_invalidate_the_children_keys_they_touch() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))

            suspend fun warm() {
                f.items.children(null)
                f.items.children(f.seeded.boxA.id)
                f.items.children(f.seeded.boxB.id)
                advanceUntilIdle()
            }

            warm()
            f.items.create(CreateItem(name = "fresh", parentId = f.seeded.boxA.id))
            advanceUntilIdle()
            assertNull(f.graph.lists.peek<ItemsPage>(ListKeys.children(f.seeded.boxA.id)))
            assertTrue(
                f.graph.lists
                    .keys()
                    .contains(ListKeys.children(null)),
                "an untouched level keeps its page",
            )

            warm()
            f.items.move(f.seeded.itemC.id, f.seeded.boxB.id)
            advanceUntilIdle()
            assertNull(f.graph.lists.peek<ItemsPage>(ListKeys.children(f.seeded.boxA.id)), "the previous box")
            assertNull(f.graph.lists.peek<ItemsPage>(ListKeys.children(f.seeded.boxB.id)), "and the new one")

            warm()
            f.items.trash(f.seeded.itemD.id)
            advanceUntilIdle()
            assertNull(f.graph.lists.peek<ItemsPage>(ListKeys.children(null)))
            assertNull(f.graph.lists.peek<List<Any>>(ListKeys.TRASH))
            assertNull(f.graph.cache.get(f.seeded.itemD.id))
            assertNull(f.graph.index.lookup("e2e-item-d"), "a trashed item stops resolving")

            warm()
            val restored = f.items.restore(f.seeded.trashed.id)
            advanceUntilIdle()
            assertEquals("e2e trashed", (restored as ApiResult.Ok).value.name)
            assertNull(f.graph.lists.peek<ItemsPage>(ListKeys.children(null)))
            assertEquals(
                f.seeded.trashed.id,
                f.graph.index
                    .lookup("e2e-item-trashed")
                    ?.itemId,
                "write-through",
            )
        }

    @Test
    fun trashing_a_box_drops_its_whole_subtree_from_the_index_and_the_item_cache() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            f.items.get(f.seeded.itemInB.id)

            f.items.trash(f.seeded.boxA.id)
            advanceUntilIdle()

            assertNull(f.graph.index.lookup("e2e-box-a"))
            assertNull(f.graph.index.lookup("e2e-box-b"), "one DELETE trashes the subtree, so the index drops it")
            assertNull(f.graph.index.lookup("e2e-item-in-b"))
            assertNull(f.graph.index.lookup("e2e-item-c"))
            assertNull(f.graph.index.byId(f.seeded.itemInB.id))
            assertNull(f.graph.cache.get(f.seeded.itemInB.id), "every dropped id leaves the item cache too")
            assertEquals(
                f.seeded.itemA.id,
                f.graph.index
                    .lookup("e2e-item-a")
                    ?.itemId,
                "a sibling is untouched",
            )
        }

    @Test
    fun purging_a_subtree_trashed_elsewhere_drops_every_entry_the_index_still_holds() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            f.graph.trash.list()
            advanceUntilIdle()
            f.server.trashItem(f.inv, f.seeded.boxA.id) // another device trashed it; this one never heard

            f.graph.trash.purge(f.seeded.boxA.id)
            advanceUntilIdle()

            assertNull(f.graph.index.lookup("e2e-box-a"))
            assertNull(f.graph.index.lookup("e2e-item-in-b"), "purge drops what the missed trash left behind")
            assertNull(f.graph.lists.peek<List<Any>>(ListKeys.TRASH), "the trash listing refetches after a purge")
            assertEquals(
                f.seeded.itemA.id,
                f.graph.index
                    .lookup("e2e-item-a")
                    ?.itemId,
            )
        }

    @Test
    fun a_404_or_409_on_a_write_invalidates_the_item_the_levels_and_the_index() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            f.items.children(f.seeded.boxA.id)
            f.items.get(f.seeded.boxA.id)
            advanceUntilIdle()
            assertEquals(
                "e2e box A",
                f.graph.cache
                    .get(f.seeded.boxA.id)
                    ?.name,
            )
            val rebuild = f.server.gate("GET", "/inventories/${f.inv}/items")

            val result = f.items.move(f.seeded.boxA.id, f.seeded.itemInB.id)
            advanceUntilIdle()

            assertTrue((result as ApiResult.Err).error is TaldroError.Cycle)
            assertNull(f.graph.cache.get(f.seeded.boxA.id))
            assertTrue(
                f.graph.lists
                    .keys()
                    .none { it.startsWith(ListKeys.CHILDREN) },
                "every level is refetched (6.4)",
            )
            rebuild.arrived.await()
            rebuild.release.complete(Unit)
        }

    /**
     * The NUMBER's two 409s are 409s on a write, so 6.4 covers them exactly as it covers `tag_taken`, `cycle`
     * and `not_trashed`. The local index decided nothing here, but it has just been contradicted about which
     * strings this inventory holds — a `number_retired` says one is spoken for by an item nobody can see, and
     * an exhausted counter says the whole range is — and a stale entry is what sends the NEXT scan somewhere
     * wrong.
     *
     * Mutation: take `NumberRetired` and `NumbersExhausted` back out of `invalidateOnWriteFailure`'s arm —
     * both fall to the `else`, nothing is invalidated, and the item stays in the cache with the number the
     * server has just refused.
     */
    @Test
    fun the_numbers_own_conflicts_invalidate_what_every_other_409_does() =
        runTest {
            listOf("number_retired", "numbers_exhausted").forEach { code ->
                val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
                f.items.children(f.seeded.boxA.id)
                f.items.get(f.seeded.itemA.id)
                advanceUntilIdle()
                assertEquals(
                    "e2e item A",
                    f.graph.cache
                        .get(f.seeded.itemA.id)
                        ?.name,
                    "$code: the premise is a cached item",
                )
                // `exact = true`: the index rebuild is the only listing this must hold, and a prefix gate
                // would also catch `GET …/items/{id}`.
                val rebuild = f.server.gate("GET", "/inventories/${f.inv}/items", exact = true)
                f.server.fail(
                    method = "PATCH",
                    pathPrefix = "/inventories/${f.inv}/items/",
                    status = 409,
                    code = code,
                    details = buildJsonObject { put("tag", "000-042") },
                )

                val result = f.items.setNumber(f.seeded.itemA.id, "000-042")
                advanceUntilIdle()

                assertTrue(result is ApiResult.Err, "$code: the write was refused")
                assertNull(f.graph.cache.get(f.seeded.itemA.id), "$code: the contradicted entry is dropped")
                assertTrue(
                    f.graph.lists
                        .keys()
                        .none { it.startsWith(ListKeys.CHILDREN) },
                    "$code: every level is refetched (6.4)",
                )
                rebuild.arrived.await()
                rebuild.release.complete(Unit)
                f.graph.close()
            }
        }

    @Test
    fun a_tag_taken_conflict_invalidates_the_holder_named_in_the_details() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            f.items.get(f.seeded.itemA.id)
            // `exact = true`: addTag reads `GET …/items/{id}` immediately before its PATCH (5.8), and a prefix
            // gate would hold that read instead of the rebuild — the call would never return to release it.
            val rebuild = f.server.gate("GET", "/inventories/${f.inv}/items", exact = true)

            val result = f.items.addTag(f.seeded.itemD.id, "e2e-item-a")
            advanceUntilIdle()

            val error = (result as ApiResult.Err).error as TaldroError.TagTaken
            assertEquals(f.seeded.itemA.id, error.itemId)
            assertNull(f.graph.cache.get(f.seeded.itemA.id), "the holder from details.item_id is the stale one")
            rebuild.arrived.await()
            rebuild.release.complete(Unit)
        }

    @Test
    fun a_404_naming_the_inventory_is_reported_gone_and_never_refreshes_the_index() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val gone = mutableListOf<String>()
            val collector =
                launch {
                    f.graph.active.gone
                        .toList(gone)
                }
            // `gone` has no replay, and the write below never yields to the scheduler: the fake answers on
            // `Dispatchers.Unconfined`, inside the calling coroutine. Without this pump the collector would
            // subscribe after `reportGone` had already emitted and would see nothing.
            advanceUntilIdle()
            f.server.fail(
                method = "PATCH",
                pathPrefix = "/inventories/${f.inv}/items/",
                status = 404,
                code = "not_found",
                details = buildJsonObject { put("resource", "inventory") },
            )

            val result = f.items.patch(f.seeded.itemA.id, UpdateItem(name = "nope"))
            advanceUntilIdle() // `reportGone` only buffers the id; the collector appends it when the scheduler runs

            assertTrue(result is ApiResult.Err)
            assertEquals(listOf(f.inv), gone)
            assertEquals(
                f.seeded.itemA.id,
                f.graph.index
                    .lookup("e2e-item-a")
                    ?.itemId,
                "6.4 is skipped for this error, which is what stops the loop (6.8)",
            )
            collector.cancel()
        }
}
