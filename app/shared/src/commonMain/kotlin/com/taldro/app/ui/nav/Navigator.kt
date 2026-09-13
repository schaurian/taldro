package com.taldro.app.ui.nav

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.toRoute
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Every navigation in the app goes through here (spec section 4). `launchSingleTop` is never used; Scan is never
 * popped. Created per NavHostController by `AppGraph.navigatorFactory`.
 */
class Navigator(
    private val nav: NavHostController,
) {
    private val _itemOnTop = MutableStateFlow<String?>(null)

    /** `ItemRoute.id` of the current entry, else null. */
    val itemOnTop: StateFlow<String?> = _itemOnTop.asStateFlow()

    /** Called instead of navigating when the target is already on top; TaldroApp wires ItemViewModel.flash(). */
    var onSameItem: (String) -> Unit = {}

    init {
        // `onEntryChanged` is the host's `LaunchedEffect`, which lands a frame late and never runs at all in a
        // test that composes no host. `openAncestor` and `openItemFromScan` read `itemOnTop` in the same call
        // that pushed the entry, so the value has to move synchronously with the back stack: the listener does
        // that, and the host's call then writes the value the listener already wrote.
        nav.addOnDestinationChangedListener { _, _, _ ->
            _itemOnTop.value = nav.currentBackStackEntry?.itemId()
        }
    }

    /** The host calls this on every back-stack change, so `itemOnTop` needs no coroutine of its own. */
    fun onEntryChanged(entry: NavBackStackEntry?) {
        _itemOnTop.value = entry?.itemId()
    }

    /** From the sheet or a Tape row: pops to Scan first, so sheet-opened items never stack. */
    fun openItemFromScan(id: String) {
        if (sameItem(id)) return
        nav.popBackStack(ScanRoute, inclusive = false)
        nav.navigate(ItemRoute(id))
    }

    /** From a child row on Item or a row on Browse: Back returns to the screen it came from. */
    fun pushItem(id: String) {
        if (sameItem(id)) return
        nav.navigate(ItemRoute(id))
    }

    /**
     * From a crumb on Item: never pushes onto an Item. Pops to the existing entry when the ancestor is on the stack;
     * otherwise pops every Item entry above the nearest non-Item entry and pushes the ancestor in their place.
     */
    fun openAncestor(id: String) {
        if (sameItem(id)) return
        if (nav.currentBackStack.value.any { it.itemId() == id }) {
            nav.popBackStack(ItemRoute(id), inclusive = false)
            return
        }
        while (nav.currentBackStackEntry?.itemId() != null) {
            nav.popBackStack()
        }
        nav.navigate(ItemRoute(id))
    }

    fun openBrowse(route: BrowseRoute) {
        nav.navigate(route)
    }

    /**
     * A crumb on Browse: pops to the level that shows it. The route carries the pick mode as well as the level,
     * because type-safe Navigation matches a route by all of its arguments: a picker's levels are
     * `BrowseRoute(parentId, pickMoveOf = …)` entries, which `BrowseRoute(parentId)` alone never matches.
     */
    fun popBrowseTo(route: BrowseRoute) {
        nav.popBackStack(route, inclusive = false)
    }

    /**
     * The end of a pick (4.7): every picker level the pick pushed leaves together.
     *
     * `BrowseViewModel.enter()` pushes a *deeper picker* — `BrowseRoute(parentId, pickMoveOf = …)` — and leaves
     * the one below it alive, so a single `popBackStack()` after **Move here** landed the user back on a picker
     * one level up, still in pick mode, holding a `movedItem` read before the move. `MoveController`'s "already
     * there" guard compares that stale parent, so a second tap performed a real second move, one level above
     * where the user had just put the item. Pops one entry unconditionally — from a picker opened at the root
     * that is the whole stack, exactly as before — and then keeps popping for as long as the top is still a
     * picker of that same pick.
     */
    fun popPickers() {
        do {
            if (!nav.popBackStack()) return
        } while (nav.currentBackStackEntry?.isPicker() == true)
    }

    fun openPhoto(
        itemId: String,
        capture: Boolean,
    ) {
        nav.navigate(PhotoRoute(itemId = itemId, capture = capture))
    }

    fun openInventories() {
        nav.navigate(InventoriesRoute)
    }

    fun openSettings() {
        nav.navigate(SettingsRoute)
    }

    fun openMembers() {
        nav.navigate(MembersRoute)
    }

    fun openHub() {
        nav.navigate(HubRoute)
    }

    fun openTrash() {
        nav.navigate(TrashRoute)
    }

    fun popToScan() {
        nav.popBackStack(ScanRoute, inclusive = false)
    }

    fun back(): Boolean = nav.popBackStack()

    private fun sameItem(id: String): Boolean {
        val same = id == _itemOnTop.value
        if (same) onSameItem(id)
        return same
    }

    private fun NavBackStackEntry.itemId(): String? =
        if (destination.hasRoute(ItemRoute::class)) toRoute<ItemRoute>().id else null

    /** A `Browse` entry in one of 4.7's two pick modes, as opposed to an ordinary level. */
    private fun NavBackStackEntry.isPicker(): Boolean =
        destination.hasRoute(BrowseRoute::class) &&
            toRoute<BrowseRoute>().let { it.pickMoveOf != null || it.pickAttachTag != null }
}

val LocalNavigator: ProvidableCompositionLocal<Navigator> =
    staticCompositionLocalOf { error("No Navigator in this composition") }
