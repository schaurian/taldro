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
 * Two passes. The anonymous pages get a 401 for every API call, as a browser with no session
 * does. The signed-in pages (#186: the account page and Settings → Plan) get the few answers in
 * `SIGNED_IN_API` and nothing else -- a call outside it is a failure, because a page that asks
 * for something new must be looked at, not silently served a 401. On `/account/plan` a key is
 * pasted and redeemed under the real policy, and then looked for everywhere a browser keeps
 * anything -- every record of every IndexedDB database, every entry of every cache, both web
 * storages, the cookies a script can see, the address, the history, the console and every
 * request the page made: the key must be in none of it but the one redeem body.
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

// --- the signed-in pass (#186) ---

/** A plan key's SHAPE: the payload is `{"jti":"csp-smoke"}` and the signature is words. */
const PLAN_KEY = 'taldro-plan-v1.eyJqdGkiOiJjc3Atc21va2UifQ.bm90LWEtcmVhbC1zaWduYXR1cmU'
const ME = {
  id: '11111111-1111-7111-8111-111111111111',
  email: 'smoke@example.test',
  display_name: 'Smoke',
  created_at: '2026-01-01T00:00:00Z',
  email_verified_at: '2026-01-01T00:00:00Z',
}
const SERVER = {
  version: '0.0.0-smoke',
  registration: 'open',
  email: true,
  ai: { drafts: false, ask: false, generic: false, smart_search: false },
  plans: { mode: 'account' },
}
const FREE = {
  plan: 'free',
  source: 'none',
  status: 'none',
  licensee: null,
  starts_at: null,
  expires_at: null,
  grace_until: null,
  key_id: null,
  redeemable: true,
  seats: null,
  items: { limit: 2000, used: 12, read_only: false },
  ai: null,
  held: [],
}
const TEAMS = {
  ...FREE,
  plan: 'teams',
  source: 'account',
  status: 'active',
  licensee: 'Smoke GmbH',
  starts_at: '2026-01-01T12:00:00Z',
  expires_at: '2099-01-01T12:00:00Z',
  grace_until: '2099-01-15T12:00:00Z',
  key_id: 'smoke-key',
  seats: { of: 8, used: 1, counts: 'members' },
  items: { limit: 20000, used: 12, read_only: false },
  held: [
    {
      key_id: 'smoke-key',
      plan: 'teams',
      licensee: 'Smoke GmbH',
      status: 'active',
      expires_at: '2099-01-01T12:00:00Z',
    },
  ],
}
const SIGNED_IN_API = new Map([
  ['GET /api/v1/me', ME],
  ['GET /api/v1/server', SERVER],
  ['GET /api/v1/inventories', []],
  ['GET /api/v1/me/plan', FREE],
  ['POST /api/v1/me/plan/redeem', TEAMS],
])
const SIGNED_IN_PAGES = ['/account', '/account/plan']

let signedIn = false
const unexpected = []

/** `ui/server`'s routing rule, in the small: assets, the SPA fallback, and the API answers. */
function serve(csp) {
  const server = createServer(async (req, res) => {
    const path = new URL(req.url, 'http://localhost').pathname
    res.setHeader('Content-Security-Policy', csp)
    if (path.startsWith('/api/v1')) {
      const answer = signedIn ? SIGNED_IN_API.get(`${req.method} ${path}`) : undefined
      if (answer !== undefined) {
        res.writeHead(200, { 'Content-Type': 'application/json' })
        res.end(JSON.stringify(answer))
        return
      }
      if (signedIn) unexpected.push(`${req.method} ${path}`)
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

/** The pages the policy has to hold on without a session. */
const PAGES = ['/signin', '/forgot', '/reset?token=csp-smoke', '/verify?token=csp-smoke']

const failures = []

/** The mount, the styling and the policy, measured on one open page. */
async function check(page, path, at) {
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
  console.log(`${path}: ${JSON.stringify(probe)}`)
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
  // A signed-in page that bounced to /signin was never measured at all.
  if (signedIn && !new URL(probe.href).pathname.endsWith(path)) {
    at(`landed on ${probe.href} instead of the page`)
  }
}

/**
 * Settings → Plan, under the real policy: paste a key, redeem it, and look for it everywhere a
 * browser keeps anything. jsdom has no IndexedDB, no Cache API and no real history; this has all
 * three, and it READS them -- every record of every object store of every database the origin
 * holds, and every entry of every cache -- rather than only asking whether one exists.
 */
async function redeemAndLook(page, at, logged, requests) {
  await page.getByLabel('Plan key').fill(PLAN_KEY)
  await page.getByRole('button', { name: 'Use this key' }).click()
  await page.getByText('Plan key accepted.').waitFor()
  const kept = await page.evaluate(async (key) => {
    const has = (v) => (typeof v === 'string' ? v : JSON.stringify(v ?? null)).includes(key)
    const done = (request) =>
      new Promise((resolve, reject) => {
        request.onsuccess = () => resolve(request.result)
        request.onerror = () => reject(request.error)
      })
    const webStorage = (store) => {
      const values = []
      for (let i = 0; i < store.length; i += 1) {
        const k = store.key(i) ?? ''
        values.push(k, store.getItem(k) ?? '')
      }
      return { entries: store.length, key: values.some(has) }
    }

    const databases = typeof indexedDB.databases === 'function' ? await indexedDB.databases() : []
    const idb = { databases: [], records: 0, key: false }
    for (const { name } of databases) {
      if (name === undefined || name === null) continue
      idb.databases.push(name)
      if (has(name)) idb.key = true
      const db = await done(indexedDB.open(name))
      for (const storeName of db.objectStoreNames) {
        const store = db.transaction(storeName, 'readonly').objectStore(storeName)
        const [values, keys] = await Promise.all([done(store.getAll()), done(store.getAllKeys())])
        idb.records += values.length
        if (has(storeName) || values.some(has) || keys.some(has)) idb.key = true
      }
      db.close()
    }

    const cacheStorage = { caches: [], entries: 0, key: false }
    for (const name of typeof caches === 'undefined' ? [] : await caches.keys()) {
      cacheStorage.caches.push(name)
      if (has(name)) cacheStorage.key = true
      const cache = await caches.open(name)
      for (const request of await cache.keys()) {
        cacheStorage.entries += 1
        const response = await cache.match(request)
        const body = response === undefined ? '' : await response.text()
        if (has(request.url) || has(body)) cacheStorage.key = true
      }
    }

    return {
      localStorage: webStorage(localStorage),
      sessionStorage: webStorage(sessionStorage),
      indexedDB: idb,
      cacheStorage,
      cookie: has(document.cookie),
      url: has(location.href),
      history: has(history.state),
      field: document.querySelector('textarea')?.value ?? '',
    }
  }, PLAN_KEY)
  const inConsole = logged.some((t) => t.includes(PLAN_KEY))
  // The key travels in ONE place: the body of the redeem. Not in any address, not in any header,
  // and not in the body of any other request.
  const carried = requests.filter(
    (r) =>
      r.url.includes(PLAN_KEY) ||
      r.headers.includes(PLAN_KEY) ||
      (r.body.includes(PLAN_KEY) && r.line !== 'POST /api/v1/me/plan/redeem'),
  )
  const redeemed = requests.filter(
    (r) => r.line === 'POST /api/v1/me/plan/redeem' && r.body.includes(PLAN_KEY),
  )
  console.log(
    `/account/plan after redeeming: ${JSON.stringify({ ...kept, console: inConsole, otherRequests: carried.map((r) => r.line), redeemBodies: redeemed.length })}`,
  )

  const reached = [
    kept.localStorage.key ? 'localStorage' : null,
    kept.sessionStorage.key ? 'sessionStorage' : null,
    kept.indexedDB.key ? 'indexedDB' : null,
    kept.cacheStorage.key ? 'cacheStorage' : null,
    kept.cookie ? 'cookie' : null,
    kept.url ? 'url' : null,
    kept.history ? 'history' : null,
  ].filter((s) => s !== null)
  if (reached.length > 0) at(`the plan key reached page storage: ${reached.join(', ')}`)
  // Nothing in this app opens IndexedDB or the Cache API. One that appears is new storage, to be
  // looked at before it is trusted -- whatever it holds today.
  if (kept.indexedDB.databases.length > 0 || kept.cacheStorage.caches.length > 0) {
    at(
      `the page opened storage this smoke does not expect: ${JSON.stringify({ databases: kept.indexedDB.databases, caches: kept.cacheStorage.caches })}`,
    )
  }
  if (kept.field !== '') at('the key field still holds the key after it was accepted')
  if (inConsole) at('the plan key reached the console')
  if (carried.length > 0) {
    at(`the plan key reached another request: ${carried.map((r) => r.line).join(', ')}`)
  }
  // The positive half: without it, a form that sent nothing would pass every check above.
  if (redeemed.length !== 1) at(`the key went out in ${redeemed.length} redeem bodies, not 1`)
}

const browser = await chromium.launch()

async function visit(path, act) {
  const page = await browser.newPage({ viewport: { width: 1280, height: 900 } })
  const logged = []
  page.on('console', (m) => logged.push(m.text()))
  page.on('pageerror', (e) => logged.push(String(e)))
  const requests = []
  page.on('request', (r) => {
    const url = new URL(r.url())
    requests.push({
      line: `${r.method()} ${url.pathname}`,
      url: r.url(),
      headers: JSON.stringify(r.headers()),
      body: r.postData() ?? '',
    })
  })
  await page.addInitScript(() => {
    window.__cspViolations = []
    document.addEventListener('securitypolicyviolation', (e) => {
      window.__cspViolations.push(e.effectiveDirective)
    })
  })
  await page.goto(`http://127.0.0.1:${port}${path}`, { waitUntil: 'networkidle' })
  const at = (msg) => failures.push(`${path}: ${msg}`)
  await check(page, path, at)
  if (act !== undefined) await act(page, at, logged, requests)
  await page.close()
}

for (const path of PAGES) await visit(path)
signedIn = true
for (const path of SIGNED_IN_PAGES) {
  await visit(path, path === '/account/plan' ? redeemAndLook : undefined)
}
signedIn = false
if (unexpected.length > 0) {
  failures.push(
    `signed-in pages asked for calls the smoke does not answer: ${[...new Set(unexpected)].join(', ')}`,
  )
}

await browser.close()
server.close()

if (failures.length > 0) {
  console.error('\nFAIL:\n' + failures.map((f) => `  - ${f}`).join('\n'))
  process.exit(1)
}
console.log(
  '\nOK: the app mounted, every style the browser was offered applied, and the key was kept nowhere.',
)
