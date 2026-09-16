package com.taldro.app.platform

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** An in-memory sink, and the contract every platform sink keeps: bytes in order, `length` honoured. */
class RecordingSink : FileSink {
    val bytes = mutableListOf<Byte>()
    var closed = false
    var abandoned = false

    override suspend fun write(
        chunk: ByteArray,
        length: Int,
    ) {
        bytes += chunk.take(length)
    }

    override suspend fun close() {
        closed = true
    }

    override suspend fun abandon() {
        abandoned = true
    }
}

class FileSinkContractTest {
    @Test
    fun aSinkWritesOnlyTheLengthItIsGiven() =
        runTest {
            val sink = RecordingSink()
            sink.write(byteArrayOf(1, 2, 3, 4), 2)
            sink.close()
            assertEquals(listOf<Byte>(1, 2), sink.bytes)
            assertEquals(true, sink.closed)
        }
}
