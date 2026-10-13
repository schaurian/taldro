// The AI permission dialog (App Store 5.1.2(i)) and the account card's switch, light and dark,
// against the PRODUCTION bundle.
//
//   npm run build && npm run preview -- --port 5174 --strictPort --host 127.0.0.1 &
//   PLAYWRIGHT_MODULE=playwright node scripts/ai-consent-shots.mjs
//
// All API traffic is fulfilled with fixtures; this never reaches a server. The account has NOT
// allowed AI, so picking a photo on the new-item form (automatic draft on) brings the dialog up.
import { mkdir } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'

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
  item_count: 1,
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
  email_verified_at: inv.created_at,
}
const serverInfo = {
  version: '0.0.0-demo',
  registration: 'open',
  email: true,
  ai: { drafts: true, ask: true, generic: false, smart_search: false },
}
const plan = {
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

function routeApi(page) {
  return page.route('**/api/v1/**', (route) => {
    const path = new URL(route.request().url()).pathname
    if (path.endsWith('/ai/draft'))
      throw new Error('the draft was sent before the person allowed AI')
    if (path.endsWith('/server')) return route.fulfill({ json: serverInfo })
    if (path.endsWith('/me/ai'))
      return route.fulfill({ json: { access: 'taste', taste_remaining: 12, ai_consent_at: null } })
    if (path.endsWith('/me/plan')) return route.fulfill({ json: plan })
    if (path.endsWith('/me/tokens')) return route.fulfill({ json: [] })
    if (path.endsWith('/me')) return route.fulfill({ json: me })
    if (path.endsWith(`/inventories/${inv.id}`)) return route.fulfill({ json: inv })
    if (path.endsWith('/inventories')) return route.fulfill({ json: [inv] })
    if (path.includes('/items')) return route.fulfill({ json: { items: [], next_cursor: null } })
    // The form asks these as it fills; each answers "nothing", as in `new-item-shots.mjs`.
    if (path.endsWith('/placement')) return route.fulfill({ json: { suggestion: null } })
    if (path.endsWith('/duplicates')) return route.fulfill({ json: { results: [{ matches: [] }] } })
    if (path.endsWith('/printers'))
      return route.fulfill({ json: { printers: [], agents: [], setup_url: null } })
    throw new Error(`Unexpected API request: ${path}`)
  })
}

/** A real JPEG made in the page, as `ai-screenshots.mjs` does. */
async function pickAPhoto(page) {
  await page.evaluate(async () => {
    const canvas = document.createElement('canvas')
    canvas.width = 640
    canvas.height = 640
    const g = canvas.getContext('2d')
    g.fillStyle = '#0f6e77'
    g.fillRect(0, 0, 640, 640)
    g.fillStyle = '#b8ecf0'
    g.fillRect(120, 260, 400, 120)
    const blob = await new Promise((r) => canvas.toBlob(r, 'image/jpeg', 0.9))
    const transfer = new DataTransfer()
    transfer.items.add(new File([blob], 'drill.jpg', { type: 'image/jpeg' }))
    const input = document.getElementById('photoFile')
    input.files = transfer.files
    input.dispatchEvent(new Event('change', { bubbles: true }))
  })
}

const browser = await chromium.launch({ headless: true })
try {
  for (const colorScheme of ['light', 'dark']) {
    for (const [label, viewport] of [
      ['desktop', { width: 1280, height: 900 }],
      ['phone', { width: 390, height: 844 }],
    ]) {
      const page = await browser.newPage({ viewport, colorScheme, deviceScaleFactor: 2 })
      await routeApi(page)
      await page.goto(`${base}/inv/${inv.id}/items/new`)
      await page.getByLabel('Name', { exact: true }).waitFor()
      await pickAPhoto(page)
      await page.getByRole('dialog', { name: 'Allow AI features?' }).waitFor()
      await page.screenshot({
        path: `${output}/AC01-web-${label}-${colorScheme}.png`,
        animations: 'disabled',
      })
      await page.close()
    }
  }
} finally {
  await browser.close()
}
