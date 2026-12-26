import { describe, expect, it } from 'vitest'

import type { ReminderSettings } from '@/api/types'

import { addDays, dueLabel, hasChannel, intervalLabel, warrantyLine } from './copy'

function settings(over: Partial<ReminderSettings> = {}): ReminderSettings {
  return {
    warranty: true,
    warranty_days: 30,
    maintenance: true,
    email: true,
    ntfy_server: null,
    ntfy_topic: null,
    webhook_url: null,
    available_channels: ['email', 'ntfy', 'webhook'],
    send_hour_utc: 7,
    ...over,
  }
}

describe('reminder copy', () => {
  it('moves calendar days across month and year ends', () => {
    expect(addDays('2026-12-25', 10)).toBe('2027-01-04')
    expect(addDays('2027-03-01', -1)).toBe('2027-02-28')
  })

  it('says the interval the way a person would', () => {
    expect(intervalLabel(1, 'day')).toBe('Every day')
    expect(intervalLabel(6, 'month')).toBe('Every 6 months')
    expect(intervalLabel(2, 'week')).toBe('Every 2 weeks')
  })

  /** Mutation: swap `<` for `<=` in `dueLabel` -> "Due today" reads "Overdue since". */
  it('tells due today, overdue and later apart', () => {
    expect(dueLabel('2026-12-25', '2026-12-25')).toBe('Due today')
    expect(dueLabel('2026-12-01', '2026-12-25')).toMatch(/^Overdue since /)
    expect(dueLabel('2027-01-25', '2026-12-25')).toMatch(/^Due /)
  })

  /** Mutation: drop the `offered.has` checks -> an email the server cannot send counts. */
  it('counts a channel only when the server offers it', () => {
    expect(hasChannel(settings())).toBe(true)
    expect(hasChannel(settings({ available_channels: ['ntfy'] }))).toBe(false)
    expect(hasChannel(settings({ email: false, webhook_url: 'https://x' }))).toBe(true)
  })

  /**
   * Mutation: compute the reminder date as `until + days` -> "You will be reminded on" names a
   * day after the warranty ended.
   */
  it('names the day the warranty reminder goes, or why it will not', () => {
    const today = '2026-12-25'
    expect(warrantyLine(null, settings(), today)).toBeNull()
    expect(warrantyLine('2027-06-30', settings(), today)).toMatch(
      /^You will be reminded on .*31 May 2027|^You will be reminded on .*May 31, 2027/,
    )
    expect(warrantyLine('2027-01-10', settings(), today)).toMatch(/next daily digest/)
    expect(warrantyLine('2026-12-01', settings(), today)).toMatch(/^The warranty ended/)
    expect(warrantyLine('2027-06-30', settings({ warranty: false }), today)).toMatch(/are off/)
    expect(warrantyLine('2027-06-30', settings({ email: false }), today)).toMatch(/no channel/)
    expect(warrantyLine('2027-06-30', settings({ available_channels: [] }), today)).toMatch(
      /sends no reminders/,
    )
  })
})
