package com.taldro.app.print

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.taldro.app.api.generated.models.LabelContent
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ToggleRow
import com.taldro.app.ui.theme.extended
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
            // Live: the note changes on its own as the print goes out, fails, or is sent again.
            modifier =
                Modifier
                    .weight(
                        1f,
                    ).testTag(Tags.ITEM_PRINT_NOTE)
                    .semantics { liveRegion = LiveRegionMode.Polite },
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
 * then one button. A printer chooser above them when there is more than one. Nothing without a printer.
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
    onPrinter: (String) -> Unit = {},
) {
    val printer = state.printer ?: return
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // The chooser only when there is a choice (parity #5, the web's `Select`): the default is preselected.
        if (state.printers.size > 1) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.testTag(Tags.LABELS_SEND_PRINTER),
            ) {
                state.printers.forEach { p ->
                    FilterChip(selected = p.id == printer.id, onClick = { onPrinter(p.id) }, label = { Text(p.name) })
                }
            }
        }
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
        // Two rows rather than one: each switch is one control with its words (ToggleRow), and two of those
        // side by side do not fit a 360 dp phone at 200 % text.
        ToggleRow(
            label = PrintCopy.SHOW_NAME,
            checked = state.showName ?: printer.showName,
            onCheckedChange = onShowName,
            tag = Tags.LABELS_SEND_SHOW_NAME,
        )
        ToggleRow(
            label = PrintCopy.LARGE,
            checked = state.large,
            onCheckedChange = onLarge,
            tag = Tags.LABELS_SEND_LARGE,
        )
        Button(
            onClick = onSend,
            enabled = !state.busy,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().testTag(Tags.LABELS_SEND_TO),
        ) { Text(PrintCopy.sendTo(printer.name)) }
        state.sent?.let { n ->
            Text(
                PrintCopy.sentCount(n, printer.name),
                modifier =
                    Modifier.testTag(Tags.LABELS_SEND_SENT).semantics {
                        liveRegion =
                            LiveRegionMode.Polite
                    },
            )
        }
        state.error?.let { PrintError(it) }
    }
}

/**
 * A print failure (docs/design/monochrome.md section 5): the `--popover` ground with a 1 dp `--border` edge, a
 * 4 dp `--destructive` bar on the leading edge, a circle-alert glyph in `--destructive` and the words in
 * `--foreground`. The red is never the only signal: the glyph and the sentence say it too. [tag] lands on the
 * text, which is also the polite live region, so a screen reader hears the failure when it appears.
 */
@Composable
internal fun PrintError(
    message: String,
    modifier: Modifier = Modifier,
    tag: String? = null,
) {
    val red = MaterialTheme.colorScheme.error
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.extended.border),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(Modifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.fillMaxHeight().width(ERROR_BAR_DP.dp).background(red))
            CircleAlert(red, Modifier.padding(start = 12.dp).size(ERROR_GLYPH_DP.dp))
            Text(
                text = message,
                color = MaterialTheme.colorScheme.onSurface,
                modifier =
                    Modifier
                        .weight(1f)
                        .padding(12.dp)
                        .then(if (tag != null) Modifier.testTag(tag) else Modifier)
                        .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

/** lucide `CircleAlert` on its 24-unit grid: a ring, a bar and a dot, stroked 2 units. Decorative: the words carry it. */
@Composable
private fun CircleAlert(
    ink: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val unit = size.minDimension / GLYPH_GRID
        val stroke = 2f * unit
        drawCircle(ink, radius = 10f * unit, style = Stroke(stroke))
        drawLine(ink, Offset(12f * unit, 8f * unit), Offset(12f * unit, 12f * unit), stroke, StrokeCap.Round)
        drawCircle(ink, radius = stroke / 2f, center = Offset(12f * unit, 16f * unit))
    }
}

private const val ERROR_BAR_DP = 4
private const val ERROR_GLYPH_DP = 20
private const val GLYPH_GRID = 24f
