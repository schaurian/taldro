import { describe, expect, it } from 'vitest'

import { dupMatch } from '../../../test/fixtures'
import { addCount, duplicateProbe, probeKey, visibleMatches } from './duplicateState'

const FORM = { name: 'Bohrmaschine', description: '', properties: {}, tags: [], number: '' }

describe('duplicateProbe', () => {
  it('asks nothing for a short name alone', () => {
    expect(duplicateProbe({ ...FORM, name: ' Bo ' })).toBeNull()
  })

  it('asks for a short name with a tag', () => {
    expect(duplicateProbe({ ...FORM, name: 'Bo', tags: ['shelf-b-3'] })).toEqual({
      name: 'Bo',
      description: '',
      properties: {},
      tags: ['shelf-b-3'],
    })
  })

  it('the number joins the tags, trimmed', () => {
    expect(duplicateProbe({ ...FORM, name: '', tags: ['a'], number: ' 000-042 ' })?.tags).toEqual([
      'a',
      '000-042',
    ])
    expect(duplicateProbe({ ...FORM, name: '', number: '000-042' })?.tags).toEqual(['000-042'])
  })

  it('trims the words', () => {
    expect(duplicateProbe({ ...FORM, name: '  Bohrmaschine ', description: ' rot ' })).toEqual({
      name: 'Bohrmaschine',
      description: 'rot',
      properties: {},
      tags: [],
    })
  })
})

describe('visibleMatches', () => {
  const asked = probeKey({ name: 'Bohrmaschine', description: '', properties: {}, tags: [] })
  const drill = dupMatch('name')
  const other = dupMatch('meaning', { id: '33333333-3333-7333-8333-000000000043', name: 'Akku' })

  /** Decided question 10. Mutation (MW3): ignore `answer.for` -> the stale rows show. */
  it('an answer to other words shows nothing', () => {
    const now = probeKey({ name: 'Bohrmaschinen', description: '', properties: {}, tags: [] })
    expect(visibleMatches({ for: asked, matches: [drill] }, now, new Set())).toEqual([])
    expect(visibleMatches({ for: asked, matches: [drill] }, asked, new Set())).toEqual([drill])
  })

  it('a dismissed row drops and the others stay', () => {
    expect(
      visibleMatches({ for: asked, matches: [drill, other] }, asked, new Set([drill.id])),
    ).toEqual([other])
  })

  it('no answer shows nothing', () => {
    expect(visibleMatches(undefined, asked, new Set())).toEqual([])
  })
})

describe('addCount', () => {
  it('is the form quantity when the API offers Add and there is some', () => {
    expect(addCount(dupMatch('name'), 3)).toBe(3)
  })

  it('is null without the offer', () => {
    expect(addCount(dupMatch('name', { add_offer: false }), 3)).toBeNull()
  })

  it('is null for a quantity of 0', () => {
    expect(addCount(dupMatch('name'), 0)).toBeNull()
  })
})
