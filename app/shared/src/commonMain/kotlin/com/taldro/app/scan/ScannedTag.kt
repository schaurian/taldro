package com.taldro.app.scan

import kotlin.time.Instant

/** One scan (spec 5.2): NFC UIDs arrive as lower-case hex, QR payloads verbatim. */
data class ScannedTag(
    val value: String,
    val source: ScanSource,
    val at: Instant,
    /**
     * Look up's **All inventories** (design review r2, P1-5, the web's `?all=1`): ask every inventory the user is
     * in, even when this one holds the tag, so a hit here still lists where else it is. False for every scan.
     */
    val everywhere: Boolean = false,
    /**
     * The other identifier of the same NFC sticker: its NDEF Text or URI record, when it carries one. A tag is its
     * UID on every phone; an iOS build before 2026-12 linked a sticker that carried a record by the RECORD, so a
     * UID nothing carries is looked up once more by this (`ScanResolver.resolve`) and those links still resolve.
     */
    val alternate: String? = null,
) {
    companion object {
        private const val HEX = "0123456789abcdef"

        /** The NFC read path (7.1): a UID becomes its lower-case hex string, which is what the API stores (API 9). */
        fun nfc(
            uid: ByteArray,
            at: Instant,
        ): ScannedTag = ScannedTag(uidHex(uid), ScanSource.NFC, at)

        /**
         * One rule for a sticker on both phones: its UID, whatever records it also carries -- Android's reader has
         * always read the UID alone, and most linked stickers are Android's. The record, when there is one, rides
         * along as [alternate]. A tag with no UID at all (no stack reported one) is its record, or nothing.
         */
        fun nfcRead(
            uid: ByteArray,
            record: String?,
            at: Instant,
        ): ScannedTag? =
            when {
                uid.isNotEmpty() -> ScannedTag(uidHex(uid), ScanSource.NFC, at, alternate = record)
                record != null -> ScannedTag(record, ScanSource.NFC, at)
                else -> null
            }

        /**
         * Two lower-case hex digits per byte, no separator. Hand-rolled rather than `ByteArray.toHexString()`, whose
         * `HexFormat` API is still experimental in the common stdlib.
         */
        fun uidHex(uid: ByteArray): String =
            buildString(uid.size * 2) {
                uid.forEach { byte ->
                    val v = byte.toInt() and 0xFF
                    append(HEX[v shr 4])
                    append(HEX[v and 0x0F])
                }
            }
    }
}
