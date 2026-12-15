package com.taldro.app.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.taldro.app.ai.AskTurn
import com.taldro.app.ai.TurnRole
import com.taldro.app.api.generated.models.AiAccess
import com.taldro.app.api.generated.models.AskItem
import com.taldro.app.api.generated.models.DuplicateMatch
import com.taldro.app.api.generated.models.DuplicateSignal
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.LabelContent
import com.taldro.app.api.generated.models.MemberDto
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.api.generated.models.OpKind
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.api.generated.models.Pick
import com.taldro.app.api.generated.models.Printer
import com.taldro.app.api.generated.models.ProposalState
import com.taldro.app.api.generated.models.Registration
import com.taldro.app.api.generated.models.Role
import com.taldro.app.api.generated.models.TokenDto
import com.taldro.app.api.generated.models.TokenKind
import com.taldro.app.api.generated.models.TrashEntry
import com.taldro.app.auth.AuthCapability
import com.taldro.app.print.AutoPrintState
import com.taldro.app.print.ItemPrintNote
import com.taldro.app.print.PrintLabelSwitch
import com.taldro.app.print.PrintNote
import com.taldro.app.print.SendToPanel
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannerState
import com.taldro.app.ui.components.LocateLine
import com.taldro.app.ui.components.ProposalCard
import com.taldro.app.ui.components.ProposalCardActions
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.nav.LocalOpenPlan
import com.taldro.app.ui.screens.AskActions
import com.taldro.app.ui.screens.AskScreen
import com.taldro.app.ui.screens.BrowsePickBar
import com.taldro.app.ui.screens.BrowseScopeSortRow
import com.taldro.app.ui.screens.DraftForm
import com.taldro.app.ui.screens.DraftFormActions
import com.taldro.app.ui.screens.DuplicateRow
import com.taldro.app.ui.screens.FindActions
import com.taldro.app.ui.screens.FindPanel
import com.taldro.app.ui.screens.HomeEmptyState
import com.taldro.app.ui.screens.HomeList
import com.taldro.app.ui.screens.HubScreen
import com.taldro.app.ui.screens.InventoryPickSheet
import com.taldro.app.ui.screens.ItemAddedLine
import com.taldro.app.ui.screens.ItemFooterRow
import com.taldro.app.ui.screens.ItemOverflowMenu
import com.taldro.app.ui.screens.ItemTrashConfirm
import com.taldro.app.ui.screens.LabelsScreen
import com.taldro.app.ui.screens.LookupPanel
import com.taldro.app.ui.screens.MemberRow
import com.taldro.app.ui.screens.PlanActions
import com.taldro.app.ui.screens.PlanScreen
import com.taldro.app.ui.screens.PropertyRow
import com.taldro.app.ui.screens.PurchaseActions
import com.taldro.app.ui.screens.PurchaseSection
import com.taldro.app.ui.screens.ReceiptActions
import com.taldro.app.ui.screens.ReceiptBody
import com.taldro.app.ui.screens.RemoveControl
import com.taldro.app.ui.screens.ScanStrip
import com.taldro.app.ui.screens.ScopeSortRow
import com.taldro.app.ui.screens.SearchField
import com.taldro.app.ui.screens.SettingsAiBlock
import com.taldro.app.ui.screens.SignInActions
import com.taldro.app.ui.screens.SignInScreen
import com.taldro.app.ui.screens.TagRow
import com.taldro.app.ui.screens.ThreadsScreen
import com.taldro.app.ui.screens.TokensActions
import com.taldro.app.ui.screens.TokensBlock
import com.taldro.app.ui.screens.TrashScreen
import com.taldro.app.ui.screens.WarrantyBlock
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.AddedLine
import com.taldro.app.vm.AskUiState
import com.taldro.app.vm.BrowseScope
import com.taldro.app.vm.BrowseUiState
import com.taldro.app.vm.DraftProperty
import com.taldro.app.vm.DraftStage
import com.taldro.app.vm.DraftUiState
import com.taldro.app.vm.HomeRow
import com.taldro.app.vm.HomeUiState
import com.taldro.app.vm.HubUiState
import com.taldro.app.vm.LabelsUiState
import com.taldro.app.vm.MembersUiState
import com.taldro.app.vm.PickMode
import com.taldro.app.vm.PlanUiState
import com.taldro.app.vm.ProposalCardState
import com.taldro.app.vm.SendState
import com.taldro.app.vm.SettingsUiState
import com.taldro.app.vm.SignInUiState
import com.taldro.app.vm.ThreadRow
import com.taldro.app.vm.ThreadsUiState
import com.taldro.app.vm.TokensUiState
import com.taldro.app.vm.TrashUiState
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Every main screen's surfaces, composed with realistic state and held to [A11yAudit]'s rules: everything
 * actionable has a name, a 48 dp target and -- if it toggles -- a state. One test per screen, so a failure
 * names the screen. The screens that take a view model are audited through the stateless parts they are built
 * from; the emulator pass covers them whole.
 */
@OptIn(ExperimentalTime::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
class AccessibilityAuditTest(
    /** 1 and 2: every surface again at Android's largest font scale, where the clip rule earns its keep. */
    private val fontScale: Float,
) {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun composeResources() = installComposeResourcesContext()

    /**
     * [scroll]: the surface is composed in a vertical scroll, so a form longer than the test window is laid out
     * whole rather than squeezed to zero height at the bottom. Off for whole screens with their own lazy list.
     */
    private fun audit(
        surface: String,
        scroll: Boolean = true,
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                val density = LocalDensity.current
                CompositionLocalProvider(
                    LocalOpenPlan provides {},
                    LocalDensity provides Density(density.density, fontScale),
                ) {
                    Column(
                        if (scroll) {
                            Modifier.fillMaxWidth().verticalScroll(
                                rememberScrollState(),
                            )
                        } else {
                            Modifier.fillMaxSize()
                        },
                    ) {
                        content()
                    }
                }
            }
        }
        compose.waitForIdle()
        if (DISCOVER) {
            A11yAudit.findings(compose).forEach { println("A11Y $surface @$fontScale: $it") }
        } else {
            A11yAudit.assertClean(compose, "$surface at font scale $fontScale")
        }
    }

    @Test
    fun signIn() {
        audit("sign in, private plain http", scroll = false) {
            SignInScreen(state = SignInUiState(baseUrl = "http://192.168.1.50:8081"), notice = null, actions = signIn)
        }
    }

    @Test
    fun signInRegister() {
        audit("sign in, open registration", scroll = false) {
            SignInScreen(
                state = SignInUiState(capability = AuthCapability(email = true, registration = Registration.OPEN)),
                notice = null,
                actions = signIn,
            )
        }
    }

    @Test
    fun home() {
        audit("home") {
            SearchField(state = HomeUiState(query = "drill"), onQuery = {})
            ScanStrip(
                state = ScanState.Idle,
                scanner = ScannerState.Armed,
                status = null,
                onLookup = {},
                onTapToScan = {},
            )
            ScopeSortRow(state = HomeUiState(), onScope = {}, onSort = {}, onLayout = {})
            Box(Modifier.fillMaxWidth().height(500.dp)) {
                HomeList(
                    state = HomeUiState(inventoryName = "Home", hasInventory = true, rows = rows(3)),
                    onOpen = {},
                    onEnter = {},
                    onLoadMore = {},
                    onLookup = {},
                )
            }
        }
    }

    @Test
    fun homeEmpty() {
        audit("home, empty") {
            HomeEmptyState(
                state = HomeUiState(inventoryName = "Home", hasInventory = true, query = "abc123"),
                onLookup = {},
            )
        }
    }

    @Test
    fun hub() {
        audit("hub", scroll = false) {
            HubScreen(
                state =
                    HubUiState(
                        inventoryName = "Home",
                        role = com.taldro.app.auth.Role.OWNER,
                        itemCount = 247,
                        updatedAt = Clock.System.now() - 2.days,
                        trashCount = 12,
                        memberCount = 3,
                        inviteCount = 1,
                        inventoryCount = 3,
                    ),
                onBack = {},
                onEverything = {},
                onTrash = {},
                onPeople = {},
                onInvites = {},
                onSettings = {},
                onSwitch = {},
                onAccount = {},
            )
        }
    }

    @Test
    fun browse() {
        audit("browse") {
            BrowseScopeSortRow(
                state = BrowseUiState(scope = BrowseScope.ThisLevel),
                onScope = {},
                onSort = {},
                onView = {},
            )
            Box(Modifier.fillMaxWidth().height(300.dp)) {
                ThumbBar {
                    BrowsePickBar(
                        state =
                            BrowseUiState(
                                pickMode = PickMode.MoveTarget("itm-1"),
                                movedItem = item(name = "cordless drill"),
                                targetName = "Top level",
                            ),
                        onPickHere = {},
                        onCancel = {},
                    )
                }
            }
        }
    }

    @Test
    fun item() {
        audit("item") {
            // 320 dp: a small phone, where labels wrap at large font scales -- the case a FIXED 48 dp height cut
            // in half on the emulator at 200 %. The footer row, its menu and the trash question (r2, P1-4).
            Box(Modifier.width(320.dp)) {
                ItemFooterRow(busy = false, menuOpen = false, onEdit = {}, onMore = {})
            }
            Box(Modifier.width(320.dp)) {
                ItemOverflowMenu(
                    canTakeOut = true,
                    onMove = {},
                    onAddInside = {},
                    onStowInto = {},
                    onPrintLabel = {},
                    onTakeOut = {},
                    onTrash = {},
                )
            }
            Box(Modifier.width(320.dp)) {
                ItemTrashConfirm(name = "cordless drill", childCount = 2, busy = false, onCancel = {}, onConfirm = {})
            }
            PropertyRow(
                0,
                "brand",
                "Bosch",
                editing = false,
                enabled = true,
                onEdit = {},
                onKeyChange = {},
                onValueChange = {},
            )
            PropertyRow(
                1,
                "colour",
                "blue",
                editing = true,
                enabled = true,
                onEdit = {},
                onKeyChange = {},
                onValueChange = {},
                onRemove = {},
            )
            TagRow(0, "abc123", onRemove = {})
            RemoveControl(onConfirm = {}, enabled = true)
            ItemPrintNote(PrintNote.Failed("Label not printed: out of labels"), onPrintAgain = {})
            ItemAddedLine(AddedLine(n = 2), name = "drill", onUndo = {})
        }
    }

    /** #377: the receipt screen's choose stage and its review, whole, with their own lazy lists. */
    @Test
    fun receiptChoose() {
        audit("receipt, choose", scroll = false) { ReceiptBody(ReceiptSamples.choose(), ReceiptActions()) }
    }

    @Test
    fun receiptReview() {
        audit("receipt, review", scroll = false) {
            ReceiptBody(ReceiptSamples.review(totalsAgree = false).copy(showNotAdded = true), ReceiptActions())
        }
    }

    /** #377: the Purchase section set and empty, the default warranty and the share target's picker. */
    @Test
    fun purchase() {
        audit("purchase") {
            PurchaseSection(ReceiptSamples.PURCHASE, true, true, false, null, 24, true, PurchaseActions())
            PurchaseSection(null, true, true, false, null, 24, true, PurchaseActions())
            WarrantyBlock(months = 24, canSave = true, onPick = {}, onSave = {})
        }
    }

    @Test
    fun sharePick() {
        val at = Instant.parse("2026-10-01T00:00:00Z")
        val choices =
            listOf("Home", "Werkstatt").map {
                com.taldro.app.api.generated.models.InventorySummary(
                    createdAt = at,
                    id = it,
                    itemCount = 0,
                    name = it,
                    role = Role.EDITOR,
                    updatedAt = at,
                )
            }
        audit("share, which inventory", scroll = false) {
            InventoryPickSheet(choices, preselected = "Home", onPick = {}, onCancel = {})
        }
    }

    @Test
    fun draft() {
        audit("new item", scroll = false) {
            DraftForm(
                DraftUiState(
                    parentId = null,
                    stage = DraftStage.Editing,
                    photo = ByteArray(8),
                    name = "Cordless drill",
                    nameDrafted = true,
                    description = "Blue 18 V drill",
                    descriptionDrafted = true,
                    properties = listOf(DraftProperty("brand", "Bosch", drafted = true), DraftProperty("note", "mine")),
                    suggestedTags = listOf("tool"),
                    canDraft = true,
                    myAi = MyAi(access = AiAccess.TASTE, tasteRemaining = 3),
                ),
                DraftFormActions(),
            )
        }
    }

    @Test
    fun draftHintsAndPrint() {
        audit("new item, duplicate hint and print") {
            DuplicateRow(DUP, addCount = 1, failed = true, adding = false, onOpen = {}, onAdd = {}, onDismiss = {})
            PrintLabelSwitch(AutoPrintState(printerName = "Werkstatt", on = true), onToggle = {})
        }
    }

    @Test
    fun lookup() {
        audit("look up", scroll = false) {
            LookupPanel(onSubmit = {}, onCamera = {}, onClose = {}, onDirtyChanged = {}, aiFind = true, onFind = {})
        }
    }

    @Test
    fun findSure() = find(FindSamples.sure())

    @Test
    fun findMaybe() = find(FindSamples.maybe())

    @Test
    fun findNone() = find(FindSamples.none())

    private fun find(state: com.taldro.app.vm.FindUiState) {
        audit("find", scroll = false) {
            FindPanel(
                state = state,
                actions = FindActions(createFromPhoto = {}, tryAnother = {}),
                imageSource = FindSamples.NO_CAMERA,
                codeScanner = null,
                onDirtyChanged = {},
            )
        }
    }

    @Test
    fun ask() {
        val drill = AskItem(id = "i-1", name = "Cordless drill", path = listOf(PathEntry("p-1", "Cellar")))
        audit("ask", scroll = false) {
            AskScreen(
                state =
                    AskUiState(
                        canAsk = true,
                        turns =
                            listOf(
                                AskTurn("t-1", TurnRole.YOU, "where is the drill?", emptyList()),
                                AskTurn("t-2", TurnRole.TALDRO, "It is in the cellar.", listOf(drill)),
                            ),
                    ),
                actions =
                    AskActions(
                        onBack = {},
                        onTyped = {},
                        onSend = {},
                        onNewConversation = {},
                        onThreads = {},
                        onOpenItem = {},
                    ),
            )
        }
    }

    /**
     * The proposal card (#460): check box rows for several ops (`ToggleRow`), "which one?" chips as selectable
     * radio buttons with their state, 48 dp targets, and Undo after a confirm.
     */
    @Test
    fun askProposal() {
        val f = ProposalCardFixtures
        val actions = ProposalCardActions({ _, _, _ -> }, {}, {}, {}, {}, {})
        audit("ask proposal") {
            ProposalCard(
                view =
                    f.view(
                        listOf(
                            f.op(items = emptyList(), choices = listOf(f.drill, f.drill2)),
                            f.op(index = 1, op = OpKind.TRASH, items = listOf(f.router), to = null),
                        ),
                    ),
                card = ProposalCardState(picks = mapOf(0 to Pick(0, f.drill.id))),
                now = f.now,
                actions = actions,
            )
            ProposalCard(
                view = f.view(state = ProposalState.CONFIRMED, change = f.change()),
                card = ProposalCardState(),
                now = f.now,
                actions = actions,
            )
        }
    }

    @Test
    fun threads() {
        audit("ask threads", scroll = false) {
            ThreadsScreen(
                state =
                    ThreadsUiState(
                        loading = false,
                        rows = listOf(ThreadRow("t-1", "Where is the drill?", "Last used 2 days ago")),
                    ),
                onBack = {},
                onOpen = {},
                onDelete = {},
                onDeleteAll = {},
            )
        }
    }

    @Test
    fun settings() {
        audit("settings") {
            SettingsAiBlock(
                SettingsUiState(
                    aiDrafts = true,
                    autoDraft = true,
                    myAi = MyAi(access = AiAccess.TASTE, tasteRemaining = 12),
                ),
                onAutoDraft = {},
                onSpeak = {},
            )
            TokensBlock(
                state = TokensUiState(tokens = listOf(token("t-1", "phone", current = true), token("t-2", "backup"))),
                actions = tokens,
                clipboard = LocalClipboardManager.current,
            )
        }
    }

    @Test
    fun settingsTokenCreate() {
        audit("settings, new token") {
            TokensBlock(
                state = TokensUiState(creating = true),
                actions = tokens,
                clipboard = LocalClipboardManager.current,
            )
        }
    }

    @Test
    fun plan() {
        audit("plan", scroll = false) {
            PlanScreen(
                state = PlanUiState(plan = PlanSamples.teams()),
                actions = PlanActions({}, {}),
                now = PlanSamples.NOW,
            )
        }
    }

    @Test
    fun labels() {
        audit("labels and printing") {
            Box(Modifier.fillMaxWidth().height(900.dp)) {
                LabelsScreen(
                    state = LabelsUiState(),
                    onBack = {},
                    onStartAt = {},
                    onPrint = {},
                    send = SendState(printers = listOf(PRINTER), sent = 3),
                )
            }
        }
    }

    @Test
    fun printSendTo() {
        audit("send to printer") {
            SendToPanel(state = SendState(printers = listOf(PRINTER), sent = 3), onContent = {
            }, onShowName = {}, onLarge = {}, onSend = {})
        }
    }

    @Test
    fun members() {
        audit("members") {
            MemberRow(
                member =
                    MemberDto(
                        displayName = "Nadia",
                        email = "nadia@example.com",
                        joinedAt = Instant.parse("2026-03-04T12:00:00Z"),
                        role = Role.EDITOR,
                        userId = "u-nadia",
                    ),
                state = MembersUiState(isOwner = true, meUserId = "u-owner"),
                onCycleRole = {},
                onRemove = {},
            )
        }
    }

    @Test
    fun trash() {
        audit("trash") {
            Box(Modifier.fillMaxWidth().height(700.dp)) {
                TrashScreen(
                    state =
                        TrashUiState(
                            entries =
                                listOf(
                                    TrashEntry(contains = 4L, item = trashed("itm-1", "e2e box A")),
                                    TrashEntry(contains = 0L, item = trashed("itm-2", "e2e item D")),
                                ),
                            canEdit = true,
                            loaded = true,
                        ),
                    onBack = {},
                    onRestore = {},
                    onPurge = {},
                    onEmpty = {},
                )
            }
        }
    }

    private val signIn =
        SignInActions(
            setBaseUrl = {},
            setPlainHttpAccepted = {},
            setEmail = {},
            setPassword = {},
            setDisplayName = {},
            setInviteCode = {},
            submit = {},
            register = {},
            toggleRegister = {},
            openForgot = {},
            closeForgot = {},
            sendReset = {},
        )

    private val tokens =
        TokensActions(
            revoke = {},
            openCreate = {},
            cancelCreate = {},
            setName = {},
            setExpiry = {},
            setReadOnly = {},
            create = {},
            markCopied = {},
            dismissSecret = {},
        )

    private fun token(
        id: String,
        name: String,
        current: Boolean = false,
    ) = TokenDto(
        createdAt = Clock.System.now() - 30.days,
        current = current,
        id = id,
        name = name,
        expiresAt = null,
        kind = TokenKind.SESSION,
        lastUsedAt = null,
        readOnly = false,
    )

    private fun rows(n: Int): List<HomeRow> =
        (1..n).map { i ->
            HomeRow(item = item(id = "itm-$i", name = "Thing $i"), locate = LocateLine.TopLevel)
        }

    private fun trashed(
        id: String,
        name: String,
    ): ItemDto {
        val removed = Clock.System.now() - 1.days
        return item(id = id, name = name).copy(updatedAt = removed, deletedAt = removed)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "fontScale={0}")
        fun scales(): List<Array<Any>> = listOf(arrayOf(1f), arrayOf(2f))

        /** Prints the findings instead of failing on them; the discovery pass of the audit. */
        private const val DISCOVER = false

        private val PRINTER =
            Printer(
                agentId = "a",
                content = LabelContent.QR_AND_NUMBER,
                fits = true,
                id = "p",
                isDefault = true,
                name = "Werkstatt",
                online = true,
                queue = "QL700",
                showName = true,
                waiting = 0,
            )

        val DUP =
            DuplicateMatch(
                childCount = 0,
                createdAt = Instant.parse("2026-10-01T12:00:00Z"),
                description = "",
                id = "i1",
                inventoryId = "inv",
                name = "Bohrmaschine",
                properties = emptyMap(),
                quantity = 1,
                tags = emptyList(),
                updatedAt = Instant.parse("2026-10-01T12:00:00Z"),
                addOffer = true,
                path = listOf(PathEntry("p1", "Garage")),
                signal = DuplicateSignal.NAME,
            )
    }
}
