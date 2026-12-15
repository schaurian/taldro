package com.taldro.app.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import com.taldro.app.ai.AiCopy
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.LookupPanel
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The look-up panel of redesign spec 3.2, on the one thing `commonTest` cannot reach: composition.
 *
 * Two contracts. The field keeps `ScanContext.dirty` exactly as the sheet's Unknown field does — dirty while it
 * holds text, clean before a submit goes out, clean whichever way the panel leaves — because a field that forgets
 * the last of those strands a scan that queued behind it. And system Back closes the panel: it is composed over
 * the never-popped base of the stack, so an unhandled Back there is the system's and leaves the app.
 */
@RunWith(RobolectricTestRunner::class)
class LookupPanelTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    /** Every dirty report the panel made, oldest first. */
    private val reports = mutableListOf<Boolean>()
    private val submitted = mutableListOf<String>()

    /** Reports and submits interleaved, so an ordering can be asserted and not only an end state. */
    private val events = mutableListOf<String>()
    private var open by mutableStateOf(true)

    /** Presses of **AI photo**, so "the option is there" and "the option does something" are two assertions. */
    private val finds = mutableListOf<Unit>()

    /** Submits that went to **All inventories**. */
    private val everywhere = mutableListOf<String>()

    private fun setPanel(
        aiFind: Boolean = false,
        scoped: Boolean = false,
    ) {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                if (open) {
                    LookupPanel(
                        onSubmit = {
                            submitted += it
                            events += "submit:$it"
                        },
                        onCamera = { open = false },
                        onClose = { open = false },
                        onDirtyChanged = {
                            reports += it
                            events += "dirty:$it"
                        },
                        aiFind = aiFind,
                        onFind = { finds += Unit },
                        onSubmitEverywhere = if (scoped) ({ everywhere += it }) else null,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    /**
     * The web's "This inventory / All inventories" switch (design review r2, P1-5). This inventory is the default
     * and submits as before; All inventories sends the same typed value to the cross-inventory submit.
     *
     * MUTATION (must-run): make the submit ignore the switch (`onSubmit(value)` always) -> the look-up lands in
     * `submitted`, `everywhere` stays empty and this fails.
     */
    @Test
    fun allInventoriesSendsTheLookUpEverywhere() {
        setPanel(scoped = true)
        compose.onNodeWithTag(Tags.SCAN_LOOKUP_SCOPE_ALL).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(Tags.SCAN_MANUAL_ENTRY).performTextInput("e2e-box-b")
        compose.onNodeWithTag(Tags.SCAN_MANUAL_SUBMIT).performClick()
        assertEquals(emptyList<String>(), submitted)
        assertEquals(listOf("e2e-box-b"), everywhere)
    }

    /** This inventory is the default and submits exactly as before. */
    @Test
    fun thisInventoryIsTheDefaultAndSubmitsAsBefore() {
        setPanel(scoped = true)
        compose.onNodeWithTag(Tags.SCAN_LOOKUP_SCOPE_HERE).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SCAN_MANUAL_ENTRY).performTextInput("e2e-box-a")
        compose.onNodeWithTag(Tags.SCAN_MANUAL_SUBMIT).performClick()
        assertEquals(listOf("e2e-box-a"), submitted)
        assertEquals(emptyList<String>(), everywhere)
    }

    /** No cross-inventory submit, no switch: the callers that have nothing to switch to are unchanged. */
    @Test
    fun withoutAnEverywhereSubmitThereIsNoSwitch() {
        setPanel()
        compose.onNodeWithTag(Tags.SCAN_LOOKUP_SCOPE_ALL).assertDoesNotExist()
    }

    @Test
    fun typingMakesTheContextDirtyAndClearingTheFieldSettlesIt() {
        setPanel()
        compose.onNodeWithTag(Tags.SCAN_MANUAL_ENTRY).performTextInput("e2e-box-a")
        compose.waitForIdle()
        assertEquals(true, reports.last())

        compose.onNodeWithTag(Tags.SCAN_MANUAL_ENTRY).performTextClearance()
        compose.waitForIdle()
        assertEquals(false, reports.last())
    }

    /** Clean BEFORE the input goes out, so the reducer never re-queues the scan it is releasing (5.9). */
    @Test
    fun submitSettlesTheFieldThenSendsTheTrimmedCodeAndCloses() {
        setPanel()
        compose.onNodeWithTag(Tags.SCAN_MANUAL_ENTRY).performTextInput("  e2e-box-a  ")
        compose.onNodeWithTag(Tags.SCAN_MANUAL_SUBMIT).performClick()
        compose.waitForIdle()

        assertEquals(listOf("e2e-box-a"), submitted)
        val submit = events.indexOf("submit:e2e-box-a")
        assertTrue(
            "the context is clean before the input goes out, not only after the panel is gone: $events",
            events.subList(0, submit).lastOrNull() == "dirty:false",
        )
        assertFalse("the panel closes on submit", open)
    }

    @Test
    fun closeSettlesAFieldThatStillHoldsText() {
        setPanel()
        compose.onNodeWithTag(Tags.SCAN_MANUAL_ENTRY).performTextInput("half typed")
        compose.waitForIdle()
        assertTrue(reports.last())

        compose.onNodeWithTag(Tags.SCAN_LOOKUP_CLOSE).performClick()
        compose.waitForIdle()

        assertFalse(open)
        assertEquals(false, reports.last())
        assertTrue("nothing was submitted by closing", submitted.isEmpty())
    }

    /** Leaving by disposal — the camera swap, a parent that stops composing it — settles too. */
    @Test
    fun disposalSettlesAFieldThatStillHoldsText() {
        setPanel()
        compose.onNodeWithTag(Tags.SCAN_MANUAL_ENTRY).performTextInput("half typed")
        compose.waitForIdle()
        reports.clear()

        compose.runOnIdle { open = false }
        compose.waitForIdle()

        assertEquals(listOf(false), reports)
    }

    /**
     * The scrim is a control, not a coat of paint. A dim that only draws lets a tap outside the panel fall through
     * to the Home row underneath it; this one closes the panel, and settles a field that still holds text.
     */
    @Test
    fun aTapOnTheScrimClosesThePanelAndSettlesTheField() {
        setPanel()
        compose.onNodeWithTag(Tags.SCAN_MANUAL_ENTRY).performTextInput("half typed")
        compose.waitForIdle()

        compose.onNodeWithTag(Tags.SCAN_LOOKUP_SCRIM).performTouchInput { click(Offset(24f, 24f)) }
        compose.waitForIdle()

        assertFalse("a tap outside closed the panel", open)
        assertEquals(false, reports.last())
    }

    @Test
    fun systemBackClosesThePanelInsteadOfLeavingTheApp() {
        setPanel()
        compose.onNodeWithTag(Tags.SCAN_MANUAL_ENTRY).assertIsDisplayed()

        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        assertFalse("Back closed the panel", open)
        assertFalse("and the activity is still there", compose.activity.isFinishing)
    }

    /**
     * **MUST-RUN mutation MF12.** A server with no provider offers no find.
     *
     * Mutation: compose the option without the `if (aiFind)` guard in `LookupPanel` -> this fails, and the
     * app draws a control whose only possible answer is a 503 on a server with no provider, or a 404 on one
     * older than the route. Nothing else keeps it off the screen: `ai.find` reaches this panel through one
     * parameter, and every other test in this file composes it with the default `false`, so a guard that was
     * deleted would be invisible everywhere but here.
     */
    @Test
    fun offers_no_ai_photo_on_a_server_without_it() {
        setPanel(aiFind = false)
        compose.onNodeWithTag(Tags.FIND_OPTION).assertDoesNotExist()
        compose.onNodeWithTag(Tags.FIND_HINT).assertDoesNotExist()
    }

    /** With it: the option beside the field, the word "AI" on it (owner rule), and the hint under it. */
    @Test
    fun offers_ai_photo_beside_the_field_when_the_server_has_it() {
        setPanel(aiFind = true)
        compose.onNodeWithTag(Tags.FIND_OPTION).assertIsDisplayed().assertTextEquals(AiCopy.FIND_OPTION)
        compose.onNodeWithTag(Tags.FIND_HINT).assertTextEquals(AiCopy.FIND_HINT)

        compose.onNodeWithTag(Tags.FIND_OPTION).performClick()
        compose.waitForIdle()

        assertEquals(1, finds.size)
        assertEquals(false, reports.last())
    }
}
