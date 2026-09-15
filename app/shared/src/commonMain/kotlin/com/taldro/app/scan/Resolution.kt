package com.taldro.app.scan

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.LookupMatch
import com.taldro.app.index.IndexEntry
import com.taldro.app.net.TaldroError

/**
 * What a scan turned out to be (spec 5.3). `scan.state` renders the class name; `resolve.variant` says it in
 * English (redesign 4.1).
 */
sealed interface Resolution {
    val tag: String

    /** One live match in the active inventory. [elsewhere] lists matches in other inventories. */
    data class Here(
        override val tag: String,
        val item: ItemDto,
        val inventory: InventorySummary,
        val elsewhere: List<LookupMatch>,
    ) : Resolution

    /** The active inventory's match is trashed (`deleted_at != null`). */
    data class TrashedHere(
        override val tag: String,
        val item: ItemDto,
        val inventory: InventorySummary,
    ) : Resolution

    /** No match in the active inventory, exactly one elsewhere. */
    data class Elsewhere(
        override val tag: String,
        val match: LookupMatch,
    ) : Resolution

    /** No match in the active inventory, more than one elsewhere. */
    data class Several(
        override val tag: String,
        val matches: List<LookupMatch>,
    ) : Resolution

    /**
     * No match anywhere the user is a member.
     *
     * [retired] is the one kind of miss that is a FACT about this inventory rather than an absence: the string
     * was an item's number, that item was purged, and the number stays taken (API section 9, a scoped lookup
     * answering 404 with `details.reason = "retired"`). The reader who cannot find the box is not in the wrong
     * inventory — the box is gone, and no new item may take the number back.
     *
     * `ScanResolver` sets it only when the inventory does NOT reuse numbers. Where `reuse_numbers` is on, a
     * retired string may be claimed again, which is an ordinary [Unknown] and offers the create that would
     * succeed. That keeps [offersCreate] a pure function of the resolution rather than of a setting.
     */
    data class Unknown(
        override val tag: String,
        val retired: Boolean = false,
    ) : Resolution

    /** The lookup itself failed; [guess] is the index entry when there was one. */
    data class Failed(
        override val tag: String,
        val error: TaldroError,
        val guess: IndexEntry?,
    ) : Resolution
}

val Resolution.variantName: String get() = this::class.simpleName!!

/**
 * Whether this tag is free for a new item to take (redesign 10.5). `Unknown` has never been used; a
 * `TrashedHere` holder yields it, because the API moves the `item_tags` row to the new item inside
 * `lock_inventory` (#106) and the trashed one stays in the trash, restorable and tagless.
 *
 * A LIVE holder is still `tag_taken`, and the app does not decide that either: it sends the request and reads
 * the server's answer, as `ItemViewModel` has always put it — "the 409 is the authority".
 */
val Resolution.offersCreate: Boolean
    get() =
        when (this) {
            // A RETIRED number is the exception: creating on it is a 409 `number_retired` every time, so the
            // sheet offers a form that fills itself in and is then refused. Nothing to offer, and the sheet
            // says why instead.
            is Resolution.Unknown -> !retired
            is Resolution.TrashedHere -> true
            else -> false
        }
