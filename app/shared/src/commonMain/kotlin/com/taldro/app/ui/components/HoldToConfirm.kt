package com.taldro.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
 * reader consumes the long press (spec 10) — and that exception is scoped to touch exploration: everywhere else
 * the hold is the only way to confirm, so no single tap and no single injected click can fire the action.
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
                    // The click action exists only where the spec grants the exception: touch exploration on
                    // (10), where a screen reader consumes the long press and TalkBack's activation gesture —
                    // a double tap on the focused control — arrives as this action. Advertised *and* handled,
                    // because returning false told assistive technology the action was not performed, which
                    // left a screen reader with a control it could announce and not use.
                    //
                    // Outside touch exploration there is deliberately no click action at all. Advertising one
                    // that confirms would let a destructive action fire on a single tap or a single injected
                    // click, which is the one thing 3.3's 600 ms hold exists to prevent; advertising one that
                    // refuses is the announce-but-cannot-use bug again. So the hold is the only way in, and
                    // `HoldToConfirmActivationTest` pins all four corners of that matrix.
                    if (enabled && exploring) {
                        onClick(label = "Double tap to confirm") {
                            onConfirmed()
                            true
                        }
                    }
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
        // Not an `OutlinedButton`. The parent owns the gesture, so a button here has to be `enabled = false` to
        // let the press through — and Material then paints it with the *disabled* palette whatever the wrapper's
        // own `enabled` says, which makes an available hold-to-confirm indistinguishable from an unavailable one.
        // Task 9's Stow banner is the first caller that composes it both ways, so the outline is drawn here and
        // takes its colours from `enabled`. A Surface consumes no pointer input.
        val content =
            if (enabled) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = DISABLED_CONTENT_ALPHA)
            }
        Surface(
            color = Color.Transparent,
            contentColor = content,
            border =
                BorderStroke(
                    1.dp,
                    if (enabled) {
                        MaterialTheme.colorScheme.outline
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = DISABLED_OUTLINE_ALPHA)
                    },
                ),
            // The `md` radius, not a pill: docs/design-tokens.md, Radius — "never a pill on anything that holds
            // text — a pill hides where the text starts". It comes from the theme so the value lives in one place.
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** Material 3's disabled content and outline opacities, so a disabled hold reads as the system's disabled. */
private const val DISABLED_CONTENT_ALPHA = 0.38f
private const val DISABLED_OUTLINE_ALPHA = 0.12f
