package com.taldro.app.vm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * THE wording table of receipt intake (#377), copied character for character from the web's
 * `ui/web/src/routes/receipts/receiptCopy.ts` (`RECEIPT_WORDS`), entry for entry and in its order.
 *
 * Android writes no wording of its own (plan Decided question 3): a string changes in the web's table first and
 * here in the same wave. A map and not loose assertions, so an id added on one side and forgotten on the other is
 * a failing map rather than a silent gap.
 * Mutation (MAA4): change `ReceiptCopy.KEEP` alone -> the `receipt.keep` entry fails.
 */
class ReceiptCopyMappingTest {
    @Test
    @Suppress("LongMethod") // The table, entry for entry: splitting it would hide a missing id.
    fun every_word_is_the_web_s_word() {
        assertEquals(
            linkedMapOf(
                "receipt.entry" to "AI read a receipt",
                "receipt.entryItem" to "AI add receipt",
                "receipt.entryHere" to "AI add from receipt here",
                "receipt.mode" to "Receipt (AI)",
                "receipt.share" to "Read receipt (AI)",
                "receipt.read" to "Read with AI",
                "receipt.tryAgain" to "Try again (AI)",
                "receipt.privacy" to
                    "The whole receipt is sent to the AI provider, including what is printed on it, " +
                    "such as your card's last digits.",
                "receipt.long" to "Fit the shop, the date and the lines you want.",
                "receipt.pick" to "Choose a photo or PDF",
                "receipt.paste" to "Paste the text",
                "receipt.pasteHint" to "An order confirmation, copied from the email.",
                "receipt.waiting" to "Reading the receipt… up to a minute.",
                "receipt.stopped" to "Stopped. If the receipt had already reached the AI, the action is used.",
                "receipt.shop" to "Shop",
                "receipt.date" to "Date",
                "receipt.currency" to "Currency",
                "receipt.total" to "Total",
                "receipt.askDate" to "When was this bought?",
                "receipt.askCurrency" to "Which currency?",
                "receipt.goesIn" to "Goes in",
                "receipt.notAdded" to "Not added ({n})",
                "receipt.itIs" to "It is: {name}, in {path}",
                "receipt.itIsTop" to "It is: {name}",
                "receipt.newItem" to "New item",
                "receipt.keep" to "Keep the receipt",
                "receipt.keepHint" to "Editors and owners of this inventory can open it.",
                "receipt.totals" to "The lines don't add up to the total — check the prices.",
                "receipt.more" to "Only the first {n} lines were read.",
                "receipt.nothing" to "Nothing here to add: food, deposits and services are left out.",
                "receipt.notReceipt" to "This does not look like a receipt or an order confirmation.",
                "receipt.attachAnyway" to "Attach as receipt anyway",
                "receipt.headerOnly" to "Shop, date and total were read. Lines are not read from photos yet.",
                "receipt.failed" to "No receipt read this time.",
                "receipt.byHand" to "Add by hand",
                "receipt.noText" to "This PDF is a scan. Photograph the receipt instead.",
                "receipt.save" to "Save {n}",
                "receipt.saved" to "Saved",
                "receipt.notSaved" to "Not saved: {reason}",
                "receipt.retry" to "Retry",
                "receipt.limit" to "The item limit is reached. The rest were not saved.",
                "receipt.discard" to "Discard this receipt? The AI action is already used.",
                "receipt.discardYes" to "Discard",
                "receipt.keepEditing" to "Keep editing",
                "receipt.whichInventory" to "Which inventory?",
                "purchase.title" to "Purchase",
                "purchase.add" to "Add purchase details",
                "purchase.price" to "Price",
                "purchase.date" to "Purchase date",
                "purchase.shop" to "Shop",
                "purchase.warrantyUntil" to "Warranty until",
                "purchase.warranty" to "Warranty until {date}",
                "purchase.warrantyDefault" to "default",
                "purchase.warrantyDocument" to "from the receipt",
                "purchase.receipt" to "Receipt",
                "purchase.attach" to "Attach receipt",
                "purchase.deleteReceipt" to "Delete receipt",
                "purchase.deleteConfirm" to "Delete the receipt? The purchase details stay.",
                "purchase.defaultWarranty" to "Default warranty",
                "purchase.months" to "{n} months",
                "purchase.year" to "1 year",
                "purchase.years" to "{n} years",
                "purchase.none" to "None",
                "purchase.defaultHint" to "Used when a receipt states no warranty.",
                "receipt.title" to "Receipt",
                "receipt.back" to "Back",
                "receipt.name" to "Name",
                "receipt.quantity" to "Quantity",
                "receipt.unitPrice" to "Unit price",
                "receipt.add" to "Add {name}",
                "receipt.lines" to "Lines on the receipt",
                "receipt.importMissed" to "{n} receipts could not be attached.",
                "purchase.currency" to "Currency",
                "purchase.edit" to "Edit purchase",
                "purchase.save" to "Save purchase",
                "purchase.cancel" to "Cancel",
                "purchase.remove" to "Remove purchase details",
                "purchase.receiptFile" to "Receipt file",
                "purchase.saveDefault" to "Save default warranty",
                "receipt.unavailable" to "Receipts aren't available on this server.",
                "receipt.kindUnavailable" to "This server doesn't read this kind of receipt.",
                "receipt.tooLarge" to "This file is too large to read.",
                "receipt.tooLong" to "This text is too long to read.",
                "receipt.wrongFile" to "Only a photo, a PDF or text can be read as a receipt.",
                "receipt.noInventory" to "There is no inventory you can add to.",
            ),
            RECEIPT_WORDS,
        )
        assertEquals(RECEIPT_WORDS.keys.toList(), WEB_ORDER)
    }

    /** The placeholders are filled as the web's `words()` fills them. */
    @Test
    fun the_sentences_with_a_number_or_a_name_read_as_on_the_web() {
        assertEquals("Not added (7)", ReceiptCopy.notAdded(7))
        assertEquals("It is: Bohrmaschine", ReceiptCopy.itIs("Bohrmaschine", emptyList()))
        assertEquals(
            "It is: Bohrmaschine, in Garage › Regal A",
            ReceiptCopy.itIs(
                "Bohrmaschine",
                listOf(
                    com.taldro.app.api.generated.models
                        .PathEntry("g", "Garage"),
                    com.taldro.app.api.generated.models
                        .PathEntry("r", "Regal A"),
                ),
            ),
        )
        assertEquals("Only the first 40 lines were read.", ReceiptCopy.more(40))
        assertEquals("Save 3", ReceiptCopy.save(3))
        assertEquals("Not saved: limit", ReceiptCopy.notSaved("limit"))
        assertEquals("Add Bohrmaschine", ReceiptCopy.add("Bohrmaschine"))
        assertEquals("2 receipts could not be attached.", ReceiptCopy.importMissed(2))
        assertEquals("Warranty until 3 Oct 2028", PurchaseCopy.warranty("3 Oct 2028"))
        // Review r1, #20: whole years read as years. Mutation: `term` = `months(months)` -> "2 years" fails.
        assertEquals("2 years", PurchaseCopy.term(24))
        assertEquals("1 year", PurchaseCopy.term(12))
        assertEquals("10 years", PurchaseCopy.term(120))
        assertEquals("6 months", PurchaseCopy.term(6))
        assertEquals("18 months", PurchaseCopy.term(18))
        assertEquals("None", PurchaseCopy.term(0))
        assertEquals(listOf(0, 6, 12, 24, 36, 48, 60, 72, 84, 96, 108, 120), PurchaseCopy.TERMS)
    }

    /**
     * The owner's rule of 2026-09-22 on receipts: every control that spends contains "AI", and these seven are
     * the web's `RECEIPT_SPENDING_IDS`.
     * Mutation: `ReceiptCopy.READ = "Read"` -> the AI assertion fails.
     */
    @Test
    fun spending_controls_say_ai() {
        assertEquals(
            listOf(
                "receipt.entry",
                "receipt.entryItem",
                "receipt.entryHere",
                "receipt.mode",
                "receipt.share",
                "receipt.read",
                "receipt.tryAgain",
            ),
            ReceiptCopy.SPENDING.keys.toList(),
        )
        ReceiptCopy.SPENDING.forEach { (id, text) ->
            assertTrue(Regex("\\bAI\\b").containsMatchIn(text), "$id does not say AI: $text")
            assertEquals(RECEIPT_WORDS[id], text)
        }
    }

    private companion object {
        val WEB_ORDER: List<String> =
            listOf(
                "receipt.entry",
                "receipt.entryItem",
                "receipt.entryHere",
                "receipt.mode",
                "receipt.share",
                "receipt.read",
                "receipt.tryAgain",
                "receipt.privacy",
                "receipt.long",
                "receipt.pick",
                "receipt.paste",
                "receipt.pasteHint",
                "receipt.waiting",
                "receipt.stopped",
                "receipt.shop",
                "receipt.date",
                "receipt.currency",
                "receipt.total",
                "receipt.askDate",
                "receipt.askCurrency",
                "receipt.goesIn",
                "receipt.notAdded",
                "receipt.itIs",
                "receipt.itIsTop",
                "receipt.newItem",
                "receipt.keep",
                "receipt.keepHint",
                "receipt.totals",
                "receipt.more",
                "receipt.nothing",
                "receipt.notReceipt",
                "receipt.attachAnyway",
                "receipt.headerOnly",
                "receipt.failed",
                "receipt.byHand",
                "receipt.noText",
                "receipt.save",
                "receipt.saved",
                "receipt.notSaved",
                "receipt.retry",
                "receipt.limit",
                "receipt.discard",
                "receipt.discardYes",
                "receipt.keepEditing",
                "receipt.whichInventory",
                "purchase.title",
                "purchase.add",
                "purchase.price",
                "purchase.date",
                "purchase.shop",
                "purchase.warrantyUntil",
                "purchase.warranty",
                "purchase.warrantyDefault",
                "purchase.warrantyDocument",
                "purchase.receipt",
                "purchase.attach",
                "purchase.deleteReceipt",
                "purchase.deleteConfirm",
                "purchase.defaultWarranty",
                "purchase.months",
                "purchase.year",
                "purchase.years",
                "purchase.none",
                "purchase.defaultHint",
                "receipt.title",
                "receipt.back",
                "receipt.name",
                "receipt.quantity",
                "receipt.unitPrice",
                "receipt.add",
                "receipt.lines",
                "receipt.importMissed",
                "purchase.currency",
                "purchase.edit",
                "purchase.save",
                "purchase.cancel",
                "purchase.remove",
                "purchase.receiptFile",
                "purchase.saveDefault",
                "receipt.unavailable",
                "receipt.kindUnavailable",
                "receipt.tooLarge",
                "receipt.tooLong",
                "receipt.wrongFile",
                "receipt.noInventory",
            )
    }
}
