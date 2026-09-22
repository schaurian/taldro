package com.taldro.app.ui.text

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every sentence the trash says back is the web's, character for character (#169, parity rows T8 and E6).
 *
 * The literals on the right are copied from `ui/web/src/routes/trash/TrashPage.tsx` -- `restoredMessage`, the
 * purge's `onSuccess` toast and the empty's -- and nothing but this test stops the two platforms drifting into
 * two products that describe the same operation differently. A wording change on either side fails here, which
 * is the point: it should be a decision and not a typo.
 *
 * The em dash is the web's U+2014 with a space on each side, and it is asserted rather than described.
 */
class TrashCopyMappingTest {
    @Test
    fun a_restore_to_the_top_level_is_the_web_s_sentence() {
        assertEquals(
            "Shelf B has been restored to the top level — a restore puts an item in its nearest surviving " +
                "container, and its own may still be in the trash.",
            TrashCopy.restored("Shelf B", null),
        )
    }

    @Test
    fun a_restore_into_a_container_is_the_web_s_sentence() {
        assertEquals(
            "Shelf B has been restored into its nearest surviving container.",
            TrashCopy.restored("Shelf B", "itm-7"),
        )
    }

    @Test
    fun a_purge_is_the_web_s_sentence() {
        assertEquals("Shelf B is gone for good.", TrashCopy.purged("Shelf B"))
    }

    /**
     * The one Android-only rendering: the web's `The trash has been emptied.` is a toast and this is the empty
     * state's TITLE, and no title in this app carries terminal punctuation. Same words, no full stop -- so the
     * web owes no mirror. Asserted as a pair so that dropping the full stop stays the ONLY difference.
     */
    @Test
    fun the_emptied_panel_is_the_web_s_sentence_as_a_title() {
        assertEquals("The trash has been emptied.", TrashCopy.EMPTIED + ".")
        assertEquals("The trash has been emptied", TrashCopy.EMPTIED)
    }
}
