package com.taldro.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.Foundation.NSData
import platform.Photos.PHPhotoLibrary
import platform.PhotosUI.PHPickerConfiguration
import platform.PhotosUI.PHPickerFilter
import platform.PhotosUI.PHPickerResult
import platform.PhotosUI.PHPickerViewController
import platform.PhotosUI.PHPickerViewControllerDelegateProtocol
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.UIKit.UIImagePickerController
import platform.UIKit.UIImagePickerControllerDelegateProtocol
import platform.UIKit.UIImagePickerControllerOriginalImage
import platform.UIKit.UIImagePickerControllerSourceType
import platform.UIKit.UINavigationControllerDelegateProtocol
import platform.UIKit.UIViewController
import platform.darwin.NSObject

/**
 * The iOS twin of `AndroidImageSource` (spec 7.4), with the same three answers: bytes on success, `null`
 * only when the user cancelled, and a throw when the system refused. `PhotoScreen` turns the throw into
 * `photo.error`; a silent `null` would be indistinguishable from a cancellation.
 *
 * `pick()` uses `PHPickerViewController`, which runs out of process and needs **no** photo-library
 * permission at all — the reason the Info.plist carries only camera and (for completeness) library-add
 * strings. `capture()` uses `UIImagePickerController` with the camera source, which is the shortest path
 * to a full-resolution still on iOS and the one whose result already carries the device's orientation;
 * unlike Android there is no CameraX session to share, so the code scanner's session is stopped for the
 * duration by `CameraPanel` leaving the composition.
 *
 * Both delegates are held by the controller they are set on, which UIKit does NOT retain: the delegate
 * property is `weak`. Each one is therefore kept alive in a field of this object until its answer lands,
 * or a picker dismissed a frame later would call into a deallocated object.
 */
class IosImageSource(
    private val presenter: () -> UIViewController?,
) : ImageSource {
    private var cameraDelegate: CameraDelegate? = null
    private var pickerDelegate: PickerDelegate? = null

    override suspend fun capture(): ByteArray? {
        val host = presenter() ?: error("capture(): no view controller to present the camera from")
        if (!UIImagePickerController.isSourceTypeAvailable(
                UIImagePickerControllerSourceType.UIImagePickerControllerSourceTypeCamera,
            )
        ) {
            error("capture(): this device has no camera")
        }
        val answer = CompletableDeferred<UIImage?>()
        val delegate = CameraDelegate(answer)
        cameraDelegate = delegate
        withContext(Dispatchers.Main) {
            val controller =
                UIImagePickerController().apply {
                    sourceType = UIImagePickerControllerSourceType.UIImagePickerControllerSourceTypeCamera
                    this.delegate = delegate
                }
            host.presentViewController(controller, animated = true, completion = null)
        }
        val image =
            try {
                answer.await()
            } finally {
                cameraDelegate = null
            }
        if (image == null) return null
        return withContext(Dispatchers.Default) {
            UIImageJPEGRepresentation(image, 1.0)?.toByteArray()
                ?: error("capture(): the captured image could not be JPEG-encoded")
        }
    }

    override suspend fun pick(): ByteArray? {
        val host = presenter() ?: error("pick(): no view controller to present the picker from")
        val answer = CompletableDeferred<NSData?>()
        val delegate = PickerDelegate(answer)
        pickerDelegate = delegate
        withContext(Dispatchers.Main) {
            val configuration =
                PHPickerConfiguration(PHPhotoLibrary.sharedPhotoLibrary()).apply {
                    filter = PHPickerFilter.imagesFilter
                    selectionLimit = 1
                }
            val controller = PHPickerViewController(configuration).apply { this.delegate = delegate }
            host.presentViewController(controller, animated = true, completion = null)
        }
        return try {
            answer.await()?.toByteArray()
        } finally {
            pickerDelegate = null
        }
    }

    private class CameraDelegate(
        private val answer: CompletableDeferred<UIImage?>,
    ) : NSObject(),
        UIImagePickerControllerDelegateProtocol,
        UINavigationControllerDelegateProtocol {
        override fun imagePickerController(
            picker: UIImagePickerController,
            didFinishPickingMediaWithInfo: Map<Any?, *>,
        ) {
            picker.dismissViewControllerAnimated(true, null)
            answer.complete(didFinishPickingMediaWithInfo[UIImagePickerControllerOriginalImage] as? UIImage)
        }

        override fun imagePickerControllerDidCancel(picker: UIImagePickerController) {
            picker.dismissViewControllerAnimated(true, null)
            answer.complete(null)
        }
    }

    private class PickerDelegate(
        private val answer: CompletableDeferred<NSData?>,
    ) : NSObject(),
        PHPickerViewControllerDelegateProtocol {
        override fun picker(
            picker: PHPickerViewController,
            didFinishPicking: List<*>,
        ) {
            picker.dismissViewControllerAnimated(true, null)
            val provider = (didFinishPicking.firstOrNull() as? PHPickerResult)?.itemProvider
            if (provider == null) {
                answer.complete(null)
                return
            }
            provider.loadDataRepresentationForTypeIdentifier(PUBLIC_IMAGE) { data, _ ->
                answer.complete(data)
            }
        }
    }
}

/**
 * The UTI every still image conforms to; `loadDataRepresentation` hands back the original bytes.
 * File-level and not a companion constant: Kotlin/Native refuses a companion field on a subclass of an
 * Objective-C type, which every delegate here is.
 */
private const val PUBLIC_IMAGE = "public.image"

@Composable
actual fun rememberImageSource(): ImageSource = remember { IosImageSource { PlatformHost.rootViewController } }
