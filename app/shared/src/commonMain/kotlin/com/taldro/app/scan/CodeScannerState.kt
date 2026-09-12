package com.taldro.app.scan

/** Camera and permission state for the QR seam (spec 7.2). Task 12 ships the Android implementation. */
sealed interface CodeScannerState {
    data object NoCamera : CodeScannerState

    data object PermissionRequired : CodeScannerState

    /** Denied permanently; the UI offers `openAppSystemSettings()`. */
    data object PermissionDenied : CodeScannerState

    data object Ready : CodeScannerState

    data object Active : CodeScannerState
}
