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

    /**
     * Redesign step 4: `ScanRoute` composes Home. The band that talks about scanning keeps its `scan.*` names —
     * `scan.status`, `scan.notice`, `scan.tapeStrip`, `scan.inventoryChip`, `scan.manualEntry` — because the
     * route and the machine's host are unchanged; only the controls that are new to the inventory body are
     * `home.*`. `browse.search` and `browse.create` are reused verbatim, so the name of the idea survives the
     * move onto the screen that now owns it.
     */
    @Test
    fun stepFourComposesHomeOnTheScanRoute() {
        assertEquals("home.hub", Tags.HOME_HUB)
        assertEquals("home.scopeAll", Tags.HOME_SCOPE_ALL)
        assertEquals("home.scopeLevel", Tags.HOME_SCOPE_LEVEL)
        assertEquals("home.sort", Tags.HOME_SORT)
        assertEquals("home.layout", Tags.HOME_LAYOUT)
        assertEquals("home.capNote", Tags.HOME_CAP_NOTE)
        assertEquals("home.loadMore", Tags.HOME_LOAD_MORE)
        assertEquals("home.terminator", Tags.HOME_TERMINATOR)
        assertEquals("scan.lookup", Tags.SCAN_LOOKUP)
        assertEquals("scan.lookupClose", Tags.SCAN_LOOKUP_CLOSE)
        assertEquals("hub.settings", Tags.HUB_SETTINGS)
        // Reused, not renamed (3.1): these five keep their names on the screen that now composes them.
        assertEquals("scan.inventoryChip", Tags.SCAN_INVENTORY_CHIP)
        assertEquals("scan.status", Tags.SCAN_STATUS)
        assertEquals("scan.notice", Tags.SCAN_NOTICE)
        assertEquals("scan.tapeStrip", Tags.SCAN_TAPE_STRIP)
        assertEquals("browse.search", Tags.BROWSE_SEARCH)
        assertEquals("browse.create", Tags.BROWSE_CREATE)
        assertTrue(
            Tags.all.containsAll(
                listOf(
                    Tags.HOME_HUB,
                    Tags.HOME_SCOPE_ALL,
                    Tags.HOME_SCOPE_LEVEL,
                    Tags.HOME_SORT,
                    Tags.HOME_LAYOUT,
                    Tags.HOME_CAP_NOTE,
                    Tags.HOME_LOAD_MORE,
                    Tags.HOME_TERMINATOR,
                    Tags.HOME_EMPTY,
                    Tags.HOME_PROGRESS,
                    Tags.HOME_EMPTY_LOOKUP,
                    Tags.HOME_ERROR,
                    Tags.HOME_ERROR_CODE,
                    Tags.HOME_ERROR_RETRY,
                    Tags.SCAN_LOOKUP,
                    Tags.SCAN_LOOKUP_CLOSE,
                    Tags.SCAN_LOOKUP_SCRIM,
                    Tags.HUB_SETTINGS,
                ),
            ),
        )
    }

    /**
     * The two ids step 4 retired. They are not merely unused: `Tags.all` is what `TestTagAuditTest` walks, and
     * a name left in it is a promise that some screen still composes that control. Home composes neither — the
     * Browse row's own **Open** replaced one and the Hub tile replaced the other — so the names go too.
     */
    @Test
    fun stepFourRetiresTheOldIdleScreensBrowseAndSettingsIds() {
        assertTrue(
            Tags.all.none { it == "scan.browse" || it == "scan.settings" },
            "a retired id left in Tags.all claims a control no screen composes: ${Tags.all.filter {
                it == "scan.browse" || it == "scan.settings"
            }}",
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
