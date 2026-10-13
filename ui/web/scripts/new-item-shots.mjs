// The NEW ITEM form, drafted, in both colour schemes and at both widths, against the PRODUCTION
// bundle.
//
//   npm run build && npm run preview -- --port 5174 --strictPort --host 127.0.0.1 &
//   node scripts/new-item-shots.mjs                    # -> /tmp/taldro-new-item
//   OUT=/tmp/before node scripts/new-item-shots.mjs
//
// This is a CHANGE record, not the parity record: it exists so a layout pass on this form can be
// photographed before and after from the same fixtures and the same browser, and its output is
// attached to a pull request rather than committed (find-by-photo plan, decided question 15).
// `scripts/ai-screenshots.mjs` is what keeps `web-parity-shots/AI02` and `AI03` current; this one
// deliberately duplicates none of that and writes nowhere near it.
//
// Why a script of its own rather than an entry in `scripts/shots.mjs`: that one drives the
// `screenshots.html` harness through a dev server and has no way to select one surface or to
// choose an output directory, and the BEFORE captures have to be taken from a checkout that does
// not have this change in it -- which means the same file, unchanged, has to run on both.
//
// `--host 127.0.0.1` matters: `vite preview` otherwise binds `localhost`, which on the build host
// resolves to `::1` only, while `BASE` below is an IPv4 address.
//
// Set PLAYWRIGHT_MODULE to a local playwright module if it is not installed here -- Playwright is
// deliberately not a dependency of this package (the same trade `scripts/shots.mjs` makes).
//
// All API traffic is fulfilled from the fixtures below; this never reaches a server, never spends
// an AI action and never creates anything. An unexpected request throws rather than painting a
// half-loaded screen.
import { mkdir } from 'node:fs/promises'

// A `playwright-core` entry reached by path is CommonJS, so its `chromium` sits on `.default`
// rather than on the namespace; unwrap whichever one has it. See `scripts/ai-screenshots.mjs`.
const pw = await import(process.env.PLAYWRIGHT_MODULE || 'playwright')
const { chromium } = pw.chromium === undefined && pw.default !== undefined ? pw.default : pw
const output = process.env.OUT || '/tmp/taldro-new-item'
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
  // Confirmed, so the verification banner is not in the frame: these captures are about the form.
  email_verified_at: inv.created_at,
}
const serverInfo = {
  version: '0.0.0-demo',
  registration: 'open',
  email: true,
  ai: { drafts: true, ask: false, generic: false, smart_search: false },
}
const draft = {
  name: 'Cordless drill',
  description: 'An 18 V cordless drill with a keyless chuck, in its case.',
  properties: { brand: 'Bosch', colour: 'blue', material: 'plastic', model: 'GSB 18', size: '18V' },
  tags: ['tool', 'power', 'cordless'],
  serial: 'SN-4711',
  confidence: 0.82,
  from_image: ['name', 'serial'],
  model: 'claude-sonnet-5',
  generic: false,
}

function routeApi(page) {
  return page.route('**/api/v1/**', (route) => {
    const path = new URL(route.request().url()).pathname
    if (path.endsWith('/ai/draft')) return route.fulfill({ json: draft })
    // The form asks these as it fills (#374 placement, #378 duplicates, #420 Print label); the
    // shots are of the draft, so each answers "nothing": no suggestion, no match, no printer.
    if (path.endsWith('/placement')) return route.fulfill({ json: { suggestion: null } })
    if (path.endsWith('/duplicates')) return route.fulfill({ json: { results: [{ matches: [] }] } })
    if (path.endsWith('/printers'))
      return route.fulfill({ json: { printers: [], agents: [], setup_url: null } })
    if (path.endsWith('/server')) return route.fulfill({ json: serverInfo })
    if (path.endsWith('/me/ai'))
      return route.fulfill({
        json: { access: 'taste', taste_remaining: 12, ai_consent_at: '2026-10-01T09:00:00Z' },
      })
    if (path.endsWith('/me/tokens')) return route.fulfill({ json: [] })
    if (path.endsWith('/me')) return route.fulfill({ json: me })
    if (path.endsWith(`/inventories/${inv.id}`)) return route.fulfill({ json: inv })
    if (path.endsWith('/inventories')) return route.fulfill({ json: [inv] })
    if (path.includes('/items')) return route.fulfill({ json: { items: [], next_cursor: null } })
    throw new Error(`Unexpected API request: ${path}`)
  })
}

/**
 * Puts a real JPEG into the file input, made in the page rather than shipped as a binary
 * constant: the picker's own downscaler has to be able to decode it, and a canvas in the browser
 * that is about to render the result is the one place that is guaranteed. `DataTransfer`, not an
 * object URL -- `URL.createObjectURL` is banned in this app and a capture script must not be the
 * one place it reappears.
 */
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
    g.fillStyle = '#00373c'
    g.font = 'bold 56px sans-serif'
    g.fillText('SN-4711', 160, 340)
    const blob = await new Promise((r) => canvas.toBlob(r, 'image/jpeg', 0.9))
    const transfer = new DataTransfer()
    transfer.items.add(new File([blob], 'drill.jpg', { type: 'image/jpeg' }))
    const input = document.getElementById('photoFile')
    input.files = transfer.files
    input.dispatchEvent(new Event('change', { bubbles: true }))
  })
}

// 390 is the iPhone 14/15 CSS width and the narrowest this app is designed for; 1280 is the
// desktop width every other capture in this repo uses.
const WIDTHS = [
  { name: '1280', width: 1280, height: 1400, deviceScaleFactor: 1 },
  { name: '390', width: 390, height: 1400, deviceScaleFactor: 2 },
]

const browser = await chromium.launch({ headless: true })
try {
  for (const colorScheme of ['light', 'dark']) {
    for (const w of WIDTHS) {
      const page = await browser.newPage({
        viewport: { width: w.width, height: w.height },
        colorScheme,
        deviceScaleFactor: w.deviceScaleFactor,
      })
      await routeApi(page)
      await page.goto(`${base}/inv/${inv.id}/items/new`)
      await page.getByLabel('Name', { exact: true }).waitFor()
      await pickAPhoto(page)
      // The three things that say the draft landed: the photo is attached, the suggestions are
      // drawn and at least one field is marked.
      await page.getByRole('button', { name: 'Remove the photo' }).waitFor()
      await page.getByRole('button', { name: 'Add tag cordless' }).waitFor()
      await page.getByText('drafted').first().waitFor()
      // `fullPage`: the point of the capture is the whole form's hierarchy, and no viewport at
      // either width holds the AI action at the top and the suggested tags at the bottom.
      const path = `${output}/new-item-${colorScheme}-${w.name}.png`
      await page.screenshot({ path, animations: 'disabled', fullPage: true })
      console.log(path)
      await page.close()
    }
  }
} finally {
  await browser.close()
}
