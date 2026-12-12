package com.taldro.app.ui.screens

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A viewer gets `email: null` for every member (security audit L7), and the row says when they joined
 * rather than "null · joined …".
 */
class MemberLineTest {
    /**
     * MUTATION: make `memberLine` return `"$email · joined $joined"` unconditionally -> the second assertion
     * reads "null · joined 4 Mar 2026".
     */
    @Test
    fun a_member_without_an_address_shows_the_date_alone() {
        assertEquals("ana@example.com · joined 4 Mar 2026", memberLine("ana@example.com", "4 Mar 2026"))
        assertEquals("joined 4 Mar 2026", memberLine(null, "4 Mar 2026"))
    }

    /**
     * The address splits at its LAST `@` -- the same halves the web draws (`MembersPage.tsx::splitEmail`).
     * MUTATION: split at the first `@` (`indexOf`) -> the second assertion fails.
     */
    @Test
    fun an_address_splits_into_the_part_that_may_be_cut_and_the_domain() {
        assertEquals("final5-robin" to "@taldro.test", splitEmail("final5-robin@taldro.test"))
        assertEquals("odd@name" to "@example.com", splitEmail("odd@name@example.com"))
        assertEquals("nobody" to "", splitEmail("nobody"))
    }
}
