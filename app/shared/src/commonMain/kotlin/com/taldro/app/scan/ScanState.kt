package com.taldro.app.scan

import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.index.IndexEntry
import com.taldro.app.net.TaldroError
import com.taldro.app.tape.RowId
import com.taldro.app.tape.SessionId

/** The Stow box as a projection, never an `ItemDto` (spec 5.2). `path` is its ancestors, root first. */
data class BoxRef(
    val id: String,
    val name: String,
    val path: List<PathEntry>,
)

/** The largest quantity the API accepts (API section 10). */
const val MAX_QUANTITY: Int = 1_000_000

/** Spec 5.2. [name] is the string the debug-only `scan.state` node renders verbatim. */
sealed interface ScanState {
    val name: String

    data object Idle : ScanState {
        override val name: String get() = "Idle"
    }

    /** `skeleton` turns true 150 ms in, which is when the sheet's skeleton may be composed (5.9). */
    data class Resolving(
        val seq: Long,
        val tag: ScannedTag,
        val skeleton: Boolean = false,
    ) : ScanState {
        override val name: String get() = "Resolving"
    }

    /** `silent` is a re-scan of the item on top of `Item`: the header flashed and no sheet opens (5.9). */
    data class Provisional(
        val seq: Long,
        val tag: ScannedTag,
        val guess: IndexEntry,
        val silent: Boolean,
    ) : ScanState {
        override val name: String get() = "Provisional"
    }

    /**
     * `pendingQuantity` is the coalesced stepper value not yet sent (5.7); null when nothing is pending. `path` is
     * the ancestors, root first — each with its id, so a crumb can open its level — that the last `ItemRefreshed`
     * carried; null until the single-item GET of `FetchPath` has answered (4.4).
     */
    data class Resolved(
        val tag: ScannedTag,
        val resolution: Resolution,
        val pendingQuantity: Int? = null,
        val path: List<PathEntry>? = null,
        /**
         * The single-item GET behind the sheet came back an error. The chain is then not "still loading" —
         * nothing else is going to answer it — so the place block must stop drawing a skeleton and say what it
         * knows, which is nothing (4.3). Without this the failed GET was dropped in silence and the grey bars
         * stayed for the sheet's whole life.
         */
        val pathUnavailable: Boolean = false,
    ) : ScanState {
        override val name: String get() = "Resolved." + resolution.variantName
    }

    data class Failed(
        val tag: ScannedTag,
        val error: TaldroError,
        val guess: IndexEntry?,
    ) : ScanState {
        override val name: String get() = "Failed"
    }

    data class Stowing(
        val box: BoxRef,
        val session: SessionId,
        val activeRow: RowId?,
    ) : ScanState {
        override val name: String get() = "Stowing"
    }

    data class Linking(
        val itemId: String,
        val activeRow: RowId?,
    ) : ScanState {
        override val name: String get() = "Linking"
    }

    /**
     * Remembers the state it interrupted, so the surface the scan arrived over survives it (5.2): `Stowing`
     * and `Linking` here, and a `Resolved` sheet once task 8 keeps that up too.
     */
    data class Queued(
        val tag: ScannedTag,
        val resume: ScanState,
    ) : ScanState {
        override val name: String get() = "Queued"
    }
}
