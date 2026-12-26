package com.taldro.app.scan

/**
 * One NDEF record's payload as a tag string (spec: "NDEF text/URL through the shared payload
 * normalisation"). In `commonMain` and not in `iosMain` because it is pure byte arithmetic with a
 * table in it: the table is exactly the kind of thing that is wrong by one for a year on a platform
 * nothing tests, and here it is tested on every target the module builds for.
 *
 * A sticker is its UID on both phones (`ScannedTag.nfcRead`; Android's reader skips NDEF altogether),
 * so this has one caller, `CoreNfcTagScanner`, and what it reads is the sticker's [ScannedTag.alternate]:
 * the identifier an older iOS build linked it by. What comes out of here is still a raw payload:
 * [CodePayload] runs after it, in `ScanPipeline.accept`, and is what turns a `/t/<tag>` link into `<tag>`.
 */
object NdefPayload {
    /** Type Name Format values of the NDEF spec; only these two produce a tag. */
    const val TNF_WELL_KNOWN = 1
    const val TNF_ABSOLUTE_URI = 3

    /** The NFC Forum URI Record Type Definition abbreviation table, in its defined order. */
    internal val URI_PREFIXES: List<String> =
        listOf(
            "", // 0
            "http://www.", // 1
            "https://www.", // 2
            "http://", // 3
            "https://", // 4
            "tel:", // 5
            "mailto:", // 6
            "ftp://anonymous:anonymous@", // 7
            "ftp://ftp.", // 8
            "ftps://", // 9
            "sftp://", // 10
            "smb://", // 11
            "nfs://", // 12
            "ftp://", // 13
            "dav://", // 14
            "news:", // 15
            "telnet://", // 16
            "imap:", // 17
            "rtsp://", // 18
            "urn:", // 19
            "pop:", // 20
            "sip:", // 21
            "sips:", // 22
            "tftp:", // 23
            "btspp://", // 24
            "btl2cap://", // 25
            "btgoep://", // 26
            "tcpobex://", // 27
            "irdaobex://", // 28
            "file://", // 29
            "urn:epc:id:", // 30
            "urn:epc:tag:", // 31
            "urn:epc:pat:", // 32
            "urn:epc:raw:", // 33
            "urn:epc:", // 34
            "urn:nfc:", // 35
        )

    fun of(
        typeNameFormat: Int,
        type: ByteArray,
        payload: ByteArray,
    ): String? {
        val name = type.decodeToString()
        return when {
            // An absolute-URI record's URI is its TYPE (NFC Forum NDEF 1.0, 3.2.6); its payload is the resource.
            typeNameFormat == TNF_ABSOLUTE_URI -> name.takeIf { it.isNotEmpty() }
            typeNameFormat != TNF_WELL_KNOWN -> null
            name == "T" -> text(payload)
            name == "U" -> uri(payload)
            else -> null
        }
    }

    /** Byte 0 is the status byte: bit 7 selects UTF-16, bits 0-5 are the language-code length. */
    fun text(payload: ByteArray): String? {
        if (payload.isEmpty()) return null
        val status = payload[0].toInt() and 0xFF
        // Nothing in taldro writes UTF-16, and half-decoding one would produce a tag the API accepts
        // and no later scan ever matches again.
        if (status and 0x80 != 0) return null
        val languageLength = status and 0x3F
        val start = 1 + languageLength
        if (start > payload.size) return null
        return payload.decodeToString(start, payload.size).takeIf { it.isNotEmpty() }
    }

    /** Byte 0 is an index into [URI_PREFIXES]; the rest is the remainder of the URI. */
    fun uri(payload: ByteArray): String? {
        if (payload.isEmpty()) return null
        val prefix = URI_PREFIXES.getOrNull(payload[0].toInt() and 0xFF) ?: return null
        val rest = payload.decodeToString(1, payload.size)
        return (prefix + rest).takeIf { it.isNotEmpty() }
    }
}
