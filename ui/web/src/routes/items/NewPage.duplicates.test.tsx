import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it, vi } from 'vitest'

import { InventoryContext, caps } from '@/api/roles'
import type { DuplicateMatch } from '@/api/types'
import { NewPage } from '@/routes/items/NewPage'
import { DUPLICATE_DEBOUNCE_MS } from '@/routes/items/duplicateState'
import { dupMatch, imageInfo, inventory, item } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

/** Duplicate detection on New item (#378), against MSW: the API's route answers 501 until P2. */

function mount(duplicates?: boolean) {
  return renderWithRouter(
    <InventoryContext.Provider value={{ inventory, caps: caps(inventory.role) }}>
      <NewPage {...(duplicates === undefined ? {} : { duplicates })} />
    </InventoryContext.Provider>,
  )
}

/** Answers every ask with `matches` and counts the asks. */
function answers(matches: DuplicateMatch[], asked: { n: number } = { n: 0 }) {
  return http.post(`${base}/inventories/:inv/duplicates`, () => {
    asked.n += 1
    return HttpResponse.json({ results: [{ matches }] })
  })
}

/** Counts the creates, in the handler itself: the decisive half of MW2. */
function creates(made: { n: number }) {
  return http.post(`${base}/inventories/:inv/items`, async ({ request }) => {
    made.n += 1
    return HttpResponse.json(
      { ...item(999), ...((await request.json()) as object) },
      { status: 201 },
    )
  })
}

const nameBox = () => screen.getByLabelText(/^name$/i)
const HINT = { timeout: 3000 }

describe('NewPage — already here? (#378)', () => {
  it('shows the maybe row for a same-name answer', async () => {
    server.use(answers([dupMatch('name')]))
    await mount()
    await userEvent.type(nameBox(), 'Bohrmaschine')
    expect(await screen.findByText('You may already have this:', {}, HINT)).toBeInTheDocument()
    expect(screen.getByText('Bohrmaschine, in Garage › Regal A')).toBeInTheDocument()
    // Quiet: nothing on it is an alert.
    expect(within(screen.getByTestId('new.duplicates')).queryByRole('alert')).toBeNull()
  })

  it('announces the hint through a polite region that was on the page before it', async () => {
    // A live region that appears together with its text is not announced by most screen
    // readers (a11y audit, 2026-10-02). Mutation: render the region only when there are matches
    // -> the first `getByTestId` throws; drop `aria-live` -> the attribute assertion fails.
    server.use(answers([dupMatch('name', { image: imageInfo(item(42).id) })]))
    await mount()
    const live = screen.getByTestId('new.duplicatesLive')
    expect(live).toHaveAttribute('aria-live', 'polite')
    expect(live).toBeEmptyDOMElement()
    await userEvent.type(nameBox(), 'Bohrmaschine')
    await screen.findByText('You may already have this:', {}, HINT)
    expect(screen.getByTestId('new.duplicatesLive')).toBe(live)
    expect(live).toHaveTextContent('Bohrmaschine, in Garage › Regal A')
    // The thumbnail is the existing item's photo, named after it.
    // Mutation: `alt=""` on the thumbnail -> no image by that name.
    expect(within(live).getByRole('img', { name: 'Bohrmaschine' })).toBeInTheDocument()
  })

  it('leads with same for a tag answer', async () => {
    server.use(answers([dupMatch('tag')]))
    await mount()
    await userEvent.type(nameBox(), 'Bohrmaschine')
    expect(await screen.findByText('You already have this:', {}, HINT)).toBeInTheDocument()
  })

  it('leads with product for a barcode answer', async () => {
    server.use(answers([dupMatch('barcode')]))
    await mount()
    await userEvent.type(nameBox(), 'Bohrmaschine')
    expect(await screen.findByText('You already have one of these:', {}, HINT)).toBeInTheDocument()
  })

  /**
   * MW1 + MW2. The body is captured in the MSW handler, not through the hook, and the create
   * counter is the handler's own. Mutations: send `{ quantity: match.quantity + n }` -> the body
   * assertion fails (MW1); call `create.mutate(...)` after the add -> the counter is 1 (MW2).
   */
  it('add sends quantity_delta and creates nothing', async () => {
    const patches: unknown[] = []
    const made = { n: 0 }
    const match = dupMatch('name')
    server.use(
      answers([match]),
      creates(made),
      http.patch(`${base}/inventories/:inv/items/:id`, async ({ params, request }) => {
        patches.push({ id: params.id, body: await request.json() })
        return HttpResponse.json({ ...match, quantity: 3 })
      }),
    )
    const { router } = await mount()
    const quantity = screen.getByRole('spinbutton', { name: /quantity/i })
    await userEvent.clear(quantity)
    await userEvent.type(quantity, '2')
    await userEvent.type(nameBox(), 'Bohrmaschine')
    await userEvent.click(await screen.findByRole('button', { name: 'Add 2 to it' }, HINT))

    await vi.waitFor(() =>
      expect(router.state.location.pathname).toBe(`/inv/${inventory.id}/items/${match.id}`),
    )
    expect(patches).toEqual([{ id: match.id, body: { quantity_delta: 2 } }])
    expect(router.state.location.state.added).toBe(2)
    // Settle anything a stray create would have sent.
    await new Promise((r) => setTimeout(r, 200))
    expect(made.n).toBe(0)
  })

  it('a failed add keeps the form and says so under the row', async () => {
    server.use(
      answers([dupMatch('name')]),
      http.patch(`${base}/inventories/:inv/items/:id`, () =>
        HttpResponse.json(
          { error: { code: 'validation_failed', message: 'no', details: null, request_id: 'r' } },
          { status: 422 },
        ),
      ),
    )
    const { router } = await mount()
    await userEvent.type(nameBox(), 'Bohrmaschine')
    await userEvent.click(await screen.findByRole('button', { name: 'Add 1 to it' }, HINT))
    expect(
      await screen.findByText('Could not add to Bohrmaschine. Nothing was changed.'),
    ).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/')
    expect(nameBox()).toHaveValue('Bohrmaschine')
  })

  it('not the same hides the row for this form', async () => {
    server.use(answers([dupMatch('name')]))
    await mount()
    await userEvent.type(nameBox(), 'Bohrmaschine')
    await userEvent.click(await screen.findByRole('button', { name: 'Not the same' }, HINT))
    expect(screen.queryByText('You may already have this:')).toBeNull()
    // The same answer again, after more words: still dismissed.
    await userEvent.type(nameBox(), ' ')
    await new Promise((r) => setTimeout(r, DUPLICATE_DEBOUNCE_MS + 300))
    expect(screen.queryByText('You may already have this:')).toBeNull()
  })

  it('saving with a row showing creates the item', async () => {
    const made = { n: 0 }
    server.use(answers([dupMatch('name')]), creates(made))
    await mount()
    await userEvent.type(nameBox(), 'Bohrmaschine')
    await screen.findByText('You may already have this:', {}, HINT)
    await userEvent.click(screen.getByRole('button', { name: 'Create item' }))
    await vi.waitFor(() => expect(made.n).toBe(1))
  })

  it('no add for a tag match', async () => {
    server.use(answers([dupMatch('tag')]))
    await mount()
    await userEvent.type(nameBox(), 'Bohrmaschine')
    await screen.findByText('You already have this:', {}, HINT)
    expect(screen.queryByRole('button', { name: /^Add \d+ to it$/ })).toBeNull()
  })

  it('open is a new tab', async () => {
    const match = dupMatch('name')
    server.use(answers([match]))
    await mount()
    await userEvent.type(nameBox(), 'Bohrmaschine')
    const open = await screen.findByRole('link', { name: 'Open' }, HINT)
    expect(open).toHaveAttribute('href', `/inv/${inventory.id}/items/${match.id}`)
    expect(open).toHaveAttribute('target', '_blank')
    expect(open.getAttribute('rel')).toContain('noopener')
  })

  it('duplicates={false} asks nothing', async () => {
    const asked = { n: 0 }
    server.use(answers([dupMatch('name')], asked))
    await mount(false)
    await userEvent.type(nameBox(), 'Bohrmaschine')
    await new Promise((r) => setTimeout(r, DUPLICATE_DEBOUNCE_MS + 400))
    expect(asked.n).toBe(0)
    expect(screen.queryByText('You may already have this:')).toBeNull()
  })
})
