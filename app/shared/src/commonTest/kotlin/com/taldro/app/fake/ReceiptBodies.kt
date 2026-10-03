package com.taldro.app.fake

import com.taldro.app.api.generated.models.DuplicateMatch
import com.taldro.app.api.generated.models.DuplicateSignal
import com.taldro.app.api.generated.models.LineKind
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.api.generated.models.Receipt
import com.taldro.app.api.generated.models.ReceiptAnswer
import com.taldro.app.api.generated.models.ReceiptDocument
import com.taldro.app.api.generated.models.ReceiptLine
import com.taldro.app.api.generated.models.Warranty
import com.taldro.app.api.generated.models.WarrantySource
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.time.Instant

/**
 * The web's receipt fixture (`ui/web/test/fixtures.ts`), in Kotlin: a German receipt of five lines -- two
 * items, one of them already in the inventory, a consumable, food and a deposit. Built from the generated
 * models, so a field the contract adds stops this compiling.
 */
object ReceiptBodies {
    private val json = Json { explicitNulls = false }

    private val AT = Instant.parse("2026-10-01T12:00:00Z")

    val DUP: DuplicateMatch =
        DuplicateMatch(
            childCount = 0,
            createdAt = AT,
            description = "",
            id = "dup-1",
            inventoryId = "inv",
            name = "Bohrmaschine",
            properties = emptyMap(),
            quantity = 1,
            tags = emptyList(),
            updatedAt = AT,
            addOffer = true,
            path = listOf(PathEntry("g", "Garage"), PathEntry("r", "Regal A")),
            signal = DuplicateSignal.NAME,
        )

    @Suppress("LongParameterList")
    fun line(
        name: String,
        kind: LineKind = LineKind.ITEM,
        quantity: Int = 1,
        unit: Long? = 1_000,
        offered: Boolean = kind == LineKind.ITEM || kind == LineKind.CONSUMABLE,
        ticked: Boolean = kind == LineKind.ITEM,
        warranty: Warranty? = null,
        duplicate: DuplicateMatch? = null,
        target: Boolean = false,
        attachDefault: Boolean = false,
    ): ReceiptLine =
        ReceiptLine(
            attachDefault = attachDefault,
            kind = kind,
            name = name,
            offered = offered,
            properties = emptyMap(),
            quantity = quantity,
            target = target,
            ticked = ticked,
            duplicate = duplicate,
            lineTotalMinor = unit?.let { it * quantity },
            unitPriceMinor = unit,
            warranty = warranty,
        )

    fun answer(
        lines: List<ReceiptLine> = germanLines(),
        totalsAgree: Boolean = true,
        document: ReceiptDocument = ReceiptDocument.RECEIPT,
        purchasedOn: LocalDate? = LocalDate(2026, 10, 3),
        currency: String? = "EUR",
    ): ReceiptAnswer =
        ReceiptAnswer(
            actions = 1,
            document = document,
            generic = false,
            lines = lines,
            model = "fake",
            more = false,
            totalsAgree = totalsAgree,
            currency = currency,
            purchasedOn = purchasedOn,
            shop = "Baumarkt Nord",
            totalMinor = 15_497,
        )

    fun germanLines(): List<ReceiptLine> =
        listOf(
            line(
                "Akku-Bohrschrauber",
                unit = 8_999,
                warranty = Warranty(WarrantySource.DOCUMENT, LocalDate(2029, 10, 3)),
            ),
            line("Bohrmaschine", unit = 4_999, duplicate = DUP, attachDefault = true),
            line("Schrauben 4x40", kind = LineKind.CONSUMABLE, quantity = 2, unit = 349),
            line("Brezel", kind = LineKind.FOOD, unit = 120),
            line("Pfand", kind = LineKind.DEPOSIT, unit = 25),
        )

    fun answerJson(answer: ReceiptAnswer = answer()): JsonElement =
        json.encodeToJsonElement(ReceiptAnswer.serializer(), answer)

    fun receiptJson(
        id: String = "rcpt-1",
        inv: String = "inv",
    ): JsonElement =
        json.encodeToJsonElement(
            Receipt.serializer(),
            Receipt(
                createdAt = AT,
                documentKind = "pdf",
                documentUrl = "/api/v1/inventories/$inv/receipts/$id/document",
                id = id,
                mime = "application/pdf",
                propertySize = 1_234,
            ),
        )
}
