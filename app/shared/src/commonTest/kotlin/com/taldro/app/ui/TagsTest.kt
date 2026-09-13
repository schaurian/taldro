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

    /** Redesign step 3: the hub and trash routes, and a back target on every pushed destination (2.4). */
    @Test
    fun stepThreeComposesTheHubTrashAndBackTargets() {
        assertEquals("hub.root", Tags.HUB_ROOT)
        assertEquals("hub.back", Tags.HUB_BACK)
        assertEquals("hub.trash", Tags.HUB_TRASH)
        assertEquals("trash.root", Tags.TRASH_ROOT)
        assertEquals("trash.back", Tags.TRASH_BACK)
        assertEquals("settings.back", Tags.SETTINGS_BACK)
        assertEquals("settings.hub", Tags.SETTINGS_HUB)
        assertEquals("members.back", Tags.MEMBERS_BACK)
        assertEquals("inventories.back", Tags.INVENTORIES_BACK)
        assertTrue(
            Tags.all.containsAll(
                listOf(
                    Tags.HUB_ROOT,
                    Tags.HUB_BACK,
                    Tags.HUB_TRASH,
                    Tags.TRASH_ROOT,
                    Tags.TRASH_BACK,
                    Tags.SETTINGS_BACK,
                    Tags.SETTINGS_HUB,
                    Tags.MEMBERS_BACK,
                    Tags.INVENTORIES_BACK,
                ),
            ),
        )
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
