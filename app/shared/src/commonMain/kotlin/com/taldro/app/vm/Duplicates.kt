package com.taldro.app.vm

import com.taldro.app.api.generated.models.DuplicateMatch
import com.taldro.app.api.generated.models.DuplicateProbe
import com.taldro.app.api.generated.models.DuplicateSignal
import com.taldro.app.api.generated.models.PathEntry

/**
 * The words of duplicate detection (#378), mapped id by id onto the web's
 * `ui/web/src/routes/items/duplicateCopy.ts`, which is THE table for both clients. Nothing here writes a word
 * of its own, and nothing says "AI": asking whether something is already here calls no provider and spends
 * nothing. `DuplicateCopyMappingTest` pins every string.
 */
object DuplicateCopy {
    /** `dup.same` -- a `tag` or `serial` match: it IS that thing. */
    const val SAME = "You already have this:"

    /** `dup.product` -- a `barcode` match: the same product, maybe another one of it. */
    const val PRODUCT = "You already have one of these:"

    /** `dup.maybe` -- a `name` or `meaning` match. */
    const val MAYBE = "You may already have this:"

    /** `dup.open` */
    const val OPEN = "Open"

    /** `dup.dismiss` -- the ✕'s content description. */
    const val DISMISS = "Not the same"

    /** `dup.undo` */
    const val UNDO = "Undo"

    /** The lead, by signal: `tag`, `serial` -> same; `barcode` -> product; `name`, `meaning` -> maybe. */
    fun lead(signal: DuplicateSignal): String =
        when (signal) {
            DuplicateSignal.TAG, DuplicateSignal.SERIAL -> SAME
            DuplicateSignal.BARCODE -> PRODUCT
            DuplicateSignal.NAME, DuplicateSignal.MEANING -> MAYBE
        }

    /** `dup.where` -- `Bohrmaschine, in Garage › Regal A`; at the top level just the name. */
    fun where(
        name: String,
        path: List<PathEntry>,
    ): String = if (path.isEmpty()) name else "$name, in ${PlaceCopy.path(path)}"

    /** `dup.add` */
    fun add(n: Int): String = "Add $n to it"

    /** `dup.added` */
    fun added(name: String): String = "Added to $name"

    /** `dup.undone` */
    fun undone(name: String): String = "$name is back as it was"

    /** `dup.addFailed` */
    fun addFailed(name: String): String = "Could not add to $name. Nothing was changed."

    /** `dup.undoFailed` */
    fun undoFailed(name: String): String = "Could not undo. $name keeps the new quantity."
}

/** The words settle for this long before the form asks; a tag asks at once (the web's `DUPLICATE_DEBOUNCE_MS`). */
const val DUP_DEBOUNCE_MS = 500L

/** Below this many characters a name alone asks nothing (the web's `MIN_NAME_CHARS`). */
const val DUP_MIN_NAME_CHARS = 3

/**
 * The draft form has no quantity field: its create makes one. So **Add** offers exactly one (Decided question
 * 11, `n` is the form's quantity).
 */
const val DRAFT_QUANTITY = 1

/**
 * What the form asks about, or null for nothing worth asking. A probe's tags are the form's tags plus its custom
 * number when one is typed (numbers and tags share one namespace).
 */
fun duplicateProbe(
    name: String,
    description: String,
    properties: Map<String, String>,
    tags: List<String>,
    number: String?,
): DuplicateProbe? {
    val n = name.trim()
    val typed = number?.trim().orEmpty()
    val all = if (typed.isNotEmpty() && typed !in tags) tags + typed else tags
    if (n.length < DUP_MIN_NAME_CHARS && all.isEmpty()) return null
    return DuplicateProbe(name = n, description = description.trim(), properties = properties, tags = all)
}

/** One answer, with the probe it answers: a data class, so "the same request" is structural equality. */
data class DuplicateAnswerFor(
    val probe: DuplicateProbe,
    val matches: List<DuplicateMatch>,
)

/**
 * The rows to draw: none unless the answer is to exactly what the form holds now (a hint for words the form no
 * longer holds would point at the wrong thing), and never one the person said is not the same.
 */
fun visibleMatches(
    answer: DuplicateAnswerFor?,
    current: DuplicateProbe?,
    dismissed: Set<String>,
): List<DuplicateMatch> {
    if (answer == null || current == null || answer.probe != current) return emptyList()
    return answer.matches.filterNot { it.id in dismissed }
}

/** What **Add** would add, or null for no **Add**: the API offers it and the form has some. */
fun addCount(
    m: DuplicateMatch,
    quantity: Int,
): Int? = if (m.addOffer && quantity >= 1) quantity else null

/** The line on the item's screen after **Add** (Decided question 11). */
data class AddedLine(
    val n: Int,
    val phase: Phase = Phase.OFFERED,
) {
    enum class Phase { OFFERED, UNDOING, UNDONE, UNDO_FAILED }

    fun text(name: String): String =
        when (phase) {
            Phase.OFFERED, Phase.UNDOING -> DuplicateCopy.added(name)
            Phase.UNDONE -> DuplicateCopy.undone(name)
            Phase.UNDO_FAILED -> DuplicateCopy.undoFailed(name)
        }

    /** **Undo** stands beside the line until it has been used. */
    val undoable: Boolean get() = phase == Phase.OFFERED || phase == Phase.UNDOING
}
