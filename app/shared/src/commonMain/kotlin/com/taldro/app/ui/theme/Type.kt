package com.taldro.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.taldro.app.brand.resources.Res
import com.taldro.app.brand.resources.dejavu_sans_bold
import com.taldro.app.brand.resources.dejavu_sans_mono
import org.jetbrains.compose.resources.Font

// The type scale of docs/design/theme.md, section 2: brand comes from type, not colour. Large title 28/700,
// headings 700, body 15/400, a section label 13/600 (in `onSurfaceVariant`, the spec's `--muted-foreground`), button
// labels 15/600, and numbers in tabular figures. The older sizes of docs/design-tokens.md (12/14/18/22, headings
// 21/18) stay for the slots the spec does not name. Weights: body 400, a label 600, a title or a heading 700,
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
        // Titles are a card's title or a row's name: the system sans at 600, as the web draws them (an
        // `ItemCard` name, an overview card, a nav row are `fw={600}` text, not h1-h6). `xl` 22, `lg` 18, `md` 16.
        // Release polish 2026-12-08: in the display face at 700 every row name and hub entry read heavier than
        // the same words on the web, which was the owner's "different, heavier font" in the apps.
        titleLarge = scale(22, 30.8, Title),
        titleMedium = scale(18, 25.2, Title),
        titleSmall = scale(16, 22.4, Title),
        // Body, weight 400. bodyLarge and bodyMedium are both the spec's body, 15/1.5 (the spec's floor; the
        // web's 16 is the iOS zoom floor for typed text). bodySmall stays the 12 caption, which item numbers
        // and tags also build on.
        bodyLarge = scale(15, 22.5, Body),
        bodyMedium = scale(15, 22.5, Body),
        bodySmall = scale(12, 16.2, Body),
        // Labels, weight 600. labelLarge is button text, 15/600 (spec section 3); labelMedium is the 13/600
        // section label.
        labelLarge = scale(15, 22.5, Title),
        labelMedium = scale(13, 18.2, Title),
        labelSmall = scale(12, 16.2, Title),
    )

/**
 * [TaldroTypography] with the display and headline slots in DejaVu Sans Bold, the face the ᵔ▭ᵔ mark is drawn in
 * (docs/design/theme.md section 4: brand comes from type, not colour), as the web sets every h1-h6 in it. Titles,
 * body and labels keep the system sans.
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

/** An item's name as a heading -- the item screen, a sheet (spec 3.3). A row's name is [titleMedium]. */
val Typography.itemName: TextStyle get() = headlineSmall

/** Body copy: 15/400 (docs/design/theme.md section 2). */
val Typography.body: TextStyle get() = bodyLarge

/** The large title: 28/700 (docs/design/theme.md section 2). */
val Typography.largeTitle: TextStyle get() = headlineLarge

/** A section label: 13/600, painted in `onSurfaceVariant` by the call site (docs/design/theme.md section 2). */
val Typography.sectionLabel: TextStyle get() = labelMedium

/** The scan status line (spec 3.3). */
val Typography.scanStatus: TextStyle get() = displaySmall

/**
 * The monospace the app BUNDLES: DejaVu Sans Mono, the display face's own family. The platform monospace was
 * Menlo on iOS, which has no numero sign, so "№ 000-042" fell back to a glyph that read "N°" (design review r2);
 * bundling one face also draws every number and tag the same on Android and iOS. [TaldroTheme] provides it;
 * outside the theme it is the platform's.
 */
val LocalMonoFamily: ProvidableCompositionLocal<FontFamily> = staticCompositionLocalOf { FontFamily.Monospace }

@Composable
fun taldroMonoFamily(): FontFamily = FontFamily(Font(Res.font.dejavu_sans_mono, FontWeight.Normal))

/** Tags and request ids (spec section 10). */
val Typography.tagMono: TextStyle
    @Composable get() = bodySmall.copy(fontFamily = LocalMonoFamily.current)

/**
 * Item numbers. [tagMono] plus `tnum`: a number is read against the numbers above and below it — "is this
 * 000-042 or 000-024" — and proportional figures make a column of them ragged. `fontFeatureSettings` is the
 * Compose spelling of the web half's `font-variant-numeric: tabular-nums`, which `ItemNumber.tsx` sets for
 * exactly this reason. Tags get no `tnum`: a tag is a word as often as it is digits.
 */
val Typography.numberMono: TextStyle
    @Composable get() = tagMono.copy(fontFeatureSettings = "tnum")
