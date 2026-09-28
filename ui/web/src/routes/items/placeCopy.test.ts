import { describe, expect, it } from 'vitest'

import {
  PLACE_CHANGE,
  PLACE_LABEL,
  PLACE_NEWEST,
  PLACE_PICK_CONFIRM,
  PLACE_PICK_SEARCH,
  PLACE_PICK_TITLE,
  PLACE_TOP,
  PLACE_WORDS,
  placeLikes,
  placePath,
  placeReason,
  placeTopLikes,
} from './placeCopy'

describe('placeCopy — THE table of #374', () => {
  it('says exactly what the plan’s Exact copy table says', () => {
    expect(PLACE_LABEL).toBe('Goes in')
    expect(PLACE_TOP).toBe('Top level')
    expect(PLACE_CHANGE).toBe('Change')
    expect(PLACE_NEWEST).toBe('The newest box in this inventory')
    expect(PLACE_PICK_TITLE).toBe('Where does it go?')
    expect(PLACE_PICK_SEARCH).toBe('Search for the destination')
    expect(PLACE_PICK_CONFIRM).toBe('Put it here')
  })

  it('counts the likes, and says All when every one of them agrees', () => {
    expect(placeLikes(7, 8)).toBe('7 of the 8 things most like this are in it')
    expect(placeLikes(2, 3)).toBe('2 of the 3 things most like this are in it')
    expect(placeLikes(3, 4)).toBe('3 of the 4 things most like this are in it')
    expect(placeLikes(3, 3)).toBe('All 3 things most like this are in it')
    expect(placeTopLikes(2, 3)).toBe('2 of the 3 things most like this are not in a box')
    expect(placeTopLikes(3, 4)).toBe('3 of the 4 things most like this are not in a box')
    expect(placeTopLikes(4, 4)).toBe('All 4 things most like this are not in a box')
  })

  /**
   * #414: the nearest thing alone can decide, so the API answers `likes: 1, of: 2`.
   * Mutation: drop the `likes === 1` line in `placeLikes` -> "1 of the 2 things ..." fails here.
   */
  it('says one like in the singular', () => {
    expect(placeLikes(1, 2)).toBe('The thing most like this is in it')
    expect(placeTopLikes(1, 2)).toBe('The thing most like this is not in a box')
  })

  it('names the rule that chose the place', () => {
    const box = { id: 'b', name: 'Video cables', number: null, path: [] }
    expect(placeReason({ rule: 'likes', place: box, likes: 7, of: 8 })).toBe(placeLikes(7, 8))
    expect(placeReason({ rule: 'top', place: null, likes: 2, of: 3 })).toBe(placeTopLikes(2, 3))
    expect(placeReason({ rule: 'newest', place: box, likes: 0, of: 0 })).toBe(PLACE_NEWEST)
  })

  it('joins a path root first', () => {
    expect(placePath([])).toBe('')
    expect(
      placePath([
        { id: 'g', name: 'Garage' },
        { id: 's', name: 'Shelf 2' },
      ]),
    ).toBe('Garage › Shelf 2')
  })

  /**
   * The naming rule of 2026-09-22: "AI" is for controls that spend. A placement spends nothing.
   * Mutation (MW4): `PLACE_LABEL = 'AI: goes in'` -> this fails naming it.
   */
  it('nothing about placement says AI', () => {
    for (const words of PLACE_WORDS) expect(words).not.toMatch(/\bAI\b/)
    expect(PLACE_WORDS).toContain(PLACE_LABEL)
  })
})
