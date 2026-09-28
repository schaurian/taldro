import { describe, expect, it } from 'vitest'

import { placementAnswer, placementBox } from '../../../test/fixtures'
import { applySuggestion, choose, initialPlace, placementBody } from './place'

const PARENT = '33333333-3333-7333-8333-000000000042'

describe('place', () => {
  it('an open form starts at the top level and may be told where to go', () => {
    for (const p of [initialPlace(), initialPlace('root')]) {
      expect(p).toEqual({
        parentId: null,
        name: null,
        path: [],
        reason: null,
        pinned: false,
        fixed: false,
      })
    }
  })

  it('a suggestion fills an open place, with its path and its reason', () => {
    const p = applySuggestion(initialPlace(), placementAnswer())
    expect(p.parentId).toBe(placementBox().id)
    expect(p.name).toBe('Video cables')
    expect(p.path).toEqual(placementBox().path)
    expect(p.reason).toBe('7 of the 8 things most like this are in it')
    expect(p.pinned).toBe(false)
  })

  it('a top-level suggestion names no box', () => {
    const p = applySuggestion(
      initialPlace(),
      placementAnswer({ rule: 'top', place: null, likes: 2, of: 3 }),
    )
    expect(p.parentId).toBeNull()
    expect(p.name).toBeNull()
    expect(p.reason).toBe('2 of the 3 things most like this are not in a box')
  })

  it('no answer, or no box in the inventory, leaves the place as it is', () => {
    const open = initialPlace()
    expect(applySuggestion(open, undefined)).toBe(open)
    expect(applySuggestion(open, { suggestion: null })).toBe(open)
  })

  /**
   * "New item here" inside a box is a choice the person already made.
   * Mutation (MW1, MUST-RUN): `pinned: false` in `initialPlace` for a given parent ->
   * `applySuggestion` fills the box and the parentId assertion fails. `pinned` is the only thing
   * `applySuggestion` reads to decide, and the page asks nothing only because of it.
   */
  it('a place the form opened with is never replaced', () => {
    const given = initialPlace(PARENT)
    expect(given).toMatchObject({ parentId: PARENT, pinned: true, fixed: true })
    expect(applySuggestion(given, placementAnswer()).parentId).toBe(PARENT)
  })

  /**
   * Mutation (MW2, MUST-RUN): `choose` keeps `pinned: p.pinned` -> the later suggestion puts the
   * box back and the first parentId assertion fails. Nothing but `choose` ever pins an open place.
   */
  it('a place picked in the form is never replaced', () => {
    const suggested = applySuggestion(initialPlace(), placementAnswer())
    const top = choose(suggested, null, null)
    expect(applySuggestion(top, placementAnswer()).parentId).toBeNull()
    const shelf = choose(suggested, 'shelf-id', 'Shelf')
    expect(applySuggestion(shelf, placementAnswer())).toMatchObject({
      parentId: 'shelf-id',
      name: 'Shelf',
      reason: null,
      pinned: true,
    })
  })

  it('asks nothing for fewer than three characters, and sends the words as the form holds them', () => {
    expect(placementBody({ name: 'TV', description: '', properties: {} })).toBeNull()
    expect(placementBody({ name: ' ', description: 'ab', properties: {} })).toBeNull()
    expect(
      placementBody({ name: ' HDMI ', description: '2 m ', properties: { brand: 'Belkin' } }),
    ).toEqual({ name: 'HDMI', description: '2 m', properties: { brand: 'Belkin' } })
  })
})
