package com.taldro.app.platform

import kotlinx.coroutines.test.runTest
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
}
