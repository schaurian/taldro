package com.taldro.app.job

import com.taldro.app.auth.ActiveInventory
import com.taldro.app.index.TagIndex
import com.taldro.app.repo.ItemRepository
import com.taldro.app.tape.JobRef

/**
 * Rebuilds a controller from a row's [JobRef], for Retry and for a row-carrying event (spec 5.6). Total
 * over `JobRef` once tasks 8 and 9 have replaced their arms; `open` so `commonTest` can substitute a
 * factory before they have.
 */
open class ControllerFactory(
    protected val items: ItemRepository,
    protected val index: TagIndex,
    protected val active: ActiveInventory,
) {
    open fun from(ref: JobRef): JobController =
        when (ref) {
            is JobRef.Stow -> unbuilt(ref) // task 9: StowController(ref.box, items, index, active)
            is JobRef.Move -> unbuilt(ref) // task 8: MoveController(ref.itemId, ref.targetParentId, …)
            is JobRef.Restore -> unbuilt(ref) // task 8: RestoreController(ref.itemId, …)
            is JobRef.Link -> unbuilt(ref) // task 8: LinkTagController(ref.itemId, …)
            is JobRef.Create -> unbuilt(ref) // task 8: CreateController(ref.name, ref.parentId, …)
            is JobRef.Quantity -> unbuilt(ref) // task 8: QuantityController(ref.itemId, ref.from, ref.to, …)
        }

    private fun unbuilt(ref: JobRef): Nothing =
        error("no JobController for ${ref.kind}: tasks 8 and 9 replace this arm")
}
