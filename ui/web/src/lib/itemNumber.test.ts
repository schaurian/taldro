import { describe, expect, it } from 'vitest'

import { COUNTER_EXHAUSTED, compareNumbers, counterNumber } from './itemNumber'

describe('counterNumber', () => {
  it('renders the counter the way the API does', () => {
    // `{:03}-{:03}` of `n / 1000` and `n % 1000` (API spec section 9). Both halves are padded,
    // which is the whole reason a list sorted by number as TEXT is sorted by number.
    expect(counterNumber(0)).toBe('000-000')
    expect(counterNumber(42)).toBe('000-042')
    expect(counterNumber(999)).toBe('000-999')
    expect(counterNumber(1000)).toBe('001-000')
    expect(counterNumber(1042)).toBe('001-042')
    expect(counterNumber(999_999)).toBe('999-999')
  })

  it('has no number for the counter’s end, or for anything below its start', () => {
    // 1 000 000 is "every number is used", not a number: `1000-000` would name something no
    // inventory can hold, and a settings screen that printed it would offer a value the API
    // refuses to hand out. The screens say it in words instead.
    expect(counterNumber(COUNTER_EXHAUSTED)).toBeNull()
    expect(counterNumber(COUNTER_EXHAUSTED + 1)).toBeNull()
    expect(counterNumber(-1)).toBeNull()
    expect(counterNumber(Number.NaN)).toBeNull()
  })
})

// The same cases as the app's `ItemNumberTest.kt` (#167, #366), so the two halves cannot drift.
describe('compareNumbers', () => {
  it('reads the digits as digits', () => {
    expect(compareNumbers('9', '10')).toBeLessThan(0)
    expect(compareNumbers('10', '9')).toBeGreaterThan(0)
    expect(compareNumbers('000-009', '000-010')).toBeLessThan(0)
    expect(compareNumbers('000-004', '000-042')).toBeLessThan(0)
    expect(compareNumbers('001-000', '000-999')).toBeGreaterThan(0)
  })

  it('orders digit runs of the same length by value, both ways round', () => {
    // Same length after the padding comes off, so only the digits themselves can decide.
    expect(compareNumbers('000-042', '000-043')).toBeLessThan(0)
    expect(compareNumbers('000-043', '000-042')).toBeGreaterThan(0)
    expect(compareNumbers('shelf-19', 'shelf-12')).toBeGreaterThan(0)
  })

  it('puts a number before a word that starts at the same place', () => {
    // A digit is text here, not a run to compare against nothing: '1' sorts before 'b' the way
    // it does in the app, and a box labelled "10" does not jump behind "box".
    expect(compareNumbers('10', 'box')).toBeLessThan(0)
    expect(compareNumbers('box', '10')).toBeGreaterThan(0)
    expect(compareNumbers('shelf-2', 'shelf-a')).toBeLessThan(0)
  })

  it('walks the text between the digit runs', () => {
    expect(compareNumbers('shelf-2', 'shelf-10')).toBeLessThan(0)
    expect(compareNumbers('sheet-2', 'shelf-2')).toBeLessThan(0)
    expect(compareNumbers('Shelf-2', 'shelf-3')).toBeLessThan(0)
    expect(compareNumbers('000-004', 'shelf-1')).toBeLessThan(0)
  })

  it('walks the text in the other direction too', () => {
    expect(compareNumbers('shelf-2', 'sheet-2')).toBeGreaterThan(0)
    expect(compareNumbers('shelf-3', 'Shelf-2')).toBeGreaterThan(0)
  })

  it('folds case to lower case, so punctuation sorts where the app puts it', () => {
    // The app compares `lowercaseChar()`. Folding to UPPER case instead would move the six
    // characters between 'Z' and 'a' in the code table ([ \ ] ^ _ `) from before the letters to
    // after them: "box_2" would follow "boxa" on the web and precede it in the app.
    expect(compareNumbers('box_2', 'boxa')).toBeLessThan(0)
    expect(compareNumbers('BOX_2', 'boxa')).toBeLessThan(0)
    expect(compareNumbers('boxa', 'box_2')).toBeGreaterThan(0)
  })

  it('ignores the padding itself', () => {
    expect(compareNumbers('000-004', '000-0004')).toBe(0)
    expect(compareNumbers('7', '007')).toBe(0)
    expect(compareNumbers('', '')).toBe(0)
  })

  it('puts the shorter one first when one runs out', () => {
    expect(compareNumbers('shelf', 'shelf-1')).toBeLessThan(0)
    expect(compareNumbers('', '000-000')).toBeLessThan(0)
  })
})
