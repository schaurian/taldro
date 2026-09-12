package com.taldro.app.scan

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * The QR seam (spec 7.2). Only the interface lands in this task: `CameraPreview` and `MlKitCodeScanner` are task 12's,
 * and an `expect` composable without its `actual` would not compile here.
 */
interface CodeScanner {
    /** Cold: collecting binds the camera and analysis; cancelling releases both. At most one emission per payload
     *  per 1500 ms. */
    val codes: Flow<ScannedTag>
    val state: StateFlow<CodeScannerState>
    val torchAvailable: StateFlow<Boolean>

    suspend fun requestPermission(): Boolean

    fun setTorch(on: Boolean)
}
