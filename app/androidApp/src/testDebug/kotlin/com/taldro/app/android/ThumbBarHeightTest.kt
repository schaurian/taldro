package com.taldro.app.android

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.taldro.app.api.generated.models.Numbering
import com.taldro.app.ui.components.CreateNumberField
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.components.THUMB_MAX_FRACTION
import com.taldro.app.ui.components.THUMB_MIN_DP
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.screens.numberHint
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.roundToInt

/**
 * Spec 3.3 as amended by the redesign: the bar is as tall as its content, never shorter than [THUMB_MIN_DP],
 * never taller than [THUMB_MAX_FRACTION] of what it is offered. The old bar was `fillMaxHeight(0.40f)` — a
 * fixed 40 % whatever it held, which is the void every screen showed above one button. Each case here reads
 * the rendered height off the semantics node, so a return to any fixed fraction fails all three.
 */
@RunWith(RobolectricTestRunner::class)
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

    /**
     * App sweep 2, #2: the bar's content GROWS after it was first laid out -- Home's New item opening its panel
     * inside the bar that held one button, a banner arriving above it, a larger text size. The initial clamp to
     * the end happens once, so the scroll stayed where the short content had put it (0) and the last child, the
     * screen's primary (**Add**), was below the bar's edge -- the iOS capture with the verify banner showed
     * **Goes in** and no Add at all.
     *
     * Mutation: delete the `LaunchedEffect` that follows `maxValue` in `ThumbBar` -> the last child's bottom is
     * hundreds of dp below the bar's and the assertion fails.
     */
    @Test
    fun theLastChildStaysInSightWhenTheContentGrowsPastTheCap() {
        val buttons = mutableStateOf(1)
        compose.setContent {
            Box(Modifier.requiredSize(width = 360.dp, height = HOST_DP.dp).testTag(host)) {
                ThumbBar(modifier = Modifier.align(Alignment.BottomCenter).testTag(bar)) {
                    repeat(buttons.value) { index ->
                        val tag = if (index == buttons.value - 1) Modifier.testTag(last) else Modifier
                        Box(Modifier.fillMaxWidth().height(PRIMARY_TARGET_DP.dp).then(tag)) {
                            BasicText("child $index")
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        buttons.value = 12
        compose.waitForIdle()
        assertEquals((hostHeightPx() * THUMB_MAX_FRACTION).roundToInt(), barHeightPx())
        assertEquals(px(PADDING_DP).toFloat(), bottomOf(bar) - bottomOf(last), ROUNDING_PX)
    }

    private companion object {
        const val HOST_DP = 1000
        const val OLD_FRACTION = 0.40f
        const val SPACING_DP = 12
        const val PADDING_DP = 12
        const val ROUNDING_PX = 4f

        /**
         * The phone the design is drawn for and the e2e AVD runs at, where 45 % is a 411 dp bar. NOT 360x640:
         * measured there, the create panel at 200 % text needs the whole 288 dp cap with the short helper as
         * well as the long one, so that size cannot tell the two apart — the bar scrolls and, being
         * end-anchored, keeps the primary at the bottom either way.
         */
        const val PHONE_WIDTH_DP = 411
        const val PHONE_HEIGHT_DP = 914

        /** Any counter value with two digits: what is being measured is the line's LENGTH, not its value. */
        const val HINT_NEXT_NUMBER = 42
    }

    /**
     * THE CREATE PANEL — Home's and Browse's, which are the same three controls — on a 411x914 phone at 200 %
     * text. It is the tallest thing any bar holds: Cancel, a name field, the narrow **Number** field beside it
     * with its helper line, and the 56 dp **Add**.
     *
     * What is asserted is that the panel FITS: the bar wraps its content instead of reaching
     * [THUMB_MAX_FRACTION] and becoming a scroller. **Add** being reachable is not the question — the bar's
     * scroll is end-anchored, so the primary is at the bottom whether the content fits or not, which the three
     * `theLastChildSits…` cases above already pin. What overflow actually costs is everything ABOVE the
     * primary: at the cap, Cancel and the name field are scrolled off a control the reader is typing into.
     *
     * The real controls, [CreateNumberField] included, and the real helper string, because what is being
     * measured is how tall `numberHint` makes that 132 dp box.
     *
     * MUTATION: return "Gets the next number automatically" from `numberHint` again — 34 characters in a
     * 132 dp box at double text size wraps to five lines where "Next: 000-042" takes two, and the bar hits its
     * cap:
     *     the create panel needed the whole cap (288dp of 288dp), so it scrolls
     */
    @Test
    fun theCreatePanelFitsTheThumbBarAtDoubleTextSize() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides doubled(LocalDensity.current)) {
                TaldroTheme(darkTheme = false) {
                    Box(
                        Modifier
                            .requiredSize(width = PHONE_WIDTH_DP.dp, height = PHONE_HEIGHT_DP.dp)
                            .testTag(host),
                    ) {
                        ThumbBar(modifier = Modifier.align(Alignment.BottomCenter).testTag(bar)) {
                            CreatePanelContent()
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        val cap = (hostHeightPx() * THUMB_MAX_FRACTION)
        assertTrue(
            "the create panel needed the whole cap (${barHeightPx()}px of ${cap}px), so it scrolls",
            barHeightPx() < cap - ROUNDING_PX,
        )
        assertTrue(
            "Add (${bottomOf(last)}) is past the bar's bottom edge (${bottomOf(bar)})",
            bottomOf(last) <= bottomOf(bar) + ROUNDING_PX,
        )
    }

    /** Cancel, the ONE name-and-number row both panels compose, and the primary — the real controls. */
    @Composable
    private fun ColumnScope.CreatePanelContent() {
        TextButton(
            onClick = {},
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().heightIn(min = SECONDARY_TARGET_DP.dp),
        ) { Text("Cancel") }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(SPACING_DP.dp)) {
            OutlinedTextField(
                value = "",
                onValueChange = {},
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                label = { Text("Name") },
                modifier = Modifier.weight(1f).heightIn(min = SECONDARY_TARGET_DP.dp),
            )
            // The real control both panels compose, with the real helper line: a stand-in would measure
            // nothing, and what is being measured is how tall `numberHint` makes that box.
            CreateNumberField(
                value = "",
                hint = numberHint("", Numbering.AUTO, HINT_NEXT_NUMBER),
                onValueChange = {},
            )
        }
        Button(
            onClick = {},
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().heightIn(min = PRIMARY_TARGET_DP.dp).testTag(last),
        ) { Text("Add") }
    }

    /** The system's 200 % text setting, as a density: the font scale doubles and the dp scale does not. */
    private fun doubled(from: Density): Density = Density(density = from.density, fontScale = from.fontScale * 2f)
}
