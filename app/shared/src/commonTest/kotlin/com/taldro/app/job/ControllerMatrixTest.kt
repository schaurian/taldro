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
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowEffect
import com.taldro.app.tape.RowStatus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Spec 5.7, the five one-shot controllers: the matrix (every `Resolution` × every controller answers with a
 * finished row and never throws) plus one case per behaviour row of Move, Restore, Create and Quantity.
 * `LinkTagController` has its own file.
 */
class ControllerMatrixTest {
    private class Ctx(
        val g: TestGraph,
        val s: Seeded,
        val owner: FakeTaldroServer.FakeUser,
    ) {
        val inventory get() = g.active.current.value!!

        fun here(item: ItemDto) = Resolution.Here(item.tags.first(), item, inventory, elsewhere = emptyList())

        fun trashedHere(item: ItemDto) = Resolution.TrashedHere(item.tags.first(), item, inventory)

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

    /** One entry per one-shot controller; task 9 appends the Stow entry to this list. */
    private val controllers: List<(TestGraph, Seeded) -> JobController> =
        listOf(
            { g, s -> MoveController(s.itemD.id, s.boxA.id, g.items, g.index, g.active) },
            { g, s -> MoveController(s.itemC.id, null, g.items, g.index, g.active) },
            { g, s -> RestoreController(s.trashed.id, g.items, g.index, g.active) },
            { g, s -> LinkTagController(s.itemD.id, g.items, g.index, g.active) },
            { g, s -> CreateController("matrix item", null, g.items, g.index, g.active) },
            { g, s -> QuantityController(s.itemD.id, 1, 4, g.items, g.index, g.active) },
            // task 9: Stow joins the matrix
            { g, s -> StowController(BoxRef(s.boxA.id, s.boxA.name, emptyList()), g.items, g.index, g.active) },
        )

    @Test
    fun everyControllerAnswersEveryResolutionWithAFinishedRow() =
        runTest {
            for (build in controllers) {
                val c = ctx()
                val other = c.g.server.addInventory("other", c.owner)
                val foreign = c.g.server.addItem(other.id, "e2e other", tags = listOf("e2e-item-other"))
                val match = LookupMatch(inventory = other, item = foreign)
                val error = TaldroError.Server(status = 500, message = "internal", requestId = "r1")
                val resolutions =
                    listOf(
                        c.here(c.s.itemA),
                        c.trashedHere(c.s.trashed),
                        Resolution.Elsewhere("e2e-item-other", match),
                        Resolution.Several("e2e-item-other", listOf(match, match)),
                        Resolution.Unknown("t-matrix"),
                        Resolution.Failed("t-failed", error, guess = null),
                    )
                for (r in resolutions) {
                    val controller = build(c.g, c.s)
                    val name = "${controller::class.simpleName} × ${r::class.simpleName}"
                    val out = controller.onResolution(r)
                    assertTrue(
                        out.status is RowStatus.Done || out.status is RowStatus.Failed ||
                            out.status is RowStatus.Refused,
                        "$name left the row unfinished: ${out.status}",
                    )
                    assertTrue(out.label.isNotBlank(), "$name produced a blank label")
                    assertEquals(
                        controller.ref,
                        c.g.graph.controllers
                            .from(controller.ref)
                            .ref,
                        name,
                    )
                }
            }
        }

    @Test
    fun theStowArmBuildsTheRealControllerAndTheFactoryStaysTotal() =
        runTest {
            val c = ctx()
            // `ControllerFactory.from` is called from inside `ScanPipeline`'s drain, which has no catch above
            // it: an arm that threw would end the drain and take every later scan, retry, undo and rename with
            // it. Task 8 held the `Stow` arm open with a controller that only failed its row; task 9 replaces
            // it with `StowController`, and the arm still answers — with a real stow.
            val ref = JobRef.Stow(BoxRef(c.s.boxA.id, c.s.boxA.name, path = emptyList()))
            val controller =
                c.g.graph.controllers
                    .from(ref)
            assertIs<StowController>(controller)
            assertEquals(ref, controller.ref, "the factory is total over JobRef")
            val out = controller.onResolution(c.here(c.s.itemA))
            assertEquals(RowStatus.Done, out.status)
            assertEquals(listOf(RowEffect.Moved(c.s.itemA.id, null, c.s.boxA.id)), out.effects)
            assertEquals(
                c.s.boxA.id,
                c.g.server
                    .item(c.s.inventory.id, c.s.itemA.id)!!
                    .parentId,
            )
        }

    @Test
    fun moveSendsOnlyParentIdAndRecordsThePreviousParent() =
        runTest {
            val c = ctx()
            val out =
                MoveController(c.s.itemD.id, c.s.boxA.id, c.g.items, c.g.index, c.g.active)
                    .onResolution(c.here(c.s.itemD))
            assertEquals(RowStatus.Done, out.status)
            assertEquals(listOf(RowEffect.Moved(c.s.itemD.id, null, c.s.boxA.id)), out.effects)
            val patch = c.requests("PATCH").single()
            assertEquals(setOf("parent_id"), patch.body!!.jsonObject.keys)
            assertEquals(
                c.s.boxA.id,
                patch.body!!
                    .jsonObject["parent_id"]!!
                    .jsonPrimitive.content,
            )
            assertEquals(
                c.s.boxA.id,
                c.g.server
                    .item(c.s.inventory.id, c.s.itemD.id)!!
                    .parentId,
            )
        }

    @Test
    fun checkOutSendsAnExplicitNullParent() =
        runTest {
            val c = ctx()
            val out =
                MoveController(c.s.itemC.id, null, c.g.items, c.g.index, c.g.active)
                    .onResolution(c.here(c.s.itemC))
            assertEquals(RowStatus.Done, out.status)
            assertEquals(listOf(RowEffect.Moved(c.s.itemC.id, c.s.boxA.id, null)), out.effects)
            assertEquals(
                JsonNull,
                c
                    .requests("PATCH")
                    .single()
                    .body!!
                    .jsonObject["parent_id"],
            )
            assertNull(
                c.g.server
                    .item(c.s.inventory.id, c.s.itemC.id)!!
                    .parentId,
            )
        }

    @Test
    fun movingIntoItselfIsRefusedSelfWithoutACall() =
        runTest {
            val c = ctx()
            val out =
                MoveController(c.s.boxA.id, c.s.boxA.id, c.g.items, c.g.index, c.g.active)
                    .onResolution(c.here(c.s.boxA))
            assertEquals(RowStatus.Refused(RefusalReason.Self), out.status)
            assertTrue(
                c.g.server.requests
                    .isEmpty(),
            )
        }

    @Test
    fun movingIntoItsOwnDescendantIsRefusedCycleFromTheIndex() =
        runTest {
            val c = ctx()
            val out =
                MoveController(c.s.boxA.id, c.s.boxB.id, c.g.items, c.g.index, c.g.active)
                    .onResolution(c.here(c.s.boxA))
            assertEquals(RowStatus.Refused(RefusalReason.Cycle), out.status)
            assertTrue(
                c.g.server.requests
                    .isEmpty(),
                "the index guard saves the round trip",
            )
        }

    @Test
    fun aServerCycleIsRefusedCycle() =
        runTest {
            val c = ctx(forceNoIndex = true)
            val out =
                MoveController(c.s.boxA.id, c.s.boxB.id, c.g.items, c.g.index, c.g.active)
                    .onResolution(c.here(c.s.boxA))
            assertEquals(RowStatus.Refused(RefusalReason.Cycle), out.status)
            assertEquals(1, c.requests("PATCH").size, "a disabled index cannot guard; the server answers 409")
        }

    @Test
    fun checkOutOfAnItemAlreadyAtTheRootIsRefusedAlreadyThere() =
        runTest {
            val c = ctx()
            val out =
                MoveController(c.s.itemD.id, null, c.g.items, c.g.index, c.g.active)
                    .onResolution(c.here(c.s.itemD))
            assertEquals(RowStatus.Refused(RefusalReason.AlreadyThere), out.status)
            assertTrue(
                c.g.server.requests
                    .isEmpty(),
            )
        }

    @Test
    fun aTransportFailureIsRetryableAndAValidationFailureIsNot() =
        runTest {
            val c = ctx()
            c.g.server.failNetwork("PATCH", "/inventories/${c.s.inventory.id}/items/")
            val first =
                MoveController(c.s.itemD.id, c.s.boxA.id, c.g.items, c.g.index, c.g.active)
                    .onResolution(c.here(c.s.itemD))
            val failed = assertIs<RowStatus.Failed>(first.status)
            assertIs<TaldroError.Network>(failed.error)
            assertTrue(failed.retryable)
            assertTrue(first.effects.isEmpty())

            c.g.server.fail("PATCH", "/inventories/${c.s.inventory.id}/items/", 422, "validation_failed")
            val second =
                MoveController(c.s.itemD.id, c.s.boxA.id, c.g.items, c.g.index, c.g.active)
                    .onResolution(c.here(c.s.itemD))
            assertTrue(!assertIs<RowStatus.Failed>(second.status).retryable)
        }

    @Test
    fun restoreRecordsTheParentTheServerGaveBack() =
        runTest {
            val c = ctx()
            val out =
                RestoreController(c.s.trashed.id, c.g.items, c.g.index, c.g.active)
                    .onResolution(c.trashedHere(c.s.trashed))
            assertEquals(RowStatus.Done, out.status)
            val restored = assertIs<RowEffect.Restored>(out.effects.single())
            assertEquals(c.s.trashed.id, restored.itemId)
            assertEquals(
                c.g.server
                    .item(c.s.inventory.id, c.s.trashed.id)!!
                    .parentId,
                restored.parentAfterRestore,
            )
            assertNull(
                c.g.server
                    .item(c.s.inventory.id, c.s.trashed.id)!!
                    .deletedAt,
            )
            assertEquals(
                listOf("POST"),
                c.g.server.requests
                    .map { it.method },
            )
        }

    @Test
    fun notTrashedIsDoneWithNoEffectsAndASilentRefresh() =
        runTest {
            val c = ctx()
            c.g.server.fail(
                "POST",
                "/inventories/${c.s.inventory.id}/items/${c.s.itemD.id}/restore",
                409,
                "not_trashed",
            )
            val out =
                RestoreController(c.s.itemD.id, c.g.items, c.g.index, c.g.active)
                    .onResolution(c.trashedHere(c.s.itemD))
            assertEquals(RowStatus.Done, out.status)
            assertTrue(out.effects.isEmpty(), "someone restored it first (5.7)")
            // The 409 also runs 6.4's index rebuild, whose listing GET can land in `requests` before this line.
            val onItem =
                c.g.server.requests
                    .filter { c.s.itemD.id in it.path }
            assertEquals(listOf("POST", "GET"), onItem.map { it.method }, "the restore, then the silent refresh")
            assertEquals(c.s.itemD.name, out.label)
        }

    @Test
    fun createSendsNameParentAndTheScannedTag() =
        runTest {
            val c = ctx()
            val out =
                CreateController("Drill", c.s.boxA.id, c.g.items, c.g.index, c.g.active)
                    .onResolution(Resolution.Unknown("e2e-new-8"))
            assertEquals(RowStatus.Done, out.status)
            val created = assertIs<RowEffect.Created>(out.effects.single())
            assertEquals("Drill", out.label)
            assertEquals(created.itemId, out.itemId)
            val body =
                c
                    .requests("POST")
                    .single()
                    .body!!
                    .jsonObject
            assertEquals("Drill", body["name"]!!.jsonPrimitive.content)
            assertEquals(c.s.boxA.id, body["parent_id"]!!.jsonPrimitive.content)
            assertEquals(listOf("e2e-new-8"), body["tags"]!!.jsonArray.map { it.jsonPrimitive.content })
            assertEquals(
                listOf("e2e-new-8"),
                c.g.server
                    .item(c.s.inventory.id, created.itemId)!!
                    .tags,
            )
        }

    @Test
    fun createOnATagThisInventoryAlreadyHoldsIsRefusedWithoutACall() =
        runTest {
            val c = ctx()
            val out =
                CreateController("Drill", null, c.g.items, c.g.index, c.g.active)
                    .onResolution(c.here(c.s.itemA))
            assertEquals(RowStatus.Refused(RefusalReason.TagTaken(c.s.itemA.id)), out.status)
            assertEquals(c.s.itemA.id, out.itemId, "Open on the row opens the holder")
            assertTrue(
                c.g.server.requests
                    .isEmpty(),
            )
        }

    /**
     * Redesign 10.5, the owner's "I want the option to find the old one or create a new one. If i create a new
     * the old should not be found anymore." `CreateController` refused a trashed holder locally, with ZERO
     * requests, so this path could not be reached from the phone at all even after API #106 landed.
     */
    @Test
    fun createOnATrashedHoldersTagSendsTheRequestAndTakesTheTag() =
        runTest {
            val c = ctx()
            val tag =
                c.s.trashed.tags
                    .first()
            val out =
                CreateController("Drill", null, c.g.items, c.g.index, c.g.active)
                    .onResolution(c.trashedHere(c.s.trashed))
            assertEquals(RowStatus.Done, out.status)
            val created = assertIs<RowEffect.Created>(out.effects.single())
            assertEquals(
                listOf("POST"),
                c.g.server.requests
                    .map { it.method },
            )
            assertEquals(
                listOf(tag),
                c.g.server
                    .item(c.s.inventory.id, created.itemId)!!
                    .tags,
                "the new item holds the tag",
            )
            val old = c.g.server.item(c.s.inventory.id, c.s.trashed.id)!!
            assertTrue(tag !in old.tags, "the old should not be found anymore")
            assertTrue(old.deletedAt != null, "and it stays in the trash")
        }

    /**
     * The coordinator's product ruling on 10.5: one physical thing can carry an NFC id, a QR payload and a printed
     * number as three tags, and API #106 moves only the tags a write names. Creating on the scanned tag alone
     * left the old item findable by the other two — against "the old should not be found anymore".
     */
    @Test
    fun createOnATrashedHitCarriesEveryTagTheTrashedItemHolds() =
        runTest {
            val c = ctx()
            val inv = c.s.inventory.id
            val tags = listOf("e2e-nfc-3t", "TALDRO/e2e?three", "0042")
            val live = c.g.server.addItem(inv, "three tags", tags = tags)
            c.g.server.trashItem(inv, live.id)
            val trashed = c.g.server.item(inv, live.id)!!
            c.g.server.clearRequests()
            // Scanned by its QR payload, the second of the three.
            val r = Resolution.TrashedHere(tags[1], trashed, c.inventory)

            val out = CreateController("Drill", null, c.g.items, c.g.index, c.g.active).onResolution(r)

            assertEquals(RowStatus.Done, out.status)
            val sent =
                c
                    .requests("POST")
                    .single()
                    .body!!
                    .jsonObject["tags"]!!
                    .jsonArray
                    .map { it.jsonPrimitive.content }
            assertEquals(listOf(tags[1], tags[0], tags[2]), sent, "all three, the scanned one first")
            val created = assertIs<RowEffect.Created>(out.effects.single())
            val newItem = c.g.server.item(inv, created.itemId)!!
            assertEquals(tags.toSet(), newItem.tags.toSet())
            val oldItem = c.g.server.item(inv, live.id)!!
            assertTrue(oldItem.tags.isEmpty(), "the old one is found by none of them")
        }

    @Test
    fun createRefusedByTheServerCarriesDetailsItemId() =
        runTest {
            val c = ctx()
            val out =
                CreateController("Drill", null, c.g.items, c.g.index, c.g.active)
                    .onResolution(
                        Resolution.Unknown(
                            c.s.itemA.tags
                                .first(),
                        ),
                    )
            assertEquals(RowStatus.Refused(RefusalReason.TagTaken(c.s.itemA.id)), out.status)
            assertEquals(c.s.itemA.name, out.label, "the holder's name comes from the index")
            assertEquals(1, c.requests("POST").size)
        }

    @Test
    fun createRefusedByValidationIsNotRetryable() =
        runTest {
            val c = ctx()
            c.g.server.fail("POST", "/inventories/${c.s.inventory.id}/items", 422, "validation_failed")
            val out =
                CreateController("Drill", null, c.g.items, c.g.index, c.g.active)
                    .onResolution(Resolution.Unknown("e2e-new-9"))
            val failed = assertIs<RowStatus.Failed>(out.status)
            assertIs<TaldroError.Validation>(failed.error)
            assertTrue(!failed.retryable)
            assertNull(out.itemId)
        }

    @Test
    fun quantityClampsToTheApiLimitAndKeepsFromForUndo() =
        runTest {
            val c = ctx()
            val out =
                QuantityController(c.s.itemD.id, from = 1, to = 1_000_005, c.g.items, c.g.index, c.g.active)
                    .onResolution(c.here(c.s.itemD))
            assertEquals(RowStatus.Done, out.status)
            assertEquals(listOf(RowEffect.Quantity(c.s.itemD.id, 1, 1_000_000)), out.effects)
            val body =
                c
                    .requests("PATCH")
                    .single()
                    .body!!
                    .jsonObject
            assertEquals(setOf("quantity"), body.keys)
            assertEquals("1000000", body["quantity"]!!.jsonPrimitive.content)
        }

    @Test
    fun quantityWithNothingToChangeMakesNoCall() =
        runTest {
            val c = ctx()
            val out =
                QuantityController(c.s.itemD.id, from = 3, to = 3, c.g.items, c.g.index, c.g.active)
                    .onResolution(c.here(c.s.itemD))
            assertEquals(RowStatus.Done, out.status)
            assertTrue(out.effects.isEmpty())
            assertTrue(
                c.g.server.requests
                    .isEmpty(),
            )
        }

    @Test
    fun aViewerIsRefusedByEveryOneShotControllerWithoutACall() =
        runTest {
            val c = ctx()
            val viewer = c.g.server.addUser("viewer@example.com")
            c.g.server.addMember(c.s.inventory.id, viewer, "viewer")
            c.g.signedIn(viewer, c.s.inventory.id)
            c.g.server.clearRequests()
            for (build in controllers) {
                val out = build(c.g, c.s).onResolution(c.here(c.s.itemA))
                assertEquals(RowStatus.Refused(RefusalReason.Viewer), out.status)
            }
            assertTrue(
                c.g.server.requests
                    .isEmpty(),
                "403 is unreachable by design (6.7)",
            )
        }

    @Test
    fun theFactoryRebuildsEveryOneShotControllerFromItsRef() =
        runTest {
            val c = ctx()
            val refs =
                listOf(
                    JobRef.Move("i1", "p1"),
                    JobRef.Move("i1", null),
                    JobRef.Restore("i1"),
                    JobRef.Link("i1"),
                    JobRef.Create("n", null),
                    JobRef.Quantity("i1", 1, 2),
                )
            for (ref in refs) {
                assertEquals(
                    ref,
                    c.g.graph.controllers
                        .from(ref)
                        .ref,
                    ref.toString(),
                )
            }
        }
}
