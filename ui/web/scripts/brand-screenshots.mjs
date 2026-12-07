// Run against `npm run build && npm run preview -- --port 5174`.
// Set PLAYWRIGHT_MODULE to a local playwright module if it is not installed.
// All API traffic is fulfilled with fixtures; this never creates accounts or tags on a server.
import { mkdir } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'

const { chromium } = await import(process.env.PLAYWRIGHT_MODULE || 'playwright')
const output = fileURLToPath(new URL('../../../docs/brand/screenshots/', import.meta.url))
await mkdir(output, { recursive: true })
const browser = await chromium.launch({ headless: true })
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
const item = {
  id: '33333333-3333-7333-8333-000000000001',
  inventory_id: inv.id,
  name: 'Coffee grinder',
  description: '',
  quantity: 1,
  tags: [],
  properties: {},
  child_count: 0,
  parent_id: null,
  image: null,
  number: '000-041',
  path: [],
  created_at: inv.created_at,
  updated_at: inv.updated_at,
}
try {
  for (const colorScheme of ['light', 'dark']) {
    const page = await browser.newPage({ viewport: { width: 1280, height: 900 }, colorScheme })
    await page.route('**/api/v1/**', (route) => {
      const path = new URL(route.request().url()).pathname
      let body
      if (path.endsWith('/me'))
        body = {
          id: '11111111-1111-7111-8111-111111111111',
          email: 'demo@example.test',
          display_name: 'Demo Owner',
          created_at: inv.created_at,
        }
      else if (path.endsWith('/tags/generate'))
        body = {
          tag: 'tt-abcdefghijklmn23',
          url: 'https://production.taldro.com/t/tt-abcdefghijklmn23',
        }
      else if (path.endsWith(`/items/${item.id}`)) body = item
      else if (path.endsWith(`/inventories/${inv.id}`)) body = inv
      else if (path.endsWith('/inventories')) body = [inv]
      else throw new Error(`Unexpected API request: ${path}`)
      return route.fulfill({ json: body })
    })
    await page.goto(`http://127.0.0.1:5174/inv/${inv.id}/labels?items=${item.id}`)
    await page.getByText('Coffee grinder', { exact: true }).waitFor()
    await page.getByRole('button', { name: 'Create the tag' }).click()
    await page.locator('.qr').waitFor()
    await page.getByRole('checkbox', { name: 'Show logo' }).check()
    await page
      .locator('.taldro-mark-print img')
      .first()
      .evaluate((img) => img.decode())
    await page.screenshot({
      path: `${output}/web-labels-${colorScheme}.png`,
      animations: 'disabled',
    })
    await page.setViewportSize({ width: 412, height: 915 })
    await page.locator('header').screenshot({
      path: `${output}/web-header-mobile-${colorScheme}.png`,
      animations: 'disabled',
    })
    await page.close()
  }
} finally {
  await browser.close()
}
