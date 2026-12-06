package com.taldro.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import kotlin.math.roundToInt

// The palette of docs/design/theme.md: dark text on white in light, white text on a configurable dark grey
// ([DarkBase]) in dark, neutral greys for surfaces and edges, and taldro's colours as accents -- the teal brand
// (`primary`), kraft for the decorative item number and tag chips (`tertiary`), and the red of `error`. Green and
// amber (resolved / pending) live in [ExtendedColors]. `secondary` is the neutral ink, so Material never invents a
// second accent.
//
// Every M3 role is written out so Material never derives a tonal hue from a seed. `surfaceTint` is transparent so
// elevated surfaces are never tinted. Dynamic colour stays off (Material You would replace the brand on Android 12+).
//
// Spec tokens that have no M3 role (`--border`, `--disabled-foreground`, the hover and pressed fills, the semantic
// states, the chart series, the scrim's alpha) live in [ExtendedColors].

val LightColors: ColorScheme =
    lightColorScheme(
        // The brand: taldro's teal.
        primary = Color(0xFF0C6871),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFBFEBEF),
        onPrimaryContainer = Color(0xFF00363B),
        // The neutral ink: a selected row, a neutral filled control.
        secondary = Color(0xFF000000),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFE0E0E0),
        onSecondaryContainer = Color(0xFF000000),
        // Kraft, the cardboard of the mark's box: DECORATIVE ONLY (item numbers, tag chips), never a state.
        tertiary = Color(0xFF7A5B30),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFF2E2C4),
        onTertiaryContainer = Color(0xFF2B1D07),
        // `--destructive`: errors and destructive actions only.
        error = Color(0xFFD70015),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFE9E7),
        onErrorContainer = Color(0xFFD70015),
        background = Color(0xFFFFFFFF),
        onBackground = Color(0xFF000000),
        surface = Color(0xFFFFFFFF),
        onSurface = Color(0xFF000000),
        surfaceVariant = Color(0xFFE0E0E0), // `--muted`
        onSurfaceVariant = Color(0xFF525252), // `--muted-foreground`
        surfaceTint = Color.Transparent,
        surfaceDim = Color(0xFFE0E0E0),
        surfaceBright = Color(0xFFFFFFFF),
        surfaceContainerLowest = Color(0xFFFFFFFF), // `--background`
        surfaceContainerLow = Color(0xFFFAFAFA), // `--card`
        surfaceContainer = Color(0xFFF5F5F5), // `--popover`: sheets, menus
        surfaceContainerHigh = Color(0xFFEBEBEB), // dialogs
        surfaceContainerHighest = Color(0xFFE0E0E0), // `--muted`
        // `outline` is the CONTROL edge (`--input`, WCAG 1.4.11); `outlineVariant` is the decorative `--divider`.
        outline = Color(0xFF767676),
        outlineVariant = Color(0xFFE5E5E5),
        inverseSurface = Color(0xFF000000),
        inverseOnSurface = Color(0xFFFFFFFF),
        inversePrimary = Color(0xFF4FC1CC), // the dark scheme's primary, legible on inverseSurface
        // Opaque on purpose: M3 components apply their own alpha with `scrim.copy(alpha = ...)`, which replaces
        // any alpha baked in here. The spec's .40 / .70 is `MaterialTheme.extended.scrim`.
        scrim = Color(0xFF000000),
    )

/**
 * The dark scheme's ONE base colour. The owner asked for a dark grey rather than full black, and for it to be
 * configurable (2026-12-06): change this value and every dark surface, edge and on-fill ink follows -- the same
 * base as the web's `--dark-base` / `DARK_BASE` (ui/web/src/theme.ts), mixed the same way (docs/design/theme.md,
 * "The dark base"). Text, control edges and the red are fixed and keep their contrast floors for a base up to about
 * #222222. The Android night splash (values-night/colors.xml) and the iOS dark launch colour cannot read a Kotlin
 * constant; LaunchColorsTest holds them to this one.
 */
val DarkBase: Color = Color(0xFF1A1A1A)

/** The dark destructive red: #FF453A measured under 4.5:1 on the grey sheets, this one does not. */
private val DarkRed = Color(0xFFFF6961)

/** The dark accents: the teal brand and kraft. Green and amber are in [ExtendedColors]. */
private val DarkTeal = Color(0xFF4FC1CC)
private val DarkKraft = Color(0xFFDDB97F)

/**
 * `color-mix(in srgb, base, other percent%)`, rounded to 8 bits per channel the way a browser paints it, so a dark
 * surface here is the same pixel as on the web. (Compose's `lerp` mixes in Oklab and would drift.)
 */
fun mixSrgb(
    base: Color,
    other: Color,
    percent: Int,
): Color {
    fun ch(
        b: Float,
        o: Float,
    ): Int = ((b * (PERCENT - percent) + o * percent) / PERCENT * CHANNEL_MAX).roundToInt()
    return Color(ch(base.red, other.red), ch(base.green, other.green), ch(base.blue, other.blue))
}

private const val PERCENT = 100f
private const val CHANNEL_MAX = 255f

/** The dark surfaces and edges, as the percentage of white mixed into the base (the web's `darkSteps`). */
object DarkSteps {
    const val CARD = 3
    const val POPOVER = 6
    const val DIALOG = 9
    const val DIVIDER = 10
    const val MUTED = 12
    const val BORDER = 16

    /** The tinted containers: the percentage of their hue mixed into the base (the web's `darkTints`). */
    const val PRIMARY_CONTAINER = 20
    const val STATE_CONTAINER = 16
    const val ERROR_CONTAINER = 12
}

/** base + [percent]% white. */
fun darkStep(
    percent: Int,
    base: Color = DarkBase,
): Color = mixSrgb(base, Color.White, percent)

/** The whole dark scheme for a given [base]: [DarkColors] is this at [DarkBase]. */
fun darkColors(base: Color): ColorScheme =
    darkColorScheme(
        primary = DarkTeal,
        // The ink on every light fill is the base: nothing in the dark scheme is pure black.
        onPrimary = base,
        primaryContainer = mixSrgb(base, DarkTeal, DarkSteps.PRIMARY_CONTAINER),
        onPrimaryContainer = Color(0xFFBFEBEF),
        secondary = Color(0xFFFFFFFF),
        onSecondary = base,
        secondaryContainer = darkStep(DarkSteps.BORDER, base),
        onSecondaryContainer = Color(0xFFFFFFFF),
        tertiary = DarkKraft,
        onTertiary = base,
        tertiaryContainer = mixSrgb(base, DarkKraft, DarkSteps.STATE_CONTAINER),
        onTertiaryContainer = Color(0xFFF2E2C4),
        error = DarkRed,
        onError = base,
        errorContainer = mixSrgb(base, DarkRed, DarkSteps.ERROR_CONTAINER),
        onErrorContainer = DarkRed,
        background = base,
        onBackground = Color(0xFFFFFFFF),
        surface = base,
        onSurface = Color(0xFFFFFFFF),
        surfaceVariant = darkStep(DarkSteps.MUTED, base),
        onSurfaceVariant = Color(0xFFADADAD),
        surfaceTint = Color.Transparent,
        surfaceDim = base,
        surfaceBright = darkStep(DarkSteps.MUTED, base),
        surfaceContainerLowest = base,
        surfaceContainerLow = darkStep(DarkSteps.CARD, base),
        surfaceContainer = darkStep(DarkSteps.POPOVER, base),
        surfaceContainerHigh = darkStep(DarkSteps.DIALOG, base),
        surfaceContainerHighest = darkStep(DarkSteps.MUTED, base),
        outline = Color(0xFF8A8A8A),
        outlineVariant = darkStep(DarkSteps.DIVIDER, base),
        inverseSurface = Color(0xFFFFFFFF),
        inverseOnSurface = base,
        inversePrimary = Color(0xFF0C6871),
        // The scrim stays black: it is a translucent overlay (`MaterialTheme.extended.scrim`), not a surface.
        scrim = Color(0xFF000000),
    )

val DarkColors: ColorScheme = darkColors(DarkBase)
