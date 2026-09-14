package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.Breadcrumb
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.HoldToConfirm
import com.taldro.app.ui.components.ItemRow
import com.taldro.app.ui.components.ProgressHairline
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.nav.Navigator
import com.taldro.app.ui.theme.body
import com.taldro.app.vm.BrowseEvent
import com.taldro.app.vm.BrowseTab
import com.taldro.app.vm.BrowseUiState
import com.taldro.app.vm.BrowseViewModel
import com.taldro.app.vm.PickMode
import com.taldro.app.vm.PickSelection
import kotlinx.coroutines.flow.collectLatest

private val PRIMARY_DP = 56.dp
private val SECONDARY_DP = 48.dp

/**
 * Browse (spec 4.7): one level or one search above the `ThumbBar`, the Items / Trash segmented control, and
 * the two pickers. The view model owns every decision; this screen turns `BrowseEvent`s into `Navigator`
 * calls and nothing else, except `OpenItem`, which goes to [onOpenItem]: `Navigator.pushItem` navigates to
 * `ItemRoute`, and the destination passes it only once `ItemRoute` has a destination (task 11). The pick
 * fields of `ScanContext` come from the route through task 7's `ScanContextProvider`, so the screen
 * contributes nothing to it — see the note under this block.
 */
@Composable
fun BrowseScreen(
    vm: BrowseViewModel,
    navigator: Navigator,
    modifier: Modifier = Modifier,
    onOpenItem: (String) -> Unit = {},
) {
    val state by vm.state.collectAsStateWithLifecycle()
    NavigateOnEvent(vm, navigator, onOpenItem)
    RecordPicksWhileResumed(vm)

    Box(modifier.fillMaxSize().testTag(Tags.BROWSE_ROOT)) {
        // The window is edge-to-edge (`MainActivity` sets no `decorFitsSystemWindows`), so this screen keeps
        // itself off all three insets, exactly as the Stow panel does. `statusBarsPadding`: `TabsRow` is the
        // first child, and without it `browse.tabItems` / `browse.tabTrash` sit under the status bar, where a
        // thumb cannot reach them and Maestro reports them as not found — which is how flow 11a failed before
        // this line existed. `navigationBarsPadding`: the `ThumbBar`'s last control — the search field, **Add**,
        // **Move here** — is otherwise inside the gesture strip, where the tap goes to the system. It comes
        // before `imePadding`, which consumes what it already paid, so the keyboard never adds that height
        // twice. `imePadding`: the search and **New item** fields raise the keyboard over the bar they live in.
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding(),
        ) {
            ProgressHairline(visible = state.loading || state.busy)
            if (state.pickMode == null) TabsRow(state, vm)
            CrumbRow(state, vm)
            if (state.tab == BrowseTab.Trash) {
                TrashList(state, vm, Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp))
            } else {
                LevelList(state, vm, Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp))
            }
            BrowseBar(state, vm)
        }
    }
}

@Composable
private fun NavigateOnEvent(
    vm: BrowseViewModel,
    navigator: Navigator,
    onOpenItem: (String) -> Unit,
) {
    // The effect outlives recompositions; it must call the lambda the destination passes now, not the first one.
    val openItem by rememberUpdatedState(onOpenItem)
    LaunchedEffect(vm, navigator) {
        vm.events.collect { event ->
            when (event) {
                is BrowseEvent.OpenItem -> openItem(event.id)
                is BrowseEvent.EnterLevel -> navigator.openBrowse(event.route)
                is BrowseEvent.PopToLevel -> navigator.popBrowseTo(event.route)
                BrowseEvent.PopBack -> navigator.back()
                BrowseEvent.PopToHome -> navigator.popToScan()
                BrowseEvent.PopPickers -> navigator.popPickers()
            }
        }
    }
}

/**
 * Scan-to-pick (section 4) belongs to the picker the user is looking at, and to that one alone.
 *
 * `pipeline.navigation` is a `SharedFlow`: every live collector sees every `PickedInBrowse`. `enter()` pushes a
 * deeper picker and leaves the one below it alive on the back stack, so a view model that subscribed in its own
 * `init` went on recording picks while covered — back out one level and that picker offered **Move here —
 * &lt;item&gt;** for a target that was in neither its list nor its highlight, and the tap moved the item somewhere
 * the user could not see. The subscription is the screen's instead, and `currentStateFlow` + `collectLatest`
 * hold it open only while this `NavBackStackEntry` is RESUMED — exactly one entry, transitions included.
 *
 * `ScanContext` cannot make this call: `ScanContextProvider` builds the Browse context out of `pickMoveOf` and
 * `pickAttachTag` alone, and carries no level, so both entries of one two-level pick are described by the same
 * context. The lifecycle is the only thing that tells them apart. `ArmScannerWhileResumed` uses the same shape.
 */
@Composable
private fun RecordPicksWhileResumed(vm: BrowseViewModel) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(vm, lifecycle) {
        lifecycle.currentStateFlow.collectLatest { state ->
            if (state.isAtLeast(Lifecycle.State.RESUMED)) vm.collectPicks()
        }
    }
}

/**
 * Spec 4.7's segmented control. Both halves stay **enabled**: `enabled = state.tab != …` disabled the tab the
 * user is standing on, so the open tab rendered greyed out and the one they could switch to rendered live —
 * the affordance exactly inverted. The current tab is marked instead: a filled [Button] against the other
 * half's [TextButton], plus the `selected` semantics flag, which is what a screen reader reads out and what
 * task 14's audit can assert. `setTab` already ignores the tab it is on, so a tap on the current half is inert.
 */
@Composable
private fun TabsRow(
    state: BrowseUiState,
    vm: BrowseViewModel,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp)) {
        TabButton("Items", state.tab == BrowseTab.Items, Tags.BROWSE_TAB_ITEMS) { vm.setTab(BrowseTab.Items) }
        TabButton("Trash", state.tab == BrowseTab.Trash, Tags.BROWSE_TAB_TRASH) { vm.setTab(BrowseTab.Trash) }
    }
}

@Composable
private fun TabButton(
    label: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val modifier =
        Modifier
            .heightIn(min = SECONDARY_DP)
            .semantics { this.selected = selected }
            .testTag(tag)
    if (selected) {
        Button(onClick = onClick, modifier = modifier) { Text(label) }
    } else {
        TextButton(onClick = onClick, modifier = modifier) { Text(label) }
    }
}

@Composable
private fun CrumbRow(
    state: BrowseUiState,
    vm: BrowseViewModel,
) {
    if (state.tab == BrowseTab.Trash) return
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Breadcrumb(
            root = state.inventoryName,
            rootTag = Tags.BROWSE_CRUMB_ROOT,
            crumbs = state.crumbs,
            tagFor = { id -> Tags.browseCrumb(id) },
            onRoot = { vm.crumb(null) },
            onCrumb = { id -> vm.crumb(id) },
            modifier = Modifier.weight(1f),
        )
        if (state.parentId != null) {
            TextButton(
                onClick = { vm.up() },
                modifier = Modifier.heightIn(min = SECONDARY_DP).testTag(Tags.BROWSE_UP),
            ) {
                Text("Up")
            }
        }
    }
}

@Composable
private fun LevelList(
    state: BrowseUiState,
    vm: BrowseViewModel,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier) {
        if (state.pickMode is PickMode.MoveTarget && state.parentId == null && !state.searching) {
            item { TopLevelRow(selected = state.selection == PickSelection.Root, onClick = { vm.selectRoot() }) }
        }
        // Keyed by item id, not by index: a slot reused across a refetch would otherwise keep the previous
        // row's captured callbacks (`HoldToConfirm` captures `onConfirmed` once per gesture), and an unkeyed
        // list re-anchors the scroll position by index whenever the level is refetched.
        items(state.rows, key = { it.item.id }) { row ->
            val enter: (() -> Unit)? = if (row.enterable) ({ vm.enter(row.item.id) }) else null
            ItemRow(
                item = row.item,
                rowTag = Tags.browseRow(row.item.id),
                enterTag = Tags.browseEnter(row.item.id),
                onOpen = { if (state.pickMode == null) vm.open(row.item.id) else vm.select(row.item.id) },
                onEnter = enter,
                enabled = !row.disabled,
                selected = row.selected,
            )
        }
        if (state.rows.isEmpty() && !state.loading) {
            item {
                Text(
                    text = if (state.searching) "No matches" else "Nothing here yet",
                    style = MaterialTheme.typography.body,
                    modifier = Modifier.testTag(Tags.BROWSE_EMPTY),
                )
            }
        }
        state.capped?.let { cap -> item { Text("First $cap matches", style = MaterialTheme.typography.body) } }
    }
}

@Composable
private fun TopLevelRow(
    selected: Boolean,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = SECONDARY_DP).testTag(Tags.BROWSE_PICK_ROOT),
    ) {
        Text(if (selected) "✓ Top level" else "Top level")
    }
}

@Composable
private fun TrashList(
    state: BrowseUiState,
    vm: BrowseViewModel,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier) {
        // Keyed by item id: `TrashActions` hands `HoldToConfirm` a `{ vm.purge(entry.item.id) }` that the
        // gesture captures, so an index-keyed slot reused by a different entry after a refetch would purge the
        // item that used to sit there. Purge is irreversible; the key makes the slot follow the id.
        items(state.trash, key = { it.item.id }) { entry ->
            ItemRow(
                item = entry.item,
                rowTag = Tags.browseRow(entry.item.id),
                enterTag = Tags.browseEnter(entry.item.id),
                onOpen = { vm.open(entry.item.id) },
                onEnter = null,
                subtitle = if (entry.contains > 0) "${entry.contains} inside" else null,
                trailing = if (state.canEdit) ({ TrashActions(entry.item.id, state, vm) }) else null,
            )
        }
        if (state.trash.isEmpty() && !state.loading) {
            item {
                Text(
                    text = "Trash is empty",
                    style = MaterialTheme.typography.body,
                    modifier = Modifier.testTag(Tags.BROWSE_EMPTY),
                )
            }
        }
        if (state.trashCapped) {
            item { Text("First ${BrowseViewModel.TRASH_CAP} entries", style = MaterialTheme.typography.body) }
        }
    }
}

@Composable
private fun TrashActions(
    itemId: String,
    state: BrowseUiState,
    vm: BrowseViewModel,
) {
    TextButton(
        onClick = { vm.restore(itemId) },
        enabled = !state.busy,
        modifier = Modifier.heightIn(min = SECONDARY_DP).testTag(Tags.browseRestore(itemId)),
    ) {
        Text("Restore")
    }
    // `width(IntrinsicSize.Max)` is load-bearing. `HoldToConfirm` is built for a bar button: its body is
    // `fillMaxWidth()`, so as an unweighted child of `ItemRow`'s row it is measured against the whole
    // remaining width and takes all of it, leaving the `weight(1f)` body — the item's name — zero dp. The
    // first e2e run of flow 11a screenshotted exactly that: two trash rows reading "Restore  Purge" and
    // naming nothing. This bounds it to the width its own content needs, which the name then keeps.
    HoldToConfirm(
        onConfirmed = { vm.purge(itemId) },
        enabled = !state.busy,
        modifier =
            Modifier
                .width(IntrinsicSize.Max)
                .heightIn(min = SECONDARY_DP)
                .testTag(Tags.browsePurge(itemId)),
    ) {
        Text("Purge")
    }
}

/** The bottom 40 %: the error banner, then the mode's own controls (3.3). */
@Composable
private fun BrowseBar(
    state: BrowseUiState,
    vm: BrowseViewModel,
) {
    ThumbBar {
        state.error?.let { error ->
            ErrorBanner(
                error = error,
                tag = Tags.BROWSE_ERROR,
                codeTag = Tags.BROWSE_ERROR_CODE,
                retryTag = Tags.BROWSE_ERROR_RETRY,
                onRetry = { vm.retry() },
            )
        }
        when {
            // The pick and Trash arms keep precedence, so neither mode ever shows the create control.
            state.pickMode != null -> PickBar(state, vm)
            state.tab == BrowseTab.Trash -> EmptyTrashBar(state, vm)
            state.creating -> CreatePanel(state, vm)
            else -> {
                if (state.canShowCreate) {
                    TextButton(
                        onClick = { vm.toggleCreate() },
                        modifier = Modifier.fillMaxWidth().heightIn(min = SECONDARY_DP).testTag(Tags.BROWSE_CREATE),
                    ) { Text("New item") }
                }
                SearchField(state, vm)
            }
        }
    }
}

/** 4.7: a name and **Add**. The search field steps aside while it is open — the ThumbBar is 40 % of one screen. */
@Composable
private fun CreatePanel(
    state: BrowseUiState,
    vm: BrowseViewModel,
) {
    // The same node and the same tag as the closed state: one node, one tag, so the panel adds no cancel node.
    TextButton(
        onClick = { vm.toggleCreate() },
        modifier = Modifier.fillMaxWidth().heightIn(min = SECONDARY_DP).testTag(Tags.BROWSE_CREATE),
    ) { Text("Cancel") }
    OutlinedTextField(
        value = state.createName,
        onValueChange = { vm.setCreateName(it) },
        singleLine = true,
        label = { Text("Name") },
        modifier = Modifier.fillMaxWidth().heightIn(min = SECONDARY_DP).testTag(Tags.BROWSE_CREATE_NAME),
    )
    Button(
        onClick = { vm.create() },
        enabled = state.canCreate,
        modifier = Modifier.fillMaxWidth().heightIn(min = PRIMARY_DP).testTag(Tags.BROWSE_CREATE_CONFIRM),
    ) { Text("Add") }
}

@Composable
private fun PickBar(
    state: BrowseUiState,
    vm: BrowseViewModel,
) {
    val label = if (state.pickMode is PickMode.MoveTarget) "Move here" else "Attach here"
    Button(
        onClick = { vm.pickHere() },
        enabled = state.canPickHere,
        modifier = Modifier.fillMaxWidth().heightIn(min = PRIMARY_DP).testTag(Tags.BROWSE_PICK_HERE),
    ) {
        Text(text = state.targetName?.let { "$label — $it" } ?: label)
    }
    TextButton(
        onClick = { vm.cancelPick() },
        modifier = Modifier.fillMaxWidth().heightIn(min = SECONDARY_DP).testTag(Tags.BROWSE_PICK_CANCEL),
    ) {
        Text("Cancel")
    }
}

@Composable
private fun EmptyTrashBar(
    state: BrowseUiState,
    vm: BrowseViewModel,
) {
    if (!state.canEdit) return
    HoldToConfirm(
        onConfirmed = { vm.emptyTrash() },
        enabled = !state.busy && state.trash.isNotEmpty(),
        modifier = Modifier.fillMaxWidth().heightIn(min = PRIMARY_DP).testTag(Tags.BROWSE_EMPTY_TRASH),
    ) {
        Text("Empty trash")
    }
}

@Composable
private fun SearchField(
    state: BrowseUiState,
    vm: BrowseViewModel,
) {
    OutlinedTextField(
        value = state.query,
        onValueChange = { vm.setQuery(it) },
        singleLine = true,
        label = { Text("Search") },
        modifier = Modifier.fillMaxWidth().heightIn(min = PRIMARY_DP).testTag(Tags.BROWSE_SEARCH),
    )
}
