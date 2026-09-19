package com.taldro.app.ai

import com.taldro.app.api.generated.models.AskAnswer
import com.taldro.app.api.generated.models.AskItem
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.api.generated.models.ThreadMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import com.taldro.app.api.generated.models.Thread as WireThread

/**
 * The one adapter between the two shapes the contract gives a turn. It exists so that the day the API changes
 * how a stored turn carries its items, one function changes and no screen does.
 */
class TurnsTest {
    private val drill = AskItem(id = "i-1", name = "Cordless drill", path = listOf(PathEntry("p-1", "Cellar")))
    private val at = Instant.parse("2026-09-18T10:00:00Z")

    /**
     * An answer becomes one turn labelled taldro, carrying the items the server cited, in the server's order.
     * Mutation: sort `items` by name in `turnOfAnswer` -> the id assertion fails once a second item is added.
     */
    @Test
    fun an_answer_is_one_turn_that_carries_the_items_the_server_cited() {
        val turn =
            turnOfAnswer(
                id = "local-1",
                answer = AskAnswer(threadId = "t-1", answer = "In the cellar.", items = listOf(drill)),
            )
        assertEquals("local-1", turn.id)
        assertEquals(TurnRole.TALDRO, turn.role)
        assertEquals("In the cellar.", turn.body)
        assertEquals(listOf("i-1"), turn.items.map { it.id })
    }

    /**
     * A question turn carries NO items, whatever arrives beside it. An item chip under somebody's own words is
     * a claim about what they said that nobody made -- and the API stores a `user` row with an items array
     * exactly as it stores an `assistant` one, so this is a real shape and not a hypothetical.
     * Mutation: map `message.items` for every role in `turnsOfThread` -> the `assertTrue` below fails.
     */
    @Test
    fun a_question_turn_never_carries_items() {
        assertTrue(questionTurn(id = "q-1", question = "Where is the drill?").items.isEmpty())
        val thread =
            WireThread(
                id = "t-1",
                title = "Where is the drill?",
                createdAt = at,
                updatedAt = at,
                messages =
                    listOf(
                        ThreadMessage(
                            id = "m-1",
                            role = "user",
                            body = "Where is the drill?",
                            items = listOf(drill),
                            createdAt = at,
                        ),
                        ThreadMessage(
                            id = "m-2",
                            role = "assistant",
                            body = "In the cellar.",
                            items = listOf(drill),
                            createdAt = at,
                        ),
                    ),
            )
        val turns = turnsOfThread(thread)
        assertEquals(listOf(TurnRole.YOU, TurnRole.TALDRO), turns.map { it.role })
        assertTrue(turns[0].items.isEmpty())
        assertEquals(listOf("i-1"), turns[1].items.map { it.id })
    }

    /**
     * A role the client does not know is somebody, not taldro: a future `system` or `tool` row rendered as an
     * ANSWER would put words in the product's mouth, and rendered as a question puts them in the person's --
     * of which the second is the smaller lie and the visibly odd one.
     * Mutation: make the `else` branch TALDRO -> this fails.
     */
    @Test
    fun an_unknown_role_is_not_taldro() {
        val thread =
            WireThread(
                id = "t-1",
                title = "x",
                createdAt = at,
                updatedAt = at,
                messages =
                    listOf(
                        ThreadMessage(id = "m-1", role = "tool", body = "…", items = emptyList(), createdAt = at),
                    ),
            )
        assertEquals(TurnRole.YOU, turnsOfThread(thread).single().role)
    }
}
