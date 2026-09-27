package com.taldro.app.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.cancellation.CancellationException

actual fun exportArchives(): ExportArchives = ZipExportArchives

/**
 * A handle whose platform stream can be read directly. The picker's `ContentHandle` is one; a test's
 * in-memory source is not, and goes through [HandleStream].
 */
internal interface StreamBacked {
    val stream: InputStream
}

private const val CHUNK = 64 * 1024

/** Local file header, and the optional data descriptor that follows an entry of unknown length. */
private const val LOCAL_HEADER = 0x04034b50L
private const val CENTRAL_HEADER = 0x02014b50L
private const val DESCRIPTOR = 0x08074b50L

/** A size of `0xFFFFFFFF` in a local header means "read it from the ZIP64 record instead". */
private const val ZIP64_MARK = 0xFFFFFFFFL
private const val ZIP64_EXTRA = 0x0001
private const val STORED = 0
private const val DEFLATED = 8
private const val HAS_DESCRIPTOR = 1 shl 3

internal object ZipExportArchives : ExportArchives {
    override fun open(handle: FileHandle): ArchiveReader = ZipArchiveReader(handle)

    override fun manifestOnly(manifest: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST_ENTRY))
            zip.write(manifest)
            zip.closeEntry()
        }
        return out.toByteArray()
    }
}

/**
 * One pass over an export, local header by local header.
 *
 * **Not `ZipInputStream`, and not `ZipFile`.** `ZipFile` reads the central directory and would need the
 * whole export copied out of the `content://` document into the app's storage first -- gigabytes, for a
 * restore that is already a copy. `ZipInputStream` streams, but it cannot read what this API writes:
 * `async_zip` emits `inventory.json` with a **ZIP64 data descriptor** -- `0xFFFFFFFF` sizes in the local
 * header, a placeholder ZIP64 extra field, and eight-byte sizes after the compressed data -- and
 * `ZipInputStream` reads that trailer as the four-byte kind and dies with "invalid entry size" on the
 * very first entry. Measured on the real fixture in e2e run 20260922T230437Z, where every import of a
 * genuine export answered "That file is not a zip archive."
 *
 * So the headers are parsed here: 30 bytes, the name, the extra field, then either an entry whose length
 * the header gives or a deflated one that ends when the inflater says so, with the descriptor read in the
 * width the header asked for. Every entry is checked against its CRC-32, and nothing larger than the
 * caller holds is ever kept -- only skipped, so the entry after it still starts in the right place.
 */
private class ZipArchiveReader(
    private val handle: FileHandle,
) : ArchiveReader {
    private val source =
        PushbackInputStream((handle as? StreamBacked)?.stream ?: HandleStream(handle), CHUNK)
    private var closed = false
    private var ended = false

    override suspend fun next(maxBytes: Int): ArchiveEntry? =
        withContext(Dispatchers.IO) {
            if (ended) null else unreadable { entry(maxBytes) }
        }

    override suspend fun close() {
        if (closed) return
        closed = true
        withContext(NonCancellable + Dispatchers.IO) { runCatching { source.close() } }
        handle.close()
    }

    private fun entry(maxBytes: Int): ArchiveEntry? {
        // The central directory's signature, or a file that was never a zip: either way, no more entries.
        if (word() != LOCAL_HEADER) {
            ended = true
            return null
        }
        val header = exactly(LOCAL_REST)
        val flag = u16(header, FLAG_AT)
        val method = u16(header, METHOD_AT)
        val crc = u32(header, CRC_AT)
        var compressed = u32(header, CSIZE_AT)
        var plain = u32(header, USIZE_AT)
        val name = exactly(u16(header, NAME_LENGTH_AT)).decodeToString()
        val extra = exactly(u16(header, EXTRA_LENGTH_AT))
        val zip64 = compressed == ZIP64_MARK || plain == ZIP64_MARK
        if (zip64) {
            zip64Sizes(extra)?.let { (declaredPlain, declaredCompressed) ->
                plain = declaredPlain
                compressed = declaredCompressed
            }
        }
        // A ZIP64 size is eight bytes read into a signed Long: one with the top bit set is negative, slips
        // under the cap below, and would reach `ByteArray(-1)`. A file is refused for it, never trusted.
        if (plain < 0 || compressed < 0) throw ArchiveUnreadable("$name declares a size it cannot have")
        if (flag and HAS_DESCRIPTOR != 0) return deflatedUntilItEnds(name, method, maxBytes, zip64)
        if (plain > maxBytes || compressed > maxBytes) {
            skip(compressed)
            return ArchiveEntry(name, null)
        }
        val raw = exactly(compressed.toInt())
        val bytes = if (method == STORED) raw else inflate(raw, plain.toInt(), name)
        verify(name, crc, bytes)
        return ArchiveEntry(name, bytes)
    }

    /**
     * An entry whose local header declares no length: the inflater decides where it ends, and the data
     * descriptor after it carries the CRC and the sizes -- eight bytes each when the header said ZIP64.
     */
    private fun deflatedUntilItEnds(
        name: String,
        method: Int,
        maxBytes: Int,
        zip64: Boolean,
    ): ArchiveEntry {
        if (method != DEFLATED) throw ArchiveUnreadable("$name has no size and is not deflated")
        val inflated = inflateUntilItEnds(name, maxBytes)
        checkDigest(name, descriptor(zip64), inflated.digest)
        return ArchiveEntry(name, inflated.bytes)
    }

    /** [bytes] is null when the entry was larger than the caller holds; [digest] covers all of it either way. */
    private class Inflated(
        val bytes: ByteArray?,
        val digest: Long,
    )

    private fun inflateUntilItEnds(
        name: String,
        maxBytes: Int,
    ): Inflated {
        val inflater = Inflater(true)
        val out = ByteArrayOutputStream(CHUNK)
        val input = ByteArray(CHUNK)
        val into = ByteArray(CHUNK)
        val digest = CRC32()
        var fed = 0
        var over = false
        try {
            while (!inflater.finished()) {
                if (inflater.needsInput()) fed = fill(inflater, input, name)
                val n = step(inflater, into, name)
                digest.update(into, 0, n)
                over = over || out.size() + n > maxBytes
                if (!over) out.write(into, 0, n)
            }
            giveBack(inflater, input, fed)
        } finally {
            inflater.end()
        }
        return Inflated(if (over) null else out.toByteArray(), digest.value)
    }

    private fun fill(
        inflater: Inflater,
        input: ByteArray,
        name: String,
    ): Int {
        val n = source.read(input)
        if (n < 0) throw ArchiveUnreadable("the file ends inside $name")
        inflater.setInput(input, 0, n)
        return n
    }

    private fun step(
        inflater: Inflater,
        into: ByteArray,
        name: String,
    ): Int {
        val n =
            try {
                inflater.inflate(into)
            } catch (malformed: DataFormatException) {
                throw ArchiveUnreadable(malformed.message ?: "$name is not deflated data", malformed)
            }
        if (n == 0 && !inflater.finished() && !inflater.needsInput()) {
            throw ArchiveUnreadable("$name could not be read from the file")
        }
        return n
    }

    /** What the inflater did not consume is the descriptor's first bytes: hand them back. */
    private fun giveBack(
        inflater: Inflater,
        input: ByteArray,
        fed: Int,
    ) {
        val left = inflater.remaining
        if (left > 0) source.unread(input, fed - left, left)
    }

    /**
     * The trailer of a descriptor entry: an optional signature, the CRC, then the two sizes -- four bytes
     * each, or eight when the entry is ZIP64.
     *
     * The local header's ZIP64 marker is a hint and not the answer: `async_zip`, which writes this API's
     * exports, marks the header `0xFFFFFFFF` and then writes a FOUR-byte descriptor carrying `0xFFFFFFFF`
     * twice, leaving the real sizes to the central directory. Reading eight bytes there ate the next
     * entry's header, and every photograph of a real export came back "could not be read from the file"
     * (e2e run 20260923T001655Z). So after the first pair the stream is asked where it is: at the next
     * record, the descriptor was the narrow kind and is already behind us.
     */
    private fun descriptor(zip64: Boolean): Long {
        var first = word()
        if (first == DESCRIPTOR) first = word()
        exactly(SIZES)
        if (zip64 && !atRecordBoundary()) exactly(SIZES)
        return first
    }

    /** True when the next four bytes begin a record -- or when there are no more bytes at all. */
    private fun atRecordBoundary(): Boolean {
        val four = ByteArray(4)
        var at = 0
        while (at < four.size) {
            val n = source.read(four, at, four.size - at)
            if (n < 0) break
            at += n
        }
        if (at == 0) return true
        source.unread(four, 0, at)
        if (at < four.size) return true
        val signature = u32(four, 0)
        return signature == LOCAL_HEADER || signature == CENTRAL_HEADER
    }

    /** The ZIP64 extended information field: the uncompressed size, then the compressed one. */
    private fun zip64Sizes(extra: ByteArray): Pair<Long, Long>? {
        var at = 0
        while (at + EXTRA_HEADER <= extra.size) {
            val id = u16(extra, at)
            val size = u16(extra, at + 2)
            if (id == ZIP64_EXTRA && size >= ZIP64_SIZES && at + EXTRA_HEADER + ZIP64_SIZES <= extra.size) {
                return u64(extra, at + EXTRA_HEADER) to u64(extra, at + EXTRA_HEADER + 8)
            }
            at += EXTRA_HEADER + size
        }
        return null
    }

    private fun inflate(
        raw: ByteArray,
        plain: Int,
        name: String,
    ): ByteArray {
        val inflater = Inflater(true)
        return try {
            inflater.setInput(raw)
            val out = ByteArray(plain)
            var at = 0
            while (at < plain && !inflater.finished()) {
                val n = inflater.inflate(out, at, plain - at)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                at += n
            }
            if (at != plain) throw ArchiveUnreadable("$name is $at bytes, not the $plain it declares")
            out
        } catch (malformed: DataFormatException) {
            throw ArchiveUnreadable(malformed.message ?: "$name is not deflated data", malformed)
        } finally {
            inflater.end()
        }
    }

    private fun verify(
        name: String,
        crc: Long,
        bytes: ByteArray,
    ) = checkDigest(name, crc, CRC32().apply { update(bytes) }.value)

    /** A zero CRC is what a header that defers to its descriptor writes, and is not a claim to check. */
    private fun checkDigest(
        name: String,
        crc: Long,
        digest: Long,
    ) {
        if (crc != 0L && crc != digest) throw ArchiveUnreadable("$name is damaged")
    }

    private fun skip(count: Long) {
        var left = count
        val bin = ByteArray(CHUNK)
        while (left > 0) {
            val n = source.read(bin, 0, minOf(left, CHUNK.toLong()).toInt())
            if (n < 0) throw ArchiveUnreadable("the file ends inside an entry")
            left -= n
        }
    }

    /** The next four bytes as a little-endian signature; `-1` at the end of the file. */
    private fun word(): Long {
        val four = ByteArray(4)
        var at = 0
        while (at < 4) {
            val n = source.read(four, at, 4 - at)
            if (n < 0) return -1
            at += n
        }
        return u32(four, 0)
    }

    private fun exactly(count: Int): ByteArray {
        val bytes = ByteArray(count)
        var at = 0
        while (at < count) {
            val n = source.read(bytes, at, count - at)
            if (n < 0) throw ArchiveUnreadable("the file ends inside an entry header")
            at += n
        }
        return bytes
    }

    private fun u16(
        bytes: ByteArray,
        at: Int,
    ): Int = (bytes[at].toInt() and 0xff) or ((bytes[at + 1].toInt() and 0xff) shl 8)

    private fun u32(
        bytes: ByteArray,
        at: Int,
    ): Long = (u16(bytes, at).toLong()) or (u16(bytes, at + 2).toLong() shl 16)

    private fun u64(
        bytes: ByteArray,
        at: Int,
    ): Long = u32(bytes, at) or (u32(bytes, at + 4) shl 32)

    /**
     * Every failure of a read is the file's, and a sentence: an I/O error, and -- defence in depth -- any
     * runtime exception, because the bytes being parsed are whoever made the file's and a crash the
     * checks above missed must still be a refusal, never the process dying (no caller up to the view
     * model catches more than [ArchiveUnreadable]). A provider's `SecurityException` for a revoked grant
     * is one such. Cancellation is not a failure and goes through untouched.
     */
    @Suppress("TooGenericExceptionCaught")
    private inline fun <T> unreadable(read: () -> T): T =
        try {
            read()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: IOException) {
            throw ArchiveUnreadable(failure.message ?: "the file is not a zip archive", failure)
        } catch (failure: RuntimeException) {
            throw ArchiveUnreadable("the file is not a zip archive", failure)
        }

    private companion object {
        /** The local file header after its signature, and the offsets into it. */
        const val LOCAL_REST = 26
        const val FLAG_AT = 2
        const val METHOD_AT = 4
        const val CRC_AT = 10
        const val CSIZE_AT = 14
        const val USIZE_AT = 18
        const val NAME_LENGTH_AT = 22
        const val EXTRA_LENGTH_AT = 24
        const val EXTRA_HEADER = 4

        /** The two size fields of a data descriptor, four bytes each; a ZIP64 one has two such pairs. */
        const val SIZES = 8
        const val ZIP64_SIZES = 16
    }
}

/** [FileHandle] as a blocking stream, for a handle that is not [StreamBacked]. Only ever read on `Dispatchers.IO`. */
private class HandleStream(
    private val handle: FileHandle,
) : InputStream() {
    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xff
    }

    override fun read(
        b: ByteArray,
        off: Int,
        len: Int,
    ): Int {
        if (len == 0) return 0
        val chunk = ByteArray(len)
        val n = runBlocking { handle.read(chunk) }
        if (n > 0) chunk.copyInto(b, off, 0, n)
        return n
    }
}
