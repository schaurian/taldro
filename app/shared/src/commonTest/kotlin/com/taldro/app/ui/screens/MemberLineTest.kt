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
}
