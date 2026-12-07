package com.taldro.app.platform

import com.taldro.app.auth.ClearablePart
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/**
 * The files of the receipt cache: flat names in one private directory. Android: `<cacheDir>/receipts`. iOS:
 * `Library/Caches/receipts`. Tests: memory -- the cache is a convenience across a backgrounded screen, never a
 * record anybody relies on.
 */
interface ReceiptFiles {
    suspend fun list(): List<String>

    suspend fun read(name: String): ByteArray?

    suspend fun write(
        name: String,
        bytes: ByteArray,
    )

    suspend fun delete(name: String)

    class InMemory : ReceiptFiles {
        val files: MutableMap<String, ByteArray> = linkedMapOf()

        override suspend fun list(): List<String> = files.keys.toList()

        override suspend fun read(name: String): ByteArray? = files[name]

        override suspend fun write(
            name: String,
            bytes: ByteArray,
        ) {
            files[name] = bytes
        }

        override suspend fun delete(name: String) {
            files.remove(name)
        }
    }
}

expect fun receiptFiles(): ReceiptFiles

/** One cached review: the JSON the view model wrote and, with Keep, the document's bytes. */
class CachedReceipt(
    val review: String,
    val source: ByteArray?,
)

/**
 * The receipt review between a read and its save (#377, spec flow step 6): the review JSON and, with Keep, the
 * source document, under `receipts/<inventory>-<epoch ms>.{json,src}`. Restored on reopening the screen for that
 * inventory; deleted on save, on discard, on sign-out ([clear], wired into `SessionParts`) and when older than a
 * day ([expire], checked on app start and on every [restore]). The document can carry a card's last digits and a
 * delivery address, which is why sign-out is a deleter and nothing outlives a day.
 */
class ReceiptCache(
    private val files: ReceiptFiles,
    private val clock: AppClock,
    private val maxAge: Duration = 24.hours,
) : ClearablePart {
    /** Replaces whatever this inventory had cached. */
    suspend fun put(
        inventoryId: String,
        review: String,
        source: ByteArray?,
    ) {
        drop(inventoryId)
        val stem = "$inventoryId-${clock.now().toEpochMilliseconds()}"
        if (source != null) files.write("$stem$SRC", source)
        files.write("$stem$JSON", review.encodeToByteArray())
    }

    /** The newest live review for this inventory, or null. Anything past [maxAge] is deleted first. */
    suspend fun restore(inventoryId: String): CachedReceipt? {
        expire()
        val stem =
            stems()
                .filter { it.first == inventoryId }
                .maxByOrNull { it.second }
                ?.let { "${it.first}-${it.second}" } ?: return null
        val review = files.read("$stem$JSON")?.decodeToString() ?: return null
        return CachedReceipt(review, files.read("$stem$SRC"))
    }

    /** Saved or discarded: this inventory's files go. */
    suspend fun drop(inventoryId: String) {
        files.list().filter { stemOf(it)?.first == inventoryId }.forEach { files.delete(it) }
    }

    /** Older than [maxAge], or not one of ours: deleted. */
    suspend fun expire() {
        val cutoff = clock.now().toEpochMilliseconds() - maxAge.inWholeMilliseconds
        files.list().filter { name -> stemOf(name)?.let { it.second < cutoff } ?: true }.forEach { files.delete(it) }
    }

    /** Sign-out (spec 11.4's wipe): every receipt file, whatever inventory it was for. */
    override suspend fun clear() {
        files.list().forEach { files.delete(it) }
    }

    private suspend fun stems(): List<Pair<String, Long>> = files.list().mapNotNull(::stemOf).distinct()

    private companion object {
        const val JSON = ".json"
        const val SRC = ".src"

        /** `<inventory>-<epoch ms>.<ext>` -> (inventory, ms); an inventory id may hold dashes, the time cannot. */
        fun stemOf(name: String): Pair<String, Long>? {
            val stem = name.removeSuffix(JSON).removeSuffix(SRC).takeIf { it != name } ?: return null
            val at = stem.lastIndexOf('-').takeIf { it > 0 } ?: return null
            val ms = stem.substring(at + 1).toLongOrNull() ?: return null
            return stem.substring(0, at) to ms
        }
    }
}
