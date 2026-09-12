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

    @Test
    fun taskEightComposesTheResolveSheet() {
        assertEquals("resolve.sheet", Tags.RESOLVE_SHEET)
        assertEquals("resolve.scrim", Tags.RESOLVE_SCRIM)
        assertEquals("resolve.handle", Tags.RESOLVE_HANDLE)
        assertEquals("resolve.createName", Tags.RESOLVE_CREATE_NAME)
        assertEquals("resolve.match.2", Tags.resolveMatch(2))
        assertTrue(
            Tags.all.containsAll(
                listOf(
                    Tags.RESOLVE_SHEET,
                    Tags.RESOLVE_SCRIM,
                    Tags.RESOLVE_HANDLE,
                    Tags.RESOLVE_VARIANT,
                    Tags.RESOLVE_PRIMARY,
                    Tags.RESOLVE_ERROR_CODE,
                ),
            ),
        )
    }
}
