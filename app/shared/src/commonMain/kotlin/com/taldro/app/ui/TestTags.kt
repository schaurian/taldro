@file:Suppress("ktlint:standard:filename")

package com.taldro.app.ui

import com.taldro.app.platform.HomeSort
import com.taldro.app.platform.ThemeChoice
import com.taldro.app.vm.TokenExpiry

/**
 * Every testTag the app composes (spec section 4; plan "testTag catalogue"). Screens never write a tag string
 * inline: the audit (task 14) and the Maestro flows read the same names. Convention `<screen>.<element>[.<qualifier>]`,
 * lower camel after the dot, ASCII; a qualifier is a server id or a zero-based position, never a tag value or a name.
 * Each task adds its constants (and builders for qualified tags) here and appends the constants to [all].
 *
 * It is one flat registry ON PURPOSE, which is why `LargeClass` is suppressed rather than obeyed: [all] is a
 * single list, and `TagsTest` and the Maestro tag audit both read it to prove that every tag follows the
 * convention and that no two tags collide. Splitting this object would split that list, and a tag that lives
 * in a piece nobody remembered to concatenate is a tag neither check would ever see.
 */
@Suppress("LargeClass")
object Tags {
    const val SCAN_ROOT = "scan.root"

    /** Debug builds only; renders `ScanState.name` verbatim from task 7, the literal "Idle" until then. */
    const val SCAN_STATE = "scan.state"

    const val SIGNIN_ROOT = "signin.root"
    const val SIGNIN_BASE_URL = "signin.baseUrl"
    const val SIGNIN_NOTICE = "signin.notice"
    const val SIGNIN_EMAIL = "signin.email"
    const val SIGNIN_PASSWORD = "signin.password"
    const val SIGNIN_SUBMIT = "signin.submit"
    const val SIGNIN_REGISTER_TOGGLE = "signin.registerToggle"
    const val SIGNIN_INVITE_CODE = "signin.inviteCode"
    const val SIGNIN_INVITE_PREVIEW = "signin.invitePreview"
    const val SIGNIN_DISPLAY_NAME = "signin.displayName"
    const val SIGNIN_REGISTER = "signin.register"
    const val SIGNIN_ERROR = "signin.error"

    /** The switch that agrees to plain `http` on a private network, and the warning above it. */
    const val SIGNIN_PLAIN_HTTP = "signin.plainHttp"
    const val SIGNIN_PLAIN_HTTP_WARNING = "signin.plainHttpWarning"

    /** Sibling of [SIGNIN_ERROR]: the API `code`, so flows assert on codes and not on copy (9.3). */
    const val SIGNIN_ERROR_CODE = "signin.errorCode"
    const val SIGNIN_PROGRESS = "signin.progress"

    /** The "Forgot password?" link. Composed only where `GET /server` said this instance sends mail. */
    const val SIGNIN_FORGOT = "signin.forgot"
    const val SIGNIN_FORGOT_SUBMIT = "signin.forgotSubmit"
    const val SIGNIN_FORGOT_BACK = "signin.forgotBack"

    /**
     * The 202's one sentence, on its OWN node beside [SIGNIN_ERROR]: a flow asserting on the success must not
     * match the node that also carries every refusal.
     */
    const val SIGNIN_FORGOT_SENT = "signin.forgotSent"

    /** The privacy policy link ([com.taldro.app.ui.components.LegalLinks]): sign-in and About. */
    const val LEGAL_PRIVACY = "legal.privacy"

    /** The line under the invite field that says whether a code is required here or merely accepted. */
    const val SIGNIN_INVITE_NOTE = "signin.inviteNote"

    /** "8 to 128 characters." under the password in the register mode, as under the web's. */
    const val SIGNIN_PASSWORD_RULE = "signin.passwordRule"

    /** "Use another server": opens the Server field ([SIGNIN_BASE_URL]) in its place. */
    const val SIGNIN_USE_ANOTHER_SERVER = "signin.useAnotherServer"

    // Scan (task 4 adds the chip and the notice line; the rest of Scan is task 7's)
    const val SCAN_INVENTORY_CHIP = "scan.inventoryChip"

    /** The SessionNotice line on Scan: "You no longer have access to …" / "No connection" (6.2, 6.8). */
    const val SCAN_NOTICE = "scan.notice"

    /** Dismisses [SCAN_NOTICE]; every interactive node carries a tag, because Maestro selects by `id:` only. */
    const val SCAN_NOTICE_DISMISS = "scan.noticeDismiss"

    const val SCAN_STATUS = "scan.status"
    const val SCAN_CAMERA = "scan.camera"

    /**
     * The 56 dp primary a session-modal scanner needs (spec 7.5): composed only while the scanner reports
     * `RequiresGesture`, which on Android is never and on iOS is whenever no reader session is open. Maestro
     * selects by `id:` only, so it carries a tag like every other control.
     */
    const val SCAN_TAP_TO_SCAN = "scan.tapToScan"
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

    /** The inline rename of a quick-created row; composed by `StowPanel`, never by `TapeRowView` (4.3). */
    fun tapeRowRename(n: Int) = "tape.row.rename.$n"

    // --- Stow (task 9; spec 4.3) ---

    const val STOW_HEADER = "stow.header"
    const val STOW_BOX_NAME = "stow.boxName"
    const val STOW_BOX_PATH = "stow.boxPath"
    const val STOW_COUNT = "stow.count"
    const val STOW_DONE = "stow.done"
    const val STOW_BANNER = "stow.banner"

    /** The `code` of a refused rename, the sibling every error node carries (Global Constraints, testTags). */
    const val STOW_BANNER_CODE = "stow.bannerCode"
    const val STOW_BANNER_SWITCH = "stow.bannerSwitch"

    // Inventories (spec 4.2)
    const val INVENTORIES_ROOT = "inventories.root"

    /** Hidden — never disabled — while `InventoriesUiState.canGoBack` is false (redesign spec 2.4, app spec 3.2). */
    const val INVENTORIES_BACK = "inventories.back"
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

    // Import (import design, "Clients"). Two taps: choose the archive, then confirm it -- nothing is
    // uploaded by the first one, because the request spends a per-user cooldown.
    const val INVENTORIES_IMPORT_PICK = "inventories.importPick"
    const val INVENTORIES_IMPORT_FILE = "inventories.importFile"
    const val INVENTORIES_IMPORT = "inventories.import"
    const val INVENTORIES_IMPORT_STATUS = "inventories.importStatus"
    const val INVENTORIES_IMPORT_ERROR = "inventories.importError"
    const val INVENTORIES_IMPORT_PENDING = "inventories.importPending"
    const val INVENTORIES_IMPORT_CONTINUE = "inventories.importContinue"
    const val INVENTORIES_IMPORT_FORGET = "inventories.importForget"

    /** The spacer that ends the import block: the Maestro anchor under its last control (#295). */
    const val INVENTORIES_IMPORT_END = "inventories.importEnd"

    /** Qualified by the server id, never by a position or a name (Global Constraints). */
    fun inventoriesRow(inventoryId: String) = "inventories.row.$inventoryId"

    // --- ResolveSheet (task 8; spec 4.4) ---

    const val RESOLVE_SHEET = "resolve.sheet"

    /** The scrim behind the sheet: a tap on it dismisses (4.4), so it is an interactive node and carries a tag. */
    const val RESOLVE_SCRIM = "resolve.scrim"

    /** The drag handle: a vertical drag expands the sheet to full height (3.3), so it too is interactive. */
    const val RESOLVE_HANDLE = "resolve.handle"

    /**
     * The scan's state **in English** — "In this inventory", "In the trash", "This tag is not used yet"
     * (redesign 4.1). It rendered the `Resolution` class name until step 5; the debug-only [SCAN_STATE] node is
     * where the machine's own name still goes.
     */
    const val RESOLVE_VARIANT = "resolve.variant"
    const val RESOLVE_NAME = "resolve.name"

    /** The whole place block: the "IN" label, the ancestor crumbs and the parent chip (redesign 4.1). */
    const val RESOLVE_PATH = "resolve.path"

    /** The immediate parent, the largest and only coloured thing above the fold; a tap opens that level. */
    const val RESOLVE_PARENT = "resolve.parent"

    /** The place strip: a scanned box's children, or a scanned thing's siblings (redesign 4.1). */
    const val RESOLVE_STRIP = "resolve.strip"
    const val RESOLVE_THUMB = "resolve.thumb"
    const val RESOLVE_QTY_MINUS = "resolve.qtyMinus"
    const val RESOLVE_QTY_PLUS = "resolve.qtyPlus"
    const val RESOLVE_QTY_VALUE = "resolve.qtyValue"

    /** The slot that holds the variant's primary action; the button inside it carries its own tag. */
    const val RESOLVE_PRIMARY = "resolve.primary"
    const val RESOLVE_OPEN = "resolve.open"
    const val RESOLVE_CHECK_OUT = "resolve.checkOut"
    const val RESOLVE_PUT_IN_BOX = "resolve.putInBox"
    const val RESOLVE_STOW_INTO = "resolve.stowInto"
    const val RESOLVE_RESTORE = "resolve.restore"
    const val RESOLVE_SWITCH = "resolve.switch"
    const val RESOLVE_ELSEWHERE_CHIP = "resolve.elsewhereChip"
    const val RESOLVE_CREATE_NAME = "resolve.createName"

    /** The sheet's OPTIONAL number box beside the name; empty means "let the inventory decide" (API 9). */
    const val RESOLVE_CREATE_NUMBER = "resolve.createNumber"

    /** The scanned thing's number on the sheet, and the retired string on the retired body. One at a time. */
    const val RESOLVE_NUMBER = "resolve.number"

    /** The retired-number body: "numbers of deleted items stay taken in this inventory…". */
    const val RESOLVE_RETIRED = "resolve.retired"
    const val RESOLVE_CREATE = "resolve.create"
    const val RESOLVE_ATTACH = "resolve.attach"
    const val RESOLVE_RETRY = "resolve.retry"
    const val RESOLVE_DISMISS = "resolve.dismiss"
    const val RESOLVE_VIEWER_NOTE = "resolve.viewerNote"
    const val RESOLVE_PROGRESS = "resolve.progress"
    const val RESOLVE_ERROR = "resolve.error"
    const val RESOLVE_ERROR_CODE = "resolve.errorCode"

    /** One row per `Resolution.Several` match, zero-based in the order the lookup returned them. */
    fun resolveMatch(n: Int) = "resolve.match.$n"

    /**
     * The foreign rows' OWN name and thumbnail. Row 0 used to borrow [RESOLVE_NAME] and [RESOLVE_THUMB], which
     * is fine while `Elsewhere` or `Several` IS the body — but a `Here` sheet composes `ThingRow` with those
     * same two tags and the "Also in …" expander composes the rows underneath it, so opening the expander put
     * two nodes on each constant and every `resolve.name` assertion (flows 06, 07, 11a, 13) became ambiguous.
     */
    fun resolveMatchName(n: Int) = "resolve.match.$n.name"

    fun resolveMatchThumb(n: Int) = "resolve.match.$n.thumb"

    /** One ancestor crumb on the sheet, keyed by the server id: a tap opens that level (redesign 4.1). */
    fun resolveCrumb(itemId: String) = "resolve.crumb.$itemId"

    /** One tile of the place strip, keyed by the server id; the scanned thing's own tile is in it too. */
    fun resolveTile(itemId: String) = "resolve.tile.$itemId"

    // Browse (task 10; spec 4.7). Rows and per-row actions are keyed by the server id only;
    // there is no positional browse.row.<n>.
    const val BROWSE_ROOT = "browse.root"
    const val BROWSE_SEARCH = "browse.search"
    const val BROWSE_CREATE = "browse.create"
    const val BROWSE_CREATE_NAME = "browse.createName"

    /** Home's create panel: the optional number, with the per-inventory helper line under it (API 9). */
    const val BROWSE_CREATE_NUMBER = "browse.createNumber"
    const val BROWSE_CREATE_CONFIRM = "browse.createConfirm"
    const val BROWSE_CRUMB_ROOT = "browse.crumbRoot"
    const val BROWSE_EMPTY = "browse.empty"
    const val BROWSE_PICK_HERE = "browse.pickHere"
    const val BROWSE_PICK_ROOT = "browse.pickRoot"
    const val BROWSE_PICK_CANCEL = "browse.pickCancel"
    const val BROWSE_ERROR = "browse.error"
    const val BROWSE_ERROR_CODE = "browse.errorCode"
    const val BROWSE_ERROR_RETRY = "browse.errorRetry"

    // --- Place, redesign step 6 (spec 3.3). `browse.tabItems` / `browse.tabTrash` are GONE: Trash is its own
    // route (3.6), not a segmented tab that silently vanishes during a pick. `browse.up` is GONE too: the crumb
    // above the current one IS Up, and a trail plus an Up button is two controls for one idea. What replaces it
    // is BROWSE_BACK, the 48 dp back target every pushed destination carries (2.4).
    //
    // These are `browse.*` and not the `home.*` of spec 3.1 deliberately: Place and Home are different
    // destinations and one node per tag is the rule, so each screen names its own scope, sort and view controls.

    const val BROWSE_BACK = "browse.back"

    /** The identity row: the place's own photo, its name, and "12 things · 3 of them are boxes". */
    const val BROWSE_IDENTITY = "browse.identity"

    /** Beside the search field while a level-scoped query is typed: drops the parent and searches everywhere. */
    const val BROWSE_SEARCH_EVERYWHERE = "browse.searchEverywhere"

    const val BROWSE_SCOPE_ALL = "browse.scopeAll"
    const val BROWSE_SCOPE_LEVEL = "browse.scopeLevel"

    /** Cycles As added / Name A–Z / Recently changed; the label says which one is on. */
    const val BROWSE_SORT = "browse.sort"

    /** The cards/rows toggle. Cards is the default inside a Place (owner's decision, redesign spec 10 §9.4). */
    const val BROWSE_VIEW = "browse.view"

    /** The keyboard-reachable twin of the paging sentinel (a sentinel alone is unreachable without a pointer). */
    const val BROWSE_LOAD_MORE = "browse.loadMore"

    /** The honest terminator: "12 things. That's all of them." Not interactive; tagged so a flow can read it. */
    const val BROWSE_TERMINATOR = "browse.terminator"

    /** "Scan things into this" — starts a Stow session in the open level. */
    const val BROWSE_STOW_INTO = "browse.stowInto"

    /** Browse: re-opens this level as a label pick. */
    const val BROWSE_PRINT_LABELS = "browse.printLabels"

    /** Browse, label pick: the bar's **Print labels (N)**. */
    const val BROWSE_PICK_LABELS = "browse.pickLabels"

    /**
     * The empty state's own action, **Put something in**. A separate node from [BROWSE_CREATE], which is the
     * `ThumbBar`'s create control: both are composed at once on an empty level, and one node per tag is the rule.
     */
    const val BROWSE_EMPTY_CREATE = "browse.emptyCreate"

    /** One chip under an answer. The qualifier is the item's server id, as [browseRow]'s is. */
    fun askItem(id: String): String = "ask.item.$id"

    /** The word under one row of the meaning section. Qualified by the item's server id, as the rows are. */
    fun meaningMark(id: String): String = "home.meaningMark.$id"

    fun threadRow(id: String): String = "threads.row.$id"

    fun threadDelete(id: String): String = "threads.delete.$id"

    fun browseCrumb(itemId: String): String = "browse.crumb.$itemId"

    fun browseRow(itemId: String): String = "browse.row.$itemId"

    fun browseEnter(itemId: String): String = "browse.enter.$itemId"

    fun browseRestore(itemId: String): String = "browse.restore.$itemId"

    fun browsePurge(itemId: String): String = "browse.purge.$itemId"

    /**
     * `purge_all`, the one control in Trash's ThumbBar (3.6, operation 32). Step 6 deleted this name with
     * Browse's trash tab; the CONTROL moved to `TrashScreen` rather than dying with the tab, so the name comes
     * back here. It keeps its `browse.` spelling for the same reason `browseRestore` and `browsePurge` do —
     * the flows that already select it do not move when the screen does.
     */
    const val BROWSE_EMPTY_TRASH = "browse.emptyTrash"

    // Item (task 11; spec 4.5). Crumbs and children are keyed by server id, properties and tags by position.
    const val ITEM_ROOT = "item.root"
    const val ITEM_IMAGE = "item.image"
    const val ITEM_ADD_PHOTO = "item.addPhoto"
    const val ITEM_NAME = "item.name"
    const val ITEM_NAME_FIELD = "item.nameField"
    const val ITEM_DESCRIPTION = "item.description"
    const val ITEM_DESCRIPTION_FIELD = "item.descriptionField"
    const val ITEM_QUANTITY = "item.quantity"

    /**
     * The item's number beside its name: the badge when it has one, **Add a number** when an editor is looking
     * at one that has not. Exactly one of the two is ever composed, so the tag is on one node (9.3).
     */
    const val ITEM_NUMBER = "item.number"
    const val ITEM_NUMBER_FIELD = "item.numberField"
    const val ITEM_QTY_MINUS = "item.qtyMinus"
    const val ITEM_QTY_PLUS = "item.qtyPlus"
    const val ITEM_SAVE = "item.save"
    const val ITEM_CANCEL = "item.cancel"
    const val ITEM_PROP_ADD = "item.propAdd"
    const val ITEM_TAG_FIELD = "item.tagField"
    const val ITEM_TAG_ADD_BY_SCAN = "item.tagAddByScan"
    const val ITEM_TAG_CAMERA = "item.tagCamera"
    const val ITEM_LINKING_BANNER = "item.linkingBanner"
    const val ITEM_LINKING_CANCEL = "item.linkingCancel"
    const val ITEM_BROWSE_CHILDREN = "item.browseChildren"

    /** Item: prints this one thing (spec "Printing"). */
    const val ITEM_PRINT_LABEL = "item.printLabel"

    /** Item: prints a label for everything inside this box; composed only when it holds something. */
    const val ITEM_PRINT_CONTENTS = "item.printContents"
    const val ITEM_MOVE = "item.move"

    /** Item: creates a NEW item inside this one (review r1 parity; not [ITEM_STOW_INTO], which moves things in). */
    const val ITEM_ADD_INSIDE = "item.addInside"

    /** The item screen's primary: opens the name's editor (review r1, P2 #12). */
    const val ITEM_EDIT = "item.edit"
    const val ITEM_STOW_INTO = "item.stowInto"
    const val ITEM_TRASH = "item.trash"
    const val ITEM_TRASHED_BANNER = "item.trashedBanner"
    const val ITEM_RESTORE = "item.restore"
    const val ITEM_ERROR = "item.error"
    const val ITEM_ERROR_CODE = "item.errorCode"
    const val ITEM_ERROR_RETRY = "item.errorRetry"
    const val ITEM_GONE = "item.gone"
    const val ITEM_GONE_BACK = "item.goneBack"
    const val ITEM_FLASH = "item.flash"

    // --- Item, redesign step 6 (spec 3.4) ---

    /** The 48 dp back target at the top of Item's locate block (2.4). */
    const val ITEM_BACK = "item.back"

    /**
     * The immediate parent as a 48 dp `primaryContainer` chip; a tap pushes that ONE Place, which is what keeps
     * spec 4.7's level-entered-from-above invariant true for a hit opened from anywhere. At the root it reads
     * "Top level" and is inert, so the tag is on a working node whenever it is composed.
     */
    const val ITEM_LOCATE = "item.locate"

    /** The dashed "Add a description" row of an item with none (the description pencil is gone, r2 P1-4). */
    const val ITEM_DESCRIPTION_EDIT = "item.descriptionEdit"

    /** The footer's **More**: opens [ITEM_MENU] (design review r2, P1-4). */
    const val ITEM_MORE = "item.more"

    /** The overflow menu over the list: Move…, Add inside, Put things in this…, Print label, Take out, Trash…. */
    const val ITEM_MENU = "item.menu"

    /** The menu's **Take out of box**, composed only while the item is in one (design review r2, P1-5). */
    const val ITEM_TAKE_OUT = "item.takeOut"

    /** The question **Trash…** asks, and its two answers. */
    const val ITEM_TRASH_PANEL = "item.trashPanel"
    const val ITEM_TRASH_CONFIRM = "item.trashConfirm"
    const val ITEM_TRASH_CANCEL = "item.trashCancel"

    /** The scrim under the menu or the trash question; a tap on it closes either. */
    const val ITEM_ACTIONS_SCRIM = "item.actionsScrim"

    /** The "Inside — 7 things" section header, hoisted above the description (3.4). */
    const val ITEM_INSIDE = "item.inside"

    /** "Added 4 Mar · changed 2 days ago", from created_at / updated_at — on every DTO, rendered nowhere before. */
    const val ITEM_FOOTER = "item.footer"

    // Scan camera mode (spec 4.3, task 12)
    const val SCAN_CAMERA_CLOSE = "scan.cameraClose"

    /** The debug overlay's readout of the format the last decode came in as; composed only in debug. */
    const val SCAN_CAMERA_FORMAT = "scan.cameraFormat"
    const val SCAN_TORCH = "scan.torch"
    const val SCAN_CAMERA_PERMISSION = "scan.cameraPermission"
    const val SCAN_CAMERA_SETTINGS = "scan.cameraSettings"

    // Photo (spec 4.6, task 12)
    const val PHOTO_ROOT = "photo.root"
    const val PHOTO_PREVIEW = "photo.preview"
    const val PHOTO_SHUTTER = "photo.shutter"
    const val PHOTO_PICK = "photo.pick"
    const val PHOTO_CONFIRM = "photo.confirm"
    const val PHOTO_RETAKE = "photo.retake"
    const val PHOTO_IMAGE = "photo.image"
    const val PHOTO_REPLACE = "photo.replace"
    const val PHOTO_DELETE = "photo.delete"
    const val PHOTO_CLOSE = "photo.close"
    const val PHOTO_PROGRESS = "photo.progress"
    const val PHOTO_ERROR = "photo.error"

    /** Sibling of [PHOTO_ERROR]: the API `code`, or the client-side `capture_failed` when the camera refused. */
    const val PHOTO_ERROR_CODE = "photo.errorCode"

    // --- receipt intake (#377) ---
    const val RECEIPT_ROOT = "receipt.root"
    const val RECEIPT_BACK = "receipt.back"
    const val RECEIPT_PRIVACY = "receipt.privacy"
    const val RECEIPT_PICK = "receipt.pick"
    const val RECEIPT_CHOSEN = "receipt.chosen"
    const val RECEIPT_PASTE = "receipt.paste"
    const val RECEIPT_NOTE = "receipt.note"
    const val RECEIPT_READ = "receipt.read"
    const val RECEIPT_WAITING = "receipt.waiting"
    const val RECEIPT_STOP = "receipt.stop"
    const val RECEIPT_FAILED = "receipt.failed"
    const val RECEIPT_TRY_AGAIN = "receipt.tryAgain"
    const val RECEIPT_BY_HAND = "receipt.byHand"
    const val RECEIPT_ERROR = "receipt.error"
    const val RECEIPT_ERROR_CODE = "receipt.errorCode"
    const val RECEIPT_NOTHING = "receipt.nothing"
    const val RECEIPT_ATTACH_ANYWAY = "receipt.attachAnyway"
    const val RECEIPT_HEADER_ONLY = "receipt.headerOnly"
    const val RECEIPT_SHOP = "receipt.shop"
    const val RECEIPT_DATE = "receipt.date"
    const val RECEIPT_CURRENCY = "receipt.currency"
    const val RECEIPT_TOTAL = "receipt.total"
    const val RECEIPT_TOTALS = "receipt.totals"
    const val RECEIPT_MORE = "receipt.more"
    const val RECEIPT_GOES_IN = "receipt.goesIn"
    const val RECEIPT_PLACE_CHANGE = "receipt.placeChange"
    const val RECEIPT_KEEP = "receipt.keep"
    const val RECEIPT_LIMIT = "receipt.limit"
    const val RECEIPT_NOT_ADDED = "receipt.notAdded"
    const val RECEIPT_LIST = "receipt.list"
    const val RECEIPT_SAVE = "receipt.save"
    const val RECEIPT_DISCARD = "receipt.discard"
    const val RECEIPT_DISCARD_YES = "receipt.discardYes"
    const val RECEIPT_KEEP_EDITING = "receipt.keepEditing"
    const val RECEIPT_ENTRY_ITEM = "item.receipt"
    const val RECEIPT_ENTRY_HERE = "browse.createReceipt"
    const val RECEIPT_ENTRY_MODE = "draft.receipt"
    const val PURCHASE_ROOT = "purchase.root"
    const val PURCHASE_ADD = "purchase.add"
    const val PURCHASE_PRICE = "purchase.price"
    const val PURCHASE_CURRENCY = "purchase.currency"
    const val PURCHASE_DATE = "purchase.date"
    const val PURCHASE_SHOP = "purchase.shop"
    const val PURCHASE_WARRANTY = "purchase.warranty"
    const val PURCHASE_WARRANTY_FIELD = "purchase.warrantyField"
    const val PURCHASE_EDIT = "purchase.edit"
    const val PURCHASE_SAVE = "purchase.save"
    const val PURCHASE_CANCEL = "purchase.cancel"
    const val PURCHASE_REMOVE = "purchase.remove"
    const val PURCHASE_RECEIPT = "purchase.receipt"
    const val PURCHASE_ATTACH = "purchase.attach"
    const val PURCHASE_DELETE_RECEIPT = "purchase.deleteReceipt"
    const val PURCHASE_DELETE_CONFIRM = "purchase.deleteConfirm"
    const val PURCHASE_VIEWER = "purchase.viewer"
    const val PURCHASE_VIEWER_CLOSE = "purchase.viewerClose"
    const val PURCHASE_ERROR = "purchase.error"
    const val SETTINGS_WARRANTY = "settings.warranty"
    const val SETTINGS_WARRANTY_SAVE = "settings.warrantySave"

    /** The default-warranty dropdown's field, which opens the list of terms in place. */
    const val SETTINGS_WARRANTY_FIELD = "settings.warrantyField"
    const val SHARE_PICK = "share.pick"
    const val SHARE_PICK_CONFIRM = "share.pickConfirm"

    fun receiptRow(index: Int): String = "receipt.row.$index"

    fun receiptRowTick(index: Int): String = "receipt.rowTick.$index"

    fun receiptRowName(index: Int): String = "receipt.rowName.$index"

    fun receiptRowMinus(index: Int): String = "receipt.rowMinus.$index"

    fun receiptRowPlus(index: Int): String = "receipt.rowPlus.$index"

    fun receiptRowQuantity(index: Int): String = "receipt.rowQuantity.$index"

    fun receiptRowPrice(index: Int): String = "receipt.rowPrice.$index"

    fun receiptRowWarranty(index: Int): String = "receipt.rowWarranty.$index"

    fun receiptRowAttach(index: Int): String = "receipt.rowAttach.$index"

    fun receiptRowNew(index: Int): String = "receipt.rowNew.$index"

    fun receiptRowState(index: Int): String = "receipt.rowState.$index"

    fun receiptRowRetry(index: Int): String = "receipt.rowRetry.$index"

    fun sharePickRow(index: Int): String = "share.pickRow.$index"

    fun itemCrumb(itemId: String): String = "item.crumb.$itemId"

    /** Item's trail root: the inventory's name, opening its top level (design review r2, P3). */
    const val ITEM_CRUMB_ROOT = "item.crumbRoot"

    fun itemChild(itemId: String): String = "item.child.$itemId"

    /** The "N inside" target on a child card in Item's own grid: descends into that child's level (3.4). */
    fun itemChildEnter(itemId: String): String = "item.childEnter.$itemId"

    fun itemProp(n: Int): String = "item.prop.$n"

    fun itemPropKey(n: Int): String = "item.propKey.$n"

    fun itemPropValue(n: Int): String = "item.propValue.$n"

    fun itemPropRemove(n: Int): String = "item.propRemove.$n"

    fun itemTag(n: Int): String = "item.tag.$n"

    fun itemTagRemove(n: Int): String = "item.tagRemove.$n"

    fun itemFieldError(field: String): String = "item.fieldError.$field"

    const val SETTINGS_ROOT = "settings.root"

    /** The 48 dp back target every pushed destination carries (redesign spec 2.4). */
    const val SETTINGS_BACK = "settings.back"

    /** The signed-in address, from `GET /me` through `Session.user`; rendered nowhere before step 7 (3.7). */
    const val SETTINGS_EMAIL = "settings.email"

    /** The "Your account" block, which `SettingsRoute(Sections.ACCOUNT)` opens the screen scrolled to (3.5). */
    const val SETTINGS_ACCOUNT_BLOCK = "settings.accountBlock"

    /** The word "Confirmed" / "Not confirmed yet" -- a word, never a colour alone. */
    const val SETTINGS_EMAIL_STATE = "settings.emailState"

    /** The block's own Resend; the banner's is [HOME_VERIFY_RESEND], because a tag names its screen. */
    const val SETTINGS_EMAIL_RESEND = "settings.emailResend"

    /** What the last change-email or resend said. It stays: a line that fades cannot be read twice. */
    const val SETTINGS_EMAIL_NOTICE = "settings.emailNotice"
    const val SETTINGS_NEW_EMAIL = "settings.newEmail"
    const val SETTINGS_EMAIL_PASSWORD = "settings.emailPassword"
    const val SETTINGS_EMAIL_SAVE = "settings.emailSave"

    const val SETTINGS_TOKEN_CREATE = "settings.tokenCreate"
    const val SETTINGS_TOKEN_NAME = "settings.tokenName"
    const val SETTINGS_TOKEN_READ_ONLY = "settings.tokenReadOnly"
    const val SETTINGS_TOKEN_SUBMIT = "settings.tokenSubmit"
    const val SETTINGS_TOKEN_CANCEL = "settings.tokenCancel"

    /**
     * The secret itself, shown once. The node exists only while the panel does, and the panel is the only
     * surface in this app that carries `FLAG_SECURE`.
     */
    const val SETTINGS_TOKEN_SECRET = "settings.tokenSecret"
    const val SETTINGS_TOKEN_SECRET_COPY = "settings.tokenSecretCopy"
    const val SETTINGS_TOKEN_SECRET_DONE = "settings.tokenSecretDone"
    const val SETTINGS_TOKEN_ERROR = "settings.tokenError"

    // Ask taldro (slice 2)

    /** Home's second place-bar control, beside `home.hub`. Composed only where `GET /server` said `ai.ask`. */
    const val HOME_ASK = "home.ask"

    /** The "Close in meaning" heading, and the one line that replaces it when the search fails. */
    const val HOME_MEANING = "home.meaning"
    const val HOME_MEANING_FAILED = "home.meaningFailed"

    /** "No items match …" above the meaning section, when the word list is empty but that section is not. */
    const val HOME_NO_MATCH = "home.noMatch"
    const val ASK_ROOT = "ask.root"
    const val ASK_BACK = "ask.back"

    /** The conversation: one polite live region, with the pending turn inside it. */
    const val ASK_LOG = "ask.log"
    const val ASK_EMPTY = "ask.empty"

    /** The "Looking through this inventory…" turn. Its presence IS "a question is in flight". */
    const val ASK_PENDING = "ask.pending"
    const val ASK_FIELD = "ask.field"

    /** The microphone, composed ONLY where the phone can recognise speech on the device. */
    const val ASK_MIC = "ask.mic"

    /** The line above the question field while the recogniser runs. */
    const val ASK_LISTENING = "ask.listening"

    /** The same line's place when the microphone had something to report instead. */
    const val ASK_MIC_NOTICE = "ask.micNotice"
    const val ASK_SEND = "ask.send"
    const val ASK_COUNTER = "ask.counter"
    const val ASK_DISCLOSURE = "ask.disclosure"

    /** The one plain sentence a failure gets, and the API `code` beside it (spec 6.7, 9.3). */
    const val ASK_NOTICE = "ask.notice"
    const val ASK_NOTICE_CODE = "ask.noticeCode"

    /** The word under an answer while it is being read aloud. One at a time, so a constant, not a builder. */
    const val ASK_SPEAK_STOP = "ask.speakStop"

    const val ASK_NEW = "ask.new"
    const val ASK_THREADS = "ask.threads"

    /** The proposal card under an answer (#460), its buttons, and its one outcome line (a polite live region). */
    const val ASK_PROPOSAL = "ask.proposal"
    const val ASK_PROPOSAL_DO_IT = "ask.proposal.doIt"
    const val ASK_PROPOSAL_CANCEL = "ask.proposal.cancel"
    const val ASK_PROPOSAL_UNDO = "ask.proposal.undo"
    const val ASK_PROPOSAL_OUTCOME = "ask.proposal.outcome"

    /** The check box row of op [index], drawn only when a proposal has several ops. */
    fun askProposalOp(index: Int): String = "ask.proposal.op.$index"

    /** The [n]th "which one?" chip of op [index]. */
    fun askProposalChoice(
        index: Int,
        n: Int,
    ): String = "ask.proposal.choice.$index.$n"

    /** The [n]th "where?" chip of op [index]. */
    fun askProposalWhere(
        index: Int,
        n: Int,
    ): String = "ask.proposal.where.$index.$n"

    const val THREADS_ROOT = "threads.root"
    const val THREADS_BACK = "threads.back"
    const val THREADS_EMPTY = "threads.empty"
    const val THREADS_PRIVACY = "threads.privacy"
    const val THREADS_DELETE_ALL = "threads.deleteAll"
    const val THREADS_ERROR = "threads.error"
    const val THREADS_ERROR_CODE = "threads.errorCode"

    /** The whole AI group. Composed only where `GET /server` said this server drafts. */
    const val SETTINGS_AI_BLOCK = "settings.aiBlock"
    const val SETTINGS_AI_AUTODRAFT = "settings.aiAutodraft"

    /** "Allow AI features": the permission to send content to the AI provider, given or taken back. */
    const val SETTINGS_AI_CONSENT = "settings.aiConsent"

    /** The dialog that asks for that permission on the first AI use (App Store 5.1.2(i)). */
    const val AI_CONSENT_DIALOG = "aiconsent.dialog"
    const val AI_CONSENT_ALLOW = "aiconsent.allow"
    const val AI_CONSENT_NOT_NOW = "aiconsent.notNow"
    const val AI_CONSENT_PRIVACY = "aiconsent.privacy"

    /** "Speak answers" (slice 2): the phone's own switch, beside the draft one. */
    const val SETTINGS_AI_SPEAK = "settings.aiSpeak"

    /** The free-allowance line. Absent when no allowance applies -- never a zero. */
    const val SETTINGS_AI_COUNTER = "settings.aiCounter"
    const val SETTINGS_AI_PRIVACY = "settings.aiPrivacy"
    const val SETTINGS_AI_GENERIC = "settings.aiGeneric"

    // --- the draft destination (AI slice 1) ---

    /** The new-item-from-photo screen. Reachable only where `GET /server` said this server drafts. */
    const val DRAFT_ROOT = "draft.root"
    const val DRAFT_BACK = "draft.back"
    const val DRAFT_PREVIEW = "draft.preview"
    const val DRAFT_SHUTTER = "draft.shutter"
    const val DRAFT_PICK = "draft.pick"

    /** **Add a photo** on a form opened by **Add details**, which has none yet (review r1). */
    const val DRAFT_ADD_PHOTO = "draft.addPhoto"
    const val DRAFT_RETAKE = "draft.retake"

    /** The manual **Draft from photo**; composed when the switch is off or the last attempt failed. */
    const val DRAFT_ACTION = "draft.action"
    const val DRAFT_NAME = "draft.name"
    const val DRAFT_MARK_NAME = "draft.markName"
    const val DRAFT_DESCRIPTION = "draft.description"
    const val DRAFT_MARK_DESCRIPTION = "draft.markDescription"
    const val DRAFT_PROP_ADD = "draft.propAdd"
    const val DRAFT_SAVE = "draft.save"
    const val DRAFT_COUNTER = "draft.counter"
    const val DRAFT_GENERIC = "draft.generic"

    /** Review #5: who does the AI, under the draft's action. [FIND_DISCLOSURE] and [ASK_DISCLOSURE] are its twins. */
    const val DRAFT_DISCLOSURE = "draft.disclosure"

    /**
     * The one quiet line under the AI action. [DRAFT_COUNTER] and [DRAFT_GENERIC] are the two spans inside it,
     * still their own nodes so the flows and the tests that already read them are unchanged.
     */
    const val DRAFT_ACTION_NOTES = "draft.actionNotes"

    /** The one line a failed or refused draft leaves; its sibling carries the API code a flow asserts on. */
    const val DRAFT_NOTICE = "draft.notice"
    const val DRAFT_NOTICE_CODE = "draft.noticeCode"

    /** #374: the place the new item goes, its name, the reason, and the control that changes it. */
    const val DRAFT_PLACE = "draft.place"
    const val DRAFT_PLACE_NAME = "draft.placeName"
    const val DRAFT_PLACE_REASON = "draft.placeReason"
    const val DRAFT_PLACE_CHANGE = "draft.placeChange"

    /** #374 on Home's create panel: the **Goes in** line, its place's name and its **Change**. */
    const val HOME_PLACE = "home.place"
    const val HOME_PLACE_NAME = "home.placeName"
    const val HOME_PLACE_CHANGE = "home.placeChange"

    /** The in-screen picker (not a sheet: Maestro reaches one Compose root only). */
    const val PLACE_PICKER = "place.picker"
    const val PLACE_PICKER_SEARCH = "place.pickerSearch"
    const val PLACE_PICKER_TOP = "place.pickerTop"
    const val PLACE_PICKER_ROW = "place.pickerRow"
    const val PLACE_PICKER_CONFIRM = "place.pickerConfirm"
    const val PLACE_PICKER_CANCEL = "place.pickerCancel"
    const val DRAFT_ERROR = "draft.error"
    const val DRAFT_ERROR_CODE = "draft.errorCode"

    // Duplicate detection (#378): the rows under the draft's name, and the added line on the item.
    const val DUP_ROW = "dup.row"
    const val DUP_LEAD = "dup.lead"
    const val DUP_WHERE = "dup.where"
    const val DUP_OPEN = "dup.open"
    const val DUP_ADD = "dup.add"
    const val DUP_ADD_FAILED = "dup.addFailed"
    const val DUP_DISMISS = "dup.dismiss"
    const val ITEM_ADDED = "item.added"
    const val ITEM_ADDED_UNDO = "item.addedUndo"

    // --- find by photo (#342): the option on Look up, and the surface it opens ---

    /** The **AI photo** option on the look-up panel. Composed only where `GET /server` said `ai.find`. */
    const val FIND_OPTION = "find.option"

    /** The one-line hint under the option, before any photograph is taken. */
    const val FIND_HINT = "find.hint"

    /** The find surface itself, an in-composition overlay of the look-up panel. */
    const val FIND_ROOT = "find.root"

    /** The dim behind it: a tap closes the surface, so it is an interactive node (9.3). */
    const val FIND_SCRIM = "find.scrim"
    const val FIND_CLOSE = "find.close"
    const val FIND_SHUTTER = "find.shutter"
    const val FIND_PICK = "find.pick"

    /** The photograph, on screen for as long as it exists -- whatever the provider answered. */
    const val FIND_PREVIEW = "find.preview"

    /** The control that SPENDS, carrying `AiCopy.FIND_OPTION` and, while it is in flight, `FIND_WORKING`. */
    const val FIND_ACTION = "find.action"
    const val FIND_ACTION_NOTES = "find.actionNotes"
    const val FIND_COUNTER = "find.counter"
    const val FIND_GENERIC = "find.generic"
    const val FIND_DISCLOSURE = "find.disclosure"

    /** "Found with AI": the answer surface's own name, above whichever of the three states is drawn. */
    const val FIND_TITLE = "find.title"

    /** The state's own heading: the named `Looks like: …`, or `Could be one of these`. */
    const val FIND_HEADING = "find.heading"

    /** `matched: words`: this server has no embeddings, so the answer is a guess and says so. */
    const val FIND_WORDS_NOTE = "find.wordsNote"

    /** The candidate list. Named `AiCopy.FIND_LIST_LABEL` for a screen reader. */
    const val FIND_LIST = "find.list"

    /** Opens the rest of the candidates under a confident answer; they are composed only when it is open. */
    const val FIND_NOT_IT = "find.notIt"

    /** "Nothing you have matches", with the drafted name it looked for. */
    const val FIND_NONE = "find.none"
    const val FIND_CREATE = "find.create"
    const val FIND_AGAIN = "find.again"

    /** The one line a failed find leaves; its sibling carries the API code a flow asserts on. */
    const val FIND_NOTICE = "find.notice"
    const val FIND_NOTICE_CODE = "find.noticeCode"

    /** A plan refusal, as the plan's own banner where the action is (#186): `planLinkOf` derives its link. */
    const val FIND_REFUSAL = "find.refusal"
    const val FIND_REFUSAL_CODE = "find.refusalCode"

    /** **Add details** on a create panel: the whole New item form (review r1). */
    const val BROWSE_CREATE_DETAILS = "browse.createDetails"

    /** The camera control in the create panel, on Home and in a Place. */
    const val BROWSE_CREATE_PHOTO = "browse.createPhoto"
    const val SETTINGS_INVENTORY_NAME = "settings.inventoryName"
    const val SETTINGS_INVENTORY_NAME_FIELD = "settings.inventoryNameField"
    const val SETTINGS_INVENTORY_NAME_SAVE = "settings.inventoryNameSave"
    const val SETTINGS_INVENTORY_ROLE = "settings.inventoryRole"

    // The inventory's numbering (API section 9), owner only — composed for nobody else at all.
    const val SETTINGS_NUMBERING_AUTO = "settings.numberingAuto"
    const val SETTINGS_NEXT_NUMBER = "settings.nextNumber"
    const val SETTINGS_REUSE_NUMBERS = "settings.reuseNumbers"
    const val SETTINGS_NUMBERING_SAVE = "settings.numberingSave"
    const val SETTINGS_MEMBERS = "settings.members"
    const val SETTINGS_DELETE_INVENTORY = "settings.deleteInventory"
    const val SETTINGS_SWITCH = "settings.switch"

    /** The export (export design, "Clients"): one control and one status line, for every member. */
    const val SETTINGS_EXPORT = "settings.export"
    const val SETTINGS_EXPORT_STATUS = "settings.exportStatus"

    const val SETTINGS_DISPLAY_NAME = "settings.displayName"
    const val SETTINGS_DISPLAY_NAME_FIELD = "settings.displayNameField"
    const val SETTINGS_DISPLAY_NAME_SAVE = "settings.displayNameSave"
    const val SETTINGS_PASSWORD_CURRENT = "settings.passwordCurrent"
    const val SETTINGS_PASSWORD_NEW = "settings.passwordNew"
    const val SETTINGS_PASSWORD_SAVE = "settings.passwordSave"
    const val SETTINGS_DELETE_ACCOUNT_PASSWORD = "settings.deleteAccountPassword"
    const val SETTINGS_DELETE_ACCOUNT = "settings.deleteAccount"
    const val SETTINGS_HAPTICS = "settings.haptics"
    const val SETTINGS_KEEP_AWAKE = "settings.keepAwake"
    const val SETTINGS_THEME = "settings.theme"
    const val SETTINGS_BASE_URL = "settings.baseUrl"
    const val SETTINGS_SIGN_OUT = "settings.signOut"
    const val SETTINGS_VERSION = "settings.version"
    const val SETTINGS_FEEDBACK = "settings.feedback"
    const val SETTINGS_ERROR = "settings.error"
    const val SETTINGS_ERROR_CODE = "settings.errorCode"

    // Plans and capacity (#186): Settings' Plan group, the About row, and the plan screen.
    const val SETTINGS_PLAN_BLOCK = "settings.planBlock"
    const val SETTINGS_PLAN_ABOUT = "settings.planAbout"
    const val SETTINGS_PLAN_ABOUT_NOTE = "settings.planAboutNote"
    const val SETTINGS_PLAN_OPEN = "settings.planOpen"
    const val SETTINGS_ABOUT_PLAN = "settings.aboutPlan"
    const val PLAN_ROOT = "plan.root"
    const val PLAN_BACK = "plan.back"
    const val PLAN_PROGRESS = "plan.progress"
    const val PLAN_UNAVAILABLE = "plan.unavailable"
    const val PLAN_ERROR = "plan.error"
    const val PLAN_ERROR_CODE = "plan.errorCode"
    const val PLAN_ERROR_RETRY = "plan.errorRetry"
    const val PLAN_ABOUT = "plan.about"
    const val PLAN_ABOUT_NOTE = "plan.aboutNote"
    const val PLAN_STATUS = "plan.status"
    const val PLAN_SEATS = "plan.seats"
    const val PLAN_SEATS_NOTE = "plan.seatsNote"
    const val PLAN_ITEMS = "plan.items"

    /** The bar under the item count; its `contentDescription` is `PlanCopy.ITEMS_BAR_LABEL`. */
    const val PLAN_ITEMS_BAR = "plan.itemsBar"
    const val PLAN_ITEMS_WARNING = "plan.itemsWarning"
    const val PLAN_AI = "plan.ai"
    const val PLAN_AI_NOTE = "plan.aiNote"
    const val PLAN_KEY_HINT = "plan.keyHint"
    const val PLAN_KEY_FIELD = "plan.keyField"
    const val PLAN_KEY_SUBMIT = "plan.keySubmit"
    const val PLAN_KEY_REFUSAL = "plan.keyRefusal"

    /** Sibling of [PLAN_KEY_REFUSAL]: the API `code`, so flows assert on codes and not on copy (9.3). */
    const val PLAN_KEY_REFUSAL_CODE = "plan.keyRefusalCode"
    const val PLAN_INSTANCE = "plan.instance"

    /** The one line after a redemption or a removal (plans plan, decided question 5). */
    const val PLAN_RESULT = "plan.result"
    const val PLAN_HELD_LIST = "plan.heldList"
    const val PLAN_REMOVE_FAILURE = "plan.removeFailure"

    /** The spacer that ends the plan screen's column: the Maestro anchor under its last control (#295). */
    const val PLAN_END = "plan.end"

    const val MEMBERS_ROOT = "members.root"
    const val MEMBERS_BACK = "members.back"

    /** "3 people · you are the owner" — the dimmed line under "Who can get in" (3.7). */
    const val MEMBERS_COUNT = "members.count"

    /** The owner-only invite-codes block, which `MembersRoute(Sections.INVITES)` scrolls to (3.5). */
    const val MEMBERS_INVITES_BLOCK = "members.invitesBlock"

    /** The `EmptyState` under the "Invite codes" heading when an owner has issued none (3.7). */
    const val MEMBERS_INVITES_EMPTY = "members.invitesEmpty"
    const val MEMBERS_INVITE_CREATE = "members.inviteCreate"
    const val MEMBERS_INVITE_ROLE = "members.inviteRole"
    const val MEMBERS_INVITE_EXPIRY = "members.inviteExpiry"
    const val MEMBERS_INVITE_MAX_USES = "members.inviteMaxUses"
    const val MEMBERS_INVITE_CONFIRM = "members.inviteConfirm"
    const val MEMBERS_NEW_CODE = "members.newCode"

    /** People's **Leave this inventory**, the one home Leave has on every platform (design review r2). */
    const val MEMBERS_LEAVE = "members.leave"

    /** The only owner's reason they cannot leave. */
    const val MEMBERS_SOLE_OWNER = "members.soleOwner"
    const val MEMBERS_NEW_CODE_COPY = "members.newCodeCopy"
    const val MEMBERS_NEW_CODE_SHARE = "members.newCodeShare"
    const val MEMBERS_ERROR = "members.error"
    const val MEMBERS_ERROR_CODE = "members.errorCode"

    /** `settings.token.<tokenId>` — the qualifier is the server id (spec 4.8). */
    fun settingsToken(tokenId: String): String = "settings.token.$tokenId"

    fun settingsTokenRevoke(tokenId: String): String = "settings.tokenRevoke.$tokenId"

    /** The row's badge line, so a flow can read "API token · Read-only" without matching the whole row. */
    fun settingsTokenBadges(tokenId: String): String = "settings.tokenBadges.$tokenId"

    /** One node per expiry preset. Qualified, so it stays out of [all] like every other builder. */
    fun settingsTokenExpiry(expiry: TokenExpiry): String = "settings.tokenExpiry.${expiry.wire}"

    /** One properties row of the draft form, by position; qualified builders stay out of [all]. */
    fun draftProp(index: Int): String = "draft.prop.$index"

    fun draftPropKey(index: Int): String = "draft.propKey.$index"

    fun draftPropValue(index: Int): String = "draft.propValue.$index"

    fun draftPropRemove(index: Int): String = "draft.propRemove.$index"

    fun draftPropMark(index: Int): String = "draft.propMark.$index"

    /** One offered tag, by position: a suggestion is not a tag until it is tapped. */
    fun draftSuggestedTag(index: Int): String = "draft.suggestedTag.$index"

    /** `settings.fieldError.<field>` — the qualifier is the API field name of `details[].field`. */
    fun settingsFieldError(field: String): String = "settings.fieldError.$field"

    /** `settings.theme.<system|light|dark>` — one node per choice, so a flow can tap the one it wants. */
    fun settingsTheme(choice: ThemeChoice): String = "settings.theme.${choice.wire}"

    fun membersRow(userId: String): String = "members.row.$userId"

    fun membersRole(userId: String): String = "members.role.$userId"

    /** A member row's "joined 4 Mar" line, which is never cut (RowWordsTest). */
    fun membersJoined(userId: String): String = "members.joined.$userId"

    fun membersRemove(userId: String): String = "members.remove.$userId"

    /** The "you" badge beside the signed-in user's own name (web `MembersPage`'s badge). */
    fun membersYou(userId: String): String = "members.you.$userId"

    /** A member row's address line: the local part may be cut, the domain never is. */
    fun membersEmailDomain(userId: String): String = "members.emailDomain.$userId"

    fun membersInvite(inviteId: String): String = "members.invite.$inviteId"

    fun membersInviteCode(inviteId: String): String = "members.inviteCode.$inviteId"

    fun membersInviteCopy(inviteId: String): String = "members.inviteCopy.$inviteId"

    /** Per-row Share, beside Copy and Revoke (3.7); the new-code block has had one since task 13. */
    fun membersInviteShare(inviteId: String): String = "members.inviteShare.$inviteId"

    fun membersInviteRevoke(inviteId: String): String = "members.inviteRevoke.$inviteId"

    /** An open invite's link (`InviteDto.url`), when the server has a public UI URL. */
    fun membersInviteLink(inviteId: String): String = "members.inviteLink.$inviteId"

    /** An open invite's QR of that link. */
    fun membersInviteQr(inviteId: String): String = "members.inviteQr.$inviteId"

    // --- Hub and Trash (redesign spec 3.5, 3.6; step 3 lands the routes, step 7 the screens) ---

    const val HUB_ROOT = "hub.root"
    const val HUB_BACK = "hub.back"

    /** The inventory name at h1, and the one dimmed line under it: "You are the owner · 247 items · …" (3.5). */
    const val HUB_NAME = "hub.name"
    const val HUB_SUMMARY = "hub.summary"

    /** The seven tiles of 3.5, in the order they are composed. */
    const val HUB_EVERYTHING = "hub.everything"

    /** The "Trash" tile → `TrashRoute`. */
    const val HUB_TRASH = "hub.trash"

    /** Visible to EVERY role: `list_members` takes `Member<Viewer>` (api/src/inventories/members.rs). */
    const val HUB_PEOPLE = "hub.people"

    /** Look up, from the hub: back to Home with the look-up panel open (review r1, #18). */
    const val HUB_LOOKUP = "hub.lookup"

    /** The one owner-only tile, hidden — never disabled — for anyone else (3.5, app spec 3.2). */
    const val HUB_INVITES = "hub.invites"

    /**
     * The "Settings" tile → `SettingsRoute`. Home retired `scan.settings` in step 4, and the Hub is the door the
     * redesign puts in its place ("Settings is one tap further away, through the Hub").
     */
    const val HUB_SETTINGS = "hub.settings"
    const val HUB_SWITCH = "hub.switch"
    const val HUB_ACCOUNT = "hub.account"
    const val HUB_ERROR = "hub.error"
    const val HUB_ERROR_CODE = "hub.errorCode"

    const val TRASH_ROOT = "trash.root"
    const val TRASH_BACK = "trash.back"

    /** "12 things", or "1000+ things" at the listing's cap (3.6; design review r2). */
    const val TRASH_COUNT = "trash.count"
    const val TRASH_RETENTION = "trash.retention"

    /** The `EmptyState` panel, composed instead of the list when the trash holds nothing. */
    const val TRASH_EMPTY = "trash.empty"
    const val TRASH_ERROR = "trash.error"
    const val TRASH_ERROR_CODE = "trash.errorCode"

    /**
     * What the row that changed says back, in place of its name and its two actions, until the listing that
     * answers the write arrives (#169). Qualified by the item id like every other node of that row, so a flow
     * or a test reads the answer of the row it pressed and not of whichever row happens to be first.
     */
    fun trashAnswer(itemId: String): String = "trash.answer.$itemId"

    /** A trash row's name, two lines before it ellipsises, with the actions under it (design review r2). */
    fun trashName(itemId: String): String = "trash.name.$itemId"

    // --- Home (redesign spec 3.1, step 4). The route is still `ScanRoute`, so the scan band keeps its
    // `scan.*` names and only the controls that are new to the inventory body are `home.*`.

    /** The 48 dp icon target at the end of the place bar → `HubRoute`. */
    const val HOME_HUB = "home.hub"

    /**
     * The unverified-address banner, on Home. Composed only when [com.taldro.app.auth.VerificationState.show]
     * is true; there is no hidden placeholder to find.
     */
    const val HOME_VERIFY_BANNER = "home.verifyBanner"
    const val HOME_VERIFY_RESEND = "home.verifyResend"
    const val HOME_VERIFY_NOTICE = "home.verifyNotice"

    /** The segmented scope track: the web's own labels, "Everything" and "This level". */
    const val HOME_SCOPE_ALL = "home.scopeAll"
    const val HOME_SCOPE_LEVEL = "home.scopeLevel"

    /**
     * Opens the sort menu, and carries the CURRENT sort's name (#167). It cycled through three until five
     * values made a cycle a bad control.
     */
    const val HOME_SORT = "home.sort"

    /** The panel [HOME_SORT] opens: the five sorts, the current one checked. */
    const val HOME_SORT_MENU = "home.sortMenu"

    /** Rows ↔ cards; the choice persists per device. */
    const val HOME_LAYOUT = "home.layout"

    /** "Sorting applies to the N items loaded." — composed only when a partial page is actually in play. */
    const val HOME_CAP_NOTE = "home.capNote"

    /** The keyboard path to the next page: a sentinel that only fires on scroll is unreachable without one. */
    const val HOME_LOAD_MORE = "home.loadMore"

    /** "247 items. That's all of them." */
    const val HOME_TERMINATOR = "home.terminator"
    const val HOME_EMPTY = "home.empty"

    /** The empty photo box of a photoless item: which glyph it drew (`PhotoPlaceholder`). One per box. */
    const val PHOTO_EMPTY_BOX = "photo.empty.box"
    const val PHOTO_EMPTY_ITEM = "photo.empty.item"

    /** The first page in flight with nothing on screen yet: a blank Home is not an empty one. */
    const val HOME_PROGRESS = "home.progress"

    /** The listing's own failure, distinct from `scan.banner`, which belongs to the Tape (5.6). */
    const val HOME_ERROR = "home.error"
    const val HOME_ERROR_CODE = "home.errorCode"
    const val HOME_ERROR_RETRY = "home.errorRetry"

    /** The empty state's one action: offer a tag-shaped search term to the look-up path (5). */
    const val HOME_EMPTY_LOOKUP = "home.emptyLookup"

    /** Opens the look-up panel (3.2), replacing the undiscoverable long-press on the status line. */
    const val SCAN_LOOKUP = "scan.lookup"
    const val SCAN_LOOKUP_CLOSE = "scan.lookupClose"

    /** Look up's "This inventory / All inventories" switch, one node per choice (the web's `LookupView`). */
    const val SCAN_LOOKUP_SCOPE_HERE = "scan.lookupScopeHere"
    const val SCAN_LOOKUP_SCOPE_ALL = "scan.lookupScopeAll"

    /** The dim behind the look-up panel: a tap on it closes the panel, so it is an interactive node (9.3). */
    const val SCAN_LOOKUP_SCRIM = "scan.lookupScrim"

    // The label sheet (spec "Printing").
    const val LABELS_ROOT = "labels.root"
    const val LABELS_BACK = "labels.back"
    const val LABELS_PRINT = "labels.print"
    const val LABELS_START_AT = "labels.startAt"
    const val LABELS_ERROR = "labels.error"

    // Label printers (#420): the switch in the three create forms, the note on the item, Send to on Labels,
    // the link to the web's printer settings.
    const val PRINT_SWITCH = "print.switch"
    const val ITEM_PRINT_NOTE = "item.printNote"
    const val ITEM_PRINT_AGAIN = "item.printAgain"
    const val LABELS_SEND_TO = "labels.sendTo"
    const val LABELS_SEND_SHOW_NAME = "labels.sendShowName"
    const val LABELS_SEND_LARGE = "labels.sendLarge"
    const val LABELS_SEND_SENT = "labels.sendSent"
    const val LABELS_SEND_PRINTER = "labels.sendPrinter"
    const val LABELS_CREATE = "labels.create"
    const val SETTINGS_PRINTERS_OPEN = "settings.printersOpen"

    /** One label of the preview, by its zero-based position on the sheet. */
    fun labelAt(n: Int): String = "labels.label.$n"

    /**
     * One candidate row of a find answer, by its zero-based position in the API's ranking. By POSITION and not
     * by item id, because the rows are what the answer ORDERED and a flow that tapped an id would be asserting
     * on a model's output; and because an item id is not a qualifier this catalogue allows.
     */
    fun findRow(n: Int): String = "find.row.$n"

    /** The enter target [Tags.findRow]'s row would carry; a find never composes one, and never shares a name. */
    fun findRowOpen(n: Int): String = "find.rowOpen.$n"

    /** Row `n` of the keys held, by position: a key id is not a qualifier this catalogue allows. */
    fun planHeld(n: Int): String = "plan.held.$n"

    fun planHeldRemove(n: Int): String = "plan.heldRemove.$n"

    fun planHeldBody(n: Int): String = "plan.heldBody.$n"

    fun planHeldConfirm(n: Int): String = "plan.heldConfirm.$n"

    fun planHeldCancel(n: Int): String = "plan.heldCancel.$n"

    /**
     * **See your plan** inside the banner tagged [bannerTag]: `home.error` -> `home.errorPlan` (#186). Derived
     * from the banner's own tag rather than added per screen, because `ErrorBanner` covers six of them and a
     * seventh added later gets the link -- and its node -- without a catalogue edit.
     */
    fun planLinkOf(bannerTag: String): String = "${bannerTag}Plan"

    /**
     * The API `request_id` inside the banner or error line tagged [bannerTag]: `home.error` becomes
     * `home.errorRequestId` (#168). Derived for the same reason [planLinkOf] is -- one composable renders
     * every one of them, and a fifteenth surface added later gets its node without a catalogue edit.
     */
    fun requestIdOf(bannerTag: String): String = "${bannerTag}RequestId"

    /**
     * One row of the sort menu, by the sort's own `wire` — `home.sortOption.quantity` (#167). Qualified like
     * `settingsTokenExpiry`, whose qualifier is also an enum's stable wire spelling rather than its label: a
     * flow that selects by the WORD on the control would break the day the word is translated.
     */
    fun homeSortOption(sort: HomeSort): String = "home.sortOption.${sort.wire}"

    /** One term in the default-warranty dropdown, qualified by its months (a wire value, not the label). */
    fun settingsWarrantyOption(months: Int): String = "settings.warrantyOption.$months"

    /** Every constant above, for `TagsTest`. Builders for qualified tags are not listed. */
    val all: List<String> =
        listOf(
            SCAN_ROOT,
            SCAN_STATE,
            SIGNIN_ROOT,
            SIGNIN_BASE_URL,
            SIGNIN_NOTICE,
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
            SIGNIN_PLAIN_HTTP,
            SIGNIN_PLAIN_HTTP_WARNING,
            SIGNIN_PROGRESS,
            SIGNIN_FORGOT,
            SIGNIN_FORGOT_SUBMIT,
            SIGNIN_FORGOT_BACK,
            SIGNIN_FORGOT_SENT,
            LEGAL_PRIVACY,
            SIGNIN_INVITE_NOTE,
            SIGNIN_PASSWORD_RULE,
            SIGNIN_USE_ANOTHER_SERVER,
            SCAN_INVENTORY_CHIP,
            SCAN_NOTICE,
            SCAN_NOTICE_DISMISS,
            SCAN_STATUS,
            SCAN_CAMERA,
            SCAN_TAP_TO_SCAN,
            SCAN_MANUAL_ENTRY,
            SCAN_MANUAL_SUBMIT,
            SCAN_BANNER,
            SCAN_BANNER_CODE,
            SCAN_BANNER_RETRY,
            SCAN_TAPE_STRIP,
            SCAN_QUEUED_CHIP,
            INVENTORIES_ROOT,
            INVENTORIES_BACK,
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
            INVENTORIES_IMPORT_PICK,
            INVENTORIES_IMPORT_FILE,
            INVENTORIES_IMPORT,
            INVENTORIES_IMPORT_STATUS,
            INVENTORIES_IMPORT_ERROR,
            INVENTORIES_IMPORT_PENDING,
            INVENTORIES_IMPORT_CONTINUE,
            INVENTORIES_IMPORT_FORGET,
            INVENTORIES_IMPORT_END,
            RESOLVE_SHEET,
            RESOLVE_SCRIM,
            RESOLVE_HANDLE,
            RESOLVE_VARIANT,
            RESOLVE_NAME,
            RESOLVE_PATH,
            RESOLVE_PARENT,
            RESOLVE_STRIP,
            RESOLVE_THUMB,
            RESOLVE_QTY_MINUS,
            RESOLVE_QTY_PLUS,
            RESOLVE_QTY_VALUE,
            RESOLVE_PRIMARY,
            RESOLVE_OPEN,
            RESOLVE_CHECK_OUT,
            RESOLVE_PUT_IN_BOX,
            RESOLVE_STOW_INTO,
            RESOLVE_RESTORE,
            RESOLVE_SWITCH,
            RESOLVE_ELSEWHERE_CHIP,
            RESOLVE_CREATE_NAME,
            RESOLVE_CREATE_NUMBER,
            RESOLVE_NUMBER,
            RESOLVE_RETIRED,
            RESOLVE_CREATE,
            RESOLVE_ATTACH,
            RESOLVE_RETRY,
            RESOLVE_DISMISS,
            RESOLVE_VIEWER_NOTE,
            RESOLVE_PROGRESS,
            RESOLVE_ERROR,
            RESOLVE_ERROR_CODE,
            STOW_HEADER,
            STOW_BOX_NAME,
            STOW_BOX_PATH,
            STOW_COUNT,
            STOW_DONE,
            STOW_BANNER,
            STOW_BANNER_CODE,
            STOW_BANNER_SWITCH,
            BROWSE_ROOT,
            BROWSE_SEARCH,
            BROWSE_CREATE,
            BROWSE_CREATE_NAME,
            BROWSE_CREATE_NUMBER,
            BROWSE_CREATE_CONFIRM,
            BROWSE_CRUMB_ROOT,
            ITEM_CRUMB_ROOT,
            BROWSE_EMPTY,
            BROWSE_PICK_HERE,
            BROWSE_PICK_ROOT,
            BROWSE_PICK_CANCEL,
            BROWSE_ERROR,
            BROWSE_ERROR_CODE,
            BROWSE_ERROR_RETRY,
            BROWSE_BACK,
            BROWSE_IDENTITY,
            BROWSE_SEARCH_EVERYWHERE,
            BROWSE_SCOPE_ALL,
            BROWSE_SCOPE_LEVEL,
            BROWSE_SORT,
            BROWSE_VIEW,
            BROWSE_LOAD_MORE,
            BROWSE_TERMINATOR,
            BROWSE_STOW_INTO,
            BROWSE_PRINT_LABELS,
            BROWSE_PICK_LABELS,
            BROWSE_EMPTY_CREATE,
            ITEM_ROOT,
            ITEM_IMAGE,
            ITEM_ADD_PHOTO,
            ITEM_NAME,
            ITEM_NAME_FIELD,
            ITEM_DESCRIPTION,
            ITEM_DESCRIPTION_FIELD,
            ITEM_QUANTITY,
            ITEM_NUMBER,
            ITEM_NUMBER_FIELD,
            ITEM_QTY_MINUS,
            ITEM_QTY_PLUS,
            ITEM_SAVE,
            ITEM_CANCEL,
            ITEM_PROP_ADD,
            ITEM_TAG_FIELD,
            ITEM_TAG_ADD_BY_SCAN,
            ITEM_TAG_CAMERA,
            ITEM_LINKING_BANNER,
            ITEM_LINKING_CANCEL,
            ITEM_BROWSE_CHILDREN,
            ITEM_PRINT_LABEL,
            ITEM_PRINT_CONTENTS,
            ITEM_MOVE,
            ITEM_ADD_INSIDE,
            ITEM_EDIT,
            ITEM_STOW_INTO,
            ITEM_TRASH,
            ITEM_TRASHED_BANNER,
            ITEM_RESTORE,
            ITEM_ERROR,
            ITEM_ERROR_CODE,
            ITEM_ERROR_RETRY,
            ITEM_GONE,
            ITEM_GONE_BACK,
            ITEM_FLASH,
            ITEM_BACK,
            ITEM_LOCATE,
            ITEM_DESCRIPTION_EDIT,
            ITEM_MORE,
            ITEM_MENU,
            ITEM_TAKE_OUT,
            ITEM_TRASH_PANEL,
            ITEM_TRASH_CONFIRM,
            ITEM_TRASH_CANCEL,
            ITEM_ACTIONS_SCRIM,
            ITEM_INSIDE,
            ITEM_FOOTER,
            SETTINGS_ROOT,
            SETTINGS_BACK,
            SETTINGS_EMAIL,
            SETTINGS_ACCOUNT_BLOCK,
            SETTINGS_EMAIL_STATE,
            SETTINGS_EMAIL_RESEND,
            SETTINGS_EMAIL_NOTICE,
            SETTINGS_NEW_EMAIL,
            SETTINGS_EMAIL_PASSWORD,
            SETTINGS_EMAIL_SAVE,
            SETTINGS_TOKEN_CREATE,
            SETTINGS_TOKEN_NAME,
            SETTINGS_TOKEN_READ_ONLY,
            SETTINGS_TOKEN_SUBMIT,
            SETTINGS_TOKEN_CANCEL,
            SETTINGS_TOKEN_SECRET,
            SETTINGS_TOKEN_SECRET_COPY,
            SETTINGS_TOKEN_SECRET_DONE,
            SETTINGS_TOKEN_ERROR,
            HOME_ASK,
            HOME_MEANING,
            HOME_MEANING_FAILED,
            HOME_NO_MATCH,
            ASK_ROOT,
            ASK_BACK,
            ASK_LOG,
            ASK_EMPTY,
            ASK_PENDING,
            ASK_FIELD,
            ASK_MIC,
            ASK_LISTENING,
            ASK_MIC_NOTICE,
            ASK_SEND,
            ASK_COUNTER,
            ASK_DISCLOSURE,
            ASK_NOTICE,
            ASK_NOTICE_CODE,
            ASK_SPEAK_STOP,
            ASK_NEW,
            ASK_THREADS,
            ASK_PROPOSAL,
            ASK_PROPOSAL_DO_IT,
            ASK_PROPOSAL_CANCEL,
            ASK_PROPOSAL_UNDO,
            ASK_PROPOSAL_OUTCOME,
            THREADS_ROOT,
            THREADS_BACK,
            THREADS_EMPTY,
            THREADS_PRIVACY,
            THREADS_DELETE_ALL,
            THREADS_ERROR,
            THREADS_ERROR_CODE,
            SETTINGS_AI_BLOCK,
            SETTINGS_AI_AUTODRAFT,
            SETTINGS_AI_CONSENT,
            AI_CONSENT_DIALOG,
            AI_CONSENT_ALLOW,
            AI_CONSENT_NOT_NOW,
            AI_CONSENT_PRIVACY,
            SETTINGS_AI_SPEAK,
            SETTINGS_AI_COUNTER,
            SETTINGS_AI_PRIVACY,
            SETTINGS_AI_GENERIC,
            DRAFT_ROOT,
            DRAFT_BACK,
            DRAFT_PREVIEW,
            DRAFT_SHUTTER,
            DRAFT_PICK,
            DRAFT_RETAKE,
            DRAFT_ADD_PHOTO,
            DRAFT_ACTION,
            DRAFT_NAME,
            DRAFT_MARK_NAME,
            DRAFT_DESCRIPTION,
            DRAFT_MARK_DESCRIPTION,
            DRAFT_PROP_ADD,
            DRAFT_SAVE,
            DRAFT_COUNTER,
            DRAFT_GENERIC,
            DRAFT_DISCLOSURE,
            DRAFT_ACTION_NOTES,
            DRAFT_NOTICE,
            DRAFT_NOTICE_CODE,
            DRAFT_PLACE,
            DRAFT_PLACE_NAME,
            DRAFT_PLACE_REASON,
            DRAFT_PLACE_CHANGE,
            HOME_PLACE,
            HOME_PLACE_NAME,
            HOME_PLACE_CHANGE,
            PLACE_PICKER,
            PLACE_PICKER_SEARCH,
            PLACE_PICKER_TOP,
            PLACE_PICKER_ROW,
            PLACE_PICKER_CONFIRM,
            PLACE_PICKER_CANCEL,
            DRAFT_ERROR,
            DRAFT_ERROR_CODE,
            DUP_ROW,
            DUP_LEAD,
            DUP_WHERE,
            DUP_OPEN,
            DUP_ADD,
            DUP_ADD_FAILED,
            DUP_DISMISS,
            ITEM_ADDED,
            ITEM_ADDED_UNDO,
            BROWSE_CREATE_PHOTO,
            BROWSE_CREATE_DETAILS,
            FIND_OPTION,
            FIND_HINT,
            FIND_ROOT,
            FIND_SCRIM,
            FIND_CLOSE,
            FIND_SHUTTER,
            FIND_PICK,
            FIND_PREVIEW,
            FIND_ACTION,
            FIND_ACTION_NOTES,
            FIND_COUNTER,
            FIND_GENERIC,
            FIND_DISCLOSURE,
            FIND_TITLE,
            FIND_HEADING,
            FIND_WORDS_NOTE,
            FIND_LIST,
            FIND_NOT_IT,
            FIND_NONE,
            FIND_CREATE,
            FIND_AGAIN,
            FIND_NOTICE,
            FIND_NOTICE_CODE,
            FIND_REFUSAL,
            FIND_REFUSAL_CODE,
            HOME_VERIFY_BANNER,
            HOME_VERIFY_RESEND,
            HOME_VERIFY_NOTICE,
            SETTINGS_INVENTORY_NAME,
            SETTINGS_INVENTORY_NAME_FIELD,
            SETTINGS_INVENTORY_NAME_SAVE,
            SETTINGS_INVENTORY_ROLE,
            SETTINGS_NUMBERING_AUTO,
            SETTINGS_NEXT_NUMBER,
            SETTINGS_REUSE_NUMBERS,
            SETTINGS_NUMBERING_SAVE,
            SETTINGS_MEMBERS,
            SETTINGS_DELETE_INVENTORY,
            SETTINGS_SWITCH,
            SETTINGS_EXPORT,
            SETTINGS_EXPORT_STATUS,
            SETTINGS_DISPLAY_NAME,
            SETTINGS_DISPLAY_NAME_FIELD,
            SETTINGS_DISPLAY_NAME_SAVE,
            SETTINGS_PASSWORD_CURRENT,
            SETTINGS_PASSWORD_NEW,
            SETTINGS_PASSWORD_SAVE,
            SETTINGS_DELETE_ACCOUNT_PASSWORD,
            SETTINGS_DELETE_ACCOUNT,
            SETTINGS_HAPTICS,
            SETTINGS_KEEP_AWAKE,
            SETTINGS_THEME,
            SETTINGS_BASE_URL,
            SETTINGS_SIGN_OUT,
            SETTINGS_VERSION,
            SETTINGS_FEEDBACK,
            SETTINGS_ERROR,
            SETTINGS_ERROR_CODE,
            MEMBERS_ROOT,
            MEMBERS_BACK,
            MEMBERS_COUNT,
            MEMBERS_INVITES_BLOCK,
            MEMBERS_INVITES_EMPTY,
            MEMBERS_INVITE_CREATE,
            MEMBERS_INVITE_ROLE,
            MEMBERS_INVITE_EXPIRY,
            MEMBERS_INVITE_MAX_USES,
            MEMBERS_INVITE_CONFIRM,
            MEMBERS_NEW_CODE,
            MEMBERS_LEAVE,
            MEMBERS_SOLE_OWNER,
            MEMBERS_NEW_CODE_COPY,
            MEMBERS_NEW_CODE_SHARE,
            MEMBERS_ERROR,
            MEMBERS_ERROR_CODE,
            SCAN_CAMERA_CLOSE,
            SCAN_CAMERA_FORMAT,
            SCAN_TORCH,
            SCAN_CAMERA_PERMISSION,
            SCAN_CAMERA_SETTINGS,
            PHOTO_ROOT,
            PHOTO_PREVIEW,
            PHOTO_SHUTTER,
            PHOTO_PICK,
            PHOTO_CONFIRM,
            PHOTO_RETAKE,
            PHOTO_IMAGE,
            PHOTO_REPLACE,
            PHOTO_DELETE,
            PHOTO_CLOSE,
            PHOTO_PROGRESS,
            PHOTO_ERROR,
            PHOTO_ERROR_CODE,
            HUB_ROOT,
            HUB_BACK,
            HUB_NAME,
            HUB_SUMMARY,
            HUB_EVERYTHING,
            HUB_TRASH,
            HUB_PEOPLE,
            HUB_LOOKUP,
            HUB_INVITES,
            HUB_SETTINGS,
            HUB_SWITCH,
            HUB_ACCOUNT,
            HUB_ERROR,
            HUB_ERROR_CODE,
            TRASH_ROOT,
            TRASH_BACK,
            TRASH_COUNT,
            TRASH_RETENTION,
            TRASH_EMPTY,
            TRASH_ERROR,
            TRASH_ERROR_CODE,
            BROWSE_EMPTY_TRASH,
            HOME_HUB,
            HOME_SCOPE_ALL,
            HOME_SCOPE_LEVEL,
            HOME_SORT,
            HOME_SORT_MENU,
            HOME_LAYOUT,
            HOME_CAP_NOTE,
            HOME_LOAD_MORE,
            HOME_TERMINATOR,
            HOME_EMPTY,
            PHOTO_EMPTY_BOX,
            PHOTO_EMPTY_ITEM,
            HOME_PROGRESS,
            HOME_EMPTY_LOOKUP,
            HOME_ERROR,
            HOME_ERROR_CODE,
            HOME_ERROR_RETRY,
            SCAN_LOOKUP,
            SCAN_LOOKUP_CLOSE,
            SCAN_LOOKUP_SCOPE_HERE,
            SCAN_LOOKUP_SCOPE_ALL,
            SCAN_LOOKUP_SCRIM,
            LABELS_ROOT,
            LABELS_BACK,
            LABELS_PRINT,
            LABELS_START_AT,
            LABELS_ERROR,
            PRINT_SWITCH,
            ITEM_PRINT_NOTE,
            ITEM_PRINT_AGAIN,
            LABELS_SEND_TO,
            LABELS_SEND_SHOW_NAME,
            LABELS_SEND_LARGE,
            LABELS_SEND_SENT,
            LABELS_SEND_PRINTER,
            LABELS_CREATE,
            SETTINGS_PRINTERS_OPEN,
            SETTINGS_PLAN_BLOCK,
            SETTINGS_PLAN_ABOUT,
            SETTINGS_PLAN_ABOUT_NOTE,
            SETTINGS_PLAN_OPEN,
            SETTINGS_ABOUT_PLAN,
            PLAN_ROOT,
            PLAN_BACK,
            PLAN_PROGRESS,
            PLAN_UNAVAILABLE,
            PLAN_ERROR,
            PLAN_ERROR_CODE,
            PLAN_ERROR_RETRY,
            PLAN_ABOUT,
            PLAN_ABOUT_NOTE,
            PLAN_STATUS,
            PLAN_SEATS,
            PLAN_SEATS_NOTE,
            PLAN_ITEMS,
            PLAN_ITEMS_BAR,
            PLAN_ITEMS_WARNING,
            PLAN_AI,
            PLAN_AI_NOTE,
            PLAN_KEY_HINT,
            PLAN_KEY_FIELD,
            PLAN_KEY_SUBMIT,
            PLAN_KEY_REFUSAL,
            PLAN_KEY_REFUSAL_CODE,
            PLAN_INSTANCE,
            PLAN_RESULT,
            PLAN_HELD_LIST,
            PLAN_REMOVE_FAILURE,
            PLAN_END,
            RECEIPT_ROOT,
            RECEIPT_BACK,
            RECEIPT_PRIVACY,
            RECEIPT_PICK,
            RECEIPT_CHOSEN,
            RECEIPT_PASTE,
            RECEIPT_NOTE,
            RECEIPT_READ,
            RECEIPT_WAITING,
            RECEIPT_STOP,
            RECEIPT_FAILED,
            RECEIPT_TRY_AGAIN,
            RECEIPT_BY_HAND,
            RECEIPT_ERROR,
            RECEIPT_ERROR_CODE,
            RECEIPT_NOTHING,
            RECEIPT_ATTACH_ANYWAY,
            RECEIPT_HEADER_ONLY,
            RECEIPT_SHOP,
            RECEIPT_DATE,
            RECEIPT_CURRENCY,
            RECEIPT_TOTAL,
            RECEIPT_TOTALS,
            RECEIPT_MORE,
            RECEIPT_GOES_IN,
            RECEIPT_PLACE_CHANGE,
            RECEIPT_KEEP,
            RECEIPT_LIMIT,
            RECEIPT_NOT_ADDED,
            RECEIPT_LIST,
            RECEIPT_SAVE,
            RECEIPT_DISCARD,
            RECEIPT_DISCARD_YES,
            RECEIPT_KEEP_EDITING,
            RECEIPT_ENTRY_ITEM,
            RECEIPT_ENTRY_HERE,
            RECEIPT_ENTRY_MODE,
            PURCHASE_ROOT,
            PURCHASE_ADD,
            PURCHASE_PRICE,
            PURCHASE_CURRENCY,
            PURCHASE_DATE,
            PURCHASE_SHOP,
            PURCHASE_WARRANTY,
            PURCHASE_WARRANTY_FIELD,
            PURCHASE_EDIT,
            PURCHASE_SAVE,
            PURCHASE_CANCEL,
            PURCHASE_REMOVE,
            PURCHASE_RECEIPT,
            PURCHASE_ATTACH,
            PURCHASE_DELETE_RECEIPT,
            PURCHASE_DELETE_CONFIRM,
            PURCHASE_VIEWER,
            PURCHASE_VIEWER_CLOSE,
            PURCHASE_ERROR,
            SETTINGS_WARRANTY,
            SETTINGS_WARRANTY_SAVE,
            SETTINGS_WARRANTY_FIELD,
            SHARE_PICK,
            SHARE_PICK_CONFIRM,
        )
}
