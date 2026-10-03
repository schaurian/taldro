import { describe, expect, it } from 'vitest'

import { defaultWarranty, warrantyEnd } from '@/routes/receipts/warranty'

/**
 * The shared table of Decided question 12, written literally here, in `receipt_pure.rs` and in
 * `WarrantyTest.kt`: three clients, one rule.
 * Mutation: drop the clamp (`Math.min(d, …)` -> `d`) -> the three month-end rows fail.
 */
describe('warrantyEnd', () => {
  it.each([
    ['2024-01-31', 1, '2024-02-29'],
    ['2023-01-31', 1, '2023-02-28'],
    ['2024-02-29', 12, '2025-02-28'],
    ['2026-03-15', 24, '2028-03-15'],
    ['2026-11-30', 3, '2027-02-28'],
    ['2026-12-01', 1, '2027-01-01'],
  ])('%s + %i months is %s', (on, months, end) => {
    expect(warrantyEnd(on, months)).toBe(end)
  })

  it('refuses something that is not a date', () => {
    expect(() => warrantyEnd('3.10.2026', 1)).toThrow()
  })
})

describe('defaultWarranty', () => {
  it('is the default term from the purchase date', () => {
    expect(defaultWarranty('2026-10-03', 24)).toEqual({ until: '2028-10-03', source: 'default' })
  })

  it('is nothing without a date or with a default of none', () => {
    expect(defaultWarranty(null, 24)).toBeNull()
    expect(defaultWarranty('', 24)).toBeNull()
    expect(defaultWarranty('2026-10-03', 0)).toBeNull()
  })
})
