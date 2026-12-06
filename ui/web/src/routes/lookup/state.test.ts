import { describe, expect, it } from 'vitest'

import { lookupStateIcon, lookupStateLabel, notRecordedCopy, stripHeading } from './state'

describe('the sheet copy table, ported (rows R1, R3, R7)', () => {
  it('names every state the app names', () => {
    expect(lookupStateLabel('here')).toBe('In this inventory')
    expect(lookupStateLabel('trashed')).toBe('In the trash')
    expect(lookupStateLabel('elsewhere')).toBe('In another inventory')
    expect(lookupStateLabel({ several: 3 })).toBe('Found in 3 inventories')
    expect(lookupStateLabel('unknown')).toBe('This tag is not used yet')
    expect(lookupStateLabel('retired')).toBe('That number is retired')
    expect(lookupStateLabel('failed')).toBe('Could not read that tag')
  })

  it('keeps the two not-recorded sentences apart', () => {
    // One is about an item whose place is simply unknown to this screen; the other is about an
    // item whose place is gone for good. Saying either in place of the other is a lie.
    expect(notRecordedCopy(true)).toBe('Where it was is no longer recorded.')
    expect(notRecordedCopy(false)).toBe('Location not recorded')
  })

  it('heads the strip with what it is showing', () => {
    expect(stripHeading(7, null)).toBe('Inside this — 7')
    expect(stripHeading(0, 'Garage')).toBe('Also in Garage')
    expect(stripHeading(0, null)).toBe('Also at the top level')
  })

  it('shows what is inside a box even when the box has a parent', () => {
    // A box's own contents win over its siblings: `stripAround` branches on `childCount` first.
    expect(stripHeading(3, 'Garage')).toBe('Inside this — 3')
  })
})

describe('the state line glyph (spec section 5: an icon AND words)', () => {
  it('is the success, warning, error or info glyph the state means', () => {
    expect(lookupStateIcon('here')).toBe('circle-check')
    expect(lookupStateIcon('trashed')).toBe('triangle-alert')
    expect(lookupStateIcon('failed')).toBe('circle-alert')
    for (const s of ['elsewhere', 'unknown', 'retired', { several: 2 }] as const) {
      expect(lookupStateIcon(s)).toBe('info')
    }
  })
})
