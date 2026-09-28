package com.taldro.app.ai

import com.taldro.app.api.generated.models.AiDraft
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The one in-memory slot **Create it from this photo** hands a draft and a photograph through, and the two
 * rules that keep it from leaking into a screen it was not meant for.
 */
class FindHandoffTest {
    private val photo = ByteArray(16) { it.toByte() }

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

    /**
     * Reading CLEARS it, so a second visit to the draft screen is a fresh camera and not a repeat of
     * somebody's last find.
     * Mutation: `take` returns without clearing `held` -> the second read is not null and this fails.
     */
    @Test
    fun a_hand_off_is_read_once_and_then_gone() {
        val handoff = FindHandoff()
        handoff.hand("inv_1", draft("Espressomaschine"), photo)

        assertEquals("Espressomaschine", handoff.take("inv_1")?.draft?.name)
        assertNull(handoff.take("inv_1"))
    }

    /**
     * It is stamped with the inventory the photograph was taken in, so a hand-off that never landed -- the
     * person switched inventory instead -- cannot seed a draft screen somewhere else.
     * Mutation: ignore the inventory in `take` -> the first assertion reads the draft and fails.
     */
    @Test
    fun a_hand_off_never_seeds_another_inventory() {
        val handoff = FindHandoff()
        handoff.hand("inv_1", draft("Espressomaschine"), photo)

        assertNull(handoff.take("inv_2"))
        assertNull(handoff.take(null))
        assertEquals("Espressomaschine", handoff.take("inv_1")?.draft?.name)
    }

    /** The surface closing leaves nothing holding a photograph. */
    @Test
    fun dropping_leaves_nothing_holding_a_photograph() {
        val handoff = FindHandoff()
        handoff.hand("inv_1", draft("Espressomaschine"), photo)

        handoff.drop()

        assertNull(handoff.take("inv_1"))
    }
}
