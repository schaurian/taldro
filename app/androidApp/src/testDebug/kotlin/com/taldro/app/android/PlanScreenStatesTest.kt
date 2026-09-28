package com.taldro.app.android

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.taldro.app.api.generated.models.ItemsDto
import com.taldro.app.plan.PlanCopy
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.PlanActions
import com.taldro.app.ui.screens.PlanScreen
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.PlanUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.ExperimentalTime

/**
 * Each plan state on the screen (spec, *Testing*: "component tests for each plan-page state"): the words are
 * pinned by `PlanCopyTest`; these pin that the screen draws the right ones, and draws nothing where the web
 * draws nothing. Nodes below the fold are composed (the column is not lazy), so text assertions need no scroll.
 */
@OptIn(ExperimentalTime::class)
@RunWith(RobolectricTestRunner::class)
class PlanScreenStatesTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(state: PlanUiState) {
        compose.setContent {
            TaldroTheme {
                PlanScreen(
                    state = state,
                    actions = PlanActions(onBack = {}, onRetry = {}),
                    now = PlanSamples.NOW,
                )
            }
        }
    }

    /** A Teams key in force: the spec's example, every section drawn. */
    @Test
    fun a_key_in_force_shows_its_seats_its_items_with_a_bar_and_its_ai() {
        show(PlanUiState(plan = PlanSamples.teams()))
        compose.onNodeWithTag(Tags.PLAN_SEATS).assertTextEquals("6 of 8 seats taken")
        compose.onNodeWithTag(Tags.PLAN_SEATS_NOTE).assertTextEquals(PlanCopy.SEATS_MEMBERS_NOTE)
        compose.onNodeWithTag(Tags.PLAN_ITEMS).assertTextEquals(PlanCopy.itemsCount(18432, 20000))
        compose
            .onNodeWithTag(Tags.PLAN_ITEMS_BAR)
            .assert(
                SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(PlanCopy.ITEMS_BAR_LABEL)),
            )
        compose.onNodeWithTag(Tags.PLAN_ITEMS_WARNING).assertDoesNotExist()
        compose
            .onNodeWithTag(Tags.PLAN_AI)
            .assertTextEquals(PlanCopy.actionsLeft(1741, PlanSamples.at("2026-11-14T12:00:00Z"), PlanSamples.NOW))
        compose.onNodeWithTag(Tags.PLAN_AI_NOTE).assertTextEquals(PlanCopy.AI_POOLED)
    }

    /** Over the limit the server says `read_only`, and the warning says what that means. */
    @Test
    fun over_the_limit_it_says_what_read_only_means() {
        show(PlanUiState(plan = PlanSamples.over()))
        compose.onNodeWithTag(Tags.PLAN_ITEMS_WARNING).assertTextEquals(PlanCopy.itemsOver(20000))
    }

    /**
     * No limit, no bar: a bar with nothing to fill it against would be a picture of a number that does not exist.
     * Mutation: draw the bar whenever the items section is drawn -> `assertDoesNotExist` fails.
     */
    @Test
    fun without_a_limit_there_is_no_bar() {
        show(PlanUiState(plan = PlanSamples.teams().copy(items = ItemsDto(limit = 0, readOnly = false, used = 18432))))
        compose.onNodeWithTag(Tags.PLAN_ITEMS).assertTextEquals(PlanCopy.itemsNoLimit(18432))
        compose.onNodeWithTag(Tags.PLAN_ITEMS_BAR).assertDoesNotExist()
    }

    /** Free has items and nothing else: no seats, no AI section (its AI is the taste, on the AI surfaces). */
    @Test
    fun free_shows_its_items_and_no_seats_and_no_ai() {
        show(PlanUiState(plan = PlanSamples.free()))
        compose.onNodeWithTag(Tags.PLAN_ITEMS).assertTextEquals(PlanCopy.itemsCount(1204, 2000))
        compose.onNodeWithTag(Tags.PLAN_SEATS).assertDoesNotExist()
        compose.onNodeWithTag(Tags.PLAN_AI).assertDoesNotExist()
    }

    /** An unbounded pool is "not counted", and says whose it is not. */
    @Test
    fun an_unbounded_pool_says_ai_is_not_counted() {
        show(PlanUiState(plan = PlanSamples.teams().copy(ai = PlanSamples.ai(remaining = null))))
        compose.onNodeWithTag(Tags.PLAN_AI).assertTextEquals(PlanCopy.AI_UNLIMITED)
        compose.onNodeWithTag(Tags.PLAN_AI_NOTE).assertDoesNotExist()
    }
}
