package com.taldro.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier

/**
 * Fixed light and dark schemes following the system; dynamic colour is off by design (spec section 10).
 *
 * The root [Surface] is load-bearing, not decoration. `MaterialTheme` provides a colour scheme and a type scale
 * but **not** `LocalContentColor`, which material3 defaults to `Color.Black`; only a `Surface` (or a `Scaffold`,
 * which is one) derives a content colour from the background it paints. Every screen in this app except `Item`
 * draws its own ground with a plain `Box`/`Column` and `Modifier.background(...)`, so before this wrapper existed
 * every unstyled `Text` in the app rendered black — invisible on a dark scheme, which is how "Revoke", "Sign out",
 * "Haptics", "Theme" and "Leave inventory" came to be black on charcoal once Settings grew a dark-mode toggle.
 *
 * Painting `background` here also sets the content colour to `onBackground` for the whole tree in one place,
 * which is why the fix lives in the theme rather than in nine screens. Anything that paints over it — the scan
 * screen's `StateBackdrop`, the resolve sheet's own `Surface` — keeps working, and its text inherits an ink that
 * is legible on both schemes instead of always-black.
 */
@Composable
fun TaldroTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val extended = if (darkTheme) DarkExtendedColors else LightExtendedColors
    val scheme = if (darkTheme) DarkColors else LightColors
    CompositionLocalProvider(LocalExtendedColors provides extended) {
        MaterialTheme(
            colorScheme = scheme,
            typography = TaldroTypography,
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = scheme.background,
                content = content,
            )
        }
    }
}

/** `MaterialTheme.extended` beside `MaterialTheme.colorScheme`. */
val MaterialTheme.extended: ExtendedColors
    @Composable
    @ReadOnlyComposable
    get() = LocalExtendedColors.current
