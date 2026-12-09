package com.taldro.app.ui.text

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The app's two date renderings, in commonMain, so that no screen prints a raw `Instant` again ("In trash since
 * 2026-09-04T10:12:33.412Z" was the whole of the trashed banner). Every DTO carries `created_at`, `updated_at`,
 * `joined_at`, `last_used_at` or `expires_at`, and until this file none of them had a way onto a screen.
 *
 * Both are pure: [now] and [zone] are parameters with the obvious defaults, so a test pins the exact wording
 * without a clock. The copy is English like the rest of the app; there is no locale table, on purpose — the
 * month names are the twelve three-letter forms and nothing else.
 *
 * [formatRelative] is a phrase without a verb, so a caller prepends its own: "changed 2 days ago", "last used
 * 2 minutes ago", "expires in 6 days", "joined 4 Mar". Past and future read symmetrically. Beyond a week in
 * either direction it hands over to [formatDate], because "9 days ago" is a sum, and "4 Mar" is a date.
 */
fun formatRelative(
    instant: Instant,
    now: Instant = Clock.System.now(),
    zone: TimeZone = TimeZone.currentSystemDefault(),
): String {
    val past = instant <= now
    val distance = if (past) now - instant else instant - now
    val phrase =
        when {
            distance < JUST_NOW -> return "just now"
            // Up to TWO minutes, not up to 90 seconds. `inWholeMinutes` truncates, so the 90-120 s band fell
            // into the plural branch and rendered "1 minutes ago" — `Item`'s footer is the first screen that
            // shows `updated_at`, and it lands in that band every time you change something and look at it.
            distance < ONE_MINUTE_UPPER -> "a minute"
            distance < MINUTES_UPPER -> "${distance.inWholeMinutes} minutes"
            distance < ONE_HOUR_UPPER -> "an hour"
            distance < HOURS_UPPER -> "${distance.inWholeHours} hours"
            else -> {
                // Day granularity is by calendar day in [zone], not by 24-hour multiples: 23:00 last night is
                // "yesterday" at 09:00 today even though ten hours have passed — the hours branch above catches
                // that one, and this branch names whole days once the hours stop reading naturally.
                val days = calendarDaysBetween(instant, now, zone, past)
                when {
                    days < 1 -> "${distance.inWholeHours} hours"
                    days == 1 -> return if (past) "yesterday" else "tomorrow"
                    days < DAYS_UPPER -> "$days days"
                    else -> return formatDate(instant, now, zone)
                }
            }
        }
    return if (past) "$phrase ago" else "in $phrase"
}

/**
 * "4 Mar", or "4 Mar 2025" when the year is not [now]'s — the year is noise on the ninety-odd percent of
 * dates on these screens that are from the last few months, and load-bearing on the rest.
 */
fun formatDate(
    instant: Instant,
    now: Instant = Clock.System.now(),
    zone: TimeZone = TimeZone.currentSystemDefault(),
): String {
    val date = instant.toLocalDateTime(zone).date
    val thisYear = now.toLocalDateTime(zone).date.year
    val dayMonth = "${date.day} ${MONTHS[date.month.ordinal]}"
    return if (date.year == thisYear) dayMonth else "$dayMonth ${date.year}"
}

/**
 * "4 Mar, 09:41": [formatDate] with the 24-hour time. For rows that are otherwise identical -- two sign-ins
 * from the same browser on the same day (review r1, P3) -- where the minute is what tells them apart.
 */
fun formatDateTime(
    instant: Instant,
    now: Instant = Clock.System.now(),
    zone: TimeZone = TimeZone.currentSystemDefault(),
): String {
    val t = instant.toLocalDateTime(zone)
    val hh = t.hour.toString().padStart(2, '0')
    val mm = t.minute.toString().padStart(2, '0')
    return "${formatDate(instant, now, zone)}, $hh:$mm"
}

private fun calendarDaysBetween(
    instant: Instant,
    now: Instant,
    zone: TimeZone,
    past: Boolean,
): Int {
    val a: LocalDate = instant.toLocalDateTime(zone).date
    val b: LocalDate = now.toLocalDateTime(zone).date
    return if (past) a.daysUntil(b) else b.daysUntil(a)
}

private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

// The thresholds: each phrase gives way to the next where rounding would start to lie. "45 minutes" is the last
// minute count a reader believes; past that "an hour" is nearer the truth than "52 minutes".
private val JUST_NOW = 45.seconds
private val ONE_MINUTE_UPPER = 2.minutes
private val MINUTES_UPPER = 45.minutes

// Two hours, not 90 minutes, for the same reason as ONE_MINUTE_UPPER: `inWholeHours` truncates, so 90-119
// minutes rendered "1 hours ago".
private val ONE_HOUR_UPPER = 2.hours
private val HOURS_UPPER = 22.hours
private const val DAYS_UPPER = 7
