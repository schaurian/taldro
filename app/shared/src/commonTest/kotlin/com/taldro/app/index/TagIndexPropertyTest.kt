package com.taldro.app.index

import com.taldro.app.api.generated.models.CreateItem
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

/**
 * Random create / move / trash / restore sequences leave the write-through index agreeing with a
 * naive rebuild from the same server. `childCount` is deliberately out of scope: a write-through
 * only ever sees the item the server returned, never its old siblings, and 5.4's confirmation is
 * what refreshes a count. The tag map and the parent links are what the index is asked for.
 *
 * Two asymmetries of the design bound what "agreeing" can mean, and the generator respects both:
 * trashing a box takes its whole subtree on the server, so `ItemRepository.trash` drops the whole
 * indexed subtree (`TagIndex.removeSubtree`) and the two sides stay equal; **restore** is the
 * mirror image and cannot be closed locally, because the server restores every row of the deletion
 * while `POST …/restore` answers with the root alone (6.6), so this generator restores only a
 * trashed **leaf**. A restored descendant is simply missing from the index until the next rebuild,
 * which costs one extra round trip on 5.4's miss path and never a wrong answer.
 */
class TagIndexPropertyTest {
    @Test
    fun random_write_sequences_agree_with_a_fresh_rebuild() =
        runTest(timeout = 120.seconds) {
            for (seed in 1..5) {
                val graph = TestGraph(scheduler = testScheduler, forceNoIndex = false)
                val owner = graph.server.addUser("owner-$seed@taldro.test")
                val seeded = graph.server.seedInventory(owner)
                graph.signedIn(owner, seeded.inventory.id)
                val random = Random(seed)
                val inv = seeded.inventory.id

                repeat(40) { step ->
                    val live = graph.server.items(inv).filter { it.deletedAt == null }
                    val trashed = graph.server.items(inv).filter { it.deletedAt != null }
                    when (random.nextInt(4)) {
                        0 ->
                            graph.items.create(
                                CreateItem(
                                    name = "created $seed-$step",
                                    parentId = live.randomOrNull(random)?.id,
                                    tags = listOf("tag-$seed-$step"),
                                ),
                            )
                        1 ->
                            live.randomOrNull(random)?.let { item ->
                                graph.items.move(item.id, live.filter { it.id != item.id }.randomOrNull(random)?.id)
                            }
                        2 -> live.randomOrNull(random)?.let { graph.items.trash(it.id) }
                        else ->
                            trashed
                                .filter { candidate -> trashed.none { it.parentId == candidate.id } }
                                .randomOrNull(random)
                                ?.let { graph.items.restore(it.id) }
                    }
                }

                assertAgrees(graph, inv, "seed $seed")
            }
        }

    @Test
    fun applies_interleaved_into_a_running_rebuild_agree_with_a_fresh_rebuild() =
        runTest(timeout = 120.seconds) {
            val graph = TestGraph(scheduler = testScheduler, forceNoIndex = false)
            val owner = graph.server.addUser("owner@taldro.test")
            val seeded = graph.server.seedInventory(owner)
            graph.signedIn(owner, seeded.inventory.id)
            val inv = seeded.inventory.id
            val random = Random(99)

            val gate = graph.server.gate("GET", "/inventories/$inv/items")
            val rebuild = async { graph.index.rebuild() }
            gate.arrived.await()
            repeat(6) { step ->
                val live = graph.server.items(inv).filter { it.deletedAt == null }
                val victim = live.randomOrNull(random) ?: return@repeat
                graph.items.addTag(victim.id, "mid-$step")
            }
            gate.release.complete(Unit)
            rebuild.await()

            assertAgrees(graph, inv, "interleaved")
        }

    private suspend fun assertAgrees(
        graph: TestGraph,
        inv: String,
        label: String,
    ) {
        val fresh =
            TagIndex(
                api = graph.graph.client,
                active = graph.active,
                dispatcher = graph.dispatcher,
                debug = false,
                clock = graph.clock,
            )
        fresh.rebuild()

        val live = graph.server.items(inv).filter { it.deletedAt == null }
        val tags =
            graph.server
                .items(inv)
                .flatMap { it.tags }
                .distinct()
        assertEquals(
            tags.associateWith { fresh.lookup(it)?.itemId },
            tags.associateWith { graph.index.lookup(it)?.itemId },
            "$label: the tag map disagrees",
        )
        assertEquals(
            live.associate { it.id to fresh.byId(it.id)?.parentId },
            live.associate { it.id to graph.index.byId(it.id)?.parentId },
            "$label: the parent links disagree",
        )
        assertEquals(
            live.associate { it.id to it.name },
            live.associate { it.id to graph.index.byId(it.id)?.name },
            "$label: a name is stale",
        )
    }

    private fun <T> List<T>.randomOrNull(random: Random): T? = if (isEmpty()) null else this[random.nextInt(size)]
}
