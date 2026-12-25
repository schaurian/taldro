package com.taldro.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.ai.AiCopy
import com.taldro.app.auth.SessionNotice
import com.taldro.app.auth.VerificationState
import com.taldro.app.platform.HomeLayout
import com.taldro.app.platform.HomeScope
import com.taldro.app.platform.HomeSort
import com.taldro.app.print.PrintLabelSwitch
import com.taldro.app.scan.Resolution
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannerState
import com.taldro.app.tape.RowStatus
import com.taldro.app.tape.TapeRow
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.COMPACT_TARGET_DP
import com.taldro.app.ui.components.CreateNumberField
import com.taldro.app.ui.components.EmptyState
import com.taldro.app.ui.components.EmptyStateAction
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.ItemCard
import com.taldro.app.ui.components.LocateRow
import com.taldro.app.ui.components.MeaningRow
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.ProgressHairline
import com.taldro.app.ui.components.QueuedChip
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.components.ScanStateBloom
import com.taldro.app.ui.components.TaldroMark
import com.taldro.app.ui.components.TapeStrip
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.components.VerificationBanner
import com.taldro.app.ui.icons.TaldroIcons
import com.taldro.app.ui.nav.BrowseRoute
import com.taldro.app.ui.nav.DraftRoute
import com.taldro.app.ui.nav.Navigator
import com.taldro.app.ui.text.ImportCopy
import com.taldro.app.ui.text.numberShaped
import com.taldro.app.ui.theme.ExtendedColors
import com.taldro.app.ui.theme.body
import com.taldro.app.ui.theme.extended
import com.taldro.app.vm.HomeEvent
import com.taldro.app.vm.HomeUiState
import com.taldro.app.vm.HomeViewModel
import com.taldro.app.vm.PlaceCopy
import com.taldro.app.vm.ScanViewModel
import com.taldro.app.vm.detailsRoute
import kotlin.math.roundToInt

/**
 * Home — the body of `ScanRoute` (redesign spec 2.1, 3.1). The route keeps its name, its place at the bottom
 * of a never-popped stack and its `ScanHost.Scan` identity; what changed is what it RENDERS. Where there was a
 * status line over a void there is now the whole inventory: searchable, scoped, sorted, cursor-paged, every
 * row carrying a photograph and a locate line. Launch lands you in your possessions.
 *
 * Top to bottom: the place bar, the scan strip, the session notice, the search field, the scope/sort row, the
 * cap caveat, the list, the tape strip over the list, and the thumb bar. Three insets on the root in the order
 * the shared rules fix — `statusBarsPadding` → `navigationBarsPadding` → `imePadding` — because the search
 * field and the create field are both editors and the keyboard would otherwise bury the primary.
 *
 * The scanner did not need a screen: NFC is armed app-wide, the resolve sheet floats above the NavHost, and
 * the camera is an overlay. What it needed was to stay VISIBLE, and it has two things here — the 28 dp strip,
 * and the ~800 ms full-bleed bloom of the owner's answer to 9.2, which is what lets the colour of the screen
 * be read from across a garage now that the inventory fills it.
 */
@Composable
@OptIn(ExperimentalComposeUiApi::class) // BackHandler, as `DraftScreen` uses it.
@Suppress("LongParameterList", "LongMethod")
fun HomeScreen(
    vm: HomeViewModel,
    scan: ScanViewModel,
    navigator: Navigator,
    debug: Boolean,
    notice: SessionNotice?,
    onDismissNotice: () -> Unit,
    onOpenItem: (String) -> Unit,
    onCamera: () -> Unit,
    /** `GET /server`'s `ai.drafts`: false composes no camera control in the create panel at all. */
    aiDrafts: Boolean,
    onDraftFromPhoto: () -> Unit,
    /** **Add details** (review r1): the whole New item form, for the create panel's place and typed name. */
    onAddDetails: (DraftRoute) -> Unit = {},
    /** `GET /server`'s `ai.find` (#342): false composes no **AI photo** option on the look-up panel. */
    aiFind: Boolean = false,
    onFindByPhoto: () -> Unit = {},
    verification: VerificationState,
    onResendVerification: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val scanState by scan.state.collectAsStateWithLifecycle()
    val scanner by scan.scanner.collectAsStateWithLifecycle()
    val status by scan.status.collectAsStateWithLifecycle()
    val tape by scan.tape.collectAsStateWithLifecycle()
    val sessionCount by scan.sessionCount.collectAsStateWithLifecycle()
    val banner by scan.banner.collectAsStateWithLifecycle()

    var expanded by remember { mutableStateOf(false) }
    var lookup by rememberSaveable { mutableStateOf<String?>(null) }
    // Measured, not assumed: the bloom settles into the strip's real rectangle, so the animation is exact on
    // any status-bar height and at any font scale rather than at the one the numbers in the spec were written
    // for. `positionInRoot` is the window origin here — the scan route fills the window under an edge-to-edge
    // decor, and this Box pays no inset.
    var stripTopPx by remember { mutableIntStateOf(0) }
    var stripHeightPx by remember { mutableIntStateOf(0) }

    // How much of the list the tape strip covers. It is the strip's measured height while a session is on
    // screen and zero otherwise — a stale height would leave a gap under a list with no strip over it.
    var stripOverlapPx by remember { mutableIntStateOf(0) }

    // App sweep 2, #3: typing a search with the keyboard up left the results ZERO rows tall on a phone -- the
    // header rows, the banners, the tape and the thumb bar took everything the keyboard did not. While the
    // search has focus AND the keyboard is up, only the place bar, the field and its scope row stay.
    var searchFocused by remember { mutableStateOf(false) }
    val keyboardUp = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val chrome = homeChrome(searchFocused = searchFocused, keyboardUp = keyboardUp, hasTape = sessionCount > 0)
    if (!chrome.tape && stripOverlapPx != 0) stripOverlapPx = 0

    RefreshOnResume(vm)
    val lookupRequested by navigator.lookupRequested.collectAsStateWithLifecycle()
    LaunchedEffect(lookupRequested) {
        if (lookupRequested) {
            lookup = ""
            navigator.lookupOpened()
        }
    }
    LaunchedEffect(vm, navigator) {
        vm.events.collect { event ->
            when (event) {
                is HomeEvent.OpenItem -> onOpenItem(event.id)
                is HomeEvent.EnterLevel -> navigator.openBrowse(event.route)
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding(),
        ) {
            PlaceBar(
                state = state,
                onInventories = navigator::openInventories,
                onHub = navigator::openHub,
                // Spelled as a lambda and not as `navigator::openAsk`: that method has a defaulted parameter,
                // so a reference to it does not match `() -> Unit`.
                onAsk = { navigator.openAsk() },
            )
            // App sweep 2, #3: one block, folded away together while a search is being typed.
            if (chrome.header) {
                ScanStrip(
                    state = scanState,
                    scanner = scanner,
                    status = status,
                    onLookup = { lookup = "" },
                    onTapToScan = scan::rearm,
                    modifier =
                        Modifier.onGloballyPositioned { coords ->
                            stripTopPx = coords.positionInRoot().y.roundToInt()
                            stripHeightPx = coords.size.height
                        },
                )
                SessionNoticeLine(notice = notice, onDismiss = onDismissNotice)
                // The one screen that is never popped, so the nag cannot be walked away from (plan, decided
                // question 14). It composes nothing at all while the address is confirmed.
                VerificationBanner(
                    state = verification,
                    onResend = onResendVerification,
                    bannerTag = Tags.HOME_VERIFY_BANNER,
                    resendTag = Tags.HOME_VERIFY_RESEND,
                    noticeTag = Tags.HOME_VERIFY_NOTICE,
                    modifier = Modifier.padding(horizontal = GUTTER_DP.dp),
                )
            }
            SearchField(state = state, onQuery = vm::setQuery, onFocus = { searchFocused = it })
            ScopeSortRow(
                state = state,
                onScope = vm::setScope,
                onSort = vm::setSort,
                onLayout = vm::toggleLayout,
            )
            state.sortCaveat?.let { caveat ->
                Text(
                    text = caveat,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = GUTTER_DP.dp).testTag(Tags.HOME_CAP_NOTE),
                )
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                HomeList(
                    state = state,
                    onOpen = vm::open,
                    onEnter = vm::enter,
                    onLoadMore = vm::loadMore,
                    onLookup = { lookup = state.query.trim() },
                    // The strip floats OVER the list, so the list has to end above it. Measured rather than
                    // assumed: collapsed it is one line, expanded it is up to 288 dp of session history, and
                    // without this the last row was clipped and `home.loadMore` / `home.terminator` sat under
                    // the strip, which swallowed the tap that was meant for them.
                    bottomInset = with(LocalDensity.current) { stripOverlapPx.toDp() },
                )
                // 3.1: the strip expands OVER the list rather than pushing it, so a Stow session's history
                // never costs the rows underneath it. Its own Surface, or the rows would read through it.
                if (chrome.tape) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        modifier =
                            Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .onSizeChanged { stripOverlapPx = it.height },
                    ) {
                        TapeStrip(
                            rows = tape,
                            count = sessionCount,
                            expanded = expanded,
                            onToggle = { expanded = !expanded },
                            onUndo = scan::undoRow,
                            onRetry = scan::retryRow,
                            onOpen = onOpenItem,
                        )
                    }
                }
            }
            if (chrome.bar) {
                HomeBar(
                    state = state,
                    vm = vm,
                    scan = scan,
                    scanState = scanState,
                    banner = banner,
                    aiDrafts = aiDrafts,
                    onDraftFromPhoto = onDraftFromPhoto,
                    onAddDetails = { onAddDetails(state.detailsRoute()) },
                )
            }
        }
        if (debug) {
            // `ScanState.name` verbatim (9.1) for the Maestro flows. It was a bare "Idle" line under the scan
            // strip; it is now laid over the place bar and painted in no colour. Not composed in release builds.
            ScanStateProbe(scanState.name, Modifier.statusBarsPadding().padding(horizontal = GUTTER_DP.dp))
        }
        // The owner's answer to 9.2. Painted over the content and under the resolve sheet, with no pointer
        // modifier at all, so every control stays tappable for the whole 800 ms.
        ScanStateBloom(
            color = stateColor(scanState, MaterialTheme.extended),
            key = scanState.name,
            stripTopPx = stripTopPx,
            stripHeightPx = stripHeightPx,
        )
        // #374: the draft form's picker, drawn over Home while the create panel's **Change** has it open. In
        // this composition and not a sheet, for the reason `PlacePicker` records (one Compose root for Maestro).
        state.placePicker?.let { picker ->
            BackHandler { vm.closePlacePicker() }
            Surface(
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxSize(),
            ) {
                PlacePicker(
                    picker,
                    PlacePickerActions(
                        setQuery = vm::setPlaceQuery,
                        pick = vm::pickPlace,
                        confirm = vm::confirmPlace,
                        cancel = vm::closePlacePicker,
                    ),
                    Modifier.statusBarsPadding().navigationBarsPadding().imePadding(),
                )
            }
        }
        lookup?.let { initial ->
            LookupPanel(
                initial = initial,
                onSubmit = scan::submitManual,
                onSubmitEverywhere = scan::submitEverywhere,
                onCamera = {
                    lookup = null
                    onCamera()
                },
                onClose = { lookup = null },
                onDirtyChanged = scan::setDirty,
                aiFind = aiFind,
                // The find surface REPLACES this panel rather than standing over it: it is a camera, and a
                // camera over a keyboard is two things asking for the same screen.
                onFind = {
                    lookup = null
                    onFindByPhoto()
                },
            )
        }
    }
}

/**
 * The place bar (3.1): 60 dp, the app-bar token finally drawn. The inventory name at h3 and, under it, the
 * role as a WORD and the item count — `InventorySummary.role` and `.item_count`, both fetched on every launch
 * and both previously unused or printed as a raw enum. It keeps `scan.inventoryChip` and its destination, so
 * every flow that switches inventory keeps working.
 */
@Composable
fun PlaceBar(
    state: HomeUiState,
    onInventories: () -> Unit,
    onHub: () -> Unit,
    onAsk: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column {
            // At least the app bar's height, and taller when the two lines need it (app sweep 2, #9): a fixed
            // 60 dp clipped the role-and-count line at large Dynamic Type. Intrinsic, so the chip's tap target
            // still fills the bar's whole height without the bar filling the screen's.
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = APP_BAR_DP.dp)
                        .height(IntrinsicSize.Min),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable(onClick = onInventories)
                            .padding(horizontal = GUTTER_DP.dp)
                            .testTag(Tags.SCAN_INVENTORY_CHIP),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = state.inventoryName,
                        style = MaterialTheme.typography.headlineSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = state.inventoryLine,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                // The way in to "ask taldro". It is here and not on the hub, which is a list of administration
                // doors, and not in the thumb bar, which has exactly ONE primary by design. An icon with no
                // word is the exception this row already makes twice -- the inventory chip and the hub mark --
                // and the accessible name is the words themselves.
                if (state.canAsk) {
                    IconButton(
                        onClick = onAsk,
                        modifier = Modifier.size(SECONDARY_TARGET_DP.dp).testTag(Tags.HOME_ASK),
                    ) {
                        Icon(TaldroIcons.Question, contentDescription = AiCopy.ASK_NAV)
                    }
                }
                IconButton(
                    onClick = onHub,
                    modifier =
                        Modifier
                            .padding(end = 8.dp)
                            .size(SECONDARY_TARGET_DP.dp)
                            .testTag(Tags.HOME_HUB),
                ) {
                    TaldroMark(contentDescription = "Inventory hub")
                }
            }
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant),
            )
        }
    }
}

/**
 * The scan strip (3.1): the scanner's visible twin AND the door to manual entry, which is two jobs on purpose.
 * Its ground is the state's own `ExtendedColors` *container* colour — twelve roles that exist and were nearly
 * unused — so the band says what happened in colour, in a word and with an icon, none of them alone.
 *
 * **Look up** is the control that replaces an undiscoverable long-press on an unlabelled line whose `onClick`
 * was an empty lambda. It is 34 dp and it lives inside the band that already talks about scanning, rather than
 * being parked as a 56 dp primary at the bottom of the inventory screen.
 */
@Composable
fun ScanStrip(
    state: ScanState,
    scanner: ScannerState,
    status: String?,
    onLookup: () -> Unit,
    onTapToScan: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extended = MaterialTheme.extended
    Surface(
        color = stateColor(state, extended),
        contentColor = onStateColor(state, extended),
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = STRIP_DP.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag(Tags.SCAN_STATUS),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = GUTTER_DP.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(stateIcon(state, scanner), contentDescription = null, modifier = Modifier.size(18.dp))
            Text(
                text = statusLine(state, scanner, status, topEdge = NfcCopy.topEdge),
                style = MaterialTheme.typography.bodyMedium,
                // Two lines and an ellipsis, not one line clipped: at 200 % "Hold a tag to the back of the
                // phone" was cut to "Hold a tag to the" with nothing to say more had been there.
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onLookup,
                shape = MaterialTheme.shapes.medium,
                // The same trap the item names fell into: a `TextButton`'s default content colour is the
                // scheme's `primary`, which ignores the ground it is sitting on. On the four state containers
                // that measured 3.6-3.9 against the band in dark, under AA's 4.5. `LocalContentColor` here IS
                // the Surface's `onStateColor`, so the word takes the ink the band was built with.
                colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current),
                modifier = Modifier.heightIn(min = COMPACT_TARGET_DP.dp).testTag(Tags.SCAN_LOOKUP),
            ) {
                Text("Look up", style = MaterialTheme.typography.bodyMedium)
            }
            // Spec 7.5: CoreNFC is session-modal, so on iOS there is a gesture where Android has a radio
            // that is simply on. `statusLine` already says "Tap Scan to read a tag" here; this is the thing to
            // tap. It is a 56 dp primary and not a 34 dp text button because it is the only way to scan on
            // that platform, where **Look up** is an alternative to one. No Android scanner ever reports
            // `RequiresGesture`, so nothing composes it there.
            if (showsTapToScan(scanner)) {
                Button(
                    onClick = onTapToScan,
                    shape = MaterialTheme.shapes.medium,
                    modifier =
                        Modifier
                            .heightIn(min = PRIMARY_TARGET_DP.dp)
                            .testTag(Tags.SCAN_TAP_TO_SCAN),
                ) {
                    Text(SCAN_BUTTON, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/**
 * 7.5: the strip grows a **Tap to scan** primary for a session-modal scanner and for nothing else. A plain
 * function beside [statusLine] and not an inline comparison, because the two have to agree: the band already
 * says "Tap to scan" in exactly this state, and a control that appeared in any other would be a second answer
 * to the same question. No Android scanner ever reports `RequiresGesture`, so on Android this is always false.
 */
internal fun showsTapToScan(scanner: ScannerState): Boolean = scanner == ScannerState.RequiresGesture

/**
 * 3.1: ABOVE the list it filters — the inverse of the field that used to be the last child of a 40 % bar,
 * physically below the results and shrinking them further the moment the keyboard opened. `browse.search` is
 * reused so the name of the idea survives the move.
 */
@Composable
fun SearchField(
    state: HomeUiState,
    onQuery: (String) -> Unit,
    onFocus: (Boolean) -> Unit = {},
) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = state.query,
        onValueChange = onQuery,
        singleLine = true,
        textStyle = MaterialTheme.typography.body,
        placeholder = { Text("Search names and descriptions") },
        leadingIcon = { Icon(TaldroIcons.Search, contentDescription = null) },
        trailingIcon = {
            if (state.query.isNotEmpty()) {
                IconButton(onClick = { onQuery("") }) {
                    Icon(TaldroIcons.Close, contentDescription = "Clear the search")
                }
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        // The query is already live — it debounces as you type — so Search has nothing to send. What it must
        // do is get out of the way: an empty handler left the keyboard up over the results it had just found.
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        shape = MaterialTheme.shapes.medium,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = GUTTER_DP.dp, vertical = 4.dp)
                .heightIn(min = SECONDARY_TARGET_DP.dp)
                .onFocusChanged { onFocus(it.isFocused) }
                .testTag(Tags.BROWSE_SEARCH),
    )
}

/**
 * [Everything | This level], then Sort, then rows/cards — all 34 dp, all labelled with words (3.1).
 *
 * Takes its three gestures rather than the view model, the way `BrowseScopeSortRow` does: the sort menu is a
 * control with a state of its own now, and a Compose test drives it from a fixed [HomeUiState] with no server.
 */
@Composable
fun ScopeSortRow(
    state: HomeUiState,
    onScope: (HomeScope) -> Unit,
    onSort: (HomeSort) -> Unit,
    onLayout: () -> Unit,
) {
    // Remembered by the ROW and not by the view model: which choices are on screen is not a fact about the
    // inventory, it does not survive leaving Home, and nothing else on the screen needs to know.
    var menuOpen by remember { mutableStateOf(false) }
    Column {
        // Review r1, P2 #14: the scope was a filled and an outlined button that read as two separate actions, and
        // the sort and layout were bare words that read as links. The scope is the spec's segmented control now
        // (the one Settings uses), full width; under it the sort is a bordered chip with a chevron, which says
        // "this opens choices", and the layout a bordered chip that says which layout the list is in.
        AccountSegments(
            options = HomeScope.entries,
            selected = state.scope,
            label = { it.label },
            tag = { if (it == HomeScope.EVERYTHING) Tags.HOME_SCOPE_ALL else Tags.HOME_SCOPE_LEVEL },
            onSelect = onScope,
            modifier = Modifier.fillMaxWidth().padding(horizontal = GUTTER_DP.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = GUTTER_DP.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The chip keeps the CURRENT sort's name, as it did when it cycled: the control says what the list is
            // in, and the menu is how it is changed.
            ChipButton(label = state.sort.label, tag = Tags.HOME_SORT, opensMenu = true) { menuOpen = !menuOpen }
            ChipButton(label = state.layout.label, tag = Tags.HOME_LAYOUT, opensMenu = false, onClick = onLayout)
        }
        if (menuOpen) {
            SortMenu(current = state.sort) { sort ->
                menuOpen = false
                onSort(sort)
            }
        }
    }
}

/**
 * The five sorts, the current one checked (#167, parity row H8a).
 *
 * Composed in THIS composition, under the chip, and not in a `DropdownMenu`. A `DropdownMenu` is a `Popup`,
 * which is a second Compose root: `MainActivity`'s `testTagsAsResourceId` node does not reach into it and
 * Maestro selects by `id:` only — the same reason `ResolveSheetHost` is a scrim and a `Surface` rather than a
 * `ModalBottomSheet` (`TaldroApp.kt`). A menu no flow can ever tap is a menu that cannot be tested where it
 * matters.
 *
 * Each row is a `selectable` in a `selectableGroup`, so a screen reader reads it as one choice out of five and
 * says which one is taken; the check mark is the visible twin of that, because state is never carried by
 * colour alone (section 10). 48 dp targets: this is a list of choices, not a dense control.
 */
@Composable
private fun SortMenu(
    current: HomeSort,
    onPick: (HomeSort) -> Unit,
) {
    // A menu is a floating layer: `--popover` with a `--border` edge, and the light-mode shadow (section 7).
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.medium,
        border = homeScanFloatingEdge(),
        shadowElevation = homeScanFloatingShadow(),
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = GUTTER_DP.dp, vertical = 4.dp)
                .testTag(Tags.HOME_SORT_MENU),
    ) {
        Column(modifier = Modifier.selectableGroup()) {
            HomeSort.entries.forEach { sort ->
                val chosen = sort == current
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = SECONDARY_TARGET_DP.dp)
                            .selectable(selected = chosen, role = Role.RadioButton) { onPick(sort) }
                            .padding(horizontal = 16.dp)
                            .testTag(Tags.homeSortOption(sort)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(modifier = Modifier.size(CHECK_DP.dp)) {
                        if (chosen) {
                            Icon(
                                imageVector = TaldroIcons.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    Text(sort.label, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/**
 * A bordered chip: the 1.5 dp ink edge of a secondary control at the compact height, so it reads as a control and
 * not as a link (review r1, P2 #14). [opensMenu] adds a downward chevron, the one sign that it opens choices.
 */
@Composable
private fun ChipButton(
    label: String,
    tag: String,
    opensMenu: Boolean,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        border = homeScanOutline(),
        shape = MaterialTheme.shapes.medium,
        contentPadding = SEGMENT_PADDING,
        modifier = Modifier.heightIn(min = COMPACT_TARGET_DP.dp).testTag(tag),
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        if (opensMenu) {
            Icon(
                TaldroIcons.Chevron,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(start = 4.dp).size(16.dp).rotate(QUARTER_TURN),
            )
        }
    }
}

/** The right-pointing chevron, turned to point down. */
private const val QUARTER_TURN = 90f

/**
 * The list. Rows carry the locate line; cards do not, and the toggle between them is the escape hatch of §7's
 * density trade. Both idioms end in the same footer: a sentinel that pages on scroll, a 48 dp **Load more**
 * for the keyboard path — a sentinel that only fires on scroll is unreachable without a pointer — and an
 * honest terminator instead of a dead-end "first 50 matches".
 */
@Composable
@Suppress("LongParameterList")
fun HomeList(
    state: HomeUiState,
    onOpen: (String) -> Unit,
    onEnter: (String) -> Unit,
    onLoadMore: () -> Unit,
    onLookup: () -> Unit,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
) {
    // Both idioms end [bottomInset] above the bottom of the box, because the tape strip is drawn over them
    // there. The gutter is added on top so the last row never sits flush against the strip's edge.
    val contentPadding = PaddingValues(bottom = bottomInset + GUTTER_DP.dp)
    // An empty WORD list is not an empty screen when the meaning section has something to say: the most
    // valuable search there is -- "something to make holes in a wall" -- has exactly that shape.
    if (state.rows.isEmpty() && state.meaningRows.isEmpty() && !state.meaningFailed) {
        Box(modifier = modifier.fillMaxSize().padding(GUTTER_DP.dp), contentAlignment = Alignment.TopCenter) {
            if (state.loading) {
                // A first page in flight had no sign at all: the screen was blank until the rows landed, which
                // is indistinguishable from an inventory with nothing in it.
                ProgressHairline(visible = true, modifier = Modifier.testTag(Tags.HOME_PROGRESS))
            } else {
                HomeEmptyState(state = state, onLookup = onLookup)
            }
        }
        return
    }
    when (state.layout) {
        HomeLayout.ROWS ->
            LazyColumn(modifier = modifier.fillMaxSize(), contentPadding = contentPadding) {
                items(state.rows, key = { it.item.id }) { row ->
                    LocateRow(
                        item = row.item,
                        locate = row.locate,
                        rowTag = Tags.browseRow(row.item.id),
                        enterTag = Tags.browseEnter(row.item.id),
                        onOpen = { onOpen(row.item.id) },
                        onEnter = if (row.item.childCount > 0) ({ onEnter(row.item.id) }) else null,
                        modifier = Modifier.padding(horizontal = GUTTER_DP.dp),
                    )
                }
                meaningSection(state, onOpen, onEnter)
                item(key = FOOTER_KEY) { ListFooter(state, onLoadMore) }
            }
        HomeLayout.CARDS ->
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = modifier.fillMaxSize(),
                contentPadding =
                    PaddingValues(
                        start = GUTTER_DP.dp,
                        end = GUTTER_DP.dp,
                        top = GUTTER_DP.dp,
                        bottom = bottomInset + GUTTER_DP.dp,
                    ),
                horizontalArrangement = Arrangement.spacedBy(GUTTER_DP.dp),
                verticalArrangement = Arrangement.spacedBy(GUTTER_DP.dp),
            ) {
                items(state.rows, key = { it.item.id }) { row ->
                    ItemCard(
                        item = row.item,
                        rowTag = Tags.browseRow(row.item.id),
                        enterTag = Tags.browseEnter(row.item.id),
                        onOpen = { onOpen(row.item.id) },
                        onEnter = if (row.item.childCount > 0) ({ onEnter(row.item.id) }) else null,
                    )
                }
                // ROWS in either layout, on purpose: an `ItemCard` has no locate line, and where a meaning
                // hit IS is the whole point of the section.
                meaningSection(state, onOpen, onEnter, span = { GridItemSpan(2) })
                item(key = FOOTER_KEY, span = { GridItemSpan(2) }) {
                    ListFooter(state, onLoadMore)
                }
            }
    }
}

/**
 * "Close in meaning": the heading, or the one failure line in its place, and the marked rows. Written as a
 * `LazyListScope` extension so the same three blocks serve the list and the grid, where the only difference is
 * the span. Over an EMPTY word list it is led by "No items match …" (review r1, P1 #3): the section is the
 * server's nearest guesses above its floor, not matches, and a screen that went straight to them read as though
 * the term had matched.
 */
private fun LazyListScope.meaningSection(
    state: HomeUiState,
    onOpen: (String) -> Unit,
    onEnter: (String) -> Unit,
) {
    if (!state.showsMeaning) return
    if (state.rows.isEmpty()) item(key = NO_MATCH_KEY) { NoWordMatch(state) }
    item(key = MEANING_HEADER_KEY) { MeaningHeader(state) }
    items(state.meaningRows, key = { "meaning:" + it.item.id }) { row ->
        MeaningRow(
            item = row.item,
            locate = row.locate,
            rowTag = Tags.browseRow(row.item.id),
            markTag = Tags.meaningMark(row.item.id),
            enterTag = Tags.browseEnter(row.item.id),
            onOpen = { onOpen(row.item.id) },
            onEnter = if (row.item.childCount > 0) ({ onEnter(row.item.id) }) else null,
            modifier = Modifier.padding(horizontal = GUTTER_DP.dp),
        )
    }
}

private fun LazyGridScope.meaningSection(
    state: HomeUiState,
    onOpen: (String) -> Unit,
    onEnter: (String) -> Unit,
    span: (LazyGridItemSpanScope.() -> GridItemSpan),
) {
    if (!state.showsMeaning) return
    if (state.rows.isEmpty()) item(key = NO_MATCH_KEY, span = span) { NoWordMatch(state) }
    item(key = MEANING_HEADER_KEY, span = span) { MeaningHeader(state) }
    items(state.meaningRows, key = { "meaning:" + it.item.id }, span = { span() }) { row ->
        MeaningRow(
            item = row.item,
            locate = row.locate,
            rowTag = Tags.browseRow(row.item.id),
            markTag = Tags.meaningMark(row.item.id),
            enterTag = Tags.browseEnter(row.item.id),
            onOpen = { onOpen(row.item.id) },
            onEnter = if (row.item.childCount > 0) ({ onEnter(row.item.id) }) else null,
        )
    }
}

/** The word list's empty answer, as a title over the meaning section rather than a panel instead of it. */
@Composable
private fun NoWordMatch(state: HomeUiState) {
    Text(
        AiCopy.noItemsMatch(state.query.trim()),
        Modifier
            .padding(start = GUTTER_DP.dp, end = GUTTER_DP.dp, top = GUTTER_DP.dp)
            .testTag(Tags.HOME_NO_MATCH)
            .semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
    )
}

@Composable
private fun MeaningHeader(state: HomeUiState) {
    if (state.meaningFailed) {
        Text(
            AiCopy.MEANING_FAILED,
            Modifier.padding(GUTTER_DP.dp).testTag(Tags.HOME_MEANING_FAILED),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Text(
        AiCopy.MEANING_HEADING,
        Modifier.padding(horizontal = GUTTER_DP.dp, vertical = 8.dp).testTag(Tags.HOME_MEANING).semantics { heading() },
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ListFooter(
    state: HomeUiState,
    onLoadMore: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(GUTTER_DP.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state.hasMore) {
            // The sentinel: composing this footer means the list has been scrolled to its end.
            LaunchedEffect(state.loaded) { onLoadMore() }
            Button(
                onClick = onLoadMore,
                enabled = !state.loadingMore,
                shape = MaterialTheme.shapes.medium,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = SECONDARY_TARGET_DP.dp)
                        .testTag(Tags.HOME_LOAD_MORE),
            ) {
                Text(if (state.loadingMore) "Loading…" else "Load more")
            }
        }
        state.terminator?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag(Tags.HOME_TERMINATOR),
            )
        }
    }
}

/**
 * 5: the empty state says plainly what the field matches — `name ilike $4 or description ilike $4` is what the
 * handler runs — and tag-shaped input is handed to the look-up path instead of being answered with a silent
 * zero, because somebody who typed a code into a search box wanted the code looked up.
 */
@Composable
fun HomeEmptyState(
    state: HomeUiState,
    onLookup: () -> Unit,
) {
    val query = state.query.trim()
    when {
        // A listing that FAILED is not an empty one. Without this arm the screen invited the user to add their
        // first thing directly under `home.error`, which was at that moment saying the listing had not loaded.
        // The retry lives on that banner, so this says what happened and points at it rather than repeating it.
        state.error != null ->
            EmptyState(
                title = "Couldn't load your things",
                body = "The listing above says why. Try again when you have a connection.",
                modifier = Modifier.testTag(Tags.HOME_EMPTY),
            )
        // Not "Nothing here yet — add the first thing": with no inventory there is nowhere to add it.
        !state.hasInventory ->
            EmptyState(
                title = "No inventory selected",
                body = "Choose one from the name at the top of the screen.",
                modifier = Modifier.testTag(Tags.HOME_EMPTY),
            )
        state.searching ->
            EmptyState(
                title = AiCopy.noItemsMatch(query),
                // The old sentence is true only where this server does NOT search by meaning. Where it
                // does, it is a statement about a search that is no longer the search being run.
                body =
                    if (state.smartSearch) {
                        AiCopy.NOTHING_BY_MEANING
                    } else {
                        "Search looks at names and descriptions — not tags, and not property values."
                    },
                action =
                    lookupOfferFor(query)?.let { label ->
                        EmptyStateAction(label, Tags.HOME_EMPTY_LOOKUP, onLookup)
                    },
                modifier = Modifier.testTag(Tags.HOME_EMPTY),
            )
        state.scope == HomeScope.LEVEL ->
            EmptyState(
                title = "Nothing at the top level",
                body = "Everything you own is inside something. Switch to Everything to see all of it.",
                modifier = Modifier.testTag(Tags.HOME_EMPTY),
            )
        else ->
            EmptyState(
                title = "Nothing here yet",
                body = NfcCopy.emptyBody(NfcCopy.topEdge),
                modifier = Modifier.testTag(Tags.HOME_EMPTY),
            )
    }
}

/**
 * Task 4's line, kept verbatim and kept on Home: AccessLost / Offline lives on this screen and nowhere else
 * (6.2, 6.8), and losing access to an inventory becomes visible through it. Nothing while there is no notice.
 */
@Composable
private fun SessionNoticeLine(
    notice: SessionNotice?,
    onDismiss: () -> Unit,
) {
    val line = noticeText(notice) ?: return
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = GUTTER_DP.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = line,
            style = MaterialTheme.typography.body,
            modifier = Modifier.weight(1f).testTag(Tags.SCAN_NOTICE),
        )
        TextButton(
            onClick = onDismiss,
            shape = MaterialTheme.shapes.medium,
            modifier =
                Modifier
                    .heightIn(min = SECONDARY_TARGET_DP.dp)
                    .testTag(Tags.SCAN_NOTICE_DISMISS),
        ) {
            Text("Dismiss")
        }
    }
}

/**
 * Home's quick **Add** (app sweep 2, #1 on the quick path). The panel files a new item where **Goes in** says,
 * suggestion included -- the owner's ruling for the draft form, "pre-filled, and saving untouched files the item
 * there". But **Goes in** is the FIRST row of a bar that scrolls to its end, so at large text or with a banner up
 * it was out of sight while **Add** was not, and the item went into a box nobody had seen. The place is now in
 * the button itself: whenever **Add** can be tapped, it says where the item goes.
 */
@Composable
fun CreateAddButton(
    placeName: String?,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        modifier =
            modifier
                .heightIn(min = PRIMARY_TARGET_DP.dp)
                .testTag(Tags.BROWSE_CREATE_CONFIRM),
    ) {
        Text(addLabel(placeName), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

/** "Add to Video cables" for a box, "Add" for the top level, which files into nothing. */
fun addLabel(placeName: String?): String = placeName?.let { "Add to $it" } ?: "Add"

/** Which of Home's rows around the list are drawn; see [homeChrome]. */
data class HomeChrome(
    /** The scan strip, the session notice and the verification banner. */
    val header: Boolean,
    /** The session's tape strip over the list: only while a session has rows, and not while searching. */
    val tape: Boolean,
    /** The thumb bar: banners, **New item**, the create panel. */
    val bar: Boolean,
)

/**
 * App sweep 2, #3. Typing a search with the keyboard up is the one moment the RESULTS are the screen, so the
 * rows that are about something else fold away -- but only while the keyboard really is up: Android's Back
 * hides the keyboard and keeps the focus, and folding on focus alone would leave Home with no **New item**.
 */
fun homeChrome(
    searchFocused: Boolean,
    keyboardUp: Boolean,
    hasTape: Boolean = true,
): HomeChrome {
    val all = !(searchFocused && keyboardUp)
    return HomeChrome(header = all, tape = all && hasTape, bar = all)
}

/**
 * Whether a search term is more likely a code than a name: one token, no spaces, and long enough to be a tag.
 * Deliberately generous — it only decides whether to OFFER the look-up path, never whether to take it.
 */
fun tagShaped(query: String): Boolean =
    query.isNotEmpty() && query.none { it.isWhitespace() } && query.length >= MIN_TAG_LENGTH

/**
 * The words on the empty state's one action, or null when there is nothing to offer. Pure, so the copy is
 * pinned by a unit test rather than by a screenshot.
 *
 * A counter-shaped query gets its OWN sentence. `q` matches name and description only — the handler runs
 * `name ilike $4 or description ilike $4` — so a number typed into the search box will never be answered
 * here however long the reader waits, and calling it "a code" when the app itself renders it as `№ 000-042`
 * everywhere else makes the reader guess which of the two they have.
 */
fun lookupOfferFor(query: String): String? =
    when {
        numberShaped(query) -> "Look the number up"
        tagShaped(query) -> "Look up “$query” as a code"
        else -> null
    }

/**
 * The thumb bar (3.1): ONE 56 dp filled primary, **New item**, with the queued chip and the banners above it.
 * Nothing is composed at all for a viewer with no error and no queue — an empty 88 dp band is exactly the void
 * this redesign removes.
 */
@Composable
@Suppress("LongParameterList")
private fun HomeBar(
    state: HomeUiState,
    vm: HomeViewModel,
    scan: ScanViewModel,
    scanState: ScanState,
    banner: TapeRow?,
    aiDrafts: Boolean,
    onDraftFromPhoto: () -> Unit,
    onAddDetails: () -> Unit,
) {
    // `state` is a delegated property upstream and never smart-cast, hence `as?` rather than `is`; a Resolved
    // resume draws its own chip on the sheet, and this screen must not draw a second (one node per tag).
    val queued = (scanState as? ScanState.Queued)?.takeIf { it.resume !is ScanState.Resolved } != null
    val failed = banner?.status as? RowStatus.Failed
    val anything = state.canShowCreate || queued || failed != null || state.error != null
    if (!anything) return
    ThumbBar {
        failed?.let {
            ErrorBanner(
                error = it.error,
                tag = Tags.SCAN_BANNER,
                codeTag = Tags.SCAN_BANNER_CODE,
                retryTag = Tags.SCAN_BANNER_RETRY,
                onRetry = { banner?.let { row -> scan.retryRow(row.id) } },
            )
        }
        state.error?.let {
            ErrorBanner(
                error = it,
                tag = Tags.HOME_ERROR,
                codeTag = Tags.HOME_ERROR_CODE,
                retryTag = Tags.HOME_ERROR_RETRY,
                onRetry = vm::retry,
            )
        }
        if (queued) QueuedChip()
        if (state.canShowCreate) {
            if (state.creating) {
                // #374: **Goes in** shares Cancel's line rather than adding one -- `ThumbBar` caps at 45 % of the
                // screen and a fourth stacked row pushed **Add** off the bottom edge before (see below). The draft
                // form's reason and path lines do not fit here; the place's name and **Change** do.
                Row(
                    modifier = Modifier.fillMaxWidth().testTag(Tags.HOME_PLACE),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(PlaceCopy.LABEL, style = MaterialTheme.typography.labelLarge)
                        Text(
                            state.placeName ?: PlaceCopy.TOP,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier =
                                Modifier
                                    .testTag(Tags.HOME_PLACE_NAME)
                                    .semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    TextButton(
                        onClick = vm::openPlacePicker,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.HOME_PLACE_CHANGE),
                    ) { Text(PlaceCopy.CHANGE) }
                    // One node and one tag for both halves of the control: the panel adds no second cancel node.
                    TextButton(
                        onClick = vm::toggleCreate,
                        shape = MaterialTheme.shapes.medium,
                        modifier =
                            Modifier
                                .heightIn(min = SECONDARY_TARGET_DP.dp)
                                .testTag(Tags.BROWSE_CREATE),
                    ) { Text("Cancel") }
                }
                // ONE row, not two. The `ThumbBar` caps at 45 % of the screen and this panel already stacks
                // Cancel, a field and the 56 dp primary; a second full-width field pushed **Add** off the
                // bottom edge — the bar's end-anchored scroll is remembered from before the panel opened, so
                // it does not scroll back to it. A number is short and a name is not, so they share a line.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = state.createName,
                        onValueChange = vm::setCreateName,
                        singleLine = true,
                        label = { Text("Name") },
                        textStyle = MaterialTheme.typography.body,
                        shape = MaterialTheme.shapes.medium,
                        modifier =
                            Modifier
                                .weight(1f)
                                .heightIn(min = SECONDARY_TARGET_DP.dp)
                                .testTag(Tags.BROWSE_CREATE_NAME),
                    )
                    // Optional, and the helper line is the point: an empty box does something different per
                    // inventory, and only the inventory's `numbering` says which (API section 9). The shared
                    // control, so Browse's panel cannot drift away from this one again.
                    CreateNumberField(
                        value = state.createNumber,
                        hint = state.createNumberHint,
                        onValueChange = vm::setCreateNumber,
                    )
                }
                // Print label (#420): nothing at all while this inventory has no printer.
                PrintLabelSwitch(state = vm.printState.collectAsState().value, onToggle = vm::setPrintOn)
                CreateMoreRow(aiDrafts = aiDrafts, onDetails = onAddDetails, onDraftFromPhoto = onDraftFromPhoto) {
                    CreateAddButton(
                        placeName = state.placeName,
                        enabled = state.canCreate,
                        onClick = vm::create,
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                Button(
                    onClick = vm::toggleCreate,
                    shape = MaterialTheme.shapes.medium,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = PRIMARY_TARGET_DP.dp)
                            .testTag(Tags.BROWSE_CREATE),
                ) { Text("New item") }
            }
        }
    }
}

/** 4.5's rule, applied to Home: the listing re-reads every time this entry returns to the top of the stack. */
@Composable
private fun RefreshOnResume(vm: HomeViewModel) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, vm) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) vm.onResume()
            }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
}

/** Task 4's copy, moved with the line it belongs to. `SignedOut` belongs to SignIn (6.2). */
internal fun noticeText(notice: SessionNotice?): String? =
    when (notice) {
        is SessionNotice.AccessLost -> "You no longer have access to ${notice.inventoryName}"
        SessionNotice.Offline -> "No connection"
        // The import's own sentence, said on the screen it opened: see `SessionNotice.Imported`.
        is SessionNotice.Imported -> ImportCopy.summary(notice.inventoryName, notice.items, notice.tally)
        is SessionNotice.ReceiptRefused -> notice.why.text
        else -> null
    }

/**
 * Every haptic has a visible twin; this line is the scanner's (3.4, 11.5). One copy change from the old idle
 * screen: `Unavailable` now points at **Look up**, which is a control on this band, instead of at "the camera",
 * which was not.
 */
internal fun statusLine(
    state: ScanState,
    scanner: ScannerState,
    status: String?,
    /** An iPhone: it reads NFC at its top edge, and only inside the session **Scan** opens ([NfcCopy]). */
    topEdge: Boolean = false,
): String =
    when {
        status != null -> status
        state is ScanState.Resolving -> "Looking up…"
        // The band's word, for every state that HAS one. Without these arms a successful scan left the idle
        // sentence standing under a green band with a tick — and the strip is a polite live region, so a
        // screen reader announced "Hold a tag to the back of the phone" at the moment the tag had landed.
        // Same vocabulary as `resolve.variant`, shortened to the one line the band has room for.
        state is ScanState.Failed -> LOOKUP_FAILED_LINE
        state is ScanState.Resolved -> resolvedLine(state.resolution)
        scanner == ScannerState.Unavailable -> "This phone has no NFC — use Look up"
        scanner == ScannerState.Disabled -> "NFC is off"
        scanner == ScannerState.RequiresGesture -> TAP_TO_SCAN_LINE
        // Review #22: an iPhone reads NFC at its TOP edge, and only inside the session **Scan** opened -- "the
        // back of the phone" is Android's sentence and was what iOS fell through to while the sheet was up.
        scanner == ScannerState.Reading -> IPHONE_READING_LINE
        else -> NfcCopy.holdTag(topEdge)
    }

/** The band on a session-modal scanner (iOS) with no session open: it names the button under it. */
internal const val TAP_TO_SCAN_LINE = "Tap Scan to read a tag"

/** The band while an iOS reader session is open. CoreNFC's own sheet says the same (`CoreNfcTagScanner.ALERT`). */
internal const val IPHONE_READING_LINE = "Hold the top of your iPhone to the tag"

/** The button that opens an iOS reader session (spec 7.5). */
internal const val SCAN_BUTTON = "Scan"

/**
 * What the band says once a scan has landed, in the same vocabulary `resolve.variant` uses and short enough for
 * one line beside the **Look up** button. Six outcomes, six sentences: the sheet below carries the detail, but
 * the band has to be readable on its own, because it is the polite live region a screen reader announces.
 */
private fun resolvedLine(resolution: Resolution): String =
    when (resolution) {
        is Resolution.Here -> "Found it"
        is Resolution.TrashedHere -> "Found it, in the trash"
        is Resolution.Elsewhere -> "In another inventory"
        is Resolution.Several -> "In several inventories"
        is Resolution.Unknown ->
            if (resolution.retired) {
                "That number belonged to an item that was deleted"
            } else {
                "That tag is not on anything yet"
            }
        is Resolution.Failed -> LOOKUP_FAILED_LINE
    }

/** Both spellings of a failed look-up — `ScanState.Failed` and `Resolution.Failed` — read the same. */
private const val LOOKUP_FAILED_LINE = "That look-up did not go through"

/** The state's `ExtendedColors` CONTAINER colour: the strip's ground, and the bloom's. */
internal fun stateColor(
    state: ScanState,
    extended: ExtendedColors,
): Color =
    when {
        state is ScanState.Failed -> extended.refusedContainer
        state !is ScanState.Resolved -> extended.unknownContainer
        state.name == "Resolved.Here" -> extended.liveContainer
        state.name == "Resolved.TrashedHere" -> extended.trashedContainer
        else -> extended.unknownContainer
    }

internal fun onStateColor(
    state: ScanState,
    extended: ExtendedColors,
): Color =
    when {
        state is ScanState.Failed -> extended.onRefusedContainer
        state !is ScanState.Resolved -> extended.onUnknownContainer
        state.name == "Resolved.Here" -> extended.onLiveContainer
        state.name == "Resolved.TrashedHere" -> extended.onTrashedContainer
        else -> extended.onUnknownContainer
    }

/** The band's third signal, beside the colour and the word: state is never carried by hue alone (section 10). */
internal fun stateIcon(
    state: ScanState,
    scanner: ScannerState,
): ImageVector =
    when {
        state is ScanState.Failed -> TaldroIcons.Close
        state is ScanState.Resolving -> TaldroIcons.Search
        state is ScanState.Resolved && state.name == "Resolved.Here" -> TaldroIcons.Check
        state is ScanState.Resolved && state.name == "Resolved.TrashedHere" -> TaldroIcons.Trash
        state is ScanState.Resolved -> TaldroIcons.Question
        scanner == ScannerState.Unavailable || scanner == ScannerState.Disabled -> TaldroIcons.Question
        else -> TaldroIcons.Nfc
    }

private val SEGMENT_PADDING = PaddingValues(horizontal = 12.dp, vertical = 0.dp)

/** The check's box in a sort menu row: the same width whether or not the row is the chosen one. */
private const val CHECK_DP = 20

/** docs/design-tokens.md, Control sizes: app bar 60 px. Drawn here for the first time. */
private const val APP_BAR_DP = 60

/** 3.1: the scan strip. It wraps to the 34 dp of its **Look up** button when the font scale demands it. */
private const val STRIP_DP = 28

/** docs/design-tokens.md, Spacing: `md` (16) is the page gutter. */
private const val GUTTER_DP = 16

private const val MIN_TAG_LENGTH = 3

private const val FOOTER_KEY = "home.footer"

/** The "Close in meaning" heading's key: one per list, whichever layout is drawing it. */
private const val MEANING_HEADER_KEY = "home.meaningHeader"

/** "No items match …" over the meaning section. */
private const val NO_MATCH_KEY = "home.noMatch"

/**
 * A secondary button's edge on the screens of Home, scan and browse (theme.md section 3): 1.5 dp of the
 * foreground ink rather than M3's 1 dp `outline` grey, because the variants are told apart by fill, outline or
 * none and the outline has to read as one. Disabled, the edge is the foreground at 12 %.
 */
@Composable
internal fun homeScanOutline(enabled: Boolean = true): BorderStroke =
    BorderStroke(
        OUTLINE_BUTTON_DP.dp,
        MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else DISABLED_EDGE_ALPHA),
    )

/** A floating layer's edge (a panel, a menu): 1 dp of `--border` (section 7). */
@Composable
internal fun homeScanFloatingEdge(): BorderStroke = BorderStroke(1.dp, MaterialTheme.extended.border)

/**
 * A floating layer's shadow: 3 dp in light, none in dark, where a shadow is invisible on black and elevation
 * steps through the surfaces instead (section 7). Read from the scheme in force, not the system, so a manual
 * override and the camera's always-dark ground both get it right.
 */
@Composable
internal fun homeScanFloatingShadow(): Dp =
    if (MaterialTheme.colorScheme.background.luminance() > HALF_LUMINANCE) FLOATING_SHADOW_DP.dp else 0.dp

private const val OUTLINE_BUTTON_DP = 1.5f
private const val DISABLED_EDGE_ALPHA = 0.12f
private const val FLOATING_SHADOW_DP = 3
private const val HALF_LUMINANCE = 0.5f

/**
 * The debug-only `scan.state` node: [name] is `ScanState.name`, which the Maestro flows and the instrumented tests
 * assert on. It keeps real bounds inside the insets — Maestro reports a zero-size node, or one under the status
 * bar, as not visible — but paints its text in no colour, and the caller lays it OVER its content (a child of the
 * screen's Box, not of its Column) so it takes no line of its own. Transparent TEXT rather than `alpha(0f)`: a
 * zero-alpha layer can mark the node as hidden to the accessibility tree, which is what Maestro and UiAutomator
 * read.
 */
@Composable
fun ScanStateProbe(
    name: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = name,
        style = MaterialTheme.typography.bodySmall,
        color = Color.Transparent,
        modifier = modifier.testTag(Tags.SCAN_STATE),
    )
}

/**
 * The quick create panel's way to the WHOLE form, and its AI draft, in words (review r1: the apps' Add item had
 * no description field and only an unlabelled camera icon, where the web's form has both) -- on the SAME line
 * as the panel's primary, which [primary] puts last. Not a line of their own: `ThumbBar` caps at 45 % of the
 * screen and remembers its scroll from before the panel opened, so one more 48 dp line pushed **Add** off the
 * bottom edge (seen on the emulator at Pixel 6 height). The draft's visible word is the short [AI_DRAFT]; its
 * accessible name is the whole [AiCopy.ACTION], which contains it.
 */
@Composable
fun CreateMoreRow(
    aiDrafts: Boolean,
    onDetails: () -> Unit,
    onDraftFromPhoto: () -> Unit,
    primary: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(
            onClick = onDetails,
            shape = MaterialTheme.shapes.medium,
            contentPadding = SEGMENT_PADDING,
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.BROWSE_CREATE_DETAILS),
        ) { Text(ADD_DETAILS, maxLines = 1) }
        if (aiDrafts) {
            TextButton(
                onClick = onDraftFromPhoto,
                shape = MaterialTheme.shapes.medium,
                contentPadding = SEGMENT_PADDING,
                modifier =
                    Modifier
                        .heightIn(min = SECONDARY_TARGET_DP.dp)
                        .testTag(Tags.BROWSE_CREATE_PHOTO)
                        .semantics { contentDescription = AiCopy.ACTION },
            ) {
                Icon(TaldroIcons.Camera, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(AI_DRAFT, maxLines = 1, modifier = Modifier.padding(start = 6.dp))
            }
        }
        primary()
    }
}

/** The draft button's visible word in the create panel; [AiCopy.ACTION] is its accessible name. */
const val AI_DRAFT: String = "AI draft"

/** The create panel's way to the whole form: description, properties, a photo and the AI draft. */
const val ADD_DETAILS: String = "Add details"
