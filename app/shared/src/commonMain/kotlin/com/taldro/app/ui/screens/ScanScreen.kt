package com.taldro.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.auth.SessionNotice
import com.taldro.app.auth.role
import com.taldro.app.ui.Tags
import com.taldro.app.ui.theme.scanStatus

/**
 * Task 1 placeholder for the armed surface (spec 4.3), with task 4's inventory chip and the SessionNotice line in
 * the banner slot: the root node and, in debug builds, the `scan.state` caption reading "Idle". Task 7 replaces the
 * body with the idle mode; the testTags keep their names.
 */
@Composable
fun ScanScreen(
    debug: Boolean,
    active: InventorySummary?,
    notice: SessionNotice?,
    onInventoryChip: () -> Unit,
    onDismissNotice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .testTag(Tags.SCAN_ROOT)
                .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TextButton(onClick = onInventoryChip, modifier = Modifier.testTag(Tags.SCAN_INVENTORY_CHIP)) {
            Text(active?.let { "${it.name} · ${it.role().wire}" } ?: "Choose an inventory")
        }
        noticeText(notice)?.let { line ->
            Text(text = line, modifier = Modifier.testTag(Tags.SCAN_NOTICE))
            TextButton(onClick = onDismissNotice, modifier = Modifier.testTag(Tags.SCAN_NOTICE_DISMISS)) {
                Text("Dismiss")
            }
        }
        Text(
            text = "Hold a tag to the back of the phone",
            style = MaterialTheme.typography.scanStatus,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        if (debug) {
            Text(
                text = "Idle",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.testTag(Tags.SCAN_STATE),
            )
        }
    }
}

private fun noticeText(notice: SessionNotice?): String? =
    when (notice) {
        is SessionNotice.AccessLost -> "You no longer have access to ${notice.inventoryName}"
        SessionNotice.Offline -> "No connection"
        else -> null // SignedOut belongs to SignIn (6.2)
    }
