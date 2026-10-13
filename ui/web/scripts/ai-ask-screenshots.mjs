// The four surfaces of AI slice 2 -- ask taldro and search by meaning -- light and dark, against
// the PRODUCTION bundle.
//
//   npm run build && npm run preview -- --port 5174 --strictPort --host 127.0.0.1 &
//   node scripts/ai-ask-screenshots.mjs
//
// `--host 127.0.0.1` matters: `vite preview` otherwise binds `localhost`, which on the build host
// resolves to `::1` only, while `BASE` below is an IPv4 address.
//
// Set PLAYWRIGHT_MODULE to a local playwright module if it is not installed here -- Playwright is
// deliberately not a dependency of this package (the same trade as scripts/auth-screenshots.mjs
// and scripts/brand-screenshots.mjs).
//
// All API traffic is fulfilled with fixtures; this never reaches a server, never creates an
// account and never spends an AI action. An unexpected request is a thrown error rather than a
// silent blank, because a capture of a half-loaded screen is worse than no capture.
import { mkdir } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'

// `playwright-core`'s entry is CommonJS, so pointing PLAYWRIGHT_MODULE at a file in another
// checkout gives a namespace whose `chromium` sits on `.default`. Unwrap whichever one has it.
const pw = await import(process.env.PLAYWRIGHT_MODULE || 'playwright')
const { chromium } = pw.chromium === undefined && pw.default !== undefined ? pw.default : pw
const output = fileURLToPath(
  new URL('../../../docs/superpowers/specs/web-parity-shots/', import.meta.url),
)
const base = process.env.BASE || 'http://127.0.0.1:5174'
await mkdir(output, { recursive: true })

const inv = {
  id: '22222222-2222-7222-8222-222222222222',
  name: 'Kitchen',
  role: 'owner',
  item_count: 2,
  numbering: 'auto',
  next_number: 42,
  reuse_numbers: false,
  created_at: '2026-01-01T00:00:00Z',
  updated_at: '2026-01-01T00:00:00Z',
}
const me = {
  id: '11111111-1111-7111-8111-111111111111',
  email: 'demo@example.test',
  display_name: 'Demo Owner',
  created_at: inv.created_at,
  // Confirmed, so the verification banner is not in the frame: these captures are about AI.
  email_verified_at: inv.created_at,
}
const serverInfo = {
  version: '0.0.0-demo',
  registration: 'open',
  email: true,
  ai: { drafts: true, ask: true, generic: false, smart_search: true },
}
const DRILL = '33333333-3333-7333-8333-333333333333'
const BITS = '55555555-5555-7555-8555-555555555555'

const drill = {
  id: DRILL,
  inventory_id: inv.id,
  name: 'Cordless drill',
  description: 'An 18 V cordless drill with a keyless chuck, in its case.',
  number: '101-204',
  tags: [],
  properties: {},
  parent_id: null,
  child_count: 0,
  quantity: 1,
  created_at: inv.created_at,
  updated_at: inv.created_at,
  image: null,
}
const bits = { ...drill, id: BITS, name: 'Masonry bit set', number: '101-205' }

const cited = [
  { id: DRILL, name: 'Cordless drill', path: [{ id: 'g', name: 'Garage' }] },
  { id: BITS, name: 'Masonry bit set', path: [{ id: 'g', name: 'Garage' }] },
]

const answer = {
  thread_id: '44444444-4444-7444-8444-444444444444',
  answer:
    'The cordless drill is in the Garage, on the second shelf, in its own case.\nThe masonry bits are in the same case.',
  items: cited,
}
const threads = {
  threads: [
    {
      id: answer.thread_id,
      title: 'where is the cordless drill?',
      message_count: 2,
      created_at: '2026-09-18T09:00:00Z',
      updated_at: new Date(Date.now() - 4 * 60_000).toISOString(),
    },
    {
      id: '66666666-6666-7666-8666-666666666666',
      title: 'how many hammers do we have?',
      message_count: 4,
      created_at: '2026-09-11T09:00:00Z',
      updated_at: new Date(Date.now() - 3 * 86_400_000).toISOString(),
    },
  ],
}
// A stored turn carries `items`, the same shape a fresh answer does -- the API hydrates the ids
// it stored at read time -- so a reopened conversation draws the same links.
const thread = {
  id: answer.thread_id,
  title: 'where is the cordless drill?',
  created_at: '2026-09-18T09:00:00Z',
  updated_at: '2026-09-18T09:00:05Z',
  messages: [
    {
      id: 'm1',
      role: 'user',
      body: 'where is the cordless drill?',
      items: [],
      created_at: '2026-09-18T09:00:00Z',
    },
    {
      id: 'm2',
      role: 'assistant',
      body: answer.answer,
      items: cited,
      created_at: '2026-09-18T09:00:05Z',
    },
  ],
}
const search = {
  hits: [
    { ...drill, path: [{ id: 'g', name: 'Garage' }], score: 0.61, matched: 'meaning' },
    { ...bits, path: [{ id: 'g', name: 'Garage' }], score: 0.44, matched: 'meaning' },
  ],
}
const gateway = {
  error: {
    code: 'bad_gateway',
    message: 'the provider did not answer',
    details: { reason: 'ai_provider' },
    request_id: 'demo-1',
  },
}

/** Fulfils every API call from the fixtures above. `failAsk` makes the ask route a 502. */
function routeApi(page, { failAsk = false, items = [] } = {}) {
  return page.route('**/api/v1/**', (route) => {
    const path = new URL(route.request().url()).pathname
    if (path.endsWith('/ai/ask')) {
      return failAsk
        ? route.fulfill({ status: 502, json: gateway })
        : route.fulfill({ json: answer })
    }
    if (path.includes('/ai/threads/')) return route.fulfill({ json: thread })
    if (path.endsWith('/ai/threads')) return route.fulfill({ json: threads })
    if (path.endsWith('/search')) return route.fulfill({ json: search })
    if (path.endsWith('/server')) return route.fulfill({ json: serverInfo })
    if (path.endsWith('/me/ai'))
      return route.fulfill({
        json: { access: 'taste', taste_remaining: 12, ai_consent_at: '2026-10-01T09:00:00Z' },
      })
    if (path.endsWith('/me/tokens')) return route.fulfill({ json: [] })
    if (path.endsWith('/me')) return route.fulfill({ json: me })
    if (path.endsWith(`/inventories/${inv.id}`)) return route.fulfill({ json: inv })
    if (path.endsWith('/inventories')) return route.fulfill({ json: [inv] })
    if (path.includes('/items')) return route.fulfill({ json: { items, next_cursor: null } })
    throw new Error(`Unexpected API request: ${path}`)
  })
}

async function shot(browser, name, colorScheme, run, opts = {}) {
  const page = await browser.newPage({
    viewport: { width: 1280, height: 1200 },
    colorScheme,
    deviceScaleFactor: 2,
  })
  await routeApi(page, opts)
  await run(page)
  // `fullPage`, because every one of these surfaces has to show both its top (the heading, the
  // conversation) and its bottom (the thread list and its privacy paragraph, or the by-meaning
  // section under the grid), and no viewport holds both.
  await page.screenshot({
    path: `${output}/${name}-web-${colorScheme}.png`,
    animations: 'disabled',
    fullPage: true,
  })
  await page.close()
}

const browser = await chromium.launch({ headless: true })
try {
  for (const scheme of ['light', 'dark']) {
    // AI04 -- a fresh conversation: the empty-conversation line, the box, the counter, the list
    // of earlier conversations and the paragraph that says what is kept.
    await shot(browser, 'AI04', scheme, async (page) => {
      await page.goto(`${base}/inv/${inv.id}/ask`)
      await page.getByLabel('Your question').waitFor()
      await page.getByText('12 free AI actions left').waitFor()
      await page.getByText('Only you can see these conversations.').waitFor()
      await page.getByRole('link', { name: 'where is the cordless drill?' }).waitFor()
    })

    // AI05 -- a conversation with an answer and the items it rests on.
    await shot(browser, 'AI05', scheme, async (page) => {
      await page.goto(`${base}/inv/${inv.id}/ask`)
      await page.getByLabel('Your question').fill('where is the cordless drill?')
      await page.getByRole('button', { name: 'Ask AI', exact: true }).click()
      await page.getByRole('link', { name: 'Cordless drill' }).waitFor()
      await page.getByRole('link', { name: 'Masonry bit set' }).waitFor()
    })

    // AI06 -- the same page after a 502: one plain sentence, and the question still in the box.
    await shot(
      browser,
      'AI06',
      scheme,
      async (page) => {
        await page.goto(`${base}/inv/${inv.id}/ask`)
        await page.getByLabel('Your question').fill('where is the cordless drill?')
        await page.getByRole('button', { name: 'Ask AI', exact: true }).click()
        await page.getByText('No answer this time').waitFor()
      },
      { failAsk: true },
    )

    // AI07 -- the item list: a term with no word match, and the by-meaning section under it with
    // the mark on every row.
    await shot(browser, 'AI07', scheme, async (page) => {
      await page.goto(`${base}/inv/${inv.id}/items?parent=root&q=something+to+make+holes`)
      await page.getByRole('heading', { name: 'Also matching by meaning' }).waitFor()
      await page.getByText('matched by meaning').first().waitFor()
    })
  }
} finally {
  await browser.close()
}
