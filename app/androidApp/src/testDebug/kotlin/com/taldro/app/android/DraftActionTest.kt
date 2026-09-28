package com.taldro.app.android

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.taldro.app.ai.AiCopy
import com.taldro.app.ai.AiCounter
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.DraftAiBlock
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The draft screen's AI block, from fixed state -- no view model, no server, no provider.
 *
 * The same rules the web's `AiAction.test.tsx` asserts, so the two screens cannot drift: one filled action, the
 * counter and the model note as ONE line beneath it joined by ` · `, and no action offered when the next one
 * could only be refused.
 */
@RunWith(RobolectricTestRunner::class)
class DraftActionTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(
        counter: AiCounter,
        generic: Boolean = false,
        drafting: Boolean = false,
        onDraftNow: () -> Unit = {},
    ) {
        compose.setContent {
            TaldroTheme { DraftAiBlock(counter, generic, drafting, onDraftNow) }
        }
    }

    /**
     * Every word under a tag, in composition order, concatenated. The notes are three sibling spans rather than
     * one joined string, so that `draft.counter` and `draft.generic` stay their own nodes for the flows and the
     * tests that already read them -- and this is what proves the three still read as one line.
     */
    private fun textUnder(tag: String): String {
        fun collect(node: SemanticsNode): List<String> =
            node.config
                .getOrNull(SemanticsProperties.Text)
                .orEmpty()
                .map { it.text } +
                node.children.flatMap { collect(it) }
        return collect(compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()).joinToString("")
    }

    /**
     * The shape of the block: the action first, filled and at the primary target, and everything it has to say
     * underneath it as one quiet line. Before this the two notes came FIRST and the action came last.
     * Mutation: drop the `NOTE_SEPARATOR` span -> the joined line reads
     * `12 free AI actions leftgeneric model` and `assertEquals` fails.
     */
    @Test
    fun the_action_is_one_control_with_its_notes_underneath() {
        show(AiCounter("12 free AI actions left", exhausted = false), generic = true)

        compose.onNodeWithTag(Tags.DRAFT_ACTION).assertIsDisplayed().assertTextEquals(AiCopy.ACTION)
        compose.onNodeWithTag(Tags.DRAFT_ACTION).assertIsEnabled().assertHeightIsAtLeast(56.dp)
        assertEquals("12 free AI actions left · generic model", textUnder(Tags.DRAFT_ACTION_NOTES))
        // Both spans are still their own nodes: flow 22 and `DraftFormTest` read them by these tags.
        compose.onNodeWithTag(Tags.DRAFT_COUNTER, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(Tags.DRAFT_GENERIC, useUnmergedTree = true).assertIsDisplayed()
    }

    /** A server pointed at Anthropic says nothing about the model, so the line is the counter alone. */
    @Test
    fun the_note_is_the_counter_alone_on_a_server_with_no_note_to_make() {
        show(AiCounter("1 free AI action left", exhausted = false), generic = false)
        assertEquals("1 free AI action left", textUnder(Tags.DRAFT_ACTION_NOTES))
    }

    /**
     * **MUST-RUN mutation MD2 (mirrored).** No action where the next one could only be refused: at zero the
     * request could only come back a 403, and offering it anyway is a button whose whole job is to fail.
     * Mutation: drop `!counter.exhausted` from the button's `enabled` -> `assertIsNotEnabled` fails.
     *
     * `DraftUiState.canDraftNow` keeps the whole block off the real screen at zero and is the first gate; this
     * is the second, and it is here because the web's `AiAction` carries the same one -- a future caller that
     * composes this block from a different condition cannot lose it.
     */
    @Test
    fun a_spent_allowance_offers_no_action() {
        show(AiCounter("No AI actions left", exhausted = true), generic = false)
        compose.onNodeWithTag(Tags.DRAFT_ACTION).assertIsNotEnabled()
        assertEquals("No AI actions left", textUnder(Tags.DRAFT_ACTION_NOTES))
    }

    /**
     * **MUST-RUN mutation.** The action reaches the draft call. It is the only way in when the switch is off,
     * and the only retry after a failure; wired to nothing it is a control that spends an evening rather than
     * an AI action.
     * Mutation: `onClick = {}` on the button -> `assertEquals(1, taps)` reads 0.
     */
    @Test
    fun the_action_reaches_the_draft_call() {
        var taps = 0
        show(AiCounter(null, exhausted = false), onDraftNow = { taps += 1 })
        compose.onNodeWithTag(Tags.DRAFT_ACTION).performClick()
        assertEquals(1, taps)
    }

    /**
     * While the call is in flight the LABEL is the progress, and the control cannot be pressed again. The
     * sentence is on the button rather than above it, so it is announced with the control it belongs to and
     * the button keeps its own role.
     * Mutation: keep `AiCopy.ACTION` while drafting -> `assertTextEquals(AiCopy.PROGRESS)` fails.
     */
    @Test
    fun while_it_runs_the_label_is_the_progress() {
        show(AiCounter("2 free AI actions left", exhausted = false), drafting = true)
        compose.onNodeWithTag(Tags.DRAFT_ACTION).assertTextEquals(AiCopy.PROGRESS).assertIsNotEnabled()
    }

    /** No counter at all is the unlimited case, and the opposite of none left: the line is simply absent. */
    @Test
    fun an_uncounted_plan_gets_no_line_and_keeps_its_action() {
        show(AiCounter(null, exhausted = false), generic = false)
        compose.onNodeWithTag(Tags.DRAFT_ACTION_NOTES).assertDoesNotExist()
        compose.onNodeWithTag(Tags.DRAFT_ACTION).assertIsEnabled()
    }
}
