package com.taldro.app.job

import com.taldro.app.api.generated.models.CreateItem
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.index.TagIndex
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.ItemRepository
import com.taldro.app.scan.Resolution
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowEffect

/**
 * Spec 5.7, the `Unknown` variant's *Create*: `POST …/items` with the name, the parent and the scanned tag.
 * A resolution that already names a holder in this inventory is refused without a call; the server's 409
 * `tag_taken` is the guard for the race, and a 422 is not retryable (the same body would be refused again).
 */
class CreateController(
    val name: String,
    val parentId: String?,
    private val items: ItemRepository,
    private val index: TagIndex,
    private val active: ActiveInventory,
) : JobController {
    override val ref: JobRef = JobRef.Create(name, parentId)

    override suspend fun onResolution(r: Resolution): RowOutcome {
        val label = name.ifBlank { r.tag }
        if (r is Resolution.Failed) return failedOutcome(r.error, label, null, retryable = true)
        if (!active.canWrite()) return refusedOutcome(RefusalReason.Viewer, label, null)
        val holder =
            when (r) {
                is Resolution.Here -> r.item
                is Resolution.TrashedHere -> r.item
                else -> null
            }
        if (holder != null) return refusedOutcome(RefusalReason.TagTaken(holder.id), holder.name, holder.id)
        val body = CreateItem(name = name, parentId = parentId, tags = listOf(r.tag))
        return when (val res = items.create(body)) {
            is ApiResult.Ok -> doneOutcome(res.value, listOf(RowEffect.Created(res.value.id)))
            is ApiResult.Err ->
                when (val e = res.error) {
                    is TaldroError.TagTaken ->
                        refusedOutcome(RefusalReason.TagTaken(e.itemId), index.labelFor(e.itemId, label), e.itemId)
                    is TaldroError.Validation -> failedOutcome(e, label, null, retryable = false)
                    else -> failedOutcome(e, label, null)
                }
        }
    }
}
