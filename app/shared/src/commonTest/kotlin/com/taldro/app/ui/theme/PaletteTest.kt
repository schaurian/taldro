package com.taldro.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import com.taldro.app.print.LabelDrawing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The monochrome contract (docs/design/theme.md, section 1) held in the Compose schemes: every token's hex in
 * both schemes, no hue anywhere but the error roles, no surface tint, and the state aliases read from the scheme.
 */
class PaletteTest {
    /** Mutation (M1): set `LightColors.primary` back to the teal `Color(0xFF0C6871)` -> "light primary" fails. */
    @Test
    fun theSchemesCarryTheSpecsTokens() {
        lightTokens.forEach { (role, pair) -> assertNear(Color(pair.second), pair.first, "light $role") }
        darkTokens.forEach { (role, pair) -> assertNear(Color(pair.second), pair.first, "dark $role") }
    }

    private val lightTokens =
        mapOf(
            "background" to (LightColors.background to 0xFFFFFFFF),
            "surface" to (LightColors.surface to 0xFFFFFFFF),
            "surfaceContainerLowest" to (LightColors.surfaceContainerLowest to 0xFFFFFFFF),
            "onBackground" to (LightColors.onBackground to 0xFF000000),
            "onSurface" to (LightColors.onSurface to 0xFF000000),
            "onSurfaceVariant" to (LightColors.onSurfaceVariant to 0xFF525252),
            "surfaceContainerLow" to (LightColors.surfaceContainerLow to 0xFFFAFAFA),
            "surfaceContainer" to (LightColors.surfaceContainer to 0xFFF5F5F5),
            "surfaceContainerHigh" to (LightColors.surfaceContainerHigh to 0xFFEBEBEB),
            "surfaceContainerHighest" to (LightColors.surfaceContainerHighest to 0xFFE0E0E0),
            "surfaceVariant" to (LightColors.surfaceVariant to 0xFFE0E0E0),
            "outline" to (LightColors.outline to 0xFF767676),
            "outlineVariant" to (LightColors.outlineVariant to 0xFFE5E5E5),
            "primary" to (LightColors.primary to 0xFF0C6871),
            "secondary" to (LightColors.secondary to 0xFF000000),
            "tertiary" to (LightColors.tertiary to 0xFF7A5B30),
            "onPrimary" to (LightColors.onPrimary to 0xFFFFFFFF),
            "primaryContainer" to (LightColors.primaryContainer to 0xFFBFEBEF),
            "onPrimaryContainer" to (LightColors.onPrimaryContainer to 0xFF00363B),
            "inverseSurface" to (LightColors.inverseSurface to 0xFF000000),
            "inverseOnSurface" to (LightColors.inverseOnSurface to 0xFFFFFFFF),
            "error" to (LightColors.error to 0xFFD70015),
            "onError" to (LightColors.onError to 0xFFFFFFFF),
            "errorContainer" to (LightColors.errorContainer to 0xFFFFE9E7),
            "onErrorContainer" to (LightColors.onErrorContainer to 0xFFD70015),
            "surfaceDim" to (LightColors.surfaceDim to 0xFFE0E0E0),
            "surfaceBright" to (LightColors.surfaceBright to 0xFFFFFFFF),
            "border" to (LightExtendedColors.border to 0xFFD4D4D4),
            "disabledForeground" to (LightExtendedColors.disabledForeground to 0xFF8A8A8A),
            "primaryHover" to (LightExtendedColors.primaryHover to 0xFF0A4F57),
            "primaryPressed" to (LightExtendedColors.primaryPressed to 0xFF053A40),
            "switchTrackOff" to (LightExtendedColors.switchTrackOff to 0xFFE0E0E0),
            "segmentSelected" to (LightExtendedColors.segmentSelected to 0xFFFFFFFF),
            "series1" to (LightExtendedColors.series1 to 0xFF0C6871),
            "series2" to (LightExtendedColors.series2 to 0xFF1F6F43),
            "series3" to (LightExtendedColors.series3 to 0xFF7A4F00),
            "chartTrack" to (LightExtendedColors.chartTrack to 0xFFE5E5E5),
            "scrim" to (LightExtendedColors.scrim to 0x66000000L),
            "tertiaryContainer" to (LightColors.tertiaryContainer to 0xFFF2E2C4),
            "live" to (LightExtendedColors.live to 0xFF1F6F43),
            "liveContainer" to (LightExtendedColors.liveContainer to 0xFFC6EED6),
            "trashed" to (LightExtendedColors.trashed to 0xFF7A4F00),
            "trashedContainer" to (LightExtendedColors.trashedContainer to 0xFFFFE2A8),
        )
    private val darkTokens =
        mapOf(
            "background" to (DarkColors.background to 0xFF1A1A1A),
            "surface" to (DarkColors.surface to 0xFF1A1A1A),
            "surfaceContainerLowest" to (DarkColors.surfaceContainerLowest to 0xFF1A1A1A),
            "onBackground" to (DarkColors.onBackground to 0xFFFFFFFF),
            "onSurface" to (DarkColors.onSurface to 0xFFFFFFFF),
            "onSurfaceVariant" to (DarkColors.onSurfaceVariant to 0xFFADADAD),
            "surfaceContainerLow" to (DarkColors.surfaceContainerLow to 0xFF212121),
            "surfaceContainer" to (DarkColors.surfaceContainer to 0xFF282828),
            "surfaceContainerHigh" to (DarkColors.surfaceContainerHigh to 0xFF2F2F2F),
            "surfaceContainerHighest" to (DarkColors.surfaceContainerHighest to 0xFF353535),
            "surfaceVariant" to (DarkColors.surfaceVariant to 0xFF353535),
            "outline" to (DarkColors.outline to 0xFF8A8A8A),
            "outlineVariant" to (DarkColors.outlineVariant to 0xFF313131),
            "primary" to (DarkColors.primary to 0xFF4FC1CC),
            "secondary" to (DarkColors.secondary to 0xFFFFFFFF),
            "tertiary" to (DarkColors.tertiary to 0xFFDDB97F),
            "onPrimary" to (DarkColors.onPrimary to 0xFF1A1A1A),
            "primaryContainer" to (DarkColors.primaryContainer to 0xFF253B3E),
            "onPrimaryContainer" to (DarkColors.onPrimaryContainer to 0xFFBFEBEF),
            "inverseSurface" to (DarkColors.inverseSurface to 0xFFFFFFFF),
            "inverseOnSurface" to (DarkColors.inverseOnSurface to 0xFF1A1A1A),
            "error" to (DarkColors.error to 0xFFFF6961),
            "onError" to (DarkColors.onError to 0xFF1A1A1A),
            "errorContainer" to (DarkColors.errorContainer to 0xFF352323),
            "onErrorContainer" to (DarkColors.onErrorContainer to 0xFFFF6961),
            "surfaceDim" to (DarkColors.surfaceDim to 0xFF1A1A1A),
            "surfaceBright" to (DarkColors.surfaceBright to 0xFF353535),
            "border" to (DarkExtendedColors.border to 0xFF3F3F3F),
            "disabledForeground" to (DarkExtendedColors.disabledForeground to 0xFF737373),
            "primaryHover" to (DarkExtendedColors.primaryHover to 0xFF79CFD8),
            "primaryPressed" to (DarkExtendedColors.primaryPressed to 0xFF9DDDE3),
            "switchTrackOff" to (DarkExtendedColors.switchTrackOff to 0xFF3F3F3F),
            "segmentSelected" to (DarkExtendedColors.segmentSelected to 0xFF3F3F3F),
            "series1" to (DarkExtendedColors.series1 to 0xFF4FC1CC),
            "series2" to (DarkExtendedColors.series2 to 0xFF4DBE85),
            "series3" to (DarkExtendedColors.series3 to 0xFFE0A93F),
            "chartTrack" to (DarkExtendedColors.chartTrack to 0xFF313131),
            "scrim" to (DarkExtendedColors.scrim to 0xB3000000),
            "tertiaryContainer" to (DarkColors.tertiaryContainer to 0xFF39332A),
            "live" to (DarkExtendedColors.live to 0xFF4DBE85),
            "liveContainer" to (DarkExtendedColors.liveContainer to 0xFF22342B),
            "trashed" to (DarkExtendedColors.trashed to 0xFFE0A93F),
            "trashedContainer" to (DarkExtendedColors.trashedContainer to 0xFF3A3120),
        )

    /**
     * The owner's dark grey (2026-12-06): ONE base, [DarkBase], and every dark surface derived from it with the web's
     * sRGB mix, so changing that one value rethemes the dark scheme -- and lands on the same pixels as the web's
     * `color-mix(in srgb, var(--dark-base), #fff N%)`.
     *
     * MUST-RUN mutation (D1): write `surfaceContainerLow = Color(0xFF212121)` in `darkColors` -> "probe card" fails.
     * Mutation (D2): set `onPrimary = Color(0xFF000000)` in `darkColors` -> the pure-black assertion fails.
     */
    @Test
    fun theDarkSchemeDerivesFromOneBase() {
        assertEquals("ff1a1a1a", DarkBase.toArgbHex())
        val probe = Color(0xFF202020)
        val moved = darkColors(probe)
        val ext = themeExtended(moved, dark = true)
        assertNear(probe, moved.background, "probe background")
        assertNear(probe, moved.onPrimary, "probe onPrimary")
        assertNear(probe, moved.inverseOnSurface, "probe inverseOnSurface")
        assertNear(probe, moved.onError, "probe onError")
        assertNear(mixSrgb(probe, Color.White, DarkSteps.CARD), moved.surfaceContainerLow, "probe card")
        assertNear(mixSrgb(probe, Color.White, DarkSteps.POPOVER), moved.surfaceContainer, "probe popover")
        assertNear(mixSrgb(probe, Color.White, DarkSteps.DIALOG), moved.surfaceContainerHigh, "probe dialog")
        assertNear(mixSrgb(probe, Color.White, DarkSteps.MUTED), moved.surfaceVariant, "probe muted")
        assertNear(mixSrgb(probe, Color.White, DarkSteps.DIVIDER), moved.outlineVariant, "probe divider")
        assertNear(mixSrgb(probe, Color.White, DarkSteps.BORDER), ext.border, "probe border")
        // The inks do not move.
        assertNear(DarkColors.onSurface, moved.onSurface, "probe onSurface")
        assertNear(DarkColors.onSurfaceVariant, moved.onSurfaceVariant, "probe onSurfaceVariant")
        // The web's numbers for the default base: 26 + 3% of the way to 255 is 32.87, painted 33.
        assertEquals("ff212121", mixSrgb(DarkBase, Color.White, DarkSteps.CARD).toArgbHex())
        roles(DarkColors).filterKeys { it != "scrim" }.forEach { (role, c) ->
            assertTrue(c.toArgbHex() != "ff000000", "dark $role is pure black")
        }
    }

    /**
     * Colour only where a role names it: the brand (`primary`, `inversePrimary`), kraft (`tertiary`) and the error
     * roles carry hue; every other role -- surfaces, edges, text, the neutral `secondary` -- is a grey (R = G = B).
     * `surfaceTint` is transparent so Material never tints an elevated surface.
     *
     * Mutation (M2): set `DarkColors.secondaryContainer` to `Color(0xFF354B4E)` -> "dark secondaryContainer" fails.
     * Mutation (M3): set `LightColors.surfaceTint` back to `Color(0xFF000000)` -> the tint assertion fails.
     */
    @Test
    fun onlyTheBrandKraftAndErrorRolesCarryAHue() {
        val hued = Regex("(?i)primary|tertiary|rror")
        for ((name, scheme) in listOf("light" to LightColors, "dark" to DarkColors)) {
            assertEquals(Color.Transparent, scheme.surfaceTint, "$name surfaceTint")
            roles(scheme)
                .filterKeys { !hued.containsMatchIn(it) || it in setOf("onPrimary", "onTertiary") }
                .forEach { (role, c) ->
                    assertTrue(c.red == c.green && c.green == c.blue, "$name $role is not neutral: $c")
                }
            assertTrue(scheme.primary.red != scheme.primary.blue, "$name primary is the teal, not an ink")
        }
    }

    /**
     * The state groups are aliases of scheme roles, not copies. `unknown` is the primary and its container pair;
     * `refused` is the error roles.
     *
     * Mutation (P1): set `unknown = Color(0xFF0F6E77)` in `lightExtended` -> fails.
     */
    @Test
    fun theStateGroupsAliasTheSchemeRoles() {
        for ((name, scheme, extended) in listOf(
            Triple("light", LightColors, LightExtendedColors),
            Triple("dark", DarkColors, DarkExtendedColors),
        )) {
            assertEquals(scheme.primary, extended.unknown, "$name unknown")
            assertEquals(scheme.onPrimary, extended.onUnknown, "$name onUnknown")
            assertEquals(scheme.primaryContainer, extended.unknownContainer, "$name unknownContainer")
            assertEquals(scheme.onPrimaryContainer, extended.onUnknownContainer, "$name onUnknownContainer")
            assertEquals(scheme.error, extended.refused, "$name refused")
            assertEquals(scheme.errorContainer, extended.refusedContainer, "$name refusedContainer")
            assertEquals(scheme.onErrorContainer, extended.onRefusedContainer, "$name onRefusedContainer")
            assertEquals(extended.series2, extended.live, "$name live is the success green")
            assertEquals(extended.series3, extended.trashed, "$name trashed is the warning amber")
        }
    }

    /**
     * The printed mark is one ink, the light scheme's foreground: black on the white label.
     *
     * Mutation (M4): set `LabelDrawing.MARK_INK` back to the teal `0x0C6871` -> fails.
     */
    @Test
    fun thePrintedMarkIsBlack() {
        assertEquals(LightColors.onBackground, Color(0xFF000000 or LabelDrawing.MARK_INK.toLong()))
    }

    private fun assertNear(
        expected: Color,
        actual: Color,
        message: String,
    ) {
        // Color stores channels as floats (half floats for alpha in some spaces), so compare the packed ARGB.
        assertEquals(expected.toArgbHex(), actual.toArgbHex(), message)
    }

    private fun Color.toArgbHex(): String {
        fun ch(v: Float) =
            (v * 255f + 0.5f)
                .toInt()
                .coerceIn(0, 255)
                .toString(16)
                .padStart(2, '0')
        return ch(alpha) + ch(red) + ch(green) + ch(blue)
    }

    private fun roles(s: ColorScheme): Map<String, Color> =
        mapOf(
            "primary" to s.primary,
            "onPrimary" to s.onPrimary,
            "primaryContainer" to s.primaryContainer,
            "onPrimaryContainer" to s.onPrimaryContainer,
            "inversePrimary" to s.inversePrimary,
            "secondary" to s.secondary,
            "onSecondary" to s.onSecondary,
            "secondaryContainer" to s.secondaryContainer,
            "onSecondaryContainer" to s.onSecondaryContainer,
            "tertiary" to s.tertiary,
            "onTertiary" to s.onTertiary,
            "tertiaryContainer" to s.tertiaryContainer,
            "onTertiaryContainer" to s.onTertiaryContainer,
            "background" to s.background,
            "onBackground" to s.onBackground,
            "surface" to s.surface,
            "onSurface" to s.onSurface,
            "surfaceVariant" to s.surfaceVariant,
            "onSurfaceVariant" to s.onSurfaceVariant,
            "inverseSurface" to s.inverseSurface,
            "inverseOnSurface" to s.inverseOnSurface,
            "error" to s.error,
            "onError" to s.onError,
            "errorContainer" to s.errorContainer,
            "onErrorContainer" to s.onErrorContainer,
            "outline" to s.outline,
            "outlineVariant" to s.outlineVariant,
            "scrim" to s.scrim,
            "surfaceBright" to s.surfaceBright,
            "surfaceDim" to s.surfaceDim,
            "surfaceContainer" to s.surfaceContainer,
            "surfaceContainerHigh" to s.surfaceContainerHigh,
            "surfaceContainerHighest" to s.surfaceContainerHighest,
            "surfaceContainerLow" to s.surfaceContainerLow,
            "surfaceContainerLowest" to s.surfaceContainerLowest,
        )
}
