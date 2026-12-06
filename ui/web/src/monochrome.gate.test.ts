import { describe, expect, it } from 'vitest'

/**
 * The monochrome spec's CI gate (docs/design/monochrome.md, section 10.5), over ALL of `src/`
 * rather than one lane's folders: no `#rrggbb`, `rgb(` or `rgba(` outside the token file and the
 * few places a literal is the point, and no backdrop blur anywhere (section 7).
 *
 * Read from disk: vitest blanks every CSS import, `?raw` included (see `theme.tokens.test.ts`).
 */
type Fs = {
  readdir: (url: URL, opts: { recursive: true }) => Promise<string[]>
  readFile: (url: URL, encoding: 'utf8') => Promise<string>
}

async function sources(): Promise<Map<string, string>> {
  const fsModule = 'node:fs/promises'
  const fs = (await import(/* @vite-ignore */ fsModule)) as Fs
  // Through a variable: Vite rewrites a literal `new URL('./x', import.meta.url)` to a served
  // asset URL, which `fs` refuses.
  const here = './'
  const root = new URL(here, import.meta.url)
  const out = new Map<string, string>()
  for (const path of await fs.readdir(root, { recursive: true })) {
    const p = path.replaceAll('\\', '/')
    if (!/\.(ts|tsx|css)$/.test(p) || /\.test\.(ts|tsx)$/.test(p)) continue
    if (p === 'api/schema.d.ts') continue
    out.set(p, await fs.readFile(new URL(p, root), 'utf8'))
  }
  return out
}

/** Comments say what a colour WAS; only code is held to the rule. A `//` after `:` is a URL. */
function code(text: string): string {
  return text.replace(/\/\*[\s\S]*?\*\//g, '').replace(/(^|[^:'"`])\/\/.*$/gm, '$1')
}

const colourLiteral = /#[0-9a-f]{6}(?:[0-9a-f]{2})?\b|#[0-9a-f]{3,4}\b(?![-\w])|\brgba?\(/i

/**
 * The files a literal may live in, and why. Anything else with one fails the build.
 */
const allowed: Record<string, string> = {
  'theme.ts': 'the token file: every colour is defined here',
  'components/QrCode.tsx': 'a printed, scanned code is black on white in both schemes',
  'styles/labels.css': 'the label sheet is printed on white paper',
  'styles/reset.css': 'the boot fallback before the theme loads, pinned to the anchors',
  'styles/components.css': 'the camera letterbox, black in both schemes',
  'screenshots/fixtures.ts': 'fixture photo swatches; the harness is not shipped',
}

describe('the colour-literal gate (spec section 10.5)', () => {
  /**
   * MUST-RUN mutation (G1): `<Text c="dimmed">` -> `<Text style={{ color: '#0c6871' }}>` in
   * `MembersPage` -> fails naming `routes/members/MembersPage.tsx`.
   * Mutation (G2): add `color: #0c6871;` to `styles/printers.css` -> fails naming that file.
   */
  it('finds no colour literal outside the token file and the listed exceptions', async () => {
    const files = await sources()
    // A walk that matched nothing would pass vacuously.
    expect(files.size).toBeGreaterThan(150)
    expect([...files.keys()]).toEqual(
      expect.arrayContaining(['routes/members/MembersPage.tsx', 'styles/printers.css']),
    )
    const offenders = [...files]
      .filter(([path, text]) => !(path in allowed) && colourLiteral.test(code(text)))
      .map(([path]) => path)
    expect(offenders).toEqual([])
  })

  /** Mutation (G3): put `blur: 2` back in a dialog's `overlayProps` -> fails naming the file. */
  it('blurs nothing behind anything (section 7)', async () => {
    const offenders = [...(await sources())]
      .filter(([, text]) => /\bblur\s*:|backdrop-filter|\bblur\(/.test(code(text)))
      .map(([path]) => path)
    expect(offenders).toEqual([])
  })
})
