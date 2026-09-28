import { describe, expect, it } from 'vitest'

import { formatDate, formatDateTime, formatRelative } from './format'

describe('formatDateTime', () => {
  it('formats an ISO timestamp', () => {
    expect(formatDateTime('2026-02-01T09:00:00Z')).toMatch(/2026/)
  })

  it('shows the time of day as well as the date', () => {
    // Local 09:47, so the minutes are 47 whatever zone the test runs in, and no part of the date is 47.
    const text = formatDateTime(new Date(2026, 1, 1, 9, 47).toISOString())
    expect(text).toMatch(/2026/)
    expect(text).toMatch(/47/)
  })

  it('renders null, undefined and an empty string as the fallback', () => {
    // `new Date(null)` is the epoch and `new Date(undefined)` is Invalid Date; three screens
    // render nullable timestamps (last_used_at, expires_at, deleted_at) and none of them
    // should ever print "Invalid Date" or "1 Jan 1970".
    expect(formatDateTime(null)).toBe('never')
    expect(formatDateTime(undefined)).toBe('never')
    expect(formatDateTime('')).toBe('never')
    expect(formatDateTime(null, 'Never used')).toBe('Never used')
  })

  it('renders an unparsable value as the fallback rather than Invalid Date', () => {
    expect(formatDateTime('not a date')).toBe('never')
  })
})

/**
 * The thresholds `app/shared/src/commonMain/kotlin/com/taldro/app/ui/text/DatesTest.kt` pins,
 * pinned again here: the two halves of taldro say the same thing about the same instant, and a
 * band that moved on one side has to fail on the other.
 */
describe('formatRelative (the mirror of Dates.kt)', () => {
  const now = new Date('2026-03-04T12:00:00Z')
  const ago = (ms: number) => new Date(now.getTime() - ms).toISOString()

  it('says just now under 45 seconds', () => {
    expect(formatRelative(ago(30_000), now)).toBe('just now')
  })
  it('says a minute, never 1 minutes, in the 45s-2m band', () => {
    expect(formatRelative(ago(100_000), now)).toBe('a minute ago')
  })
  it('counts whole minutes up to 45', () => {
    expect(formatRelative(ago(12 * 60_000), now)).toBe('12 minutes ago')
  })
  it('says an hour past 45 minutes', () => {
    expect(formatRelative(ago(60 * 60_000), now)).toBe('an hour ago')
  })
  it('says an hour, never 1 hours, up to two hours', () => {
    // `hours` truncates: with "an hour" ending at 90 minutes, 90-119 minutes read "1 hours ago".
    expect(formatRelative(ago(90 * 60_000), now)).toBe('an hour ago')
    expect(formatRelative(ago(119 * 60_000), now)).toBe('an hour ago')
    expect(formatRelative(ago(120 * 60_000), now)).toBe('2 hours ago')
    expect(formatRelative(new Date(now.getTime() + 100 * 60_000).toISOString(), now)).toBe(
      'in an hour',
    )
  })
  it('counts hours up to 22', () => {
    expect(formatRelative(ago(5 * 3_600_000), now)).toBe('5 hours ago')
  })
  it('says yesterday for the previous calendar day', () => {
    expect(formatRelative('2026-03-03T09:00:00Z', now)).toBe('yesterday')
  })
  it('counts days up to a week', () => {
    expect(formatRelative('2026-03-01T09:00:00Z', now)).toBe('3 days ago')
  })
  it('hands over to a date past a week', () => {
    expect(formatRelative('2026-02-01T09:00:00Z', now)).toBe('1 Feb')
  })
  it('reads symmetrically into the future', () => {
    expect(formatRelative('2026-03-10T12:00:00Z', now)).toBe('in 6 days')
  })
  it('says tomorrow for the next calendar day, once the hours stop reading naturally', () => {
    // 21 hours out is still "in 21 hours" -- the hours branch catches everything under 22 --
    // so the calendar-day branch is reached from further away than one midnight.
    expect(formatRelative('2026-03-05T09:00:00Z', now)).toBe('in 21 hours')
    expect(formatRelative('2026-03-05T20:00:00Z', now)).toBe('tomorrow')
  })
  it('switches phrase exactly on each threshold, as Dates.kt does', () => {
    // DatesTest.kt pins these edges: 45 s is already "a minute", 45 min already "an hour".
    expect(formatRelative(ago(44_999), now)).toBe('just now')
    expect(formatRelative(ago(45_000), now)).toBe('a minute ago')
    expect(formatRelative(ago(44 * 60_000), now)).toBe('44 minutes ago')
    expect(formatRelative(ago(45 * 60_000), now)).toBe('an hour ago')
  })
  it('renders a missing timestamp as a word rather than as Invalid Date', () => {
    expect(formatRelative(null, now)).toBe('never')
    expect(formatRelative('not a date', now)).toBe('never')
  })
})

/**
 * The calendar-day branch, with every instant built in the reader's own zone (the Date constructor with parts,
 * not an ISO string), so "the same day" and "a week ago" mean the same thing wherever the suite runs.
 */
describe('formatRelative past 22 hours (calendar days in the reader zone)', () => {
  it('names the day once 22 hours have passed', () => {
    const now = new Date(2026, 2, 4, 12, 0)
    const then = new Date(now.getTime() - 22 * 3_600_000)
    expect(formatRelative(then.toISOString(), now)).toBe('yesterday')
  })
  it('keeps counting hours when 22 hours back is still today', () => {
    // 00:15 to 23:30 on the same date: no day has turned over, so there is no "0 days ago" to say.
    const now = new Date(2026, 2, 4, 23, 30)
    expect(formatRelative(new Date(2026, 2, 4, 0, 15).toISOString(), now)).toBe('23 hours ago')
    expect(
      formatRelative(new Date(2026, 2, 4, 23, 45).toISOString(), new Date(2026, 2, 4, 0, 30)),
    ).toBe('in 23 hours')
  })
  it('counts six days and dates the seventh', () => {
    const now = new Date(2026, 2, 4, 12, 0)
    expect(formatRelative(new Date(2026, 1, 26, 12, 0).toISOString(), now)).toBe('6 days ago')
    expect(formatRelative(new Date(2026, 1, 25, 12, 0).toISOString(), now)).toBe('25 Feb')
    expect(formatRelative(new Date(2026, 2, 11, 12, 0).toISOString(), now)).toBe('11 Mar')
  })
})

describe('formatDate', () => {
  const now = new Date('2026-03-04T12:00:00Z')
  it('drops the year inside the current one', () => {
    expect(formatDate('2026-03-04T00:00:00Z', now)).toBe('4 Mar')
  })
  it('keeps the year outside it', () => {
    expect(formatDate('2025-03-04T00:00:00Z', now)).toBe('4 Mar 2025')
  })
  it('renders a missing timestamp as a word', () => {
    expect(formatDate(null, now)).toBe('never')
  })
  it('renders an unparsable timestamp as a word rather than as "NaN undefined"', () => {
    expect(formatDate('not a date', now)).toBe('never')
    expect(formatDate('', now)).toBe('never')
  })
})
