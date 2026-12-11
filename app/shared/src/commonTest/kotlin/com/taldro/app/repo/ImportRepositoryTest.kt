package com.taldro.app.repo

import com.taldro.app.api.generated.models.ImportSummary
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.importSummaryJson
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ImportRepositoryTest {
    @Test
    fun theManifestZipGoesUpUntouchedAndTheIdMapComesBack() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            g.signedIn(owner, g.server.addInventory("Home", owner).id)
            g.server.respond(
                "POST",
                "/inventories/import",
                201,
                importSummaryJson("inv-new", "Home", 12, 0, 1, ids = mapOf("arc-a" to "itm-a")),
            )
            // Larger than one 64 KiB chunk, so "the bytes arrive untouched" is about the chunking.
            val bytes = ByteArray(200_000) { (it % 251).toByte() }

            val ok = assertIs<ApiResult.Ok<ImportSummary>>(g.graph.imports.import(bytes))
            assertEquals(mapOf("arc-a" to "itm-a"), ok.value.ids)
            val sent = g.server.lastRequest("POST", "/inventories/import")
            assertContentEquals(bytes, sent.bodyBytes)
            assertEquals("application/zip", sent.contentType)
            g.close()
        }

    /** The deadlines nest outward (decided question 16): the API 600 s, the proxy 620 s, this call 660 s. */
    @Test
    fun theImportGetsItsOwnElevenMinutesAndNoOtherCallDoes() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            g.signedIn(owner, g.server.addInventory("Home", owner).id)
            g.server.respond("POST", "/inventories/import", 201, importSummaryJson("inv-new", "Home", 1, 0, 0))

            g.graph.imports.import(ByteArray(8))
            g.graph.inventories.list()

            assertTrue(TaldroClient.UPLOAD_TIMEOUT_MS > 600_000L)
            val sent = g.server.lastRequest("POST", "/inventories/import")
            assertEquals(TaldroClient.UPLOAD_TIMEOUT_MS, sent.requestTimeoutMillis)
            // No byte comes back until the import is done: the read gap is the deadline, not OkHttp's 10 s.
            assertEquals(TaldroClient.UPLOAD_TIMEOUT_MS, sent.socketTimeoutMillis)
            val listed = g.server.lastRequest("GET", "/inventories")
            assertNotEquals(TaldroClient.UPLOAD_TIMEOUT_MS, listed.requestTimeoutMillis)
            g.close()
        }

    @Test
    fun theImageStateReadsEveryLivePage() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val made = g.server.addInventory("Restored", owner)
            val a = g.server.addItem(made.id, "Box", withImage = true)
            val b = g.server.addItem(made.id, "Lamp")
            val c = g.server.addItem(made.id, "Old chair", withImage = true)
            g.server.trashItem(made.id, c.id)
            val d = g.server.addItem(made.id, "Kettle")
            g.signedIn(owner, made.id)

            val state = ImportRepository(g.graph.client, page = 2).imageState(made.id)

            assertEquals(ApiResult.Ok(mapOf(a.id to true, b.id to false, d.id to false), null), state)
            assertEquals(2, g.server.count("GET", "/inventories/${made.id}/items"), "three live items at two a page")
            g.close()
        }

    /** A photograph is `image` and nothing else: the generated `UpdateItem` would null the rest and move the item. */
    @Test
    fun aPhotographGoesUpAsAPatchOfTheImageAlone() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val made = g.server.addInventory("Restored", owner)
            val box = g.server.addItem(made.id, "Box")
            val inside = g.server.addItem(made.id, "Lamp", parentId = box.id)
            g.signedIn(owner, made.id)

            val result = g.graph.imports.upload(made.id, inside.id, byteArrayOf(1, 2, 3), "image/png")

            assertIs<ApiResult.Ok<Unit>>(result)
            val sent = g.server.lastRequest("PATCH", "/inventories/${made.id}/items/${inside.id}")
            assertEquals(setOf("image"), sent.body!!.jsonObject.keys)
            assertEquals(box.id, g.server.item(made.id, inside.id)!!.parentId, "the item did not move")
            assertTrue(g.server.item(made.id, inside.id)!!.image != null)
            g.close()
        }
}
