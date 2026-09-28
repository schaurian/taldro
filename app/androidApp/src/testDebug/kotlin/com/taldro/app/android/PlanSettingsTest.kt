package com.taldro.app.android

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.PlanActions
import com.taldro.app.ui.screens.PlanScreen
import com.taldro.app.ui.screens.SettingsPlanBlock
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.PlanUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.ExperimentalTime

/**
 * Settings' Plan group and the top of the plan screen: the About line in the words the web prints, the way in,
 * and the contract's 501 window said honestly. Stateless halves from fixed state, as `SettingsAiBlockTest`.
 */
@OptIn(ExperimentalTime::class)
@RunWith(RobolectricTestRunner::class)
class PlanSettingsTest {
    @get:Rule
    val compose = createComposeRule()

    /**
     * The mail says "Settings → Plan → Enter plan key", so the group carries the About line and the way to the
     * key. Mutation: drop the `TextButton` from `SettingsPlanBlock` -> the click finds no node.
     */
    @Test
    fun the_settings_group_carries_the_about_line_and_the_way_to_the_plan() {
        var opened = 0
        compose.setContent {
            TaldroTheme {
                Column(Modifier.fillMaxWidth()) {
                    SettingsPlanBlock(PlanSamples.teams(), onOpen = { opened += 1 }, now = PlanSamples.NOW)
                }
            }
        }
        compose.onNodeWithTag(Tags.SETTINGS_PLAN_ABOUT).assertTextEquals("Licensed to Acme GmbH — Teams, 8 seats")
        compose.onNodeWithTag(Tags.SETTINGS_PLAN_ABOUT_NOTE).assertDoesNotExist()
        compose.onNodeWithTag(Tags.SETTINGS_PLAN_OPEN).assertTextEquals("Plan details and key").performClick()
        assertEquals(1, opened)
    }

    /** A lapsed key is Free with a second line, never "Licensed to …" (web plan, MA3's rule on this surface). */
    @Test
    fun a_lapsed_plan_reads_free_with_whose_plan_it_was() {
        compose.setContent {
            TaldroTheme {
                Column(Modifier.fillMaxWidth()) {
                    SettingsPlanBlock(PlanSamples.lapsed(), onOpen = {}, now = PlanSamples.NOW)
                }
            }
        }
        compose.onNodeWithTag(Tags.SETTINGS_PLAN_ABOUT).assertTextEquals("Free, for personal use")
        compose.onNodeWithTag(Tags.SETTINGS_PLAN_ABOUT_NOTE).assertTextEquals("Acme GmbH’s plan expired on 1 Oct.")
    }

    /** Mutation: render the About section while `unavailable` -> `PLAN_ABOUT` exists. */
    @Test
    fun the_plan_screen_says_plans_are_not_available_in_the_contract_window() {
        compose.setContent {
            TaldroTheme {
                PlanScreen(state = PlanUiState(unavailable = true), actions = PlanActions(onBack = {}, onRetry = {}))
            }
        }
        compose.onNodeWithTag(Tags.PLAN_UNAVAILABLE).assertTextEquals("Plans are not available on this server yet.")
        compose.onNodeWithTag(Tags.PLAN_ABOUT).assertDoesNotExist()
    }

    @Test
    fun the_plan_screen_starts_with_the_about_line_and_the_status() {
        compose.setContent {
            TaldroTheme {
                PlanScreen(
                    state = PlanUiState(plan = PlanSamples.teams()),
                    actions = PlanActions(onBack = {}, onRetry = {}),
                    now = PlanSamples.NOW,
                )
            }
        }
        compose.onNodeWithTag(Tags.PLAN_ABOUT).assertTextEquals("Licensed to Acme GmbH — Teams, 8 seats")
        compose.onNodeWithTag(Tags.PLAN_STATUS).assertTextEquals("Active. Renews on 1 Oct 2027.")
        compose.onNodeWithTag(Tags.PLAN_ROOT).assertIsDisplayed()
    }
}
