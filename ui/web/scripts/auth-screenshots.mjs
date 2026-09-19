// The eight surfaces of password reset, email verification and API tokens, light and dark,
// against the PRODUCTION bundle.
//
//   npm run build && npm run preview -- --port 5174 --strictPort &
//   node scripts/auth-screenshots.mjs
//
// Set PLAYWRIGHT_MODULE to a local playwright module if it is not installed here -- Playwright is
// deliberately not a dependency of this package (same trade as scripts/brand-screenshots.mjs).
//
// All API traffic is fulfilled with fixtures; this never reaches a server, never creates an
// account and never mints a token. An unexpected request is a thrown error rather than a silent
// blank, because a capture of a half-loaded screen is worse than no capture. The token secret in
// the fixture is obviously not a token: a capture that showed a real one is a capture somebody
// eventually pastes somewhere.
import { mkdir } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'

// `playwright-core`'s entry is CommonJS, so pointing PLAYWRIGHT_MODULE at a file in another
// checkout gives a namespace whose `chromium` sits on `.default` rather than on the namespace
// itself -- Node's named-export detection does not see through it. Unwrap whichever one has it.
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
  // Unconfirmed, because the banner and the Resend button are two of the eight surfaces.
  email_verified_at: null,
}
const tokens = [
  {
    id: '77777777-7777-7777-8777-000000000001',
    name: 'Firefox on Linux',
    created_at: '2026-02-01T09:00:00Z',
    last_used_at: '2026-03-01T08:30:00Z',
    current: true,
    kind: 'session',
    expires_at: null,
    read_only: false,
  },
  {
    id: '77777777-7777-7777-8777-000000000002',
    name: 'Backup script',
    created_at: '2026-02-10T09:00:00Z',
    last_used_at: null,
    current: false,
    kind: 'api',
    expires_at: '2026-06-01T00:00:00Z',
    read_only: true,
  },
]
const created = {
  id: '77777777-7777-7777-8777-000000000009',
  name: 'Label printer',
  kind: 'api',
  created_at: '2026-03-01T00:00:00Z',
  expires_at: null,
  read_only: false,
  token: 'tal_EXAMPLE_ONLY_not_a_real_token',
}
const gone = {
  error: {
    code: 'gone',
    message: 'already used',
    details: { reason: 'token_used' },
    request_id: 'demo-1',
  },
}

/**
 * Fulfils every API call from the fixtures above. `registration` and `resetGone` are the two
 * knobs a capture flips.
 */
function routeApi(page, { registration = 'open', resetGone = false } = {}) {
  return page.route('**/api/v1/**', (route) => {
    const path = new URL(route.request().url()).pathname
    if (path.endsWith('/server'))
      // `ai` is part of `ServerInfo` since slice 1 and gained `smart_search` in slice 2. All
      // four false is a server with no AI at all, which is what these auth captures are of.
      return route.fulfill({
        json: {
          version: '0.0.0-demo',
          registration,
          email: true,
          ai: { drafts: false, ask: false, generic: false, smart_search: false },
        },
      })
    if (path.endsWith('/auth/forgot')) return route.fulfill({ status: 202, body: '' })
    if (path.endsWith('/auth/verify')) return route.fulfill({ status: 204, body: '' })
    if (path.endsWith('/auth/reset'))
      return resetGone
        ? route.fulfill({ status: 410, json: gone })
        : route.fulfill({ status: 204, body: '' })
    if (path.endsWith('/me/verification/resend')) return route.fulfill({ status: 202, body: '' })
    if (path.endsWith('/me/tokens') && route.request().method() === 'POST')
      return route.fulfill({ status: 201, json: created })
    if (path.endsWith('/me/tokens')) return route.fulfill({ json: tokens })
    if (path.endsWith('/me')) return route.fulfill({ json: me })
    if (path.endsWith(`/inventories/${inv.id}`)) return route.fulfill({ json: inv })
    if (path.endsWith('/inventories')) return route.fulfill({ json: [inv] })
    throw new Error(`Unexpected API request: ${path}`)
  })
}

async function shot(browser, name, colorScheme, height, run, opts = {}) {
  const page = await browser.newPage({
    viewport: { width: 1280, height },
    colorScheme,
    deviceScaleFactor: 2,
  })
  await routeApi(page, opts)
  await run(page)
  await page.screenshot({
    path: `${output}/${name}-web-${colorScheme}.png`,
    animations: 'disabled',
  })
  await page.close()
}

const browser = await chromium.launch({ headless: true })
try {
  for (const scheme of ['light', 'dark']) {
    // E01 -- sign in, with "Forgot password?" under the password field.
    await shot(browser, 'E01', scheme, 1000, async (page) => {
      await page.goto(`${base}/signin`)
      await page.getByRole('link', { name: 'Forgot password?' }).waitFor()
    })

    // E02 -- register on an invite-only instance: the code required, and the sentence saying why.
    await shot(
      browser,
      'E02',
      scheme,
      1200,
      async (page) => {
        await page.goto(`${base}/register`)
        await page.getByText('This taldro is invite-only').waitFor()
      },
      { registration: 'invite' },
    )

    // E03 -- /forgot after Send: the one sentence that says nothing about the address.
    await shot(browser, 'E03', scheme, 800, async (page) => {
      await page.goto(`${base}/forgot`)
      await page.getByLabel('Email', { exact: true }).fill('demo@example.test')
      await page.getByRole('button', { name: 'Send the link' }).click()
      await page.getByText('If that address has an account, a mail is on its way.').waitFor()
    })

    // E04 -- /reset from the link: the form, with the token ALREADY out of the address bar.
    await shot(browser, 'E04', scheme, 900, async (page) => {
      await page.goto(`${base}/reset?token=demo-capture-token`)
      // Exact, or it also matches "Repeat the new password".
      await page.getByLabel('New password', { exact: true }).waitFor()
      if (page.url().includes('demo-capture-token')) {
        throw new Error('the token is still in the URL; the strip rule is broken')
      }
    })

    // E05 -- /reset refused: "That link has already been used." and the way to ask again.
    await shot(
      browser,
      'E05',
      scheme,
      900,
      async (page) => {
        await page.goto(`${base}/reset?token=demo-capture-token`)
        await page.getByLabel('New password', { exact: true }).fill('hunter2hunter2')
        await page.getByLabel('Repeat the new password', { exact: true }).fill('hunter2hunter2')
        await page.getByRole('button', { name: 'Set the password' }).click()
        await page.getByText('That link has already been used.').waitFor()
      },
      { resetGone: true },
    )

    // E06 -- /verify succeeded.
    await shot(browser, 'E06', scheme, 700, async (page) => {
      await page.goto(`${base}/verify?token=demo-capture-token`)
      await page.getByText('Your email address is confirmed.').waitFor()
    })

    // E07 -- the account page, unconfirmed: the banner at the top and the Email card below it.
    await shot(browser, 'E07', scheme, 1500, async (page) => {
      await page.goto(`${base}/account`)
      await page.getByText('Verify your email — we sent a link to demo@example.test').waitFor()
      await page.getByLabel('New email address', { exact: true }).waitFor()
    })

    // E08 -- the token screen with both kinds listed, and the dialog showing the secret once.
    await shot(browser, 'E08', scheme, 1100, async (page) => {
      await page.goto(`${base}/account/tokens`)
      await page.getByText('Backup script').waitFor()
      await page.getByRole('button', { name: 'Create token' }).click()
      await page.getByLabel('Name', { exact: true }).fill('Label printer')
      await page.getByRole('button', { name: 'Create token' }).last().click()
      await page.getByText('Copy it now. This is the only time it is shown.').waitFor()
    })
  }
} finally {
  await browser.close()
}
