package com.taldro.app.android

import com.taldro.app.api.generated.models.DuplicateMatch
import com.taldro.app.api.generated.models.DuplicateSignal
import com.taldro.app.api.generated.models.LineKind
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.api.generated.models.Purchase
import com.taldro.app.api.generated.models.ReceiptAnswer
import com.taldro.app.api.generated.models.ReceiptDocument
import com.taldro.app.api.generated.models.ReceiptInputs
import com.taldro.app.api.generated.models.ReceiptLine
import com.taldro.app.api.generated.models.ReceiptPhotoMode
import com.taldro.app.api.generated.models.ReceiptSource
import com.taldro.app.api.generated.models.Warranty
import com.taldro.app.api.generated.models.WarrantySource
import com.taldro.app.vm.ReceiptFacts
import com.taldro.app.vm.ReceiptPhase
import com.taldro.app.vm.ReceiptUiState
import com.taldro.app.vm.initialReview
import com.taldro.app.vm.minorToText
import kotlinx.datetime.LocalDate
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * A German receipt read (#377) for the Compose tests and the audit: two items -- one already in the inventory --
 * a consumable, food and a deposit. No view model, no server, no provider.
 */
@OptIn(ExperimentalTime::class)
object ReceiptSamples {
    private val at = Instant.parse("2026-10-01T12:00:00Z")

    val INPUTS = ReceiptInputs(maxLines = 40, pdf = true, photo = ReceiptPhotoMode.OFF, text = true)

    private val dup =
        DuplicateMatch(
            childCount = 0,
            createdAt = at,
            description = "",
            id = "dup-1",
            inventoryId = "inv",
            name = "Bohrmaschine",
            properties = emptyMap(),
            quantity = 1,
            tags = emptyList(),
            updatedAt = at,
            addOffer = true,
            path = listOf(PathEntry("g", "Garage")),
            signal = DuplicateSignal.NAME,
        )

    @Suppress("LongParameterList")
    private fun line(
        name: String,
        kind: LineKind,
        unit: Long,
        quantity: Int = 1,
        warranty: Warranty? = null,
        duplicate: DuplicateMatch? = null,
    ) = ReceiptLine(
        attachDefault = duplicate != null,
        kind = kind,
        name = name,
        offered = kind == LineKind.ITEM || kind == LineKind.CONSUMABLE,
        properties = emptyMap(),
        quantity = quantity,
        target = false,
        ticked = kind == LineKind.ITEM,
        duplicate = duplicate,
        lineTotalMinor = unit * quantity,
        unitPriceMinor = unit,
        warranty = warranty,
    )

    fun answer(totalsAgree: Boolean = true): ReceiptAnswer =
        ReceiptAnswer(
            actions = 1,
            document = ReceiptDocument.RECEIPT,
            generic = false,
            lines =
                listOf(
                    line(
                        "Akku-Bohrschrauber",
                        LineKind.ITEM,
                        8_999,
                        warranty = Warranty(WarrantySource.DOCUMENT, LocalDate(2029, 10, 3)),
                    ),
                    line("Bohrmaschine", LineKind.ITEM, 4_999, duplicate = dup),
                    line("Schrauben 4x40", LineKind.CONSUMABLE, 349, quantity = 2),
                    line("Brezel", LineKind.FOOD, 120),
                    line("Pfand", LineKind.DEPOSIT, 25),
                ),
            model = "fake",
            more = false,
            totalsAgree = totalsAgree,
            currency = "EUR",
            purchasedOn = LocalDate(2026, 10, 3),
            shop = "Baumarkt Nord",
            totalMinor = 15_497,
        )

    fun review(totalsAgree: Boolean = true): ReceiptUiState {
        val answer = answer(totalsAgree)
        val review =
            initialReview(answer, ReceiptSource(kind = ReceiptSource.Kind.PDF, base64 = "JVBERi0="), null, null, 24)
        return ReceiptUiState(
            phase = ReceiptPhase.Review,
            inputs = INPUTS,
            review = review,
            facts = ReceiptFacts(answer.document, totalsAgree, more = false, headerOnly = false),
            dateText = "2026-10-03",
            totalText = "154.97",
            priceTexts = review.rows.indices.associateWith { minorToText(review.rows[it].unitPriceMinor, "EUR") },
        )
    }

    fun choose(): ReceiptUiState = ReceiptUiState(phase = ReceiptPhase.Choose, inputs = INPUTS)

    val PURCHASE: Purchase =
        Purchase(
            currency = "EUR",
            priceMinor = 8_999,
            purchasedOn = LocalDate(2026, 10, 3),
            receiptId = "rcpt-1",
            receiptUrl = "/api/v1/inventories/inv/receipts/rcpt-1/document",
            shop = "Baumarkt Nord",
            warrantySource = WarrantySource.DOCUMENT,
            warrantyUntil = LocalDate(2029, 10, 3),
        )
}
