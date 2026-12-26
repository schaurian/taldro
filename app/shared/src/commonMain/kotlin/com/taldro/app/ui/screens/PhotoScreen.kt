package com.taldro.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.images.imageRef
import com.taldro.app.images.thumbRef
import com.taldro.app.platform.ImageSource
import com.taldro.app.scan.CameraPreview
import com.taldro.app.scan.CodeScanner
import com.taldro.app.scan.CodeScannerState
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.HoldToConfirm
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.vm.PhotoEvent
import com.taldro.app.vm.PhotoUiState
import com.taldro.app.vm.PhotoViewModel
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.coroutines.cancellation.CancellationException

/**
 * Capture and view of the item's single image (spec 4.6). Capture runs on the CameraX session the
 * `CodeScanner` owns — `AndroidImageSource` binds its `ImageCapture` to the same host Activity the preview
 * is bound to. The permission is requested on entry, so the only system control a flow touches is the allow
 * button. A confirmed write closes the screen and `Item` re-fetches on ON_RESUME (4.5).
 */
@Composable
fun PhotoScreen(
    viewModel: PhotoViewModel,
    imageSource: ImageSource,
    codeScanner: CodeScanner?,
    imageLoader: ImageLoader?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsState()
    val cameraState = codeScanner?.state?.collectAsState()?.value
    val scope = rememberCoroutineScope()

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            if (event == PhotoEvent.Close) onClose()
        }
    }
    // The permission is asked for on entry and answered by CameraPreview's launcher. The request goes into
    // ZxingCodeScanner's BUFFERED channel, so it waits there until that collector starts on the same frame.
    LaunchedEffect(codeScanner, cameraState, state.capturing) {
        if (state.capturing && cameraState == CodeScannerState.PermissionRequired) {
            codeScanner?.requestPermission()
        }
    }

    CameraGround(modifier.testTag(Tags.PHOTO_ROOT)) {
        val pending = state.pending
        when {
            pending != null -> PendingShot(pending, Modifier.fillMaxSize())
            // CameraPreview owns the sole RequestPermission launcher and the sole permissionRequests
            // collector, so it is composed for every camera state; it draws an empty surface until the
            // state is Ready or Active. Gating it on Ready would strand requestPermission() forever on its
            // CompletableDeferred: no dialog, no Ready, no photo.shutter, and flow 05 could never pass.
            state.capturing ->
                if (codeScanner != null) {
                    CameraPreview(codeScanner, Modifier.fillMaxSize().testTag(Tags.PHOTO_PREVIEW))
                }
            else -> StoredImage(state.item, imageLoader, Modifier.fillMaxSize())
        }
        if (state.busy) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center).testTag(Tags.PHOTO_PROGRESS),
            )
        }
        Column(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Set together by the view model: an API code, a client-side one, or 6.7's in-flight 413 notice,
            // which shows here beside the spinner while the smaller re-send is running.
            state.errorMessage?.let { message ->
                // The one hue, spent on the one thing it is for: an error, in words (theme.md section 5).
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag(Tags.PHOTO_ERROR),
                )
                Text(text = state.errorCode.orEmpty(), modifier = Modifier.testTag(Tags.PHOTO_ERROR_CODE))
            }
            PhotoActions(
                state = state,
                cameraState = cameraState,
                onShutter = { scope.launch { viewModel.take { imageSource.capture() } } },
                onPick = { scope.launch { viewModel.take { imageSource.pick() } } },
                onConfirm = viewModel::confirm,
                onRetake = viewModel::retake,
                onReplace = viewModel::replace,
                onDelete = viewModel::delete,
                onClose = onClose,
            )
        }
    }
}

/**
 * `null` means the user cancelled (the gallery picker); a throw means the camera or the picker refused,
 * which `photo.error` / `photo.errorCode` must show — the two are not the same answer (spec 11.5).
 */
@Suppress("TooGenericExceptionCaught")
private suspend fun PhotoViewModel.take(source: suspend () -> ByteArray?) {
    try {
        captured(source())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        captureFailed(failure)
    }
}

@Suppress("LongParameterList")
@Composable
private fun PhotoActions(
    state: PhotoUiState,
    cameraState: CodeScannerState?,
    onShutter: () -> Unit,
    onPick: () -> Unit,
    onConfirm: () -> Unit,
    onRetake: () -> Unit,
    onReplace: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
) {
    // Every child carries a weight. `HoldToConfirm`'s label form fills the width it is offered, so without
    // one it took the whole remaining row and pushed `photo.close` off the right edge — Back still left the
    // screen, but the only visible way out was gone.
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            state.pending != null && state.canEdit -> {
                OutlinedButton(
                    onClick = onRetake,
                    shape = MaterialTheme.shapes.medium,
                    border = homeScanOutline(),
                    modifier =
                        Modifier
                            .weight(1f)
                            .heightIn(min = SECONDARY_TARGET_DP.dp)
                            .testTag(Tags.PHOTO_RETAKE),
                ) { Text("Retake") }
                Button(
                    onClick = onConfirm,
                    shape = MaterialTheme.shapes.medium,
                    enabled = !state.busy,
                    // A third of the row at 24 dp a side left "Use photo" ~60 dp and broke it over two lines
                    // on iOS (app sweep 2); 8 dp a side fits it on one at the default size.
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier =
                        Modifier
                            .weight(1f)
                            .heightIn(min = PRIMARY_TARGET_DP.dp)
                            .testTag(Tags.PHOTO_CONFIRM),
                ) { Text("Use photo") }
            }
            state.capturing && state.canEdit -> {
                OutlinedButton(
                    onClick = onPick,
                    shape = MaterialTheme.shapes.medium,
                    border = homeScanOutline(),
                    modifier =
                        Modifier
                            .weight(1f)
                            .heightIn(min = SECONDARY_TARGET_DP.dp)
                            .testTag(Tags.PHOTO_PICK),
                ) { Text("Gallery") }
                if (cameraState == CodeScannerState.Ready || cameraState == CodeScannerState.Active) {
                    Button(
                        onClick = onShutter,
                        shape = MaterialTheme.shapes.medium,
                        modifier =
                            Modifier
                                .weight(1f)
                                .heightIn(min = PRIMARY_TARGET_DP.dp)
                                .testTag(Tags.PHOTO_SHUTTER),
                    ) { Text("Take photo") }
                }
            }
            !state.capturing && state.canEdit && state.item?.image != null -> {
                OutlinedButton(
                    onClick = onReplace,
                    shape = MaterialTheme.shapes.medium,
                    border = homeScanOutline(),
                    modifier =
                        Modifier
                            .weight(1f)
                            .heightIn(min = SECONDARY_TARGET_DP.dp)
                            .testTag(Tags.PHOTO_REPLACE),
                ) { Text("Replace") }
                HoldToConfirm(
                    onConfirm = onDelete,
                    label = "Delete",
                    modifier =
                        Modifier
                            .weight(1f)
                            .heightIn(min = PRIMARY_TARGET_DP.dp)
                            .testTag(Tags.PHOTO_DELETE),
                )
            }
            else -> Unit
        }
        OutlinedButton(
            onClick = onClose,
            shape = MaterialTheme.shapes.medium,
            border = homeScanOutline(),
            modifier =
                Modifier
                    .weight(1f)
                    .heightIn(min = SECONDARY_TARGET_DP.dp)
                    .testTag(Tags.PHOTO_CLOSE),
        ) { Text("Close") }
    }
}

@OptIn(ExperimentalResourceApi::class)
@Composable
private fun PendingShot(
    bytes: ByteArray,
    modifier: Modifier = Modifier,
) {
    val bitmap = remember(bytes) { runCatching { bytes.decodeToImageBitmap() }.getOrNull() }
    if (bitmap == null) {
        Box(modifier.testTag(Tags.PHOTO_PREVIEW))
    } else {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = modifier.testTag(Tags.PHOTO_PREVIEW),
        )
    }
}

/**
 * The thumb renders first and the full image over it; both go through the authenticated loader (6.5).
 * `AppGraph.images` is null in `commonTest`, so the fallback is Coil's singleton — the same one task 11's
 * header falls back to, which `TaldroApplication` installs as the authenticated loader on Android.
 */
@Composable
private fun StoredImage(
    item: ItemDto?,
    imageLoader: ImageLoader?,
    modifier: Modifier = Modifier,
) {
    val loader = imageLoader ?: SingletonImageLoader.get(LocalPlatformContext.current)
    var scale by remember { mutableFloatStateOf(1f) }
    Box(
        modifier.pointerInput(item?.id) {
            detectTransformGestures { _, _, zoom, _ -> scale = (scale * zoom).coerceIn(1f, MAX_ZOOM) }
        },
    ) {
        item?.thumbRef()?.let { thumb ->
            AsyncImage(
                model = thumb,
                contentDescription = null,
                imageLoader = loader,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
        item?.imageRef()?.let { full ->
            AsyncImage(
                model = full,
                contentDescription = null,
                imageLoader = loader,
                contentScale = ContentScale.Fit,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer(scaleX = scale, scaleY = scale)
                        .testTag(Tags.PHOTO_IMAGE),
            )
        }
    }
}

/** 4.6: pinch zoom on the stored image, up to 4×. */
private const val MAX_ZOOM = 4f
