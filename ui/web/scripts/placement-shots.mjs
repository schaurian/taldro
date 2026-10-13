// The four surfaces of WHERE DOES THIS BELONG (#374) on the web -- the likes, the newest box, the
// picker and Top level -- light and dark, against the PRODUCTION bundle.
//
//   npm run build && npm run preview -- --port 5174 --strictPort --host 127.0.0.1 &
//   PLAYWRIGHT_MODULE=playwright node scripts/placement-shots.mjs
//
// `--host 127.0.0.1` matters: `vite preview` otherwise binds `localhost`, which on the build host
// resolves to `::1` only, while `BASE` below is an IPv4 address (see `scripts/new-item-shots.mjs`).
//
// Every API request is fulfilled from fixtures and an unexpected one throws: no server, no account.
// The answers are ones the API can give since #414: the nearest like decides, and `likes` counts
// the neighbours in a row in that place, `of` adds the first one elsewhere.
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
// No provider: placement is free and works without one, and the captures show it that way.
const serverInfo = {
  version: '0.0.0-demo',
  registration: 'open',
  email: true,
  ai: { drafts: false, find: false, ask: false, generic: false, smart_search: true },
}
const box = {
  id: '33333333-3333-7333-8333-000000000077',
  name: 'Video cables',
  number: '000-012',
  path: [{ id: '33333333-3333-7333-8333-000000000076', name: 'Garage' }],
}
const row = (n, name) => ({
  id: `33333333-3333-7333-8333-0000000000${n}`,
  inventory_id: inv.id,
  parent_id: null,
  name,
  description: '',
  quantity: 1,
  number: null,
  tags: [],
  properties: {},
  image: null,
  child_count: 1,
  deleted_at: null,
  created_at: stamp,
  updated_at: stamp,
})
const listing = {
  items: [row(76, 'Garage'), row(81, 'Kitchen'), row(82, 'Hallway')],
  next_cursor: null,
}
const likes = { suggestion: { rule: 'likes', place: box, likes: 3, of: 4 } }

const SHOTS = [
  // WB01: the likes -- "3 of the 4 things most like this are in it".
  { name: 'WB01', answer: likes, wait: 'Video cables', reason: true },
  // WB02: nothing alike decides, the newest box.
  {
    name: 'WB02',
    answer: {
      suggestion: {
        rule: 'newest',
        place: { ...box, name: 'Box 13', number: '000-013', path: [] },
        likes: 0,
        of: 0,
      },
    },
    wait: 'Box 13',
    reason: true,
  },
  // WB03: Change, then a pick in the picker.
  { name: 'WB03', answer: likes, wait: 'Video cables', pick: true },
  // WB04: no suggestion (an inventory with no box): Top level, and no reason line.
  { name: 'WB04', answer: { suggestion: null }, wait: 'Top level' },
]

function routeApi(page, answer) {
  return page.route('**/api/v1/**', (route) => {
    const path = new URL(route.request().url()).pathname
    if (path.endsWith('/placement')) return route.fulfill({ json: answer })
    if (path.endsWith('/server')) return route.fulfill({ json: serverInfo })
    if (path.endsWith('/me/ai'))
      return route.fulfill({
        json: { access: 'all', taste_remaining: null, ai_consent_at: '2026-10-01T09:00:00Z' },
      })
    if (path.endsWith('/me/tokens')) return route.fulfill({ json: [] })
    if (path.endsWith('/me')) return route.fulfill({ json: me })
    if (path.endsWith(`/inventories/${inv.id}`)) return route.fulfill({ json: inv })
    if (path.endsWith('/inventories')) return route.fulfill({ json: [inv] })
    if (path.includes('/items')) return route.fulfill({ json: listing })
    throw new Error(`Unexpected API request: ${path}`)
  })
}

const browser = await chromium.launch({ headless: true })
try {
  for (const colorScheme of ['light', 'dark']) {
    for (const shot of SHOTS) {
      const page = await browser.newPage({ viewport: { width: 1280, height: 1100 }, colorScheme })
      await routeApi(page, shot.answer)
      await page.goto(`${base}/inv/${inv.id}/items/new`)
      await page.getByLabel('Name', { exact: true }).fill('HDMI cable')
      const place = page.getByTestId('new.place')
      await place.getByText(shot.wait).waitFor()
      if (shot.reason) await page.getByTestId('new.placeReason').waitFor()
      if (shot.pick) {
        await place.getByRole('button', { name: 'Change' }).click()
        await page.getByRole('dialog').getByText('Garage').click()
        await page.getByRole('button', { name: /^Put it here — Garage/ }).waitFor()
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
