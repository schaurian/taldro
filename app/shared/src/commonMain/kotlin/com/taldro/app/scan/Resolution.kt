package com.taldro.app.scan

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.LookupMatch
import com.taldro.app.index.IndexEntry
import com.taldro.app.net.TaldroError

/** What a scan turned out to be (spec 5.3). The class name is what the `resolve.variant` node renders. */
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

    /** No match anywhere the user is a member. */
    data class Unknown(
        override val tag: String,
    ) : Resolution

    /** The lookup itself failed; [guess] is the index entry when there was one. */
    data class Failed(
        override val tag: String,
        val error: TaldroError,
        val guess: IndexEntry?,
    ) : Resolution
}

val Resolution.variantName: String get() = this::class.simpleName!!
