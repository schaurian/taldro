package com.taldro.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.taldro.app.scan.TagScanner
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Arming is app-scoped (spec 7.1): ON_RESUME arms, ON_PAUSE disarms, and the hardware stays armed on Scan, Item,
 * Browse and the inert screens alike — it is the pipeline's ScanContext routing (task 7) that decides what a scan
 * does, never the hardware.
 *
 * Leaving the `Main` graph is sign-out, and `Session.signOut` already disarms through `SessionParts.scanner` (task 3),
 * so this composable owns only the resume/pause half; the `finally` covers the ordinary case of the effect leaving the
 * composition. Both calls are idempotent.
 */
@Composable
fun ArmScannerWhileResumed(scanner: TagScanner) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(scanner, lifecycle) {
        try {
            lifecycle.currentStateFlow.collect { state ->
                if (state.isAtLeast(Lifecycle.State.RESUMED)) scanner.arm() else scanner.disarm()
            }
        } finally {
            withContext(NonCancellable) { scanner.disarm() }
        }
    }
}
