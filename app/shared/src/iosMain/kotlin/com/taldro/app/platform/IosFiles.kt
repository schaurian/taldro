@file:OptIn(ExperimentalForeignApi::class)

package com.taldro.app.platform

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile
import platform.UIKit.UIViewController
import platform.posix.FILE
import platform.posix.fclose
import platform.posix.ferror
import platform.posix.fflush
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fwrite

/** `Library/Caches`: never backed up, and the system may reclaim it -- Android's `cacheDir`. */
internal fun cachesPath(): String = searchPath(NSCachesDirectory)

/** `Library/Application Support`: private to the app and kept -- Android's `filesDir`. */
internal fun applicationSupportPath(): String = searchPath(NSApplicationSupportDirectory)

private fun searchPath(directory: ULong): String =
    NSSearchPathForDirectoriesInDomains(directory, NSUserDomainMask, true).firstOrNull() as? String
        ?: error("no such directory in the app's container")

internal fun ensureDirectory(path: String) {
    NSFileManager.defaultManager.createDirectoryAtPath(path, true, null, null)
}

internal fun fileSize(path: String): Long =
    (NSFileManager.defaultManager.attributesOfItemAtPath(path, null)?.get(NSFileSize) as? NSNumber)
        ?.longLongValue ?: -1L

internal fun readFile(path: String): ByteArray? = NSData.dataWithContentsOfFile(path)?.toByteArray()

/** Written aside and renamed over (`atomically`): a process killed mid-write leaves the old file or the new. */
internal fun writeFileAtomically(
    path: String,
    bytes: ByteArray,
) {
    check(bytes.toNSData().writeToFile(path, atomically = true)) { "could not write $path" }
}

internal fun deleteFile(path: String) {
    NSFileManager.defaultManager.removeItemAtPath(path, null)
}

/**
 * Whatever is on top: a controller already presenting something (a sheet, the share sheet) cannot present a
 * second one, so a picker opened from inside one goes on top of it.
 */
internal fun topPresenter(root: UIViewController?): UIViewController? {
    var top = root ?: return null
    while (true) {
        val next = top.presentedViewController ?: return top
        if (next.isBeingDismissed()) return top
        top = next
    }
}

/** A file the person chose, read with stdio on `Dispatchers.IO`. [cleanup] runs once, on close. */
internal class PathHandle(
    path: String,
    override val name: String,
    override val size: Long,
    private val cleanup: () -> Unit = {},
) : FileHandle {
    private var file: CPointer<FILE>? =
        fopen(path, "rb") ?: error("the chosen file could not be opened for reading")

    override suspend fun read(into: ByteArray): Int {
        if (into.isEmpty()) return 0
        return withContext(Dispatchers.IO) {
            val open = file ?: return@withContext -1
            val n = into.usePinned { fread(it.addressOf(0), 1u, into.size.convert(), open).toInt() }
            when {
                n > 0 -> n
                ferror(open) != 0 -> error("the chosen file could not be read")
                else -> -1
            }
        }
    }

    override suspend fun close() {
        withContext(NonCancellable + Dispatchers.IO) {
            file?.let { fclose(it) }
            file = null
            runCatching { cleanup() }
        }
    }
}

/** A document being written with stdio on `Dispatchers.IO`; [finish] runs once, after close or abandon. */
internal class PathSink(
    private val path: String,
    private val onFinish: () -> Unit = {},
) : FileSink {
    private var finished = false

    private fun finish() {
        if (finished) return
        finished = true
        runCatching { onFinish() }
    }

    private var file: CPointer<FILE>? =
        fopen(path, "wb") ?: error("the chosen location could not be opened for writing")

    override suspend fun write(
        chunk: ByteArray,
        length: Int,
    ) {
        if (length == 0) return
        withContext(Dispatchers.IO) {
            val open = file ?: error("the document is already closed")
            val n = chunk.usePinned { fwrite(it.addressOf(0), 1u, length.convert(), open).toInt() }
            check(n == length) { "the document took $n of $length bytes" }
        }
    }

    override suspend fun close() {
        withContext(NonCancellable + Dispatchers.IO) {
            val open = file ?: return@withContext
            file = null
            val flushed = fflush(open) == 0
            val closed = fclose(open) == 0
            finish()
            check(flushed && closed) { "the document could not be finished" }
        }
    }

    override suspend fun abandon() {
        withContext(NonCancellable + Dispatchers.IO) {
            file?.let { fclose(it) }
            file = null
            runCatching { deleteFile(path) }
            finish()
        }
    }
}
