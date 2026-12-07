package com.taldro.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.api.generated.models.LabelContent
import com.taldro.app.api.generated.models.MediaSource
import com.taldro.app.api.generated.models.Pairing
import com.taldro.app.api.generated.models.PrintJob
import com.taldro.app.api.generated.models.Printer
import com.taldro.app.api.generated.models.PrinterAgent
import com.taldro.app.print.PrintCopy
import com.taldro.app.ui.components.COMPACT_TARGET_DP
import com.taldro.app.ui.components.EmptyState
import com.taldro.app.ui.components.ErrorLine
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.components.ScreenHeader
import com.taldro.app.ui.components.ToggleRow
import com.taldro.app.ui.icons.TaldroIcons
import com.taldro.app.ui.text.PrintersCopy
import com.taldro.app.ui.theme.extended
import com.taldro.app.vm.PrinterRemoval
import com.taldro.app.vm.PrintersUiState
import com.taldro.app.vm.PrintersViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** The printers screen's test tags, kept beside it rather than in the shared `Tags` table. */
object PrintersTags {
    /** The hub's "Printers" tile → `PrintersRoute`. */
    const val HUB_TILE = "hub.printers"
    const val ROOT = "printers.root"
    const val BACK = "printers.back"
    const val EMPTY = "printers.empty"
    const val ERROR = "printers.error"
    const val ERROR_CODE = "printers.errorCode"
    const val ADD = "printers.add"
    const val PAIRING = "printers.pairing"
    const val PAIRING_COMMAND = "printers.pairingCommand"

    fun printer(id: String) = "printers.printer.$id"

    fun name(id: String) = "printers.name.$id"

    fun saveName(id: String) = "printers.saveName.$id"

    fun makeDefault(id: String) = "printers.makeDefault.$id"

    fun test(id: String) = "printers.test.$id"

    fun remove(id: String) = "printers.remove.$id"

    fun confirm(id: String) = "printers.confirm.$id"

    fun keep(id: String) = "printers.keep.$id"

    fun jobs(id: String) = "printers.jobs.$id"

    fun cancelAll(id: String) = "printers.cancelAll.$id"

    fun cancelJob(id: String) = "printers.cancelJob.$id"

    fun agent(id: String) = "printers.agent.$id"

    fun removeAgent(id: String) = "printers.removeAgent.$id"

    fun use(queue: String) = "printers.use.$queue"
}

/**
 * Inventory › Printers, the web's `PrintersPage` (#420) on the phone: **Add printer** and its pairing code, each
 * printer as a card -- its badges, the labels loaded, its name, what goes on the label, Show name, Test print,
 * Remove printer and its waiting labels -- and each agent's unused queues. Owners manage; every member may look,
 * and an editor may cancel a waiting label (the server's own roles).
 *
 * One difference from the web, deliberately: **Remove printer** and **Remove agent** ask first, in place on the
 * card, because both take their waiting labels with them and a removed agent stops printing at once.
 */
@Composable
fun PrintersScreen(
    vm: PrintersViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    PollWhileResumed(vm)
    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag(PrintersTags.ROOT),
    ) {
        ScreenHeader(
            title = PrintCopy.PRINTERS_TITLE,
            backTag = PrintersTags.BACK,
            onBack = onBack,
            titleStyle = MaterialTheme.typography.headlineMedium,
        )
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                // A bottom margin of its own: the last card's buttons should not sit on the gesture bar's edge.
                .padding(start = GUTTER_DP.dp, end = GUTTER_DP.dp, top = 8.dp, bottom = BOTTOM_MARGIN_DP.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PrintersBody(state, vm)
        }
    }
}

@Composable
private fun PrintersBody(
    state: PrintersUiState,
    vm: PrintersViewModel,
) {
    state.error?.let { error ->
        ErrorLine(
            error = error,
            message = state.errorMessage,
            tag = PrintersTags.ERROR,
            codeTag = PrintersTags.ERROR_CODE,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (!state.loaded) {
        Text(
            PrintersCopy.LOADING,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (state.isEmpty) {
        // The web's one sentence, split at its first full stop into the panel's title and body.
        val (title, body) = PrintCopy.PRINTERS_EMPTY.split(". ", limit = 2).let { "${it[0]}." to it.getOrNull(1) }
        EmptyState(title = title, body = body, modifier = Modifier.testTag(PrintersTags.EMPTY))
    }
    if (state.isOwner) {
        // The one primary of the view (theme.md section 5): filled teal.
        Button(
            onClick = vm::pair,
            enabled = !state.busy,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(PrintersTags.ADD),
        ) { Text(PrintCopy.ADD_PRINTER) }
    }
    val pairing = state.pairing
    if (state.isOwner && pairing != null) PairingCard(pairing)
    state.printers.forEach { p -> PrinterCard(p, state, vm) }
    state.agents.forEach { a -> AgentCard(a, state, vm) }
}

/** The web's 10 s `refetchInterval`, only while this screen is the one in front. */
@Composable
private fun PollWhileResumed(vm: PrintersViewModel) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(vm, lifecycle) {
        lifecycle.currentStateFlow.collectLatest { current ->
            if (current == Lifecycle.State.RESUMED) {
                while (true) {
                    delay(PrintersViewModel.POLL_MS)
                    vm.refresh()
                }
            }
        }
    }
}

/** A card (theme.md section 7): `--card` with a 1 dp `--border` edge at the 16 radius. */
@Composable
private fun Card(
    tag: String,
    content: @Composable () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.extended.border),
        modifier = Modifier.fillMaxWidth().testTag(tag),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable
private fun PairingCard(pairing: Pairing) {
    Card(PrintersTags.PAIRING) {
        Text(
            PrintCopy.PAIRING_TITLE,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        Text(PrintCopy.PAIRING_HELP, style = MaterialTheme.typography.bodyMedium)
        SelectionContainer {
            Text(
                PrintCopy.pairCommand(pairing.apiUrl, pairing.code),
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodyMedium,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.medium)
                        .padding(12.dp)
                        .testTag(PrintersTags.PAIRING_COMMAND),
            )
        }
        if (pairing.apiUrl == null) {
            Text(
                PrintCopy.PAIRING_NO_URL,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PrinterCard(
    p: Printer,
    state: PrintersUiState,
    vm: PrintersViewModel,
) {
    val owner = state.isOwner
    Card(PrintersTags.printer(p.id)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                p.name,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            if (owner && !p.isDefault) {
                TextButton(
                    onClick = { vm.makeDefault(p.id) },
                    enabled = !state.busy,
                    shape = MaterialTheme.shapes.medium,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.heightIn(min = COMPACT_TARGET_DP.dp).testTag(PrintersTags.makeDefault(p.id)),
                ) { Text(PrintCopy.MAKE_DEFAULT, style = MaterialTheme.typography.labelMedium) }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (p.isDefault) {
                Badge(
                    PrintCopy.DEFAULT_BADGE,
                    MaterialTheme.colorScheme.primaryContainer,
                    MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Presence(p.online)
        }
        MediaLine(p, owner)
        if (owner && (p.media == null || p.mediaSource == MediaSource.MANUAL)) {
            MediaChoice(p, enabled = !state.busy) { media -> vm.setManualMedia(p.id, media) }
        }
        if (p.media != null && !p.fits) {
            Text(
                PrintCopy.TOO_SMALL,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (owner) PrinterSettings(p, state, vm)
        val jobs = state.jobs[p.id].orEmpty()
        if (jobs.isNotEmpty()) Jobs(p.id, jobs, state, vm)
    }
}

@Composable
private fun MediaLine(
    p: Printer,
    owner: Boolean,
) {
    val media = p.media
    val source = p.mediaSource
    // Unknown media is asked once: an owner gets the question as the choice's label instead (the web's rule).
    if ((media != null && source != null) || !owner) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                PrintCopy.MEDIA_LABEL,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                if (media != null && source != null) PrintCopy.mediaLine(media, source) else PrintCopy.MEDIA_QUESTION,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** The web's `MediaChoice` select, as radio rows in place: the stocks and **Other size**, which clears it. */
@Composable
private fun MediaChoice(
    p: Printer,
    enabled: Boolean,
    onChange: (com.taldro.app.api.generated.models.Media?) -> Unit,
) {
    val current = PrintCopy.stockOf(p.manualMedia)
    var open by remember(p.id) { mutableStateOf(false) }
    Text(PrintCopy.MEDIA_QUESTION, style = MaterialTheme.typography.labelLarge)
    OutlinedButton(
        onClick = { open = !open },
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth().heightIn(min = SECONDARY_TARGET_DP.dp),
    ) {
        Text(
            current?.label ?: PrintCopy.MEDIA_OTHER,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
        )
        Icon(TaldroIcons.Chevron, contentDescription = null, modifier = Modifier.size(20.dp))
    }
    if (open) {
        PrintCopy.STOCKS.forEach { stock ->
            ChoiceRow(stock.label, selected = current?.id == stock.id, enabled = enabled) {
                open = false
                onChange(stock.media)
            }
        }
        ChoiceRow(PrintCopy.MEDIA_OTHER, selected = current == null, enabled = enabled) {
            open = false
            onChange(null)
        }
    }
}

@Composable
private fun ChoiceRow(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = SECONDARY_TARGET_DP.dp)
            .selectable(selected = selected, enabled = enabled, onClick = onClick, role = Role.RadioButton),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Unchecked: the `--input` control edge; checked: the foreground, as InventoryPickSheet draws it.
        RadioButton(
            selected = selected,
            onClick = null,
            enabled = enabled,
            colors =
                RadioButtonDefaults.colors(
                    selectedColor = MaterialTheme.colorScheme.onSurface,
                    unselectedColor = MaterialTheme.colorScheme.outline,
                ),
        )
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 8.dp))
    }
}

private val CONTENTS =
    listOf(
        LabelContent.QR_AND_NUMBER to PrintCopy.CONTENT_QR_AND_NUMBER,
        LabelContent.QR_ONLY to PrintCopy.CONTENT_QR_ONLY,
        LabelContent.NUMBER_ONLY to PrintCopy.CONTENT_NUMBER_ONLY,
    )

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PrinterSettings(
    p: Printer,
    state: PrintersUiState,
    vm: PrintersViewModel,
) {
    NameField(p, state.busy, vm)
    Text(PrintCopy.CONTENT_LABEL, style = MaterialTheme.typography.labelLarge)
    CONTENTS.forEach { (content, label) ->
        ChoiceRow(label, selected = p.content == content, enabled = !state.busy) {
            if (p.content != content) vm.setContent(p.id, content)
        }
    }
    ToggleRow(
        label = PrintCopy.SHOW_NAME,
        checked = p.showName,
        onCheckedChange = { vm.setShowName(p.id, it) },
        tag = null,
        enabled = !state.busy,
    )
    val removing = state.removal as? PrinterRemoval.OfPrinter
    if (removing?.id == p.id) {
        ConfirmRemoval(
            p.id,
            PrintersCopy.confirmRemovePrinter(p.name),
            PrintCopy.REMOVE_PRINTER,
            vm::confirmRemoval,
            vm::dismissRemoval,
        )
    } else {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Secondary (theme.md section 5): the 1.5 dp foreground edge, no fill.
            val canTest = p.fits && !state.busy
            OutlinedButton(
                onClick = { vm.testPrint(p.id) },
                enabled = canTest,
                shape = MaterialTheme.shapes.medium,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                border = accountOutlineBorder(enabled = canTest),
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(PrintersTags.test(p.id)),
            ) { Text(PrintCopy.TEST_PRINT) }
            DestructiveInline(PrintCopy.REMOVE_PRINTER, !state.busy, PrintersTags.remove(p.id)) {
                vm.askRemovePrinter(p.id)
            }
        }
    }
}

/**
 * The name, saved by **Save name** or the keyboard's Done, trimmed, and only when it changed. Not on leaving the
 * field as the web does: on a phone the field keeps its focus while the next control is tapped, so a save on
 * focus loss raced that control's own write and one of the two was dropped. Keyed by the printer's id and its
 * name, so the 10 s refetch does not reset what is being typed.
 */
@Composable
private fun NameField(
    p: Printer,
    busy: Boolean,
    vm: PrintersViewModel,
) {
    var name by remember(p.id, p.name) { mutableStateOf(p.name) }
    val focus = LocalFocusManager.current
    val dirty = name.trim().isNotEmpty() && name.trim() != p.name
    val save = {
        focus.clearFocus()
        vm.rename(p.id, name)
    }
    OutlinedTextField(
        value = name,
        onValueChange = { name = it.take(PrintersViewModel.MAX_NAME_LENGTH) },
        label = { Text(PrintCopy.NAME_LABEL) },
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { save() }),
        modifier = Modifier.fillMaxWidth().testTag(PrintersTags.name(p.id)),
    )
    if (dirty) {
        OutlinedButton(
            onClick = save,
            enabled = !busy,
            shape = MaterialTheme.shapes.medium,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
            border = accountOutlineBorder(enabled = !busy),
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(PrintersTags.saveName(p.id)),
        ) { Text(PrintersCopy.SAVE_NAME) }
    }
}

@Composable
private fun Jobs(
    printerId: String,
    jobs: List<PrintJob>,
    state: PrintersUiState,
    vm: PrintersViewModel,
) {
    Column(Modifier.fillMaxWidth().testTag(PrintersTags.jobs(printerId))) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                PrintCopy.WAITING_JOBS,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            if (state.isOwner) {
                Ghost(PrintCopy.CANCEL_ALL, !state.busy, PrintersTags.cancelAll(printerId)) { vm.cancelAll(printerId) }
            }
        }
        jobs.forEach { job ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.heightIn(min = COMPACT_TARGET_DP.dp),
            ) {
                Text(
                    job.itemName ?: PrintCopy.TEST_PRINT,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
                if (state.canEdit) {
                    Ghost(PrintCopy.CANCEL, !state.busy, PrintersTags.cancelJob(job.id)) { vm.cancelJob(job.id) }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgentCard(
    agent: PrinterAgent,
    state: PrintersUiState,
    vm: PrintersViewModel,
) {
    Card(PrintersTags.agent(agent.id)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                PrintersCopy.agentLine(agent.name, agent.version),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            Presence(agent.online)
        }
        agent.queues.filter { it.printerId == null }.forEach { q ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    PrintersCopy.queueLine(q.queue, q.makeModel),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
                if (state.isOwner) {
                    OutlinedButton(
                        onClick = { vm.usePrinter(agent.id, q.queue) },
                        enabled = !state.busy,
                        shape = MaterialTheme.shapes.medium,
                        colors =
                            ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.onSurface,
                            ),
                        border = accountOutlineBorder(enabled = !state.busy),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.heightIn(min = COMPACT_TARGET_DP.dp).testTag(PrintersTags.use(q.queue)),
                    ) { Text(PrintCopy.USE_PRINTER, style = MaterialTheme.typography.labelMedium) }
                }
            }
        }
        if (state.isOwner) {
            val removing = state.removal as? PrinterRemoval.OfAgent
            if (removing?.id == agent.id) {
                ConfirmRemoval(
                    agent.id,
                    PrintersCopy.confirmRemoveAgent(agent.name),
                    PrintCopy.REMOVE_AGENT,
                    vm::confirmRemoval,
                    vm::dismissRemoval,
                )
            } else {
                DestructiveInline(PrintCopy.REMOVE_AGENT, !state.busy, PrintersTags.removeAgent(agent.id)) {
                    vm.askRemoveAgent(agent.id)
                }
            }
        }
    }
}

/**
 * The confirmation in place on the card: the sentence, a filled red confirm (theme.md section 5) and **Keep**.
 *
 * It SCROLLS ITSELF INTO VIEW when it appears. The agent card is the last thing on the screen, so its Remove
 * agent sat at the bottom edge, and the sentence and buttons it turned into were composed below the fold: on a
 * small phone the red confirm landed under the gesture bar and a tap missed it (lane L3's testing). Asking the
 * scrolling parent for the whole block, one frame after it is laid out, puts both buttons on screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConfirmRemoval(
    id: String,
    sentence: String,
    action: String,
    onConfirm: () -> Unit,
    onKeep: () -> Unit,
) {
    val bring = remember { BringIntoViewRequester() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val below = with(LocalDensity.current) { BELOW_CONFIRM_DP.dp.toPx() }
    LaunchedEffect(id) {
        // The first frame lays the block out; asking before that finds nothing to bring.
        withFrameNanos { }
        // The block AND what is under it -- the card's bottom padding and the screen's bottom margin -- so the
        // buttons do not land flush on the bottom edge with the card cut off under them (run fp27d, 2026-12-07).
        bring.bringIntoView(Rect(0f, 0f, size.width.toFloat(), size.height + below))
    }
    Column(
        Modifier.fillMaxWidth().onSizeChanged { size = it }.bringIntoViewRequester(bring),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ConfirmRemovalBody(id, sentence, action, onConfirm, onKeep)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConfirmRemovalBody(
    id: String,
    sentence: String,
    action: String,
    onConfirm: () -> Unit,
    onKeep: () -> Unit,
) {
    Text(sentence, style = MaterialTheme.typography.bodyMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = onConfirm,
            shape = MaterialTheme.shapes.medium,
            colors =
                ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(PrintersTags.confirm(id)),
        ) { Text(action) }
        TextButton(
            onClick = onKeep,
            shape = MaterialTheme.shapes.medium,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(PrintersTags.keep(id)),
        ) { Text(PrintersCopy.KEEP) }
    }
}

/** Destructive inline (theme.md section 5): ghost with red text AND the trash glyph. */
@Composable
private fun DestructiveInline(
    label: String,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(tag),
    ) {
        Icon(TaldroIcons.Trash, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(label, modifier = Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun Ghost(
    label: String,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
        modifier = Modifier.heightIn(min = COMPACT_TARGET_DP.dp).testTag(tag),
    ) { Text(label, style = MaterialTheme.typography.labelMedium) }
}

/** A tonal chip (theme.md section 6) at the 6 dp chip radius. */
@Composable
private fun Badge(
    text: String,
    container: Color,
    content: Color,
    leading: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier
            .background(container, MaterialTheme.shapes.extraSmall)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        leading?.invoke()
        Text(text, style = MaterialTheme.typography.labelMedium, color = content)
    }
}

/** Online / Offline: a solid green dot for on, a hollow `--input` ring for off, the word beside it (section 7). */
@Composable
private fun Presence(online: Boolean) {
    val ext = MaterialTheme.extended
    val container = if (online) ext.liveContainer else MaterialTheme.colorScheme.surfaceVariant
    val content = if (online) ext.onLiveContainer else MaterialTheme.colorScheme.onSurfaceVariant
    val ring = MaterialTheme.colorScheme.outline
    Badge(if (online) PrintCopy.ONLINE else PrintCopy.OFFLINE, container, content) {
        Box(
            Modifier
                .size(8.dp)
                .let { if (online) it.background(ext.live, CircleShape) else it.border(1.5.dp, ring, CircleShape) },
        )
    }
}

private const val GUTTER_DP = 16
private const val BOTTOM_MARGIN_DP = 24

/** Under the removal confirm: the card's 16 dp padding, then the screen's bottom margin. */
const val BELOW_CONFIRM_DP = 16 + BOTTOM_MARGIN_DP
