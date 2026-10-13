// The four surfaces of DUPLICATE DETECTION (#378) on the web -- the same thing, the same product,
// the same name with **Add**, and the item's added line with **Undo** -- light and dark, against
// the PRODUCTION bundle.
//
//   npm run build && npm run preview -- --port 5174 --strictPort --host 127.0.0.1 &
//   PLAYWRIGHT_MODULE=playwright node scripts/duplicate-shots.mjs
//
// `--host 127.0.0.1` matters: `vite preview` otherwise binds `localhost`, which on the build host
// resolves to `::1` only, while `BASE` below is an IPv4 address (see `scripts/placement-shots.mjs`).
//
// Every API request is fulfilled from fixtures and an unexpected one throws: no server, no account.
// The answers are ones `POST /inventories/{inv}/duplicates` gives since #378's P2: `tag` and
// `serial` say "already have this", `barcode` "one of these", `name`/`meaning` "may already".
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
// No provider: duplicate detection is free and works without one, and the captures show it so.
const serverInfo = {
  version: '0.0.0-demo',
  registration: 'open',
  email: true,
  ai: { drafts: false, find: false, ask: false, generic: false, smart_search: true },
}
const drill = {
  id: '33333333-3333-7333-8333-000000000091',
  inventory_id: inv.id,
  parent_id: '33333333-3333-7333-8333-000000000092',
  name: 'Bohrmaschine',
  description: '',
  quantity: 1,
  number: '000-017',
  tags: [],
  properties: {},
  image: null,
  child_count: 0,
  deleted_at: null,
  created_at: stamp,
  updated_at: stamp,
}
const path = [
  { id: '33333333-3333-7333-8333-000000000076', name: 'Garage' },
  { id: drill.parent_id, name: 'Regal A' },
]
const match = (signal, addOffer) => ({ ...drill, path, signal, add_offer: addOffer })

const SHOTS = [
  // DU01: a tag another item holds -- "You already have this:", no Add.
  { name: 'DU01', match: match('tag', false) },
  // DU02: the same barcode -- "You already have one of these:", Add.
  { name: 'DU02', match: match('barcode', true) },
  // DU03: the same name -- "You may already have this:", Add 1 to it.
  { name: 'DU03', match: match('name', true) },
  // DU04: Add on DU03 -> the item's screen, "Added to Bohrmaschine", Undo.
  { name: 'DU04', match: match('name', true), add: true },
]

function routeApi(page, shot) {
  let quantity = drill.quantity
  return page.route('**/api/v1/**', (route) => {
    const req = route.request()
    const p = new URL(req.url()).pathname
    if (p.endsWith('/duplicates'))
      return route.fulfill({ json: { results: [{ matches: [shot.match] }] } })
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
    if (p.endsWith(`/items/${drill.id}`)) {
      if (req.method() === 'PATCH')
        quantity += JSON.parse(req.postData() ?? '{}').quantity_delta ?? 0
      return route.fulfill({ json: { ...drill, quantity, path } })
    }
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
      await page.goto(`${base}/inv/${inv.id}/items/new`)
      await page.getByLabel('Name', { exact: true }).fill('Bohrmaschine')
      const hints = page.getByTestId('new.duplicates')
      await hints.getByText('Bohrmaschine, in Garage › Regal A').waitFor()
      // Every action reads whole: a label wider than its box is clipped ("Add 1 to i").
      const clipped = await hints
        .locator('a, button, button *')
        .evaluateAll((els) =>
          els.filter((e) => e.scrollWidth > e.clientWidth + 1).map((e) => e.textContent),
        )
      if (clipped.length > 0) throw new Error(`${shot.name}: clipped actions ${clipped}`)
      if (shot.add) {
        await hints.getByRole('button', { name: 'Add 1 to it' }).click()
        await page.getByTestId('item.added').getByText('Added to Bohrmaschine').waitFor()
        await page.getByRole('button', { name: 'Undo' }).waitFor()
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
