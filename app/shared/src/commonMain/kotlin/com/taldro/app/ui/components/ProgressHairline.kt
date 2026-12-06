package com.taldro.app.ui.components

import com.taldro.app.ui.theme.extended
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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
        // Named and live: a 2 dp bar is all a sighted person needs, and nothing at all to anyone else.
        // An ink fill on the chart track (monochrome.md section 6): no hue, and no tonal secondary track.
        LinearProgressIndicator(
            color = MaterialTheme.colorScheme.onSurface,
            trackColor = MaterialTheme.extended.chartTrack,
            modifier =
                modifier.fillMaxWidth().height(2.dp).semantics {
                    contentDescription = LOADING
                    liveRegion = LiveRegionMode.Polite
                },
        )
    }
}

/** What a screen reader says while the hairline runs. */
const val LOADING: String = "Loading"
