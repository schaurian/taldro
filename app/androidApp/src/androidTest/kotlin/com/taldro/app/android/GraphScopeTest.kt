package com.taldro.app.android

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.ui.nav.GraphKey
import com.taldro.app.ui.nav.GraphScope
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * TaldroApp's graph switch in miniature: each graph a NavHost inside its [GraphScope], its destination holding a view
 * model the way `SignInNavHost` holds SignInViewModel. A host that leaves composition pops nothing, so only the scope
 * can clear that view model when its graph is left.
 */
@RunWith(AndroidJUnit4::class)
class GraphScopeTest {
    @get:Rule
    val compose = createComposeRule()

    class Probe : ViewModel() {
        @Volatile
        var cleared = false
            private set

        override fun onCleared() {
            cleared = true
        }
    }

    /** The view model each graph's destination holds; written and read on the main thread. */
    private val probes = mutableMapOf<GraphKey, Probe>()

    @Composable
    private fun Host(key: GraphKey) {
        val nav = rememberNavController()
        NavHost(navController = nav, startDestination = "start") {
            composable("start") {
                val probe = viewModel { Probe() }
                SideEffect { probes[key] = probe }
                BasicText(key.name)
            }
        }
    }

    @Test
    fun leavingAGraphClearsItsDestinationsViewModels() {
        var signedIn by mutableStateOf(false)
        compose.setContent {
            if (signedIn) {
                GraphScope(GraphKey.Main) { Host(GraphKey.Main) }
            } else {
                GraphScope(GraphKey.SignIn) { Host(GraphKey.SignIn) }
            }
        }
        val signIn = compose.runOnIdle { probes.getValue(GraphKey.SignIn) }
        assertFalse("the graph on screen keeps its view model", signIn.cleared)

        compose.runOnIdle { signedIn = true }
        val main = compose.runOnIdle { probes.getValue(GraphKey.Main) }
        assertTrue("signing in clears SignIn's view model", signIn.cleared)
        assertFalse(main.cleared)

        compose.runOnIdle { signedIn = false }
        compose.runOnIdle { Unit }
        assertTrue("signing out clears Main's view model", main.cleared)
        assertNotSame("SignIn entered again starts with a new view model", signIn, probes.getValue(GraphKey.SignIn))
    }
}
