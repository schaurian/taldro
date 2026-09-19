package com.taldro.app.platform

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext

/**
 * `FLAG_SECURE`, for as long as the caller is composed.
 *
 * The flag is a WINDOW property, so it is set and cleared rather than scoped by Compose: `onDispose` is not
 * tidiness here. A window left secure makes every later capture in the same process come back black --
 * `BrandMarkTest` and `AuthShotsTest` both capture in this process -- and the symptom appears in a test that
 * has nothing to do with tokens, which is the hardest kind of failure to trace back.
 *
 * The Activity is found by unwrapping the `ContextWrapper` chain because `LocalContext.current` inside a
 * Compose hierarchy can be a themed wrapper rather than the Activity itself.
 */
@Composable
actual fun SecureSurface() {
    val context = LocalContext.current
    DisposableEffect(context) {
        val window = context.findActivity()?.window
        window?.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
