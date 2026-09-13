package com.taldro.app.job

import com.taldro.app.api.generated.models.CreateItem
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.images.thumbRef
import com.taldro.app.index.TagIndex
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.ItemRepository
import com.taldro.app.repo.toItem
import com.taldro.app.scan.BoxRef
import com.taldro.app.scan.Resolution
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowEffect
import com.taldro.app.tape.RowStatus

/**
 * Spec 5.7, the `StowController(box)` table. One instance per Stow session, one `onResolution` per accepted
 * scan, exactly one call sequence per invocation, never throws — an error inside a batch becomes a row.
 *
 * Beyond the eleven rows, three answers the table does not name and this controller fixes:
 *  - 409 `not_trashed` on the restore (someone restored it first): `GET` the live item and stow it like a
 *    `Here`, so the row ends `Done` with a single `Moved` effect and the batch is not interrupted.
 *  - the restore succeeded and the move failed: the row is `Failed` and **keeps** the `Restored` effect, so
 *    Undo reverses what really happened and the row is honest about the server state (5.6).
 *  - a 422 on either call is `retryable = false`: Retry would repeat the same body (as `CreateController`).
 *    Whether a failure is retryable is task 8's `isRetryable()`, shared by every controller in this package.
 */
class StowController(
    val box: BoxRef,
    private val items: ItemRepository,
    private val index: TagIndex,
    private val active: ActiveInventory,
) : JobController {
    override val ref: JobRef = JobRef.Stow(box)

    override suspend fun onResolution(r: Resolution): RowOutcome {
        // Row 11. Stow cannot be entered as a viewer, so reaching this is a bug signal (6.7), never a call.
        if (!active.canWrite()) return refused(RefusalReason.Viewer, r)
        return when (r) {
            is Resolution.Here -> stow(r.item)
            is Resolution.TrashedHere -> restoreThenStow(r.item)
            is Resolution.Elsewhere -> refused(RefusalReason.Foreign(listOf(r.match)), r)
            is Resolution.Several -> refused(RefusalReason.Foreign(r.matches), r)
            is Resolution.Unknown -> quickCreate(r.tag)
            // Row 10: the lookup itself failed, so nothing was attempted and Retry re-resolves the tag.
            is Resolution.Failed ->
                RowOutcome(
                    status = RowStatus.Failed(r.error, retryable = true),
                    effects = emptyList(),
                    label = r.guess?.name ?: r.tag,
                    itemId = r.guess?.itemId,
                    thumbUrl = r.guess?.thumbUrl,
                )
        }
    }

    /** Rows 1-5. */
    private suspend fun stow(item: ItemDto): RowOutcome {
        localRefusal(item)?.let { return refused(it, item) }
        return when (val res = items.move(item.id, box.id)) {
            is ApiResult.Ok ->
                RowOutcome(
                    status = RowStatus.Done,
                    effects = listOf(RowEffect.Moved(item.id, fromParentId = item.parentId, toParentId = box.id)),
                    label = res.value.name,
                    itemId = item.id,
                    thumbUrl = res.value.thumbRef()?.path,
                )
            is ApiResult.Err ->
                when (res.error) {
                    is TaldroError.Cycle -> refused(RefusalReason.Cycle, item) // row 5, the server's answer
                    else -> failed(res.error, item, emptyList())
                }
        }
    }

    /** Rows 1, 2 and 3: the guards that save the round trip, in the order of the table. */
    private fun localRefusal(item: ItemDto): RefusalReason? =
        when {
            item.id == box.id -> RefusalReason.Self
            item.parentId == box.id -> RefusalReason.AlreadyThere
            index.isDescendant(box.id, ofId = item.id) -> RefusalReason.Cycle
            else -> null
        }

    /** Row 6 and the two half-way answers. `Moved.fromParentId` is the parent the restore returned (11.1). */
    private suspend fun restoreThenStow(item: ItemDto): RowOutcome {
        val restored: ItemDto =
            when (val res = items.restore(item.id)) {
                is ApiResult.Ok -> res.value
                is ApiResult.Err ->
                    when (res.error) {
                        // `get` answers an `ItemDetail`; `toItem()` (task 6) copies it into the `ItemDto` `stow` takes.
                        is TaldroError.NotTrashed ->
                            return when (val live = items.get(item.id)) {
                                is ApiResult.Ok -> stow(live.value.toItem())
                                is ApiResult.Err -> failed(live.error, item, emptyList())
                            }
                        else -> return failed(res.error, item, emptyList())
                    }
            }
        val restoredEffect = RowEffect.Restored(item.id, parentAfterRestore = restored.parentId)
        localRefusal(restored)?.let { reason ->
            // The restore re-parented it into the box already (API section 9): nothing left to move.
            val status = if (reason == RefusalReason.AlreadyThere) RowStatus.Done else RowStatus.Refused(reason)
            return RowOutcome(status, listOf(restoredEffect), restored.name, item.id, restored.thumbRef()?.path)
        }
        return when (val res = items.move(item.id, box.id)) {
            is ApiResult.Ok ->
                RowOutcome(
                    status = RowStatus.Done,
                    effects = listOf(restoredEffect, RowEffect.Moved(item.id, restored.parentId, box.id)),
                    label = res.value.name,
                    itemId = item.id,
                    thumbUrl = res.value.thumbRef()?.path,
                )
            is ApiResult.Err ->
                when (res.error) {
                    is TaldroError.Cycle ->
                        RowOutcome(
                            status = RowStatus.Refused(RefusalReason.Cycle),
                            effects = listOf(restoredEffect),
                            label = restored.name,
                            itemId = item.id,
                            thumbUrl = null,
                        )
                    else -> failed(res.error, item, listOf(restoredEffect))
                }
        }
    }

    /** Rows 8 and 9. The label stays "Untitled": the row's rename field is what names it (4.3, 11.1). */
    private suspend fun quickCreate(tag: String): RowOutcome {
        val body = CreateItem(name = UNTITLED, parentId = box.id, tags = listOf(tag))
        return when (val res = items.create(body)) {
            is ApiResult.Ok ->
                RowOutcome(
                    status = RowStatus.Done,
                    effects = listOf(RowEffect.Created(res.value.id)),
                    label = res.value.name,
                    itemId = res.value.id,
                    thumbUrl = res.value.thumbRef()?.path,
                )
            is ApiResult.Err ->
                when (val e = res.error) {
                    is TaldroError.TagTaken -> {
                        val holder = index.byId(e.itemId) // Open on this row opens the holder, so itemId is set
                        RowOutcome(
                            status = RowStatus.Refused(RefusalReason.TagTaken(e.itemId)),
                            effects = emptyList(),
                            label = holder?.name ?: tag,
                            itemId = e.itemId,
                            thumbUrl = holder?.thumbUrl,
                        )
                    }
                    else -> RowOutcome(RowStatus.Failed(e, e.isRetryable()), emptyList(), tag, null, null)
                }
        }
    }

    private fun refused(
        reason: RefusalReason,
        r: Resolution,
    ): RowOutcome = RowOutcome(RowStatus.Refused(reason), emptyList(), labelOf(r), itemIdOf(r), null)

    private fun refused(
        reason: RefusalReason,
        item: ItemDto,
    ): RowOutcome = RowOutcome(RowStatus.Refused(reason), emptyList(), item.name, item.id, item.thumbRef()?.path)

    private fun failed(
        error: TaldroError,
        item: ItemDto,
        effects: List<RowEffect>,
    ): RowOutcome = RowOutcome(RowStatus.Failed(error, error.isRetryable()), effects, item.name, item.id, null)

    /** A refused or failed row keeps the index name or the raw tag as its label (5.6). */
    private fun labelOf(r: Resolution): String =
        when (r) {
            is Resolution.Here -> r.item.name
            is Resolution.TrashedHere -> r.item.name
            is Resolution.Elsewhere -> r.match.item.name
            is Resolution.Several ->
                r.matches
                    .first()
                    .item.name
            is Resolution.Unknown -> index.lookup(r.tag)?.name ?: r.tag
            is Resolution.Failed -> r.guess?.name ?: r.tag
        }

    /** A foreign match names no item of this inventory, so Open must not offer one. */
    private fun itemIdOf(r: Resolution): String? =
        when (r) {
            is Resolution.Here -> r.item.id
            is Resolution.TrashedHere -> r.item.id
            else -> null
        }

    companion object {
        const val UNTITLED = "Untitled"
    }
}
