package com.taldro.app.ui.screens

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.LookupMatch
import com.taldro.app.api.generated.models.Role
import com.taldro.app.net.TaldroError
import com.taldro.app.scan.Resolution
import com.taldro.app.scan.ScanSource
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannedTag
import com.taldro.app.scan.ScannerState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * The scan strip's WORD (redesign spec 3.1, section 10: "state is never carried by hue alone"). The strip is a
 * polite live region, so this string is also what a screen reader announces at the moment a scan lands — which
 * is why "Hold a tag to the back of the phone" standing under a green band with a tick was not a cosmetic
 * problem. Every state that has something to say says it here.
 */
class StatusLineTest {
    private val at = Instant.fromEpochSeconds(0)
    private val tag = ScannedTag("e2e-item-c", ScanSource.NFC, at)

    /** Ambient reading: the hardware has nothing to say, so the state's own word is what the band shows. */
    private val idle = ScannerState.Armed

    private fun resolved(resolution: Resolution) = statusLine(ScanState.Resolved(tag, resolution), idle, null)

    // --- the four sentences a resolve can end in ---

    @Test
    fun a_live_match_in_this_inventory_says_it_was_found() {
        assertEquals("Found it", resolved(Resolution.Here(tag.value, item(), inventory(), emptyList())))
    }

    @Test
    fun a_trashed_match_says_so_rather_than_claiming_a_plain_find() {
        assertEquals("Found it, in the trash", resolved(Resolution.TrashedHere(tag.value, item(), inventory())))
    }

    @Test
    fun a_match_in_another_inventory_names_that_rather_than_this_one() {
        assertEquals("In another inventory", resolved(Resolution.Elsewhere(tag.value, match())))
    }

    @Test
    fun several_matches_are_plural_in_the_word_as_well_as_in_the_sheet() {
        assertEquals("In several inventories", resolved(Resolution.Several(tag.value, listOf(match(), match()))))
    }

    @Test
    fun an_unknown_tag_says_it_is_not_on_anything_rather_than_asking_for_another_tag() {
        assertEquals("That tag is not on anything yet", resolved(Resolution.Unknown(tag.value)))
    }

    /** Both spellings of a failed look-up — the state and the resolution — read the same. */
    @Test
    fun a_failed_lookup_says_so_in_both_of_its_spellings() {
        val error = TaldroError.Network(IllegalStateException("offline"))
        assertEquals("That look-up did not go through", resolved(Resolution.Failed(tag.value, error, null)))
        assertEquals(
            "That look-up did not go through",
            statusLine(ScanState.Failed(tag, error, guess = null), idle, null),
        )
    }

    // --- what the arms must NOT do ---

    /**
     * The regression itself: before the `Resolved` arms existed every one of these fell through to the idle
     * sentence, so the band announced "hold a tag" at the instant a tag had already landed.
     */
    @Test
    fun no_resolved_state_falls_through_to_the_idle_sentence() {
        val resolutions =
            listOf(
                Resolution.Here(tag.value, item(), inventory(), emptyList()),
                Resolution.TrashedHere(tag.value, item(), inventory()),
                Resolution.Elsewhere(tag.value, match()),
                Resolution.Several(tag.value, listOf(match(), match())),
                Resolution.Unknown(tag.value),
                Resolution.Failed(tag.value, TaldroError.Network(IllegalStateException("offline")), null),
            )
        resolutions.forEach { resolution ->
            val line = resolved(resolution)
            assertTrue(line != IDLE_LINE, "${resolution::class.simpleName} still announces the idle sentence")
            assertTrue(line.isNotBlank(), "${resolution::class.simpleName} says nothing at all")
        }
        assertEquals(
            resolutions.size,
            resolutions.map { resolved(it) }.toSet().size,
            "two resolutions that mean different things must not read the same",
        )
    }

    // --- the states that were already worded, kept ---

    @Test
    fun the_states_with_no_answer_yet_keep_the_words_they_had() {
        assertEquals(IDLE_LINE, statusLine(ScanState.Idle, idle, null))
        assertEquals("Looking up…", statusLine(ScanState.Resolving(seq = 1L, tag = tag), idle, null))
        assertEquals("NFC is off", statusLine(ScanState.Idle, ScannerState.Disabled, null))
        assertEquals(
            "This phone has no NFC — use Look up",
            statusLine(ScanState.Idle, ScannerState.Unavailable, null),
        )
        assertEquals("Tap Scan to read a tag", statusLine(ScanState.Idle, ScannerState.RequiresGesture, null))
    }

    /**
     * Review #22: while an iOS reader session is open the band says where an iPhone reads NFC -- its top edge --
     * and never Android's "back of the phone", which is what `Reading` used to fall through to.
     * Mutation: drop the `ScannerState.Reading` arm from `statusLine` -> the idle Android sentence comes back.
     */
    @Test
    fun an_open_iphone_session_says_hold_the_top_of_the_iphone() {
        val line = statusLine(ScanState.Idle, ScannerState.Reading, null)
        assertEquals("Hold the top of your iPhone to the tag", line)
        assertFalse(line.contains("back of the phone"))
    }

    /**
     * Design review r2: an iPhone's idle band never says "the back of the phone" -- it says where an iPhone reads
     * (its top edge) and that a scan starts with a tap. Android keeps its sentence.
     * Mutation: return the Android sentence from `NfcCopy.holdTag` whatever `topEdge` is -> this fails.
     */
    @Test
    fun an_idle_iphone_band_says_tap_scan_and_hold_the_top() {
        val line = statusLine(ScanState.Idle, idle, null, topEdge = true)
        assertEquals("Tap Scan, then hold the top of your iPhone to a tag", line)
        assertFalse(line.contains("back of the phone"))
        assertEquals(IDLE_LINE, statusLine(ScanState.Idle, idle, null, topEdge = false))
    }

    /**
     * The empty Home and the Look up panel say the same per platform, and the panel's lead is a sentence, not
     * "…, or —" (review r2, P3). Mutation: put the old "…, or —" back in `lookupLead` -> the dash assertion fails.
     */
    @Test
    fun every_hold_a_tag_sentence_is_worded_for_its_phone() {
        for (top in listOf(true, false)) {
            val lead = NfcCopy.lookupLead(top)
            val empty = NfcCopy.emptyBody(top)
            assertFalse(lead.endsWith("—"), "the Look up lead dangles: $lead")
            assertTrue(lead.endsWith("."), lead)
            assertEquals(top, lead.contains("iPhone"), lead)
            assertEquals(top, empty.contains("iPhone"), empty)
            assertEquals(!top, lead.contains("back of the phone"), lead)
            assertEquals(!top, empty.contains("back of the phone"), empty)
        }
    }

    /** A pipeline `Status` effect still wins over everything: it is the one line that was written for the moment. */
    @Test
    fun an_explicit_status_message_outranks_every_arm() {
        assertEquals(
            "Too fast",
            statusLine(ScanState.Resolved(tag, Resolution.Unknown(tag.value)), idle, "Too fast"),
        )
    }

    private fun item() =
        ItemDto(
            childCount = 0,
            createdAt = at,
            description = "",
            id = "itm-1",
            inventoryId = "inv-1",
            name = "Cordless drill",
            properties = emptyMap(),
            quantity = 1,
            tags = listOf(tag.value),
            updatedAt = at,
        )

    private fun inventory() =
        InventorySummary(
            id = "inv-1",
            itemCount = 6,
            name = "Home",
            role = Role.OWNER,
            createdAt = at,
            updatedAt = at,
        )

    private fun match() = LookupMatch(inventory = inventory(), item = item())

    private companion object {
        const val IDLE_LINE = "Hold a tag to the back of the phone"
    }
}
