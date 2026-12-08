import { describe, expect, it } from 'vitest'

/**
 * The spec rules that live in `components.css` because Mantine has no variable for them.
 *
 * jsdom evaluates no CSS and axe has no non-text-contrast rule, so neither the suite nor the a11y
 * audit sees these. They are held here as text: each rule must exist with its declaration, under
 * a selector that still names what it styles. Read from disk -- vitest blanks CSS imports.
 */
async function rules(): Promise<{ selector: string; body: string }[]> {
  const fsModule = 'node:fs/promises'
  const fs = (await import(/* @vite-ignore */ fsModule)) as {
    readFile: (url: URL, encoding: 'utf8') => Promise<string>
  }
  // Through a variable: Vite rewrites a literal `new URL('./x', import.meta.url)` to a served
  // asset URL, which `fs` refuses.
  const sheet = './components.css'
  const css = (await fs.readFile(new URL(sheet, import.meta.url), 'utf8')).replace(
    /\/\*[\s\S]*?\*\//g,
    '',
  )
  return [...css.matchAll(/([^{}]+)\{([^{}]*)\}/g)].map((m) => ({
    selector: (m[1] ?? '').replace(/\s+/g, ' ').trim(),
    body: (m[2] ?? '').replace(/\s+/g, ' ').trim(),
  }))
}

/** The declarations of every rule whose selector contains all of `parts`. */
async function declarations(...parts: string[]): Promise<string> {
  return (await rules())
    .filter((r) => parts.every((p) => r.selector.includes(p)))
    .map((r) => r.body)
    .join(' ')
}

describe('components.css', () => {
  /**
   * Section 5: the current nav entry carries a teal bar and weight 600 beside the tonal fill,
   * so the fill is never the only cue.
   * Mutation (C1): `box-shadow: inset 3px 0 0 var(--primary)` -> `box-shadow: none` -> fails.
   */
  it('marks the current nav entry with a brand bar and weight 600', async () => {
    expect(await declarations('.mantine-NavLink-root[data-active]')).toContain(
      'box-shadow: inset 3px 0 0 var(--primary)',
    )
    expect(await declarations('[data-active]', '.mantine-NavLink-label')).toContain(
      'font-weight: 600',
    )
    expect(await declarations("nav[aria-label='Account']", "[aria-current='page']")).toContain(
      'font-weight: 600',
    )
  })

  /**
   * Section 4 and WCAG 1.4.11: an input's edge is the 3:1 control edge, not the decorative border.
   * Mutation (C2): `--input-bd: var(--input)` -> `var(--border)` -> fails.
   */
  it('draws a field edge in the control colour', async () => {
    expect(await declarations(':not([data-error])', '.mantine-Input-input')).toContain(
      '--input-bd: var(--input)',
    )
    expect(await declarations('.mantine-Chip-label:not([data-checked]')).toContain(
      'border-color: var(--input)',
    )
  })

  /**
   * Section 4: an invalid field has a red edge at rest, and when it is focused it gets the ink
   * ring as well -- never red, and never the same picture as at rest (WCAG 2.4.7).
   * Mutation (C3): delete the `[data-error]` red box-shadow -> fails.
   * MUST-RUN mutation (C4): delete the `[data-error]` focus outline -> fails.
   */
  it('marks an invalid field in red, and a focused one with the ink ring', async () => {
    const rest = (await rules()).filter(
      (r) =>
        r.selector.includes('[data-error] .mantine-Input-input') && !r.selector.includes(':focus'),
    )
    expect(rest.map((r) => r.body).join(' ')).toContain('box-shadow: 0 0 0 1px var(--destructive)')
    const focused = await declarations('[data-error]', '.mantine-Input-input:is(:focus')
    expect(focused).toContain('outline: 2px solid var(--ring)')
    expect(focused).toContain('outline-offset: 2px')
    expect(focused).not.toMatch(/destructive/)
  })

  /**
   * Sections 1 and 7: a dialog is the dialog surface with a 1px edge -- black on black otherwise.
   * MUST-RUN mutation (C5): delete the Modal content background -> fails.
   */
  it('puts a dialog on its own surface with an edge', async () => {
    expect(await declarations('.mantine-Modal-content')).toContain(
      'background-color: var(--surface-container-high)',
    )
    expect(await declarations('.mantine-Modal-content')).toContain(
      'border: 1px solid var(--border)',
    )
    expect(await declarations('.mantine-Modal-header')).toContain(
      'background-color: var(--surface-container-high)',
    )
  })

  /**
   * Section 3: a disabled button keeps a 12% edge; pressed is its own fill, not the hover.
   * Mutation (C6): delete the disabled border rule -> fails.
   */
  it('gives a disabled button its edge and a pressed one its own fill', async () => {
    expect(await declarations('.mantine-Button-root', ':disabled')).toContain(
      'border: 1px solid var(--disabled-border)',
    )
    expect(await declarations('.mantine-Button-root:active')).toContain('var(--taldro-pressed')
    expect(await declarations('.mantine-Button-root')).toContain('--button-height-md: 44px')
  })

  /**
   * A tile's link covers its card, and anything else on the card sits above it.
   * Mutation (C-T1): drop `inset: 0` -> fails. Mutation (C-T2): drop the `z-index: 1` -> fails.
   */
  it('stretches a tile’s link over its card and keeps other controls above it', async () => {
    const after = await declarations('.taldro-tile', '.taldro-stretch::after')
    expect(after).toContain('position: absolute')
    expect(after).toContain('inset: 0')
    expect(await declarations('.taldro-tile', '.taldro-above')).toContain('z-index: 1')
  })
})
