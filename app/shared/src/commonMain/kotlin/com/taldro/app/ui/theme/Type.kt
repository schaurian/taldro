package com.taldro.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// The type scale of docs/design-tokens.md. Five sizes (12/14/16/18/22) plus three headings (28/21/18), each with the
// line height the doc fixes, and four weights: body 400, a card title or a row's name 600, a heading 650, the wordmark
// 750. There is no 500 and no 700 — a fifth weight is a difference nobody can see at these sizes.
//
// The system font, deliberately: no webfont on either platform. Tracking is 0 everywhere rather than M3's own per-slot
// letter spacing, because the contract specifies size, line height and weight only, and the two platforms have to
// agree on what is left.

private val Body = FontWeight(400)
private val Title = FontWeight(600)
private val Heading = FontWeight(650)

/** The wordmark's weight (design tokens, Type). Nothing on Android draws the wordmark yet; the web header does. */
val WordmarkWeight: FontWeight = FontWeight(750)

private fun scale(
    size: Int,
    lineHeight: Double,
    weight: FontWeight,
): TextStyle =
    TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = weight,
        fontSize = size.sp,
        lineHeight = lineHeight.sp,
        letterSpacing = 0.sp,
    )

/** The Material 3 type scale, mapped onto the design tokens. */
val TaldroTypography: Typography =
    Typography(
        // Headings, weight 650. h1 28/1.22, h2 21/1.3, h3 18/1.35; `xl` 22/1.6 is the panel heading.
        displayLarge = scale(28, 34.2, Heading),
        displayMedium = scale(28, 34.2, Heading),
        displaySmall = scale(22, 35.2, Heading),
        headlineLarge = scale(28, 34.2, Heading),
        headlineMedium = scale(21, 27.3, Heading),
        headlineSmall = scale(18, 24.3, Heading),
        // Titles, weight 600: `xl` 22, `lg` 18 (a card's title), `md` 16.
        titleLarge = scale(22, 35.2, Title),
        titleMedium = scale(18, 27.9, Title),
        titleSmall = scale(16, 24.0, Title),
        // Body, weight 400. bodyLarge is `md` 16/1.5 — the doc's floor for anything a person types into.
        bodyLarge = scale(16, 24.0, Body),
        bodyMedium = scale(14, 19.6, Body),
        bodySmall = scale(12, 16.2, Body),
        // Labels, weight 600. labelLarge is button text, and a button is a control, so it is 16 and not M3's 14.
        labelLarge = scale(16, 24.0, Title),
        labelMedium = scale(14, 19.6, Title),
        labelSmall = scale(12, 16.2, Title),
    )

/** Item names (spec 3.3). */
val Typography.itemName: TextStyle get() = headlineSmall

/** Body copy (spec 3.3), and the 16px floor for anything a person types into. */
val Typography.body: TextStyle get() = bodyLarge

/** The scan status line (spec 3.3). */
val Typography.scanStatus: TextStyle get() = displaySmall

/** Tags and request ids (spec section 10). */
val Typography.tagMono: TextStyle get() = bodySmall.copy(fontFamily = FontFamily.Monospace)

/**
 * Item numbers. [tagMono] plus `tnum`: a number is read against the numbers above and below it — "is this
 * 000-042 or 000-024" — and proportional figures make a column of them ragged. `fontFeatureSettings` is the
 * Compose spelling of the web half's `font-variant-numeric: tabular-nums`, which `ItemNumber.tsx` sets for
 * exactly this reason. Tags get no `tnum`: a tag is a word as often as it is digits.
 */
val Typography.numberMono: TextStyle get() = tagMono.copy(fontFeatureSettings = "tnum")
