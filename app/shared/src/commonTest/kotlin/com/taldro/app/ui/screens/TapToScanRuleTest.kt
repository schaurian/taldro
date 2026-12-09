package com.taldro.app.ui.screens

import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannerState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Spec 7.5: the one control iOS needs that Android does not. `TapToScanTest` (instrumented) asserts the 56 dp
 * target and the click; this asserts the rule that decides whether it is there at all, on every target.
 */
class TapToScanRuleTest {
    private val everyState =
        listOf(
            ScannerState.Unavailable,
            ScannerState.Disabled,
            ScannerState.Disarmed,
            ScannerState.Armed,
            ScannerState.RequiresGesture,
            ScannerState.Reading,
        )

    @Test
    fun onlyASessionModalScannerGrowsTheControl() {
        assertTrue(showsTapToScan(ScannerState.RequiresGesture))
        everyState
            .filter { it != ScannerState.RequiresGesture }
            .forEach { assertFalse(showsTapToScan(it), "$it must not grow a Tap to scan control") }
    }

    /**
     * The band and the control are two answers to one question, so they must never disagree: a strip that says
     * "Tap to scan" with nothing to tap, or a control under "Hold a tag to the back of the phone", is a bug in
     * whichever of the two moved.
     */
    @Test
    fun theControlIsThereExactlyWhenTheBandSaysTapToScan() {
        everyState.forEach { scanner ->
            assertEquals(
                statusLine(ScanState.Idle, scanner, status = null) == TAP_TO_SCAN_LINE,
                showsTapToScan(scanner),
                "the band and the control disagree for $scanner",
            )
        }
    }
}
