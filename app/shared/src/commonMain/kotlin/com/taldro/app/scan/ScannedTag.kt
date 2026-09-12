package com.taldro.app.scan

import kotlin.time.Instant

/** One scan (spec 5.2): NFC UIDs arrive as lower-case hex, QR payloads verbatim. */
data class ScannedTag(
    val value: String,
    val source: ScanSource,
    val at: Instant,
) {
    companion object {
        private const val HEX = "0123456789abcdef"

        /** The NFC read path (7.1): a UID becomes its lower-case hex string, which is what the API stores (API 9). */
        fun nfc(
            uid: ByteArray,
            at: Instant,
        ): ScannedTag = ScannedTag(uidHex(uid), ScanSource.NFC, at)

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
