package com.taldro.app.scan

import kotlin.time.Instant

/** One scan (spec 5.2): NFC UIDs arrive as lower-case hex, QR payloads verbatim. */
data class ScannedTag(
    val value: String,
    val source: ScanSource,
    val at: Instant,
)
