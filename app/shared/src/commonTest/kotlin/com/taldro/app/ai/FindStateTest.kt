package com.taldro.app.ai

import com.taldro.app.api.generated.models.AiDraft
import com.taldro.app.api.generated.models.FindAnswer
import com.taldro.app.api.generated.models.FindCandidate
import com.taldro.app.api.generated.models.FindMatch
import com.taldro.app.api.generated.models.PathEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

/**
 * `ui/web/src/ai/findState.test.ts`, case for case, on this client.
 *
 * The three states are one pure function so they can be pinned without a composition: what a screen draws for
 * an answer is a decision, and a decision that lives inside a `when` in a `@Composable` can only be tested by
 * photographing it.
 */
class FindStateTest {
    private val at = Instant.parse("2026-09-22T10:00:00Z")

    private fun candidate(
        id: String,
        name: String,
        score: Float,
        path: List<PathEntry> = emptyList(),
    ) = FindCandidate(
        childCount = 0,
        createdAt = at,
        description = "",
        id = id,
        inventoryId = "inv_1",
        name = name,
        properties = emptyMap(),
        quantity = 1,
        tags = emptyList(),
        updatedAt = at,
        path = path,
        score = score,
    )

    private fun draft(name: String) =
        AiDraft(
            confidence = 0.8,
            description = "",
            fromImage = emptyList(),
            generic = false,
            model = "claude-sonnet-5",
            name = name,
            properties = emptyMap(),
            tags = emptyList(),
        )

    private fun answer(
        candidates: List<FindCandidate>,
        sure: Boolean = false,
        matched: FindMatch = FindMatch.MEANING,
        draftName: String = "Bohrmaschine",
    ) = FindAnswer(candidates = candidates, draft = draft(draftName), matched = matched, sure = sure)

    /**
     * The confident answer NAMES one candidate and keeps the rest apart, because "the rest" is what **Not it?**
     * opens. The heading is the wording table's, not the component's.
     * Mutation: `others = answer.candidates` (the whole list, best included) -> the size assertion fails.
     */
    @Test
    fun a_sure_answer_names_the_best_and_holds_the_rest_apart() {
        val state =
            findState(
                answer(
                    candidates =
                        listOf(
                            candidate("itm_1", "Bohrmaschine", 0.71f),
                            candidate("itm_2", "Akkuschrauber", 0.52f),
                            candidate("itm_3", "Stichsäge", 0.44f),
                        ),
                    sure = true,
                ),
            )

        val sure = state as FindState.Sure
        assertEquals("Looks like: Bohrmaschine", sure.heading)
        assertEquals("itm_1", sure.best.id)
        assertEquals(listOf("itm_2", "itm_3"), sure.others.map { it.id })
    }

    /**
     * `sure` is the API's decision and is never recomputed here: it was measured against one model and one
     * inventory, and a second, unmeasured rule on the client would disagree the first time either moved. One
     * candidate above any floor a client might invent is still only a maybe when the server did not say sure.
     * Mutation: `if (answer.sure || answer.candidates.size == 1)` -> this reads `FindState.Sure` and fails.
     */
    @Test
    fun a_single_unsure_candidate_is_a_maybe_and_never_a_claim() {
        val state = findState(answer(candidates = listOf(candidate("itm_1", "Bohrmaschine", 0.93f))))

        val maybe = state as FindState.Maybe
        assertEquals("Could be one of these", maybe.heading)
        assertEquals(listOf("itm_1"), maybe.candidates.map { it.id })
        assertNull(maybe.note)
    }

    /**
     * The API's order stands. Its ranking is the only one measured, and `score` is comparable inside one answer
     * and meaningless between two -- so a second sort here would be a second ranking over a number the contract
     * says nothing comparable about.
     * **Mutation (ORDER): `candidates = answer.candidates.sortedByDescending { it.score }`** -> the list comes
     * back `itm_2, itm_1` and this fails. Nothing else in the suite asserts the order of an unsure answer.
     */
    @Test
    fun the_unsure_list_keeps_the_order_the_api_ranked_them_in() {
        val state =
            findState(
                answer(
                    candidates =
                        listOf(
                            candidate("itm_1", "Akkuschrauber", 0.41f),
                            candidate("itm_2", "Bohrmaschine", 0.88f),
                        ),
                ),
            )

        assertEquals(listOf("itm_1", "itm_2"), (state as FindState.Maybe).candidates.map { it.id })
    }

    /** `matched: words` means no embeddings here, so the answer is a guess and the surface says so. */
    @Test
    fun the_word_path_adds_the_note_that_says_it_is_a_guess() {
        val state =
            findState(
                answer(
                    candidates = listOf(candidate("itm_1", "Bohrmaschine", 0.016f)),
                    matched = FindMatch.WORDS,
                ),
            )

        assertEquals("This server matches on words only, so this is a guess.", (state as FindState.Maybe).note)
    }

    /** Nothing near: the empty panel NAMES what it looked for, so a bad photograph and a missing item differ. */
    @Test
    fun nothing_near_names_the_thing_it_looked_for() {
        val state = findState(answer(candidates = emptyList(), draftName = "Espressomaschine"))

        val none = state as FindState.None
        assertEquals("Nothing you have matches", none.heading)
        assertEquals("Nothing in this inventory is close to Espressomaschine.", none.body)
    }

    /**
     * The LIST decides, not the flag. `sure` over an empty list cannot happen; if it ever does, the honest
     * reading is "nothing", never a claim about an item that is not there.
     * Mutation: test `answer.sure` before the empty check -> this throws on `candidates.first()` or reads
     * `Sure`, and fails either way.
     */
    @Test
    fun a_sure_flag_over_an_empty_list_is_read_as_nothing() {
        val state = findState(answer(candidates = emptyList(), sure = true, draftName = "Espressomaschine"))

        assertEquals("Nothing you have matches", (state as FindState.None).heading)
    }
}
