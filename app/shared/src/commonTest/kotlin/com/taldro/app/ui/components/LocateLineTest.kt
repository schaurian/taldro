package com.taldro.app.ui.components

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.index.IndexState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/**
 * The locate line's four states (redesign spec 3.1, 4.3), asserted directly rather than watched on a screen.
 *
 * The states exist because the index is an accelerator and never truth: it covers the active inventory only, it
 * holds no trashed items, it is capped at 5000, it is Empty until it builds and `force_no_index` switches it
 * off entirely. A design that makes ancestry the headline has to render those degradations as words — or as a
 * deliberate nothing — rather than as a blank line nobody can tell from a bug.
 */
class LocateLineTest {
    private val chain = listOf(PathEntry("a", "Shelf B"), PathEntry("b", "Bin 4"))
    private val ready = IndexState.Ready(Instant.fromEpochSeconds(0), 10)

    @Test
    fun an_indexed_item_with_ancestors_reads_root_first_with_the_breadcrumb_separator() {
        assertEquals(
            LocateLine.Chain("Shelf B › Bin 4"),
            locateLineOf(state = ready, indexed = true, path = chain),
        )
    }

    @Test
    fun an_indexed_item_with_no_ancestors_says_top_level_in_words() {
        assertEquals(LocateLine.TopLevel, locateLineOf(state = ready, indexed = true, path = emptyList()))
    }

    /**
     * The distinction the whole type exists for. An empty path means "at the top level" for an item the index
     * HAS and "no answer" for one it has not, and the two must not render the same: one is a fact about the
     * item, the other a fact about the index.
     */
    @Test
    fun an_item_the_index_has_not_got_says_nothing_rather_than_top_level() {
        assertEquals(LocateLine.Unknown, locateLineOf(state = ready, indexed = false, path = emptyList()))
    }

    @Test
    fun a_building_index_draws_a_skeleton_so_the_row_does_not_jump_when_the_chain_lands() {
        assertEquals(LocateLine.Building, locateLineOf(state = IndexState.Empty, indexed = false, path = chain))
        assertEquals(
            LocateLine.Building,
            locateLineOf(state = IndexState.Loading(2), indexed = false, path = emptyList()),
        )
    }

    /**
     * `force_no_index` means the index will never answer for anybody, so a skeleton there is a promise the app
     * cannot keep — a screen of grey bars waiting for a build that is not running.
     */
    @Test
    fun force_no_index_says_nothing_rather_than_leaving_every_row_waiting() {
        assertEquals(LocateLine.Unknown, locateLineOf(state = IndexState.Disabled, indexed = true, path = chain))
    }

    /** A capped index is still a working index for the entries it holds (5.5). */
    @Test
    fun a_partial_index_still_answers_for_what_it_holds() {
        val partial = IndexState.Partial(Instant.fromEpochSeconds(0), 5000)
        assertEquals(LocateLine.Chain("Shelf B › Bin 4"), locateLineOf(partial, indexed = true, path = chain))
    }

    // --- the meta line: numbers with the words that say what they count (3.1) ---

    @Test
    fun the_meta_line_names_what_every_number_counts() {
        assertEquals(
            "7 inside · 3× · #wrench #vice +2",
            metaLine(item(childCount = 7, quantity = 3, tags = listOf("wrench", "vice", "a", "b"))),
        )
    }

    @Test
    fun a_plain_single_item_has_no_meta_line_at_all() {
        assertEquals("", metaLine(item()))
    }

    @Test
    fun one_of_each_is_printed_without_an_overflow_count() {
        assertEquals("1 inside · #wrench", metaLine(item(childCount = 1, tags = listOf("wrench"))))
    }

    private fun item(
        childCount: Long = 0,
        quantity: Int = 1,
        tags: List<String> = emptyList(),
    ) = ItemDto(
        childCount = childCount,
        createdAt = Instant.fromEpochSeconds(0),
        description = "",
        id = "itm-1",
        inventoryId = "inv-1",
        name = "Thing",
        properties = emptyMap(),
        quantity = quantity,
        tags = tags,
        updatedAt = Instant.fromEpochSeconds(0),
    )
}
