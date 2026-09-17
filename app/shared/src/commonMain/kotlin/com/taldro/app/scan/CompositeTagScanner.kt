package com.taldro.app.scan

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Merges delegates (spec 7.1, 9.2). `tags` republishes every delegate's emissions through this class's own hot
 * SharedFlow, so the composite honours the 7.1 buffering contract rather than exposing a bare `merge()`.
 *
 * `arm()` and `disarm()` reach every delegate in list order and never skip one: the emulator's `NfcTagScanner` stays
 * `Unavailable` while the injector goes `Armed`, which is what makes the composite report `Armed` there.
 */
class CompositeTagScanner(
    private val delegates: List<TagScanner>,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : TagScanner {
    private val flow =
        MutableSharedFlow<ScannedTag>(
            replay = 0,
            extraBufferCapacity = 8,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    override val tags: SharedFlow<ScannedTag> = flow.asSharedFlow()

    /**
     * `all`, not `any` (7.1): [arm] reaches every delegate, so one session-modal delegate is enough to make an
     * automatic arm put a system sheet on screen. A composite that holds `CoreNfcTagScanner` is therefore armed
     * by a gesture only, and the injector beside it emits without being armed at all (9.2).
     */
    override val ambient: Boolean = delegates.all { it.ambient }

    override val state: StateFlow<ScannerState> =
        combine(delegates.map { it.state }) { states -> mergeStates(states.toList()) }
            .stateIn(
                scope = scope,
                started = SharingStarted.Eagerly,
                initialValue = mergeStates(delegates.map { it.state.value }),
            )

    init {
        scope.launch {
            delegates.map { it.tags }.merge().collect { flow.emit(it) }
        }
    }

    override suspend fun arm() {
        delegates.forEach { it.arm() }
    }

    override suspend fun disarm() {
        delegates.forEach { it.disarm() }
    }

    companion object {
        /**
         * Highest present state wins, in this order: Armed > Reading > RequiresGesture > Disabled > Disarmed >
         * Unavailable. "Armed if any delegate is armed" is the rule spec 7.1 fixes; the rest follows from what the UI
         * has to tell the user — a working scanner beats a live session, a live session beats "tap to scan", and a
         * switched-off radio is worth reporting over a merely disarmed one. No delegates at all is Unavailable.
         */
        fun mergeStates(states: List<ScannerState>): ScannerState =
            PRIORITY.firstOrNull { it in states } ?: ScannerState.Unavailable

        private val PRIORITY =
            listOf(
                ScannerState.Armed,
                ScannerState.Reading,
                ScannerState.RequiresGesture,
                ScannerState.Disabled,
                ScannerState.Disarmed,
                ScannerState.Unavailable,
            )
    }
}
