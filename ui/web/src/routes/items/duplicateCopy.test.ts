import { describe, expect, it } from 'vitest'

import * as copy from './duplicateCopy'
import {
  DUP_DISMISS,
  DUP_MAYBE,
  DUP_OPEN,
  DUP_PRODUCT,
  DUP_SAME,
  DUP_UNDO,
  DUP_WORDS,
  dupAdd,
  dupAddFailed,
  dupAdded,
  dupLead,
  dupUndoFailed,
  dupUndone,
  dupWhere,
} from './duplicateCopy'

const PATH = [
  { id: '1', name: 'Garage' },
  { id: '2', name: 'Regal A' },
]

describe('duplicateCopy — THE table of #378, for both clients', () => {
  it('says exactly what Decided question 1 says', () => {
    expect(DUP_SAME).toBe('You already have this:')
    expect(DUP_PRODUCT).toBe('You already have one of these:')
    expect(DUP_MAYBE).toBe('You may already have this:')
    expect(DUP_OPEN).toBe('Open')
    expect(DUP_DISMISS).toBe('Not the same')
    expect(DUP_UNDO).toBe('Undo')
    expect(dupWhere('Bohrmaschine', PATH)).toBe('Bohrmaschine, in Garage › Regal A')
    expect(dupAdd(1)).toBe('Add 1 to it')
    expect(dupAdd(12)).toBe('Add 12 to it')
    expect(dupAdded('Bohrmaschine')).toBe('Added to Bohrmaschine')
    expect(dupUndone('Bohrmaschine')).toBe('Bohrmaschine is back as it was')
    expect(dupAddFailed('Bohrmaschine')).toBe('Could not add to Bohrmaschine. Nothing was changed.')
    expect(dupUndoFailed('Bohrmaschine')).toBe(
      'Could not undo. Bohrmaschine keeps the new quantity.',
    )
  })

  it('names only the thing when it is at the top level', () => {
    expect(dupWhere('Bohrmaschine', [])).toBe('Bohrmaschine')
  })

  it('leads by signal', () => {
    expect(dupLead('tag')).toBe(DUP_SAME)
    expect(dupLead('serial')).toBe(DUP_SAME)
    expect(dupLead('barcode')).toBe(DUP_PRODUCT)
    expect(dupLead('name')).toBe(DUP_MAYBE)
    expect(dupLead('meaning')).toBe(DUP_MAYBE)
  })

  /**
   * Asking costs nothing and calls no provider, so nothing of it may say AI (MW4). Over every
   * exported string and every exported function's output with sample arguments, not a hand list.
   */
  it('nothing about duplicates says AI', () => {
    const said: string[] = [...DUP_WORDS]
    for (const value of Object.values(copy)) {
      if (typeof value === 'string') said.push(value)
      else if (typeof value === 'function') {
        const f = value as (...args: unknown[]) => unknown
        const samples: unknown[][] = [
          ['Bohrmaschine', PATH],
          ['Bohrmaschine', []],
          [3],
          ['name'],
          ['tag'],
          ['barcode'],
        ]
        for (const args of samples) {
          try {
            const out = f(...args)
            if (typeof out === 'string') said.push(out)
          } catch {
            // A sample that does not fit this function's arguments says nothing.
          }
        }
      }
    }
    expect(said.length).toBeGreaterThan(20)
    for (const s of said) expect(s).not.toMatch(/\bAI\b/)
  })
})
