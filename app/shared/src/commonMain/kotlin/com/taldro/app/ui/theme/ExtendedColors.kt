package com.taldro.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * The tokens of docs/design/theme.md that M3's ColorScheme has no role for, plus the four scan/item state groups
 * the screens read: [live] is the success green, [trashed] the warning amber, [unknown] the brand (the scheme's
 * primary roles) and [refused] the scheme's error roles. Every state also carries an icon and words (spec section 6),
 * so colour is never the only cue. The dark containers are tints of [DarkBase], so they follow it.
 */
@Immutable
@Suppress("LongParameterList")
data class ExtendedColors(
    val live: Color,
    val onLive: Color,
    val liveContainer: Color,
    val onLiveContainer: Color,
    val trashed: Color,
    val onTrashed: Color,
    val trashedContainer: Color,
    val onTrashedContainer: Color,
    val unknown: Color,
    val onUnknown: Color,
    val unknownContainer: Color,
    val onUnknownContainer: Color,
    val refused: Color,
    val onRefused: Color,
    val refusedContainer: Color,
    val onRefusedContainer: Color,
    /** `--border`: a card's or sheet's 1 dp edge. Decorative, never the only edge of a control. */
    val border: Color,
    /** `--disabled-foreground`: disabled text and icons (exempt from 1.4.3). */
    val disabledForeground: Color,
    /** `--primary-hover` / `--primary-pressed`: a filled primary button's fill under hover and press. */
    val primaryHover: Color,
    val primaryPressed: Color,
    /** The Switch's off track (spec section 4); its thumb is white with an `outline` edge. */
    val switchTrackOff: Color,
    /** The selected segment of a segmented control, on a `--muted` track. */
    val segmentSelected: Color,
    /** Chart series inks S1..S3 and the track/grid (spec section 6); neighbours also differ by pattern. */
    val series1: Color,
    val series2: Color,
    val series3: Color,
    val chartTrack: Color,
    /** The spec's scrim: black at .40 (light) / .70 (dark). */
    val scrim: Color,
)

/** The extended tokens for a scheme: [lightExtended] or [darkExtended]. */
fun themeExtended(
    s: ColorScheme,
    dark: Boolean,
): ExtendedColors = if (dark) darkExtended(s) else lightExtended(s)

/** The light scheme's: the semantic triple on white, neutral steps as fixed greys. */
private fun lightExtended(s: ColorScheme): ExtendedColors =
    ExtendedColors(
        live = LightGreen,
        onLive = Color(0xFFFFFFFF),
        liveContainer = Color(0xFFC6EED6),
        onLiveContainer = LightGreen,
        trashed = LightAmber,
        onTrashed = Color(0xFFFFFFFF),
        trashedContainer = Color(0xFFFFE2A8),
        onTrashedContainer = Color(0xFF6A4400),
        unknown = s.primary,
        onUnknown = s.onPrimary,
        unknownContainer = s.primaryContainer,
        onUnknownContainer = s.onPrimaryContainer,
        refused = s.error,
        onRefused = s.onError,
        refusedContainer = s.errorContainer,
        onRefusedContainer = s.onErrorContainer,
        border = Color(0xFFD4D4D4),
        disabledForeground = Color(0xFF8A8A8A),
        primaryHover = Color(0xFF0A4F57),
        primaryPressed = Color(0xFF053A40),
        switchTrackOff = Color(0xFFE0E0E0),
        segmentSelected = s.background,
        series1 = s.primary,
        series2 = LightGreen,
        series3 = LightAmber,
        chartTrack = s.outlineVariant,
        scrim = Color.Black.copy(alpha = SCRIM_ALPHA_LIGHT),
    )

/** The dark scheme's: every container and neutral step read from the scheme, so they follow [DarkBase]. */
private fun darkExtended(s: ColorScheme): ExtendedColors =
    ExtendedColors(
        live = DarkGreen,
        onLive = s.background,
        liveContainer = stateContainer(s, DarkGreen),
        onLiveContainer = DarkGreen,
        trashed = DarkAmber,
        onTrashed = s.background,
        trashedContainer = stateContainer(s, DarkAmber),
        onTrashedContainer = DarkAmber,
        unknown = s.primary,
        onUnknown = s.onPrimary,
        unknownContainer = s.primaryContainer,
        onUnknownContainer = s.onPrimaryContainer,
        refused = s.error,
        onRefused = s.onError,
        refusedContainer = s.errorContainer,
        onRefusedContainer = s.onErrorContainer,
        border = s.secondaryContainer,
        disabledForeground = Color(0xFF737373),
        primaryHover = Color(0xFF79CFD8),
        primaryPressed = Color(0xFF9DDDE3),
        switchTrackOff = s.secondaryContainer,
        segmentSelected = s.secondaryContainer,
        series1 = s.primary,
        series2 = DarkGreen,
        series3 = DarkAmber,
        chartTrack = s.outlineVariant,
        scrim = Color.Black.copy(alpha = SCRIM_ALPHA_DARK),
    )

private val LightGreen = Color(0xFF1F6F43)
private val LightAmber = Color(0xFF7A4F00)
private val DarkGreen = Color(0xFF4DBE85)
private val DarkAmber = Color(0xFFE0A93F)

/** A dark state container: its hue tinting the scheme's base, as the web's `color-mix`. */
private fun stateContainer(
    s: ColorScheme,
    hue: Color,
): Color = mixSrgb(s.background, hue, DarkSteps.STATE_CONTAINER)

const val SCRIM_ALPHA_LIGHT: Float = 0.40f
const val SCRIM_ALPHA_DARK: Float = 0.70f

val LightExtendedColors: ExtendedColors = themeExtended(LightColors, dark = false)

val DarkExtendedColors: ExtendedColors = themeExtended(DarkColors, dark = true)

val LocalExtendedColors: ProvidableCompositionLocal<ExtendedColors> = staticCompositionLocalOf { LightExtendedColors }
