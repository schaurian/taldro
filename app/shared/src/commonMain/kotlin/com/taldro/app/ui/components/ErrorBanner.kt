package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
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
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = modifier.fillMaxWidth().testTag(tag),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(text = error.message, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = error.code,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag(codeTag),
            )
            if (onRetry != null && retryTag != null) {
                TextButton(
                    onClick = onRetry,
                    modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(retryTag),
                ) {
                    Text("Retry")
                }
            }
        }
    }
}
