import { TextInput } from '@mantine/core'
import { screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'

import { render } from '../../test/render'

import { ErrorBanner } from './ErrorBanner'
import { FieldError, codeError, fieldError } from './FieldErrors'

/**
 * The shell's half of the monochrome redesign (docs/design/theme.md): what every screen
 * inherits from `src/components/`, the demo pages and the screenshot harness.
 */

/** The shell's own sources: what this lane restyled. Tests are not shipped and are not scanned. */
const sources = import.meta.glob(
  [
    './*.tsx',
    './*.ts',
    '../demo/*.tsx',
    '../demo/*.ts',
    '../App.tsx',
    '../screenshots/main.tsx',
    '!./**/*.test.{ts,tsx}',
    '!../demo/*.test.{ts,tsx}',
  ],
  { query: '?raw', import: 'default', eager: true },
)

/** A stylesheet as text: vitest blanks every CSS import, `?raw` included (see `theme.tokens.test.ts`). */
async function stylesheet(path: string): Promise<string> {
  const fsModule = 'node:fs/promises'
  const fs = (await import(/* @vite-ignore */ fsModule)) as {
    readFile: (url: URL, encoding: 'utf8') => Promise<string>
  }
  return fs.readFile(new URL(path, import.meta.url), 'utf8')
}

/**
 * The QR code is the one place a colour literal is the point: it is printed and scanned, and a
 * code drawn in the page's ink would be white on black in the dark scheme.
 */
const literalAllowed = new Set(['./QrCode.tsx'])

/** A colour written as a value: a quoted hex, or a functional colour. Not an issue number. */
const colourLiteral = /['"`]#[0-9a-f]{3,8}['"`]|\b(?:rgba?|hsla?)\(/i

describe('the shell is monochrome', () => {
  it('reads the scan', () => {
    // A glob that silently matched nothing would make every assertion below vacuous.
    expect(Object.keys(sources)).toEqual(
      expect.arrayContaining(['./AppShell.tsx', './Toasts.tsx', '../demo/DemoBanner.tsx']),
    )
  })

  /**
   * The pre-monochrome `--taldro-*` names are aliases the foundation kept so nothing broke while
   * the area lanes moved; the shell reads the spec's own token names.
   * Mutation: restore `bg="var(--taldro-surface)"` on `ItemCard`'s card -> fails naming the file.
   */
  it('reads the spec tokens, not the legacy aliases', () => {
    const offenders = Object.entries(sources)
      .filter(([, text]) => /--taldro-/.test(text as string))
      .map(([path]) => path)
    expect(offenders).toEqual([])
  })

  /**
   * Every colour comes from a token; a literal is a colour nobody switches with the scheme.
   * Mutation: give `DangerZone` `borderColor: '#d70015'` -> fails naming the file.
   */
  it('writes no colour literal outside the QR code', () => {
    const offenders = Object.entries(sources)
      .filter(([path, text]) => !literalAllowed.has(path) && colourLiteral.test(text as string))
      .map(([path]) => path)
    expect(offenders).toEqual([])
  })

  /**
   * `components.css` holds no literal. The scanner's letterbox is the dark base in both schemes
   * (a white one would flash around the camera picture), and never pure black.
   * Mutation: put `background: #e0e0e0` back on `.thumb` -> the list gains `#e0e0e0`.
   * Mutation: put `background: #000` back on `.scanner` -> fails.
   */
  it('keeps the stylesheet to tokens, the scanner letterbox included', async () => {
    const css = (await stylesheet('../styles/components.css')).replace(/\/\*[\s\S]*?\*\//g, '')
    expect(css.match(/#[0-9a-f]{3,8}\b/gi)).toBeNull()
    expect(css).not.toMatch(/\b(?:rgba?|hsla?)\(/i)
    expect(css).toMatch(/\.scanner \{[^}]*background: var\(--dark-base\);/)
  })
})

/**
 * Every status carries a glyph and words, so the red is never the only signal (spec section 5;
 * section 4 for an invalid field).
 */
describe('an error carries the alert glyph', () => {
  /** Mutation: drop the `icon` from `ErrorBanner`'s Alert -> the query returns null. */
  it('on the error banner', () => {
    render(<ErrorBanner error={new Error('The network request failed.')} />)
    expect(screen.getByRole('alert').querySelector('[data-icon="circle-alert"]')).not.toBeNull()
  })

  /**
   * The glyph is `aria-hidden`, so the message is still the field's whole description.
   * Mutation: return `error: message` from `fieldError` -> the first query returns null.
   */
  it('in a field error, and the description is still only the words', () => {
    const errors = new Map([['name', 'Name is required.']])
    render(<TextInput label="Name" {...fieldError(errors, 'name')} />)
    const input = screen.getByLabelText('Name')
    expect(input).toHaveAccessibleDescription('Name is required.')
    expect(screen.getByText('Name is required.').querySelector('[data-icon]')).not.toBeNull()
  })

  /** Mutation: return `error: message` from `codeError` -> the query returns null. */
  it('in a coded error', () => {
    render(<TextInput label="Password" {...codeError(true, 'That is not your password.')} />)
    expect(
      screen.getByText('That is not your password.').querySelector('[data-icon="circle-alert"]'),
    ).not.toBeNull()
  })

  /** Mutation: drop the `StatusIcon` line from `FieldError` -> the query returns null. */
  it('in a row error', () => {
    render(<FieldError errors={new Map([['tags[0]', 'Too long.']])} field="tags[0]" />)
    expect(screen.getByText('Too long.').querySelector('[data-icon="circle-alert"]')).not.toBeNull()
  })
})
