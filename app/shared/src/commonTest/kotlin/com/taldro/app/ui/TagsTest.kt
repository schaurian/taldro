package com.taldro.app.ui

import com.taldro.app.vm.TokenExpiry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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

    /**
     * Import (import design, "Clients"): the two taps and the three lines under them. In [Tags.all] as
     * well as declared, which is what `everyConstantFollowsTheConvention` and the instrumented tag audit
     * read -- a constant a screen uses but `all` does not list is a node no audit ever looks at.
     */
    @Test
    fun theImportComposesTwoTapsAndThreeLines() {
        assertEquals("inventories.importPick", Tags.INVENTORIES_IMPORT_PICK)
        assertEquals("inventories.importFile", Tags.INVENTORIES_IMPORT_FILE)
        assertEquals("inventories.import", Tags.INVENTORIES_IMPORT)
        assertEquals("inventories.importStatus", Tags.INVENTORIES_IMPORT_STATUS)
        assertEquals("inventories.importError", Tags.INVENTORIES_IMPORT_ERROR)
        assertTrue(
            Tags.all.containsAll(
                listOf(
                    Tags.INVENTORIES_IMPORT_PICK,
                    Tags.INVENTORIES_IMPORT_FILE,
                    Tags.INVENTORIES_IMPORT,
                    Tags.INVENTORIES_IMPORT_STATUS,
                    Tags.INVENTORIES_IMPORT_ERROR,
                ),
            ),
        )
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

    /** Redesign step 7: the hub's seven tiles, the trash count line and the two new screens' error nodes. */
    @Test
    fun stepSevenComposesTheHubTilesAndTheTrashScreen() {
        assertEquals("hub.summary", Tags.HUB_SUMMARY)
        assertEquals("hub.people", Tags.HUB_PEOPLE)
        assertEquals("hub.invites", Tags.HUB_INVITES)
        assertEquals("trash.count", Tags.TRASH_COUNT)
        assertEquals("trash.retention", Tags.TRASH_RETENTION)
        assertEquals("settings.email", Tags.SETTINGS_EMAIL)
        assertEquals("members.count", Tags.MEMBERS_COUNT)
        assertEquals("members.inviteShare.i-1", Tags.membersInviteShare("i-1"))
        // The two per-row trash actions keep the `browse.` names the spec fixed, so the flows that already
        // select them do not move when the screen does (3.6, 3.10 operation 31).
        assertEquals("browse.restore.itm-1", Tags.browseRestore("itm-1"))
        assertEquals("browse.purge.itm-1", Tags.browsePurge("itm-1"))
        assertEquals("browse.emptyTrash", Tags.BROWSE_EMPTY_TRASH)
        assertTrue(
            Tags.all.containsAll(
                listOf(
                    Tags.HUB_NAME,
                    Tags.HUB_SUMMARY,
                    Tags.HUB_EVERYTHING,
                    Tags.HUB_PEOPLE,
                    Tags.HUB_INVITES,
                    Tags.HUB_SETTINGS,
                    Tags.HUB_SWITCH,
                    Tags.HUB_ACCOUNT,
                    Tags.HUB_ERROR,
                    Tags.HUB_ERROR_CODE,
                    Tags.TRASH_COUNT,
                    Tags.TRASH_RETENTION,
                    Tags.TRASH_EMPTY,
                    Tags.TRASH_ERROR,
                    Tags.TRASH_ERROR_CODE,
                    Tags.SETTINGS_EMAIL,
                    Tags.MEMBERS_COUNT,
                    Tags.MEMBERS_INVITES_EMPTY,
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

    /**
     * Redesign step 6: the Place's own controls, Item's locate block and footer — and the three tags that are
     * GONE. `browse.tabItems` / `browse.tabTrash` died with the segmented control (Trash is its own route, 3.6)
     * and `browse.up` died with the Up button (the crumb above the current one IS Up, 3.3). A constant left in
     * [Tags.all] that nothing composes is exactly what step 8's audit fails on, so they are removed here and
     * this case is what stops one being reintroduced by habit.
     */
    @Test
    fun stepSixComposesThePlaceAndTheItem() {
        assertEquals("browse.back", Tags.BROWSE_BACK)
        assertEquals("browse.identity", Tags.BROWSE_IDENTITY)
        assertEquals("browse.searchEverywhere", Tags.BROWSE_SEARCH_EVERYWHERE)
        assertEquals("browse.scopeAll", Tags.BROWSE_SCOPE_ALL)
        assertEquals("browse.scopeLevel", Tags.BROWSE_SCOPE_LEVEL)
        assertEquals("browse.sort", Tags.BROWSE_SORT)
        assertEquals("browse.view", Tags.BROWSE_VIEW)
        assertEquals("browse.loadMore", Tags.BROWSE_LOAD_MORE)
        assertEquals("browse.terminator", Tags.BROWSE_TERMINATOR)
        assertEquals("browse.stowInto", Tags.BROWSE_STOW_INTO)
        assertEquals("browse.emptyCreate", Tags.BROWSE_EMPTY_CREATE)
        assertEquals("item.back", Tags.ITEM_BACK)
        assertEquals("item.locate", Tags.ITEM_LOCATE)
        assertEquals("item.more", Tags.ITEM_MORE)
        assertEquals("item.takeOut", Tags.ITEM_TAKE_OUT)
        assertEquals("item.descriptionEdit", Tags.ITEM_DESCRIPTION_EDIT)
        assertEquals("item.inside", Tags.ITEM_INSIDE)
        assertEquals("item.footer", Tags.ITEM_FOOTER)
        assertEquals("item.childEnter.abc", Tags.itemChildEnter("abc"))
        assertTrue(
            Tags.all.containsAll(
                listOf(
                    Tags.BROWSE_BACK,
                    Tags.BROWSE_IDENTITY,
                    Tags.BROWSE_SEARCH_EVERYWHERE,
                    Tags.BROWSE_SCOPE_ALL,
                    Tags.BROWSE_SCOPE_LEVEL,
                    Tags.BROWSE_SORT,
                    Tags.BROWSE_VIEW,
                    Tags.BROWSE_LOAD_MORE,
                    Tags.BROWSE_TERMINATOR,
                    Tags.BROWSE_STOW_INTO,
                    Tags.BROWSE_EMPTY_CREATE,
                    Tags.ITEM_BACK,
                    Tags.ITEM_LOCATE,
                    Tags.ITEM_MORE,
                    Tags.ITEM_MENU,
                    Tags.ITEM_TAKE_OUT,
                    Tags.ITEM_DESCRIPTION_EDIT,
                    Tags.ITEM_INSIDE,
                    Tags.ITEM_FOOTER,
                ),
            ),
        )
        listOf("browse.tabItems", "browse.tabTrash", "browse.up", "item.nameEdit").forEach { retired ->
            assertFalse(retired in Tags.all, "'$retired' is retired and must not be listed in Tags.all")
        }
    }

    /** Redesign step 5: the place block, the parent chip, the crumbs and the place strip (4.1). */
    @Test
    fun stepFiveComposesThePlaceAndTheStrip() {
        assertEquals("resolve.path", Tags.RESOLVE_PATH)
        assertEquals("resolve.parent", Tags.RESOLVE_PARENT)
        assertEquals("resolve.strip", Tags.RESOLVE_STRIP)
        assertEquals("resolve.crumb.itm_7", Tags.resolveCrumb("itm_7"))
        assertEquals("resolve.tile.itm_7", Tags.resolveTile("itm_7"))
        assertTrue(Tags.all.containsAll(listOf(Tags.RESOLVE_PATH, Tags.RESOLVE_PARENT, Tags.RESOLVE_STRIP)))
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

    /** The export (export design, "Clients"): one control and one status line, for every member. */
    @Test
    fun theExportComposesItsRowAndItsStatus() {
        assertEquals("settings.export", Tags.SETTINGS_EXPORT)
        assertEquals("settings.exportStatus", Tags.SETTINGS_EXPORT_STATUS)
        assertTrue(Tags.all.containsAll(listOf(Tags.SETTINGS_EXPORT, Tags.SETTINGS_EXPORT_STATUS)))
    }

    /**
     * The foreign rows carry their OWN name and thumbnail tags. Row 0 borrowed `resolve.name` and
     * `resolve.thumb`, which is harmless while `Elsewhere` IS the body — but a `Here` sheet composes its
     * `ThingRow` with those two and the "Also in …" expander composes the foreign rows underneath it, so
     * opening the expander put two nodes on each constant and every `resolve.name` assertion (flows 06, 07,
     * 11a, 13) silently became a choice between them.
     */
    @Test
    fun theForeignRowsDoNotBorrowTheSheetsOwnNameAndThumb() {
        listOf(0, 1, 2).forEach { n ->
            assertTrue(Tags.resolveMatchName(n) != Tags.RESOLVE_NAME, "match $n still borrows resolve.name")
            assertTrue(Tags.resolveMatchThumb(n) != Tags.RESOLVE_THUMB, "match $n still borrows resolve.thumb")
        }
        assertEquals("resolve.match.0.name", Tags.resolveMatchName(0))
        assertEquals("resolve.match.1.thumb", Tags.resolveMatchThumb(1))
        val perRow = listOf(Tags.resolveMatch(0), Tags.resolveMatchName(0), Tags.resolveMatchThumb(0))
        assertEquals(perRow.size, perRow.toSet().size, "a row's three tags have to be three different tags")
    }

    /** The auth lane, sign-in half: the reset mode and the line that says which kind of server this is. */
    @Test
    fun theAuthLaneComposesTheForgotModeAndTheInviteNote() {
        assertEquals("signin.forgot", Tags.SIGNIN_FORGOT)
        assertEquals("signin.forgotSubmit", Tags.SIGNIN_FORGOT_SUBMIT)
        assertEquals("signin.forgotBack", Tags.SIGNIN_FORGOT_BACK)
        assertEquals("signin.forgotSent", Tags.SIGNIN_FORGOT_SENT)
        assertEquals("signin.inviteNote", Tags.SIGNIN_INVITE_NOTE)
        assertTrue(
            Tags.all.containsAll(
                listOf(
                    Tags.SIGNIN_FORGOT,
                    Tags.SIGNIN_FORGOT_SUBMIT,
                    Tags.SIGNIN_FORGOT_BACK,
                    Tags.SIGNIN_FORGOT_SENT,
                    Tags.SIGNIN_INVITE_NOTE,
                ),
            ),
        )
    }

    /** The auth lane, account half: the banner on Home and the email block in Settings. */
    @Test
    fun theAuthLaneComposesTheVerificationBannerAndTheEmailBlock() {
        assertEquals("home.verifyBanner", Tags.HOME_VERIFY_BANNER)
        assertEquals("home.verifyResend", Tags.HOME_VERIFY_RESEND)
        assertEquals("home.verifyNotice", Tags.HOME_VERIFY_NOTICE)
        assertEquals("settings.emailState", Tags.SETTINGS_EMAIL_STATE)
        assertEquals("settings.emailResend", Tags.SETTINGS_EMAIL_RESEND)
        assertEquals("settings.emailNotice", Tags.SETTINGS_EMAIL_NOTICE)
        assertEquals("settings.newEmail", Tags.SETTINGS_NEW_EMAIL)
        assertEquals("settings.emailPassword", Tags.SETTINGS_EMAIL_PASSWORD)
        assertEquals("settings.emailSave", Tags.SETTINGS_EMAIL_SAVE)
        assertTrue(
            Tags.all.containsAll(
                listOf(
                    Tags.HOME_VERIFY_BANNER,
                    Tags.HOME_VERIFY_RESEND,
                    Tags.HOME_VERIFY_NOTICE,
                    Tags.SETTINGS_EMAIL_STATE,
                    Tags.SETTINGS_EMAIL_RESEND,
                    Tags.SETTINGS_EMAIL_NOTICE,
                    Tags.SETTINGS_NEW_EMAIL,
                    Tags.SETTINGS_EMAIL_PASSWORD,
                    Tags.SETTINGS_EMAIL_SAVE,
                ),
            ),
        )
    }

    /** The auth lane, tokens half: the create panel, the secret and the two per-row builders. */
    @Test
    fun theAuthLaneComposesTheCreatePanelAndTheSecret() {
        assertEquals("settings.tokenCreate", Tags.SETTINGS_TOKEN_CREATE)
        assertEquals("settings.tokenName", Tags.SETTINGS_TOKEN_NAME)
        assertEquals("settings.tokenReadOnly", Tags.SETTINGS_TOKEN_READ_ONLY)
        assertEquals("settings.tokenSubmit", Tags.SETTINGS_TOKEN_SUBMIT)
        assertEquals("settings.tokenCancel", Tags.SETTINGS_TOKEN_CANCEL)
        assertEquals("settings.tokenSecret", Tags.SETTINGS_TOKEN_SECRET)
        assertEquals("settings.tokenSecretCopy", Tags.SETTINGS_TOKEN_SECRET_COPY)
        assertEquals("settings.tokenSecretDone", Tags.SETTINGS_TOKEN_SECRET_DONE)
        assertEquals("settings.tokenError", Tags.SETTINGS_TOKEN_ERROR)
        assertTrue(
            Tags.all.containsAll(
                listOf(
                    Tags.SETTINGS_TOKEN_CREATE,
                    Tags.SETTINGS_TOKEN_NAME,
                    Tags.SETTINGS_TOKEN_READ_ONLY,
                    Tags.SETTINGS_TOKEN_SUBMIT,
                    Tags.SETTINGS_TOKEN_CANCEL,
                    Tags.SETTINGS_TOKEN_SECRET,
                    Tags.SETTINGS_TOKEN_SECRET_COPY,
                    Tags.SETTINGS_TOKEN_SECRET_DONE,
                    Tags.SETTINGS_TOKEN_ERROR,
                ),
            ),
        )
        // Qualified builders stay OUT of `all`, like every other one (see the convention at the top).
        assertEquals("settings.tokenBadges.t-1", Tags.settingsTokenBadges("t-1"))
        assertEquals("settings.tokenExpiry.days90", Tags.settingsTokenExpiry(TokenExpiry.Days90))
        assertFalse(Tags.all.contains(Tags.settingsTokenBadges("t-1")))
        assertFalse(Tags.all.contains(Tags.settingsTokenExpiry(TokenExpiry.Days90)))
    }

    /** AI slice 2: the way in, the conversation and the conversations list. */
    @Test
    fun theAskSurfacesAreInTheCatalogue() {
        assertEquals("home.ask", Tags.HOME_ASK)
        assertEquals("ask.root", Tags.ASK_ROOT)
        assertEquals("ask.log", Tags.ASK_LOG)
        assertEquals("ask.field", Tags.ASK_FIELD)
        assertEquals("ask.mic", Tags.ASK_MIC)
        assertEquals("ask.listening", Tags.ASK_LISTENING)
        assertEquals("ask.micNotice", Tags.ASK_MIC_NOTICE)
        assertEquals("ask.send", Tags.ASK_SEND)
        assertEquals("ask.pending", Tags.ASK_PENDING)
        assertEquals("ask.notice", Tags.ASK_NOTICE)
        assertEquals("ask.noticeCode", Tags.ASK_NOTICE_CODE)
        assertEquals("ask.counter", Tags.ASK_COUNTER)
        assertEquals("ask.speakStop", Tags.ASK_SPEAK_STOP)
        assertEquals("ask.new", Tags.ASK_NEW)
        assertEquals("ask.threads", Tags.ASK_THREADS)
        assertEquals("ask.empty", Tags.ASK_EMPTY)
        assertEquals("threads.root", Tags.THREADS_ROOT)
        assertEquals("threads.empty", Tags.THREADS_EMPTY)
        assertEquals("threads.privacy", Tags.THREADS_PRIVACY)
        assertEquals("threads.deleteAll", Tags.THREADS_DELETE_ALL)
        // Every plain constant is IN `all`, which is what `TestTagAuditTest` walks: a tag a screen composes
        // and the catalogue does not list is a tag the audit cannot check, and one this test would still pass
        // on -- the hole a mutation of exactly this kind found.
        assertTrue(
            Tags.all.containsAll(
                listOf(
                    Tags.HOME_ASK,
                    Tags.ASK_ROOT,
                    Tags.ASK_BACK,
                    Tags.ASK_LOG,
                    Tags.ASK_EMPTY,
                    Tags.ASK_PENDING,
                    Tags.ASK_FIELD,
                    Tags.ASK_MIC,
                    Tags.ASK_LISTENING,
                    Tags.ASK_MIC_NOTICE,
                    Tags.ASK_SEND,
                    Tags.ASK_COUNTER,
                    Tags.ASK_NOTICE,
                    Tags.ASK_NOTICE_CODE,
                    Tags.ASK_SPEAK_STOP,
                    Tags.ASK_NEW,
                    Tags.ASK_THREADS,
                    Tags.THREADS_ROOT,
                    Tags.THREADS_BACK,
                    Tags.THREADS_EMPTY,
                    Tags.THREADS_PRIVACY,
                    Tags.THREADS_DELETE_ALL,
                    Tags.THREADS_ERROR,
                    Tags.THREADS_ERROR_CODE,
                ),
            ),
        )
        // Qualified builders stay OUT of `all`, like every other one.
        assertEquals("ask.item.i-1", Tags.askItem("i-1"))
        assertEquals("threads.row.t-1", Tags.threadRow("t-1"))
        assertEquals("threads.delete.t-1", Tags.threadDelete("t-1"))
        assertFalse(Tags.all.contains(Tags.askItem("i-1")))
        assertFalse(Tags.all.contains(Tags.threadRow("t-1")))
        assertFalse(Tags.all.contains(Tags.threadDelete("t-1")))
    }

    /** AI slice 2: search by meaning, the second section under Home's word matches. */
    @Test
    fun theMeaningSectionIsInTheCatalogue() {
        assertEquals("home.meaning", Tags.HOME_MEANING)
        assertEquals("home.meaningFailed", Tags.HOME_MEANING_FAILED)
        assertTrue(Tags.all.containsAll(listOf(Tags.HOME_MEANING, Tags.HOME_MEANING_FAILED)))
        // A qualified builder, so out of `all` like every other one.
        assertEquals("home.meaningMark.i-9", Tags.meaningMark("i-9"))
        assertFalse(Tags.all.contains(Tags.meaningMark("i-9")))
    }

    /** AI slice 1: the Settings block, plus slice 2's second switch. */
    @Test
    fun theAiSurfacesAreInTheCatalogue() {
        assertEquals("settings.aiBlock", Tags.SETTINGS_AI_BLOCK)
        assertEquals("settings.aiAutodraft", Tags.SETTINGS_AI_AUTODRAFT)
        assertEquals("settings.aiSpeak", Tags.SETTINGS_AI_SPEAK)
        assertEquals("settings.aiCounter", Tags.SETTINGS_AI_COUNTER)
        assertEquals("settings.aiPrivacy", Tags.SETTINGS_AI_PRIVACY)
        assertEquals("settings.aiGeneric", Tags.SETTINGS_AI_GENERIC)
        assertTrue(
            Tags.all.containsAll(
                listOf(
                    Tags.SETTINGS_AI_BLOCK,
                    Tags.SETTINGS_AI_AUTODRAFT,
                    Tags.SETTINGS_AI_SPEAK,
                    Tags.SETTINGS_AI_COUNTER,
                    Tags.SETTINGS_AI_PRIVACY,
                    Tags.SETTINGS_AI_GENERIC,
                ),
            ),
        )
    }

    /** AI slice 1: the draft destination's own surface, and the way into it from the create panel. */
    @Test
    fun theDraftScreenIsInTheCatalogue() {
        assertEquals("draft.root", Tags.DRAFT_ROOT)
        assertEquals("draft.action", Tags.DRAFT_ACTION)
        assertEquals("draft.actionNotes", Tags.DRAFT_ACTION_NOTES)
        assertEquals("draft.markName", Tags.DRAFT_MARK_NAME)
        assertEquals("draft.notice", Tags.DRAFT_NOTICE)
        assertEquals("draft.noticeCode", Tags.DRAFT_NOTICE_CODE)
        assertEquals("draft.save", Tags.DRAFT_SAVE)
        assertEquals("browse.createPhoto", Tags.BROWSE_CREATE_PHOTO)
        assertEquals("draft.prop.0", Tags.draftProp(0))
        assertEquals("draft.propMark.2", Tags.draftPropMark(2))
        assertTrue(
            Tags.all.containsAll(
                listOf(
                    Tags.DRAFT_ROOT,
                    Tags.DRAFT_BACK,
                    Tags.DRAFT_PREVIEW,
                    Tags.DRAFT_SHUTTER,
                    Tags.DRAFT_PICK,
                    Tags.DRAFT_RETAKE,
                    Tags.DRAFT_ACTION,
                    Tags.DRAFT_ACTION_NOTES,
                    Tags.DRAFT_NAME,
                    Tags.DRAFT_MARK_NAME,
                    Tags.DRAFT_DESCRIPTION,
                    Tags.DRAFT_MARK_DESCRIPTION,
                    Tags.DRAFT_PROP_ADD,
                    Tags.DRAFT_SAVE,
                    Tags.DRAFT_COUNTER,
                    Tags.DRAFT_GENERIC,
                    Tags.DRAFT_NOTICE,
                    Tags.DRAFT_NOTICE_CODE,
                    Tags.DRAFT_ERROR,
                    Tags.DRAFT_ERROR_CODE,
                    Tags.BROWSE_CREATE_PHOTO,
                ),
            ),
        )
    }
}
