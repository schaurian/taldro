import { DEFAULT_THEME, defaultCssVariablesResolver, mergeMantineTheme } from '@mantine/core'
import { describe, expect, it } from 'vitest'

import { anchors, contrastRatio, cssVariablesResolver, theme } from '@/theme'

/**
 * The places a colour used to be typed as a literal instead of read from the anchors -- the body
 * text, the disabled controls, the boot fallback, the `color` props -- and the screenshot harness
 * that painted the header's mark twice. Each was a value nobody would have found by looking at
 * `theme.ts`, which is the point of pinning them here.
 */

/** The CSS variables that win, merged the way `MantineProvider` merges them (see `theme.test.ts`). */
function effective(): { light: Record<string, string>; dark: Record<string, string> } {
  const merged = mergeMantineTheme(DEFAULT_THEME, theme)
  const base = defaultCssVariablesResolver(merged)
  const ours = cssVariablesResolver(merged)
  return {
    light: { ...base.variables, ...ours.variables, ...base.light, ...ours.light } as Record<
      string,
      string
    >,
    dark: { ...base.variables, ...ours.variables, ...base.dark, ...ours.dark } as Record<
      string,
      string
    >,
  }
}

/** Follows `var(--x)` through `vars` down to a literal colour. */
function resolve(value: string, vars: Record<string, string>): string {
  const m = /^var\((--[\w-]+)\)$/.exec(value.trim())
  if (!m?.[1]) return value.toLowerCase()
  const next = vars[m[1]]
  if (next === undefined) throw new Error(`${m[1]} is not defined`)
  return resolve(next, vars)
}

/** Every module under `src/`, as text, keyed by its path relative to this file. */
const sources = import.meta.glob(['./**/*.{ts,tsx}', '!./**/*.test.{ts,tsx}'], {
  query: '?raw',
  import: 'default',
  eager: true,
})

/**
 * A stylesheet as text. Not through Vite: vitest blanks every CSS import, `?raw` included, so this
 * reads the file. The package has no node types (see `copy.test.ts`), hence the narrow cast.
 */
async function stylesheet(path: string): Promise<string> {
  const fsModule = 'node:fs/promises'
  const fs = (await import(/* @vite-ignore */ fsModule)) as {
    readFile: (url: URL, encoding: 'utf8') => Promise<string>
  }
  return fs.readFile(new URL(path, import.meta.url), 'utf8')
}

function source(path: string): string {
  const text = sources[path]
  if (typeof text !== 'string') throw new Error(`${path} was not read`)
  return text
}

describe('the body text', () => {
  /**
   * Mantine's light `--mantine-color-text` is its `black`, which is `#000` unless the theme says
   * otherwise -- so every unstyled paragraph was pure black rather than the contract's ink.
   *
   * MUST-RUN mutation (T1): remove `black: anchors.light.onSurface` from the theme -> `#000000`.
   */
  it('is the onSurface ink in both schemes', () => {
    const { light, dark } = effective()
    expect(resolve(light['--mantine-color-text'] ?? '', light)).toBe(anchors.light.onSurface)
    expect(resolve(dark['--mantine-color-text'] ?? '', dark)).toBe(anchors.dark.onSurface)
  })
})

describe('the disabled controls', () => {
  /**
   * The fill, text and border of a disabled control are the surface variant, its ink and the
   * decorative edge -- read from the anchors, so a palette change cannot leave them behind as the
   * six literals it once did. And the text still clears 4.5:1 on its fill.
   *
   * Mutation (T2): put the old literal `'#5f574c'` back as the light disabled text -> fails.
   */
  it('reads the anchors, and its text clears 4.5:1 on its fill', () => {
    const vars = effective()
    for (const scheme of ['light', 'dark'] as const) {
      const v = vars[scheme]
      const a = anchors[scheme]
      expect(v['--mantine-color-disabled'], scheme).toBe(a.surfaceVariant)
      expect(v['--mantine-color-disabled-color'], scheme).toBe(a.onSurfaceVariant)
      expect(v['--mantine-color-disabled-border'], scheme).toBe(a.outline)
      expect(contrastRatio(a.onSurfaceVariant, a.surfaceVariant), scheme).toBeGreaterThanOrEqual(
        4.5,
      )
    }
  })
})

describe('the kraft tertiary', () => {
  it('is published as the three --taldro-tertiary variables in both schemes', () => {
    const vars = effective()
    for (const scheme of ['light', 'dark'] as const) {
      const v = vars[scheme]
      const a = anchors[scheme]
      expect(v['--taldro-tertiary'], scheme).toBe(a.tertiary)
      expect(v['--taldro-tertiary-container'], scheme).toBe(a.tertiaryContainer)
      expect(v['--taldro-on-tertiary-container'], scheme).toBe(a.onTertiaryContainer)
      expect(contrastRatio(a.tertiary, a.surface), scheme).toBeGreaterThanOrEqual(4.5)
      expect(
        contrastRatio(a.onTertiaryContainer, a.tertiaryContainer),
        scheme,
      ).toBeGreaterThanOrEqual(4.5)
    }
  })

  it('is the ramp the anchors name: 7 light, 4 dark, 1 and 8 the containers', () => {
    const k = theme.colors?.kraft ?? []
    expect(k[7]).toBe(anchors.light.tertiary)
    expect(k[4]).toBe(anchors.dark.tertiary)
    expect(k[1]).toBe(anchors.light.tertiaryContainer)
    expect(k[8]).toBe(anchors.dark.tertiaryContainer)
  })
})

describe('the brand palette', () => {
  it('is the primary, and its ramp lands on both primary anchors', () => {
    expect(theme.primaryColor).toBe('brand')
    expect(theme.colors?.brand?.[7]).toBe(anchors.light.primary)
    expect(theme.colors?.brand?.[4]).toBe(anchors.dark.primary)
  })

  /**
   * A `color` prop names a palette by its MEANING (`brand`, `kraft`, `danger`, ...). One that
   * names a palette this theme does not define gets Mantine's stock one instead -- `teal` was a
   * cold blue-green beside this theme's, `red` a different red from `danger` -- and no type
   * check catches it, since a colour prop is any string.
   *
   * MUST-RUN mutation (T3): put `color="teal"` back on `ItemCard`'s tag badge -> fails.
   * Mutation (T4): put `color="red"` back on `ImportPanel`'s alert -> fails.
   */
  it('is what every color prop under src/ names, or another palette of this theme', () => {
    const palettes = new Set(Object.keys(theme.colors ?? {}))
    const offenders: string[] = []
    let seen = 0
    for (const [path, text] of Object.entries(sources)) {
      if (typeof text !== 'string' || !path.endsWith('.tsx')) continue
      for (const m of text.matchAll(/\bcolor=(?:"([^"]*)"|\{([^}]*)\})/g)) {
        const names =
          m[1] !== undefined
            ? [m[1]]
            : [...(m[2] ?? '').matchAll(/(?:^|[?:])\s*'([^']*)'/g)].map((q) => q[1] ?? '')
        for (const name of names) {
          seen += 1
          if (!palettes.has(name.split('.')[0] ?? '')) offenders.push(`${path}: ${name}`)
        }
      }
    }
    expect(seen).toBeGreaterThan(30)
    expect(offenders).toEqual([])
  })
})

describe('the boot fallback', () => {
  /**
   * `reset.css` paints the boot screens before `MantineProvider` exists, so it cannot read a
   * variable and carries the two inks as literals. They are held to the anchors here.
   *
   * Mutation (T5): put the old `#5a5249` back in `.bootDetail` -> fails.
   */
  it('uses the onSurface and onSurfaceVariant anchors, light then dark', async () => {
    const css = await stylesheet('./styles/reset.css')
    const pairs = [...css.matchAll(/light-dark\((#[0-9a-f]{6}),\s*(#[0-9a-f]{6})\)/gi)].map((m) => [
      m[1]?.toLowerCase(),
      m[2]?.toLowerCase(),
    ])
    expect(pairs).toEqual([
      [anchors.light.onSurface, anchors.dark.onSurface],
      [anchors.light.onSurfaceVariant, anchors.dark.onSurfaceVariant],
    ])
  })
})

describe('the screenshot harness', () => {
  /**
   * `screenshots/main.tsx` renders the real screens for the visual checks, and it imported fewer
   * stylesheets than `main.tsx`. Without `brand.css` nothing hides the mark's dark-scheme `<img>`,
   * so the header showed the mark twice -- in the screenshots only; the app was right.
   *
   * MUST-RUN mutation (T6): drop `import '@/styles/brand.css'` from `screenshots/main.tsx` -> fails.
   */
  it('imports every global stylesheet the app imports', () => {
    const cssImports = (text: string) =>
      [...text.matchAll(/^import '([^']+\.css)'/gm)].map((m) => m[1]).sort()
    const app = cssImports(source('./main.tsx'))
    expect(app).toContain('@/styles/brand.css')
    expect(cssImports(source('./screenshots/main.tsx'))).toEqual(app)
  })
})
