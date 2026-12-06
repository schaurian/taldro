import {
  DEFAULT_THEME,
  defaultCssVariablesResolver,
  defaultVariantColorsResolver,
  mergeMantineTheme,
} from '@mantine/core'
import { describe, expect, it } from 'vitest'

import {
  anchors,
  contrastRatio,
  cssVariablesResolver,
  DARK_BASE,
  darkAnchors,
  darkCss,
  darkSteps,
  darkTints,
  mixSrgb,
  theme,
  tokenVar,
} from '@/theme'
import type { Token } from '@/theme'

/**
 * The monochrome spec (`docs/design/theme.md`) held to the theme that implements it.
 *
 * `effective()` is the set of CSS variables that WIN, merged the way `MantineProvider` merges them
 * (`getMergedVariables`: Mantine's default resolver, then ours on top). Read from the merge rather
 * than from the emitted `<style>`, because Mantine drops every variable equal to its stock
 * stylesheet's before emitting -- a correct override can be absent from the tag and still apply.
 */
const merged = mergeMantineTheme(DEFAULT_THEME, theme)
const allPalettes = Object.keys(merged.colors)
const schemes = ['light', 'dark'] as const

function effective(): { light: Record<string, string>; dark: Record<string, string> } {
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

/**
 * Follows `var(--x)` through `vars` down to a literal colour, and computes the dark scheme's
 * `color-mix(in srgb, var(--dark-base), #rrggbb N%)` the way the browser does.
 */
function resolve(value: string, vars: Record<string, string>): string {
  const mix = /^color-mix\(in srgb, (var\(--[\w-]+\)), (#[0-9a-f]{6}) (\d+)%\)$/i.exec(value.trim())
  if (mix?.[1] && mix[2] && mix[3]) return mixSrgb(resolve(mix[1], vars), mix[2], Number(mix[3]))
  const m = /^var\((--[\w-]+)\)$/.exec(value.trim())
  if (!m?.[1]) return /^#[0-9a-f]{3}$/i.test(value) ? value.replace(/[0-9a-f]/gi, '$&$&') : value
  const next = vars[m[1]]
  if (next === undefined) throw new Error(`${m[1]} is not defined`)
  return resolve(next, vars)
}

/** True for a `#rrggbb` with no hue: red, green and blue equal. */
function achromatic(hex: string): boolean {
  const m = /^#([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})$/i.exec(hex)
  return m !== null && m[1]?.toLowerCase() === m[2]?.toLowerCase() && m[2] === m[3]
}

describe('the spec tokens', () => {
  /**
   * The owner's dark grey (2026-12-06): ONE base, `--dark-base`, and every dark surface derived
   * from it, so changing it (in `theme.ts` or live in the page) rethemes everything at once.
   *
   * MUST-RUN mutation (D1): publish `--card` as the literal `#212121` instead of `darkCss` ->
   * the card no longer reads `--dark-base` and this fails.
   * Mutation (D2): drop the `--mantine-color-dark-N` overrides -> Mantine's own dark surfaces
   * keep the tuple's hex and this fails.
   */
  it('derive every dark surface from the one dark base', () => {
    const dark = effective().dark
    const derived: Token[] = [
      'background',
      'primaryForeground',
      'inverseOnSurface',
      'destructiveForeground',
      'successForeground',
      'warningForeground',
      'tertiaryForeground',
      'inkForeground',
      ...(Object.keys(darkTints) as Token[]),
      ...(Object.keys(darkSteps) as Token[]),
    ]
    for (const t of derived) {
      expect(dark[tokenVar(t)], t).toBe(darkCss(t))
      expect(dark[tokenVar(t)], t).toContain('var(--dark-base)')
    }
    for (let i = 0; i < 10; i++) expect(dark[`--mantine-color-dark-${i}`]).toMatch(/^var\(--/)
    // Re-resolve under another base: every derived token moves, the inks stay.
    const probe = { ...dark, '--dark-base': '#202020' }
    const moved = darkAnchors('#202020')
    for (const t of derived) expect(resolve(dark[tokenVar(t)] ?? '', probe), t).toBe(moved[t])
    expect(moved.card).not.toBe(anchors.dark.card)
    expect(Object.keys(anchors.dark).sort()).toEqual(Object.keys(anchors.light).sort())
    expect(resolve(dark['--mantine-color-body'] ?? '', probe)).toBe('#202020')
  })

  /** Mutation (D3): set `primaryForeground` back to `#000000` -> fails. */
  it('paint nothing pure black in the dark scheme', () => {
    for (const [token, value] of Object.entries(anchors.dark)) {
      if (value.startsWith('rgba(')) continue
      expect(value, token).not.toBe('#000000')
    }
  })

  /**
   * Every section 1 token is a CSS variable under the spec's own name, with that scheme's value,
   * so an area lane writes `var(--muted)` and gets the spec.
   *
   * MUST-RUN mutation (M1): drop the `for (const [token, value] of Object.entries(a))` loop from
   * `schemeVariables` -> `--background` is undefined and this fails.
   */
  it('are published under their spec names in both schemes', () => {
    const vars = effective()
    for (const scheme of schemes) {
      for (const [token, value] of Object.entries(anchors[scheme])) {
        const v = vars[scheme][tokenVar(token as Token)] ?? ''
        expect(resolve(v, vars[scheme]), `${scheme} ${token}`).toBe(value)
      }
    }
    expect(tokenVar('mutedForeground')).toBe('--muted-foreground')
    expect(effective().light['--background']).toBe('#ffffff')
    expect(effective().dark['--background']).toBe('var(--dark-base)')
    expect(effective().dark['--dark-base']).toBe(DARK_BASE)
  })

  it('are dark on white, and white on the configurable dark grey, with the teal brand', () => {
    expect([anchors.light.foreground, anchors.light.background]).toEqual(['#000000', '#ffffff'])
    expect([anchors.dark.foreground, anchors.dark.background]).toEqual(['#ffffff', DARK_BASE])
    expect(DARK_BASE).toBe('#1a1a1a')
    expect([anchors.light.primary, anchors.dark.primary]).toEqual(['#0c6871', '#4fc1cc'])
  })

  /**
   * Colour only where a role names it. Every neutral token (surfaces, edges, the ink, the text)
   * has no hue, and so does every shade of every neutral palette -- Mantine's stock palettes
   * included, so a stray `color="teal"` paints grey rather than Mantine's own teal.
   *
   * MUST-RUN mutation (M2): put the teal `#0c6871` in as `neutral[7]` -> this fails.
   * Mutation (M3): drop `...stock` from `colors` -> Mantine's teal is back and this fails.
   */
  it('carry hue only in the brand, the states and kraft', () => {
    const hued = /^(on)?(primary|success|warning|tertiary|destructive|error)/i
    for (const scheme of schemes) {
      for (const [token, value] of Object.entries(anchors[scheme])) {
        if (hued.test(token) || value.startsWith('rgba(')) continue
        expect(achromatic(value), `${scheme} ${token} ${value}`).toBe(true)
      }
      // ...and the accents ARE coloured: the brand is teal, not an ink.
      expect(achromatic(anchors[scheme].primary), `${scheme} primary`).toBe(false)
    }
    for (const name of allPalettes) {
      if (['brand', 'ok', 'pending', 'kraft', 'danger', 'red'].includes(name)) continue
      for (const shade of merged.colors[name] ?? []) {
        expect(achromatic(shade), `${name} ${shade}`).toBe(true)
      }
    }
  })

  /** WCAG 1.4.3: every ink at 4.5:1 on every surface it may sit on, in both schemes. */
  it('keep text at 4.5:1 or better on every surface', () => {
    for (const scheme of schemes) {
      const a = anchors[scheme]
      const surfaces = [a.background, a.card, a.popover, a.surfaceContainerHigh, a.muted]
      for (const surface of surfaces) {
        expect(contrastRatio(a.foreground, surface), `${scheme} fg/${surface}`).toBeGreaterThan(12)
        expect(
          contrastRatio(a.mutedForeground, surface),
          `${scheme} muted-fg/${surface}`,
        ).toBeGreaterThanOrEqual(4.5)
      }
      // The brand, green, amber and kraft read on every surface, `--muted` included.
      for (const ink of [a.primary, a.success, a.warning, a.tertiary]) {
        for (const surface of surfaces) {
          expect(contrastRatio(ink, surface), `${scheme} ${ink}/${surface}`).toBeGreaterThanOrEqual(
            4.5,
          )
        }
      }
      // Each tinted container's ink on it, and each fill's label on it.
      for (const [ink, fill] of [
        [a.onPrimaryContainer, a.primaryContainer],
        [a.onSuccessContainer, a.successContainer],
        [a.onWarningContainer, a.warningContainer],
        [a.onTertiaryContainer, a.tertiaryContainer],
        [a.primaryForeground, a.primary],
        [a.primaryForeground, a.primaryHover],
        [a.successForeground, a.success],
        [a.warningForeground, a.warning],
        [a.tertiaryForeground, a.tertiary],
        [a.inkForeground, a.ink],
      ] as const) {
        expect(contrastRatio(ink, fill), `${scheme} ${ink}/${fill}`).toBeGreaterThanOrEqual(4.5)
      }
      // The red is never set on `--muted` (4.1:1); everywhere else it reads.
      for (const surface of [a.background, a.card, a.popover, a.errorContainer]) {
        expect(
          contrastRatio(a.destructive, surface),
          `${scheme} destructive/${surface}`,
        ).toBeGreaterThanOrEqual(4.5)
      }
      expect(contrastRatio(a.onPrimaryContainer, a.primaryContainer)).toBeGreaterThanOrEqual(4.5)
      expect(contrastRatio(a.inverseOnSurface, a.inverseSurface)).toBeGreaterThanOrEqual(4.5)
    }
  })

  /** WCAG 1.4.11: the control edge and the focus ring at 3:1 on every surface. */
  it('keep control edges and the ring at 3:1 or better', () => {
    for (const scheme of schemes) {
      const a = anchors[scheme]
      for (const surface of [a.background, a.card, a.popover]) {
        expect(
          contrastRatio(a.input, surface),
          `${scheme} input/${surface}`,
        ).toBeGreaterThanOrEqual(3)
        expect(contrastRatio(a.ring, surface), `${scheme} ring/${surface}`).toBeGreaterThanOrEqual(
          3,
        )
      }
    }
  })
})

describe('Mantine’s own variables', () => {
  /**
   * The slots Mantine paints from without asking a palette: body, text, dimmed, placeholder,
   * links, errors, the default (Secondary) variant and disabled controls.
   *
   * MUST-RUN mutation (G1): drop `'--mantine-color-error'` from `schemeVariables` -> a field in
   * error is Mantine's `red-6`/`red-8` shade instead of the destructive token and this fails.
   * Mutation (G2): drop `'--mantine-color-dimmed'` -> `gray-6`/`dark-2`, not the token; fails.
   */
  it('read the spec tokens in both schemes', () => {
    const vars = effective()
    for (const scheme of schemes) {
      const v = vars[scheme]
      const a = anchors[scheme]
      const at = (name: string) => resolve(v[name] ?? '', v)
      expect(at('--mantine-color-body'), scheme).toBe(a.background)
      expect(at('--mantine-color-text'), scheme).toBe(a.foreground)
      expect(at('--mantine-color-dimmed'), scheme).toBe(a.mutedForeground)
      expect(at('--mantine-color-placeholder'), scheme).toBe(a.mutedForeground)
      expect(at('--mantine-color-anchor'), scheme).toBe(a.primary)
      expect(at('--mantine-color-error'), scheme).toBe(a.destructive)
      expect(at('--mantine-primary-color-filled'), scheme).toBe(a.primary)
      expect(at('--mantine-color-default-color'), scheme).toBe(a.foreground)
      expect(at('--mantine-color-default-border'), scheme).toBe(a.foreground)
      expect(at('--mantine-color-default'), scheme).toBe('transparent')
      expect(at('--mantine-color-disabled-color'), scheme).toBe(a.disabledForeground)
    }
  })

  it('make Mantine’s own transitions respect "reduce motion"', () => {
    // Mutation: `respectReducedMotion: false` -> fails. The CSS half is in reset.css and is
    // measured by `npm run a11y` under `reducedMotion: 'reduce'`.
    expect(theme.respectReducedMotion).toBe(true)
  })

  it('underline every link, since its colour is the text colour (WCAG 1.4.1)', () => {
    // Mutation: `underline: 'hover'` -> fails.
    expect(theme.components?.Anchor?.defaultProps).toMatchObject({ underline: 'always' })
  })
})

describe('the palettes', () => {
  /**
   * A `color=` prop picks a role: `brand` the teal, `ok` green, `pending` amber, `kraft` the
   * decorative tertiary, `danger` and Mantine's `red` the destructive red; every other palette --
   * `gray`, `dark` and the stock ones -- is the neutral ink.
   *
   * MUST-RUN mutation (P1): drop the `paletteVariables` loop from `schemeVariables` -> Mantine's
   * shade-derived `brand-light` and `danger-text` win and this fails.
   * Mutation (P2): map `ok` onto the warning tokens in `roles` -> fails.
   */
  it('paint each role its own tokens in both schemes', () => {
    const vars = effective()
    const roleTokens: Record<string, [Token, Token, Token, Token]> = {
      brand: ['primary', 'primary', 'primaryContainer', 'primary'],
      ok: ['success', 'success', 'successContainer', 'onSuccessContainer'],
      pending: ['warning', 'warning', 'warningContainer', 'onWarningContainer'],
      kraft: ['tertiary', 'tertiary', 'tertiaryContainer', 'onTertiaryContainer'],
      danger: ['destructive', 'destructive', 'errorContainer', 'onErrorContainer'],
      red: ['destructive', 'destructive', 'errorContainer', 'onErrorContainer'],
    }
    const neutralTokens: [Token, Token, Token, Token] = ['foreground', 'ink', 'muted', 'foreground']
    for (const scheme of schemes) {
      const v = vars[scheme]
      const a = anchors[scheme]
      for (const name of allPalettes) {
        const [ink, fill, light, lightColor] = roleTokens[name] ?? neutralTokens
        const at = (s: string) => resolve(v[`--mantine-color-${name}-${s}`] ?? '', v)
        const where = `${scheme} ${name}`
        expect(at('text'), where).toBe(a[ink])
        expect(at('filled'), where).toBe(a[fill])
        expect(at('light'), where).toBe(a[light])
        expect(at('light-color'), where).toBe(a[lightColor])
        expect(at('outline'), where).toBe(a[ink])
      }
    }
  })

  /** WCAG 1.4.3 on the tinted chip a `light` control paints, and on the hover of a red ghost. */
  it('keep light-variant text at 4.5:1 or better on its fill', () => {
    const vars = effective()
    for (const scheme of schemes) {
      const v = vars[scheme]
      for (const name of allPalettes) {
        const at = (s: string) => resolve(v[`--mantine-color-${name}-${s}`] ?? '', v)
        expect(contrastRatio(at('light-color'), at('light')), `${scheme} ${name}`).toBeGreaterThan(
          4.5,
        )
        if (name === 'danger') {
          expect(contrastRatio(at('light-color'), at('light-hover'))).toBeGreaterThan(4.5)
        }
      }
    }
  })
})

describe('filled controls', () => {
  /**
   * A filled Button, Badge or ActionIcon is text on the palette's fill, at rest and on hover. The
   * dark scheme's primary fill is WHITE, so Mantine's hard-coded white label would vanish.
   *
   * MUST-RUN mutation (F1): remove `variantColorResolver` from the theme -> a filled control's
   * label is Mantine's white again, white on white in dark, and this fails.
   * Mutation (F2): point `--taldro-on-filled-*` at `primary` instead of `primaryForeground` -> fails.
   */
  it('keep their label at 4.5:1 or better in both schemes, at rest and on hover', () => {
    const vars = effective()
    for (const scheme of schemes) {
      const v = vars[scheme]
      for (const name of allPalettes) {
        // The merged theme's resolver: Mantine's own default when the theme sets none.
        const c = merged.variantColorResolver({ color: name, theme: merged, variant: 'filled' })
        const text = resolve(c?.color ?? '', v)
        for (const state of [c?.background ?? '', c?.hover ?? '']) {
          const fill = resolve(state, v)
          expect(
            contrastRatio(text, fill),
            `${scheme} ${name}: ${text} on ${fill}`,
          ).toBeGreaterThanOrEqual(4.5)
        }
      }
    }
  })

  it('name the primary palette when a Button has no colour of its own', () => {
    const v = theme.variantColorResolver?.({ color: 'brand', theme: merged, variant: 'filled' })
    expect(v?.color).toBe('var(--taldro-on-filled-brand)')
    expect(resolve(v?.color ?? '', effective().dark)).toBe(anchors.dark.primaryForeground)
    expect(resolve(v?.color ?? '', effective().light)).toBe(anchors.light.primaryForeground)
  })

  /**
   * A bare `<Badge>`, a Chip with no colour and a filled Checkbox take their label and tick from
   * Mantine's stylesheet (white), not from `variantColorResolver`.
   * MUST-RUN mutation (F5): remove the `vars` from `Badge` in the theme -> this fails.
   * MUST-RUN mutation (F6): remove the `vars` from `Checkbox` in the theme -> this fails.
   * MUST-RUN mutation (F7): remove the `vars` from `Chip` in the theme -> this fails.
   * MUST-RUN mutation (F8): remove the `vars` from `Radio` in the theme -> this fails.
   */
  it('give a bare Badge, a bare Chip, a filled Checkbox and a Radio the fill’s ink', () => {
    type Vars = (t: typeof merged, p: object, c: undefined) => { root?: Record<string, string> }
    const badge = theme.components?.Badge?.vars as Vars | undefined
    const chip = theme.components?.Chip?.vars as Vars | undefined
    const checkbox = theme.components?.Checkbox?.vars as Vars | undefined
    const radio = theme.components?.Radio?.vars as Vars | undefined
    const cases = [
      badge?.(merged, {}, undefined).root?.['--badge-color'],
      chip?.(merged, {}, undefined).root?.['--chip-color'],
      checkbox?.(merged, {}, undefined).root?.['--checkbox-icon-color'],
      checkbox?.(merged, { color: 'danger' }, undefined).root?.['--checkbox-icon-color'],
      radio?.(merged, {}, undefined).root?.['--radio-icon-color'],
    ]
    expect(cases).toEqual([
      'var(--taldro-on-filled-brand)',
      'var(--taldro-on-filled-brand)',
      'var(--taldro-on-filled-brand)',
      'var(--taldro-on-filled-danger)',
      'var(--taldro-on-filled-brand)',
    ])
    const vars = effective()
    for (const scheme of schemes) {
      for (const c of cases) {
        const name = /on-filled-(\w+)/.exec(c ?? '')?.[1] ?? ''
        const fill = resolve(`var(--mantine-color-${name}-filled)`, vars[scheme])
        expect(
          contrastRatio(resolve(c ?? '', vars[scheme]), fill),
          `${scheme} ${name}`,
        ).toBeGreaterThanOrEqual(4.5)
      }
    }
    // An explicit variant goes through the resolver; an outline Checkbox ticks in its own colour.
    expect(badge?.(merged, { variant: 'light' }, undefined).root).toEqual({})
    expect(checkbox?.(merged, { variant: 'outline' }, undefined).root).toEqual({})
  })

  it('keep Mantine’s answer for an explicit shade, a raw colour and autoContrast', () => {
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
  type Vars = (t: typeof merged, p: object, c: undefined) => { root?: Record<string, string> }
  const vars = theme.components?.Switch?.vars as Vars | undefined

  /**
   * WCAG 1.4.11: a checked Switch's thumb is the page colour (components.css) on an ink track, so
   * the two are the page colour against the ink -- 21:1, or the red's ratio for `danger`.
   *
   * MUST-RUN mutation (S1): remove the `vars` from `Switch` in the theme -> no track variable is
   * set and this fails.
   */
  it('puts the page-coloured thumb on the ink at 3:1 or better', () => {
    const v = effective()
    for (const scheme of schemes) {
      for (const color of [undefined, ...allPalettes]) {
        const track = vars?.(merged, color === undefined ? {} : { color }, undefined).root?.[
          '--switch-color'
        ]
        expect(track, `${scheme} ${String(color)}`).toBeDefined()
        const fill = resolve(track ?? '', v[scheme])
        expect(
          contrastRatio(anchors[scheme].background, fill),
          `${scheme} ${String(color)}`,
        ).toBeGreaterThanOrEqual(3)
      }
    }
    expect(vars?.(merged, { color: 'brand.7' }, undefined).root).toEqual({})
    expect(vars?.(merged, { color: '#123456' }, undefined).root).toEqual({})
  })
})

describe('the legacy variables', () => {
  /** Every module under src/, as text. */
  const sources = import.meta.glob(['./**/*.{ts,tsx}', '!./**/*.test.{ts,tsx}'], {
    query: '?raw',
    import: 'default',
    eager: true,
  })

  /** A stylesheet as text: vitest blanks CSS imports, `?raw` included (see theme.tokens.test.ts). */
  async function stylesheet(path: string): Promise<string> {
    const fsModule = 'node:fs/promises'
    const fs = (await import(/* @vite-ignore */ fsModule)) as {
      readFile: (url: URL, encoding: 'utf8') => Promise<string>
    }
    return fs.readFile(new URL(path, import.meta.url), 'utf8')
  }

  /**
   * The pre-monochrome `--taldro-*` aliases are retired: the theme no longer defines them, so a
   * call site that reads one paints nothing. Only the theme's own per-palette variables remain.
   *
   * Mutation (X3): put `bg="var(--taldro-surface-variant)"` on a `Text` in `PlanNotice` -> fails
   * naming the variable.
   */
  it('are retired: nothing reads a --taldro- name but the per-palette ones', async () => {
    const sheets = await Promise.all(
      ['reset', 'components', 'labels', 'brand', 'printers'].map((n) =>
        stylesheet(`./styles/${n}.css`),
      ),
    )
    const read = new Set<string>()
    for (const text of [...Object.values(sources), ...sheets]) {
      if (typeof text !== 'string') continue
      for (const m of text.matchAll(/var\((--taldro-[\w-]+)/g)) read.add(m[1] ?? '')
    }
    expect(Object.keys(sources).length).toBeGreaterThan(30)
    const vars = effective()
    const stray = [...read].filter(
      (name) => !/^--taldro-(on-filled|switch-on)-/.test(name) && name !== '--taldro-pressed',
    )
    expect(stray).toEqual([])
    expect(Object.keys(vars.light).filter((v) => /^--taldro-(surface|outline)/.test(v))).toEqual([])
  })
})

describe('a pressed button', () => {
  type Vars = (t: typeof merged, p: object, c: undefined) => { root?: Record<string, string> }
  const button = theme.components?.Button?.vars as Vars | undefined
  const actionIcon = theme.components?.ActionIcon?.vars as Vars | undefined
  const pressed = (vars: Vars | undefined, p: object) =>
    vars?.(merged, p, undefined).root?.['--taldro-pressed']

  /**
   * Spec section 5: pressed is its own state, not the hover. A filled control goes to its role's
   * pressed fill; an unfilled neutral to the ghost's 12% wash; an unfilled coloured control stays
   * on the one container its ink keeps 4.5:1 on. `components.css` paints `:active` from it.
   *
   * Mutation (B1): return `{}` from `pressedVars` -> every case is undefined and this fails.
   */
  it('takes the spec pressed fill for its palette and variant', () => {
    expect(pressed(button, {})).toBe('var(--primary-pressed)')
    expect(pressed(button, { color: 'gray' })).toBe('var(--ink-pressed)')
    expect(pressed(button, { variant: 'default' })).toBe('var(--muted)')
    expect(pressed(button, { variant: 'default', color: 'gray' })).toBe('var(--muted)')
    expect(pressed(button, { variant: 'subtle', color: 'gray' })).toBe('var(--state-pressed)')
    expect(pressed(button, { variant: 'subtle' })).toBe('var(--primary-container)')
    expect(pressed(button, { variant: 'subtle', color: 'danger' })).toBe('var(--error-container)')
    expect(pressed(button, { color: 'danger' })).toBe('var(--destructive-hover)')
    expect(pressed(actionIcon, { color: 'gray' })).toBe('var(--state-pressed)')
    expect(pressed(actionIcon, { color: 'danger' })).toBe('var(--error-container)')
    expect(button?.(merged, { color: '#123456' }, undefined).root).toEqual({})
    // The pressed fill differs from the hover it replaces, in both schemes.
    const v = effective()
    for (const scheme of schemes) {
      expect(resolve('var(--primary-pressed)', v[scheme])).not.toBe(
        resolve('var(--primary-hover)', v[scheme]),
      )
      expect(resolve('var(--muted)', v[scheme])).not.toBe(anchors[scheme].secondaryHover)
    }
  })
})

describe('a dialog', () => {
  /**
   * Spec sections 1 and 7: the scrim is the `--scrim` token, and nothing behind a dialog blurs.
   *
   * Mutation (D1): put `blur: 2` back in the Modal's default `overlayProps` -> fails.
   */
  it('dims with the scrim token and blurs nothing', () => {
    const props = theme.components?.Modal?.defaultProps as
      | { overlayProps?: Record<string, unknown> }
      | undefined
    expect(props?.overlayProps).toEqual({ color: 'var(--scrim)', backgroundOpacity: 1 })
    expect(anchors.light.scrim).toBe('rgba(0, 0, 0, 0.4)')
    expect(anchors.dark.scrim).toBe('rgba(0, 0, 0, 0.7)')
  })
})

describe('the spacing scale', () => {
  // Mutation: set `spacing.xs` back to Mantine's 6px (or `xl` to 36px) -> this fails.
  it('maps every Mantine key onto the spec steps 4, 8, 12, 16, 24, 32', () => {
    const steps = new Set(['4px', '8px', '12px', '16px', '24px', '32px'])
    const keys = ['xs', 'sm', 'md', 'lg', 'xl'] as const
    for (const key of keys) {
      expect(steps.has(merged.spacing[key]), `spacing.${key} = ${merged.spacing[key]}`).toBe(true)
    }
  })
})
