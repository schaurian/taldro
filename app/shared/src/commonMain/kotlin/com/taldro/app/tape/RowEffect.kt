package com.taldro.app.tape

/** What a finished row changed on the server, in the order it was applied; undone in reverse (spec 5.6). */
sealed interface RowEffect {
    data class Moved(
        val itemId: String,
        val fromParentId: String?,
        val toParentId: String?,
    ) : RowEffect

    data class Created(
        val itemId: String,
    ) : RowEffect

    /** `parentAfterRestore` is the parent the restore response returned, never the pre-trash one (11.1). */
    data class Restored(
        val itemId: String,
        val parentAfterRestore: String?,
    ) : RowEffect

    data class Linked(
        val itemId: String,
        val tag: String,
    ) : RowEffect

    data class Quantity(
        val itemId: String,
        val from: Int,
        val to: Int,
    ) : RowEffect
}
