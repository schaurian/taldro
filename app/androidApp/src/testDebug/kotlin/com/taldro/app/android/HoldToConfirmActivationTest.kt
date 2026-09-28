package com.taldro.app.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import com.taldro.app.ui.components.HoldToConfirm
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Spec 3.3 and 10 on the component that carries every destructive action: a destructive control is confirmed by
 * a **600 ms hold**, and the single exception is touch exploration, where a screen reader consumes the long
 * press and TalkBack's activation gesture — a double tap on the focused control — arrives as `ACTION_CLICK`.
 *
 * The corner this pins is the one that exception exists for: outside touch exploration the control must
 * advertise no click action at all. A click action that confirms would let a purge, an empty-trash or a Switch
 * fire on one tap or one injected click; a click action that *refuses* leaves a screen reader with a control it
 * can announce and not use. Both are visible only from a composition with [LocalAccessibilityManager] under
 * test, which `commonTest` cannot build — hence an instrumented case.
 *
 * Each gesture case performs exactly one gesture, in its own composition, and that is load-bearing: injected
 * events carry injected timestamps, which move only as the injection moves them, while the frame clock moves
 * with every idle wait. A tap followed by a hold is therefore one event period apart to `detectTapGestures` and
 * a full ring apart to the ring — so the two arrive as a single double tap and the hold never happens.
 */
@RunWith(RobolectricTestRunner::class)
class HoldToConfirmActivationTest {
    @get:Rule
    val compose = createComposeRule()

    private val tag = "holdToConfirm.test"

    /** Every confirmation the component made; written from the main thread. */
    private var confirms = 0

    /**
     * What the component reads to decide whether touch exploration is on: a manager that stretches the probe
     * timeout is the platform saying an assistive service wants longer, which is how TalkBack shows up here.
     */
    private class Timeouts(
        private val stretch: Boolean,
    ) : AccessibilityManager {
        override fun calculateRecommendedTimeoutMillis(
            originalTimeoutMillis: Long,
            containsIcons: Boolean,
            containsText: Boolean,
            containsControls: Boolean,
        ): Long = if (stretch) originalTimeoutMillis * 2 else originalTimeoutMillis
    }

    private fun show(
        exploring: Boolean,
        enabled: Boolean = true,
    ) {
        compose.setContent {
            CompositionLocalProvider(LocalAccessibilityManager provides Timeouts(stretch = exploring)) {
                Box(Modifier.fillMaxSize()) {
                    HoldToConfirm(
                        onConfirmed = { confirms++ },
                        modifier = Modifier.testTag(tag),
                        enabled = enabled,
                        holdMillis = HOLD_MS,
                    ) { BasicText("Switch") }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun node() = compose.onNodeWithTag(tag)

    private fun confirms(): Int = compose.runOnIdle { confirms }

    private fun clickLabel(): String? =
        node()
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsActions.OnClick)
            ?.label

    /**
     * Down and up in one injection, one event period apart, with no idle wait between them to move the frame
     * clock: the ring cannot have filled. This is the single tap that must never confirm anything.
     */
    private fun tap() {
        node().performTouchInput {
            down(center)
            up()
        }
        compose.waitForIdle()
    }

    /**
     * A press held past the ring. The idle wait between down and up is the hold: the clock advances by itself
     * while an animation is pending, so the [HOLD_MS] tween runs to completion — 624 ms of frame clock, on the
     * e2e AVD — with the finger still down.
     */
    private fun hold() {
        node().performTouchInput { down(center) }
        compose.waitForIdle()
        node().performTouchInput { up() }
        compose.waitForIdle()
    }

    @Test
    fun withTouchExplorationOnOneAccessibilityClickConfirmsExactlyOnce() {
        show(exploring = true)

        node().assert(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))
        assertEquals("10's double tap is what the label has to promise", "Double tap to confirm", clickLabel())

        node().performSemanticsAction(SemanticsActions.OnClick)
        assertEquals("one activation, one confirmation", 1, confirms())
    }

    @Test
    fun withoutTouchExplorationTheControlAdvertisesNoClickAction() {
        show(exploring = false)

        // Not "advertised and refusing" either: with no assistive service consuming the long press there is
        // nothing for the exception to fix, and an advertised click is a destructive action one click away.
        node().assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        assertEquals(null, clickLabel())
    }

    @Test
    fun withoutTouchExplorationASingleTapConfirmsNothing() {
        show(exploring = false)

        tap()
        assertEquals("a tap is not a confirmation (3.3)", 0, confirms())
    }

    @Test
    fun withoutTouchExplorationAFilledRingConfirmsExactlyOnce() {
        show(exploring = false)

        hold()
        assertEquals("one hold, one confirmation", 1, confirms())
    }

    @Test
    fun aDisabledControlNeitherAdvertisesTheActionNorAnswersTheHold() {
        show(exploring = true, enabled = false)

        node().assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        hold()
        assertEquals("a disabled Switch stays unavailable both ways", 0, confirms())
    }

    private companion object {
        /** The spec's 600 ms (3.3), passed explicitly so the case does not rest on the parameter's default. */
        const val HOLD_MS = 600L
    }
}
