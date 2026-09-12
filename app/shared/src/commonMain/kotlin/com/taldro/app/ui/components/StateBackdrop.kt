package com.taldro.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/** The full-bleed backdrop that carries the scan state colour; it dims to 30 % after 30 s idle (3.3). */
@Composable
fun StateBackdrop(
    color: Color,
    dimmed: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val shown by animateColorAsState(
        targetValue = if (dimmed) color.copy(alpha = DIM_ALPHA) else color,
        label = "backdrop",
    )
    Box(modifier = modifier.fillMaxSize().background(shown), content = content)
}

const val DIM_ALPHA: Float = 0.30f

const val DIM_AFTER_MS: Long = 30_000
