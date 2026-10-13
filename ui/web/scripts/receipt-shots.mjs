// The five surfaces of RECEIPT INTAKE (#377) on the web -- the review, Not added open, the totals
// warning, an item's Purchase section with its receipt, and the paste box -- light and dark,
// against the PRODUCTION bundle.
//
//   npm run build && npm run preview -- --port 5174 --strictPort --host 127.0.0.1 &
//   PLAYWRIGHT_MODULE=playwright node scripts/receipt-shots.mjs
//
// `--host 127.0.0.1` matters: `vite preview` otherwise binds `localhost`, which on the build host
// resolves to `::1` only, while `BASE` below is an IPv4 address (see `scripts/placement-shots.mjs`).
//
// Every API request is fulfilled from fixtures and an unexpected one throws: no server, no account.
// The answer is `test/fixtures.ts`'s `receiptAnswer()`, the shape `POST /ai/receipt` gives since
// #377's P2: two items (the drill attaching to the one in the garage), a consumable offered but
// not ticked, food and a deposit not offered.
import { mkdir } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'

const pw = await import(process.env.PLAYWRIGHT_MODULE || 'playwright')
const { chromium } = pw.chromium === undefined && pw.default !== undefined ? pw.default : pw
const output = fileURLToPath(
  new URL('../../../docs/superpowers/specs/web-parity-shots/', import.meta.url),
)
const base = process.env.BASE || 'http://127.0.0.1:5174'
await mkdir(output, { recursive: true })

const stamp = '2026-01-01T00:00:00Z'
const inv = {
  id: '22222222-2222-7222-8222-222222222222',
  name: 'Home',
  role: 'owner',
  item_count: 36,
  numbering: 'auto',
  next_number: 42,
  reuse_numbers: false,
  default_warranty_months: 24,
  created_at: stamp,
  updated_at: stamp,
}
const me = {
  id: '11111111-1111-7111-8111-111111111111',
  email: 'demo@example.test',
  display_name: 'Demo Owner',
  created_at: stamp,
  email_verified_at: stamp,
}
const serverInfo = {
  version: '0.0.0-demo',
  registration: 'open',
  email: true,
  ai: {
    drafts: true,
    find: true,
    ask: false,
    generic: false,
    smart_search: false,
    actions: false,
    receipts: true,
    receipt_inputs: { photo: 'off', pdf: true, text: true, max_lines: 40 },
  },
}
const RECEIPT_ID = '88888888-8888-7888-8888-000000000001'
const path = [
  { id: '33333333-3333-7333-8333-000000000076', name: 'Garage' },
  { id: '33333333-3333-7333-8333-000000000077', name: 'Regal A' },
]
const item = (n, name, over = {}) => ({
  id: `33333333-3333-7333-8333-0000000000${n}`,
  inventory_id: inv.id,
  parent_id: path[1].id,
  name,
  description: '',
  quantity: 1,
  number: `000-0${n}`,
  tags: [],
  properties: {},
  image: null,
  child_count: 0,
  deleted_at: null,
  purchase: null,
  created_at: stamp,
  updated_at: stamp,
  ...over,
})
const drill = item(42, 'Bohrmaschine')
const line = (over) => ({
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
  warranty: null,
  ...over,
})
const answer = (over = {}) => ({
  document: 'receipt',
  shop: 'Baumarkt Süd',
  purchased_on: '2026-09-30',
  currency: 'EUR',
  total_minor: 15847,
  totals_agree: true,
  more: false,
  actions: 1,
  model: 'fake-receipt',
  generic: false,
  lines: [
    line({ warranty: { until: '2029-09-30', source: 'document' } }),
    line({
      name: 'Bohrmaschine',
      quantity: 2,
      line_total_minor: 13000,
      unit_price_minor: 6500,
      attach_default: true,
      duplicate: { ...drill, path, signal: 'name', add_offer: true },
      warranty: { until: '2028-09-30', source: 'default' },
    }),
    line({
      name: 'Schrauben 4x40',
      kind: 'consumable',
      line_total_minor: 499,
      unit_price_minor: 499,
      ticked: false,
    }),
    line({
      name: 'Brezel',
      kind: 'food',
      line_total_minor: 99,
      unit_price_minor: 99,
      offered: false,
      ticked: false,
    }),
    line({
      name: 'Pfand',
      kind: 'deposit',
      line_total_minor: -6750,
      unit_price_minor: -6750,
      offered: false,
      ticked: false,
    }),
  ],
  ...over,
})
const bought = item(43, 'Akkuschrauber', {
  purchase: {
    price_minor: 8999,
    currency: 'EUR',
    purchased_on: '2026-09-30',
    shop: 'Baumarkt Süd',
    warranty_until: '2029-09-30',
    warranty_source: 'document',
    receipt_id: RECEIPT_ID,
    receipt_url: `/api/v1/inventories/${inv.id}/receipts/${RECEIPT_ID}/document`,
  },
})
const PASTED = 'Baumarkt Süd\n30.09.2026\nAkkuschrauber 89,99\nBohrmaschine 2 x 65,00\nSumme 158,47'

const SHOTS = [
  // RC01: the review -- shop, date, total, the lines ticked, the drill attaching to its twin.
  { name: 'RC01', answer: answer(), read: true },
  // RC02: the same with Not added (2) open: the pretzel and the deposit (lines not offered).
  { name: 'RC02', answer: answer(), read: true, notAdded: true },
  // RC03: lines that do not add up to the total: the warning above the list.
  { name: 'RC03', answer: answer({ total_minor: 16000, totals_agree: false }), read: true },
  // RC04: an item saved from a receipt -- its Purchase section with the warranty and the receipt.
  { name: 'RC04', go: `/inv/${inv.id}/items/${bought.id}` },
  // RC05: the paste box with an order confirmation in it, before Read with AI.
  { name: 'RC05', answer: answer() },
]

function routeApi(page, shot) {
  return page.route('**/api/v1/**', (route) => {
    const req = route.request()
    const p = new URL(req.url()).pathname
    if (p.endsWith('/ai/receipt')) return route.fulfill({ json: shot.answer })
    if (p.endsWith(`/receipts/${RECEIPT_ID}`))
      return route.fulfill({
        json: {
          id: RECEIPT_ID,
          document_kind: 'pdf',
          mime: 'application/pdf',
          size: 48213,
          shop: 'Baumarkt Süd',
          purchased_on: '2026-09-30',
          currency: 'EUR',
          total_minor: 15847,
          created_at: stamp,
          document_url: bought.purchase.receipt_url,
        },
      })
    if (p.endsWith('/duplicates')) return route.fulfill({ json: { results: [] } })
    if (p.endsWith('/placement')) return route.fulfill({ json: { suggestion: null } })
    if (p.endsWith('/printers'))
      return route.fulfill({ json: { printers: [], agents: [], setup_url: null } })
    if (p.endsWith('/server')) return route.fulfill({ json: serverInfo })
    if (p.endsWith('/me/ai'))
      return route.fulfill({
        json: { access: 'all', taste_remaining: null, ai_consent_at: '2026-10-01T09:00:00Z' },
      })
    if (p.endsWith('/me/tokens')) return route.fulfill({ json: [] })
    if (p.endsWith('/me')) return route.fulfill({ json: me })
    if (p.endsWith(`/inventories/${inv.id}`)) return route.fulfill({ json: inv })
    if (p.endsWith('/inventories')) return route.fulfill({ json: [inv] })
    if (p.endsWith(`/items/${drill.id}`)) return route.fulfill({ json: { ...drill, path } })
    if (p.endsWith(`/items/${bought.id}`)) return route.fulfill({ json: { ...bought, path } })
    if (p.includes('/items')) return route.fulfill({ json: { items: [], next_cursor: null } })
    throw new Error(`Unexpected API request: ${req.method()} ${p}`)
  })
}

const browser = await chromium.launch({ headless: true })
try {
  for (const colorScheme of ['light', 'dark']) {
    for (const shot of SHOTS) {
      const page = await browser.newPage({ viewport: { width: 1280, height: 1100 }, colorScheme })
      await routeApi(page, shot)
      if (shot.go !== undefined) {
        await page.goto(`${base}${shot.go}`)
        await page.getByRole('heading', { name: 'Purchase' }).waitFor()
        await page.getByText('Baumarkt Süd').first().waitFor()
      } else {
        await page.goto(`${base}/inv/${inv.id}/receipts/new`)
        await page.getByLabel('Paste the text').fill(PASTED)
        if (shot.read) {
          await page.getByRole('button', { name: 'Read with AI' }).click()
          await page.getByRole('checkbox', { name: 'Add Akkuschrauber' }).waitFor()
        }
        if (shot.notAdded) {
          await page.getByText('Not added (2)').click()
          await page.getByText('Pfand').waitFor()
        }
      }
      const file = `${output}${shot.name}-web-${colorScheme}.png`
      await page.screenshot({ path: file, animations: 'disabled', fullPage: true })
      console.log(file)
      await page.close()
    }
  }
} finally {
  await browser.close()
}
