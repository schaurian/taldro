package com.taldro.app.platform

/**
 * The zip format, on each platform's own library (import plan of 2026-09-21, decided question 4).
 *
 * An import reads the export the person chose -- its manifest first, then its photographs one at
 * a time -- and sends a zip of the manifest alone. Both halves stream: a Teams export is gigabytes
 * and a phone's heap is not, so nothing here ever holds more than one entry.
 */
const val MANIFEST_ENTRY: String = "inventory.json"

/** One entry of an export, in file order. [bytes] is null when the entry is larger than the caller holds. */
class ArchiveEntry(
    val name: String,
    val bytes: ByteArray?,
)

/** The file stopped being a zip part of the way through. [cause] is the platform's own I/O failure. */
class ArchiveUnreadable(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** A single pass over an export archive, one entry in memory at a time. */
interface ArchiveReader {
    /** The next entry, or null at the end -- including at once, for a file that is not a zip at all. */
    suspend fun next(maxBytes: Int): ArchiveEntry?

    /** Closes the reader and the file handle under it. Idempotent. */
    suspend fun close()
}

interface ExportArchives {
    fun open(handle: FileHandle): ArchiveReader

    /** A zip holding [manifest] alone, byte for byte, as `inventory.json`, deflated: the import's request body. */
    fun manifestOnly(manifest: ByteArray): ByteArray
}

/** Android: `java.util.zip`. iOS: a reader and writer over the system zlib (ExportArchive.ios.kt, Zlib.kt). */
expect fun exportArchives(): ExportArchives
