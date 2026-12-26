package com.taldro.app.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.PlaceBar
import com.taldro.app.ui.screens.ScanStateProbe
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.HomeUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Parity lane L5: the two Home fixes the visual audit asked for.
 *
 * Mutation (P1): drop `color = Color.Transparent` from `ScanStateProbe` -> the "paints nothing" assertion fails.
 * Mutation (P2): drop `overflow = TextOverflow.Ellipsis` from the place bar's name -> the ellipsis assertion fails.
 */
@RunWith(RobolectricTestRunner::class)
class HomeParityTest {
    @get:Rule
    val compose = createComposeRule()

    /** The place bar draws the hub mark, a compose resource. */
    @Before
    fun composeResources() = installComposeResourcesContext()

    /**
     * The `scan.state` node keeps what the Maestro flows and the instrumented tests read — the tag on the text
     * node itself, the exact `ScanState.name`, real bounds — and paints nothing: every pixel is the ground.
     */
    @Test
    fun theScanStateProbeKeepsItsTextAndBoundsAndPaintsNothing() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Box(Modifier.background(MaterialTheme.colorScheme.background)) {
                    ScanStateProbe("Idle")
                }
            }
        }
        compose.waitForIdle()
        val node = compose.onNodeWithTag(Tags.SCAN_STATE)
        node.assertTextEquals("Idle")
        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue("the probe has a size Maestro can see: $bounds", bounds.width > 0.dp && bounds.height > 0.dp)

        val pixels = node.captureByPixelCopy().toPixelMap()
        val ground = pixels[0, 0]
        var painted = 0
        for (y in 0 until pixels.height) {
            for (x in 0 until pixels.width) {
                if (pixels[x, y] != ground) painted++
            }
        }
        assertEquals("pixels of the probe that are not the ground", 0, painted)
    }

    /** A name too long for the bar ends in an ellipsis instead of being cut mid-word ("Haushalt (AI slice 2"). */
    @Test
    fun aLongInventoryNameEndsInAnEllipsis() {
        val name = "Haushalt (AI slice 2) with a name far too long for one line of the place bar"
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Box(Modifier.width(NARROW)) {
                    PlaceBar(
                        state = HomeUiState(inventoryName = name, hasInventory = true),
                        onInventories = {},
                        onHub = {},
                        onAsk = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        val layouts = mutableListOf<TextLayoutResult>()
        compose
            .onNodeWithText(name, useUnmergedTree = true)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(layouts)
        val layout = layouts.single()
        assertEquals("the name is one line", 1, layout.lineCount)
        assertTrue("the name's one line is ellipsized", layout.isLineEllipsized(0))
    }

    /**
     * App sweep 2, #9: at large text the bar grows to hold both lines; a fixed 60 dp clipped the role-and-count
     * line ("Owner · 1 item" cut through the middle on the iOS XXXL capture).
     *
     * Mutation: `.height(APP_BAR_DP.dp)` back in place of `heightIn(min = …).height(IntrinsicSize.Min)` -> the
     * second line is laid out shorter than it needs and the `didOverflowHeight` assertion fails.
     */
    @Test
    fun theSecondLineIsNotClippedAtDoubleTextSize() {
        val line = "Owner · 1 item"
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides doubled(LocalDensity.current)) {
                TaldroTheme(darkTheme = false) {
                    Box(Modifier.width(NARROW)) {
                        PlaceBar(
                            state = HomeUiState(inventoryName = "Home", inventoryLine = line, hasInventory = true),
                            onInventories = {},
                            onHub = {},
                            onAsk = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        // A fixed-height bar does not push the text outside it: the Column hands each line whatever height is
        // left, so the second line is laid out SHORTER than it needs and its glyphs are cut. That is what the
        // text layout reports as an overflow, and what the bounds alone cannot see.
        listOf("Home", line).forEach { text ->
            val layouts = mutableListOf<TextLayoutResult>()
            compose
                .onNodeWithText(text, useUnmergedTree = true)
                .fetchSemanticsNode()
                .config[SemanticsActions.GetTextLayoutResult]
                .action
                ?.invoke(layouts)
            assertFalse("\"$text\" is cut at double text size", layouts.single().didOverflowHeight)
        }
        val chip = compose.onNodeWithTag(Tags.SCAN_INVENTORY_CHIP).getUnclippedBoundsInRoot()
        val second = compose.onNodeWithText(line, useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("the second line ($second) lies inside the bar's chip ($chip)", second.bottom <= chip.bottom)
    }

    private fun doubled(from: Density): Density = Density(density = from.density, fontScale = from.fontScale * 2f)

    private companion object {
        val NARROW = 320.dp
    }
}
