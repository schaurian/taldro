package com.taldro.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private const val HOLD_PROBE_MS = 1_000L

/**
 * A destructive action (spec 3.3): press and hold for [holdMillis] while a ring fills. There are no confirmation
 * dialogs anywhere in this app. With touch exploration on, a double tap confirms instead, because a screen
 * reader consumes the long press.
 */
@Composable
fun HoldToConfirm(
    onConfirmed: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    holdMillis: Long = 600L,
    content: @Composable RowScope.() -> Unit,
) {
    val manager = LocalAccessibilityManager.current
    val exploring =
        (
            manager?.calculateRecommendedTimeoutMillis(
                originalTimeoutMillis = HOLD_PROBE_MS,
                containsIcons = true,
                containsText = true,
                containsControls = true,
            ) ?: HOLD_PROBE_MS
        ) > HOLD_PROBE_MS
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Box(
        modifier =
            modifier
                .heightIn(min = 56.dp)
                .semantics(mergeDescendants = true) {
                    onClick(label = if (exploring) "Double tap to confirm" else "Hold to confirm") { false }
                }.pointerInput(enabled, exploring, holdMillis) {
                    if (!enabled) return@pointerInput
                    detectTapGestures(
                        onDoubleTap = { if (exploring) onConfirmed() },
                        onPress = {
                            if (exploring) {
                                tryAwaitRelease()
                            } else {
                                val fill =
                                    scope.launch {
                                        progress.animateTo(
                                            targetValue = 1f,
                                            animationSpec = tween(holdMillis.toInt(), easing = LinearEasing),
                                        )
                                    }
                                tryAwaitRelease()
                                fill.cancel()
                                val reached = progress.value >= 1f
                                scope.launch { progress.snapTo(0f) }
                                if (reached) onConfirmed()
                            }
                        },
                    )
                },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
        if (progress.value > 0f) {
            CircularProgressIndicator(
                progress = { progress.value },
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(end = 16.dp).align(Alignment.CenterEnd),
            )
        }
    }
}

/** The label-only form, for a bar button whose whole body is one word (task 9's Stow banner uses it). */
@Composable
fun HoldToConfirm(
    label: String,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    HoldToConfirm(onConfirmed = onConfirm, modifier = modifier, enabled = enabled) {
        OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
            Text(label)
        }
    }
}
