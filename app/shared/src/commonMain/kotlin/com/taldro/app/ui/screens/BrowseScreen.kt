package com.taldro.app.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import com.taldro.app.ai.AiCopy
import com.taldro.app.images.thumbRef
import com.taldro.app.print.PrintLabelSwitch
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.BackTarget
import com.taldro.app.ui.components.Breadcrumb
import com.taldro.app.ui.components.CreateNumberField
import com.taldro.app.ui.components.EmptyState
import com.taldro.app.ui.components.EmptyStateAction
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.ItemCard
import com.taldro.app.ui.components.ItemRow
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.ProgressHairline
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.icons.TaldroIcons
import com.taldro.app.ui.nav.Navigator
import com.taldro.app.vm.BrowseEvent
import com.taldro.app.vm.BrowseScope
import com.taldro.app.vm.BrowseUiState
import com.taldro.app.vm.BrowseView
import com.taldro.app.vm.BrowseViewModel
import com.taldro.app.vm.PickMode
import com.taldro.app.vm.PickSelection
import com.taldro.app.vm.ReceiptCopy
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.foundation.lazy.grid.items as gridItems

private val PRIMARY_DP = PRIMARY_TARGET_DP.dp
private val SECONDARY_DP = SECONDARY_TARGET_DP.dp

/** The token file's compact in-content control. The scope, sort and view controls are all one of these. */
private val COMPACT_DP = 34.dp

private const val GUTTER_DP = 16
private const val COLUMNS = 2

/**
 * A PLACE — one level of the tree (`BrowseRoute`; spec 4.7, redesign spec 3.3). It answers "what is in here",
 * and the header answers "where is here" once, at the top, so nothing in the list below repeats it: this is a
 * SINGLE-LOCATION list, so it is photo cards with no locate line, and that split is the design's one
 * structural rule (§1c). The rows/cards toggle is the escape hatch for a level of forty identical bins.
 *
 * Top to bottom: a back bar (a 48 dp back target, then the breadcrumb — the separate **Up** button is retired,
 * because the crumb above the current one IS Up); the identity row, which is the only thing on the screen that
 * says where you are; the search field, ABOVE the list it filters rather than under it in a bar; the scope,
 * sort and view controls; the grid; and the `ThumbBar`.
 *
 * PICK MODE is behaviourally untouched. It composes rows rather than cards, no search field, no scope row and
 * no create control — exactly what it composed before — the pinned **Top level** row at the root, and
 * [RecordPicksWhileResumed] with the same RESUMED scoping, which is the only thing that keeps two live pickers
 * from both recording one scan.
 *
 * The view model owns every decision; this screen turns `BrowseEvent`s into `Navigator` calls and nothing else,
 * except `OpenItem`, which goes to [onOpenItem].
 */
@Composable
fun BrowseScreen(
    vm: BrowseViewModel,
    navigator: Navigator,
    modifier: Modifier = Modifier,
    images: ImageLoader? = null,
    onOpenItem: (String) -> Unit = {},
    /** `GET /server`'s `ai.drafts`: false composes no camera control in the create panel at all. */
    aiDrafts: Boolean = false,
    onDraftFromPhoto: () -> Unit = {},
    /** #377: **AI add from receipt here**; null hides it (no `ai.receipts` on this server). */
    onReceipt: (() -> Unit)? = null,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    NavigateOnEvent(vm, navigator, onOpenItem)
    RecordPicksWhileResumed(vm)

    Box(modifier.fillMaxSize().testTag(Tags.BROWSE_ROOT)) {
        // The window is edge-to-edge (`MainActivity` sets no `decorFitsSystemWindows`), so this screen keeps
        // itself off all three insets. `statusBarsPadding`: the back bar is the first child, and without it the
        // back target and the crumbs sit under the status bar, where a thumb cannot reach them and Maestro
        // reports them as not found. `navigationBarsPadding`: the `ThumbBar`'s last control is otherwise inside
        // the gesture strip, where the tap goes to the system. It comes before `imePadding`, which consumes what
        // it already paid, so the keyboard never adds that height twice. `imePadding`: the search field and the
        // **New item** field both raise the keyboard.
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding(),
        ) {
            ProgressHairline(visible = state.loading || state.busy)
            BackBar(state, vm)
            IdentityRow(state, images)
            if (state.pickMode == null) {
                SearchRow(state, vm)
                BrowseScopeSortRow(state, vm::setScope, vm::cycleSort, vm::toggleView)
                (state.scopeCaveat ?: state.sortCaveat)?.let { Caveat(it) }
            }
            Contents(state, vm, images, Modifier.weight(1f).fillMaxWidth())
            // A viewer outside a pick has nothing to put in the bar now that search lives above the list, and an
            // empty 88 dp band is the "void" the content-height bar was built to remove.
            if (state.error != null || state.pickMode != null || state.canShowCreate) {
                BrowseBar(state, vm, aiDrafts, onDraftFromPhoto, onReceipt)
            }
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
                BrowseEvent.PopToScan -> navigator.popToScan()
                is BrowseEvent.PrintLabels -> navigator.openLabels(event.ids)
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
 * A 48 dp back target, then the trail. `browse.up` is gone: a breadcrumb whose every crumb is a 48 dp target
 * already contains Up — it is the crumb above the current one — and a trail plus an Up button was two controls
 * for one idea. The back target stays, because every pushed destination carries one (redesign spec 2.4) and
 * because at the root level there is no crumb above to press.
 */
@Composable
private fun BackBar(
    state: BrowseUiState,
    vm: BrowseViewModel,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = SECONDARY_DP).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BackTarget(onBack = { vm.up() }, tag = Tags.BROWSE_BACK)
        Breadcrumb(
            root = state.inventoryName,
            rootTag = Tags.BROWSE_CRUMB_ROOT,
            crumbs = state.crumbs,
            tagFor = { id -> Tags.browseCrumb(id) },
            onRoot = { vm.crumb(null) },
            onCrumb = { id -> vm.crumb(id) },
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * The place itself: its own reserved 56 dp photo, its name at h2, and one dimmed line counting what is in it.
 * This is the block that lets every card below drop its locate line, so it is not decoration — it is the
 * header carrying the ancestry the list no longer repeats.
 */
@Composable
private fun IdentityRow(
    state: BrowseUiState,
    images: ImageLoader?,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = IDENTITY_DP.dp)
            .padding(horizontal = GUTTER_DP.dp, vertical = 4.dp)
            .testTag(Tags.BROWSE_IDENTITY),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Only a real place has a photograph; at the root level there is no item to photograph, so no reserved
        // box is painted — an empty square standing in for the whole inventory would be a promise of a picture
        // that can never arrive.
        if (state.parentId != null) {
            Box(
                Modifier
                    .size(IDENTITY_PHOTO_DP.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                val thumb = state.levelItem?.thumbRef()
                if (thumb != null) {
                    AsyncImage(
                        model = thumb,
                        imageLoader = images ?: SingletonImageLoader.get(LocalPlatformContext.current),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = state.levelName,
                style = MaterialTheme.typography.headlineMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            // Null while searching and on an empty level: the result set is not the place, and the empty panel
            // below already says so. The row then carries the name alone rather than a counted falsehood.
            state.contentsLine?.let { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * The search field, ABOVE the list it filters — the inverse of the old screen, where it was the last child of
 * a 40 % bar, physically below the results and shrinking them further when the keyboard opened.
 *
 * The **Search everywhere** chip appears beside it only while a level-scoped query is actually typed, which is
 * the only moment it would do anything; it is the same decision as the scope row, taken from the other end.
 */
@Composable
private fun SearchRow(
    state: BrowseUiState,
    vm: BrowseViewModel,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = GUTTER_DP.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = state.query,
            onValueChange = { vm.setQuery(it) },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            leadingIcon = { Icon(TaldroIcons.Search, contentDescription = null) },
            placeholder = {
                Text(
                    text = if (state.parentId == null) "Search the top level" else "Search inside ${state.levelName}",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            modifier = Modifier.weight(1f).heightIn(min = SECONDARY_DP).testTag(Tags.BROWSE_SEARCH),
        )
        if (state.searching && state.scope == BrowseScope.ThisLevel) {
            TextButton(
                onClick = { vm.setScope(BrowseScope.Everywhere) },
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = COMPACT_DP).testTag(Tags.BROWSE_SEARCH_EVERYWHERE),
            ) {
                Text("Search everywhere", style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            }
        }
    }
}

/**
 * The web's own control and the web's own labels. Inside a Place the default is **This level** — the level is
 * what the screen is about — and the scope steers the SEARCH: with a blank query a Place always shows its own
 * level, because a flat listing of everything is Home's screen. The caveat line says so rather than leaving
 * **Everything** selected over a list that is plainly one level.
 *
 * TWO controls, not four. The scope is a two-way choice, one half of it filled; sort and view are single chips
 * that SHOW the current value and cycle it. Until step 6's review they were all four bare [TextButton]s in one
 * row, so "Everything | This level | As added | Cards" read as one four-way group with three of its options
 * apparently unselected — the screenshots make the mistake obvious. A [ValueChip] is a different KIND of thing:
 * a bordered chip with a chevron, the ordinary dropdown affordance, so its label reads as a current value
 * rather than as an option not taken.
 *
 * Public (like `SearchField` on Home) so an instrumented test can lay the row out; it takes the state and three
 * lambdas rather than a view model for the same reason.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrowseScopeSortRow(
    state: BrowseUiState,
    onScope: (BrowseScope) -> Unit,
    onSort: () -> Unit,
    onView: () -> Unit,
) {
    // Two groups in a FlowRow, as Home's row: one line at the default font, two at 200 % instead of the
    // view chip being squeezed to 0 dp.
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = GUTTER_DP.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ScopeButton("Everything", state.scope == BrowseScope.Everywhere, Tags.BROWSE_SCOPE_ALL) {
                onScope(BrowseScope.Everywhere)
            }
            ScopeButton("This level", state.scope == BrowseScope.ThisLevel, Tags.BROWSE_SCOPE_LEVEL) {
                onScope(BrowseScope.ThisLevel)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ValueChip(
                value = state.sort.label,
                affordance = SORT_AFFORDANCE,
                tag = Tags.BROWSE_SORT,
                onClick = onSort,
            )
            ValueChip(
                value = if (state.view == BrowseView.Cards) "Cards" else "Rows",
                affordance = VIEW_AFFORDANCE,
                tag = Tags.BROWSE_VIEW,
                onClick = onView,
            )
        }
    }
}

/**
 * A current value plus the chevron that says it can be changed — the dropdown idiom, spent on a control that
 * cycles rather than opens a menu, because the choice is two or three deep and a menu for that is a second tap
 * for nothing. The BORDER is the load-bearing part: it is what keeps the chip from reading as one more
 * unselected [ScopeButton] beside it.
 *
 * The chevron carries the only content description in the row. That is deliberate and it is what a test reads:
 * a scope button is an option (`selected` semantics, no description), a chip is a value you can change.
 */
@Composable
private fun ValueChip(
    value: String,
    affordance: String,
    tag: String,
    onClick: () -> Unit,
) {
    OutlinedButton(
        border = homeScanOutline(),
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        // Tight, because the row this sits in already fills a 411 dp phone edge to edge with four controls on
        // it: the chevron has to be paid for out of padding, or the view chip falls off the right of the screen
        // — where Maestro cannot tap it either. `BrowseControlsTest` measures the row against that width.
        contentPadding = PaddingValues(start = 8.dp, end = 2.dp),
        modifier = Modifier.heightIn(min = COMPACT_DP).testTag(tag),
    ) {
        Text(value, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        Icon(
            imageVector = TaldroIcons.Chevron,
            contentDescription = affordance,
            // The set has one chevron and it points the way a row descends. A quarter turn is the whole
            // difference between "there is more this way" and "this opens downwards"; a second glyph for that
            // would be a second thing to keep in step.
            modifier = Modifier.size(CHEVRON_DP.dp).rotate(QUARTER_TURN),
        )
    }
}

/**
 * Both halves stay **enabled**: disabling the one you are standing on renders the open choice greyed out and
 * the other one live, which is the affordance exactly inverted. The current one is marked instead — a filled
 * [Button] against the other half's [TextButton], plus the `selected` semantics flag a screen reader reads.
 *
 * Both halves also take the SAME content padding. Material gives a filled button 24 dp a side and a text
 * button 12, so the selected half of a two-way choice was 24 dp wider than the unselected one for no reason
 * anyone could read — and those 24 dp are what [ValueChip]'s chevrons are paid for out of, on a row that
 * already fills a 411 dp phone.
 */
@Composable
private fun ScopeButton(
    label: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val modifier =
        Modifier
            .heightIn(min = COMPACT_DP)
            .semantics { this.selected = selected }
            .testTag(tag)
    val padding = PaddingValues(horizontal = 12.dp)
    if (selected) {
        Button(
            onClick = onClick,
            shape = MaterialTheme.shapes.medium,
            contentPadding = padding,
            modifier = modifier,
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        }
    } else {
        TextButton(
            onClick = onClick,
            shape = MaterialTheme.shapes.medium,
            contentPadding = padding,
            modifier = modifier,
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        }
    }
}

/** 12/400 dimmed, and composed only when a cap is actually in play. Not a permanent apology line. */
@Composable
private fun Caveat(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = GUTTER_DP.dp),
    )
}

@Composable
private fun Contents(
    state: BrowseUiState,
    vm: BrowseViewModel,
    images: ImageLoader?,
    modifier: Modifier = Modifier,
) {
    when {
        state.pickMode != null || state.view == BrowseView.Rows -> RowsList(state, vm, modifier)
        else -> CardGrid(state, vm, images, modifier)
    }
}

/** The 2-up grid of §3.3: THE CARD, twice across, 16 dp gutter and 16 dp gap. */
@Composable
private fun CardGrid(
    state: BrowseUiState,
    vm: BrowseViewModel,
    images: ImageLoader?,
    modifier: Modifier = Modifier,
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(COLUMNS),
        modifier = modifier,
        contentPadding = PaddingValues(GUTTER_DP.dp),
        horizontalArrangement = Arrangement.spacedBy(GUTTER_DP.dp),
        verticalArrangement = Arrangement.spacedBy(GUTTER_DP.dp),
    ) {
        // Keyed by item id, not by index: an unkeyed grid re-anchors the scroll position by index whenever the
        // level is refetched, and a reused slot keeps the previous cell's captured callbacks.
        gridItems(state.rows, key = { it.item.id }) { row ->
            ItemCard(
                item = row.item,
                rowTag = Tags.browseRow(row.item.id),
                enterTag = Tags.browseEnter(row.item.id),
                onOpen = { vm.open(row.item.id) },
                // A leaf composes no count control at all, which is what makes a box and a thing tell apart
                // with no photograph. In CARDS an empty box has no control either — its door is the card body,
                // then `Item`'s own "Open inside" (§5). In ROWS every item gets an enter target.
                onEnter = if (row.hasChildren) ({ vm.enter(row.item.id) }) else null,
                images = images,
                enabled = !row.disabled,
                selected = row.selected,
            )
        }
        item(span = { GridItemSpan(maxLineSpan) }) { Footer(state, vm) }
    }
}

/** The rows half of the toggle, and the one idiom a pick uses: denser, and it carries the selection highlight. */
@Composable
private fun RowsList(
    state: BrowseUiState,
    vm: BrowseViewModel,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier.padding(horizontal = GUTTER_DP.dp)) {
        if (state.pickMode is PickMode.MoveTarget && state.parentId == null && !state.searching) {
            item { TopLevelRow(selected = state.selection == PickSelection.Root, onClick = { vm.selectRoot() }) }
        }
        // Keyed by item id, not by index: a slot reused across a refetch would otherwise keep the previous
        // row's captured callbacks, and an unkeyed list re-anchors the scroll position by index.
        items(state.rows, key = { it.item.id }) { row ->
            ItemRow(
                item = row.item,
                rowTag = Tags.browseRow(row.item.id),
                enterTag = Tags.browseEnter(row.item.id),
                onOpen = {
                    when (state.pickMode) {
                        null -> vm.open(row.item.id)
                        // The label pick collects, so a tap adds and a second tap takes back; the other two
                        // pickers choose one target, so a tap replaces.
                        PickMode.Labels -> vm.toggleLabelPick(row.item.id)
                        else -> vm.select(row.item.id)
                    }
                },
                // Every row descends, `child_count` zero included: an empty box used to be the one thing in
                // the app with no door into it from a list at all (§5).
                onEnter = { vm.enter(row.item.id) },
                enabled = !row.disabled,
                selected = row.selected,
            )
        }
        item { Footer(state, vm) }
    }
}

/**
 * The paging sentinel, its keyboard-reachable twin, the empty state and the terminator — one block, because
 * exactly one of them is ever the right thing to compose.
 *
 * The sentinel is keyed on `rows.size`: it re-fires when a page lands and it is still on screen, which is what
 * keeps a fast flick paging, and it does not re-fire on an unrelated recomposition. `loadMore()` is itself
 * guarded, so a sentinel that fires while a fetch is in flight costs nothing.
 */
@Composable
private fun Footer(
    state: BrowseUiState,
    vm: BrowseViewModel,
) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state.rows.isEmpty() && !state.loading) {
            Empty(state, vm)
            return@Column
        }
        if (state.morePages) {
            LaunchedEffect(state.rows.size) { vm.loadMore() }
            TextButton(
                onClick = { vm.loadMore() },
                enabled = !state.loadingMore,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = SECONDARY_DP).testTag(Tags.BROWSE_LOAD_MORE),
            ) {
                Text(if (state.loadingMore) "Loading…" else "Load more")
            }
        }
        state.terminator?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag(Tags.BROWSE_TERMINATOR),
            )
        }
    }
}

/**
 * A dashed panel that says what is missing and offers the one thing to do about it, replacing the bare
 * `Text("Nothing here yet")` this screen used to render. A search that found nothing says plainly what the
 * field matches — `name ilike $4 or description ilike $4` is what the handler runs, so not tags and not
 * property values — because a silent zero over a tag-shaped query is the screen lying about its own reach.
 */
@Composable
private fun Empty(
    state: BrowseUiState,
    vm: BrowseViewModel,
) {
    if (state.searching) {
        EmptyState(
            title = "No matches",
            body = "Search looks at names and descriptions — not tags, and not the details in a property.",
            modifier = Modifier.testTag(Tags.BROWSE_EMPTY),
        )
    } else {
        EmptyState(
            title = "Nothing is in here yet",
            body = "Put something in, or scan things into this box.",
            action =
                if (state.canShowCreate) {
                    EmptyStateAction("Put something in", Tags.BROWSE_EMPTY_CREATE) { vm.toggleCreate() }
                } else {
                    null
                },
            modifier = Modifier.testTag(Tags.BROWSE_EMPTY),
        )
    }
}

@Composable
private fun TopLevelRow(
    selected: Boolean,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().heightIn(min = SECONDARY_DP).testTag(Tags.BROWSE_PICK_ROOT),
    ) {
        Text(if (selected) "✓ Top level" else "Top level")
    }
}

/**
 * The thumb zone (3.3, as amended): the error banner, then the mode's own controls, primary LAST — the bar is
 * as tall as its content now, and its guarantee is that the primary is bottom-anchored.
 */
@Composable
private fun BrowseBar(
    state: BrowseUiState,
    vm: BrowseViewModel,
    aiDrafts: Boolean,
    onDraftFromPhoto: () -> Unit,
    onReceipt: (() -> Unit)?,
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
            // The pick arm keeps precedence, so a pick never shows the create control.
            state.pickMode != null -> BrowsePickBar(state, vm::pickHere, vm::cancelPick)
            state.creating -> CreatePanel(state, vm, aiDrafts, onDraftFromPhoto, onReceipt)
            state.canShowCreate -> {
                // The strongest workflow in the app, and before this it was reachable only from a text button
                // near the bottom of Item's scroll. Only a real box can be stowed into.
                if (state.parentId != null) {
                    OutlinedButton(
                        border = homeScanOutline(),
                        onClick = { vm.stowIntoLevel() },
                        shape = MaterialTheme.shapes.medium,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = SECONDARY_DP)
                                .testTag(Tags.BROWSE_STOW_INTO),
                    ) { Text("Scan things into this") }
                }
                // Spec "Printing": the third entry point. It re-opens this level as a label pick rather than
                // printing anything, because what to print is a choice and this screen is the list to make it on.
                OutlinedButton(
                    border = homeScanOutline(),
                    onClick = { vm.startLabelPick() },
                    shape = MaterialTheme.shapes.medium,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = SECONDARY_DP)
                            .testTag(Tags.BROWSE_PRINT_LABELS),
                ) { Text("Print labels") }
                Button(
                    onClick = { vm.toggleCreate() },
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth().heightIn(min = PRIMARY_DP).testTag(Tags.BROWSE_CREATE),
                ) { Text("New item here") }
            }
        }
    }
}

/** 4.7: a name and **Add**. The same node and the same tag as the closed state, so the panel adds no cancel node. */
@Composable
private fun CreatePanel(
    state: BrowseUiState,
    vm: BrowseViewModel,
    aiDrafts: Boolean,
    onDraftFromPhoto: () -> Unit,
    onReceipt: (() -> Unit)?,
) {
    TextButton(
        onClick = { vm.toggleCreate() },
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().heightIn(min = SECONDARY_DP).testTag(Tags.BROWSE_CREATE),
    ) { Text("Cancel") }
    // ONE row, as on Home and for the same reason: this panel lives in a `ThumbBar` that caps at 45 % of the
    // screen, and a second full-width field pushes **Add** off the bottom edge.
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = state.createName,
            onValueChange = { vm.setCreateName(it) },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            label = { Text("Name") },
            modifier = Modifier.weight(1f).heightIn(min = SECONDARY_DP).testTag(Tags.BROWSE_CREATE_NAME),
        )
        // Optional, and the SAME control Home composes, down to the helper line (API section 9): this panel
        // creates INSIDE a box, which is where most things are added, so a number-only-on-Home affordance
        // would miss the case the feature exists for.
        CreateNumberField(
            value = state.createNumber,
            hint = state.createNumberHint,
            onValueChange = { vm.setCreateNumber(it) },
        )
        // The third way to start an item, on the same line as the other two and for the same reason Home
        // gives: this panel lives in a `ThumbBar` that caps at 45 % of the screen. Icon-only, with the
        // fixed copy as its accessible name, so the words and the action agree.
        if (aiDrafts) {
            IconButton(
                onClick = onDraftFromPhoto,
                modifier = Modifier.size(SECONDARY_DP).testTag(Tags.BROWSE_CREATE_PHOTO),
            ) { Icon(TaldroIcons.Camera, contentDescription = AiCopy.ACTION) }
        }
    }
    // #377: a receipt's lines become items in THIS box. A full-width secondary under the row: the row already
    // holds the field, the number and the camera, and a fourth icon there would be a guess at its meaning.
    if (onReceipt != null) {
        OutlinedButton(
            border = homeScanOutline(),
            onClick = onReceipt,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().heightIn(min = SECONDARY_DP).testTag(Tags.RECEIPT_ENTRY_HERE),
        ) { Text(ReceiptCopy.ENTRY_HERE) }
    }
    // Print label (#420): nothing at all while this inventory has no printer.
    PrintLabelSwitch(state = vm.printState.collectAsState().value, onToggle = vm::setPrintOn)
    Button(
        onClick = { vm.create() },
        enabled = state.canCreate,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().heightIn(min = PRIMARY_DP).testTag(Tags.BROWSE_CREATE_CONFIRM),
    ) { Text("Add") }
}

/**
 * **Cancel** first, **Move here** LAST. [BrowseBar]'s rule — and [ThumbBar]'s guarantee — is that the primary
 * action is the bar's last child, because the bar bottom-aligns its children and that is what keeps the primary
 * under the thumb. This bar had the two the other way round, so the one control a pick exists to reach sat a
 * whole 48 dp row further from the bottom of the screen than the one that throws the pick away, on every pick
 * in the app. It is the one part of the screen the redesign did not touch, which is exactly how it was missed.
 *
 * Public, and taking lambdas rather than a view model, so the order is pinned by an instrumented test.
 */
@Composable
fun BrowsePickBar(
    state: BrowseUiState,
    onPickHere: () -> Unit,
    onCancel: () -> Unit,
) {
    TextButton(
        onClick = onCancel,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().heightIn(min = SECONDARY_DP).testTag(Tags.BROWSE_PICK_CANCEL),
    ) {
        Text("Cancel")
    }
    // The label pick collects rather than choosing a target, so its primary counts instead of naming one —
    // and it carries its own tag, because a flow that means "print" must not match "move here".
    if (state.pickMode is PickMode.Labels) {
        Button(
            onClick = onPickHere,
            enabled = state.canPickHere,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().heightIn(min = PRIMARY_DP).testTag(Tags.BROWSE_PICK_LABELS),
        ) {
            Text("Print labels (${state.labelPicks.size})")
        }
        return
    }
    val label = if (state.pickMode is PickMode.MoveTarget) "Move here" else "Attach here"
    Button(
        onClick = onPickHere,
        enabled = state.canPickHere,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().heightIn(min = PRIMARY_DP).testTag(Tags.BROWSE_PICK_HERE),
    ) {
        Text(text = state.targetName?.let { "$label — $it" } ?: label)
    }
}

private const val CHEVRON_DP = 16
private const val QUARTER_TURN = 90f
private const val SORT_AFFORDANCE = "Change the order"
private const val VIEW_AFFORDANCE = "Change the view"

private const val IDENTITY_DP = 72
private const val IDENTITY_PHOTO_DP = 56
