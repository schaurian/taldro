package com.taldro.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import coil3.ImageLoader
import com.taldro.app.di.AppGraph
import com.taldro.app.scan.ScanContext
import com.taldro.app.scan.ScanEffect
import com.taldro.app.scan.ScanHost
import com.taldro.app.scan.ScanInput
import com.taldro.app.ui.components.AiConsentDialog
import com.taldro.app.ui.components.floatingShadowElevation
import com.taldro.app.ui.nav.BrowseRoute
import com.taldro.app.ui.nav.GraphKey
import com.taldro.app.ui.nav.GraphScope
import com.taldro.app.ui.nav.InventoriesRoute
import com.taldro.app.ui.nav.ItemRoute
import com.taldro.app.ui.nav.LocalOpenPlan
import com.taldro.app.ui.nav.MainNavHost
import com.taldro.app.ui.nav.Navigator
import com.taldro.app.ui.nav.ScanRoute
import com.taldro.app.ui.nav.SignInNavHost
import com.taldro.app.ui.screens.ResolveSheet
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.ui.theme.extended
import com.taldro.app.vm.ScanViewModel
import com.taldro.app.vm.SheetModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update

/**
 * The app's root composable. It sets no root semantics (spec 9.3): `MainActivity` wraps it in the one node that
 * turns testTags into resource ids. `boot()` runs once per process; which graph is shown then follows
 * `Session.current`, so a sign-out from anywhere lands on SignIn. Each graph's host runs in its own [GraphScope],
 * so the graph that was left takes its NavHost's view models with it. The sheet host sits above the NavHost.
 */
@Composable
fun TaldroApp(graph: AppGraph) {
    // Settings' three-state theme preference (4.8). `System` is what the app has always done — `TaldroTheme`'s
    // own default — and the other two override it; the palette itself is untouched.
    val choice by graph.preferences.theme.collectAsStateWithLifecycle()
    val dark = choice.isDark(systemDark = isSystemInDarkTheme())
    TaldroTheme(darkTheme = dark) {
        val booted by produceState(initialValue = false, graph) {
            graph.boot()
            value = true
        }
        val session by graph.session.current.collectAsStateWithLifecycle()
        when {
            !booted -> Box(Modifier.fillMaxSize())
            session == null -> GraphScope(GraphKey.SignIn) { SignInNavHost(graph) }
            else ->
                GraphScope(GraphKey.Main) {
                    val nav = rememberNavController()
                    val navigator = remember(nav) { graph.navigatorFactory(nav) }
                    // **See your plan** (#186), over the whole signed-in graph -- the nav host AND the resolve
                    // sheet -- so every banner that explains a plan refusal can offer the way to the plan, and
                    // no signed-out screen can.
                    val openPlan: () -> Unit = remember(navigator) { { navigator.openPlan() } }
                    ArmScannerWhileResumed(graph.scanner)
                    ScanContextProvider(graph, nav)
                    LaunchScanRouter(graph, nav, navigator)
                    LaunchInviteRouter(graph, nav, navigator)
                    CompositionLocalProvider(LocalOpenPlan provides openPlan) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            MainNavHost(graph, nav, navigator)
                            ScanNavigationCollector(
                                graph.pipeline.navigation,
                                onOpenItem = navigator::openItemFromScan,
                                onOpenBrowse = navigator::openBrowse,
                                onOpenPlace = navigator::openPlaceFromScan,
                            )
                            val sheet by graph.scanViewModel.sheet.collectAsStateWithLifecycle()
                            ResolveSheetHost(sheet, graph.scanViewModel, graph.images, graph.scanContext)
                            // Over everything: an AI action anywhere in the signed-in graph waits on it.
                            val ai by graph.capabilities.ai.collectAsStateWithLifecycle()
                            AiConsentDialog(graph.aiConsent, generic = ai.generic)
                        }
                    }
                }
        }
    }
}

/**
 * Writes the host half of `AppGraph.scanContext` from the current back-stack entry, and feeds every change of the
 * context to the pipeline as `ContextChanged` — which is what ends a job whose screen has left the top
 * (section 4, 5.9). `dirty` is the visible screen's to set.
 */
@Composable
fun ScanContextProvider(
    graph: AppGraph,
    nav: NavHostController,
) {
    val entry by nav.currentBackStackEntryAsState()
    LaunchedEffect(entry) {
        val next = scanContextOf(entry)
        // `update`, not `value =`: the flag's own writer may be running in the same frame (task 8's sheet
        // field, task 9's rename field, task 11's editor), and only the host half is the provider's.
        graph.scanContext.update { current ->
            if (keepsDirty(entry)) next.copy(dirty = current.dirty) else next
        }
    }
    LaunchedEffect(graph) {
        graph.scanContext.collect { graph.pipeline.input(ScanInput.ContextChanged(it)) }
    }
}

/**
 * A tag that launched the app lands on whatever was on top when the app left the foreground (7.1, "The OS launch
 * path"). Over Scan, Item or Browse the gate delivers as soon as the context says so, and the scan does what a
 * reader-mode read there does. Over an inert screen — Settings, Members, Photo — it would be dropped (5.9, first
 * row), so this pops to Scan first: the launch was the user asking for the answer, and Scan is where it opens.
 * The pop moves the context off `Inert`, and that is what releases the held tag.
 *
 * Not while an inventory must be picked: `MainNavHost` keeps Inventories on top for as long as
 * `mustPickInventory` holds, the pop would only fight it, and the gate holds the tag until the pick lands. The
 * entry is read from the controller rather than from `scanContext`, whose `INITIAL` is indistinguishable from
 * Settings: with no entry yet there is no graph to pop, and `scanContextOf` is the one classification of what
 * counts as inert.
 */
@Composable
fun LaunchScanRouter(
    graph: AppGraph,
    nav: NavHostController,
    navigator: Navigator,
) {
    LaunchedEffect(graph, nav, navigator) {
        combine(graph.launchScans.pending, nav.currentBackStackEntryFlow) { tag, entry ->
            tag != null && scanContextOf(entry).host == ScanHost.Inert
        }.filter { it }
            .collect {
                if (!graph.session.mustPickInventory.value) navigator.popToScan()
            }
    }
}

/**
 * An invite link opened while signed in brings Inventories on top, whose view model takes the code into Join
 * (`AppGraph.launchInvites`). Only when Inventories is not already there: on it, the view model has the code.
 */
@Composable
fun LaunchInviteRouter(
    graph: AppGraph,
    nav: NavHostController,
    navigator: Navigator,
) {
    LaunchedEffect(graph, nav, navigator) {
        combine(graph.launchInvites.pending, nav.currentBackStackEntryFlow) { code, entry ->
            code != null && !entry.destination.hasRoute<InventoriesRoute>()
        }.filter { it }
            .collect { navigator.openInventories() }
    }
}

/**
 * Whether the entry now on top reports `dirty` itself, so the provider must not write the flag for it.
 *
 * Only `Item` does. Its unsaved edit lives in a retained `ItemViewModel`, so an entry that is covered and then
 * returns to the top still holds it and re-reports it (task 11); a `dirty = false` written here would race that
 * report. Every other surface with unsaved input — the resolve sheet's name field (task 8), the Stow rename
 * field (task 9) — keeps its text in composition state that dies with the screen and reports clean from its own
 * `DisposableEffect`, so writing `false` for those entries is redundant rather than wrong. Writing it is also
 * the only thing that clears the flag when an `Item` is left: `ItemScreen` reports no change on disposal.
 */
private fun keepsDirty(entry: NavBackStackEntry?): Boolean = entry?.destination?.hasRoute<ItemRoute>() == true

/**
 * The one classification of what a scan lands on. `internal`, not private: the `else` is silent, so
 * `ScanContextOfTest` pins that `HubRoute` and `TrashRoute` fall through it to `Inert` (redesign spec 2.3).
 */
internal fun scanContextOf(entry: NavBackStackEntry?): ScanContext {
    val destination = entry?.destination ?: return ScanContext.INITIAL
    return when {
        destination.hasRoute<ScanRoute>() -> ScanContext(ScanHost.Scan, null, false, null, null)
        destination.hasRoute<ItemRoute>() ->
            ScanContext(ScanHost.Item, entry.toRoute<ItemRoute>().id, false, null, null)
        destination.hasRoute<BrowseRoute>() ->
            entry.toRoute<BrowseRoute>().let {
                ScanContext(ScanHost.Browse, null, false, it.pickMoveOf, it.pickAttachTag)
            }
        // Inventories, Settings, Members, Photo, Hub, Trash, Draft and both ask destinations are scan-inert:
        // a scan is dropped with NEUTRAL (4). There is nothing on a chat screen for a tag to mean.
        else -> ScanContext(ScanHost.Inert, null, false, null, null)
    }
}

/** Spec 3.3: the sheet occupies 45 % of the screen, and the thumb zone is its own body. */
private const val SHEET_FRACTION = 0.45f

/** …and a drag on the handle takes it there, in either direction, once it is past the handle's threshold. */
private const val EXPANDED_FRACTION = 1f

/**
 * The collapsed sheet never gets less than this much room. 45 % is a fraction of the WINDOW while the action
 * band is a fixed number of dp, so the two diverge as the screen gets shorter: on a 360x640 dp phone 45 % is
 * 288 dp, and a `Here` band — Open at 56 dp over a `FlowRow` of three 48 dp secondaries that wraps to two rows
 * at that width — takes about 168 of them. The content column's `weight(1f)` then resolved to ZERO and the
 * place headline and the item row rendered at zero height: the same failure 2595073 fixed at 411 dp, one
 * screen size down. 360 dp was the band at its tallest plus the handle, the state row, the place block and the
 * item row.
 *
 * 432 since the item row grew a NUMBER line (API section 9), and that number is MEASURED rather than reasoned
 * about. 380 was the arithmetic — one `numberMono` line at 12/16.2 plus its 4 dp gap, on top of the old 360 —
 * and on the e2e AVD it shipped a sheet with the name's second line cut through the middle and the number
 * entirely below the fold, which is flow 15's `resolve.number` failing. The pixels say why: that phone is
 * 914 dp tall with a 49 dp status bar, so the slot is offered 865 dp, 45 % of it is 389 dp, and the floor at
 * 380 never engaged at all. The missing content measured ~25 dp (the number's line and gap, plus the few dp of
 * name the viewport cut), so 389 + 25 + a line of slack is 432.
 *
 * 552 since a thing two levels down was measured (2026-12-12). Its place block is a crumb line ("Basement",
 * 48 dp, a touch target) above the parent chip, and 432 had paid for the chip alone: on the e2e AVD the row of
 * "Christmas decorations" in "Basement › Shelf 1" was cut through its quantity stepper under Open, its number
 * off screen. On the iPhone it was worse, because iOS sets the band's three secondaries wider and they wrap to
 * a second 48 dp row: the chip was cut in half and the item row was not on screen at all. 432 + the crumb line
 * and its 12 dp gap + the band's second row and its 8 dp gap = 552 (measured in `SheetShortScreenTest`, where
 * 492 still clips the wrapped case).
 *
 * It is a floor and not a nicety: the number is what a person holding a printed label is matching, and a line
 * that is merely scrollable-to is invisible to them.
 */
internal const val SHEET_MIN_DP = 552f

/**
 * …but "collapsed" has to keep meaning collapsed: past this the sheet is the full-height one with extra steps.
 *
 * 0.95 rather than 0.70 because [SHEET_MIN_DP] is content and the cap must not quietly overrule it. The
 * shortest phone the design is drawn for offers the slot about 591 dp (640 less a status bar), where 552 dp is
 * 93 %: at 0.85 the cap would have clamped the sheet 50 dp SHORT of its own content and clipped the number
 * again — silently, since nothing downstream reports a cap that bit. Above about 581 dp of offered height the
 * floor is inside the cap anyway, and the cap is back to being the guard it was written as.
 */
internal const val SHEET_MAX_COLLAPSED_FRACTION = 0.95f

/**
 * The share of [windowHeightDp] the collapsed sheet takes: 45 %, but never less than [SHEET_MIN_DP] and never
 * more than [SHEET_MAX_COLLAPSED_FRACTION]. Pure, so the arithmetic that decides whether the headline is on
 * screen at all is a unit test rather than a screenshot.
 */
internal fun collapsedSheetFraction(windowHeightDp: Float): Float {
    if (windowHeightDp <= 0f) return SHEET_FRACTION
    val needed = SHEET_MIN_DP / windowHeightDp
    return minOf(SHEET_MAX_COLLAPSED_FRACTION, maxOf(SHEET_FRACTION, needed))
}

/**
 * The sheet slot, composed above the `NavHost` so it opens over `Scan`, `Item` and `Browse` alike (section 4).
 * It is a scrim and a `Surface` in this composition, not a `ModalBottomSheet`: a popup would open a second
 * Compose root, which `MainActivity`'s `testTagsAsResourceId` node does not reach, and Maestro selects by
 * `id:` only (9.3, and the testTag Global Constraint). [scanContext] is `AppGraph.scanContext`, where the
 * `Unknown` name field reports its unsaved input through [reportDirty].
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ResolveSheetHost(
    sheet: SheetModel?,
    vm: ScanViewModel,
    images: ImageLoader?,
    scanContext: MutableStateFlow<ScanContext>,
) {
    val model = sheet ?: return
    // Only while a sheet is up: 4.3's "Back with the sheet open → dismiss the sheet". The moment it closes
    // this whole subtree leaves the composition, so Back belongs to the screen below again — and `expanded`
    // is discarded with it, which is why the next sheet opens at 45 % (3.3). With a scan waiting behind the
    // sheet's *own* name field, 4.4 makes Back discard the typed name instead: settling the field releases
    // that scan, the sheet follows it, and the field is re-keyed empty by the resolution that arrives
    // (step 13).
    //
    // "Its own field" is what the body last reported through [reportDirty], not which variant is on screen:
    // `Resolved.Unknown` is a statement about the resolution, and an `Unknown` sheet opened over task 11's
    // `Item` editor while that editor holds an unsaved draft satisfies it without owning anything. The flag
    // belongs to whoever wrote it (README), so behind any other variant — and behind an `Unknown` sheet whose
    // name field is still empty — Back is 4.3's dismiss and the waiting scan goes with the sheet
    // (5.9, `Queued × Back`). `false` again on dispose and on a re-key, from `UnknownBody`'s own callbacks.
    var fieldHasText by remember { mutableStateOf(false) }
    val ownsTheDirtyField = model.queued && fieldHasText
    BackHandler(enabled = true) { sheetBack(scanContext, vm, ownsTheDirtyField) }
    // While the keyboard is up the sheet takes the whole room above it: 45 % of what is left of a phone screen
    // is not enough for the `Unknown` body, and **Create** would sit below the fold of its own scroll — which
    // is where flow 06 stopped once `imePadding` had lifted the sheet clear of the keyboard at all.
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    Box(modifier = Modifier.fillMaxSize()) {
        // Tap outside dismisses (4.4). It stays full-screen; the insets below belong to the sheet, not to the dim
        // behind it. 4.3 and 5.9: as far as a WAITING scan is concerned the scrim, the Dismiss button and Back are
        // one gesture. `Queued × Dismiss` and `Queued × Back` both answer `Idle`, so the scan survives only the
        // settle `sheetBack` tries first — and neither the scrim nor the button went through it, so either one
        // threw the waiting scan away in silence.
        SheetScrim(onDismiss = { sheetBack(scanContext, vm, ownsTheDirtyField) })
        // The window is edge-to-edge (`MainActivity` sets no `decorFitsSystemWindows`), so the sheet has to
        // keep itself off both bars. `imePadding`: the name field asks for focus the moment an `Unknown` sheet
        // opens, and without this the keyboard covers the sheet it just opened — field, **Create** and
        // **Attach** included; on the e2e AVD the keyboard's top edge cut the sheet just under
        // `resolve.variant` and Maestro reported everything below it as not visible. `statusBarsPadding`: at
        // full height — dragged there, or raised for the keyboard — the handle and the top row would otherwise
        // sit under the status bar, where they are just as unreachable.
        Box(modifier = Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
            SheetSurface(
                imeVisible = imeVisible,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            ) {
                ResolveSheet(
                    model = model,
                    images = images,
                    onInput = { input ->
                        if (input is ScanInput.Dismiss) {
                            sheetBack(scanContext, vm, ownsTheDirtyField)
                        } else {
                            vm.input(input)
                        }
                    },
                    onDirtyChanged = { dirty ->
                        fieldHasText = dirty
                        reportDirty(scanContext, vm, dirty)
                    },
                )
            }
        }
    }
}

/**
 * The dim behind the resolve sheet: a real control, so it carries its own tag, and the spec's scrim — black at
 * .40 in light and .70 in dark (theme.md section 1) — rather than M3's `scrim` at its own 0.32.
 */
@Composable
fun SheetScrim(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .testTag(Tags.RESOLVE_SCRIM)
                // Not a control a screen reader should land on: a full-screen nameless target. The panel's own
                // Close (and Back) are the accessible way out.
                .semantics { hideFromAccessibility() }
                .background(MaterialTheme.extended.scrim)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
    )
}

/**
 * The sheet itself: its height, and the handle that changes it. Split out of [ResolveSheetHost] because the
 * height and the handle's accessibility action have to be the same decision — `atFullHeight` below is read
 * twice and written nowhere else — and because no test can make a real soft keyboard appear, while [imeVisible]
 * is a parameter any test can set.
 */
@Composable
fun SheetSurface(
    imeVisible: Boolean,
    modifier: Modifier = Modifier,
    body: @Composable () -> Unit,
) {
    var draggedUp by remember { mutableStateOf(false) }
    val atFullHeight = draggedUp || imeVisible
    val focus = LocalFocusManager.current
    // `BoxWithConstraints` and not a window query: what the collapsed height has to fit into is the room this
    // slot is actually offered — the window less the status bar and, when it is up, the keyboard.
    BoxWithConstraints(modifier = modifier) {
        val collapsed = collapsedSheetFraction(maxHeight.value)
        val fraction by animateFloatAsState(
            targetValue = if (atFullHeight) EXPANDED_FRACTION else collapsed,
            label = "resolveSheetHeight",
        )
        // A floating layer (theme.md section 7): `--popover` on a 1 dp `--border` edge at the 16 radius,
        // casting its shadow in light only; no tonal elevation, so Material never tints it.
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 0.dp,
            shadowElevation = floatingShadowElevation(),
            border = BorderStroke(1.dp, MaterialTheme.extended.border),
            modifier = Modifier.fillMaxWidth().fillMaxHeight(fraction).align(Alignment.BottomCenter),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                SheetHandle(
                    atFullHeight = atFullHeight,
                    // Coming down while the keyboard is what holds the sheet up, dropping `draggedUp` alone
                    // would change nothing on screen — the same silent no-op the handle used to advertise,
                    // from the other end. So the way down dismisses focus too: the field lets the keyboard go,
                    // `WindowInsets.ime` falls to zero and the sheet settles back. Refusing `collapse` while
                    // the IME is up was the alternative, and it leaves the one variant that has a field with
                    // a handle offering no action at all — worse for a screen reader than one that works.
                    onFullHeightChange = { wanted ->
                        draggedUp = wanted
                        if (!wanted) focus.clearFocus()
                    },
                )
                // The body takes everything the handle left, so the sheet's own action band can be
                // BOTTOM-anchored inside it (redesign 4.1, item 6). A wrap-height body would let the band ride
                // up with the content and put the primary action wherever the scroll happened to end.
                Box(modifier = Modifier.weight(1f)) { body() }
            }
        }
    }
}

/**
 * Spec 3.3: the sheet is at full height when the user has dragged it there **or** the keyboard is up, and it is
 * at 45 % otherwise. The bar is small; the node that carries the gesture is a 48 dp row, and it also answers the
 * `expand` / `collapse` accessibility actions, because a drag is not available to a screen reader. It is a
 * control, so it carries `resolve.handle`.
 *
 * [atFullHeight] is the height the sheet is actually rendering, not the drag flag: an `Unknown` sheet asks for
 * focus as it opens, so keyboard-up is that variant's ordinary state, and a handle that read the drag flag
 * offered **expand** on a sheet already filling the screen — an action a screen reader could invoke all day
 * without anything moving.
 */
@Composable
private fun SheetHandle(
    atFullHeight: Boolean,
    onFullHeightChange: (Boolean) -> Unit,
) {
    // A short drag is noise; past this much travel the sheet snaps to the other height.
    val threshold = with(LocalDensity.current) { 24.dp.toPx() }
    var travel by remember { mutableStateOf(0f) }
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag(Tags.RESOLVE_HANDLE)
                .semantics(mergeDescendants = true) {
                    contentDescription = "Sheet handle"
                    if (atFullHeight) {
                        collapse {
                            onFullHeightChange(false)
                            true
                        }
                    } else {
                        expand {
                            onFullHeightChange(true)
                            true
                        }
                    }
                }.draggable(
                    orientation = Orientation.Vertical,
                    state = rememberDraggableState { delta -> travel += delta },
                    onDragStopped = {
                        // Up past the threshold expands, down past it collapses; anything shorter is noise.
                        if (travel <= -threshold) onFullHeightChange(true)
                        if (travel >= threshold) onFullHeightChange(false)
                        travel = 0f
                    },
                ),
    ) {
        Box(
            modifier =
                Modifier
                    .size(width = 32.dp, height = 4.dp)
                    .background(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        shape = MaterialTheme.shapes.extraLarge,
                    ),
        )
    }
}

/**
 * The README's rule for `ScanContext.dirty`, as task 11's `ItemViewModel` follows it: the flag is in
 * `AppGraph.scanContext` before `FieldSettled` is sent, so a scan that arrives meanwhile reads it and waits as
 * `Queued` (5.9), and `FieldSettled` never releases that scan into a context that is still dirty.
 * `ScanContextProvider` forwards the change as `ContextChanged`. The field calls back on every keystroke; only
 * a change is written, and the return value says whether this call was one — see [sheetBack].
 */
private fun reportDirty(
    scanContext: MutableStateFlow<ScanContext>,
    vm: ScanViewModel,
    dirty: Boolean,
): Boolean {
    if (scanContext.value.dirty == dirty) return false
    scanContext.update { it.copy(dirty = dirty) }
    if (!dirty) vm.input(ScanInput.FieldSettled)
    return true
}

/**
 * Back with the sheet open, as `ResolveSheetHost` binds it — extracted because a `BackHandler` is not reachable
 * from a unit test and this is the decision worth testing. Settling the sheet's own name field is the special
 * case (4.4); the dismiss (4.3) is the fallback under it, never the alternative beside it. [reportDirty] settles
 * nothing when the flag is already clean — the sheet reported text, something else cleared the flag — and
 * without the fall-through the press would then do nothing at all: no dismiss, no `ScanInput`, and the screen
 * below never sees it either, because this handler consumed it.
 */
internal fun sheetBack(
    scanContext: MutableStateFlow<ScanContext>,
    vm: ScanViewModel,
    ownsTheDirtyField: Boolean,
) {
    if (!ownsTheDirtyField || !reportDirty(scanContext, vm, dirty = false)) vm.input(ScanInput.Back)
}

/**
 * The pipeline's navigation effects, handed to the caller. Composed beside the host, never inside it: `OpenItem`
 * arrives in the same transition that closes the sheet, so a collector that lived in the host would be gone
 * before the effect landed. Both lambdas still carry `{}` defaults, because `NavHostController.navigate` throws
 * for a route the graph does not declare — but neither default is in use any more: task 10 declared
 * `BrowseRoute` and passes `navigator::openBrowse`, and task 11 declared `ItemRoute` and passes
 * `navigator::openItemFromScan` (which pops to `Scan` first, so sheet-opened items never stack). The defaults
 * survive only for a caller that composes this collector over a graph without those routes.
 */
@Composable
fun ScanNavigationCollector(
    navigation: SharedFlow<ScanEffect>,
    onOpenItem: (String) -> Unit = {},
    onOpenBrowse: (BrowseRoute) -> Unit = {},
    onOpenPlace: (String?) -> Unit = {},
) {
    val openItem by rememberUpdatedState(onOpenItem)
    val openBrowse by rememberUpdatedState(onOpenBrowse)
    val openPlace by rememberUpdatedState(onOpenPlace)
    LaunchedEffect(navigation) {
        navigation.collect { effect ->
            when (effect) {
                is ScanEffect.OpenItem -> openItem(effect.itemId)
                // The sheet's crumbs and its parent chip (redesign 4.1): the LEVEL, not the item.
                is ScanEffect.OpenPlace -> openPlace(effect.parentId)
                is ScanEffect.PickMoveTarget -> openBrowse(BrowseRoute(pickMoveOf = effect.itemId))
                is ScanEffect.PickAttachTarget -> openBrowse(BrowseRoute(pickAttachTag = effect.tag))
                else -> Unit
            }
        }
    }
}
