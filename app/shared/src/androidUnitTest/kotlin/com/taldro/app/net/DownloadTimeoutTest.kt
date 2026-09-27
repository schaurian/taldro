package com.taldro.app.net

import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `download`'s deadline, on the engine the phone uses and a real socket, with the stall limit shrunk
 * from a minute to [STALL_MS] so the rule runs in a second: a body that keeps arriving completes however
 * long it takes in total, and a body that stops arriving fails soon after it stops.
 *
 * Mutation: drop `socketTimeoutMillis` from `download` -> the stalled body waits for the server to hang
 * up, and `aStalledBodyFailsSoonAfterItStops` fails on the elapsed time.
 */
class DownloadTimeoutTest {
    /**
     * One HTTP/1.1 response, chunked: [chunks] chunks of [CHUNK] bytes [gapMillis] apart, then the end --
     * or, with [stallAfter], silence after that many chunks until [SILENCE_MS] have passed.
     */
    private fun serve(
        chunks: Int,
        gapMillis: Long,
        stallAfter: Int? = null,
    ): Int {
        val server = ServerSocket(0)
        thread(isDaemon = true) {
            server.use {
                it.accept().use { socket ->
                    val input = socket.getInputStream()
                    val seen = StringBuilder()
                    while (!seen.endsWith("\r\n\r\n")) {
                        val b = input.read()
                        if (b < 0) return@thread
                        seen.append(b.toChar())
                    }
                    val out = socket.getOutputStream()
                    out.write(
                        "HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\nTransfer-Encoding: chunked\r\n\r\n"
                            .toByteArray(),
                    )
                    out.flush()
                    repeat(chunks) { n ->
                        if (n == stallAfter) {
                            Thread.sleep(SILENCE_MS)
                            return@thread
                        }
                        out.write("${CHUNK.toString(HEX)}\r\n".toByteArray())
                        out.write(ByteArray(CHUNK) { 7 })
                        out.write("\r\n".toByteArray())
                        out.flush()
                        Thread.sleep(gapMillis)
                    }
                    out.write("0\r\n\r\n".toByteArray())
                    out.flush()
                }
            }
        }
        return server.localPort
    }

    private fun client(port: Int) =
        TaldroClient(
            MutableStateFlow("http://127.0.0.1:$port"),
            { "tal_test" },
            OkHttp.create(),
            debug = false,
            downloadStallMillis = STALL_MS,
        )

    @Test
    fun aSlowButSteadyBodyCompletesWhateverItTakesInTotal() =
        runBlocking {
            // Twelve gaps of 150 ms: four and a half stall limits in total, never one in a row.
            val port = serve(chunks = 12, gapMillis = 150)
            var received = 0

            val result = client(port).download("inventories/inv/export") { _, n -> received += n }

            assertTrue(result is ApiResult.Ok, "$result")
            assertEquals(12 * CHUNK, received)
        }

    @Test
    fun aStalledBodyFailsSoonAfterItStops() =
        runBlocking {
            val port = serve(chunks = 12, gapMillis = 50, stallAfter = 2)
            val started = System.nanoTime()

            val result = client(port).download("inventories/inv/export") { _, _ -> }

            val tookMillis = (System.nanoTime() - started) / 1_000_000
            assertTrue(result is ApiResult.Err, "$result")
            assertTrue(
                tookMillis < SILENCE_MS / 2,
                "a stalled download took $tookMillis ms to fail: it waited for the server, not the stall limit",
            )
        }

    private companion object {
        const val STALL_MS = 500L
        const val SILENCE_MS = 8_000L
        const val CHUNK = 1024
        const val HEX = 16
    }
}
