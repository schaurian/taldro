package com.taldro.app.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The "Help & feedback" draft (Settings › About). */
class FeedbackMailTest {
    private val href = FeedbackMail.mailto(version = "0.21.0", platform = "Android", osVersion = "14 (API 34)")

    /** Mutation: write to any other address, or change the subject -> red. */
    @Test
    fun writesToUsWithTheSubject() {
        assertTrue(href.startsWith("mailto:taldro@schauer.to?subject=taldro%20feedback&body="), href)
    }

    /** Mutation: drop the version, the platform or the OS line from the body -> red. */
    @Test
    fun theBodyCarriesVersionPlatformAndOs() {
        val body = decode(href.substringAfter("&body="))
        assertTrue("Version: 0.21.0" in body, body)
        assertTrue("Platform: Android" in body, body)
        assertTrue("OS: 14 (API 34)" in body, body)
        assertTrue(body.startsWith("\n\n"), "room for the reader's own words first: $body")
    }

    /** Mutation: `encodeURLParameter(spaceToPlus = true)` -> a `+` the mail app shows literally. */
    @Test
    fun spacesAreNeverPlus() {
        assertFalse('+' in href, href)
        assertEquals(FeedbackMail.ADDRESS, "taldro@schauer.to")
    }

    private fun decode(s: String): String =
        Regex("%([0-9A-Fa-f]{2})").replace(s) { match ->
            val code = match.groupValues[1].toInt(HEX)
            code.toChar().toString()
        }

    private companion object {
        const val HEX = 16
    }
}
