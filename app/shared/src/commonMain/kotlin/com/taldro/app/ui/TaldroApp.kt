package com.taldro.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.di.AppGraph
import com.taldro.app.ui.nav.GraphKey
import com.taldro.app.ui.nav.GraphScope
import com.taldro.app.ui.nav.MainNavHost
import com.taldro.app.ui.nav.SignInNavHost
import com.taldro.app.ui.theme.TaldroTheme

/**
 * The app's root composable. It sets no root semantics (spec 9.3): `MainActivity` wraps it in the one node that
 * turns testTags into resource ids. `boot()` runs once per process; which graph is shown then follows
 * `Session.current`, so a sign-out from anywhere lands on SignIn. Each graph's host runs in its own [GraphScope],
 * so the graph that was left takes its NavHost's view models with it. Task 7 adds the sheet host above the NavHost.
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
                    ArmScannerWhileResumed(graph.scanner)
                    MainNavHost(graph)
                }
        }
    }
}
