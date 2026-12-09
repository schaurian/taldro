package com.taldro.app.android

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.taldro.app.ai.AiCopy
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.ADD_DETAILS
import com.taldro.app.ui.screens.CreateMoreRow
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The quick create panel's way to the whole New item form and to the AI draft (review r1: the apps' Add item
 * had no description field and only an unlabelled camera icon, where the web's form has both).
 */
@RunWith(RobolectricTestRunner::class)
class CreateMoreRowTest {
    @get:Rule
    val compose = createComposeRule()

    /**
     * Both are WORDS on screen, not an icon whose name only a screen reader hears.
     * Mutation: drop the `Text(AiCopy.ACTION)` from the draft button -> `onNodeWithText(AiCopy.ACTION)` finds
     * nothing; route **Add details** to the photo callback -> `details` stays 0.
     */
    @Test
    fun addDetailsAndTheAiDraftAreLabelledActions() {
        var details = 0
        var photo = 0
        compose.setContent {
            TaldroTheme { CreateMoreRow(aiDrafts = true, onDetails = { details++ }, onDraftFromPhoto = { photo++ }) }
        }
        compose.onNodeWithText(ADD_DETAILS).assertIsDisplayed()
        compose.onNodeWithText(AiCopy.ACTION, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(Tags.BROWSE_CREATE_DETAILS).performClick()
        compose.onNodeWithTag(Tags.BROWSE_CREATE_PHOTO).performClick()
        assertEquals(1, details)
        assertEquals(1, photo)
    }

    /** A server without AI drafts gets **Add details** and nothing that says AI. */
    @Test
    fun withoutAiDraftsOnlyAddDetailsIsOffered() {
        compose.setContent { TaldroTheme { CreateMoreRow(aiDrafts = false, onDetails = {}, onDraftFromPhoto = {}) } }
        compose.onNodeWithTag(Tags.BROWSE_CREATE_DETAILS).assertIsDisplayed()
        compose.onAllNodesWithTag(Tags.BROWSE_CREATE_PHOTO).assertCountEquals(0)
    }
}
