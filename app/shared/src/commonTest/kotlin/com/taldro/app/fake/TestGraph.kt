package com.taldro.app.fake

import com.taldro.app.di.AppGraph
import com.taldro.app.platform.AiPreference
import com.taldro.app.platform.HomePreference
import com.taldro.app.platform.ImportResume
import com.taldro.app.platform.LastBaseUrl
import com.taldro.app.platform.PrintPreference
import com.taldro.app.platform.ReceiptFiles
import com.taldro.app.platform.SpeakPreference
import com.taldro.app.platform.ThemePreference
import com.taldro.app.scan.ScanContext
import com.taldro.app.scan.ScanInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestDispatcher

/**
 * The real AppGraph over the fakes, built with plain constructors in the order of spec section 8 — the proof that
 * no constructor cycle exists. Task 5 inserts `scanner` and `haptics`; task 6 the image loader factory.
 *
 * [forceNoIndex] defaults to true (ruling S4). From task 6 the tag index rebuilds on every inventory selection
 * with a real request, which task 6's faithful fake answers with 401 for a bearer it does not know, signing out a
 * test that is about sessions or inventories. The tests about the index opt in with `forceNoIndex = false`. The
 * graph has no index before task 6, so until then the flag changes nothing.
 */
@Suppress("LongParameterList") // The harness mirrors AppGraph's constructor; every call site names its arguments.
class TestGraph(
    val server: FakeTaldroServer = FakeTaldroServer(),
    val clock: FakeClock = server.clock,
    val scanner: FakeTagScanner = FakeTagScanner(clock),
    val haptics: FakeHaptics = FakeHaptics(),
    val tokenStore: FakeTokenStore = FakeTokenStore(),
    val scheduler: TestCoroutineScheduler,
    val forceNoIndex: Boolean = true,
    val launchBaseUrl: String? = null,
    val lastBaseUrl: LastBaseUrl = LastBaseUrl.InMemory(),
    val themePreference: ThemePreference = ThemePreference.InMemory(),
    val homePreference: HomePreference = HomePreference.InMemory(),
    val aiPreference: AiPreference = AiPreference.InMemory(),
    val speakPreference: SpeakPreference = SpeakPreference.InMemory(),
    val printPreference: PrintPreference = PrintPreference.InMemory(),
    val importResume: ImportResume = ImportResume.InMemory(),
    val receiptFiles: ReceiptFiles.InMemory = ReceiptFiles.InMemory(),
) {
    val dispatcher: TestDispatcher = StandardTestDispatcher(scheduler)
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher)
    val graph: AppGraph =
        AppGraph(
            engine = server.engine,
            tokenStore = tokenStore,
            scanner = scanner,
            codeScanner = null,
            haptics = haptics,
            clock = clock,
            scope = scope,
            debug = true,
            forceNoIndex = forceNoIndex,
            launchBaseUrl = launchBaseUrl,
            stateDispatcher = dispatcher,
            lastBaseUrl = lastBaseUrl,
            themePreference = themePreference,
            homePreference = homePreference,
            aiPreference = aiPreference,
            speakPreference = speakPreference,
            printPreference = printPreference,
            importResume = importResume,
            receiptFiles = receiptFiles,
        )

    val session get() = graph.session
    val active get() = graph.activeInventory
    val account get() = graph.account
    val lists get() = graph.listCache
    val inventories get() = graph.inventories
    val cache get() = graph.itemCache
    val index get() = graph.index
    val items get() = graph.items
    val lookup get() = graph.lookup
    val trash get() = graph.trash
    val resolver get() = graph.resolver
    val images get() = graph.images
    val pipeline get() = graph.pipeline
    val tape get() = graph.tape
    val controllers get() = graph.controllers
    val preferences get() = graph.preferences
    val pending get() = graph.pendingPhotos

    /**
     * Sets the host context and tells the pipeline about it, exactly as `ScanContextProvider` does (section 4).
     * `ScanPipelineTest` inlines the same two lines in its own rig, because it builds its own pipeline.
     */
    fun scanContext(ctx: ScanContext) {
        graph.scanContext.value = ctx
        graph.pipeline.input(ScanInput.ContextChanged(ctx))
    }

    /**
     * Sign in as [user], select [inventoryId] and wait for the index rebuild that selection launched: a full
     * listing on a graph built with `forceNoIndex = false`, and nothing at all under the default.
     */
    suspend fun signedIn(
        user: FakeTaldroServer.FakeUser,
        inventoryId: String,
    ): TestGraph {
        session.signIn(graph.baseUrl.value.value, user.token, server.userDto(user))
        session.selectInventory(inventoryId)
        session.indexRebuild?.join()
        return this
    }

    fun close() = scope.cancel()
}
