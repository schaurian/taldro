import { describe, expect, it } from 'vitest'

import { minutesLeft } from './banner'

describe('minutesLeft', () => {
  const end = '2026-10-13T10:30:00Z'
  const at = (iso: string) => Date.parse(iso)

  it('rounds up to whole minutes', () => {
    expect(minutesLeft(end, at('2026-10-13T10:03:00Z'))).toBe(27)
    expect(minutesLeft(end, at('2026-10-13T10:03:50Z'))).toBe(27)
    expect(minutesLeft(end, at('2026-10-13T10:29:59Z'))).toBe(1)
  })

  it('is zero at the end and below it after', () => {
    expect(minutesLeft(end, at('2026-10-13T10:30:00Z'))).toBe(0)
    expect(minutesLeft(end, at('2026-10-13T10:31:30Z'))).toBeLessThan(0)
  })
})
