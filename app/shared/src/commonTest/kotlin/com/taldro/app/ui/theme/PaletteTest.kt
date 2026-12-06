package com.taldro.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import com.taldro.app.print.LabelDrawing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The monochrome contract (docs/design/monochrome.md, section 1) held in the Compose schemes: every token's hex in
 * both schemes, no hue anywhere but the error roles, no surface tint, and the state aliases read from the scheme.
 */
class PaletteTest {
    /** Mutation (M1): set `LightColors.primary` back to the teal `Color(0xFF0C6871)` -> "light primary" fails. */
    @Test
    fun theSchemesCarryTheSpecsTokens() {
        val light =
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
                "primary" to (LightColors.primary to 0xFF000000),
                "secondary" to (LightColors.secondary to 0xFF000000),
                "tertiary" to (LightColors.tertiary to 0xFF000000),
                "onPrimary" to (LightColors.onPrimary to 0xFFFFFFFF),
                "primaryContainer" to (LightColors.primaryContainer to 0xFFE0E0E0),
                "onPrimaryContainer" to (LightColors.onPrimaryContainer to 0xFF000000),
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
                "primaryHover" to (LightExtendedColors.primaryHover to 0xFF262626),
                "primaryPressed" to (LightExtendedColors.primaryPressed to 0xFF404040),
                "switchTrackOff" to (LightExtendedColors.switchTrackOff to 0xFFE0E0E0),
                "segmentSelected" to (LightExtendedColors.segmentSelected to 0xFFFFFFFF),
                "series1" to (LightExtendedColors.series1 to 0xFF000000),
                "series2" to (LightExtendedColors.series2 to 0xFF404040),
                "series3" to (LightExtendedColors.series3 to 0xFF737373),
                "chartTrack" to (LightExtendedColors.chartTrack to 0xFFE5E5E5),
                "scrim" to (LightExtendedColors.scrim to 0x66000000),
            )
        val dark =
            mapOf(
                "background" to (DarkColors.background to 0xFF000000),
                "surface" to (DarkColors.surface to 0xFF000000),
                "surfaceContainerLowest" to (DarkColors.surfaceContainerLowest to 0xFF000000),
                "onBackground" to (DarkColors.onBackground to 0xFFFFFFFF),
                "onSurface" to (DarkColors.onSurface to 0xFFFFFFFF),
                "onSurfaceVariant" to (DarkColors.onSurfaceVariant to 0xFFA3A3A3),
                "surfaceContainerLow" to (DarkColors.surfaceContainerLow to 0xFF0A0A0A),
                "surfaceContainer" to (DarkColors.surfaceContainer to 0xFF141414),
                "surfaceContainerHigh" to (DarkColors.surfaceContainerHigh to 0xFF1F1F1F),
                "surfaceContainerHighest" to (DarkColors.surfaceContainerHighest to 0xFF292929),
                "surfaceVariant" to (DarkColors.surfaceVariant to 0xFF292929),
                "outline" to (DarkColors.outline to 0xFF8A8A8A),
                "outlineVariant" to (DarkColors.outlineVariant to 0xFF262626),
                "primary" to (DarkColors.primary to 0xFFFFFFFF),
                "secondary" to (DarkColors.secondary to 0xFFFFFFFF),
                "tertiary" to (DarkColors.tertiary to 0xFFFFFFFF),
                "onPrimary" to (DarkColors.onPrimary to 0xFF000000),
                "primaryContainer" to (DarkColors.primaryContainer to 0xFF333333),
                "onPrimaryContainer" to (DarkColors.onPrimaryContainer to 0xFFFFFFFF),
                "inverseSurface" to (DarkColors.inverseSurface to 0xFFFFFFFF),
                "inverseOnSurface" to (DarkColors.inverseOnSurface to 0xFF000000),
                "error" to (DarkColors.error to 0xFFFF453A),
                "onError" to (DarkColors.onError to 0xFF000000),
                "errorContainer" to (DarkColors.errorContainer to 0xFF3D0A08),
                "onErrorContainer" to (DarkColors.onErrorContainer to 0xFFFF453A),
                "surfaceDim" to (DarkColors.surfaceDim to 0xFF000000),
                "surfaceBright" to (DarkColors.surfaceBright to 0xFF292929),
                "border" to (DarkExtendedColors.border to 0xFF333333),
                "disabledForeground" to (DarkExtendedColors.disabledForeground to 0xFF737373),
                "primaryHover" to (DarkExtendedColors.primaryHover to 0xFFD9D9D9),
                "primaryPressed" to (DarkExtendedColors.primaryPressed to 0xFFBFBFBF),
                "switchTrackOff" to (DarkExtendedColors.switchTrackOff to 0xFF333333),
                "segmentSelected" to (DarkExtendedColors.segmentSelected to 0xFF333333),
                "series1" to (DarkExtendedColors.series1 to 0xFFFFFFFF),
                "series2" to (DarkExtendedColors.series2 to 0xFFBFBFBF),
                "series3" to (DarkExtendedColors.series3 to 0xFF8C8C8C),
                "chartTrack" to (DarkExtendedColors.chartTrack to 0xFF262626),
                "scrim" to (DarkExtendedColors.scrim to 0xB3000000),
            )
        light.forEach { (role, pair) -> assertNear(Color(pair.second), pair.first, "light $role") }
        dark.forEach { (role, pair) -> assertNear(Color(pair.second), pair.first, "dark $role") }
    }

    /**
     * One hue: every role but the four `error*` ones is a neutral grey (R = G = B), and `surfaceTint` is
     * transparent so Material never tints an elevated surface.
     *
     * Mutation (M2): set `DarkColors.secondaryContainer` to `Color(0xFF354B4E)` -> "dark secondaryContainer" fails.
     * Mutation (M3): set `LightColors.surfaceTint` back to `Color(0xFF000000)` -> the tint assertion fails.
     */
    @Test
    fun nothingButTheErrorRolesCarriesAHue() {
        for ((name, scheme) in listOf("light" to LightColors, "dark" to DarkColors)) {
            assertEquals(Color.Transparent, scheme.surfaceTint, "$name surfaceTint")
            roles(scheme).filterKeys { !it.contains("rror") }.forEach { (role, c) ->
                assertTrue(c.red == c.green && c.green == c.blue, "$name $role is not neutral: $c")
            }
        }
    }

    /**
     * The state groups are aliases of scheme roles, not copies. `unknown` is the primary and its container pair;
     * `refused` is the error roles.
     *
     * Mutation (P1): set `unknown = Color(0xFF0F6E77)` in `monochromeExtended` -> fails.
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
            assertEquals(scheme.onSurface, extended.live, "$name live")
            assertEquals(scheme.surfaceVariant, extended.liveContainer, "$name liveContainer")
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
        fun ch(v: Float) = (v * 255f + 0.5f).toInt().coerceIn(0, 255).toString(16).padStart(2, '0')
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
