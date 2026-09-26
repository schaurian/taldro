/**
 * The geometry of a label sheet, in millimetres and nothing else — no React, no CSS, no pixels, so the same
 * arithmetic answers the screen, the print stylesheet and the tests.
 *
 * Its twin is `app/shared/src/commonMain/kotlin/com/taldro/app/ui/labels/LabelLayout.kt`, which is the same
 * constants and the same arithmetic for the app; `layout.test.ts` and `LabelLayoutTest.kt` are case-for-case
 * equal and are what keeps the two honest.
 *
 * The defaults are the common 7 × 10 A4 sheet: 7 × 25 = 175 mm leaves 17.5 mm either side of A4's 210 mm, and
 * 10 × 25 = 250 mm leaves 23.5 mm top and bottom of its 297 mm.
 */

export const LABEL_MM = 25

export const A4_MM = { width: 210, height: 297 } as const

/**
 * The most labels one request may ask for: the largest sheet `clampSpec` allows, which is A4 with no margins —
 * 8 × 11 = 88. Every label mints a tag on its item, so a longer `?items=` list is refused rather than printed.
 */
export const MAX_LABELS = Math.floor(A4_MM.width / LABEL_MM) * Math.floor(A4_MM.height / LABEL_MM)

export interface SheetSpec {
  columns: number
  rows: number
  marginLeftMm: number
  marginTopMm: number
  /** 1-based, and counts CELLS: it is how a part-used sheet is fed back through the printer. */
  startAt: number
}

export interface Placed {
  index: number
  page: number
  xMm: number
  yMm: number
}

export const DEFAULT_SHEET: SheetSpec = {
  columns: 7,
  rows: 10,
  marginLeftMm: 17.5,
  marginTopMm: 23.5,
  startAt: 1,
}

/** Every label placed in reading order, the first one in cell `spec.startAt`. */
export function place(count: number, spec: SheetSpec): Placed[] {
  const perPage = spec.columns * spec.rows
  const offset = spec.startAt - 1
  const out: Placed[] = []
  for (let index = 0; index < count; index += 1) {
    const slot = offset + index
    const within = slot % perPage
    out.push({
      index,
      page: Math.floor(slot / perPage),
      xMm: spec.marginLeftMm + (within % spec.columns) * LABEL_MM,
      yMm: spec.marginTopMm + Math.floor(within / spec.columns) * LABEL_MM,
    })
  }
  return out
}

/** How many sheets `count` labels need, `startAt` included. Zero labels is zero pages, not a blank sheet. */
export function pageCount(count: number, spec: SheetSpec): number {
  if (count <= 0) return 0
  return Math.floor((spec.startAt - 1 + count - 1) / (spec.columns * spec.rows)) + 1
}

/**
 * A spec that fits A4 and whose `startAt` names a cell that exists. The screen's controls are free-typed, so a
 * sheet that would run off the paper is corrected here rather than drawn off the edge.
 */
export function clampSpec(raw: Partial<SheetSpec>): SheetSpec {
  const marginLeftMm = clamp(
    num(raw.marginLeftMm, DEFAULT_SHEET.marginLeftMm),
    0,
    A4_MM.width - LABEL_MM,
  )
  const marginTopMm = clamp(
    num(raw.marginTopMm, DEFAULT_SHEET.marginTopMm),
    0,
    A4_MM.height - LABEL_MM,
  )
  const widest = Math.max(1, Math.floor((A4_MM.width - marginLeftMm) / LABEL_MM))
  const tallest = Math.max(1, Math.floor((A4_MM.height - marginTopMm) / LABEL_MM))
  const columns = clamp(Math.round(num(raw.columns, DEFAULT_SHEET.columns)), 1, widest)
  const rows = clamp(Math.round(num(raw.rows, DEFAULT_SHEET.rows)), 1, tallest)
  return {
    columns,
    rows,
    marginLeftMm,
    marginTopMm,
    startAt: clamp(Math.round(num(raw.startAt, DEFAULT_SHEET.startAt)), 1, columns * rows),
  }
}

function num(value: number | undefined, fallback: number): number {
  return typeof value === 'number' && Number.isFinite(value) ? value : fallback
}

function clamp(value: number, low: number, high: number): number {
  return Math.min(high, Math.max(low, value))
}
