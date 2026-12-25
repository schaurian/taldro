package com.taldro.app.scan

import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.index.IndexState
import com.taldro.app.net.TaldroError
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScanResolverTest {
    private class Fixture(
        val graph: TestGraph,
        val owner: FakeTaldroServer.FakeUser,
        val seeded: Seeded,
    ) {
        val inv get() = seeded.inventory.id
        val server get() = graph.server

        suspend fun steps(tag: String): List<ResolveStep> = graph.resolver.resolve(tag).toList()

        fun paths(): List<String> = server.requests.map { it.path }
    }

    private suspend fun fixtureOf(graph: TestGraph): Fixture {
        val owner = graph.server.addUser("owner@taldro.test")
        val seeded = graph.server.seedInventory(owner)
        graph.signedIn(owner, seeded.inventory.id)
        graph.server.clearRequests()
        return Fixture(graph, owner, seeded)
    }

    private fun confirmed(steps: List<ResolveStep>): ResolveStep.Confirmed {
        assertEquals(1, steps.count { it is ResolveStep.Confirmed }, "exactly one Confirmed")
        assertTrue(steps.count { it is ResolveStep.Provisional } <= 1, "at most one Provisional")
        assertTrue(steps.last() is ResolveStep.Confirmed, "Confirmed is last")
        return steps.last() as ResolveStep.Confirmed
    }

    @Test
    fun an_index_hit_the_server_agrees_with_is_Here_and_not_corrected() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))

            val steps = f.steps("e2e-item-a")

            assertEquals(f.seeded.itemA.id, (steps.first() as ResolveStep.Provisional).entry.itemId)
            val step = confirmed(steps)
            val here = step.resolution as Resolution.Here
            assertEquals(f.seeded.itemA.id, here.item.id)
            assertEquals(f.inv, here.inventory.id)
            assertEquals(emptyList(), here.elsewhere, "the per-inventory lookup carries no elsewhere list")
            assertEquals(false, step.corrected)
            assertEquals(listOf("/inventories/${f.inv}/lookup/e2e-item-a"), f.paths())
        }

    /**
     * Look up's **All inventories** (design review r2, P1-5): a tag this inventory's index holds, which another
     * inventory's item also carries. The scoped path answers `Here` with an EMPTY elsewhere list; asked
     * everywhere, it is `Here` WITH the other inventory, from the cross-inventory lookup alone.
     *
     * MUTATION (must-run): drop `|| everywhere` from `resolve` -> the index hit takes the scoped path, the
     * elsewhere list is empty and the request is the scoped one, and this fails.
     */
    @Test
    fun all_inventories_asks_everywhere_even_when_the_index_holds_the_tag() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val other = f.server.addInventory("Other", f.owner)
            f.server.addItem(other.id, "twin", tags = listOf("e2e-item-a"))
            f.server.clearRequests()

            val scoped = confirmed(f.steps("e2e-item-a")).resolution as Resolution.Here
            assertEquals(emptyList(), scoped.elsewhere, "the scoped answer knows nothing of other inventories")
            f.server.clearRequests()

            val steps =
                f.graph.resolver
                    .resolve("e2e-item-a", everywhere = true)
                    .toList()
            val here = confirmed(steps).resolution as Resolution.Here
            assertEquals(f.seeded.itemA.id, here.item.id)
            assertEquals(listOf(other.id), here.elsewhere.map { it.inventory.id })
            assertEquals(listOf("/lookup/e2e-item-a"), f.paths())
            assertTrue(steps.none { it is ResolveStep.Provisional }, "no guess about this inventory alone")
        }

    /**
     * A sticker an older iOS build linked by its NDEF record: its UID is carried by nothing, so the record -- the
     * scan's alternate -- is looked up once more and the item is found. A UID that IS carried never asks twice.
     *
     * MUTATION (must-run, data): `resolveOne(tag, everywhere)` for every call in `resolve` (alternate ignored) ->
     * the legacy sticker is `Unknown` and the first assertion fails.
     */
    @Test
    fun a_uid_nothing_carries_falls_back_to_the_stickers_record() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = true))

            val legacy =
                confirmed(
                    f.graph.resolver
                        .resolve("04a1b2c3d4", alternate = "e2e-item-a")
                        .toList(),
                )
            assertEquals(f.seeded.itemA.id, (legacy.resolution as Resolution.Here).item.id)

            f.server.clearRequests()
            val unknown =
                confirmed(
                    f.graph.resolver
                        .resolve("04a1b2c3d5", alternate = "nothing-has-this")
                        .toList(),
                )
            assertEquals(Resolution.Unknown("04a1b2c3d5"), unknown.resolution, "the miss is the UID's")

            f.server.clearRequests()
            confirmed(
                f.graph.resolver
                    .resolve("e2e-item-a", alternate = "never-asked")
                    .toList(),
            )
            assertTrue(f.paths().none { "never-asked" in it }, "${f.paths()}")
        }

    @Test
    fun an_index_hit_the_server_contradicts_is_corrected() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val holder = f.server.addItem(f.inv, "the real holder")
            f.graph.items.removeTag(f.seeded.itemA.id, "e2e-item-a")
            f.graph.items.addTag(holder.id, "e2e-item-a")
            // The index is now what it would be after the tag moved without this device hearing about it.
            f.graph.index.apply(f.seeded.itemA.copy(tags = listOf("e2e-item-a"), updatedAt = f.graph.clock.now()))
            f.server.clearRequests()

            val step = confirmed(f.steps("e2e-item-a"))

            assertEquals(holder.id, (step.resolution as Resolution.Here).item.id)
            assertEquals(true, step.corrected)
        }

    @Test
    fun an_index_hit_on_a_trashed_item_is_TrashedHere_and_corrected() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            f.graph.index.apply(f.seeded.trashed.copy(deletedAt = null))
            f.server.clearRequests()

            val step = confirmed(f.steps("e2e-item-trashed"))

            val trashed = step.resolution as Resolution.TrashedHere
            assertEquals(f.seeded.trashed.id, trashed.item.id)
            assertEquals(f.inv, trashed.inventory.id)
            assertEquals(true, step.corrected)
        }

    @Test
    fun a_404_on_the_tag_drops_the_entry_and_falls_back_to_the_global_lookup() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val other = f.server.addInventory("Other", f.owner)
            f.server.addItem(other.id, "twin", tags = listOf("ghost"))
            f.graph.index.apply(f.seeded.itemA.copy(tags = listOf("e2e-item-a", "ghost")))
            f.server.clearRequests()

            val steps = f.steps("ghost")

            val step = confirmed(steps)
            assertEquals(other.id, (step.resolution as Resolution.Elsewhere).match.inventory.id)
            assertEquals(true, step.corrected)
            assertEquals(listOf("/inventories/${f.inv}/lookup/ghost", "/lookup/ghost"), f.paths())
            assertNull(f.graph.index.lookup("ghost"), "the stale entry is dropped")
        }

    @Test
    fun a_404_naming_the_inventory_fails_the_scan_and_keeps_the_guess() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            f.server.fail(
                method = "GET",
                pathPrefix = "/inventories/${f.inv}/lookup/",
                status = 404,
                code = "not_found",
                details = buildJsonObject { put("resource", "inventory") },
            )

            val step = confirmed(f.steps("e2e-item-a"))

            val failed = step.resolution as Resolution.Failed
            assertEquals(f.seeded.itemA.id, failed.guess?.itemId, "the guess is kept for the Failed sheet's hint")
            assertEquals(false, step.corrected)
            assertEquals(1, f.paths().size, "no global fallback for an inventory that is gone")
        }

    @Test
    fun a_server_failure_on_the_confirmation_is_Failed_with_the_guess() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            f.server.fail("GET", "/inventories/${f.inv}/lookup/", 503, "unavailable")

            val step = confirmed(f.steps("e2e-item-a"))

            val failed = step.resolution as Resolution.Failed
            assertTrue(failed.error is TaldroError.Server)
            assertEquals(f.seeded.itemA.id, failed.guess?.itemId)
            assertEquals(false, step.corrected)
        }

    @Test
    fun an_index_miss_classifies_the_global_lookup_and_adds_a_Here_to_the_index() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val fresh = f.server.addItem(f.inv, "arrived after the build", tags = listOf("late"))

            val steps = f.steps("late")

            assertTrue(steps.none { it is ResolveStep.Provisional }, "a miss opens the skeleton, not a provisional")
            val step = confirmed(steps)
            assertEquals(fresh.id, (step.resolution as Resolution.Here).item.id)
            assertEquals(false, step.corrected)
            assertEquals(listOf("/lookup/late"), f.paths())
            assertEquals(
                fresh.id,
                f.graph.index
                    .lookup("late")
                    ?.itemId,
                "the miss path warms the index",
            )
        }

    @Test
    fun one_foreign_match_is_Elsewhere_and_several_are_Several() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val second = f.server.addInventory("Second", f.owner)
            val third = f.server.addInventory("Third", f.owner)
            f.server.addItem(second.id, "there", tags = listOf("shared"))

            val one = confirmed(f.steps("shared"))
            assertEquals(second.id, (one.resolution as Resolution.Elsewhere).match.inventory.id)

            f.server.addItem(third.id, "there too", tags = listOf("shared"))
            val many = confirmed(f.steps("shared"))
            assertEquals(
                listOf(second.id, third.id),
                (many.resolution as Resolution.Several).matches.map { it.inventory.id },
            )
        }

    @Test
    fun no_match_anywhere_is_Unknown_and_a_network_failure_is_Failed_without_a_guess() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))

            assertEquals(Resolution.Unknown("nobody-holds-this"), confirmed(f.steps("nobody-holds-this")).resolution)

            // Two, not one: task 2's HttpRequestRetry retries a GET once on an exception, so a single
            // failure is swallowed by the retry and the lookup would answer Unknown again.
            f.server.failNetwork("GET", "/lookup/", times = 2)
            val step = confirmed(f.steps("nobody-holds-this"))
            val failed = step.resolution as Resolution.Failed
            assertTrue(failed.error is TaldroError.Network)
            assertNull(failed.guess)
        }

    @Test
    fun a_tag_carrying_a_slash_and_a_question_mark_reaches_the_lookup_as_one_path_segment() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = false))
            val payload = "TALDRO/e2e?run=1"
            val labelled = f.server.addItem(f.inv, "QR labelled", tags = listOf(payload))

            val step = confirmed(f.steps(payload))

            assertEquals(labelled.id, (step.resolution as Resolution.Here).item.id)
            // The generated LookupApi would send `/lookup/TALDRO/e2e` and lose `?run=1` to the query (task 2's pin).
            assertEquals(2, f.paths().single().count { it == '/' }, "the payload travels as one encoded segment")
        }

    @Test
    fun force_no_index_sends_every_scan_down_the_miss_path() =
        runTest {
            val f = fixtureOf(TestGraph(scheduler = testScheduler, forceNoIndex = true))

            val steps = f.steps("e2e-item-a")

            assertEquals(IndexState.Disabled, f.graph.index.state.value)
            assertTrue(steps.none { it is ResolveStep.Provisional })
            assertEquals(listOf("/lookup/e2e-item-a"), f.paths())
            assertEquals(f.seeded.itemA.id, (confirmed(steps).resolution as Resolution.Here).item.id)

            // Pass 2 of flow 07 scans the same tag again. The first scan's write-through put the item in the
            // snapshot (`LookupRepository.everywhere` applies every match in the active inventory), so without
            // the flag on `lookup` the second scan would be provisional and the confirmation row would vanish.
            val again = f.steps("e2e-item-a")

            assertTrue(again.none { it is ResolveStep.Provisional }, "the second scan misses too")
            assertEquals(listOf("/lookup/e2e-item-a", "/lookup/e2e-item-a"), f.paths())
            assertEquals(f.seeded.itemA.id, (confirmed(again).resolution as Resolution.Here).item.id)
        }

    @Test
    fun a_tag_past_a_Partial_cap_takes_the_miss_path() =
        runTest {
            val graph = TestGraph(scheduler = testScheduler, forceNoIndex = false)
            val owner = graph.server.addUser("owner@taldro.test")
            val inventory = graph.server.addInventory("Home", owner)
            repeat(25) { n -> graph.server.addItem(inventory.id, "item $n", tags = listOf("tag-$n")) }
            graph.signedIn(owner, inventory.id)
            graph.server.clearRequests()

            assertTrue(graph.index.state.value is IndexState.Ready)
            assertNull(graph.index.lookup("tag-nope"))
            val steps = graph.resolver.resolve("tag-24").toList()
            assertTrue(steps.first() is ResolveStep.Provisional, "an indexed tag is provisional")
            val unindexed = graph.resolver.resolve("tag-nope").toList()
            assertTrue(unindexed.none { it is ResolveStep.Provisional }, "an unindexed tag misses, as under Partial")
        }
}
