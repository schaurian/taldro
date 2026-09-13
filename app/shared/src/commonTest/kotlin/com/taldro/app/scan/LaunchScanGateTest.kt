package com.taldro.app.scan

import com.taldro.app.fake.FakeClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

/** The launch-scan gate of spec 7.1: hold until ready, deliver once, newest wins, stamped as it leaves. */
@OptIn(ExperimentalCoroutinesApi::class)
class LaunchScanGateTest {
    private class Rig(
        testScope: TestScope,
    ) {
        val clock = FakeClock()
        val ready = MutableStateFlow(false)
        val delivered = mutableListOf<ScannedTag>()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScope.testScheduler))
        val gate = LaunchScanGate(ready, clock, delivered::add, scope)

        fun tag(value: String) = ScannedTag(value, ScanSource.NFC, clock.now())

        fun close() = scope.cancel()
    }

    @Test
    fun heldUntilReadyThenDeliveredOnce() =
        runTest {
            val r = Rig(this)
            val offered = r.tag("04a1b2c3")
            r.gate.offer(offered)
            advanceUntilIdle()
            assertEquals(emptyList(), r.delivered, "nothing leaves before the pipeline can act")
            assertEquals(offered, r.gate.pending.value)

            r.clock.advance(3.seconds)
            r.ready.value = true
            advanceUntilIdle()
            assertEquals(listOf(offered.copy(at = r.clock.now())), r.delivered, "stamped as it leaves, not as it came")
            assertNull(r.gate.pending.value)

            // Readiness coming and going again re-delivers nothing: the tag left the gate.
            r.ready.value = false
            r.ready.value = true
            advanceUntilIdle()
            assertEquals(1, r.delivered.size)
            r.close()
        }

    @Test
    fun deliveredAtOnceWhenAlreadyReady() =
        runTest {
            val r = Rig(this)
            r.ready.value = true
            advanceUntilIdle()
            r.gate.offer(r.tag("04a1b2c3"))
            advanceUntilIdle()
            assertEquals(listOf("04a1b2c3"), r.delivered.map { it.value })
            assertNull(r.gate.pending.value)
            r.close()
        }

    @Test
    fun aSecondTagBeforeReadyReplacesTheFirst() =
        runTest {
            val r = Rig(this)
            r.gate.offer(r.tag("04a1b2c3"))
            r.gate.offer(r.tag("04d4e5f6"))
            advanceUntilIdle()
            r.ready.value = true
            advanceUntilIdle()
            assertEquals(listOf("04d4e5f6"), r.delivered.map { it.value }, "the first is stale; only the newest lands")
            r.close()
        }

    @Test
    fun twoTagsWhileReadyAreTwoDeliveries() =
        runTest {
            val r = Rig(this)
            r.ready.value = true
            r.gate.offer(r.tag("04a1b2c3"))
            advanceUntilIdle()
            r.gate.offer(r.tag("04d4e5f6"))
            advanceUntilIdle()
            assertEquals(listOf("04a1b2c3", "04d4e5f6"), r.delivered.map { it.value })
            r.close()
        }
}
