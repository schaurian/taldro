// The three AI surfaces of slice 1, light and dark, against the PRODUCTION bundle.
//
//   npm run build && npm run preview -- --port 5174 --strictPort --host 127.0.0.1 &
//   node scripts/ai-screenshots.mjs
//
// `--host 127.0.0.1` matters: `vite preview` otherwise binds `localhost`, which on the build host
// resolves to `::1` only, while `BASE` below is an IPv4 address.
//
// Set PLAYWRIGHT_MODULE to a local playwright module if it is not installed here -- Playwright is
// deliberately not a dependency of this package (same trade as scripts/brand-screenshots.mjs and
// scripts/shots.mjs: a browser download in `npm ci` to serve a check that runs on demand).
//
// All API traffic is fulfilled with fixtures; this never reaches a server and never creates an
// account, an item or a tag. An unexpected request is a thrown error rather than a silent blank,
// because a capture of a half-loaded screen is worse than no capture.
import { mkdir } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'

// A `playwright-core` entry reached by path is CommonJS, so its `chromium` sits on `.default`
// rather than on the namespace; unwrap whichever one has it. See `scripts/auth-screenshots.mjs`.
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
  // Confirmed, so the verification banner is not in the frame: these captures are about AI.
  email_verified_at: inv.created_at,
}
const serverInfo = {
  version: '0.0.0-demo',
  registration: 'open',
  email: true,
  // `smart_search` is part of `AiInfo` since slice 2; an incomplete object would leave the
  // by-meaning section reading an undefined flag rather than a false one.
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
/**
 * `GET /me/plan`, which the account page has read since #186 -- without it this script died on
 * `Unexpected API request: /api/v1/me/plan` before it took its first capture. Free and
 * redeemable, so the plan card says what a fresh account's says and the AI captures are not
 * about a plan.
 */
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
const gateway = {
  error: {
    code: 'bad_gateway',
    message: 'the provider did not answer',
    details: { reason: 'ai_provider' },
    request_id: 'demo-1',
  },
}

/** Fulfils every API call from the fixtures above. `failDraft` makes the draft route a 502. */
function routeApi(page, { failDraft }) {
  return page.route('**/api/v1/**', (route) => {
    const path = new URL(route.request().url()).pathname
    if (path.endsWith('/ai/draft')) {
      return failDraft
        ? route.fulfill({ status: 502, json: gateway })
        : route.fulfill({ json: draft })
    }
    if (path.endsWith('/server')) return route.fulfill({ json: serverInfo })
    if (path.endsWith('/me/ai'))
      return route.fulfill({
        json: { access: 'taste', taste_remaining: 12, ai_consent_at: '2026-10-01T09:00:00Z' },
      })
    if (path.endsWith('/me/plan')) return route.fulfill({ json: plan })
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

const browser = await chromium.launch({ headless: true })
try {
  for (const colorScheme of ['light', 'dark']) {
    // AI01 -- the account card: the switch, the counter and the privacy paragraph.
    const account = await browser.newPage({
      viewport: { width: 1280, height: 1200 },
      colorScheme,
      deviceScaleFactor: 2,
    })
    await routeApi(account, { failDraft: false })
    await account.goto(`${base}/account`)
    const toggle = account.getByRole('switch', {
      name: 'AI draft from photos automatically',
    })
    await toggle.waitFor()
    await account.getByText('12 free AI actions left').waitFor()
    // The AI card sits below the password card, so it is off-screen when the page first paints.
    // A `waitFor` proves it EXISTS; scrolling is what puts it in the frame.
    await toggle.scrollIntoViewIfNeeded()
    await account.screenshot({
      path: `${output}/AI01-web-${colorScheme}.png`,
      animations: 'disabled',
    })
    await account.close()

    // AI02 -- the new-item form after an automatic draft: the marks, the suggestions, the counter.
    const drafted = await browser.newPage({
      viewport: { width: 1280, height: 1500 },
      colorScheme,
      deviceScaleFactor: 2,
    })
    await routeApi(drafted, { failDraft: false })
    await drafted.goto(`${base}/inv/${inv.id}/items/new`)
    await drafted.getByLabel('Name', { exact: true }).waitFor()
    await pickAPhoto(drafted)
    await drafted.getByRole('button', { name: 'Remove the photo' }).waitFor()
    await drafted.getByRole('button', { name: 'Add tag cordless' }).waitFor()
    await drafted.getByText('drafted').first().waitFor()
    // `fullPage`, because this one capture has to show the marks at the top of the form AND the
    // suggested tags at the bottom of it, and no viewport holds both.
    await drafted.screenshot({
      path: `${output}/AI02-web-${colorScheme}.png`,
      animations: 'disabled',
      fullPage: true,
    })
    await drafted.close()

    // AI03 -- the same form after a provider failure: one line, and the photo still attached.
    const failed = await browser.newPage({
      viewport: { width: 1280, height: 1200 },
      colorScheme,
      deviceScaleFactor: 2,
    })
    await routeApi(failed, { failDraft: true })
    await failed.goto(`${base}/inv/${inv.id}/items/new`)
    await failed.getByLabel('Name', { exact: true }).waitFor()
    await pickAPhoto(failed)
    const line = failed.getByText('No draft this time')
    await line.waitFor()
    await failed.getByRole('button', { name: 'Remove the photo' }).waitFor()
    // The failure line is under the photo, which is most of the page: scroll it into the frame.
    await line.scrollIntoViewIfNeeded()
    await failed.screenshot({
      path: `${output}/AI03-web-${colorScheme}.png`,
      animations: 'disabled',
    })
    await failed.close()
  }
} finally {
  await browser.close()
}
