package com.taldro.app.ui.theme

import androidx.compose.ui.graphics.Color
import com.taldro.app.print.LabelDrawing
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The anchors docs/design-tokens.md publishes (the web's `anchors` in `ui/web/src/theme.ts`), held in the Compose
 * schemes, and the fourth scan state held to the primary rather than to a copy of its hex.
 */
class PaletteTest {
    @Test
    fun theSchemesCarryTheContractsAnchors() {
        val light =
            mapOf(
                "primary" to (LightColors.primary to 0xFF0C6871),
                "primaryContainer" to (LightColors.primaryContainer to 0xFFBFEBEF),
                "tertiary" to (LightColors.tertiary to 0xFF7A5B30),
                "tertiaryContainer" to (LightColors.tertiaryContainer to 0xFFF2E2C4),
                "background" to (LightColors.background to 0xFFF6F3EE),
                "surfaceVariant" to (LightColors.surfaceVariant to 0xFFEDE7DE),
                "onSurfaceVariant" to (LightColors.onSurfaceVariant to 0xFF554D44),
                "outline" to (LightColors.outline to 0xFF7A7268),
                "outlineVariant" to (LightColors.outlineVariant to 0xFFD4CCC0),
            )
        val dark =
            mapOf(
                "primary" to (DarkColors.primary to 0xFF4FC1CC),
                "primaryContainer" to (DarkColors.primaryContainer to 0xFF0A4F57),
                "tertiary" to (DarkColors.tertiary to 0xFFDDB97F),
                "tertiaryContainer" to (DarkColors.tertiaryContainer to 0xFF5B4422),
                "background" to (DarkColors.background to 0xFF13110E),
                "surface" to (DarkColors.surface to 0xFF1D1A16),
                "surfaceVariant" to (DarkColors.surfaceVariant to 0xFF29251F),
                "onSurfaceVariant" to (DarkColors.onSurfaceVariant to 0xFFB8AFA3),
                "outline" to (DarkColors.outline to 0xFF847B70),
            )
        light.forEach { (role, pair) -> assertEquals(Color(pair.second), pair.first, "light $role") }
        dark.forEach { (role, pair) -> assertEquals(Color(pair.second), pair.first, "dark $role") }
    }

    /**
     * `unknown` has no entry in the contract; it is the primary role and its container pair. It used to be four
     * hexes copied from the primary, which a palette change would have left on the old teal.
     *
     * Mutation (P1): set `LightExtendedColors.unknown` back to the literal `Color(0xFF0F6E77)` -> fails.
     */
    @Test
    fun theUnknownStateIsThePrimaryInBothSchemes() {
        for ((name, scheme, extended) in listOf(
            Triple("light", LightColors, LightExtendedColors),
            Triple("dark", DarkColors, DarkExtendedColors),
        )) {
            assertEquals(scheme.primary, extended.unknown, "$name unknown")
            assertEquals(scheme.onPrimary, extended.onUnknown, "$name onUnknown")
            assertEquals(scheme.primaryContainer, extended.unknownContainer, "$name unknownContainer")
            assertEquals(scheme.onPrimaryContainer, extended.onUnknownContainer, "$name onUnknownContainer")
        }
    }

    /** The printed mark's arms are the light primary, as the generated launcher and splash marks are. */
    @Test
    fun thePrintedMarkIsTheBrandPrimary() {
        assertEquals(LightColors.primary, Color(0xFF000000 or LabelDrawing.TEAL.toLong()))
    }
}
