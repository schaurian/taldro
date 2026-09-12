package com.taldro.app.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.taldro.app.di.AppGraph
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
 * Starts on Scan and never pops it. `RestoreResult.Restored(activeSelected = false)` is meant to open Inventories
 * (6.2) — task 4 adds that destination and the navigation; until then Main always opens on Scan, where the
 * inventory chip (also task 4) will lead out.
 *
 * Provisional arity: this composable builds its own NavHostController and publishes the Navigator only through
 * LocalNavigator. Task 7 hoists both, because the sheet host and the ScanContext provider are composed *above*
 * the NavHost and need the same controller, and the signature becomes
 * `MainNavHost(graph: AppGraph, nav: NavHostController, navigator: Navigator)`, the form every later task calls.
 */
@Composable
fun MainNavHost(graph: AppGraph) {
    val nav = rememberNavController()
    val navigator = remember(nav) { graph.navigatorFactory(nav) }
    val entry by nav.currentBackStackEntryAsState()
    LaunchedEffect(entry) { navigator.onEntryChanged(entry) }
    CompositionLocalProvider(LocalNavigator provides navigator) {
        NavHost(navController = nav, startDestination = ScanRoute) {
            composable<ScanRoute> {
                ScanScreen(debug = graph.debug)
            }
        }
    }
}
