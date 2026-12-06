package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.taldro.app.job.RefusalReason
import com.taldro.app.net.TaldroError
import com.taldro.app.scan.BoxRef
import com.taldro.app.scan.ScanState
import com.taldro.app.tape.RowEffect
import com.taldro.app.tape.RowId
import com.taldro.app.tape.RowStatus
import com.taldro.app.tape.TapeRow
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.HoldToConfirm
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.TapeRowView
import com.taldro.app.ui.components.ThumbBar

/**
 * Spec 4.3, Stow: a sticky header with the box name and its ancestor path, the running count, this session's
 * rows newest first with an inline rename field on rows that created an item, the banner slot, and **Done** in
 * the thumb zone. Every mutating control is composed only for an editor — Stow cannot be entered as a viewer,
 * so the panel does not re-check the role; it is the sheet's `stowInto` that is hidden (task 8).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun StowPanel(
    state: ScanState.Stowing,
    rows: List<TapeRow>,
    count: Int,
    queued: Boolean,
    renameError: TaldroError?,
    holderName: (String) -> String?,
    onDone: () -> Unit,
    onUndo: (RowId) -> Unit,
    onRetry: (RowId) -> Unit,
    onOpen: (String) -> Unit,
    onRename: (RowId, String) -> Unit,
    onSwitch: (String) -> Unit,
    onDirtyChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    // The banner names the newest foreign refusal of this session — the same row the pipeline resubmits (5.9).
    val foreign =
        remember(rows) {
            rows.firstNotNullOfOrNull { row ->
                (((row.status as? RowStatus.Refused)?.reason) as? RefusalReason.Foreign)?.let { row to it }
            }
        }
    // Which rows compose a rename field at all: quick-created by this session and settled on `Done` (4.3). The
    // set answers that question in both places it is asked — the lazy item below and the dirty state here — so
    // the field a row shows and the field the panel counts can never drift apart.
    val renameable =
        remember(rows) {
            rows
                .filter { row -> row.status == RowStatus.Done && row.effects.any { it is RowEffect.Created } }
                .mapTo(mutableSetOf()) { it.id.value }
        }
    // Which rows' rename fields hold text the user has neither saved nor cleared. It lives here and not inside
    // the lazy item because `LazyColumn` disposes a row that scrolls out of the viewport: a field that reported
    // itself clean on that dispose would release a scan queued behind it — 5.9 makes saving or clearing the
    // field the only two releases, and the `discard` counter below exists precisely to keep Back from being a
    // third — and, since only `onValueChange` reports dirty again, would then stop queuing anything until the
    // next keystroke. Saved, like each field's own text, so a rotation keeps the two in step.
    var dirtyRows by rememberSaveable { mutableStateOf(emptySet<Int>()) }
    // Counted against the fields that are still on the screen, never against the set alone. A scrolled-out row
    // is still in `rows` and still `Done`, so it still counts and the scan behind it keeps waiting; a row that
    // Undo took out of `Done` has no field left to save or clear, so counting its entry would strand the
    // session dirty for good — every later scan queued, **Done** disabled, and nothing on screen able to settle
    // it. Undo is offered on exactly the rows that compose a field, and `ScanPipeline.undo` marks the row
    // before it sends anything, so that is one tap away on the screen whose job is a stream of scans.
    val dirty = dirtyRows.any { it in renameable }
    // Only the aggregate reaches the view model, and only when it changes: one report per real transition.
    LaunchedEffect(dirty) { onDirtyChanged(dirty) }
    // The panel's lifetime is the session's. Leaving it with a field still dirty must not leave `ScanContext`
    // dirty behind it, or every later scan would queue against a field that is gone.
    DisposableEffect(Unit) { onDispose { onDirtyChanged(false) } }
    // 4.3, Back. With nothing waiting it is Done: the session ends and the state returns to Idle. With a scan
    // waiting it discards the rename field's unsaved text — the counter empties every field, and each drops out
    // of `dirtyRows` above, which reports the panel clean and releases the scan into Stowing. With nothing
    // counting as dirty (no field composed, or only entries stranded by an Undo) emptying the set changes
    // nothing above, so the clean report goes out here instead: Back is never a dead key with a scan waiting.
    // It never sends `ScanInput.Back`: `Queued × Back` answers Idle and drops the scan and the session both
    // (5.9). Saved, not merely remembered: the fields save the discard they answered, so a rotation must not
    // take the counter back behind them.
    var discard by rememberSaveable { mutableIntStateOf(0) }
    BackHandler(enabled = true) {
        if (queued) {
            discard++
            val wasDirty = dirty
            dirtyRows = emptySet<Int>()
            if (!wasDirty) onDirtyChanged(false)
        } else {
            onDone()
        }
    }
    Column(modifier.fillMaxSize()) {
        StowHeader(state.box, count)
        LazyColumn(Modifier.weight(1f), reverseLayout = false) {
            itemsIndexed(rows, key = { _, row -> row.id.value }) { n, row ->
                Column {
                    TapeRowView(row = row, position = n, onUndo = onUndo, onRetry = onRetry, onOpen = onOpen)
                    val holder = (row.status as? RowStatus.Refused)?.reason
                    if (holder is RefusalReason.TagTaken) {
                        Text(holderName(holder.holderId) ?: row.label, style = MaterialTheme.typography.bodySmall)
                    }
                    if (row.id.value in renameable) {
                        RenameField(
                            position = n,
                            row = row,
                            queued = queued,
                            discard = discard,
                            onRename = onRename,
                            // Into the panel's set, not straight to the view model: this row's field owns one
                            // entry and nothing else, and its disposal is not its row's departure.
                            onDirtyChanged = { holds ->
                                val id = row.id.value
                                dirtyRows = if (holds) dirtyRows + id else dirtyRows - id
                            },
                        )
                    }
                }
            }
        }
        ThumbBar {
            when {
                // `ErrorBanner` tags itself and its code node; a refused name is fixed in the field, not retried.
                renameError != null ->
                    ErrorBanner(error = renameError, tag = Tags.STOW_BANNER, codeTag = Tags.STOW_BANNER_CODE)
                foreign != null ->
                    ForeignBanner(foreign.first, foreign.second, enabled = !queued, onSwitch = onSwitch)
            }
            // Shown and disabled while a scan waits: finishing here would push that scan into a sheet as the
            // session ends (`Queued × Done`), so the panel asks for the field first and the chip says why (5.9).
            Button(
                shape = MaterialTheme.shapes.medium,
                onClick = onDone,
                enabled = !queued,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = PRIMARY_TARGET_DP.dp)
                        .testTag(Tags.STOW_DONE),
            ) { Text("Done") }
        }
    }
}

/** "Scanning into <box>" with the ancestor path and the running count of 4.3; `count` is Done + Undoing. */
@Composable
private fun StowHeader(
    box: BoxRef,
    count: Int,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).testTag(Tags.STOW_HEADER)) {
        Text("Scanning into", style = MaterialTheme.typography.labelMedium)
        Text(
            box.name,
            style = MaterialTheme.typography.titleLarge,
            modifier =
                Modifier
                    .testTag(
                        Tags.STOW_BOX_NAME,
                    ).semantics {
                        heading()
                    },
        )
        Text(
            text = if (box.path.isEmpty()) "Top level" else box.path.joinToString(" › ") { it.name },
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag(Tags.STOW_BOX_PATH),
        )
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.displayMedium,
            modifier = Modifier.testTag(Tags.STOW_COUNT),
        )
    }
}

/**
 * 11.1: the API cannot move an item between inventories, so the only offer is to switch and scan again.
 * `enabled` is false while a scan waits: `queued()` drops a `SwitchInventory`, so the offer would do nothing.
 */
@Composable
private fun ForeignBanner(
    row: TapeRow,
    reason: RefusalReason.Foreign,
    enabled: Boolean,
    onSwitch: (String) -> Unit,
) {
    val match = reason.matches.first()
    Column(Modifier.fillMaxWidth().testTag(Tags.STOW_BANNER)) {
        Text("${row.label} is in ${match.inventory.name}")
        HoldToConfirm(
            label = "Switch",
            onConfirm = { onSwitch(match.inventory.id) },
            modifier = Modifier.testTag(Tags.STOW_BANNER_SWITCH),
            enabled = enabled,
        )
    }
}

/**
 * The optional inline rename of a quick-created row (4.3). While it holds input the ScanContext is dirty, so a
 * scan queues instead of racing the keyboard (5.9); [onDirtyChanged] is `false` on save, on cancel (the field
 * emptied) and on Back, and that is what releases a queued scan. It is the one control the panel leaves live
 * while a scan waits, because settling it is the way out.
 *
 * It reports into the panel's own set rather than to the view model, and it reports nothing when it is disposed:
 * a row scrolled out of the `LazyColumn` is still in the session, its text is still saved, and the panel — not
 * the viewport — is what ends the dirty state. A field the panel itself stops composing (Undo taking its row
 * out of `Done`) needs no report either: the panel stops counting a row it no longer offers a field for.
 */
@Composable
private fun RenameField(
    position: Int,
    row: TapeRow,
    queued: Boolean,
    discard: Int,
    onRename: (RowId, String) -> Unit,
    onDirtyChanged: (Boolean) -> Unit,
) {
    var text by rememberSaveable(row.id.value) { mutableStateOf("") }
    var pending by rememberSaveable(row.id.value) { mutableStateOf<String?>(null) }
    // The discard this field has already answered. It starts caught up, so a field composed after a Back — a row
    // the next scan creates — never wipes itself, and it is saved with the text, so a row scrolled out of the lazy
    // list and back keeps what was typed since.
    var discarded by rememberSaveable(row.id.value) { mutableIntStateOf(discard) }
    // Back with a scan waiting: throw away what was typed and report clean.
    LaunchedEffect(discard) {
        if (discard > discarded) {
            discarded = discard
            text = ""
            pending = null
            onDirtyChanged(false)
        }
    }
    // `Queued` drops a `Rename` (5.9), so a saved name waits until the field's own release has put the machine back
    // in `Stowing`. With no scan waiting this runs on the next composition, so the ordinary save is unchanged.
    LaunchedEffect(queued, pending) {
        val name = pending
        if (!queued && name != null) {
            pending = null
            onRename(row.id, name)
        }
    }
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            onDirtyChanged(it.isNotEmpty())
        },
        label = { Text("Name it") },
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions =
            KeyboardActions(
                onDone = {
                    // Clean first, then the name: settling sends the queued scan back into `Stowing`, and the
                    // rename rides on that state rather than on the `Queued` that would drop it.
                    if (text.isNotBlank()) pending = text
                    onDirtyChanged(false)
                },
            ),
        modifier = Modifier.fillMaxWidth().testTag(Tags.tapeRowRename(position)),
    )
}
