package com.taldro.app.ui.nav

import android.content.Context
import androidx.lifecycle.ViewModelStore
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.composable
import androidx.navigation.createGraph
import androidx.navigation.toRoute
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NavigatorTest {
    private lateinit var nav: NavHostController
    private lateinit var navigator: Navigator
    private val flashed = mutableListOf<String>()

    private val garage = "0191e6c0-0000-7000-8000-000000000a01"
    private val shelf = "0191e6c0-0000-7000-8000-000000000a02"
    private val bin = "0191e6c0-0000-7000-8000-000000000a03"
    private val drill = "0191e6c0-0000-7000-8000-000000000a04"

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        nav = NavHostController(context)
        nav.navigatorProvider.addNavigator(ComposeNavigator())
        nav.setViewModelStore(ViewModelStore())
        nav.graph =
            nav.createGraph(startDestination = ScanRoute) {
                composable<ScanRoute> { }
                composable<ItemRoute> { }
                composable<BrowseRoute> { }
            }
        navigator = Navigator(nav)
        navigator.onSameItem = { flashed += it }
    }

    /** The back stack as labels, root graph entry dropped. */
    private fun stack(): List<String> =
        nav.currentBackStack.value.mapNotNull { entry: NavBackStackEntry ->
            when {
                entry.destination.route?.contains("ScanRoute") == true -> "Scan"
                entry.destination.route?.contains("ItemRoute") == true -> "Item(${entry.toRoute<ItemRoute>().id})"
                entry.destination.route?.contains("BrowseRoute") == true -> "Browse"
                else -> null
            }
        }

    @Test
    fun a_crumb_then_a_child_never_grows_the_stack() {
        navigator.pushItem(garage)
        navigator.pushItem(shelf)
        navigator.pushItem(bin)
        assertEquals(listOf("Scan", "Item($garage)", "Item($shelf)", "Item($bin)"), stack())

        navigator.openAncestor(garage)
        assertEquals(listOf("Scan", "Item($garage)"), stack())

        navigator.pushItem(shelf)
        navigator.openAncestor(garage)
        navigator.pushItem(shelf)
        assertEquals(listOf("Scan", "Item($garage)", "Item($shelf)"), stack())
    }

    @Test
    fun an_ancestor_that_is_not_on_the_stack_replaces_the_item_run() {
        navigator.openItemFromScan(drill)
        assertEquals(listOf("Scan", "Item($drill)"), stack())

        navigator.openAncestor(garage)

        assertEquals(listOf("Scan", "Item($garage)"), stack())
    }

    @Test
    fun open_item_from_scan_pops_to_scan_first() {
        navigator.pushItem(garage)
        navigator.pushItem(shelf)

        navigator.openItemFromScan(drill)

        assertEquals(listOf("Scan", "Item($drill)"), stack())
    }

    @Test
    fun an_ancestor_above_browse_keeps_browse_below_it() {
        navigator.pushItem(garage)
        navigator.openBrowse(BrowseRoute(parentId = garage))
        navigator.pushItem(shelf)
        navigator.pushItem(bin)
        assertEquals(listOf("Scan", "Item($garage)", "Browse", "Item($shelf)", "Item($bin)"), stack())

        navigator.openAncestor(drill)

        assertEquals(listOf("Scan", "Item($garage)", "Browse", "Item($drill)"), stack())
    }

    @Test
    fun the_same_item_flashes_instead_of_navigating() {
        navigator.pushItem(garage)

        navigator.pushItem(garage)
        navigator.openItemFromScan(garage)
        navigator.openAncestor(garage)

        assertEquals(listOf("Scan", "Item($garage)"), stack())
        assertEquals(listOf(garage, garage, garage), flashed)
        assertEquals(garage, navigator.itemOnTop.value)
    }
}
