package com.taldro.app.android

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.taldro.app.ui.components.enterLabel
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.components.ItemRow
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.abs

/**
 * `ItemRow` after redesign spec 3.9's "keep, fix", and §5's empty-box fix — the defect that made an empty box
 * the one thing in the app with no door into it from a list.
 */
@RunWith(RobolectricTestRunner::class)
class ItemRowTest {
    @get:Rule
    val compose = createComposeRule()

    private val rowTag = "row.test.body"
    private val enterTag = "row.test.enter"

    /**
     * §5, and the whole point of this change: `ItemRow` used to compose no chevron when `childCount == 0`, so
     * an EMPTY box could not be entered from any list. Whether a row descends is the CALLER's decision now —
     * a Place passes `onEnter` for every row — and this component composes whatever it is given.
     *
     * MUTATION: put `item.childCount > 0` back around the enter target and this case fails on the first
     * assertion, because the row under test is a childless one.
     */
    @Test
    fun aChildlessRowStillComposesTheEnterTargetTheCallerGaveIt() {
        var enters = 0
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                ItemRow(
                    item = item(name = "Empty bin", childCount = 0),
                    rowTag = rowTag,
                    enterTag = enterTag,
                    onOpen = { },
                    onEnter = { enters++ },
                )
            }
        }
        compose.onNodeWithTag(enterTag).assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals("an empty box is enterable", 1, enters)
    }

    /** And the caller can still withhold it, which is what a pick target with nothing below it wants. */
    @Test
    fun noEnterCallbackComposesNoEnterNode() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                ItemRow(
                    item = item(name = "Empty bin", childCount = 0),
                    rowTag = rowTag,
                    enterTag = enterTag,
                    onOpen = { },
                    onEnter = null,
                )
            }
        }
        assertEquals(0, compose.nodesWithTag(enterTag))
    }

    /**
     * "Every affordance carries a word. A leading icon is redundancy, never the only signal" (§1). The row used
     * to render a bare "›" for enter, a naked integer for the child count and a bare "#" for tags.
     *
     * MUTATION: put the bare glyphs back — `Text("›")`, `Text(childCount.toString())`, `Text("#")` — and all
     * three assertions below fail, because none of the words is composed.
     */
    @Test
    fun everySignalOnTheRowIsAWordAndNotAGlyph() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                ItemRow(
                    item = item(name = "Bin 4", childCount = 7, quantity = 3, tags = listOf("wrench")),
                    rowTag = rowTag,
                    enterTag = enterTag,
                    onOpen = { },
                    onEnter = { },
                )
            }
        }
        // The chevron's word is the screen reader's, naming what it opens (design review r2).
        compose.onNodeWithText("Open").assertDoesNotExist()
        compose.onNodeWithContentDescription(enterLabel("Bin 4")).assertIsDisplayed()
        compose.onNodeWithText("7 inside · 3×").assertIsDisplayed()
        compose.onNodeWithText("wrench").assertIsDisplayed()
        assertEquals("no bare chevron", 0, compose.nodesWithText("›"))
        assertEquals("no bare hash", 0, compose.nodesWithText("#"))
    }

    /**
     * A row a pick cannot take — the item being moved, or one of its own descendants — dims as a WHOLE. It used
     * to dim the name alone: the 56 dp photograph, the "7 inside" meta line and the tag badges beside it stayed
     * at full strength, so the row read as live with an oddly faint title rather than as unavailable (the
     * `step6-*-pick-mode` shots).
     *
     * The thumbnail is the probe because it is a flat field of one token colour, `surfaceVariant`, and it is
     * the furthest thing from the name: if it moved, the alpha is on the row and not on a `Text`. Its enabled
     * value is asserted first, so a case that sampled the wrong pixel fails loudly instead of passing.
     *
     * MUTATION: put `color = if (dimmed) LocalContentColor.current.copy(alpha = DIM) else Color.Unspecified`
     * back on the name `Text` and drop the `alpha` from `RowBody`'s `Row`; the disabled thumbnail is then
     * exactly `surfaceVariant` again and the last two assertions fail.
     */
    @Test
    fun aDisabledRowDimsTheWholeRowAndNotOnlyItsName() {
        var surface = Color.Unspecified
        var surfaceVariant = Color.Unspecified
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                surface = MaterialTheme.colorScheme.surface
                surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
                Column(Modifier.width(ROW_W.dp)) {
                    ItemRow(
                        item = item(name = "Bin 4", childCount = 7, tags = listOf("wrench")),
                        rowTag = "row.live",
                        enterTag = "row.live.enter",
                        onOpen = { },
                        onEnter = { },
                        enabled = true,
                    )
                    ItemRow(
                        item = item(name = "Bin 4", childCount = 7, tags = listOf("wrench")),
                        rowTag = "row.dim",
                        enterTag = "row.dim.enter",
                        onOpen = { },
                        onEnter = { },
                        enabled = false,
                    )
                }
            }
        }
        compose.waitForIdle()

        val live = thumbnailPixel("row.live")
        val dim = thumbnailPixel("row.dim")
        assertNear("the live thumbnail is the surfaceVariant token", surfaceVariant, live)
        assertNear(
            "the disabled thumbnail is that token at $DIM over the row's surface",
            lerp(surface, surfaceVariant, DIM),
            dim,
        )
        assertTrue("and it is no longer the token itself", !near(surfaceVariant, dim))
    }

    /**
     * The same row's NAME, which the probe above cannot see. The thumbnail is a `Box` with a
     * `background(surfaceVariant)` fill and never reads `LocalContentColor`, so deleting `RowBody`'s
     * `CompositionLocalProvider` — the line that restores the ink to full strength UNDER the row's alpha —
     * leaves that case green while every word in the row renders at 0.38 OF 0.38.
     *
     * The body is a disabled `TextButton`, so `LocalContentColor` arrives already faded to `onSurface` at
     * [DIM]; the provider puts it back to 1.0 and the row's single `alpha(DIM)` does all the dimming. The name
     * is therefore `onSurface` composited over the row's `surface` ONCE, at 0.38 — not twice, at 0.14, which
     * `RowBody`'s KDoc calls not "unavailable" but illegible.
     *
     * Antialiasing makes any one glyph pixel unreliable, so this takes the DARKEST pixel of the name node —
     * the one a 24 dp stem covers completely — and asks which of the two arithmetics it is nearer. That
     * comparison is the claim; [INK_EPS] is a sanity bound on top of it, loose enough for a glyph edge and far
     * inside the 0.21-per-channel gap between the two candidates.
     *
     * The compositing is computed here rather than with `Color.lerp`, which the thumbnail probe can afford
     * because its two colours are neighbours: `lerp` interpolates in Oklab, and between white and near-black
     * that is a different colour, not a rounding difference.
     *
     * MUTATION: delete the `CompositionLocalProvider` from `RowBody` and keep the row's `alpha` — the darkest
     * pixel lands on the 0.14 ink and the last two assertions fail.
     */
    @Test
    fun aDisabledRowsNameIsDimmedOnceAndNotTwice() {
        var surface = Color.Unspecified
        var onSurface = Color.Unspecified
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                surface = MaterialTheme.colorScheme.surface
                onSurface = MaterialTheme.colorScheme.onSurface
                Column(Modifier.width(ROW_W.dp)) {
                    ItemRow(
                        item = item(name = DIM_NAME, childCount = 7, tags = listOf("wrench")),
                        rowTag = "row.dim",
                        enterTag = "row.dim.enter",
                        onOpen = { },
                        onEnter = { },
                        enabled = false,
                    )
                }
            }
        }
        compose.waitForIdle()

        val once = over(surface, onSurface, DIM)
        val twice = over(surface, onSurface, DIM * DIM)
        val ink = darkestPixelOf(DIM_NAME)

        assertTrue("the probe found the row's ground and no glyph at all: $ink", !near(surface, ink))
        assertTrue(
            "the name is dimmed twice: measured $ink, once is $once, twice is $twice",
            gap(once, ink) < gap(twice, ink),
        )
        assertTrue("the name is not the $DIM ink: expected $once, measured $ink", near(once, ink, INK_EPS))
    }

    /** The darkest pixel anywhere in the named text node: a stem's fully covered one, at the paint's colour. */
    private fun darkestPixelOf(text: String): Color {
        val pixels = compose.onNodeWithText(text, useUnmergedTree = true).captureByPixelCopy().toPixelMap()
        var darkest = pixels[0, 0]
        for (y in 0 until pixels.height) {
            for (x in 0 until pixels.width) {
                val pixel = pixels[x, y]
                if (pixel.luminance() < darkest.luminance()) darkest = pixel
            }
        }
        return darkest
    }

    /**
     * [ink] at [alpha] over [ground] in the sRGB-encoded channels `toPixelMap` hands back, which is what a
     * `saveLayerAlpha` composite does — and not what `Color.lerp` computes.
     */
    private fun over(
        ground: Color,
        ink: Color,
        alpha: Float,
    ): Color =
        Color(
            red = ground.red * (1f - alpha) + ink.red * alpha,
            green = ground.green * (1f - alpha) + ink.green * alpha,
            blue = ground.blue * (1f - alpha) + ink.blue * alpha,
        )

    /** Total channel distance — how two candidate inks are told apart when the measured one is neither exactly. */
    private fun gap(
        a: Color,
        b: Color,
    ): Float = abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue)

    /**
     * The centre of the row body's reserved 56 dp square. `TextButton` pays 12 dp of horizontal content
     * padding before it, so the square spans 12..68 dp from the body's left edge and its middle is at 40 dp.
     */
    private fun thumbnailPixel(tag: String): Color {
        val pixels = compose.onNodeWithTag(tag, useUnmergedTree = true).captureByPixelCopy().toPixelMap()
        val x = with(compose.density) { THUMB_MID_DP.dp.roundToPx() }
        return pixels[x, pixels.height / 2]
    }

    private fun assertNear(
        message: String,
        expected: Color,
        actual: Color,
    ) = assertTrue("$message: expected $expected, measured $actual", near(expected, actual))

    private fun near(
        a: Color,
        b: Color,
        eps: Float = CHANNEL_EPS,
    ): Boolean =
        abs(a.red - b.red) < eps &&
            abs(a.green - b.green) < eps &&
            abs(a.blue - b.blue) < eps

    private companion object {
        const val ROW_W = 360
        const val THUMB_MID_DP = 40

        /** `ItemRow`'s own disabled alpha, and the design tokens' disabled ink. */
        const val DIM = 0.38f
        const val CHANNEL_EPS = 0.02f

        const val DIM_NAME = "Bin 4"

        /**
         * Looser than [CHANNEL_EPS] because a glyph is antialiased and the darkest pixel of a small stem can
         * fall a little short of full coverage; a fifth of the 0.21-per-channel gap between 0.38 ink and 0.14.
         */
        const val INK_EPS = 0.06f
    }
}
