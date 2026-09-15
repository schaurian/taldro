package com.taldro.app.tape

import com.taldro.app.job.JobKind
import com.taldro.app.scan.BoxRef

/**
 * Enough to rebuild the controller for Retry: each variant carries exactly its controller's constructor
 * arguments (spec 5.7), so `ControllerFactory.from(ref)` is total. Never an `ItemDto`.
 */
sealed interface JobRef {
    val kind: JobKind

    data class Stow(
        val box: BoxRef,
    ) : JobRef {
        override val kind: JobKind get() = JobKind.Stow
    }

    data class Move(
        val itemId: String,
        val targetParentId: String?,
    ) : JobRef {
        override val kind: JobKind get() = if (targetParentId == null) JobKind.CheckOut else JobKind.Move
    }

    data class Restore(
        val itemId: String,
    ) : JobRef {
        override val kind: JobKind get() = JobKind.Restore
    }

    data class Link(
        val itemId: String,
    ) : JobRef {
        override val kind: JobKind get() = JobKind.Link
    }

    data class Create(
        val name: String,
        val parentId: String?,
        /** The number the sheet's optional field carried, or null for "let the inventory decide" (API 9). */
        val number: String? = null,
    ) : JobRef {
        override val kind: JobKind get() = JobKind.Create
    }

    /** `from` is the quantity Undo restores (spec 5.7). */
    data class Quantity(
        val itemId: String,
        val from: Int,
        val to: Int,
    ) : JobRef {
        override val kind: JobKind get() = JobKind.Quantity
    }
}
