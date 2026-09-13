package com.taldro.app.scan

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** `AVCaptureVideoPreviewLayer` in a `UIKitView` arrives with the iOS port (spec 7.5). */
@Composable
actual fun CameraPreview(
    scanner: CodeScanner,
    modifier: Modifier,
) {
    Box(modifier)
}
