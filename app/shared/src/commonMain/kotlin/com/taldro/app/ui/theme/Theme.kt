package com.taldro.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Fixed monochrome light and dark schemes (docs/design/theme.md): black on white, white on black, one red for
 * errors. The caller resolves Settings › Theme (System / Light / Dark) into [darkTheme]. Dynamic colour is off by
 * design, because Material You would bring hue back on Android 12+, and `surfaceTint` is transparent with the root
 * [Surface] at tonal elevation 0, so no surface is tinted.
 *
 * The root [Surface] is load-bearing, not decoration. `MaterialTheme` provides a colour scheme and a type scale
 * but **not** `LocalContentColor`, which material3 defaults to `Color.Black`; only a `Surface` (or a `Scaffold`,
 * which is one) derives a content colour from the background it paints. Every screen in this app except `Item`
 * draws its own ground with a plain `Box`/`Column` and `Modifier.background(...)`, so before this wrapper existed
 * every unstyled `Text` in the app rendered black — invisible on a dark scheme, which is how "Revoke", "Sign out",
 * "Haptics", "Theme" and "Leave inventory" came to be black on charcoal once Settings grew a dark-mode toggle.
 *
 * Painting `background` here also sets the content colour to `onBackground` for the whole tree in one place,
 * which is why the fix lives in the theme rather than in nine screens. Anything that paints over it — Home's
 * scan strip, the resolve sheet's own `Surface` — keeps working, and its text inherits an ink that
 * is legible on both schemes instead of always-black.
 */
@Composable
fun TaldroTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val extended = if (darkTheme) DarkExtendedColors else LightExtendedColors
    val scheme = if (darkTheme) DarkColors else LightColors
    CompositionLocalProvider(LocalExtendedColors provides extended, LocalMonoFamily provides taldroMonoFamily()) {
        MaterialTheme(
            colorScheme = scheme,
            typography = taldroTypography(),
            shapes = TaldroShapes,
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = scheme.background,
                tonalElevation = 0.dp,
                content = content,
            )
        }
    }
}

/**
 * The radius tokens of docs/design/theme.md section 2, mapped onto the three M3 slots the app's own components
 * read: `sm` 6 (chips, badges), `md` 10 (controls: inputs, buttons, list rows), `lg` 16 (cards, sheets, panels, the
 * empty state). `extraSmall` and `extraLarge` keep M3's defaults, because no token names them and nothing here reads
 * them.
 *
 * What this does NOT do, and the reason it is spelled out: it does not touch a `Button`. M3 resolves
 * `ButtonDefaults.shape` from the `CornerFull` shape token straight to `CircleShape`, without consulting
 * `MaterialTheme.shapes` at all — so every filled, outlined and text button in the app stays a pill until its
 * call site passes `shape = MaterialTheme.shapes.medium`. The token file's "never a pill on anything that holds
 * text" is therefore a per-control obligation, and the screen steps of the redesign pick it up where they
 * rebuild each control. `HoldToConfirm`'s label form is the one control this PR already moved off the pill.
 */
val TaldroShapes: Shapes =
    Shapes(
        small = RoundedCornerShape(RADIUS_SM_DP.dp),
        medium = RoundedCornerShape(RADIUS_MD_DP.dp),
        large = RoundedCornerShape(RADIUS_LG_DP.dp),
    )

/** docs/design/theme.md, Radius: chips 6, controls 10, cards and sheets 16. */
const val RADIUS_SM_DP: Int = 6

const val RADIUS_MD_DP: Int = 10

const val RADIUS_LG_DP: Int = 16

/** `MaterialTheme.extended` beside `MaterialTheme.colorScheme`. */
val MaterialTheme.extended: ExtendedColors
    @Composable
    @ReadOnlyComposable
    get() = LocalExtendedColors.current
