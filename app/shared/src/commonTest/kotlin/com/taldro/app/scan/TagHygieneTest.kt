package com.taldro.app.scan

import kotlin.test.Test
import kotlin.test.assertEquals

class TagHygieneTest {
    @Test
    fun trimsAndAccepts() {
        assertEquals(TagHygiene.Result.Accepted("e2e-item-a"), TagHygiene.check("  e2e-item-a \n"))
    }

    @Test
    fun qrPayloadsAreAcceptedVerbatimAfterTrim() {
        val payload = "TALDRO/e2e?run=20260911T140000Z#x y"
        assertEquals(TagHygiene.Result.Accepted(payload), TagHygiene.check(" $payload "))
    }

    @Test
    fun rejectsEmptyAndBlank() {
        assertEquals(TagHygiene.Result.Rejected(TagHygiene.EMPTY), TagHygiene.check(""))
        assertEquals(TagHygiene.Result.Rejected(TagHygiene.EMPTY), TagHygiene.check("   \t\n"))
    }

    @Test
    fun acceptsExactly128CharactersAndRejects129() {
        assertEquals(128, TagHygiene.MAX_LENGTH)
        val max = "a".repeat(128)
        assertEquals(TagHygiene.Result.Accepted(max), TagHygiene.check(max))
        assertEquals(TagHygiene.Result.Rejected("That code is too long to use as a tag"), TagHygiene.check(max + "a"))
    }

    @Test
    fun lengthCountsCodePointsNotUtf16Units() {
        val emoji = "\uD83D\uDE00" // U+1F600 as its surrogate pair: two UTF-16 units, one character to the API
        assertEquals(TagHygiene.Result.Accepted(emoji.repeat(128)), TagHygiene.check(emoji.repeat(128)))
        assertEquals(TagHygiene.Result.Rejected(TagHygiene.TOO_LONG), TagHygiene.check(emoji.repeat(129)))
    }

    @Test
    fun rejectsControlCharacters() {
        // TAB, NUL, DEL, ESC and NEL, written as escapes so the case list survives review and copying.
        listOf("a\tb", "a\u0000b", "a\u007Fb", "a\u001Bb", "a\u0085b").forEach { raw ->
            val why = "for ${raw.map { it.code }}"
            assertEquals(TagHygiene.Result.Rejected(TagHygiene.CONTROL), TagHygiene.check(raw), why)
        }
    }

    @Test
    fun innerSpacesArePartOfTheTag() {
        assertEquals(TagHygiene.Result.Accepted("box a 1"), TagHygiene.check("box a 1"))
    }
}
