package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.taldro.app.api.generated.models.DuplicateMatch
import com.taldro.app.ui.Tags
import com.taldro.app.ui.icons.TaldroIcons
import com.taldro.app.vm.AddedLine
import com.taldro.app.vm.DuplicateCopy

/**
 * "You may already have this" (#378): one quiet row per match, under the name. No alert colour and no live
 * region -- it is a hint, not a fault. Every word comes from [DuplicateCopy]. Public so the Robolectric
 * `DraftDuplicateRowTest` composes it without a view model.
 */
@Composable
@Suppress("LongParameterList") // One row's facts and its three gestures; none has a sane default.
fun DuplicateRow(
    match: DuplicateMatch,
    addCount: Int?,
    failed: Boolean,
    adding: Boolean,
    onOpen: () -> Unit,
    onAdd: (Int) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier.fillMaxWidth().testTag(Tags.DUP_ROW)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    DuplicateCopy.lead(match.signal),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = quiet,
                    modifier = Modifier.testTag(Tags.DUP_LEAD),
                )
                Text(
                    DuplicateCopy.where(match.name, match.path),
                    style = MaterialTheme.typography.bodyMedium,
                    color = quiet,
                    modifier = Modifier.testTag(Tags.DUP_WHERE),
                )
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(DISMISS_DP.dp).testTag(Tags.DUP_DISMISS)) {
                Icon(TaldroIcons.Close, contentDescription = DuplicateCopy.DISMISS, modifier = Modifier.size(18.dp))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onOpen, modifier = Modifier.testTag(Tags.DUP_OPEN)) { Text(DuplicateCopy.OPEN) }
            if (addCount != null) {
                TextButton(
                    onClick = { onAdd(addCount) },
                    enabled = !adding,
                    modifier = Modifier.testTag(Tags.DUP_ADD),
                ) { Text(DuplicateCopy.add(addCount)) }
            }
        }
        if (failed) {
            Text(
                DuplicateCopy.addFailed(match.name),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag(Tags.DUP_ADD_FAILED),
            )
        }
    }
}

/** The line on the item's screen after **Add n to it**, with **Undo** until it has been used (#378). */
@Composable
fun ItemAddedLine(
    line: AddedLine?,
    name: String,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (line == null) return
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            line.text(name),
            style = MaterialTheme.typography.bodyMedium,
            color =
                if (line.phase == AddedLine.Phase.UNDO_FAILED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            modifier = Modifier.weight(1f).testTag(Tags.ITEM_ADDED),
        )
        if (line.undoable) {
            TextButton(
                onClick = onUndo,
                enabled = line.phase == AddedLine.Phase.OFFERED,
                modifier = Modifier.testTag(Tags.ITEM_ADDED_UNDO),
            ) { Text(DuplicateCopy.UNDO) }
        }
    }
}

private const val DISMISS_DP = 40
