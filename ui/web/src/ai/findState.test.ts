import { describe, expect, it } from 'vitest'

import { FIND_MAYBE, FIND_NONE_TITLE, FIND_WORDS_NOTE, findNoneBody, findSure } from '@/ai/copy'
import { findState } from '@/ai/findState'

import { findAnswer, findCandidate } from '../../test/fixtures'

describe('findState', () => {
  /**
   * `sure`: one item is named and the rest are behind "Not it?". The API decided this -- the
   * client never recomputes a threshold, because the two would drift and only one of them was
   * measured.
   * Mutation: `kind: 'sure'` when `candidates.length === 1` instead of when `answer.sure` ->
   * the second case below (one candidate, not sure) becomes 'sure' and fails.
   */
  it('names the one it is sure of, and keeps the rest behind Not it?', () => {
    const drill = findCandidate({ name: 'Bohrmaschine', score: 0.93 })
    const saw = findCandidate({ name: 'Handsaege', score: 0.84 })
    const s = findState(findAnswer({ sure: true, candidates: [drill, saw] }))
    expect(s.kind).toBe('sure')
    if (s.kind !== 'sure') throw new Error('narrow')
    expect(s.best).toBe(drill)
    expect(s.others).toEqual([saw])
    expect(s.heading).toBe(findSure('Bohrmaschine'))
  })

  it('offers one unsure candidate as a maybe and not as a claim', () => {
    const s = findState(
      findAnswer({ sure: false, candidates: [findCandidate({ name: 'Regal A' })] }),
    )
    expect(s.kind).toBe('maybe')
    if (s.kind !== 'maybe') throw new Error('narrow')
    expect(s.heading).toBe(FIND_MAYBE)
    expect(s.candidates).toHaveLength(1)
  })

  /**
   * The API's order is the answer's order: `candidates` is best first and the `score` that
   * decided it is comparable inside one answer only. A client that re-ranked -- by name, by
   * number, by anything -- would be a second ranking nobody measured, over a number it is not
   * allowed to compare.
   * Mutation: `candidates: [...answer.candidates].reverse()` -> this fails.
   */
  it('keeps the order the API ranked them in', () => {
    const a = findCandidate({ name: 'Regal A', score: 0.71 })
    const b = findCandidate({ name: 'Regal B', score: 0.66 })
    const c = findCandidate({ name: 'Regal C', score: 0.61 })
    const s = findState(findAnswer({ sure: false, candidates: [a, b, c] }))
    if (s.kind !== 'maybe') throw new Error('narrow')
    expect(s.candidates.map((x) => x.name)).toEqual(['Regal A', 'Regal B', 'Regal C'])
    // And under a sure answer the others keep it too, minus the one that was named.
    const sure = findState(findAnswer({ sure: true, candidates: [a, b, c] }))
    if (sure.kind !== 'sure') throw new Error('narrow')
    expect(sure.others.map((x) => x.name)).toEqual(['Regal B', 'Regal C'])
  })

  /**
   * The word path says so, because it changes what the list means: no embeddings, so this is a
   * word match and not a judgement about the picture.
   * Mutation: return `note: null` for `matched: 'words'` -> this fails.
   */
  it('says when the server matched on words alone', () => {
    const s = findState(
      findAnswer({ sure: false, matched: 'words', candidates: [findCandidate()] }),
    )
    if (s.kind !== 'maybe') throw new Error('narrow')
    expect(s.note).toBe(FIND_WORDS_NOTE)
    const m = findState(
      findAnswer({ sure: false, matched: 'meaning', candidates: [findCandidate()] }),
    )
    if (m.kind !== 'maybe') throw new Error('narrow')
    expect(m.note).toBeNull()
  })

  /**
   * Nothing near: the drafted NAME is what the body says, because "nothing matches" without
   * naming what was looked for tells the person nothing about whether the photograph worked.
   */
  it('names what it looked for when nothing is near', () => {
    const s = findState(
      findAnswer({ sure: false, candidates: [], draft: { name: 'Espressomaschine' } }),
    )
    expect(s.kind).toBe('none')
    if (s.kind !== 'none') throw new Error('narrow')
    expect(s.heading).toBe(FIND_NONE_TITLE)
    expect(s.body).toBe(findNoneBody('Espressomaschine'))
  })

  /**
   * `sure` with no candidates cannot happen -- the API answers `sure: false` for an empty list
   * -- and if it ever does, the honest reading is "nothing", not a claim about an item that is
   * not there.
   */
  it('trusts the list over the flag when they disagree', () => {
    expect(findState(findAnswer({ sure: true, candidates: [] })).kind).toBe('none')
  })
})
