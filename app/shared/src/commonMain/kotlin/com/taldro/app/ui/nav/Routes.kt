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
    /** #378: how many **Add n to it** just added here from a new-item form; the screen offers **Undo**. */
    val added: Int = 0,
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
    /**
     * This entry was opened by **Create it from this photo** (#342), so the form seeds itself from
     * `FindHandoff` instead of opening the camera.
     *
     * A BOOLEAN and not the draft. A typed route's arguments are written into the back stack's saved state,
     * which Android may put on disk when the process is killed in the background -- a draft is prose and a
     * photograph is a megabyte, and neither belongs there (`FindPhotoNotKeptTest`). The form's own typed WORDS
     * do go into the entry's saved state, as one small string (`DraftFields`), so a process death keeps what the
     * person wrote; the hand-off and the photograph still do not. The hand-off itself is one
     * in-memory slot, read ONCE on first composition (`FindHandoff.take`), which is the treatment `AskRoute`
     * already gives `threadId`: a seed, not a binding, so a rotation does not put the model's words back over
     * the person's edits.
     */
    val fromFind: Boolean = false,
    /**
     * **Add details** on the quick create panel (review r1: the apps' Add item had no description and no visible
     * AI draft, where the web's is a whole form). The form opens on its FIELDS, with no camera first and no
     * photograph required; **Add a photo** is one of its controls, and from there the AI draft is the same one.
     */
    val manual: Boolean = false,
    /** What the quick panel's Name field held, so nothing typed is lost on the way. A seed, read once. */
    val name: String = "",
    /**
     * Where Home's quick panel said the item **Goes in**, handed to **Add details** as a place the form SHOWS,
     * with **Change** -- never as [parentId], which is "opened inside this place" and hides the row. A
     * suggestion the person never looked at must not become a fixed, invisible parent (app sweep 2, #1).
     * Null with [placePinned] false: nothing carried, the form asks for itself.
     */
    val placeId: String? = null,
    val placeName: String? = null,
    val placeReason: String? = null,
    /** The person picked [placeId] on the panel (the panel's own `placePinned`); a suggestion is not pinned. */
    val placePinned: Boolean = false,
)

/** What a [DraftRoute] carries of the place Home's panel showed: a seed for the form's place row. */
data class CarriedPlace(
    val id: String?,
    val name: String?,
    val reason: String?,
    val pinned: Boolean,
)

/** The carried place, or null when the panel showed nothing but an unpicked **Top level**. */
val DraftRoute.carriedPlace: CarriedPlace?
    get() = if (placeId != null || placePinned) CarriedPlace(placeId, placeName, placeReason, placePinned) else null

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

/**
 * Printers (#420), the web's `PrintersPage`: one push from the hub. An `object`, so it falls through
 * `scanContextOf`'s `else` to `ScanHost.Inert` like [HubRoute] and [TrashRoute].
 */
@Serializable
object PrintersRoute

/**
 * One conversation (spec "Ask taldro"). [threadId] is a SEED and not a binding: null opens a fresh
 * conversation, and once `AskViewModel` has read it the view model owns the thread -- learning a new id from
 * the first answer, and forgetting it on **New conversation** without navigating anywhere. Pushing a second
 * `AskRoute` for a new conversation would stack Ask on Ask and make Back walk out through conversations the
 * person thought they had left.
 *
 * Scan-inert, by falling through `scanContextOf`'s `else` like [HubRoute] and [TrashRoute] (2.3): there is
 * nothing on a chat screen for a scanned tag to mean.
 */
@Serializable
data class AskRoute(
    val threadId: String? = null,
)

/**
 * The conversations list. Its own destination rather than a panel beside the chat: the web puts the two side
 * by side because it has the width, and a phone does not. Reached from a word in the ask screen's header, and
 * a row opens [AskRoute] over it, so Back walks the trail the person actually made.
 */
@Serializable
object ThreadsRoute

/**
 * Read a receipt (#377). [itemId]: opened from an item (its line attaches to it, D5); [parentId]: where new items
 * go; [shared]: the source waits in `ReceiptInbox`, put there by the share target -- a flag and not the document,
 * for the reason [DraftRoute.fromFind] gives: a route's arguments may be written to disk with the back stack, and
 * a receipt is a card's last digits and somebody's address. Scan-inert through `scanContextOf`'s `else`.
 */
@Serializable
data class ReceiptRoute(
    val itemId: String? = null,
    val parentId: String? = null,
    val shared: Boolean = false,
    /** The share target found several writable inventories: ask which before anything else. */
    val pickInventory: Boolean = false,
)
