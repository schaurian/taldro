package com.taldro.app.ui.text

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * `<slug>-<YYYY-MM-DD>.zip`, the name the file picker is opened with -- the same string the API
 * puts in `Content-Disposition`, produced by the same three rules (`export::model::slug`): ASCII
 * lower-case alphanumerics, every other run collapsed to one dash, and `inventory` when nothing is
 * left. The date is UTC, as the server's is, so the two agree on the far side of midnight.
 */
fun exportFileName(
    inventoryName: String,
    at: Instant,
    zone: TimeZone = TimeZone.UTC,
): String {
    // `LocalDate.toString()` is ISO-8601, which is `YYYY-MM-DD` and nothing else -- the same string
    // the server's `[year]-[month]-[day]` produces, without reaching for field accessors that
    // kotlinx-datetime 0.7 has renamed.
    val date = at.toLocalDateTime(zone).date.toString()
    return "${exportSlug(inventoryName)}-$date.zip"
}

private fun exportSlug(inventoryName: String): String {
    val out = StringBuilder()
    for (ch in inventoryName) {
        if (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9') {
            out.append(ch.lowercaseChar())
        } else if (!out.endsWith("-")) {
            out.append('-')
        }
    }
    val trimmed = out.toString().trim('-')
    return trimmed.ifEmpty { "inventory" }
}

/**
 * A byte count for the export's status line. Whole bytes below 1 kB and one decimal above it, so
 * "Saving… 12.4 MB" moves visibly while a large archive downloads without the last digit flickering
 * on every chunk. Decimal units (1000, not 1024): a file manager on the phone will say the same.
 */
fun formatBytes(bytes: Long): String {
    if (bytes < 1000) return "$bytes B"
    var value = bytes.toDouble()
    // -1, because the loop below steps INTO the first unit: one division is one kilobyte, so the
    // index has to trail the division rather than lead it.
    var unit = -1
    val units = listOf("kB", "MB", "GB", "TB")
    while (value >= 1000 && unit < units.size - 1) {
        value /= 1000
        unit += 1
    }
    // One decimal, rounded half-up, without a platform number formatter: `toString()` on a Double
    // is locale-independent in Kotlin/JS and Kotlin/Native alike, and this has to read the same on
    // every target the shared module builds for.
    val tenths = kotlin.math.round(value * 10).toLong()
    return "${tenths / 10}.${tenths % 10} ${units[unit]}"
}
