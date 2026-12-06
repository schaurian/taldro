/**
 * Write every screen, in both colour schemes, to PNG.
 *
 *   npx vite --port 5199 &
 *   node scripts/shots.mjs            # -> /tmp/taldro-shots
 *   OUT=/somewhere node scripts/shots.mjs
 *
 * Playwright is not a dependency of this package and deliberately is not: this runs by hand when
 * somebody asks what the redesign looks like, and adding a browser download to `npm ci` to serve
 * that would be a poor trade. Point `PW` at any checkout that has `playwright-core`.
 */
import { mkdir } from 'node:fs/promises'

const OUT = process.env.OUT ?? '/tmp/taldro-shots'
const BASE = process.env.BASE ?? 'http://localhost:5199/screenshots.html'
const PW = process.env.PW ?? 'playwright-core'

const { chromium } = await import(PW)

/** `click` opens a dialog on the screen first, so the shot is of the dialog rather than the page. */
const SHOTS = [
  { name: 'signin', screen: 'signin', w: 1280, h: 900 },
  { name: 'items', screen: 'items', w: 1280, h: 900 },
  { name: 'items-level', screen: 'items-level', w: 1280, h: 900 },
  { name: 'items-empty', screen: 'items-empty', w: 1280, h: 700 },
  { name: 'detail', screen: 'detail', w: 1280, h: 1100 },
  { name: 'form', screen: 'form', w: 1280, h: 1100 },
  { name: 'form-level', screen: 'form-level', w: 1280, h: 1100 },
  { name: 'trash', screen: 'trash', w: 1280, h: 760 },
  { name: 'picker', screen: 'detail', w: 1280, h: 900, click: 'Move…' },
  { name: 'lookup', screen: 'lookup', w: 1280, h: 700 },
  { name: 'lookup-hit', screen: 'lookup-hit', w: 1280, h: 760 },
  { name: 'lookup-live', screen: 'lookup-live', w: 1280, h: 900 },
  { name: 'lookup-fresh', screen: 'lookup-fresh', w: 1280, h: 760 },
  {
    name: 'lookup-attach',
    screen: 'lookup-fresh',
    w: 1280,
    h: 760,
    click: 'Attach to an existing item…',
  },
  { name: 'lookup-retired', screen: 'lookup-retired', w: 1280, h: 760 },
  { name: 'members', screen: 'members', w: 1280, h: 700 },
  { name: 'settings', screen: 'settings', w: 1280, h: 760 },
  { name: 'overview', screen: 'overview', w: 1280, h: 760 },
  { name: 'inventories', screen: 'inventories', w: 1280, h: 760 },
  { name: 'invites', screen: 'invites', w: 1280, h: 900 },
  { name: 'account', screen: 'account', w: 1280, h: 1200 },
  { name: 'tokens', screen: 'tokens', w: 1280, h: 700 },
  { name: 'dialog', screen: 'settings', w: 1280, h: 760, click: 'Delete this inventory' },
  { name: 'scanner', screen: 'lookup', w: 1280, h: 900, click: 'Scan a QR code', settle: 1500 },
  { name: 'items-phone', screen: 'items', w: 412, h: 1000 },
  { name: 'items-level-phone', screen: 'items-level', w: 412, h: 1000 },
  { name: 'items-empty-phone', screen: 'items-empty', w: 412, h: 900 },
  { name: 'detail-phone', screen: 'detail', w: 412, h: 1000 },
  { name: 'form-level-phone', screen: 'form-level', w: 412, h: 1100 },
  { name: 'trash-phone', screen: 'trash', w: 412, h: 900 },
  { name: 'settings-phone', screen: 'settings', w: 412, h: 1400 },
  { name: 'overview-phone', screen: 'overview', w: 412, h: 1100 },
  { name: 'inventories-phone', screen: 'inventories', w: 412, h: 900 },
  { name: 'members-phone', screen: 'members', w: 412, h: 900 },
  { name: 'invites-phone', screen: 'invites', w: 412, h: 1100 },
  { name: 'account-phone', screen: 'account', w: 412, h: 1400 },
  { name: 'tokens-phone', screen: 'tokens', w: 412, h: 800 },
  { name: 'picker-phone', screen: 'detail', w: 412, h: 900, click: 'Move…' },
  { name: 'lookup-live-phone', screen: 'lookup-live', w: 412, h: 1100 },
  { name: 'lookup-hit-phone', screen: 'lookup-hit', w: 412, h: 900 },
  { name: 'lookup-fresh-phone', screen: 'lookup-fresh', w: 412, h: 900 },
  { name: 'lookup-retired-phone', screen: 'lookup-retired', w: 412, h: 900 },
]

await mkdir(OUT, { recursive: true })
/**
 * A synthetic camera, so the scan shot has a viewfinder in it rather than the "camera is not
 * available" message a headless browser would otherwise produce. Chrome's fake device plays a
 * rolling test pattern and its fake UI auto-accepts the permission prompt -- which is the whole
 * of what the picture needs, and nothing the app can tell apart from a real one.
 */
const browser = await chromium.launch({
  args: ['--use-fake-device-for-media-stream', '--use-fake-ui-for-media-stream'],
})
/** One shot. Throws if the page never reaches the state the shot is of. */
async function shoot(s, scheme) {
  const page = await browser.newPage({
    viewport: { width: s.w, height: s.h },
    deviceScaleFactor: 2,
  })
  try {
    await page.goto(`${BASE}?screen=${s.screen}&scheme=${scheme}`, { waitUntil: 'networkidle' })
    await page.waitForTimeout(400)
    if (s.click) {
      await page.getByRole('button', { name: s.click }).click()
      // The camera takes a moment to produce its first frame, and the scanner says so until it
      // does -- `settle` is how long a shot waits for the state it is meant to show.
      await page.waitForTimeout(s.settle ?? 300)
    }
    await page.screenshot({ path: `${OUT}/${s.name}-${scheme}.png` })
  } finally {
    await page.close()
  }
}

// A loaded build host stalls a click past its timeout now and then (one in 84 under a load
// average of 18), and one stall used to abort the whole run. Each shot gets a second try; a shot
// that fails twice is a real failure and still ends the run.
for (const scheme of ['light', 'dark']) {
  for (const s of SHOTS) {
    try {
      await shoot(s, scheme)
    } catch (err) {
      console.warn(`${s.name}-${scheme}: retrying after ${err.message.split('\n')[0]}`)
      await shoot(s, scheme)
    }
    console.log(`${s.name}-${scheme}.png`)
  }
}
await browser.close()
