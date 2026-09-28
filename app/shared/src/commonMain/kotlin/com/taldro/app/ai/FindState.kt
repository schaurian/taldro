package com.taldro.app.ai

import com.taldro.app.api.generated.models.FindAnswer
import com.taldro.app.api.generated.models.FindCandidate
import com.taldro.app.api.generated.models.FindMatch

/**
 * What the surface draws, from what the API answered. `ui/web/src/ai/findState.ts`, branch for branch.
 *
 * One pure function, unit-tested without a composition, so the three states are decided in one place and not
 * spread across a screen's `when`.
 *
 * It never recomputes a threshold. `sure` was measured on the server's own model against a real inventory
 * (spec, *The `sure` rule*); a client that second-guessed it would be a second, unmeasured rule, and the two
 * would disagree the first time either moved.
 */
sealed interface FindState {
    /** One candidate is worth naming; [others] are behind **Not it?** and are drawn only when it is open. */
    data class Sure(
        val best: FindCandidate,
        val others: List<FindCandidate>,
        val heading: String,
    ) : FindState

    /** A comparison, never a claim. [note] is the word-path caveat, or null on the meaning path. */
    data class Maybe(
        val candidates: List<FindCandidate>,
        val heading: String,
        val note: String?,
    ) : FindState

    data class None(
        val heading: String,
        val body: String,
    ) : FindState
}

fun findState(answer: FindAnswer): FindState {
    val best = answer.candidates.firstOrNull()
    // The LIST decides, not the flag: `sure` over an empty list cannot happen, and if it ever does the honest
    // reading is "nothing", never a claim about an item that is not there.
    if (best == null) {
        return FindState.None(
            heading = AiCopy.FIND_NONE_TITLE,
            body = AiCopy.findNoneBody(answer.draft.name),
        )
    }
    if (answer.sure) {
        return FindState.Sure(
            best = best,
            others = answer.candidates.drop(1),
            heading = AiCopy.findSure(best.name),
        )
    }
    return FindState.Maybe(
        // The API's order, untouched: best first, and the score that decided it is never drawn. Re-sorting
        // here would be a second ranking over a number the contract calls comparable inside one answer and
        // meaningless between two.
        candidates = answer.candidates,
        heading = AiCopy.FIND_MAYBE,
        note = if (answer.matched == FindMatch.WORDS) AiCopy.FIND_WORDS_NOTE else null,
    )
}
