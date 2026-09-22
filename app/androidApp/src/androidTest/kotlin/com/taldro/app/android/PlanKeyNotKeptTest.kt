package com.taldro.app.android

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.plan.PlanCopy
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.PlanActions
import com.taldro.app.ui.screens.PlanDestination
import com.taldro.app.ui.screens.PlanScreen
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.PlanUiState
import com.taldro.app.vm.PlanViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.ExperimentalTime

/**
 * The key form on a real composition: the web's words, the refusal line, and the one place a key could be KEPT
 * by the platform without anybody writing it -- the saved instance state, which Android may write to disk when
 * the process is killed in the background.
 */
@OptIn(ExperimentalTime::class)
@RunWith(AndroidJUnit4::class)
class PlanKeyNotKeptTest {
    @get:Rule
    val compose = createComposeRule()

    /**
     * **MUST-RUN mutation MB1.** The REAL stateful screen, over a recording `SaveableStateRegistry`: type the key,
     * send it, be refused, and save -- the registry holds the scroll position and nothing of the key.
     * Mutation: hold the field's text in `rememberSaveable` in `PlanDestination` (fed to `PlanScreen` and to
     * `vm.setKey`) -> the key is in `performSave()`'s map and the last assertion fails. Nothing else writes the
     * registry: the view model is not saveable state, and `rememberScrollState` saves an Int.
     */
    @Test
    fun the_key_is_in_no_saved_state() {
        val registry = SaveableStateRegistry(restoredValues = null, canBeSaved = { true })
        val calls = FakePlanCalls()
        val vm = PlanViewModel(plans = calls)
        compose.setContent {
            CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                TaldroTheme { PlanDestination(vm = vm, onBack = {}) }
            }
        }
        compose.onNodeWithTag(Tags.PLAN_KEY_FIELD).performScrollTo().performTextInput(PlanSamples.PLAN_KEY)
        compose.onNodeWithTag(Tags.PLAN_KEY_FIELD).assertTextContains(PlanSamples.PLAN_KEY, substring = true)
        compose.onNodeWithTag(Tags.PLAN_KEY_SUBMIT).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(Tags.PLAN_KEY_REFUSAL).assertTextEquals(PlanCopy.KEY_CLAIMED)
        assertEquals(listOf(PlanSamples.PLAN_KEY), calls.redeemed)

        val saved = compose.runOnIdle { registry.performSave() }

        assertTrue("the screen saves nothing at all, so this test would prove nothing", saved.isNotEmpty())
        assertFalse(
            "the plan key reached the saved instance state: $saved",
            saved.toString().contains(PlanSamples.PLAN_KEY),
        )
    }

    /** The web's words on the form, and the free hint while nothing is held. */
    @Test
    fun the_form_speaks_the_web_s_words() {
        compose.setContent {
            TaldroTheme {
                PlanScreen(
                    state = PlanUiState(plan = PlanSamples.free()),
                    actions = PlanActions(onBack = {}, onRetry = {}),
                )
            }
        }
        compose.onNodeWithText(PlanCopy.KEY_HEADING).assertExists()
        compose.onNodeWithTag(Tags.PLAN_KEY_HINT).assertTextEquals(PlanCopy.KEY_HINT_FREE)
        compose.onNodeWithText(PlanCopy.KEY_LABEL).assertExists()
        compose.onNodeWithText(PlanCopy.KEY_DESCRIPTION).assertExists()
        compose.onNodeWithTag(Tags.PLAN_KEY_SUBMIT).assertTextEquals(PlanCopy.KEY_SUBMIT).assertIsNotEnabled()
    }

    /**
     * An instance-mode server has no key to enter: the operator's note stands where the form would.
     * Mutation: compose the form regardless of `redeemable` -> `PLAN_KEY_FIELD` exists.
     */
    @Test
    fun an_instance_server_offers_no_field() {
        compose.setContent {
            TaldroTheme {
                PlanScreen(
                    state = PlanUiState(plan = PlanSamples.instance()),
                    actions = PlanActions(onBack = {}, onRetry = {}),
                )
            }
        }
        compose.onNodeWithTag(Tags.PLAN_INSTANCE).assertTextEquals(PlanCopy.INSTANCE_NOTE)
        compose.onNodeWithTag(Tags.PLAN_KEY_FIELD).assertDoesNotExist()
    }
}
