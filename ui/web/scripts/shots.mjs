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
  { name: 'detail', screen: 'detail', w: 1280, h: 1100 },
  { name: 'form', screen: 'form', w: 1280, h: 1100 },
  { name: 'lookup', screen: 'lookup', w: 1280, h: 700 },
  { name: 'members', screen: 'members', w: 1280, h: 700 },
  { name: 'settings', screen: 'settings', w: 1280, h: 760 },
  { name: 'dialog', screen: 'settings', w: 1280, h: 760, click: 'Delete this inventory' },
  { name: 'scanner', screen: 'lookup', w: 1280, h: 900, click: 'Scan a code' },
  { name: 'items-phone', screen: 'items', w: 412, h: 1000 },
  { name: 'detail-phone', screen: 'detail', w: 412, h: 1000 },
]

await mkdir(OUT, { recursive: true })
const browser = await chromium.launch()
for (const scheme of ['light', 'dark']) {
  for (const s of SHOTS) {
    const page = await browser.newPage({
      viewport: { width: s.w, height: s.h },
      deviceScaleFactor: 2,
    })
    await page.goto(`${BASE}?screen=${s.screen}&scheme=${scheme}`, { waitUntil: 'networkidle' })
    await page.waitForTimeout(400)
    if (s.click) {
      await page.getByRole('button', { name: s.click }).click()
      await page.waitForTimeout(300)
    }
    await page.screenshot({ path: `${OUT}/${s.name}-${scheme}.png` })
    console.log(`${s.name}-${scheme}.png`)
    await page.close()
  }
}
await browser.close()
