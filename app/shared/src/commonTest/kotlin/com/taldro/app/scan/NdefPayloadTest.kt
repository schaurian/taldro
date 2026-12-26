package com.taldro.app.scan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val TNF_WELL_KNOWN = 1
private const val TNF_ABSOLUTE_URI = 3
private val TYPE_TEXT = "T".encodeToByteArray()
private val TYPE_URI = "U".encodeToByteArray()

class NdefPayloadTest {
    /** RFC: byte 0 is a status byte whose low 6 bits are the language-code length; the text follows it. */
    @Test
    fun aTextRecordDropsItsLanguageCode() {
        val payload = byteArrayOf(0x02) + "en".encodeToByteArray() + "box-17".encodeToByteArray()
        assertEquals("box-17", NdefPayload.of(TNF_WELL_KNOWN, TYPE_TEXT, payload))
    }

    @Test
    fun aUtf16TextRecordIsRejectedRatherThanMangled() {
        // Bit 7 of the status byte selects UTF-16; nothing in taldro writes one, and half-decoding it
        // would produce a tag the API silently accepts and no scan ever matches again.
        val payload = byteArrayOf(0x82.toByte()) + "en".encodeToByteArray() + "x".encodeToByteArray()
        assertNull(NdefPayload.of(TNF_WELL_KNOWN, TYPE_TEXT, payload))
    }

    /** A URI record's first byte is an index into the NFC Forum abbreviation table. */
    @Test
    fun aUriRecordExpandsItsPrefix() {
        val payload = byteArrayOf(0x04) + "ui.taldro.com/t/abc123".encodeToByteArray()
        assertEquals("https://ui.taldro.com/t/abc123", NdefPayload.of(TNF_WELL_KNOWN, TYPE_URI, payload))
    }

    @Test
    fun prefixZeroMeansTheUriIsWholeInThePayload() {
        val payload = byteArrayOf(0x00) + "taldro:box-3".encodeToByteArray()
        assertEquals("taldro:box-3", NdefPayload.of(TNF_WELL_KNOWN, TYPE_URI, payload))
    }

    /**
     * An absolute-URI record names its URI in the TYPE field; the payload is whatever the URI points at.
     * MUTATION: read `payload` for `TNF_ABSOLUTE_URI` again -> "<html>" comes back and this fails.
     */
    @Test
    fun anAbsoluteUriRecordIsItsType() {
        assertEquals(
            "https://example.com/x",
            NdefPayload.of(TNF_ABSOLUTE_URI, "https://example.com/x".encodeToByteArray(), "<html>".encodeToByteArray()),
        )
        assertNull(NdefPayload.of(TNF_ABSOLUTE_URI, ByteArray(0), "https://example.com/x".encodeToByteArray()))
    }

    @Test
    fun anUnknownRecordTypeIsNull() {
        assertNull(NdefPayload.of(TNF_WELL_KNOWN, "Sp".encodeToByteArray(), byteArrayOf(1, 2, 3)))
    }

    @Test
    fun anEmptyPayloadIsNull() {
        assertNull(NdefPayload.of(TNF_WELL_KNOWN, TYPE_TEXT, ByteArray(0)))
        assertNull(NdefPayload.of(TNF_WELL_KNOWN, TYPE_URI, ByteArray(0)))
    }

    @Test
    fun aPrefixIndexOutsideTheTableIsNull() {
        assertNull(NdefPayload.of(TNF_WELL_KNOWN, TYPE_URI, byteArrayOf(0x40) + "x".encodeToByteArray()))
    }

    /**
     * The whole table, at its two ends and at the one boundary that is easy to get wrong: the abbreviation
     * index is a table lookup, and an off-by-one turns every `https://` sticker into an `http://www.` one.
     */
    @Test
    fun theAbbreviationTableIsTheNfcForumTable() {
        assertEquals(36, NdefPayload.URI_PREFIXES.size)
        assertEquals("", NdefPayload.URI_PREFIXES[0])
        assertEquals("http://www.", NdefPayload.URI_PREFIXES[1])
        assertEquals("https://www.", NdefPayload.URI_PREFIXES[2])
        assertEquals("http://", NdefPayload.URI_PREFIXES[3])
        assertEquals("https://", NdefPayload.URI_PREFIXES[4])
        assertEquals("urn:nfc:", NdefPayload.URI_PREFIXES[35])
    }
}
