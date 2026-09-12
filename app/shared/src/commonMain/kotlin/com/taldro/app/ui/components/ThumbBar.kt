package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * The bottom 40 % of every screen (spec 3.3). Every primary and every destructive action lives here; it
 * scrolls internally rather than overflow, so text at 200 % never clips.
 */
@Composable
fun ThumbBar(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .fillMaxHeight(THUMB_FRACTION)
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
        content = content,
    )
}

const val THUMB_FRACTION: Float = 0.40f

/** Primary targets are 56 dp, secondary 48 dp (spec 3.3). */
const val PRIMARY_TARGET_DP: Int = 56

const val SECONDARY_TARGET_DP: Int = 48
