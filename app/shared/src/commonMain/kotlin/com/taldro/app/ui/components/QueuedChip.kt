package com.taldro.app.ui.components

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.Tags

/**
 * "1 scan waiting" while a scan is held behind a dirty field (5.9); the visible twin of `NEUTRAL`.
 *
 * One surface composes it at a time, so `scan.queuedChip` stays on one node: the sheet while the `Queued`
 * state's `resume` is a `Resolved` (task 8), the Stow panel inside Stow (task 9), and `ScanIdleContent`
 * otherwise.
 *
 * A status chip, not a control: `--muted` with `--foreground` text (monochrome.md section 5). It used to be a
 * DISABLED `AssistChip`, which wrote the words at the 38 % disabled ink — a status that read as switched off.
 */
@Composable
fun QueuedChip(modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.small,
        modifier = modifier.defaultMinSize(minHeight = CHIP_HEIGHT_DP.dp).testTag(Tags.SCAN_QUEUED_CHIP),
    ) {
        Text(
            text = "1 scan waiting",
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.wrapContentHeight(Alignment.CenterVertically).padding(horizontal = PAD_H_DP.dp),
        )
    }
}

private const val CHIP_HEIGHT_DP = 32
private const val PAD_H_DP = 12
