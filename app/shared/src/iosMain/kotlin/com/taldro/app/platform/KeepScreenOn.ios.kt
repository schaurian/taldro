package com.taldro.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import platform.UIKit.UIApplication

/**
 * Holds the screen awake while composed (spec 3.3, 7.4); `Scan` uses it. Idempotent and self-clearing,
 * like the Android actual's FLAG_KEEP_SCREEN_ON: leaving the composition always puts the idle timer back.
 */
@Composable
actual fun KeepScreenOn(enabled: Boolean) {
    DisposableEffect(enabled) {
        UIApplication.sharedApplication.idleTimerDisabled = enabled
        onDispose { UIApplication.sharedApplication.idleTimerDisabled = false }
    }
}
