package com.taldro.app.scan

/**
 * What the hardware is doing (spec 7.1). `Armed` is ambient reading (Android reader mode); `RequiresGesture` and
 * `Reading` are the session-modal shape iOS needs (7.5) and no Android implementation ever reports them.
 */
sealed interface ScannerState {
    data object Unavailable : ScannerState

    data object Disabled : ScannerState

    data object Disarmed : ScannerState

    data object Armed : ScannerState

    data object RequiresGesture : ScannerState

    data object Reading : ScannerState
}
