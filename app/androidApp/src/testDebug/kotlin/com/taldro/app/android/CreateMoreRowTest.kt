package com.taldro.app.android

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.taldro.app.ai.AiCopy
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.ADD_DETAILS
import com.taldro.app.ui.screens.AI_DRAFT
import com.taldro.app.ui.screens.CreateMoreRow
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
     * Both are WORDS on screen, not an icon whose name only a screen reader hears; the draft's accessible name
     * is the whole [AiCopy.ACTION]. Mutation: drop the `Text(AI_DRAFT)` from the draft button ->
     * `onNodeWithText(AI_DRAFT)` finds nothing; route **Add details** to the photo callback -> `details` stays 0.
     */
    @Test
    fun addDetailsAndTheAiDraftAreLabelledActions() {
        var details = 0
        var photo = 0
        compose.setContent {
            TaldroTheme {
                CreateMoreRow(aiDrafts = true, onDetails = { details++ }, onDraftFromPhoto = { photo++ }) {
                    Button(onClick = {}, modifier = Modifier.weight(1f).testTag(PRIMARY)) { Text("Add") }
                }
            }
        }
        compose.onNodeWithText(ADD_DETAILS).assertIsDisplayed()
        compose.onNodeWithText(AI_DRAFT, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription(AiCopy.ACTION).assertIsDisplayed()
        compose.onNodeWithTag(Tags.BROWSE_CREATE_DETAILS).performClick()
        compose.onNodeWithTag(Tags.BROWSE_CREATE_PHOTO).performClick()
        assertEquals(1, details)
        assertEquals(1, photo)
    }

    /** A server without AI drafts gets **Add details** and nothing that says AI. */
    @Test
    fun withoutAiDraftsOnlyAddDetailsIsOffered() {
        compose.setContent {
            TaldroTheme { CreateMoreRow(aiDrafts = false, onDetails = {}, onDraftFromPhoto = {}) { Text("Add") } }
        }
        compose.onNodeWithTag(Tags.BROWSE_CREATE_DETAILS).assertIsDisplayed()
        compose.onAllNodesWithTag(Tags.BROWSE_CREATE_PHOTO).assertCountEquals(0)
    }

    /**
     * The two share the primary's line, LAST on it, rather than adding a line of their own: one more line in the
     * create panel pushed **Add** off the bottom of the capped `ThumbBar` at Pixel 6 height. Mutation: emit
     * `primary()` after the `Row` (a line of its own) -> the tops differ; put it first -> it is left of Add details.
     */
    @Test
    fun theyShareThePrimarysLineAndThePrimaryIsLast() {
        compose.setContent {
            TaldroTheme {
                Column(Modifier.width(411.dp)) {
                    CreateMoreRow(aiDrafts = true, onDetails = {}, onDraftFromPhoto = {}) {
                        Button(onClick = {}, modifier = Modifier.weight(1f).height(56.dp).testTag(PRIMARY)) {
                            Text("Add")
                        }
                    }
                }
            }
        }
        val details = compose.onNodeWithTag(Tags.BROWSE_CREATE_DETAILS).getBoundsInRoot()
        val draft = compose.onNodeWithTag(Tags.BROWSE_CREATE_PHOTO).getBoundsInRoot()
        val primary = compose.onNodeWithTag(PRIMARY).assertIsDisplayed().getBoundsInRoot()
        val centres = ((details.top + details.bottom) / 2 - (primary.top + primary.bottom) / 2).value
        assertTrue("one line: centres $centres dp apart", kotlin.math.abs(centres) < 1f)
        assertTrue("primary last", primary.left >= draft.right && draft.left >= details.right)
        assertTrue("Add keeps room for its word", primary.right - primary.left >= 96.dp)
    }

    private companion object {
        const val PRIMARY = "test.primary"
    }
}
