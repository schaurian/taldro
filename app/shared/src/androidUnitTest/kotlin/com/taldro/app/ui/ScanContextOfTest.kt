package com.taldro.app.ui

import android.content.Context
import androidx.lifecycle.ViewModelStore
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.composable
import androidx.navigation.createGraph
import androidx.test.core.app.ApplicationProvider
import com.taldro.app.fake.FakeClock
import com.taldro.app.platform.Feedback
import com.taldro.app.scan.ScanContext
import com.taldro.app.scan.ScanEffect
import com.taldro.app.scan.ScanHost
import com.taldro.app.scan.ScanInput
import com.taldro.app.scan.ScanMachine
import com.taldro.app.scan.ScanSource
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannedTag
import com.taldro.app.ui.nav.AskRoute
import com.taldro.app.ui.nav.BrowseRoute
import com.taldro.app.ui.nav.DraftRoute
import com.taldro.app.ui.nav.HubRoute
import com.taldro.app.ui.nav.InventoriesRoute
import com.taldro.app.ui.nav.ItemRoute
import com.taldro.app.ui.nav.MembersRoute
import com.taldro.app.ui.nav.PlanRoute
import com.taldro.app.ui.nav.ScanRoute
import com.taldro.app.ui.nav.SettingsRoute
import com.taldro.app.ui.nav.ThreadsRoute
import com.taldro.app.ui.nav.TrashRoute
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Redesign spec 2.3: `HubRoute` and `TrashRoute` map to `ScanHost.Inert` by falling through `scanContextOf`'s
 * `else`. That fall-through is silent — a route that was meant to be inert and is not would only show up as a
 * sheet opening over the hub — so this pins it end to end: the back stack's top entry, through the one
 * classification `ScanContextProvider` uses, into the machine, which drops the scan with the neutral haptic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScanContextOfTest {
    private lateinit var nav: NavHostController
    private val clock = FakeClock()
    private val machine = ScanMachine(clock)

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
                composable<InventoriesRoute> { }
                composable<SettingsRoute> { }
                composable<MembersRoute> { }
                composable<HubRoute> { }
                composable<TrashRoute> { }
                composable<DraftRoute> { }
                composable<AskRoute> { }
                composable<ThreadsRoute> { }
                composable<PlanRoute> { }
            }
    }

    private fun contextOnTop(): ScanContext = scanContextOf(nav.currentBackStackEntry)

    @Test
    fun the_hub_is_scan_inert() {
        nav.navigate(HubRoute)
        assertEquals(ScanContext(ScanHost.Inert, null, false, null, null), contextOnTop())
    }

    @Test
    fun trash_is_scan_inert() {
        nav.navigate(HubRoute)
        nav.navigate(TrashRoute)
        assertEquals(ScanContext(ScanHost.Inert, null, false, null, null), contextOnTop())
    }

    /** The base stays what it was: Home is where an NFC tap costs zero taps (2.1). */
    @Test
    fun scan_stays_the_scan_host_underneath() {
        nav.navigate(HubRoute)
        nav.popBackStack()
        assertEquals(ScanHost.Scan, contextOnTop().host)
    }

    @Test
    fun a_scan_on_the_hub_or_on_trash_is_dropped_with_neutral() {
        listOf(HubRoute, TrashRoute).forEach { route ->
            nav.navigate(route)
            val tag = ScannedTag("t-hub", ScanSource.NFC, clock.now())
            val t = machine.reduce(ScanState.Idle, ScanInput.Scanned(1, tag, contextOnTop(), null, null))
            assertEquals("$route keeps the state", ScanState.Idle, t.state)
            assertEquals("$route drops with NEUTRAL", listOf(ScanEffect.Haptic(Feedback.NEUTRAL)), t.effects)
            nav.popBackStack()
        }
    }

    /**
     * Both of slice 2's destinations are scan-inert, by FALLING THROUGH `scanContextOf`'s `else` -- which is
     * silent, which is why it is pinned here beside the hub's and the trash's. A tag waved at the phone while
     * a conversation is open is dropped with NEUTRAL: there is nothing on a chat screen for a tag to mean.
     * Mutation: give `AskRoute` a branch of its own returning `ScanHost.Browse` -> this fails.
     */
    @Test
    fun the_ask_screens_are_scan_inert() {
        nav.navigate(AskRoute())
        assertEquals(ScanHost.Inert, contextOnTop().host)
        nav.navigate(ThreadsRoute)
        assertEquals(ScanHost.Inert, contextOnTop().host)
    }

    /**
     * The draft destination falls through the same `else`. A camera screen that took scans would resolve a
     * tag against an item that does not exist yet -- the whole point of that screen is that nothing has been
     * created.
     * Mutation: give `DraftRoute` a `ScanHost.Scan` arm in `scanContextOf` -> both assertions fail.
     */
    @Test
    fun the_draft_destination_is_scan_inert() {
        nav.navigate(DraftRoute(parentId = null))
        assertEquals(ScanHost.Inert, contextOnTop().host)
        nav.navigate(DraftRoute(parentId = "itm_1"))
        assertEquals(ScanHost.Inert, contextOnTop().host)
    }

    /**
     * The plan screen falls through the same `else`: a tag waved at the phone while a key is being pasted is
     * dropped with NEUTRAL -- nothing on that screen is an item.
     * Mutation: give `PlanRoute` a `ScanHost.Scan` arm in `scanContextOf` -> this fails.
     */
    @Test
    fun the_plan_screen_is_scan_inert() {
        nav.navigate(PlanRoute)
        assertEquals(ScanHost.Inert, contextOnTop().host)
    }
}
