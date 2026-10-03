package com.taldro.app.vm

import com.taldro.app.api.generated.models.Warranty
import com.taldro.app.api.generated.models.WarrantySource
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Warranty ends (#377, Decided question 12): THE shared table, written literally here, in the web's
 * `warranty.test.ts` and in the API's `receipt_pure.rs`. The same calendar date `months` later, the day clamped
 * to the target month's length.
 * Mutation: drop the `minOf(on.day, …)` clamp -> `LocalDate(2024, 2, 31)` throws on the first row.
 */
class WarrantyTest {
    @Test
    fun the_shared_table() {
        val table =
            listOf(
                Triple("2024-01-31", 1, "2024-02-29"),
                Triple("2023-01-31", 1, "2023-02-28"),
                Triple("2024-02-29", 12, "2025-02-28"),
                Triple("2026-03-15", 24, "2028-03-15"),
                Triple("2026-11-30", 3, "2027-02-28"),
                Triple("2026-12-01", 1, "2027-01-01"),
            )
        table.forEach { (on, months, end) ->
            assertEquals(LocalDate.parse(end), warrantyEnd(LocalDate.parse(on), months), "$on + $months")
        }
    }

    @Test
    fun the_default_needs_a_date_and_a_term() {
        assertEquals(
            Warranty(WarrantySource.DEFAULT, LocalDate(2028, 10, 3)),
            defaultWarranty(LocalDate(2026, 10, 3), 24),
        )
        assertNull(defaultWarranty(null, 24))
        assertNull(defaultWarranty(LocalDate(2026, 10, 3), 0))
    }

    /** The web's `money.test.ts` cases: a yen price is never a hundred times off. */
    @Test
    fun amounts_typed_and_shown() {
        assertEquals(Amount.Minor(8_999), textToMinor("89,99", "EUR"))
        assertEquals(Amount.Minor(8_999), textToMinor("89.99", "EUR"))
        assertEquals(Amount.Minor(129_900), textToMinor("1.299,00", "EUR"))
        assertEquals(Amount.Minor(8_900), textToMinor("89", "EUR"))
        assertEquals(Amount.Minor(1_299), textToMinor("1.299", "JPY"))
        assertEquals(Amount.Empty, textToMinor("  ", "EUR"))
        assertEquals(Amount.Invalid, textToMinor("abc", "EUR"))
        assertEquals("89.99", minorToText(8_999, "EUR"))
        assertEquals("1299", minorToText(1_299, "JPY"))
        assertEquals("89.99 EUR", formatMoney(8_999, "EUR"))
    }
}
