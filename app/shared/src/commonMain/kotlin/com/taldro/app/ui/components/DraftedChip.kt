package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.taldro.app.ai.AiCopy
import com.taldro.app.ui.icons.TaldroIcons

/**
 * The "drafted" mark, and its undo, as ONE control beside the field it belongs to.
 *
 * `ui/web/src/ai/DraftedChip.tsx`, which replaced the same two-things-for-one-thought on that client: before
 * this, the mark was a word ([DraftedMark]) and the way to drop a drafted value was to select the box and empty
 * it by hand. "The model wrote this and I do not want it" is one thought, so it is one control.
 *
 * A WORD and a dismiss, never a tint. Status in this app is never carried by colour alone, and a chip that only
 * tinted the field would say nothing to a screen reader and nothing to anyone who cannot tell one grey from another.
 * The container is the same `--muted` grey [DraftedMark] uses, so the form has one chip language
 * rather than two.
 *
 * **Its width is bounded, and that is load-bearing.** It sits in a `Row` beside a `weight(1f)` text field, and a
 * `Row` measures an unweighted child against the whole remaining width before it gives the weighted ones what is
 * left -- which in 0.13.0 left the item screen's property rows rendering "Hyundai" one letter per line
 * (`ROW_ACTION_MAX_DP`, `RemoveControl`). The same bound, in the same place: in the control, so no caller can
 * compose it unbounded.
 *
 * [onClear] clears the VALUE and the MARK together; see `DraftViewModel.clearDraftedName`. A dismiss that took
 * only the mark off would be the worst of the two -- the person believes they rejected the draft, the field
 * still holds it, and **Add** saves a name nobody wrote.
 */
@Composable
fun DraftedChip(
    label: String,
    onClear: () -> Unit,
    tag: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        // A `--muted` chip with `--foreground` text (monochrome.md section 5): told apart by its word, not a tint.
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.small,
        modifier = modifier.widthIn(max = ROW_ACTION_MAX_DP.dp).testTag(tag),
    ) {
        Row(
            modifier = Modifier.padding(start = PAD_START_DP.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = AiCopy.MARK,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                // Weighted, so the 48 dp clear target is measured first and the word gives way at large font
                // scales; unweighted, the word took the chip's bounded width and squeezed the target to 38 dp.
                modifier = Modifier.weight(1f, fill = false),
            )
            // 48 dp, as every touch target: the 34 dp this had was under Android's minimum, and the chip
            // grows to hold it rather than the target shrinking to fit the chip.
            IconButton(
                onClick = onClear,
                modifier = Modifier.size(SECONDARY_TARGET_DP.dp),
            ) {
                Icon(
                    imageVector = TaldroIcons.Close,
                    contentDescription = AiCopy.draftedClear(label),
                    modifier = Modifier.size(ICON_DP.dp),
                )
            }
        }
    }
}

private const val PAD_START_DP = 8
private const val ICON_DP = 18
