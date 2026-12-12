import { QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider, createBrowserHistory, createRouter } from '@tanstack/react-router'
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import { afterEach, describe, expect, it, vi } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { routeTree } from '@/router'
import {
  PURCHASE_SAVE,
  RECEIPT_BY_HAND,
  RECEIPT_ENTRY,
  RECEIPT_ENTRY_ITEM,
  RECEIPT_FAILED,
  RECEIPT_KEEP,
  RECEIPT_KEEP_EDITING,
  RECEIPT_LIMIT,
  RECEIPT_LONG,
  RECEIPT_NEW_ITEM,
  RECEIPT_NO_TEXT,
  RECEIPT_PASTE,
  RECEIPT_PICK,
  RECEIPT_PRIVACY,
  RECEIPT_READ,
  RECEIPT_TRY_AGAIN,
  receiptAdd,
} from '@/routes/receipts/receiptCopy'

import {
  RECEIPT_ID,
  envelope,
  inventory,
  item,
  receiptAnswer,
  serverWithAi,
  serverWithReceipts,
} from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { mountAt } from '../../../test/mountAt'
import { server } from '../../../test/server'

// jsdom has no canvas: the photo is "resized" to a fixed JPEG.
vi.mock('@/lib/imageWrite', () => ({
  toImageWrite: () => Promise.resolve({ base64: 'QUJD', mime: 'image/jpeg' }),
}))

afterEach(() => server.events.removeAllListeners())

const INV = inventory.id
const AT = `/inv/${INV}/receipts/new`

type Call = { method: string; path: string; body: unknown }

/** Every write the page makes, in order, answered by the default handlers unless overridden. */
function recordWrites(): Call[] {
  const calls: Call[] = []
  server.events.on('request:start', ({ request }) => {
    if (request.method === 'GET') return
    const url = new URL(request.url)
    // A slot now, the body when it has been read: the order is the order the page sent them.
    const call: Call = {
      method: request.method,
      path: url.pathname.replace(`/api/v1/inventories/${INV}`, ''),
      body: null,
    }
    calls.push(call)
    void request
      .clone()
      .text()
      .then((text) => {
        call.body = text === '' ? null : (JSON.parse(text) as unknown)
      })
  })
  return calls
}

function receiptsOn(inputs = {}) {
  server.use(http.get(`${base}/server`, () => HttpResponse.json(serverWithReceipts(inputs))))
}

async function readPasted(href = AT) {
  const app = await mountAt(href)
  const box = await screen.findByLabelText(RECEIPT_PASTE)
  fireEvent.change(box, { target: { value: 'Baumarkt Süd\nAkkuschrauber 89,99\nSumme 158,47' } })
  fireEvent.click(screen.getByRole('button', { name: RECEIPT_READ }))
  await screen.findByRole('checkbox', { name: receiptAdd('Akkuschrauber') })
  return app
}

describe('the receipt page', () => {
  /** Photo is Off on this server: the picker offers PDFs and nothing else. */
  it('offers only the inputs the server reads', async () => {
    receiptsOn()
    await mountAt(AT)
    const input = await screen.findByLabelText(RECEIPT_PICK)
    expect(input.getAttribute('accept')).toBe('application/pdf')
  })

  /**
   * Review r2, P3: "Fit the shop, the date…" sat under the paste box and the privacy line came
   * last. The apps' order (`ReceiptScreen.kt::ChooseStage`): privacy, the picker with its advice
   * right under it, then the paste box.
   * Mutation: move the advice back below the paste box -> it follows the paste field in the
   * document; move the privacy line back below -> it follows the picker.
   */
  it('puts the photo advice under the picker, in the apps\' order', async () => {
    receiptsOn()
    await mountAt(AT)
    const pick = await screen.findByText(RECEIPT_PICK)
    const advice = screen.getByText(RECEIPT_LONG)
    const privacy = screen.getByText(RECEIPT_PRIVACY)
    const paste = screen.getByLabelText(RECEIPT_PASTE)
    const before = (a: Node, b: Node) =>
      (a.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING) !== 0
    expect(before(privacy, pick)).toBe(true)
    expect(before(pick, advice)).toBe(true)
    expect(before(advice, paste)).toBe(true)
  })

  it('offers no picker when neither photos nor PDFs are read', async () => {
    receiptsOn({ pdf: false })
    await mountAt(AT)
    await screen.findByLabelText(RECEIPT_PASTE)
    expect(screen.queryByLabelText(RECEIPT_PICK)).toBeNull()
  })

  it('the happy path: two new items, each with its purchase, then the list', async () => {
    receiptsOn()
    const calls = recordWrites()
    const { router } = await readPasted()
    // The drill is matched to the one already here; make it a new item, and keep nothing.
    fireEvent.click(screen.getAllByRole('radio', { name: RECEIPT_NEW_ITEM })[0]!)
    fireEvent.click(screen.getByRole('switch', { name: new RegExp(`^${RECEIPT_KEEP}`) }))
    fireEvent.click(screen.getByTestId('receipt.save'))
    await waitFor(() => expect(router.state.location.pathname).toBe(`/inv/${INV}/items`))
    const writes = calls.filter((c) => !c.path.endsWith('/ai/receipt'))
    expect(writes.map((c) => `${c.method} ${c.path}`)).toEqual(['POST /items', 'POST /items'])
    expect(writes[0]?.body).toMatchObject({
      name: 'Akkuschrauber',
      quantity: 1,
      purchase: {
        price_minor: 8999,
        currency: 'EUR',
        purchased_on: '2026-09-30',
        shop: 'Baumarkt Süd',
        warranty_until: '2029-09-30',
        warranty_source: 'document',
        receipt_id: null,
      },
    })
    expect(writes[1]?.body).toMatchObject({
      name: 'Bohrmaschine',
      quantity: 2,
      purchase: { price_minor: 6500, warranty_source: 'default', warranty_until: '2028-09-30' },
    })
  })

  it('keep on uploads first and every purchase carries its id', async () => {
    receiptsOn()
    const calls = recordWrites()
    await readPasted()
    fireEvent.click(screen.getByTestId('receipt.save'))
    await waitFor(() => expect(calls.filter((c) => c.path !== '/ai/receipt')).toHaveLength(3))
    const writes = calls.filter((c) => c.path !== '/ai/receipt')
    expect(writes[0]).toMatchObject({
      method: 'POST',
      path: '/receipts',
      body: { source: { kind: 'text' }, shop: 'Baumarkt Süd', total_minor: 15847 },
    })
    expect(writes[1]).toMatchObject({ method: 'POST', path: '/items' })
    // The drill already here: its purchase is written onto it.
    expect(writes[2]).toMatchObject({ method: 'PATCH', path: `/items/${item(42).id}` })
    for (const w of writes.slice(1)) {
      expect((w.body as { purchase: { receipt_id: string } }).purchase.receipt_id).toBe(RECEIPT_ID)
    }
  })

  /**
   * MW3: the item limit refuses the first create; the rest are not tried, and the page says so.
   * Mutation (MW3): `continue` instead of `break` on the stop -> a second POST /items goes out.
   */
  it('the item limit stops the save', async () => {
    receiptsOn()
    const calls = recordWrites()
    server.use(
      http.post(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json(
          envelope('forbidden', 'limit', {
            reason: 'plan_items_exceeded',
            limit: 2000,
            used: 2000,
          }),
          { status: 403 },
        ),
      ),
    )
    await readPasted()
    fireEvent.click(screen.getAllByRole('radio', { name: RECEIPT_NEW_ITEM })[0]!)
    fireEvent.click(screen.getByRole('checkbox', { name: receiptAdd('Schrauben 4x40') }))
    fireEvent.click(screen.getByRole('switch', { name: new RegExp(`^${RECEIPT_KEEP}`) }))
    fireEvent.click(screen.getByTestId('receipt.save'))
    await screen.findByText(RECEIPT_LIMIT)
    expect(calls.filter((c) => c.path === '/items')).toHaveLength(1)
  })

  it('a 422 receipt_no_text says photograph it', async () => {
    receiptsOn()
    server.use(
      http.post(`${base}/inventories/:inv/ai/receipt`, () =>
        HttpResponse.json(envelope('receipt_no_text', 'no text'), { status: 422 }),
      ),
    )
    await mountAt(AT)
    fireEvent.change(await screen.findByLabelText(RECEIPT_PASTE), { target: { value: 'x' } })
    fireEvent.click(screen.getByRole('button', { name: RECEIPT_READ }))
    expect(await screen.findByText(RECEIPT_NO_TEXT)).toBeTruthy()
  })

  it('a 502 offers try again and add by hand', async () => {
    receiptsOn()
    let reads = 0
    server.use(
      http.post(`${base}/inventories/:inv/ai/receipt`, () => {
        reads += 1
        return HttpResponse.json(envelope('bad_gateway', 'provider', { reason: 'ai_provider' }), {
          status: 502,
        })
      }),
    )
    const { router } = await mountAt(AT)
    fireEvent.change(await screen.findByLabelText(RECEIPT_PASTE), { target: { value: 'x' } })
    fireEvent.click(screen.getByRole('button', { name: RECEIPT_READ }))
    expect(await screen.findByText(RECEIPT_FAILED)).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: RECEIPT_TRY_AGAIN }))
    await waitFor(() => expect(reads).toBe(2))
    await screen.findByText(RECEIPT_FAILED)
    fireEvent.click(screen.getByRole('button', { name: RECEIPT_BY_HAND }))
    await waitFor(() => expect(router.state.location.pathname).toBe(`/inv/${INV}/items/new`))
  })

  /**
   * The memory history `mountAt` uses has no blockers at all, so this one runs on the browser
   * history jsdom provides -- the one the app runs on.
   * Mutation: `shouldBlockFn: () => false` -> the navigation goes through and no dialog opens.
   */
  it('leaving with unsaved rows asks', async () => {
    receiptsOn()
    window.history.replaceState(null, '', AT)
    const queryClient = makeQueryClient()
    const router = createRouter({
      routeTree,
      defaultPreload: false,
      history: createBrowserHistory(),
      context: { queryClient },
    })
    await router.load()
    render(
      <QueryClientProvider client={queryClient}>
        <RouterProvider router={router} context={{ queryClient }} />
      </QueryClientProvider>,
    )
    fireEvent.change(await screen.findByLabelText(RECEIPT_PASTE), { target: { value: 'x y z' } })
    fireEvent.click(screen.getByRole('button', { name: RECEIPT_READ }))
    await screen.findByRole('checkbox', { name: receiptAdd('Akkuschrauber') })
    void router.navigate({ to: '/inv/$inv/items', params: { inv: INV } })
    const dialog = await screen.findByRole('dialog')
    fireEvent.click(within(dialog).getByRole('button', { name: RECEIPT_KEEP_EDITING }))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(router.state.location.pathname).toBe(AT)
    router.history.destroy()
    window.history.replaceState(null, '', '/')
  })

  /** Header mode: a photo from an item fills that item's purchase from the header alone. */
  it('header mode fills the item purchase', async () => {
    receiptsOn({ photo: 'header' })
    const calls = recordWrites()
    server.use(
      http.post(`${base}/inventories/:inv/ai/receipt`, () =>
        HttpResponse.json(receiptAnswer({ lines: [] })),
      ),
    )
    const target = item(1).id
    const { router } = await mountAt(`${AT}?item=${target}`)
    const input = await screen.findByLabelText(RECEIPT_PICK)
    expect(input.getAttribute('accept')).toBe('image/png,image/jpeg,application/pdf')
    fireEvent.change(input, {
      target: { files: [new File(['x'], 'r.jpg', { type: 'image/jpeg' })] },
    })
    const readButton = screen.getByRole('button', { name: RECEIPT_READ })
    await waitFor(() => expect((readButton as HTMLButtonElement).disabled).toBe(false))
    fireEvent.click(readButton)
    fireEvent.click(await screen.findByRole('button', { name: PURCHASE_SAVE }))
    await waitFor(() => expect(router.state.location.pathname).toBe(`/inv/${INV}/items/${target}`))
    const writes = calls.filter((c) => c.path !== '/ai/receipt')
    expect(writes[0]).toMatchObject({ method: 'POST', path: '/receipts' })
    expect(writes[1]).toMatchObject({
      method: 'PATCH',
      path: `/items/${target}`,
      body: {
        purchase: {
          price_minor: 15847,
          currency: 'EUR',
          purchased_on: '2026-09-30',
          warranty_until: '2028-09-30',
          warranty_source: 'default',
          receipt_id: RECEIPT_ID,
        },
      },
    })
    const read = calls.find((c) => c.path === '/ai/receipt')
    expect(read?.body).toMatchObject({
      item_id: target,
      source: { kind: 'image', mime: 'image/jpeg' },
    })
  })
})

describe('the ways in', () => {
  it('entries are hidden while ai.receipts is false', async () => {
    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverWithAi())))
    await mountAt(`/inv/${INV}/items/new`)
    await screen.findByRole('heading', { name: 'New item' })
    expect(screen.queryByRole('link', { name: RECEIPT_ENTRY })).toBeNull()
  })

  it('New item and the item screen offer them where receipts are read', async () => {
    receiptsOn()
    await mountAt(`/inv/${INV}/items/new`)
    expect(await screen.findByRole('link', { name: RECEIPT_ENTRY })).toBeTruthy()
    // Review #5: the receipt is read by the AI provider, and the entry says which one.
    // Mutation: drop the receipt entry's `<AiDisclosure>` -> the test id is missing.
    expect(screen.getByTestId('new.receiptDisclosure').textContent).toContain('Anthropic')
  })

  it('the item screen links its own receipt', async () => {
    receiptsOn()
    await mountAt(`/inv/${INV}/items/${item(1).id}`)
    const link = await screen.findByRole('link', { name: RECEIPT_ENTRY_ITEM })
    expect(link.getAttribute('href')).toContain(`item=${item(1).id}`)
  })
})
