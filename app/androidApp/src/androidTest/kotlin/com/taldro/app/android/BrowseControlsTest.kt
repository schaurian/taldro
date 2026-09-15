package com.taldro.app.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.screens.BrowsePickBar
import com.taldro.app.ui.screens.BrowseScopeSortRow
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.BrowseScope
import com.taldro.app.vm.BrowseUiState
import com.taldro.app.vm.PickMode
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Two of step 6's LOW findings, both about a control reading as the wrong KIND of thing.
 */
@RunWith(AndroidJUnit4::class)
class BrowseControlsTest {
    @get:Rule
    val compose = createComposeRule()

    /**
     * "Everything | This level | As added | Cards" read as ONE four-way group with three options apparently
     * unselected, because all four were bare text buttons in a row. The scope is a choice; sort and view are
     * current VALUES you can change, and they say so with a border and a chevron — the dropdown affordance.
     *
     * The semantics carry the same split, which is what this reads: a scope button is `selected` and describes
     * nothing, a chip describes what its chevron offers and is not selectable at all.
     *
     * MUTATION: drop the chevron `Icon` from `ValueChip` (or take the chips back to plain `TextButton`s with a
     * label and nothing else) and the first two assertions fail — there is no affordance to describe.
     */
    @Test
    fun theSortAndViewChipsDoNotReadAsAFourthScope() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                // The e2e AVD is a Pixel 6: 411 dp wide. The row is measured against that below, so the chips
                // cannot be paid for by pushing the last one off the right of a real phone.
                Box(Modifier.width(PHONE_W.dp)) {
                    BrowseScopeSortRow(
                        state = BrowseUiState(scope = BrowseScope.ThisLevel),
                        onScope = { },
                        onSort = { },
                        onView = { },
                    )
                }
            }
        }

        compose.onNodeWithTag(Tags.BROWSE_SORT).assertContentDescriptionContains("Change the order")
        compose.onNodeWithTag(Tags.BROWSE_VIEW).assertContentDescriptionContains("Change the view")
        // A scope button describes nothing: it is one of two options and the fill says which.
        compose.onNodeWithTag(Tags.BROWSE_SCOPE_ALL).assertContentDescriptionEquals()
        compose.onNodeWithTag(Tags.BROWSE_SCOPE_LEVEL).assertContentDescriptionEquals().assertIsSelected()
        // And a chip is not one of those options, so it carries no `selected` flag to be read as unselected.
        compose
            .onNodeWithTag(Tags.BROWSE_SORT)
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected).not())
        compose
            .onNodeWithTag(Tags.BROWSE_VIEW)
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected).not())
        // The value is still the label — the chip shows what is in force, it does not name the alternative.
        compose.onNodeWithText("As added").assertExists()
        compose.onNodeWithText("Cards").assertExists()
        // And all four controls fit the phone. The row was already flush with the right gutter before the
        // chips got their borders and chevrons, so this is the assertion that keeps the new affordance from
        // being paid for with the view chip falling off the screen — where a thumb and Maestro both lose it.
        val view = compose.onNodeWithTag(Tags.BROWSE_VIEW).getUnclippedBoundsInRoot()
        assertTrue("the view chip ends at ${view.right} on a $PHONE_W.dp screen", view.right.value <= PHONE_W)
        assertTrue("and it starts on screen, at ${view.left}", view.left.value >= 0f)
    }

    /**
     * The BORDER, which is the half of the chip nothing asserted. The case above reads semantics and geometry,
     * and every one of those assertions survives `OutlinedButton` becoming a `TextButton`: the chevron still
     * describes itself, the chip still carries no `selected` flag, the row still fits a 411 dp phone — and the
     * four controls are back to reading as one undifferentiated group, which is the finding the chip exists to
     * answer. `ValueChip`'s own KDoc calls the border "the load-bearing part"; this is what makes that true of
     * the build rather than of the comment.
     *
     * The expected colour is read from `ButtonDefaults.outlinedButtonBorder` rather than named, so the case
     * pins "the chip draws the outlined stroke" and not one Material release's choice of token for it — today
     * that resolves to `colorScheme.outline`, the control boundary the palette picks for exactly this job.
     *
     * MUTATION: `OutlinedButton` -> `TextButton` in `ValueChip`, chevron and contentPadding kept. Both chips'
     * left edges are then the bare ground the row sits on, and the first assertion fails on `browse.sort`.
     */
    @Test
    fun theValueChipsDrawTheBorderThatKeepsThemFromReadingAsAScopeButton() {
        var stroke = Color.Unspecified
        var ground = Color.Unspecified
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                val brush = ButtonDefaults.outlinedButtonBorder(enabled = true).brush
                stroke = (brush as? SolidColor)?.value ?: Color.Unspecified
                ground = MaterialTheme.colorScheme.background
                Box(Modifier.width(PHONE_W.dp)) {
                    BrowseScopeSortRow(
                        state = BrowseUiState(scope = BrowseScope.ThisLevel),
                        onScope = { },
                        onSort = { },
                        onView = { },
                    )
                }
            }
        }
        compose.waitForIdle()

        assertTrue("the outlined border is one solid colour, not $stroke", stroke != Color.Unspecified)
        for (tag in listOf(Tags.BROWSE_SORT, Tags.BROWSE_VIEW)) {
            val edge = leftEdgePixel(tag)
            assertTrue("$tag draws no outline: expected $stroke, measured $edge", near(stroke, edge))
            assertTrue("$tag's edge is the bare ground $ground it sits on", !near(ground, edge))
        }
    }

    /**
     * `ThumbBar` bottom-aligns its children and its guarantee is that the PRIMARY is the last of them, which is
     * how the primary stays under the thumb. The pick bar had **Move here** first and **Cancel** below it, so
     * on every pick in the app the one control the pick exists to reach sat a 48 dp row further from the bottom
     * of the screen than the control that throws the pick away.
     *
     * MUTATION: swap the two children of `BrowsePickBar` back and the assertion fails — `browse.pickHere` then
     * sits above `browse.pickCancel`.
     */
    @Test
    fun thePickBarPutsItsPrimaryLast() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Box(Modifier.fillMaxWidth().height(BAR_HOST_H.dp)) {
                    ThumbBar {
                        BrowsePickBar(
                            state =
                                BrowseUiState(
                                    pickMode = PickMode.MoveTarget("itm-1"),
                                    movedItem = item(name = "cordless drill"),
                                    targetName = "Top level",
                                ),
                            onPickHere = { },
                            onCancel = { },
                        )
                    }
                }
            }
        }

        val cancel = compose.onNodeWithTag(Tags.BROWSE_PICK_CANCEL).getUnclippedBoundsInRoot()
        val primary = compose.onNodeWithTag(Tags.BROWSE_PICK_HERE).getUnclippedBoundsInRoot()
        assertTrue(
            "Cancel ends at ${cancel.bottom} and the primary starts at ${primary.top}",
            primary.top.value >= cancel.bottom.value,
        )
        compose.onNodeWithText("Move here — Top level").assertIsDisplayed()
    }

    /**
     * The darkest of the first few pixel columns at the chip's vertical middle. The middle, because the 10 dp
     * corner radius rounds both ends of the edge away; the darkest of a few columns, because a 1 dp stroke is
     * 2.6 px on the 420 dpi AVD and the capture's outermost column can land on its antialiased edge.
     */
    private fun leftEdgePixel(tag: String): Color {
        val pixels = compose.onNodeWithTag(tag).captureToImage().toPixelMap()
        val y = pixels.height / 2
        var darkest = pixels[0, y]
        for (x in 1 until EDGE_COLUMNS) {
            val pixel = pixels[x, y]
            if (pixel.luminance() < darkest.luminance()) darkest = pixel
        }
        return darkest
    }

    private fun near(
        a: Color,
        b: Color,
    ): Boolean =
        abs(a.red - b.red) < CHANNEL_EPS &&
            abs(a.green - b.green) < CHANNEL_EPS &&
            abs(a.blue - b.blue) < CHANNEL_EPS

    private companion object {
        /** Tall enough that `ThumbBar`'s 45 % cap does not make the bar scroll and hide one of the two. */
        const val BAR_HOST_H = 600

        /** The e2e AVD is a `pixel_6`: 1080 px at 420 dpi, which is 411 dp across. */
        const val PHONE_W = 411

        /** 1 dp of stroke is 2.6 px there, so three columns reach a fully covered one from either alignment. */
        const val EDGE_COLUMNS = 3
        const val CHANNEL_EPS = 0.02f
    }
}
