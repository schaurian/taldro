package com.taldro.app.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.taldro.app.di.AppGraph
import com.taldro.app.platform.rememberImageSource
import com.taldro.app.ui.screens.BrowseScreen
import com.taldro.app.ui.screens.HubScreen
import com.taldro.app.ui.screens.InventoriesScreen
import com.taldro.app.ui.screens.ItemScreen
import com.taldro.app.ui.screens.MembersScreen
import com.taldro.app.ui.screens.PhotoScreen
import com.taldro.app.ui.screens.ScanScreen
import com.taldro.app.ui.screens.SettingsScreen
import com.taldro.app.ui.screens.SignInScreen
import com.taldro.app.ui.screens.TrashScreen
import com.taldro.app.vm.BrowseViewModel
import com.taldro.app.vm.ItemViewModel
import com.taldro.app.vm.PhotoViewModel

@Composable
fun SignInNavHost(graph: AppGraph) {
    val nav = rememberNavController()
    val navigator = remember(nav) { graph.navigatorFactory(nav) }
    val entry by nav.currentBackStackEntryAsState()
    LaunchedEffect(entry) { navigator.onEntryChanged(entry) }
    CompositionLocalProvider(LocalNavigator provides navigator) {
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
 * The graph is a star around `ScanRoute` (redesign spec 2.2, 2.5): every other destination is pushed over it and
 * carries a 48 dp back target at the start of its header (2.4). `HubRoute` and `TrashRoute` are `object`s, not
 * arguments of `BrowseRoute`, and both fall through `scanContextOf`'s `else` to `ScanHost.Inert` (2.3) —
 * `ScanContextOfTest` pins that, because the fall-through is silent.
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
    val active by graph.session.active.collectAsStateWithLifecycle()
    val notice by graph.session.notice.collectAsStateWithLifecycle()
    val mustPick by graph.session.mustPickInventory.collectAsStateWithLifecycle()
    val keepAwake by graph.preferences.keepAwake.collectAsStateWithLifecycle()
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

    CompositionLocalProvider(LocalNavigator provides navigator) {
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
                )
            }
            composable<BrowseRoute> { entry ->
                val route: BrowseRoute = entry.toRoute()
                val key = listOfNotNull(route.parentId, route.pickMoveOf, route.pickAttachTag).joinToString("|")
                val vm: BrowseViewModel = viewModel(key = "browse:$key") { graph.browseViewModel(route) }
                BrowseScreen(
                    vm = vm,
                    navigator = navigator,
                    images = graph.images,
                    onOpenItem = navigator::pushItem,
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
                )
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
            composable<InventoriesRoute> {
                val vm = viewModel { graph.inventoriesViewModel() }
                InventoriesScreen(vm = vm, onBack = { navigator.back() }, onDone = navigator::popToScan)
            }
            composable<SettingsRoute> {
                val settings = viewModel { graph.settingsViewModel() }
                SettingsScreen(
                    vm = settings,
                    onBack = { navigator.back() },
                    onHub = { navigator.openHub() },
                    onMembers = { navigator.openMembers() },
                    onSwitch = { navigator.openInventories() },
                    onLeft = { navigator.popToScan() },
                )
            }
            composable<MembersRoute> {
                val members = viewModel { graph.membersViewModel() }
                MembersScreen(vm = members, onBack = { navigator.back() })
            }
            composable<HubRoute> {
                HubScreen(
                    inventoryName = active?.name.orEmpty(),
                    onBack = { navigator.back() },
                    onTrash = { navigator.openTrash() },
                    onSettings = { navigator.openSettings() },
                )
            }
            composable<TrashRoute> {
                TrashScreen(onBack = { navigator.back() })
            }
        }
    }
}
