package com.taldro.app.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.compose.rememberNavController
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.ui.Tags
import com.taldro.app.ui.nav.Navigator
import com.taldro.app.ui.screens.LocateBlock
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.ItemUiState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The item screen's top block: the back arrow, the crumb trail and the place chip (release polish 2026-12-08).
 *
 * An "IN" sat on the back arrow's row as the trail's label, so at the top level -- no trail -- the screen read
 * "← IN" over the chip, on Android and iOS alike. The pin on the chip says "where"; the web has no "IN" either.
 * Mutation (IN1): put the `Text("IN")` back beside `BackTarget` -> both tests fail on `assertDoesNotExist`.
 */
@RunWith(RobolectricTestRunner::class)
class LocateBlockTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun atTheTopLevelTheChipSaysSoAndNoStrayLabelSitsBesideTheBackArrow() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                LocateBlock(
                    state = ItemUiState(id = "itm-1", item = item(name = "Basement")),
                    navigator = Navigator(rememberNavController()),
                )
            }
        }
        compose.onNodeWithText("Top level").assertIsDisplayed()
        compose.onNodeWithText("IN").assertDoesNotExist()
    }

    @Test
    fun insideABoxTheChipNamesTheParent() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                LocateBlock(
                    state =
                        ItemUiState(
                            id = "itm-2",
                            item = item(name = "Shelf 1"),
                            crumbs = listOf(PathEntry(id = "p-1", name = "Basement")),
                        ),
                    navigator = Navigator(rememberNavController()),
                )
            }
        }
        compose.onNodeWithText("IN").assertDoesNotExist()
        // The trail and the chip both name the parent: the trail opens it as an item, the chip as a place.
        val named = compose.onAllNodes(hasText("Basement")).fetchSemanticsNodes().size
        assertTrue("the parent is named, $named times", named >= 1)
    }

    /**
     * Item's trail starts at the inventory, as the web's does ("Home / Basement"; design review r2, P3).
     *
     * MUTATION: pass `root = null` to `Breadcrumb` in `LocateBlock` -> no `item.crumbRoot` node.
     */
    @Test
    fun theTrailIsRootedAtTheInventory() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                LocateBlock(
                    state =
                        ItemUiState(
                            id = "itm-2",
                            item = item(name = "Shelf 1"),
                            crumbs = listOf(PathEntry(id = "p-1", name = "Basement")),
                            inventoryName = "Home",
                        ),
                    navigator = Navigator(rememberNavController()),
                )
            }
        }
        compose.onNodeWithTag(Tags.ITEM_CRUMB_ROOT).assertIsDisplayed()
        compose.onNodeWithText("Home").assertIsDisplayed()
        compose.onNodeWithTag(Tags.itemCrumb("p-1")).assertIsDisplayed()
    }
}
