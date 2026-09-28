package com.taldro.app.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import com.taldro.app.api.generated.models.PlanName
import com.taldro.app.plan.PlanCopy
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.PlanActions
import com.taldro.app.ui.screens.PlanScreen
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.PlanUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.ExperimentalTime

/**
 * **Remove key…** on a real composition (plans plan, decided question 4): the ellipsis opens the row's inline
 * confirmation, the confirmation says the key can be pasted back, and only the 600 ms hold releases anything.
 */
@OptIn(ExperimentalTime::class)
@RunWith(RobolectricTestRunner::class)
class PlanRemoveSurfaceTest {
    @get:Rule
    val compose = createComposeRule()

    /**
     * **MUST-RUN mutation MB4.**
     * Mutation: the confirmation's `HoldToConfirm` becomes `Button(onClick = { actions.onRemove(h.keyId) }, modifier
     * = <the same tagged modifier>) { Text(PlanCopy.REMOVE_CONFIRM) }` -> the single tap on `planHeldConfirm(0)`
     * releases, and `assertEquals(emptyList<String>(), removed)` after it fails. Nothing else calls `onRemove`:
     * **Remove key…** calls `onAskRemove`, and `HoldToConfirm` advertises no click outside touch exploration.
     * (A second mutation this test also catches: **Remove key…** calling `onRemove` directly -> the first
     * `assertEquals(emptyList<String>(), removed)` fails.)
     *
     * The hold is a press, an idle wait and a release, as `HoldToConfirmActivationTest` drives it: the idle wait
     * is what runs the 600 ms ring on the frame clock with the finger still down. It comes a second after the
     * tap, past the double-tap window the tap opened.
     */
    @Test
    fun removes_a_key_only_through_the_hold_under_the_sentence_that_says_it_can_be_pasted_back() {
        val removed = mutableListOf<String>()
        var state by mutableStateOf(PlanUiState(plan = PlanSamples.teams()))
        compose.setContent {
            TaldroTheme {
                PlanScreen(
                    state = state,
                    actions =
                        PlanActions(
                            onBack = {},
                            onRetry = {},
                            onAskRemove = { id -> state = state.copy(confirmingKeyId = id) },
                            onCancelRemove = { state = state.copy(confirmingKeyId = null) },
                            onRemove = { id -> removed += id },
                        ),
                    now = PlanSamples.NOW,
                )
            }
        }
        compose
            .onNodeWithTag(Tags.planHeld(0))
            .performScrollTo()
            .assertTextEquals("Teams — Acme GmbH, until 1 Oct 2027")
        compose
            .onNodeWithTag(Tags.planHeldRemove(0))
            .performScrollTo()
            .assertTextEquals(PlanCopy.REMOVE_ACTION)
            .performClick()
        assertEquals(emptyList<String>(), removed)

        compose.onNodeWithText(PlanCopy.REMOVE_TITLE).assertExists()
        compose
            .onNodeWithTag(Tags.planHeldBody(0))
            .performScrollTo()
            .assertTextEquals(PlanCopy.removeBody(PlanSamples.held()))
        compose.onNodeWithTag(Tags.planHeldConfirm(0)).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(emptyList<String>(), removed)

        // The hold's gesture detector also listens for a double tap, and a press straight after a tap is read as
        // that tap's second half -- one sooner than 40 ms is dropped altogether. A hand lets the window pass.
        compose.mainClock.advanceTimeBy(PAST_THE_DOUBLE_TAP_MS)
        compose.onNodeWithTag(Tags.planHeldConfirm(0)).performTouchInput { down(center) }
        compose.waitForIdle()
        compose.onNodeWithTag(Tags.planHeldConfirm(0)).performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(listOf(PlanSamples.KEY_ID), removed)
    }

    /** The button names the key it is about, for a screen reader, as the token list names its revoke controls. */
    @Test
    fun each_remove_button_names_its_key_and_cancel_closes_without_removing() {
        val two =
            PlanSamples.teams().copy(
                held =
                    listOf(
                        PlanSamples.held(),
                        PlanSamples.held(
                            keyId = PlanSamples.HOME_KEY_ID,
                            plan = PlanName.HOME,
                            licensee = "The Schauers",
                        ),
                    ),
            )
        val removed = mutableListOf<String>()
        var state by mutableStateOf(PlanUiState(plan = two))
        compose.setContent {
            TaldroTheme {
                PlanScreen(
                    state = state,
                    actions =
                        PlanActions(
                            onBack = {},
                            onRetry = {},
                            onAskRemove = { id -> state = state.copy(confirmingKeyId = id) },
                            onCancelRemove = { state = state.copy(confirmingKeyId = null) },
                            onRemove = { id -> removed += id },
                        ),
                    now = PlanSamples.NOW,
                )
            }
        }
        compose.onNodeWithContentDescription("Remove the Home key for The Schauers").performScrollTo().performClick()
        compose.onNodeWithTag(Tags.planHeldBody(1)).assertExists()
        compose.onNodeWithTag(Tags.planHeldBody(0)).assertDoesNotExist()
        compose.onNodeWithTag(Tags.planHeldCancel(1)).performScrollTo().performClick()
        compose.onNodeWithTag(Tags.planHeldBody(1)).assertDoesNotExist()
        assertEquals(emptyList<String>(), removed)
    }
}

private const val PAST_THE_DOUBLE_TAP_MS = 1_000L
