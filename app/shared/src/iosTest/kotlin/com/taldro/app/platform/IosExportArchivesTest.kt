package com.taldro.app.platform

import com.taldro.app.repo.ExportProblem
import com.taldro.app.repo.ExportRead
import com.taldro.app.repo.readExport
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Android's `ExportArchivesTest`, case for case, against the iOS reader and writer -- with the archives
 * built by the Android side's own tools: [JDK_EXPORT] is what `java.util.zip.ZipOutputStream` writes for
 * that test's `export()` (generated once with the JDK, timestamps pinned to 0), and [zip64Export] is the
 * byte layout `async_zip` sends, built the same way the Android test builds it.
 */
class IosExportArchivesTest {
    private val manifest = """{"format":"taldro-export","version":1}""".encodeToByteArray()
    private val photo = ByteArray(300) { (it * 7).toByte() }

    private fun export(): ByteArray = JDK_EXPORT.hexToByteArray()

    @Test
    fun anExportWrittenByJavaUtilZipIsReadEntryByEntryInFileOrder() =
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

    /**
     * MUST-RUN. The import's request body: `inventory.json` alone, deflated, with a CRC, sizes, a central
     * directory and an end record that agree -- every field a strict reader (`java.util.zip.ZipFile`, the
     * API's `async_zip`) checks -- and the manifest back byte for byte through the reader.
     */
    @Test
    fun theRequestBodyHoldsTheManifestAloneByteForByte() =
        runTest {
            val body = exportArchives().manifestOnly(manifest)
            val name = MANIFEST_ENTRY.encodeToByteArray()
            assertEquals(0x04034b50L, u32(body, 0), "local header")
            assertEquals(8, u16(body, 8), "deflated")
            val crc = u32(body, 14)
            val compressed = u32(body, 18).toInt()
            assertEquals(manifest.size.toLong(), u32(body, 22), "plain size")
            assertEquals(name.size, u16(body, 26))
            assertContentEquals(name, body.copyOfRange(30, 30 + name.size))
            assertEquals(crc32Of(0, manifest), crc, "the CRC of the manifest")
            val central = 30 + name.size + compressed
            assertEquals(0x02014b50L, u32(body, central), "central directory right after the data")
            assertEquals(crc, u32(body, central + 16))
            assertEquals(compressed.toLong(), u32(body, central + 20))
            assertEquals(manifest.size.toLong(), u32(body, central + 24))
            assertEquals(0L, u32(body, central + 42), "the entry is at offset 0")
            val end = body.size - 22
            assertEquals(0x06054b50L, u32(body, end), "end record")
            assertEquals(1, u16(body, end + 10), "one entry")
            assertEquals((end - central).toLong(), u32(body, end + 12), "central directory size")
            assertEquals(central.toLong(), u32(body, end + 16), "central directory offset")

            val reader = exportArchives().open(RecordingSource(body))
            val only = reader.next(1024)!!
            assertEquals(MANIFEST_ENTRY, only.name)
            assertContentEquals(manifest, only.bytes)
            assertNull(reader.next(1024), "inventory.json alone")
            reader.close()
        }

    /** A manifest bigger than one inflate buffer, and an empty one, both round-trip. */
    @Test
    fun aLargeAndAnEmptyManifestRoundTrip() =
        runTest {
            val random = Random(7)
            val large = ByteArray(300_000) { "abcdefghij"[random.nextInt(10)].code.toByte() }
            for (bytes in listOf(large, ByteArray(0))) {
                val reader = exportArchives().open(RecordingSource(exportArchives().manifestOnly(bytes)))
                assertContentEquals(bytes, reader.next(1_000_000)!!.bytes, "size ${bytes.size}")
                reader.close()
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

    private fun zip64Export(wideDescriptor: Boolean = false): ByteArray {
        val body = deflateRaw(manifest)
        val out = Bytes()
        out.u32(0x04034b50L)
        out.u16(45)
        out.u16(0x0808)
        out.u16(8)
        out.u16(0)
        out.u16(0)
        out.u32(0L)
        out.u32(0xFFFFFFFFL)
        out.u32(0xFFFFFFFFL)
        out.u16(MANIFEST_ENTRY.length)
        out.u16(20)
        out.add(MANIFEST_ENTRY.encodeToByteArray())
        out.u16(0x0001)
        out.u16(16)
        out.add(ByteArray(16))
        out.add(body)
        out.u32(0x08074b50L)
        out.u32(crc32Of(0, manifest))
        if (wideDescriptor) {
            out.u64(body.size.toLong())
            out.u64(manifest.size.toLong())
        } else {
            out.u32(0xFFFFFFFFL)
            out.u32(0xFFFFFFFFL)
        }
        out.u32(0x04034b50L)
        out.u16(20)
        out.u16(0x0800)
        out.u16(0)
        out.u16(0)
        out.u16(0)
        out.u32(crc32Of(0, photo))
        out.u32(photo.size.toLong())
        out.u32(photo.size.toLong())
        out.u16("images/a.png".length)
        out.u16(0)
        out.add("images/a.png".encodeToByteArray())
        out.add(photo)
        return out.toByteArray()
    }

    /** The one that matters: an export as this API writes it, with both widths of descriptor. */
    @Test
    fun theApisOwnZip64ManifestIsRead() =
        runTest {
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

    /** Read one byte at a time, so every header and the inflater's input straddle the reads. */
    @Test
    fun aHandleThatAnswersOneByteAtATimeStillReads() =
        runTest {
            for (bytes in listOf(export(), zip64Export(), zip64Export(true))) {
                val reader = exportArchives().open(TrickleSource(bytes))
                assertContentEquals(manifest, reader.next(1024)!!.bytes)
                assertContentEquals(photo, reader.next(1024)!!.bytes)
                assertNull(reader.next(1024))
                reader.close()
            }
        }

    @Test
    fun anEntryWhoseBytesDoNotMatchItsChecksumIsRefused() =
        runTest {
            val damaged = zip64Export().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
            val reader = exportArchives().open(RecordingSource(damaged))
            val failure = runCatching { while (reader.next(1024) != null) Unit }.exceptionOrNull()
            assertTrue(failure is ArchiveUnreadable, "got $failure")
            reader.close()
        }

    private fun zip64Entry(
        name: String,
        plain: Long,
        compressed: Long,
        data: ByteArray,
        method: Int = 8,
    ): ByteArray {
        val out = Bytes()
        out.u32(0x04034b50L)
        out.u16(45)
        out.u16(0x0800)
        out.u16(method)
        out.u16(0)
        out.u16(0)
        out.u32(0L)
        out.u32(0xFFFFFFFFL)
        out.u32(0xFFFFFFFFL)
        out.u16(name.length)
        out.u16(20)
        out.add(name.encodeToByteArray())
        out.u16(0x0001)
        out.u16(16)
        out.u64(plain)
        out.u64(compressed)
        out.add(data)
        return out.toByteArray()
    }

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

    private fun causes(failure: Throwable?): List<Throwable> =
        generateSequence(failure?.cause) { it.cause }.take(MAX_CHAIN).toList()

    /** Refused by a check, not by the last-resort conversion: nothing under the refusal at all. */
    private fun isRefusedAtTheSource(failure: Throwable?): Boolean =
        failure is ArchiveUnreadable && causes(failure).isEmpty()

    private fun assertRefusedAtTheSource(
        failure: Throwable?,
        case: String,
    ) = assertTrue(isRefusedAtTheSource(failure), "$case: got $failure after ${causes(failure)}")

    @Test
    fun aNegativeZip64CompressedSizeOnTheManifestIsRefusedNotACrash() =
        runTest {
            val hostile =
                zip64Entry(MANIFEST_ENTRY, plain = manifest.size.toLong(), compressed = -1, data = deflateRaw(manifest))
            assertRefusedAtTheSource(readAll(hostile, MAX_MANIFEST), "compressed -1")
            val reader = exportArchives().open(RecordingSource(hostile))
            assertEquals(ExportRead.Refused(ExportProblem.NOT_A_ZIP), readExport(reader), "the person's sentence")
            reader.close()
        }

    @Test
    fun aNegativeZip64UncompressedSizeIsRefusedNotACrash() =
        runTest {
            val body = deflateRaw(manifest)
            val hostile = zip64Entry(MANIFEST_ENTRY, plain = -1, compressed = body.size.toLong(), data = body)
            assertRefusedAtTheSource(readAll(hostile, MAX_MANIFEST), "plain -1")
        }

    @Test
    fun aPhotographWithANegativeCompressedSizeIsRefusedNotACrash() =
        runTest {
            val request = exportArchives().manifestOnly(manifest)
            val hostile =
                request.copyOf(localEntriesEnd(request)) +
                    zip64Entry("images/a.png", plain = photo.size.toLong(), compressed = -2, data = photo, method = 0)
            val reader = exportArchives().open(RecordingSource(hostile))
            assertEquals(MANIFEST_ENTRY, reader.next(MAX_MANIFEST)!!.name)
            val failure = runCatching { reader.next(MAX_PHOTO) }.exceptionOrNull()
            reader.close()
            assertRefusedAtTheSource(failure, "photo compressed -2")
        }

    @Test
    fun aZip64ExtraFieldShorterThanItClaimsIsRefusedNotACrash() =
        runTest {
            val entry = zip64Entry(MANIFEST_ENTRY, plain = 1, compressed = 1, data = ByteArray(1))
            val nameEnd = 30 + MANIFEST_ENTRY.length
            entry[28] = 8
            val hostile = entry.copyOf(nameEnd + 8) + entry.copyOfRange(nameEnd + 20, entry.size)
            assertRefusedAtTheSource(readAll(hostile, MAX_MANIFEST), "short zip64 extra")
        }

    @Test
    fun aRuntimeFailureOfTheFileIsASentenceNotACrash() =
        runTest {
            val reader = exportArchives().open(ThrowingSource(IllegalStateException("permission revoked")))
            val failure = runCatching { reader.next(1024) }.exceptionOrNull()
            assertIs<ArchiveUnreadable>(failure, "got $failure")
            assertTrue(causes(failure).any { it is IllegalStateException }, "under ${causes(failure)}")
        }

    @Test
    fun cancellationGoesThroughTheReaderUntouched() =
        runTest {
            val reader = exportArchives().open(ThrowingSource(CancellationException("the person left")))
            val failure = runCatching { reader.next(1024) }.exceptionOrNull()
            assertIs<CancellationException>(failure, "got $failure")
        }

    /** MUST-RUN. Android's thousand malformed archives, on this reader: every one a sentence, none a crash. */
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
                "ios" to exportArchives().manifestOnly(manifest),
            )
        return bases.flatMap { (base, bytes) ->
            truncations(base, bytes) + hostileSizes(base, bytes, zip64 = base.startsWith("zip64")) +
                noise(base, bytes, random)
        }
    }

    private fun truncations(
        base: String,
        bytes: ByteArray,
    ) = (0 until bytes.size).map { "$base cut at $it" to bytes.copyOf(it) }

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

    private fun localEntriesEnd(zip: ByteArray): Int =
        (0..zip.size - 4).first {
            zip[it] == 0x50.toByte() && zip[it + 1] == 0x4b.toByte() && zip[it + 2] == 1.toByte() &&
                zip[it + 3] == 2.toByte()
        }

    private class ThrowingSource(
        private val failure: Throwable,
    ) : FileHandle {
        override val name: String = "hostile.zip"
        override val size: Long = -1

        override suspend fun read(into: ByteArray): Int = throw failure

        override suspend fun close() = Unit
    }

    /** At most one byte per read: the slowest provider there is. */
    private class TrickleSource(
        private val bytes: ByteArray,
    ) : FileHandle {
        private var at = 0
        override val name: String = "slow.zip"
        override val size: Long = bytes.size.toLong()

        override suspend fun read(into: ByteArray): Int {
            if (at >= bytes.size) return -1
            into[0] = bytes[at++]
            return 1
        }

        override suspend fun close() = Unit
    }

    private class Bytes {
        private val parts = ArrayList<ByteArray>()

        fun add(bytes: ByteArray) {
            parts += bytes
        }

        fun u16(value: Int) = add(byteArrayOf(value.toByte(), (value shr 8).toByte()))

        fun u32(value: Long) = add(le32(value))

        fun u64(value: Long) = add(le64(value))

        fun toByteArray(): ByteArray = parts.fold(ByteArray(0)) { all, part -> all + part }
    }

    private companion object {
        const val MAX_MANIFEST = 32 * 1024 * 1024
        const val MAX_PHOTO = 10 * 1024 * 1024
        const val MAX_CHAIN = 8

        fun le32(value: Long) = ByteArray(4) { ((value shr (it * 8)) and 0xff).toByte() }

        fun le64(value: Long) = ByteArray(8) { ((value shr (it * 8)) and 0xff).toByte() }

        fun u16(
            bytes: ByteArray,
            at: Int,
        ): Int = (bytes[at].toInt() and 0xff) or ((bytes[at + 1].toInt() and 0xff) shl 8)

        fun u32(
            bytes: ByteArray,
            at: Int,
        ): Long = u16(bytes, at).toLong() or (u16(bytes, at + 2).toLong() shl 16)

        fun String.hexToByteArray(): ByteArray =
            ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }

        /**
         * `java.util.zip.ZipOutputStream`'s bytes for Android's `ExportArchivesTest.export()` (times pinned
         * to 0): `inventory.json` deflated behind a data descriptor, then `images/a.png` stored.
         */
        const val JDK_EXPORT: String =
            "504b0304140008080800000021000000000000000000000000000e000900696e76656e746f72792e6a736f6e55540500" +
                "0100000000ab564acb2fca4d2c51b2522a49cc4929cad74dad28c82f2a51d2512a4b2d2acecccf53b232ac0500504b07" +
                "08129c9dbc2800000026000000504b03040a000008000000002100fbb100e02c0100002c0100000c000900696d616765" +
                "732f612e706e6755540500010000000000070e151c232a31383f464d545b626970777e858c939aa1a8afb6bdc4cbd2d9" +
                "e0e7eef5fc030a11181f262d343b424950575e656c737a81888f969da4abb2b9c0c7ced5dce3eaf1f8ff060d141b2229" +
                "30373e454c535a61686f767d848b9299a0a7aeb5bcc3cad1d8dfe6edf4fb020910171e252c333a41484f565d646b7279" +
                "80878e959ca3aab1b8bfc6cdd4dbe2e9f0f7fe050c131a21282f363d444b525960676e757c838a91989fa6adb4bbc2c9" +
                "d0d7dee5ecf3fa01080f161d242b323940474e555c636a71787f868d949ba2a9b0b7bec5ccd3dae1e8eff6fd040b1219" +
                "20272e353c434a51585f666d747b828990979ea5acb3bac1c8cfd6dde4ebf2f900070e151c232a31383f464d545b6269" +
                "70777e858c939aa1a8afb6bdc4cbd2d9e0e7eef5fc030a11181f262d504b0102140014000808080000002100129c9dbc" +
                "28000000260000000e0009000000000000000000000000000000696e76656e746f72792e6a736f6e5554050001000000" +
                "00504b01020a000a000008000000002100fbb100e02c0100002c0100000c000900000000000000000000006d00000069" +
                "6d616765732f612e706e67555405000100000000504b0506000000000200020088000000cc0100000000"
    }
}
