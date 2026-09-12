package com.taldro.app.index

import com.taldro.app.api.generated.models.ItemDto

/**
 * The `apply` / `remove` calls recorded while a rebuild is running. They are replayed onto the new
 * map before it is swapped in (5.5), so no write applied during a rebuild is lost.
 */
internal class IndexJournal {
    private val ops = mutableListOf<Op>()

    fun record(op: Op) {
        ops += op
    }

    fun drain(): List<Op> {
        val out = ops.toList()
        ops.clear()
        return out
    }

    sealed interface Op {
        data class Apply(
            val item: ItemDto,
        ) : Op

        data class Remove(
            val itemId: String,
        ) : Op
    }
}
