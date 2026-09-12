package com.taldro.app.ui.components

import androidx.compose.material3.AssistChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.taldro.app.ui.Tags

/**
 * "1 scan waiting" while a scan is held behind a dirty field (5.9); the visible twin of `NEUTRAL`.
 *
 * One surface composes it at a time, so `scan.queuedChip` stays on one node: the sheet while the `Queued`
 * state's `resume` is a `Resolved` (task 8), the Stow panel inside Stow (task 9), and `ScanIdleContent`
 * otherwise.
 */
@Composable
fun QueuedChip(modifier: Modifier = Modifier) {
    AssistChip(
        onClick = {},
        enabled = false,
        label = { Text("1 scan waiting") },
        modifier = modifier.testTag(Tags.SCAN_QUEUED_CHIP),
    )
}
