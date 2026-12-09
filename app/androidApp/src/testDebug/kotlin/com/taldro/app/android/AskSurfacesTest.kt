package com.taldro.app.android

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.taldro.app.ai.AiCopy
import com.taldro.app.ai.AskTurn
import com.taldro.app.ai.TurnRole
import com.taldro.app.api.generated.models.AskItem
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.AskActions
import com.taldro.app.ui.screens.AskScreen
import com.taldro.app.ui.screens.ThreadsScreen
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.AskUiState
import com.taldro.app.vm.ThreadRow
import com.taldro.app.vm.ThreadsUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The ask surfaces as a person and a screen reader meet them. Every case composes the stateless half from
 * fixed state: no view model, no server, no provider.
 */
@RunWith(RobolectricTestRunner::class)
class AskSurfacesTest {
    @get:Rule
    val compose = createComposeRule()

    private val drill = AskItem(id = "i-1", name = "Cordless drill", path = listOf(PathEntry("p-1", "Cellar")))

    private fun actions(
        onOpenItem: (String) -> Unit = {},
        onSend: () -> Unit = {},
    ) = AskActions(
        onBack = {},
        onTyped = {},
        onSend = onSend,
        onNewConversation = {},
        onThreads = {},
        onOpenItem = onOpenItem,
    )

    private fun show(
        state: AskUiState,
        actions: AskActions = actions(),
    ) {
        compose.setContent { TaldroTheme(darkTheme = false) { AskScreen(state = state, actions = actions) } }
    }

    /**
     * MUST-RUN MUTATION MA3. The chips are `turn.items` and nothing else. The answer here NAMES a uuid in its
     * prose and that uuid is not a chip: an item the API did not cite may be one this person cannot open, and
     * a control whose label is `0199…-7a3f` is unreadable to a reader and unpronounceable to a screen reader.
     * Mutation: make `Conversation` scan the body for uuids and chip them -> the second assertion fails.
     */
    @Test
    fun chips_only_the_items_the_api_cited_and_renders_a_bare_id_as_text() {
        var opened: String? = null
        val uncited = "0199aaaa-bbbb-cccc-dddd-eeeeffff0000"
        show(
            AskUiState(
                canAsk = true,
                turns =
                    listOf(
                        AskTurn("t-1", TurnRole.YOU, "where is the drill?", emptyList()),
                        AskTurn("t-2", TurnRole.TALDRO, "It is in the cellar. See also $uncited.", listOf(drill)),
                    ),
            ),
            actions(onOpenItem = { opened = it }),
        )
        compose.onNodeWithTag(Tags.askItem("i-1")).assertIsDisplayed()
        compose.onNodeWithTag(Tags.askItem(uncited)).assertDoesNotExist()
        compose.onNodeWithText("It is in the cellar. See also $uncited.").assertIsDisplayed()
        compose.onNodeWithTag(Tags.askItem("i-1")).performClick()
        assertEquals("i-1", opened)
    }

    /**
     * The chip group has one accessible name, and it is not a heading anybody sees: `Items this answer is
     * about` is what a screen reader says on entering the group, and a visible heading over two chips would be
     * a line of chrome per answer.
     * Mutation: move `ANSWER_ITEMS_LABEL` into a visible `Text` -> the `assertDoesNotExist` fails.
     */
    @Test
    fun the_chip_group_is_named_for_a_screen_reader_and_not_drawn_as_a_heading() {
        show(
            AskUiState(
                canAsk = true,
                turns = listOf(AskTurn("t-2", TurnRole.TALDRO, "In the cellar.", listOf(drill))),
            ),
        )
        compose.onNodeWithText(AiCopy.ANSWER_ITEMS_LABEL).assertDoesNotExist()
        val node = compose.onNodeWithContentDescription(AiCopy.ANSWER_ITEMS_LABEL).fetchSemanticsNode()
        assertTrue(node.children.isNotEmpty())
    }

    /**
     * An answer is TEXT. Compose renders a `String` as characters, so markup in an answer is markup on the
     * screen and there is nothing to escape -- which stops being true the moment somebody reaches for an
     * `AnnotatedString` parser to make item names bold.
     * Mutation: parse the body as HTML or markdown -> this fails.
     */
    @Test
    fun an_answer_containing_markup_is_rendered_as_those_characters() {
        val body = "It is in <script>alert(1)</script> the cellar."
        show(AskUiState(canAsk = true, turns = listOf(AskTurn("t-2", TurnRole.TALDRO, body, emptyList()))))
        compose.onNodeWithText(body).assertIsDisplayed()
    }

    /**
     * The wait is a turn INSIDE the conversation, not a second region and not a spinner beside the control:
     * the question is on screen with "Looking through this inventory…" under it, and the answer replaces that
     * line in place.
     * Mutation: draw the pending line outside the log -> `ask.pending` is no longer a descendant of `ask.log`.
     */
    @Test
    fun the_wait_is_a_turn_inside_the_conversation() {
        show(AskUiState(canAsk = true, pending = "where is the drill?"))
        compose.onNodeWithTag(Tags.ASK_LOG).assertIsDisplayed()
        compose.onNodeWithTag(Tags.ASK_PENDING).assertIsDisplayed()
        compose.onNodeWithText(AiCopy.ASK_THINKING).assertIsDisplayed()
        compose.onNodeWithText("where is the drill?").assertIsDisplayed()
        compose.onNodeWithTag(Tags.ASK_SEND).assertIsNotEnabled()
        compose.onNodeWithText(AiCopy.ASK_SENDING).assertIsDisplayed()
    }

    /**
     * The conversation is one POLITE live region. Not `Assertive`, which interrupts whatever a screen reader
     * is saying; an answer that took twenty seconds can wait for the end of a sentence.
     * Mutation: use `LiveRegionMode.Assertive` -> this fails.
     */
    @Test
    fun the_conversation_is_a_polite_live_region() {
        show(
            AskUiState(
                canAsk = true,
                turns = listOf(AskTurn("t-2", TurnRole.TALDRO, "In the cellar.", emptyList())),
            ),
        )
        val node = compose.onNodeWithTag(Tags.ASK_LOG).fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, node.config[SemanticsProperties.LiveRegion])
    }

    /**
     * An empty conversation says what can be asked, rather than showing an empty box over a text field.
     * Mutation: compose the log unconditionally -> `ask.empty` does not exist.
     */
    @Test
    fun an_empty_conversation_says_what_it_is_for() {
        show(AskUiState(canAsk = true))
        compose.onNodeWithTag(Tags.ASK_EMPTY).assertIsDisplayed()
        compose.onNodeWithText(AiCopy.ASK_EMPTY).assertIsDisplayed()
        compose.onNodeWithTag(Tags.ASK_LOG).assertDoesNotExist()
    }

    /**
     * Review r1, P3: the empty state repeated the header's "Ask taldro", and the box read "Your question" until it
     * was tapped. The empty state has its own heading, and the example question shows in the empty box.
     * Mutation: put `label = { Text(AiCopy.ASK_LABEL) }` back -> the placeholder is not shown unfocused.
     * Mutation: title the empty state `ASK_HEADING` -> two nodes read "Ask taldro".
     */
    @Test
    fun an_empty_ask_shows_an_example_and_does_not_repeat_its_name() {
        show(AskUiState(canAsk = true))
        compose.onNodeWithText(AiCopy.ASK_EMPTY_TITLE).assertIsDisplayed()
        compose.onNodeWithText(AiCopy.ASK_PLACEHOLDER).assertIsDisplayed()
        assertEquals(1, compose.onAllNodesWithText(AiCopy.ASK_HEADING).fetchSemanticsNodes().size)
    }

    /**
     * A failure is a plain sentence with its code beside it, and NOT an `ErrorBanner`: a banner offers
     * **Retry**, and the retry here is the person's own Ask control with their question still in it.
     * Mutation: render the notice through `ErrorBanner` -> the `ask.notice` tag is gone and this fails.
     */
    @Test
    fun a_failure_is_one_sentence_and_its_code_and_the_question_is_still_there() {
        show(
            AskUiState(
                canAsk = true,
                typed = "where is the drill?",
                notice = AiCopy.ASK_FAILED,
                noticeCode = "bad_gateway",
            ),
        )
        compose.onNodeWithTag(Tags.ASK_NOTICE).assertIsDisplayed()
        compose.onNodeWithText(AiCopy.ASK_FAILED).assertIsDisplayed()
        compose.onNodeWithTag(Tags.ASK_NOTICE_CODE).assertIsDisplayed()
        compose.onNodeWithText("where is the drill?").assertIsDisplayed()
    }

    /**
     * `canAsk` false composes the header and nothing else -- no field, no control, no empty state inviting
     * somebody to ask a server that cannot answer. Reachable by a deep link, and by the capability going false
     * while the screen is open, which is exactly when it matters.
     * Mutation: drop the `if (!state.canAsk) return@Column` guard -> every assertion here fails.
     */
    @Test
    fun a_server_without_asking_composes_nothing_but_the_header() {
        show(AskUiState(canAsk = false))
        compose.onNodeWithTag(Tags.ASK_ROOT).assertIsDisplayed()
        compose.onNodeWithTag(Tags.ASK_FIELD).assertDoesNotExist()
        compose.onNodeWithTag(Tags.ASK_SEND).assertDoesNotExist()
        compose.onNodeWithTag(Tags.ASK_EMPTY).assertDoesNotExist()
        compose.onNodeWithTag(Tags.ASK_THREADS).assertDoesNotExist()
    }

    /**
     * The conversations list: the retention sentence is always there, a row opens its conversation, and
     * **Delete all conversations** is a press-and-hold with its warning BESIDE it. A single tap must not fire
     * it -- `HoldToConfirm` owns that gesture, and this asserts the app's rule from the caller's side.
     * Mutation: use a `Button` for delete-all -> the click fires and `deletedAll` is true.
     */
    @Test
    fun the_conversations_list_says_what_is_kept_and_does_not_delete_on_a_tap() {
        var opened: String? = null
        var deletedAll = false
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                ThreadsScreen(
                    state =
                        ThreadsUiState(
                            loading = false,
                            rows = listOf(ThreadRow("t-1", "Where is the drill?", "Last used 2 days ago")),
                        ),
                    onBack = {},
                    onOpen = { opened = it },
                    onDelete = {},
                    onDeleteAll = { deletedAll = true },
                )
            }
        }
        compose.onNodeWithTag(Tags.THREADS_PRIVACY).assertIsDisplayed()
        compose.onNodeWithText(AiCopy.THREAD_PRIVACY).assertIsDisplayed()
        compose.onNodeWithText("Last used 2 days ago").assertIsDisplayed()
        compose.onNodeWithText(AiCopy.THREADS_DELETE_ALL_BODY).assertIsDisplayed()
        compose.onNodeWithTag(Tags.THREADS_DELETE_ALL).performClick()
        assertTrue(!deletedAll)
        compose.onNodeWithTag(Tags.threadRow("t-1")).performClick()
        assertEquals("t-1", opened)
    }

    /**
     * An empty list is an invitation, not a blank screen; a list that has not arrived is neither.
     * Mutation: draw the empty state whenever `rows.isEmpty()` -> the loading case fails.
     */
    @Test
    fun an_empty_list_and_a_loading_one_are_different_screens() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                ThreadsScreen(ThreadsUiState(loading = true), {}, {}, {}, {})
            }
        }
        compose.onNodeWithTag(Tags.THREADS_EMPTY).assertDoesNotExist()
    }

    /**
     * Review #5: Ask says who answers, beside the send button.
     * Mutation: drop `AiDisclosure` from `QuestionBar` -> "ask.disclosure" does not exist.
     */
    @Test
    fun the_question_bar_says_who_answers() {
        show(AskUiState(canAsk = true))

        compose.onNodeWithTag(Tags.ASK_DISCLOSURE, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(AiCopy.disclosure(generic = false), useUnmergedTree = true).assertIsDisplayed()
    }
}
