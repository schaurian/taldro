package com.taldro.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// Seed #8A5A44 (terracotta). The brand avoids green, blue and amber so the state colours in ExtendedColors never
// read as chrome (spec section 10).

val LightColors: ColorScheme =
    lightColorScheme(
        primary = Color(0xFF8A5A44),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFFFDBCF),
        onPrimaryContainer = Color(0xFF351508),
        secondary = Color(0xFF77574C),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFFFDBCF),
        onSecondaryContainer = Color(0xFF2C160E),
        tertiary = Color(0xFF6B5E2F),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFF4E2A7),
        onTertiaryContainer = Color(0xFF231B00),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        background = Color(0xFFFFF8F6),
        onBackground = Color(0xFF221A17),
        surface = Color(0xFFFFF8F6),
        onSurface = Color(0xFF221A17),
        surfaceVariant = Color(0xFFF5DED6),
        onSurfaceVariant = Color(0xFF53433E),
        outline = Color(0xFF85736D),
        outlineVariant = Color(0xFFD8C2BB),
        inverseSurface = Color(0xFF382E2B),
        inverseOnSurface = Color(0xFFFFEDE8),
        inversePrimary = Color(0xFFFFB597),
        scrim = Color(0xFF000000),
        surfaceTint = Color(0xFF8A5A44),
    )

val DarkColors: ColorScheme =
    darkColorScheme(
        primary = Color(0xFFFFB597),
        onPrimary = Color(0xFF522B19),
        primaryContainer = Color(0xFF6E412D),
        onPrimaryContainer = Color(0xFFFFDBCF),
        secondary = Color(0xFFE7BEB0),
        onSecondary = Color(0xFF442A21),
        secondaryContainer = Color(0xFF5D4036),
        onSecondaryContainer = Color(0xFFFFDBCF),
        tertiary = Color(0xFFD7C68D),
        onTertiary = Color(0xFF3A2F05),
        tertiaryContainer = Color(0xFF52461A),
        onTertiaryContainer = Color(0xFFF4E2A7),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        background = Color(0xFF1A120F),
        onBackground = Color(0xFFF1DFDA),
        surface = Color(0xFF1A120F),
        onSurface = Color(0xFFF1DFDA),
        surfaceVariant = Color(0xFF53433E),
        onSurfaceVariant = Color(0xFFD8C2BB),
        outline = Color(0xFFA08D86),
        outlineVariant = Color(0xFF53433E),
        inverseSurface = Color(0xFFF1DFDA),
        inverseOnSurface = Color(0xFF382E2B),
        inversePrimary = Color(0xFF8A5A44),
        scrim = Color(0xFF000000),
        surfaceTint = Color(0xFFFFB597),
    )
