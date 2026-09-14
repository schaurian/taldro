package com.taldro.app.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.LookupPanel
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The look-up panel of redesign spec 3.2, on the one thing `commonTest` cannot reach: composition.
 *
 * Two contracts. The field keeps `ScanContext.dirty` exactly as the sheet's Unknown field does — dirty while it
 * holds text, clean before a submit goes out, clean whichever way the panel leaves — because a field that forgets
 * the last of those strands a scan that queued behind it. And system Back closes the panel: it is composed over
 * the never-popped base of the stack, so an unhandled Back there is the system's and leaves the app.
 */
@RunWith(AndroidJUnit4::class)
class LookupPanelTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    /** Every dirty report the panel made, oldest first. */
    private val reports = mutableListOf<Boolean>()
    private val submitted = mutableListOf<String>()

    /** Reports and submits interleaved, so an ordering can be asserted and not only an end state. */
    private val events = mutableListOf<String>()
    private var open by mutableStateOf(true)

    private fun setPanel() {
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
                    )
                }
            }
        }
        compose.waitForIdle()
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
}
