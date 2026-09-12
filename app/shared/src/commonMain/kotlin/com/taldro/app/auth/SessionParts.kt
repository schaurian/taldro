package com.taldro.app.auth

import com.taldro.app.scan.ScannedTag

/** The scan pipeline (task 7). */
interface PipelinePart {
    suspend fun reset()

    fun submit(tag: ScannedTag)
}

/** Anything Session empties: the Tape (task 7) and the ItemCache (task 6). */
fun interface ClearablePart {
    suspend fun clear()
}

/** The tag index (task 6): cleared on every switch, then rebuilt off the session mutex. */
interface IndexPart : ClearablePart {
    suspend fun rebuild()
}

/** The list cache (task 4, which adds `put` and makes `ListCache` implement it); its clear() is not suspending. */
fun interface ListCachePart {
    fun clear()
}

/** Coil's memory and disk caches (task 6). */
fun interface ImageCachePart {
    fun clearAll()
}

/** The tag scanner (task 5). */
fun interface ScannerPart {
    suspend fun disarm()
}

/**
 * Everything [Session] resets or clears, in the fixed order of spec 11.4. Each field is null until the task that
 * builds it (spec section 13) and in tests that do not need it; the constructor never changes.
 */
@Suppress("LongParameterList") // One field per part the wipe of spec 11.4 touches; seven reach the threshold of 7.
class SessionParts(
    val pipeline: PipelinePart? = null,
    val tape: ClearablePart? = null,
    val itemCache: ClearablePart? = null,
    val listCache: ListCachePart? = null,
    val index: IndexPart? = null,
    val images: ImageCachePart? = null,
    val scanner: ScannerPart? = null,
)
