package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.theme.tagMono

/**
 * One tag as a badge (docs/design/monochrome.md section 5: radius `sm`, `tertiaryContainer` on `onTertiaryContainer`,
 * which is the `--muted` chip with `--foreground` text — no hue, never a state — `tagMono` at 12). It replaces
 * the bare "#" glyph a row shows today, which says that tags exist and not what they are.
 */
@Composable
fun TagBadge(
    text: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = MaterialTheme.shapes.small,
        modifier = modifier,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.tagMono,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = PAD_H_DP.dp, vertical = PAD_V_DP.dp),
        )
    }
}

/**
 * The first [max] of [tags] as badges, then "+n" for the rest in dimmed 12 px — the token file's own use for
 * `xs`. Nothing when there are no tags, so a caller composes it unconditionally.
 */
@Composable
fun TagBadges(
    tags: List<String>,
    modifier: Modifier = Modifier,
    max: Int = DEFAULT_MAX,
) {
    if (tags.isEmpty()) return
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(GAP_DP.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tags.take(max).forEach { tag -> TagBadge(tag) }
        val rest = tags.size - max
        if (rest > 0) {
            Text(
                text = "+$rest",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Two badges, then the count: the card and the row both budget for exactly that (redesign spec 3.1, 3.3). */
const val DEFAULT_MAX: Int = 2

private const val PAD_H_DP = 6
private const val PAD_V_DP = 2
private const val GAP_DP = 6
