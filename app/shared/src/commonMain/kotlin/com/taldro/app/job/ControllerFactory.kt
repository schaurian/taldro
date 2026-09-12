package com.taldro.app.job

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.canEdit
import com.taldro.app.images.thumbRef
import com.taldro.app.index.TagIndex
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.ItemRepository
import com.taldro.app.scan.Resolution
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowEffect
import com.taldro.app.tape.RowStatus

/**
 * Rebuilds a controller from the `JobRef` a Tape row carries (5.6, 5.7), for Retry and for a row-carrying
 * `Scanned` event. Total over `JobRef`; task 9 replaces the `Stow` arm's [UnbuiltController] with the real
 * `StowController`. `open`, `protected` and the `open fun` are task 7's and stay:
 * `ScanPipelineTest.TestControllers` subclasses this and reads `items`.
 */
open class ControllerFactory(
    protected val items: ItemRepository,
    protected val index: TagIndex,
    protected val active: ActiveInventory,
) {
    open fun from(ref: JobRef): JobController =
        when (ref) {
            is JobRef.Move -> MoveController(ref.itemId, ref.targetParentId, items, index, active)
            is JobRef.Restore -> RestoreController(ref.itemId, items, index, active)
            is JobRef.Link -> LinkTagController(ref.itemId, items, index, active)
            is JobRef.Create -> CreateController(ref.name, ref.parentId, items, index, active)
            is JobRef.Quantity -> QuantityController(ref.itemId, ref.from, ref.to, items, index, active)
            is JobRef.Stow -> UnbuiltController(ref)
        }
}

/**
 * The `JobRef.Stow` arm until task 9 lands `StowController`, and the reason this factory never throws.
 *
 * `from` is called from inside `ScanPipeline`'s single drain coroutine, which has no `try`/`catch` around it and
 * no `CoroutineExceptionHandler` above it: an arm that threw would end the drain — silently dropping every later
 * scan, retry, undo and rename for the life of the process — and reach the platform's uncaught handler, which on
 * Android is a crash. `ScanState.Stowing` *is* reachable before task 9, because the sheet ships `resolve.stowInto`
 * and task 7's reducer answers it. So the row lands `Failed` and not retryable, the drain survives, and the user
 * sees why; there is nothing to retry until the controller exists.
 */
internal class UnbuiltController(
    override val ref: JobRef,
) : JobController {
    override suspend fun onResolution(r: Resolution): RowOutcome {
        val item = (r as? Resolution.Here)?.item
        return failedOutcome(
            TaldroError.Network(IllegalStateException("Putting things in a box is not available yet")),
            item?.name ?: r.tag,
            item?.id,
            retryable = false,
        )
    }
}

/** Transport failures, 408 and 5xx (503 `unavailable` included) are worth a **Retry**; a refused body is not (6.7). */
internal fun TaldroError.isRetryable(): Boolean =
    this is TaldroError.Network ||
        this is TaldroError.Timeout ||
        this is TaldroError.Server ||
        this === TaldroError.Overflow

/** The label a refused or failed row keeps: the index name of the item the job addresses, else the raw tag. */
internal fun TagIndex.labelFor(
    itemId: String?,
    tag: String,
): String = itemId?.let { byId(it)?.name } ?: tag

/** Mutating controls are hidden for viewers (6.7); a controller that is reached anyway refuses locally. */
internal fun ActiveInventory.canWrite(): Boolean = current.value.canEdit

internal fun doneOutcome(
    item: ItemDto,
    effects: List<RowEffect>,
): RowOutcome = RowOutcome(RowStatus.Done, effects, item.name, item.id, item.thumbRef()?.path)

internal fun refusedOutcome(
    reason: RefusalReason,
    label: String,
    itemId: String?,
): RowOutcome = RowOutcome(RowStatus.Refused(reason), emptyList(), label, itemId, null)

internal fun failedOutcome(
    error: TaldroError,
    label: String,
    itemId: String?,
    retryable: Boolean = error.isRetryable(),
): RowOutcome = RowOutcome(RowStatus.Failed(error, retryable), emptyList(), label, itemId, null)
