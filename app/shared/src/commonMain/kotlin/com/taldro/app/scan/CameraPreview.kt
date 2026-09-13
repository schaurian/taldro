package com.taldro.app.scan

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * The live camera surface (spec 7.2). It also owns the camera-permission request: the Android actual
 * launches `ActivityResultContracts.RequestPermission` for every `CodeScanner.requestPermission()` call,
 * so it is composed in camera mode even while the permission panel covers it.
 */
@Composable
expect fun CameraPreview(
    scanner: CodeScanner,
    modifier: Modifier = Modifier,
)
