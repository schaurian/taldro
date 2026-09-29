import { DEFAULT_THEME, defaultCssVariablesResolver, mergeMantineTheme } from '@mantine/core'
import { describe, expect, it } from 'vitest'

import { anchors, cssVariablesResolver, theme } from '@/theme'

/**
 * The CSS variables that WIN for this theme, merged the way `MantineProvider` merges them
 * (`getMergedVariables`: Mantine's default resolver, then ours on top). Read from the merge rather
 * than from the emitted `<style>`, because Mantine drops every variable equal to its stock
 * stylesheet's before emitting -- a correct override can be absent from the tag and still apply.
 */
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

function luminance(hex: string): number {
  const [r = 0, g = 0, b = 0] = [1, 3, 5].map((i) => {
    const v = parseInt(hex.slice(i, i + 2), 16) / 255
    return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4
  })
  return 0.2126 * r + 0.7152 * g + 0.0722 * b
}

function contrast(a: string, b: string): number {
  const hi = Math.max(luminance(a), luminance(b))
  const lo = Math.min(luminance(a), luminance(b))
  return (hi + 0.05) / (lo + 0.05)
}

/** `fg` at `alpha` over `bg`, as Mantine's `light` fill paints it. */
function over(fg: string, alpha: number, bg: string): string {
  const ch = (h: string, i: number) => parseInt(h.slice(i, i + 2), 16)
  return (
    '#' +
    [1, 3, 5]
      .map((i) => Math.round(ch(fg, i) * alpha + ch(bg, i) * (1 - alpha)))
      .map((v) => v.toString(16).padStart(2, '0'))
      .join('')
  )
}

const palettes = ['teal', 'ok', 'pending', 'danger'] as const
const darkSurfaces = [anchors.dark.background, anchors.dark.surface, anchors.dark.surfaceVariant]

describe('the theme in the dark scheme', () => {
  /**
   * Mantine derives the text of a `light`/`subtle` control from `primaryShade.dark - 5` and an
   * outline from `- 4`; with this theme's `dark: 4` both were shade 0, a near-white, so every
   * subtle and light Button read as plain text in dark mode.
   *
   * MUST-RUN mutation (W1): remove `...darkVariantText(resolved)` from `cssVariablesResolver` ->
   * Mantine's `var(--mantine-color-teal-0)` wins and this fails.
   */
  it('gives subtle, light and outline controls the accent, not shade 0', () => {
    const { dark } = effective()
    for (const name of palettes) {
      expect(dark[`--mantine-color-${name}-light-color`]).toBe(`var(--mantine-color-${name}-3)`)
      expect(dark[`--mantine-color-${name}-outline`]).toBe(`var(--mantine-color-${name}-4)`)
    }
    // Mantine's own palettes (a `color="red"` control) get the same treatment.
    expect(dark['--mantine-color-red-light-color']).toBe('var(--mantine-color-red-3)')
    // The primary colour's alias, which a Button with no `color` reads, follows teal's.
    expect(dark['--mantine-primary-color-light-color']).toBe(
      'var(--mantine-color-teal-light-color)',
    )
  })

  it('leaves the light scheme on its primary shade', () => {
    const { light } = effective()
    const stock = defaultCssVariablesResolver(mergeMantineTheme(DEFAULT_THEME, theme))
      .light as Record<string, string>
    for (const name of [...palettes, 'red']) {
      for (const v of ['light-color', 'outline', 'light', 'light-hover']) {
        const key = `--mantine-color-${name}-${v}`
        expect(light[key], key).toBe(stock[key])
      }
    }
    expect(light['--mantine-color-teal-light-color']).toBe('var(--mantine-color-teal-7)')
  })

  /**
   * WCAG AA for normal text (4.5:1): the light/subtle text against every dark surface AND
   * against the tinted fill a `light` control paints over it (shade 2 at 15%, Mantine's dark
   * formula for this `primaryShade`), and the outline text against every dark surface.
   */
  it('keeps that text at 4.5:1 or better on every dark surface', () => {
    for (const name of palettes) {
      const shades = theme.colors?.[name]
      expect(shades, name).toBeDefined()
      const [, , fill = '', text = '', outline = ''] = shades ?? []
      for (const surface of darkSurfaces) {
        const where = `${name} on ${surface}`
        expect(contrast(text, surface), where).toBeGreaterThanOrEqual(4.5)
        expect(
          contrast(text, over(fill, 0.15, surface)),
          `${where}, light fill`,
        ).toBeGreaterThanOrEqual(4.5)
        expect(contrast(outline, surface), `${where}, outline`).toBeGreaterThanOrEqual(4.5)
      }
    }
  })
})
