package com.taldro.app.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.taldro.app.di.AppGraph
import com.taldro.app.ui.screens.InventoriesScreen
import com.taldro.app.ui.screens.ScanScreen
import com.taldro.app.ui.screens.SignInScreen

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
 * Provisional arity: this composable builds its own NavHostController and publishes the Navigator only through
 * LocalNavigator. Task 7 hoists both, because the sheet host and the ScanContext provider are composed *above*
 * the NavHost and need the same controller, and the signature becomes
 * `MainNavHost(graph: AppGraph, nav: NavHostController, navigator: Navigator)`, the form every later task calls.
 * Keep the one-parameter form here; do not anticipate the hoist.
 */
@Composable
fun MainNavHost(graph: AppGraph) {
    val nav = rememberNavController()
    val navigator = remember(nav) { graph.navigatorFactory(nav) }
    val entry by nav.currentBackStackEntryAsState()
    LaunchedEffect(entry) { navigator.onEntryChanged(entry) }
    val active by graph.session.active.collectAsStateWithLifecycle()
    val notice by graph.session.notice.collectAsStateWithLifecycle()
    val mustPick by graph.session.mustPickInventory.collectAsStateWithLifecycle()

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
            composable<ScanRoute> {
                ScanScreen(
                    debug = graph.debug,
                    active = active,
                    notice = notice,
                    onInventoryChip = navigator::openInventories,
                    onDismissNotice = graph.session::clearNotice,
                )
            }
            composable<InventoriesRoute> {
                val vm = viewModel { graph.inventoriesViewModel() }
                InventoriesScreen(vm = vm, canGoBack = active != null, onDone = navigator::popToScan)
            }
        }
    }
}
