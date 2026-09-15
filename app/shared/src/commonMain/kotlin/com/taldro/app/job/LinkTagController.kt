package com.taldro.app.job

import com.taldro.app.auth.ActiveInventory
import com.taldro.app.index.TagIndex
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.ItemRepository
import com.taldro.app.scan.Resolution
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowEffect

/**
 * Spec 5.7 and the read-modify-write rule of 5.8: `ItemRepository.addTag` GETs the item and PATCHes the union,
 * so nothing but a freshly fetched list is ever sent. A holder in this inventory refuses locally; a holder in
 * another one does not, because tag uniqueness is per inventory.
 */
class LinkTagController(
    val itemId: String,
    private val items: ItemRepository,
    private val index: TagIndex,
    private val active: ActiveInventory,
) : JobController {
    override val ref: JobRef = JobRef.Link(itemId)

    override suspend fun onResolution(r: Resolution): RowOutcome {
        val label = index.labelFor(itemId, r.tag)
        if (r is Resolution.Failed) return failedOutcome(r.error, label, itemId, retryable = true)
        if (!active.canWrite()) return refusedOutcome(RefusalReason.Viewer, label, itemId)
        when (r) {
            is Resolution.Here ->
                return if (r.item.id == itemId) {
                    // A lookup finds an item by its NUMBER as well as by a tag (API section 9), so a scan of
                    // the printed number of the very item being edited lands here. It is not "already has
                    // that tag": the string is the item's number, the API refuses it as a tag with a 422, and
                    // the person holding the label needs to be told which of the two it is.
                    val reason =
                        if (r.item.number == r.tag) RefusalReason.AlreadyItsNumber else RefusalReason.AlreadyThere
                    refusedOutcome(reason, r.item.name, itemId)
                } else {
                    refusedOutcome(RefusalReason.TagTaken(r.item.id), r.item.name, r.item.id)
                }
            // A TRASHED holder is not a refusal any more (redesign 10.5). The API moves the `item_tags` row
            // to the live item inside `lock_inventory` (#106), so the PATCH goes out and the server's 200 or
            // 409 decides — the client refusing here was a local write decision this file's own convention
            // forbids ("the 409 is the authority"), and it made the owner's scenario impossible with ZERO
            // requests sent. A LIVE holder is still refused above, without a request, because the server
            // would only say the same thing.
            else -> Unit
        }
        return when (val res = items.addTag(itemId, r.tag)) {
            is ApiResult.Ok -> doneOutcome(res.value, listOf(RowEffect.Linked(itemId, r.tag)))
            is ApiResult.Err ->
                when (val e = res.error) {
                    is TaldroError.TagTaken ->
                        refusedOutcome(RefusalReason.TagTaken(e.itemId), index.labelFor(e.itemId, label), e.itemId)
                    is TaldroError.NumberRetired -> refusedOutcome(RefusalReason.NumberRetired(e.tag), label, itemId)
                    is TaldroError.Validation -> failedOutcome(e, label, itemId, retryable = false)
                    is TaldroError.NotFound -> failedOutcome(e, label, itemId, retryable = false)
                    else -> failedOutcome(e, label, itemId)
                }
        }
    }
}
