package com.taldro.app.vm

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.platform.HomeSort
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * The two sorts #167 adds (parity row H8a), over one fixed list, in the place they are actually decided:
 * `HomeViewModel.sorted`. A comparator is a pure function of the loaded page and needs neither a server nor a
 * device to be pinned, and every case here is a list somebody could have on Home.
 */
@OptIn(ExperimentalTime::class)
class HomeSortTest {
    private val t0 = Instant.parse("2026-09-01T00:00:00Z")

    private fun item(
        name: String,
        number: String? = null,
        quantity: Int = 1,
    ) = ItemDto(
        childCount = 0L,
        createdAt = t0,
        description = "",
        id = "itm-$name",
        inventoryId = "inv-1",
        name = name,
        number = number,
        properties = emptyMap(),
        quantity = quantity,
        tags = emptyList(),
        updatedAt = t0,
    )

    private fun names(
        items: List<ItemDto>,
        sort: HomeSort,
    ) = sorted(items, sort).map { it.name }

    /**
     * **MUST-RUN mutation MH1.** The counter's own numbers are zero-padded, so a TEXT comparison agrees with a
     * numeric one for those and only for those. A custom number is any text the API accepts, and `9` and `10`
     * are both legal — as text, `10` sorts first, which is exactly wrong for the one person this sort exists
     * for: somebody matching a shelf against a printed run of labels.
     *
     * MUTATION: compare the numbers as strings (`thenBy { it.number.orEmpty() }`) -> `nine` and `ten` swap and
     * this fails. The padded pair still passes under it, which is why both are in the same list.
     */
    @Test
    fun number_orders_by_the_digits_and_not_by_the_text() {
        val items =
            listOf(
                item("ten", number = "10"),
                item("forty-two", number = "000-042"),
                item("nine", number = "9"),
                item("four", number = "000-004"),
            )

        assertEquals(listOf("four", "forty-two", "nine", "ten"), names(items, HomeSort.NUMBER))
    }

    /** Unnumbered LAST, never first: an item with no number is not "before `000-000`" (the web's own words). */
    @Test
    fun number_puts_the_unnumbered_last() {
        val items =
            listOf(
                item("blank", number = ""),
                item("none"),
                item("four", number = "000-004"),
            )

        assertEquals(listOf("four", "blank", "none"), names(items, HomeSort.NUMBER))
    }

    /**
     * **MUST-RUN mutation MH2.** Most of a thing first: "how many of these have I got" is the question.
     * MUTATION: `compareBy { it.quantity }` instead of `compareByDescending` -> the list comes back inverted
     * and this fails.
     */
    @Test
    fun quantity_counts_down_and_breaks_its_ties_by_name() {
        val items =
            listOf(
                item("screws", quantity = 3),
                item("anvil", quantity = 1),
                item("nails", quantity = 40),
                item("brush", quantity = 1),
            )

        assertEquals(listOf("nails", "screws", "anvil", "brush"), names(items, HomeSort.QUANTITY))
    }

    /** The three that were here before are untouched by the two that were added. */
    @Test
    fun the_three_shared_sorts_are_what_they_were() {
        val items = listOf(item("Beta"), item("alpha"), item("Gamma"))

        assertEquals(listOf("alpha", "Beta", "Gamma"), names(items, HomeSort.NAME))
        assertEquals(listOf("Beta", "alpha", "Gamma"), names(items, HomeSort.ADDED), "the server's own order")
    }

    /** Every sort the menu offers has a comparator: a value with no arm would fall out of the `when`. */
    @Test
    fun every_sort_the_menu_offers_orders_the_list() {
        val items = listOf(item("b", number = "2", quantity = 2), item("a", number = "1", quantity = 1))

        HomeSort.entries.forEach { sort ->
            assertEquals(2, sorted(items, sort).size, "${sort.wire} lost or duplicated an item")
        }
    }

    /**
     * Parity #3: **Name A–Z** in the web's `localeCompare` order, so an umlaut sorts with its base letter.
     *
     * MUTATION (MS1): `HomeSort.NAME -> items.sortedBy { it.name.lowercase() }` -> `Äxte` and `Ölkanne` land
     * after `Zange` (their code points are above `z`) and this fails. Browse's **Name A–Z** delegates here.
     */
    @Test
    fun name_folds_diacritics_like_the_web() {
        val items = listOf(item("Zange"), item("Ölkanne"), item("apfel"), item("Äxte"))
        assertEquals(listOf("apfel", "Äxte", "Ölkanne", "Zange"), names(items, HomeSort.NAME))
    }
}
