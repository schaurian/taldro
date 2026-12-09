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
     * #378: after **Add n to it** the form is gone (the caller popped it) and the existing item opens with the
     * added line. Not [sameItem]-guarded: the form was on top, so no item is.
     */
    fun pushItemAdded(
        id: String,
        added: Int,
    ) {
        nav.navigate(ItemRoute(id, added = added))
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
     * From a crumb or the parent chip on the resolve sheet (redesign 4.1). Pops to Scan first, for the same
     * reason [openItemFromScan] does: the sheet floats over whatever was on top, and a level pushed onto an
     * Item that happened to be underneath would leave Back walking through a stack the user never built.
     */
    fun openPlaceFromScan(parentId: String?) {
        nav.popBackStack(ScanRoute, inclusive = false)
        nav.navigate(BrowseRoute(parentId = parentId))
    }

    /**
     * A crumb on Browse: go to the level that shows it — popping to it when it is behind us, PUSHING it when it
     * is not. The route carries the pick mode as well as the level, because type-safe Navigation matches a route
     * by all of its arguments: a picker's levels are `BrowseRoute(parentId, pickMoveOf = …)` entries, which
     * `BrowseRoute(parentId)` alone never matches.
     *
     * The push half is not a nicety. This used to be `popBackStack` alone, which does nothing at all when the
     * route is absent, and a Place is very often reached without its ancestors underneath it: step 6's parent
     * chip (`item.locate`) pushes ONE Place from an Item, so scanning a tag and tapping through leaves
     * `[Scan, Item, Browse(P)]` — a stack where no crumb above P matches anything. Every crumb in the trail was
     * a dead tap, silently, and the trail is the only Up this screen has now that `browse.up` is retired.
     */
    fun popBrowseTo(route: BrowseRoute) {
        if (nav.currentBackStack.value.any { it.browseRoute() == route }) {
            nav.popBackStack(route, inclusive = false)
            return
        }
        // Push only a route that NAMES somewhere: a level, or a picker's own root. A bare `BrowseRoute()` is the
        // top level, and since step 4 that is Home, not a Browse entry anybody pushes — `BrowseViewModel.crumb`
        // sends an ordinary root crumb to `PopToHome` and never gets here. Creating one on demand would put a
        // second, emptier top level behind Home, which is the entry step 4 deleted.
        if (route.parentId == null && !route.isPick()) return
        nav.navigate(route)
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

    fun openDraft(parentId: String?) {
        nav.navigate(DraftRoute(parentId))
    }

    /** **Add details** (review r1): the whole form, on its fields, seeded with what the quick panel held. */
    fun openDraftForm(
        parentId: String?,
        name: String,
    ) {
        nav.navigate(DraftRoute(parentId, manual = true, name = name))
    }

    /**
     * **Create it from this photo** (#342). The draft and the photograph are already in `FindHandoff`; this
     * carries only the fact that there is something to read. No parent: a find is scoped to the inventory and
     * says nothing about where the thing should live, exactly as a draft never proposes a location.
     */
    fun openDraftFromFind() {
        nav.navigate(DraftRoute(parentId = null, fromFind = true))
    }

    /** #377: the receipt screen, from an item, a box, New item's capture stage or the share target. */
    fun openReceipt(route: ReceiptRoute) {
        nav.navigate(route)
    }

    /** #377: the receipt screen is done; it goes, and what it saved into opens in its place. */
    fun replaceReceiptWith(
        itemId: String?,
        parentId: String?,
    ) {
        nav.popBackStack()
        when {
            // Opened from the item: popping the receipt screen already shows it.
            itemId != null -> if (nav.currentBackStackEntry?.itemId() != itemId) nav.navigate(ItemRoute(itemId))
            parentId != null -> openBrowse(BrowseRoute(parentId = parentId))
            else -> popToScan()
        }
    }

    fun openInventories() {
        nav.navigate(InventoriesRoute)
    }

    /** [section] is one of [Sections], or null for the top of the screen. */
    fun openSettings(section: String? = null) {
        nav.navigate(SettingsRoute(section))
    }

    fun openMembers(section: String? = null) {
        nav.navigate(MembersRoute(section))
    }

    /**
     * The hub is a hub, and Settings links back to it while two of the hub's own tiles link forward to Settings.
     * Pushing in BOTH directions made a cycle the back stack has no bottom for: Hub › Settings › Hub › Settings …
     * grew one entry per tap and Back then walked every one of them back out, which is the defect this replaces.
     *
     * So the link back POPS. If a hub is already underneath, this returns to that entry — the one the user left,
     * with its scroll and its counts — instead of composing a second one; only a Settings that was reached some
     * other way, with no hub beneath it, pushes a new one. The forward direction still pushes, because the hub's
     * tiles genuinely go somewhere new, and one Settings on top of one Hub is a stack of three, not of thirty.
     */
    fun openHub() {
        if (nav.currentBackStack.value.any { it.destination.hasRoute(HubRoute::class) }) {
            nav.popBackStack(HubRoute, inclusive = false)
            return
        }
        nav.navigate(HubRoute)
    }

    private val _lookupRequested = MutableStateFlow(false)

    /**
     * True from the hub's **Look up** until Home has opened its look-up panel and called [lookupOpened]. A flow and
     * not an argument on [ScanRoute]: Home is the never-popped base, so it is popped TO, not navigated to again.
     */
    val lookupRequested: StateFlow<Boolean> = _lookupRequested.asStateFlow()

    /** The hub's **Look up** (review r1, #18): back to Home, which opens its look-up panel. */
    fun openLookup() {
        _lookupRequested.value = true
        popToScan()
    }

    fun lookupOpened() {
        _lookupRequested.value = false
    }

    fun openTrash() {
        nav.navigate(TrashRoute)
    }

    fun openPrinters() {
        nav.navigate(PrintersRoute)
    }

    /** From Home's place bar, or from a row of the conversations list. */
    fun openAsk(threadId: String? = null) {
        nav.navigate(AskRoute(threadId))
    }

    fun openThreads() {
        nav.navigate(ThreadsRoute)
    }

    /** From Settings' Plan group, and from **See your plan** in a banner that explains a plan refusal. */
    fun openPlan() {
        nav.navigate(PlanRoute)
    }

    /** The label sheet for one item, a box's contents, or a pick (spec "Printing"). */
    fun openLabels(ids: List<String>) {
        if (ids.isEmpty()) return
        nav.navigate(LabelsRoute(ids))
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

    /** The whole `BrowseRoute` of a Browse entry, else null — compared by value, pick mode included. */
    private fun NavBackStackEntry.browseRoute(): BrowseRoute? =
        if (destination.hasRoute(BrowseRoute::class)) toRoute<BrowseRoute>() else null

    /** A `Browse` entry in one of 4.7's two pick modes, as opposed to an ordinary level. */
    private fun NavBackStackEntry.isPicker(): Boolean = browseRoute()?.isPick() == true
}

/** One of 4.7's two pickers, or the label pick (spec "Printing"), as opposed to an ordinary level. */
private fun BrowseRoute.isPick(): Boolean = pickMoveOf != null || pickAttachTag != null || pickLabels

val LocalNavigator: ProvidableCompositionLocal<Navigator> =
    staticCompositionLocalOf { error("No Navigator in this composition") }

/**
 * **See your plan** (#186): how a banner that explains a plan refusal reaches the plan screen without knowing
 * the navigator. Provided by `TaldroApp` over the signed-in graph ONLY -- the nav host and the resolve sheet both
 * -- so a signed-out screen, where there is no plan to see, never offers the link. Null elsewhere.
 */
val LocalOpenPlan: ProvidableCompositionLocal<(() -> Unit)?> = staticCompositionLocalOf { null }
