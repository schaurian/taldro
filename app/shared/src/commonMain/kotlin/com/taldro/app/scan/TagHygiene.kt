package com.taldro.app.scan

/**
 * Tag hygiene (spec 5.4), run by `ScanPipeline.submit` (task 7) before any event or Tape row exists: a rejected code
 * plays REFUSED, shows `message` on the status line and produces nothing else.
 *
 * The rules mirror the API's `validate_tags` (API section 9): trim, 1 to 128 characters counted as Unicode scalars,
 * no control characters. `Char.isISOControl()` is exactly Rust's `char::is_control` — U+0000…U+001F and U+007F…U+009F.
 * One deliberate divergence: Rust's `str::trim` treats U+0085 as whitespace and Kotlin's does not, so a tag that is
 * nothing but U+0085 is EMPTY to the API and CONTROL to this check. Both reject it; only the message differs.
 */
object TagHygiene {
    const val MAX_LENGTH = 128

    /** Spec 5.4 fixes only the too-long copy; the other two are this plan's (see "Plan defects found" 9). */
    const val EMPTY = "That code was empty"
    const val TOO_LONG = "That code is too long to use as a tag"
    const val CONTROL = "That code has characters a tag cannot hold"

    sealed interface Result {
        data class Accepted(
            val value: String,
        ) : Result

        data class Rejected(
            val message: String,
        ) : Result
    }

    fun check(raw: String): Result {
        val value = raw.trim()
        return when {
            value.isEmpty() -> Result.Rejected(EMPTY)
            value.codePointLength() > MAX_LENGTH -> Result.Rejected(TOO_LONG)
            value.any { it.isISOControl() } -> Result.Rejected(CONTROL)
            else -> Result.Accepted(value)
        }
    }

    /** Unicode scalars, not UTF-16 units: an emoji is one character to the API and must be one here. */
    private fun String.codePointLength(): Int {
        var count = 0
        var i = 0
        while (i < length) {
            val high = this[i].isHighSurrogate() && i + 1 < length && this[i + 1].isLowSurrogate()
            i += if (high) 2 else 1
            count += 1
        }
        return count
    }
}
