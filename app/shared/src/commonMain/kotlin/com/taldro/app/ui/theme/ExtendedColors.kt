package com.taldro.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * State colours beside the M3 ColorScheme (spec section 10): live `Here` and `Done` rows; trashed; unknown / elsewhere
 * (also the Linking banner and the queued chip); refused / error. State is never carried by colour alone.
 *
 * Three of the four are the semantic triple of docs/design-tokens.md, at the indices that file fixes — 7 in light and
 * 4 in dark, containers at 1 and 8:
 *
 *  - [live] is `ok` (resolved / restored / success)
 *  - [trashed] is `pending` (pending / expiring / caution)
 *  - [refused] is `danger` (destructive / refused / error), the same hexes as the M3 `error` role
 *
 * [unknown] has no entry in the contract — the web UI has no fourth state — so it IS the scheme's primary role and its
 * container pair, read from [LightColors] / [DarkColors] rather than copied, so a palette change cannot leave it
 * behind. The brand teal is the only hue the contract leaves unspent on state (kraft is decorative and never a
 * state), and this sits as a fourth dot beside the other three on the Scan screen, so it has to be legibly none of
 * them.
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
)

val LightExtendedColors: ExtendedColors =
    ExtendedColors(
        live = Color(0xFF1F6F43), // ok[7]
        onLive = Color(0xFFFFFFFF),
        liveContainer = Color(0xFFC6EED6), // ok[1]
        onLiveContainer = Color(0xFF04301A), // ok[9]
        trashed = Color(0xFF8A5A00), // pending[7]
        onTrashed = Color(0xFFFFFFFF),
        trashedContainer = Color(0xFFFFE2A8), // pending[1]
        onTrashedContainer = Color(0xFF3A2600), // pending[9]
        unknown = LightColors.primary,
        onUnknown = LightColors.onPrimary,
        unknownContainer = LightColors.primaryContainer,
        onUnknownContainer = LightColors.onPrimaryContainer,
        refused = Color(0xFFA4212B), // danger[7]
        onRefused = Color(0xFFFFFFFF),
        refusedContainer = Color(0xFFFFDAD8), // danger[1]
        onRefusedContainer = Color(0xFF410007), // danger[9]
    )

val DarkExtendedColors: ExtendedColors =
    ExtendedColors(
        live = Color(0xFF4DBE85), // ok[4]
        onLive = Color(0xFF04301A), // ok[9]
        liveContainer = Color(0xFF1B5334), // the doc's dark resolved container
        onLiveContainer = Color(0xFFC6EED6), // ok[1]
        trashed = Color(0xFFE0A93F), // pending[4]
        onTrashed = Color(0xFF3A2600), // pending[9]
        trashedContainer = Color(0xFF6A4400), // pending[8]
        onTrashedContainer = Color(0xFFFFE2A8), // pending[1]
        unknown = DarkColors.primary,
        onUnknown = DarkColors.onPrimary,
        unknownContainer = DarkColors.primaryContainer,
        onUnknownContainer = DarkColors.onPrimaryContainer,
        refused = Color(0xFFF2796F), // danger[4]
        onRefused = Color(0xFF5F000B), // the doc's dark onError
        refusedContainer = Color(0xFF8B1A24), // the doc's dark destructive container
        onRefusedContainer = Color(0xFFFFDAD8), // danger[1]
    )

val LocalExtendedColors: ProvidableCompositionLocal<ExtendedColors> = staticCompositionLocalOf { LightExtendedColors }
