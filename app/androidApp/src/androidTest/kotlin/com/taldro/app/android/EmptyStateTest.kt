package com.taldro.app.android

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.ui.components.EmptyState
import com.taldro.app.ui.components.EmptyStateAction
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The empty state says what is missing in words, and its one action is a tagged, working target (spec 9.3). */
@RunWith(AndroidJUnit4::class)
class EmptyStateTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun titleBodyAndActionAreRenderedAndTheActionFires() {
        var clicks = 0
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                EmptyState(
                    title = "Nothing is in here yet",
                    body = "Put something in, or scan a tag.",
                    action = EmptyStateAction("Put something in", "empty.test.action") { clicks++ },
                    modifier = Modifier.testTag("empty.test.root"),
                )
            }
        }
        compose.onNodeWithTag("empty.test.root").assertIsDisplayed()
        compose.onNodeWithText("Nothing is in here yet").assertIsDisplayed()
        compose.onNodeWithText("Put something in, or scan a tag.").assertIsDisplayed()
        compose.onNodeWithTag("empty.test.action").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(1, clicks)
    }

    @Test
    fun withoutAnActionThereIsNoActionNode() {
        compose.setContent { TaldroTheme(darkTheme = false) { EmptyState(title = "Trash is empty") } }
        compose.onNodeWithText("Trash is empty").assertIsDisplayed()
        val tagged = compose.onAllNodes(tagStartingWith("empty.")).fetchSemanticsNodes()
        assertEquals(0, tagged.size)
    }

    private fun tagStartingWith(prefix: String): SemanticsMatcher =
        SemanticsMatcher("testTag starts with $prefix") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true
        }
}
