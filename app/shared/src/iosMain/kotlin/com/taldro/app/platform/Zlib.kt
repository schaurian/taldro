@file:OptIn(ExperimentalForeignApi::class)

package com.taldro.app.platform

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.free
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.posix.memcpy
import platform.posix.memset
import platform.zlib.Z_BUF_ERROR
import platform.zlib.Z_DEFAULT_COMPRESSION
import platform.zlib.Z_DEFAULT_STRATEGY
import platform.zlib.Z_DEFLATED
import platform.zlib.Z_FINISH
import platform.zlib.Z_NO_FLUSH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.crc32
import platform.zlib.deflate
import platform.zlib.deflateBound
import platform.zlib.deflateEnd
import platform.zlib.deflateInit2_
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2_
import platform.zlib.z_stream
import platform.zlib.zlibVersion

/**
 * The system zlib, which is what `java.util.zip` is on Android: raw deflate (no zlib header, window bits
 * `-15`) is what a zip entry holds, and `crc32` is the checksum every entry carries. Everything else of the
 * zip format is parsed in Kotlin (`ExportArchive.ios.kt`), exactly as the Android reader does.
 */
private const val RAW_WINDOW = -15
private const val MEM_LEVEL = 8

/** The CRC-32 of [length] bytes of [bytes] from [from], continuing [crc] (0 to start). */
internal fun crc32Of(
    crc: Long,
    bytes: ByteArray,
    from: Int = 0,
    length: Int = bytes.size - from,
): Long {
    if (length == 0) return crc
    return bytes.usePinned { pinned ->
        crc32(crc.convert(), pinned.addressOf(from).reinterpret(), length.convert()).toLong()
    }
}

private fun version(): String? = zlibVersion()?.toKString()

/** [bytes] deflated raw, in one call: a manifest fits in memory by the time it is sent. */
internal fun deflateRaw(bytes: ByteArray): ByteArray {
    val stream = nativeHeap.alloc<z_stream>()
    try {
        memset(stream.ptr, 0, sizeOf<z_stream>().convert())
        val init =
            deflateInit2_(
                stream.ptr,
                Z_DEFAULT_COMPRESSION,
                Z_DEFLATED,
                RAW_WINDOW,
                MEM_LEVEL,
                Z_DEFAULT_STRATEGY,
                version(),
                sizeOf<z_stream>().toInt(),
            )
        check(init == Z_OK) { "zlib refused to start deflating ($init)" }
        try {
            val bound = deflateBound(stream.ptr, bytes.size.convert()).toInt()
            val out = nativeHeap.allocArray<UByteVar>(bound)
            try {
                val rc =
                    if (bytes.isEmpty()) {
                        stream.next_in = null
                        stream.avail_in = 0u
                        stream.next_out = out
                        stream.avail_out = bound.convert()
                        deflate(stream.ptr, Z_FINISH)
                    } else {
                        bytes.usePinned { pinned ->
                            stream.next_in = pinned.addressOf(0).reinterpret()
                            stream.avail_in = bytes.size.convert()
                            stream.next_out = out
                            stream.avail_out = bound.convert()
                            deflate(stream.ptr, Z_FINISH)
                        }
                    }
                check(rc == Z_STREAM_END) { "zlib did not finish deflating ($rc)" }
                return out.readBytes(bound - stream.avail_out.toInt())
            } finally {
                nativeHeap.free(out)
            }
        } finally {
            deflateEnd(stream.ptr)
        }
    } finally {
        nativeHeap.free(stream)
    }
}

/**
 * A streaming raw inflater over native buffers: zlib keeps pointers into its input between calls, so the
 * input lives on the native heap and not in a pinned `ByteArray` that would move once unpinned.
 *
 * [feed] hands it up to [capacity] bytes; [step] inflates as much as one output buffer holds and says how
 * much it made; [pending] is how many fed bytes it has not consumed yet -- the caller's source advances by
 * exactly what was consumed, so the bytes after the end of the stream are still where the next record is
 * read from (the job `Inflater.remaining` and `unread` do on Android).
 */
internal class RawInflater(
    val capacity: Int,
) {
    private val stream = nativeHeap.alloc<z_stream>()
    private val input: CPointer<UByteVar> = nativeHeap.allocArray(capacity)
    private val output: CPointer<UByteVar> = nativeHeap.allocArray(capacity)
    private var ended = false

    var finished: Boolean = false
        private set

    init {
        memset(stream.ptr, 0, sizeOf<z_stream>().convert())
        val init = inflateInit2_(stream.ptr, RAW_WINDOW, version(), sizeOf<z_stream>().toInt())
        if (init != Z_OK) {
            release()
            throw ArchiveUnreadable("zlib refused to start inflating ($init)")
        }
    }

    val pending: Int get() = stream.avail_in.toInt()

    fun feed(
        bytes: ByteArray,
        from: Int,
        count: Int,
    ) {
        require(count in 1..capacity) { "feed $count of $capacity" }
        bytes.usePinned { memcpy(input, it.addressOf(from), count.convert()) }
        stream.next_in = input
        stream.avail_in = count.convert()
    }

    /** Inflates into the output buffer; the bytes made are copied into [into] from 0 and counted. */
    fun step(
        into: ByteArray,
        name: String,
    ): Int {
        require(into.size >= capacity)
        stream.next_out = output
        stream.avail_out = capacity.convert()
        val rc = inflate(stream.ptr, Z_NO_FLUSH)
        val made = capacity - stream.avail_out.toInt()
        when (rc) {
            Z_STREAM_END -> finished = true
            Z_OK -> Unit
            // No progress was possible: fine when the input ran out, fatal when there was input to use.
            Z_BUF_ERROR -> if (pending > 0) throw ArchiveUnreadable("$name could not be read from the file")
            else -> throw ArchiveUnreadable(stream.msg?.toKString() ?: "$name is not deflated data")
        }
        if (made > 0) output.readBytes(made).copyInto(into)
        return made
    }

    fun end() {
        if (ended) return
        ended = true
        inflateEnd(stream.ptr)
        release()
    }

    private fun release() {
        nativeHeap.free(input)
        nativeHeap.free(output)
        nativeHeap.free(stream)
    }
}
