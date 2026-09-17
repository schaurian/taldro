package com.taldro.app.ui

import com.taldro.app.fake.FakeClock
import com.taldro.app.fake.FakeTagScanner
import com.taldro.app.scan.CompositeTagScanner
import com.taldro.app.scan.ScannerState
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Spec 7.1 and 7.5: a resume arms the radio on a platform where arming is invisible, and arms nothing on a
 * platform where it opens a system sheet. `ArmScannerWhileResumed` is one `collect` over this function.
 */
class ArmScannerLifecycleTest {
    private val clock = FakeClock()

    @Test
    fun aResumeArmsAnAmbientScanner() =
        runTest {
            val scanner = FakeTagScanner(clock, initial = ScannerState.Disarmed)
            scanner.applyLifecycle(resumed = true)
            assertEquals(1, scanner.armCalls)
            assertEquals(ScannerState.Armed, scanner.state.value)
        }

    /**
     * The one that matters on iOS: CoreNFC's `arm()` puts a sheet on screen, so a foregrounding must not call
     * it. Without the guard the app opens "Hold your iPhone near the tag" every time it comes back.
     */
    @Test
    fun aResumeNeverArmsASessionModalScanner() =
        runTest {
            val scanner = FakeTagScanner(clock, initial = ScannerState.RequiresGesture, ambient = false)
            scanner.applyLifecycle(resumed = true)
            assertEquals(0, scanner.armCalls, "a session-modal scanner must be armed by a gesture only")
        }

    @Test
    fun aPauseDisarmsEitherKind() =
        runTest {
            val ambient = FakeTagScanner(clock)
            val modal = FakeTagScanner(clock, initial = ScannerState.RequiresGesture, ambient = false)
            ambient.applyLifecycle(resumed = false)
            modal.applyLifecycle(resumed = false)
            assertEquals(1, ambient.disarmCalls)
            assertEquals(1, modal.disarmCalls)
        }

    /**
     * `arm()` on a composite reaches every delegate, so a composite holding one session-modal delegate is
     * session-modal too — the debug iOS build, whose composite is CoreNFC plus the injector.
     */
    @Test
    fun aCompositeIsAmbientOnlyWhenEveryDelegateIs() {
        val ambient = FakeTagScanner(clock)
        val modal = FakeTagScanner(clock, initial = ScannerState.RequiresGesture, ambient = false)
        assertTrue(CompositeTagScanner(listOf(ambient, FakeTagScanner(clock))).ambient)
        assertFalse(CompositeTagScanner(listOf(modal, ambient)).ambient)
    }
}
