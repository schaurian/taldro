package com.taldro.app.android

import com.taldro.app.android.debug.DebugGraph
import com.taldro.app.scan.CompositeTagScanner
import com.taldro.app.scan.NfcTagScanner
import com.taldro.app.scan.TagScanner
import io.ktor.client.engine.HttpClientEngine

/**
 * Debug: the injector beside the radio (9.1, 9.2), so the emulator — where `NfcAdapter.getDefaultAdapter()` is null
 * and the NFC delegate reports `Unavailable` — still reports `Armed`; and `DebugGraph.engineOverride` first, which is
 * how the instrumented tests run the whole app over `FakeTaldroServer` (9.3).
 */
object BuildHooks {
    fun tagScanner(nfc: NfcTagScanner): TagScanner = CompositeTagScanner(listOf(nfc, DebugGraph.injector))

    fun httpEngine(): HttpClientEngine =
        DebugGraph.engineOverride ?: com.taldro.app.platform
            .httpEngine()
}
