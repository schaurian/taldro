package com.taldro.app.scan

import android.nfc.NfcAdapter
import androidx.activity.ComponentActivity
import com.taldro.app.platform.AppClock
import com.taldro.app.platform.PlatformContext
import com.taldro.app.platform.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Ambient NFC reading (spec 7.1). Reader mode is bound to whichever Activity is in the foreground, which
 * `TaldroApplication` tracks and hands over as `activityProvider`; with no foreground Activity there is nothing to
 * arm and the state only records the radio.
 *
 * Reading a UID needs no `connect()`, so there is no mid-read failure to report and no `Reading` state on Android.
 * `clock` is this task's addition to the spec's one-parameter constructor (defect 10): the emission timestamp has to
 * come from the same seam the rest of the app reads, so a test can build one over `FakeClock`.
 */
class NfcTagScanner(
    private val activityProvider: () -> ComponentActivity?,
    private val clock: AppClock = SystemClock,
) : TagScanner {
    private val flow =
        MutableSharedFlow<ScannedTag>(
            replay = 0,
            extraBufferCapacity = 8,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    override val tags: SharedFlow<ScannedTag> = flow.asSharedFlow()

    private val mutableState = MutableStateFlow(readState(armed = false))
    override val state: StateFlow<ScannerState> = mutableState.asStateFlow()

    @Volatile
    private var armed = false

    // `Tag.uid()` is shared with the OS launch path (`NfcTagIntents`): one derivation, so a tag that launched the
    // app and one read here produce the same `ScannedTag` for the same bytes. The UID is the rule on iOS too
    // (`ScannedTag.nfcRead`), so the same sticker is the same tag on both phones.
    private val callback =
        NfcAdapter.ReaderCallback { tag ->
            flow.tryEmit(ScannedTag.nfc(tag.uid(), clock.now()))
        }

    override suspend fun arm() {
        armed = true
        withContext(Dispatchers.Main.immediate) {
            bindReaderMode()
            mutableState.value = readState(armed)
        }
    }

    override suspend fun disarm() {
        armed = false
        withContext(Dispatchers.Main.immediate) {
            val activity = activityProvider()
            if (activity != null) adapter()?.disableReaderMode(activity)
            mutableState.value = readState(armed)
        }
    }

    /** Called by MainActivity on ACTION_ADAPTER_STATE_CHANGED and on resume (7.1). */
    fun onAdapterStateChanged() {
        if (armed) bindReaderMode()
        mutableState.value = readState(armed)
    }

    /** Binds reader mode to the foreground Activity, when there is one and the radio is on. */
    private fun bindReaderMode() {
        val activity = activityProvider()
        val adapter = adapter()
        if (activity != null && adapter != null && adapter.isEnabled) {
            adapter.enableReaderMode(activity, callback, FLAGS, null)
        }
    }

    private fun adapter(): NfcAdapter? = NfcAdapter.getDefaultAdapter(PlatformContext.context)

    private fun readState(armed: Boolean): ScannerState {
        val adapter = adapter() ?: return ScannerState.Unavailable
        return when {
            !adapter.isEnabled -> ScannerState.Disabled
            armed -> ScannerState.Armed
            else -> ScannerState.Disarmed
        }
    }

    private companion object {
        const val FLAGS =
            NfcAdapter.FLAG_READER_NFC_A or
                NfcAdapter.FLAG_READER_NFC_B or
                NfcAdapter.FLAG_READER_NFC_F or
                NfcAdapter.FLAG_READER_NFC_V or
                NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK or
                NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS
    }
}
