import {
  DEFAULT_THEME,
  defaultCssVariablesResolver,
  defaultVariantColorsResolver,
  mergeMantineTheme,
} from '@mantine/core'
import { describe, expect, it } from 'vitest'

import { anchors, contrastRatio, cssVariablesResolver, theme } from '@/theme'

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

const palettes = ['brand', 'kraft', 'ok', 'pending', 'danger'] as const
const darkSurfaces = [anchors.dark.background, anchors.dark.surface, anchors.dark.surfaceVariant]

describe('the theme in the dark scheme', () => {
  /**
   * Mantine derives the text of a `light`/`subtle` control from `primaryShade.dark - 5` and an
   * outline from `- 4`; with this theme's `dark: 4` both were shade 0, a near-white, so every
   * subtle and light Button read as plain text in dark mode.
   *
   * MUST-RUN mutation (W1): remove `...darkVariantText(resolved)` from `cssVariablesResolver` ->
   * Mantine's `var(--mantine-color-brand-0)` wins and this fails.
   */
  it('gives subtle, light and outline controls the accent, not shade 0', () => {
    const { dark } = effective()
    for (const name of palettes) {
      expect(dark[`--mantine-color-${name}-light-color`]).toBe(`var(--mantine-color-${name}-3)`)
      expect(dark[`--mantine-color-${name}-outline`]).toBe(`var(--mantine-color-${name}-4)`)
    }
    // Mantine's own palettes (a `color="red"` control) get the same treatment.
    expect(dark['--mantine-color-red-light-color']).toBe('var(--mantine-color-red-3)')
    // The primary colour's alias, which a Button with no `color` reads, follows brand's.
    expect(dark['--mantine-primary-color-light-color']).toBe(
      'var(--mantine-color-brand-light-color)',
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
    expect(light['--mantine-color-brand-light-color']).toBe('var(--mantine-color-brand-7)')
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

/** Follows `var(--x)` through `vars` down to a literal colour. */
function resolve(value: string, vars: Record<string, string>): string {
  const m = /^var\((--[\w-]+)\)$/.exec(value.trim())
  if (!m?.[1]) return /^#[0-9a-f]{3}$/i.test(value) ? value.replace(/[0-9a-f]/gi, '$&$&') : value
  const next = vars[m[1]]
  if (next === undefined) throw new Error(`${m[1]} is not defined`)
  return resolve(next, vars)
}

describe('filled controls', () => {
  const merged = mergeMantineTheme(DEFAULT_THEME, theme)
  const allPalettes = Object.keys(merged.colors)

  /**
   * WCAG AA for normal text: a filled Button, Badge or ActionIcon is text on the palette's filled
   * shade, at rest and on hover, for this theme's palettes AND Mantine's stock ones. White on the
   * dark scheme's brand 4 is 2.1:1.
   *
   * MUST-RUN mutation (F1): remove `...darkFilledText(resolved)` from `cssVariablesResolver` ->
   * the dark text variable is undefined (or, with the resolver also reverted, white on shade 4)
   * and this fails.
   * MUST-RUN mutation (F2): hover on `shade + 1` (Mantine's darker hover) in `darkFilledText` ->
   * dark text on the darker shade falls to 4.4:1 on violet, 3.5:1 on danger, and this fails.
   * MUST-RUN mutation (F4): remove `variantColorResolver` from the theme -> a filled control is
   * Mantine's white again and this fails.
   */
  it('keeps filled text at 4.5:1 or better in the dark scheme, at rest and on hover', () => {
    const { dark } = effective()
    for (const name of allPalettes) {
      const v = theme.variantColorResolver?.({ color: name, theme: merged, variant: 'filled' })
      expect(v, name).toBeDefined()
      const text = resolve(v?.color ?? '', dark)
      for (const state of [v?.background ?? '', v?.hover ?? '']) {
        const fill = resolve(state, dark)
        expect(contrastRatio(text, fill), `${name}: ${text} on ${fill}`).toBeGreaterThanOrEqual(4.5)
      }
    }
  })

  it('names the primary palette when a Button has no colour of its own', () => {
    const v = theme.variantColorResolver?.({ color: 'brand', theme: merged, variant: 'filled' })
    expect(v?.color).toBe('var(--taldro-on-filled-brand)')
    expect(resolve(v?.color ?? '', effective().dark)).toBe(anchors.dark.onPrimary)
  })

  /**
   * The light scheme paints exactly what stock Mantine paints: white text, Mantine's own filled
   * and hover shades. MUST-RUN mutation (F3): spread `darkFilledText(resolved)` into `light` too ->
   * the light hover and text change and this fails.
   */
  it('leaves the light scheme white on its stock filled shades', () => {
    const { light } = effective()
    const stock = defaultCssVariablesResolver(merged)
    const stockLight = { ...stock.variables, ...stock.light } as Record<string, string>
    for (const name of allPalettes) {
      const ours = theme.variantColorResolver?.({ color: name, theme: merged, variant: 'filled' })
      const theirs = defaultVariantColorsResolver({ color: name, theme: merged, variant: 'filled' })
      expect(resolve(ours?.color ?? '', light), name).toBe(resolve(theirs.color, stockLight))
      expect(ours?.background).toBe(theirs.background)
      expect(resolve(ours?.hover ?? '', light), name).toBe(resolve(theirs.hover, stockLight))
    }
  })

  /**
   * A bare `<Badge>` ("Default" on the Printers page) and a filled Checkbox take their text and
   * tick from Mantine's stylesheet, not from `variantColorResolver`.
   * MUST-RUN mutation (F5): remove the `vars` from `Badge` in the theme -> this fails.
   * MUST-RUN mutation (F6): remove the `vars` from `Checkbox` in the theme -> this fails.
   */
  it('gives a bare Badge and a filled Checkbox the same filled text', () => {
    const { dark, light } = effective()
    type Vars = (t: typeof merged, p: object, c: undefined) => { root?: Record<string, string> }
    const badge = theme.components?.Badge?.vars as Vars | undefined
    const checkbox = theme.components?.Checkbox?.vars as Vars | undefined
    const cases = [
      badge?.(merged, {}, undefined).root?.['--badge-color'],
      checkbox?.(merged, {}, undefined).root?.['--checkbox-icon-color'],
      checkbox?.(merged, { color: 'danger' }, undefined).root?.['--checkbox-icon-color'],
    ]
    expect(cases).toEqual([
      'var(--taldro-on-filled-brand)',
      'var(--taldro-on-filled-brand)',
      'var(--taldro-on-filled-danger)',
    ])
    for (const c of cases) {
      expect(resolve(c ?? '', light)).toBe('#ffffff')
      const name = /on-filled-(\w+)/.exec(c ?? '')?.[1] ?? ''
      const fill = resolve(`var(--mantine-color-${name}-filled)`, dark)
      expect(contrastRatio(resolve(c ?? '', dark), fill), name).toBeGreaterThanOrEqual(4.5)
    }
    // An explicit variant goes through the resolver; an outline Checkbox ticks in its own colour.
    expect(badge?.(merged, { variant: 'light' }, undefined).root).toEqual({})
    expect(checkbox?.(merged, { variant: 'outline' }, undefined).root).toEqual({})
  })

  it('keeps Mantine’s answer for an explicit shade, a raw colour and autoContrast', () => {
    for (const input of [
      { color: 'brand.7', variant: 'filled' },
      { color: '#123456', variant: 'filled' },
      { color: 'brand', variant: 'filled', autoContrast: true },
      { color: 'brand', variant: 'light' },
    ]) {
      expect(theme.variantColorResolver?.({ ...input, theme: merged })).toEqual(
        defaultVariantColorsResolver({ ...input, theme: merged }),
      )
    }
  })
})

describe('a checked Switch', () => {
  const merged = mergeMantineTheme(DEFAULT_THEME, theme)
  const allPalettes = Object.keys(merged.colors)
  type Vars = (t: typeof merged, p: object, c: undefined) => { root?: Record<string, string> }
  const vars = theme.components?.Switch?.vars as Vars | undefined

  /**
   * WCAG 1.4.11 (3:1 for a UI component): the white thumb against the checked track, which is
   * also the thumb indicator dot against the thumb. White on the dark accent, brand 4, is 2.1:1.
   *
   * MUST-RUN mutation (S1): remove `...darkSwitchTrack(resolved)` from `cssVariablesResolver` ->
   * the track variable is undefined in the dark scheme and this fails.
   * MUST-RUN mutation (S2): remove the `vars` from `Switch` in the theme -> the track is Mantine's
   * `--mantine-primary-color-filled` (brand 4, 2.1:1) and this fails.
   */
  it('carries its white thumb at 3:1 or better in the dark scheme', () => {
    const { dark } = effective()
    // Mantine's stock `yellow` carries white at under 3:1 on every one of its shades (the darkest,
    // #e67700, is 2.998:1), so no track can serve it; it takes its darkest and nothing here uses it.
    const reachable = allPalettes.filter((name) =>
      (merged.colors[name] ?? []).some((hex) => contrastRatio('#ffffff', hex) >= 3),
    )
    expect(allPalettes.filter((name) => !reachable.includes(name))).toEqual(['yellow'])
    for (const color of [undefined, ...reachable]) {
      const track = vars?.(merged, color === undefined ? {} : { color }, undefined).root?.[
        '--switch-color'
      ]
      expect(track, String(color)).toBeDefined()
      const fill = resolve(track ?? '', dark)
      expect(contrastRatio('#ffffff', fill), `${color}: white on ${fill}`).toBeGreaterThanOrEqual(3)
    }
    // As close to the accent as the rule allows: brand 5, not a darker shade than it needs.
    expect(resolve(vars?.(merged, {}, undefined).root?.['--switch-color'] ?? '', dark)).toBe(
      '#3aa2ad',
    )
  })

  /** The light scheme keeps Mantine's own track, the filled shade (white on brand 7 is 6.5:1). */
  it('leaves the light scheme on the filled shade', () => {
    const { light } = effective()
    for (const name of allPalettes) {
      const track = vars?.(merged, { color: name }, undefined).root?.['--switch-color'] ?? ''
      expect(resolve(track, light), name).toBe(
        resolve(`var(--mantine-color-${name}-filled)`, light),
      )
    }
    // An explicit shade or a raw colour keeps Mantine's answer.
    expect(vars?.(merged, { color: 'brand.7' }, undefined).root).toEqual({})
    expect(vars?.(merged, { color: '#123456' }, undefined).root).toEqual({})
  })
})

describe('accessibility in the theme (a11y audit, 2026-10-02)', () => {
  /** A `var(--mantine-color-<palette>-<shade>)` the default resolver hands back, as its hex. */
  function hex(value: string | undefined): string {
    const m = /^var\(--mantine-color-([a-z]+)-(\d)\)$/.exec(value ?? '')
    if (m === null) return value ?? ''
    const merged = mergeMantineTheme(DEFAULT_THEME, theme)
    return merged.colors[m[1] ?? '']?.[Number(m[2])] ?? ''
  }

  it('keeps dimmed text at 4.5:1 or better on every light surface', () => {
    // Mantine's own `gray[6]` measured 4.46:1 on the body colour, on 39 screens.
    // Mutation: drop `--mantine-color-dimmed` from the light resolver -> 4.47 < 4.5.
    const dimmed = hex(effective().light['--mantine-color-dimmed'])
    for (const surface of [
      anchors.light.background,
      anchors.light.surface,
      anchors.light.surfaceVariant,
    ]) {
      expect(contrast(dimmed, surface), `${dimmed} on ${surface}`).toBeGreaterThanOrEqual(4.5)
    }
  })

  it('keeps dimmed text at 4.5:1 or better on every dark surface', () => {
    const dimmed = hex(effective().dark['--mantine-color-dimmed'])
    for (const surface of darkSurfaces) {
      expect(contrast(dimmed, surface), `${dimmed} on ${surface}`).toBeGreaterThanOrEqual(4.5)
    }
  })

  it('makes Mantine’s own transitions respect "reduce motion"', () => {
    // Mutation: `respectReducedMotion: false` -> fails. The CSS half is in reset.css and is
    // measured by `npm run a11y` under `reducedMotion: 'reduce'`.
    expect(theme.respectReducedMotion).toBe(true)
  })
})
