package com.taldro.app.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

private const val FILE = "import_photos.json"

/**
 * `Library/Application Support/import_photos.json`: the iOS twin of Android's `filesDir` file -- private to
 * the app, kept across launches, and outside the session's Keychain entry, which a sign-out wipes.
 */
actual fun importResume(): ImportResume = FileImportResume(applicationSupportPath())

/** The record in one file of [directory]. Public to the module so a test can point it at a temp directory. */
internal class FileImportResume(
    private val directory: String,
) : ImportResume {
    private val path = "$directory/$FILE"

    override suspend fun read(): String? = withContext(Dispatchers.IO) { readFile(path)?.decodeToString() }

    override suspend fun write(record: String) {
        withContext(Dispatchers.IO) {
            ensureDirectory(directory)
            writeFileAtomically(path, record.encodeToByteArray())
        }
    }

    override suspend fun clear() {
        withContext(Dispatchers.IO) { deleteFile(path) }
    }
}
