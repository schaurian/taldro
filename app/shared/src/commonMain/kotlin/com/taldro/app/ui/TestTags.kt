@file:Suppress("ktlint:standard:filename")

package com.taldro.app.ui

/**
 * Every testTag the app composes (spec section 4; plan "testTag catalogue"). Screens never write a tag string
 * inline: the audit (task 14) and the Maestro flows read the same names. Convention `<screen>.<element>[.<qualifier>]`,
 * lower camel after the dot, ASCII; a qualifier is a server id or a zero-based position, never a tag value or a name.
 * Each task adds its constants (and builders for qualified tags) here and appends the constants to [all].
 */
object Tags {
    const val SCAN_ROOT = "scan.root"

    /** Debug builds only; renders `ScanState.name` verbatim from task 7, the literal "Idle" until then. */
    const val SCAN_STATE = "scan.state"

    const val SIGNIN_ROOT = "signin.root"
    const val SIGNIN_BASE_URL = "signin.baseUrl"
    const val SIGNIN_EMAIL = "signin.email"
    const val SIGNIN_PASSWORD = "signin.password"
    const val SIGNIN_SUBMIT = "signin.submit"
    const val SIGNIN_REGISTER_TOGGLE = "signin.registerToggle"
    const val SIGNIN_INVITE_CODE = "signin.inviteCode"
    const val SIGNIN_INVITE_PREVIEW = "signin.invitePreview"
    const val SIGNIN_DISPLAY_NAME = "signin.displayName"
    const val SIGNIN_REGISTER = "signin.register"
    const val SIGNIN_ERROR = "signin.error"

    /** Sibling of [SIGNIN_ERROR]: the API `code`, so flows assert on codes and not on copy (9.3). */
    const val SIGNIN_ERROR_CODE = "signin.errorCode"
    const val SIGNIN_PROGRESS = "signin.progress"

    // Scan (task 4 adds the chip and the notice line; the rest of Scan is task 7's)
    const val SCAN_INVENTORY_CHIP = "scan.inventoryChip"

    /** The SessionNotice line on Scan: "You no longer have access to …" / "No connection" (6.2, 6.8). */
    const val SCAN_NOTICE = "scan.notice"

    /** Dismisses [SCAN_NOTICE]; every interactive node carries a tag, because Maestro selects by `id:` only. */
    const val SCAN_NOTICE_DISMISS = "scan.noticeDismiss"

    const val SCAN_STATUS = "scan.status"
    const val SCAN_CAMERA = "scan.camera"
    const val SCAN_BROWSE = "scan.browse"
    const val SCAN_SETTINGS = "scan.settings"
    const val SCAN_MANUAL_ENTRY = "scan.manualEntry"
    const val SCAN_MANUAL_SUBMIT = "scan.manualSubmit"
    const val SCAN_BANNER = "scan.banner"
    const val SCAN_BANNER_CODE = "scan.bannerCode"
    const val SCAN_BANNER_RETRY = "scan.bannerRetry"
    const val SCAN_TAPE_STRIP = "scan.tapeStrip"
    const val SCAN_QUEUED_CHIP = "scan.queuedChip"

    /** `<n>` indexes the list that is visible: the Stow session's rows, or the whole Tape in the strip (4.3). */
    fun tapeRow(n: Int) = "tape.row.$n"

    fun tapeRowStatus(n: Int) = "tape.row.status.$n"

    fun tapeRowUndo(n: Int) = "tape.row.undo.$n"

    fun tapeRowRetry(n: Int) = "tape.row.retry.$n"

    fun tapeRowOpen(n: Int) = "tape.row.open.$n"

    // Inventories (spec 4.2)
    const val INVENTORIES_ROOT = "inventories.root"
    const val INVENTORIES_LIST = "inventories.list"
    const val INVENTORIES_CREATE = "inventories.create"
    const val INVENTORIES_CREATE_NAME = "inventories.createName"
    const val INVENTORIES_CREATE_CONFIRM = "inventories.createConfirm"
    const val INVENTORIES_JOIN = "inventories.join"
    const val INVENTORIES_JOIN_CODE = "inventories.joinCode"
    const val INVENTORIES_JOIN_PREVIEW = "inventories.joinPreview"
    const val INVENTORIES_JOIN_CONFIRM = "inventories.joinConfirm"
    const val INVENTORIES_REFRESH = "inventories.refresh"
    const val INVENTORIES_EMPTY = "inventories.empty"
    const val INVENTORIES_REASON = "inventories.reason"
    const val INVENTORIES_REASON_DISMISS = "inventories.reasonDismiss"
    const val INVENTORIES_ERROR = "inventories.error"
    const val INVENTORIES_ERROR_CODE = "inventories.errorCode"

    /** Qualified by the server id, never by a position or a name (Global Constraints). */
    fun inventoriesRow(inventoryId: String) = "inventories.row.$inventoryId"

    /** Every constant above, for `TagsTest`. Builders for qualified tags are not listed. */
    val all: List<String> =
        listOf(
            SCAN_ROOT,
            SCAN_STATE,
            SIGNIN_ROOT,
            SIGNIN_BASE_URL,
            SIGNIN_EMAIL,
            SIGNIN_PASSWORD,
            SIGNIN_SUBMIT,
            SIGNIN_REGISTER_TOGGLE,
            SIGNIN_INVITE_CODE,
            SIGNIN_INVITE_PREVIEW,
            SIGNIN_DISPLAY_NAME,
            SIGNIN_REGISTER,
            SIGNIN_ERROR,
            SIGNIN_ERROR_CODE,
            SIGNIN_PROGRESS,
            SCAN_INVENTORY_CHIP,
            SCAN_NOTICE,
            SCAN_NOTICE_DISMISS,
            SCAN_STATUS,
            SCAN_CAMERA,
            SCAN_BROWSE,
            SCAN_SETTINGS,
            SCAN_MANUAL_ENTRY,
            SCAN_MANUAL_SUBMIT,
            SCAN_BANNER,
            SCAN_BANNER_CODE,
            SCAN_BANNER_RETRY,
            SCAN_TAPE_STRIP,
            SCAN_QUEUED_CHIP,
            INVENTORIES_ROOT,
            INVENTORIES_LIST,
            INVENTORIES_CREATE,
            INVENTORIES_CREATE_NAME,
            INVENTORIES_CREATE_CONFIRM,
            INVENTORIES_JOIN,
            INVENTORIES_JOIN_CODE,
            INVENTORIES_JOIN_PREVIEW,
            INVENTORIES_JOIN_CONFIRM,
            INVENTORIES_REFRESH,
            INVENTORIES_EMPTY,
            INVENTORIES_REASON,
            INVENTORIES_REASON_DISMISS,
            INVENTORIES_ERROR,
            INVENTORIES_ERROR_CODE,
        )
}
