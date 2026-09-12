package com.taldro.app.job

import com.taldro.app.auth.ActiveInventory
import com.taldro.app.index.TagIndex
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.ItemRepository
import com.taldro.app.scan.Resolution
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowEffect
import com.taldro.app.tape.RowStatus

/**
 * Spec 5.7. The stepper's 400 ms coalescing happens in the reducer; this controller sends the one PATCH.
 * `from` is what the sheet showed before the first step, so Undo restores it and a Retry rebuilt from
 * `JobRef.Quantity(itemId, from, to)` sends the same target again.
 */
class QuantityController(
    val itemId: String,
    val from: Int,
    val to: Int,
    private val items: ItemRepository,
    private val index: TagIndex,
    private val active: ActiveInventory,
) : JobController {
    override val ref: JobRef = JobRef.Quantity(itemId, from, to)

    override suspend fun onResolution(r: Resolution): RowOutcome {
        val scanned = (r as? Resolution.Here)?.item?.takeIf { it.id == itemId }
        val label = scanned?.name ?: index.labelFor(itemId, r.tag)
        if (r is Resolution.Failed) return failedOutcome(r.error, label, itemId, retryable = true)
        if (!active.canWrite()) return refusedOutcome(RefusalReason.Viewer, label, itemId)
        val target = to.coerceIn(MIN, MAX)
        // Nothing to write: the stepper landed back where it started, or the clamp swallowed the last step.
        if (target == from) return RowOutcome(RowStatus.Done, emptyList(), label, itemId, null)
        return when (val res = items.setQuantity(itemId, target)) {
            is ApiResult.Ok -> doneOutcome(res.value, listOf(RowEffect.Quantity(itemId, from, target)))
            is ApiResult.Err ->
                when (val e = res.error) {
                    is TaldroError.Validation -> failedOutcome(e, label, itemId, retryable = false)
                    is TaldroError.NotFound -> failedOutcome(e, label, itemId, retryable = false)
                    else -> failedOutcome(e, label, itemId)
                }
        }
    }

    companion object {
        /** API section 10. */
        const val MIN = 0

        const val MAX = 1_000_000
    }
}
