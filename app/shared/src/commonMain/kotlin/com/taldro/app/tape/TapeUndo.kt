package com.taldro.app.tape

import com.taldro.app.net.ApiResult
import com.taldro.app.net.ErrorParser
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.ItemRepository

/**
 * Runs the inverse of each effect in reverse order, resuming at `effects.size - undone - 1` so a **Retry
 * undo** never replays an inverse that succeeded, and answers per the undo-failure table of spec 5.6.
 * An error inside an undo never leaves the row.
 */
class TapeUndo(
    private val items: ItemRepository,
) {
    suspend fun undo(row: TapeRow): RowStatus {
        var undone = (row.status as? RowStatus.UndoFailed)?.undone ?: 0
        var index = row.effects.size - undone - 1
        while (index >= 0) {
            val answer = invert(row.effects[index])
            if (answer is ApiResult.Err) return outcomeFor(answer.error, undone)
            undone++
            index--
        }
        return RowStatus.Undone
    }

    private suspend fun invert(effect: RowEffect): ApiResult<*> =
        when (effect) {
            is RowEffect.Moved -> items.move(effect.itemId, effect.fromParentId)
            is RowEffect.Created -> items.trash(effect.itemId)
            is RowEffect.Restored -> items.trash(effect.itemId)
            is RowEffect.Linked -> items.removeTag(effect.itemId, effect.tag)
            is RowEffect.Quantity -> items.setQuantity(effect.itemId, effect.from)
        }

    private fun outcomeFor(
        error: TaldroError,
        undone: Int,
    ): RowStatus =
        when {
            // The item is gone, so every remaining inverse addresses nothing; 6.4 invalidation already ran.
            error is TaldroError.NotFound && error.resource != ErrorParser.RESOURCE_INVENTORY -> RowStatus.Undone
            // 408, 5xx, network and client timeouts keep **Retry undo**; everything else (422 on parent_id,
            // 409 cycle, 403 forbidden, 401 unauthorized, a gone inventory) is final.
            error is TaldroError.Timeout || error is TaldroError.Server || error is TaldroError.Network ->
                RowStatus.UndoFailed(error, retryable = true, undone = undone)
            else -> RowStatus.UndoFailed(error, retryable = false, undone = undone)
        }
}
