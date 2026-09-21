package com.taldro.app.platform

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The in-memory handle every import test reads from, and the contract both real actuals owe.
 * The mirror of `RecordingSink` in `FileSinkContractTest`.
 */
class RecordingSource(
    private val bytes: ByteArray,
    override val name: String = "home-2026-09-18.zip",
) : FileHandle {
    private var offset = 0
    var closed = false
        private set

    override val size: Long get() = bytes.size.toLong()

    override suspend fun read(into: ByteArray): Int {
        if (offset >= bytes.size) return -1
        val n = minOf(into.size, bytes.size - offset)
        bytes.copyInto(into, 0, offset, offset + n)
        offset += n
        return n
    }

    override suspend fun close() {
        closed = true
    }
}

class FileHandleContractTest {
    @Test
    fun aHandleReadsEveryByteOnceAndThenSaysMinusOne() =
        runTest {
            val source = RecordingSource(ByteArray(10) { it.toByte() })
            val buffer = ByteArray(4)
            val out = mutableListOf<Byte>()
            while (true) {
                val n = source.read(buffer)
                if (n < 0) break
                assertTrue(n <= buffer.size, "a handle never fills past the buffer it was given")
                repeat(n) { out.add(buffer[it]) }
            }
            assertEquals((0..9).map { it.toByte() }, out)
            assertEquals(-1, source.read(buffer), "the end stays the end")
            assertEquals(10L, source.size)
        }

    @Test
    fun closingIsIdempotentAndObservable() =
        runTest {
            val source = RecordingSource(ByteArray(0))
            source.close()
            source.close()
            assertTrue(source.closed)
        }
}
