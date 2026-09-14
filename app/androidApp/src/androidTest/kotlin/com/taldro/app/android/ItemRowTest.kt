package com.taldro.app.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.ui.components.ItemRow
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * `ItemRow` after redesign spec 3.9's "keep, fix", and §5's empty-box fix — the defect that made an empty box
 * the one thing in the app with no door into it from a list.
 */
@RunWith(AndroidJUnit4::class)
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
        compose.onNodeWithText("Open").assertIsDisplayed()
        compose.onNodeWithText("7 inside · 3×").assertIsDisplayed()
        compose.onNodeWithText("wrench").assertIsDisplayed()
        assertEquals("no bare chevron", 0, compose.nodesWithText("›"))
        assertEquals("no bare hash", 0, compose.nodesWithText("#"))
    }
}
