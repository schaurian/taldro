package com.taldro.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// The monochrome palette of docs/design/monochrome.md, section 1: black on white in light, white on black in dark,
// and ONE hue, the red of `error`, spent only on errors and destructive actions. The app departs from the older
// "tidewater" contract in docs/design-tokens.md (teal, blue-grey, kraft); monochrome.md is the contract now.
//
// Every M3 role is written out so Material never derives a tonal hue from a seed. `primary`, `secondary` and
// `tertiary` are the same ink, because no second hue exists; their containers are the spec's `--muted` /
// primaryContainer greys. `surfaceTint` is transparent so elevated surfaces are never tinted. Dynamic colour stays
// off (Material You would bring hue back on Android 12+).
//
// Spec tokens that have no M3 role (`--border`, `--disabled-foreground`, the hover and pressed fills, the chart
// series, the scrim's alpha) live in [ExtendedColors].

val LightColors: ColorScheme =
    lightColorScheme(
        primary = Color(0xFF000000),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFE0E0E0),
        onPrimaryContainer = Color(0xFF000000),
        secondary = Color(0xFF000000),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFE0E0E0),
        onSecondaryContainer = Color(0xFF000000),
        // Badges and tags are `--muted` chips with `--foreground` text (spec section 5).
        tertiary = Color(0xFF000000),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFE0E0E0),
        onTertiaryContainer = Color(0xFF000000),
        // `--destructive`: the only hue.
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
        inversePrimary = Color(0xFFFFFFFF), // the dark scheme's primary, legible on inverseSurface
        // Opaque on purpose: M3 components apply their own alpha with `scrim.copy(alpha = ...)`, which replaces
        // any alpha baked in here. The spec's .40 / .70 is `MaterialTheme.extended.scrim`.
        scrim = Color(0xFF000000),
    )

val DarkColors: ColorScheme =
    darkColorScheme(
        primary = Color(0xFFFFFFFF),
        onPrimary = Color(0xFF000000),
        primaryContainer = Color(0xFF333333),
        onPrimaryContainer = Color(0xFFFFFFFF),
        secondary = Color(0xFFFFFFFF),
        onSecondary = Color(0xFF000000),
        secondaryContainer = Color(0xFF333333),
        onSecondaryContainer = Color(0xFFFFFFFF),
        tertiary = Color(0xFFFFFFFF),
        onTertiary = Color(0xFF000000),
        tertiaryContainer = Color(0xFF292929),
        onTertiaryContainer = Color(0xFFFFFFFF),
        error = Color(0xFFFF453A),
        onError = Color(0xFF000000),
        errorContainer = Color(0xFF3D0A08),
        onErrorContainer = Color(0xFFFF453A),
        background = Color(0xFF000000),
        onBackground = Color(0xFFFFFFFF),
        surface = Color(0xFF000000),
        onSurface = Color(0xFFFFFFFF),
        surfaceVariant = Color(0xFF292929),
        onSurfaceVariant = Color(0xFFA3A3A3),
        surfaceTint = Color.Transparent,
        surfaceDim = Color(0xFF000000),
        surfaceBright = Color(0xFF292929),
        surfaceContainerLowest = Color(0xFF000000),
        surfaceContainerLow = Color(0xFF0A0A0A),
        surfaceContainer = Color(0xFF141414),
        surfaceContainerHigh = Color(0xFF1F1F1F),
        surfaceContainerHighest = Color(0xFF292929),
        outline = Color(0xFF8A8A8A),
        outlineVariant = Color(0xFF262626),
        inverseSurface = Color(0xFFFFFFFF),
        inverseOnSurface = Color(0xFF000000),
        inversePrimary = Color(0xFF000000),
        scrim = Color(0xFF000000),
    )
