package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.taldro.app.ai.AiCopy
import com.taldro.app.api.generated.models.ItemDto

/**
 * One row of the "Also matching by meaning" section: a [LocateRow], and under it the WORD
 * `AiCopy.MEANING_MARK`.
 *
 * The mark is a word and never a tint. This app's rule is that state is never carried by colour alone, and
 * "this row is here because a model thought it was close in meaning" is exactly the kind of claim somebody has
 * to be able to read rather than infer from a shade of the background.
 */
@Composable
@Suppress("LongParameterList")
fun MeaningRow(
    item: ItemDto,
    locate: LocateLine,
    rowTag: String,
    markTag: String,
    enterTag: String,
    onOpen: () -> Unit,
    onEnter: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        LocateRow(
            item = item,
            locate = locate,
            rowTag = rowTag,
            enterTag = enterTag,
            onOpen = onOpen,
            onEnter = onEnter,
        )
        Text(
            AiCopy.MEANING_MARK,
            Modifier.padding(start = MARK_INSET_DP.dp).testTag(markTag),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Lines the mark up under the name rather than under the photograph: [LocateRow]'s square plus its gap. */
private const val MARK_INSET_DP = 84
