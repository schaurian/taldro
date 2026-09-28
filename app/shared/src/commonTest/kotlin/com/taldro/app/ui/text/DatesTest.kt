package com.taldro.app.ui.text

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The exact wording, pinned: these strings are what "changed 2 days ago" and "joined 4 Mar" are built from on
 * every screen the redesign adds a date to, and a phrase that drifts by one word drifts on all of them.
 */
class DatesTest {
    private val zone = TimeZone.UTC

    /** A Friday morning, so "yesterday" and the calendar-day boundary are unambiguous. */
    private val now = Instant.parse("2026-09-11T09:00:00Z")

    private fun ago(distance: Duration): String = formatRelative(now - distance, now, zone)

    private fun ahead(distance: Duration): String = formatRelative(now + distance, now, zone)

    @Test
    fun justNowThenMinutesThenHours() {
        assertEquals("just now", ago(0.seconds))
        assertEquals("just now", ago(44.seconds))
        assertEquals("a minute ago", ago(45.seconds))
        assertEquals("a minute ago", ago(89.seconds))
        assertEquals("2 minutes ago", ago(2.minutes))
        assertEquals("44 minutes ago", ago(44.minutes))
        assertEquals("an hour ago", ago(45.minutes))
        assertEquals("an hour ago", ago(89.minutes))
        assertEquals("2 hours ago", ago(2.hours))
        assertEquals("21 hours ago", ago(21.hours))
    }

    /**
     * The 90-120 second band. `inWholeMinutes` truncates, so while the singular phrase stopped at 90 s this band
     * rendered "**1 minutes** ago" — and `Item`'s footer, the first screen to show `updated_at`, lands in it
     * every time you change something and look at the result. The plural starts at two, where it is true.
     */
    @Test
    fun theSingularMinuteRunsToTwoMinutesSoItIsNeverOneMinutes() {
        assertEquals("a minute ago", ago(89.seconds))
        assertEquals("a minute ago", ago(91.seconds))
        assertEquals("a minute ago", ago(119.seconds))
        assertEquals("2 minutes ago", ago(121.seconds))
        // Symmetrically ahead, which is the same branch.
        assertEquals("in a minute", ahead(91.seconds))
        assertEquals("in 2 minutes", ahead(121.seconds))
    }

    /**
     * The same band one unit up. `inWholeHours` truncates too, so while "an hour" stopped at 90 minutes the
     * 90-119 minute band rendered "**1 hours** ago". The plural starts at two, where it is true.
     */
    @Test
    fun theSingularHourRunsToTwoHoursSoItIsNeverOneHours() {
        assertEquals("an hour ago", ago(90.minutes))
        assertEquals("an hour ago", ago(119.minutes))
        assertEquals("2 hours ago", ago(120.minutes))
        assertEquals("in an hour", ahead(100.minutes))
        assertEquals("in 2 hours", ahead(120.minutes))
    }

    @Test
    fun daysAreCalendarDaysNotMultiplesOfTwentyFourHours() {
        // 23:00 the evening before, ten hours back: still the hours branch.
        assertEquals("10 hours ago", ago(10.hours))
        // 22 hours back is 11:00 yesterday: the day branch, and it names the day.
        assertEquals("yesterday", ago(22.hours))
        assertEquals("yesterday", ago(1.days))
        assertEquals("2 days ago", ago(2.days))
        assertEquals("6 days ago", ago(6.days))
    }

    @Test
    fun aWeekOrMoreIsADate() {
        assertEquals("4 Sep", ago(7.days))
        assertEquals("4 Mar", formatRelative(Instant.parse("2026-03-04T12:00:00Z"), now, zone))
        assertEquals("4 Mar 2025", formatRelative(Instant.parse("2025-03-04T12:00:00Z"), now, zone))
    }

    @Test
    fun theFutureReadsSymmetrically() {
        assertEquals("in a minute", ahead(1.minutes))
        assertEquals("in 5 minutes", ahead(5.minutes))
        assertEquals("in an hour", ahead(1.hours))
        assertEquals("in 3 hours", ahead(3.hours))
        assertEquals("tomorrow", ahead(1.days))
        assertEquals("in 6 days", ahead(6.days))
        assertEquals("18 Sep", ahead(7.days))
    }

    @Test
    fun formatDateDropsTheCurrentYearOnly() {
        assertEquals("4 Sep", formatDate(Instant.parse("2026-09-04T23:30:00Z"), now, zone))
        assertEquals("1 Jan", formatDate(Instant.parse("2026-01-01T00:00:00Z"), now, zone))
        assertEquals("31 Dec 2025", formatDate(Instant.parse("2025-12-31T23:59:59Z"), now, zone))
        assertEquals("14 Mar 2027", formatDate(Instant.parse("2027-03-14T00:00:00Z"), now, zone))
    }

    @Test
    fun theZoneDecidesTheDay() {
        // 23:30 UTC on the 4th is already the 5th in Berlin (UTC+2 in September).
        val late = Instant.parse("2026-09-04T23:30:00Z")
        assertEquals("4 Sep", formatDate(late, now, TimeZone.UTC))
        assertEquals("5 Sep", formatDate(late, now, TimeZone.of("Europe/Berlin")))
    }
}
