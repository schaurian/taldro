package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.theme.RADIUS_LG_DP
import com.taldro.app.ui.theme.body

/**
 * The "there is nothing here" panel, mirroring the web's `EmptyState`: a dashed `outlineVariant` border at the
 * `lg` radius on a transparent ground — an empty state is an absence, and a filled surface makes it read as a
 * thing that is present — a 21/650 title, a dimmed sentence, and at most one 48 dp action. It replaces the bare
 * `Text("Nothing here")` that four screens render today.
 *
 * The action is the only interactive node and carries the caller's testTag (spec 9.3: one node per tag); the
 * panel itself takes [modifier] so a screen can tag the whole thing for a `visible:` assertion.
 */
@Composable
fun EmptyState(
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    action: EmptyStateAction? = null,
) {
    val edge = MaterialTheme.colorScheme.outlineVariant
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .drawBehind {
                    val dash = DASH_DP.dp.toPx()
                    val dashed = PathEffect.dashPathEffect(floatArrayOf(dash, dash))
                    drawRoundRect(
                        color = edge,
                        cornerRadius = CornerRadius(RADIUS_LG_DP.dp.toPx()),
                        style = Stroke(width = EDGE_DP.dp.toPx(), pathEffect = dashed),
                    )
                }.padding(PADDING_DP.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(GAP_DP.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center,
        )
        if (body != null) {
            Text(
                text = body,
                style = MaterialTheme.typography.body,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (action != null) {
            OutlinedButton(
                onClick = action.onClick,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(action.tag),
            ) {
                Text(action.label)
            }
        }
    }
}

/** The one thing an empty state offers to do about itself: "Put something in", "Invite someone". */
data class EmptyStateAction(
    val label: String,
    val tag: String,
    val onClick: () -> Unit,
)

private const val EDGE_DP = 1
private const val DASH_DP = 6
private const val PADDING_DP = 24
private const val GAP_DP = 8
