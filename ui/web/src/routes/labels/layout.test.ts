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

  it('prints nothing for zero labels, even on a part-used sheet', () => {
    // Starting at cell 5 still means no sheet goes through the printer when there is nothing to print.
    expect(pageCount(0, { ...DEFAULT_SHEET, startAt: 5 })).toBe(0)
    expect(pageCount(0, { ...DEFAULT_SHEET, startAt: 70 })).toBe(0)
    expect(place(0, { ...DEFAULT_SHEET, startAt: 5 })).toEqual([])
  })

  it('pulls a margin that leaves no room for a label back to one label from the edge', () => {
    // A4 is 210 x 297 mm and a label 25 mm: the widest left margin that still fits one column is 185 mm,
    // the tallest top margin that still fits one row is 272 mm.
    const pushed = clampSpec({ ...DEFAULT_SHEET, marginLeftMm: 400, marginTopMm: 400 })
    expect(pushed.marginLeftMm).toBe(185)
    expect(pushed.marginTopMm).toBe(272)
    expect(pushed.columns).toBe(1)
    expect(pushed.rows).toBe(1)
    const [only] = place(1, pushed)
    expect(only?.xMm).toBe(185)
    expect(only?.yMm).toBe(272)
    expect(clampSpec({ ...DEFAULT_SHEET, marginLeftMm: -3, marginTopMm: -3 })).toMatchObject({
      marginLeftMm: 0,
      marginTopMm: 0,
    })
  })

  it('falls back to the default sheet for a field that holds no number', () => {
    // The controls are free-typed: an emptied or garbled field arrives as NaN, and a sheet with NaN columns
    // would place every label at NaN mm.
    const garbled = clampSpec({
      columns: Number.NaN,
      rows: Number.NaN,
      marginLeftMm: Number.NaN,
      marginTopMm: Number.POSITIVE_INFINITY,
      startAt: Number.NaN,
    })
    expect(garbled).toEqual(DEFAULT_SHEET)
    const [first] = place(1, garbled)
    expect(first).toEqual({ index: 0, page: 0, xMm: 17.5, yMm: 23.5 })
  })
})
