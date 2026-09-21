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
}

/** Android: `ACTION_OPEN_DOCUMENT` through `ActivityResultContracts.OpenDocument`. */
@Composable
expect fun rememberFilePicker(): FilePicker
