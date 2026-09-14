package com.taldro.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import kotlin.math.roundToInt

/** Where the bloom's rectangle is, and how opaque, at one point of the animation. */
data class BloomGeometry(
    val topPx: Int,
    val heightPx: Int,
    val alpha: Float,
)

/**
 * The rectangle the bloom paints at [progress] (0 = the instant the state changed, 1 = settled).
 *
 * Kept out of composition so the shape of the animation can be asserted rather than watched. The contract, in
 * one line: **at 0 it is the whole viewport at full opacity, and at 1 it is exactly the strip at zero opacity**
 * — which is what "the container colour fills the screen, then settles into the 28 dp strip" means when the
 * strip underneath is already painted that colour. The fade is held at full for [BLOOM_HOLD] of the run so the
 * wash is actually *seen* from across a garage, then falls linearly; a fade that began at once reads as a
 * flicker rather than as a colour.
 */
fun bloomGeometry(
    progress: Float,
    viewportPx: Int,
    stripTopPx: Int,
    stripHeightPx: Int,
): BloomGeometry {
    val p = progress.coerceIn(0f, 1f)
    val top = (stripTopPx * p).roundToInt()
    val height = (viewportPx + (stripHeightPx - viewportPx) * p).roundToInt().coerceAtLeast(0)
    val alpha = if (p <= BLOOM_HOLD) 1f else 1f - (p - BLOOM_HOLD) / (1f - BLOOM_HOLD)
    return BloomGeometry(topPx = top, heightPx = height, alpha = alpha.coerceIn(0f, 1f))
}

/**
 * The full-bleed colour bloom of the owner's decision (redesign spec 10, answer 9.2). Every scan-state change
 * floods the screen with that state's `ExtendedColors` container colour and settles it back into the 28 dp
 * strip over [BLOOM_MS]. The owner reads the colour of the whole screen from across the room; filling that
 * screen with the inventory would otherwise have cost exactly that signal (§7's first loss, now withdrawn).
 *
 * It paints and nothing else — no pointer modifier — so every control under it stays tappable for the whole
 * 800 ms. It is drawn INSIDE the scan route, so the resolve sheet, which is hosted above the NavHost, stays
 * legible on top of the wash.
 *
 * [key] is the state's identity: a change of [key] is a state change. The FIRST composition never blooms —
 * arriving on Home is not an event — so the animation starts settled and only a later [key] re-runs it.
 */
@Composable
fun ScanStateBloom(
    color: Color,
    key: Any?,
    stripTopPx: Int,
    stripHeightPx: Int,
    modifier: Modifier = Modifier,
) {
    val progress = remember { Animatable(1f) }
    var seen by remember { mutableStateOf<Any?>(null) }
    LaunchedEffect(key) {
        if (seen == null) {
            seen = key
            return@LaunchedEffect
        }
        seen = key
        progress.snapTo(0f)
        progress.animateTo(1f, animationSpec = tween(durationMillis = BLOOM_MS, easing = LinearEasing))
    }
    Box(
        modifier =
            modifier.fillMaxSize().drawBehind {
                val g =
                    bloomGeometry(
                        progress = progress.value,
                        viewportPx = size.height.roundToInt(),
                        stripTopPx = stripTopPx,
                        stripHeightPx = stripHeightPx,
                    )
                if (g.alpha > 0f && g.heightPx > 0) {
                    drawRect(
                        color = color,
                        alpha = g.alpha,
                        topLeft = Offset(0f, g.topPx.toFloat()),
                        size = Size(size.width, g.heightPx.toFloat()),
                    )
                }
            },
    )
}

/** "~800 ms", verbatim from the owner's answer to 9.2. */
const val BLOOM_MS: Int = 800

/** The fraction of the run the wash is held at full opacity before it fades. */
const val BLOOM_HOLD: Float = 0.35f
