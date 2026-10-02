package com.taldro.app.vm

import com.taldro.app.api.generated.models.DuplicateSignal
import com.taldro.app.api.generated.models.PathEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * Android says exactly the web's words (#378): every entry of `ui/web/src/routes/items/duplicateCopy.ts`,
 * character for character. Mutation (MAA3): change `DuplicateCopy.MAYBE` alone -> the `dup.maybe` row fails.
 */
class DuplicateCopyMappingTest {
    private val path = listOf(PathEntry("1", "Garage"), PathEntry("2", "Regal A"))

    private fun words(): List<String> =
        listOf(
            DuplicateCopy.SAME,
            DuplicateCopy.PRODUCT,
            DuplicateCopy.MAYBE,
            DuplicateCopy.OPEN,
            DuplicateCopy.DISMISS,
            DuplicateCopy.UNDO,
            DuplicateCopy.where("Bohrmaschine", path),
            DuplicateCopy.where("Bohrmaschine", emptyList()),
            DuplicateCopy.add(1),
            DuplicateCopy.add(12),
            DuplicateCopy.added("Bohrmaschine"),
            DuplicateCopy.undone("Bohrmaschine"),
            DuplicateCopy.addFailed("Bohrmaschine"),
            DuplicateCopy.undoFailed("Bohrmaschine"),
        ) + DuplicateSignal.entries.map(DuplicateCopy::lead)

    @Test
    fun every_word_is_the_web_s_word() {
        assertEquals("You already have this:", DuplicateCopy.SAME) // dup.same
        assertEquals("You already have one of these:", DuplicateCopy.PRODUCT) // dup.product
        assertEquals("You may already have this:", DuplicateCopy.MAYBE) // dup.maybe
        assertEquals("Bohrmaschine, in Garage › Regal A", DuplicateCopy.where("Bohrmaschine", path)) // dup.where
        assertEquals("Bohrmaschine", DuplicateCopy.where("Bohrmaschine", emptyList()))
        assertEquals("Open", DuplicateCopy.OPEN) // dup.open
        assertEquals("Add 1 to it", DuplicateCopy.add(1)) // dup.add
        assertEquals("Add 12 to it", DuplicateCopy.add(12))
        assertEquals("Not the same", DuplicateCopy.DISMISS) // dup.dismiss
        assertEquals("Added to Bohrmaschine", DuplicateCopy.added("Bohrmaschine")) // dup.added
        assertEquals("Undo", DuplicateCopy.UNDO) // dup.undo
        assertEquals("Bohrmaschine is back as it was", DuplicateCopy.undone("Bohrmaschine")) // dup.undone
        assertEquals( // dup.addFailed
            "Could not add to Bohrmaschine. Nothing was changed.",
            DuplicateCopy.addFailed("Bohrmaschine"),
        )
        assertEquals( // dup.undoFailed
            "Could not undo. Bohrmaschine keeps the new quantity.",
            DuplicateCopy.undoFailed("Bohrmaschine"),
        )
    }

    /** `dupLead`: tag, serial -> same; barcode -> product; name, meaning -> maybe. */
    @Test
    fun the_lead_follows_the_signal() {
        assertEquals(DuplicateCopy.SAME, DuplicateCopy.lead(DuplicateSignal.TAG))
        assertEquals(DuplicateCopy.SAME, DuplicateCopy.lead(DuplicateSignal.SERIAL))
        assertEquals(DuplicateCopy.PRODUCT, DuplicateCopy.lead(DuplicateSignal.BARCODE))
        assertEquals(DuplicateCopy.MAYBE, DuplicateCopy.lead(DuplicateSignal.NAME))
        assertEquals(DuplicateCopy.MAYBE, DuplicateCopy.lead(DuplicateSignal.MEANING))
    }

    @Suppress("FunctionNaming") // "AI" is the word the test is about.
    @Test
    fun nothing_about_duplicates_says_AI() {
        val ai = Regex("\\bAI\\b")
        words().forEach { assertFalse(ai.containsMatchIn(it), "'$it' says AI") }
        AddedLine.Phase.entries.forEach { phase ->
            val text = AddedLine(2, phase).text("Bohrmaschine")
            assertFalse(ai.containsMatchIn(text), "'$text' says AI")
        }
    }
}
