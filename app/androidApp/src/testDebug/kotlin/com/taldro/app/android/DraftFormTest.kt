package com.taldro.app.android

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.taldro.app.ai.AiCopy
import com.taldro.app.api.generated.models.AiAccess
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.ADD_PHOTO_AI
import com.taldro.app.ui.screens.DraftForm
import com.taldro.app.ui.screens.DraftFormActions
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.DraftProperty
import com.taldro.app.vm.DraftStage
import com.taldro.app.vm.DraftUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The draft form on a device: the mark, its second form for a screen reader, the progress sentence, what a
 * failure leaves behind, and that the dark theme is the same screen rather than a second one.
 */
@RunWith(RobolectricTestRunner::class)
class DraftFormTest {
    @get:Rule
    val compose = createComposeRule()

    private fun drafted() =
        DraftUiState(
            parentId = null,
            stage = DraftStage.Editing,
            photo = ByteArray(8),
            name = "Cordless drill",
            nameDrafted = true,
            description = "Blue 18 V drill",
            descriptionDrafted = true,
            properties = listOf(DraftProperty("brand", "Bosch", drafted = true), DraftProperty("note", "mine")),
            suggestedTags = listOf("tool"),
            canDraft = true,
            myAi = MyAi(access = AiAccess.TASTE, tasteRemaining = 3),
        )

    private fun show(
        state: DraftUiState,
        dark: Boolean = false,
    ) {
        compose.setContent { TaldroTheme(darkTheme = dark) { DraftForm(state, DraftFormActions()) } }
    }

    private fun stateDescriptionOf(tag: String): String? =
        compose
            .onNodeWithTag(tag)
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.StateDescription)

    /**
     * The mark is a word beside the field AND a `stateDescription` on it. The chip is a sibling node, so a
     * screen reader moving through the form by field would never reach it; without the second form the one
     * signal on this screen is invisible to the people most likely to be checking what a machine wrote.
     * Mutation: drop `draftedField` from the name field -> `assertEquals("drafted", ...)` reads null.
     */
    @Test
    fun aDraftedFieldSaysSoInWordsAndInSemantics() {
        show(drafted())
        compose.onNodeWithTag(Tags.DRAFT_MARK_NAME).assertIsDisplayed()
        // `onAll…`, because the word is on every marked field and `onNodeWithText` refuses two matches:
        // three of them is the point of this state, not an accident of it.
        compose.onAllNodesWithText(AiCopy.MARK, useUnmergedTree = true).onFirst().assertIsDisplayed()
        assertEquals("drafted", stateDescriptionOf(Tags.DRAFT_NAME))
        assertEquals("drafted", stateDescriptionOf(Tags.DRAFT_DESCRIPTION))
        // `performScrollTo`: the section headings the New item pass added push the property rows
        // further down a 914 dp Pixel 6 than they used to be, and this assertion is about the mark, not the
        // scroll position.
        compose.onNodeWithTag(Tags.draftPropMark(0)).performScrollTo().assertIsDisplayed()
    }

    /**
     * And a field nobody drafted carries neither form of it: the mark means "you did not type this", so on a
     * field somebody did type it would be a lie.
     * Mutation: mark every field -> `assertDoesNotExist` fails.
     */
    @Test
    fun anUntouchedFieldCarriesNoMark() {
        show(drafted().copy(nameDrafted = false))
        compose.onNodeWithTag(Tags.DRAFT_MARK_NAME).assertDoesNotExist()
        compose.onNodeWithTag(Tags.draftPropMark(1)).assertDoesNotExist()
        assertNull(stateDescriptionOf(Tags.DRAFT_NAME))
    }

    /**
     * The progress line is the exact sentence, and it is announced rather than merely drawn. Since the New
     * item pass it is the ACTION's own label rather than a second line above it (`DraftAiBlock`, mirroring
     * `ui/web/src/ai/AiAction.tsx`), so it is read here off `draft.action`; the polite live region moved onto
     * the button with it.
     */
    @Test
    fun theProgressLineIsTheSpecSSentence() {
        show(drafted().copy(drafting = true))
        compose.onNodeWithTag(Tags.DRAFT_ACTION).assertIsDisplayed()
        compose.onNodeWithText("Drafting from the photo…").assertIsDisplayed()
    }

    /**
     * A failure leaves the photograph, the line, the API's own code, and the action to try again. Losing the
     * picture would make a provider outage cost a second trip to the thing.
     * Mutation: compose the preview only when `name` is filled -> `DRAFT_PREVIEW` is not displayed.
     */
    @Test
    fun aFailureKeepsThePhotographAndOffersTheActionAgain() {
        show(drafted().copy(name = "", nameDrafted = false, notice = AiCopy.FAILED, noticeCode = "bad_gateway"))
        compose.onNodeWithTag(Tags.DRAFT_PREVIEW).assertIsDisplayed()
        compose.onNodeWithText("No draft this time").assertIsDisplayed()
        compose.onNodeWithTag(Tags.DRAFT_NOTICE_CODE).assertIsDisplayed()
        compose.onNodeWithTag(Tags.DRAFT_ACTION).assertIsDisplayed()
    }

    /** The counter sits where the action is, in the singular when there is one left. */
    @Test
    fun theCounterSitsBesideTheAction() {
        show(drafted().copy(myAi = MyAi(access = AiAccess.TASTE, tasteRemaining = 1)))
        compose.onNodeWithTag(Tags.DRAFT_COUNTER).assertIsDisplayed()
        compose.onNodeWithText("1 AI action left").assertIsDisplayed()
    }

    /** Dark is the same screen, not a second one: the marks and the lines are all still there. */
    @Test
    fun theFormReadsTheSameInTheDark() {
        show(drafted().copy(drafting = false, generic = true), dark = true)
        compose.onNodeWithTag(Tags.DRAFT_MARK_NAME).assertIsDisplayed()
        compose.onNodeWithTag(Tags.DRAFT_GENERIC).assertIsDisplayed()
        compose.onNodeWithText("generic model").assertIsDisplayed()
    }

    /**
     * Review #5: after an automatic draft there is no AI action left to draw, but the photograph DID go to the
     * provider without a press, so the line saying who does the AI stays on the screen.
     * Mutation: move the draft screen's `AiDisclosure` back inside the block -> "draft.disclosure" does not exist.
     */
    @Test
    fun afterAnAutomaticDraftTheScreenStillSaysWhoDoesTheAi() {
        show(drafted().copy(autoDraft = true))
        compose.onNodeWithTag(Tags.DRAFT_ACTION).assertDoesNotExist()
        compose.onNodeWithTag(Tags.DRAFT_DISCLOSURE, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
    }

    /**
     * A form opened by **Add details** has no photograph (review r1): it offers **Add a photo** -- in words that
     * say it is for the AI draft where this server drafts -- instead of a **Retake** of nothing, and the
     * description field is right there.
     * Mutation: compose the Retake button whatever `state.photo` is -> the Retake assertion fails.
     */
    @Test
    fun aFormWithoutAPhotoOffersToAddOneForTheDraft() {
        var asked = 0
        compose.setContent {
            TaldroTheme {
                DraftForm(
                    DraftUiState(parentId = null, stage = DraftStage.Editing, name = "Ladder", canDraft = true),
                    DraftFormActions(takePhoto = { asked++ }),
                )
            }
        }
        compose.onNodeWithTag(Tags.DRAFT_ADD_PHOTO).assertIsDisplayed().assertTextEquals(ADD_PHOTO_AI)
        compose.onAllNodesWithTag(Tags.DRAFT_RETAKE).assertCountEquals(0)
        compose.onNodeWithTag(Tags.DRAFT_DESCRIPTION).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(Tags.DRAFT_ADD_PHOTO).performClick()
        assertEquals(1, asked)
    }
}
