package com.taldro.app.platform

import androidx.compose.runtime.Composable

/** The one content type this app ever asks the system to create. */
const val ZIP_MIME = "application/zip"

/**
 * Where an exported file goes. A sink is opened before the request is made -- the picker is a
 * conversation with the person, and it has to happen while they are looking at the screen -- and
 * is then written to chunk by chunk as the body arrives, so an archive larger than the phone's
 * memory is still a file it can save.
 *
 * `length` is the number of bytes of `chunk` that are real: a read into a reused buffer fills a
 * prefix, and writing the whole array would pad the file with whatever the last read left behind.
 */
interface FileSink {
    suspend fun write(
        chunk: ByteArray,
        length: Int,
    )

    /** Finishes the file. After this the document is what the person chose to save. */
    suspend fun close()

    /** Gives up: the partial document is deleted, so a failed export leaves no half file behind. */
    suspend fun abandon()
}

interface FileExporter {
    /** Opens the system file picker. Null means the person cancelled, which is not an error. */
    suspend fun create(
        suggestedName: String,
        mimeType: String,
    ): FileSink?
}

/**
 * Android: `ACTION_CREATE_DOCUMENT` through `ActivityResultContracts.CreateDocument`. iOS: the document picker in
 * export mode, moving an empty file the stream is then written into (FileExport.ios.kt).
 */
@Composable
expect fun rememberFileExporter(): FileExporter
