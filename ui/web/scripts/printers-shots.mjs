// LABEL PRINTERS (#420) on the web -- the Printers page, Print label on New item, the note on the
// item, Send to on the Labels page -- light and dark, against the PRODUCTION bundle.
//
//   npm run build && npm run preview -- --port 5174 --strictPort --host 127.0.0.1 &
//   node scripts/printers-shots.mjs                    # -> /tmp/taldro-printers
//   OUT=/tmp/after node scripts/printers-shots.mjs
//
// A CHANGE record, like `scripts/new-item-shots.mjs`: its output is attached to the pull request,
// not committed. Set PLAYWRIGHT_MODULE to a local playwright module if it is not installed here.
//
// Every API request is fulfilled from the fixtures below and an unexpected one throws: no server,
// no account, no printer. `--host 127.0.0.1` because `vite preview` otherwise binds `::1` only on
// the build host.
import { mkdir } from 'node:fs/promises'

const pw = await import(process.env.PLAYWRIGHT_MODULE || 'playwright')
const { chromium } = pw.chromium === undefined && pw.default !== undefined ? pw.default : pw
const output = process.env.OUT || '/tmp/taldro-printers'
const base = process.env.BASE || 'http://127.0.0.1:5174'
await mkdir(output, { recursive: true })

const stamp = '2026-09-28T10:00:00Z'
const inv = {
  id: '22222222-2222-7222-8222-222222222222',
  name: 'Workshop',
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
const serverInfo = {
  version: '0.0.0-demo',
  registration: 'open',
  email: true,
  ai: { drafts: false, find: false, ask: false, generic: false, smart_search: false },
}
const agentId = '55555555-5555-7555-8555-000000000001'
const werkstatt = {
  id: '44444444-4444-7444-8444-000000000001',
  agent_id: agentId,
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
  waiting: 2,
}
const dymo = {
  id: '44444444-4444-7444-8444-000000000002',
  agent_id: agentId,
  queue: 'Dymo450',
  name: 'Dymo',
  is_default: false,
  content: 'qr_only',
  show_name: false,
  media: null,
  media_source: null,
  manual_media: null,
  online: false,
  fits: false,
  waiting: 0,
}
const view = {
  printers: [werkstatt, dymo],
  agents: [
    {
      id: agentId,
      name: 'werkstatt-pi',
      version: '0.18.0',
      online: true,
      last_seen_at: stamp,
      queues: [
        {
          queue: 'QL700',
          make_model: 'Brother QL-700',
          media: werkstatt.media,
          media_source: 'printer',
          printer_id: werkstatt.id,
        },
        {
          queue: 'Dymo450',
          make_model: 'DYMO LabelWriter 450',
          media: null,
          media_source: null,
          printer_id: dymo.id,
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
const job = (over) => ({
  id: '66666666-6666-7666-8666-000000000001',
  printer_id: werkstatt.id,
  printer_name: 'Werkstatt',
  item_id: null,
  item_name: null,
  state: 'waiting',
  reason: null,
  created_at: stamp,
  sent_at: null,
  finished_at: null,
  ...over,
})
const item = (n, name) => ({
  id: `33333333-3333-7333-8333-0000000000${n}`,
  inventory_id: inv.id,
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
  created_at: stamp,
  updated_at: stamp,
})
const drill = item(42, 'Cordless drill')
const saw = item(43, 'Jigsaw')

function routeApi(page, jobState) {
  return page.route('**/api/v1/**', (route) => {
    const req = route.request()
    const path = new URL(req.url()).pathname
    if (path.endsWith('/printers/pairings'))
      return route.fulfill({
        status: 201,
        json: { code: 'K7PM3QXA', expires_at: stamp, api_url: 'https://api.taldro.com' },
      })
    if (path.endsWith(`/printers/${werkstatt.id}/jobs`))
      return route.fulfill({
        json: {
          jobs: [
            job({ item_id: drill.id, item_name: drill.name }),
            job({ id: '66666666-6666-7666-8666-000000000002' }),
          ],
        },
      })
    if (path.endsWith('/printers')) return route.fulfill({ json: view })
    if (path.includes('/print-jobs/'))
      return route.fulfill({
        json: job({
          item_id: drill.id,
          item_name: drill.name,
          state: jobState,
          reason: jobState === 'failed' ? 'media-empty' : null,
        }),
      })
    if (path.endsWith('/print'))
      return route.fulfill({
        status: 202,
        json: { job: job({ item_id: drill.id, item_name: drill.name }) },
      })
    if (path.endsWith('/tags/generate'))
      return route.fulfill({ json: { tag: 'tt-k7pm3qxa2b4c6d8e', created: false } })
    if (path.endsWith('/server')) return route.fulfill({ json: serverInfo })
    if (path.endsWith('/me/ai'))
      return route.fulfill({
        json: { access: 'all', taste_remaining: null, ai_consent_at: '2026-10-01T09:00:00Z' },
      })
    if (path.endsWith('/me/tokens')) return route.fulfill({ json: [] })
    if (path.endsWith('/me')) return route.fulfill({ json: me })
    if (path.endsWith(`/inventories/${inv.id}`)) return route.fulfill({ json: inv })
    if (path.endsWith('/inventories')) return route.fulfill({ json: [inv] })
    if (path.endsWith('/items') && req.method() === 'POST')
      return route.fulfill({ status: 201, json: drill })
    if (path.endsWith(`/items/${drill.id}`)) return route.fulfill({ json: { ...drill, path: [] } })
    if (path.endsWith(`/items/${saw.id}`)) return route.fulfill({ json: { ...saw, path: [] } })
    if (path.endsWith('/items')) return route.fulfill({ json: { items: [], next_cursor: null } })
    throw new Error(`Unexpected API request: ${req.method()} ${path}`)
  })
}

const SHOTS = [
  {
    name: 'printers',
    width: 1280,
    go: `/inv/${inv.id}/printers`,
    run: async (page) => {
      await page.getByRole('button', { name: 'Add printer' }).click()
      await page.getByText('taldro-print pair https://api.taldro.com K7PM3QXA').waitFor()
      await page.getByText('Waiting labels').waitFor()
    },
  },
  {
    name: 'printers-phone',
    width: 390,
    go: `/inv/${inv.id}/printers`,
    run: async (page) => {
      await page.getByRole('button', { name: 'Add printer' }).click()
      await page.getByText('taldro-print pair https://api.taldro.com K7PM3QXA').waitFor()
    },
  },
  {
    name: 'new-item-switch',
    width: 1280,
    go: `/inv/${inv.id}/items/new`,
    run: async (page) => {
      await page.getByLabel('Name', { exact: true }).fill('Cordless drill')
      await page.getByRole('switch', { name: 'Print label' }).waitFor()
    },
  },
  {
    name: 'item-note-sent',
    width: 1280,
    jobState: 'waiting',
    go: `/inv/${inv.id}/items/new`,
    run: async (page) => {
      await page.getByLabel('Name', { exact: true }).fill('Cordless drill')
      await page.getByRole('button', { name: 'Create item' }).click()
      await page.getByText('Label sent to Werkstatt').waitFor()
    },
  },
  {
    name: 'item-note-failed',
    width: 1280,
    jobState: 'failed',
    go: `/inv/${inv.id}/items/new`,
    run: async (page) => {
      await page.getByLabel('Name', { exact: true }).fill('Cordless drill')
      await page.getByRole('button', { name: 'Create item' }).click()
      await page.getByText('Label not printed: out of labels').waitFor()
    },
  },
  {
    name: 'labels-send-to',
    width: 1280,
    go: `/inv/${inv.id}/labels?items=${drill.id},${saw.id}`,
    run: async (page) => {
      await page.getByRole('button', { name: 'Send to Werkstatt' }).click()
      await page.getByText('2 labels sent to Werkstatt').waitFor()
    },
  },
]

const browser = await chromium.launch({ headless: true })
try {
  for (const colorScheme of ['light', 'dark']) {
    for (const shot of SHOTS) {
      const page = await browser.newPage({
        viewport: { width: shot.width, height: 1000 },
        colorScheme,
        deviceScaleFactor: shot.width < 600 ? 2 : 1,
      })
      await routeApi(page, shot.jobState ?? 'waiting')
      await page.goto(`${base}${shot.go}`)
      await shot.run(page)
      const file = `${output}/${shot.name}-${colorScheme}.png`
      await page.screenshot({ path: file, animations: 'disabled', fullPage: true })
      console.log(file)
      await page.close()
    }
  }
} finally {
  await browser.close()
}
