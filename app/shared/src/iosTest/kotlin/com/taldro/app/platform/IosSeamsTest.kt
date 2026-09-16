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
}
