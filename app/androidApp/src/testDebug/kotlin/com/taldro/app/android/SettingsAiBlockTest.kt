package com.taldro.app.android

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.taldro.app.ai.AiCopy
import com.taldro.app.api.generated.models.AiAccess
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.SettingsAiBlock
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.SettingsUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The Settings block: the switch, the counter, the paragraph, and the tap that reaches the view model. */
@RunWith(RobolectricTestRunner::class)
class SettingsAiBlockTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(
        state: SettingsUiState,
        dark: Boolean = false,
        onAutoDraft: (Boolean) -> Unit = {},
        onSpeak: (Boolean) -> Unit = {},
    ) {
        // The Column is not decoration. `setContent`'s root STACKS its children, and this block has two switch
        // rows since slice 2: without a column the second row is drawn over the first, and a tap aimed at the
        // draft switch lands on "Speak answers" -- which is exactly how this read `expected:<true> but
        // was:<null>` the first time it ran. On the real screen `SettingsGroup` is that column.
        compose.setContent {
            TaldroTheme(darkTheme = dark) {
                Column(Modifier.fillMaxWidth()) { SettingsAiBlock(state, onAutoDraft, onSpeak) }
            }
        }
    }

    private fun withAi(generic: Boolean = false) =
        SettingsUiState(
            aiDrafts = true,
            aiGeneric = generic,
            autoDraft = true,
            myAi = MyAi(access = AiAccess.TASTE, tasteRemaining = 12),
        )

    @Test
    fun theBlockSaysTheSpecSWordsAndNamesAnthropic() {
        show(withAi())
        compose.onNodeWithText(AiCopy.SWITCH).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SETTINGS_AI_AUTODRAFT).assertIsOn()
        compose.onNodeWithText("12 free AI actions left").assertIsDisplayed()
        compose
            .onNodeWithText(
                "Photos, receipts and questions are sent to Anthropic to draft items, read receipts and answer " +
                    "questions. Anthropic deletes them within 30 days and does not train on them. Provider: Anthropic.",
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
                "Photos, receipts and questions are sent to your own AI endpoint to draft items, read receipts and " +
                    "answer questions. What it keeps depends on that endpoint. Provider: your own endpoint.",
            ).assertIsDisplayed()
    }

    /** `taste_remaining: null` renders no line at all, and certainly not a zero. */
    @Test
    fun anUnlimitedAccountSeesNoCounter() {
        show(withAi().copy(myAi = null))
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

    /**
     * "Speak answers" is the second row of this block, off until it is turned on, and its tap carries the new
     * position outward exactly as the draft switch's does. It is NOT gated on any capability: the phone speaks,
     * not the server.
     * Mutation: remove the `SwitchRow(VoiceCopy.SPEAK_SWITCH, ...)` -> `onNodeWithTag` finds nothing and the
     * first assertion fails. Not run on the emulator (see the PR body): the row is one line with no branch.
     */
    @Test
    fun theSpeakSwitchIsOffAndReportsItsTap() {
        var taken: Boolean? = null
        show(withAi(), onSpeak = { taken = it })
        compose.onNodeWithText("Speak answers").assertIsDisplayed()
        compose.onNodeWithTag(Tags.SETTINGS_AI_SPEAK).assertIsOff()
        compose.onNodeWithTag(Tags.SETTINGS_AI_SPEAK).performClick()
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
