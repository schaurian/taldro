package com.taldro.app.job

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.canEdit
import com.taldro.app.images.thumbRef
import com.taldro.app.index.TagIndex
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.ItemRepository
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowEffect
import com.taldro.app.tape.RowStatus

/**
 * Rebuilds a controller from the `JobRef` a Tape row carries (5.6, 5.7), for Retry and for a row-carrying
 * `Scanned` event. Total over `JobRef` — `from` is called from inside `ScanPipeline`'s single drain, which
 * has no `try`/`catch` around it, so an arm that threw would end the drain and take every later scan, retry,
 * undo and rename with it. `open`, `protected` and the `open fun` are task 7's and stay:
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
            is JobRef.Create -> CreateController(ref.name, ref.parentId, items, index, active, number = ref.number)
            is JobRef.Quantity -> QuantityController(ref.itemId, ref.from, ref.to, items, index, active)
            is JobRef.Stow -> StowController(ref.box, items, index, active)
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
