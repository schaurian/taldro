package com.taldro.app.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TagsTest {
    /** `<screen>.<element>[.<qualifier>]`, lower camel after the dot, ASCII (spec section 4). */
    private val convention = Regex("^[a-z]+\\.[a-z][A-Za-z0-9]*(\\.[a-z][A-Za-z0-9]*)?$")

    @Test
    fun everyConstantFollowsTheConvention() {
        Tags.all.forEach { tag -> assertTrue(convention.matches(tag), "testTag '$tag' breaks the convention") }
    }

    @Test
    fun noConstantIsDuplicated() {
        assertEquals(Tags.all.size, Tags.all.toSet().size, "duplicate testTag in Tags.all")
    }

    @Test
    fun taskOneComposesRootAndState() {
        assertEquals("scan.root", Tags.SCAN_ROOT)
        assertEquals("scan.state", Tags.SCAN_STATE)
        assertTrue(Tags.all.containsAll(listOf(Tags.SCAN_ROOT, Tags.SCAN_STATE)))
    }
}
