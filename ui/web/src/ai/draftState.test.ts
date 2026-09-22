import { describe, expect, it } from 'vitest'

import { acceptTag, applyDraft, cleared, draftedMark, edited } from '@/ai/draftState'
import type { DraftState } from '@/ai/draftState'
import type { ItemForm } from '@/api/patch'
import type { AiDraft } from '@/api/types'

const EMPTY_FORM: ItemForm = {
  name: '',
  description: '',
  quantity: 1,
  tags: [],
  properties: {},
  parentId: null,
  image: undefined,
  number: '',
}

const DRAFT: AiDraft = {
  name: 'Cordless drill',
  description: 'An 18 V cordless drill.',
  properties: { brand: 'Bosch', colour: 'blue' },
  tags: ['tool', 'power'],
  serial: 'SN-4711',
  barcode: '4006381333931',
  confidence: 0.82,
  from_image: ['name', 'serial'],
  model: 'fake-vision',
  generic: false,
}

function fresh(over: Partial<ItemForm> = {}): DraftState {
  return { form: { ...EMPTY_FORM, ...over }, marks: new Set<string>(), suggested: [] }
}

describe('applyDraft', () => {
  /**
   * The happy path, and the whole shape of the feature: the two text fields fill, the properties
   * merge, the visible serial and barcode land in the properties editor beside them, and every
   * one of them is marked. The tags are NOT applied -- they are offered.
   * Mutation: add `form.tags = [...draft.tags]` -> the `tags` assertion fails.
   */
  it('fills an empty form and marks everything it filled', () => {
    const next = applyDraft(fresh(), DRAFT)
    expect(next.form.name).toBe('Cordless drill')
    expect(next.form.description).toBe('An 18 V cordless drill.')
    expect(next.form.properties).toEqual({
      brand: 'Bosch',
      colour: 'blue',
      serial: 'SN-4711',
      barcode: '4006381333931',
    })
    expect(next.form.tags).toEqual([])
    expect(next.suggested).toEqual(['tool', 'power'])
    expect([...next.marks].sort()).toEqual([
      'description',
      'name',
      'properties.barcode',
      'properties.brand',
      'properties.colour',
      'properties.serial',
    ])
  })

  /**
   * A guess never proposes a place, never invents a quantity, never claims a number and never
   * replaces the photograph it was made from. The number in particular shares the tag namespace:
   * a drafted one could take a label off something in the trash.
   * Mutation: set `form.parentId = null` unconditionally inside `applyDraft` -> the `parentId`
   * assertion fails for the shelf this form was opened inside.
   */
  it('proposes no place, no quantity, no number and no photo', () => {
    const inside = fresh({
      parentId: 'ffffffff-ffff-7fff-8fff-ffffffffffff',
      quantity: 6,
      number: '000-042',
      image: { base64: 'QUJD', mime: 'image/jpeg' },
    })
    const next = applyDraft(inside, DRAFT)
    expect(next.form.parentId).toBe('ffffffff-ffff-7fff-8fff-ffffffffffff')
    expect(next.form.quantity).toBe(6)
    expect(next.form.number).toBe('000-042')
    expect(next.form.image).toEqual({ base64: 'QUJD', mime: 'image/jpeg' })
  })

  /**
   * What a person typed survives a draft. This is the rule that makes the automatic draft safe
   * to fire on a form somebody is already halfway through: a name that was typed is never
   * replaced, and a property key that was typed keeps its value.
   * Mutation: drop the `replaceable` guard -> the `name` assertion reads 'Cordless drill'.
   */
  it('never overwrites what a person typed, and never marks it', () => {
    const typed = fresh({ name: 'The good drill', properties: { colour: 'red' } })
    const next = applyDraft(typed, DRAFT)
    expect(next.form.name).toBe('The good drill')
    expect(next.form.properties['colour']).toBe('red')
    expect(next.marks.has('name')).toBe(false)
    expect(next.marks.has('properties.colour')).toBe(false)
    // And what it did fill is still filled and still marked.
    expect(next.form.description).toBe('An 18 V cordless drill.')
    expect(next.marks.has('description')).toBe(true)
  })

  /**
   * A retry -- the manual action after a first draft -- may replace a value that is still
   * marked, because nobody has confirmed it. "Still marked" is exactly "not yet a person's".
   * Mutation: treat every non-empty value as untouchable -> the second `name` assertion fails.
   */
  it('replaces a value that is still only drafted', () => {
    const first = applyDraft(fresh(), DRAFT)
    const second = applyDraft(first, { ...DRAFT, name: 'Impact driver' })
    expect(second.form.name).toBe('Impact driver')
    expect(second.marks.has('name')).toBe(true)
  })

  /** A draft with nothing to say about a field leaves it alone rather than blanking it. */
  it('ignores an empty field of the draft', () => {
    const next = applyDraft(fresh({ description: '' }), {
      ...DRAFT,
      description: '   ',
      properties: {},
    })
    expect(next.form.description).toBe('')
    expect(next.marks.has('description')).toBe(false)
  })

  /** A tag already in the editor is not offered a second time. */
  it('offers only the suggestions that are not already tags', () => {
    const next = applyDraft(fresh({ tags: ['tool'] }), DRAFT)
    expect(next.suggested).toEqual(['power'])
  })
})

describe('edited', () => {
  /**
   * Editing a field clears its mark, and clears ONLY its mark. That is what makes "drafted" mean
   * "nobody has looked at this yet" rather than "a machine touched this once".
   * Mutation: return `state.marks` unchanged -> the first `has('name')` assertion fails.
   */
  it('clears the mark of the field that changed and of no other', () => {
    const drafted = applyDraft(fresh(), DRAFT)
    const typed = edited(drafted, { ...drafted.form, name: 'The good drill' })
    expect(typed.marks.has('name')).toBe(false)
    expect(typed.marks.has('description')).toBe(true)
    expect(typed.marks.has('properties.brand')).toBe(true)
  })

  it('clears a property mark when its value is edited, renamed or removed', () => {
    const drafted = applyDraft(fresh(), DRAFT)

    const changed = edited(drafted, {
      ...drafted.form,
      properties: { ...drafted.form.properties, brand: 'Makita' },
    })
    expect(changed.marks.has('properties.brand')).toBe(false)
    expect(changed.marks.has('properties.colour')).toBe(true)

    const withoutBrand = { ...drafted.form.properties }
    delete withoutBrand['brand']
    const removed = edited(drafted, { ...drafted.form, properties: withoutBrand })
    expect(removed.marks.has('properties.brand')).toBe(false)
    expect(removed.marks.has('properties.colour')).toBe(true)
  })

  it('leaves every mark alone when nothing changed', () => {
    const drafted = applyDraft(fresh(), DRAFT)
    const same = edited(drafted, { ...drafted.form })
    expect([...same.marks].sort()).toEqual([...drafted.marks].sort())
  })
})

describe('acceptTag', () => {
  /**
   * Accepting a suggestion is the person's act, so the tag lands in the editor unmarked: a
   * "drafted" badge on a tag somebody deliberately clicked would say the opposite of the truth.
   * Mutation: add `'tags'` to the marks here -> the `marks.size` assertion fails.
   */
  it('moves one suggestion into the tag editor, unmarked', () => {
    const drafted = applyDraft(fresh(), DRAFT)
    const before = drafted.marks.size
    const next = acceptTag(drafted, 'power')
    expect(next.form.tags).toEqual(['power'])
    expect(next.suggested).toEqual(['tool'])
    expect(next.marks.size).toBe(before)
  })

  it('does not add a tag the editor already holds', () => {
    const state = { ...fresh({ tags: ['power'] }), suggested: ['power'] }
    const next = acceptTag(state, 'power')
    expect(next.form.tags).toEqual(['power'])
    expect(next.suggested).toEqual([])
  })
})

describe('draftedMark', () => {
  it('is the word, in the slot, for a marked field and nothing for an unmarked one', () => {
    const marks = new Set(['name'])
    expect(draftedMark(marks, 'name')).toEqual({ description: 'drafted' })
    expect(draftedMark(marks, 'description')).toEqual({})
  })
})

describe('cleared', () => {
  /**
   * The mark of the dismissed field goes and no other mark moves: one chip clears one field.
   * The other half of the rule -- the VALUE goes too -- cannot be asserted here, because
   * `DraftState.marks` is all this function can reach; `NewPage.test.tsx` asserts the pair on
   * the real form, which is where the two halves are wired together.
   * Mutation: `return state` -> the second assertion fails.
   */
  it('forgets that a cleared field was ever drafted', () => {
    const s = applyDraft(fresh(), DRAFT)
    expect(s.marks.has('name')).toBe(true)
    const after = cleared(s, 'name')
    expect(after.marks.has('name')).toBe(false)
    expect(after.marks.has('description')).toBe(true)
    expect(after.marks.has('properties.brand')).toBe(true)
  })

  it('leaves the form and the suggestions exactly as they were', () => {
    const s = applyDraft(fresh(), DRAFT)
    const after = cleared(s, 'name')
    expect(after.form).toBe(s.form)
    expect(after.suggested).toEqual(s.suggested)
  })

  it('is a no-op for a field that was never drafted', () => {
    const s = applyDraft(fresh(), DRAFT)
    expect([...cleared(s, 'quantity').marks].sort()).toEqual([...s.marks].sort())
  })
})
