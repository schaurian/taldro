package com.taldro.app.ui.nav

import kotlinx.serialization.Serializable

@Serializable
object SignInRoute

/** The start of Main; never popped (spec section 4). */
@Serializable
object ScanRoute

@Serializable
data class ItemRoute(
    val id: String,
)

@Serializable
data class PhotoRoute(
    val itemId: String,
    val capture: Boolean,
)

/**
 * The new-item-from-photo destination. [parentId] is the level the person started from -- null for Home's
 * top level, a box's id from a Place -- exactly as **New item** decides it today; the draft itself never
 * proposes a location, and the prompt on the server forbids it.
 */
@Serializable
data class DraftRoute(
    val parentId: String? = null,
)

@Serializable
data class BrowseRoute(
    val parentId: String? = null,
    /** MoveTarget mode: the item being moved. */
    val pickMoveOf: String? = null,
    /** AttachTarget mode: the tag being linked. */
    val pickAttachTag: String? = null,
    /**
     * Labels mode (spec "Printing"): tapping a row adds it to the sheet instead of opening it. A flag and not
     * an id, because this pick carries nothing in — it collects.
     */
    val pickLabels: Boolean = false,
)

/**
 * The label sheet for [ids], in the order they were picked. A `List<String>` argument: Navigation's typed
 * routes have a `NavType` for one, and the alternative — a comma-joined string — would have to be split by
 * every reader and would break on the day an id can hold a comma.
 */
@Serializable
data class LabelsRoute(
    val ids: List<String>,
)

@Serializable
object InventoriesRoute

/**
 * Settings (redesign spec 3.7). [section] is an ANCHOR, not a mode: the screen is the same whatever it holds,
 * and it only decides where the scroll opens. The hub has two tiles that lead here — "Inventory settings" and
 * "Your account" — and a tile that promises one block and lands on the top of another is the tile lying about
 * where it goes. Null means the top, which is what every other caller wants.
 */
@Serializable
data class SettingsRoute(
    val section: String? = null,
)

/** Members (3.7), with the same anchor: the hub's owner-only "Invite codes" tile opens it at the codes. */
@Serializable
data class MembersRoute(
    val section: String? = null,
)

/**
 * The anchors [SettingsRoute.section] and [MembersRoute.section] accept. Strings and not an enum because a
 * typed route's arguments go through `NavType`, and `BrowseRoute`'s nullable `String`s are the shape this
 * graph already proves; the constants are here so no caller spells one by hand.
 */
object Sections {
    /** Settings, at "Your account". */
    const val ACCOUNT = "account"

    /** Members, at the owner-only invite-codes block. */
    const val INVITES = "invites"
}

/** The inventory hub (redesign spec 3.5): administration, one push from Home. Scan-inert. */
@Serializable
object HubRoute

/**
 * Trash (redesign spec 3.6), its own destination rather than a `BrowseRoute(trash = …)` argument: typed routes
 * match on every argument, so a crumb or a pop that forgot to thread one would fail silently — the defect
 * `popPickers` fixed. Scan-inert.
 */
@Serializable
object TrashRoute
