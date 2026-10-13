// The six surfaces of FIND BY PHOTO (#342) -- the option on Look up, the find working, and the
// three answers -- light and dark, against the PRODUCTION bundle.
//
//   npm run build && npm run preview -- --port 5174 --strictPort --host 127.0.0.1 &
//   PLAYWRIGHT_MODULE=playwright node scripts/find-screenshots.mjs
//
// `--host 127.0.0.1` matters: `vite preview` otherwise binds `localhost`, which on the build host
// resolves to `::1` only, while `BASE` below is an IPv4 address.
//
// Set PLAYWRIGHT_MODULE to a local playwright module if it is not installed here -- Playwright is
// deliberately not a dependency of this package (the same trade as scripts/ai-ask-screenshots.mjs).
//
// All API traffic is fulfilled with fixtures; this never reaches a server, never signs anybody in
// and never spends an AI action. An unexpected request is a thrown error rather than a silent
// blank, because a capture of a half-loaded screen is worse than no capture.
//
// The photograph is drawn HERE, in the browser, onto a canvas and encoded as a JPEG: the picker
// runs the real resize path on it, so what the capture shows is a real preview built from real
// bytes and not a mocked one -- and no binary fixture has to live in the repository.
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
  name: 'Garage',
  role: 'owner',
  item_count: 24,
  numbering: 'auto',
  next_number: 42,
  reuse_numbers: false,
  created_at: '2026-01-01T00:00:00Z',
  updated_at: '2026-01-02T00:00:00Z',
}
const me = {
  id: '11111111-1111-7111-8111-111111111111',
  email: 'demo@example.test',
  display_name: 'Demo Owner',
  created_at: inv.created_at,
  // Confirmed, so the verification banner is not in the frame: these captures are about the find.
  email_verified_at: inv.created_at,
}
// `find` on, `drafts` on: the same "a provider is configured" the API answers today.
const serverInfo = {
  version: '0.0.0-demo',
  registration: 'open',
  email: true,
  ai: { drafts: true, find: true, ask: true, generic: false, smart_search: true },
}

const itemBase = {
  inventory_id: inv.id,
  description: '',
  quantity: 1,
  tags: [],
  properties: {},
  parent_id: null,
  child_count: 0,
  image: null,
  deleted_at: null,
  created_at: inv.created_at,
  updated_at: inv.created_at,
}
const shelf = [{ id: 'sh', name: 'Shelf B' }]
const drill = {
  ...itemBase,
  id: '33333333-3333-7333-8333-000000000001',
  name: 'Bohrmaschine',
  number: '101-204',
}
const saw = {
  ...itemBase,
  id: '33333333-3333-7333-8333-000000000002',
  name: 'Handsäge',
  number: '101-207',
}
const sander = {
  ...itemBase,
  id: '33333333-3333-7333-8333-000000000003',
  name: 'Schwingschleifer',
  number: '101-211',
}

const draft = {
  name: 'Espressomaschine',
  description: 'A black espresso machine with a portafilter and a steam wand.',
  properties: { colour: 'black', material: 'steel' },
  tags: ['kitchen'],
  serial: null,
  confidence: 0.79,
  from_image: ['name'],
  model: 'demo-vision',
  generic: false,
}

const sure = {
  draft: { ...draft, name: 'Bohrmaschine' },
  sure: true,
  matched: 'meaning',
  candidates: [
    { ...drill, path: shelf, score: 0.93 },
    { ...saw, path: shelf, score: 0.71 },
    { ...sander, path: shelf, score: 0.68 },
  ],
}
const maybe = {
  draft: { ...draft, name: 'Akkuschrauber' },
  sure: false,
  matched: 'meaning',
  candidates: [
    { ...drill, path: shelf, score: 0.74 },
    { ...sander, path: shelf, score: 0.7 },
  ],
}
const nothing = { draft, sure: false, matched: 'meaning', candidates: [] }
const refused = {
  error: {
    code: 'forbidden',
    message: 'the plan has no AI actions left',
    details: { reason: 'plan_allowance_used', resets_at: '2026-11-14T12:00:00Z' },
    request_id: 'demo-1',
  },
}

/** Fulfils every API call from the fixtures above. `find` decides what the route answers. */
function routeApi(page, { find = null, hold = false } = {}) {
  return page.route('**/api/v1/**', async (route) => {
    const path = new URL(route.request().url()).pathname
    if (path.endsWith('/ai/find')) {
      // A find that never answers: the surface stays in its working state for the capture.
      if (hold) return new Promise(() => {})
      if (find === refused) return route.fulfill({ status: 403, json: refused })
      return route.fulfill({ json: find })
    }
    if (path.endsWith('/server')) return route.fulfill({ json: serverInfo })
    if (path.endsWith('/me/ai'))
      return route.fulfill({
        json: { access: 'taste', taste_remaining: 12, ai_consent_at: '2026-10-01T09:00:00Z' },
      })
    if (path.endsWith('/me/tokens')) return route.fulfill({ json: [] })
    if (path.endsWith('/me')) return route.fulfill({ json: me })
    if (path.endsWith(`/inventories/${inv.id}`)) return route.fulfill({ json: inv })
    if (path.endsWith('/inventories')) return route.fulfill({ json: [inv] })
    if (path.includes('/lookup/')) {
      return route.fulfill({
        status: 404,
        json: {
          error: {
            code: 'not_found',
            message: 'no item holds that tag',
            details: { resource: 'tag' },
            request_id: 'demo-2',
          },
        },
      })
    }
    if (path.includes('/items')) return route.fulfill({ json: { items: [], next_cursor: null } })
    throw new Error(`Unexpected API request: ${path}`)
  })
}

/**
 * A real JPEG, made in the page: a 640x480 canvas with a couple of shapes on it, handed to the
 * file input as a `File`. The picker then runs its own resize over it, so the preview in the
 * capture is the data URL the request body would have been built from.
 */
async function choosePhoto(page) {
  const jpeg = await page.evaluate(async () => {
    const canvas = document.createElement('canvas')
    canvas.width = 640
    canvas.height = 480
    const g = canvas.getContext('2d')
    g.fillStyle = '#20504f'
    g.fillRect(0, 0, 640, 480)
    g.fillStyle = '#c9a227'
    g.fillRect(140, 190, 360, 110)
    g.fillStyle = '#1b1b1b'
    g.fillRect(430, 150, 90, 190)
    const blob = await new Promise((resolve) => canvas.toBlob(resolve, 'image/jpeg', 0.9))
    const bytes = new Uint8Array(await blob.arrayBuffer())
    return [...bytes]
  })
  await page.locator('#photoFile').setInputFiles({
    name: 'photo.jpg',
    mimeType: 'image/jpeg',
    buffer: Buffer.from(jpeg),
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
  // `fullPage`: every one of these surfaces has to show both the tag form above it and the
  // answer below, and no viewport holds both.
  await page.screenshot({
    path: `${output}/${name}-web-${colorScheme}.png`,
    animations: 'disabled',
    fullPage: true,
  })
  await page.close()
}

/** Look up, with the option open and a photograph chosen, ready to spend. */
async function upToThePhoto(page) {
  await page.goto(`${base}/inv/${inv.id}/lookup`)
  await page.getByRole('button', { name: 'AI photo' }).click()
  await choosePhoto(page)
  await page.getByRole('button', { name: 'Remove the photo' }).waitFor()
}

const browser = await chromium.launch({ headless: true })
try {
  for (const scheme of ['light', 'dark']) {
    // FP01 -- Look up as it is found: the tag form, and the AI photo option with its hint.
    await shot(browser, 'FP01', scheme, async (page) => {
      await page.goto(`${base}/inv/${inv.id}/lookup`)
      await page.getByRole('button', { name: 'AI photo' }).waitFor()
      await page
        .getByText('Take a photo of the thing and taldro looks for it in this inventory.')
        .waitFor()
    })

    // FP02 -- the find working: the photograph on screen, the action saying what it is doing.
    await shot(
      browser,
      'FP02',
      scheme,
      async (page) => {
        await upToThePhoto(page)
        await page.getByRole('button', { name: 'AI photo' }).click()
        await page.getByRole('button', { name: 'Looking for it in this inventory…' }).waitFor()
      },
      { hold: true },
    )

    // FP03 -- "Looks like: Bohrmaschine", the row, and "Not it?" closed over the other two.
    await shot(
      browser,
      'FP03',
      scheme,
      async (page) => {
        await upToThePhoto(page)
        await page.getByRole('button', { name: 'AI photo' }).click()
        await page.getByRole('heading', { name: 'Looks like: Bohrmaschine' }).waitFor()
        await page.getByRole('button', { name: 'Not it?' }).waitFor()
      },
      { find: sure },
    )

    // FP04 -- "Could be one of these", two rows, the list named.
    await shot(
      browser,
      'FP04',
      scheme,
      async (page) => {
        await upToThePhoto(page)
        await page.getByRole('button', { name: 'AI photo' }).click()
        await page.getByRole('heading', { name: 'Could be one of these' }).waitFor()
        await page.getByRole('list', { name: 'Things this could be' }).waitFor()
      },
      { find: maybe },
    )

    // FP05 -- "Nothing you have matches", the named body, and the way forward.
    await shot(
      browser,
      'FP05',
      scheme,
      async (page) => {
        await upToThePhoto(page)
        await page.getByRole('button', { name: 'AI photo' }).click()
        await page.getByText('Nothing in this inventory is close to Espressomaschine.').waitFor()
        await page.getByRole('button', { name: 'Create it from this photo' }).waitFor()
      },
      { find: nothing },
    )

    // FP06 -- a refusal: the plan's own sentence and the way to the plan, where the action is.
    await shot(
      browser,
      'FP06',
      scheme,
      async (page) => {
        await upToThePhoto(page)
        await page.getByRole('button', { name: 'AI photo' }).click()
        await page.getByRole('link', { name: 'See your plan' }).waitFor()
      },
      { find: refused },
    )
  }
} finally {
  await browser.close()
}
