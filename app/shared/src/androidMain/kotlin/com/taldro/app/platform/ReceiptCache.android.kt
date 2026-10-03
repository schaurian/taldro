package com.taldro.app.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** `<cacheDir>/receipts`: app-private, never backed up, and the system may reclaim it under pressure. */
actual fun receiptFiles(): ReceiptFiles = DirReceiptFiles(File(PlatformContext.context.cacheDir, "receipts"))

/** Flat files in one directory; every call hops to IO. Public so a Robolectric test can point it at a temp dir. */
class DirReceiptFiles(
    private val dir: File,
) : ReceiptFiles {
    override suspend fun list(): List<String> =
        withContext(Dispatchers.IO) {
            dir
                .listFiles()
                ?.filter { it.isFile }
                ?.map { it.name }
                .orEmpty()
        }

    override suspend fun read(name: String): ByteArray? =
        withContext(Dispatchers.IO) { File(dir, name).takeIf { it.isFile }?.readBytes() }

    override suspend fun write(
        name: String,
        bytes: ByteArray,
    ) {
        withContext(Dispatchers.IO) {
            dir.mkdirs()
            File(dir, name).writeBytes(bytes)
        }
    }

    override suspend fun delete(name: String) {
        withContext(Dispatchers.IO) { File(dir, name).delete() }
    }
}
