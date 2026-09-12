package com.taldro.app.scan

import app.cash.turbine.test
import com.taldro.app.fake.FakeClock
import com.taldro.app.fake.FakeTagScanner
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class CompositeTagScannerTest {
    private val clock = FakeClock()

    @Test
    fun armedWhenOnlyTheInjectorIsArmed() =
        runTest {
            // The emulator: no NFC radio (spec 9.2), the injector present.
            val nfc = FakeTagScanner(clock, initial = ScannerState.Unavailable)
            val injector = InjectedTagScanner(backgroundScope, clock)
            val composite = CompositeTagScanner(listOf(nfc, injector), backgroundScope)
            runCurrent()
            assertEquals(ScannerState.Disarmed, composite.state.value)

            composite.arm()
            runCurrent()
            assertEquals(ScannerState.Armed, composite.state.value)
            assertEquals(ScannerState.Unavailable, nfc.state.value)
            assertEquals(1, nfc.armCalls)

            composite.disarm()
            runCurrent()
            assertEquals(ScannerState.Disarmed, composite.state.value)
            assertEquals(1, nfc.disarmCalls)
        }

    @Test
    fun stateMergesByPriority() {
        val cases =
            listOf(
                emptyList<ScannerState>() to ScannerState.Unavailable,
                listOf(ScannerState.Unavailable, ScannerState.Unavailable) to ScannerState.Unavailable,
                listOf(ScannerState.Unavailable, ScannerState.Disarmed) to ScannerState.Disarmed,
                listOf(ScannerState.Disabled, ScannerState.Disarmed) to ScannerState.Disabled,
                listOf(ScannerState.Disabled, ScannerState.Armed) to ScannerState.Armed,
                listOf(ScannerState.RequiresGesture, ScannerState.Disarmed) to ScannerState.RequiresGesture,
                listOf(ScannerState.Reading, ScannerState.RequiresGesture) to ScannerState.Reading,
                listOf(ScannerState.Armed, ScannerState.Reading) to ScannerState.Armed,
            )
        cases.forEach { (states, expected) ->
            assertEquals(expected, CompositeTagScanner.mergeStates(states), "merge of $states")
        }
    }

    @Test
    fun stateFollowsEveryDelegate() =
        runTest {
            val a = FakeTagScanner(clock, initial = ScannerState.Disarmed)
            val b = FakeTagScanner(clock, initial = ScannerState.Disarmed)
            val composite = CompositeTagScanner(listOf(a, b), backgroundScope)
            runCurrent()
            assertEquals(ScannerState.Disarmed, composite.state.value)
            a.state.value = ScannerState.Disabled
            runCurrent()
            assertEquals(ScannerState.Disabled, composite.state.value)
            b.state.value = ScannerState.Armed
            runCurrent()
            assertEquals(ScannerState.Armed, composite.state.value)
            b.state.value = ScannerState.Disarmed
            runCurrent()
            assertEquals(ScannerState.Disabled, composite.state.value)
            a.state.value = ScannerState.Unavailable
            runCurrent()
            assertEquals(ScannerState.Disarmed, composite.state.value)
        }

    @Test
    fun tagsFromEveryDelegateAreMerged() =
        runTest {
            val nfc = FakeTagScanner(clock)
            val injector = InjectedTagScanner(backgroundScope, clock)
            val composite = CompositeTagScanner(listOf(nfc, injector), backgroundScope)
            composite.tags.test {
                runCurrent()
                nfc.emit("04a1b2")
                assertEquals(ScannedTag("04a1b2", ScanSource.NFC, clock.now()), awaitItem())
                injector.inject("TALDRO/e2e?run=1", ScanSource.QR)
                assertEquals(ScannedTag("TALDRO/e2e?run=1", ScanSource.QR, clock.now()), awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun armAndDisarmReachEveryDelegateInOrder() =
        runTest {
            val a = FakeTagScanner(clock, initial = ScannerState.Disarmed)
            val b = FakeTagScanner(clock, initial = ScannerState.Disarmed)
            val composite = CompositeTagScanner(listOf(a, b), backgroundScope)
            composite.arm()
            assertEquals(1 to 1, a.armCalls to b.armCalls)
            assertEquals(ScannerState.Armed to ScannerState.Armed, a.state.value to b.state.value)
            composite.disarm()
            assertEquals(1 to 1, a.disarmCalls to b.disarmCalls)
            assertEquals(ScannerState.Disarmed to ScannerState.Disarmed, a.state.value to b.state.value)
        }
}
