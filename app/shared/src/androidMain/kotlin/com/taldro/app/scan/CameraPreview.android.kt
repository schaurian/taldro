package com.taldro.app.scan

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.receiveAsFlow

@Composable
actual fun CameraPreview(
    scanner: CodeScanner,
    modifier: Modifier,
) {
    val mlKit = scanner as? MlKitCodeScanner
    if (mlKit == null) {
        Box(modifier)
        return
    }
    val context = LocalContext.current
    val state by mlKit.state.collectAsStateWithLifecycle()
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            mlKit.onPermissionResult(granted)
        }
    // Spec 7.2: the permission request lives here, so it works whatever panel is drawn over the surface.
    LaunchedEffect(mlKit) {
        mlKit.refreshState()
        mlKit.permissionRequests.receiveAsFlow().collect {
            launcher.launch(Manifest.permission.CAMERA)
        }
    }
    if (state == CodeScannerState.NoCamera || state == CodeScannerState.PermissionRequired ||
        state == CodeScannerState.PermissionDenied
    ) {
        Box(modifier)
        return
    }
    // COMPATIBLE renders under the emulator's swiftshader (spec 7.2).
    val previewView =
        remember(context) {
            PreviewView(context).apply {
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }
        }
    LaunchedEffect(previewView, state) {
        mlKit.bindPreview(previewView.surfaceProvider)
    }
    DisposableEffect(mlKit) {
        onDispose { mlKit.unbindPreview() }
    }
    AndroidView(factory = { previewView }, modifier = modifier)
}
