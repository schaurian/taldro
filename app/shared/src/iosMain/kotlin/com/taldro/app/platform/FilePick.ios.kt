package com.taldro.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.Foundation.NSURL
import platform.UIKit.UIAdaptivePresentationControllerDelegateProtocol
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIPresentationController
import platform.UIKit.UIViewController
import platform.UIKit.presentationController
import platform.UniformTypeIdentifiers.UTType
import platform.UniformTypeIdentifiers.UTTypeData
import platform.darwin.NSObject

/**
 * The iOS twin of Android's `OpenDocument`: `UIDocumentPickerViewController` for the mime types asked for,
 * mapped to `UTType`s (`application/zip`, `application/pdf`, `image/jpeg`, `image/png` all have one).
 *
 * `asCopy = true`: the system copies the document into the app's `tmp` before answering, which is what
 * makes an iCloud file that is not downloaded yet, or a provider's file, readable with plain stdio -- no
 * security scope and no file coordination to hold open for the length of an import. The copy is deleted
 * when the handle closes. The cost is the copy's disk space for the duration, which is the export's size.
 */
class IosFilePicker(
    private val presenter: () -> UIViewController?,
) : FilePicker {
    private var delegate: PickerAnswer? = null

    override suspend fun open(mimeType: String): FileHandle? = open(listOf(mimeType))

    override suspend fun open(mimeTypes: List<String>): FileHandle? {
        val answer = CompletableDeferred<NSURL?>()
        val listener = PickerAnswer(answer)
        delegate = listener
        withContext(Dispatchers.Main) {
            val host = topPresenter(presenter()) ?: error("open(): no view controller to present the picker from")
            val types = mimeTypes.mapNotNull { UTType.typeWithMIMEType(it) }.ifEmpty { listOf(UTTypeData) }
            val controller = UIDocumentPickerViewController(forOpeningContentTypes = types, asCopy = true)
            controller.delegate = listener
            controller.allowsMultipleSelection = false
            controller.presentationController?.delegate = listener
            host.presentViewController(controller, animated = true, completion = null)
        }
        val url =
            try {
                answer.await()
            } finally {
                delegate = null
            } ?: return null
        return withContext(Dispatchers.IO) {
            val path = url.path ?: error("the chosen file has no path")
            PathHandle(path, url.lastPathComponent ?: "import.zip", fileSize(path)) { deleteFile(path) }
        }
    }
}

/**
 * The picker's answer: a URL, or null for Cancel -- and for a sheet swiped away, which on iOS 13+ is a
 * dismissal the document picker does not always report as a cancel, and which would otherwise leave the
 * caller's busy state waiting forever. Held in a field by its owner: UIKit's delegate properties are weak.
 */
internal class PickerAnswer(
    private val answer: CompletableDeferred<NSURL?>,
) : NSObject(),
    UIDocumentPickerDelegateProtocol,
    UIAdaptivePresentationControllerDelegateProtocol {
    override fun documentPicker(
        controller: UIDocumentPickerViewController,
        didPickDocumentsAtURLs: List<*>,
    ) {
        answer.complete(didPickDocumentsAtURLs.firstOrNull() as? NSURL)
    }

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
        answer.complete(null)
    }

    override fun presentationControllerDidDismiss(presentationController: UIPresentationController) {
        answer.complete(null)
    }
}

@Composable
actual fun rememberFilePicker(): FilePicker = remember { IosFilePicker { PlatformHost.rootViewController } }
