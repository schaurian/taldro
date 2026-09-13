package com.taldro.app.job

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.LookupMatch
import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.net.TaldroError
import com.taldro.app.scan.BoxRef
import com.taldro.app.scan.Resolution
import com.taldro.app.tape.RowEffect
import com.taldro.app.tape.RowStatus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Spec 5.7, StowController: one test per row of the table, plus the transport and half-way cases the rows imply. */
class StowControllerTest {
    private class Ctx(
        val g: TestGraph,
        val s: Seeded,
        val owner: FakeTaldroServer.FakeUser,
    ) {
        val inventory get() = g.active.current.value!!

        fun here(item: ItemDto) = Resolution.Here(item.tags.first(), item, inventory, elsewhere = emptyList())

        fun trashedHere(item: ItemDto) = Resolution.TrashedHere(item.tags.first(), item, inventory)

        fun box(item: ItemDto) = BoxRef(item.id, item.name, path = emptyList())

        fun controller(box: ItemDto) = StowController(box(box), g.items, g.index, g.active)

        fun requests(method: String) = g.server.requests.filter { it.method == method }
    }

    private suspend fun TestScope.ctx(forceNoIndex: Boolean = false): Ctx {
        val g = TestGraph(scheduler = testScheduler, forceNoIndex = forceNoIndex)
        val owner = g.server.addUser("owner@example.com")
        val s = g.server.seedInventory(owner)
        g.signedIn(owner, s.inventory.id)
        g.server.clearRequests()
        return Ctx(g, s, owner)
    }

    // Row 4: Here → PATCH parent_id → Done [Moved]
    @Test
    fun hereMovesTheItemIntoTheBox() =
        runTest {
            val c = ctx()
            val out = c.controller(c.s.boxA).onResolution(c.here(c.s.itemA))
            assertEquals(RowStatus.Done, out.status)
            assertEquals(
                listOf(RowEffect.Moved(c.s.itemA.id, fromParentId = null, toParentId = c.s.boxA.id)),
                out.effects,
            )
            assertEquals(c.s.itemA.name, out.label)
            assertEquals(c.s.itemA.id, out.itemId)
            val patch = c.requests("PATCH").single()
            assertTrue(patch.path.endsWith("/items/${c.s.itemA.id}"), patch.path)
            assertEquals(
                c.s.boxA.id,
                patch.body!!
                    .jsonObject["parent_id"]!!
                    .jsonPrimitive.content,
            )
            assertEquals(setOf("parent_id"), patch.body!!.jsonObject.keys)
            assertEquals(
                c.s.boxA.id,
                c.g.server
                    .item(c.s.inventory.id, c.s.itemA.id)!!
                    .parentId,
            )
        }

    // Row 1: Here, item.id == box.id → Refused(Self), no call
    @Test
    fun scanningTheBoxItselfIsRefusedSelf() =
        runTest {
            val c = ctx()
            val out = c.controller(c.s.boxA).onResolution(c.here(c.s.boxA))
            assertEquals(RowStatus.Refused(RefusalReason.Self), out.status)
            assertTrue(out.effects.isEmpty())
            assertEquals(c.s.boxA.name, out.label)
            assertTrue(
                c.g.server.requests
                    .isEmpty(),
                "no request for a local refusal",
            )
        }

    // Row 2: Here, item.parent_id == box.id → Refused(AlreadyThere), no call
    @Test
    fun anItemAlreadyInTheBoxIsRefusedAlreadyThere() =
        runTest {
            val c = ctx()
            val out = c.controller(c.s.boxA).onResolution(c.here(c.s.itemC))
            assertEquals(RowStatus.Refused(RefusalReason.AlreadyThere), out.status)
            assertTrue(
                c.g.server.requests
                    .isEmpty(),
            )
        }

    // Row 3: Here, index.isDescendant(box.id, ofId = item.id) → Refused(Cycle), no call
    @Test
    fun aBoxInsideTheScannedItemIsRefusedCycleFromTheIndex() =
        runTest {
            val c = ctx()
            val out = c.controller(c.s.boxB).onResolution(c.here(c.s.boxA))
            assertEquals(RowStatus.Refused(RefusalReason.Cycle), out.status)
            assertTrue(
                c.g.server.requests
                    .isEmpty(),
                "the index guard saves the round trip",
            )
        }

    // Row 5: Here, server 409 cycle → Refused(Cycle)
    @Test
    fun aServerCycleIsRefusedCycle() =
        runTest {
            val c = ctx(forceNoIndex = true)
            val out = c.controller(c.s.boxB).onResolution(c.here(c.s.boxA))
            assertEquals(RowStatus.Refused(RefusalReason.Cycle), out.status)
            assertTrue(out.effects.isEmpty())
            assertEquals(1, c.requests("PATCH").size, "the disabled index cannot guard; the server answers 409 cycle")
        }

    // Row 6: TrashedHere → POST restore, then PATCH parent_id → Done [Restored, Moved]
    @Test
    fun trashedHereRestoresThenMoves() =
        runTest {
            val c = ctx()
            val trashed = c.s.trashed
            val out = c.controller(c.s.boxA).onResolution(c.trashedHere(trashed))
            assertEquals(RowStatus.Done, out.status)
            assertEquals(
                listOf(
                    RowEffect.Restored(trashed.id, parentAfterRestore = null),
                    RowEffect.Moved(trashed.id, fromParentId = null, toParentId = c.s.boxA.id),
                ),
                out.effects,
            )
            val calls =
                c.g.server.requests
                    .map { it.method to it.path.substringAfterLast("/items/") }
            assertEquals(listOf("POST" to "${trashed.id}/restore", "PATCH" to trashed.id), calls)
            val live = c.g.server.item(c.s.inventory.id, trashed.id)!!
            assertNull(live.deletedAt)
            assertEquals(c.s.boxA.id, live.parentId)
        }

    // Row 7: Elsewhere, Several → Refused(Foreign(matches)), no call
    @Test
    fun elsewhereAndSeveralAreRefusedForeign() =
        runTest {
            val c = ctx()
            val other = c.g.server.addInventory("other", c.owner)
            val otherItem = c.g.server.addItem(other.id, "e2e other", tags = listOf("e2e-item-other"))
            val match = LookupMatch(inventory = other, item = otherItem)
            val controller = c.controller(c.s.boxA)

            val one = controller.onResolution(Resolution.Elsewhere("e2e-item-other", match))
            assertEquals(RowStatus.Refused(RefusalReason.Foreign(listOf(match))), one.status)
            assertNull(one.itemId)

            val several = controller.onResolution(Resolution.Several("e2e-item-other", listOf(match, match)))
            assertEquals(RowStatus.Refused(RefusalReason.Foreign(listOf(match, match))), several.status)
            assertTrue(
                c.g.server.requests
                    .isEmpty(),
            )
        }

    // Row 8: Unknown → POST {"name": "Untitled", "parent_id": box, "tags": [tag]} → Done [Created]
    @Test
    fun unknownQuickCreatesUntitledInTheBox() =
        runTest {
            val c = ctx()
            val out = c.controller(c.s.boxA).onResolution(Resolution.Unknown("e2e-new-1"))
            assertEquals(RowStatus.Done, out.status)
            val created = assertIs<RowEffect.Created>(out.effects.single())
            assertEquals("Untitled", out.label)
            assertEquals(created.itemId, out.itemId)
            val post = c.requests("POST").single()
            val body = post.body!!.jsonObject
            assertEquals("Untitled", body["name"]!!.jsonPrimitive.content)
            assertEquals(c.s.boxA.id, body["parent_id"]!!.jsonPrimitive.content)
            assertEquals(listOf("e2e-new-1"), body["tags"]!!.jsonArray.map { it.jsonPrimitive.content })
            val item = c.g.server.item(c.s.inventory.id, created.itemId)!!
            assertEquals(c.s.boxA.id, item.parentId)
            assertEquals(listOf("e2e-new-1"), item.tags)
        }

    // Row 9: Unknown, server 409 tag_taken → Refused(TagTaken(details.item_id)) with Open (itemId set)
    @Test
    fun unknownWhoseTagIsTakenIsRefusedTagTakenWithTheHolder() =
        runTest {
            val c = ctx()
            val takenTag =
                c.s.itemA.tags
                    .first()
            val out = c.controller(c.s.boxA).onResolution(Resolution.Unknown(takenTag))
            assertEquals(RowStatus.Refused(RefusalReason.TagTaken(c.s.itemA.id)), out.status)
            assertEquals(c.s.itemA.id, out.itemId, "Open on a TagTaken row opens the holder")
            assertEquals(c.s.itemA.name, out.label, "the holder's name comes from the index")
            assertEquals(1, c.requests("POST").size)
        }

    // Row 10: Failed → Failed(error, retryable = true)
    @Test
    fun failedResolutionIsARetryableFailedRow() =
        runTest {
            val c = ctx()
            val error = TaldroError.Timeout(status = null, message = "timed out", requestId = null)
            val out = c.controller(c.s.boxA).onResolution(Resolution.Failed("t-x", error, guess = null))
            assertEquals(RowStatus.Failed(error, retryable = true), out.status)
            assertEquals("t-x", out.label)
            assertTrue(
                c.g.server.requests
                    .isEmpty(),
            )
        }

    // Row 11: any, role viewer → Refused(Viewer), no call
    @Test
    fun viewerIsRefusedWithoutACall() =
        runTest {
            val c = ctx()
            val viewer = c.g.server.addUser("viewer@example.com")
            c.g.server.addMember(c.s.inventory.id, viewer, "viewer")
            c.g.signedIn(viewer, c.s.inventory.id)
            c.g.server.clearRequests()
            val controller = c.controller(c.s.boxA)
            for (r in listOf(c.here(c.s.itemA), c.trashedHere(c.s.trashed), Resolution.Unknown("t-viewer"))) {
                assertEquals(RowStatus.Refused(RefusalReason.Viewer), controller.onResolution(r).status, r.toString())
            }
            assertTrue(
                c.g.server.requests
                    .isEmpty(),
            )
        }

    // Transport failure on the move: Failed(retryable = true), the item name kept as label
    @Test
    fun aTransportFailureOnTheMoveIsRetryable() =
        runTest {
            val c = ctx()
            c.g.server.failNetwork("PATCH", "/inventories/${c.s.inventory.id}/items/")
            val out = c.controller(c.s.boxA).onResolution(c.here(c.s.itemA))
            val failed = assertIs<RowStatus.Failed>(out.status)
            assertIs<TaldroError.Network>(failed.error)
            assertTrue(failed.retryable)
            assertTrue(out.effects.isEmpty())
            assertEquals(c.s.itemA.name, out.label)
            assertEquals(c.s.itemA.id, out.itemId)
        }

    // A 422 is not retryable: Retry would repeat the same refused body
    @Test
    fun aValidationFailureIsNotRetryable() =
        runTest {
            val c = ctx()
            c.g.server.fail("PATCH", "/inventories/${c.s.inventory.id}/items/", 422, "validation_failed")
            val failed = assertIs<RowStatus.Failed>(c.controller(c.s.boxA).onResolution(c.here(c.s.itemA)).status)
            assertIs<TaldroError.Validation>(failed.error)
            assertTrue(!failed.retryable)
        }

    // Restore succeeded, move failed: the Restored effect is recorded so the row is honest about the server state
    @Test
    fun aFailedMoveAfterARestoreKeepsTheRestoredEffect() =
        runTest {
            val c = ctx()
            c.g.server.fail("PATCH", "/inventories/${c.s.inventory.id}/items/", 503, "unavailable")
            val out = c.controller(c.s.boxA).onResolution(c.trashedHere(c.s.trashed))
            val failed = assertIs<RowStatus.Failed>(out.status)
            assertTrue(failed.retryable)
            assertEquals(listOf(RowEffect.Restored(c.s.trashed.id, parentAfterRestore = null)), out.effects)
            assertNull(
                c.g.server
                    .item(c.s.inventory.id, c.s.trashed.id)!!
                    .deletedAt,
                "the restore stood",
            )
        }

    // 409 not_trashed on the restore: someone restored it first; the item is live, so it is moved like a Here
    @Test
    fun notTrashedOnRestoreFallsThroughToTheMove() =
        runTest {
            val c = ctx()
            c.g.server.fail(
                "POST",
                "/inventories/${c.s.inventory.id}/items/${c.s.itemD.id}/restore",
                409,
                "not_trashed",
            )
            val out = c.controller(c.s.boxA).onResolution(c.trashedHere(c.s.itemD))
            assertEquals(RowStatus.Done, out.status)
            assertEquals(
                listOf(RowEffect.Moved(c.s.itemD.id, fromParentId = null, toParentId = c.s.boxA.id)),
                out.effects,
            )
            // A 409 on a write asks the index for a rebuild (6.4), whose listing GETs may land in between: pin the
            // calls on this item, in order.
            val onItem =
                c.g.server.requests
                    .filter { it.path.contains("/items/${c.s.itemD.id}") }
            assertEquals(listOf("POST", "GET", "PATCH"), onItem.map { it.method })
        }

    // The matrix: every Resolution variant yields a defined outcome, never an exception
    @Test
    fun everyResolutionHasADefinedOutcome() =
        runTest {
            val c = ctx()
            val other = c.g.server.addInventory("other", c.owner)
            val match = LookupMatch(inventory = other, item = c.g.server.addItem(other.id, "x", tags = listOf("t-o")))
            val error = TaldroError.Server(status = 500, message = "internal", requestId = "r1")
            val all =
                listOf(
                    c.here(c.s.itemA),
                    c.trashedHere(c.s.trashed),
                    Resolution.Elsewhere("t-o", match),
                    Resolution.Several("t-o", listOf(match, match)),
                    Resolution.Unknown("t-matrix"),
                    Resolution.Failed("t-f", error, guess = null),
                )
            val controller = c.controller(c.s.boxA)
            for (r in all) {
                val out = controller.onResolution(r)
                assertNotEquals(RowStatus.Pending, out.status, r::class.simpleName)
                assertNotEquals(RowStatus.Undoing, out.status, r::class.simpleName)
                assertNotEquals(RowStatus.Undone, out.status, r::class.simpleName)
                assertTrue(out.label.isNotBlank(), r::class.simpleName)
            }
        }

    @Test
    fun refIsStowOfTheBox() =
        runTest {
            val c = ctx()
            assertEquals(
                com.taldro.app.tape.JobRef
                    .Stow(c.box(c.s.boxA)),
                c.controller(c.s.boxA).ref,
            )
        }
}
