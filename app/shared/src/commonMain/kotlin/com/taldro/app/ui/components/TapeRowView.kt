package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.taldro.app.images.ImageRef
import com.taldro.app.tape.RowId
import com.taldro.app.tape.RowStatus
import com.taldro.app.tape.TapeRow
import com.taldro.app.tape.className
import com.taldro.app.ui.Tags

/**
 * One Tape row (4.3). **Undo** is composed on `Done` rows with effects and, labelled *Retry undo*, on a
 * retryable `UndoFailed`; **Retry** on a retryable `Failed`; neither on `Pending`, `Undoing`, `Undone` or
 * `Refused`. Every haptic has this visible twin.
 */
@Composable
fun TapeRowView(
    row: TapeRow,
    position: Int,
    onUndo: (RowId) -> Unit,
    onRetry: (RowId) -> Unit,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val status = row.status
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 6.dp).testTag(Tags.tapeRow(position)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = row.thumbUrl?.let { ImageRef(it) },
            contentDescription = null,
            modifier = Modifier.size(44.dp),
        )
        Column(modifier = Modifier.padding(horizontal = 12.dp)) {
            Text(text = row.label, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = status.className,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag(Tags.tapeRowStatus(position)),
            )
        }
        val undoable =
            (status == RowStatus.Done && row.effects.isNotEmpty()) ||
                (status as? RowStatus.UndoFailed)?.retryable == true
        if (undoable) {
            TextButton(
                onClick = { onUndo(row.id) },
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.tapeRowUndo(position)),
            ) {
                Text(if (status is RowStatus.UndoFailed) "Retry undo" else "Undo")
            }
        }
        if ((status as? RowStatus.Failed)?.retryable == true) {
            TextButton(
                onClick = { onRetry(row.id) },
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.tapeRowRetry(position)),
            ) {
                Text("Retry")
            }
        }
        row.itemId?.let { id ->
            TextButton(
                onClick = { onOpen(id) },
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.tapeRowOpen(position)),
            ) {
                Text("Open")
            }
        }
    }
}
