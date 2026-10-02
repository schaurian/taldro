import { describe, expect, it } from 'vitest'

import { photoAlt } from './photoAlt'

describe('photoAlt', () => {
  it('names the new item’s photo after the name typed so far', () => {
    // Mutation: return the fallback unconditionally -> the first assertion fails.
    expect(photoAlt('  Cordless drill ')).toBe('Cordless drill')
  })

  it('never leaves the photo unnamed before a name is typed', () => {
    // Mutation: return `typed` even when empty -> this fails on ''.
    expect(photoAlt('')).toBe('Photo of the new item')
    expect(photoAlt('   ')).toBe('Photo of the new item')
  })
})
