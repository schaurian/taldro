package com.taldro.app.fake

import com.taldro.app.di.AppGraph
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
        )

    val session get() = graph.session
    val active get() = graph.activeInventory
    val account get() = graph.account
    val lists get() = graph.listCache
    val inventories get() = graph.inventories

    fun close() = scope.cancel()
}
