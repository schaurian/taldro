package com.taldro.app.android

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.CreateAddButton
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * App sweep 2, #1 on the QUICK path: Home's **Add** filed into the suggested box while the **Goes in** row was
 * scrolled out of the bar's sight. The destination is now on the button, so it is visible whenever Add is.
 *
 * Mutation (MUST-RUN, data): `addLabel` returns "Add" for every place -> the first assertion fails.
 */
@RunWith(RobolectricTestRunner::class)
class HomeAddButtonTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun the_add_button_names_the_box_the_item_goes_into() {
        compose.setContent {
            TaldroTheme(darkTheme = false) { CreateAddButton(placeName = "Video cables", enabled = true, onClick = {}) }
        }
        compose
            .onNodeWithTag(Tags.BROWSE_CREATE_CONFIRM, useUnmergedTree = false)
            .assertIsEnabled()
            .assertTextEquals("Add to Video cables")
    }

    @Test
    fun at_the_top_level_it_is_plain_add() {
        compose.setContent {
            TaldroTheme(darkTheme = false) { CreateAddButton(placeName = null, enabled = true, onClick = {}) }
        }
        compose.onNodeWithTag(Tags.BROWSE_CREATE_CONFIRM).assertTextEquals("Add")
    }
}
