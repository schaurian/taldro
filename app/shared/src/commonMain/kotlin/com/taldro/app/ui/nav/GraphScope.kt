package com.taldro.app.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel

/** The two graphs of spec section 4: SignIn while `Session.current == null`, Main otherwise. */
enum class GraphKey { SignIn, Main }

/**
 * One [ViewModelStore] per graph, kept in the Activity's ViewModelStore so that it survives a configuration change.
 * A NavHost keeps its back-stack entries' view models in its owner's store, and a host that leaves composition pops
 * nothing, so without [clearAllBut] every sign-in and sign-out would keep the previous graph's view models, collectors
 * included, alive until the Activity finishes.
 */
class GraphStores : ViewModel() {
    private val stores = mutableMapOf<GraphKey, ViewModelStore>()

    fun store(key: GraphKey): ViewModelStore = stores.getOrPut(key) { ViewModelStore() }

    /** Clears every graph's store but [key]'s; the next [store] call for a cleared graph starts an empty one. */
    fun clearAllBut(key: GraphKey) {
        stores.keys.filter { it != key }.forEach { left -> stores.remove(left)?.clear() }
    }

    override fun onCleared() {
        stores.values.forEach { it.clear() }
        stores.clear()
    }
}

/**
 * Composes one graph's host with that graph's store as its [LocalViewModelStoreOwner], and clears the other graph's
 * store once this one is on screen. Effects run after the previous host's disposal, so that host is gone by then.
 * The graph's NavHostController must be created inside [content]: `NavHostController.setViewModelStore` refuses a new
 * store once the controller has a back stack, and a graph that was left comes back with a new store.
 */
@Composable
fun GraphScope(
    key: GraphKey,
    content: @Composable () -> Unit,
) {
    val stores = viewModel { GraphStores() }
    val owner =
        remember(stores, key) {
            object : ViewModelStoreOwner {
                override val viewModelStore: ViewModelStore = stores.store(key)
            }
        }
    DisposableEffect(stores, key) {
        stores.clearAllBut(key)
        onDispose { }
    }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner, content = content)
}
