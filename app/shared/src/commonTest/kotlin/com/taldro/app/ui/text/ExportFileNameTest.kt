package com.taldro.app.ui.text

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class ExportFileNameTest {
    /**
     * The same three rules the API's `export::model::slug` follows, because the picker's suggestion
     * and the server's `Content-Disposition` have to be the same string: a person who saves the
     * file on the phone and downloads it in the browser must not end up with two different names.
     */
    @Test
    fun theNameIsTheSlugAndTheUtcDate() {
        val at = Instant.parse("2026-09-16T23:30:00Z")
        assertEquals("kitchen-2026-09-16.zip", exportFileName("Kitchen", at, TimeZone.UTC))
        assertEquals(
            "nan-s-garage-shed-2026-09-16.zip",
            exportFileName("  Nan's Garage / Shed  ", at, TimeZone.UTC),
        )
        assertEquals("a-b-2026-09-16.zip", exportFileName("A---B", at, TimeZone.UTC))
        assertEquals("inventory-2026-09-16.zip", exportFileName("日本語", at, TimeZone.UTC))
    }

    /** The status line's byte count: decimal units, one decimal above a kilobyte, none below. */
    @Test
    fun bytesAreFormattedTheWayAFileManagerWould() {
        assertEquals("0 B", formatBytes(0))
        assertEquals("999 B", formatBytes(999))
        assertEquals("1.0 kB", formatBytes(1_000))
        assertEquals("12.4 MB", formatBytes(12_400_000))
        assertEquals("1.2 GB", formatBytes(1_200_000_000))
    }
}
