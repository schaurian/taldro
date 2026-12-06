@file:OptIn(ExperimentalForeignApi::class)

package com.taldro.app.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.Foundation.NSFileManager

/** `Library/Caches/receipts`, as Android's `<cacheDir>/receipts`: never backed up, reclaimable, wiped on sign-out. */
internal fun receiptsPath(): String = "${cachesPath()}/receipts"

actual fun receiptFiles(): ReceiptFiles = DirectoryReceiptFiles(receiptsPath())

/** Flat files in one directory; every call hops to IO. A name is never a path: one with a slash is refused. */
internal class DirectoryReceiptFiles(
    private val directory: String,
) : ReceiptFiles {
    override suspend fun list(): List<String> =
        withContext(Dispatchers.IO) {
            val manager = NSFileManager.defaultManager
            manager
                .contentsOfDirectoryAtPath(directory, null)
                .orEmpty()
                .mapNotNull { it as? String }
                .filter { name -> !name.startsWith(".") && fileSize("$directory/$name") >= 0 }
        }

    override suspend fun read(name: String): ByteArray? = withContext(Dispatchers.IO) { readFile(pathOf(name)) }

    override suspend fun write(
        name: String,
        bytes: ByteArray,
    ) {
        withContext(Dispatchers.IO) {
            ensureDirectory(directory)
            writeFileAtomically(pathOf(name), bytes)
        }
    }

    override suspend fun delete(name: String) {
        withContext(Dispatchers.IO) { deleteFile(pathOf(name)) }
    }

    private fun pathOf(name: String): String {
        require('/' !in name && name != "." && name != "..") { "not a file name: $name" }
        return "$directory/$name"
    }
}
