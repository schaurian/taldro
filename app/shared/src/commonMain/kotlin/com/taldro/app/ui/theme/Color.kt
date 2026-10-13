package com.taldro.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// The palette of docs/design-tokens.md ("tidewater") — the contract this app shares with the web UI. Warm neutrals,
// a cool teal accent deliberately clear of the green/amber/red the semantic triple spends (see ExtendedColors), a
// quiet blue-grey secondary, and a kraft tertiary that is DECORATIVE ONLY: the item number and the tag chips, never a
// state.
//
// Every role the doc names carries the doc's hex verbatim. The roles it does not name are derived from the ramps it
// publishes (brand, kraft, gray, dark; 0 lightest to 9 darkest) and are marked `derived: <ramp>[<index>]` so the
// contract can absorb them. Nothing here is generated from a seed: a generated scheme is what produced the pale-peach
// dark variant that was rejected.

val LightColors: ColorScheme =
    lightColorScheme(
        primary = Color(0xFF0C6871),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFBFEBEF),
        onPrimaryContainer = Color(0xFF00363B),
        // A desaturated blue-grey off the primary's hue: selected rows and quiet banners, which must not read as
        // the accent itself.
        secondary = Color(0xFF4D6366),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFD3E6E8),
        onSecondaryContainer = Color(0xFF0B1F21),
        // Kraft: the cardboard of the mark's box. Decorative only — never a state.
        tertiary = Color(0xFF7A5B30),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFF2E2C4),
        onTertiaryContainer = Color(0xFF2B1D07),
        error = Color(0xFFA4212B),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD8),
        onErrorContainer = Color(0xFF410007),
        background = Color(0xFFF6F3EE),
        onBackground = Color(0xFF1A1714), // derived: gray[9] — the doc's onSurface, which is the same ink.
        surface = Color(0xFFFFFFFF),
        onSurface = Color(0xFF1A1714),
        surfaceVariant = Color(0xFFEDE7DE),
        onSurfaceVariant = Color(0xFF554D44),
        surfaceTint = Color(0xFF0C6871), // derived: brand[7] — primary, as M3 requires.
        // The elevation ladder. M3 wants five distinct containers; the warm ramp's light end only reaches gray[2]
        // before the pending ink drops under 4.5:1 on it, so the fourth step is the OKLab midpoint of gray[1] and
        // gray[2].
        surfaceDim = Color(0xFFE0D9CF), // derived: gray[2]
        surfaceBright = Color(0xFFFFFFFF), // derived: surface
        surfaceContainerLowest = Color(0xFFFFFFFF), // derived: surface
        surfaceContainerLow = Color(0xFFF6F3EE), // derived: gray[0], the doc's background
        surfaceContainer = Color(0xFFEDE7DE), // derived: gray[1], the doc's surfaceVariant
        surfaceContainerHigh = Color(0xFFE6E0D6), // derived: midway gray[1] → gray[2]
        surfaceContainerHighest = Color(0xFFE0D9CF), // derived: gray[2]
        // M3's `outline` is the CONTROL boundary -- an OutlinedTextField's border, an OutlinedButton's,
        // a Checkbox's -- and `outlineVariant` is the decorative edge. The doc's `outline` (#D4CCC0) is the
        // decorative one and measures 1.59:1 against the surface: fine for a card, which is identified by
        // what is inside it, and short of WCAG 1.4.11's 3:1 for a field whose edge is the only thing saying
        // where the control is. So the two roles take the doc's two outline values rather than one value and
        // a shade of it.
        outline = Color(0xFF7A7268), // the doc's outlineStrong — gray[6], 4.74:1 on surface
        outlineVariant = Color(0xFFD4CCC0), // the doc's outline — gray[3], the decorative edge
        inverseSurface = Color(0xFF1D1A16), // derived: dark[7], the dark scheme's surface
        inverseOnSurface = Color(0xFFF2EDE5), // derived: dark[0], the dark scheme's onSurface
        inversePrimary = Color(0xFF4FC1CC), // derived: brand[4], the dark scheme's primary
        scrim = Color(0xFF000000),
    )

val DarkColors: ColorScheme =
    darkColorScheme(
        primary = Color(0xFF4FC1CC),
        onPrimary = Color(0xFF00363B),
        primaryContainer = Color(0xFF0A4F57),
        onPrimaryContainer = Color(0xFFBFEBEF),
        secondary = Color(0xFFB2CBCE),
        onSecondary = Color(0xFF1D3437),
        secondaryContainer = Color(0xFF354B4E),
        onSecondaryContainer = Color(0xFFD3E6E8),
        tertiary = Color(0xFFDDB97F),
        onTertiary = Color(0xFF3D2A0B),
        tertiaryContainer = Color(0xFF5B4422),
        onTertiaryContainer = Color(0xFFF2E2C4),
        error = Color(0xFFF2796F),
        onError = Color(0xFF5F000B),
        errorContainer = Color(0xFF8B1A24),
        onErrorContainer = Color(0xFFFFDAD8),
        background = Color(0xFF13110E),
        onBackground = Color(0xFFF2EDE5), // derived: dark[0] — the doc's onSurface, the same ink.
        surface = Color(0xFF1D1A16),
        onSurface = Color(0xFFF2EDE5),
        surfaceVariant = Color(0xFF29251F),
        onSurfaceVariant = Color(0xFFB8AFA3),
        surfaceTint = Color(0xFF4FC1CC), // derived: brand[4] — primary.
        surfaceDim = Color(0xFF13110E), // derived: dark[8], the doc's background
        surfaceBright = Color(0xFF39342D), // derived: dark[5]
        surfaceContainerLowest = Color(0xFF0B0A08), // derived: dark[9]
        surfaceContainerLow = Color(0xFF13110E), // derived: dark[8]
        surfaceContainer = Color(0xFF1D1A16), // derived: dark[7], the doc's surface
        surfaceContainerHigh = Color(0xFF29251F), // derived: dark[6], the doc's surfaceVariant
        surfaceContainerHighest = Color(0xFF39342D), // derived: dark[5]; dark[4] is outlineVariant, too pale here
        // See the light scheme: `outline` is the control boundary and `outlineVariant` the decorative edge.
        outline = Color(0xFF847B70), // the doc's outlineStrong — dark[3], 4.17:1 on surface
        outlineVariant = Color(0xFF4A443B), // the doc's outline — dark[4], the decorative edge
        inverseSurface = Color(0xFFF2EDE5), // derived: dark[0]
        inverseOnSurface = Color(0xFF1D1A16), // derived: dark[7]
        inversePrimary = Color(0xFF0C6871), // derived: brand[7], the light scheme's primary
        scrim = Color(0xFF000000),
    )
