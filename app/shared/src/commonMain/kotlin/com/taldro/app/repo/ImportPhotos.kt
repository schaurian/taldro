package com.taldro.app.repo

import com.taldro.app.api.generated.models.PurchaseWrite
import com.taldro.app.api.generated.models.ReceiptSource
import com.taldro.app.api.generated.models.WarrantySource
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.ArchiveEntry
import com.taldro.app.platform.ArchiveReader
import com.taldro.app.platform.ArchiveUnreadable
import com.taldro.app.platform.ImportResume
import com.taldro.app.platform.MANIFEST_ENTRY
import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** The API's `import::MAX_MANIFEST_BYTES`: the most `inventory.json` it reads, inflated. */
const val MAX_MANIFEST_BYTES: Int = 33_554_432

/** The API's `import::MAX_IMPORT_BYTES` (12 MiB, question 2): checked before the request spends the cooldown. */
const val MAX_IMPORT_BYTES: Int = 12_582_912

/** The API's default `TALDRO_MAX_IMAGE_BYTES`; a larger photograph is counted, never sent (decided question 12). */
const val MAX_PHOTO_BYTES: Int = 10 * 1024 * 1024

private const val ATTEMPTS = 3
private const val RETRY_BASE_MS = 1_000L
private const val FORMAT = "taldro-export"

/** The newest export format this app reads (#377: 2, with purchases and receipts). */
const val EXPORT_VERSION: Int = 2

private val lenient = Json { ignoreUnknownKeys = true }

// ------------------------------------------------------------------ the manifest, as far as the app reads it

@Serializable
data class ManifestItem(
    val id: String,
    @SerialName("deleted_at") val deletedAt: String? = null,
    val image: String? = null,
    /** Export version 2 (#377, Decided question 15): the item's purchase, its receipt an archive entry. */
    val purchase: ManifestPurchase? = null,
)

/** `ExportPurchase`: the `Purchase` fields without the URL; [receipt] is `receipts/<id>.<ext>` or null. */
@Serializable
data class ManifestPurchase(
    @SerialName("price_minor") val priceMinor: Long? = null,
    val currency: String? = null,
    @SerialName("purchased_on") val purchasedOn: String? = null,
    val shop: String? = null,
    @SerialName("warranty_until") val warrantyUntil: String? = null,
    @SerialName("warranty_source") val warrantySource: String? = null,
    val receipt: String? = null,
) {
    /** The whole purchase as a write: what the import restored, plus the receipt it could not carry. */
    fun write(receiptId: String): PurchaseWrite =
        PurchaseWrite(
            priceMinor = priceMinor,
            currency = currency,
            purchasedOn = purchasedOn?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            shop = shop,
            warrantyUntil = warrantyUntil?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            warrantySource = WarrantySource.entries.firstOrNull { it.value == warrantySource },
            receiptId = receiptId,
        )
}

@Serializable
data class ManifestInventory(
    val id: String,
    val name: String,
)

@Serializable
data class ExportManifest(
    val format: String,
    val version: Int,
    @SerialName("exported_at") val exportedAt: String,
    val inventory: ManifestInventory,
    val items: List<ManifestItem>,
)

/** Why a file is refused before any request (decided question 12). The words are `ImportCopy.refusal`'s. */
enum class ExportProblem { NOT_A_ZIP, NOT_AN_EXPORT, TOO_NEW, TOO_LARGE }

sealed interface ExportRead {
    /** [bytes] is `inventory.json` exactly as the file holds it: sent byte for byte, never re-serialised. */
    class Ok(
        val manifest: ExportManifest,
        val bytes: ByteArray,
    ) : ExportRead

    data class Refused(
        val problem: ExportProblem,
    ) : ExportRead
}

/** The archive's first entry, read as its manifest. The reader is left at the first photograph. */
suspend fun readExport(reader: ArchiveReader): ExportRead {
    val first =
        try {
            reader.next(MAX_MANIFEST_BYTES)
        } catch (ignored: ArchiveUnreadable) {
            // A file that is not a zip at all, and one that stops being one: the same sentence either way.
            null
        } ?: return ExportRead.Refused(ExportProblem.NOT_A_ZIP)
    if (first.name != MANIFEST_ENTRY) return ExportRead.Refused(ExportProblem.NOT_AN_EXPORT)
    val bytes = first.bytes ?: return ExportRead.Refused(ExportProblem.TOO_LARGE)
    val manifest =
        runCatching { lenient.decodeFromString(ExportManifest.serializer(), bytes.decodeToString()) }.getOrNull()
            ?: return ExportRead.Refused(ExportProblem.NOT_AN_EXPORT)
    return when {
        manifest.format != FORMAT || manifest.version < 1 -> ExportRead.Refused(ExportProblem.NOT_AN_EXPORT)
        // Version 2 (#377) adds purchases and `receipts/` entries; everything version 1 said still holds.
        manifest.version > EXPORT_VERSION -> ExportRead.Refused(ExportProblem.TOO_NEW)
        else -> ExportRead.Ok(manifest, bytes)
    }
}

// ------------------------------------------------------------------ the plan and the tally

enum class PhotoReason { TRASHED, TOO_LARGE, UNSUPPORTED, UNREADABLE, GONE }

data class PhotoTally(
    /** Photographs the manifest names for items that arrived live: the ones a run may bring. */
    val expected: Long,
    /** Of those, the ones on the server now -- sent by a run or found there already. */
    val arrived: Long,
    /** Every photograph that did not arrive, by reason; TRASHED is not part of [expected]. */
    val missed: Map<PhotoReason, Long>,
    /** #377: receipt documents that could not be stored or attached to every item naming them. */
    val receiptsMissed: Long = 0,
) {
    fun missed(reason: PhotoReason): Long = missed[reason] ?: 0L

    companion object {
        val NONE: PhotoTally = PhotoTally(0, 0, PhotoReason.entries.associateWith { 0L })
    }
}

data class PhotoJob(
    val archiveId: String,
    val itemId: String,
    val entry: String,
)

/** #377: one item whose restored purchase points at an archive receipt. */
data class ReceiptJob(
    val itemId: String,
    val purchase: ManifestPurchase,
)

data class PhotoPlan(
    val jobs: List<PhotoJob>,
    /** Photographs of items that arrived in the trash: `PATCH` refuses a trashed item (decided question 8). */
    val trashed: Int,
    /** Live photographed items the id map does not name. A correct server never leaves one. */
    val unmapped: Int,
    /**
     * #377: archive receipt entry -> the live items whose purchase names it. One upload per ENTRY, however many
     * items share it, then each item's purchase is written again with the new id (Decided question 15).
     */
    val receipts: Map<String, List<ReceiptJob>> = emptyMap(),
) {
    val isEmpty: Boolean get() = jobs.isEmpty() && trashed == 0 && unmapped == 0

    internal val byEntry: Map<String, List<PhotoJob>> = jobs.groupBy { it.entry }
}

fun planPhotos(
    items: List<ManifestItem>,
    ids: Map<String, String>,
): PhotoPlan {
    val photographed = items.filter { it.image != null }
    val live = photographed.filter { it.deletedAt == null }
    val jobs =
        live.mapNotNull { item ->
            val entry = item.image ?: return@mapNotNull null
            val itemId = ids[item.id] ?: return@mapNotNull null
            PhotoJob(item.id, itemId, entry)
        }
    val receipts =
        items
            .filter { it.deletedAt == null }
            .mapNotNull { item ->
                val purchase = item.purchase ?: return@mapNotNull null
                val entry = purchase.receipt ?: return@mapNotNull null
                val itemId = ids[item.id] ?: return@mapNotNull null
                entry to ReceiptJob(itemId, purchase)
            }.groupBy({ it.first }, { it.second })
    return PhotoPlan(
        jobs,
        trashed = photographed.size - live.size,
        unmapped = live.size - jobs.size,
        receipts = receipts,
    )
}

/** An archive receipt as the source `POST receipts` takes, by the entry's extension. */
@OptIn(ExperimentalEncodingApi::class)
fun receiptSourceOf(
    entry: String,
    bytes: ByteArray,
): ReceiptSource =
    when {
        entry.endsWith(".pdf") -> ReceiptSource(kind = ReceiptSource.Kind.PDF, base64 = Base64.Default.encode(bytes))
        entry.endsWith(".txt") -> ReceiptSource(kind = ReceiptSource.Kind.TEXT, text = bytes.decodeToString())
        else ->
            ReceiptSource(
                kind = ReceiptSource.Kind.IMAGE,
                base64 = Base64.Default.encode(bytes),
                mime = mimeOf(entry),
            )
    }

/** Advisory: the API sniffs the bytes and stores what they are. */
fun mimeOf(entry: String): String =
    when {
        entry.endsWith(".png") -> "image/png"
        entry.endsWith(".webp") -> "image/webp"
        else -> "image/jpeg"
    }

// ------------------------------------------------------------------ the loop

enum class StopReason { NO_ACCESS, INVENTORY_GONE }

sealed interface LoopEnd {
    val tally: PhotoTally

    data class Finished(
        override val tally: PhotoTally,
    ) : LoopEnd

    data class Paused(
        override val tally: PhotoTally,
        val done: Int,
        val total: Int,
    ) : LoopEnd

    data class Stopped(
        val reason: StopReason,
        override val tally: PhotoTally,
    ) : LoopEnd
}

/** The loop's three requests. [ImportRepository] is the real one. */
interface PhotoIo {
    /** Every LIVE item of the inventory, and whether it has a photograph. */
    suspend fun imageState(inventoryId: String): ApiResult<Map<String, Boolean>>

    suspend fun upload(
        inventoryId: String,
        itemId: String,
        bytes: ByteArray,
        mime: String,
    ): ApiResult<Unit>

    suspend fun wait(millis: Long)

    /** #377: `POST receipts` with an archive entry; the new receipt's id. No AI. */
    suspend fun storeReceipt(
        inventoryId: String,
        source: ReceiptSource,
    ): ApiResult<String>

    /** #377: the item's whole purchase again, now with its receipt. */
    suspend fun attachReceipt(
        inventoryId: String,
        itemId: String,
        purchase: PurchaseWrite,
    ): ApiResult<Unit>
}

private sealed interface Verdict {
    data object Retry : Verdict

    data object Pause : Verdict

    data class Miss(
        val reason: PhotoReason,
    ) : Verdict

    data class Stop(
        val reason: StopReason,
    ) : Verdict
}

private sealed interface Outcome<out T> {
    data class Ok<T>(
        val value: T,
    ) : Outcome<T>

    data class Failed(
        val verdict: Verdict,
    ) : Outcome<Nothing>
}

/** Decided question 11's table. The web's `verdict` in `photoLoop.ts` says the same thing. */
private fun verdictOf(error: TaldroError): Verdict =
    when (error) {
        is TaldroError.PayloadTooLarge -> Verdict.Miss(PhotoReason.TOO_LARGE)
        is TaldroError.UnsupportedMedia -> Verdict.Miss(PhotoReason.UNSUPPORTED)
        is TaldroError.Validation -> Verdict.Miss(PhotoReason.UNREADABLE)
        is TaldroError.BadRequest -> Verdict.Miss(PhotoReason.GONE)
        is TaldroError.NotFound ->
            if (error.resource == "item") Verdict.Miss(PhotoReason.GONE) else Verdict.Stop(StopReason.INVENTORY_GONE)
        is TaldroError.Forbidden -> Verdict.Stop(StopReason.NO_ACCESS)
        // A plan's 403 is its own variant (#186), and still a 403: the web's `case 'forbidden'` covers both.
        is TaldroError.PlanRefused -> Verdict.Stop(StopReason.NO_ACCESS)
        is TaldroError.Unauthorized -> Verdict.Pause
        else -> Verdict.Retry
    }

/**
 * The photographs of one import, one `PATCH` each, in the order the file holds them, through one open
 * archive (decided questions 7, 10 and 11).
 *
 * The server is the only memory a run trusts: every [run] starts by reading which items already have a
 * photograph, so an upload that landed but whose answer was lost is never sent twice. The archive stays
 * open across a pause -- `carried` is the photograph the pause interrupted -- so Continue resumes where
 * the run stopped and asks the person for nothing.
 */
class PhotoLoop(
    private val inventoryId: String,
    private val plan: PhotoPlan,
    private val archive: ArchiveReader,
    private val io: PhotoIo,
) {
    private val total = plan.jobs.size
    private var done = 0
    private var arrived = 0L
    private val missed =
        mutableMapOf(
            PhotoReason.TRASHED to plan.trashed.toLong(),
            PhotoReason.GONE to plan.unmapped.toLong(),
        )
    private val handled = mutableSetOf<String>()
    private val receiptsHandled = mutableSetOf<String>()
    private var receiptsMissed = 0L
    private var carried: ArchiveEntry? = null
    private var exhausted = false

    fun tally(): PhotoTally =
        PhotoTally(
            total.toLong() + plan.unmapped,
            arrived,
            PhotoReason.entries.associateWith { missed[it] ?: 0L },
            receiptsMissed,
        )

    private fun receiptsLeft(): Boolean = receiptsHandled.size < plan.receipts.size

    suspend fun run(onProgress: (done: Int, total: Int) -> Unit): LoopEnd {
        val state =
            when (val listed = attempt { io.imageState(inventoryId) }) {
                is Outcome.Ok -> listed.value
                is Outcome.Failed -> {
                    val verdict = listed.verdict
                    return if (verdict is Verdict.Stop) LoopEnd.Stopped(verdict.reason, tally()) else paused()
                }
            }
        onProgress(done, total)
        walk(state, onProgress)?.let { return it }
        countWhatTheFileNeverCarried(onProgress)
        return LoopEnd.Finished(tally())
    }

    /** The archive, entry by entry, until every job is settled -- or an end the whole run answers with. */
    private suspend fun walk(
        state: Map<String, Boolean>,
        onProgress: (done: Int, total: Int) -> Unit,
    ): LoopEnd? {
        while (!exhausted && (handled.size < total || receiptsLeft())) {
            val entry = carried ?: nextEntry()
            if (entry == null) {
                exhausted = true
                return null
            }
            carried = null
            for (job in plan.byEntry[entry.name].orEmpty()) {
                if (job.archiveId in handled) continue
                handle(job, entry, state)?.let { return it }
                settle(job, onProgress)
            }
            if (entry.name in plan.receipts &&
                entry.name !in receiptsHandled
            ) {
                sendReceipt(entry, state)?.let { return it }
            }
        }
        return null
    }

    /**
     * #377: one archive receipt, uploaded ONCE, then attached to every live item naming it. A failure is counted
     * (`receipt.importMissed`), never paused on: the items and their purchases are already there without it.
     */
    private suspend fun sendReceipt(
        entry: ArchiveEntry,
        state: Map<String, Boolean>,
    ): LoopEnd? {
        receiptsHandled += entry.name
        val jobs = plan.receipts[entry.name].orEmpty().filter { it.itemId in state }
        if (jobs.isEmpty()) return null
        val bytes = entry.bytes
        if (bytes == null) {
            receiptsMissed += 1
            return null
        }
        val id =
            when (val made = attempt { io.storeReceipt(inventoryId, receiptSourceOf(entry.name, bytes)) }) {
                is Outcome.Ok -> made.value
                is Outcome.Failed -> {
                    (made.verdict as? Verdict.Stop)?.let { return LoopEnd.Stopped(it.reason, tally()) }
                    receiptsMissed += 1
                    return null
                }
            }
        var all = true
        for (job in jobs) {
            val done = attempt { io.attachReceipt(inventoryId, job.itemId, job.purchase.write(id)) }
            if (done is Outcome.Failed) {
                (done.verdict as? Verdict.Stop)?.let { return LoopEnd.Stopped(it.reason, tally()) }
                all = false
            }
        }
        if (!all) receiptsMissed += 1
        return null
    }

    /** Whatever the file never carried: a manifest naming a photograph the archive does not hold. */
    private fun countWhatTheFileNeverCarried(onProgress: (done: Int, total: Int) -> Unit) {
        receiptsMissed += plan.receipts.keys.count { it !in receiptsHandled }
        receiptsHandled += plan.receipts.keys
        for (job in plan.jobs) {
            if (job.archiveId in handled) continue
            bump(PhotoReason.UNREADABLE)
            settle(job, onProgress)
        }
    }

    private fun settle(
        job: PhotoJob,
        onProgress: (done: Int, total: Int) -> Unit,
    ) {
        handled += job.archiveId
        done += 1
        onProgress(done, total)
    }

    /** Null when the job is settled either way; an end when the run pauses or stops on it. */
    private suspend fun handle(
        job: PhotoJob,
        entry: ArchiveEntry,
        state: Map<String, Boolean>,
    ): LoopEnd? {
        when (state[job.itemId]) {
            true -> arrived += 1
            // Not among the live items: deleted or thrown away since the import made it.
            null -> bump(PhotoReason.GONE)
            false -> return send(job, entry)
        }
        return null
    }

    /** One photograph's `PATCH`, and what its answer means for the rest of the run. */
    private suspend fun send(
        job: PhotoJob,
        entry: ArchiveEntry,
    ): LoopEnd? {
        val bytes = entry.bytes
        if (bytes == null) {
            bump(PhotoReason.TOO_LARGE)
            return null
        }
        when (val sent = attempt { io.upload(inventoryId, job.itemId, bytes, mimeOf(job.entry)) }) {
            is Outcome.Ok -> arrived += 1
            is Outcome.Failed ->
                when (val verdict = sent.verdict) {
                    Verdict.Pause, Verdict.Retry -> {
                        carried = entry
                        return paused()
                    }
                    is Verdict.Stop -> return LoopEnd.Stopped(verdict.reason, tally())
                    is Verdict.Miss -> bump(verdict.reason)
                }
        }
        return null
    }

    private suspend fun nextEntry(): ArchiveEntry? =
        try {
            archive.next(MAX_PHOTO_BYTES)
        } catch (ignored: ArchiveUnreadable) {
            // A file that stops being a zip part of the way: what was not reached is counted unreadable.
            null
        }

    private fun paused(): LoopEnd = LoopEnd.Paused(tally(), done, total)

    private fun bump(reason: PhotoReason) {
        missed[reason] = (missed[reason] ?: 0L) + 1
    }

    private suspend fun <T> attempt(call: suspend () -> ApiResult<T>): Outcome<T> {
        var n = 1
        while (true) {
            when (val result = call()) {
                is ApiResult.Ok -> return Outcome.Ok(result.value)
                is ApiResult.Err -> {
                    val verdict = verdictOf(result.error)
                    if (verdict != Verdict.Retry) return Outcome.Failed(verdict)
                    if (n >= ATTEMPTS) return Outcome.Failed(Verdict.Pause)
                    io.wait(RETRY_BASE_MS shl (n - 1))
                    n += 1
                }
            }
        }
    }
}

// ------------------------------------------------------------------ the resume record

/**
 * The one thing the app remembers about an import between runs (decided questions 5 and 6): which
 * photographs are still owed, and to whom. Ids and the file's fingerprint only; the inventory's name and
 * item count are read from the inventory list when the record is offered.
 */
@Serializable
data class PendingPhotos(
    val user: String,
    val inventoryId: String,
    val sourceInventory: String,
    val exportedAt: String,
    /** Archive item id -> the item it became, for every live item whose photograph is owed. */
    val ids: Map<String, String>,
)

/** One slot per device. A new import by anyone replaces it; it is read back only for the person who wrote it. */
class PendingPhotosStore(
    private val resume: ImportResume,
) {
    suspend fun read(user: String): PendingPhotos? {
        val raw = resume.read() ?: return null
        val record = runCatching { lenient.decodeFromString(PendingPhotos.serializer(), raw) }.getOrNull()
        return record?.takeIf { it.user == user }
    }

    suspend fun write(record: PendingPhotos) = resume.write(lenient.encodeToString(PendingPhotos.serializer(), record))

    /** Only the owner's own record: clearing for whoever is signed in must not wipe someone else's. */
    suspend fun clear(user: String) {
        if (read(user) != null) resume.clear()
    }
}
