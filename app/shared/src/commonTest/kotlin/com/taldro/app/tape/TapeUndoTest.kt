package com.taldro.app.tape

import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.job.RowOutcome
import com.taldro.app.net.TaldroError
import com.taldro.app.scan.BoxRef
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TapeUndoTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)

    private class Shelf(
        val g: TestGraph,
        val s: Seeded,
    ) {
        val inv: String get() = s.inventory.id
        val undo: TapeUndo get() = TapeUndo(g.items)

        /** A finished row with the given effects, as the pipeline would have left it. */
        suspend fun row(
            effects: List<RowEffect>,
            job: JobRef,
            status: RowStatus = RowStatus.Done,
        ): TapeRow {
            val id = g.tape.begin("e2e-tag", job, "label", null)
            g.tape.finish(id, RowOutcome(status, effects, "label", null, null))
            return g.tape.rows.value
                .single { it.id == id }
        }

        fun calls(): List<Pair<String, String>> =
            g.server.requests.map { it.method to it.path.substringAfter("/inventories/$inv") }

        /** A fresh live item's id. */
        fun live(name: String): String = g.server.addItem(inv, name).id
    }

    private suspend fun TestScope.shelf(): Shelf {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@example.com")
        val seeded = g.server.seedInventory(owner, "Home")
        g.signedIn(owner, seeded.inventory.id)
        g.server.clearRequests()
        return Shelf(g, seeded)
    }

    @Test
    fun every_effect_is_inverted_in_reverse_order() =
        runTest(dispatcher) {
            val sh = shelf()
            val item = sh.s.itemA
            val row =
                sh.row(
                    listOf(
                        RowEffect.Restored(item.id, null),
                        RowEffect.Moved(item.id, null, sh.s.boxA.id),
                    ),
                    JobRef.Stow(BoxRef(sh.s.boxA.id, "e2e box A", emptyList())),
                )
            assertEquals(RowStatus.Undone, sh.undo.undo(row))
            assertEquals(
                listOf("PATCH" to "/items/${item.id}", "DELETE" to "/items/${item.id}"),
                sh.calls(),
                "the move is undone first, then the restore",
            )
            assertNotNull(
                sh.g.server
                    .item(sh.inv, item.id)!!
                    .deletedAt,
                "undoing the restore puts it back in the trash",
            )
        }

    @Test
    fun each_row_effect_has_its_inverse_call() =
        runTest(dispatcher) {
            val sh = shelf()
            // One live item per case. An inverse aimed at an item an earlier case trashed answers 404 (a trashed item
            // is gone to GET, PATCH and DELETE alike), which ends the undo as `Undone` without the call under test.
            val moved = sh.live("e2e moved")
            val created = sh.live("e2e created")
            val restored = sh.live("e2e restored")
            val counted = sh.live("e2e counted")
            val cases =
                listOf(
                    RowEffect.Moved(moved, sh.s.boxA.id, null) to ("PATCH" to moved),
                    RowEffect.Created(created) to ("DELETE" to created),
                    RowEffect.Restored(restored, null) to ("DELETE" to restored),
                    RowEffect.Quantity(counted, 3, 7) to ("PATCH" to counted),
                )
            cases.forEach { (effect, expected) ->
                val (method, id) = expected
                sh.g.server.clearRequests()
                val row = sh.row(listOf(effect), JobRef.Restore(id))
                assertEquals(RowStatus.Undone, sh.undo.undo(row), "$effect")
                assertEquals(listOf(method to "/items/$id"), sh.calls(), "$effect")
            }
            val tagged = sh.g.server.addItem(sh.inv, "e2e linked", tags = listOf("e2e-extra"))
            sh.g.server.clearRequests()
            val linked = sh.row(listOf(RowEffect.Linked(tagged.id, "e2e-extra")), JobRef.Link(tagged.id))
            assertEquals(RowStatus.Undone, sh.undo.undo(linked))
            assertEquals(
                listOf("GET" to "/items/${tagged.id}", "PATCH" to "/items/${tagged.id}"),
                sh.calls(),
                "removeTag is read-modify-write (5.8)",
            )
            assertTrue(
                sh.g.server
                    .item(sh.inv, tagged.id)!!
                    .tags
                    .none { it == "e2e-extra" },
            )
        }

    @Test
    fun a_404_on_the_item_ends_the_undo_as_undone() =
        runTest(dispatcher) {
            val sh = shelf()
            val id = sh.s.itemA.id
            sh.g.server.fail(
                "PATCH",
                "/inventories/${sh.inv}/items/$id",
                404,
                "not_found",
                details = buildJsonObject { put("resource", JsonPrimitive("item")) },
            )
            val row =
                sh.row(
                    listOf(RowEffect.Restored(id, null), RowEffect.Moved(id, null, sh.s.boxA.id)),
                    JobRef.Restore(id),
                )
            assertEquals(RowStatus.Undone, sh.undo.undo(row))
            assertEquals(1, sh.calls().size, "the remaining inverses address nothing")
        }

    @Test
    fun a_422_on_parent_id_and_a_409_cycle_are_not_retryable() =
        runTest(dispatcher) {
            val sh = shelf()
            val id = sh.s.itemA.id
            sh.g.server.fail(
                "PATCH",
                "/inventories/${sh.inv}/items/$id",
                422,
                "validation_failed",
                details =
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("field", JsonPrimitive("parent_id"))
                                put("message", JsonPrimitive("must reference a live item"))
                            },
                        )
                    },
            )
            val moved = sh.row(listOf(RowEffect.Moved(id, "gone-box", null)), JobRef.Move(id, null))
            val first = sh.undo.undo(moved)
            assertIs<RowStatus.UndoFailed>(first)
            assertEquals(false, first.retryable)
            assertEquals(0, first.undone)
            assertIs<TaldroError.Validation>(first.error)

            sh.g.server.fail("PATCH", "/inventories/${sh.inv}/items/$id", 409, "cycle")
            val second = sh.undo.undo(moved)
            assertIs<RowStatus.UndoFailed>(second)
            assertEquals(false, second.retryable)
            assertIs<TaldroError.Cycle>(second.error)
        }

    @Test
    fun a_403_is_not_retryable_and_transport_failures_are() =
        runTest(dispatcher) {
            val sh = shelf()
            val id = sh.s.itemA.id
            sh.g.server.fail("PATCH", "/inventories/${sh.inv}/items/$id", 403, "forbidden")
            val row = sh.row(listOf(RowEffect.Moved(id, null, sh.s.boxA.id)), JobRef.Move(id, null))
            val forbidden = sh.undo.undo(row)
            assertIs<RowStatus.UndoFailed>(forbidden)
            assertEquals(false, forbidden.retryable)

            sh.g.server.failNetwork("PATCH", "/inventories/${sh.inv}/items/$id")
            val offline = sh.undo.undo(row)
            assertIs<RowStatus.UndoFailed>(offline)
            assertTrue(offline.retryable)
            assertIs<TaldroError.Network>(offline.error)

            sh.g.server.fail("PATCH", "/inventories/${sh.inv}/items/$id", 503, "unavailable")
            val down = sh.undo.undo(row)
            assertIs<RowStatus.UndoFailed>(down)
            assertTrue(down.retryable)
        }

    @Test
    fun retry_undo_resumes_at_the_inverse_that_failed() =
        runTest(dispatcher) {
            val sh = shelf()
            val id = sh.s.itemC.id
            // restore-then-move: the move is undone first and succeeds, the restore's DELETE fails on the network.
            sh.g.server.failNetwork("DELETE", "/inventories/${sh.inv}/items/$id")
            val row =
                sh.row(
                    listOf(RowEffect.Restored(id, null), RowEffect.Moved(id, null, sh.s.boxA.id)),
                    JobRef.Stow(BoxRef(sh.s.boxA.id, "e2e box A", emptyList())),
                )
            val half = sh.undo.undo(row)
            assertIs<RowStatus.UndoFailed>(half)
            assertEquals(1, half.undone, "the move is already reversed")
            assertTrue(half.retryable)
            assertNull(
                sh.g.server
                    .item(sh.inv, id)!!
                    .parentId,
                "moved back out of the box, still live",
            )
            assertNull(
                sh.g.server
                    .item(sh.inv, id)!!
                    .deletedAt,
            )

            sh.g.server.clearRequests()
            val resumed = sh.undo.undo(row.copy(status = half))
            assertEquals(RowStatus.Undone, resumed)
            assertEquals(listOf("DELETE" to "/items/$id"), sh.calls(), "the successful inverse is not replayed")
        }
}
