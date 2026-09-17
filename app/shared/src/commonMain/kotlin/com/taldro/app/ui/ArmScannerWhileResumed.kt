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
                scanner.applyLifecycle(resumed = state.isAtLeast(Lifecycle.State.RESUMED))
            }
        } finally {
            withContext(NonCancellable) { scanner.disarm() }
        }
    }
}

/**
 * What a lifecycle edge means for a scanner (7.1), as a function rather than as three lines inside a
 * `@Composable`, so the one rule that differs by platform is a unit test on every target.
 *
 * A resume arms an **ambient** scanner only. CoreNFC's `arm()` puts a system sheet on screen (7.5), so an
 * automatic arm there would open one on every foregrounding, before the user has asked for anything; on iOS
 * the only things that may arm are the **Tap to scan** control and the pipeline's per-row re-arm, both of which
 * follow something the user did. A pause always disarms, whichever kind it is: a session that outlives the app
 * being backgrounded is a sheet nobody can dismiss.
 */
internal suspend fun TagScanner.applyLifecycle(resumed: Boolean) {
    if (!resumed) {
        disarm()
        return
    }
    if (ambient) arm()
}
