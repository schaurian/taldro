package com.taldro.app.scan

import com.taldro.app.platform.AppClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.time.Duration

/**
 * The debug build's and the instrumented tests' scan source (spec 9.2). `inject` is fire-and-forget: it launches on
 * `scope`, waits out `delay`, then stamps `clock.now()` — the *emission* time, not the call time, so a delayed
 * injection carries the instant the pipeline sees it and a flow can assert the 150 ms skeleton.
 *
 * Emission does not depend on `state`: the hook must answer before any screen has armed it. What a scan then *does* is
 * `ScanContext` routing in the pipeline (task 7), which drops scans on inert screens.
 */
class InjectedTagScanner(
    private val scope: CoroutineScope,
    private val clock: AppClock,
) : TagScanner {
    private val flow =
        MutableSharedFlow<ScannedTag>(
            replay = 0,
            extraBufferCapacity = 8,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    override val tags: SharedFlow<ScannedTag> = flow.asSharedFlow()

    private val mutableState = MutableStateFlow<ScannerState>(ScannerState.Disarmed)
    override val state: StateFlow<ScannerState> = mutableState.asStateFlow()

    /** NFC values are lower-cased as `NfcTagScanner` would; QR and MANUAL payloads go verbatim (9.2). */
    fun inject(
        value: String,
        source: ScanSource = ScanSource.NFC,
        delay: Duration = Duration.ZERO,
    ) {
        val payload = if (source == ScanSource.NFC) value.lowercase() else value
        scope.launch {
            if (delay > Duration.ZERO) {
                // Fully qualified: the parameter shadows the name in this scope.
                kotlinx.coroutines.delay(delay)
            }
            flow.emit(ScannedTag(payload, source, clock.now()))
        }
    }

    override suspend fun arm() {
        mutableState.value = ScannerState.Armed
    }

    override suspend fun disarm() {
        mutableState.value = ScannerState.Disarmed
    }
}
