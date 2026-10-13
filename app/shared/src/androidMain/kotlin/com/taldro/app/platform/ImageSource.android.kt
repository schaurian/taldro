package com.taldro.app.platform

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * `capture()` binds its own `ImageCapture` use case to the process-singleton `ProcessCameraProvider` and to
 * **the host Activity** — the very `LifecycleOwner` `TaldroApplication` hands `ZxingCodeScanner`, so the
 * use case joins the `LifecycleCamera` the preview is already bound to and `Photo` takes the picture
 * through the open CameraX session (spec 7.2). `LocalLifecycleOwner` must not be used here: inside a
 * `NavHost` destination it is the `NavBackStackEntry`, a second owner, and CameraX keeps at most one
 * `LifecycleCamera` active — binding to it would suspend the preview instead of sharing its session.
 *
 * Answers: bytes on success, `null` only when the user cancelled (the picker), and a throw when the camera
 * or the picker refused. `PhotoScreen` turns that throw into `photo.error` / `photo.errorCode`; a silent
 * `null` would be indistinguishable from a cancellation and would leave the screen looking idle.
 */
class AndroidImageSource(
    private val context: Context,
    private val lifecycleOwnerProvider: () -> LifecycleOwner?,
    private val pickUri: suspend () -> Uri?,
) : ImageSource {
    override suspend fun capture(): ByteArray? {
        val owner =
            lifecycleOwnerProvider()
                ?: error("capture(): no foreground Activity to bind the CameraX session to")
        val provider = ProcessCameraProvider.awaitInstance(context)
        val capture =
            ImageCapture
                .Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .build()
        return try {
            // Throws IllegalArgumentException (use cases the camera cannot combine) or IllegalStateException
            // (no camera, no permission, destroyed owner). Both are refusals the screen must show.
            withContext(Dispatchers.Main) {
                provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, capture)
            }
            takePicture(capture)
        } finally {
            // Unbinding only this use case leaves the preview bound; NonCancellable so leaving the screen
            // mid-shot still releases it.
            withContext(NonCancellable + Dispatchers.Main) { provider.unbind(capture) }
        }
    }

    override suspend fun pick(): ByteArray? {
        val uri = pickUri() ?: return null
        return withContext(Dispatchers.IO) {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("pick(): the picked image could not be opened")
        }
    }

    private suspend fun takePicture(capture: ImageCapture): ByteArray =
        suspendCancellableCoroutine { continuation ->
            capture.takePicture(
                ContextCompat.getMainExecutor(context),
                object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        val buffer = image.planes[0].buffer
                        val bytes = ByteArray(buffer.remaining())
                        buffer.get(bytes)
                        image.close()
                        continuation.resume(bytes)
                    }

                    override fun onError(exception: ImageCaptureException) {
                        continuation.resumeWithException(exception)
                    }
                },
            )
        }
}

/** The Activity under the composition: `MainActivity`, which is what `foregroundActivity` also returns. */
private tailrec fun Context.hostActivity(): ComponentActivity? =
    when (this) {
        is ComponentActivity -> this
        is ContextWrapper -> baseContext.hostActivity()
        else -> null
    }

@Composable
actual fun rememberImageSource(): ImageSource {
    val context = LocalContext.current
    val pending = remember { arrayOfNulls<CompletableDeferred<Uri?>>(1) }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            pending[0]?.complete(uri)
            pending[0] = null
        }
    return remember(context) {
        AndroidImageSource(context, { context.hostActivity() }) {
            val answer = CompletableDeferred<Uri?>()
            pending[0] = answer
            launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            answer.await()
        }
    }
}
