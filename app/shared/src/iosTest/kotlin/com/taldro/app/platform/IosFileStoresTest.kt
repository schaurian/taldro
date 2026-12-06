package com.taldro.app.platform

import kotlinx.coroutines.test.runTest
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The stores that must outlive the process, asserted through a SECOND instance over the same directory:
 * an implementation that kept the record in memory (what iOS had before) passes a one-instance test.
 */
class IosFileStoresTest {
    private val directory = "${NSTemporaryDirectory().trimEnd('/')}/stores-${NSUUID().UUIDString}"

    @AfterTest
    fun removeTheDirectory() = deleteFile(directory)

    /** MUST-RUN. The unfinished photo upload survives the app being killed: a fresh store reads it back. */
    @Test
    fun anImportResumeRecordSurvivesANewProcess() =
        runTest {
            val record = """{"inventory":"inv-1","photos":{"a.png":"item-7"}}"""
            FileImportResume(directory).write(record)
            assertEquals(record, FileImportResume(directory).read(), "read by a store that never wrote it")

            FileImportResume(directory).write("second")
            assertEquals("second", FileImportResume(directory).read(), "a rewrite replaces the record")

            FileImportResume(directory).clear()
            assertNull(FileImportResume(directory).read(), "cleared for every later store")
        }

    @Test
    fun anImportResumeWithNothingWrittenReadsNull() =
        runTest {
            assertNull(FileImportResume(directory).read())
            FileImportResume(directory).clear()
        }

    /** MUST-RUN. The receipt cache's files are on disk: a new cache over the directory restores the review. */
    @Test
    fun aCachedReceiptSurvivesANewProcess() =
        runTest {
            val clock = FixedClock()
            val source = ByteArray(2048) { it.toByte() }
            ReceiptCache(DirectoryReceiptFiles(directory), clock).put("inv-1", """{"shop":"Lidl"}""", source)

            val restored = ReceiptCache(DirectoryReceiptFiles(directory), clock).restore("inv-1")!!
            assertEquals("""{"shop":"Lidl"}""", restored.review)
            assertContentEquals(source, restored.source)

            ReceiptCache(DirectoryReceiptFiles(directory), clock).clear()
            assertTrue(DirectoryReceiptFiles(directory).list().isEmpty(), "sign-out leaves nothing")
        }

    @Test
    fun receiptFilesListWriteReadAndDelete() =
        runTest {
            val files = DirectoryReceiptFiles(directory)
            assertTrue(files.list().isEmpty(), "no directory yet is an empty list")
            files.write("a.json", "x".encodeToByteArray())
            files.write("b.src", ByteArray(0))
            assertEquals(setOf("a.json", "b.src"), files.list().toSet())
            assertContentEquals(ByteArray(0), files.read("b.src"))
            files.delete("a.json")
            assertEquals(listOf("b.src"), files.list())
            assertNull(files.read("a.json"))
        }

    /** A name is never a path: the cache's directory is the only place it writes. */
    @Test
    fun aReceiptFileNameWithASlashIsRefused() =
        runTest {
            val files = DirectoryReceiptFiles(directory)
            assertFailsWith<IllegalArgumentException> { files.write("../escape", ByteArray(1)) }
        }

    @Test
    fun aPickedFileIsReadInChunksAndItsCopyIsDeletedOnClose() =
        runTest {
            ensureDirectory(directory)
            val path = "$directory/picked.zip"
            val bytes = ByteArray(150_000) { (it % 251).toByte() }
            writeFileAtomically(path, bytes)
            val handle = PathHandle(path, "picked.zip", fileSize(path)) { deleteFile(path) }
            assertEquals(bytes.size.toLong(), handle.size)
            assertContentEquals(bytes, handle.readAll(Int.MAX_VALUE))
            assertNull(readFile(path), "the picker's copy is gone")
        }

    @Test
    fun aSinkWritesItsChunksAndAbandonDeletesTheDocument() =
        runTest {
            ensureDirectory(directory)
            val kept = "$directory/kept.zip"
            var finished = 0
            PathSink(kept) { finished++ }.apply {
                write("hello, ".encodeToByteArray() + ByteArray(10), 7)
                write("world".encodeToByteArray(), 5)
                close()
            }
            assertEquals("hello, world", readFile(kept)!!.decodeToString(), "only `length` bytes of each chunk")
            assertEquals(1, finished)

            val dropped = "$directory/dropped.zip"
            PathSink(dropped) { finished++ }.apply {
                write("half".encodeToByteArray(), 4)
                abandon()
                abandon()
            }
            assertNull(readFile(dropped), "no half file left behind")
            assertEquals(2, finished, "the security scope is released once")
        }

    @Test
    fun viewNamesCarryTheExtensionQuickLookNeedsAndNeverAPath() {
        assertEquals("receipt.pdf", viewName("receipt", "application/pdf"))
        assertEquals("receipt.pdf", viewName("receipt.pdf", "application/pdf"))
        assertEquals("a_b.pdf", viewName("a/b", "application/pdf"))
        assertEquals("x.jpeg", viewName("x.jpeg", "image/jpeg"))
        assertEquals("receipt.pdf", viewName("..", "application/pdf"))
    }

    private class FixedClock : AppClock {
        override fun now(): kotlin.time.Instant = kotlin.time.Instant.fromEpochMilliseconds(1_790_000_000_000)
    }
}
