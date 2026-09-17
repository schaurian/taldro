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
import org.junit.Assert.assertNull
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
                composable<SettingsRoute> { }
                composable<MembersRoute> { }
                composable<HubRoute> { }
                composable<TrashRoute> { }
            }
        navigator = Navigator(nav)
        navigator.onSameItem = { flashed += it }
    }

    /**
     * The back stack as labels, root graph entry dropped. A `Browse` entry in one of 4.7's pick modes is
     * labelled `Pick(<level>)` rather than `Browse`, because the whole point of [popPickers] is which of those
     * two a given entry is.
     */
    private fun stack(): List<String> = nav.currentBackStack.value.mapNotNull(::label)

    /** One entry's label, split out of [stack] so neither half trips detekt's complexity threshold. */
    private fun label(entry: NavBackStackEntry): String? {
        val route = entry.destination.route ?: return null
        return when {
            route.contains("ScanRoute") -> "Scan"
            route.contains("SettingsRoute") -> anchored("Settings", entry.toRoute<SettingsRoute>().section)
            route.contains("MembersRoute") -> anchored("Members", entry.toRoute<MembersRoute>().section)
            route.contains("HubRoute") -> "Hub"
            route.contains("TrashRoute") -> "Trash"
            route.contains("ItemRoute") -> "Item(${entry.toRoute<ItemRoute>().id})"
            route.contains("BrowseRoute") -> browseLabel(entry)
            else -> null
        }
    }

    /** "Settings" or "Settings(account)": the anchor is visible, so a test can assert which door was taken. */
    private fun anchored(
        name: String,
        section: String?,
    ): String = if (section == null) name else "$name($section)"

    private fun browseLabel(entry: NavBackStackEntry): String =
        entry.toRoute<BrowseRoute>().let { route ->
            if (route.pickMoveOf == null && route.pickAttachTag == null && !route.pickLabels) {
                "Browse"
            } else {
                "Pick(${route.parentId ?: "root"})"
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

    /**
     * Redesign 4.1: a crumb on the resolve sheet. The sheet floats over whatever was on top, so the level goes
     * on top of Scan and nothing else — a level pushed onto the Item that happened to be underneath would
     * leave Back walking a stack the user never built.
     */
    @Test
    fun a_sheet_crumb_pops_to_scan_and_pushes_the_level() {
        navigator.pushItem(garage)
        navigator.pushItem(shelf)

        navigator.openPlaceFromScan(bin)

        assertEquals(listOf("Scan", "Browse"), stack())
        assertEquals(bin, nav.currentBackStackEntry!!.toRoute<BrowseRoute>().parentId)
    }

    /** "Top level" is a level like any other, and it is the one `BrowseRoute` opens with no parent. */
    @Test
    fun the_top_level_chip_opens_the_root_level() {
        navigator.pushItem(garage)

        navigator.openPlaceFromScan(null)

        assertEquals(listOf("Scan", "Browse"), stack())
        assertNull(nav.currentBackStackEntry!!.toRoute<BrowseRoute>().parentId)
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

    /**
     * The end of a pick, from a picker the user drilled into: Item › **Move…** › Enter Garage › Enter Shelf ›
     * **Move here**. `BrowseViewModel.enter()` pushes a deeper picker and leaves the one below it alive, so a
     * single pop landed back on a *picker* holding a `movedItem` read before the move — and a second **Move
     * here** there was a real second move, one level above where the item had just been put.
     */
    @Test
    fun the_end_of_a_pick_leaves_every_picker_level_it_pushed() {
        navigator.pushItem(drill)
        navigator.openBrowse(BrowseRoute(pickMoveOf = drill))
        navigator.openBrowse(BrowseRoute(parentId = garage, pickMoveOf = drill))
        navigator.openBrowse(BrowseRoute(parentId = shelf, pickMoveOf = drill))
        assertEquals(listOf("Scan", "Item($drill)", "Pick(root)", "Pick($garage)", "Pick($shelf)"), stack())

        navigator.popPickers()

        assertEquals(listOf("Scan", "Item($drill)"), stack())
    }

    /**
     * The label pick (spec "Printing") is a picker like the other two, so it is cleaned up like one. Mutation:
     * leave `Navigator.isPicker()` reading only `pickMoveOf` and `pickAttachTag`, and a label pick survives
     * `popPickers` — the sheet opens over a live picker the user then falls back into.
     */
    @Test
    fun the_end_of_a_label_pick_leaves_every_picker_level_it_pushed() {
        navigator.pushItem(drill)
        navigator.openBrowse(BrowseRoute(pickLabels = true))
        navigator.openBrowse(BrowseRoute(parentId = garage, pickLabels = true))
        assertEquals(listOf("Scan", "Item($drill)", "Pick(root)", "Pick($garage)"), stack())

        navigator.popPickers()

        assertEquals(listOf("Scan", "Item($drill)"), stack())
    }

    /** From the level the picker opened on, that is one entry — exactly what a single pop always did. */
    @Test
    fun a_pick_that_never_drilled_pops_the_one_entry() {
        navigator.pushItem(drill)
        navigator.openBrowse(BrowseRoute(pickAttachTag = "e2e-new-tag"))

        navigator.popPickers()

        assertEquals(listOf("Scan", "Item($drill)"), stack())
    }

    /**
     * Redesign spec 2.2, 2.5: the hub and trash are pushed `object` routes in a star around Scan — Settings ›
     * hub › trash is the deepest path, `back` walks it one entry at a time, and `popToScan` leaves it whole.
     */
    @Test
    fun the_hub_and_trash_are_pushed_over_scan_and_pop_one_at_a_time() {
        navigator.openSettings()
        navigator.openHub()
        navigator.openTrash()
        assertEquals(listOf("Scan", "Settings", "Hub", "Trash"), stack())

        navigator.back()
        assertEquals(listOf("Scan", "Settings", "Hub"), stack())

        navigator.openTrash()
        navigator.popToScan()
        assertEquals(listOf("Scan"), stack())
    }

    /**
     * Redesign step 4, the root crumb. Home IS the top level now that `scan.browse` has retired, so every
     * ordinary Browse entry on the stack is a `BrowseRoute(parentId = <box>)` pushed from Home or from Item.
     *
     * Type-safe Navigation matches a destination by ALL of its arguments, so `popBackStack(BrowseRoute(null))`
     * — what the root crumb used to ask for — matches nothing on that stack and silently does nothing. Both
     * halves are asserted here: that the old call is the no-op the review found, and that `popToScan`, which
     * the crumb now makes, lands where the crumb's label promises.
     */
    @Test
    fun the_root_crumb_leaves_browse_because_a_root_browse_entry_no_longer_exists() {
        navigator.openBrowse(BrowseRoute(parentId = garage))
        navigator.openBrowse(BrowseRoute(parentId = shelf))
        assertEquals(listOf("Scan", "Browse", "Browse"), stack())

        // The dead call: nothing on this stack is BrowseRoute(parentId = null).
        navigator.popBrowseTo(BrowseRoute())
        assertEquals(listOf("Scan", "Browse", "Browse"), stack())

        navigator.popToScan()
        assertEquals(listOf("Scan"), stack())
    }

    /** A picker that started at the top level DOES have a root entry, so its root crumb still pops to it. */
    @Test
    fun a_pickers_root_crumb_still_pops_to_its_own_root_level() {
        navigator.pushItem(garage)
        navigator.openBrowse(BrowseRoute(pickMoveOf = bin))
        navigator.openBrowse(BrowseRoute(parentId = shelf, pickMoveOf = bin))
        assertEquals(listOf("Scan", "Item($garage)", "Pick(root)", "Pick($shelf)"), stack())

        navigator.popBrowseTo(BrowseRoute(pickMoveOf = bin))

        assertEquals(listOf("Scan", "Item($garage)", "Pick(root)"), stack())
    }

    /** It stops at the pick: an ordinary `Browse` level underneath is somebody else's entry. */
    @Test
    fun popping_the_pickers_stops_at_an_ordinary_browse_level() {
        navigator.pushItem(garage)
        // "Browse & add inside": a level, not a pick.
        navigator.openBrowse(BrowseRoute(parentId = garage))
        navigator.pushItem(bin)
        navigator.openBrowse(BrowseRoute(pickMoveOf = bin))
        navigator.openBrowse(BrowseRoute(parentId = shelf, pickMoveOf = bin))

        navigator.popPickers()

        assertEquals(listOf("Scan", "Item($garage)", "Browse", "Item($bin)"), stack())
    }

    /** The level of the top entry, when the top entry is a Place. `stack()` labels every Place "Browse". */
    private fun topBrowse(): BrowseRoute? =
        nav.currentBackStackEntry
            ?.takeIf { it.destination.route?.contains("BrowseRoute") == true }
            ?.toRoute<BrowseRoute>()

    /**
     * A crumb on a Place whose ancestors are NOT underneath it. `popBrowseTo` was `popBackStack` alone, which
     * does nothing whatsoever when the route is absent — so every crumb was a dead tap, and the crumb trail is
     * the only Up this screen has now that `browse.up` is retired.
     *
     * The stack here is the one step 6's own parent chip builds: scan a tag, open the item, tap `item.locate`,
     * and exactly ONE Place sits on top of an Item. Nothing above it has ever been visited.
     */
    @Test
    fun a_crumb_on_a_place_reached_through_an_item_pushes_the_ancestor_level() {
        navigator.openItemFromScan(bin)
        navigator.openBrowse(BrowseRoute(parentId = shelf))
        assertEquals(listOf("Scan", "Item($bin)", "Browse"), stack())

        navigator.popBrowseTo(BrowseRoute(parentId = garage))

        assertEquals(listOf("Scan", "Item($bin)", "Browse", "Browse"), stack())
        assertEquals(BrowseRoute(parentId = garage), topBrowse())
    }

    /**
     * The push is scoped to routes that NAME somewhere. A bare `BrowseRoute()` is the top level, and since
     * step 4 that is Home — `BrowseViewModel.crumb` sends an ordinary root crumb to `PopToHome` and never
     * reaches this method. Pushing one on demand would rebuild the root Browse entry step 4 deleted, behind
     * Home, which is what `the_root_crumb_leaves_browse_because_a_root_browse_entry_no_longer_exists` forbids.
     */
    @Test
    fun the_root_route_is_never_pushed_even_though_deeper_levels_are() {
        navigator.openItemFromScan(bin)
        navigator.openBrowse(BrowseRoute(parentId = shelf))
        val before = stack()

        navigator.popBrowseTo(BrowseRoute())

        assertEquals(before, stack())
    }

    /** The pop half is unchanged: a level that IS behind us is returned to, not pushed a second time. */
    @Test
    fun a_crumb_still_pops_when_the_level_is_behind_us() {
        navigator.openBrowse(BrowseRoute())
        navigator.openBrowse(BrowseRoute(parentId = garage))
        navigator.openBrowse(BrowseRoute(parentId = shelf))
        assertEquals(listOf("Scan", "Browse", "Browse", "Browse"), stack())

        navigator.popBrowseTo(BrowseRoute(parentId = garage))

        assertEquals(listOf("Scan", "Browse", "Browse"), stack())
        assertEquals(BrowseRoute(parentId = garage), topBrowse())
    }

    /** A picker's crumb stays inside the pick: the route compares by every argument, pick mode included. */
    @Test
    fun a_crumb_in_a_pick_pushes_a_picker_and_not_a_plain_level() {
        navigator.openBrowse(BrowseRoute(parentId = shelf, pickMoveOf = drill))

        navigator.popBrowseTo(BrowseRoute(parentId = garage, pickMoveOf = drill))

        assertEquals(listOf("Scan", "Pick($shelf)", "Pick($garage)"), stack())
    }

    /**
     * The push loop the review caught: Settings links back to the hub and two of the hub's tiles link forward to
     * Settings, so pushing in both directions grew the stack one entry per tap and Back then walked all of it.
     *
     * MUTATION that fails this test: put `nav.navigate(HubRoute)` back as the whole body of `openHub`. The third
     * assertion sees ["Scan", "Hub", "Settings", "Hub"] — a second hub composed over the Settings that the first
     * one opened — instead of returning to the hub that was already there.
     */
    @Test
    fun the_hub_link_pops_back_to_the_hub_instead_of_pushing_a_second_one() {
        navigator.openHub()
        navigator.openSettings()
        assertEquals(listOf("Scan", "Hub", "Settings"), stack())

        navigator.openHub()

        assertEquals(listOf("Scan", "Hub"), stack())
    }

    /**
     * The unbounded half of the same defect. Five round trips is the review's number; the point is that the
     * count does not appear in the answer.
     *
     * MUTATION that fails this test: the same one. Without the pop the stack ends up eleven entries deep, with
     * five Settings and five extra Hubs on it, and the two `count` assertions both fail.
     */
    @Test
    fun five_round_trips_between_the_hub_and_settings_leave_one_of_each() {
        navigator.openHub()
        repeat(5) {
            navigator.openSettings()
            navigator.openHub()
        }

        assertEquals(listOf("Scan", "Hub"), stack())
        assertEquals("no duplicate Settings entries", 0, stack().count { it.startsWith("Settings") })
        assertEquals("and exactly one hub", 1, stack().count { it == "Hub" })
        // One Back leaves the graph's base, which is the whole point of a bounded stack.
        navigator.back()
        assertEquals(listOf("Scan"), stack())
    }

    /**
     * A Settings reached from somewhere other than the hub still PUSHES a hub, because there is none to go back
     * to — the pop is a return, not a redirect.
     */
    @Test
    fun a_settings_with_no_hub_beneath_it_still_pushes_one() {
        navigator.openSettings()
        navigator.openHub()
        assertEquals(listOf("Scan", "Settings", "Hub"), stack())
    }

    /**
     * The anchors that let two hub tiles lead to one screen honestly (3.5): "Your account" opens Settings at the
     * account block and "Inventory settings" at the top, and "Invite codes" opens Members at the codes.
     *
     * MUTATION that fails this test: drop the `section` argument from `openSettings`/`openMembers` (or pass null
     * from the hub's `onAccount`/`onInvites`). Every push is then an anchorless "Settings"/"Members" and the
     * tile that promised a block lands on the top of the screen above it.
     */
    @Test
    fun the_account_and_invite_tiles_carry_the_section_they_promised() {
        navigator.openHub()
        navigator.openSettings(Sections.ACCOUNT)
        assertEquals(listOf("Scan", "Hub", "Settings(account)"), stack())

        navigator.openHub()
        navigator.openMembers(Sections.INVITES)
        assertEquals(listOf("Scan", "Hub", "Members(invites)"), stack())

        // The plain doors stay plain: People and "Inventory settings" open at the top.
        navigator.openHub()
        navigator.openMembers()
        assertEquals(listOf("Scan", "Hub", "Members"), stack())
    }
}
