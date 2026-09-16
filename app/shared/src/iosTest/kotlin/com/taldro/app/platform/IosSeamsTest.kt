package com.taldro.app.platform

import io.ktor.client.engine.darwin.DarwinClientEngineConfig
import kotlin.test.Test
import kotlin.test.assertTrue

class IosSeamsTest {
    /** The engine is the seam TaldroClient runs on (spec 7.4). A stub that throws fails here. */
    @Test
    fun httpEngineIsDarwin() {
        val engine = httpEngine()
        assertTrue(engine.config is DarwinClientEngineConfig, "expected Darwin, got ${engine.config}")
        engine.close()
    }

    /** Spec 4.1: the token name is "<device model> (taldro)". A throwing stub fails sign-in. */
    @Test
    fun deviceModelIsNotEmpty() = assertTrue(deviceModel().isNotBlank())

    /** Spec 4.8: `settings.version` renders this verbatim. The test bundle has no version, so "unknown". */
    @Test
    fun appVersionIsReadable() = assertTrue(appVersion().isNotBlank())

    /** The real UIKit generators, on the simulator; the table itself is asserted in IosHapticsTest. */
    @Test
    fun theRealHapticsNeverThrows() {
        val h = haptics()
        h.enabled = true
        Feedback.entries.forEach { h.play(it, 1f) }
    }
}
