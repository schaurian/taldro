package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.taldro.app.net.TaldroError

/**
 * Errors are banners in the thumb zone, never dialogs (3.3). Every one carries the API `code` in a sibling
 * node so a flow asserts on codes, not copy (6.7). The caller passes its screen's tags and the [TaldroError]
 * itself, so the message and the code on screen always come from the same error. **Retry** is composed only
 * when both [retryTag] and [onRetry] are given.
 */
@Composable
fun ErrorBanner(
    error: TaldroError,
    tag: String,
    codeTag: String,
    modifier: Modifier = Modifier,
    retryTag: String? = null,
    onRetry: (() -> Unit)? = null,
) {
    Surface(
        // The spec's `destructive` alert (theme.md section 5): the error container and its red ink.
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = modifier.fillMaxWidth().testTag(tag),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            // Polite live region: the banner appears after a request fails, and a screen reader would otherwise
            // say nothing at all about it.
            Text(
                text = error.message,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Text(
                text = error.code,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag(codeTag),
            )
            if (onRetry != null && retryTag != null) {
                TaldroTextButton(
                    onClick = onRetry,
                    modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(retryTag),
                ) {
                    Text("Retry")
                }
            }
            ErrorRequestId(error.requestId, tag)
        }
    }
}
