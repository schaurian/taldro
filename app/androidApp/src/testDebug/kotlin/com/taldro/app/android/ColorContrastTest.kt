package com.taldro.app.android

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import com.taldro.app.ui.components.uncheckedTrackColor
import com.taldro.app.ui.theme.DarkColors
import com.taldro.app.ui.theme.DarkExtendedColors
import com.taldro.app.ui.theme.ExtendedColors
import com.taldro.app.ui.theme.LightColors
import com.taldro.app.ui.theme.LightExtendedColors
import org.junit.Assert.fail
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The palette against WCAG AA, in both schemes, by the rule docs/design/monochrome.md sets: computed from sRGB
 * relative luminance, never estimated. Text pairs need 4.5:1 (1.4.3); a control's identifying edge or state
 * mark needs 3:1 (1.4.11). The pairs are the ones this app actually paints: every "on" colour on its role, the
 * inks the screens put on each surface they use, and the switch's unchecked thumb on the track [ToggleRow] gives
 * it (mutation: make `uncheckedTrackColor` M3's `surfaceContainerHighest` -> dark reads 2.90). Disabled
 * controls are exempt (1.4.11), and so is `outlineVariant`, the decorative card edge the doc rules on explicitly.
 */
class ColorContrastTest {
    @Test
    fun lightSchemeMeetsAa() = assertAa("light", LightColors, LightExtendedColors)

    @Test
    fun darkSchemeMeetsAa() = assertAa("dark", DarkColors, DarkExtendedColors)

    private fun assertAa(
        name: String,
        s: ColorScheme,
        e: ExtendedColors,
    ) {
        val grounds =
            mapOf(
                "background" to s.background,
                "surface" to s.surface,
                "surfaceVariant" to s.surfaceVariant,
                "surfaceContainerLow" to s.surfaceContainerLow,
                "surfaceContainer" to s.surfaceContainer,
                "surfaceContainerHigh" to s.surfaceContainerHigh,
            )
        val text = mutableListOf<Triple<String, Color, Color>>()
        text += Triple("onPrimary/primary", s.onPrimary, s.primary)
        text += Triple("onPrimaryContainer/primaryContainer", s.onPrimaryContainer, s.primaryContainer)
        text += Triple("onSecondary/secondary", s.onSecondary, s.secondary)
        text += Triple("onSecondaryContainer/secondaryContainer", s.onSecondaryContainer, s.secondaryContainer)
        text += Triple("onTertiary/tertiary", s.onTertiary, s.tertiary)
        text += Triple("onTertiaryContainer/tertiaryContainer", s.onTertiaryContainer, s.tertiaryContainer)
        text += Triple("onError/error", s.onError, s.error)
        text += Triple("onErrorContainer/errorContainer", s.onErrorContainer, s.errorContainer)
        text += Triple("inverseOnSurface/inverseSurface", s.inverseOnSurface, s.inverseSurface)
        text += Triple("inversePrimary/inverseSurface", s.inversePrimary, s.inverseSurface)
        val inks =
            mapOf(
                "onSurface" to s.onSurface,
                "onSurfaceVariant" to s.onSurfaceVariant,
                "primary" to s.primary,
                // The number badge's ink (ItemNumberBadge): text all the same.
                "tertiary" to s.tertiary,
                "error" to s.error,
                "live" to e.live,
                "trashed" to e.trashed,
                "unknown" to e.unknown,
                "refused" to e.refused,
            )
        // The one red is never text on `--muted` (surfaceVariant): the spec's #D70015 / #FF453A measure 4.08 / 4.27
        // there. It is held to 3:1 on that ground (an icon, an edge) and to 4.5:1 on every other.
        val redOnMuted = setOf("error/surfaceVariant", "refused/surfaceVariant")
        inks.forEach { (ink, fg) -> grounds.forEach { (ground, bg) -> text += Triple("$ink/$ground", fg, bg) } }
        val redOnMutedPairs = text.filter { it.first in redOnMuted }
        text -= redOnMutedPairs
        text += Triple("onLive/live", e.onLive, e.live)
        text += Triple("onLiveContainer/liveContainer", e.onLiveContainer, e.liveContainer)
        text += Triple("onTrashed/trashed", e.onTrashed, e.trashed)
        text += Triple("onTrashedContainer/trashedContainer", e.onTrashedContainer, e.trashedContainer)
        text += Triple("onUnknown/unknown", e.onUnknown, e.unknown)
        text += Triple("onUnknownContainer/unknownContainer", e.onUnknownContainer, e.unknownContainer)
        text += Triple("onRefused/refused", e.onRefused, e.refused)
        text += Triple("onRefusedContainer/refusedContainer", e.onRefusedContainer, e.refusedContainer)

        val ui = redOnMutedPairs.toMutableList()
        grounds.forEach { (ground, bg) -> ui += Triple("outline/$ground", s.outline, bg) }
        // M3's Switch: checked = primary track under an onPrimary thumb; unchecked = ToggleRow's
        // surfaceContainerHigh track under an outline thumb, edged in outline against the surface.
        ui += Triple("switch checked thumb onPrimary/primary", s.onPrimary, s.primary)
        ui += Triple("switch checked track primary/surfaceContainer", s.primary, s.surfaceContainer)
        ui += Triple("switch unchecked thumb outline/ToggleRow track", s.outline, uncheckedTrackColor(s))

        val failures =
            text.filter { ratio(it.second, it.third) < AA_TEXT }.map { "${it.first} ${fmt(it)} < 4.5" } +
                ui.filter { ratio(it.second, it.third) < AA_UI }.map { "${it.first} ${fmt(it)} < 3" }
        if (failures.isNotEmpty()) fail("$name scheme:\n  " + failures.joinToString("\n  "))
    }

    private fun fmt(t: Triple<String, Color, Color>) = "%.2f".format(ratio(t.second, t.third))

    private fun ratio(
        a: Color,
        b: Color,
    ): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private fun luminance(c: Color): Double {
        fun lin(v: Float): Double = if (v <= 0.03928f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        return 0.2126 * lin(c.red) + 0.7152 * lin(c.green) + 0.0722 * lin(c.blue)
    }

    private companion object {
        const val AA_TEXT = 4.5
        const val AA_UI = 3.0
    }
}
