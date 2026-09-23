package com.taldro.app.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private const val FILE = "import_photos.json"

actual fun importResume(): ImportResume = FileImportResume(File(PlatformContext.context.filesDir, FILE))

private class FileImportResume(
    private val file: File,
) : ImportResume {
    override suspend fun read(): String? =
        withContext(Dispatchers.IO) { runCatching { file.takeIf { it.exists() }?.readText() }.getOrNull() }

    /** Written aside and renamed over: a process killed mid-write leaves the old record or the new, never half. */
    override suspend fun write(record: String) {
        withContext(Dispatchers.IO) {
            val next = File(file.parentFile, "$FILE.next")
            next.writeText(record)
            if (!next.renameTo(file)) {
                file.delete()
                next.renameTo(file)
            }
        }
    }

    override suspend fun clear() {
        withContext(Dispatchers.IO) { file.delete() }
    }
}
