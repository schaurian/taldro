package com.taldro.app.ui.nav

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class GraphStoresTest {
    /** Stands in for a destination's view model: SignInViewModel, or Main's from task 4 on. */
    private class Probe : ViewModel() {
        var cleared = false
            private set

        override fun onCleared() {
            cleared = true
        }
    }

    private fun probeIn(store: ViewModelStore): Probe =
        ViewModelProvider.create(store, viewModelFactory { initializer { Probe() } })[Probe::class]

    @Test
    fun leavingAGraphClearsItsViewModelsAndKeepsTheOnesOnScreen() {
        val stores = GraphStores()
        val signIn = probeIn(stores.store(GraphKey.SignIn))
        val main = probeIn(stores.store(GraphKey.Main))

        stores.clearAllBut(GraphKey.Main)

        assertTrue(signIn.cleared, "the graph that was left")
        assertFalse(main.cleared, "the graph on screen")
        assertSame(main, probeIn(stores.store(GraphKey.Main)))
        assertNotSame(signIn, probeIn(stores.store(GraphKey.SignIn)), "a graph entered again starts empty")
    }

    /** What a recomposition, or an Activity recreated by a configuration change, does to the graph on screen. */
    @Test
    fun theGraphOnScreenKeepsItsViewModelsWhenItIsComposedAgain() {
        val stores = GraphStores()
        val signIn = probeIn(stores.store(GraphKey.SignIn))

        stores.clearAllBut(GraphKey.SignIn)
        stores.clearAllBut(GraphKey.SignIn)

        assertFalse(signIn.cleared)
        assertSame(signIn, probeIn(stores.store(GraphKey.SignIn)))
    }

    @Test
    fun finishingTheActivityClearsEveryGraph() {
        val activity = ViewModelStore()
        val stores =
            ViewModelProvider.create(activity, viewModelFactory { initializer { GraphStores() } })[GraphStores::class]
        val signIn = probeIn(stores.store(GraphKey.SignIn))
        val main = probeIn(stores.store(GraphKey.Main))

        activity.clear()

        assertTrue(signIn.cleared)
        assertTrue(main.cleared)
    }
}
