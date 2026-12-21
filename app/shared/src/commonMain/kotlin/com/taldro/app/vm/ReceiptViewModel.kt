package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.ai.AiConsent
import com.taldro.app.api.generated.models.CreateItem
import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.PurchaseWrite
import com.taldro.app.api.generated.models.ReceiptAnswer
import com.taldro.app.api.generated.models.ReceiptCreate
import com.taldro.app.api.generated.models.ReceiptDocument
import com.taldro.app.api.generated.models.ReceiptInputs
import com.taldro.app.api.generated.models.ReceiptPhotoMode
import com.taldro.app.api.generated.models.ReceiptSource
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.role
import com.taldro.app.net.ApiResult
import com.taldro.app.net.ErrorParser
import com.taldro.app.net.ServerCapabilities
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.ReceiptCache
import com.taldro.app.repo.ItemRepository
import com.taldro.app.repo.ReceiptRepository
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** What the share target hands over (#377): a source within the client's limits, or a local refusal. */
sealed interface SharedReceipt {
    data class Ready(
        val source: ReceiptSource,
    ) : SharedReceipt

    /** Over the limits or not a receipt's kind of file: nothing is sent, and Home says why, once. */
    data class Refused(
        val why: ShareRefusal = ShareRefusal.UNREADABLE,
    ) : SharedReceipt
}

/** Why a shared receipt was refused before anything was sent, each with its sentence in the web's table. */
enum class ShareRefusal(
    val text: String,
) {
    /** Empty, or an image that would not decode: the generic sentence. */
    UNREADABLE(ReceiptCopy.FAILED),
    TOO_LARGE(ReceiptCopy.TOO_LARGE),
    TOO_LONG(ReceiptCopy.TOO_LONG),
    WRONG_FILE(ReceiptCopy.WRONG_FILE),
    UNAVAILABLE(ReceiptCopy.UNAVAILABLE),
    KIND_UNAVAILABLE(ReceiptCopy.KIND_UNAVAILABLE),
    NO_INVENTORY(ReceiptCopy.NO_INVENTORY),
}

/**
 * A receipt shared to taldro from another app (#377), waiting for a signed-in graph to route it. One slot; a
 * second share replaces the first.
 */
class ReceiptInbox {
    private val slot = MutableStateFlow<SharedReceipt?>(null)
    val pending: StateFlow<SharedReceipt?> = slot.asStateFlow()

    fun put(shared: SharedReceipt) {
        slot.value = shared
    }

    /** Read once: the receipt screen takes it on first composition, a rotation does not take it again. */
    fun take(): ReceiptSource? = (slot.value as? SharedReceipt.Ready)?.source.also { slot.value = null }

    fun clear() {
        slot.value = null
    }
}

/**
 * The share target's bytes or text as a source, or [SharedReceipt.Refused] -- decided on the phone, before
 * anything is sent: text over [ReceiptLimits.TEXT_MAX_CHARS], a PDF over [ReceiptLimits.DOCUMENT_MAX_BYTES],
 * anything that is neither a PDF nor a JPEG or PNG. An image goes through the same compression every photo takes;
 * a PDF and text go as they are.
 */
@OptIn(ExperimentalEncodingApi::class)
suspend fun sharedReceipt(
    bytes: ByteArray?,
    text: String?,
    compress: suspend (ByteArray, Int, Int) -> ByteArray,
): SharedReceipt {
    if (bytes == null) {
        val t = text?.takeIf { it.isNotBlank() } ?: return SharedReceipt.Refused()
        if (t.length > ReceiptLimits.TEXT_MAX_CHARS) return SharedReceipt.Refused(ShareRefusal.TOO_LONG)
        return SharedReceipt.Ready(ReceiptSource(kind = ReceiptSource.Kind.TEXT, text = t))
    }
    return when (sniff(bytes)) {
        Sniffed.PDF ->
            if (bytes.size > ReceiptLimits.DOCUMENT_MAX_BYTES) {
                SharedReceipt.Refused(ShareRefusal.TOO_LARGE)
            } else {
                SharedReceipt.Ready(ReceiptSource(kind = ReceiptSource.Kind.PDF, base64 = Base64.Default.encode(bytes)))
            }
        Sniffed.IMAGE ->
            runCatching { compress(bytes, ReceiptViewModel.MAX_EDGE, ReceiptViewModel.QUALITY) }
                .getOrNull()
                ?.let {
                    SharedReceipt.Ready(
                        ReceiptSource(
                            kind = ReceiptSource.Kind.IMAGE,
                            base64 = Base64.Default.encode(it),
                            mime = ReceiptViewModel.JPEG,
                        ),
                    )
                } ?: SharedReceipt.Refused()
        Sniffed.OTHER -> SharedReceipt.Refused(ShareRefusal.WRONG_FILE)
    }
}

/** Whether this server reads a source of [kind] with no item to attach it to (the share target has none). */
fun ReceiptInputs.reads(kind: ReceiptSource.Kind): Boolean =
    when (kind) {
        ReceiptSource.Kind.IMAGE -> photo == ReceiptPhotoMode.LINES
        ReceiptSource.Kind.PDF -> pdf
        ReceiptSource.Kind.TEXT -> text
    }

/** What a chosen file is, by its first bytes: a PDF, an image, or neither. */
enum class Sniffed { PDF, IMAGE, OTHER }

fun sniff(bytes: ByteArray): Sniffed =
    when {
        bytes.size >= 5 && bytes.copyOfRange(0, 5).decodeToString() == "%PDF-" -> Sniffed.PDF
        bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte() ->
            Sniffed.IMAGE
        bytes.size >= 4 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte() -> Sniffed.IMAGE
        else -> Sniffed.OTHER
    }

/** The client's own limits, refused before anything is sent: the API's `PDF_MAX_BYTES` and `TEXT_MAX_CHARS`. */
object ReceiptLimits {
    const val DOCUMENT_MAX_BYTES: Int = 5 * 1024 * 1024
    const val TEXT_MAX_CHARS: Int = 20_000
}

enum class ReceiptPhase { Choose, Reading, Review, Failed }

/** What the review can say about the whole answer, beside the rows. */
@Serializable
data class ReceiptFacts(
    val document: ReceiptDocument,
    val totalsAgree: Boolean,
    val more: Boolean,
    /** Lines came back empty because the server reads only a photo's header (`receipt_inputs.photo = header`). */
    val headerOnly: Boolean,
)

data class ReceiptUiState(
    val phase: ReceiptPhase = ReceiptPhase.Choose,
    val inputs: ReceiptInputs? = null,
    val itemId: String? = null,
    /** The chosen document, before the read; null until something is picked or pasted. */
    val source: ReceiptSource? = null,
    val pasted: String = "",
    /** **Back** while reading: the request was abandoned, and the action may already be spent. */
    val stopped: Boolean = false,
    val noText: Boolean = false,
    /** A file the client refused before sending (too large, not a PDF or an image, an input this server lacks). */
    val refused: Boolean = false,
    val error: TaldroError? = null,
    val review: ReceiptReview? = null,
    val facts: ReceiptFacts? = null,
    val dateText: String = "",
    val totalText: String = "",
    val priceTexts: Map<Int, String> = emptyMap(),
    val placeName: String? = null,
    val placePicker: PlacePickerState? = null,
    val saving: Boolean = false,
    val stoppedByLimit: Boolean = false,
    val askDiscard: Boolean = false,
    val showNotAdded: Boolean = false,
) {
    val unsaved: Int get() = review?.let(::unsavedCount) ?: 0

    /** The file picker's types: a PDF when the server reads one, images only where a photo is read. */
    val pickTypes: List<String> get() {
        val i = inputs ?: return emptyList()
        val photo = i.photo == ReceiptPhotoMode.LINES || (i.photo == ReceiptPhotoMode.HEADER && itemId != null)
        return buildList {
            if (photo) addAll(listOf("image/jpeg", "image/png"))
            if (i.pdf) add("application/pdf")
        }
    }

    val canPaste: Boolean get() = inputs?.text == true

    /** Nothing offered, or not a receipt: the review is only the sentence (and, from an item, attach anyway). */
    val nothing: Boolean get() {
        val f = facts ?: return false
        if (f.headerOnly) return false
        return f.document == ReceiptDocument.OTHER || review?.rows?.none { it.line.offered } != false
    }
}

sealed interface ReceiptEvent {
    /** Saved: back to the item it was opened from, or to the place the new items went. */
    data class Done(
        val itemId: String?,
        val parentId: String?,
    ) : ReceiptEvent

    /** Discarded, or nothing was left to lose: leave without asking. */
    data object Leave : ReceiptEvent

    /** **Add by hand** after a failed read: the new-item form at the place this screen was opened for. */
    data class ByHand(
        val itemId: String?,
        val parentId: String?,
    ) : ReceiptEvent
}

/** The cached form of a review: the review without its document, plus what the screen needs to redraw it. */
@Serializable
private data class CachedReview(
    val review: ReceiptReview,
    val facts: ReceiptFacts,
    val itemId: String?,
)

/**
 * The receipt screen (#377, spec flow steps 2-6): choose or paste, read with AI, review, save row by row.
 *
 * The rules that cost money or data are [planSave]'s and [applyResult]'s, pure and tested apart; this class only
 * runs their steps. The review is cached between a read and its save ([ReceiptCache]) so a backgrounded screen
 * does not lose an action already spent, and the cache goes on save, on discard and on sign-out.
 */
@OptIn(FlowPreview::class, ExperimentalEncodingApi::class)
@Suppress("LongParameterList", "TooManyFunctions")
class ReceiptViewModel(
    private val itemId: String?,
    private val parentId: String?,
    private val shared: ReceiptSource?,
    private val receipts: ReceiptRepository,
    private val items: ItemRepository,
    private val capabilities: ServerCapabilities,
    private val active: ActiveInventory,
    private val cache: ReceiptCache,
    private val compress: suspend (ByteArray, Int, Int) -> ByteArray,
) : ViewModel() {
    private val mutable = MutableStateFlow(ReceiptUiState(itemId = itemId))
    val state: StateFlow<ReceiptUiState> = mutable.asStateFlow()

    private val channel = MutableSharedFlow<ReceiptEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<ReceiptEvent> = channel.asSharedFlow()

    private var reading: Job? = null
    private val pickerQueries = MutableStateFlow<String?>(null)

    private val inv: String? get() = active.id

    init {
        viewModelScope.launch {
            capabilities.ai.collect { ai -> mutable.update { it.copy(inputs = ai.receiptInputs) } }
        }
        viewModelScope.launch {
            pickerQueries.debounce(PLACE_DEBOUNCE_MS).collectLatest { q -> if (q != null) loadPickRows(q) }
        }
        viewModelScope.launch {
            if (shared != null) {
                mutable.update { it.copy(source = shared, pasted = shared.text.orEmpty()) }
            } else {
                restore()
            }
            // Every settled change of the review goes to the cache, a beat after the last keystroke.
            mutable
                .map { it.review to it.facts }
                .distinctUntilChanged()
                .debounce(CACHE_DEBOUNCE_MS)
                .collect { (review, facts) -> if (review != null && facts != null) persist(review, facts) }
        }
    }

    // --- choose ---

    /** A picked file: a PDF is sent as is, an image through the same compression every photo takes. */
    fun picked(bytes: ByteArray?) {
        if (bytes == null) return
        viewModelScope.launch {
            val kind = sniff(bytes)
            val allowed = mutable.value.pickTypes
            val source =
                when {
                    kind == Sniffed.PDF && "application/pdf" in allowed &&
                        bytes.size <= ReceiptLimits.DOCUMENT_MAX_BYTES ->
                        ReceiptSource(kind = ReceiptSource.Kind.PDF, base64 = Base64.Default.encode(bytes))
                    kind == Sniffed.IMAGE && "image/jpeg" in allowed ->
                        runCatching { compress(bytes, MAX_EDGE, QUALITY) }.getOrNull()?.let {
                            ReceiptSource(
                                kind = ReceiptSource.Kind.IMAGE,
                                base64 = Base64.Default.encode(it),
                                mime = JPEG,
                            )
                        }
                    else -> null
                }
            mutable.update { it.copy(source = source, refused = source == null, noText = false, error = null) }
        }
    }

    fun setPasted(text: String) {
        val capped = text.take(ReceiptLimits.TEXT_MAX_CHARS)
        mutable.update {
            it.copy(
                pasted = capped,
                source = if (capped.isBlank()) null else ReceiptSource(kind = ReceiptSource.Kind.TEXT, text = capped),
                refused = false,
            )
        }
    }

    // --- read ---

    /** **Read with AI** / **Try again (AI)**: one action. */
    fun read() {
        val source = mutable.value.source ?: return
        val inv = inv ?: return
        if (reading?.isActive == true) return
        mutable.update { it.copy(phase = ReceiptPhase.Reading, stopped = false, noText = false, error = null) }
        reading =
            viewModelScope.launch {
                when (val result = receipts.read(inv, source, itemId = itemId, parentId = parentId)) {
                    is ApiResult.Ok -> answered(result.value, source)
                    is ApiResult.Err -> failed(result.error)
                }
            }
    }

    /** Back while reading: the wait ends here; whether the action was spent is the server's, and the line says so. */
    fun stopReading() {
        reading?.cancel()
        reading = null
        mutable.update { it.copy(phase = ReceiptPhase.Choose, stopped = true) }
    }

    private suspend fun answered(
        answer: ReceiptAnswer,
        source: ReceiptSource,
    ) {
        val match = itemId?.let { id -> targetOf(id) }
        val months = active.current.value?.defaultWarrantyMonths ?: DEFAULT_WARRANTY_MONTHS
        val review = initialReview(answer, source, match, parentId, months)
        val headerOnly =
            answer.lines.isEmpty() && source.kind == ReceiptSource.Kind.IMAGE &&
                mutable.value.inputs?.photo == ReceiptPhotoMode.HEADER
        val facts = ReceiptFacts(answer.document, answer.totalsAgree, answer.more, headerOnly)
        show(review, facts)
        placeNameFor(review.parentId)
    }

    private fun show(
        review: ReceiptReview,
        facts: ReceiptFacts,
    ) {
        mutable.update {
            it.copy(
                phase = ReceiptPhase.Review,
                review = review,
                facts = facts,
                dateText =
                    review.header.purchasedOn
                        ?.toString()
                        .orEmpty(),
                totalText = minorToText(review.header.totalMinor, review.header.currency),
                priceTexts =
                    review.rows.indices.associateWith { i ->
                        minorToText(review.rows[i].unitPriceMinor, review.header.currency)
                    },
            )
        }
    }

    private fun failed(error: TaldroError) {
        // **Not now** (App Store 5.1.2(i)): nothing was sent; back to the choice, the document kept.
        if (error == AiConsent.declined) {
            mutable.update { it.copy(phase = ReceiptPhase.Choose) }
            return
        }
        val noText = error is TaldroError.Server && error.reason == ErrorParser.RECEIPT_NO_TEXT
        mutable.update {
            it.copy(
                phase = if (noText) ReceiptPhase.Choose else ReceiptPhase.Failed,
                noText = noText,
                error = if (noText) null else error,
            )
        }
    }

    /** **Add by hand** after a failed read. */
    fun byHand() {
        channel.tryEmit(ReceiptEvent.ByHand(itemId, parentId))
    }

    // --- review edits ---

    private fun edit(change: (ReceiptReview) -> ReceiptReview) =
        mutable.update { st -> st.review?.let { st.copy(review = change(it)) } ?: st }

    fun setShop(text: String) = edit { it.copy(header = it.header.copy(shop = text.ifBlank { null })) }

    /** `YYYY-MM-DD`; anything else keeps the typed text and leaves the date unset until it parses. */
    fun setDate(text: String) {
        val date = runCatching { LocalDate.parse(text.trim()) }.getOrNull()
        mutable.update { st ->
            val r = st.review ?: return@update st
            st.copy(dateText = text, review = r.copy(header = r.header.copy(purchasedOn = date)))
        }
    }

    fun setCurrency(code: String) =
        edit { it.copy(header = it.header.copy(currency = code.trim().uppercase().takeIf { c -> c.length == 3 })) }

    fun setTotal(text: String) {
        mutable.update { st ->
            val r = st.review ?: return@update st
            val minor = (textToMinor(text, r.header.currency) as? Amount.Minor)?.value
            st.copy(totalText = text, review = r.copy(header = r.header.copy(totalMinor = minor)))
        }
    }

    fun setKeep(on: Boolean) = edit { it.copy(keep = on) }

    fun toggleNotAdded() = mutable.update { it.copy(showNotAdded = !it.showNotAdded) }

    private fun editRow(
        index: Int,
        change: (ReceiptRow) -> ReceiptRow,
    ) = edit { r -> r.copy(rows = r.rows.mapIndexed { i, row -> if (i == index) change(row) else row }) }

    fun setTicked(
        index: Int,
        on: Boolean,
    ) = editRow(index) { it.copy(ticked = on) }

    fun setRowName(
        index: Int,
        name: String,
    ) = editRow(index) { it.copy(name = name) }

    fun setRowQuantity(
        index: Int,
        quantity: Int,
    ) = editRow(index) { it.copy(quantity = quantity.coerceIn(1, ItemRepository.MAX_QUANTITY)) }

    fun setRowPrice(
        index: Int,
        text: String,
    ) {
        mutable.update { st ->
            val r = st.review ?: return@update st
            val minor = (textToMinor(text, r.header.currency) as? Amount.Minor)?.value
            st.copy(
                priceTexts = st.priceTexts + (index to text),
                review =
                    r.copy(
                        rows =
                            r.rows.mapIndexed { i, row ->
                                if (i ==
                                    index
                                ) {
                                    row.copy(unitPriceMinor = minor)
                                } else {
                                    row
                                }
                            },
                    ),
            )
        }
    }

    /** The two-way choice of a row with a match: attach to it ([on]) or a new item. */
    fun setAttach(
        index: Int,
        on: Boolean,
    ) = editRow(index) { row -> row.copy(attachTo = if (on) row.match?.id else null) }

    // --- the place (Goes in) ---

    fun openPlacePicker() {
        mutable.update { it.copy(placePicker = PlacePickerState()) }
        pickerQueries.value = ""
    }

    fun setPlaceQuery(q: String) {
        mutable.update { st -> st.copy(placePicker = st.placePicker?.copy(query = q, loading = true)) }
        pickerQueries.value = q
    }

    fun pickPlace(pick: PlacePick) = mutable.update { st -> st.copy(placePicker = st.placePicker?.copy(picked = pick)) }

    fun confirmPlace() {
        val pick = mutable.value.placePicker?.picked ?: return
        mutable.update { st ->
            st.copy(
                placePicker = null,
                placeName =
                    pick.name.takeIf {
                        pick.id != null
                    },
                review = st.review?.copy(parentId = pick.id),
            )
        }
        pickerQueries.value = null
    }

    fun closePlacePicker() {
        mutable.update { it.copy(placePicker = null) }
        pickerQueries.value = null
    }

    private suspend fun loadPickRows(q: String) {
        val result = if (q.isBlank()) items.children(null) else items.search(q.trim())
        mutable.update { st ->
            val picker = st.placePicker ?: return@update st
            when (result) {
                is ApiResult.Ok -> st.copy(placePicker = picker.copy(rows = result.value.items, loading = false))
                is ApiResult.Err -> st.copy(placePicker = picker.copy(loading = false))
            }
        }
    }

    private suspend fun placeNameFor(id: String?) {
        if (id == null) return
        val name = (items.get(id) as? ApiResult.Ok)?.value?.name ?: return
        mutable.update { it.copy(placeName = name) }
    }

    private suspend fun targetOf(id: String): ReceiptMatch? =
        when (val got = items.get(id)) {
            is ApiResult.Ok -> ReceiptMatch(got.value.id, got.value.name, got.value.path)
            is ApiResult.Err -> null
        }

    // --- save ---

    /** **Save n** and every **Retry**: [planSave]'s steps one at a time; the item limit stops the rest. */
    fun save() {
        val start = mutable.value.review ?: return
        val inv = inv ?: return
        if (mutable.value.saving) return
        mutable.update { it.copy(saving = true, stoppedByLimit = false) }
        viewModelScope.launch {
            var r = start
            var limited = false
            for (step in planSave(start)) {
                val result = run(inv, r, step)
                r = applyResult(r, step, result)
                mutable.update { it.copy(review = r) }
                limited = result is StepResult.Failed && result.stop
                // Without the receipt there is nothing to point the purchases at; the item limit refuses every
                // later create the same way. Either stops the rest.
                if (result is StepResult.Failed && (step is ReceiptStep.Upload || result.stop)) break
            }
            mutable.update { it.copy(saving = false, stoppedByLimit = limited) }
            if (unsavedCount(r) == 0) {
                cache.drop(inv)
                channel.tryEmit(ReceiptEvent.Done(itemId, r.parentId))
            }
        }
    }

    private suspend fun run(
        inv: String,
        r: ReceiptReview,
        step: ReceiptStep,
    ): StepResult {
        val result: ApiResult<String?> =
            when (step) {
                ReceiptStep.Upload -> store(inv, r)
                is ReceiptStep.Create -> {
                    val row = r.rows[step.row]
                    val body =
                        CreateItem(
                            name = row.name.trim(),
                            quantity = row.quantity,
                            properties = row.line.properties.ifEmpty { null },
                            purchase = purchaseFor(r, row, r.receiptId),
                            parentId = r.parentId,
                        )
                    when (val made = items.create(body)) {
                        is ApiResult.Ok -> ApiResult.Ok(made.value.id, made.requestId)
                        is ApiResult.Err -> made
                    }
                }
                is ReceiptStep.Attach ->
                    when (val done = items.setPurchase(step.itemId, purchaseFor(r, r.rows[step.row], r.receiptId))) {
                        is ApiResult.Ok -> ApiResult.Ok(null, done.requestId)
                        is ApiResult.Err -> done
                    }
            }
        return when (result) {
            is ApiResult.Ok -> StepResult.Ok(result.value)
            is ApiResult.Err -> StepResult.Failed(result.error.message, stop = isItemLimit(result.error))
        }
    }

    private suspend fun store(
        inv: String,
        r: ReceiptReview,
    ): ApiResult<String?> {
        val body =
            ReceiptCreate(
                source = r.source,
                shop = r.header.shop,
                purchasedOn = r.header.purchasedOn,
                currency = r.header.currency,
                totalMinor = r.header.totalMinor?.takeIf { it >= 0 },
            )
        return when (val made = receipts.store(inv, body)) {
            is ApiResult.Ok -> ApiResult.Ok(made.value.id, made.requestId)
            is ApiResult.Err -> made
        }
    }

    /**
     * Header mode, and **Attach as receipt anyway** from an item: the item's own purchase, no AI. The header
     * fills what it read over the purchase the item already had, so a price typed earlier is not lost.
     */
    fun saveToItem() {
        val id = itemId ?: return
        val r = mutable.value.review ?: return
        val inv = inv ?: return
        if (mutable.value.saving) return
        mutable.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            val receiptId =
                if (r.keep) {
                    when (val made = store(inv, r)) {
                        is ApiResult.Ok -> made.value
                        is ApiResult.Err -> return@launch mutable.update { it.copy(saving = false, error = made.error) }
                    }
                } else {
                    null
                }
            val before = (items.get(id) as? ApiResult.Ok)?.value?.purchase
            when (val done = items.setPurchase(id, headerOver(purchaseWriteOf(before), r, receiptId))) {
                is ApiResult.Ok -> {
                    cache.drop(inv)
                    mutable.update { it.copy(saving = false) }
                    channel.tryEmit(ReceiptEvent.Done(id, null))
                }
                is ApiResult.Err -> mutable.update { it.copy(saving = false, error = done.error) }
            }
        }
    }

    /** The header over what the item had: a field the header left empty keeps the item's own value. */
    private fun headerOver(
        had: PurchaseWrite,
        r: ReceiptReview,
        receiptId: String?,
    ): PurchaseWrite {
        val warranty =
            if (had.warrantyUntil != null) null else defaultWarranty(r.header.purchasedOn, r.defaultWarrantyMonths)
        return PurchaseWrite(
            priceMinor = had.priceMinor,
            currency = r.header.currency ?: had.currency,
            purchasedOn = r.header.purchasedOn ?: had.purchasedOn,
            shop = r.header.shop ?: had.shop,
            warrantyUntil = warranty?.until ?: had.warrantyUntil,
            warrantySource = warranty?.source ?: had.warrantySource,
            receiptId = receiptId ?: had.receiptId,
        )
    }

    // --- leaving ---

    /** Back: a review with unsaved rows asks first; anything else leaves. */
    fun leave() {
        val st = mutable.value
        when {
            st.placePicker != null -> closePlacePicker()
            st.phase == ReceiptPhase.Reading -> stopReading()
            st.phase == ReceiptPhase.Review && st.unsaved > 0 -> mutable.update { it.copy(askDiscard = true) }
            else -> channel.tryEmit(ReceiptEvent.Leave)
        }
    }

    fun keepEditing() = mutable.update { it.copy(askDiscard = false) }

    /** **Discard**: the review and its document go from the cache; the action stays spent. */
    fun discard() {
        mutable.update { it.copy(askDiscard = false) }
        viewModelScope.launch {
            inv?.let { cache.drop(it) }
            channel.tryEmit(ReceiptEvent.Leave)
        }
    }

    // --- the cache ---

    private suspend fun persist(
        review: ReceiptReview,
        facts: ReceiptFacts,
    ) {
        val inv = inv ?: return
        if (unsavedCount(review) == 0) return
        val stripped = review.copy(source = review.source.copy(base64 = null, text = null))
        val doc =
            if (review.keep) {
                json
                    .encodeToString(
                        ReceiptSource.serializer(),
                        review.source,
                    ).encodeToByteArray()
            } else {
                null
            }
        cache.put(inv, json.encodeToString(CachedReview.serializer(), CachedReview(stripped, facts, itemId)), doc)
    }

    private suspend fun restore() {
        val inv = inv ?: return
        val cached = cache.restore(inv) ?: return
        val back = runCatching { json.decodeFromString(CachedReview.serializer(), cached.review) }.getOrNull() ?: return
        if (back.itemId != itemId) return
        val source =
            cached.source?.let {
                runCatching { json.decodeFromString(ReceiptSource.serializer(), it.decodeToString()) }.getOrNull()
            }
        show(
            back.review.copy(source = source ?: back.review.source, keep = back.review.keep && source != null),
            back.facts,
        )
        placeNameFor(back.review.parentId)
    }

    companion object {
        const val MAX_EDGE = 2048
        const val QUALITY = 85
        const val JPEG = "image/jpeg"
        const val DEFAULT_WARRANTY_MONTHS = 24
        const val CACHE_DEBOUNCE_MS = 500L

        private val json = Json { ignoreUnknownKeys = true }

        /** The demo's item cap (`demo_item_limit`): every later create would be refused the same way. */
        fun isItemLimit(error: TaldroError): Boolean =
            error is TaldroError.Forbidden && error.reason == DEMO_ITEM_LIMIT

        const val DEMO_ITEM_LIMIT = "demo_item_limit"
    }
}

/** The active inventory lets the caller write: the receipt entries appear only then (spec flow step 1). */
fun ActiveInventory.canWrite(): Boolean = current.value?.role()?.canEdit == true

/** Where a shared receipt goes (#377 share target): refused, straight into one inventory, or a choice first. */
sealed interface ShareDecision {
    data class Refuse(
        val why: ShareRefusal,
    ) : ShareDecision

    data class Open(
        val inventoryId: String,
    ) : ShareDecision

    data class Pick(
        val choices: List<InventorySummary>,
        val preselected: String,
    ) : ShareDecision
}

/**
 * Decided before anything is sent: a refused source, a server that reads no receipts or not this kind of source, or
 * nothing this account may write to, is a refusal;
 * one writable inventory opens it; several ask (**Which inventory?**) with the last-used one -- the active
 * inventory, which the session remembers across starts -- preselected.
 */
fun routeShare(
    shared: SharedReceipt,
    receipts: Boolean,
    inputs: ReceiptInputs?,
    inventories: List<InventorySummary>,
    activeId: String?,
): ShareDecision {
    val writable = inventories.filter { it.role().canEdit }
    val source = (shared as? SharedReceipt.Ready)?.source
    return when {
        shared is SharedReceipt.Refused -> ShareDecision.Refuse(shared.why)
        source == null -> ShareDecision.Refuse(ShareRefusal.UNREADABLE)
        !receipts -> ShareDecision.Refuse(ShareRefusal.UNAVAILABLE)
        inputs?.reads(source.kind) != true -> ShareDecision.Refuse(ShareRefusal.KIND_UNAVAILABLE)
        writable.isEmpty() -> ShareDecision.Refuse(ShareRefusal.NO_INVENTORY)
        writable.size == 1 -> ShareDecision.Open(writable.single().id)
        else -> ShareDecision.Pick(writable, writable.firstOrNull { it.id == activeId }?.id ?: writable.first().id)
    }
}
