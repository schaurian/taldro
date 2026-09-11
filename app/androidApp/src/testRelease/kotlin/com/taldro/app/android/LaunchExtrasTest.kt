package com.taldro.app.android

import org.junit.Assert.assertEquals
import org.junit.Test

/** Release build: launch extras are never read (spec 9.1). */
class LaunchExtrasTest {
    @Test
    fun readsNothing() {
        val present = mapOf("base_url" to "http://10.0.2.2:8090", "force_no_index" to "true")::get
        assertEquals(Extras(baseUrl = null, forceNoIndex = false), LaunchExtras.read(present))
    }
}
