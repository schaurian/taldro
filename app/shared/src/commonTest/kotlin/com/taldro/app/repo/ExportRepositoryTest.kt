package com.taldro.app.repo

import com.taldro.app.fake.TestGraph
import com.taldro.app.net.ApiResult
import com.taldro.app.platform.RecordingSink
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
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
}
