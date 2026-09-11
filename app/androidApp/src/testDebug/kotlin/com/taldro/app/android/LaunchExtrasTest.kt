package com.taldro.app.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** Debug build: the launch-extras reader of spec 9.3. */
class LaunchExtrasTest {
    private fun extras(vararg pairs: Pair<String, String>): (String) -> String? = mapOf(*pairs)::get

    @Test
    fun readsBaseUrlAndForceNoIndex() {
        val read = LaunchExtras.read(extras("base_url" to "http://10.0.2.2:8090", "force_no_index" to "true"))
        assertEquals(Extras(baseUrl = "http://10.0.2.2:8090", forceNoIndex = true), read)
    }

    @Test
    fun defaultsWhenAbsent() {
        assertEquals(Extras(baseUrl = null, forceNoIndex = false), LaunchExtras.read(extras()))
    }

    @Test
    fun forceNoIndexIsOnlyTheStringTrue() {
        assertFalse(LaunchExtras.read(extras("force_no_index" to "yes")).forceNoIndex)
        assertFalse(LaunchExtras.read(extras("force_no_index" to "")).forceNoIndex)
        assertFalse(LaunchExtras.read(extras("force_no_index" to "True")).forceNoIndex)
    }

    @Test
    fun blankBaseUrlReadsAsAbsent() {
        assertNull(LaunchExtras.read(extras("base_url" to "  ")).baseUrl)
    }
}
