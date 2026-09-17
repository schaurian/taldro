package com.taldro.app.scan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class IosLaunchLinksTest {
    private val at = Instant.parse("2026-09-16T10:00:00Z")

    /** #144's link form: a phone camera opens the web app, and the app treats it as a scan of <tag>. */
    @Test
    fun aTaldroLinkIsAScanOfItsTag() {
        val tag = IosLaunchLinks.scannedTag("https://ui.taldro.com/t/box-17", at)
        assertEquals("box-17", tag?.value)
        assertEquals(ScanSource.QR, tag?.source)
        assertEquals(at, tag?.at)
    }

    @Test
    fun aStagingLinkWorksToo() {
        assertEquals("abc", IosLaunchLinks.scannedTag("https://staging.ui.taldro.com/t/abc", at)?.value)
    }

    /** A generated tag survives whole; `CodePayload` sees exactly this string in the pipeline. */
    @Test
    fun aGeneratedTagIsTheTag() {
        assertEquals(
            "tt-abcdefghij234567",
            IosLaunchLinks.scannedTag("https://ui.taldro.com/t/tt-abcdefghij234567", at)?.value,
        )
    }

    /** Percent-encoding survives: a payload with a space or a `#` is a legal tag (TagHygiene). */
    @Test
    fun aPercentEncodedTagIsDecoded() {
        assertEquals("a b#c", IosLaunchLinks.scannedTag("https://ui.taldro.com/t/a%20b%23c", at)?.value)
    }

    @Test
    fun anEmptyTagIsNull() {
        assertNull(IosLaunchLinks.scannedTag("https://ui.taldro.com/t/", at))
    }

    /**
     * A foreign host is the one that matters: `open(url:)` is a public entry point any app on the phone
     * can call, so a `/t/` link from anywhere else must not reach the pipeline.
     */
    @Test
    fun anyOtherPathOrHostIsNull() {
        assertNull(IosLaunchLinks.scannedTag("https://ui.taldro.com/items/17", at))
        assertNull(IosLaunchLinks.scannedTag("https://example.com/t/17", at))
        assertNull(IosLaunchLinks.scannedTag("http://ui.taldro.com/t/17", at))
    }

    /** The debug scheme the Maestro flows use, byte-identical to DebugScanLinkActivity's contract. */
    @Test
    fun theDebugSchemeCarriesTagSourceAndDelay() {
        val injection = IosLaunchLinks.injection("taldro-debug://scan?tag=box-1&source=qr&delay_ms=150")
        assertEquals("box-1", injection?.tag)
        assertEquals(ScanSource.QR, injection?.source)
        assertEquals(150L, injection?.delayMs)
    }

    @Test
    fun theDebugSchemeDefaultsToNfcAndNoDelay() {
        val injection = IosLaunchLinks.injection("taldro-debug://scan?tag=ab12cd")
        assertEquals(ScanSource.NFC, injection?.source)
        assertEquals(0L, injection?.delayMs)
    }

    @Test
    fun anEmptyDebugTagIsNull() {
        assertNull(IosLaunchLinks.injection("taldro-debug://scan?tag="))
        assertNull(IosLaunchLinks.injection("taldro-debug://scan"))
    }

    /** The two entry points never answer for each other's URL. */
    @Test
    fun neitherParserAnswersForTheOthersUrl() {
        assertNull(IosLaunchLinks.scannedTag("taldro-debug://scan?tag=box-1", at))
        assertNull(IosLaunchLinks.injection("https://ui.taldro.com/t/box-17"))
    }
}
