import { formatDate } from '@/lib/format'

/**
 * Warranty ends (#377, Decided question 12): the same calendar date `months` later, the day
 * clamped to the target month's length -- the server's `plan::period::add_months` rule on a date.
 *
 * Pure integer arithmetic on `YYYY-MM-DD`, never a `Date`: a `Date` is an instant, and parsing
 * a bare date and printing it in the reader's zone moves it by a day west of Greenwich.
 *
 * The clients compute only the `default` case -- a date set on the review or on the purchase
 * form, with the inventory's default term. A term printed on the document arrives computed by
 * the server as `{ until, source: 'document' }`.
 */

function daysIn(year: number, month: number): number {
  if (month === 2) {
    const leap = (year % 4 === 0 && year % 100 !== 0) || year % 400 === 0
    return leap ? 29 : 28
  }
  return [4, 6, 9, 11].includes(month) ? 30 : 31
}

const pad = (n: number, w: number): string => String(n).padStart(w, '0')

/** `on` + `months`, the day clamped. `on` must be `YYYY-MM-DD`. */
export function warrantyEnd(on: string, months: number): string {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(on)
  if (m === null) throw new Error(`not a date: ${on}`)
  const [y, mo, d] = [Number(m[1]), Number(m[2]), Number(m[3])]
  const total = y * 12 + (mo - 1) + months
  const year = Math.floor(total / 12)
  const month = (total % 12) + 1
  const day = Math.min(d, daysIn(year, month))
  return `${pad(year, 4)}-${pad(month, 2)}-${pad(day, 2)}`
}

/** The default warranty for a purchase date, or none without a date or with a default of 0. */
export function defaultWarranty(
  on: string | null,
  months: number,
): { until: string; source: 'default' } | null {
  if (on === null || on === '' || months <= 0) return null
  return { until: warrantyEnd(on, months), source: 'default' }
}

/**
 * A bare `YYYY-MM-DD` for reading, through the app's own date formatter. Read at local noon: a
 * bare date parsed as UTC midnight is the day before anywhere west of Greenwich.
 */
export function formatDay(on: string): string {
  return formatDate(`${on}T12:00:00`)
}
