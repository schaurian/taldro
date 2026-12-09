/**
 * Every timestamp in the UI goes through here. `Intl` follows the reader's own locale, so
 * nothing hard-codes a date order; a null or absent value renders as a word rather than as
 * "Invalid Date", which is what `new Date(null)` produces and what three screens would
 * otherwise show for `last_used_at`, `expires_at` and `deleted_at`.
 */
export function formatDateTime(iso: string | null | undefined, fallback = 'never'): string {
  if (iso == null || iso === '') return fallback
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return fallback
  return new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' }).format(d)
}

const MONTHS = [
  'Jan',
  'Feb',
  'Mar',
  'Apr',
  'May',
  'Jun',
  'Jul',
  'Aug',
  'Sep',
  'Oct',
  'Nov',
  'Dec',
] as const

/**
 * The mirror of `app/shared/src/commonMain/kotlin/com/taldro/app/ui/text/Dates.kt`, thresholds
 * included.
 *
 * A phrase without a verb on the app side — "changed 2 days ago", "last used 2 minutes ago",
 * "expires in 6 days", "joined 4 Mar" — so every caller prepends its own word, and past and
 * future read symmetrically. Beyond a week in either direction it hands over to [formatDate],
 * because "9 days ago" is a sum and "4 Mar" is a date.
 *
 * Each phrase gives way to the next where rounding would start to lie: "45 minutes" is the last
 * minute count a reader believes, and past that "an hour" is nearer the truth than "52 minutes".
 * The 45 s–2 min band says "a minute" rather than "1 minutes", which is the bug `Dates.kt:36`
 * records — every screen showing `updated_at` lands in that band the moment you change something
 * and look at it. The hour is the same band one unit up: "an hour" runs to two hours, because
 * `hours` truncates and 90–119 minutes would otherwise read "1 hours".
 *
 * Day granularity is by CALENDAR day in the reader's own zone, not by 24-hour multiples: 23:00
 * last night is "yesterday" at 09:00 today.
 */
export function formatRelative(iso: string | null | undefined, now: Date = new Date()): string {
  if (iso == null || iso === '') return 'never'
  const then = new Date(iso)
  if (Number.isNaN(then.getTime())) return 'never'
  const past = then.getTime() <= now.getTime()
  const ms = Math.abs(now.getTime() - then.getTime())
  const minutes = Math.floor(ms / 60_000)
  const hours = Math.floor(ms / 3_600_000)

  let phrase: string
  if (ms < 45_000) return 'just now'
  else if (ms < 120_000) phrase = 'a minute'
  else if (ms < 45 * 60_000) phrase = `${minutes} minutes`
  else if (ms < 120 * 60_000) phrase = 'an hour'
  else if (ms < 22 * 3_600_000) phrase = `${hours} hours`
  else {
    const days = calendarDays(then, now, past)
    if (days < 1) phrase = `${hours} hours`
    else if (days === 1) return past ? 'yesterday' : 'tomorrow'
    else if (days < 7) phrase = `${days} days`
    else return formatDate(iso, now)
  }
  return past ? `${phrase} ago` : `in ${phrase}`
}

/**
 * "4 Mar", or "4 Mar 2025" when the year is not this one: the year is noise on the ninety-odd
 * percent of dates on these screens that are from the last few months, and load-bearing on the
 * rest. `Dates.kt::formatDate`.
 */
export function formatDate(iso: string | null | undefined, now: Date = new Date()): string {
  if (iso == null || iso === '') return 'never'
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return 'never'
  const dayMonth = `${d.getDate()} ${MONTHS[d.getMonth()]}`
  return d.getFullYear() === now.getFullYear() ? dayMonth : `${dayMonth} ${d.getFullYear()}`
}

/**
 * "1 Mar, 09:41": `formatDate` with the 24-hour local time, the app's `formatDateTime` word for
 * word. For rows that differ only by the minute -- two sign-ins from one browser on one day.
 */
export function formatDayTime(iso: string, now: Date = new Date()): string {
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return 'never'
  const hh = String(d.getHours()).padStart(2, '0')
  const mm = String(d.getMinutes()).padStart(2, '0')
  return `${formatDate(iso, now)}, ${hh}:${mm}`
}

/** Whole days between two instants by calendar date in the reader's zone, never by 86 400 000. */
function calendarDays(a: Date, b: Date, past: boolean): number {
  const day = (d: Date) =>
    Math.floor(new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime() / 86_400_000)
  return past ? day(b) - day(a) : day(a) - day(b)
}
