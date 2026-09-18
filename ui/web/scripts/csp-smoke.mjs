/**
 * Serve the real `dist` under the real CSP and assert the app mounts AND is styled.
 *
 *   npm run build
 *   npm run csp:smoke                  # -> exits non-zero on a regression
 *   PW=/path/to/checkout npm run csp:smoke
 *
 * This is the check that would have caught the unstyled staging deployment, and the only one
 * that CAN: jsdom evaluates no CSS and enforces no CSP, so every unit test in this package is
 * blind to the whole class. What it measures is not "does a style element exist" but "did the
 * browser ACCEPT it" — a blocked `<style>` is still in the DOM, still has its text, and reports
 * nothing; only `.sheet === null` distinguishes it, which is exactly how the bug hid.
 *
 * Playwright is deliberately not a dependency of this package — same trade as `scripts/shots.mjs`:
 * a browser download in `npm ci` to serve a check that runs on demand is a poor one. The CI-side
 * approximation is `ui/server/tests/csp.rs`, which asserts the policy and the bundle agree
 * without a browser. Point `PW` at any checkout that has `playwright-core`.
 *
 * The CSP is READ FROM `ui/server/src/headers.rs`, never copied: a smoke test that carried its
 * own copy of the policy would keep passing after someone tightened the real one.
 */
import { createServer } from 'node:http'
import { readFile } from 'node:fs/promises'
import { extname, join, normalize } from 'node:path'
import { fileURLToPath } from 'node:url'

const HERE = fileURLToPath(new URL('.', import.meta.url))
const DIST = process.env.DIST ?? join(HERE, '..', 'dist')
const HEADERS_RS = process.env.HEADERS_RS ?? join(HERE, '..', '..', 'server', 'src', 'headers.rs')
const PW = process.env.PW ?? 'playwright-core'

/** The `CSP` constant out of the Rust source, with its line continuations joined. */
async function readCsp() {
  const src = await readFile(HEADERS_RS, 'utf8')
  const m = /pub const CSP: &str = "([\s\S]*?)";/.exec(src)
  if (m === null) throw new Error(`no CSP constant found in ${HEADERS_RS}`)
  // A Rust string continues across a `\` + newline + leading indentation.
  return m[1].replace(/\\\s*\n\s*/g, '').trim()
}

const MIME = {
  '.html': 'text/html',
  '.js': 'text/javascript',
  '.css': 'text/css',
  '.svg': 'image/svg+xml',
  '.json': 'application/json',
}

/** `ui/server`'s routing rule, in the small: assets, the SPA fallback, and a 401 for the API. */
function serve(csp) {
  const server = createServer(async (req, res) => {
    const path = new URL(req.url, 'http://localhost').pathname
    res.setHeader('Content-Security-Policy', csp)
    if (path.startsWith('/api/v1')) {
      res.writeHead(401, { 'Content-Type': 'application/json' })
      res.end(JSON.stringify({ error: { code: 'unauthorized', message: 'no session' } }))
      return
    }
    const rel = normalize(path)
      .replace(/^(\.\.[/\\])+/, '')
      .replace(/^\//, '')
    const last = rel.split('/').pop() ?? ''
    const file = last.includes('.') ? rel : 'index.html'
    try {
      const body = await readFile(join(DIST, file))
      res.writeHead(200, { 'Content-Type': MIME[extname(file)] ?? 'application/octet-stream' })
      res.end(body)
    } catch {
      res.writeHead(404).end('not found')
    }
  })
  return new Promise((resolve) => {
    server.listen(0, '127.0.0.1', () => resolve(server))
  })
}

const csp = await readCsp()
console.log(`CSP under test: ${csp}`)
const server = await serve(csp)
const { port } = server.address()

// See `auth-screenshots.mjs`: a `playwright-core` entry pointed at by path is CommonJS, and its
// `chromium` is on `.default` rather than on the namespace.
const pwmod = await import(PW)
const { chromium } =
  pwmod.chromium === undefined && pwmod.default !== undefined ? pwmod.default : pwmod

/** The pages the policy has to hold on. `/signin` was the only one until the mails arrived. */
const PAGES = ['/signin', '/forgot', '/reset?token=csp-smoke', '/verify?token=csp-smoke']

const failures = []
const browser = await chromium.launch()
for (const path of PAGES) {
  const page = await browser.newPage({ viewport: { width: 1280, height: 900 } })
  await page.addInitScript(() => {
    window.__cspViolations = []
    document.addEventListener('securitypolicyviolation', (e) => {
      window.__cspViolations.push(e.effectiveDirective)
    })
  })
  await page.goto(`http://127.0.0.1:${port}${path}`, { waitUntil: 'networkidle' })

  const probe = await page.evaluate(() => {
    // Does an inline style ATTRIBUTE apply? This is the half a nonce can never fix, and the half
    // that collapsed the grid and the app shell's offsets when it was blocked.
    const el = document.createElement('div')
    el.setAttribute('style', 'width: 123px')
    document.body.appendChild(el)
    const attrWidth = getComputedStyle(el).width
    el.remove()
    const styles = [...document.querySelectorAll('style')]
    return {
      rootChildren: document.getElementById('root')?.childElementCount ?? 0,
      bodyLength: document.body.innerHTML.length,
      styleCount: styles.length,
      blockedStyles: styles.filter((s) => s.sheet === null).length,
      colorScheme: document.documentElement.getAttribute('data-mantine-color-scheme'),
      attrWidth,
      violations: window.__cspViolations ?? [],
      href: window.location.href,
    }
  })
  await page.close()

  console.log(`${path}: ${JSON.stringify(probe)}`)
  const at = (msg) => failures.push(`${path}: ${msg}`)
  // The blank page: `#root` empty with `readyState` complete and nothing logged is what staging
  // served, and it is the state this asserts against first.
  if (probe.rootChildren === 0) at(`#root has no children (body ${probe.bodyLength}B)`)
  // The styling: a style element the browser REFUSED still exists and still has its text.
  if (probe.styleCount === 0) at('the app rendered no <style> element at all')
  if (probe.blockedStyles > 0) {
    at(`${probe.blockedStyles}/${probe.styleCount} <style> elements were blocked (.sheet === null)`)
  }
  if (probe.attrWidth !== '123px') at(`an inline style attribute was ignored (${probe.attrWidth})`)
  if (probe.colorScheme === null) at('data-mantine-color-scheme was never set')
  if (probe.violations.length > 0) {
    at(`CSP violations fired: ${[...new Set(probe.violations)].join(', ')}`)
  }
  // The two pages a mail opens must not still be carrying the token after they have painted.
  if (path.includes('token=') && probe.href.includes('csp-smoke')) {
    at('the link token is still in the URL after the page rendered')
  }
}

await browser.close()
server.close()

if (failures.length > 0) {
  console.error('\nFAIL:\n' + failures.map((f) => `  - ${f}`).join('\n'))
  process.exit(1)
}
console.log('\nOK: the app mounted and every style the browser was offered applied.')
