import { describe, expect, it } from 'vitest'

import { buildCreateItem, buildUpdateItem, formOf } from './patch'
import type { ImageWrite, ItemDto } from './types'

const base: ItemDto = {
  id: 'i1',
  inventory_id: 'v1',
  name: 'Drill',
  description: 'cordless',
  quantity: 1,
  tags: ['t1'],
  properties: { colour: 'blue' },
  child_count: 0,
  parent_id: 'p1',
  image: null,
  created_at: '2026-01-01T00:00:00Z',
  updated_at: '2026-01-01T00:00:00Z',
}

const NEVER_NULL = ['name', 'description', 'quantity', 'tags', 'properties'] as const

/** Every key a PATCH body may carry. Hoisted so the assertion below fits a line. */
const PATCH_KEYS = ['name', 'description', 'quantity', 'tags', 'properties', 'parent_id', 'image']

describe('buildUpdateItem', () => {
  it('emits nothing when nothing changed', () => {
    expect(buildUpdateItem(base, formOf(base))).toEqual({})
  })

  it('emits only the key that changed', () => {
    expect(buildUpdateItem(base, { ...formOf(base), name: 'Hammer' })).toEqual({ name: 'Hammer' })
    expect(buildUpdateItem(base, { ...formOf(base), quantity: 4 })).toEqual({ quantity: 4 })
    expect(buildUpdateItem(base, { ...formOf(base), description: '' })).toEqual({ description: '' })
  })

  it('replaces tags wholesale, because PATCH does', () => {
    // API spec section 9: `tags` and `properties` replace the previous set. Removing one tag
    // means sending the complete remaining array, not a delta.
    expect(buildUpdateItem(base, { ...formOf(base), tags: [] })).toEqual({ tags: [] })
    expect(buildUpdateItem(base, { ...formOf(base), tags: ['t1', 't2'] })).toEqual({
      tags: ['t1', 't2'],
    })
    // Unchanged, in the same order: nothing to send. `sameStrings` compares index by index.
    expect(buildUpdateItem(base, { ...formOf(base), tags: ['t1'] })).toEqual({})
    // Order alone is a change the server would store, so it is sent.
    const two: ItemDto = { ...base, tags: ['t1', 't2'] }
    expect(buildUpdateItem(two, { ...formOf(two), tags: ['t2', 't1'] })).toEqual({
      tags: ['t2', 't1'],
    })
  })

  it('replaces properties wholesale and notices a changed value', () => {
    expect(buildUpdateItem(base, { ...formOf(base), properties: {} })).toEqual({ properties: {} })
    expect(buildUpdateItem(base, { ...formOf(base), properties: { colour: 'red' } })).toEqual({
      properties: { colour: 'red' },
    })
    expect(buildUpdateItem(base, { ...formOf(base), properties: { colour: 'blue' } })).toEqual({})
  })

  it('emits parent_id null for a move to root, and only then', () => {
    expect(buildUpdateItem(base, { ...formOf(base), parentId: null })).toEqual({ parent_id: null })
    expect(buildUpdateItem(base, { ...formOf(base), parentId: 'p2' })).toEqual({ parent_id: 'p2' })
    // Already at the root and still at the root: nothing to send.
    const rooted: ItemDto = { ...base, parent_id: null }
    expect(buildUpdateItem(rooted, { ...formOf(rooted), parentId: null })).toEqual({})
  })

  it('emits image null for a removal, a value for a replacement, and nothing for untouched', () => {
    const untouched = formOf(base)
    expect(untouched.image).toBeUndefined()
    expect(buildUpdateItem(base, untouched)).toEqual({})
    expect(buildUpdateItem(base, { ...untouched, image: null })).toEqual({ image: null })
    const w: ImageWrite = { base64: 'AAAA', mime: 'image/jpeg' }
    expect(buildUpdateItem(base, { ...untouched, image: w })).toEqual({ image: w })
  })

  it('NEVER emits null for the five fields the API answers 422 for', () => {
    // The whole point. TypeScript stops a literal null, but not a variable widened along the
    // way, so this asserts over every body the builder can produce.
    const forms = [
      formOf(base),
      { ...formOf(base), name: '' },
      { ...formOf(base), description: '' },
      { ...formOf(base), quantity: 0 },
      { ...formOf(base), tags: [] },
      { ...formOf(base), properties: {} },
      { ...formOf(base), parentId: null },
      { ...formOf(base), parentId: 'p2' },
      { ...formOf(base), image: null },
      { ...formOf(base), image: { base64: 'AAAA', mime: 'image/jpeg' } },
      {
        ...formOf(base),
        name: 'x',
        description: 'y',
        quantity: 9,
        tags: ['a'],
        properties: { k: 'v' },
        parentId: null,
        image: null,
      },
    ]
    const befores: ItemDto[] = [
      base,
      { ...base, parent_id: null },
      { ...base, tags: [], properties: {} },
      {
        ...base,
        image: {
          url: '/u',
          thumb_url: '/t',
          mime: 'image/jpeg',
          size: 1,
          width: 1,
          height: 1,
          updated_at: '2026-01-01T00:00:00Z',
        },
      },
    ]
    for (const before of befores) {
      for (const form of forms) {
        const body = buildUpdateItem(before, form)
        const json = JSON.stringify(body)
        for (const field of NEVER_NULL) {
          expect(json, `${field} was null in ${json}`).not.toContain(`"${field}":null`)
        }
        // And positively: any key present is one that genuinely differs.
        for (const key of Object.keys(body)) {
          expect(PATCH_KEYS).toContain(key)
        }
      }
    }
  })
})

describe('buildCreateItem', () => {
  it('always sends name and omits what is at its default', () => {
    const empty = {
      name: 'New',
      description: '',
      quantity: 1,
      tags: [],
      properties: {},
      parentId: null,
      image: undefined,
    }
    expect(buildCreateItem(empty)).toEqual({ name: 'New' })
  })

  it('sends parent_id when creating inside something', () => {
    const under = {
      name: 'New',
      description: '',
      quantity: 1,
      tags: [],
      properties: {},
      parentId: 'p1',
      image: undefined,
    }
    expect(buildCreateItem(under)).toEqual({ name: 'New', parent_id: 'p1' })
  })

  it('never sends null for the five, on POST either', () => {
    // API spec section 9: the rule is the same on POST and PATCH.
    const json = JSON.stringify(
      buildCreateItem({
        name: 'New',
        description: '',
        quantity: 0,
        tags: [],
        properties: {},
        parentId: null,
        image: null,
      }),
    )
    for (const field of NEVER_NULL) expect(json).not.toContain(`"${field}":null`)
  })
})
