package com.taldro.app.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.taldro.app.ai.AiCopy
import com.taldro.app.api.generated.models.AiAccess
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.DraftForm
import com.taldro.app.ui.screens.DraftFormActions
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.DraftProperty
import com.taldro.app.vm.DraftStage
import com.taldro.app.vm.DraftUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The drafted chip on a device: the mark and its undo as ONE control, named after the field it would undo.
 *
 * The form is driven through the real `DraftFormActions`, wired to a state holder that does exactly what
 * `DraftViewModel` does, so what is under test is the SCREEN's wiring rather than a lambda this file wrote for
 * itself. The gesture's own rule -- the value and the mark go together -- is
 * `DraftViewModelTest::dismissing_a_drafted_chip_clears_the_field_it_filled`, which is where MD3's two
 * mutations land; this is the proof that the chip's dismiss reaches it.
 */
@RunWith(RobolectricTestRunner::class)
class DraftChipTest {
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
            canDraft = true,
            myAi = MyAi(access = AiAccess.TASTE, tasteRemaining = 3),
        )

    /** The value in the box, read off the field itself rather than off its label row. */
    private fun valueOf(tag: String): String =
        compose
            .onNodeWithTag(tag)
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.EditableText)
            ?.text
            .orEmpty()

    private fun show(initial: DraftUiState = drafted()) {
        compose.setContent {
            // `remember`, because without it every recomposition would restore the initial state and the
            // dismiss under test would appear to do nothing.
            var state by remember { mutableStateOf(initial) }
            TaldroTheme {
                DraftForm(
                    state = state,
                    actions =
                        DraftFormActions(
                            // `DraftViewModel.setName` / `clearDraftedName`, verbatim.
                            setName = { state = state.copy(name = it, nameDrafted = false) },
                            setDescription = { state = state.copy(description = it, descriptionDrafted = false) },
                            clearDraftedName = { state = state.copy(name = "", nameDrafted = false) },
                            clearDraftedDescription = {
                                state = state.copy(description = "", descriptionDrafted = false)
                            },
                        ),
                )
            }
        }
    }

    /**
     * **MUST-RUN mutation MD3 (the screen's half).** The dismiss reaches the gesture that empties the field.
     * Mutation: `onClearDrafted = null` on the name's `MarkedField` -> the chip falls back to the plain word,
     * `onNodeWithContentDescription(...)` finds nothing and the click fails before any assertion.
     */
    @Test
    fun dismissing_a_drafted_chip_clears_the_field_it_filled() {
        show()
        assertEquals("Cordless drill", valueOf(Tags.DRAFT_NAME))

        compose.onNodeWithContentDescription(AiCopy.draftedClear("Name")).performScrollTo().performClick()

        assertEquals("", valueOf(Tags.DRAFT_NAME))
        compose.onNodeWithContentDescription(AiCopy.draftedClear("Name")).assertDoesNotExist()
        compose.onNodeWithTag(Tags.DRAFT_MARK_NAME).assertDoesNotExist()
        // One field at a time: a dismiss is about the field it is in, exactly as an edit is.
        assertEquals("Blue 18 V drill", valueOf(Tags.DRAFT_DESCRIPTION))
        compose.onNodeWithTag(Tags.DRAFT_MARK_DESCRIPTION).assertExists()
    }

    /**
     * **MUST-RUN mutation.** A drafted field shows the chip AND its dismiss, and the dismiss is named after the
     * field: two chips whose dismisses both read "Clear" are a list a screen reader cannot choose from.
     * Mutation: `AiCopy.draftedClear(field) = "Clear"` -> both lookups match the same two nodes and
     * `onNodeWithContentDescription` fails on an ambiguous match.
     */
    @Test
    fun a_drafted_field_shows_the_chip_and_a_dismiss_that_names_it() {
        show()
        compose.onNodeWithTag(Tags.DRAFT_MARK_NAME).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(Tags.DRAFT_MARK_DESCRIPTION).performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Clear the drafted Name").assertExists()
        compose.onNodeWithContentDescription("Clear the drafted Description").assertExists()
    }

    /** A field nobody drafted carries neither the chip nor a dismiss: the mark means "you did not type this". */
    @Test
    fun an_untouched_field_has_nothing_to_dismiss() {
        show(drafted().copy(nameDrafted = false))
        compose.onNodeWithTag(Tags.DRAFT_MARK_NAME).assertDoesNotExist()
        compose.onNodeWithContentDescription(AiCopy.draftedClear("Name")).assertDoesNotExist()
    }

    /**
     * A property row keeps the PLAIN word. It already carries its own **Remove** for the whole row, and a
     * second dismiss inside it would be the two-controls-for-one-thought the chip exists to end -- on the one
     * row in this app that has been taken from its words by an unbounded control before (#326).
     */
    @Test
    fun a_property_row_keeps_the_plain_mark_and_its_own_remove() {
        show()
        compose.onNodeWithTag(Tags.draftPropMark(0)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription(AiCopy.draftedClear("brand")).assertDoesNotExist()
        compose.onNodeWithTag(Tags.draftPropRemove(0)).assertExists()
    }

    /**
     * The form is read in named sections, in the web's order: Photo, then What it is, then Details. Android's
     * form has no quantity and no number control, so the web's third section, **Where and how many**, has
     * nothing to head and is not composed (`AiCopy.SECTION_WHERE`, parity row C1).
     * Mutation: move `SectionHeading(AiCopy.SECTION_DETAILS)` above the name field -> the ordering assertion
     * fails on the Y coordinates.
     */
    @Test
    fun the_form_is_read_in_named_sections_in_the_web_s_order() {
        show()
        val tops =
            listOf(AiCopy.SECTION_PHOTO, AiCopy.SECTION_WHAT, AiCopy.SECTION_DETAILS).map { title ->
                compose
                    .onNodeWithText(title)
                    .fetchSemanticsNode()
                    .positionInRoot.y
            }
        assertEquals(tops.sorted(), tops)
        compose.onNodeWithText(AiCopy.SECTION_WHERE).assertDoesNotExist()
    }
}
