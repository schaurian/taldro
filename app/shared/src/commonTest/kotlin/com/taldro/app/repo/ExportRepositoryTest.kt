package com.taldro.app.repo

import com.taldro.app.fake.TestGraph
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import com.taldro.app.platform.FileSink
import com.taldro.app.platform.RecordingSink
import io.ktor.client.plugins.HttpTimeoutConfig
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ExportRepositoryTest {
    @Test
    fun theArchiveReachesTheSinkInOrderAndProgressCountsBytes() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            // Larger than one 64 KiB read, so the body genuinely arrives in more than one chunk and
            // "progress is reported as the body arrives" is a claim this test can actually make.
            val body = ByteArray(200_000) { (it % 251).toByte() }
            g.server.respondBytes("GET", "/inventories/${home.id}/export", body)

            val repo = g.graph.exports
            val sink = RecordingSink()
            val seen = mutableListOf<Long>()

            val result = repo.export(sink) { seen += it }

            assertTrue(result is ApiResult.Ok, "$result")
            assertEquals(body.toList(), sink.bytes)
            assertTrue(sink.closed)
            assertEquals(body.size.toLong(), seen.last())
            assertTrue(seen.size > 1, "progress is reported as the body arrives, not once at the end")
            g.close()
        }

    @Test
    fun aRefusalLeavesNoHalfFileBehind() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            g.server.fail(
                "GET",
                "/inventories/${home.id}/export",
                status = 429,
                code = "rate_limited",
                message = "try again in 41s",
            )

            val repo = g.graph.exports
            val sink = RecordingSink()

            val result = repo.export(sink) {}

            assertTrue(result is ApiResult.Err, "$result")
            assertEquals("rate_limited", result.error.code)
            assertTrue(sink.abandoned, "a refused export deletes the document it had opened")
            assertTrue(sink.bytes.isEmpty())
            g.close()
        }

    /**
     * The download has no overall deadline and a one-minute stall limit, and nothing else changed its
     * deadline. Any overall deadline is a size limit in disguise: the old ten minutes failed every large
     * inventory on a phone connection. `DownloadTimeoutTest` proves the same rule on a real socket.
     * Mutation: restore `requestTimeoutMillis = 600_000` -> the first assertion fails.
     */
    @Test
    fun theDownloadHasNoOverallDeadlineOnlyAStallLimit() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            g.server.respondBytes("GET", "/inventories/${home.id}/export", ByteArray(16))

            g.graph.exports.export(RecordingSink()) {}
            g.graph.inventories.list()

            val sent = g.server.lastRequest("GET", "/inventories/${home.id}/export")
            assertEquals(HttpTimeoutConfig.INFINITE_TIMEOUT_MS, sent.requestTimeoutMillis)
            assertEquals(TaldroClient.DOWNLOAD_STALL_MS, sent.socketTimeoutMillis)
            val listed = g.server.lastRequest("GET", "/inventories")
            assertNotEquals(HttpTimeoutConfig.INFINITE_TIMEOUT_MS, listed.requestTimeoutMillis)
            assertNotEquals(TaldroClient.DOWNLOAD_STALL_MS, listed.socketTimeoutMillis)
            g.close()
        }

    /**
     * Closing is where a provider reports a file that did not make it. It must be a failed export with a
     * sentence, not an exception on the view model's scope -- and the half file must go.
     * Mutation: drop the catch in `ExportRepository.finish` -> the call throws.
     */
    @Test
    fun aCloseThatFailsIsAFailedSaveAndLeavesNoHalfFile() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@taldro.test")
            val home = g.server.addInventory("Home", owner)
            g.signedIn(owner, home.id)
            g.server.respondBytes("GET", "/inventories/${home.id}/export", ByteArray(16))
            val sink = FailingCloseSink()

            val result = g.graph.exports.export(sink) {}

            assertTrue(result is ApiResult.Err, "$result")
            assertEquals(ExportRepository.SAVE_FAILED, result.error.message)
            assertTrue(sink.abandoned, "a document whose close failed is deleted")
            g.close()
        }
}

/** A sink whose provider refuses the final commit, the way a full disk does. */
private class FailingCloseSink : FileSink {
    var abandoned = false

    override suspend fun write(
        chunk: ByteArray,
        length: Int,
    ) = Unit

    override suspend fun close(): Unit = throw FakeStorageFailure("no space left on device")

    override suspend fun abandon() {
        abandoned = true
    }
}

private class FakeStorageFailure(
    message: String,
) : Exception(message)
