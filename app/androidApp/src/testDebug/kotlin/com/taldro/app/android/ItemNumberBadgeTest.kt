package com.taldro.app.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import com.taldro.app.api.generated.models.Numbering
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.CreateNumberField
import com.taldro.app.ui.components.ItemCard
import com.taldro.app.ui.components.ItemNumberBadge
import com.taldro.app.ui.components.ItemNumberLine
import com.taldro.app.ui.screens.numberHint
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The number as it is actually drawn: `№ 000-042`, never an empty badge, and on a list tile as well as beside
 * a name. The API's own wording is that the number is not one of the tags, and the two renderings are
 * deliberately different for that reason — this test pins that the number is composed at all, which is the
 * part a screenshot would otherwise be the only witness of.
 */
@RunWith(RobolectricTestRunner::class)
class ItemNumberBadgeTest {
    @get:Rule
    val compose = createComposeRule()

    /**
     * Mutation: drop the `№ ` prefix from `numberLabel` and this fails — the badge then renders a bare
     * `000-042` that reads as a date, a quantity or a tag depending on what is beside it.
     */
    @Test
    fun theBadgeCarriesTheNumeralSignAndTheNumber() {
        compose.setContent { TaldroTheme(darkTheme = false) { ItemNumberBadge(number = "000-042") } }
        compose.onNodeWithText("№ 000-042").assertIsDisplayed()
        // The screen reader gets the word, because "№" is not read as "number" by every engine.
        compose.onNodeWithContentDescription("Number 000-042").assertExists()
    }

    /**
     * An item with no number composes NOTHING. Mutation: return an empty badge instead of early-returning and
     * a bordered chip with nothing in it appears beside every unnumbered item's name, which makes "not
     * numbered" look like a number — the exact confusion `numbering: off` inventories would live in.
     */
    @Test
    fun anUnnumberedItemComposesNoBadgeAtAll() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                ItemNumberBadge(number = null)
                ItemNumberBadge(number = "  ")
                ItemNumberLine(number = null)
            }
        }
        compose.onNodeWithText("№", substring = true).assertDoesNotExist()
    }

    /**
     * The list rendering: dimmed, under the name, on the tile the grid draws. Mutation: delete the
     * `ItemNumberLine(item.number)` call from `ItemCard` and a numbered inventory's grid shows no numbers at
     * all — the one screen where a person compares a printed label against what is on the shelf.
     */
    @Test
    fun aGridTileShowsTheNumberUnderTheName() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                ItemCard(
                    item = item("Cordless drill", number = "000-042", tags = listOf("wrench")),
                    rowTag = "test.row",
                    enterTag = "test.enter",
                    onOpen = { },
                    onEnter = null,
                )
            }
        }
        compose.onNodeWithText("Cordless drill").assertIsDisplayed()
        compose.onNodeWithText("№ 000-042").assertIsDisplayed()
        compose.onNodeWithText("wrench").assertIsDisplayed()
    }

    /**
     * The create panels' **Number** box, which is ONE composable precisely so that both of them have it: the
     * tag `browse.createNumber` was in the catalogue with nothing on the Browse screen composing it, so a
     * person adding a numbered thing INSIDE a box — where most things are added — could not give it the number
     * on the label.
     *
     * Mutation: delete the [CreateNumberField] call from `BrowseScreen.CreatePanel` or from `HomeScreen`'s —
     * neither compiles away, but this pins that the control itself carries the tag, the label and the helper
     * line, so a panel that composes it has the whole affordance and not a box with no answer beside it.
     */
    @Test
    fun theCreatePanelsNumberBoxCarriesItsTagAndItsHelperLine() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                CreateNumberField(
                    value = "",
                    hint = numberHint("", Numbering.AUTO, nextNumber = 42),
                    onValueChange = {},
                )
            }
        }
        compose.onNodeWithTag(Tags.BROWSE_CREATE_NUMBER).assertIsDisplayed()
        compose.onNodeWithText("Number").assertIsDisplayed()
        compose.onNodeWithText("Next: 000-042").assertIsDisplayed()
    }

    /**
     * And it reports what is typed. Mutation: wire the field's `OutlinedTextField` to
     * `onValueChange = {}` — the box accepts keystrokes the view model never hears, so a typed number is
     * dropped on the floor and the counter numbers the item instead.
     *
     * The state lives HERE, as it does in both panels: the control is stateless, and a test that held `value`
     * at a constant would see the field echo the constant straight back after the edit (seen: ["7", ""]).
     */
    @Test
    fun theNumberBoxReportsWhatIsTypedIntoIt() {
        val seen = mutableListOf<String>()
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                var value by remember { mutableStateOf("") }
                CreateNumberField(
                    value = value,
                    hint = null,
                    onValueChange = {
                        value = it
                        seen += it
                    },
                )
            }
        }
        compose.onNodeWithTag(Tags.BROWSE_CREATE_NUMBER).performTextInput("SN-77")
        compose.waitForIdle()
        // One event, not five: `performTextInput` commits the whole string as a single edit.
        assertEquals(listOf("SN-77"), seen)
    }
}
