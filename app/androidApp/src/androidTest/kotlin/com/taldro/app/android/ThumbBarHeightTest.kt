package com.taldro.app.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.components.THUMB_MAX_FRACTION
import com.taldro.app.ui.components.THUMB_MIN_DP
import com.taldro.app.ui.components.ThumbBar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

/**
 * Spec 3.3 as amended by the redesign: the bar is as tall as its content, never shorter than [THUMB_MIN_DP],
 * never taller than [THUMB_MAX_FRACTION] of what it is offered. The old bar was `fillMaxHeight(0.40f)` — a
 * fixed 40 % whatever it held, which is the void every screen showed above one button. Each case here reads
 * the rendered height off the semantics node, so a return to any fixed fraction fails all three.
 */
@RunWith(AndroidJUnit4::class)
class ThumbBarHeightTest {
    @get:Rule
    val compose = createComposeRule()

    private val host = "thumbBar.test.host"
    private val bar = "thumbBar.test"
    private val last = "thumbBar.test.last"

    /**
     * The bar inside a 1000 dp tall host — the height it is offered — holding [buttons] 56 dp primaries and then
     * [secondaries] 48 dp ones. The final child, whichever kind, carries [last]: it stands for the screen's primary
     * action, which every screen puts last.
     */
    private fun show(
        buttons: Int,
        secondaries: Int = 0,
    ) {
        compose.setContent {
            // `requiredSize`, not `size`: the taldro-e2e AVD is 914 dp tall, and `size` yields to the window, which
            // silently turned the 1000 dp host into a 914 dp one and the cap into 45 % of that. The cap tests read
            // the host's real height back through its tag rather than trust the constant.
            Box(Modifier.requiredSize(width = 360.dp, height = HOST_DP.dp).testTag(host)) {
                ThumbBar(modifier = Modifier.align(Alignment.BottomCenter).testTag(bar)) {
                    val heights = List(buttons) { PRIMARY_TARGET_DP } + List(secondaries) { SECONDARY_TARGET_DP }
                    heights.forEachIndexed { index, heightDp ->
                        val tag = if (index == heights.lastIndex) Modifier.testTag(last) else Modifier
                        Box(Modifier.fillMaxWidth().height(heightDp.dp).then(tag)) { BasicText("child $index") }
                    }
                }
            }
        }
    }

    private fun bottomOf(tag: String): Float =
        compose
            .onNodeWithTag(tag)
            .fetchSemanticsNode()
            .boundsInRoot.bottom

    private fun barHeightPx(): Int = heightPx(bar)

    private fun hostHeightPx(): Int = heightPx(host)

    private fun heightPx(tag: String): Int =
        compose
            .onNodeWithTag(tag)
            .fetchSemanticsNode()
            .size.height

    private fun px(dp: Int): Int = with(compose.density) { dp.dp.roundToPx() }

    @Test
    fun oneButtonSitsAtTheMinimumNotAtFortyPercent() {
        show(buttons = 1)
        // 56 + 12 + 12 = 80 dp of content is under the 88 dp floor, so the floor wins.
        assertEquals(px(THUMB_MIN_DP), barHeightPx())
        assertTrue("still a fixed fraction", barHeightPx() < (hostHeightPx() * OLD_FRACTION).roundToInt())
    }

    @Test
    fun twoRowsWrapTheirContent() {
        show(buttons = 1, secondaries = 1)
        // 56 + 12 (spacing) + 48 + 24 (padding) = 140 dp: the content, and nothing above it. Each part rounds
        // to pixels on its own, so the sum may differ from one rounded 140 dp by a pixel or two — the tolerance
        // is for that and for nothing else; 40 % of the host is 400 dp away.
        val content = PRIMARY_TARGET_DP + SPACING_DP + SECONDARY_TARGET_DP + 2 * PADDING_DP
        assertEquals(px(content).toFloat(), barHeightPx().toFloat(), ROUNDING_PX)
    }

    @Test
    fun tallContentIsCappedAtTheFractionAndScrolls() {
        show(buttons = 12)
        // 12 × 56 + 11 × 12 + 24 = 828 dp asks for more than 45 % of 1000; the cap answers, and the rest scrolls.
        assertEquals(px(HOST_DP), hostHeightPx())
        assertEquals((hostHeightPx() * THUMB_MAX_FRACTION).roundToInt(), barHeightPx())
    }

    // The reach guarantee's mechanical half (spec 3.3 as amended): the last child's bottom edge is 12 dp above the
    // bar's, whether the content fits (one button, the min wins), wraps (two rows), or overflows the cap (twelve
    // buttons, 828 dp into 450). The overflow case is the one that bites: a scroll that opens at the top puts the
    // last child 378 dp below the bar's edge, off screen — `rememberScrollState()` with no initial value fails it.
    // Three tests, not one with three `setContent`s, because the rule allows one composition per test.

    @Test
    fun theLastChildSitsTwelveDpAboveTheBottomEdgeWhenTheMinWins() {
        show(buttons = 1)
        assertEquals(px(PADDING_DP).toFloat(), bottomOf(bar) - bottomOf(last), ROUNDING_PX)
    }

    @Test
    fun theLastChildSitsTwelveDpAboveTheBottomEdgeWhenTheBarWraps() {
        show(buttons = 1, secondaries = 1)
        assertEquals(px(PADDING_DP).toFloat(), bottomOf(bar) - bottomOf(last), ROUNDING_PX)
    }

    @Test
    fun theLastChildSitsTwelveDpAboveTheBottomEdgeWhenTheBarOverflows() {
        show(buttons = 12)
        assertEquals(px(PADDING_DP).toFloat(), bottomOf(bar) - bottomOf(last), ROUNDING_PX)
    }

    private companion object {
        const val HOST_DP = 1000
        const val OLD_FRACTION = 0.40f
        const val SPACING_DP = 12
        const val PADDING_DP = 12
        const val ROUNDING_PX = 4f
    }
}
