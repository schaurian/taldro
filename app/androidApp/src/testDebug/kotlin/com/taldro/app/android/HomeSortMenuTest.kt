package com.taldro.app.android

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.taldro.app.platform.HomeSort
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.ScopeSortRow
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.HomeUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * #167, parity row H8a: five sorts is past what a cycling chip can carry, so the chip opens a menu.
 *
 * The menu is composed in THIS composition rather than in a `DropdownMenu`, because a `DropdownMenu` is a
 * `Popup` — a second Compose root that `MainActivity`'s `testTagsAsResourceId` node does not reach and that
 * Maestro, which selects by `id:` only, cannot see at all (`TaldroApp.kt`'s own reasoning for the resolve
 * sheet). Everything below finds its nodes by tag, which is the same way a flow would.
 */
@RunWith(RobolectricTestRunner::class)
class HomeSortMenuTest {
    @get:Rule
    val compose = createComposeRule()

    private var picked: HomeSort? = null

    private fun row(current: HomeSort = HomeSort.ADDED) {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                ScopeSortRow(
                    state = HomeUiState(sort = current),
                    onScope = {},
                    onSort = { picked = it },
                    onLayout = {},
                )
            }
        }
    }

    /**
     * Review r1, P2 #14: "Everything" (filled) and "This level" (outlined) read as two separate buttons. They are
     * one segmented control now: two RADIO options of one choice, on the same row and the same height, the way
     * Settings' theme switch is drawn.
     *
     * MUTATION: put the old `Button` / `OutlinedButton` pair back -> neither node has the RadioButton role.
     */
    @Test
    fun the_scope_is_one_segmented_choice_of_two() {
        row()
        for (tag in listOf(Tags.HOME_SCOPE_ALL, Tags.HOME_SCOPE_LEVEL)) {
            compose.onNodeWithTag(tag).assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        }
        val all = compose.onNodeWithTag(Tags.HOME_SCOPE_ALL).fetchSemanticsNode().boundsInRoot
        val level = compose.onNodeWithTag(Tags.HOME_SCOPE_LEVEL).fetchSemanticsNode().boundsInRoot
        assertEquals("one row", all.top, level.top, 1f)
        assertEquals("equal segments", all.width, level.width, 1f)
    }

    /**
     * **MUST-RUN mutation MH3.** The chip carries the current sort's name and opens the menu; the menu offers
     * exactly the five, with the current one checked.
     *
     * MUTATION: offer `HomeSort.entries.take(3)` -> `Number` and `Quantity` have no node and this fails, which
     * is the whole of what row H8a is about.
     */
    @Test
    fun the_chip_opens_a_menu_of_exactly_five_with_the_current_one_checked() {
        row(HomeSort.CHANGED)

        compose.onNodeWithTag(Tags.HOME_SORT).assertTextEquals("Recently changed")
        assertEquals(
            "the menu is closed until it is asked for",
            0,
            compose.onAllNodesWithTag(Tags.HOME_SORT_MENU).fetchSemanticsNodes().size,
        )

        compose.onNodeWithTag(Tags.HOME_SORT).performClick()

        compose.onNodeWithTag(Tags.HOME_SORT_MENU).assertIsDisplayed()
        assertEquals("five sorts, no more and no fewer", 5, HomeSort.entries.size)
        HomeSort.entries.forEach { sort ->
            compose.onNodeWithTag(Tags.homeSortOption(sort)).assertIsDisplayed()
            compose
                .onNodeWithTag(Tags.homeSortOption(sort))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, sort == HomeSort.CHANGED))
        }
        // The web's words, not this app's own: `SORT_LABEL` in `ui/web/src/routes/items/ListPage.tsx`.
        listOf("As added", "Name A–Z", "Recently changed", "Number", "Quantity")
            .forEachIndexed { at, label ->
                compose.onNodeWithTag(Tags.homeSortOption(HomeSort.entries[at])).assertTextEquals(label)
            }
    }

    /**
     * **MUST-RUN mutation MH4.** Choosing one reaches the gesture and closes the menu. A menu that offers five
     * and applies none is the same screen as before with an extra tap in it.
     */
    @Test
    fun choosing_a_sort_reaches_the_screen_and_closes_the_menu() {
        row(HomeSort.ADDED)
        compose.onNodeWithTag(Tags.HOME_SORT).performClick()

        compose.onNodeWithTag(Tags.homeSortOption(HomeSort.QUANTITY)).performClick()

        assertEquals(HomeSort.QUANTITY, picked)
        assertEquals(
            "the choice is made, so the menu is done",
            0,
            compose.onAllNodesWithTag(Tags.HOME_SORT_MENU).fetchSemanticsNodes().size,
        )
    }

    /** And the chip closes it again without choosing anything. */
    @Test
    fun the_chip_closes_the_menu_it_opened() {
        row()
        compose.onNodeWithTag(Tags.HOME_SORT).performClick()
        compose.onNodeWithTag(Tags.HOME_SORT_MENU).assertIsDisplayed()

        compose.onNodeWithTag(Tags.HOME_SORT).performClick()

        assertEquals(0, compose.onAllNodesWithTag(Tags.HOME_SORT_MENU).fetchSemanticsNodes().size)
        assertEquals("nothing was chosen", null, picked)
    }
}
