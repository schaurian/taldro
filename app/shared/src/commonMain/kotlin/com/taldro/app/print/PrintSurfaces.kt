package com.taldro.app.print

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.taldro.app.api.generated.models.LabelContent
import com.taldro.app.ui.Tags
import com.taldro.app.vm.SendState

/** The item's print note (#420, decided question 24); a failure carries **Print again**. Nothing without a note. */
@Composable
fun ItemPrintNote(
    note: PrintNote?,
    onPrintAgain: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (note == null) return
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            note.text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).testTag(Tags.ITEM_PRINT_NOTE),
        )
        if (note is PrintNote.Failed) {
            TextButton(onClick = onPrintAgain, modifier = Modifier.testTag(Tags.ITEM_PRINT_AGAIN)) {
                Text(PrintCopy.PRINT_AGAIN)
            }
        }
    }
}

/**
 * **Send to <printer>** above the label sheet (#420, decided question 23): this print's content, name and size,
 * then one button. Nothing while the inventory has no printer.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SendToPanel(
    state: SendState,
    onContent: (LabelContent) -> Unit,
    onShowName: (Boolean) -> Unit,
    onLarge: (Boolean) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val printer = state.printer ?: return
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val content = state.content ?: printer.content
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                LabelContent.QR_AND_NUMBER to PrintCopy.CONTENT_QR_AND_NUMBER,
                LabelContent.QR_ONLY to PrintCopy.CONTENT_QR_ONLY,
                LabelContent.NUMBER_ONLY to PrintCopy.CONTENT_NUMBER_ONLY,
            ).forEach { (value, words) ->
                FilterChip(selected = content == value, onClick = { onContent(value) }, label = { Text(words) })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Switch(
                checked = state.showName ?: printer.showName,
                onCheckedChange = onShowName,
                modifier = Modifier.testTag(Tags.LABELS_SEND_SHOW_NAME),
            )
            Text(PrintCopy.SHOW_NAME)
            Switch(
                checked = state.large,
                onCheckedChange = onLarge,
                modifier = Modifier.testTag(Tags.LABELS_SEND_LARGE),
            )
            Text(PrintCopy.LARGE)
        }
        Button(
            onClick = onSend,
            enabled = !state.busy,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().testTag(Tags.LABELS_SEND_TO),
        ) { Text(PrintCopy.sendTo(printer.name)) }
        state.sent?.let { n ->
            Text(PrintCopy.sentCount(n, printer.name), modifier = Modifier.testTag(Tags.LABELS_SEND_SENT))
        }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}
