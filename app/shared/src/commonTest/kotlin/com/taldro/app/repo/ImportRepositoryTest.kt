package com.taldro.app.repo

import com.taldro.app.api.generated.models.ImportSummary
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.importSummaryJson
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import com.taldro.app.platform.RecordingSource
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ImportRepositoryTest {
    /** A signed-in graph. The canned answer replaces the model, so the inventory is only the sign-in's. */
    private suspend fun signedIn(g: TestGraph): TestGraph {
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        return g.signedIn(owner, home.id)
    }

    @Test
    fun theArchiveGoesUpAsAZipAndTheSummaryComesBack() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            signedIn(g)
            g.server.respond("POST", "/inventories/import", 201, importSummaryJson("inv-new", "Home", 12, 3, 1))
            // Larger than one 64 KiB chunk, so the body genuinely goes up in more than one piece and
            // "the bytes arrive untouched" is a claim about the chunking and not about one write.
            val bytes = ByteArray(200_000) { (it % 251).toByte() }

            val result = g.graph.imports.import(RecordingSource(bytes))

            val ok = assertIs<ApiResult.Ok<ImportSummary>>(result)
            assertEquals("inv-new", ok.value.inventory.id)
            assertEquals(12L, ok.value.items)
            assertEquals(3L, ok.value.photos)
            assertEquals(1L, ok.value.trashed)
            // The body is the archive, byte for byte, and it went as a zip.
            val sent = g.server.lastRequest("POST", "/inventories/import")
            assertContentEquals(bytes, sent.bodyBytes, "the picked file's bytes go up untouched")
            assertEquals("application/zip", sent.contentType)
            g.close()
        }

    /**
     * The deadlines nest outward: the API's import deadline is 600 s and the UI proxy's 620 s, so the
     * client's must be the outermost of the three. And it is THIS call's alone -- a client-wide change would
     * kill a stalled request nothing else in the app is willing to wait eleven minutes for.
     */
    @Test
    fun theImportGetsItsOwnElevenMinutesAndNoOtherCallDoes() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            signedIn(g)
            g.server.respond("POST", "/inventories/import", 201, importSummaryJson("inv-new", "Home", 1, 0, 0))

            g.graph.imports.import(RecordingSource(ByteArray(8)))
            g.graph.inventories.list()

            val imported = g.server.lastRequest("POST", "/inventories/import")
            val listed = g.server.lastRequest("GET", "/inventories")
            assertTrue(
                TaldroClient.UPLOAD_TIMEOUT_MS > 600_000L,
                "the client's deadline must be outside the API's 600 s, not inside it",
            )
            assertEquals(TaldroClient.UPLOAD_TIMEOUT_MS, imported.requestTimeoutMillis)
            assertNotEquals(
                TaldroClient.UPLOAD_TIMEOUT_MS,
                listed.requestTimeoutMillis,
                "only the import waits eleven minutes; every other call keeps the client-wide 30 s",
            )
            g.close()
        }

    @Test
    fun aFailureIsTheApisOwnErrorAndTheHandleIsClosedAnyway() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            signedIn(g)
            g.server.fail("POST", "/inventories/import", 422, "validation_failed", "bad archive")
            val source = RecordingSource(ByteArray(4))

            val result = g.graph.imports.import(source)

            val err = assertIs<ApiResult.Err>(result)
            assertEquals("validation_failed", err.error.code)
            assertTrue(source.closed, "the file is closed whether the import worked or not")
            g.close()
        }
}
