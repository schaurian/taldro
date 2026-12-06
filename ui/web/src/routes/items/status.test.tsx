import { screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'

import { render } from '../../../test/render'

import { ErrorNote, ErrorText, WarningNote } from './status'

/**
 * The inventory screens (items, look-up, receipts, trash) against docs/design/theme.md.
 * Their sources as text: the monochrome spec is mostly a promise about what is NOT written.
 */
const sources = import.meta.glob(
  [
    '../{items,lookup,receipts,trash}/*.{ts,tsx}',
    '!../{items,lookup,receipts,trash}/*.test.{ts,tsx}',
  ],
  { query: '?raw', import: 'default', eager: true },
)

describe('the inventory screens', () => {
  it('are all read', () => {
    // A glob that matched nothing would pass every check below.
    expect(Object.keys(sources)).toEqual(
      expect.arrayContaining([
        './DetailPage.tsx',
        '../lookup/LookupView.tsx',
        '../receipts/ReceiptPage.tsx',
        '../trash/TrashPage.tsx',
      ]),
    )
  })

  /**
   * Section 10.5: no raw colour in a screen, only tokens. Issue references (`#378`) are not
   * colours, so only the 6- and 8-digit forms count.
   *
   * Mutation (S1): put `bg="#fafafa"` back on TrashPage's row Card -> fails.
   */
  it('write no raw colour literal', () => {
    for (const [path, text] of Object.entries(sources)) {
      expect(String(text), path).not.toMatch(/#[0-9a-f]{6}(?:[0-9a-f]{2})?\b|\brgba?\(|\bhsla?\(/i)
    }
  })

  /**
   * The pre-redesign names are swapped for the spec's: `--card` for `--taldro-surface`, the spec
   * tokens for Mantine's primary fill, and a colour prop names a ROLE (`brand`, `ok`, `pending`,
   * `kraft`, `danger`), never one of Mantine's stock hues.
   *
   * MUST-RUN mutation (S2): put `bg="var(--taldro-surface)"` back on DetailPage's Tags card ->
   * fails. Mutation (S3): give ReceiptReview's totals note `color="yellow"` -> fails.
   * Mutation (S8): put `var(--mantine-primary-color-filled)` back as LookupView's self-tile
   * outline -> fails.
   */
  it('use the spec tokens, not the legacy names or the stock hues', () => {
    for (const [path, text] of Object.entries(sources)) {
      const s = String(text)
      expect(s, path).not.toMatch(/--taldro-/)
      expect(s, path).not.toMatch(/--mantine-primary-color/)
      expect(s, path).not.toMatch(
        /\b(?:color|c)=["'{]+(?:teal|red|green|yellow|orange|blue|cyan|lime|grape|violet|indigo|pink)\b/,
      )
    }
  })

  /**
   * Section 3: a destructive control outside a confirm dialog is a ghost in the red with a
   * Trash2 icon, never red alone and never a red fill.
   *
   * Mutation (S4): drop `leftSection={<TrashIcon />}` from TrashPage's "Empty the trash…" ->
   * fails.
   */
  it('lead every red button with the trash icon and never fill it', () => {
    for (const [path, text] of Object.entries(sources)) {
      // Each `<Button` up to its `</Button>`: an arrow's `=>` ends no tag here.
      const buttons = String(text).match(/<Button\b[\s\S]*?<\/Button>/g) ?? []
      for (const b of buttons.filter((x) => x.includes('color="danger"'))) {
        expect(b, path).toMatch(/variant="subtle"/)
        expect(b, path).toMatch(/leftSection=\{<TrashIcon \/>\}/)
      }
    }
  })
})

describe('the status vocabulary', () => {
  /**
   * Section 5: every status carries an icon AND words.
   *
   * Mutation (S5): drop `icon={<TriangleAlertIcon size={20} />}` from `WarningNote` -> fails.
   */
  it('gives a warning its triangle, the words, and no red', () => {
    render(<WarningNote role="note">Totals differ</WarningNote>)
    const note = screen.getByRole('note')
    expect(note).toHaveTextContent('Totals differ')
    expect(note.querySelector('svg[aria-hidden="true"]')).not.toBeNull()
    expect(note.getAttribute('style') ?? '').not.toMatch(/danger|destructive/)
    expect(note).toHaveAttribute('data-status', 'warning')
  })

  /** Mutation (S6): drop `icon={<CircleAlertIcon size={20} />}` from `ErrorNote` -> fails. */
  it('gives an error box its circle and the words', () => {
    render(<ErrorNote>Could not read</ErrorNote>)
    const note = screen.getByRole('alert')
    expect(note).toHaveTextContent('Could not read')
    expect(note.querySelector('svg[aria-hidden="true"]')).not.toBeNull()
  })

  /**
   * The error line's text is exactly the message (callers' tests find it by text) and the icon
   * sits beside it. Mutation (S7): drop `<CircleAlertIcon />` from `ErrorText` -> fails.
   */
  it('gives an error line its circle beside the words', () => {
    render(<ErrorText role="alert">That item contains this box</ErrorText>)
    const line = screen.getByText('That item contains this box')
    expect(line).toHaveAttribute('role', 'alert')
    expect(line.querySelector('svg[aria-hidden="true"]')).not.toBeNull()
  })
})
