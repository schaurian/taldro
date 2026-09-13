package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.images.ImageRef
import com.taldro.app.images.thumbRef
import com.taldro.app.scan.Resolution
import com.taldro.app.scan.ScanInput
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.variantName
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.ProgressHairline
import com.taldro.app.ui.components.QuantityStepper
import com.taldro.app.ui.components.QueuedChip
import com.taldro.app.ui.theme.body
import com.taldro.app.ui.theme.extended
import com.taldro.app.ui.theme.itemName
import com.taldro.app.ui.theme.tagMono
import com.taldro.app.vm.SheetModel

/** The sheet body. Pure rendering of [SheetModel]: every action is one [ScanInput]. */
@Composable
fun ResolveSheet(
    model: SheetModel,
    images: ImageLoader?,
    onInput: (ScanInput) -> Unit,
    onDirtyChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val writes = model.writesEnabled && !model.viewer
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .testTag(Tags.RESOLVE_SHEET)
                .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetTopRow(model, onInput)
        // A scan is waiting behind this sheet (5.9); the chip is task 7's, tagged `scan.queuedChip`. It is the
        // only node carrying that tag: `ScanIdleContent` draws none while the resume is a sheet (step 1), and
        // the Stow panel that also composes it is never on screen with the sheet.
        if (model.queued) QueuedChip()
        if (model.viewer) {
            Text(
                text = "Viewer in this inventory",
                style = MaterialTheme.typography.body,
                modifier = Modifier.testTag(Tags.RESOLVE_VIEWER_NOTE),
            )
        }
        // The Failed body renders its own resolve.error beside Retry; a second banner would repeat both tags.
        model.error?.takeUnless { showsOwnError(model.state) }?.let { error ->
            ErrorBanner(
                error = error,
                tag = Tags.RESOLVE_ERROR,
                codeTag = Tags.RESOLVE_ERROR_CODE,
            )
        }
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (val state = model.state) {
                is ScanState.Resolving ->
                    ProgressHairline(visible = true, modifier = Modifier.testTag(Tags.RESOLVE_PROGRESS))
                is ScanState.Provisional -> ProvisionalBody(state, model, images, onInput)
                is ScanState.Resolved -> ResolvedBody(state, model, images, writes, onInput, onDirtyChanged)
                is ScanState.Failed -> FailedBody(state, model.queued, onInput)
                else -> Unit
            }
        }
    }
}

@Composable
private fun SheetTopRow(
    model: SheetModel,
    onInput: (ScanInput) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val variant = variantOf(model.state)
        if (variant != null) {
            Text(
                text = variant,
                style = MaterialTheme.typography.labelLarge,
                color = variantColor(model.state),
                modifier = Modifier.testTag(Tags.RESOLVE_VARIANT),
            )
        } else {
            Text(text = "Reading…", style = MaterialTheme.typography.labelLarge)
        }
        TextButton(
            onClick = { onInput(ScanInput.Dismiss) },
            modifier = Modifier.testTag(Tags.RESOLVE_DISMISS),
        ) {
            Text("Dismiss")
        }
    }
}

/**
 * `SheetModel.error` is the state's own error on a `Failed` sheet and the newest failed Tape row's on a resolved one
 * (task 7). A `Failed` body shows its error itself, so the sheet-level banner stands down for it.
 */
private fun showsOwnError(state: ScanState): Boolean =
    state is ScanState.Failed || (state is ScanState.Resolved && state.resolution is Resolution.Failed)

/** `resolve.variant` renders the `Resolution` class name verbatim (spec 3.2); a provisional sheet is a `Here`. */
private fun variantOf(state: ScanState): String? =
    when (state) {
        is ScanState.Provisional -> "Here"
        is ScanState.Resolved -> state.resolution.variantName
        is ScanState.Failed -> "Failed"
        else -> null
    }

@Composable
private fun variantColor(state: ScanState): Color =
    when (state) {
        is ScanState.Provisional -> MaterialTheme.extended.live
        is ScanState.Failed -> MaterialTheme.extended.refused
        is ScanState.Resolved ->
            when (state.resolution) {
                is Resolution.Here -> MaterialTheme.extended.live
                is Resolution.TrashedHere -> MaterialTheme.extended.trashed
                is Resolution.Failed -> MaterialTheme.extended.refused
                else -> MaterialTheme.extended.unknown
            }
        else -> MaterialTheme.colorScheme.onSurface
    }

@Composable
private fun SheetHeader(
    name: String,
    path: List<PathEntry>?,
    thumb: Any?,
    images: ImageLoader?,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AsyncImage(
            model = thumb,
            imageLoader = images ?: SingletonImageLoader.get(LocalPlatformContext.current),
            contentDescription = null,
            modifier = Modifier.size(64.dp).testTag(Tags.RESOLVE_THUMB),
        )
        Column {
            Text(
                text = name,
                style = MaterialTheme.typography.itemName,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag(Tags.RESOLVE_NAME),
            )
            Text(
                text = path.orEmpty().joinToString(" › ") { it.name },
                style = MaterialTheme.typography.body,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag(Tags.RESOLVE_PATH),
            )
        }
    }
}

/** The slot every variant's primary action sits in, so a flow can tap `resolve.primary` whatever the variant. */
@Composable
private fun PrimarySlot(content: @Composable () -> Unit) {
    Box(modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_PRIMARY)) { content() }
}

@Composable
private fun ProvisionalBody(
    state: ScanState.Provisional,
    model: SheetModel,
    images: ImageLoader?,
    onInput: (ScanInput) -> Unit,
) {
    SheetHeader(state.guess.name, model.path, state.guess.thumbUrl?.let { ImageRef(it) }, images)
    ProgressHairline(visible = true, modifier = Modifier.testTag(Tags.RESOLVE_PROGRESS))
    PrimarySlot {
        Button(
            onClick = { onInput(ScanInput.Open) },
            modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_OPEN),
        ) {
            Text("Open")
        }
    }
    // No mutating control on an unconfirmed guess (5.4): the writing buttons arrive with the confirmation.
}

@Composable
private fun ResolvedBody(
    state: ScanState.Resolved,
    model: SheetModel,
    images: ImageLoader?,
    writes: Boolean,
    onInput: (ScanInput) -> Unit,
    onDirtyChanged: (Boolean) -> Unit,
) {
    // While a scan waits behind the sheet the reducer answers `Create`, `Dismiss` and `Back` and drops every
    // other input (9f), so each variant shows its controls disabled rather than live and inert — N6's rule for
    // the Stow panel, applied to the sheet. `Unknown`'s name field and **Create** stay live: they are what
    // releases the waiting scan.
    when (val r = state.resolution) {
        is Resolution.Here -> HereBody(state, r, model, images, writes, onInput)
        is Resolution.TrashedHere -> TrashedBody(r, model, images, writes, onInput)
        is Resolution.Elsewhere -> ElsewhereBody(r, model.queued, onInput)
        is Resolution.Several -> SeveralBody(r, model.queued, onInput)
        is Resolution.Unknown -> UnknownBody(r, model, writes, onInput, onDirtyChanged)
        is Resolution.Failed -> FailedBody(ScanState.Failed(state.tag, r.error, r.guess), model.queued, onInput)
    }
}

@Composable
private fun HereBody(
    state: ScanState.Resolved,
    r: Resolution.Here,
    model: SheetModel,
    images: ImageLoader?,
    writes: Boolean,
    onInput: (ScanInput) -> Unit,
) {
    // Every control here is one the reducer drops while a scan waits, so they are disabled together (5.9).
    val actionsEnabled = !model.queued
    SheetHeader(r.item.name, model.path, r.item.thumbRef(), images)
    QuantityStepper(
        value = state.pendingQuantity ?: r.item.quantity,
        onDelta = { onInput(ScanInput.Quantity(it)) },
        minusTag = Tags.RESOLVE_QTY_MINUS,
        plusTag = Tags.RESOLVE_QTY_PLUS,
        valueTag = Tags.RESOLVE_QTY_VALUE,
        enabled = writes && actionsEnabled,
    )
    PrimarySlot {
        Button(
            onClick = { onInput(ScanInput.Open) },
            enabled = actionsEnabled,
            modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_OPEN),
        ) {
            Text("Open")
        }
    }
    if (writes) {
        if (r.item.parentId != null) {
            OutlinedButton(
                onClick = { onInput(ScanInput.CheckOut) },
                enabled = actionsEnabled,
                modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_CHECK_OUT),
            ) {
                Text("Take out of box")
            }
        }
        OutlinedButton(
            onClick = { onInput(ScanInput.PutInBox) },
            enabled = actionsEnabled,
            modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_PUT_IN_BOX),
        ) {
            Text("Put in box…")
        }
        OutlinedButton(
            onClick = { onInput(ScanInput.StowInto) },
            enabled = actionsEnabled,
            modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_STOW_INTO),
        ) {
            Text("Put things in this")
        }
    }
    if (r.elsewhere.isNotEmpty()) {
        AssistChip(
            onClick = { },
            label = { Text("Also in ${r.elsewhere.first().inventory.name}") },
            modifier = Modifier.testTag(Tags.RESOLVE_ELSEWHERE_CHIP),
        )
    }
}

@Composable
private fun TrashedBody(
    r: Resolution.TrashedHere,
    model: SheetModel,
    images: ImageLoader?,
    writes: Boolean,
    onInput: (ScanInput) -> Unit,
) {
    val actionsEnabled = !model.queued
    SheetHeader(r.item.name, model.path, r.item.thumbRef(), images)
    Text(text = "In trash", style = MaterialTheme.typography.body, color = MaterialTheme.extended.trashed)
    if (writes) {
        PrimarySlot {
            Button(
                onClick = { onInput(ScanInput.Restore) },
                enabled = actionsEnabled,
                modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_RESTORE),
            ) {
                Text("Restore")
            }
        }
    }
    OutlinedButton(
        onClick = { onInput(ScanInput.Open) },
        enabled = actionsEnabled,
        modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_OPEN),
    ) {
        Text("Open")
    }
}

@Composable
private fun ElsewhereBody(
    r: Resolution.Elsewhere,
    queued: Boolean,
    onInput: (ScanInput) -> Unit,
) {
    Text(
        text = r.match.item.name,
        style = MaterialTheme.typography.itemName,
        modifier = Modifier.testTag(Tags.RESOLVE_NAME),
    )
    PrimarySlot {
        Button(
            onClick = { onInput(ScanInput.Switch) },
            enabled = !queued,
            modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_SWITCH),
        ) {
            Text("Switch to ${r.match.inventory.name}")
        }
    }
}

@Composable
private fun SeveralBody(
    r: Resolution.Several,
    queued: Boolean,
    onInput: (ScanInput) -> Unit,
) {
    Text(
        text = "Found in ${r.matches.size} inventories",
        style = MaterialTheme.typography.itemName,
        modifier = Modifier.testTag(Tags.RESOLVE_NAME),
    )
    r.matches.forEachIndexed { n, match ->
        OutlinedButton(
            onClick = { onInput(ScanInput.Pick(n)) },
            enabled = !queued,
            modifier = Modifier.fillMaxWidth().testTag(Tags.resolveMatch(n)),
        ) {
            Text("${match.inventory.name} › ${match.item.name}")
        }
    }
}

@Composable
private fun UnknownBody(
    r: Resolution.Unknown,
    model: SheetModel,
    writes: Boolean,
    onInput: (ScanInput) -> Unit,
    onDirtyChanged: (Boolean) -> Unit,
) {
    val queued = model.queued
    var name by remember(r.tag) { mutableStateOf("") }
    // The sheet stays on `Unknown` for the whole POST — `Create` leaves the state alone (5.9) — so without this
    // latch the button is still live, still full, and a second tap opens a second row whose POST the first one
    // has already beaten to the tag: a refused `tag_taken` row for a create that in fact succeeded. It is
    // released again if that write comes back failed, so the name can be sent a second time on purpose.
    var sent by remember(r.tag) { mutableStateOf(false) }
    LaunchedEffect(model.error) { if (model.error != null) sent = false }
    val focus = remember { FocusRequester() }
    DisposableEffect(r.tag) { onDispose { onDirtyChanged(false) } }
    Text(
        text = "New tag",
        style = MaterialTheme.typography.itemName,
        modifier = Modifier.testTag(Tags.RESOLVE_NAME),
    )
    Text(text = r.tag, style = MaterialTheme.typography.tagMono)
    if (writes) {
        // Inside the branch: a viewer's sheet has no field, and requesting focus with nothing attached throws.
        LaunchedEffect(r.tag) { focus.requestFocus() }
        OutlinedTextField(
            value = name,
            onValueChange = {
                name = it
                // Editing after a refused or failed create is the other way back to a live button.
                sent = false
                onDirtyChanged(it.isNotBlank())
            },
            singleLine = true,
            label = { Text("Name") },
            modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag(Tags.RESOLVE_CREATE_NAME),
        )
        // The write has no other sign on the sheet: `ProgressHairline` is composed for `Resolving` and
        // `Provisional`, and neither is this state. The two never overlap, so the tag is on one node at a time.
        ProgressHairline(visible = sent, modifier = Modifier.testTag(Tags.RESOLVE_PROGRESS))
        PrimarySlot {
            // The field is settled *before* the input goes out, so `AppGraph.scanContext` is already clean when
            // the reducer releases a scan waiting behind it (9f) and it is not queued a second time. The
            // `ContextChanged(dirty = false)` this produces reaches the reducer behind the tap's own
            // `CancelAutoDismiss` — it travels through a `StateFlow` and `ScanContextProvider`, so it always
            // does — and now that 4.4 arms no 8 s timer on `Unknown` at all, it answers with nothing: there is
            // no timer left here for the ordering to lose. The pipeline's in-flight guard (step 10) stays for
            // the variants that do arm one.
            Button(
                onClick = {
                    sent = true
                    onDirtyChanged(false)
                    onInput(ScanInput.Create(name))
                },
                enabled = name.isNotBlank() && !sent,
                modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_CREATE),
            ) {
                Text("Create item")
            }
        }
        OutlinedButton(
            onClick = { onInput(ScanInput.Attach) },
            // Attach leaves the sheet, which a waiting scan would outlive with nowhere to land; the chip above
            // says why it is inert until the field settles (5.9).
            enabled = !queued,
            modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_ATTACH),
        ) {
            Text("Attach to an existing item…")
        }
    }
}

@Composable
private fun FailedBody(
    state: ScanState.Failed,
    queued: Boolean,
    onInput: (ScanInput) -> Unit,
) {
    Text(
        text = state.guess?.name ?: "Could not read that tag",
        style = MaterialTheme.typography.itemName,
        modifier = Modifier.testTag(Tags.RESOLVE_NAME),
    )
    ErrorBanner(
        error = state.error,
        tag = Tags.RESOLVE_ERROR,
        codeTag = Tags.RESOLVE_ERROR_CODE,
    )
    PrimarySlot {
        Button(
            onClick = { onInput(ScanInput.Retry) },
            enabled = !queued,
            modifier = Modifier.fillMaxWidth().testTag(Tags.RESOLVE_RETRY),
        ) {
            Text("Retry")
        }
    }
}
