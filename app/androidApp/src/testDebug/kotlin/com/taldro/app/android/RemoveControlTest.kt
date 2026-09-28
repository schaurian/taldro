package com.taldro.app.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.screens.RemoveControl
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * `Item`'s **Remove**, beside a property row and beside a tag badge. It rendered as "R" over "e".
 *
 * `HoldToConfirm` lays its content out in a row that pays 16 dp of padding on EACH side. Squeezed into
 * `Modifier.size(48.dp)` — a square, width and height both — that left 16 dp of text column, so the word
 * wrapped to one character per line and clipped after two. Nothing caught it: the node was present, displayed
 * and the right size for a touch target; only its TEXT was destroyed, and no assertion in the suite reads a
 * rendered line count.
 */
@RunWith(RobolectricTestRunner::class)
class RemoveControlTest {
    @get:Rule
    val compose = createComposeRule()

    private val tag = "remove.test"

    private fun show() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Box(Modifier.width(HOST_W.dp)) {
                    RemoveControl(onConfirm = { }, enabled = true, modifier = Modifier.testTag(tag))
                }
            }
        }
    }

    private fun squarePx(): Int = with(compose.density) { SECONDARY_TARGET_DP.dp.roundToPx() }

    /**
     * Wider than it is tall, which is the shape a word needs and the shape a 48 dp square cannot be. A control
     * whose text has collapsed into a column is the one thing this cannot report.
     *
     * MUTATION: put the content overload back in `RemoveControl` —
     * `HoldToConfirm(onConfirmed = onConfirm, modifier = modifier.size(SECONDARY_DP)) { Text("Remove") }` —
     * and the width comes back equal to the height, failing both assertions.
     */
    @Test
    fun theRemoveControlIsWiderThanTheSquareThatClippedItsWord() {
        show()
        val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
        val width = node.size.width
        val height = node.size.height
        assertTrue("Remove measured $width px wide against a ${squarePx()} px square", width > squarePx())
        assertTrue("Remove measured ${width}x$height: a word needs a landscape control", width > height)
        compose.onNodeWithText("Remove").assertIsDisplayed()
    }

    /** And it still stands at the secondary target, so shrinking to the text cannot shrink the touch area. */
    @Test
    fun theRemoveControlStillStandsAtTheSecondaryTarget() {
        show()
        val height =
            compose
                .onNodeWithTag(tag)
                .fetchSemanticsNode()
                .size.height
        assertTrue("Remove measured $height px tall, under the $SECONDARY_TARGET_DP dp target", height >= squarePx())
    }

    private companion object {
        const val HOST_W = 360
    }
}
