package com.taldro.app.ui

import androidx.compose.runtime.Composable
import com.taldro.app.di.AppGraph
import com.taldro.app.ui.screens.ScanScreen
import com.taldro.app.ui.theme.TaldroTheme

/**
 * The app's root composable. It sets no root semantics (spec 9.3): `MainActivity` wraps it in the one node that
 * turns testTags into resource ids. Task 3 adds the SignIn / Main graph switch and the NavHost.
 */
@Composable
fun TaldroApp(graph: AppGraph) {
    TaldroTheme {
        ScanScreen(debug = graph.debug)
    }
}
