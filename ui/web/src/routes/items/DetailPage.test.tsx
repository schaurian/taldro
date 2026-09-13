import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it, vi } from 'vitest'

import { InventoryContext, caps } from '@/api/roles'
import type { ItemDetail, Role } from '@/api/types'
import { DetailPage } from '@/routes/items/DetailPage'
import { detail, envelope, inventory, item, page } from '../../../test/fixtures'
import { base, manyItems } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

const ITEM = manyItems[0]!

/**
 * The screen needs an inventory scope for `caps` and a router: it renders `Breadcrumbs`, links to
 * what is filed inside it, and navigates away after a trash. `renderWithRouter` supplies the
 * router, the QueryClient and the ToastProvider; the scope goes inside the node it mounts,
 * because context flows down.
 */
function wrapAs(role: Role, node: ReactNode) {
  return renderWithRouter(
    <InventoryContext.Provider value={{ inventory: { ...inventory, role }, caps: caps(role) }}>
      {node}
    </InventoryContext.Provider>,
  )
}

/** `GET /items/{id}` answers this instead of the default, for the run of one test. */
function getReturns(body: ItemDetail) {
  server.use(http.get(`${base}/inventories/:inv/items/:id`, () => HttpResponse.json(body)))
}

/** Records every PATCH body and echoes the patch back, the way the API does. */
function patchRecorder(bodies: unknown[]) {
  return http.patch(`${base}/inventories/:inv/items/:id`, async ({ request }) => {
    const body = await request.json()
    bodies.push(body)
    return HttpResponse.json({ ...ITEM, ...(body as object) })
  })
}

describe('DetailPage', () => {
  it('sends only the field that changed', async () => {
    const bodies: unknown[] = []
    server.use(patchRecorder(bodies))
    await wrapAs('owner', <DetailPage id={ITEM.id} />)

    const name = await screen.findByLabelText(/^name$/i)
    await userEvent.clear(name)
    await userEvent.type(name, 'Renamed')
    await userEvent.click(screen.getByRole('button', { name: /^save$/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ name: 'Renamed' })
  })

  it('sends the whole remaining tag array when one is removed', async () => {
    // PATCH replaces `tags` wholesale (API spec section 9), so removing one tag is the complete
    // remaining array on the wire, never a delta.
    getReturns(detail(0, { tags: ['t1', 't2'] }))
    const bodies: unknown[] = []
    server.use(patchRecorder(bodies))
    await wrapAs('owner', <DetailPage id={ITEM.id} />)

    await userEvent.click(await screen.findByRole('button', { name: 'Remove tag t1' }))
    await userEvent.click(screen.getByRole('button', { name: /^save$/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ tags: ['t2'] })
  })

  it('renders tag_taken with a link to the holder', async () => {
    server.use(
      http.patch(`${base}/inventories/:inv/items/:id`, () =>
        HttpResponse.json(
          envelope('tag_taken', 'that tag is taken', { tag: 'abc', item_id: 'other-id' }),
          { status: 409 },
        ),
      ),
    )
    await wrapAs('owner', <DetailPage id={ITEM.id} />)

    await userEvent.type(await screen.findByLabelText(/add a tag/i), 'abc')
    await userEvent.click(screen.getByRole('button', { name: /^add$/i }))
    await userEvent.click(screen.getByRole('button', { name: /^save$/i }))

    const link = await screen.findByRole('link', { name: /another item/i })
    expect(link.getAttribute('href')).toContain('other-id')
    // The refused tag is named, so the message is about something the user can see and remove.
    expect(screen.getByText(/already belongs to/i)).toHaveTextContent('abc')
  })

  it('renders cycle as a move-specific message, not a generic conflict', async () => {
    server.use(
      http.patch(`${base}/inventories/:inv/items/:id`, () =>
        HttpResponse.json(envelope('cycle', 'that move makes a cycle'), { status: 409 }),
      ),
    )
    await wrapAs('owner', <DetailPage id={ITEM.id} />)

    await userEvent.click(await screen.findByRole('button', { name: 'Move…' }))
    await userEvent.click(await screen.findByRole('button', { name: 'Item 1' }))

    expect(
      await screen.findByText(/inside itself or inside one of its own contents/i),
    ).toBeInTheDocument()
    // The generic banner would repeat the API's own sentence; only one of the two is actionable.
    expect(screen.queryByText('that move makes a cycle')).not.toBeInTheDocument()
  })

  it('binds a properties.<key> failure to that row', async () => {
    getReturns(detail(0, { properties: { colour: 'blue' } }))
    server.use(
      http.patch(`${base}/inventories/:inv/items/:id`, () =>
        HttpResponse.json(
          envelope('validation_failed', 'check the fields', [
            { field: 'properties.colour', message: 'value is too long' },
          ]),
          { status: 422 },
        ),
      ),
    )
    await wrapAs('owner', <DetailPage id={ITEM.id} />)

    await userEvent.type(await screen.findByLabelText('Value of colour'), 'r')
    await userEvent.click(screen.getByRole('button', { name: /^save$/i }))

    expect(await screen.findByText(/value is too long/i)).toBeInTheDocument()
    expect(screen.getByLabelText('Value of colour')).toHaveAttribute('aria-invalid', 'true')
  })

  it('renders a 404 as "that item is not here" with a way back', async () => {
    // A trashed id is a 404 on this route: `get_item` is called with `include_trashed = false`,
    // so the screen never sees a trashed body and says where to look instead.
    await wrapAs('owner', <DetailPage id="44444444-4444-7444-8444-000000000000" />)
    expect(await screen.findByText(/that item is not here/i)).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /back to the items/i })).toBeInTheDocument()
  })

  it('renders a failure that is not a 404 as a banner with a retry', async () => {
    // A 403 from a membership revoked while the tab was open, a 500, a dropped connection: the
    // screen has no body to render, but it has something to say and something to offer. Before
    // this branch existed every one of them fell through to "Loading…" and stayed there.
    let attempts = 0
    server.use(
      http.get(`${base}/inventories/:inv/items/:id`, () => {
        attempts += 1
        return attempts === 1
          ? HttpResponse.json(envelope('forbidden', 'you are not a member of this inventory'), {
              status: 403,
            })
          : HttpResponse.json(detail(0))
      }),
    )
    await wrapAs('owner', <DetailPage id={ITEM.id} />)

    expect(await screen.findByRole('alert')).toHaveTextContent(/not a member of this inventory/i)
    expect(screen.queryByText('Loading…')).not.toBeInTheDocument()

    // And the retry is a real one rather than a decoration: the second answer renders the item.
    await userEvent.click(screen.getByRole('button', { name: /retry/i }))
    expect(await screen.findByRole('heading', { level: 1, name: ITEM.name })).toBeInTheDocument()
    expect(attempts).toBe(2)
  })

  it('renders no Save, no Move and no Trash for a viewer', async () => {
    // Hidden, not disabled: a control a viewer cannot use is a 403 waiting to happen.
    await wrapAs('viewer', <DetailPage id={ITEM.id} />)
    await screen.findByRole('heading', { level: 1, name: ITEM.name })
    expect(screen.queryByRole('button', { name: /^save$/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /move/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /trash/i })).not.toBeInTheDocument()
  })

  it('shows a viewer the tags and properties it will not let them edit', async () => {
    getReturns(detail(0, { tags: ['t1'], properties: { colour: 'blue' } }))
    await wrapAs('viewer', <DetailPage id={ITEM.id} />)
    expect(await screen.findByText('t1')).toBeInTheDocument()
    expect(screen.getByText('colour')).toBeInTheDocument()
    expect(screen.queryByLabelText(/add a tag/i)).not.toBeInTheDocument()
  })

  it('keeps Save disabled, and sends nothing, while the form matches the server', async () => {
    const bodies: unknown[] = []
    server.use(patchRecorder(bodies))
    await wrapAs('owner', <DetailPage id={ITEM.id} />)

    const name = await screen.findByLabelText(/^name$/i)
    expect(screen.getByRole('button', { name: /^save$/i })).toBeDisabled()

    await userEvent.type(name, '!')
    expect(screen.getByRole('button', { name: /^save$/i })).toBeEnabled()

    // Back to what the server holds: `dirty` is `buildUpdateItem` being empty, not a flag some
    // handler set, so undoing an edit disarms Save exactly as making one armed it.
    await userEvent.type(name, '{backspace}')
    expect(screen.getByRole('button', { name: /^save$/i })).toBeDisabled()
    expect(bodies).toEqual([])

    // The keyboard cannot reach what the button cannot: HTML cancels implicit submission when
    // the form's default button is disabled, so Enter in a text field sends nothing either.
    // That is the whole guard -- the submit handler has no empty-body branch behind it.
    await userEvent.type(name, '{enter}')
    expect(bodies).toEqual([])
  })

  it('sends parent_id null, and only that, from Move to the top level', async () => {
    // The one control in the whole UI that sends a null for parent_id.
    getReturns(detail(0, { parent_id: 'p1', path: [{ id: 'p1', name: 'Shelf' }] }))
    const bodies: unknown[] = []
    server.use(patchRecorder(bodies))
    await wrapAs('owner', <DetailPage id={ITEM.id} />)

    await userEvent.click(await screen.findByRole('button', { name: /move to the top level/i }))
    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ parent_id: null })
  })

  it('offers no move-to-the-top-level for an item already at the top level', async () => {
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    await screen.findByRole('heading', { level: 1, name: ITEM.name })
    expect(screen.queryByRole('button', { name: /move to the top level/i })).not.toBeInTheDocument()
    expect(screen.getByText(/at the top level/i)).toBeInTheDocument()
  })

  it('trashes only after the exact name is typed, then leaves the screen', async () => {
    let deleted = 0
    server.use(
      http.delete(`${base}/inventories/:inv/items/:id`, () => {
        deleted += 1
        return new HttpResponse(null, { status: 204 })
      }),
    )
    const { router } = await wrapAs('owner', <DetailPage id={ITEM.id} />)

    await userEvent.click(await screen.findByRole('button', { name: 'Move to trash…' }))
    const confirm = screen.getByRole('button', { name: 'Move to trash' })
    expect(confirm).toBeDisabled()

    const word = screen.getByLabelText(`Type ${ITEM.name} to confirm`)
    await userEvent.type(word, ITEM.name)
    await userEvent.click(confirm)

    await vi.waitFor(() => expect(deleted).toBe(1))
    // `waitFor` alone passes the moment the counter first reaches 1, so a duplicate DELETE a tick
    // later would not fail it. This does.
    expect(deleted).toBe(1)
    await vi.waitFor(() =>
      expect(router.state.location.pathname).toBe(`/inv/${inventory.id}/items`),
    )
  })

  it('does not list the inventory for a picker nobody opened', async () => {
    // The picker searches the whole flat listing. Mounting its body with the screen would spend
    // that request on every item anybody opens, a viewer who can move nothing included -- so the
    // body is mounted with the dialog, the way ConfirmDialog's is.
    const flat: string[] = []
    server.use(
      http.get(`${base}/inventories/:inv/items`, ({ request }) => {
        const url = new URL(request.url)
        const parent = url.searchParams.get('parent')
        if (parent === null) flat.push(url.toString())
        return HttpResponse.json(page(parent === null ? manyItems : [], null, 100))
      }),
    )
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    await screen.findByRole('heading', { level: 1, name: ITEM.name })
    expect(flat).toEqual([])

    await userEvent.click(screen.getByRole('button', { name: 'Move…' }))
    expect(await screen.findByRole('button', { name: 'Item 1' })).toBeInTheDocument()
    expect(flat).toHaveLength(1)
  })

  // Found by the browser gate (brief step 11): the real dialog read "1 item filed inside go with
  // it", and an item with nothing inside would have been told "0 items filed inside go with it".
  // One case per grammatical number, because one format string cannot say all three.
  const TRASH_SENTENCES: [number, string][] = [
    [0, 'You can restore it from the trash.'],
    [1, '1 item filed inside goes with it. You can restore both from the trash.'],
    [3, '3 items filed inside go with it. You can restore them from the trash.'],
  ]
  for (const [childCount, sentence] of TRASH_SENTENCES) {
    it(`names what goes to the trash with an item that has ${childCount} inside`, async () => {
      getReturns(detail(0, { child_count: childCount }))
      await wrapAs('owner', <DetailPage id={ITEM.id} />)

      await userEvent.click(await screen.findByRole('button', { name: 'Move to trash…' }))
      expect(screen.getByText(sentence)).toBeInTheDocument()
    })
  }

  it('lists what is filed inside, and links to each of them', async () => {
    getReturns(detail(0, { child_count: 2 }))
    server.use(
      http.get(`${base}/inventories/:inv/items`, ({ request }) => {
        const url = new URL(request.url)
        const kids = url.searchParams.get('parent') === ITEM.id ? [item(7), item(8)] : []
        return HttpResponse.json(page(kids, null, 100))
      }),
    )
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    expect(await screen.findByRole('link', { name: 'Item 7' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: /contents \(2\)/i })).toBeInTheDocument()
  })
})
