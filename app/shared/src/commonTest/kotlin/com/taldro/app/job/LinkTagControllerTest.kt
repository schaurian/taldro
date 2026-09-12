package com.taldro.app.job

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.LookupMatch
import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.net.TaldroError
import com.taldro.app.scan.Resolution
import com.taldro.app.tape.RowEffect
import com.taldro.app.tape.RowStatus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Spec 5.7 LinkTagController and the read-modify-write rule of 5.8. */
class LinkTagControllerTest {
    private class Ctx(
        val g: TestGraph,
        val s: Seeded,
        val owner: FakeTaldroServer.FakeUser,
    ) {
        val inventory get() = g.active.current.value!!

        fun here(item: ItemDto) = Resolution.Here(item.tags.first(), item, inventory, elsewhere = emptyList())

        fun controller(itemId: String) = LinkTagController(itemId, g.items, g.index, g.active)
    }

    private suspend fun TestScope.ctx(): Ctx {
        // The index is on: a refused or failed row keeps the name the index holds for the item (5.7).
        val g = TestGraph(scheduler = testScheduler, forceNoIndex = false)
        val owner = g.server.addUser("owner@example.com")
        val s = g.server.seedInventory(owner)
        g.signedIn(owner, s.inventory.id)
        g.server.clearRequests()
        return Ctx(g, s, owner)
    }

    @Test
    fun linkingReadsTheItemImmediatelyBeforeItWritesTheTags() =
        runTest {
            val c = ctx()
            val out = c.controller(c.s.itemD.id).onResolution(Resolution.Unknown("e2e-new-link"))
            assertEquals(RowStatus.Done, out.status)
            assertEquals(listOf(RowEffect.Linked(c.s.itemD.id, "e2e-new-link")), out.effects)
            assertEquals(
                listOf("GET", "PATCH"),
                c.g.server.requests
                    .map { it.method },
            )
            val patch =
                c.g.server.requests
                    .last()
            assertEquals(setOf("tags"), patch.body!!.jsonObject.keys, "only tags; 5.8 forbids anything else")
            val sent =
                patch.body!!
                    .jsonObject["tags"]!!
                    .jsonArray
                    .map { it.jsonPrimitive.content }
            assertEquals(c.s.itemD.tags + "e2e-new-link", sent, "the union of the freshly fetched tags")
            assertTrue(
                c.g.server
                    .item(c.s.inventory.id, c.s.itemD.id)!!
                    .tags
                    .contains("e2e-new-link"),
            )
        }

    @Test
    fun aTagHeldByAnotherLiveItemIsRefusedLocallyWithTheHolder() =
        runTest {
            val c = ctx()
            val out = c.controller(c.s.itemD.id).onResolution(c.here(c.s.itemA))
            assertEquals(RowStatus.Refused(RefusalReason.TagTaken(c.s.itemA.id)), out.status)
            assertEquals(c.s.itemA.id, out.itemId, "Open goes to the holder")
            assertTrue(
                c.g.server.requests
                    .isEmpty(),
                "no call for a locally known conflict",
            )
        }

    @Test
    fun aTagAlreadyOnThisItemIsRefusedAlreadyThere() =
        runTest {
            val c = ctx()
            val out = c.controller(c.s.itemD.id).onResolution(c.here(c.s.itemD))
            assertEquals(RowStatus.Refused(RefusalReason.AlreadyThere), out.status)
            assertEquals(c.s.itemD.id, out.itemId)
            assertTrue(
                c.g.server.requests
                    .isEmpty(),
            )
        }

    @Test
    fun aTrashedHolderIsRefusedTagTaken() =
        runTest {
            val c = ctx()
            val trashed = c.s.trashed
            val r = Resolution.TrashedHere(trashed.tags.first(), trashed, c.inventory)
            val out = c.controller(c.s.itemD.id).onResolution(r)
            assertEquals(RowStatus.Refused(RefusalReason.TagTaken(trashed.id)), out.status)
            assertTrue(
                c.g.server.requests
                    .isEmpty(),
                "uniqueness holds across live and trashed rows",
            )
        }

    @Test
    fun aTagHeldInAnotherInventoryIsLinkedAnyway() =
        runTest {
            val c = ctx()
            val other = c.g.server.addInventory("other", c.owner)
            val foreign = c.g.server.addItem(other.id, "e2e other", tags = listOf("e2e-item-other"))
            val match = LookupMatch(inventory = other, item = foreign)

            val one = c.controller(c.s.itemD.id).onResolution(Resolution.Elsewhere("e2e-item-other", match))
            assertEquals(RowStatus.Done, one.status)
            assertEquals(listOf(RowEffect.Linked(c.s.itemD.id, "e2e-item-other")), one.effects)

            // A second tag, in two further inventories, because the first one is now held *here* by itemD:
            // re-linking it to a second local item is a real 409 rather than the case under test.
            val third = c.g.server.addInventory("third", c.owner)
            val matches =
                listOf(
                    LookupMatch(other, c.g.server.addItem(other.id, "e2e shared A", tags = listOf("e2e-shared"))),
                    LookupMatch(third, c.g.server.addItem(third.id, "e2e shared B", tags = listOf("e2e-shared"))),
                )
            val several =
                c
                    .controller(c.s.itemC.id)
                    .onResolution(Resolution.Several("e2e-shared", matches))
            assertEquals(RowStatus.Done, several.status, "tag uniqueness is per inventory (5.7)")
        }

    @Test
    fun serverTagTakenIsRefusedWithDetailsItemId() =
        runTest {
            val c = ctx()
            c.g.server.fail(
                method = "PATCH",
                pathPrefix = "/inventories/${c.s.inventory.id}/items/",
                status = 409,
                code = "tag_taken",
                details =
                    buildJsonObject {
                        put("tag", "e2e-race")
                        put("item_id", c.s.itemA.id)
                    },
            )
            val out = c.controller(c.s.itemD.id).onResolution(Resolution.Unknown("e2e-race"))
            assertEquals(RowStatus.Refused(RefusalReason.TagTaken(c.s.itemA.id)), out.status)
            assertEquals(c.s.itemA.id, out.itemId)
            assertEquals(
                listOf("GET", "PATCH"),
                c.g.server.requests
                    .map { it.method },
            )
        }

    @Test
    fun aViewerIsRefusedWithoutACall() =
        runTest {
            val c = ctx()
            val viewer = c.g.server.addUser("viewer@example.com")
            c.g.server.addMember(c.s.inventory.id, viewer, "viewer")
            c.g.signedIn(viewer, c.s.inventory.id)
            c.g.server.clearRequests()
            val out = c.controller(c.s.itemD.id).onResolution(Resolution.Unknown("e2e-viewer"))
            assertEquals(RowStatus.Refused(RefusalReason.Viewer), out.status)
            assertTrue(
                c.g.server.requests
                    .isEmpty(),
            )
        }

    @Test
    fun aTransportFailureOnTheWriteIsRetryable() =
        runTest {
            val c = ctx()
            c.g.server.failNetwork("PATCH", "/inventories/${c.s.inventory.id}/items/")
            val out = c.controller(c.s.itemD.id).onResolution(Resolution.Unknown("e2e-net"))
            val failed = assertIs<RowStatus.Failed>(out.status)
            assertIs<TaldroError.Network>(failed.error)
            assertTrue(failed.retryable)
            assertTrue(out.effects.isEmpty())
            assertEquals(c.s.itemD.name, out.label, "the index name survives a failure")
        }

    @Test
    fun aFailedResolutionFailsTheRowWithoutACall() =
        runTest {
            val c = ctx()
            val error = TaldroError.Timeout(status = 408, message = "timed out", requestId = "r2")
            val out = c.controller(c.s.itemD.id).onResolution(Resolution.Failed("e2e-x", error, guess = null))
            assertEquals(RowStatus.Failed(error, retryable = true), out.status)
            assertTrue(
                c.g.server.requests
                    .isEmpty(),
            )
        }
}
