package com.taldro.app.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

actual fun exportArchives(): ExportArchives = IosExportArchives

private const val CHUNK = 64 * 1024

private const val LOCAL_HEADER = 0x04034b50L
private const val CENTRAL_HEADER = 0x02014b50L
private const val END_OF_CENTRAL = 0x06054b50L
private const val DESCRIPTOR = 0x08074b50L
private const val ZIP64_MARK = 0xFFFFFFFFL
private const val ZIP64_EXTRA = 0x0001
private const val STORED = 0
private const val DEFLATED = 8
private const val HAS_DESCRIPTOR = 1 shl 3

/** The local file header after its signature, and the offsets into it. */
private const val LOCAL_REST = 26
private const val FLAG_AT = 2
private const val METHOD_AT = 4
private const val CRC_AT = 10
private const val CSIZE_AT = 14
private const val USIZE_AT = 18
private const val NAME_LENGTH_AT = 22
private const val EXTRA_LENGTH_AT = 24
private const val EXTRA_HEADER = 4

/** The two size fields of a data descriptor, four bytes each; a ZIP64 one has two such pairs. */
private const val SIZES = 8
private const val ZIP64_SIZES = 16

/** "Version needed to extract" 2.0: deflate. MS-DOS date 1980-01-01 00:00, so the body is the same every time. */
private const val VERSION_20 = 20
private const val DOS_DATE_1980 = 0x0021

/**
 * The iOS twin of Android's `ZipExportArchives`, on the system zlib (`Zlib.kt`): the same single pass over
 * local headers -- ZIP64 data descriptors of both widths, CRC checks, over-cap entries skipped and never
 * held, every failure a sentence -- and the same request body, `inventory.json` alone and deflated.
 */
internal object IosExportArchives : ExportArchives {
    override fun open(handle: FileHandle): ArchiveReader = IosZipReader(handle)

    /**
     * Local header with the CRC and both sizes in it (no data descriptor), the central directory, and the
     * end record: the plainest zip there is, which the API's `async_zip`, `java.util.zip` and this file's
     * own reader all read. Deterministic -- a fixed 1980 timestamp -- so a test can pin it byte for byte.
     */
    override fun manifestOnly(manifest: ByteArray): ByteArray {
        val body = deflateRaw(manifest)
        val crc = crc32Of(0, manifest)
        val name = MANIFEST_ENTRY.encodeToByteArray()
        val out = LittleEndian()
        out.u32(LOCAL_HEADER)
        out.u16(VERSION_20)
        out.u16(0)
        out.u16(DEFLATED)
        out.u16(0)
        out.u16(DOS_DATE_1980)
        out.u32(crc)
        out.u32(body.size.toLong())
        out.u32(manifest.size.toLong())
        out.u16(name.size)
        out.u16(0)
        out.bytes(name)
        out.bytes(body)
        val central = out.size
        out.u32(CENTRAL_HEADER)
        out.u16(VERSION_20)
        out.u16(VERSION_20)
        out.u16(0)
        out.u16(DEFLATED)
        out.u16(0)
        out.u16(DOS_DATE_1980)
        out.u32(crc)
        out.u32(body.size.toLong())
        out.u32(manifest.size.toLong())
        out.u16(name.size)
        // Extra length, comment length, disk number, internal attributes.
        out.u16(0)
        out.u16(0)
        out.u16(0)
        out.u16(0)
        // External attributes, then the local header's offset.
        out.u32(0)
        out.u32(0)
        out.bytes(name)
        val centralSize = out.size - central
        out.u32(END_OF_CENTRAL)
        out.u16(0)
        out.u16(0)
        out.u16(1)
        out.u16(1)
        out.u32(centralSize.toLong())
        out.u32(central.toLong())
        out.u16(0)
        return out.toByteArray()
    }
}

private class LittleEndian {
    private val parts = ArrayList<ByteArray>()
    var size = 0
        private set

    fun u16(value: Int) = bytes(byteArrayOf(value.toByte(), (value shr 8).toByte()))

    fun u32(value: Long) = bytes(ByteArray(4) { ((value shr (it * 8)) and 0xff).toByte() })

    fun bytes(value: ByteArray) {
        parts += value
        size += value.size
    }

    fun toByteArray(): ByteArray {
        val all = ByteArray(size)
        var at = 0
        parts.forEach {
            it.copyInto(all, at)
            at += it.size
        }
        return all
    }
}

/**
 * A window onto a [FileHandle]: [ensure] tops it up to at least `k` bytes (or what is left of the file),
 * and readers take from `buffer[pos until limit]`. Nothing is ever handed back -- the inflater is fed from
 * this window and [pos] advances only by what it consumed, so the bytes after a deflated stream are still
 * here for the descriptor (Android needs a `PushbackInputStream` for the same thing).
 */
private class Window(
    private val handle: FileHandle,
) {
    val buffer = ByteArray(2 * CHUNK)
    private val scratch = ByteArray(CHUNK)
    var pos = 0
    var limit = 0
    private var eof = false

    val available: Int get() = limit - pos

    /** At least [k] (at most [CHUNK]) bytes in the window, unless the file ends first; answers how many there are. */
    suspend fun ensure(k: Int): Int {
        if (available >= k || eof) return available
        if (pos > 0) {
            buffer.copyInto(buffer, 0, pos, limit)
            limit -= pos
            pos = 0
        }
        while (limit < k) {
            val n = handle.read(scratch)
            if (n < 0) {
                eof = true
                break
            }
            scratch.copyInto(buffer, limit, 0, n)
            limit += n
        }
        return available
    }
}

private class IosZipReader(
    private val handle: FileHandle,
) : ArchiveReader {
    private val window = Window(handle)
    private var closed = false
    private var ended = false

    override suspend fun next(maxBytes: Int): ArchiveEntry? =
        withContext(Dispatchers.IO) {
            if (ended) null else unreadable { entry(maxBytes) }
        }

    override suspend fun close() {
        if (closed) return
        closed = true
        handle.close()
    }

    private suspend fun entry(maxBytes: Int): ArchiveEntry? {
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
        // An eight-byte ZIP64 size with its top bit set is negative: refused, never allocated.
        if (plain < 0 || compressed < 0) throw ArchiveUnreadable("$name declares a size it cannot have")
        if (flag and HAS_DESCRIPTOR != 0) return deflatedUntilItEnds(name, method, maxBytes, zip64)
        if (plain > maxBytes || compressed > maxBytes) {
            skip(compressed)
            return ArchiveEntry(name, null)
        }
        val raw = exactly(compressed.toInt())
        val bytes = if (method == STORED) raw else inflateKnown(raw, plain.toInt(), name)
        checkDigest(name, crc, crc32Of(0, bytes))
        return ArchiveEntry(name, bytes)
    }

    private suspend fun deflatedUntilItEnds(
        name: String,
        method: Int,
        maxBytes: Int,
        zip64: Boolean,
    ): ArchiveEntry {
        if (method != DEFLATED) throw ArchiveUnreadable("$name has no size and is not deflated")
        val inflater = RawInflater(CHUNK)
        val into = ByteArray(CHUNK)
        val parts = ArrayList<ByteArray>()
        var held = 0
        var over = false
        var digest = 0L
        try {
            while (!inflater.finished) {
                if (inflater.pending == 0) feedFromWindow(inflater, name)
                val before = inflater.pending
                val made = inflater.step(into, name)
                window.pos += before - inflater.pending
                digest = crc32Of(digest, into, 0, made)
                over = over || held + made > maxBytes
                if (!over && made > 0) parts += into.copyOf(made)
                if (!over) held += made
            }
        } finally {
            inflater.end()
        }
        checkDigest(name, descriptor(zip64), digest)
        return ArchiveEntry(name, if (over) null else join(parts, held))
    }

    private suspend fun feedFromWindow(
        inflater: RawInflater,
        name: String,
    ) {
        val n = window.ensure(1)
        if (n <= 0) throw ArchiveUnreadable("the file ends inside $name")
        inflater.feed(window.buffer, window.pos, minOf(n, CHUNK))
    }

    /** An entry whose header gives both sizes: [raw] inflated to exactly [plain] bytes, or refused. */
    private fun inflateKnown(
        raw: ByteArray,
        plain: Int,
        name: String,
    ): ByteArray {
        val inflater = RawInflater(CHUNK)
        val out = ByteArray(plain)
        val into = ByteArray(CHUNK)
        var at = 0
        var fed = 0
        try {
            while (at < plain && !inflater.finished) {
                if (inflater.pending == 0 && fed >= raw.size) break
                if (inflater.pending == 0) fed += feedFrom(inflater, raw, fed)
                val made = inflater.step(into, name)
                val take = minOf(made, plain - at)
                into.copyInto(out, at, 0, take)
                at += take
            }
        } finally {
            inflater.end()
        }
        if (at != plain) throw ArchiveUnreadable("$name is $at bytes, not the $plain it declares")
        return out
    }

    /**
     * The trailer of a descriptor entry: an optional signature, the CRC, then the two sizes -- four bytes
     * each, or eight when the entry is ZIP64. `async_zip` marks the header ZIP64 and then writes the
     * FOUR-byte kind, so after the first pair the stream is asked whether it is already at the next record
     * (Android's e2e run 20260923T001655Z, where assuming the wide kind ate the next header).
     */
    private suspend fun descriptor(zip64: Boolean): Long {
        var first = word()
        if (first == DESCRIPTOR) first = word()
        exactly(SIZES)
        if (zip64 && !atRecordBoundary()) exactly(SIZES)
        return first
    }

    private suspend fun atRecordBoundary(): Boolean {
        val n = window.ensure(4)
        if (n < 4) return true
        val signature = u32(window.buffer, window.pos)
        return signature == LOCAL_HEADER || signature == CENTRAL_HEADER
    }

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

    /** A zero CRC is what a header that defers to its descriptor writes, and is not a claim to check. */
    private fun checkDigest(
        name: String,
        crc: Long,
        digest: Long,
    ) {
        if (crc != 0L && crc != digest) throw ArchiveUnreadable("$name is damaged")
    }

    private suspend fun skip(count: Long) {
        var left = count
        while (left > 0) {
            val n = window.ensure(1)
            if (n <= 0) throw ArchiveUnreadable("the file ends inside an entry")
            val take = minOf(left, n.toLong()).toInt()
            window.pos += take
            left -= take
        }
    }

    /** The next four bytes as a little-endian signature; `-1` at the end of the file. */
    private suspend fun word(): Long {
        if (window.ensure(4) < 4) return -1
        val value = u32(window.buffer, window.pos)
        window.pos += 4
        return value
    }

    private suspend fun exactly(count: Int): ByteArray {
        val bytes = ByteArray(count)
        var at = 0
        while (at < count) {
            val n = window.ensure(1)
            if (n <= 0) throw ArchiveUnreadable("the file ends inside an entry header")
            val take = minOf(n, count - at)
            window.buffer.copyInto(bytes, at, window.pos, window.pos + take)
            window.pos += take
            at += take
        }
        return bytes
    }

    /**
     * Every failure of a read is the file's, and a sentence -- as on Android: any exception the checks
     * above did not turn into [ArchiveUnreadable] themselves is converted here, because the bytes are
     * whoever made the file's and no caller up to the view model catches more. Cancellation goes through.
     */
    @Suppress("TooGenericExceptionCaught")
    private inline fun <T> unreadable(read: () -> T): T =
        try {
            read()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (refused: ArchiveUnreadable) {
            throw refused
        } catch (failure: Exception) {
            throw ArchiveUnreadable("the file is not a zip archive", failure)
        }
}

/** The next chunk of [raw] from [fed] into [inflater]; answers how many bytes that was. */
private fun feedFrom(
    inflater: RawInflater,
    raw: ByteArray,
    fed: Int,
): Int {
    val n = minOf(CHUNK, raw.size - fed)
    inflater.feed(raw, fed, n)
    return n
}

private fun join(
    parts: List<ByteArray>,
    size: Int,
): ByteArray {
    val all = ByteArray(size)
    var at = 0
    parts.forEach {
        it.copyInto(all, at)
        at += it.size
    }
    return all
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
