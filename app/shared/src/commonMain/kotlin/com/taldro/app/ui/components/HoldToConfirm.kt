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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.theme.extended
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
    minHeight: Dp = PRIMARY_TARGET_DP.dp,
    ringColor: Color = MaterialTheme.colorScheme.error,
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
                // The floor is a parameter, not a constant: a 34 dp row control (`COMPACT_TARGET_DP`) has to be
                // able to ask for less than a 56 dp bar button, and a hard-wired 56 dp here quietly won over
                // whatever the caller's own modifier asked for.
                .heightIn(min = minHeight)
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
                color = ringColor,
                modifier = Modifier.padding(end = 16.dp).align(Alignment.CenterEnd),
            )
        }
    }
}

/**
 * The label-only form, for a control whose whole body is one phrase (task 9's Stow banner was the first).
 *
 * PREFER THIS OVERLOAD FOR ANYTHING DESTRUCTIVE. The content overload draws exactly what it is handed, so a bare
 * `Text` inside it is a hold that looks like prose: "Delete forever" sat beside a perfectly ordinary "Restore"
 * link with no border, no tint and nothing to say it behaves differently — the user finds out it is a hold by
 * tapping it and having nothing happen. This one draws the outline, and [destructive] tints outline and label
 * `error`, so a hold looks like a hold *before* it is pressed.
 *
 * [dense] is the 34 dp row form (`COMPACT_TARGET_DP`): the same outline at `labelMedium` with tighter padding,
 * so a per-row Revoke/Remove/Delete forever still fits beside the name it acts on.
 *
 * [quiet] draws the edge in the hairline `--border` instead of the accent, for a hold that sits beside a control
 * it must not outweigh: a member row's **Remove** next to the role chip (design review r2, People). The label
 * keeps its red, so it still reads as destructive and still looks like a control before it is pressed.
 */
@Composable
fun HoldToConfirm(
    label: String,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
    dense: Boolean = false,
    quiet: Boolean = false,
) {
    HoldToConfirm(
        onConfirmed = onConfirm,
        modifier = modifier,
        enabled = enabled,
        minHeight = if (dense) COMPACT_TARGET_DP.dp else PRIMARY_TARGET_DP.dp,
        // The one red is spent on destructive actions only (theme.md section 1); any other hold fills in ink.
        ringColor = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
    ) {
        // Not an `OutlinedButton`. The parent owns the gesture, so a button here has to be `enabled = false` to
        // let the press through — and Material then paints it with the *disabled* palette whatever the wrapper's
        // own `enabled` says, which makes an available hold-to-confirm indistinguishable from an unavailable one.
        // Task 9's Stow banner is the first caller that composes it both ways, so the outline is drawn here and
        // takes its colours from `enabled`. A Surface consumes no pointer input.
        val accent = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
        val content =
            if (enabled) {
                accent
            } else {
                MaterialTheme.extended.disabledForeground
            }
        // The secondary variant's edge (theme.md section 3): 1.5 dp of ink, or of `error` for a destructive
        // hold, where the red is the second signal after the word.
        val edge =
            when {
                quiet -> MaterialTheme.extended.border
                destructive -> accent
                else -> MaterialTheme.colorScheme.onSurface
            }
        Surface(
            color = Color.Transparent,
            contentColor = content,
            border =
                if (enabled) {
                    BorderStroke(if (quiet) 1.dp else OUTLINE_DP.dp, edge)
                } else {
                    BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = DISABLED_EDGE_ALPHA))
                },
            // The `md` radius, not a pill: docs/design-tokens.md, Radius — "never a pill on anything that holds
            // text — a pill hides where the text starts". It comes from the theme so the value lives in one place.
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier =
                    Modifier.fillMaxWidth().padding(
                        horizontal = if (dense) 12.dp else 16.dp,
                        vertical = if (dense) 4.dp else 10.dp,
                    ),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    label,
                    style = if (dense) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

/**
 * How wide a hold control inside a ROW may get, so the words beside it always have room.
 *
 * Both overloads above fill their own width, and a `Row` measures an unweighted child against the whole
 * remaining width before it gives the weighted ones what is left. So an unbounded hold beside a `weight(1f)`
 * text column takes the entire row, the column measures at ZERO, and every word in it wraps one character to a
 * line -- the token list's Revoke did it first (`TokensBlockTest` caught it), and the item screen's property
 * Remove did it again in 0.13.0: "Hyundai" one letter per line, with its key drawn over it.
 *
 * Every per-row hold clamps to this: `TokenRow`'s Revoke, `RemoveControl` (a property row and a tag row) and a
 * member row's Remove. The clamp has to be at least as wide as the longest WORD of the label it holds, or the
 * wrap lands inside a word -- which is why `ThreadRowView`'s "Delete this conversation" has a wider one of its
 * own.
 */
const val ROW_ACTION_MAX_DP: Int = 132

/** Material 3's disabled content and outline opacities, so a disabled hold reads as the system's disabled. */
