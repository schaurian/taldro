package com.taldro.app.scan

import com.taldro.app.fake.FakeClock
import kotlin.test.Test
import kotlin.test.assertEquals

class ScannedTagTest {
    @Test
    fun uidHexIsLowerCaseTwoDigitsPerByte() {
        assertEquals("04a1b2c3", ScannedTag.uidHex(byteArrayOf(0x04, 0xA1.toByte(), 0xB2.toByte(), 0xC3.toByte())))
        assertEquals("00ff", ScannedTag.uidHex(byteArrayOf(0, -1)))
        assertEquals("", ScannedTag.uidHex(byteArrayOf()))
    }

    @Test
    fun nfcBuildsATagWithTheNfcSource() {
        val at = FakeClock().now()
        assertEquals(ScannedTag("04a1", ScanSource.NFC, at), ScannedTag.nfc(byteArrayOf(0x04, 0xA1.toByte()), at))
    }
}
