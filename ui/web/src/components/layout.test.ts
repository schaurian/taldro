import { describe, expect, it } from 'vitest'

import { CONTENT_WIDTH } from './layout'

/** Every screen module, as text, keyed by its path relative to this file. */
const screens = import.meta.glob(
  ['../routes/**/*.tsx', '../plan/**/*.tsx', '../ai/**/*.tsx', '!../**/*.test.tsx'],
  { query: '?raw', import: 'default', eager: true },
)

/**
 * A layout container that caps itself with a literal width: `<Stack … maw={480}>`. A `Text` with
 * a `maw` is a paragraph's measure and stays allowed; a container with one is a screen narrowing
 * the shell's column again, which is the drift review #11 found (480, 520, 640, 720, 760, 1100).
 */
const NARROWED = /<(Stack|Paper|Box|Container|SimpleGrid|Group|Card)\b[^>]*?\bmaw=\{\d+\}/g

describe('one content width', () => {
  it('is between 720 and 880 px', () => {
    expect(CONTENT_WIDTH).toBeGreaterThanOrEqual(720)
    expect(CONTENT_WIDTH).toBeLessThanOrEqual(880)
  })

  it('is not narrowed again by any screen', () => {
    expect(Object.keys(screens).length).toBeGreaterThan(20)
    const offenders = Object.entries(screens).flatMap(([path, text]) =>
      [...(text as string).matchAll(NARROWED)].map((m) => `${path}: ${m[0].split('\n')[0]}`),
    )
    expect(offenders).toEqual([])
  })
})
