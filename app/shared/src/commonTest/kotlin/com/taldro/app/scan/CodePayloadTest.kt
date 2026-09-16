package com.taldro.app.scan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The payload table. Its twin is `ui/web/src/lib/codePayload.test.ts`: the same cases and the same sentences,
 * because a printed label has to behave the same whichever client read it.
 */
class CodePayloadTest {
    private fun tag(raw: String): String {
        val r = CodePayload.normalise(raw)
        return (r as? CodePayload.Result.Tag)?.value ?: "REFUSED:${(r as CodePayload.Result.Refused).message}"
    }

    @Test
    fun a_taldro_link_becomes_its_tag_with_or_without_a_trailing_slash() {
        assertEquals("tt-abcdefghijklmn23", tag("https://ui.taldro.com/t/tt-abcdefghijklmn23"))
        assertEquals("tt-abcdefghijklmn23", tag("https://ui.taldro.com/t/tt-abcdefghijklmn23/"))
        assertEquals("tt-abcdefghijklmn23", tag("  http://taldro.lan:8091/t/tt-abcdefghijklmn23  "))
    }

    @Test
    fun any_other_url_stays_the_whole_url() {
        assertEquals("https://example.com/p/123", tag("https://example.com/p/123"))
        // /t/ with something that is not a generated tag is somebody else's short link, not ours.
        assertEquals("https://t.co/t/abc", tag("https://t.co/t/abc"))
    }

    @Test
    fun a_product_barcode_is_its_digits_and_whitespace_is_trimmed() {
        assertEquals("4006381333931", tag("4006381333931"))
        assertEquals("4006381333931", tag("\n4006381333931\t"))
    }

    @Test
    fun a_payload_that_cannot_be_a_tag_is_refused_with_the_sentence_that_names_the_rule() {
        assertEquals("REFUSED:${TagHygiene.EMPTY}", tag("   "))
        assertEquals("REFUSED:${TagHygiene.TOO_LONG}", tag("x".repeat(TagHygiene.MAX_LENGTH + 1)))
        assertEquals("REFUSED:${TagHygiene.CONTROL}", tag("shelf"))
    }

    @Test
    fun a_taldro_link_with_no_tag_after_it_is_the_one_unusable_code() {
        assertEquals("REFUSED:${CodePayload.UNUSABLE}", tag("https://ui.taldro.com/t/"))
    }

    @Test
    fun a_taldro_link_is_recognised_by_the_shape_of_its_tag_and_not_by_its_origin() {
        assertTrue(CodePayload.isTaldroLink("https://whatever.example/t/tt-abcdefghijklmn23"))
        assertTrue(CodePayload.isTaldroLink("  https://ui.taldro.com/t/tt-abcdefghijklmn23/  "))
        assertFalse(CodePayload.isTaldroLink("https://t.co/t/abc"))
        assertFalse(CodePayload.isTaldroLink("tt-abcdefghijklmn23"))
    }
}
