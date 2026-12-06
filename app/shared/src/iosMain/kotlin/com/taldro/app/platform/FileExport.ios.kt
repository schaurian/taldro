package com.taldro.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIViewController
import platform.UIKit.presentationController

/**
 * The iOS twin of Android's `CreateDocument`. iOS has no "create an empty document and give me a stream"
 * picker, so the same thing is built from the export picker: an empty file named [create]'s suggestion is
 * made in `tmp` and MOVED (`asCopy = false`) to wherever the person saves it; the URL the picker answers with
 * is that document, opened for writing under its security scope and filled as the body arrives. The picker
 * comes first and the request second, which is the order `SettingsViewModel.exportInventory` relies on;
 * [FileSink.abandon] deletes the document again, so a failed export leaves no half file in Files.
 */
class IosFileExporter(
    private val presenter: () -> UIViewController?,
) : FileExporter {
    private var delegate: PickerAnswer? = null

    override suspend fun create(
        suggestedName: String,
        mimeType: String,
    ): FileSink? {
        require(mimeType == ZIP_MIME) { "this exporter creates $ZIP_MIME documents" }
        val staging = "${NSTemporaryDirectory().trimEnd('/')}/export"
        val empty = "$staging/${safeFileName(suggestedName, "export.zip")}"
        withContext(Dispatchers.IO) {
            ensureDirectory(staging)
            writeFileAtomically(empty, ByteArray(0))
        }
        val answer = CompletableDeferred<NSURL?>()
        val listener = PickerAnswer(answer)
        delegate = listener
        withContext(Dispatchers.Main) {
            val host = topPresenter(presenter()) ?: error("create(): no view controller to present the picker from")
            val controller =
                UIDocumentPickerViewController(forExportingURLs = listOf(NSURL.fileURLWithPath(empty)), asCopy = false)
            controller.delegate = listener
            controller.presentationController?.delegate = listener
            host.presentViewController(controller, animated = true, completion = null)
        }
        val url =
            try {
                answer.await()
            } finally {
                delegate = null
            }
        if (url == null) {
            withContext(Dispatchers.IO) { deleteFile(empty) }
            return null
        }
        return withContext(Dispatchers.IO) {
            // Gone from `tmp` when the move worked; still there if a provider copied instead.
            deleteFile(empty)
            val scoped = url.startAccessingSecurityScopedResource()
            val path = url.path ?: error("the chosen location has no path")
            try {
                PathSink(path) { if (scoped) url.stopAccessingSecurityScopedResource() }
            } catch (refused: IllegalStateException) {
                if (scoped) url.stopAccessingSecurityScopedResource()
                throw refused
            }
        }
    }
}

/** [name] as one path component: no separators, no leading dot, never empty. */
internal fun safeFileName(
    name: String,
    fallback: String,
): String =
    name
        .map { if (it in UNSAFE_IN_NAMES || it.code < FIRST_PRINTABLE) '_' else it }
        .joinToString("")
        .trimStart('.')
        .ifBlank { fallback }

private const val UNSAFE_IN_NAMES = "/\\:"
private const val FIRST_PRINTABLE = 0x20

@Composable
actual fun rememberFileExporter(): FileExporter = remember { IosFileExporter { PlatformHost.rootViewController } }
