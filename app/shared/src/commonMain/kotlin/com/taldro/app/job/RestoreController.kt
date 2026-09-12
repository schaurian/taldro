package com.taldro.app.job

import com.taldro.app.auth.ActiveInventory
import com.taldro.app.index.TagIndex
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.ItemRepository
import com.taldro.app.repo.toItem
import com.taldro.app.scan.Resolution
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowEffect

/**
 * Spec 5.7. `POST …/items/{id}/restore`; the effect records the parent the server gave back, because restore
 * re-parents to the nearest live ancestor (API section 9). 409 `not_trashed` means someone restored it first:
 * `Done` with no effects and a silent refresh, per 6.7. That refresh is a `GET` of an item the server has just
 * called live, so it answers `ItemDetail`; `toItem()` copies it into the `ItemDto` the outcome is built from.
 */
class RestoreController(
    val itemId: String,
    private val items: ItemRepository,
    private val index: TagIndex,
    private val active: ActiveInventory,
) : JobController {
    override val ref: JobRef = JobRef.Restore(itemId)

    override suspend fun onResolution(r: Resolution): RowOutcome {
        val scanned = (r as? Resolution.TrashedHere)?.item?.takeIf { it.id == itemId }
        val label = scanned?.name ?: index.labelFor(itemId, r.tag)
        if (r is Resolution.Failed) return failedOutcome(r.error, label, itemId, retryable = true)
        if (!active.canWrite()) return refusedOutcome(RefusalReason.Viewer, label, itemId)
        return when (val res = items.restore(itemId)) {
            is ApiResult.Ok ->
                doneOutcome(res.value, listOf(RowEffect.Restored(itemId, res.value.parentId)))
            is ApiResult.Err ->
                when (val e = res.error) {
                    is TaldroError.NotTrashed -> {
                        when (val fresh = items.get(itemId)) {
                            is ApiResult.Ok -> doneOutcome(fresh.value.toItem(), emptyList())
                            is ApiResult.Err -> failedOutcome(fresh.error, label, itemId)
                        }
                    }
                    is TaldroError.NotFound -> failedOutcome(e, label, itemId, retryable = false)
                    else -> failedOutcome(e, label, itemId)
                }
        }
    }
}
