/**
 * Accessibility audit of the PRODUCTION bundle: axe-core on every route, light and dark, desktop
 * and 390 px, plus the keyboard and motion checks axe cannot make.
 *
 *   npm run build
 *   npm run a11y                       # exits 1 on a serious or critical axe violation
 *   A11Y_FAIL_ON=moderate npm run a11y # stricter
 *   A11Y_JSON=/tmp/a11y.json npm run a11y
 *
 * Needs a Chromium for `playwright-core`: `npx playwright-core install chromium-headless-shell`
 * once (CI does it, cached). No API, no account: every request under /api/v1 is answered from the
 * fixtures below, signed out (401) for the auth pages and signed in for everything else, and a
 * request nothing here answers is a FAILURE -- a screen that asks for something new has to be
 * audited with a real answer, not with an error state.
 *
 * Besides axe, four checks are scripted because axe does not make them:
 *   - keyboard: Tab through each key screen (sign in, New item, find, Printers, Labels, Ask's proposal card) and fail
 *     on a stop with no visible focus indicator, a stop that is not visible at all, or a trap
 *     (focus that stops moving before it has left the page).
 *   - reduced motion: under `prefers-reduced-motion: reduce`, no element on a screen may still
 *     carry a transition or an animation longer than 10 ms.
 *   - photos: every `<img>` that shows an item photo is named (axe only checks that `alt` exists).
 *   - cut-off labels: no visible button label is wider than its button (Mantine clips it silently).
 */
import { createServer } from 'node:http'
import { readFile } from 'node:fs/promises'
import { writeFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { extname, join, normalize } from 'node:path'
import { fileURLToPath } from 'node:url'

const HERE = fileURLToPath(new URL('.', import.meta.url))
const DIST = process.env.DIST ?? join(HERE, '..', 'dist')
const FAIL_ON = process.env.A11Y_FAIL_ON ?? 'serious'
const VERBOSE = process.env.A11Y_VERBOSE === '1'
const IMPACTS = ['minor', 'moderate', 'serious', 'critical']
const require = createRequire(import.meta.url)
const AXE = await readFile(require.resolve('axe-core/axe.min.js'), 'utf8')
const pw = await import(process.env.PW ?? 'playwright-core')
const { chromium } = pw.chromium === undefined && pw.default !== undefined ? pw.default : pw

// --- fixtures ---

const T = '2026-09-28T10:00:00Z'
const INV = '22222222-2222-7222-8222-222222222222'
const id = (n) => `33333333-3333-7333-8333-${String(n).padStart(12, '0')}`
const ME = {
  id: '11111111-1111-7111-8111-111111111111',
  email: 'demo@example.test',
  display_name: 'Demo Owner',
  created_at: T,
  email_verified_at: T,
}
const SERVER = {
  version: '0.0.0-a11y',
  registration: 'open',
  email: true,
  ai: {
    drafts: true,
    find: true,
    ask: true,
    generic: false,
    smart_search: true,
    // Receipts (#377): the receipt page, its review, and the item's Purchase section.
    receipts: true,
    receipt_inputs: { photo: 'off', pdf: true, text: true, max_lines: 40 },
  },
}
const inventory = {
  id: INV,
  name: 'Workshop',
  role: 'owner',
  item_count: 4,
  numbering: 'auto',
  next_number: 42,
  reuse_numbers: false,
  created_at: T,
  updated_at: T,
}
const image = (n) => {
  const url = `/api/v1/inventories/${INV}/items/${id(n)}/image?v=1`
  return {
    url,
    thumb_url: `${url}&size=thumb`,
    mime: 'image/png',
    size: 68,
    width: 1,
    height: 1,
    updated_at: T,
  }
}
const item = (n, name, over = {}) => ({
  id: id(n),
  inventory_id: INV,
  parent_id: null,
  name,
  description: '',
  quantity: 1,
  number: `000-0${n}`,
  tags: [],
  properties: {},
  image: null,
  child_count: 0,
  deleted_at: null,
  created_at: T,
  updated_at: T,
  ...over,
})
const shelf = item(40, 'Shelf A', { child_count: 2, image: image(40) })
const RECEIPT_ID = '88888888-8888-7888-8888-000000000001'
const drill = item(42, 'Cordless drill', {
  parent_id: shelf.id,
  image: image(42),
  description: 'An 18 V cordless drill.',
  tags: ['tool', 'cordless'],
  properties: { brand: 'Bosch' },
  purchase: {
    price_minor: 8999,
    currency: 'EUR',
    purchased_on: '2026-09-30',
    shop: 'Baumarkt',
    warranty_until: '2028-09-30',
    warranty_source: 'default',
    receipt_id: RECEIPT_ID,
    receipt_url: `/api/v1/inventories/${INV}/receipts/${RECEIPT_ID}/document`,
  },
})
const saw = item(43, 'Jigsaw', { parent_id: shelf.id })
const ITEMS = [shelf, drill, saw]
const path = (it) => (it.parent_id === shelf.id ? [{ id: shelf.id, name: shelf.name }] : [])
const printer = {
  id: '44444444-4444-7444-8444-000000000001',
  agent_id: '55555555-5555-7555-8555-000000000001',
  queue: 'QL700',
  name: 'Werkstatt',
  is_default: true,
  content: 'qr_and_number',
  show_name: true,
  media: { width_mm: 62, length_mm: null, kind: 'continuous' },
  media_source: 'printer',
  manual_media: null,
  online: true,
  fits: true,
  waiting: 1,
}
const PRINTERS = {
  printers: [printer],
  agents: [
    {
      id: printer.agent_id,
      name: 'werkstatt-pi',
      version: '0.18.0',
      online: true,
      last_seen_at: T,
      queues: [
        {
          queue: 'QL700',
          make_model: 'Brother QL-700',
          media: printer.media,
          media_source: 'printer',
          printer_id: printer.id,
        },
        {
          queue: 'PT-P710BT',
          make_model: 'Brother PT-P710BT',
          media: null,
          media_source: null,
          printer_id: null,
        },
      ],
    },
  ],
  setup_url: null,
}
const job = {
  id: '66666666-6666-7666-8666-000000000001',
  printer_id: printer.id,
  printer_name: 'Werkstatt',
  item_id: drill.id,
  item_name: drill.name,
  state: 'waiting',
  reason: null,
  created_at: T,
  sent_at: null,
  finished_at: null,
}
const receiptLine = (name, over = {}) => ({
  name,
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
  ...over,
})
const RECEIPT_ANSWER = {
  document: 'receipt',
  shop: 'Baumarkt',
  purchased_on: '2026-09-30',
  currency: 'EUR',
  total_minor: 15999,
  totals_agree: false,
  more: true,
  actions: 1,
  model: 'a11y',
  generic: false,
  lines: [
    receiptLine('Akkuschrauber'),
    receiptLine('Cordless drill', {
      attach_default: true,
      duplicate: { ...drill, path: path(drill), signal: 'name', add_offer: true },
    }),
    receiptLine('Brezel', { kind: 'food', offered: false, ticked: false, warranty: null }),
  ],
}
const RECEIPT = {
  id: RECEIPT_ID,
  document_kind: 'text',
  mime: 'text/plain',
  size: 20,
  shop: 'Baumarkt',
  purchased_on: '2026-09-30',
  currency: 'EUR',
  total_minor: 8999,
  created_at: T,
  document_url: `/api/v1/inventories/${INV}/receipts/${RECEIPT_ID}/document`,
}
const THREAD = '77777777-7777-7777-8777-000000000001'
// Ask actions (#460): the card under the answer, in its hardest state to operate -- a choice of
// two items (radio chips), a second op (check boxes), a trash (the danger button).
const PROPOSAL_ID = '77777777-7777-7777-8777-000000000002'
const askItem = (it) => ({ id: it.id, name: it.name, path: path(it) })
const op = (over) => ({
  index: 0,
  op: 'move',
  items: [],
  choices: [],
  to: askItem(shelf),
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
  ...over,
})
const PROPOSAL = {
  id: PROPOSAL_ID,
  state: 'proposed',
  expires_at: '2099-01-01T00:00:00Z',
  ops: [
    op({ choices: [askItem(drill), askItem(saw)] }),
    op({ index: 1, op: 'trash', items: [askItem(saw)], to: null }),
  ],
  change: null,
}
const CONFIRMED = {
  ...PROPOSAL,
  state: 'confirmed',
  change: {
    change_id: '77777777-7777-7777-8777-000000000003',
    count: 2,
    undo_until: '2099-01-01T00:00:00Z',
    left: [],
  },
}
const thread = {
  id: THREAD,
  title: 'where is the drill?',
  created_at: T,
  updated_at: T,
  messages: [
    { id: 'm1', role: 'user', body: 'where is the drill?', items: [], created_at: T },
    {
      id: 'm2',
      role: 'assistant',
      body: 'The cordless drill is on Shelf A.',
      items: [{ id: drill.id, name: drill.name, path: path(drill) }],
      created_at: T,
      proposal: PROPOSAL,
    },
  ],
}
const PNG = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==',
  'base64',
)
const TAG = 'shelf-b-3'

/** The signed-in API: `[method, path regex, answer]`, first match wins. */
const I = `/api/v1/inventories/${INV}`
const API = [
  ['GET', /^\/api\/v1\/me$/, ME],
  ['GET', /^\/api\/v1\/server$/, SERVER],
  // The operator's backup card on /account, in its warning state: the one with the most to audit.
  [
    'GET',
    /^\/api\/v1\/server\/backup$/,
    {
      state: 'failing',
      interval_seconds: 86400,
      keep: 7,
      inventories: 1,
      last_attempt_at: '2026-12-25T03:00:00Z',
      last_success_at: '2026-12-24T03:00:00Z',
      last_error: 'Permission denied (os error 13) in TALDRO_BACKUP_DIR',
      last_error_at: '2026-12-25T03:00:00Z',
    },
  ],
  [
    'GET',
    /^\/api\/v1\/me\/ai$/,
    { access: 'all', taste_remaining: null, ai_consent_at: '2026-10-01T09:00:00Z' },
  ],
  [
    'GET',
    /^\/api\/v1\/me\/tokens$/,
    [
      {
        id: '88888888-8888-7888-8888-000000000001',
        name: 'Firefox on Linux',
        created_at: T,
        last_used_at: T,
        current: true,
        kind: 'session',
        expires_at: null,
        read_only: false,
      },
    ],
  ],
  // Reminders (docs/superpowers/specs/2026-12-25-reminders.md): every channel offered and one
  // task, so the account card and the item's maintenance section are audited filled in.
  [
    'GET',
    /^\/api\/v1\/me\/reminders$/,
    {
      warranty: true,
      warranty_days: 30,
      maintenance: true,
      email: true,
      ntfy_server: 'https://ntfy.sh',
      ntfy_topic: 'workshop-a11y',
      webhook_url: null,
      available_channels: ['email', 'ntfy', 'webhook'],
      send_hour_utc: 7,
    },
  ],
  [
    'GET',
    new RegExp(`^${I}/items/[^/]+/maintenance$`),
    {
      tasks: [
        {
          id: '99999999-9999-7999-8999-999999999999',
          item_id: drill.id,
          title: 'Replace the brushes',
          every: 6,
          unit: 'month',
          next_due: '2027-06-25',
          last_done: null,
        },
      ],
    },
  ],
  ['GET', /^\/api\/v1\/inventories$/, [inventory]],
  ['GET', new RegExp(`^${I}$`), inventory],
  ['GET', new RegExp(`^${I}/items/[^/]+/image$`), PNG],
  ['GET', new RegExp(`^${I}/items/${drill.id}$`), { ...drill, path: path(drill) }],
  ['GET', new RegExp(`^${I}/items/${saw.id}$`), { ...saw, path: path(saw) }],
  ['GET', new RegExp(`^${I}/items/${shelf.id}$`), { ...shelf, path: [] }],
  [
    'GET',
    new RegExp(`^${I}/items$`),
    (u) => ({
      items: u.searchParams.get('q')
        ? [drill]
        : u.searchParams.get('parent') === shelf.id
          ? [drill, saw]
          : [shelf],
      next_cursor: null,
    }),
  ],
  [
    'GET',
    new RegExp(`^${I}/search$`),
    { hits: [{ ...drill, path: path(drill), score: 0.9, matched: 'word' }] },
  ],
  [
    'GET',
    new RegExp(`^${I}/members$`),
    [
      {
        user_id: ME.id,
        email: ME.email,
        display_name: ME.display_name,
        role: 'owner',
        joined_at: T,
      },
      {
        user_id: '55555555-5555-7555-8555-000000000002',
        email: 'helper@example.test',
        display_name: 'Helper',
        role: 'editor',
        joined_at: T,
      },
    ],
  ],
  [
    'GET',
    new RegExp(`^${I}/invites$`),
    [
      {
        id: '66666666-6666-7666-8666-000000000009',
        code: 'kx7f2p9q',
        role: 'editor',
        uses: 0,
        max_uses: 1,
        expires_at: '2099-12-31T00:00:00Z',
        created_at: T,
      },
    ],
  ],
  [
    'GET',
    new RegExp(`^${I}/trash$`),
    [{ item: item(50, 'Old kettle', { deleted_at: T }), contains: 0 }],
  ],
  [
    'GET',
    // The inventory-scoped lookup answers the item itself; the cross-inventory one, below, a list.
    new RegExp(`^${I}/lookup/`),
    { ...drill, tags: [TAG] },
  ],
  ['GET', /^\/api\/v1\/lookup\//, { matches: [{ inventory, item: { ...drill, tags: [TAG] } }] }],
  ['GET', new RegExp(`^${I}/printers$`), PRINTERS],
  ['GET', new RegExp(`^${I}/printers/[^/]+/jobs$`), { jobs: [job] }],
  ['GET', new RegExp(`^${I}/print-jobs/`), job],
  [
    'GET',
    new RegExp(`^${I}/ai/threads$`),
    [{ id: THREAD, title: thread.title, message_count: 2, created_at: T, updated_at: T }],
  ],
  ['GET', new RegExp(`^${I}/ai/threads/`), thread],
  ['POST', new RegExp(`^${I}/ai/proposals/[^/]+/confirm$`), CONFIRMED],
  ['POST', new RegExp(`^${I}/ai/changes/[^/]+/undo$`), { undone: [drill.id, saw.id], left: [] }],
  [
    'POST',
    new RegExp(`^${I}/printers/pairings$`),
    { code: 'K7PM3QXA', expires_at: '2099-01-01T00:00:00Z', api_url: 'https://api.taldro.com' },
  ],
  [
    'POST',
    new RegExp(`^${I}/placement$`),
    {
      suggestion: {
        rule: 'likes',
        place: { id: shelf.id, name: shelf.name, number: shelf.number, path: [] },
        likes: 2,
        of: 2,
      },
    },
  ],
  [
    'POST',
    new RegExp(`^${I}/duplicates$`),
    {
      results: [{ matches: [{ ...drill, path: path(drill), signal: 'name', add_offer: true }] }],
    },
  ],
  ['POST', new RegExp(`^${I}/items/[^/]+/print$`), { job }],
  ['POST', new RegExp(`^${I}/items$`), drill],
  ['POST', new RegExp(`^${I}/ai/receipt$`), RECEIPT_ANSWER],
  ['GET', new RegExp(`^${I}/receipts/[^/]+$`), RECEIPT],
  ['POST', new RegExp(`^${I}/items/[^/]+/tags/generate$`), { tag: 'tt-k7pm3qxa', created: false }],
]

/** The pages that need no session: every API call answers 401, as a browser without one gets. */
const SIGNED_OUT = new Set(['/signin', '/register', '/forgot', '/reset', '/verify', '/invite'])

/** Every API request the screens made, so a keyboard drive can assert it reached the server. */
const seen = []

function answer(method, url, signedIn) {
  if (!signedIn) {
    if (url.pathname === '/api/v1/server') return { json: SERVER }
    if (url.pathname.startsWith('/api/v1/invites/'))
      return { json: { inventory_name: 'Workshop', role: 'editor' } }
    return { status: 401, json: { error: { code: 'unauthorized', message: 'no session' } } }
  }
  for (const [m, re, body] of API) {
    if (m !== method || !re.test(url.pathname)) continue
    if (Buffer.isBuffer(body)) return { raw: body, type: 'image/png' }
    return { json: typeof body === 'function' ? body(url) : body }
  }
  return undefined
}

// --- the screens ---

const DRILL = `/inv/${INV}/items/${drill.id}`
/** `act` puts the screen into the state that is audited (a dialog open, a hint showing). */
const SCREENS = [
  { at: '/signin' },
  { at: '/register' },
  { at: '/forgot' },
  { at: '/reset?token=a11y' },
  { at: '/verify?token=a11y' },
  { at: '/invite/kx7f2p9q' },
  { at: '/inventories' },
  { at: `/inv/${INV}` },
  { at: `/inv/${INV}/settings` },
  { at: `/inv/${INV}/items` },
  { at: `/inv/${INV}/items?parent=${shelf.id}` },
  { at: `/inv/${INV}/items?q=drill` },
  {
    name: 'items/new + hints',
    at: `/inv/${INV}/items/new`,
    act: async (page) => {
      await page.getByLabel('Name', { exact: true }).fill('Cordless drill')
      await page.waitForTimeout(1200)
    },
  },
  { at: DRILL },
  {
    name: 'item: Move dialog',
    at: DRILL,
    // On a phone Move… sits behind More (web audit 2026-12-25, #12); on a desktop it is a button.
    act: async (page) => {
      const more = page.getByRole('button', { name: 'More actions' })
      if (await more.isVisible()) await more.click()
      await page
        .locator('button:has-text("Move…"), [role=menuitem]:has-text("Move…")')
        .first()
        .click()
    },
  },
  {
    name: 'item: More menu open',
    at: DRILL,
    act: async (page) => {
      const more = page.getByRole('button', { name: 'More actions' })
      if (await more.isVisible()) await more.click()
    },
  },
  {
    name: 'items: drawer open',
    at: `/inv/${INV}/items`,
    act: async (page) => {
      const burger = page.getByRole('button', { name: 'Inventory menu' })
      if (await burger.isVisible()) await burger.click()
    },
  },
  { at: `/inv/${INV}/lookup` },
  { at: `/inv/${INV}/lookup?tag=${TAG}` },
  { at: `/scan` },
  { at: `/t/${TAG}` },
  { at: `/inv/${INV}/members` },
  { at: `/inv/${INV}/invites` },
  { at: `/inv/${INV}/trash` },
  { at: `/inv/${INV}/labels?items=${drill.id},${saw.id}` },
  { at: `/inv/${INV}/printers` },
  {
    name: 'printers: Add printer',
    at: `/inv/${INV}/printers`,
    act: async (page) => {
      await page.getByRole('button', { name: 'Add printer' }).click()
      await page.getByText('K7PM3QXA').first().waitFor()
    },
  },
  { at: `/inv/${INV}/receipts/new` },
  {
    name: 'receipt review',
    at: `/inv/${INV}/receipts/new`,
    act: async (page) => {
      await page.getByLabel('Paste the text').fill('Baumarkt 2026-09-30 Akkuschrauber 89,99')
      await page.getByRole('button', { name: 'Read with AI' }).click()
      await page.getByRole('checkbox', { name: 'Add Akkuschrauber' }).waitFor()
    },
  },
  {
    name: 'item: Edit purchase',
    at: DRILL,
    act: (page) => page.getByRole('button', { name: 'Edit purchase' }).click(),
  },
  { at: `/inv/${INV}/ask` },
  { at: `/inv/${INV}/ask/${THREAD}` },
  { at: '/account' },
  { at: '/account/tokens' },
]

/**
 * Keyboard walks: the screen, what has to be reachable by Tab alone on it, and a `drive` that
 * OPERATES it with the keyboard -- Tab to a control, type, Enter -- and says what must follow.
 */
const WALKS = [
  {
    at: '/signin',
    reach: ['Skip to content', 'Email', 'Password', 'Sign in'],
    drive: async (k) => {
      await k.to('Email')
      await k.type('demo@example.test')
      await k.to('Password')
      await k.type('not-a-real-password')
      await k.to('Sign in')
      await k.press('Enter')
      await k.sent('POST /api/v1/auth/login')
    },
  },
  {
    at: `/inv/${INV}/items/new`,
    reach: ['Name', 'Description', 'Quantity', 'Print label'],
    drive: async (k) => {
      await k.to('Name')
      await k.type('Cordless drill')
      // The duplicate hint and the placement reason arrive while typing; both are reachable.
      await k.to('Open')
      await k.to('Create item')
      await k.press('Enter')
      await k.sent(`POST ${I}/items`)
    },
  },
  {
    at: `/inv/${INV}/items`,
    reach: ['Search', 'New item'],
    drive: async (k) => {
      await k.to('Search')
      await k.type('drill')
      await k.to('Cordless drill')
      await k.press('Enter')
      await k.landed(`/inv/${INV}/items/${drill.id}`)
    },
  },
  {
    at: `/inv/${INV}/lookup`,
    reach: ['Scan a QR code', 'AI photo'],
  },
  {
    at: `/inv/${INV}/receipts/new`,
    // **Read with AI** is disabled until there is something to read; the drive reaches it.
    reach: ['Choose a photo or PDF', 'Paste the text'],
    drive: async (k) => {
      await k.to('Paste the text')
      await k.type('Baumarkt 89,99')
      await k.to('Read with AI')
      await k.press('Enter')
      await k.sent(`POST ${I}/ai/receipt`)
    },
  },
  {
    at: `/inv/${INV}/printers`,
    reach: ['Add printer', 'Test print'],
    drive: async (k) => {
      await k.to('Add printer')
      await k.press('Enter')
      await k.page.getByText('K7PM3QXA').first().waitFor()
    },
  },
  {
    // The proposal card (#460): a choice chip picked with Space, Do it with Enter, then Undo.
    at: `/inv/${INV}/ask/${THREAD}`,
    reach: ['Your question', 'Cancel'],
    drive: async (k) => {
      await k.to('Cordless drill · Shelf A')
      await k.press('Space')
      await k.to('Do 2 changes')
      await k.press('Enter')
      await k.sent(`POST ${I}/ai/proposals/${PROPOSAL_ID}/confirm`)
      await k.page.getByText('Done — 2 changes.').first().waitFor()
      await k.to('Undo')
      await k.press('Enter')
      await k.sent(`POST ${I}/ai/changes/${CONFIRMED.change.change_id}/undo`)
      await k.page.getByText('Undone.').first().waitFor()
    },
  },
  {
    at: `/inv/${INV}/labels?items=${drill.id},${saw.id}`,
    reach: ['Send to Werkstatt'],
    drive: async (k) => {
      await k.to('Send to Werkstatt')
      await k.press('Enter')
      await k.sent(`POST ${I}/items/${drill.id}/print`)
    },
  },
]

// --- the server ---

const MIME = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css' }
MIME['.svg'] = 'image/svg+xml'
MIME['.json'] = 'application/json'
MIME['.png'] = 'image/png'
MIME['.webmanifest'] = 'application/manifest+json'
/**
 * Signed in or not is decided per request, from the page that made it (its Referer), because
 * the four colour-scheme x viewport passes run at the same time against this one server.
 */
const isSignedOut = (path) => SIGNED_OUT.has('/' + path.split(/[/?]/)[1])
const signedInFor = (req) => {
  const from = req.headers.referer
  return from === undefined || !isSignedOut(new URL(from).pathname)
}
const unexpected = new Set()

const server = createServer(async (req, res) => {
  const url = new URL(req.url, 'http://localhost')
  if (url.pathname.startsWith('/api/v1')) {
    seen.push(`${req.method} ${url.pathname}`)
    const a = answer(req.method, url, signedInFor(req))
    if (a === undefined) {
      unexpected.add(`${req.method} ${url.pathname} (from ${req.headers.referer ?? '?'})`)
      res.writeHead(404, { 'Content-Type': 'application/json' })
      res.end(JSON.stringify({ error: { code: 'not_found', message: 'not in the fixtures' } }))
      return
    }
    if (a.raw) {
      res.writeHead(200, { 'Content-Type': a.type })
      res.end(a.raw)
      return
    }
    res.writeHead(a.status ?? 200, { 'Content-Type': 'application/json' })
    res.end(JSON.stringify(a.json))
    return
  }
  const rel = normalize(url.pathname)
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
await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve))
const BASE = `http://127.0.0.1:${server.address().port}`

// --- the run ---

const browser = await chromium.launch({
  args: ['--use-fake-device-for-media-stream', '--use-fake-ui-for-media-stream'],
})
const VIEWPORTS = [
  { vp: 'desktop', width: 1280, height: 900 },
  { vp: 'phone', width: 390, height: 844 },
]
const failures = []
/** rule id -> { impact, help, where: Set<"screen scheme vp"> , nodes } */
const rules = new Map()

async function open(context, at, trace = false) {
  const signedIn = !isSignedOut(at)
  const page = await context.newPage()
  if (trace) {
    // Who asked for a request no fixture answers: the script stack Chrome records for it.
    const cdp = await context.newCDPSession(page)
    await cdp.send('Network.enable')
    cdp.on('Network.requestWillBeSent', (e) => {
      const p = new URL(e.request.url).pathname
      if (!p.startsWith('/api/v1') || answer(e.request.method, new URL(e.request.url), signedIn))
        return
      const frames = []
      for (let st = e.initiator.stack; st; st = st.parent)
        for (const f of st.callFrames)
          frames.push(`${f.functionName}@${f.lineNumber}:${f.columnNumber}`)
      console.log(`unexpected ${p} from ${frames.slice(0, 12).join(' < ')}`)
    })
  }
  // Short timeouts: a screen that polls (print jobs, the camera) never reaches network idle, and
  // a missing button should fail in seconds, not in Playwright's default 30.
  page.setDefaultTimeout(8000)
  await page.goto(BASE + at, { waitUntil: 'load' })
  await page.locator('main, form, [role=dialog]').first().waitFor()
  await page.waitForTimeout(700)
  return page
}

const started = Date.now()
const passes = ['light', 'dark'].flatMap((scheme) => VIEWPORTS.map((v) => ({ scheme, v })))
// The four passes in parallel: each screen is mostly waiting, so this is ~4x faster on one core.
await Promise.all(
  passes.map(async ({ scheme, v }) => {
    const context = await browser.newContext({
      viewport: { width: v.width, height: v.height },
      colorScheme: scheme,
    })
    for (const s of SCREENS) {
      if (process.env.A11Y_ONLY && !(s.name ?? s.at).includes(process.env.A11Y_ONLY)) continue
      const name = s.name ?? s.at
      const where = `${name} [${scheme} ${v.vp}]`
      let page
      const t0 = Date.now()
      try {
        page = await open(context, s.at, VERBOSE)
        if (s.act) await s.act(page)
        await page.waitForTimeout(150)
        await page.evaluate(AXE)
        const result = await page.evaluate(() =>
          window.axe.run(document, {
            runOnly: {
              type: 'tag',
              values: ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa', 'best-practice'],
            },
            resultTypes: ['violations'],
          }),
        )
        for (const r of result.violations) {
          const e = rules.get(r.id) ?? {
            impact: r.impact,
            help: r.help,
            where: new Set(),
            nodes: 0,
            sample: r.nodes[0]?.target.join(' ') + ' :: ' + r.nodes[0]?.failureSummary,
            details: new Set(),
          }
          for (const n of r.nodes) {
            const why = (n.any[0] ?? n.all[0] ?? n.none[0])?.message ?? ''
            e.details.add(`${n.target.join(' ')} :: ${why}`.replace(/\s+/g, ' '))
          }
          e.where.add(where)
          e.nodes += r.nodes.length
          rules.set(r.id, e)
        }
        // Item photos: named after what they show, never empty or "image".
        const unnamed = await page.$$eval('img[src*="/image"]', (imgs) =>
          imgs.filter((i) => (i.getAttribute('alt') ?? '').trim() === '').map((i) => i.src),
        )
        if (unnamed.length > 0) failures.push(`${where}: item photo without a name`)
        // Button labels: a Mantine label never wraps and hides what overflows, so a label too long
        // for its button is cut mid-word with no ellipsis ("Put things in t" on the item page at
        // 390 px, final verification 2026-12-11). axe sees the full text and passes it.
        const clipped = await page.$$eval('.mantine-Button-label', (labels) =>
          labels
            .filter((l) => l.offsetParent !== null && l.scrollWidth > l.clientWidth + 1)
            .map((l) => (l.textContent ?? '').trim()),
        )
        if (clipped.length > 0)
          failures.push(`${where}: button label cut off: ${clipped.join(' | ')}`)
      } catch (err) {
        failures.push(`${where}: ${String(err).split('\n')[0]}`)
      } finally {
        await page?.close()
        console.log(`${where}: ${Date.now() - t0} ms`)
      }
    }
    await context.close()
  }),
)

// --- keyboard ---

async function walk(context, w) {
  const page = await open(context, w.at)
  // From the top of the document, not from whatever the screen autofocused: focusing the body
  // moves Chrome's sequential-navigation starting point there, which a bare blur() does not.
  const fromTop = () =>
    page.evaluate(() => {
      document.body.tabIndex = -1
      document.body.focus()
      document.body.removeAttribute('tabindex')
    })
  await fromTop()
  // Transitions off, so the focused and blurred paint below are both final values.
  await page.addStyleTag({ content: '*, *::before, *::after { transition: none !important; }' })
  const stops = []
  let same = 0
  for (let i = 0; i < 80; i += 1) {
    await page.keyboard.press('Tab')
    const s = await page.evaluate(() => {
      const el = document.activeElement
      if (el === null || el === document.body) return null
      // A visible indicator is ANY painted difference between focused and not: an outline, a
      // shadow, a border or a background. A switch or a file input is visually hidden and paints
      // its ring on the sibling it styles, so that sibling is compared too.
      const paint = (n) => {
        if (n === null) return ''
        const c = getComputedStyle(n)
        const outline = c.outlineStyle === 'none' ? 'none' : `${c.outlineWidth} ${c.outlineColor}`
        return [outline, c.boxShadow, c.borderColor, c.backgroundColor].join('|')
      }
      // The indicator may be painted by the element or by what styles it: a password field's
      // ring is on the box around its inner input, a clipped file input's on its wrapper or its
      // visible sibling. Each candidate counts only if it is itself on screen.
      const big = (n) => {
        const b = n.getBoundingClientRect()
        return b.width > 1 && b.height > 1
      }
      const near = [
        el,
        el.parentElement,
        el.parentElement?.parentElement,
        el.previousElementSibling,
        el.nextElementSibling,
      ].filter((n) => n !== null && n !== undefined && big(n))
      const focused = near.map(paint)
      el.blur()
      const blurred = near.map(paint)
      el.focus()
      const ring = focused.some((f, i) => f !== blurred[i])
      const label =
        el.getAttribute('aria-label') ??
        (el.labels?.[0]?.textContent || el.textContent || el.getAttribute('placeholder') || '')
      return {
        key: `${el.tagName}#${el.id}.${label.trim().slice(0, 40)}`,
        label: label.trim(),
        visible: big(el) || near.length > 0,
        ring,
      }
    })
    if (s === null) break // focus left the document: no trap
    if (stops.at(-1)?.key === s.key) {
      same += 1
      if (same >= 3) {
        failures.push(`keyboard ${w.at}: focus stuck on ${s.key}`)
        break
      }
    } else same = 0
    stops.push(s)
    if (stops.filter((x) => x.key === s.key).length > 2) break // wrapped around: no trap
  }
  if (VERBOSE) console.log(stops.map((s) => `  ${s.key}${s.ring ? '' : ' (no ring)'}`).join('\n'))
  for (const s of stops) {
    if (!s.visible) failures.push(`keyboard ${w.at}: focus on an invisible element ${s.key}`)
    else if (!s.ring) failures.push(`keyboard ${w.at}: no visible focus indicator on ${s.key}`)
  }
  for (const want of w.reach) {
    if (!stops.some((s) => s.label.startsWith(want)))
      failures.push(`keyboard ${w.at}: "${want}" not reachable by Tab`)
  }
  if (w.drive) {
    await page.reload()
    await page.locator('main, form').first().waitFor()
    await page.waitForTimeout(500)
    await fromTop()
    const from = seen.length
    const name = () =>
      page.evaluate(() => {
        const el = document.activeElement
        if (el === null) return ''
        const t =
          el.getAttribute('aria-label') ??
          (el.labels?.[0]?.textContent || el.textContent || el.getAttribute('placeholder') || '')
        return t.trim()
      })
    const k = {
      page,
      /** Tab forward (wrapping once) until the focused control's name starts with `label`. */
      to: async (label) => {
        for (let i = 0; i < 120; i += 1) {
          await page.keyboard.press('Tab')
          if ((await name()).startsWith(label)) return
          if (i % 20 === 19) await page.waitForTimeout(200)
        }
        throw new Error(`could not Tab to "${label}"`)
      },
      type: (text) => page.keyboard.type(text, { delay: 20 }),
      press: (key) => page.keyboard.press(key),
      sent: async (req) => {
        for (let i = 0; i < 40 && !seen.slice(from).includes(req); i += 1)
          await page.waitForTimeout(100)
        if (!seen.slice(from).includes(req)) throw new Error(`the keyboard never sent ${req}`)
      },
      landed: (path) => page.waitForURL((u) => u.pathname === path, { timeout: 5000 }),
    }
    try {
      await w.drive(k)
    } catch (err) {
      failures.push(`keyboard ${w.at}: not operable: ${String(err).split('\n')[0]}`)
    }
  }
  await page.close()
  return stops.length
}

const kb = await browser.newContext({ viewport: { width: 1280, height: 900 } })
for (const w of WALKS) {
  try {
    console.log(`keyboard ${w.at}: ${await walk(kb, w)} stops`)
  } catch (err) {
    failures.push(`keyboard ${w.at}: ${String(err).split('\n')[0]}`)
  }
}
await kb.close()

// --- reduced motion ---

const still = await browser.newContext({
  viewport: { width: 1280, height: 900 },
  reducedMotion: 'reduce',
})
for (const at of ['/signin', `/inv/${INV}/items`, DRILL, `/inv/${INV}/printers`]) {
  const page = await open(still, at)
  const moving = await page.evaluate(() => {
    const ms = (v) =>
      Math.max(...v.split(',').map((x) => parseFloat(x) * (x.trim().endsWith('ms') ? 1 : 1000)))
    return [...document.querySelectorAll('*')]
      .filter((el) => {
        const cs = getComputedStyle(el)
        return (
          ms(cs.transitionDuration) > 10 ||
          (cs.animationName !== 'none' && ms(cs.animationDuration) > 10)
        )
      })
      .map((el) => `${el.tagName.toLowerCase()}.${[...el.classList].join('.')}`)
  })
  if (moving.length > 0)
    failures.push(
      `reduced motion ${at}: ${moving.length} elements still animate, e.g. ${moving.slice(0, 3).join(', ')}`,
    )
  await page.close()
}
await still.close()
await browser.close()
server.close()

// --- the report ---

const byImpact = Object.fromEntries(IMPACTS.map((i) => [i, 0]))
const sorted = [...rules.entries()].sort(
  (a, b) => IMPACTS.indexOf(b[1].impact) - IMPACTS.indexOf(a[1].impact),
)
for (const [rule, e] of sorted) {
  byImpact[e.impact] += 1
  console.log(`\n${e.impact.toUpperCase()} ${rule}: ${e.help} (${e.nodes} nodes)`)
  console.log(`  e.g. ${e.sample.replace(/\n/g, ' ')}`)
  if (VERBOSE) for (const d of e.details) console.log(`  * ${d}`)
  for (const w of [...e.where].slice(0, 6)) console.log(`  - ${w}`)
  if (e.where.size > 6) console.log(`  - ... and ${e.where.size - 6} more`)
}
for (const u of unexpected) failures.push(`no fixture answers ${u}`)
console.log(`\nrules violated by impact: ${JSON.stringify(byImpact)}`)
console.log(
  `screens: ${SCREENS.length} x 2 schemes x 2 viewports in ${(Date.now() - started) / 1000}s`,
)
for (const f of failures) console.log(`FAIL ${f}`)
if (process.env.A11Y_JSON) {
  const out = Object.fromEntries(
    sorted.map(([k, e]) => [k, { ...e, where: [...e.where], details: [...e.details] }]),
  )
  writeFileSync(process.env.A11Y_JSON, JSON.stringify({ rules: out, failures }, null, 2))
}
const gate = IMPACTS.indexOf(FAIL_ON)
const blocking = sorted.filter(([, e]) => IMPACTS.indexOf(e.impact) >= gate)
if (blocking.length > 0 || failures.length > 0) {
  console.log(
    `\nFAILED: ${blocking.length} rules at ${FAIL_ON} or worse, ${failures.length} checks`,
  )
  process.exit(1)
}
console.log('\nOK')
