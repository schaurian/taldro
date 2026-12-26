package com.taldro.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.taldro.app.tape.RowId
import com.taldro.app.tape.TapeRow
import com.taldro.app.ui.Tags

/** "3 changes this session"; tapping expands the whole Tape with per-row Undo / Retry / Open (4.3). */
@Composable
fun TapeStrip(
    rows: List<TapeRow>,
    count: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    onUndo: (RowId) -> Unit,
    onRetry: (RowId) -> Unit,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = tapeCountLine(count),
            style = MaterialTheme.typography.bodyLarge,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = SECONDARY_TARGET_DP.dp)
                    .padding(8.dp)
                    .clickable(onClick = onToggle)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag(Tags.SCAN_TAPE_STRIP),
        )
        if (expanded) {
            // Lazy and bounded: a Stow session runs to hundreds of rows, and the expanded strip is the only
            // way to Undo / Retry / Open one. A plain Column here composes every row — each with its own
            // `AsyncImage` — in one pass, and every row past the fold is clipped by whatever bounds the
            // caller, with its actions unreachable. `TAPE_EXPANDED_MAX_DP` bounds it even when the caller
            // hands it an unbounded height; `ScanScreen` also gives it the space between status and thumb bar.
            LazyColumn(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = TAPE_EXPANDED_MAX_DP.dp),
            ) {
                itemsIndexed(rows, key = { _, row -> row.id.value }) { index, row ->
                    TapeRowView(row, index, onUndo, onRetry, onOpen)
                }
            }
        }
    }
}

/** The expanded strip never takes more than this, whatever the caller's constraints (3.3). */
const val TAPE_EXPANDED_MAX_DP: Int = 240

/** The strip's line, counted in English: "1 change", never "1 changes" (app sweep 2, #10). */
fun tapeCountLine(count: Int): String = "$count ${if (count == 1) "change" else "changes"} this session"
