package com.taldro.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.taldro.app.di.AppGraph
import com.taldro.app.scan.ScanContext
import com.taldro.app.scan.ScanHost
import com.taldro.app.scan.ScanInput
import com.taldro.app.ui.nav.BrowseRoute
import com.taldro.app.ui.nav.GraphKey
import com.taldro.app.ui.nav.GraphScope
import com.taldro.app.ui.nav.ItemRoute
import com.taldro.app.ui.nav.MainNavHost
import com.taldro.app.ui.nav.ScanRoute
import com.taldro.app.ui.nav.SignInNavHost
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.ScanViewModel
import com.taldro.app.vm.SheetModel
import kotlinx.coroutines.flow.update

/**
 * The app's root composable. It sets no root semantics (spec 9.3): `MainActivity` wraps it in the one node that
 * turns testTags into resource ids. `boot()` runs once per process; which graph is shown then follows
 * `Session.current`, so a sign-out from anywhere lands on SignIn. Each graph's host runs in its own [GraphScope],
 * so the graph that was left takes its NavHost's view models with it. The sheet host sits above the NavHost.
 */
@Composable
fun TaldroApp(graph: AppGraph) {
    TaldroTheme {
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
                    ArmScannerWhileResumed(graph.scanner)
                    ScanContextProvider(graph, nav)
                    Box(modifier = Modifier.fillMaxSize()) {
                        MainNavHost(graph, nav, navigator)
                        val sheet by graph.scanViewModel.sheet.collectAsStateWithLifecycle()
                        ResolveSheetHost(sheet, graph.scanViewModel)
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

private fun scanContextOf(entry: NavBackStackEntry?): ScanContext {
    val destination = entry?.destination ?: return ScanContext.INITIAL
    return when {
        destination.hasRoute<ScanRoute>() -> ScanContext(ScanHost.Scan, null, false, null, null)
        destination.hasRoute<ItemRoute>() ->
            ScanContext(ScanHost.Item, entry.toRoute<ItemRoute>().id, false, null, null)
        destination.hasRoute<BrowseRoute>() ->
            entry.toRoute<BrowseRoute>().let {
                ScanContext(ScanHost.Browse, null, false, it.pickMoveOf, it.pickAttachTag)
            }
        // Inventories, Settings, Members and Photo are scan-inert: a scan is dropped with NEUTRAL (4).
        else -> ScanContext(ScanHost.Inert, null, false, null, null)
    }
}

/**
 * The sheet slot, composed above the `NavHost` so it opens over `Scan`, `Item` and `Browse` alike
 * (section 4). Task 8 replaces the body with `ResolveSheet`, which is what reads `vm`; until then nothing is
 * composed and `SheetModel` is only computed.
 */
@Composable
@Suppress("UnusedParameter")
fun ResolveSheetHost(
    sheet: SheetModel?,
    vm: ScanViewModel,
) {
    if (sheet == null) return
    // Task 8: an in-tree sheet at 45 % height (no popup window), six variants, resolve.* tags, paused auto-dismiss.
}
