package com.taldro.app.plan

import kotlin.jvm.JvmInline

/**
 * Every whitespace character, anywhere in the string -- not only the ends. A key arrives by mail, and mail
 * clients wrap long lines INSIDE it; the API removes the same characters, and doing it here as well means the
 * field shows exactly what will be sent (web plan, decided question 8).
 */
fun normalizeKey(raw: String): String = raw.filterNot { it.isWhitespace() }

/**
 * The plan key while it is being typed, wrapped so that it cannot print itself.
 *
 * A plan key is not an API credential (spec, *Security notes*), but it buys AI actions and names a customer, so
 * this app keeps it nowhere (plans plan, decided question 8). It sits in a `data class` UI state, and a
 * `data class` prints every field in its generated `toString()` -- which is what a crash report, the Compose
 * layout inspector and a `println` during a debugging session would all reach for. `TokenSecret` does the same
 * for the one bearer this app ever displays. [reveal] has two callers: the field's value and
 * `PlanRepository.redeem`.
 */
@JvmInline
value class PlanKey(
    private val text: String,
) {
    fun reveal(): String = text

    fun isBlank(): Boolean = text.isBlank()

    override fun toString(): String = "PlanKey(hidden)"

    companion object {
        val EMPTY: PlanKey = PlanKey("")

        /** What the field stores: the pasted text with every space and line break gone. */
        fun of(raw: String): PlanKey = PlanKey(normalizeKey(raw))
    }
}
