package com.taldro.app.auth

import com.taldro.app.cache.ListKeys
import com.taldro.app.scan.ScannedTag
import kotlin.time.Duration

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

/**
 * The list cache (6.2, 6.3). `clear()` drops every entry, as sign-out and 6.8 need; a selection passes
 * `except = ListKeys.INVENTORIES`, because that entry is per account, not per inventory. `put` is what
 * `Session.refreshInventories` replaces the `inventories` entry with. Task 3 shipped this as
 * `fun interface ListCachePart { fun clear() }`; the second method makes it a plain `interface`, top level in
 * `auth/SessionParts.kt` — the name and the `SessionParts` field type do not change.
 */
interface ListCachePart {
    fun clear(except: String? = null)

    fun <T> put(
        key: String,
        value: T,
        ttl: Duration = ListKeys.ttlOf(key),
    )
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
@Suppress("LongParameterList") // One field per part the wipe of spec 11.4 touches; eight exceed the threshold of 7.
class SessionParts(
    val pipeline: PipelinePart? = null,
    val tape: ClearablePart? = null,
    val itemCache: ClearablePart? = null,
    val listCache: ListCachePart? = null,
    val index: IndexPart? = null,
    val images: ImageCachePart? = null,
    val scanner: ScannerPart? = null,
    /** #377: the receipt review cache (`ReceiptCache`), deleted on every sign-out. */
    val receiptCache: ClearablePart? = null,
    /** The AI permission's cached answer (`AiConsent`): the account's, so it goes with the session. */
    val aiConsent: ClearablePart? = null,
)
