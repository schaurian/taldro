package com.taldro.app.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.taldro.app.auth.SessionNotice
import com.taldro.app.auth.role
import com.taldro.app.di.AppGraph
import com.taldro.app.platform.rememberFilePicker
import com.taldro.app.platform.rememberImageSource
import com.taldro.app.ui.components.LocalServerLegal
import com.taldro.app.ui.screens.AskScreen
import com.taldro.app.ui.screens.BrowseScreen
import com.taldro.app.ui.screens.DraftScreen
import com.taldro.app.ui.screens.HubScreen
import com.taldro.app.ui.screens.InventoriesScreen
import com.taldro.app.ui.screens.InventoryPickSheet
import com.taldro.app.ui.screens.ItemScreen
import com.taldro.app.ui.screens.LabelsScreen
import com.taldro.app.ui.screens.MembersScreen
import com.taldro.app.ui.screens.PhotoScreen
import com.taldro.app.ui.screens.PrintersScreen
import com.taldro.app.ui.screens.ReceiptScreen
import com.taldro.app.ui.screens.ScanScreen
import com.taldro.app.ui.screens.SettingsScreen
import com.taldro.app.ui.screens.SignInScreen
import com.taldro.app.ui.screens.ThreadsScreen
import com.taldro.app.ui.screens.TrashScreen
import com.taldro.app.vm.BrowseViewModel
import com.taldro.app.vm.ItemViewModel
import com.taldro.app.vm.PhotoViewModel
import com.taldro.app.vm.ShareDecision
import com.taldro.app.vm.routeShare
import kotlinx.coroutines.launch

@Composable
fun SignInNavHost(graph: AppGraph) {
    val nav = rememberNavController()
    val navigator = remember(nav) { graph.navigatorFactory(nav) }
    val entry by nav.currentBackStackEntryAsState()
    LaunchedEffect(entry) { navigator.onEntryChanged(entry) }
    // The server field's answer, once `SignInViewModel` has asked: its operator's privacy policy under the form.
    val legal by graph.capabilities.legal.collectAsStateWithLifecycle()
    CompositionLocalProvider(LocalNavigator provides navigator, LocalServerLegal provides legal) {
        NavHost(navController = nav, startDestination = SignInRoute) {
            composable<SignInRoute> {
                SignInScreen(viewModel = viewModel { graph.signInViewModel() })
            }
        }
    }
}

/**
 * Starts on Scan and never pops it. While `Session.mustPickInventory` is true — a restore or a login that left
 * nothing selected, or 6.8 phase three with zero or several inventories left — Inventories is kept on top.
 *
 * The graph is a star around `ScanRoute` (redesign spec 2.2, 2.5) with one two-level spoke. The step 3 version of
 * this comment called it a flat star — "every other destination is pushed over it" — which holds for Browse,
 * Item, Settings and Inventories but not for Trash: `HubRoute` is a hub in its own right (3.5), and Trash, People
 * and Invite codes hang off it. So the deepest screen is TWO pushes from the base, not one. Every one of them
 * still carries a 48 dp back target at the start of its header (2.4).
 *
 * The Hub's door is Home's `home.hub` entry, which step 4 put on the place bar when it retired `scan.settings`,
 * so Trash is exactly the two pushes the spec counts: Home › Hub › Trash. Settings sits beside Trash under the
 * hub rather than above it, and its "Inventory hub" link POPS back rather than pushing a second hub — see
 * `Navigator.openHub`, because pushing in both directions is a cycle the back stack has no bottom for.
 *
 * `HubRoute` and `TrashRoute` are `object`s, not arguments of `BrowseRoute`, and both fall through
 * `scanContextOf`'s `else` to `ScanHost.Inert` (2.3) — `ScanContextOfTest` pins that, because the fall-through
 * is silent.
 *
 * The `NavHostController` and the `Navigator` are parameters, not locals: `TaldroApp` hoists them so
 * `ScanContextProvider` and the sheet host — both composed *above* this NavHost — read and navigate the same back
 * stack (section 4, spec 5.1). Tasks 8, 10, 11 and 13 add destinations to the body; none of them touches the
 * signature again.
 */
@Composable
fun MainNavHost(
    graph: AppGraph,
    nav: NavHostController,
    navigator: Navigator,
) {
    // The active inventory reached the hub as a parameter while its screen was a stub; `HubViewModel` reads
    // `ActiveInventory` itself now, along with the role, the item count and the date the summary line needs.
    val notice by graph.session.notice.collectAsStateWithLifecycle()
    val mustPick by graph.session.mustPickInventory.collectAsStateWithLifecycle()
    val keepAwake by graph.preferences.keepAwake.collectAsStateWithLifecycle()
    val verification by graph.verification.state.collectAsStateWithLifecycle()
    // One anonymous `GET /server` per signed-in session. This host is composed only once `session.current`
    // is non-null (`TaldroApp`), so "a boot with no session asks nothing" still holds.
    val ai by graph.capabilities.ai.collectAsStateWithLifecycle()
    val retention by graph.capabilities.retention.collectAsStateWithLifecycle()
    val legal by graph.capabilities.legal.collectAsStateWithLifecycle()
    // The one ask a signed-in app makes of `GET /server`: whether this instance sends mail decides whether
    // the banner can appear at all, and nothing else on this path would have asked.
    LaunchedEffect(graph) { graph.capabilities.refresh() }
    val entry by nav.currentBackStackEntryAsState()
    LaunchedEffect(entry) { navigator.onEntryChanged(entry) }

    // Inventories opens when the flag turns true, or is already true on the first composition (restore() raised it
    // before this graph existed), and again after a Back that left it: the app cannot run without an inventory
    // (4.2). The live value decides, not the composed one, so the pop to Scan that follows a selection never opens
    // it again. Scan is never popped (Global Constraints), so popping to it and pushing is exactly the spec's
    // popUpTo(ScanRoute).
    LaunchedEffect(mustPick, entry) {
        val top = entry?.destination ?: return@LaunchedEffect
        if (graph.session.mustPickInventory.value && !top.hasRoute(InventoriesRoute::class)) {
            navigator.popToScan()
            navigator.openInventories()
        }
    }

    RouteSharedReceipts(graph, navigator)

    CompositionLocalProvider(LocalNavigator provides navigator, LocalServerLegal provides legal) {
        NavHost(navController = nav, startDestination = ScanRoute) {
            // The name says Scan and the screen says Home, and that mismatch is deliberate: the route's
            // identity is load-bearing in `ScanMachine` (`host == ScanHost.Scan` means "the Stow panel is on
            // screen"), in `Navigator.popToScan`, in `scanContextOf` and across `NavigatorTest`, while what it
            // RENDERS is the inventory (redesign spec 2.1). `ScanRoute` in code, `HomeScreen` in composition,
            // "Home" to the user. Do not rename the route to match the screen.
            composable<ScanRoute> {
                ScanScreen(
                    vm = graph.scanViewModel,
                    home = viewModel { graph.homeViewModel() },
                    navigator = navigator,
                    debug = graph.debug,
                    notice = notice,
                    onDismissNotice = graph.session::clearNotice,
                    onOpenItem = navigator::openItemFromScan,
                    keepAwake = keepAwake,
                    verification = verification,
                    onResendVerification = graph.verification::resend,
                    aiDrafts = ai.drafts,
                    onDraftFromPhoto = { navigator.openDraft(null) },
                    onAddDetails = navigator::openDraftRoute,
                    aiFind = ai.find,
                    find = viewModel { graph.findViewModel() },
                    imageSource = rememberImageSource(),
                    // The draft and the photograph are already in `FindHandoff`; the route carries only the
                    // fact that there is something to read (#342).
                    onFindDraft = navigator::openDraftFromFind,
                )
            }
            composable<BrowseRoute> { entry ->
                val route: BrowseRoute = entry.toRoute()
                val key =
                    listOfNotNull(route.parentId, route.pickMoveOf, route.pickAttachTag, route.pickLabels.toString())
                        .joinToString("|")
                val vm: BrowseViewModel = viewModel(key = "browse:$key") { graph.browseViewModel(route) }
                BrowseScreen(
                    vm = vm,
                    navigator = navigator,
                    images = graph.images,
                    onOpenItem = navigator::pushItem,
                    aiDrafts = ai.drafts,
                    onDraftFromPhoto = { navigator.openDraft(route.parentId) },
                    onAddDetails = { name -> navigator.openDraftForm(route.parentId, name) },
                    onReceipt =
                        receiptEntry(
                            ai.receipts,
                        ) { navigator.openReceipt(ReceiptRoute(parentId = route.parentId)) },
                )
            }
            composable<ItemRoute> { entry ->
                val route: ItemRoute = entry.toRoute()
                val vm: ItemViewModel = viewModel(key = route.id) { graph.itemViewModel(route.id) }
                ItemScreen(
                    vm = vm,
                    navigator = navigator,
                    images = graph.images,
                    codeScanner = graph.codeScanner,
                    debug = graph.debug,
                    added = route.added,
                    aiReceipts = ai.receipts,
                    picker = rememberFilePicker(),
                )
            }
            composable<LabelsRoute> { entry ->
                val route: LabelsRoute = entry.toRoute()
                val vm = viewModel(key = "labels:${route.ids.joinToString("|")}") { graph.labelsViewModel(route.ids) }
                LabelsScreen(vm = vm, onBack = { navigator.back() })
            }
            composable<PhotoRoute> { entry ->
                val route = entry.toRoute<PhotoRoute>()
                val photoViewModel =
                    viewModel(key = "photo:${route.itemId}:${route.capture}") {
                        PhotoViewModel(
                            itemId = route.itemId,
                            capture = route.capture,
                            items = graph.items,
                            cache = graph.itemCache,
                            active = graph.activeInventory,
                            haptics = graph.haptics,
                        )
                    }
                PhotoScreen(
                    viewModel = photoViewModel,
                    imageSource = rememberImageSource(),
                    codeScanner = graph.codeScanner,
                    imageLoader = graph.images,
                    onClose = { navigator.back() },
                )
            }
            composable<DraftRoute> { entry ->
                val route = entry.toRoute<DraftRoute>()
                // `fromFind` is in the key: a form seeded by a find and an empty one started from the same
                // level are two different screens, and typed Navigation matches an entry on every argument.
                val vm =
                    viewModel(key = "draft:${route.parentId}:${route.fromFind}:${route.manual}:${route.placeId}") {
                        graph.draftViewModel(
                            route.parentId,
                            fromFind = route.fromFind,
                            manual = route.manual,
                            name = route.name,
                            carried = route.carriedPlace,
                            // The form's typed words outlive a process death (app sweep 2, #4); see DraftFields.
                            saved = createSavedStateHandle(),
                        )
                    }
                DraftScreen(
                    vm = vm,
                    imageSource = rememberImageSource(),
                    codeScanner = graph.codeScanner,
                    onClose = { navigator.back() },
                    // Back first, then the item: the draft entry must not stay under the item it made, or
                    // Back from the item would return to a camera holding a photograph of something that
                    // already exists.
                    onCreated = { id ->
                        navigator.back()
                        navigator.pushItem(id)
                    },
                    // #378: the same order for **Add n to it** -- the form goes, the existing item opens.
                    onAdded = { id, n ->
                        navigator.back()
                        navigator.pushItemAdded(id, n)
                    },
                    // **Open** goes OVER the form; Back returns to it, its view model kept on the back stack.
                    onOpenItem = navigator::pushItem,
                    // #377: the form gives way to the receipt screen for the same place.
                    onReceipt =
                        receiptEntry(ai.receipts) {
                            navigator.back()
                            navigator.openReceipt(ReceiptRoute(parentId = route.parentId))
                        },
                )
            }
            composable<InventoriesRoute> {
                val vm = viewModel { graph.inventoriesViewModel() }
                InventoriesScreen(vm = vm, onBack = { navigator.back() }, onDone = navigator::popToScan)
            }
            composable<SettingsRoute> { entry ->
                val settings = viewModel { graph.settingsViewModel() }
                val tokens = viewModel { graph.tokensViewModel() }
                SettingsScreen(
                    vm = settings,
                    tokens = tokens,
                    section = entry.toRoute<SettingsRoute>().section,
                    onBack = { navigator.back() },
                    onMembers = { navigator.openMembers() },
                    onSwitch = { navigator.openInventories() },
                    onPrinters = { navigator.openPrinters() },
                    onLeft = { navigator.popToScan() },
                )
            }
            composable<MembersRoute> { entry ->
                val members = viewModel { graph.membersViewModel() }
                MembersScreen(
                    vm = members,
                    section = entry.toRoute<MembersRoute>().section,
                    onBack = { navigator.back() },
                    onLeft = { navigator.popToScan() },
                )
            }
            composable<AskRoute> { entry ->
                val route: AskRoute = entry.toRoute()
                // Keyed on the thread, so opening a second conversation from the list is a second view model
                // and not the first one re-seeded -- the rule `BrowseRoute` and `ItemRoute` follow.
                val ask =
                    viewModel(key = "ask:${route.threadId.orEmpty()}") { graph.askViewModel(route.threadId) }
                AskScreen(
                    vm = ask,
                    onBack = { navigator.back() },
                    onOpenItem = navigator::pushItem,
                    onThreads = { navigator.openThreads() },
                )
            }
            composable<ThreadsRoute> {
                val threads = viewModel { graph.threadsViewModel() }
                ThreadsScreen(
                    vm = threads,
                    onBack = { navigator.back() },
                    onOpen = { id -> navigator.openAsk(id) },
                    retentionDays = retention?.askDays,
                )
            }
            composable<HubRoute> {
                val hub = viewModel { graph.hubViewModel() }
                HubScreen(
                    vm = hub,
                    onBack = { navigator.back() },
                    // "Everything in here" is Home, which is the never-popped base of this graph (2.2).
                    onEverything = navigator::popToScan,
                    onTrash = { navigator.openTrash() },
                    // People and Invite codes are two doors into one screen: `list_members` is a Viewer
                    // operation and `list_invites` an owner one, and Members composes both sections (3.5).
                    // The anchor is what keeps two doors honest — each opens at the block it named.
                    onPeople = { navigator.openMembers() },
                    onInvites = { navigator.openMembers(Sections.INVITES) },
                    onSettings = { navigator.openSettings() },
                    onSwitch = { navigator.openInventories() },
                    onAccount = { navigator.openSettings(Sections.ACCOUNT) },
                    onPrinters = { navigator.openPrinters() },
                    onLookup = navigator::openLookup,
                )
            }
            composable<PrintersRoute> {
                val printers = viewModel { graph.printersViewModel() }
                PrintersScreen(vm = printers, onBack = { navigator.back() })
            }
            composable<TrashRoute> {
                val trash = viewModel { graph.trashViewModel() }
                TrashScreen(vm = trash, onBack = { navigator.back() }, retentionDays = retention?.trashDays)
            }
            composable<ReceiptRoute> { entry -> ReceiptDestination(graph, navigator, entry.toRoute()) }
        }
    }
}

/** #377: the entry when the server reads receipts, else nothing -- every receipt entry hides with `ai.receipts`. */
private fun receiptEntry(
    on: Boolean,
    open: () -> Unit,
): (() -> Unit)? = if (on) open else null

/**
 * #377: a receipt shared from another app waits in `ReceiptInbox` until this graph exists, then goes to the one
 * writable inventory, or to the receipt screen asking which -- or is refused with nothing sent.
 */
@Composable
private fun RouteSharedReceipts(
    graph: AppGraph,
    navigator: Navigator,
) {
    val shared by graph.receiptInbox.pending.collectAsStateWithLifecycle()
    LaunchedEffect(shared) {
        val pending = shared ?: return@LaunchedEffect
        graph.capabilities.refresh()
        val ai = graph.capabilities.ai.value
        val inventories = graph.session.inventories.value
        val decision = routeShare(pending, ai.receipts, ai.receiptInputs, inventories, graph.activeInventory.id)
        when (decision) {
            is ShareDecision.Refuse -> {
                graph.receiptInbox.clear()
                navigator.popToScan()
                graph.session.announce(SessionNotice.ReceiptRefused(decision.why))
            }
            is ShareDecision.Open -> {
                val id = decision.inventoryId
                if (graph.activeInventory.id != id) graph.session.selectInventory(id)
                navigator.openReceipt(ReceiptRoute(shared = true))
            }
            is ShareDecision.Pick -> navigator.openReceipt(ReceiptRoute(shared = true, pickInventory = true))
        }
    }
}

/** #377: the receipt screen, after **Which inventory?** when a share found several. */
@Composable
private fun ReceiptDestination(
    graph: AppGraph,
    navigator: Navigator,
    route: ReceiptRoute,
) {
    // A share with several writable inventories asks which first (**Which inventory?**); the source
    // stays in the inbox until the view model below takes it.
    var choosing by rememberSaveable { mutableStateOf(route.pickInventory) }
    val scope = rememberCoroutineScope()
    if (choosing) {
        val choices =
            graph.session.inventories.value
                .filter { it.role().canEdit }
        InventoryPickSheet(
            choices = choices,
            preselected =
                graph.activeInventory.id?.takeIf { id -> choices.any { it.id == id } }
                    ?: choices.firstOrNull()?.id.orEmpty(),
            onPick = { id ->
                scope.launch {
                    if (graph.activeInventory.id != id) graph.session.selectInventory(id)
                    choosing = false
                }
            },
            onCancel = {
                graph.receiptInbox.clear()
                navigator.back()
            },
        )
        return
    }
    val vm =
        viewModel(key = "receipt:${route.itemId}:${route.parentId}:${route.shared}") {
            graph.receiptViewModel(
                itemId = route.itemId,
                parentId = route.parentId,
                shared = if (route.shared) graph.receiptInbox.take() else null,
            )
        }
    ReceiptScreen(
        vm = vm,
        picker = rememberFilePicker(),
        onLeave = { navigator.back() },
        onDone = navigator::replaceReceiptWith,
        // The new-item form, at the place this screen was opened for; from an item, that item.
        onByHand = { itemId, parentId ->
            navigator.back()
            if (itemId == null) navigator.openDraft(parentId)
        },
    )
}
