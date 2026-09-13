package com.taldro.app.ui.screens

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.auth.SessionNotice
import com.taldro.app.auth.role
import com.taldro.app.platform.KeepScreenOn
import com.taldro.app.scan.ScanInput
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannerState
import com.taldro.app.tape.RowStatus
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.DIM_AFTER_MS
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.QueuedChip
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.components.StateBackdrop
import com.taldro.app.ui.components.TapeStrip
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.nav.Navigator
import com.taldro.app.ui.theme.extended
import com.taldro.app.vm.ScanViewModel
import kotlinx.coroutines.delay

/**
 * The armed surface (spec 4.3). Idle, Stow and camera modes. Stow is on in `Stowing` and in
 * `Queued(resume = Stowing)`, and both reach the panel through one `if` at one call site: two `when` arms would
 * be two composition groups, and moving between them would dispose the panel — the rename field's text with it,
 * and its `DisposableEffect` would release the scan the moment it queued.
 *
 * Of the three navigation lambdas, all three are wired by `MainNavHost`'s `composable<ScanRoute>`: `onBrowse`
 * (task 10, `BrowseRoute`), `onOpenItem` (task 11, `ItemRoute`) and `onSettings` (task 13, `SettingsRoute`).
 * Camera mode is not among them and never will be: the panel is this screen's own `rememberSaveable` state,
 * opened from the `Tags.SCAN_CAMERA` button and closed by Close or Back, so there is nothing for a caller to
 * wire. Task 12 deleted the `onCamera` parameter task 7 had published rather than leave a defaulted lambda
 * sitting next to a control that works — which is the shape that hid the real gap before: `onSettings` sat at
 * its default through tasks 8-12 for no reason but that this comment said it should, and shipped dead in
 * v0.5.0. A defaulted lambda is not evidence that leaving it defaulted was intended, so this screen now has
 * none that a destination is expected to fill.
 *
 * `keepAwake` is `Settings › Keep the screen on while scanning` (4.8), read from `ScannerPreferences`; it is
 * applied in this wrapper rather than in [ScanIdleContent] because the wrapper is composed in Stow and in the
 * camera panel too. `notice` and `onDismissNotice` are task 4's, carried through unchanged: the
 * `SessionNotice` line of 6.2 and 6.8 lives on this screen and nowhere else.
 */
@Composable
fun ScanScreen(
    vm: ScanViewModel,
    navigator: Navigator,
    debug: Boolean,
    notice: SessionNotice?,
    onDismissNotice: () -> Unit,
    modifier: Modifier = Modifier,
    onBrowse: () -> Unit = {},
    onSettings: () -> Unit = {},
    onOpenItem: (String) -> Unit = {},
    keepAwake: Boolean = true,
) {
    // Keep the screen on while Scan is visible, in every mode it has (3.3); Settings owns the switch (4.8).
    // The wrapper, not `ScanIdleContent`: the wrapper is composed in Stow and in the camera panel too.
    KeepScreenOn(enabled = keepAwake)
    val state by vm.state.collectAsStateWithLifecycle()
    // Camera mode (spec 4.3). Back and Close return to Idle; the panel covers the backdrop, nothing else.
    var cameraOpen by rememberSaveable { mutableStateOf(false) }
    val codeScanner = vm.codeScanner
    // 5.9: a scan queued behind the rename field keeps the Stow session it interrupted, and so keeps the panel.
    val stow =
        when (val s = state) {
            is ScanState.Stowing -> s
            is ScanState.Queued -> s.resume as? ScanState.Stowing
            else -> null
        }
    Box(modifier = modifier.fillMaxSize().testTag(Tags.SCAN_ROOT)) {
        if (stow != null) {
            val rows by vm.stowRows.collectAsStateWithLifecycle()
            val count by vm.stowCount.collectAsStateWithLifecycle()
            val renameError by vm.renameError.collectAsStateWithLifecycle()
            // The window is edge-to-edge (`MainActivity` sets no `decorFitsSystemWindows`), so this surface keeps
            // itself off all three insets. `statusBarsPadding`: the debug state node and the panel's header
            // start at the top of the window and would otherwise sit under the status bar, where Maestro
            // reports them as not visible and a thumb cannot reach them. `navigationBarsPadding`: **Done** and
            // the banner's hold-to-confirm are the last children of the `ThumbBar`, which adds 12.dp of its
            // own, so without it the panel's primary action sits in the navigation-bar strip — where a tap on
            // the sheet's own last control (`resolve.stowInto`, measured [53,2369][1027,2400] on a 2400 px
            // screen) went to the system and not to the button. It is applied before `imePadding`, which
            // consumes what this one already paid, so the keyboard does not add the bar's height twice.
            // `imePadding`: a rename field raises the keyboard, which would otherwise cover the rows below it
            // and **Done**.
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .imePadding(),
            ) {
                if (debug) {
                    // Renders ScanState.name verbatim, as ScanIdleContent does in every other mode (9.1).
                    Text(text = state.name, modifier = Modifier.testTag(Tags.SCAN_STATE))
                }
                if (state is ScanState.Queued) QueuedChip()
                StowPanel(
                    state = stow,
                    rows = rows,
                    count = count,
                    queued = state is ScanState.Queued,
                    renameError = renameError,
                    holderName = vm::holderName,
                    onDone = { vm.input(ScanInput.Done) },
                    onUndo = vm::undoRow,
                    onRetry = vm::retryRow,
                    onOpen = { id ->
                        vm.setDirty(false) // writes the context clean, then settles the field
                        vm.input(ScanInput.Done) // 4.3: ends the session, releasing the scan if one is waiting
                        onOpenItem(id)
                    },
                    onRename = vm::rename,
                    onSwitch = vm::switchInventory,
                    onDirtyChanged = vm::setDirty,
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            ScanIdleContent(
                vm = vm,
                navigator = navigator,
                debug = debug,
                notice = notice,
                onDismissNotice = onDismissNotice,
                onCamera = { cameraOpen = true },
                onBrowse = onBrowse,
                onSettings = onSettings,
                onOpenItem = onOpenItem,
            )
        }
        if (cameraOpen && codeScanner != null) {
            CameraPanel(
                scanner = codeScanner,
                onCode = vm::submitScanned,
                onClose = { cameraOpen = false },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
@Suppress("LongMethod")
fun ScanIdleContent(
    vm: ScanViewModel,
    navigator: Navigator,
    debug: Boolean,
    notice: SessionNotice?,
    onDismissNotice: () -> Unit,
    onCamera: () -> Unit = {},
    onBrowse: () -> Unit = {},
    onSettings: () -> Unit = {},
    onOpenItem: (String) -> Unit = {},
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val scanner by vm.scanner.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val inventory by vm.inventory.collectAsStateWithLifecycle()
    val rows by vm.tape.collectAsStateWithLifecycle()
    val count by vm.sessionCount.collectAsStateWithLifecycle()
    val banner by vm.banner.collectAsStateWithLifecycle()
    var expanded by remember { mutableStateOf(false) }
    var manual by remember { mutableStateOf<String?>(null) }
    var dimmed by remember { mutableStateOf(false) }

    LaunchedEffect(state) {
        dimmed = false
        delay(DIM_AFTER_MS)
        dimmed = true
    }

    StateBackdrop(color = backdropOf(state), dimmed = dimmed) {
        // The same insets the Stow branch pays, for the same reason, and one more: the window is
        // edge-to-edge (targetSdk 36), `StateBackdrop` is a bare Box, and nothing above this Column
        // supplies an inset. Without `statusBarsPadding` the inventory chip -- this Column's first
        // child -- laid out at 16 dp from the top: on a 128 px status bar at 420 dpi that is y 42..168,
        // so a tap at its centre (y 105) landed in SystemUI's status-bar window, which sits above the
        // app's and owns y 0..128. `onClick` never ran, `tapOn: scan.inventoryChip` did not error
        // (the node existed, with bounds), and flow 03 died a step later waiting for Inventories.
        // Pre-existing since #63 top-aligned this Column; the "missing window insets" pass (#102)
        // skipped this branch because a comment elsewhere said Scan already had them. It did -- on
        // the Stow branch only. Only a hit test on a device catches this; no Compose UI test models
        // a system window consuming the touch.
        //
        // `imePadding` completes the set (redesign spec, shared rules: statusBars -> navigationBars -> ime
        // on every screen's root). The manual-entry field below is the one editor on this branch, and
        // without it the keyboard covers **Look up** (`scan.manualSubmit`) and the whole ThumbBar.
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(16.dp),
        ) {
            AssistChip(
                onClick = { navigator.openInventories() },
                label = { Text(chipLabel(inventory?.name, inventory?.role()?.name)) },
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SCAN_INVENTORY_CHIP),
            )
            // Task 4's line, kept verbatim: AccessLost / Offline on Scan, dismissed through clearNotice (6.2, 6.8).
            noticeText(notice)?.let { line ->
                Text(text = line, modifier = Modifier.testTag(Tags.SCAN_NOTICE))
                TextButton(
                    onClick = onDismissNotice,
                    modifier =
                        Modifier
                            .heightIn(min = SECONDARY_TARGET_DP.dp)
                            .testTag(Tags.SCAN_NOTICE_DISMISS),
                ) {
                    Text("Dismiss")
                }
            }
            if (debug) {
                // Renders ScanState.name verbatim; not composed in release builds (9.1).
                Text(text = state.name, modifier = Modifier.testTag(Tags.SCAN_STATE))
            }
            Text(
                text = statusLine(state, scanner, status),
                style = MaterialTheme.typography.displaySmall,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = {},
                            onLongClick = { manual = "" },
                        ).semantics { liveRegion = LiveRegionMode.Polite }
                        .testTag(Tags.SCAN_STATUS),
            )
            manual?.let { typed ->
                OutlinedTextField(
                    value = typed,
                    onValueChange = { manual = it },
                    keyboardActions =
                        KeyboardActions(onDone = {
                            vm.submitManual(typed)
                            manual = null
                        }),
                    modifier = Modifier.fillMaxWidth().testTag(Tags.SCAN_MANUAL_ENTRY),
                )
                TextButton(
                    onClick = {
                        vm.submitManual(typed)
                        manual = null
                    },
                    modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SCAN_MANUAL_SUBMIT),
                ) {
                    // This field resolves a code and never creates: it submits a `ScannedTag` like any other,
                    // so a create through it is still the `Unknown` sheet's, with the typed string bound as the
                    // tag. Creating an item with no tag is `Browse`'s **New item** (task 10) and giving one a
                    // tag by hand is the **Tag** field on `Item` (task 11).
                    Text("Look up")
                }
            }
            // The chip belongs to the surface the scan will resume into, and `scan.queuedChip` is on one node
            // per screen (task 14's audit fails on a duplicate). A `Resolved` resume is a sheet that stays up
            // and draws the chip itself (task 8's `SheetModel.queued`), and step 14 composes that sheet as a
            // sibling of `MainNavHost` inside one `Box` rather than in a popup — so this screen is still in
            // the tree underneath it and must not draw a second one. `Idle` and `Stowing` resumes keep it
            // here; task 9's Stow branch composes its own. In this task `model()` answers null for every
            // `Queued`, so the guard suppresses nothing yet and every `Queued` still shows the chip.
            // `state` is a delegated property and is never smart-cast, hence `as?` rather than `is`.
            (state as? ScanState.Queued)?.takeIf { it.resume !is ScanState.Resolved }?.let { QueuedChip() }
            // The strip takes the whole gap between the status line and the thumb bar instead of a spacer:
            // collapsed it is one line with empty space under it, expanded it scrolls inside that space and
            // can never push the thumb bar off the screen.
            TapeStrip(
                rows = rows,
                count = count,
                expanded = expanded,
                onToggle = { expanded = !expanded },
                onUndo = vm::undoRow,
                onRetry = vm::retryRow,
                onOpen = onOpenItem,
                modifier = Modifier.weight(1f),
            )
            ThumbBar {
                // `banner` is the newest `Failed` row; the cast only narrows its status to reach the error.
                banner?.let { row ->
                    (row.status as? RowStatus.Failed)?.let { failed ->
                        ErrorBanner(
                            error = failed.error,
                            tag = Tags.SCAN_BANNER,
                            codeTag = Tags.SCAN_BANNER_CODE,
                            retryTag = Tags.SCAN_BANNER_RETRY,
                            onRetry = { vm.retryRow(row.id) },
                        )
                    }
                }
                Button(
                    onClick = onCamera,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = PRIMARY_TARGET_DP.dp)
                            .testTag(Tags.SCAN_CAMERA),
                ) {
                    Text("Camera")
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // 4.3: "& add" because Browse is also the only way to create an item with no tag
                    // (task 10's **New item**). The constant `Tags.SCAN_BROWSE` is unchanged.
                    TextButton(
                        onClick = onBrowse,
                        modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SCAN_BROWSE),
                    ) {
                        Text("Browse & add")
                    }
                    TextButton(
                        onClick = onSettings,
                        modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SCAN_SETTINGS),
                    ) {
                        Text("Settings")
                    }
                }
            }
        }
    }
}

private fun chipLabel(
    name: String?,
    role: String?,
): String = listOfNotNull(name, role).joinToString(" · ").ifEmpty { "No inventory" }

/** Task 4's copy, moved with the line it belongs to. `SignedOut` belongs to SignIn (6.2). */
private fun noticeText(notice: SessionNotice?): String? =
    when (notice) {
        is SessionNotice.AccessLost -> "You no longer have access to ${notice.inventoryName}"
        SessionNotice.Offline -> "No connection"
        else -> null
    }

/** Every haptic has a visible twin; this line is the scanner's (3.4, 11.5). */
@Composable
private fun statusLine(
    state: ScanState,
    scanner: ScannerState,
    status: String?,
): String =
    when {
        status != null -> status
        scanner == ScannerState.Unavailable -> "This phone has no NFC — use the camera"
        scanner == ScannerState.Disabled -> "NFC is off"
        scanner == ScannerState.RequiresGesture -> "Tap to scan"
        state is ScanState.Resolving -> "Looking up…"
        else -> "Hold a tag to the back of the phone"
    }

@Composable
private fun backdropOf(state: ScanState): Color =
    when {
        state is ScanState.Failed -> MaterialTheme.extended.refusedContainer
        state !is ScanState.Resolved -> MaterialTheme.colorScheme.surface
        state.name == "Resolved.Here" -> MaterialTheme.extended.liveContainer
        state.name == "Resolved.TrashedHere" -> MaterialTheme.extended.trashedContainer
        else -> MaterialTheme.extended.unknownContainer
    }
