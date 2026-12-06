package com.taldro.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import platform.Foundation.NSURL
import platform.QuickLook.QLPreviewController
import platform.QuickLook.QLPreviewControllerDataSourceProtocol
import platform.QuickLook.QLPreviewItemProtocol
import platform.UIKit.UIViewController
import platform.darwin.NSInteger
import platform.darwin.NSObject

/**
 * The iOS twin of Android's `ACTION_VIEW` hand-off: the document is written to the receipt cache's own
 * directory as `view-<name>` -- so the sign-out wipe and the day's expiry take the copy with it, exactly as
 * on Android -- and shown in a `QLPreviewController`, which reads PDFs (and images) in process and offers
 * the system share sheet from its toolbar.
 */
class QuickLookOpener(
    private val presenter: () -> UIViewController?,
    private val directory: String,
) : DocumentOpener {
    /** `QLPreviewController.dataSource` is weak: the one on screen is held here until the next. */
    private var source: PreviewSource? = null

    override val available: Boolean = true

    override fun open(
        bytes: ByteArray,
        mime: String,
        name: String,
    ) {
        val host = topPresenter(presenter()) ?: return
        ensureDirectory(directory)
        val path = "$directory/view-${viewName(name, mime)}"
        writeFileAtomically(path, bytes)
        val item = PreviewItem(NSURL.fileURLWithPath(path), name)
        val dataSource = PreviewSource(item)
        source = dataSource
        val controller = QLPreviewController()
        controller.dataSource = dataSource
        host.presentViewController(controller, animated = true, completion = null)
    }
}

/** QuickLook picks the viewer by extension: a PDF whose name lost its `.pdf` would show as a blank file. */
internal fun viewName(
    name: String,
    mime: String,
): String {
    val safe = safeFileName(name, "receipt")
    val extension =
        when (mime.substringBefore(';').trim().lowercase()) {
            "application/pdf" -> ".pdf"
            "image/jpeg" -> ".jpg"
            "image/png" -> ".png"
            else -> return safe
        }
    val has = safe.lowercase().endsWith(extension) || (extension == ".jpg" && safe.lowercase().endsWith(".jpeg"))
    return if (has) safe else safe + extension
}

private class PreviewItem(
    private val url: NSURL,
    private val title: String,
) : NSObject(),
    QLPreviewItemProtocol {
    override fun previewItemURL(): NSURL = url

    override fun previewItemTitle(): String = title
}

private class PreviewSource(
    private val item: PreviewItem,
) : NSObject(),
    QLPreviewControllerDataSourceProtocol {
    override fun numberOfPreviewItemsInPreviewController(controller: QLPreviewController): NSInteger = 1

    override fun previewController(
        controller: QLPreviewController,
        previewItemAtIndex: NSInteger,
    ): QLPreviewItemProtocol = item
}

@Composable
actual fun rememberDocumentOpener(): DocumentOpener =
    remember { QuickLookOpener({ PlatformHost.rootViewController }, receiptsPath()) }
