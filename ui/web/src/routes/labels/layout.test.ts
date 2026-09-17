import { describe, expect, it } from 'vitest'

import { A4_MM, DEFAULT_SHEET, LABEL_MM, clampSpec, pageCount, place } from './layout'

/**
 * The twin of `LabelLayoutTest.kt`, case for case: the two clients print the same sheet or one of them wastes
 * a page of labels.
 */
describe('label sheet geometry', () => {
  it('puts the first label of a default sheet at the sheet margins', () => {
    const [first] = place(1, DEFAULT_SHEET)
    expect(first).toEqual({ index: 0, page: 0, xMm: 17.5, yMm: 23.5 })
  })

  it('starts the second row at the eighth label', () => {
    const placed = place(8, DEFAULT_SHEET)
    expect(placed[6]?.xMm).toBe(17.5 + 6 * LABEL_MM)
    expect(placed[7]?.xMm).toBe(17.5)
    expect(placed[7]?.yMm).toBe(48.5)
  })

  it('fits seventy labels on one page and seventy-one on two', () => {
    expect(pageCount(70, DEFAULT_SHEET)).toBe(1)
    expect(pageCount(71, DEFAULT_SHEET)).toBe(2)
    expect(pageCount(0, DEFAULT_SHEET)).toBe(0)
    expect(place(70, DEFAULT_SHEET).at(-1)?.page).toBe(0)
    expect(place(71, DEFAULT_SHEET).at(-1)?.page).toBe(1)
  })

  it('puts startAt in that cell and moves the page boundary with it', () => {
    const spec = { ...DEFAULT_SHEET, startAt: 5 }
    const [first] = place(1, spec)
    expect(first?.xMm).toBe(17.5 + 4 * LABEL_MM)
    expect(first?.yMm).toBe(23.5)
    expect(pageCount(66, spec)).toBe(1)
    expect(pageCount(67, spec)).toBe(2)
  })

  it('corrects a spec that would run off the paper', () => {
    const wide = clampSpec({ ...DEFAULT_SHEET, columns: 40, rows: 40 })
    expect(wide.columns).toBe(7)
    expect(wide.rows).toBe(10)
    expect(wide.marginLeftMm + wide.columns * LABEL_MM).toBeLessThanOrEqual(A4_MM.width)
    expect(clampSpec({ ...DEFAULT_SHEET, startAt: 0 }).startAt).toBe(1)
    expect(clampSpec({ ...DEFAULT_SHEET, startAt: 999 }).startAt).toBe(70)
    expect(clampSpec({}).startAt).toBe(1)
  })
})
