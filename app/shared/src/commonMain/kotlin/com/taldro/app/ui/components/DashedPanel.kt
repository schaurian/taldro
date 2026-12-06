package com.taldro.app.ui.components

import com.taldro.app.ui.theme.extended
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.theme.RADIUS_MD_DP

/**
 * The MINI empty state: one dashed `--border` outline on a transparent ground, holding one control.
 * [EmptyState] is the full-size panel with a title and a sentence; this is what a single field or a single
 * section uses when it has nothing yet — **Add a photo** inside the reserved photo box, **Add a description**
 * where the description would be, **Open inside** for a box with nothing in it (redesign spec 3.4).
 *
 * Transparent, and dashed, for the same reason as its bigger sibling: an empty state is an ABSENCE, and a
 * filled surface makes it read as a thing that is present.
 */
@Composable
fun DashedPanel(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier.dashedBorder(MaterialTheme.extended.border).padding(PADDING_DP.dp),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

/** The outline itself, at the `md` radius: a caller that draws its own box wants this and not the [DashedPanel]. */
fun Modifier.dashedBorder(color: Color): Modifier =
    drawBehind {
        val dash = DASH_DP.dp.toPx()
        drawRoundRect(
            color = color,
            cornerRadius = CornerRadius(RADIUS_MD_DP.dp.toPx()),
            style = Stroke(width = EDGE_DP.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash))),
        )
    }

private const val EDGE_DP = 1
private const val DASH_DP = 6
private const val PADDING_DP = 12
