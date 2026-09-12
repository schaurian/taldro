package com.taldro.app.scan

import app.cash.turbine.test
import com.taldro.app.fake.FakeClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
class InjectedTagScannerTest {
    private val clock = FakeClock()

    @Test
    fun nfcValuesAreLowerCasedAndQrPayloadsVerbatim() =
        runTest {
            val injector = InjectedTagScanner(backgroundScope, clock)
            injector.tags.test {
                injector.inject("04A1B2C3")
                assertEquals(ScannedTag("04a1b2c3", ScanSource.NFC, clock.now()), awaitItem())
                injector.inject("TALDRO/e2e?run=X", ScanSource.QR)
                assertEquals(ScannedTag("TALDRO/e2e?run=X", ScanSource.QR, clock.now()), awaitItem())
                injector.inject("Typed Value", ScanSource.MANUAL)
                assertEquals(ScannedTag("Typed Value", ScanSource.MANUAL, clock.now()), awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun delayPostponesTheEmissionAndStampsTheEmissionTime() =
        runTest {
            // Two contracts this pins down, both of them the implementation's (step 5): `inject` reads `clock.now()`
            // *after* the delay elapses, so a delayed injection carries the instant the pipeline sees it; and
            // `advanceTimeBy(149)` leaves a task scheduled at exactly 150 unrun, which is why the last tick is 1 ms.
            val injector = InjectedTagScanner(backgroundScope, clock)
            val received = mutableListOf<ScannedTag>()
            backgroundScope.launch { injector.tags.collect { received += it } }
            runCurrent()
            injector.inject("e2e-item-a", delay = 150.milliseconds)
            advanceTimeBy(149)
            runCurrent()
            assertTrue(received.isEmpty(), "nothing before the delay elapsed")
            clock.advance(150.milliseconds)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(listOf(ScannedTag("e2e-item-a", ScanSource.NFC, clock.now())), received)
        }

    @Test
    fun armAndDisarmOnlyMoveTheState() =
        runTest {
            val injector = InjectedTagScanner(backgroundScope, clock)
            assertEquals(ScannerState.Disarmed, injector.state.value)
            injector.arm()
            assertEquals(ScannerState.Armed, injector.state.value)
            injector.disarm()
            assertEquals(ScannerState.Disarmed, injector.state.value)
        }

    @Test
    fun injectsWhetherOrNotArmed() =
        runTest {
            // The debug hook must work from an instrumented test before any screen has armed it (spec 9.2); what a scan
            // does is decided by ScanContext routing in the pipeline (task 7), which drops scans on inert screens.
            val injector = InjectedTagScanner(backgroundScope, clock)
            injector.tags.test {
                injector.inject("e2e-box-a")
                assertEquals("e2e-box-a", awaitItem().value)
                cancelAndIgnoreRemainingEvents()
            }
        }
}
