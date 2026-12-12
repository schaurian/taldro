package com.taldro.app.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.ui.components.Breadcrumb
import com.taldro.app.ui.theme.LightColors
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The trail is written root-first, which is how a path reads — and it is the wrong end to ANCHOR at. On a deep
 * level the row overflows, and a trail parked at the root showed the inventory name and half an ancestor while
 * the level the screen is actually on was cut off the right edge, mid-word. The ancestors are one drag away;
 * the current level should not be.
 */
@RunWith(RobolectricTestRunner::class)
class BreadcrumbTest {
    @get:Rule
    val compose = createComposeRule()

    private val trail =
        listOf(
            PathEntry(id = "a", name = "Garage"),
            PathEntry(id = "b", name = "Shelving unit B"),
            PathEntry(id = "c", name = "Shelf three"),
            PathEntry(id = "d", name = "Storage bin four"),
            PathEntry(id = "e", name = "Small parts tray"),
        )

    private fun crumbTag(id: String) = "crumb.$id"

    private fun showTrail() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                // Narrow on purpose: five crumbs plus the inventory name is far wider than this, which is the
                // only condition under which the anchor matters at all.
                Box(Modifier.width(ROW_W.dp)) {
                    Breadcrumb(
                        root = "Home inventory",
                        rootTag = ROOT_TAG,
                        crumbs = trail,
                        tagFor = ::crumbTag,
                        onRoot = { },
                        onCrumb = { },
                        modifier = Modifier.testTag(ROW_TAG),
                    )
                }
            }
        }
    }

    /**
     * MUTATION: put `rememberScrollState()` back in place of `rememberScrollState(initial = Int.MAX_VALUE)` and
     * the trail opens at the root — "Small parts tray" is then off the right edge and the first assertion
     * fails, while the third (the root being scrolled away) fails too.
     */
    @Test
    fun aFiveDeepTrailOpensOnTheCurrentLevelAndNotOnTheRoot() {
        showTrail()
        compose.waitForIdle()

        compose.onNodeWithTag(crumbTag("e")).assertIsDisplayed()
        // Measured against the ROW's own bounds and never against a dp constant. The first pass asserted
        // against the 260 dp the host Box was given and failed at 411 dp — the width of the screen, not of the
        // box — so the constant was testing the harness rather than the trail. What this is about is where the
        // trail is scrolled TO; the viewport is whatever the caller ended up with, and every bound is in the
        // message so a failure says the geometry instead of hiding it.
        val row = compose.onNodeWithTag(ROW_TAG).getUnclippedBoundsInRoot()
        val last = compose.onNodeWithTag(crumbTag("e")).getUnclippedBoundsInRoot()
        val root = compose.onNodeWithTag(ROOT_TAG).getUnclippedBoundsInRoot()
        val where = "row=$row last=$last root=$root"
        // Not merely present: WHOLLY inside the row, so the current level is not the one cut mid-word.
        assertTrue(
            "the last crumb runs past the right of the row — $where",
            last.right.value <= row.right.value + SLOP,
        )
        assertTrue("and it starts inside it — $where", last.left.value >= row.left.value - SLOP)
        // The root has gone the other way, which is the trade and is what makes this a scroll position rather
        // than a truncated list: it is still in the tree, one drag back, and off the left edge.
        assertTrue(
            "the root crumb has not scrolled off to the left — $where",
            root.right.value <= row.left.value + SLOP,
        )
        compose.onNodeWithTag(ROOT_TAG).assertIsNotDisplayed()
    }

    /** A trail short enough to fit is not scrolled anywhere: the root is still the first thing read. */
    @Test
    fun aTrailThatFitsIsNotScrolled() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Box(Modifier.width(ROW_W.dp)) {
                    Breadcrumb(
                        root = "Home",
                        rootTag = ROOT_TAG,
                        crumbs = listOf(PathEntry(id = "a", name = "Bin")),
                        tagFor = ::crumbTag,
                        onRoot = { },
                        onCrumb = { },
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag(ROOT_TAG).assertIsDisplayed()
        compose.onNodeWithTag(crumbTag("a")).assertIsDisplayed()
    }

    /**
     * Item's trail has no root, so its first crumb is the first thing in the row: separators sit between crumbs,
     * never in front of the first one. MUTATION: draw the "›" for every crumb again (drop `index > 0 || root !=
     * null`) and there are two separators for two crumbs.
     */
    @Test
    fun aTrailWithoutARootDoesNotStartWithASeparator() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Breadcrumb(
                    root = null,
                    rootTag = null,
                    crumbs = listOf(PathEntry(id = "a", name = "Basement"), PathEntry(id = "b", name = "Shelf 1")),
                    tagFor = ::crumbTag,
                    onRoot = { },
                    onCrumb = { },
                )
            }
        }
        compose.waitForIdle()

        compose.onAllNodesWithText("›").assertCountEquals(1)
        compose.onNodeWithTag(crumbTag("a")).assertIsDisplayed()
        compose.onNodeWithTag(crumbTag("b")).assertIsDisplayed()
    }

    /**
     * A crumb looks like a link, as the web's trail does (design review r2, P3): the brand colour and an
     * underline, the root included.
     *
     * MUTATION: drop `textDecoration = TextDecoration.Underline` from `crumbStyle` -> both assertions on the
     * decoration fail.
     */
    @Test
    fun everyCrumbIsDrawnAsALink() {
        showTrail()
        compose.waitForIdle()
        for (word in listOf("Home inventory", "Garage")) {
            val results = mutableListOf<TextLayoutResult>()
            compose
                .onNodeWithText(word, useUnmergedTree = true)
                .fetchSemanticsNode()
                .config[SemanticsActions.GetTextLayoutResult]
                .action
                ?.invoke(results)
            val style = results.single().layoutInput.style
            assertEquals("$word is underlined", TextDecoration.Underline, style.textDecoration)
            assertEquals("$word is in the brand colour", LightColors.primary, style.color)
        }
    }

    private companion object {
        const val ROOT_TAG = "crumb.root"
        const val ROW_TAG = "crumb.row"
        const val ROW_W = 260

        /** Rounding between the scroll offset and the unclipped bounds, in dp. */
        const val SLOP = 1f
    }
}
