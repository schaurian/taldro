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

    /**
     * The same sticker is the same tag on both phones: its UID, whether or not the phone also read an NDEF record
     * (Android never does; iOS does). The record rides along as the alternate an older iOS build linked it by.
     * MUTATION (must-run, data): prefer `record` when there is one in `nfcRead` -> the iOS read is the record and
     * the first assertion fails.
     */
    @Test
    fun aStickerIsItsUidWhetherOrNotARecordWasRead() {
        val at = FakeClock().now()
        val uid = byteArrayOf(0x04, 0xA1.toByte())
        val android = ScannedTag.nfc(uid, at)
        val ios = ScannedTag.nfcRead(uid, "https://ui.taldro.com/t/tt-abcdefghijklmn23", at)
        assertEquals(android.value, ios?.value)
        assertEquals("https://ui.taldro.com/t/tt-abcdefghijklmn23", ios?.alternate)
        assertEquals(android, ScannedTag.nfcRead(uid, null, at))
        assertEquals(ScannedTag("box-3", ScanSource.NFC, at), ScannedTag.nfcRead(ByteArray(0), "box-3", at))
        assertEquals(null, ScannedTag.nfcRead(ByteArray(0), null, at))
    }
}
