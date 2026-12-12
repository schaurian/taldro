package com.taldro.app.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import com.taldro.app.ui.SheetSurface
import com.taldro.app.ui.Tags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Spec 3.3, the half no other test reaches: the handle's accessibility action has to agree with the height the
 * sheet is actually rendering. `SmokeTest.the_handle_drag_expands_the_sheet_and_back_dismisses_it` asserts only
 * that `Expand` is replaced by `Collapse` — the flag, never a height — which is exactly how the sheet came to
 * offer **expand** at full height while the keyboard held it there.
 *
 * The keyboard itself cannot be driven from an instrumented test, which is why [SheetSurface] takes
 * `imeVisible` as a parameter. Nor can a test assume there is none: that smoke test's Back reaches the sheet
 * through `onBackPressedDispatcher` directly, which never gives an IME the first refusal, and the e2e AVD does
 * raise one for the auto-focused name field — which is what put the sheet at full height there, and left that
 * test asserting `Expand` on a handle correctly offering `collapse`.
 */
@RunWith(RobolectricTestRunner::class)
// A window tall enough for the design's 45 % to govern: below about 1230 dp the collapsed sheet is held at
// `SHEET_MIN_DP` (552 dp of content), and this class is about the handle agreeing with the height, not the floor.
@Config(qualifiers = "w411dp-h1400dp")
class SheetHandleTest {
    @get:Rule
    val compose = createComposeRule()

    private val root = "sheet.test.root"
    private val sheet = "sheet.test.surface"

    private fun show(ime: Boolean): () -> Unit {
        var imeVisible by mutableStateOf(ime)
        compose.setContent {
            Box(modifier = Modifier.fillMaxSize().testTag(root)) {
                SheetSurface(
                    imeVisible = imeVisible,
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().testTag(sheet),
                ) {
                    BasicText("body")
                }
            }
        }
        // What the real `WindowInsets.ime` does when the field lets the keyboard go.
        return { compose.runOnUiThread { imeVisible = false } }
    }

    private fun sheetHeight(): Int =
        compose
            .onNodeWithTag(sheet)
            .fetchSemanticsNode()
            .size.height

    private fun rootHeight(): Int =
        compose
            .onNodeWithTag(root)
            .fetchSemanticsNode()
            .size.height

    private fun assertAdvertises(action: SemanticsPropertyKey<*>) =
        compose.onNodeWithTag(Tags.RESOLVE_HANDLE).assert(SemanticsMatcher.keyIsDefined(action))

    @Test
    fun theHandleAdvertisesCollapseWhenTheKeyboardHoldsTheSheetAtFullHeight() {
        show(ime = true)
        compose.waitForIdle()

        // The height the user sees: the keyboard has the sheet filling everything above it.
        assertEquals("the keyboard puts the sheet at full height", rootHeight(), sheetHeight())
        // …so the only action that can change it is collapse. Before this, the handle read the drag flag and
        // offered expand here — an action a screen reader could invoke with nothing moving.
        assertAdvertises(SemanticsActions.Collapse)
    }

    @Test
    fun theHandleAdvertisesExpandAtTheFortyFivePerCentHeight() {
        show(ime = false)
        compose.waitForIdle()

        val fraction = sheetHeight().toFloat() / rootHeight()
        assertTrue("the sheet opens at 45 % (3.3), not $fraction", fraction in 0.40f..0.50f)
        assertAdvertises(SemanticsActions.Expand)
    }

    @Test
    fun collapsingWhileTheKeyboardIsUpTakesTheSheetBackDownOnceFocusIsGone() {
        val keyboardGone = show(ime = true)
        compose.waitForIdle()
        assertAdvertises(SemanticsActions.Collapse)

        // `collapse` drops the drag flag and clears focus; clearing focus is what sends the keyboard away, and
        // the inset going to zero is what the host observes. Both together, the sheet comes down.
        compose.onNodeWithTag(Tags.RESOLVE_HANDLE).performSemanticsAction(SemanticsActions.Collapse)
        keyboardGone()
        compose.waitForIdle()

        val fraction = sheetHeight().toFloat() / rootHeight()
        assertTrue("collapse takes the sheet back to 45 %, not $fraction", fraction in 0.40f..0.50f)
        assertAdvertises(SemanticsActions.Expand)
    }
}
