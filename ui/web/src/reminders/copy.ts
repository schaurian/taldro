import type { MaintenanceUnit, ReminderSettings } from '@/api/types'
import { formatDay } from '@/routes/receipts/warranty'

/** Calendar dates as the API sends them, `YYYY-MM-DD`, compared and moved in UTC. */
export function todayIso(now: Date = new Date()): string {
  return now.toISOString().slice(0, 10)
}

export function addDays(iso: string, days: number): string {
  const d = new Date(`${iso}T00:00:00Z`)
  d.setUTCDate(d.getUTCDate() + days)
  return d.toISOString().slice(0, 10)
}

/**
 * A reminder date for reading, through the item page's own formatter (`4 Mar`, `15 Mar 2024`),
 * so the Reminders card and the Purchase section above it print a date the same way.
 */
export function dayLabel(iso: string): string {
  return formatDay(iso)
}

const UNIT_WORD: Record<MaintenanceUnit, [string, string]> = {
  day: ['day', 'days'],
  week: ['week', 'weeks'],
  month: ['month', 'months'],
  year: ['year', 'years'],
}

/** `Every day`, `Every 6 months`. */
export function intervalLabel(every: number, unit: MaintenanceUnit): string {
  const [one, many] = UNIT_WORD[unit]
  return every === 1 ? `Every ${one}` : `Every ${every} ${many}`
}

/** `Due today`, `Overdue since 1 Mar 2027`, `Due 1 Mar 2027`. */
export function dueLabel(nextDue: string, today: string): string {
  if (nextDue === today) return 'Due today'
  if (nextDue < today) return `Overdue since ${dayLabel(nextDue)}`
  return `Due ${dayLabel(nextDue)}`
}

/** Whether a reminder can reach the account at all: a channel the server offers and it set up. */
export function hasChannel(s: ReminderSettings): boolean {
  const offered = new Set(s.available_channels)
  return (
    (s.email && offered.has('email')) ||
    (s.ntfy_server != null && offered.has('ntfy')) ||
    (s.webhook_url != null && offered.has('webhook'))
  )
}

/**
 * The one sentence the item's Reminders card says about its warranty: when the reminder goes,
 * or why it will not. `null` when the item has no warranty date to remind about.
 */
export function warrantyLine(
  until: string | null | undefined,
  s: ReminderSettings | undefined,
  today: string,
): string | null {
  if (until == null || s === undefined) return null
  if (until < today) return `The warranty ended on ${dayLabel(until)}.`
  if (s.available_channels.length === 0) return 'This server sends no reminders.'
  if (!s.warranty) return 'Warranty reminders are off. Turn them on under Account → Reminders.'
  if (!hasChannel(s)) {
    return 'Warranty reminders are on, but no channel is set up under Account → Reminders.'
  }
  const remindOn = addDays(until, -s.warranty_days)
  if (remindOn <= today) {
    return `The warranty ends on ${dayLabel(until)}; the reminder goes out with the next daily digest.`
  }
  return `You will be reminded on ${dayLabel(remindOn)}, ${s.warranty_days} days before the warranty ends on ${dayLabel(until)}.`
}
