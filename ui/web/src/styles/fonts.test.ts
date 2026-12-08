import { describe, expect, it } from 'vitest'

import { DISPLAY_FACE, theme } from '@/theme'

/**
 * The display face ships with the web, as it does with the apps (release polish 2026-12-08). The
 * headings named a locally installed "DejaVu Sans" and nothing else, so on a Mac, an iPhone or
 * Windows the web set them in the system sans while the apps set them in the bundled DejaVu Sans
 * Bold: one brand in two typefaces, which is what the owner saw.
 *
 * jsdom loads no fonts, so these hold the wiring as text; the real check is a browser on staging
 * (`document.fonts.check('700 16px "taldro display"')`, the woff2 request, no CSP report).
 */
type Fs = { readFile: (url: URL, encoding: 'utf8') => Promise<string> }

async function read(relative: string): Promise<string> {
  const fsModule = 'node:fs/promises'
  const fs = (await import(/* @vite-ignore */ fsModule)) as Fs
  // Through a variable: Vite rewrites a literal `new URL('./x', import.meta.url)` to an asset URL.
  const path = relative
  return fs.readFile(new URL(path, import.meta.url), 'utf8')
}

const css = async () => (await read('./fonts.css')).replace(/\/\*[\s\S]*?\*\//g, '')

describe('the display face', () => {
  /** Mutation (F1): drop `${DISPLAY_FACE}, ` from `headings.fontFamily` -> fails. */
  it('heads every heading', () => {
    expect(theme.headings?.fontFamily?.startsWith(`${DISPLAY_FACE},`)).toBe(true)
    expect(theme.headings?.fontWeight).toBe('700')
  })

  /** Mutation (F2): `font-display: block` -> fails; a slow connection would paint no headings. */
  it('is declared as the bundled woff2, swapped in rather than waited for', async () => {
    const sheet = await css()
    const face = /@font-face\s*\{([^}]*)\}/.exec(sheet)?.[1] ?? ''
    expect(face).toMatch(/font-family:\s*'taldro display'/)
    expect(face).toMatch(/url\('\.\.\/assets\/fonts\/dejavu-sans-bold\.woff2'\) format\('woff2'\)/)
    expect(face).toMatch(/font-weight:\s*700/)
    expect(face).toMatch(/font-display:\s*swap/)
  })

  /** Mutation (F3): drop `import '@/styles/fonts.css'` from `main.tsx` -> fails. */
  it('is loaded by the app entry', async () => {
    expect(await read('../main.tsx')).toMatch(/^import '@\/styles\/fonts\.css'$/m)
  })

  it('sets the wordmark in the same face as the mark', async () => {
    expect(await css()).toMatch(
      /\.taldro-wordmark\s*\{[^}]*font-family:\s*var\(--mantine-font-family-headings\)/,
    )
  })
})
