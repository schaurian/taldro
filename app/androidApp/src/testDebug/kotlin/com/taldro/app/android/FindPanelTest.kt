package com.taldro.app.android

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.taldro.app.ai.AiCopy
import com.taldro.app.plan.PlanCopy
import com.taldro.app.ui.Tags
import com.taldro.app.ui.nav.LocalOpenPlan
import com.taldro.app.ui.screens.FindActions
import com.taldro.app.ui.screens.FindPanel
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.FindUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The find surface on a real composition, from fixed state: no view model, no server, no provider.
 *
 * The same five things `ui/web/src/ai/FindByPhoto.test.tsx` asserts -- the named sure heading with the others
 * behind **Not it?**, the unsure list in the API's order, the named empty panel, **Create it from this photo**
 * in all three states and for a writer only, and a plan refusal as the plan's own banner where the action is.
 */
@RunWith(RobolectricTestRunner::class)
class FindPanelTest {
    @get:Rule
    val compose = createComposeRule()

    private var created = 0
    private var again = 0
    private var opened = 0

    /**
     * `setContent` may be called ONCE per composition, so the surface is composed over a state holder and a
     * second `show` in the same test swaps the answer underneath it -- which is also what the app does when a
     * find comes back.
     */
    private var current by mutableStateOf<FindUiState?>(null)
    private var composed = false

    private val actions =
        FindActions(createFromPhoto = { created += 1 }, tryAnother = { again += 1 })

    private fun show(state: FindUiState) {
        current = state
        if (!composed) {
            composed = true
            compose.setContent {
                CompositionLocalProvider(LocalOpenPlan provides { opened += 1 }) {
                    TaldroTheme(darkTheme = false) {
                        current?.let {
                            FindPanel(
                                state = it,
                                actions = actions,
                                imageSource = FindSamples.NO_CAMERA,
                                codeScanner = null,
                                onDirtyChanged = {},
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    /**
     * `sure`: the surface NAMES one thing and keeps the rest out of the way. The others are not merely hidden
     * -- they are not composed at all, so they are not read out, not reachable and not findable by a test
     * that looks for a name, which is the whole content of "one answer, and the rest behind **Not it?**".
     *
     * Mutation (SURE): compose `answer.others` unconditionally, without the `if (showOthers)` -> the
     * `assertDoesNotExist` on the second row fails. Nothing else keeps them off the screen: the state object
     * already holds them, and every other assertion here passes with them drawn.
     */
    @Test
    fun a_sure_answer_names_one_and_keeps_the_rest_behind_not_it() {
        show(FindSamples.sure())

        compose.onNodeWithTag(Tags.FIND_TITLE).performScrollTo().assertTextEquals(AiCopy.FIND_TITLE)
        compose.onNodeWithTag(Tags.FIND_HEADING).performScrollTo().assertTextEquals(AiCopy.findSure("Bohrmaschine"))
        compose.onNodeWithTag(Tags.findRow(0)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(Tags.findRow(1)).assertDoesNotExist()
        compose.onNodeWithText("Akkuschrauber").assertDoesNotExist()

        compose.onNodeWithTag(Tags.FIND_NOT_IT).performScrollTo().performClick()
        compose.waitForIdle()

        compose.onNodeWithTag(Tags.findRow(1)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Akkuschrauber").assertExists()
    }

    /**
     * Not sure: a comparison and never a claim. Every candidate is drawn, in the API's own order, under a
     * heading that says so -- and `score` is nowhere on the screen.
     */
    @Test
    fun an_unsure_answer_lists_them_all_in_the_api_s_order() {
        show(FindSamples.maybe())

        compose.onNodeWithTag(Tags.FIND_HEADING).performScrollTo().assertTextEquals(AiCopy.FIND_MAYBE)
        compose.onNodeWithTag(Tags.FIND_LIST).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(Tags.findRow(0)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(Tags.findRow(1)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(Tags.FIND_NOT_IT).assertDoesNotExist()
        // The score ranks inside one answer and means nothing between two, so it is drawn nowhere.
        compose.onNodeWithText("0.41", substring = true).assertDoesNotExist()
        compose.onNodeWithText("41%", substring = true).assertDoesNotExist()
    }

    /** `matched: words`: no embeddings on this server, so the answer says it is a guess. */
    @Test
    fun the_word_path_says_it_is_a_guess() {
        show(FindSamples.maybe(words = true))

        compose.onNodeWithTag(Tags.FIND_WORDS_NOTE).performScrollTo().assertTextEquals(AiCopy.FIND_WORDS_NOTE)
    }

    /** Nothing near: the panel NAMES what it looked for, so a bad photograph and a missing item differ. */
    @Test
    fun nothing_near_names_the_thing_it_looked_for() {
        show(FindSamples.none())

        compose.onNodeWithTag(Tags.FIND_NONE).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(AiCopy.FIND_NONE_TITLE).assertExists()
        compose.onNodeWithText(AiCopy.findNoneBody("Espressomaschine")).assertExists()
    }

    /**
     * **Create it from this photo** is in all THREE states, because with this model an item the inventory does
     * not hold still scores near the nearest thing it does -- so "could be one of these" is often the honest
     * way of saying "none of these" (plan, decided question 4).
     * Mutation: compose it only in the `None` arm -> the first two presses find no node and this fails.
     */
    @Test
    fun the_way_forward_is_offered_in_every_state() {
        listOf(FindSamples.sure(), FindSamples.maybe(), FindSamples.none()).forEach { state ->
            created = 0
            show(state)
            compose.onNodeWithTag(Tags.FIND_CREATE).performScrollTo().assertTextEquals(AiCopy.FIND_CREATE)
            compose.onNodeWithTag(Tags.FIND_CREATE).performClick()
            compose.waitForIdle()
            assertEquals(1, created)
            compose.onNodeWithTag(Tags.FIND_AGAIN).performScrollTo().assertTextEquals(AiCopy.FIND_AGAIN)
        }
    }

    /**
     * …and for a WRITER only. A control that is not offered is a 403 that cannot happen, which is the rule
     * every other create on this client already follows.
     * Mutation: compose the button without the `state.canWrite` guard -> this fails.
     */
    @Test
    fun a_viewer_is_offered_no_create() {
        show(FindSamples.sure(canWrite = false))

        compose.onNodeWithTag(Tags.FIND_CREATE).assertDoesNotExist()
        compose.onNodeWithTag(Tags.FIND_AGAIN).performScrollTo().assertIsDisplayed()
    }

    /**
     * **A plan refusal is the plan's own banner where the action is** (#186): the plan's sentence, the wire
     * code, **See your plan**, and no Retry -- the same request would be refused again. Everything else,
     * the `501` window included, is one line with its code beside it.
     * Mutation (PLAN): render `state.refusal` through the notice `Text` instead of `ErrorBanner` -> the
     * banner's code node is gone and this fails. Nothing else composes a node tagged `find.refusalCode`.
     */
    @Test
    fun a_plan_refusal_is_the_plan_s_own_banner_and_everything_else_is_one_line() {
        show(FindSamples.refused())

        compose.onNodeWithTag(Tags.FIND_REFUSAL).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(Tags.FIND_REFUSAL_CODE).performScrollTo().assertTextEquals("forbidden")
        compose.onNodeWithText(PlanCopy.AI_NOT_INCLUDED).assertExists()
        compose.onNodeWithTag(Tags.FIND_NOTICE).assertDoesNotExist()
        compose.onNodeWithTag(Tags.planLinkOf(Tags.FIND_REFUSAL)).performScrollTo().performClick()
        assertEquals(1, opened)

        show(FindSamples.failed())

        compose.onNodeWithTag(Tags.FIND_NOTICE).performScrollTo().assertTextEquals(AiCopy.FIND_FAILED)
        compose.onNodeWithTag(Tags.FIND_NOTICE_CODE).performScrollTo().assertTextEquals("bad_gateway")
        compose.onNodeWithTag(Tags.FIND_REFUSAL).assertDoesNotExist()
    }

    /**
     * The way forward belongs to an ANSWER; a failure gets the way BACK. There is nothing to create from a
     * find that did not come back, so the button is not there at all -- not there and greyed, which would say
     * "you may, just not yet". **Try another photo** is what clears the line, exactly as on the web.
     * Mutation: compose the create/again row unconditionally with `enabled = state.answer != null` -> the
     * first two assertions fail.
     */
    @Test
    fun a_failure_offers_the_way_back_and_no_create() {
        show(FindSamples.failed())
        compose.onNodeWithTag(Tags.FIND_CREATE).assertDoesNotExist()
        compose.onNodeWithTag(Tags.FIND_AGAIN).performScrollTo().assertTextEquals(AiCopy.FIND_AGAIN)

        show(FindSamples.working())
        compose.onNodeWithTag(Tags.FIND_CREATE).assertDoesNotExist()
        compose.onNodeWithTag(Tags.FIND_AGAIN).assertDoesNotExist()
    }

    /**
     * The photograph stays on screen whatever came back, and the control that spends carries the option's own
     * name -- one gesture, one word (owner rule, 2026-09-22) -- turning into the progress while it is in
     * flight, disabled so a second press cannot be a second paid call.
     */
    @Test
    fun the_photo_stays_and_the_action_says_what_it_is_doing() {
        show(FindSamples.working())

        compose.onNodeWithTag(Tags.FIND_PREVIEW).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(Tags.FIND_ACTION).performScrollTo().assertTextEquals(AiCopy.FIND_WORKING)

        show(FindSamples.sure())

        compose.onNodeWithTag(Tags.FIND_PREVIEW).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(Tags.FIND_ACTION).performScrollTo().assertTextEquals(AiCopy.FIND_OPTION)
        compose.onNodeWithTag(Tags.FIND_COUNTER).performScrollTo().assertTextEquals(AiCopy.aiActionsLeft(3))
    }

    /** A spent allowance: the next find could only be refused, so the action is not offered as live. */
    @Test
    fun a_spent_allowance_takes_the_action_away() {
        show(FindSamples.sure(remaining = 0))

        compose.onNodeWithTag(Tags.FIND_ACTION).performScrollTo().assertIsNotEnabled()
    }

    /**
     * Review #5: **AI photo** says who does the AI, under the action.
     * Mutation: drop `disclosure =` from `FindPanel`'s tags -> the line wears `draft.disclosure` and this fails.
     */
    @Test
    fun the_ai_photo_says_who_does_the_ai() {
        show(FindSamples.sure())

        compose
            .onNodeWithTag(Tags.FIND_DISCLOSURE, useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithText(AiCopy.disclosure(generic = false), useUnmergedTree = true).assertExists()
    }
}
