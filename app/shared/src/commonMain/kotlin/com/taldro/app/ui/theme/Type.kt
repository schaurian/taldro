package com.taldro.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.taldro.app.brand.resources.Res
import com.taldro.app.brand.resources.dejavu_sans_bold
import org.jetbrains.compose.resources.Font

// The type scale of docs/design/monochrome.md, section 2: brand comes from type, not colour. Large title 28/700,
// headings 700, body 15/400, a section label 13/600 (in `onSurfaceVariant`, the spec's `--muted-foreground`), button
// labels 15/600, and numbers in tabular figures. The older sizes of docs/design-tokens.md (12/14/18/22, headings
// 21/18) stay for the slots the spec does not name. Weights: body 400, a title or a row's name 600, a heading 700,
// the wordmark 750.
//
// Tracking is 0 everywhere rather than M3's own per-slot letter spacing, because the contract specifies size, line
// height and weight only, and the two platforms have to agree on what is left.

private val Body = FontWeight(400)
private val Title = FontWeight(600)
private val Heading = FontWeight(700)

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
        // Headings, weight 700. Large title 28/1.22, h2 21/1.3, h3 18/1.35; `xl` 22/1.6 is the panel heading.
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
        // Body, weight 400. bodyLarge is the spec's body, 15/1.5.
        bodyLarge = scale(15, 22.5, Body),
        bodyMedium = scale(14, 19.6, Body),
        bodySmall = scale(12, 16.2, Body),
        // Labels, weight 600. labelLarge is button text, 15/600 (spec section 3); labelMedium is the 13/600
        // section label.
        labelLarge = scale(15, 22.5, Title),
        labelMedium = scale(13, 18.2, Title),
        labelSmall = scale(12, 16.2, Title),
    )

/**
 * [TaldroTypography] with the display and headline slots in DejaVu Sans Bold, the face the ᵔ▭ᵔ mark is drawn in
 * (docs/design/monochrome.md section 2: brand comes from type, not colour). Body and labels keep the system sans.
 * The font is the stock DejaVu Sans Bold (Bitstream Vera licence, notice in the file's name table), bundled because
 * neither platform ships it.
 */
@Composable
fun taldroTypography(): Typography {
    val display = FontFamily(Font(Res.font.dejavu_sans_bold, FontWeight.Bold))
    return remember(display) { TaldroTypography.withDisplay(display) }
}

internal fun Typography.withDisplay(display: FontFamily): Typography =
    copy(
        displayLarge = displayLarge.copy(fontFamily = display),
        displayMedium = displayMedium.copy(fontFamily = display),
        displaySmall = displaySmall.copy(fontFamily = display),
        headlineLarge = headlineLarge.copy(fontFamily = display),
        headlineMedium = headlineMedium.copy(fontFamily = display),
        headlineSmall = headlineSmall.copy(fontFamily = display),
    )

/** Item names (spec 3.3). */
val Typography.itemName: TextStyle get() = headlineSmall

/** Body copy: 15/400 (docs/design/monochrome.md section 2). */
val Typography.body: TextStyle get() = bodyLarge

/** The large title: 28/700 (docs/design/monochrome.md section 2). */
val Typography.largeTitle: TextStyle get() = headlineLarge

/** A section label: 13/600, painted in `onSurfaceVariant` by the call site (docs/design/monochrome.md section 2). */
val Typography.sectionLabel: TextStyle get() = labelMedium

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
