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
  // `find` alone: the Look up screen's **AI photo** option (#342) has to mount, take a
  // photograph and hand it over under the real policy -- data: URLs for the preview, no object
  // URL anywhere, and nothing of the photograph in any storage the browser keeps. `drafts` stays
  // off so the account pages below are unchanged by this.
  ai: {
    drafts: false,
    find: true,
    // Ask (#460): the proposal card has to mount, be operated and keep nothing under the policy.
    ask: true,
    actions: true,
    generic: false,
    smart_search: false,
    // Receipts (#377): read a pasted order confirmation, save it, open a stored receipt.
    receipts: true,
    receipt_inputs: { photo: 'off', pdf: true, text: true, max_lines: 40 },
  },
  plans: { mode: 'account' },
}
/** The one inventory the signed-in pass needs a scope for. */
const INV = {
  id: '22222222-2222-7222-8222-222222222222',
  name: 'Garage',
  role: 'owner',
  item_count: 1,
  numbering: 'auto',
  next_number: 42,
  reuse_numbers: false,
  created_at: '2026-01-01T00:00:00Z',
  updated_at: '2026-01-01T00:00:00Z',
}
const FIND_ANSWER = {
  draft: {
    name: 'Espressomaschine',
    description: 'A black espresso machine.',
    properties: {},
    tags: [],
    serial: null,
    confidence: 0.8,
    from_image: ['name'],
    model: 'smoke',
    generic: false,
  },
  candidates: [],
  sure: false,
  matched: 'meaning',
}
/**
 * Duplicate detection (#378): the drill already in the garage, as the New item form is told
 * about it once a name is typed. The second page **Open** opens asks for it by id.
 */
const DRILL = {
  id: '33333333-3333-7333-8333-000000000042',
  inventory_id: INV.id,
  name: 'Bohrmaschine',
  description: '',
  quantity: 1,
  tags: [],
  properties: {},
  child_count: 0,
  parent_id: null,
  image: null,
  number: null,
  created_at: '2026-01-01T00:00:00Z',
  updated_at: '2026-01-01T00:00:00Z',
}
const DUPLICATES = {
  results: [{ matches: [{ ...DRILL, path: [], signal: 'name', add_offer: true }] }],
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
/** Receipts (#377): one read, the stored receipt, and an item that already has one. */
const RECEIPT_TEXT =
  'Baumarkt Sued 2026-09-30 Akkuschrauber 89,99 EUR Summe 89,99 csp-smoke-receipt'
const RECEIPT = {
  id: '88888888-8888-7888-8888-000000000001',
  document_kind: 'image',
  mime: 'image/png',
  size: 68,
  shop: 'Baumarkt Sued',
  purchased_on: '2026-09-30',
  currency: 'EUR',
  total_minor: 8999,
  created_at: '2026-10-01T00:00:00Z',
  document_url: `/api/v1/inventories/${INV.id}/receipts/88888888-8888-7888-8888-000000000001/document`,
}
const RECEIPT_ANSWER = {
  document: 'order',
  shop: 'Baumarkt Sued',
  purchased_on: '2026-09-30',
  currency: 'EUR',
  total_minor: 8999,
  totals_agree: true,
  more: false,
  actions: 1,
  model: 'smoke',
  generic: false,
  lines: [
    {
      name: 'Akkuschrauber',
      kind: 'item',
      quantity: 1,
      line_total_minor: 8999,
      unit_price_minor: 8999,
      properties: {},
      offered: true,
      ticked: true,
      target: false,
      attach_default: false,
      duplicate: null,
      warranty: { until: '2028-09-30', source: 'default' },
    },
  ],
}
const BOUGHT = {
  ...DRILL,
  id: '33333333-3333-7333-8333-000000000043',
  name: 'Akkuschrauber',
  purchase: {
    price_minor: 8999,
    currency: 'EUR',
    purchased_on: '2026-09-30',
    shop: 'Baumarkt Sued',
    warranty_until: '2028-09-30',
    warranty_source: 'default',
    receipt_id: RECEIPT.id,
    receipt_url: RECEIPT.document_url,
  },
}
/** A one-pixel PNG: the stored receipt's bytes, served as the document route serves them. */
const PNG = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==',
  'base64',
)
const RAW_API = new Map([[`GET ${RECEIPT.document_url}`, PNG]])

// Ask actions (#460): a stored conversation whose answer carries a proposal -- two drills to
// choose from -- confirmed and undone under the real policy.
const THREAD_ID = '77777777-7777-7777-8777-000000000001'
const PROPOSAL_ID = '77777777-7777-7777-8777-000000000002'
const CHANGE_ID = '77777777-7777-7777-8777-000000000003'
const askDrill = (id, room) => ({
  id,
  name: 'Cordless drill',
  path: [{ id: `${id}-p`, name: room }],
})
const PROPOSAL = {
  id: PROPOSAL_ID,
  state: 'proposed',
  expires_at: '2099-01-01T00:00:00Z',
  change: null,
  ops: [
    {
      index: 0,
      op: 'move',
      items: [],
      choices: [
        askDrill('33333333-3333-7333-8333-0000000000a1', 'Garage'),
        askDrill('33333333-3333-7333-8333-0000000000a2', 'Basement'),
      ],
      to: { id: '33333333-3333-7333-8333-0000000000a3', name: 'Attic', path: [] },
      to_top: false,
      to_choices: [],
      value: '',
      amount: null,
      now_quantity: null,
      contents: [],
      contents_count: 0,
      blocked: null,
      blocked_by: null,
      yields_from: null,
    },
  ],
}
const ASK_THREAD = {
  id: THREAD_ID,
  title: 'move the drill to the attic',
  created_at: '2026-10-03T10:00:00Z',
  updated_at: '2026-10-03T10:00:00Z',
  messages: [
    {
      id: 'm1',
      role: 'user',
      body: 'move the drill to the attic',
      items: [],
      created_at: '2026-10-03T10:00:00Z',
    },
    {
      id: 'm2',
      role: 'assistant',
      body: 'Which drill do you mean?',
      items: [],
      created_at: '2026-10-03T10:00:01Z',
      proposal: PROPOSAL,
    },
  ],
}
const SIGNED_IN_API = new Map([
  ['GET /api/v1/me', ME],
  ['GET /api/v1/server', SERVER],
  ['GET /api/v1/inventories', [INV]],
  [`GET /api/v1/inventories/${INV.id}`, INV],
  [
    'GET /api/v1/me/ai',
    { access: 'taste', taste_remaining: 12, ai_consent_at: '2026-10-01T09:00:00Z' },
  ],
  [`POST /api/v1/inventories/${INV.id}/ai/find`, FIND_ANSWER],
  ['GET /api/v1/me/plan', FREE],
  ['POST /api/v1/me/plan/redeem', TEAMS],
  // The New item form (#374, #378, #420): where it goes, whether it is already here, and the
  // printers its Print label switch asks about.
  [`POST /api/v1/inventories/${INV.id}/placement`, { suggestion: null }],
  [`POST /api/v1/inventories/${INV.id}/duplicates`, DUPLICATES],
  [`GET /api/v1/inventories/${INV.id}/printers`, { printers: [], agents: [], setup_url: null }],
  // The item screen **Open** opens: the item, and what is filed inside it.
  [`GET /api/v1/inventories/${INV.id}/items/${DRILL.id}`, { ...DRILL, path: [] }],
  [`GET /api/v1/inventories/${INV.id}/items`, { items: [], next_cursor: null }],
  [`POST /api/v1/inventories/${INV.id}/ai/receipt`, RECEIPT_ANSWER],
  [`POST /api/v1/inventories/${INV.id}/receipts`, RECEIPT],
  [`POST /api/v1/inventories/${INV.id}/items`, BOUGHT],
  [`GET /api/v1/inventories/${INV.id}/receipts/${RECEIPT.id}`, RECEIPT],
  [`GET /api/v1/inventories/${INV.id}/items/${BOUGHT.id}`, { ...BOUGHT, path: [] }],
  [`GET /api/v1/inventories/${INV.id}/ai/threads`, { threads: [] }],
  [`GET /api/v1/inventories/${INV.id}/ai/threads/${THREAD_ID}`, ASK_THREAD],
  [
    `POST /api/v1/inventories/${INV.id}/ai/proposals/${PROPOSAL_ID}/confirm`,
    {
      ...PROPOSAL,
      state: 'confirmed',
      change: { change_id: CHANGE_ID, count: 1, undo_until: '2099-01-01T00:00:00Z', left: [] },
    },
  ],
  [`POST /api/v1/inventories/${INV.id}/ai/changes/${CHANGE_ID}/undo`, { undone: [], left: [] }],
])
const SIGNED_IN_PAGES = [
  '/account',
  '/account/plan',
  `/inv/${INV.id}/lookup`,
  `/inv/${INV.id}/items/new`,
  `/inv/${INV.id}/receipts/new`,
  `/inv/${INV.id}/items/${BOUGHT.id}`,
  `/inv/${INV.id}/ask/${THREAD_ID}`,
]

let signedIn = false
const unexpected = []

/** `ui/server`'s routing rule, in the small: assets, the SPA fallback, and the API answers. */
function serve(csp) {
  const server = createServer(async (req, res) => {
    const path = new URL(req.url, 'http://localhost').pathname
    res.setHeader('Content-Security-Policy', csp)
    if (path.startsWith('/api/v1')) {
      const raw = signedIn ? RAW_API.get(`${req.method} ${path}`) : undefined
      if (raw !== undefined) {
        // The document route's own headers (Decided question 8): sandboxed, never sniffed.
        res.setHeader('Content-Security-Policy', 'sandbox')
        res.writeHead(200, { 'Content-Type': 'image/png', 'X-Content-Type-Options': 'nosniff' })
        res.end(raw)
        return
      }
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

/**
 * **AI photo**, under the real policy (#342). The half no unit test can see: jsdom enforces no
 * CSP and has no canvas, so "the picker previews a `data:` URL and the browser accepts it" and
 * "the photograph reaches no storage" are both invisible there.
 *
 * It takes a real photograph -- a canvas, encoded as a JPEG in the page -- runs the find, hands
 * the answer to the create form, and then looks for the photograph's own bytes everywhere the
 * browser keeps anything: both web storages, the cookies, the address, the history state and
 * every request the page made but the find's own body.
 */
/**
 * The proposal card (#460) under the real policy: it mounts styled, a chip is picked, Do it and
 * Undo reach the server, and the proposal is kept in no storage the browser has.
 */
async function proposalUnderPolicy(page, at, logged, requests) {
  await page.getByText('AI suggestion — nothing has changed yet').waitFor()
  const doIt = page.getByRole('button', { name: 'Do it' })
  if (!(await doIt.isDisabled())) at('Do it was enabled before a drill was picked')
  await page.getByText('Cordless drill · Basement').click()
  await doIt.click()
  await page.getByText('Done — 1 change.').waitFor()
  await page.getByRole('button', { name: 'Undo' }).click()
  await page.getByText('Undone.').waitFor()
  const kept = await page.evaluate(async (id) => {
    const inStorage = (st) =>
      Array.from({ length: st.length }, (_, i) => `${st.key(i)}=${st.getItem(st.key(i))}`).some(
        (e) => e.includes(id),
      )
    return {
      local: inStorage(window.localStorage),
      session: inStorage(window.sessionStorage),
      violations: window.__cspViolations ?? [],
    }
  }, PROPOSAL_ID)
  console.log(`proposal: ${JSON.stringify(kept)}`)
  if (kept.local || kept.session) at('the proposal was written to page storage')
  if (kept.violations.length > 0) {
    at(`CSP violations fired on the card: ${[...new Set(kept.violations)].join(', ')}`)
  }
  for (const want of [
    `POST /api/v1/inventories/${INV.id}/ai/proposals/${PROPOSAL_ID}/confirm`,
    `POST /api/v1/inventories/${INV.id}/ai/changes/${CHANGE_ID}/undo`,
  ]) {
    if (!requests.some((r) => r.line === want)) at(`the card never sent ${want}`)
  }
  const sent = requests.find((r) => r.line.endsWith('/confirm'))?.body ?? ''
  const picked = '33333333-3333-7333-8333-0000000000a2'
  if (!sent.includes(picked)) at(`the confirm body did not carry the picked drill: ${sent}`)
  void logged
}

async function findUnderPolicy(page, at, logged, requests) {
  await page.getByRole('button', { name: 'AI photo' }).click()
  await page.evaluate(async () => {
    const canvas = document.createElement('canvas')
    canvas.width = 320
    canvas.height = 240
    const g = canvas.getContext('2d')
    g.fillStyle = '#20504f'
    g.fillRect(0, 0, 320, 240)
    const blob = await new Promise((resolve) => canvas.toBlob(resolve, 'image/jpeg', 0.9))
    const file = new File([blob], 'photo.jpg', { type: 'image/jpeg' })
    const data = new DataTransfer()
    data.items.add(file)
    const input = document.getElementById('photoFile')
    input.files = data.files
    input.dispatchEvent(new Event('change', { bubbles: true }))
  })
  // The preview is the data URL the request body was built from -- never an object URL, which
  // `img-src` does not allow and ESLint does not either.
  const preview = await page.locator('img.hero').getAttribute('src')
  if (preview === null || !preview.startsWith('data:image/jpeg;base64,')) {
    at(`the picked photo previewed as ${String(preview).slice(0, 24)}…, not a data: URL`)
    return
  }
  const bytes = preview.slice('data:image/jpeg;base64,'.length)
  // A distinctive slice of the photograph, long enough that a match is not a coincidence.
  const mark = bytes.slice(40, 120)

  await page.getByRole('button', { name: 'AI photo' }).click()
  await page.getByText('Nothing you have matches').waitFor()
  await page.getByRole('button', { name: 'Create it from this photo' }).click()
  // The field, not the drafted chip's dismiss beside it and not the property editor's key box:
  // all three answer to the accessible name "Name" on this form.
  const name = page.getByRole('textbox', { name: 'Name', exact: true })
  await name.waitFor()

  const seeded = await name.inputValue()
  if (seeded !== 'Espressomaschine') at(`the create form opened with "${seeded}", not the draft`)
  // The photograph came with it: the form is holding it, and the picker is showing it.
  const carried = await page.locator('img.hero').getAttribute('src')
  if (carried === null || !carried.includes(mark)) {
    at('the photograph did not reach the create form')
  }

  const kept = await page.evaluate(async (needle) => {
    const has = (v) => (typeof v === 'string' ? v : JSON.stringify(v ?? null)).includes(needle)
    const webStorage = (store) => {
      const values = []
      for (let i = 0; i < store.length; i += 1) {
        const k = store.key(i) ?? ''
        values.push(k, store.getItem(k) ?? '')
      }
      return values.some(has)
    }
    const databases = typeof indexedDB.databases === 'function' ? await indexedDB.databases() : []
    return {
      localStorage: webStorage(localStorage),
      sessionStorage: webStorage(sessionStorage),
      databases: databases.map((d) => d.name ?? ''),
      cookie: has(document.cookie),
      url: has(location.href),
      history: has(history.state),
      violations: window.__cspViolations ?? [],
    }
  }, mark)
  const carriedOut = requests.filter(
    (r) =>
      r.url.includes(mark) ||
      r.headers.includes(mark) ||
      (r.body.includes(mark) && !r.line.endsWith('/ai/find')),
  )
  const found = requests.filter((r) => r.line.endsWith('/ai/find') && r.body.includes(mark))
  console.log(
    `the find: ${JSON.stringify({ ...kept, otherRequests: carriedOut.map((r) => r.line), findBodies: found.length })}`,
  )
  const reached = [
    kept.localStorage ? 'localStorage' : null,
    kept.sessionStorage ? 'sessionStorage' : null,
    kept.databases.length > 0 ? `indexedDB (${kept.databases.join(', ')})` : null,
    kept.cookie ? 'cookie' : null,
    kept.url ? 'url' : null,
    kept.history ? 'history' : null,
  ].filter((x) => x !== null)
  if (reached.length > 0) at(`the photograph reached page storage: ${reached.join(', ')}`)
  if (kept.violations.length > 0) {
    at(`CSP violations fired during the find: ${[...new Set(kept.violations)].join(', ')}`)
  }
  if (carriedOut.length > 0) {
    at(`the photograph reached another request: ${carriedOut.map((r) => r.line).join(', ')}`)
  }
  // The positive half: without it, a surface that sent nothing would pass every check above.
  if (found.length !== 1) at(`the photograph went out in ${found.length} find bodies, not 1`)
  if (logged.some((t) => t.includes(mark))) at('the photograph reached the console')
}

/**
 * New item under the real policy (#378): type a name, let the hint arrive, and press **Open**.
 * The row has to mount with no violation, and **Open** has to open a SECOND page at the item --
 * `target="_blank"` with `rel="noopener"`, which no jsdom test can follow.
 */
async function duplicatesUnderPolicy(page, at) {
  await page.getByRole('textbox', { name: 'Name', exact: true }).fill('Bohrmaschine')
  await page.getByText('You may already have this:').waitFor({ timeout: 5000 })
  const [opened] = await Promise.all([
    page.context().waitForEvent('page'),
    page.getByRole('link', { name: 'Open' }).click(),
  ])
  await opened.waitForLoadState('networkidle')
  const want = `/inv/${INV.id}/items/${DRILL.id}`
  if (new URL(opened.url()).pathname !== want) at(`Open opened ${opened.url()}, not ${want}`)
  await opened.getByRole('heading', { level: 1, name: 'Bohrmaschine' }).waitFor({ timeout: 5000 })
  const seen = await Promise.all(
    [page, opened].map((p) => p.evaluate(() => window.__cspViolations ?? [])),
  )
  const opener = await opened.evaluate(() => window.opener === null)
  console.log(`duplicates: ${JSON.stringify({ opened: opened.url(), violations: seen, opener })}`)
  if (!opener) at('the opened item page can reach its opener (rel="noopener" missing)')
  if (seen.flat().length > 0) {
    at(`CSP violations fired around the hint: ${[...new Set(seen.flat())].join(', ')}`)
  }
  await opened.close()
}

/**
 * Receipts under the real policy (#377): paste an order confirmation, read it, save the line --
 * and look for the pasted text everywhere the browser keeps anything but the two request bodies
 * that carry it (the read, and the kept receipt).
 */
async function receiptUnderPolicy(page, at, logged, requests) {
  await page.getByLabel('Paste the text').fill(RECEIPT_TEXT)
  await page.getByRole('button', { name: 'Read with AI' }).click()
  await page.getByRole('checkbox', { name: 'Add Akkuschrauber' }).waitFor({ timeout: 5000 })
  await page.getByRole('button', { name: 'Save 1' }).click()
  await page.waitForURL(/\/items\?parent=root|\/items$/, { timeout: 5000 })
  const mark = 'csp-smoke-receipt'
  const kept = await page.evaluate((needle) => {
    const has = (v) => (typeof v === 'string' ? v : JSON.stringify(v ?? null)).includes(needle)
    const web = (store) => {
      for (let i = 0; i < store.length; i += 1) {
        const k = store.key(i) ?? ''
        if (has(k) || has(store.getItem(k) ?? '')) return true
      }
      return false
    }
    return {
      localStorage: web(localStorage),
      sessionStorage: web(sessionStorage),
      cookie: has(document.cookie),
      url: has(location.href),
      history: has(history.state),
      violations: window.__cspViolations ?? [],
    }
  }, mark)
  const carriers = requests.filter((r) => r.body.includes(mark)).map((r) => r.line)
  const allowed = new Set([
    `POST /api/v1/inventories/${INV.id}/ai/receipt`,
    `POST /api/v1/inventories/${INV.id}/receipts`,
  ])
  console.log(`the receipt: ${JSON.stringify({ ...kept, carriers })}`)
  const reached = Object.entries(kept)
    .filter(([k, v]) => k !== 'violations' && v === true)
    .map(([k]) => k)
  if (reached.length > 0) at(`the pasted receipt reached page storage: ${reached.join(', ')}`)
  if (kept.violations.length > 0) {
    at(`CSP violations fired during the receipt: ${[...new Set(kept.violations)].join(', ')}`)
  }
  const stray = carriers.filter((c) => !allowed.has(c))
  if (stray.length > 0) at(`the pasted receipt reached another request: ${stray.join(', ')}`)
  if (!carriers.includes(`POST /api/v1/inventories/${INV.id}/receipts`)) {
    at('the kept receipt was never uploaded')
  }
  if (logged.some((t) => t.includes(mark))) at('the pasted receipt reached the console')
}

/** A stored image receipt opens in a plain `<img>` under `img-src`, no object URL. */
async function storedReceiptUnderPolicy(page, at) {
  await page.getByRole('button', { name: 'Receipt', exact: true }).click()
  const img = page.getByRole('img', { name: 'Receipt' })
  await img.waitFor({ timeout: 5000 })
  const shown = await img.evaluate(async (el) => {
    if (!el.complete) await new Promise((r) => el.addEventListener('load', r, { once: true }))
    return { src: el.getAttribute('src'), width: el.naturalWidth }
  })
  const violations = await page.evaluate(() => window.__cspViolations ?? [])
  console.log(`the stored receipt: ${JSON.stringify({ ...shown, violations })}`)
  if (shown.width === 0) at('the stored receipt image did not render')
  if (shown.src !== RECEIPT.document_url) at(`the receipt image src is ${shown.src}`)
  if (violations.length > 0) at(`CSP violations around the receipt: ${violations.join(', ')}`)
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
  // On the context, so a page the app opens itself (**Open**, #378) is measured too.
  await page.context().addInitScript(() => {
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
const ACTS = new Map([
  ['/account/plan', redeemAndLook],
  [`/inv/${INV.id}/lookup`, findUnderPolicy],
  [`/inv/${INV.id}/items/new`, duplicatesUnderPolicy],
  [`/inv/${INV.id}/receipts/new`, receiptUnderPolicy],
  [`/inv/${INV.id}/items/${BOUGHT.id}`, storedReceiptUnderPolicy],
  [`/inv/${INV.id}/ask/${THREAD_ID}`, proposalUnderPolicy],
])
for (const path of SIGNED_IN_PAGES) {
  await visit(path, ACTS.get(path))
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
