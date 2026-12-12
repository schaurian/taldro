package com.taldro.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.auth.Role
import com.taldro.app.auth.role
import com.taldro.app.platform.rememberFilePicker
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.EmptyState
import com.taldro.app.ui.components.ErrorRequestId
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.components.ScreenHeader
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.icons.TaldroIcons
import com.taldro.app.ui.text.ImportCopy
import com.taldro.app.ui.theme.body
import com.taldro.app.ui.theme.extended
import com.taldro.app.vm.InventoriesEvent
import com.taldro.app.vm.InventoriesUiState
import com.taldro.app.vm.InventoriesViewModel

/**
 * Choose, create or join an inventory (spec 4.2), rebuilt to redesign spec 3.7. Every interactive node carries
 * exactly one testTag; the rows are qualified by the server id, which is what the Maestro flows select.
 *
 * `InventoriesUiState.canGoBack` false means the app has no active inventory: the back target is hidden — never
 * disabled (3.2) — and the screen says why in a real dimmed line under the title rather than in a bare `Text`
 * floating above the list. That is the one pushed destination whose back target must not exist (2.4).
 *
 * The four stacked bare `TextButton`s with no hierarchy are gone: **Create an inventory** is a 56 dp primary in
 * the `ThumbBar`, and **Join with a code** and **Refresh** share one 48 dp row above it.
 */
@Composable
fun InventoriesScreen(
    vm: InventoriesViewModel,
    onBack: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by vm.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(vm) {
        vm.events.collect { if (it is InventoriesEvent.Selected) onDone() }
    }

    // The window is edge-to-edge (`MainActivity` sets no `decorFitsSystemWindows`), so this screen keeps itself
    // off all three insets, as `Browse`, `Scan`, `Settings` and `Members` do. `statusBarsPadding`: the header
    // is the first child and would collide with the clock. `navigationBarsPadding`: the ThumbBar's last control
    // is otherwise inside the gesture strip. Before `imePadding`, which consumes what it already paid;
    // `imePadding` itself keeps the keyboard off the create-name and join-code fields' own confirm buttons.
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .testTag(Tags.INVENTORIES_ROOT)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
    ) {
        ScreenHeader(
            title = "Inventories",
            backTag = Tags.INVENTORIES_BACK,
            onBack = onBack.takeIf { state.canGoBack },
        )
        // Promoted out of the body: the reason the back target is missing belongs under the title, where the
        // eye already is, and not between the error banner and the list.
        if (!state.canGoBack) {
            Text(
                "Choose an inventory to continue",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = GUTTER_DP.dp, vertical = 4.dp),
            )
        }
        InventoriesBody(state, vm, Modifier.weight(1f).padding(horizontal = GUTTER_DP.dp))
        InventoriesBar(state, vm)
    }
}

@Composable
private fun InventoriesBody(
    state: InventoriesUiState,
    vm: InventoriesViewModel,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        if (state.loading) AccountProgressBar(progress = null, modifier = Modifier.fillMaxWidth())

        state.reason?.let { reason ->
            Text(text = reason, modifier = Modifier.testTag(Tags.INVENTORIES_REASON))
            TextButton(
                onClick = vm::dismissReason,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.INVENTORIES_REASON_DISMISS),
            ) { Text("Dismiss") }
        }

        state.errorMessage?.let { message ->
            Text(
                text = message,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.body,
                modifier = Modifier.testTag(Tags.INVENTORIES_ERROR),
            )
            // Unconditional: the error node always has its code sibling, so a flow asserts on the code, never on
            // copy, and never hangs waiting for a node that a particular error path happens not to render (9.3).
            Text(
                text = state.error?.code.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag(Tags.INVENTORIES_ERROR_CODE),
            )
            ErrorRequestId(state.error?.requestId, Tags.INVENTORIES_ERROR)
        }

        if (state.empty) {
            EmptyState(
                title = "No inventories yet",
                body = "Create one, or join someone else's with a code.",
                modifier = Modifier.padding(vertical = 8.dp).testTag(Tags.INVENTORIES_EMPTY),
            )
        }

        LazyColumn(
            modifier = Modifier.weight(1f).testTag(Tags.INVENTORIES_LIST),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(state.inventories, key = { it.id }) { inventory ->
                InventoryRow(
                    inventory = inventory,
                    active = inventory.id == state.activeId,
                    enabled = !state.busy,
                    onClick = { vm.select(inventory.id) },
                )
            }
            item(key = "inventories.import") { ImportBlock(state, vm) }
        }
    }
}

/**
 * Import an inventory, at the foot of the list (import design, "Clients"; decided question 17).
 *
 * **On this screen and not in Settings:** `SettingsViewModel` is scoped to the ACTIVE inventory by
 * construction and an import produces a different one, and this is the one screen reachable with no
 * inventory selected at all -- which is the first-run restore case the feature exists for.
 *
 * **In the list and not in the [ThumbBar]:** the bar caps at 45 % of the height it is offered and its scroll
 * position is initialised once, at the end. A block of this size in it stays within the cap while nothing is
 * open and exceeds it the moment the Create panel opens -- and the bar would then be showing its TOP, with
 * `inventories.createConfirm` below the fold, which flow 03 taps without scrolling. The web puts this in a
 * panel beside the New-inventory form for the same reason it is a panel and not a button: a heading, two
 * explanatory lines, a chosen-file line and a status line are not a bar control. `SettingsScreen`'s export
 * block sits in that screen's scrolling body for exactly this reason too.
 *
 * **Two taps, not one.** Choosing does not upload. The request spends a 60-second per-user cooldown, so a
 * person who opens the picker and changes their mind must not have spent it; and the file they are about to
 * hand over is named on screen before they confirm it. Both lines under the button are persistent and never
 * a snackbar -- this app has no snackbar host and no dialogs (spec 3.3), and a message that removes itself
 * is one nobody who looked away can read and one no Maestro flow can assert without a race.
 *
 * **After the import, the photographs.** The block stays up while they go up one at a time, with the progress
 * line and the sentence that leaving pauses; a pause or an unfinished record from an earlier run shows Continue
 * and Stop instead of the two import taps. Continue on a record opens the picker for the same file (decided
 * question 7).
 *
 * The column ends in [Tags.INVENTORIES_IMPORT_END], a spacer that is the Maestro anchor under its last control
 * -- flow 17 (#295) measured what happens to a tap aimed at a control with nothing under it.
 */
@Composable
private fun ImportBlock(
    state: InventoriesUiState,
    vm: InventoriesViewModel,
) {
    val picker = rememberFilePicker()
    ImportBlockBody(
        state = state,
        onPick = { vm.chooseImportFile(picker) },
        onImport = { vm.importInventory() },
        onContinue = { vm.continuePhotos(picker) },
        onForget = { vm.forgetPhotos() },
    )
}

/**
 * The import block without a view model, so `ImportShotsTest` can compose the photo phase from fixed state.
 * [ImportBlock] is the one caller that wires it to [InventoriesViewModel].
 */
@Composable
fun ImportBlockBody(
    state: InventoriesUiState,
    onPick: () -> Unit,
    onImport: () -> Unit,
    onContinue: () -> Unit,
    onForget: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(ImportCopy.TITLE, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        Text(
            ImportCopy.HELPER,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            ImportCopy.MEMBERS_NOTE,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val continuing = state.pendingName != null || state.photosPaused
        if (continuing) {
            state.pendingName?.let { name ->
                Text(
                    text = ImportCopy.pending(name),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag(Tags.INVENTORIES_IMPORT_PENDING),
                )
            }
            OutlinedButton(
                onClick = onContinue,
                enabled = !state.busy,
                shape = MaterialTheme.shapes.medium,
                border = accountOutlineBorder(enabled = !state.busy),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = SECONDARY_TARGET_DP.dp)
                        .testTag(Tags.INVENTORIES_IMPORT_CONTINUE),
            ) { Text(ImportCopy.CONTINUE) }
            TextButton(
                onClick = onForget,
                enabled = !state.busy,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.INVENTORIES_IMPORT_FORGET),
            ) { Text(ImportCopy.FORGET) }
        } else {
            TextButton(
                onClick = onPick,
                enabled = !state.busy,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.INVENTORIES_IMPORT_PICK),
            ) { Text(ImportCopy.PICK) }
            // The chosen file's name, and nothing before one is chosen: "No file chosen." is a browser's
            // `<input type=file>` talking (design review r2), and on a phone the disabled Import under
            // **Choose a file** already says there is nothing to send. The web keeps its line.
            state.importFile?.let { file ->
                Text(
                    text = file,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag(Tags.INVENTORIES_IMPORT_FILE),
                )
            }
            OutlinedButton(
                onClick = onImport,
                // Nothing chosen, nothing to send. The view model refuses anyway: a disabled button is a
                // courtesy and never the guard.
                enabled = !state.busy && state.importFile != null,
                shape = MaterialTheme.shapes.medium,
                border = accountOutlineBorder(enabled = !state.busy && state.importFile != null),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = SECONDARY_TARGET_DP.dp)
                        .testTag(Tags.INVENTORIES_IMPORT),
            ) { Text(if (state.importBusy) ImportCopy.BUSY else ImportCopy.ACTION) }
        }
        state.importStatus?.let { status ->
            Text(
                text = status,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag(Tags.INVENTORIES_IMPORT_STATUS),
            )
        }
        if (state.photosRunning) {
            Text(
                ImportCopy.STAY,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        state.importError?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag(Tags.INVENTORIES_IMPORT_ERROR),
            )
        }
        Spacer(Modifier.fillMaxWidth().height(IMPORT_END_DP.dp).testTag(Tags.INVENTORIES_IMPORT_END))
    }
}

/**
 * A 72 dp card row. The active one carries a leading check icon, a 2 dp `--foreground` edge and its name at 600
 * (spec section 4, Navigation: no accent colour), instead of the " ✓" that used to be glued into a joined label
 * string — a mark inside a sentence is not a state, and a screen reader read it as punctuation.
 */
@Composable
private fun InventoryRow(
    inventory: InventorySummary,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    AccountCard(
        modifier = Modifier.fillMaxWidth().testTag(Tags.inventoriesRow(inventory.id)),
        border =
            if (active) {
                BorderStroke(ACTIVE_EDGE_DP.dp, MaterialTheme.colorScheme.onSurface)
            } else {
                BorderStroke(1.dp, MaterialTheme.extended.border)
            },
    ) {
        Row(
            Modifier
                .heightIn(min = ROW_DP.dp)
                .clickable(enabled = enabled, onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (active) {
                Icon(TaldroIcons.Check, contentDescription = "Active", modifier = Modifier.size(ICON_DP.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    inventory.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (active) FontWeight.SemiBold else null,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    inventoryLine(inventory),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * 3.7's bar: a 48 dp row of the two secondary actions, then the 56 dp primary. The primary is the LAST child on
 * purpose — `ThumbBar` bottom-aligns its children and opens scrolled to the end, so "last" is what makes 3.9's
 * reach guarantee true. When a panel is open its own confirm takes that place.
 */
@Composable
private fun InventoriesBar(
    state: InventoriesUiState,
    vm: InventoriesViewModel,
) {
    ThumbBar {
        InventoriesSecondaryRow(onJoin = vm::toggleJoin, onRefresh = vm::refresh)
        // One filled primary per view (spec section 3): while a panel is open its own confirm is the primary, so
        // the toggle steps down to the outlined secondary.
        val toggleModifier =
            Modifier.fillMaxWidth().heightIn(min = PRIMARY_TARGET_DP.dp).testTag(Tags.INVENTORIES_CREATE)
        val toggleLabel = if (state.creating) "Never mind" else "Create an inventory"
        if (state.creating || state.joining) {
            OutlinedButton(
                onClick = vm::toggleCreate,
                shape = MaterialTheme.shapes.medium,
                border = accountOutlineBorder(),
                modifier = toggleModifier,
            ) { Text(toggleLabel) }
        } else {
            Button(
                onClick = vm::toggleCreate,
                shape = MaterialTheme.shapes.medium,
                modifier = toggleModifier,
            ) { Text(toggleLabel) }
        }
        if (state.creating) {
            OutlinedTextField(
                value = state.createName,
                onValueChange = vm::setCreateName,
                label = { Text("Name") },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().testTag(Tags.INVENTORIES_CREATE_NAME),
            )
            Button(
                onClick = vm::create,
                enabled = !state.busy && state.createName.isNotBlank(),
                shape = MaterialTheme.shapes.medium,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = PRIMARY_TARGET_DP.dp)
                        .testTag(Tags.INVENTORIES_CREATE_CONFIRM),
            ) { Text("Create it") }
        }
        if (state.joining) {
            OutlinedTextField(
                value = state.joinCode,
                onValueChange = vm::setJoinCode,
                label = { Text("Invite code") },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().testTag(Tags.INVENTORIES_JOIN_CODE),
            )
            state.preview?.let { preview ->
                Text(
                    text = "${preview.inventoryName} · ${roleWord(Role.fromWire(preview.role.value))}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag(Tags.INVENTORIES_JOIN_PREVIEW),
                )
            }
            Button(
                onClick = vm::join,
                enabled = !state.busy && state.joinCode.isNotBlank(),
                shape = MaterialTheme.shapes.medium,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = PRIMARY_TARGET_DP.dp)
                        .testTag(Tags.INVENTORIES_JOIN_CONFIRM),
            ) { Text("Join") }
        }
    }
}

/**
 * The bar's two secondary actions. **Join with a code** is an action and keeps the link's teal; **Refresh** is a
 * utility, so it is drawn in the muted ink and does not read as a second primary beside it (design review r2).
 * Public, with plain lambdas, so `InventoriesWordsTest` composes it without a view model.
 */
@Composable
fun InventoriesSecondaryRow(
    onJoin: () -> Unit,
    onRefresh: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(
            onClick = onJoin,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.weight(1f).heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.INVENTORIES_JOIN),
        ) { Text("Join with a code") }
        TextButton(
            onClick = onRefresh,
            shape = MaterialTheme.shapes.medium,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
            modifier = Modifier.weight(1f).heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.INVENTORIES_REFRESH),
        ) { Text("Refresh") }
    }
}

/**
 * A row's second line: "Can edit · 7 items" (3.7).
 *
 * Two things this fixes, both caught by looking at the screen. The role went out as `role.wire` — the raw
 * lowercase enum, "editor" — while the hub one push away said "You can edit" and Members said "Can edit"; the
 * redesign's rule is that a role is three words, never the value on the wire, so this calls the same
 * [roleWord] those screens do. And the count read "1 items" for an inventory holding one thing.
 */
internal fun inventoryLine(inventory: InventorySummary): String {
    val things = if (inventory.itemCount == 1L) "1 item" else "${inventory.itemCount} items"
    return "${roleWord(inventory.role())} · $things"
}

/** The import block's trailing spacer: the anchor a Maestro scroll stops on, so its taps land whole (#295). */
private const val IMPORT_END_DP = 48

private const val ROW_DP = 72
private const val GUTTER_DP = 16
private const val ICON_DP = 24
private const val ACTIVE_EDGE_DP = 2
