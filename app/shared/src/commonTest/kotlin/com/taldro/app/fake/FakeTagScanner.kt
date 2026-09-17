package com.taldro.app.fake

import com.taldro.app.scan.ScanSource
import com.taldro.app.scan.ScannedTag
import com.taldro.app.scan.ScannerState
import com.taldro.app.scan.TagScanner
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Test TagScanner (plan "Test harness interface"): `emit` pushes a ScannedTag like a physical tap; `state` is settable.
 * Distinct from InjectedTagScanner, which is the debug build's source. `arm()` and `disarm()` leave `Unavailable` and
 * `Disabled` alone, as the hardware scanner does, so a delegate can stand in for an emulator without a radio.
 */
class FakeTagScanner(
    private val clock: FakeClock,
    initial: ScannerState = ScannerState.Armed,
    /** False stands in for CoreNFC, whose `arm()` opens a system sheet (7.5). */
    override val ambient: Boolean = true,
) : TagScanner {
    private val flow =
        MutableSharedFlow<ScannedTag>(
            replay = 0,
            extraBufferCapacity = 8,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    override val tags: SharedFlow<ScannedTag> = flow.asSharedFlow()
    override val state: MutableStateFlow<ScannerState> = MutableStateFlow(initial)

    var armCalls: Int = 0
        private set
    var disarmCalls: Int = 0
        private set

    fun emit(
        value: String,
        source: ScanSource = ScanSource.NFC,
    ) {
        flow.tryEmit(ScannedTag(value, source, clock.now()))
    }

    override suspend fun arm() {
        armCalls += 1
        if (state.value != ScannerState.Unavailable && state.value != ScannerState.Disabled) {
            state.value = ScannerState.Armed
        }
    }

    override suspend fun disarm() {
        disarmCalls += 1
        if (state.value != ScannerState.Unavailable && state.value != ScannerState.Disabled) {
            state.value = ScannerState.Disarmed
        }
    }
}
