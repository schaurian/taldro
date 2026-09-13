package com.taldro.app.scan

import android.content.Intent
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Bundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Instant

/**
 * The OS launch path and reader mode derive the same `ScannedTag` from the same bytes (spec 7.1). The reader-mode
 * half is literally what `NfcTagScanner`'s callback does — `ScannedTag.nfc(tag.uid(), at)` — over a `Tag` the
 * framework's own mock factory minted, so the two sides share nothing but the bytes and the clock.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NfcTagIntentsTest {
    private val at = Instant.parse("2026-09-13T12:00:00Z")
    private val uid = "04A1B2C3D4E5F6".chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** `Tag.createMockTag` is `@hide`; Robolectric's framework jar carries it, with the API 34+ cookie parameter. */
    private fun mockTag(id: ByteArray): Tag {
        val method = Tag::class.java.methods.first { it.name == "createMockTag" }
        val techList = intArrayOf(1) // TagTechnology.NFC_A
        val extras = arrayOf(Bundle())
        val args: Array<Any?> =
            if (method.parameterCount == 4) arrayOf(id, techList, extras, 0L) else arrayOf(id, techList, extras)
        return method.invoke(null, *args) as Tag
    }

    private fun dispatch(
        action: String = NfcAdapter.ACTION_TECH_DISCOVERED,
        tag: Tag? = null,
        id: ByteArray? = null,
    ): Intent {
        val intent = Intent(action)
        if (tag != null) intent.putExtra(NfcAdapter.EXTRA_TAG, tag)
        if (id != null) intent.putExtra(NfcAdapter.EXTRA_ID, id)
        return intent
    }

    @Test
    fun theIntentTagEqualsTheReaderModeTagForTheSameBytes() {
        val tag = mockTag(uid)
        val readerMode = ScannedTag.nfc(tag.uid(), at)
        val launched = NfcTagIntents.scannedTag(dispatch(tag = tag, id = uid), at)
        assertEquals(readerMode, launched)
        assertEquals("04a1b2c3d4e5f6", launched?.value)
        assertEquals(ScanSource.NFC, launched?.source)
    }

    @Test
    fun theTagParcelWinsOverExtraIdAndExtraIdStandsInWithoutIt() {
        val tag = mockTag(uid)
        val other = byteArrayOf(0x01, 0x02)
        assertEquals("04a1b2c3d4e5f6", NfcTagIntents.scannedTag(dispatch(tag = tag, id = other), at)?.value)
        assertEquals(ScannedTag.nfc(uid, at), NfcTagIntents.scannedTag(dispatch(id = uid), at))
    }

    @Test
    fun everyDispatchActionIsReadAndNothingElseIs() {
        for (action in listOf(NfcAdapter.ACTION_NDEF_DISCOVERED, NfcAdapter.ACTION_TAG_DISCOVERED)) {
            assertEquals(action, "04a1b2c3d4e5f6", NfcTagIntents.scannedTag(dispatch(action, id = uid), at)?.value)
        }
        assertNull(NfcTagIntents.scannedTag(dispatch(Intent.ACTION_MAIN, id = uid), at))
        assertNull(NfcTagIntents.scannedTag(dispatch(Intent.ACTION_VIEW, tag = mockTag(uid)), at))
        assertNull(NfcTagIntents.scannedTag(null, at))
        assertNull(NfcTagIntents.scannedTag(dispatch(), at))
    }

    /**
     * A tag-launched task reopened from Recents after the user backed out replays the dispatch Intent, parcel and
     * all, with only `FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY` to tell it from a tag near the phone.
     */
    @Test
    fun aDispatchReplayedFromRecentsIsNotATag() {
        val tag = mockTag(uid)
        val replayed = dispatch(tag = tag, id = uid).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        assertNull(NfcTagIntents.scannedTag(replayed, at))
        assertNull(NfcTagIntents.uidOf(dispatch(id = uid).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)))
        // Other launch flags — the NFC service's own NEW_TASK, a relaunch's — change nothing.
        val fresh = dispatch(tag = tag).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        assertEquals("04a1b2c3d4e5f6", NfcTagIntents.scannedTag(fresh, at)?.value)
    }

    @Test
    fun anEmptyUidStaysEmptyOnBothSides() {
        val tag = mockTag(ByteArray(0))
        assertEquals(ScannedTag.nfc(tag.uid(), at), NfcTagIntents.scannedTag(dispatch(tag = tag), at))
        assertEquals("", NfcTagIntents.scannedTag(dispatch(tag = tag), at)?.value)
    }
}
