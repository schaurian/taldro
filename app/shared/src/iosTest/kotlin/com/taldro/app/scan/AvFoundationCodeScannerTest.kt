package com.taldro.app.scan

import platform.AVFoundation.AVMetadataObjectTypeAztecCode
import platform.AVFoundation.AVMetadataObjectTypeCodabarCode
import platform.AVFoundation.AVMetadataObjectTypeCode128Code
import platform.AVFoundation.AVMetadataObjectTypeCode39Code
import platform.AVFoundation.AVMetadataObjectTypeCode39Mod43Code
import platform.AVFoundation.AVMetadataObjectTypeCode93Code
import platform.AVFoundation.AVMetadataObjectTypeDataMatrixCode
import platform.AVFoundation.AVMetadataObjectTypeEAN13Code
import platform.AVFoundation.AVMetadataObjectTypeEAN8Code
import platform.AVFoundation.AVMetadataObjectTypeITF14Code
import platform.AVFoundation.AVMetadataObjectTypeInterleaved2of5Code
import platform.AVFoundation.AVMetadataObjectTypePDF417Code
import platform.AVFoundation.AVMetadataObjectTypeQRCode
import platform.AVFoundation.AVMetadataObjectTypeUPCECode
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AvFoundationCodeScannerTest {
    /**
     * #144: every scannable code can be linked, not QR alone. Asserted as the WHOLE list and not as three
     * spot checks, because the way this regresses is one entry quietly leaving it — a phone that stops
     * reading Aztec looks exactly like a phone held at the wrong angle.
     */
    @Test
    fun everyFormatIsRequested() {
        val expected =
            listOf(
                AVMetadataObjectTypeQRCode,
                AVMetadataObjectTypeAztecCode,
                AVMetadataObjectTypeDataMatrixCode,
                AVMetadataObjectTypePDF417Code,
                AVMetadataObjectTypeEAN8Code,
                AVMetadataObjectTypeEAN13Code,
                AVMetadataObjectTypeUPCECode,
                AVMetadataObjectTypeCode39Code,
                AVMetadataObjectTypeCode39Mod43Code,
                AVMetadataObjectTypeCode93Code,
                AVMetadataObjectTypeCode128Code,
                AVMetadataObjectTypeITF14Code,
                AVMetadataObjectTypeInterleaved2of5Code,
                AVMetadataObjectTypeCodabarCode,
            )
        assertEquals(14, CODE_FORMATS.size, "#144 asks for every format AVFoundation can read")
        assertEquals(expected, CODE_FORMATS)
        assertContains(CODE_FORMATS, AVMetadataObjectTypeQRCode)
        assertContains(CODE_FORMATS, AVMetadataObjectTypeEAN13Code)
        assertEquals(CODE_FORMATS.size, CODE_FORMATS.distinct().size, "a duplicate type makes AVFoundation throw")
    }

    /**
     * The debug readout (`scan.cameraFormat`) is the one place a developer compares the two phones on one
     * label, so every type this scanner asks for has to have a name in the Android vocabulary.
     */
    @Test
    fun everyRequestedFormatHasAName() {
        assertEquals("QR", formatName(AVMetadataObjectTypeQRCode))
        assertEquals("EAN-13", formatName(AVMetadataObjectTypeEAN13Code))
        CODE_FORMATS.forEach { type ->
            assertFalse(formatName(type) == "unknown", "no name for $type")
        }
        assertEquals("unknown", formatName("org.example.notACode"))
    }

    /** Spec 7.2: at most one emission per payload per 1500 ms, the same window ZxingCodeScanner uses. */
    @Test
    fun thePayloadDedupeIsFifteenHundredMillis() {
        val seen = mutableMapOf<String, Long>()
        assertTrue(dedupe("tag-a", 0L, seen))
        assertFalse(dedupe("tag-a", 1_499L, seen))
        assertTrue(dedupe("tag-a", 1_500L, seen))
        assertTrue(dedupe("tag-b", 1_500L, seen), "a different payload is never held back")
    }

    /** A camera the simulator does not have: the state must say so rather than throw. */
    @Test
    fun stateIsNoCameraOnASimulator() {
        val scanner = AvFoundationCodeScanner()
        assertEquals(CodeScannerState.NoCamera, scanner.state.value)
    }
}
