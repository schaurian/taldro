package com.taldro.app.android

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.taldro.app.platform.SecureSurface
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The secret must not reach a screenshot, a screen recording or the Recents thumbnail. On Android that is one
 * window flag, and this is the test that it is actually set -- and, just as importantly, CLEARED: a window
 * left secure would silently break every screenshot the rest of the app takes, including `BrandMarkTest`.
 */
@RunWith(RobolectricTestRunner::class)
class SecureSurfaceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun flag(): Int = compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE

    /**
     * Mutation: drop the `onDispose { window.clearFlags(FLAG_SECURE) }` -> the third assertion reads
     * FLAG_SECURE and every later screenshot in the suite comes back black.
     */
    @Test
    fun the_window_is_secure_only_while_the_surface_is_composed() {
        val secret = mutableStateOf(false)
        compose.setContent { if (secret.value) SecureSurface() }
        compose.waitForIdle()
        assertEquals(0, flag())
        compose.runOnIdle { secret.value = true }
        compose.waitForIdle()
        assertEquals(WindowManager.LayoutParams.FLAG_SECURE, flag())
        compose.runOnIdle { secret.value = false }
        compose.waitForIdle()
        assertEquals(0, flag())
    }
}
