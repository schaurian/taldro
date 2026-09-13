package com.taldro.app.scan

import com.taldro.app.platform.AppClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/**
 * A scan that arrived with the launch Intent rather than through an armed scanner (spec 7.1, "The OS launch
 * path"): on Android the system's `TECH_DISCOVERED` dispatch, which fires only while taldro is *not* the resumed
 * Activity with reader mode on — a cold launch from the home screen, or a resume over another app or over SignIn.
 *
 * The pipeline cannot take such a scan on arrival: at a cold launch nothing is booted, the session is not restored,
 * no inventory is active and no screen that takes scans is on top, and a scan submitted then is dropped on the
 * inert `INITIAL` context (5.9, first row) or resolved against no inventory. So the gate holds it and delivers it —
 * through the same `ScanPipeline.submit` every other source reaches — at the first moment [ready] is true, exactly
 * once. `AppGraph` defines [ready] as signed in, an inventory active, and a screen that takes scans on top. A later
 * offer before that moment replaces the held one: the user waved a second tag, and the first is stale. Nothing is
 * dropped silently, and nothing is delivered twice.
 *
 * `at` is re-stamped from [clock] as the tag leaves the gate: like `InjectedTagScanner`, the instant recorded is
 * the one the pipeline sees, which is what keeps the 1.5 s dedupe honest against a reader-mode read of the same
 * tag still lying on the phone when the Main graph arms the radio a moment later.
 */
class LaunchScanGate(
    ready: Flow<Boolean>,
    private val clock: AppClock,
    private val deliver: (ScannedTag) -> Unit,
    scope: CoroutineScope,
) {
    private val held = MutableStateFlow<ScannedTag?>(null)

    /** The tag waiting for [ready], or null. `TaldroApp` reads it to bring a screen that takes scans on top. */
    val pending: StateFlow<ScannedTag?> = held.asStateFlow()

    init {
        scope.launch {
            combine(ready, held) { canAct, tag -> tag.takeIf { canAct } }
                .filterNotNull()
                .collect { tag ->
                    // Only the holder that observed this exact tag clears it: an offer that landed in between
                    // keeps its newer tag, and the combine emits again for that one.
                    if (held.compareAndSet(tag, null)) deliver(tag.copy(at = clock.now()))
                }
        }
    }

    /** Holds [tag] until the pipeline can act, replacing any tag still waiting. */
    fun offer(tag: ScannedTag) {
        held.value = tag
    }
}
