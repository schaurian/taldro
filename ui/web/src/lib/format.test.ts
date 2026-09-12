import { describe, expect, it } from 'vitest'

import { formatDateTime } from './format'

describe('formatDateTime', () => {
  it('formats an ISO timestamp', () => {
    expect(formatDateTime('2026-02-01T09:00:00Z')).toMatch(/2026/)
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
