package com.taldro.app.platform

import androidx.compose.runtime.Composable

/**
 * A file the person chose, read in chunks.
 *
 * Chunked for the same reason [FileSink] is: an export archive is up to a hundred megabytes and a
 * phone's heap is not. [read] fills as much of `into` as it can and answers how many bytes that
 * was, or -1 at the end -- the shape every stream on both platforms already has, so neither actual
 * has to invent a buffering layer.
 */
interface FileHandle {
    /** What the person's file is called, for the status line. Never used as a path. */
    val name: String

    /**
     * What the file says it is, so a caller can refuse an impossible upload before it starts, and
     * `-1` when the provider does not say. Never trusted as the number of bytes [read] will yield:
     * the upload stops when `read` says -1, not when this many bytes have gone.
     */
    val size: Long

    suspend fun read(into: ByteArray): Int

    suspend fun close()
}

interface FilePicker {
    /** Opens the system file picker. Null means the person cancelled, which is not an error. */
    suspend fun open(mimeType: String): FileHandle?

    /**
     * The same picker offering several types at once (#377: a photo or a PDF). Platforms that take one type
     * per launch fall back to the first.
     */
    suspend fun open(mimeTypes: List<String>): FileHandle? = open(mimeTypes.first())
}

/** The whole file, or null when it runs past [limit] bytes: nothing beyond the limit is read. */
suspend fun FileHandle.readAll(limit: Int): ByteArray? {
    val out = ArrayList<ByteArray>()
    var total = 0
    val buffer = ByteArray(READ_CHUNK)
    try {
        while (true) {
            val n = read(buffer)
            if (n < 0) break
            total += n
            if (total > limit) return null
            out += buffer.copyOf(n)
        }
    } finally {
        close()
    }
    val all = ByteArray(total)
    var at = 0
    out.forEach {
        it.copyInto(all, at)
        at += it.size
    }
    return all
}

private const val READ_CHUNK = 64 * 1024

/**
 * Android: `ACTION_OPEN_DOCUMENT` through `ActivityResultContracts.OpenDocument`. iOS:
 * `UIDocumentPickerViewController(forOpeningContentTypes:asCopy:)` (FilePick.ios.kt).
 */
@Composable
expect fun rememberFilePicker(): FilePicker
