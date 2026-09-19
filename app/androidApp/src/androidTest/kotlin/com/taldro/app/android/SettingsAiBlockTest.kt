package com.taldro.app.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.SettingsAiBlock
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.SettingsUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Settings block: the switch, the counter, the paragraph, and the tap that reaches the view model. */
@RunWith(AndroidJUnit4::class)
class SettingsAiBlockTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(
        state: SettingsUiState,
        dark: Boolean = false,
        onAutoDraft: (Boolean) -> Unit = {},
    ) {
        compose.setContent { TaldroTheme(darkTheme = dark) { SettingsAiBlock(state, onAutoDraft) } }
    }

    private fun withAi(generic: Boolean = false) =
        SettingsUiState(aiDrafts = true, aiGeneric = generic, autoDraft = true, tasteRemaining = 12)

    @Test
    fun theBlockSaysTheSpecSWordsAndNamesAnthropic() {
        show(withAi())
        compose.onNodeWithText("Draft items from photos automatically").assertIsDisplayed()
        compose.onNodeWithTag(Tags.SETTINGS_AI_AUTODRAFT).assertIsOn()
        compose.onNodeWithText("12 free AI actions left").assertIsDisplayed()
        compose
            .onNodeWithText(
                "Photos and questions are sent to the configured AI provider to draft items and answer " +
                    "questions. Nothing is stored there. Provider: Anthropic.",
            ).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SETTINGS_AI_GENERIC).assertDoesNotExist()
    }

    /**
     * A generic provider is named as one, in both places: the label beside the result and the paragraph that
     * says where the photograph goes. "Provider: Anthropic" on somebody's own endpoint would be false.
     * Mutation: render `AiCopy.privacy(false)` -> the paragraph assertion fails.
     */
    @Test
    fun aGenericProviderIsNamedAsOne() {
        show(withAi(generic = true))
        compose.onNodeWithTag(Tags.SETTINGS_AI_GENERIC).assertIsDisplayed()
        compose.onNodeWithText("generic model").assertIsDisplayed()
        compose
            .onNodeWithText(
                "Photos and questions are sent to the configured AI provider to draft items and answer " +
                    "questions. Nothing is stored there. Provider: your own endpoint.",
            ).assertIsDisplayed()
    }

    /** `taste_remaining: null` renders no line at all, and certainly not a zero. */
    @Test
    fun anUnlimitedAccountSeesNoCounter() {
        show(withAi().copy(tasteRemaining = null))
        compose.onNodeWithTag(Tags.SETTINGS_AI_COUNTER).assertDoesNotExist()
        compose.onNodeWithTag(Tags.SETTINGS_AI_AUTODRAFT).assertIsDisplayed()
    }

    /** The switch off is the switch off, and the tap carries the new position outward. */
    @Test
    fun theSwitchReportsItsTap() {
        var taken: Boolean? = null
        show(withAi().copy(autoDraft = false), onAutoDraft = { taken = it })
        compose.onNodeWithTag(Tags.SETTINGS_AI_AUTODRAFT).assertIsOff()
        compose.onNodeWithTag(Tags.SETTINGS_AI_AUTODRAFT).performClick()
        compose.waitForIdle()
        assertEquals(true, taken)
    }

    @Test
    fun theBlockReadsTheSameInTheDark() {
        show(withAi(generic = true), dark = true)
        compose.onNodeWithTag(Tags.SETTINGS_AI_AUTODRAFT).assertIsOn()
        compose.onNodeWithTag(Tags.SETTINGS_AI_PRIVACY).assertIsDisplayed()
    }
}
