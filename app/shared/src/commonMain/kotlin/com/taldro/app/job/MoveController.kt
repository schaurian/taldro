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
 * Spec 5.7. One-shot: *Put in box…*, *Item › Move…* and *Take out of box* (`targetParentId == null`, which
 * `JobRef.Move` reports as `JobKind.CheckOut`). Guards `Self` and `Cycle` from the index, then one PATCH
 * carrying `parent_id` only — the explicit-null body of 6.1 when the target is the root.
 */
class MoveController(
    val itemId: String,
    val targetParentId: String?,
    private val items: ItemRepository,
    private val index: TagIndex,
    private val active: ActiveInventory,
) : JobController {
    override val ref: JobRef = JobRef.Move(itemId, targetParentId)

    @Suppress("CyclomaticComplexMethod")
    override suspend fun onResolution(r: Resolution): RowOutcome {
        val scanned = (r as? Resolution.Here)?.item?.takeIf { it.id == itemId }
        val label = scanned?.name ?: index.labelFor(itemId, r.tag)
        if (r is Resolution.Failed) return failedOutcome(r.error, label, itemId, retryable = true)
        if (!active.canWrite()) return refusedOutcome(RefusalReason.Viewer, label, itemId)
        if (targetParentId == itemId) return refusedOutcome(RefusalReason.Self, label, itemId)
        if (targetParentId != null && index.isDescendant(targetParentId, ofId = itemId)) {
            return refusedOutcome(RefusalReason.Cycle, label, itemId)
        }
        val entry = index.byId(itemId)
        val previous = scanned?.parentId ?: entry?.parentId
        if ((scanned != null || entry != null) && previous == targetParentId) {
            return refusedOutcome(RefusalReason.AlreadyThere, label, itemId)
        }
        return when (val res = items.move(itemId, targetParentId)) {
            is ApiResult.Ok -> doneOutcome(res.value, listOf(RowEffect.Moved(itemId, previous, targetParentId)))
            is ApiResult.Err ->
                when (val e = res.error) {
                    is TaldroError.Cycle -> refusedOutcome(RefusalReason.Cycle, label, itemId)
                    is TaldroError.Validation -> failedOutcome(e, label, itemId, retryable = false)
                    is TaldroError.NotFound -> failedOutcome(e, label, itemId, retryable = false)
                    else -> failedOutcome(e, label, itemId)
                }
        }
    }
}
