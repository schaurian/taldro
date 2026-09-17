package com.taldro.app.scan

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.ExperimentalForeignApi
import platform.AVFoundation.AVCaptureVideoPreviewLayer
import platform.AVFoundation.AVLayerVideoGravityResizeAspectFill
import platform.UIKit.UIView

/**
 * The live camera surface (spec 7.2). Unlike the Android actual this does NOT own a permission request:
 * iOS presents the camera alert from `requestAccessForMediaType` itself, so `AvFoundationCodeScanner`
 * owns the whole permission dance and this composable is only the layer.
 */
@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun CameraPreview(
    scanner: CodeScanner,
    modifier: Modifier,
) {
    val av = scanner as? AvFoundationCodeScanner
    if (av == null) {
        Box(modifier)
        return
    }
    val state by av.state.collectAsState()
    LaunchedEffect(av) { av.refreshState() }
    if (state == CodeScannerState.NoCamera ||
        state == CodeScannerState.PermissionRequired ||
        state == CodeScannerState.PermissionDenied
    ) {
        Box(modifier)
        return
    }
    UIKitView(
        factory = {
            val container = UIView()
            val layer = AVCaptureVideoPreviewLayer(session = av.session)
            layer.videoGravity = AVLayerVideoGravityResizeAspectFill
            container.layer.addSublayer(layer)
            container
        },
        // The layer does not follow its host view's bounds on its own; without this the preview is a
        // zero-sized rectangle in the top-left corner on every device whose width is not the default.
        update = { container ->
            (container.layer.sublayers?.firstOrNull() as? AVCaptureVideoPreviewLayer)?.setFrame(container.bounds)
        },
        modifier = modifier,
    )
}
