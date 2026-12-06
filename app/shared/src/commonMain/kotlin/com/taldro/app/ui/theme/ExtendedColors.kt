package com.taldro.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * The tokens of docs/design/monochrome.md that M3's ColorScheme has no role for, plus the four scan/item state
 * groups the screens already read.
 *
 * The state groups are ALIASES now. The spec allows one hue, and only for errors (section 5): a state is told apart
 * by its icon and its words, never by colour. So [live], [trashed] and [unknown] are the foreground ink on a `--muted`
 * chip ([trashed] takes `--muted-foreground`, a shade and not a hue), and [refused] is the scheme's error roles. Each
 * is read from the [ColorScheme] rather than copied, so a palette change cannot leave one behind. Screens that told
 * states apart by colour alone (the Scan screen's dots) need an icon or pattern from their area lane.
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

private fun monochromeExtended(
    s: ColorScheme,
    dark: Boolean,
): ExtendedColors =
    ExtendedColors(
        live = s.onSurface,
        onLive = s.surface,
        liveContainer = s.surfaceVariant,
        onLiveContainer = s.onSurface,
        trashed = s.onSurfaceVariant,
        onTrashed = s.surface,
        trashedContainer = s.surfaceVariant,
        onTrashedContainer = s.onSurface,
        unknown = s.primary,
        onUnknown = s.onPrimary,
        unknownContainer = s.primaryContainer,
        onUnknownContainer = s.onPrimaryContainer,
        refused = s.error,
        onRefused = s.onError,
        refusedContainer = s.errorContainer,
        onRefusedContainer = s.onErrorContainer,
        border = if (dark) Color(0xFF333333) else Color(0xFFD4D4D4),
        disabledForeground = if (dark) Color(0xFF737373) else Color(0xFF8A8A8A),
        primaryHover = if (dark) Color(0xFFD9D9D9) else Color(0xFF262626),
        primaryPressed = if (dark) Color(0xFFBFBFBF) else Color(0xFF404040),
        switchTrackOff = if (dark) Color(0xFF333333) else Color(0xFFE0E0E0),
        segmentSelected = if (dark) Color(0xFF333333) else s.background,
        series1 = s.onSurface,
        series2 = if (dark) Color(0xFFBFBFBF) else Color(0xFF404040),
        series3 = if (dark) Color(0xFF8C8C8C) else Color(0xFF737373),
        chartTrack = s.outlineVariant,
        scrim = Color.Black.copy(alpha = if (dark) SCRIM_ALPHA_DARK else SCRIM_ALPHA_LIGHT),
    )

const val SCRIM_ALPHA_LIGHT: Float = 0.40f
const val SCRIM_ALPHA_DARK: Float = 0.70f

val LightExtendedColors: ExtendedColors = monochromeExtended(LightColors, dark = false)

val DarkExtendedColors: ExtendedColors = monochromeExtended(DarkColors, dark = true)

val LocalExtendedColors: ProvidableCompositionLocal<ExtendedColors> = staticCompositionLocalOf { LightExtendedColors }
