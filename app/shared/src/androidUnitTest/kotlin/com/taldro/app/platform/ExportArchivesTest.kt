package com.taldro.app.platform

import com.taldro.app.repo.ExportProblem
import com.taldro.app.repo.ExportRead
import com.taldro.app.repo.readExport
import kotlinx.coroutines.test.runTest
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class ExportArchivesTest {
    private val manifest = """{"format":"taldro-export","version":1}""".encodeToByteArray()
    private val photo = ByteArray(300) { (it * 7).toByte() }

    /** An export as the API writes one: the manifest deflated, then a photograph stored. */
    private fun export(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST_ENTRY))
            zip.write(manifest)
            zip.closeEntry()
            val stored =
                ZipEntry("images/a.png").apply {
                    method = ZipEntry.STORED
                    size = photo.size.toLong()
                    compressedSize = photo.size.toLong()
                    crc = CRC32().apply { update(photo) }.value
                }
            zip.putNextEntry(stored)
            zip.write(photo)
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    @Test
    fun anExportIsReadEntryByEntryInFileOrder() =
        runTest {
            val reader = exportArchives().open(RecordingSource(export()))
            val first = reader.next(1024)!!
            assertEquals(MANIFEST_ENTRY, first.name)
            assertContentEquals(manifest, first.bytes)
            val second = reader.next(1024)!!
            assertEquals("images/a.png", second.name)
            assertContentEquals(photo, second.bytes)
            assertNull(reader.next(1024), "and then the end")
            reader.close()
        }

    /** A photograph over the cap is named, so the loop can count it, and never held. */
    @Test
    fun anEntryLargerThanTheCallerHoldsIsNamedButNotRead() =
        runTest {
            val reader = exportArchives().open(RecordingSource(export()))
            reader.next(1024)
            val big = reader.next(100)!!
            assertEquals("images/a.png", big.name)
            assertNull(big.bytes)
            assertNull(reader.next(1024))
            reader.close()
        }

    @Test
    fun aFileThatIsNotAZipHasNoEntries() =
        runTest {
            val reader = exportArchives().open(RecordingSource("hello, not a zip".encodeToByteArray()))
            assertNull(reader.next(1024))
            reader.close()
        }

    /** The import's request body: `inventory.json` alone, deflated, byte for byte. */
    @Test
    fun theRequestBodyHoldsTheManifestAloneByteForByte() {
        val body = exportArchives().manifestOnly(manifest)
        ZipInputStream(ByteArrayInputStream(body)).use { zip ->
            val entry = zip.nextEntry!!
            assertEquals(MANIFEST_ENTRY, entry.name)
            assertEquals(ZipEntry.DEFLATED, entry.method)
            assertContentEquals(manifest, zip.readBytes())
            assertNull(zip.nextEntry, "inventory.json alone")
        }
    }

    @Test
    fun closingClosesTheHandleAndIsIdempotent() =
        runTest {
            val source = RecordingSource(export())
            val reader = exportArchives().open(source)
            reader.close()
            reader.close()
            assertTrue(source.closed)
        }

    /**
     * The archive the API really writes (`async_zip`, export design "The file"): `inventory.json`
     * deflated behind a **ZIP64 data descriptor** -- `0xFFFFFFFF` sizes in the local header, a
     * placeholder ZIP64 extra field, and the sizes after the compressed data -- then a stored photograph
     * whose sizes the header does give. Built by hand because no JDK writer emits this shape.
     *
     * [wideDescriptor] picks the trailer: `async_zip` writes the four-byte kind carrying `0xFFFFFFFF`
     * twice (the default here, byte for byte what this API sends), a strict ZIP64 writer the eight-byte
     * kind. A reader that assumes either one is wrong about half the world's exports.
     */
    private fun zip64Export(wideDescriptor: Boolean = false): ByteArray {
        val body = deflate(manifest)
        val out = ByteArrayOutputStream()
        out.write(le32(0x04034b50L))
        out.write(le16(45))
        // Bit 3: the sizes come after the data. Bit 11: the name is UTF-8.
        out.write(le16(0x0808))
        out.write(le16(8))
        out.write(le16(0))
        out.write(le16(0))
        out.write(le32(0L))
        out.write(le32(0xFFFFFFFFL))
        out.write(le32(0xFFFFFFFFL))
        out.write(le16(MANIFEST_ENTRY.length))
        out.write(le16(20))
        out.write(MANIFEST_ENTRY.encodeToByteArray())
        out.write(le16(0x0001))
        out.write(le16(16))
        out.write(ByteArray(16))
        out.write(body)
        out.write(le32(0x08074b50L))
        out.write(le32(CRC32().apply { update(manifest) }.value))
        if (wideDescriptor) {
            out.write(le64(body.size.toLong()))
            out.write(le64(manifest.size.toLong()))
        } else {
            // What `async_zip` writes: a four-byte descriptor whose sizes are the ZIP64 marker itself.
            out.write(le32(0xFFFFFFFFL))
            out.write(le32(0xFFFFFFFFL))
        }

        out.write(le32(0x04034b50L))
        out.write(le16(20))
        out.write(le16(0x0800))
        out.write(le16(0))
        out.write(le16(0))
        out.write(le16(0))
        out.write(le32(CRC32().apply { update(photo) }.value))
        out.write(le32(photo.size.toLong()))
        out.write(le32(photo.size.toLong()))
        out.write(le16("images/a.png".length))
        out.write(le16(0))
        out.write("images/a.png".encodeToByteArray())
        out.write(photo)
        return out.toByteArray()
    }

    private fun deflate(bytes: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        deflater.setInput(bytes)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(256)
        while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
        deflater.end()
        return out.toByteArray()
    }

    private fun le16(value: Int) = byteArrayOf(value.toByte(), (value shr 8).toByte())

    private fun le32(value: Long) = ByteArray(4) { ((value shr (it * 8)) and 0xff).toByte() }

    private fun le64(value: Long) = ByteArray(8) { ((value shr (it * 8)) and 0xff).toByte() }

    /**
     * The one that matters: an export from this API reads, and `ZipInputStream` -- what this module used
     * before e2e run 20260922T230437Z proved it wrong -- does not.
     */
    @Test
    fun theApisOwnZip64ManifestIsReadWhereZipInputStreamCannot() =
        runTest {
            val export = zip64Export()
            val platform =
                runCatching {
                    ZipInputStream(ByteArrayInputStream(export)).use { zip ->
                        zip.nextEntry
                        zip.readBytes()
                    }
                }.getOrNull()
            assertNotEquals(
                manifest.toList(),
                platform?.toList(),
                "java.util.zip cannot read a ZIP64 data descriptor; this reader exists because of it",
            )

            for (wide in listOf(false, true)) {
                val reader = exportArchives().open(RecordingSource(zip64Export(wide)))
                val first = reader.next(1024)!!
                assertEquals(MANIFEST_ENTRY, first.name, "wideDescriptor=$wide")
                assertContentEquals(manifest, first.bytes, "wideDescriptor=$wide")
                val second = reader.next(1024)!!
                assertEquals("images/a.png", second.name, "wideDescriptor=$wide")
                assertContentEquals(photo, second.bytes, "wideDescriptor=$wide")
                assertNull(reader.next(1024), "and then the end")
                reader.close()
            }
        }

    /** A manifest over the cap is named and skipped -- and the photograph after it still starts in the right place. */
    @Test
    fun aZip64EntryOverTheCapIsNamedAndTheOneAfterItStillReads() =
        runTest {
            val reader = exportArchives().open(RecordingSource(zip64Export()))
            val big = reader.next(8)!!
            assertEquals(MANIFEST_ENTRY, big.name)
            assertNull(big.bytes)
            val second = reader.next(1024)!!
            assertEquals("images/a.png", second.name)
            assertContentEquals(photo, second.bytes)
            reader.close()
        }

    /** A damaged entry is a sentence, never silently the wrong bytes. */
    @Test
    fun anEntryWhoseBytesDoNotMatchItsChecksumIsRefused() =
        runTest {
            // The last byte of the file is the last byte of the stored photograph.
            val damaged = zip64Export().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
            val reader = exportArchives().open(RecordingSource(damaged))
            val failure =
                runCatching {
                    while (reader.next(1024) != null) Unit
                }.exceptionOrNull()
            assertTrue(failure is ArchiveUnreadable, "got $failure")
            reader.close()
        }

    // ------------------------------------------------------------------ hostile archives (#281)

    /**
     * One local entry whose header says ZIP64 and whose extra field declares [plain] and [compressed] --
     * eight bytes each, so any Long, the negative ones included -- followed by [data] as the file holds it.
     */
    private fun zip64Entry(
        name: String,
        plain: Long,
        compressed: Long,
        data: ByteArray,
        method: Int = 8,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(le32(0x04034b50L))
        out.write(le16(45))
        out.write(le16(0x0800))
        out.write(le16(method))
        out.write(le16(0))
        out.write(le16(0))
        out.write(le32(0L))
        out.write(le32(0xFFFFFFFFL))
        out.write(le32(0xFFFFFFFFL))
        out.write(le16(name.length))
        out.write(le16(20))
        out.write(name.encodeToByteArray())
        out.write(le16(0x0001))
        out.write(le16(16))
        out.write(le64(plain))
        out.write(le64(compressed))
        out.write(data)
        return out.toByteArray()
    }

    /** Every entry of [bytes], and what reading them threw -- null when the file read to its end. */
    private suspend fun readAll(
        bytes: ByteArray,
        maxBytes: Int = 1024,
    ): Throwable? {
        val reader = exportArchives().open(RecordingSource(bytes))
        return try {
            runCatching { while (reader.next(maxBytes) != null) Unit }.exceptionOrNull()
        } finally {
            reader.close()
        }
    }

    /**
     * Every cause under [failure]. The whole chain, not `cause`: in a debug build kotlinx.coroutines' stack
     * trace recovery rethrows a COPY of an exception from `withContext` whose cause is the original.
     */
    private fun causes(failure: Throwable?): List<Throwable> =
        generateSequence(failure?.cause) { it.cause }.take(MAX_CHAIN).toList()

    /**
     * A refusal the reader made itself: [ArchiveUnreadable] with no runtime exception anywhere under it --
     * one would mean the last-resort conversion in `unreadable { }` caught a crash a check had missed.
     */
    private fun isRefusedAtTheSource(failure: Throwable?): Boolean =
        failure is ArchiveUnreadable && causes(failure).none { it is RuntimeException }

    private fun assertRefusedAtTheSource(
        failure: Throwable?,
        case: String,
    ) = assertTrue(isRefusedAtTheSource(failure), "$case: got $failure after ${causes(failure)}")

    /** MUST-RUN. The reviewer's first case: `ByteArray(-1)` from a manifest whose ZIP64 compressed size is -1. */
    @Test
    fun aNegativeZip64CompressedSizeOnTheManifestIsRefusedNotACrash() =
        runTest {
            val hostile =
                zip64Entry(MANIFEST_ENTRY, plain = manifest.size.toLong(), compressed = -1, data = deflate(manifest))
            assertRefusedAtTheSource(readAll(hostile, MAX_MANIFEST), "compressed -1")
            val reader = exportArchives().open(RecordingSource(hostile))
            assertEquals(ExportRead.Refused(ExportProblem.NOT_A_ZIP), readExport(reader), "the person's sentence")
            reader.close()
        }

    /** MUST-RUN. The reviewer's second case: a negative uncompressed size, which `inflate` would allocate. */
    @Test
    fun aNegativeZip64UncompressedSizeIsRefusedNotACrash() =
        runTest {
            val body = deflate(manifest)
            val hostile = zip64Entry(MANIFEST_ENTRY, plain = -1, compressed = body.size.toLong(), data = body)
            assertRefusedAtTheSource(readAll(hostile, MAX_MANIFEST), "plain -1")
        }

    /** MUST-RUN. The reviewer's third case: a photograph after a sound manifest, its compressed size -2. */
    @Test
    fun aPhotographWithANegativeCompressedSizeIsRefusedNotACrash() =
        runTest {
            val hostile =
                exportArchives().manifestOnly(manifest).let { zip ->
                    // The manifest's local entry alone: drop the central directory the JDK writer appends.
                    zip.copyOf(localEntriesEnd(zip))
                } + zip64Entry("images/a.png", plain = photo.size.toLong(), compressed = -2, data = photo, method = 0)
            val reader = exportArchives().open(RecordingSource(hostile))
            assertEquals(MANIFEST_ENTRY, reader.next(MAX_MANIFEST)!!.name)
            val failure = runCatching { reader.next(MAX_PHOTO) }.exceptionOrNull()
            reader.close()
            assertRefusedAtTheSource(failure, "photo compressed -2")
        }

    /** A ZIP64 field whose length claims sixteen bytes the extra field does not hold. */
    @Test
    fun aZip64ExtraFieldShorterThanItClaimsIsRefusedNotACrash() =
        runTest {
            val entry = zip64Entry(MANIFEST_ENTRY, plain = 1, compressed = 1, data = ByteArray(1))
            // Extra length 20 -> 8: the field's header still says 16 bytes follow, and only 4 do.
            val nameEnd = 30 + MANIFEST_ENTRY.length
            entry[28] = 8
            val hostile = entry.copyOf(nameEnd + 8) + entry.copyOfRange(nameEnd + 20, entry.size)
            assertRefusedAtTheSource(readAll(hostile, MAX_MANIFEST), "short zip64 extra")
        }

    /** A provider that throws mid-read -- a revoked grant is a `SecurityException` -- is a sentence. */
    @Test
    fun aRuntimeFailureOfTheFileIsASentenceNotACrash() =
        runTest {
            val reader = exportArchives().open(ThrowingSource(SecurityException("permission revoked")))
            val failure = runCatching { reader.next(1024) }.exceptionOrNull()
            assertIs<ArchiveUnreadable>(failure, "got $failure")
            assertTrue(causes(failure).any { it is SecurityException }, "under ${causes(failure)}")
        }

    /** ...but cancellation is not a failure of the file, and is never turned into one. */
    @Test
    fun cancellationGoesThroughTheReaderUntouched() =
        runTest {
            val reader = exportArchives().open(ThrowingSource(CancellationException("the person left")))
            val failure = runCatching { reader.next(1024) }.exceptionOrNull()
            assertIs<CancellationException>(failure, "got $failure")
        }

    /**
     * MUST-RUN. The API's `a_thousand_malformed_archives_are_all_sentences_and_none_is_a_crash`, for this
     * reader: a seeded corpus of truncations, bit flips, and hostile sizes -- 32-bit and ZIP64, huge,
     * negative, the marker itself -- on every size field of every shape of export this reader takes.
     * Every case reads to its end or is [ArchiveUnreadable], refused by a check and not by the safety net.
     */
    @Test
    fun aThousandMalformedArchivesAreAllSentencesAndNoneIsACrash() =
        runTest {
            val cases = malformedCorpus()
            assertTrue(cases.size >= 1000, "corpus is ${cases.size}")
            val crashes = mutableListOf<String>()
            for ((index, case) in cases.withIndex()) {
                val maxBytes = if (index % 2 == 0) 1024 else MAX_PHOTO
                val failure = readAll(case.second, maxBytes)
                if (failure != null && !isRefusedAtTheSource(failure)) {
                    crashes += "${case.first}: $failure after ${causes(failure)}"
                }
            }
            if (crashes.isNotEmpty()) fail("${crashes.size} of ${cases.size} crashed, e.g. ${crashes.take(5)}")
        }

    private val hostile32 = listOf(0xFFFFFFFFL, 0xFFFFFFFEL, 0x80000000L, 0x7FFFFFFFL, 0L, 1L)
    private val hostile64 = listOf(-1L, -2L, Long.MIN_VALUE, Long.MAX_VALUE, 0x80000000L, 0xFFFFFFFFL, 0x7FFFFFFFL, 0L)

    private fun malformedCorpus(): List<Pair<String, ByteArray>> {
        val random = Random(20260925)
        val bases =
            listOf(
                "jdk" to export(),
                "zip64" to zip64Export(),
                "zip64-wide" to zip64Export(wideDescriptor = true),
                "zip64-stored" to
                    zip64Entry(MANIFEST_ENTRY, manifest.size.toLong(), manifest.size.toLong(), manifest, 0),
            )
        return bases.flatMap { (base, bytes) ->
            truncations(base, bytes) + hostileSizes(base, bytes, zip64 = base != "jdk") + noise(base, bytes, random)
        }
    }

    private fun truncations(
        base: String,
        bytes: ByteArray,
    ) = (0 until bytes.size).map { "$base cut at $it" to bytes.copyOf(it) }

    /** Every hostile value on every size field: the local header's two, and the ZIP64 extra's two and both at once. */
    private fun hostileSizes(
        base: String,
        bytes: ByteArray,
        zip64: Boolean,
    ): List<Pair<String, ByteArray>> {
        val header =
            listOf(18, 22).flatMap { field ->
                hostile32.map { "$base @$field=$it" to overwrite(bytes, le32(it), field) }
            }
        if (!zip64) return header
        val extra = 30 + MANIFEST_ENTRY.length + 4
        val single =
            listOf(extra, extra + 8).flatMap { field ->
                hostile64.map { "$base zip64@$field=$it" to overwrite(bytes, le64(it), field) }
            }
        val both =
            hostile64.map {
                "$base zip64 both=$it" to overwrite(overwrite(bytes, le64(it), extra), le64(it), extra + 8)
            }
        return header + single + both
    }

    /** Seeded bit flips, and hostile eight-byte words at random places. */
    private fun noise(
        base: String,
        bytes: ByteArray,
        random: Random,
    ): List<Pair<String, ByteArray>> {
        val flips =
            (0 until 150).map { n ->
                val flipped = bytes.copyOf()
                repeat(1 + random.nextInt(8)) {
                    val at = random.nextInt(flipped.size)
                    flipped[at] = (flipped[at].toInt() xor (1 shl random.nextInt(8))).toByte()
                }
                "$base flip #$n" to flipped
            }
        val words =
            (0 until 100).map { n ->
                val at = random.nextInt(bytes.size - 8)
                "$base word #$n@$at" to overwrite(bytes, le64(hostile64[random.nextInt(hostile64.size)]), at)
            }
        return flips + words
    }

    private fun overwrite(
        bytes: ByteArray,
        word: ByteArray,
        at: Int,
    ) = bytes.copyOf().also { word.copyInto(it, at) }

    /** Where a JDK-written zip's central directory starts: its first `PK\u0001\u0002`. */
    private fun localEntriesEnd(zip: ByteArray): Int =
        (0..zip.size - 4).first {
            zip[it] == 0x50.toByte() && zip[it + 1] == 0x4b.toByte() && zip[it + 2] == 1.toByte() &&
                zip[it + 3] == 2.toByte()
        }

    /** A handle whose every read throws [failure]. */
    private class ThrowingSource(
        private val failure: Throwable,
    ) : FileHandle {
        override val name: String = "hostile.zip"
        override val size: Long = -1

        override suspend fun read(into: ByteArray): Int = throw failure

        override suspend fun close() = Unit
    }

    private companion object {
        const val MAX_MANIFEST = 32 * 1024 * 1024
        const val MAX_PHOTO = 10 * 1024 * 1024
        const val MAX_CHAIN = 8
    }
}
