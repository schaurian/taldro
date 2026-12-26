package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * The bottom band of every screen (spec 3.3, as amended by the redesign). Every primary and every destructive
 * action lives here. It is as tall as its content — never shorter than [THUMB_MIN_DP], never taller than
 * [THUMB_MAX_FRACTION] of the height it is offered — and it scrolls internally past that cap rather than
 * overflow, so text at 200 % never clips.
 *
 * The guarantee this makes, replacing the fixed 40 % it used to fill: *the primary action is bottom-anchored
 * and its centre is never more than 120 dp above the navigation bar.* The bar's half of it is mechanical — the
 * children are bottom-aligned, the scroll opens at the end, and the last child's bottom edge is always 12 dp
 * above the bar's — and the screen's half is a rule: the primary action is the LAST child of the bar. One-handed
 * reach survives; the void above the buttons — 60 % of a screen with one control on it — does not. The bar
 * grows with its content, so the primary sits at a different height on different screens; that is the trade.
 *
 * "Offered height" is the incoming max constraint, exactly what `fillMaxHeight(0.40f)` measured against
 * before: in the screens' root Columns that is the window minus the insets and minus the fixed siblings
 * measured before this one. Unbounded height (a parent that scrolls) means no cap, because 45 % of infinity
 * is not a number — the min still applies.
 */
@Composable
fun ThumbBar(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    // Past the cap the bar scrolls, and it starts scrolled to the END: the last child is the primary (every
    // screen puts it last), and a scroll that opened at the top hid exactly that control on any screen whose bar
    // overflowed -- Settings for an owner with a dirty field did, at the default font. `ScrollState` clamps the
    // initial value to its max on the first measure, so MAX_VALUE is "the end".
    val scroll = rememberScrollState(initial = Int.MAX_VALUE)
    // ...and it STAYS at the end when the content grows under it (app sweep 2, #2). The clamp happens once, so
    // a panel that opened inside an existing bar (Home's New item), a banner that arrived above it, or a large
    // Dynamic Type left the scroll where the shorter content had put it, and **Add** below the fold.
    LaunchedEffect(scroll) {
        var lastMax = scroll.maxValue
        snapshotFlow { scroll.maxValue }.collect { max ->
            if (max > lastMax) scroll.scrollTo(max)
            lastMax = max
        }
    }
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .thumbBarHeight()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
        content = content,
    )
}

/**
 * `heightIn(min = THUMB_MIN_DP, max = THUMB_MAX_FRACTION of the offered height)` in one modifier, because
 * `heightIn` takes a `Dp` for its max and the cap here is a fraction of a constraint. Written out rather than
 * composed from `heightIn` + `fillMaxHeight` so the min-beats-max rule on a very short window is explicit:
 * the bar is never shorter than its min, even when that is more than 45 %.
 */
private fun Modifier.thumbBarHeight(): Modifier =
    layout { measurable, constraints ->
        val cap =
            if (constraints.hasBoundedHeight) {
                (constraints.maxHeight * THUMB_MAX_FRACTION).roundToInt()
            } else {
                constraints.maxHeight
            }
        val min = maxOf(THUMB_MIN_DP.dp.roundToPx(), constraints.minHeight)
        val max = maxOf(minOf(cap, constraints.maxHeight), min)
        val placeable = measurable.measure(constraints.copy(minHeight = minOf(min, max), maxHeight = max))
        layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
    }

/**
 * The most of the offered height the bar may take before it scrolls internally. It replaces `THUMB_FRACTION`
 * (0.40), which was a fill, not a cap.
 */
const val THUMB_MAX_FRACTION: Float = 0.45f

/** The least the bar is ever tall: one 56 dp primary plus the 12 dp padding above and below it, and a little air. */
const val THUMB_MIN_DP: Int = 88

/** Primary targets are 56 dp, secondary 48 dp (spec 3.3). */
const val PRIMARY_TARGET_DP: Int = 56

const val SECONDARY_TARGET_DP: Int = 48
