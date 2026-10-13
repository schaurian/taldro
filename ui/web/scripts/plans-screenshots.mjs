// The surfaces of plans and capacity (#186) -- Settings → Plan, the account card, and the
// refusals and AI counters on existing screens -- light and dark, against the PRODUCTION bundle.
//
//   npm run build && npm run preview -- --port 5174 --strictPort --host 127.0.0.1 &
//   node scripts/plans-screenshots.mjs
//
// `--host 127.0.0.1` matters: `vite preview` otherwise binds `localhost`, which on the build host
// resolves to `::1` only, while `BASE` below is an IPv4 address.
//
// Set PLAYWRIGHT_MODULE to a local playwright module if it is not installed here -- Playwright is
// deliberately not a dependency of this package (the same trade as scripts/ai-ask-screenshots.mjs).
//
// All API traffic is fulfilled with fixtures; this never reaches a server, never creates an
// account and never redeems a key. The "key" below is a key's SHAPE and nothing more. An
// unexpected request is a thrown error rather than a silent blank.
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

/** Noon UTC, `days` from today: the same calendar day in every zone the capture might run in. */
function soon(days) {
  const d = new Date(Date.now() + days * 86_400_000)
  d.setUTCHours(12, 0, 0, 0)
  return d.toISOString()
}

const inv = {
  id: '22222222-2222-7222-8222-222222222222',
  name: 'Workshop',
  role: 'owner',
  item_count: 2000,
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
  // Confirmed, so the verification banner is not in the frame: these captures are about plans.
  email_verified_at: inv.created_at,
}
const serverInfo = {
  version: '0.0.0-demo',
  registration: 'open',
  email: true,
  ai: { drafts: true, ask: true, generic: false, smart_search: false },
  plans: { mode: 'account' },
}
const signedOut = {
  error: { code: 'unauthorized', message: 'no session', request_id: 'demo-0' },
}

const KEY = 'taldro-plan-v1.eyJqdGkiOiJkZW1vIn0.bm90LWEtcmVhbC1zaWduYXR1cmU'
const INVITE = 'kx7f2p9q'

const held = {
  key_id: '01K6M3F0RS5T7V9XZB2D4G6H8J',
  plan: 'teams',
  licensee: 'Acme GmbH',
  status: 'active',
  expires_at: soon(355),
}
const free = {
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
  items: { limit: 2000, used: 1204, read_only: false },
  ai: null,
  held: [],
}
const planAi = {
  pooled: true,
  per_seat: 300,
  period: 'month',
  period_start: soon(-10),
  period_end: soon(20),
  resets_at: soon(20),
  granted: 2400,
  rolled_over: 300,
  remaining: 1741,
}
const teams = {
  ...free,
  plan: 'teams',
  source: 'account',
  status: 'active',
  licensee: 'Acme GmbH',
  starts_at: soon(-10),
  expires_at: soon(355),
  grace_until: soon(369),
  key_id: held.key_id,
  seats: { of: 8, used: 6, counts: 'members' },
  items: { limit: 20000, used: 18432, read_only: false },
  ai: planAi,
  held: [held],
}
const grace = {
  ...teams,
  status: 'grace',
  expires_at: soon(-3),
  grace_until: soon(11),
  ai: { ...planAi, resets_at: null },
  held: [{ ...held, status: 'grace', expires_at: soon(-3) }],
}
const lapsed = {
  ...free,
  status: 'lapsed',
  source: 'account',
  licensee: 'Acme GmbH',
  starts_at: soon(-395),
  expires_at: soon(-30),
  grace_until: soon(-16),
  key_id: held.key_id,
  held: [{ ...held, status: 'lapsed', expires_at: soon(-30) }],
}
const over = { ...teams, items: { limit: 20000, used: 20412, read_only: true } }
const instance = { ...teams, source: 'instance', redeemable: false, key_id: null, held: [] }
// A Teams key in force that sells no AI: `ai` is null on the plan, and `/me/ai` carries the plan
// and no allowance on a counting server (the plan's ambiguity A5).
const teamsNoAi = { ...teams, ai: null }

/** A `403 forbidden` refusal with the plan's `details`, as the API sends it. */
function refused(details, requestId) {
  return {
    status: 403,
    json: {
      error: { code: 'forbidden', message: 'refused by the plan', details, request_id: requestId },
    },
  }
}
const claimed = {
  status: 409,
  json: {
    error: {
      code: 'conflict',
      message: 'the plan key cannot be redeemed on this account',
      details: { reason: 'plan_key_claimed' },
      request_id: 'demo-1',
    },
  },
}
const atLimit = refused({ reason: 'plan_items_exceeded', limit: 2000, used: 2000 }, 'demo-2')
const seatsUsed = refused({ reason: 'plan_seats_used', seats: 8, used: 8 }, 'demo-3')
const importTooBig = refused(
  { reason: 'plan_items_exceeded', limit: 2000, used: 1204, adding: 1500 },
  'demo-4',
)

// `GET /me/ai` in each state the counter has. Inside an inventory the screen asks
// `?inventory=<id>` and the account card asks without it; `routeApi` answers the two separately.
const tasteAi = { access: 'taste', taste_remaining: 12, ai_consent_at: '2026-10-01T09:00:00Z' }
const allowance = {
  remaining: 1741,
  granted: 2400,
  rolled_over: 300,
  pooled: true,
  period_start: soon(-10),
  period_end: soon(20),
  resets_at: soon(20),
}
const countAi = {
  access: 'taste',
  taste_remaining: null,
  plan: 'teams',
  plan_status: 'active',
  allowance,
  seat: null,
}
const spentAi = { ...countAi, allowance: { ...allowance, remaining: 0, rolled_over: 0 } }
const lapsedAi = {
  access: 'taste',
  taste_remaining: null,
  plan: 'free',
  plan_status: 'lapsed',
  allowance: null,
  seat: null,
}
const seatsTakenAi = {
  ...countAi,
  plan: 'home',
  allowance: { ...allowance, remaining: 80, granted: 200, rolled_over: 0 },
  seat: { held: false, of: 2, used: 2 },
}
const noAi = { ...countAi, allowance: null }

const members = [
  {
    user_id: me.id,
    email: me.email,
    display_name: me.display_name,
    role: 'owner',
    joined_at: inv.created_at,
  },
  {
    user_id: '77777777-7777-7777-8777-777777777777',
    email: 'sam@example.test',
    display_name: 'Sam',
    role: 'editor',
    joined_at: '2026-03-12T12:00:00Z',
  },
  {
    user_id: '88888888-8888-7888-8888-888888888888',
    email: 'kim@example.test',
    display_name: 'Kim',
    role: 'viewer',
    joined_at: '2026-06-02T12:00:00Z',
  },
]

/**
 * Fulfils every API call from the fixtures above. The options override one answer each:
 * `myAi` is the account's (no `?inventory=`), `myAiHere` the inventory's (defaults to `myAi`).
 */
function routeApi(
  page,
  {
    plan = free,
    myAi = tasteAi,
    myAiHere = myAi,
    session = true,
    redeem = null,
    create = null,
    accept = null,
    register = null,
    promote = null,
    importRun = null,
  } = {},
) {
  return page.route('**/api/v1/**', (route) => {
    const request = route.request()
    const method = request.method()
    const url = new URL(request.url())
    const path = url.pathname
    if (path.endsWith('/me/plan/redeem')) return route.fulfill(redeem ?? { json: plan })
    if (path.endsWith('/me/plan')) return route.fulfill({ json: plan })
    if (path.endsWith('/me/ai')) {
      return route.fulfill({ json: url.searchParams.has('inventory') ? myAiHere : myAi })
    }
    if (path.endsWith('/server')) return route.fulfill({ json: serverInfo })
    if (path.endsWith('/me/tokens')) return route.fulfill({ json: [] })
    if (path.endsWith('/me')) {
      return session ? route.fulfill({ json: me }) : route.fulfill({ status: 401, json: signedOut })
    }
    if (method === 'POST' && path.endsWith('/auth/register')) {
      return route.fulfill(register ?? { status: 201, json: {} })
    }
    if (method === 'POST' && path.endsWith(`/invites/${INVITE}/accept`)) {
      return route.fulfill(accept ?? { json: inv })
    }
    if (path.endsWith(`/invites/${INVITE}`)) {
      return route.fulfill({ json: { inventory_name: inv.name, role: 'editor' } })
    }
    if (path.endsWith('/ai/threads')) return route.fulfill({ json: { threads: [] } })
    if (method === 'POST' && path.endsWith(`/inventories/${inv.id}/items`)) {
      return route.fulfill(create ?? { status: 201, json: {} })
    }
    if (method === 'PATCH' && path.includes(`/inventories/${inv.id}/members/`)) {
      return route.fulfill(promote ?? { json: members[2] })
    }
    if (path.endsWith(`/inventories/${inv.id}/members`)) return route.fulfill({ json: members })
    if (path.includes('/items')) return route.fulfill({ json: { items: [], next_cursor: null } })
    if (path.endsWith(`/inventories/${inv.id}`)) return route.fulfill({ json: inv })
    if (method === 'POST' && path.endsWith('/inventories/import')) {
      return route.fulfill(importRun ?? { status: 201, json: {} })
    }
    if (path.endsWith('/inventories')) return route.fulfill({ json: [inv] })
    throw new Error(`Unexpected API request: ${method} ${path}`)
  })
}

async function shot(browser, name, colorScheme, run, opts = {}) {
  const page = await browser.newPage({
    viewport: { width: 1280, height: 1100 },
    colorScheme,
    deviceScaleFactor: 2,
  })
  await routeApi(page, opts)
  await run(page)
  // A click on a control far down a long form leaves the window scrolled, and a full-page capture
  // then paints the sticky header and the inventory nav at that offset, across the middle of the
  // picture (PL10 was captured that way once). Wind it back to the top first.
  await page.evaluate(() => window.scrollTo(0, 0))
  await page.waitForTimeout(200)
  // Full-page: the plan page's top (the About line) and its bottom (the keys and the field) are
  // both what these captures are for.
  const file = `${name}-web-${colorScheme}.png`
  await page.screenshot({ path: `${output}/${file}`, animations: 'disabled', fullPage: true })
  console.log(file)
  await page.close()
}

const browser = await chromium.launch({ headless: true })
try {
  for (const scheme of ['light', 'dark']) {
    // PL01 -- Free, nothing held: the About line, the items against the Free limit, the field.
    await shot(browser, 'PL01', scheme, async (page) => {
      await page.goto(`${base}/account/plan`)
      await page.getByText('Free, for personal use').waitFor()
      await page.getByLabel('Plan key').waitFor()
    })
    // PL02 -- Teams in force: seats, items and bar, AI, the key held, the renewal hint.
    await shot(
      browser,
      'PL02',
      scheme,
      async (page) => {
        await page.goto(`${base}/account/plan`)
        await page.getByText('Licensed to Acme GmbH — Teams, 8 seats').waitFor()
        await page.getByRole('button', { name: 'Remove the Teams key for Acme GmbH' }).waitFor()
      },
      { plan: teams },
    )
    // PL03 -- in grace: nothing changed, and until when.
    await shot(
      browser,
      'PL03',
      scheme,
      async (page) => {
        await page.goto(`${base}/account/plan`)
        await page.getByText(/— expired, grace until/).waitFor()
      },
      { plan: grace },
    )
    // PL04 -- lapsed: Free, whose plan it was, what changed.
    await shot(
      browser,
      'PL04',
      scheme,
      async (page) => {
        await page.goto(`${base}/account/plan`)
        await page.getByText(/^Acme GmbH’s plan expired on/).waitFor()
      },
      { plan: lapsed },
    )
    // PL05 -- over the item limit: read-only, nothing deleted, export works.
    await shot(
      browser,
      'PL05',
      scheme,
      async (page) => {
        await page.goto(`${base}/account/plan`)
        await page.getByText(/^Over the limit, so everything on this plan is read-only/).waitFor()
      },
      { plan: over },
    )
    // PL06 -- a key another account holds: the refusal under the field, the key still in it.
    await shot(
      browser,
      'PL06',
      scheme,
      async (page) => {
        await page.goto(`${base}/account/plan`)
        await page.getByLabel('Plan key').fill(KEY)
        await page.getByRole('button', { name: 'Use this key' }).click()
        await page.getByText(/^This key is already in use by another account/).waitFor()
      },
      { redeem: claimed },
    )
    // PL07 -- the confirmation before a key is removed.
    await shot(
      browser,
      'PL07',
      scheme,
      async (page) => {
        await page.goto(`${base}/account/plan`)
        await page.getByRole('button', { name: 'Remove the Teams key for Acme GmbH' }).click()
        await page.getByRole('dialog').waitFor()
        await page.getByText(/paste the same key again at any time/).waitFor()
      },
      { plan: teams },
    )
    // PL08 -- instance mode: the operator's plan, and no field.
    await shot(
      browser,
      'PL08',
      scheme,
      async (page) => {
        await page.goto(`${base}/account/plan`)
        await page.getByText(/^This server’s plan is set by its operator/).waitFor()
      },
      { plan: instance },
    )
    // PL09 -- the account page's Plan card: the About line on the web, and the AI card under it
    // counting the plan's actions (the account card asks `/me/ai` without an inventory).
    await shot(
      browser,
      'PL09',
      scheme,
      async (page) => {
        await page.goto(`${base}/account`)
        await page.getByRole('link', { name: 'Plan details and key' }).waitFor()
        await page.getByText(/AI actions left until/).waitFor()
      },
      { plan: teams, myAi: countAi },
    )
    // PL10 -- a create refused at the item limit: the notice where the create is.
    await shot(
      browser,
      'PL10',
      scheme,
      async (page) => {
        await page.goto(`${base}/inv/${inv.id}/items/new`)
        await page.getByLabel('Name', { exact: true }).fill('Cordless drill')
        await page.getByRole('button', { name: /create item/i }).click()
        await page.getByRole('link', { name: 'See your plan' }).waitFor()
      },
      { create: atLimit },
    )
    // PL11 -- ask taldro with the plan's actions spent: the line where the counter stood.
    await shot(
      browser,
      'PL11',
      scheme,
      async (page) => {
        await page.goto(`${base}/inv/${inv.id}/ask`)
        await page.getByText(/^No AI actions left until/).waitFor()
      },
      { myAiHere: spentAi },
    )

    // PL12 -- Join refused, every seat taken: the joiner's sentence, and no link to a plan that
    // is not theirs.
    await shot(
      browser,
      'PL12',
      scheme,
      async (page) => {
        await page.goto(`${base}/invite/${INVITE}`)
        await page.getByRole('button', { name: 'Join this inventory' }).click()
        await page
          .getByText(/^Every seat on this inventory’s plan is taken, so you cannot/)
          .waitFor()
      },
      { accept: seatsUsed },
    )
    // PL13 -- Create account with an invite, refused: no account was created, and no link.
    await shot(
      browser,
      'PL13',
      scheme,
      async (page) => {
        await page.goto(`${base}/register?invite=${INVITE}`)
        await page.getByLabel('Email').fill('new@example.test')
        await page.getByLabel('Password', { exact: true }).fill('correct horse battery')
        await page.getByLabel('Display name').fill('New Person')
        await page.getByRole('button', { name: 'Create account' }).click()
        await page.getByText(/^Every seat on that inventory’s plan is taken/).waitFor()
      },
      { session: false, register: seatsUsed },
    )
    // PL14 -- a promotion refused: the owner's sentence, with the numbers.
    await shot(
      browser,
      'PL14',
      scheme,
      async (page) => {
        await page.goto(`${base}/inv/${inv.id}/members`)
        await page.getByLabel('Role of Kim').selectOption('editor')
        await page.getByText(/^Every seat on this inventory’s plan is taken \(/).waitFor()
      },
      { promote: seatsUsed },
    )
    // PL15 -- an import bigger than the plan: the import's own sentence, and its promise.
    await shot(
      browser,
      'PL15',
      scheme,
      async (page) => {
        await page.goto(`${base}/inventories`)
        await page.locator('#importFile').setInputFiles({
          name: 'workshop-export.zip',
          mimeType: 'application/zip',
          buffer: Buffer.from('PK\u0005\u0006'),
        })
        await page.getByRole('button', { name: 'Import an inventory' }).click()
        await page.getByText(/^This archive holds/).waitFor()
      },
      { importRun: importTooBig },
    )
    // PL16 -- the create form counting the covering plan's actions beside AI draft from photo.
    await shot(
      browser,
      'PL16',
      scheme,
      async (page) => {
        await page.goto(`${base}/inv/${inv.id}/items/new`)
        await page.getByText(/AI actions left until/).waitFor()
      },
      { myAiHere: countAi },
    )
    // PL17 -- the create form under a lapsed plan: AI paused, AI draft from photo disabled.
    await shot(
      browser,
      'PL17',
      scheme,
      async (page) => {
        await page.goto(`${base}/inv/${inv.id}/items/new`)
        await page
          .getByText('The plan that paid for AI here has expired, so AI is paused.')
          .waitFor()
      },
      { myAiHere: lapsedAi },
    )
    // PL18 -- the create form with every AI seat on a Home plan taken by others.
    await shot(
      browser,
      'PL18',
      scheme,
      async (page) => {
        await page.goto(`${base}/inv/${inv.id}/items/new`)
        await page.getByText('Every AI seat on this plan is taken by someone else.').waitFor()
      },
      { myAiHere: seatsTakenAi },
    )
    // PL19 -- ask taldro in an inventory whose plan sells no AI.
    await shot(
      browser,
      'PL19',
      scheme,
      async (page) => {
        await page.goto(`${base}/inv/${inv.id}/ask`)
        await page.getByText('The plan covering this inventory does not include AI.').waitFor()
      },
      { myAiHere: noAi },
    )
    // PL20 -- the account page under a lapsed plan: the Plan card and the AI card agree.
    await shot(
      browser,
      'PL20',
      scheme,
      async (page) => {
        await page.goto(`${base}/account`)
        await page.getByText('Your plan has expired, so AI is paused.').waitFor()
      },
      { plan: lapsed, myAi: lapsedAi },
    )
    // PL21 -- the account page with a plan in force that does not include AI.
    await shot(
      browser,
      'PL21',
      scheme,
      async (page) => {
        await page.goto(`${base}/account`)
        await page.getByText('Your plan does not include AI.').waitFor()
      },
      { plan: teamsNoAi, myAi: noAi },
    )
  }
} finally {
  await browser.close()
}
