package com.taldro.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * State colours beside the M3 ColorScheme (spec section 10): live `Here` and `Done` rows; trashed; unknown / elsewhere
 * (also the Linking banner and the queued chip); refused / error. State is never carried by colour alone.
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
        live = Color(0xFF2E7D32),
        onLive = Color(0xFFFFFFFF),
        liveContainer = Color(0xFFC8E6C9),
        onLiveContainer = Color(0xFF0B3D10),
        trashed = Color(0xFFB26A00),
        onTrashed = Color(0xFFFFFFFF),
        trashedContainer = Color(0xFFFFE0B2),
        onTrashedContainer = Color(0xFF3E2400),
        unknown = Color(0xFF1565C0),
        onUnknown = Color(0xFFFFFFFF),
        unknownContainer = Color(0xFFD6E4FF),
        onUnknownContainer = Color(0xFF001B3D),
        refused = Color(0xFFBA1A1A),
        onRefused = Color(0xFFFFFFFF),
        refusedContainer = Color(0xFFFFDAD6),
        onRefusedContainer = Color(0xFF410002),
    )

val DarkExtendedColors: ExtendedColors =
    ExtendedColors(
        live = Color(0xFF7BD389),
        onLive = Color(0xFF003912),
        liveContainer = Color(0xFF1B5E20),
        onLiveContainer = Color(0xFFC8E6C9),
        trashed = Color(0xFFFFB95C),
        onTrashed = Color(0xFF3E2400),
        trashedContainer = Color(0xFF7A4A00),
        onTrashedContainer = Color(0xFFFFE0B2),
        unknown = Color(0xFF9FC4FF),
        onUnknown = Color(0xFF00315C),
        unknownContainer = Color(0xFF0D47A1),
        onUnknownContainer = Color(0xFFD6E4FF),
        refused = Color(0xFFFFB4AB),
        onRefused = Color(0xFF690005),
        refusedContainer = Color(0xFF93000A),
        onRefusedContainer = Color(0xFFFFDAD6),
    )

val LocalExtendedColors: ProvidableCompositionLocal<ExtendedColors> = staticCompositionLocalOf { LightExtendedColors }
