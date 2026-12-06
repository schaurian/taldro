package com.taldro.app.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.taldro.app.ai.AiCopy

/**
 * The word beside every field a draft wrote.
 *
 * A WORD, and not a tint: state is never carried by colour alone, and "a machine wrote this and you have not
 * touched it" is the one thing a person correcting this form has to be able to see at a glance. It disappears
 * the moment the field is edited, so it is always true.
 */
@Composable
fun DraftedMark(
    tag: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        // A `--muted` chip with `--foreground` text (monochrome.md section 5): told apart by its word, not a tint.
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.small,
        modifier = modifier.testTag(tag),
    ) {
        Text(
            text = AiCopy.MARK,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = PAD_H_DP.dp, vertical = PAD_V_DP.dp),
        )
    }
}

/**
 * The same fact, for a screen reader: the chip beside a text field is a sibling node, and a reader moving
 * through the form by field would never reach it. `stateDescription` puts the word on the FIELD itself.
 */
fun Modifier.draftedField(drafted: Boolean): Modifier =
    if (drafted) this.semantics { stateDescription = AiCopy.MARK } else this

private const val PAD_H_DP = 6
private const val PAD_V_DP = 2
