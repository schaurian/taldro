package com.taldro.app.vm

import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.api.generated.models.Purchase
import com.taldro.app.api.generated.models.PurchaseWrite
import com.taldro.app.api.generated.models.ReceiptAnswer
import com.taldro.app.api.generated.models.ReceiptLine
import com.taldro.app.api.generated.models.ReceiptSource
import com.taldro.app.api.generated.models.Warranty
import com.taldro.app.api.generated.models.WarrantySource
import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Every word of receipt intake (#377), mapped id by id onto THE wording table, the web's
 * `ui/web/src/routes/receipts/receiptCopy.ts` (`RECEIPT_WORDS`). Android writes no wording of its own:
 * a string changes there first and here in the same wave, and `ReceiptCopyMappingTest` makes a one-sided
 * change a red test. The `receipt.*` ids live here by their last part; the `purchase.*` ids in [PurchaseCopy],
 * because four last parts (`shop`, `date`, `currency`, `title`) name different words under the two prefixes.
 */
object ReceiptCopy {
    const val ENTRY: String = "AI read a receipt"
    const val ENTRY_ITEM: String = "AI add receipt"
    const val ENTRY_HERE: String = "AI add from receipt here"
    const val MODE: String = "Receipt (AI)"
    const val SHARE: String = "Read receipt (AI)"
    const val READ: String = "Read with AI"
    const val TRY_AGAIN: String = "Try again (AI)"
    const val PRIVACY: String =
        "The whole receipt is sent to the AI provider, including what is printed on it, " +
            "such as your card's last digits."
    const val LONG: String = "Fit the shop, the date and the lines you want."
    const val PICK: String = "Choose a photo or PDF"
    const val PASTE: String = "Paste the text"
    const val PASTE_HINT: String = "An order confirmation, copied from the email."
    const val WAITING: String = "Reading the receipt… up to a minute."
    const val STOPPED: String = "Stopped. If the receipt had already reached the AI, the action is used."
    const val SHOP: String = "Shop"
    const val DATE: String = "Date"
    const val CURRENCY: String = "Currency"
    const val TOTAL: String = "Total"
    const val ASK_DATE: String = "When was this bought?"
    const val ASK_CURRENCY: String = "Which currency?"
    const val GOES_IN: String = "Goes in"
    const val NOT_ADDED: String = "Not added ({n})"
    const val IT_IS: String = "It is: {name}, in {path}"
    const val IT_IS_TOP: String = "It is: {name}"
    const val NEW_ITEM: String = "New item"
    const val KEEP: String = "Keep the receipt"
    const val KEEP_HINT: String = "Editors and owners of this inventory can open it."
    const val TOTALS: String = "The lines don't add up to the total — check the prices."
    const val MORE: String = "Only the first {n} lines were read."
    const val NOTHING: String = "Nothing here to add: food, deposits and services are left out."
    const val NOT_RECEIPT: String = "This does not look like a receipt or an order confirmation."
    const val ATTACH_ANYWAY: String = "Attach as receipt anyway"
    const val HEADER_ONLY: String = "Shop, date and total were read. Lines are not read from photos yet."
    const val FAILED: String = "No receipt read this time."
    const val BY_HAND: String = "Add by hand"
    const val NO_TEXT: String = "This PDF is a scan. Photograph the receipt instead."
    const val SAVE: String = "Save {n}"
    const val SAVED: String = "Saved"
    const val NOT_SAVED: String = "Not saved: {reason}"
    const val RETRY: String = "Retry"
    const val LIMIT: String = "The item limit is reached. The rest were not saved."
    const val DISCARD: String = "Discard this receipt? The AI action is already used."
    const val DISCARD_YES: String = "Discard"
    const val KEEP_EDITING: String = "Keep editing"
    const val WHICH_INVENTORY: String = "Which inventory?"
    const val TITLE: String = "Receipt"
    const val BACK: String = "Back"
    const val NAME: String = "Name"
    const val QUANTITY: String = "Quantity"
    const val UNIT_PRICE: String = "Unit price"
    const val ADD: String = "Add {name}"
    const val LINES: String = "Lines on the receipt"
    const val IMPORT_MISSED: String = "{n} receipts could not be attached."
    const val UNAVAILABLE: String = "Receipts aren't available on this server."
    const val KIND_UNAVAILABLE: String = "This server doesn't read this kind of receipt."
    const val TOO_LARGE: String = "This file is too large to read."
    const val TOO_LONG: String = "This text is too long to read."
    const val WRONG_FILE: String = "Only a photo, a PDF or text can be read as a receipt."
    const val NO_INVENTORY: String = "There is no inventory you can add to."

    fun notAdded(n: Int): String = fill(NOT_ADDED, "n" to n)

    /** `receipt.itIs`: the item a line attaches to, with where it is; no path at the top level. */
    fun itIs(
        name: String,
        path: List<PathEntry>,
    ): String {
        val where = PlaceCopy.path(path)
        return if (where.isEmpty()) fill(IT_IS_TOP, "name" to name) else fill(IT_IS, "name" to name, "path" to where)
    }

    /** `{n}` is `ai.receipt_inputs.max_lines`. */
    fun more(n: Int): String = fill(MORE, "n" to n)

    fun save(n: Int): String = fill(SAVE, "n" to n)

    fun notSaved(reason: String): String = fill(NOT_SAVED, "reason" to reason)

    fun add(name: String): String = fill(ADD, "name" to name)

    fun importMissed(n: Int): String = fill(IMPORT_MISSED, "n" to n)

    /** The receipt controls that spend an AI action, by table id; joined into `AiCopy.AI_SPENDING_CONTROLS`. */
    val SPENDING: Map<String, String> =
        linkedMapOf(
            "receipt.entry" to ENTRY,
            "receipt.entryItem" to ENTRY_ITEM,
            "receipt.entryHere" to ENTRY_HERE,
            "receipt.mode" to MODE,
            "receipt.share" to SHARE,
            "receipt.read" to READ,
            "receipt.tryAgain" to TRY_AGAIN,
        )
}

/** The `purchase.*` ids of the same table. */
object PurchaseCopy {
    const val TITLE: String = "Purchase"
    const val ADD: String = "Add purchase details"
    const val PRICE: String = "Price"
    const val DATE: String = "Purchase date"
    const val SHOP: String = "Shop"
    const val WARRANTY_UNTIL: String = "Warranty until"
    const val WARRANTY: String = "Warranty until {date}"
    const val WARRANTY_DEFAULT: String = "default"
    const val WARRANTY_DOCUMENT: String = "from the receipt"
    const val RECEIPT: String = "Receipt"
    const val ATTACH: String = "Attach receipt"
    const val DELETE_RECEIPT: String = "Delete receipt"
    const val DELETE_CONFIRM: String = "Delete the receipt? The purchase details stay."
    const val DEFAULT_WARRANTY: String = "Default warranty"
    const val MONTHS: String = "{n} months"
    const val YEAR: String = "1 year"
    const val YEARS: String = "{n} years"
    const val NONE: String = "None"
    const val DEFAULT_HINT: String = "Used when a receipt states no warranty."
    const val CURRENCY: String = "Currency"
    const val EDIT: String = "Edit purchase"
    const val SAVE: String = "Save purchase"
    const val CANCEL: String = "Cancel"
    const val REMOVE: String = "Remove purchase details"
    const val RECEIPT_FILE: String = "Receipt file"
    const val SAVE_DEFAULT: String = "Save default warranty"

    fun warranty(date: String): String = fill(WARRANTY, "date" to date)

    fun months(n: Int): String = fill(MONTHS, "n" to n)

    /** A source's word beside a warranty end; a manual one says nothing. */
    fun source(source: WarrantySource?): String? =
        when (source) {
            WarrantySource.DOCUMENT -> WARRANTY_DOCUMENT
            WarrantySource.DEFAULT -> WARRANTY_DEFAULT
            WarrantySource.MANUAL, null -> null
        }

    /**
     * The terms the settings offer, stored in months (the API's unit); 0 is **None**. The web's `WARRANTY_TERMS`:
     * shown in years from 12 on (review r1, #20). A stored value not on the list is still offered by the block.
     */
    val TERMS: List<Int> = listOf(0, 6, 12, 24, 36, 48, 60, 72, 84, 96, 108, 120)

    /** The web's `warrantyTerm`: whole years as years, the rest as months, 0 as **None**. */
    fun term(months: Int): String =
        when {
            months == 0 -> NONE
            months % MONTHS_PER_YEAR != 0 -> months(months)
            months == MONTHS_PER_YEAR -> YEAR
            else -> fill(YEARS, "n" to months / MONTHS_PER_YEAR)
        }

    private const val MONTHS_PER_YEAR = 12
}

/** The whole table, id to text, in the web's order: what `ReceiptCopyMappingTest` holds equal to `RECEIPT_WORDS`. */
val RECEIPT_WORDS: Map<String, String> =
    linkedMapOf(
        "receipt.entry" to ReceiptCopy.ENTRY,
        "receipt.entryItem" to ReceiptCopy.ENTRY_ITEM,
        "receipt.entryHere" to ReceiptCopy.ENTRY_HERE,
        "receipt.mode" to ReceiptCopy.MODE,
        "receipt.share" to ReceiptCopy.SHARE,
        "receipt.read" to ReceiptCopy.READ,
        "receipt.tryAgain" to ReceiptCopy.TRY_AGAIN,
        "receipt.privacy" to ReceiptCopy.PRIVACY,
        "receipt.long" to ReceiptCopy.LONG,
        "receipt.pick" to ReceiptCopy.PICK,
        "receipt.paste" to ReceiptCopy.PASTE,
        "receipt.pasteHint" to ReceiptCopy.PASTE_HINT,
        "receipt.waiting" to ReceiptCopy.WAITING,
        "receipt.stopped" to ReceiptCopy.STOPPED,
        "receipt.shop" to ReceiptCopy.SHOP,
        "receipt.date" to ReceiptCopy.DATE,
        "receipt.currency" to ReceiptCopy.CURRENCY,
        "receipt.total" to ReceiptCopy.TOTAL,
        "receipt.askDate" to ReceiptCopy.ASK_DATE,
        "receipt.askCurrency" to ReceiptCopy.ASK_CURRENCY,
        "receipt.goesIn" to ReceiptCopy.GOES_IN,
        "receipt.notAdded" to ReceiptCopy.NOT_ADDED,
        "receipt.itIs" to ReceiptCopy.IT_IS,
        "receipt.itIsTop" to ReceiptCopy.IT_IS_TOP,
        "receipt.newItem" to ReceiptCopy.NEW_ITEM,
        "receipt.keep" to ReceiptCopy.KEEP,
        "receipt.keepHint" to ReceiptCopy.KEEP_HINT,
        "receipt.totals" to ReceiptCopy.TOTALS,
        "receipt.more" to ReceiptCopy.MORE,
        "receipt.nothing" to ReceiptCopy.NOTHING,
        "receipt.notReceipt" to ReceiptCopy.NOT_RECEIPT,
        "receipt.attachAnyway" to ReceiptCopy.ATTACH_ANYWAY,
        "receipt.headerOnly" to ReceiptCopy.HEADER_ONLY,
        "receipt.failed" to ReceiptCopy.FAILED,
        "receipt.byHand" to ReceiptCopy.BY_HAND,
        "receipt.noText" to ReceiptCopy.NO_TEXT,
        "receipt.save" to ReceiptCopy.SAVE,
        "receipt.saved" to ReceiptCopy.SAVED,
        "receipt.notSaved" to ReceiptCopy.NOT_SAVED,
        "receipt.retry" to ReceiptCopy.RETRY,
        "receipt.limit" to ReceiptCopy.LIMIT,
        "receipt.discard" to ReceiptCopy.DISCARD,
        "receipt.discardYes" to ReceiptCopy.DISCARD_YES,
        "receipt.keepEditing" to ReceiptCopy.KEEP_EDITING,
        "receipt.whichInventory" to ReceiptCopy.WHICH_INVENTORY,
        "purchase.title" to PurchaseCopy.TITLE,
        "purchase.add" to PurchaseCopy.ADD,
        "purchase.price" to PurchaseCopy.PRICE,
        "purchase.date" to PurchaseCopy.DATE,
        "purchase.shop" to PurchaseCopy.SHOP,
        "purchase.warrantyUntil" to PurchaseCopy.WARRANTY_UNTIL,
        "purchase.warranty" to PurchaseCopy.WARRANTY,
        "purchase.warrantyDefault" to PurchaseCopy.WARRANTY_DEFAULT,
        "purchase.warrantyDocument" to PurchaseCopy.WARRANTY_DOCUMENT,
        "purchase.receipt" to PurchaseCopy.RECEIPT,
        "purchase.attach" to PurchaseCopy.ATTACH,
        "purchase.deleteReceipt" to PurchaseCopy.DELETE_RECEIPT,
        "purchase.deleteConfirm" to PurchaseCopy.DELETE_CONFIRM,
        "purchase.defaultWarranty" to PurchaseCopy.DEFAULT_WARRANTY,
        "purchase.months" to PurchaseCopy.MONTHS,
        "purchase.year" to PurchaseCopy.YEAR,
        "purchase.years" to PurchaseCopy.YEARS,
        "purchase.none" to PurchaseCopy.NONE,
        "purchase.defaultHint" to PurchaseCopy.DEFAULT_HINT,
        "receipt.title" to ReceiptCopy.TITLE,
        "receipt.back" to ReceiptCopy.BACK,
        "receipt.name" to ReceiptCopy.NAME,
        "receipt.quantity" to ReceiptCopy.QUANTITY,
        "receipt.unitPrice" to ReceiptCopy.UNIT_PRICE,
        "receipt.add" to ReceiptCopy.ADD,
        "receipt.lines" to ReceiptCopy.LINES,
        "receipt.importMissed" to ReceiptCopy.IMPORT_MISSED,
        "purchase.currency" to PurchaseCopy.CURRENCY,
        "purchase.edit" to PurchaseCopy.EDIT,
        "purchase.save" to PurchaseCopy.SAVE,
        "purchase.cancel" to PurchaseCopy.CANCEL,
        "purchase.remove" to PurchaseCopy.REMOVE,
        "purchase.receiptFile" to PurchaseCopy.RECEIPT_FILE,
        "purchase.saveDefault" to PurchaseCopy.SAVE_DEFAULT,
        "receipt.unavailable" to ReceiptCopy.UNAVAILABLE,
        "receipt.kindUnavailable" to ReceiptCopy.KIND_UNAVAILABLE,
        "receipt.tooLarge" to ReceiptCopy.TOO_LARGE,
        "receipt.tooLong" to ReceiptCopy.TOO_LONG,
        "receipt.wrongFile" to ReceiptCopy.WRONG_FILE,
        "receipt.noInventory" to ReceiptCopy.NO_INVENTORY,
    )

/** The web's `words()`: each `{key}` replaced, an unknown key left as written. */
private fun fill(
    text: String,
    vararg values: Pair<String, Any>,
): String = values.fold(text) { acc, (k, v) -> acc.replace("{$k}", v.toString()) }

// --- warranty ends (Decided question 12): the same calendar date `months` later, the day clamped ---

private fun daysIn(
    year: Int,
    month: Int,
): Int =
    when (month) {
        2 -> if ((year % 4 == 0 && year % 100 != 0) || year % 400 == 0) 29 else 28
        4, 6, 9, 11 -> 30
        else -> 31
    }

/** [on] + [months], the day clamped to the target month's length -- `plan::period::add_months`'s rule. */
fun warrantyEnd(
    on: LocalDate,
    months: Int,
): LocalDate {
    val total = on.year * 12 + (on.month.ordinal) + months
    val year = total / 12
    val month = total % 12 + 1
    return LocalDate(year, month, minOf(on.day, daysIn(year, month)))
}

/** The default warranty for a purchase date, or none without a date or with a default of 0. */
fun defaultWarranty(
    on: LocalDate?,
    months: Int,
): Warranty? = if (on == null || months <= 0) null else Warranty(WarrantySource.DEFAULT, warrantyEnd(on, months))

// --- money: the web's `money.ts` ---

private val ZERO_DIGIT = setOf("JPY", "KRW", "ISK", "CLP", "VND")

/** The currencies the purchase form offers; the web's `CURRENCIES`. */
val CURRENCIES: List<String> =
    listOf("EUR", "USD", "GBP", "CHF", "SEK", "NOK", "DKK", "PLN", "CZK", "HUF", "CAD", "AUD", "JPY")

fun minorDigits(currency: String?): Int = if (currency != null && currency in ZERO_DIGIT) 0 else 2

/** `8999, "EUR"` -> `"89.99"`: a plain number for a field, no symbol and no grouping. */
fun minorToText(
    minor: Long?,
    currency: String?,
): String {
    if (minor == null) return ""
    if (minorDigits(currency) == 0) return minor.toString()
    val sign = if (minor < 0) "-" else ""
    val abs = kotlin.math.abs(minor)
    return "$sign${abs / 100}.${(abs % 100).toString().padStart(2, '0')}"
}

/** What a person typed, in minor units; the LAST `,` or `.` with at most the currency's digits is the decimal mark. */
sealed interface Amount {
    data object Empty : Amount

    data object Invalid : Amount

    data class Minor(
        val value: Long,
    ) : Amount
}

private val AMOUNT = Regex("^\\d[\\d.,]*$")
private const val MAX_MINOR = 99_999_999_999L

fun textToMinor(
    text: String,
    currency: String?,
): Amount {
    val t = text.trim().replace(Regex("[\\s']"), "")
    if (t.isEmpty()) return Amount.Empty
    if (!AMOUNT.matches(t)) return Amount.Invalid
    val digits = minorDigits(currency)
    val last = maxOf(t.lastIndexOf(','), t.lastIndexOf('.'))
    val tail = if (last == -1) "" else t.substring(last + 1)
    val decimal = last != -1 && tail.length in 1..digits && digits > 0
    val int = (if (decimal) t.substring(0, last) else t).replace(Regex("[.,]"), "")
    val frac = if (decimal) tail.padEnd(digits, '0') else "".padEnd(digits, '0')
    if (int.isEmpty() && !decimal) return Amount.Invalid
    val v = ((if (int.isEmpty()) "0" else int) + frac).toLongOrNull() ?: return Amount.Invalid
    return if (v <= MAX_MINOR) Amount.Minor(v) else Amount.Invalid
}

/** For reading: `8999, "EUR"` -> `"89.99 EUR"`. */
fun formatMoney(
    minor: Long?,
    currency: String?,
): String {
    if (minor == null) return ""
    return if (currency == null) minorToText(minor, null) else "${minorToText(minor, currency)} $currency"
}

// --- the review, as data (Task 19; the web's `receiptState.ts`) ---

/** An item a line can be attached to: the item the screen was opened from, or a duplicate. */
@Serializable
data class ReceiptMatch(
    val id: String,
    val name: String,
    val path: List<PathEntry>,
)

@Serializable
sealed interface Saved {
    @Serializable
    @SerialName("no")
    data object No : Saved

    @Serializable
    @SerialName("yes")
    data object Yes : Saved

    @Serializable
    @SerialName("error")
    data class Failed(
        val error: String,
    ) : Saved
}

@Serializable
data class ReceiptRow(
    val line: ReceiptLine,
    val ticked: Boolean,
    val name: String,
    val quantity: Int,
    val unitPriceMinor: Long?,
    /** The item this row attaches to; null creates a new item. */
    val attachTo: String?,
    /** What [attachTo] can be set to: the target or the duplicate. Null: only New item. */
    val match: ReceiptMatch?,
    val saved: Saved = Saved.No,
)

@Serializable
data class ReceiptHeader(
    val shop: String?,
    val purchasedOn: LocalDate?,
    val currency: String?,
    val totalMinor: Long?,
)

@Serializable
data class ReceiptReview(
    val header: ReceiptHeader,
    val parentId: String?,
    val keep: Boolean,
    val rows: List<ReceiptRow>,
    val receiptId: String?,
    val source: ReceiptSource,
    val defaultWarrantyMonths: Int,
)

/** Ticked as the answer says; the target attaches to its item, a duplicate when the API says so. */
fun initialReview(
    answer: ReceiptAnswer,
    source: ReceiptSource,
    item: ReceiptMatch?,
    parentId: String?,
    defaultWarrantyMonths: Int,
): ReceiptReview {
    val rows =
        answer.lines.map { line ->
            val dup = line.duplicate
            val match =
                when {
                    line.target && item != null -> item
                    dup == null -> null
                    else -> ReceiptMatch(dup.id, dup.name, dup.path)
                }
            val attach = (line.target && item != null) || (line.attachDefault && dup != null)
            ReceiptRow(
                line = line,
                ticked = line.offered && line.ticked,
                name = line.name,
                quantity = maxOf(1, line.quantity),
                unitPriceMinor = line.unitPriceMinor,
                attachTo = if (attach && match != null) match.id else null,
                match = match,
            )
        }
    return ReceiptReview(
        header = ReceiptHeader(answer.shop, answer.purchasedOn, answer.currency, answer.totalMinor),
        parentId = parentId,
        keep = true,
        rows = rows,
        receiptId = null,
        source = source,
        defaultWarrantyMonths = defaultWarrantyMonths,
    )
}

sealed interface ReceiptStep {
    data object Upload : ReceiptStep

    data class Create(
        val row: Int,
    ) : ReceiptStep

    data class Attach(
        val row: Int,
        val itemId: String,
    ) : ReceiptStep
}

/** The rows still to write: ticked, not yet saved. */
private fun pending(r: ReceiptReview): List<Int> =
    r.rows.indices.filter { r.rows[it].ticked && r.rows[it].saved != Saved.Yes }

/**
 * The writes a Save makes, in order. The receipt goes up first and once -- only when it is kept and something
 * is still to be written -- so every purchase can carry its id; then each ticked, unsaved row top to bottom. A
 * row already saved is never in the plan again, which is what makes Retry a retry and not a second item.
 */
fun planSave(r: ReceiptReview): List<ReceiptStep> {
    val rows = pending(r)
    val steps = mutableListOf<ReceiptStep>()
    if (r.keep && r.receiptId == null && rows.isNotEmpty()) steps += ReceiptStep.Upload
    for (i in rows) {
        val to = r.rows[i].attachTo
        steps += if (to == null) ReceiptStep.Create(i) else ReceiptStep.Attach(i, to)
    }
    return steps
}

/** A term printed on the document as the server read it, else the default from the header's date. */
fun rowWarranty(
    r: ReceiptReview,
    row: ReceiptRow,
): Warranty? {
    val stated = row.line.warranty
    if (stated != null && stated.source == WarrantySource.DOCUMENT) return stated
    return defaultWarranty(r.header.purchasedOn, r.defaultWarrantyMonths)
}

/** The whole purchase for one row: the unit price, the header, the warranty, the kept receipt. */
fun purchaseFor(
    r: ReceiptReview,
    row: ReceiptRow,
    receiptId: String?,
): PurchaseWrite {
    val w = rowWarranty(r, row)
    return PurchaseWrite(
        priceMinor = row.unitPriceMinor,
        currency = r.header.currency,
        purchasedOn = r.header.purchasedOn,
        shop = r.header.shop,
        warrantyUntil = w?.until,
        warrantySource = w?.source,
        receiptId = if (r.keep) receiptId else null,
    )
}

sealed interface StepResult {
    data class Ok(
        val id: String? = null,
    ) : StepResult

    data class Failed(
        val error: String,
        val stop: Boolean,
    ) : StepResult
}

/** `error` on a row the item limit stopped before it was tried. */
const val RECEIPT_LIMIT_ERROR: String = "limit"

/** One step's answer, folded in. A `stop` (the item limit) marks every row still pending. */
fun applyResult(
    r: ReceiptReview,
    step: ReceiptStep,
    result: StepResult,
): ReceiptReview {
    if (step is ReceiptStep.Upload) {
        return when (result) {
            is StepResult.Ok -> r.copy(receiptId = result.id)
            is StepResult.Failed -> {
                val failed = pending(r).toSet()
                r.copy(
                    rows =
                        r.rows.mapIndexed { i, row ->
                            if (i in failed) row.copy(saved = Saved.Failed(result.error)) else row
                        },
                )
            }
        }
    }
    val index = if (step is ReceiptStep.Create) step.row else (step as ReceiptStep.Attach).row
    val later = if (result is StepResult.Failed && result.stop) pending(r).toSet() else emptySet()
    return r.copy(
        rows =
            r.rows.mapIndexed { i, row ->
                when {
                    i == index ->
                        row.copy(saved = if (result is StepResult.Failed) Saved.Failed(result.error) else Saved.Yes)
                    i in later -> row.copy(saved = Saved.Failed(RECEIPT_LIMIT_ERROR))
                    else -> row
                }
            },
    )
}

/** Rows ticked and not yet written: what Save counts and what leaving would lose. */
fun unsavedCount(r: ReceiptReview): Int = pending(r).size

/** A stored purchase as the whole write that keeps it: every field but the URL. */
fun purchaseWriteOf(p: Purchase?): PurchaseWrite =
    if (p == null) {
        PurchaseWrite()
    } else {
        PurchaseWrite(
            priceMinor = p.priceMinor,
            currency = p.currency,
            purchasedOn = p.purchasedOn,
            shop = p.shop,
            warrantyUntil = p.warrantyUntil,
            warrantySource = p.warrantySource,
            receiptId = p.receiptId,
        )
    }

// --- the Purchase section's form (Task 22; the web's `purchaseForm.ts`) ---

/** The form as text, the way it is typed. Dates are `YYYY-MM-DD`. */
data class PurchaseDraft(
    val price: String = "",
    val currency: String = CURRENCIES.first(),
    val date: String = "",
    val shop: String = "",
    val warrantyUntil: String = "",
    /** Where [warrantyUntil] came from; `manual` once a person typed it. */
    val warrantySource: WarrantySource? = null,
    val receiptId: String? = null,
)

fun draftOf(p: Purchase?): PurchaseDraft {
    val cur = p?.currency ?: CURRENCIES.first()
    return PurchaseDraft(
        price = minorToText(p?.priceMinor, cur),
        currency = cur,
        date = p?.purchasedOn?.toString().orEmpty(),
        shop = p?.shop.orEmpty(),
        warrantyUntil = p?.warrantyUntil?.toString().orEmpty(),
        warrantySource = p?.warrantySource,
        receiptId = p?.receiptId,
    )
}

private fun dateOf(text: String): LocalDate? = runCatching { LocalDate.parse(text.trim()) }.getOrNull()

/** A date entered with no warranty set (or only a default one): the inventory's default from it. */
fun withDate(
    d: PurchaseDraft,
    date: String,
    months: Int,
): PurchaseDraft {
    val next = d.copy(date = date)
    if (d.warrantyUntil.isNotEmpty() && d.warrantySource != WarrantySource.DEFAULT) return next
    val w = defaultWarranty(dateOf(date), months)
    return next.copy(warrantyUntil = w?.until?.toString().orEmpty(), warrantySource = w?.source)
}

/** The warranty typed by hand: its source is `manual`, and empty clears both. */
fun withWarranty(
    d: PurchaseDraft,
    until: String,
): PurchaseDraft = d.copy(warrantyUntil = until, warrantySource = if (until.isEmpty()) null else WarrantySource.MANUAL)

/** The whole write, or null while the price is not an amount or a date is not a date. */
fun writeOf(d: PurchaseDraft): PurchaseWrite? {
    val price =
        when (val a = textToMinor(d.price, d.currency)) {
            Amount.Invalid -> return null
            Amount.Empty -> null
            is Amount.Minor -> a.value
        }
    val date = if (d.date.isBlank()) null else dateOf(d.date) ?: return null
    val until = if (d.warrantyUntil.isBlank()) null else dateOf(d.warrantyUntil) ?: return null
    return PurchaseWrite(
        priceMinor = price,
        currency = if (price == null) null else d.currency,
        purchasedOn = date,
        shop = d.shop.trim().ifEmpty { null },
        warrantyUntil = until,
        warrantySource = if (until == null) null else d.warrantySource ?: WarrantySource.MANUAL,
        receiptId = d.receiptId,
    )
}
