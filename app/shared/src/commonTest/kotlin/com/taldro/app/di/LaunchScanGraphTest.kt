package com.taldro.app.di

import com.taldro.app.auth.RestoreResult
import com.taldro.app.auth.SignInLanding
import com.taldro.app.auth.StoredSession
import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.FakeTokenStore
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.scan.Resolution
import com.taldro.app.scan.ScanContext
import com.taldro.app.scan.ScanHost
import com.taldro.app.scan.ScanInput
import com.taldro.app.scan.ScanSource
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannedTag
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

/**
 * The OS launch path end to end over the real graph (spec 7.1): a tag offered before boot waits through the
 * restore that finds no session, through the sign-in, and until a screen that takes scans is on top; then it
 * enters the pipeline exactly once, as the `ScannedTag` reader mode would have produced.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LaunchScanGraphTest {
    private val scan = ScanContext(ScanHost.Scan, null, dirty = false, pickMoveOf = null, pickAttachTag = null)
    private val inert = ScanContext(ScanHost.Inert, null, dirty = false, pickMoveOf = null, pickAttachTag = null)

    @Test
    fun aTagOfferedBeforeSignInWaitsForItAndForAScanScreenThenLandsOnce() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val seeded = g.server.seedInventory(owner)

            // Cold launch: MainActivity offers the tag before boot() has run.
            g.graph.launchScans.offer(ScannedTag("04a1b2c3d4e5f6", ScanSource.NFC, g.clock.now()))
            assertEquals(RestoreResult.NoSession, g.graph.boot())
            advanceUntilIdle()
            assertIs<ScanState.Idle>(g.pipeline.state.value, "held: nobody is signed in")

            g.signedIn(owner, seeded.inventory.id)
            advanceUntilIdle()
            assertIs<ScanState.Idle>(g.pipeline.state.value, "held: the Main graph has not put a screen on top")

            g.clock.advance(5.seconds)
            g.scanContext(scan)
            val resolved = g.pipeline.state.first { it is ScanState.Resolved } as ScanState.Resolved
            assertIs<Resolution.Unknown>(resolved.resolution)
            assertEquals("04a1b2c3d4e5f6", resolved.tag.value)
            assertEquals(ScanSource.NFC, resolved.tag.source)
            assertEquals(g.clock.now(), resolved.tag.at, "stamped when it left the gate, not when it was offered")
            assertNull(g.graph.launchScans.pending.value)

            // Once. Dismissing and moving the context away and back again re-delivers nothing.
            g.pipeline.input(ScanInput.Dismiss)
            g.pipeline.state.first { it is ScanState.Idle }
            g.scanContext(inert)
            g.scanContext(scan)
            advanceUntilIdle()
            assertIs<ScanState.Idle>(g.pipeline.state.value)
            g.close()
        }

    /**
     * The case the launch path exists for: a tag held through SignIn. `Session.signIn(AfterLogin)` publishes
     * `current` before its `GET /inventories`, and Main composes on Scan in that window; the gate must not release
     * the tag into a pipeline with no inventory, where it would resolve to "No inventory is selected" and the pick
     * that follows would `reset()` the sheet away with the tag already consumed. The listing is gated so the
     * window is as wide here as it is over a real network.
     */
    @Test
    fun aTagHeldThroughLoginWaitsForTheInventoryThePickSelects() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            g.server.seedInventory(owner)
            g.graph.launchScans.offer(ScannedTag("04a1b2c3d4e5f6", ScanSource.NFC, g.clock.now()))
            assertEquals(RestoreResult.NoSession, g.graph.boot())

            val listing = g.server.gate("GET", "/inventories", exact = true)
            val login =
                launch {
                    g.session.signIn(
                        g.graph.baseUrl.value.value,
                        owner.token,
                        g.server.userDto(owner),
                        SignInLanding.AfterLogin,
                    )
                }
            listing.arrived.await()
            assertNotNull(g.session.current.value, "the session is published before the listing answers")
            assertNull(g.active.current.value)
            // Main composed on Scan while the listing is still in flight.
            g.scanContext(scan)
            advanceUntilIdle()
            assertIs<ScanState.Idle>(g.pipeline.state.value, "held: signed in, but no inventory is active yet")
            assertNotNull(g.graph.launchScans.pending.value)

            listing.release.complete(Unit)
            login.join()
            val resolved = g.pipeline.state.first { it is ScanState.Resolved } as ScanState.Resolved
            assertIs<Resolution.Unknown>(resolved.resolution)
            assertEquals("04a1b2c3d4e5f6", resolved.tag.value)
            assertNull(g.graph.launchScans.pending.value)
            advanceUntilIdle()
            assertIs<ScanState.Resolved>(g.pipeline.state.value, "the pick's reset ran before the tag was released")
            g.close()
        }

    /**
     * A cold launch with several inventories and nothing remembered: `restore()` publishes the session with
     * nothing active, Scan is the start destination and is on top for the frame before Inventories is pushed over
     * it. The gate holds through that frame and through the pick, and releases only when Scan is back on top.
     */
    @Test
    fun aTagAtAColdLaunchWithNothingActiveWaitsForThePickAndForScan() =
        runTest {
            val server = FakeTaldroServer()
            val owner = server.addUser("owner@example.com")
            val home = server.seedInventory(owner).inventory
            server.addInventory("Office", owner)
            val stored =
                StoredSession("https://staging.api.taldro.com", owner.token, owner.id, activeInventoryId = null)
            val g = TestGraph(server = server, tokenStore = FakeTokenStore(stored), scheduler = testScheduler)
            g.graph.launchScans.offer(ScannedTag("04a1b2c3d4e5f6", ScanSource.NFC, g.clock.now()))

            assertEquals(RestoreResult.Restored(stored, activeSelected = false), g.graph.boot())
            g.scanContext(scan) // the start destination, on top for one frame
            advanceUntilIdle()
            assertIs<ScanState.Idle>(g.pipeline.state.value, "held: nothing is active")
            assertNotNull(g.graph.launchScans.pending.value)

            g.scanContext(inert) // Inventories pushed
            g.session.selectInventory(home.id)
            advanceUntilIdle()
            assertIs<ScanState.Idle>(g.pipeline.state.value, "held: Inventories is still on top")
            assertNotNull(g.graph.launchScans.pending.value)

            g.scanContext(scan) // popped back to Scan
            val resolved = g.pipeline.state.first { it is ScanState.Resolved } as ScanState.Resolved
            assertIs<Resolution.Unknown>(resolved.resolution)
            assertEquals("04a1b2c3d4e5f6", resolved.tag.value)
            assertNull(g.graph.launchScans.pending.value)
            g.close()
        }

    @Test
    fun aTagOverAnInertScreenWaitsForOneThatTakesScans() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val seeded = g.server.seedInventory(owner)
            g.signedIn(owner, seeded.inventory.id)
            g.scanContext(inert)
            advanceUntilIdle()

            g.graph.launchScans.offer(ScannedTag("04a1b2c3d4e5f6", ScanSource.NFC, g.clock.now()))
            advanceUntilIdle()
            assertIs<ScanState.Idle>(g.pipeline.state.value, "held: Settings is on top")

            g.scanContext(scan)
            val resolved = g.pipeline.state.first { it is ScanState.Resolved } as ScanState.Resolved
            assertEquals("04a1b2c3d4e5f6", resolved.tag.value)
            g.close()
        }

    @Test
    fun signedInOnScanTheTagLandsAtOnce() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val seeded = g.server.seedInventory(owner)
            g.signedIn(owner, seeded.inventory.id)
            g.scanContext(scan)
            advanceUntilIdle()

            g.graph.launchScans.offer(ScannedTag("04a1b2c3d4e5f6", ScanSource.NFC, g.clock.now()))
            val resolved = g.pipeline.state.first { it is ScanState.Resolved } as ScanState.Resolved
            assertEquals("04a1b2c3d4e5f6", resolved.tag.value)
            g.close()
        }
}
