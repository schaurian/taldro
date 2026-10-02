package com.taldro.app.vm

import com.taldro.app.api.generated.models.DuplicateSignal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The pure state of #378, the web's `duplicateState.ts` rule for rule. */
class DuplicatesTest {
    private val drill = duplicateProbe("Bohrmaschine", "", emptyMap(), emptyList(), null)!!

    /** Mutation (MAA4): `visibleMatches` ignores `dismissed` -> the dismissed row comes back. */
    @Test
    fun a_dismissed_row_stays_dismissed() {
        val answer =
            DuplicateAnswerFor(
                drill,
                listOf(dupMatch(DuplicateSignal.NAME, id = "a"), dupMatch(DuplicateSignal.NAME, id = "b")),
            )
        assertEquals(listOf("b"), visibleMatches(answer, drill, setOf("a")).map { it.id })
        assertEquals(listOf("a", "b"), visibleMatches(answer, drill, emptySet()).map { it.id })
    }

    /** Mutation (MW3's twin): `visibleMatches` ignores the answer's probe -> the row for other words shows. */
    @Test
    fun an_answer_to_other_words_shows_nothing() {
        val answer = DuplicateAnswerFor(drill, listOf(dupMatch(DuplicateSignal.NAME)))
        val now = duplicateProbe("Bohrmaschinen", "", emptyMap(), emptyList(), null)
        assertEquals(emptyList(), visibleMatches(answer, now, emptySet()))
        assertEquals(emptyList(), visibleMatches(answer, null, emptySet()))
        assertEquals(emptyList(), visibleMatches(null, drill, emptySet()))
    }

    @Test
    fun add_count_needs_the_offer_and_a_quantity() {
        assertNull(addCount(dupMatch(DuplicateSignal.NAME, addOffer = false), 3))
        assertNull(addCount(dupMatch(DuplicateSignal.NAME), 0))
        assertEquals(3, addCount(dupMatch(DuplicateSignal.NAME), 3))
    }

    @Test
    fun a_short_name_asks_nothing_unless_a_tag_or_number_does() {
        assertNull(duplicateProbe("Bo", "", emptyMap(), emptyList(), null))
        assertNotNull(duplicateProbe("Bo", "", emptyMap(), listOf("t1"), null))
        assertEquals(listOf("t1", "042"), duplicateProbe("Bo", "", emptyMap(), listOf("t1"), " 042 ")!!.tags)
        assertEquals(listOf("042"), duplicateProbe("Bo", "", emptyMap(), listOf("042"), "042")!!.tags)
        assertEquals("Bohrmaschine", duplicateProbe("  Bohrmaschine ", " ", emptyMap(), emptyList(), null)!!.name)
    }
}
