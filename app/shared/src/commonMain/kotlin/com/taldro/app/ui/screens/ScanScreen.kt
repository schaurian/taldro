package com.taldro.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.Tags
import com.taldro.app.ui.theme.scanStatus

/**
 * Task 1 placeholder for the armed surface (spec 4.3): the root node and, in debug builds, the `scan.state` caption
 * reading "Idle". Task 7 replaces the body with the idle mode; the two testTags keep their names.
 */
@Composable
fun ScanScreen(
    debug: Boolean,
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
