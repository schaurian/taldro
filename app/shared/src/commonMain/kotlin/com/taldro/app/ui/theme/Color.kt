package com.taldro.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// The palette of docs/design-tokens.md — the contract this app shares with the web UI. Warm neutrals, a cool teal
// accent, and a brand hue deliberately clear of the green/amber/red the semantic triple spends (see ExtendedColors).
//
// Every role the doc names carries the doc's hex verbatim. The roles it does not name are derived from the ramps it
// publishes (teal, gray, dark; 0 lightest to 9 darkest) and are marked `derived: <ramp>[<index>]` so the contract can
// absorb them. Nothing here is generated from a seed: a generated scheme is what produced the pale-peach dark variant
// that was rejected.

val LightColors: ColorScheme =
    lightColorScheme(
        primary = Color(0xFF0F6E77),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFB8ECF0),
        onPrimaryContainer = Color(0xFF00373C),
        // derived: teal[8] — a deeper, quieter teal than primary. Teal is the only accent hue the contract publishes,
        // so secondary and tertiary walk down the same ramp rather than inventing a hue the web side has never seen.
        secondary = Color(0xFF0B555C),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFCDEFF1), // derived: teal[1]
        onSecondaryContainer = Color(0xFF073F44), // derived: teal[9]
        tertiary = Color(0xFF073F44), // derived: teal[9]
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFE6F7F8), // derived: teal[0]
        onTertiaryContainer = Color(0xFF073F44), // derived: teal[9]
        error = Color(0xFFA4212B),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD8),
        onErrorContainer = Color(0xFF410007),
        background = Color(0xFFFAF8F5),
        onBackground = Color(0xFF1A1714), // derived: gray[9] — the doc's onSurface, which is the same ink.
        surface = Color(0xFFFFFFFF),
        onSurface = Color(0xFF1A1714),
        surfaceVariant = Color(0xFFF0EBE4),
        onSurfaceVariant = Color(0xFF5A5249),
        surfaceTint = Color(0xFF0F6E77), // derived: teal[7] — primary, as M3 requires.
        // The elevation ladder. M3 wants five distinct containers; the warm ramp's light end only reaches gray[2]
        // before primary drops under 4.5:1 on it, so the fourth step borrows the doc's own Disabled/fill value.
        surfaceDim = Color(0xFFE4DDD3), // derived: gray[2]
        surfaceBright = Color(0xFFFFFFFF), // derived: surface
        surfaceContainerLowest = Color(0xFFFFFFFF), // derived: surface
        surfaceContainerLow = Color(0xFFFAF8F5), // derived: gray[0], the doc's background
        surfaceContainer = Color(0xFFF0EBE4), // derived: gray[1], the doc's surfaceVariant
        surfaceContainerHigh = Color(0xFFECE6DE), // derived: the doc's Disabled/fill (light)
        surfaceContainerHighest = Color(0xFFE4DDD3), // derived: gray[2]
        // M3's `outline` is the CONTROL boundary -- an OutlinedTextField's border, an OutlinedButton's,
        // a Checkbox's -- and `outlineVariant` is the decorative edge. The doc's `outline` (#D6CFC5) is the
        // decorative one and measures 1.55:1 against the surface: fine for a card, which is identified by
        // what is inside it, and short of WCAG 1.4.11's 3:1 for a field whose edge is the only thing saying
        // where the control is. So the two roles take the doc's two outline values rather than one value and
        // a shade of it.
        outline = Color(0xFF7A7268), // the doc's outlineStrong — gray[6], 4.74:1 on surface
        outlineVariant = Color(0xFFD6CFC5), // the doc's outline — gray[3], the decorative edge
        inverseSurface = Color(0xFF1E1B16), // derived: dark[7], the dark scheme's surface
        inverseOnSurface = Color(0xFFF2EDE5), // derived: dark[0], the dark scheme's onSurface
        inversePrimary = Color(0xFF3FB8C4), // derived: teal[4], the dark scheme's primary
        scrim = Color(0xFF000000),
    )

val DarkColors: ColorScheme =
    darkColorScheme(
        primary = Color(0xFF3FB8C4),
        onPrimary = Color(0xFF00363B),
        primaryContainer = Color(0xFF0B545C),
        onPrimaryContainer = Color(0xFFB8ECF0),
        secondary = Color(0xFF7AD3DB), // derived: teal[3]
        onSecondary = Color(0xFF073F44), // derived: teal[9]
        // teal[8] is a hair off the doc's own dark primaryContainer (#0B545C), so the containers step to teal[9] and
        // teal[7] instead: three tonal fills nobody has to squint to tell apart.
        secondaryContainer = Color(0xFF073F44), // derived: teal[9]
        onSecondaryContainer = Color(0xFFCDEFF1), // derived: teal[1]
        tertiary = Color(0xFFA6E3E8), // derived: teal[2]
        onTertiary = Color(0xFF073F44), // derived: teal[9]
        tertiaryContainer = Color(0xFF0F6E77), // derived: teal[7]
        onTertiaryContainer = Color(0xFFE6F7F8), // derived: teal[0]
        error = Color(0xFFF2796F),
        onError = Color(0xFF5F000B),
        errorContainer = Color(0xFF8B1A24),
        onErrorContainer = Color(0xFFFFDAD8),
        background = Color(0xFF14120F),
        onBackground = Color(0xFFF2EDE5), // derived: dark[0] — the doc's onSurface, the same ink.
        surface = Color(0xFF1E1B16),
        onSurface = Color(0xFFF2EDE5),
        surfaceVariant = Color(0xFF2A2621),
        onSurfaceVariant = Color(0xFFB6ADA1),
        surfaceTint = Color(0xFF3FB8C4), // derived: teal[4] — primary.
        surfaceDim = Color(0xFF14120F), // derived: dark[8], the doc's background
        surfaceBright = Color(0xFF343029), // derived: dark[5]
        surfaceContainerLowest = Color(0xFF0D0B09), // derived: dark[9]
        surfaceContainerLow = Color(0xFF14120F), // derived: dark[8]
        surfaceContainer = Color(0xFF1E1B16), // derived: dark[7], the doc's surface
        surfaceContainerHigh = Color(0xFF2A2621), // derived: dark[6], the doc's surfaceVariant
        surfaceContainerHighest = Color(0xFF343029), // derived: dark[5]; dark[4] is outlineVariant, too pale here
        // See the light scheme: `outline` is the control boundary and `outlineVariant` the decorative edge.
        outline = Color(0xFF7E756A), // the doc's outlineStrong — dark[3], 3.79:1 on surface
        outlineVariant = Color(0xFF4A443B), // the doc's outline — dark[4], the decorative edge
        inverseSurface = Color(0xFFF2EDE5), // derived: dark[0]
        inverseOnSurface = Color(0xFF1E1B16), // derived: dark[7]
        inversePrimary = Color(0xFF0F6E77), // derived: teal[7], the light scheme's primary
        scrim = Color(0xFF000000),
    )
