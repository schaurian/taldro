import { describe, expect, it } from 'vitest'

import { banner } from './demoCopy'

describe('banner', () => {
  it('says minutes and AI', () => {
    expect(banner(27, { left: 2, total: 3 })).toBe('Demo · 27 min left · AI: 2 of 3 left')
  })

  it('says less than a minute at one, and leaves AI out without it', () => {
    expect(banner(1, null)).toBe('Demo · less than a minute left')
    expect(banner(2, null)).toBe('Demo · 2 min left')
  })
})
