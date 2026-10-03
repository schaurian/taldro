package com.taldro.app.ai

import com.taldro.app.api.generated.models.AskAnswer
import com.taldro.app.api.generated.models.AskItem
import com.taldro.app.api.generated.models.ProposalView
import com.taldro.app.api.generated.models.Thread as WireThread

/** Who said a turn. The wire calls them `user` and `assistant`; a person reads "You" and "taldro". */
enum class TurnRole { YOU, TALDRO }

/**
 * One turn of a conversation, in the one shape the screen renders.
 *
 * The contract gives a turn two ways -- `AskAnswer` for the turn just made, `ThreadMessage` for one read back
 * -- and this type is why no screen knows which it was given. [id] is stable so a `LazyColumn` can key on it;
 * a turn made in this session has no server id yet, so [questionTurn] and [turnOfAnswer] take one from the
 * caller's own counter.
 */
data class AskTurn(
    val id: String,
    val role: TurnRole,
    val body: String,
    val items: List<AskItem>,
    /**
     * What this answer proposes to change (#460), as the server read it from the database. Only a taldro turn
     * carries one; null is "nothing proposed", which is every answer to a viewer and every plain question.
     */
    val proposal: ProposalView? = null,
)

/**
 * The person's own words. Never carries items: an item chip under somebody's question is a claim about what
 * they said that nobody made, and the API stores a `user` row with an items array exactly as it stores an
 * `assistant` one, so dropping them here is a rule and not a no-op ([turnsOfThread] drops them too).
 */
fun questionTurn(
    id: String,
    question: String,
): AskTurn = AskTurn(id = id, role = TurnRole.YOU, body = question, items = emptyList())

/**
 * The answer just received, with the items the server cited, in the order the server cited them.
 *
 * [id] comes from the caller, because an answer read off the wire has no id of its own -- only the thread it
 * belongs to. Deriving one from the text would collide the day the same answer is given twice in one thread,
 * which is a `LazyColumn` drawing one of the two turns.
 */
fun turnOfAnswer(
    id: String,
    answer: AskAnswer,
): AskTurn =
    AskTurn(id = id, role = TurnRole.TALDRO, body = answer.answer, items = answer.items, proposal = answer.proposal)

/**
 * A conversation read back. Since the coordinator's change to the contract a stored answer carries the same
 * `items` an answer does, hydrated by the API at read time, so a reopened conversation renders exactly like a
 * fresh one and this function is a map.
 *
 * A role this client does not know is rendered as the PERSON's, not taldro's: a future `system` or `tool` row
 * shown as an answer would put words in the product's mouth, which is the larger of the two possible lies.
 */
fun turnsOfThread(thread: WireThread): List<AskTurn> =
    thread.messages.map { message ->
        val role = if (message.role == ASSISTANT) TurnRole.TALDRO else TurnRole.YOU
        AskTurn(
            id = message.id,
            role = role,
            body = message.body,
            items = if (role == TurnRole.TALDRO) message.items else emptyList(),
            proposal = if (role == TurnRole.TALDRO) message.proposal else null,
        )
    }

private const val ASSISTANT = "assistant"
