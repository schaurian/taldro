package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.api.generated.models.LabelContent
import com.taldro.app.print.PrintError
import com.taldro.app.print.SendToPanel
import com.taldro.app.print.printLabels
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.components.ScreenHeader
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.components.ToggleKind
import com.taldro.app.ui.components.ToggleRow
import com.taldro.app.ui.labels.LabelLayout
import com.taldro.app.ui.labels.LabelSheet
import com.taldro.app.ui.labels.Placed
import com.taldro.app.vm.LabelsUiState
import com.taldro.app.vm.LabelsViewModel
import com.taldro.app.vm.SendState

/**
 * The label sheet (spec "Printing"): a page-accurate preview, *start at label N* for a part-used sheet, and
 * **Print**, which hands the same model to `printLabels`. Nothing here draws paper — the preview and the PDF
 * both read `LabelLayout`, so the square on screen is the square that comes out.
 */
@Composable
fun LabelsScreen(
    vm: LabelsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val send by vm.send.collectAsStateWithLifecycle()
    LabelsScreen(
        state = state,
        onBack = onBack,
        onStartAt = vm::setStartAt,
        onPrint = { printLabels(state.labels, state.spec, PRINT_JOB) },
        onCreate = vm::load,
        onShowLogo = { vm.setSpec(state.spec.copy(showLogo = it)) },
        modifier = modifier,
        send = send,
        onSend =
            SendActions(
                content = vm::setSendContent,
                showName = vm::setSendShowName,
                large = vm::setSendLarge,
                send = vm::sendTo,
                printer = vm::setSendPrinter,
            ),
    )
}

/** The stateless half, so a Compose test can drive a full sheet, an empty one and a refusal without a server. */
@Composable
fun LabelsScreen(
    state: LabelsUiState,
    onBack: () -> Unit,
    onStartAt: (Int) -> Unit,
    onPrint: () -> Unit,
    modifier: Modifier = Modifier,
    onShowLogo: (Boolean) -> Unit = {},
    send: SendState = SendState(),
    onSend: SendActions = SendActions(),
    onCreate: () -> Unit = {},
) {
    val placed = LabelLayout.place(state.labels, state.spec)
    val pages: List<List<Placed>> =
        placed
            .groupBy { it.page }
            .entries
            .sortedBy { it.key }
            .map { it.value }
    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag(Tags.LABELS_ROOT),
    ) {
        ScreenHeader(
            title = title(state),
            backTag = Tags.LABELS_BACK,
            onBack = onBack,
            titleStyle = MaterialTheme.typography.headlineMedium,
        )
        state.error?.let { message ->
            PrintError(
                message = message,
                tag = Tags.LABELS_ERROR,
                modifier = Modifier.padding(horizontal = SHEET_GUTTER_DP.dp),
            )
        }
        // **Send to <printer>** (#420): the label printer beside the A4 sheet, above it; nothing without a printer.
        SendToPanel(
            state = send,
            onContent = onSend.content,
            onShowName = onSend.showName,
            onLarge = onSend.large,
            onSend = onSend.send,
            onPrinter = onSend.printer,
            modifier = Modifier.fillMaxWidth().padding(horizontal = SHEET_GUTTER_DP.dp),
        )
        // A part-used sheet is the normal case after the first print: the labels already peeled off are cells
        // this one has to skip, or every label lands on a hole.
        StartAtRow(state.spec.startAt, onStartAt)
        ToggleRow(
            label = "Show logo",
            checked = state.spec.showLogo,
            onCheckedChange = onShowLogo,
            tag = null,
            modifier = Modifier.padding(horizontal = SHEET_GUTTER_DP.dp),
            kind = ToggleKind.Checkbox,
        )
        LazyColumn(
            modifier = Modifier.weight(1f).padding(horizontal = SHEET_GUTTER_DP.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(pages.size) { index ->
                val cells = pages[index]
                LabelSheet(
                    placed = cells,
                    showLogo = state.spec.showLogo,
                    firstIndex = placed.indexOf(cells.first()),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        ThumbBar {
            // Opening the screen mints nothing (parity #2, the web's `started`): the tags are created only on
            // this press, which is the confirmation; Print replaces it once they are.
            if (!state.started) {
                Button(
                    onClick = onCreate,
                    shape = MaterialTheme.shapes.medium,
                    modifier =
                        Modifier.fillMaxWidth().heightIn(min = PRIMARY_TARGET_DP.dp).testTag(Tags.LABELS_CREATE),
                ) {
                    Text(makeLabels(state.count))
                }
            } else {
                Button(
                    onClick = onPrint,
                    enabled = state.labels.isNotEmpty() && !state.busy,
                    shape = MaterialTheme.shapes.medium,
                    modifier =
                        Modifier.fillMaxWidth().heightIn(min = PRIMARY_TARGET_DP.dp).testTag(Tags.LABELS_PRINT),
                ) {
                    Text("Print")
                }
            }
        }
    }
}

@Composable
private fun StartAtRow(
    startAt: Int,
    onStartAt: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = SHEET_GUTTER_DP.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Start at label $startAt",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f).testTag(Tags.LABELS_START_AT),
        )
        TextButton(
            onClick = { onStartAt(startAt - 1) },
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp),
        ) { Text("−") }
        TextButton(
            onClick = { onStartAt(startAt + 1) },
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp),
        ) { Text("+") }
    }
}

private fun title(state: LabelsUiState): String =
    when (if (state.started) state.labels.size else state.count) {
        0 -> "Labels"
        1 -> "1 label"
        else -> "${state.labels.size} labels"
    }

private const val PRINT_JOB = "taldro labels"

/** The screen gutter; every screen in this package keeps its own, private to the file. */
private const val SHEET_GUTTER_DP = 16

/** The **Send to** panel's four actions, one parameter so the stateless screen stays readable. */
data class SendActions(
    val content: (LabelContent) -> Unit = {},
    val showName: (Boolean) -> Unit = {},
    val large: (Boolean) -> Unit = {},
    val send: () -> Unit = {},
    val printer: (String) -> Unit = {},
)

/**
 * The press that mints the tags and draws the sheet, before **Print** (design review r2): it said "Create the tag"
 * under a title of "1 label". Not "Print", because it prints nothing yet. The web's `makeLabels` says the same.
 */
internal fun makeLabels(count: Int): String = if (count == 1) "Make 1 label" else "Make $count labels"
