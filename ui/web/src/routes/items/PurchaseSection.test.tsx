import { fireEvent, screen, waitFor } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import { afterEach, describe, expect, it, vi } from 'vitest'

import type { ItemDetail } from '@/api/types'
import { PurchaseSection } from '@/routes/items/PurchaseSection'
import { draftOf, withDate, withWarranty, writeOf } from '@/routes/items/purchaseForm'
import {
  PURCHASE_ADD,
  PURCHASE_ATTACH,
  PURCHASE_DATE,
  PURCHASE_EDIT,
  PURCHASE_RECEIPT,
  PURCHASE_REMOVE,
  PURCHASE_SAVE,
  PURCHASE_SHOP,
  PURCHASE_WARRANTY_UNTIL,
} from '@/routes/receipts/receiptCopy'

import { RECEIPT_ID, detail, inventory, purchase, receipt } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

afterEach(() => server.events.removeAllListeners())

const INV = inventory.id

function requests(): string[] {
  const seen: string[] = []
  server.events.on('request:start', ({ request }) => {
    seen.push(`${request.method} ${new URL(request.url).pathname}`)
  })
  return seen
}

function patches(): unknown[] {
  const bodies: unknown[] = []
  server.use(
    http.patch(`${base}/inventories/:inv/items/:id`, async ({ request }) => {
      bodies.push(await request.json())
      return HttpResponse.json(detail(1))
    }),
  )
  return bodies
}

async function show(item: ItemDetail, canWrite = true) {
  return renderWithRouter(<PurchaseSection inv={INV} item={item} canWrite={canWrite} months={24} />)
}

describe('the purchase form', () => {
  /** A date with no warranty set brings the default; a typed one is manual and stays. */
  it('applies the default warranty when a date is entered', () => {
    const d = withDate(draftOf(null), '2026-03-15', 24)
    expect(d).toMatchObject({ warrantyUntil: '2028-03-15', warrantySource: 'default' })
    const typed = withWarranty(d, '2027-01-01')
    expect(withDate(typed, '2026-04-01', 24)).toMatchObject({
      warrantyUntil: '2027-01-01',
      warrantySource: 'manual',
    })
  })

  it('writes the whole purchase, and refuses a price that is not an amount', () => {
    const d = { ...draftOf(null), price: '89,99', shop: ' Baumarkt ', date: '2026-09-30' }
    expect(writeOf(d)).toEqual({
      price_minor: 8999,
      currency: 'EUR',
      purchased_on: '2026-09-30',
      shop: 'Baumarkt',
      warranty_until: null,
      warranty_source: null,
      receipt_id: null,
    })
    expect(writeOf({ ...d, price: 'twelve' })).toBeNull()
  })
})

describe('PurchaseSection', () => {
  it('shows what was bought', async () => {
    await show(detail(1, { purchase: purchase() }))
    expect(screen.getByText('89.99 EUR')).toBeTruthy()
    expect(screen.getByText('Baumarkt Süd')).toBeTruthy()
    expect(screen.getByText(/^Warranty until .*2028 \(default\)$/)).toBeTruthy()
  })

  it('edits and sends the whole purchase', async () => {
    const bodies = patches()
    await show(detail(1, { purchase: purchase() }))
    fireEvent.click(screen.getByRole('button', { name: PURCHASE_EDIT }))
    fireEvent.change(screen.getByLabelText(PURCHASE_SHOP), { target: { value: 'Markt' } })
    fireEvent.click(screen.getByRole('button', { name: PURCHASE_SAVE }))
    await waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({
      purchase: {
        price_minor: 8999,
        currency: 'EUR',
        purchased_on: '2026-09-30',
        shop: 'Markt',
        warranty_until: '2028-09-30',
        warranty_source: 'default',
        receipt_id: null,
      },
    })
  })

  it('clears it with null', async () => {
    const bodies = patches()
    await show(detail(1, { purchase: purchase() }))
    fireEvent.click(screen.getByRole('button', { name: PURCHASE_EDIT }))
    fireEvent.click(screen.getByRole('button', { name: PURCHASE_REMOVE }))
    await waitFor(() => expect(bodies).toEqual([{ purchase: null }]))
  })

  it('offers Add purchase details, and fills the warranty from the date', async () => {
    await show(detail(1))
    fireEvent.click(screen.getByRole('button', { name: PURCHASE_ADD }))
    fireEvent.change(screen.getByLabelText(PURCHASE_DATE), { target: { value: '2026-03-15' } })
    expect(screen.getByLabelText(PURCHASE_WARRANTY_UNTIL)).toHaveValue('2028-03-15')
  })

  /** Decided question 7: the URL is on every reader's item; only an editor is shown it. */
  it('a viewer sees no Receipt and nothing to add', async () => {
    const seen = requests()
    await show(detail(1, { purchase: purchase({ receipt_id: RECEIPT_ID }) }), false)
    expect(screen.getByText('89.99 EUR')).toBeTruthy()
    expect(screen.queryByText(PURCHASE_RECEIPT)).toBeNull()
    expect(screen.queryByLabelText(PURCHASE_ATTACH)).toBeNull()
    expect(screen.queryByRole('button', { name: PURCHASE_EDIT })).toBeNull()
    expect(seen.filter((r) => r.includes('/receipts/'))).toEqual([])
  })

  it('a viewer sees nothing at all for an item without a purchase', async () => {
    const { container } = await show(detail(1), false)
    expect(container.querySelector('section')).toBeNull()
  })

  /** **Attach receipt** is free: a stored receipt and a PATCH, and no `ai/` route. */
  it('attach uploads without any ai call', async () => {
    const seen = requests()
    const bodies = patches()
    server.use(
      http.post(`${base}/inventories/:inv/receipts`, () =>
        HttpResponse.json(receipt({ document_kind: 'pdf', mime: 'application/pdf' }), {
          status: 201,
        }),
      ),
    )
    await show(detail(1, { purchase: purchase() }))
    fireEvent.change(screen.getByLabelText(PURCHASE_ATTACH), {
      target: { files: [new File(['%PDF-1.4'], 'r.pdf', { type: 'application/pdf' })] },
    })
    await waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toMatchObject({ purchase: { receipt_id: RECEIPT_ID, price_minor: 8999 } })
    expect(seen).toContain(`POST /api/v1/inventories/${INV}/receipts`)
    expect(seen.filter((r) => r.includes('/ai/'))).toEqual([])
  })

  /** Decided question 8: the document is sandboxed, so a PDF downloads. */
  it('a PDF is a download link', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/receipts/:id`, () =>
        HttpResponse.json(receipt({ document_kind: 'pdf', mime: 'application/pdf' })),
      ),
    )
    await show(detail(1, { purchase: purchase({ receipt_id: RECEIPT_ID }) }))
    const link = await screen.findByRole('link', { name: PURCHASE_RECEIPT })
    expect(link.getAttribute('href')).toBe(receipt().document_url)
    expect(link.hasAttribute('download')).toBe(true)
  })

  it('an image opens in a plain img', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/receipts/:id`, () =>
        HttpResponse.json(receipt({ document_kind: 'image', mime: 'image/jpeg' })),
      ),
    )
    await show(detail(1, { purchase: purchase({ receipt_id: RECEIPT_ID }) }))
    fireEvent.click(await screen.findByRole('button', { name: PURCHASE_RECEIPT }))
    const img = await screen.findByRole('img', { name: PURCHASE_RECEIPT })
    expect(img.getAttribute('src')).toBe(receipt().document_url)
  })

  it('a text receipt is read and shown as text', async () => {
    await show(detail(1, { purchase: purchase({ receipt_id: RECEIPT_ID }) }))
    fireEvent.click(await screen.findByRole('button', { name: PURCHASE_RECEIPT }))
    expect(await screen.findByText(/Summe 158,47/)).toBeTruthy()
  })
})

vi.mock('@/lib/imageWrite', () => ({
  toImageWrite: () => Promise.resolve({ base64: 'QUJD', mime: 'image/jpeg' }),
}))
