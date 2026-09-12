package com.taldro.app.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * The hairline under a provisional name and under stale content; a spinner never covers content (6.3). Composed
 * only while [visible], so a caller passes its loading flag rather than wrapping the call in an `if`.
 */
@Composable
fun ProgressHairline(
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    if (visible) {
        LinearProgressIndicator(modifier = modifier.fillMaxWidth().height(2.dp))
    }
}
