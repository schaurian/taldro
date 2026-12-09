package com.taldro.app.di

import androidx.navigation.NavHostController
import coil3.ImageLoader
import com.taldro.app.ai.AiConsent
import com.taldro.app.ai.AiRepository
import com.taldro.app.ai.FindHandoff
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.ImageCachePart
import com.taldro.app.auth.RestoreResult
import com.taldro.app.auth.Session
import com.taldro.app.auth.SessionCommand
import com.taldro.app.auth.SessionParts
import com.taldro.app.auth.SignOutReason
import com.taldro.app.auth.TokenStore
import com.taldro.app.auth.Verification
import com.taldro.app.cache.ItemCache
import com.taldro.app.cache.ListCache
import com.taldro.app.cache.ListKeys
import com.taldro.app.index.TagIndex
import com.taldro.app.job.ControllerFactory
import com.taldro.app.net.BaseUrl
import com.taldro.app.net.ServerCapabilities
import com.taldro.app.net.TaldroClient
import com.taldro.app.plan.PlanRepository
import com.taldro.app.platform.AiPreference
import com.taldro.app.platform.AppClock
import com.taldro.app.platform.Haptics
import com.taldro.app.platform.HomePreference
import com.taldro.app.platform.ImportResume
import com.taldro.app.platform.LastBaseUrl
import com.taldro.app.platform.PrintPreference
import com.taldro.app.platform.ReceiptCache
import com.taldro.app.platform.ReceiptFiles
import com.taldro.app.platform.ScannerPreferences
import com.taldro.app.platform.SpeakPreference
import com.taldro.app.platform.ThemePreference
import com.taldro.app.platform.appVersion
import com.taldro.app.platform.compressForUpload
import com.taldro.app.platform.deviceModel
import com.taldro.app.platform.exportArchives
import com.taldro.app.print.AutoPrint
import com.taldro.app.print.PrinterRepository
import com.taldro.app.repo.AccountRepository
import com.taldro.app.repo.ExportRepository
import com.taldro.app.repo.FindRepository
import com.taldro.app.repo.ImportRepository
import com.taldro.app.repo.InventoryRepository
import com.taldro.app.repo.ItemRepository
import com.taldro.app.repo.LookupRepository
import com.taldro.app.repo.PendingPhotosStore
import com.taldro.app.repo.ReceiptRepository
import com.taldro.app.repo.TrashRepository
import com.taldro.app.scan.CodeScanner
import com.taldro.app.scan.LaunchInviteGate
import com.taldro.app.scan.LaunchScanGate
import com.taldro.app.scan.ScanContext
import com.taldro.app.scan.ScanHost
import com.taldro.app.scan.ScanMachine
import com.taldro.app.scan.ScanPipeline
import com.taldro.app.scan.ScanResolver
import com.taldro.app.scan.TagScanner
import com.taldro.app.tape.Tape
import com.taldro.app.tape.TapeUndo
import com.taldro.app.ui.nav.BrowseRoute
import com.taldro.app.ui.nav.Navigator
import com.taldro.app.vm.AskViewModel
import com.taldro.app.vm.BrowseViewModel
import com.taldro.app.vm.DraftViewModel
import com.taldro.app.vm.FindViewModel
import com.taldro.app.vm.HomeViewModel
import com.taldro.app.vm.HubViewModel
import com.taldro.app.vm.InventoriesViewModel
import com.taldro.app.vm.ItemViewModel
import com.taldro.app.vm.LabelsViewModel
import com.taldro.app.vm.MembersViewModel
import com.taldro.app.vm.PlanViewModel
import com.taldro.app.vm.PrintersViewModel
import com.taldro.app.vm.ReceiptInbox
import com.taldro.app.vm.ReceiptViewModel
import com.taldro.app.vm.ScanViewModel
import com.taldro.app.vm.SettingsViewModel
import com.taldro.app.vm.SignInViewModel
import com.taldro.app.vm.ThreadsViewModel
import com.taldro.app.vm.TokensViewModel
import com.taldro.app.vm.TrashViewModel
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Everything by constructor, in the order of the plan's "Shared interfaces > di" section, with no lateinit, no lazy
 * proxy and no cycle: the command channel and ActiveInventory first, Session last, and `onUnauthorized` assigned
 * after construction. Tasks 4-7 insert their parameters and properties at the positions that section fixes.
 */
@Suppress("LongParameterList") // The graph is a constructor-wiring class by design (Global Constraints, "Graph shape").
class AppGraph(
    engine: HttpClientEngine,
    private val tokenStore: TokenStore,
    val scanner: TagScanner,
    val codeScanner: CodeScanner?,
    val haptics: Haptics,
    val clock: AppClock,
    val scope: CoroutineScope,
    val debug: Boolean,
    val forceNoIndex: Boolean,
    /** Android supplies `imageLoader(context, client, baseUrl, cacheDir)`; commonTest supplies nothing. */
    imageLoaderFactory: ((TaldroClient, StateFlow<String>) -> ImageLoader)? = null,
    private val launchBaseUrl: String? = null,
    /** The one writer (Global Constraints): every ScanMachine reduction and every cache mutation runs here. */
    val stateDispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
    /** The last accepted origin, outside the session record every sign-out wipes (spec 4.1, 7.4). */
    private val lastBaseUrl: LastBaseUrl = LastBaseUrl.InMemory(),
    /** Where an unfinished photo upload is remembered between runs (import plan of 2026-09-21, question 5). */
    importResume: ImportResume = ImportResume.InMemory(),
    /** System / Light / Dark, remembered across restarts; `TaldroApp` resolves it (spec 4.8). */
    themePreference: ThemePreference = ThemePreference.InMemory(),
    homePreference: HomePreference = HomePreference.InMemory(),
    /** The tri-state AI switch (see [AiPreference]); the app shell passes the platform store. */
    aiPreference: AiPreference = AiPreference.InMemory(),
    speakPreference: SpeakPreference = SpeakPreference.InMemory(),
    /** The Print label switch's last position on this device (#420); the app shell passes the platform store. */
    printPreference: PrintPreference = PrintPreference.InMemory(),
    /** Where a receipt review waits for its save (#377); the app shell passes the platform directory. */
    receiptFiles: ReceiptFiles = ReceiptFiles.InMemory(),
) {
    /** Built first: the send side goes to ScanPipeline (task 7), the receive side into Session. */
    val sessionCommands: Channel<SessionCommand> = Channel(Channel.UNLIMITED)

    val activeInventory: ActiveInventory = ActiveInventory()

    val baseUrl: BaseUrl = BaseUrl(onSet = lastBaseUrl::write)

    /** `token` is a hook read at request time, after init, so Session may be built below it. */
    val client: TaldroClient =
        TaldroClient(
            baseUrl = baseUrl.value,
            token = { session.current.value?.token },
            engine = engine,
            debug = debug,
        )

    /**
     * What this server offers. Built here so one instance is shared by sign-in, the verification banner and
     * Settings; it asks nothing until somebody calls `refresh()` (see its KDoc for why that matters).
     */
    val capabilities: ServerCapabilities = ServerCapabilities(client, baseUrl.value)

    /**
     * The permission to send content to the AI provider (App Store 5.1.2(i)): asked by every AI repository below
     * before it sends anything, answered by the dialog `TaldroApp` composes, cleared on sign-out.
     */
    val aiConsent: AiConsent = AiConsent(client)

    /** `POST …/ai/draft` and `GET /me/ai`; shared by Settings and the draft screen. */
    val aiRepo: AiRepository =
        AiRepository(client, activeInventory, aiConsent) { ids ->
            // A lambda, read at call time: the caches below are built after this line.
            ids.forEach { itemCache.invalidate(it) }
            listCache.invalidate(ListKeys.CHILDREN)
            index.refresh()
        }

    /** `POST …/ai/find` (#342). Its own repository: one call, no retry, no cache -- see `FindRepository`. */
    val findRepo: FindRepository = FindRepository(client, activeInventory, aiConsent)

    /**
     * The one in-memory slot **Create it from this photo** hands a draft and a photograph through (#342).
     *
     * On the graph and not a global: it lives exactly as long as a signed-in session does, two tests in one
     * process cannot see each other's hand-off, and nothing survives a process death -- which is the truth,
     * because the photograph does not either.
     */
    val findHandoff: FindHandoff = FindHandoff()

    /** Receipt intake's routes (#377): the AI read, the stored document. */
    val receiptRepo: ReceiptRepository = ReceiptRepository(client, aiConsent)

    /** The review between a read and its save (#377); emptied on sign-out through [SessionParts]. */
    val receiptCache: ReceiptCache = ReceiptCache(receiptFiles, clock)

    /**
     * A receipt shared to taldro from another app (#377), held until a signed-in Main graph can route it. Like
     * [findHandoff] it lives exactly as long as the graph and never reaches disk or a route argument.
     */
    val receiptInbox: ReceiptInbox = ReceiptInbox()

    /** `GET/POST/DELETE /me/plan[/redeem]` (#186): shared by Settings' Plan group and the plan screen. */
    val plans: PlanRepository = PlanRepository(client)

    val itemCache: ItemCache = ItemCache(stateDispatcher)

    /** Scanner and appearance preferences (task 13); built over the haptics seam and the theme store. */
    val preferences: ScannerPreferences =
        ScannerPreferences(haptics, themePreference, homePreference, aiPreference, speakPreference)

    val listCache: ListCache = ListCache(stateDispatcher, clock = clock)

    val index: TagIndex =
        TagIndex(
            api = client,
            active = activeInventory,
            dispatcher = stateDispatcher,
            debug = debug,
            forceNoIndex = forceNoIndex,
            clock = clock,
        )

    val account: AccountRepository = AccountRepository(client)

    val inventories: InventoryRepository = InventoryRepository(client, listCache, activeInventory)

    /** The export (export design, "Clients"): one streamed GET, no cache and nothing to invalidate. */
    val exports: ExportRepository = ExportRepository(client, activeInventory)

    /** No inventory and no cache: an import always makes a NEW one (`ImportRepository`). */
    val imports: ImportRepository = ImportRepository(client)

    /** The one record of an unfinished photo upload (import plan of 2026-09-21, decided question 5). */
    val pendingPhotos: PendingPhotosStore = PendingPhotosStore(importResume)

    val items: ItemRepository = ItemRepository(client, itemCache, index, listCache, activeInventory)

    /** The printing calls the app makes (#420): the printer list, a print, a job. */
    val printerRepo: PrinterRepository = PrinterRepository(client, activeInventory)

    /** The Print label switch and its notes (#420), shared by the three create forms and the item screen. */
    val autoPrint: AutoPrint = AutoPrint(printerRepo, printPreference, clock, scope)

    val lookup: LookupRepository = LookupRepository(client, itemCache, index, activeInventory)

    val trash: TrashRepository = TrashRepository(client, itemCache, index, listCache, activeInventory)

    val resolver: ScanResolver = ScanResolver(index, client, activeInventory, itemCache, lookup, items)

    val tape: Tape = Tape(dispatcher = stateDispatcher, clock = clock, activeInventory = activeInventory)

    val undo: TapeUndo = TapeUndo(items)

    val controllers: ControllerFactory = ControllerFactory(items, index, activeInventory)

    val machine: ScanMachine = ScanMachine(clock)

    /** `ScanContextProvider` writes the host from the back stack; a screen with unsaved input writes `dirty` (4). */
    val scanContext: MutableStateFlow<ScanContext> = MutableStateFlow(ScanContext.INITIAL)

    val pipeline: ScanPipeline =
        ScanPipeline(
            machine = machine,
            resolver = resolver,
            tape = tape,
            haptics = haptics,
            controllers = controllers,
            scanContext = scanContext,
            sessionCommands = sessionCommands,
            scope = scope,
            dispatcher = stateDispatcher,
            index = index,
            items = items,
            undo = undo,
            scanner = scanner,
            active = activeInventory,
        )

    val scanViewModel: ScanViewModel =
        ScanViewModel(pipeline, scanner, codeScanner, tape, index, activeInventory, items, clock, scope, scanContext)

    val images: ImageLoader? = imageLoaderFactory?.invoke(client, baseUrl.value)

    val session: Session =
        Session(
            store = tokenStore,
            client = client,
            activeInventory = activeInventory,
            parts =
                SessionParts(
                    pipeline = pipeline,
                    tape = tape,
                    itemCache = itemCache,
                    listCache = listCache,
                    index = index,
                    images =
                        images?.let { loader ->
                            object : ImageCachePart {
                                override fun clearAll() {
                                    loader.memoryCache?.clear()
                                    loader.diskCache?.clear()
                                }
                            }
                        },
                    scanner = scanner,
                    receiptCache = receiptCache,
                    aiConsent = aiConsent,
                ),
            commands = sessionCommands,
            scope = scope,
        )

    /**
     * The unverified-address banner and its **Resend**, shared by Home and Settings. Built after [session]
     * because it reads `session.user`; it sends nothing until something taps Resend.
     */
    val verification: Verification = Verification(session, account, capabilities, scope)

    /**
     * The launch Intent's scan (7.1, "The OS launch path"), held until the pipeline can act on it: signed in, with
     * an inventory active and a screen that takes scans on top. `session.current` is set before the Main graph
     * composes and `scanContext` leaves `INITIAL` only once it has, so those two also mean [boot] has finished.
     *
     * The active inventory is the third condition because `current` alone is not enough: a login publishes it
     * before `GET /inventories` and the pick that follows (`Session.signIn`, `AfterLogin`), and a restore with
     * nothing remembered publishes it with Inventories yet to open. A tag released then would resolve against no
     * inventory — `ScanResolver` answers `Failed("No inventory is selected")` at once — and the selection that
     * lands a moment later calls `pipeline.reset()`, wiping that sheet with the tag already gone from the gate.
     * `applySelection` runs that reset *before* it sets the active inventory, so a tag released by the selection
     * enters a pipeline the reset has already passed. Delivered through `pipeline.submit` like every other source,
     * so the pipeline cannot tell it from a reader-mode read.
     */
    val launchScans: LaunchScanGate =
        LaunchScanGate(
            ready =
                combine(session.current, activeInventory.current, scanContext) { s, a, c ->
                    s != null && a != null && c.host != ScanHost.Inert
                },
            clock = clock,
            deliver = pipeline::submit,
            scope = scope,
        )

    /**
     * An invite link's code (`https://<UI origin>/invite/<code>`), held until Register (signed out) or Join on
     * Inventories (signed in) takes it. The signed-in graph brings Inventories on top while one waits.
     */
    val launchInvites: LaunchInviteGate = LaunchInviteGate()

    val navigatorFactory: (NavHostController) -> Navigator = { nav -> Navigator(nav) }

    fun inventoriesViewModel(): InventoriesViewModel =
        InventoriesViewModel(
            session,
            inventories,
            activeInventory,
            imports,
            pendingPhotos,
            exportArchives(),
            invites = launchInvites,
        )

    /**
     * Home, the body of `ScanRoute` (redesign 3.1). One per `ScanRoute` entry — which is the never-popped base,
     * so in practice one for the life of the Main graph, and its loaded pages and its scroll survive every push
     * over it. It reads `preferences` for the persisted scope, sort and rows/cards choice.
     */
    fun homeViewModel(): HomeViewModel =
        HomeViewModel(
            items = items,
            index = index,
            active = activeInventory,
            preferences = preferences,
            capabilities = capabilities,
            autoPrint = autoPrint,
        )

    /** One per `BrowseRoute` entry; the route is the picker's whole input (4.7). */
    fun browseViewModel(route: BrowseRoute): BrowseViewModel =
        BrowseViewModel(
            route = route,
            items = items,
            cache = itemCache,
            index = index,
            lists = listCache,
            active = activeInventory,
            pipeline = pipeline,
            controllers = controllers,
            tape = tape,
            autoPrint = autoPrint,
        )

    /** One per `ItemRoute` entry; `viewModel(key = id)` in the NavHost gives each entry its own instance. */
    fun itemViewModel(itemId: String): ItemViewModel =
        ItemViewModel(
            itemId = itemId,
            items = items,
            trashRepo = trash,
            cache = itemCache,
            lists = listCache,
            active = activeInventory,
            pipeline = pipeline,
            tape = tape,
            haptics = haptics,
            scanContext = scanContext,
            autoPrint = autoPrint,
            clock = clock,
            receipts = receiptRepo,
            compress = { bytes, edge, quality -> compressForUpload(bytes, edge, quality) },
        )

    /** One per `LabelsRoute` entry; the ids are the whole input (spec "Printing"). */
    fun labelsViewModel(ids: List<String>): LabelsViewModel =
        LabelsViewModel(ids = ids, items = items, printers = printerRepo)

    /** Settings › *Devices and tokens*, in its own view model (see [TokensViewModel]'s own KDoc). */
    fun tokensViewModel(): TokensViewModel = TokensViewModel(account = account, session = session)

    /** Settings' Plan group and the plan screen, one each: both read the plan as they are shown. */
    fun planViewModel(): PlanViewModel = PlanViewModel(plans = plans, clock = clock)

    /** Settings (4.8). The version is read here, so the view model itself stays buildable in `commonTest`. */
    fun settingsViewModel(): SettingsViewModel =
        SettingsViewModel(
            session = session,
            account = account,
            inventories = inventories,
            exports = exports,
            active = activeInventory,
            preferences = preferences,
            ai = aiRepo,
            verification = verification,
            capabilities = capabilities,
            baseUrl = baseUrl,
            version = appVersion(),
            clock = clock,
        )

    /**
     * One per `DraftRoute` entry. [compress] is the last parameter and defaulted so `commonTest` can pass an
     * identity function and assert on the bytes it handed in.
     */
    fun draftViewModel(
        parentId: String?,
        fromFind: Boolean = false,
        manual: Boolean = false,
        name: String = "",
        compress: suspend (ByteArray, Int, Int) -> ByteArray = { bytes, edge, quality ->
            compressForUpload(bytes, edge, quality)
        },
    ): DraftViewModel =
        DraftViewModel(
            parentId = parentId,
            items = items,
            ai = aiRepo,
            capabilities = capabilities,
            preferences = preferences,
            active = activeInventory,
            haptics = haptics,
            findHandoff = findHandoff,
            fromFind = fromFind,
            manual = manual,
            initialName = name,
            compress = compress,
            autoPrint = autoPrint,
        )

    /**
     * One per `ScanRoute` entry (#342). [compress] is last and defaulted for the reason [draftViewModel]'s is:
     * `commonTest` passes an identity function and asserts on the bytes it handed in.
     */
    fun findViewModel(
        compress: suspend (ByteArray, Int, Int) -> ByteArray = { bytes, edge, quality ->
            compressForUpload(bytes, edge, quality)
        },
    ): FindViewModel =
        FindViewModel(
            find = findRepo,
            ai = aiRepo,
            capabilities = capabilities,
            active = activeInventory,
            handoff = findHandoff,
            haptics = haptics,
            compress = compress,
        )

    /**
     * One per `ReceiptRoute` entry (#377). [shared] is the share target's source, taken from [receiptInbox] by
     * the caller once; [compress] is last and defaulted for the reason [draftViewModel]'s is.
     */
    fun receiptViewModel(
        itemId: String?,
        parentId: String?,
        shared: com.taldro.app.api.generated.models.ReceiptSource?,
        compress: suspend (ByteArray, Int, Int) -> ByteArray = { bytes, edge, quality ->
            compressForUpload(bytes, edge, quality)
        },
    ): ReceiptViewModel =
        ReceiptViewModel(
            itemId = itemId,
            parentId = parentId,
            shared = shared,
            receipts = receiptRepo,
            items = items,
            capabilities = capabilities,
            active = activeInventory,
            cache = receiptCache,
            compress = compress,
        )

    /** [threadId] is `AskRoute`'s argument: a conversation to open, or null for a fresh one. */
    fun askViewModel(threadId: String?): AskViewModel = AskViewModel(threadId, aiRepo, capabilities, preferences, clock)

    /** The conversations list (spec "Ask taldro"): per user AND per inventory. */
    fun threadsViewModel(): ThreadsViewModel = ThreadsViewModel(aiRepo, clock)

    /** Members (4.9). */
    fun membersViewModel(): MembersViewModel =
        MembersViewModel(
            session = session,
            inventories = inventories,
            active = activeInventory,
        )

    /** The inventory hub (redesign spec 3.5). Read-only: three listings for three counts. */
    fun hubViewModel(): HubViewModel =
        HubViewModel(
            session = session,
            inventories = inventories,
            trash = trash,
            active = activeInventory,
        )

    /** Trash (redesign spec 3.6), lifted out of `BrowseViewModel`'s tab into its own destination. */
    fun trashViewModel(): TrashViewModel =
        TrashViewModel(
            items = items,
            trash = trash,
            active = activeInventory,
        )

    /** Printers (#420), the web's `PrintersPage`; one per entry, polled by the screen while it is in front. */
    fun printersViewModel(): PrintersViewModel = PrintersViewModel(repo = printerRepo, active = activeInventory)

    fun signInViewModel(): SignInViewModel =
        SignInViewModel(
            account = account,
            session = session,
            baseUrl = baseUrl,
            tokenName = "${deviceModel()} (taldro)",
            capabilities = capabilities,
            invites = launchInvites,
        )

    private val bootMutex = Mutex()

    /** What [boot] returned; task 4 opens Inventories when it is `Restored(activeSelected = false)`. */
    var bootResult: RestoreResult? = null
        private set

    /**
     * Runs once per process (spec 9.3): the `base_url` launch extra wins over the stored origin and wipes the stored
     * session when the two differ, then [Session.restore] decides which graph opens. Both sides are compared as
     * normalised origins, so a trailing slash or a capital in the extra is the same server.
     */
    suspend fun boot(): RestoreResult =
        bootMutex.withLock {
            bootResult ?: run {
                val stored = tokenStore.read()
                val launch = launchOrigin()
                when {
                    launch != null -> {
                        baseUrl.set(launch)
                        val storedOrigin = stored?.let { BaseUrl.normalize(it.baseUrl).getOrNull() }
                        if (stored != null && storedOrigin != launch) tokenStore.clear()
                    }
                    stored != null -> baseUrl.set(stored.baseUrl)
                    // Spec 4.1's third arm: the last origin the user accepted, which outlives a sign-out.
                    else -> lastBaseUrl.read()?.let { baseUrl.set(it) }
                }
                session.restore().also { bootResult = it }
            }
        }

    /**
     * The `base_url` extra as a normalised origin, or null when there is none. An unusable one (a path, no scheme) is
     * logged and ignored, so boot runs as if it were absent: nothing is wiped and the stored origin applies. Wiping
     * would sign the user out over a typo, and keeping the default would point a debug build at production.
     */
    private fun launchOrigin(): String? {
        val extra = launchBaseUrl?.takeIf { it.isNotBlank() } ?: return null
        return BaseUrl.normalize(extra).getOrElse { reason ->
            println("taldro: ignoring the base_url launch extra \"$extra\": ${reason.message}")
            null
        }
    }

    init {
        client.onUnauthorized = { scope.launch { session.signOut(SignOutReason.Expired) } }
        // #377: a receipt review left over a day ago is deleted at start, whoever opens the screen next.
        scope.launch { receiptCache.expire() }
    }
}
