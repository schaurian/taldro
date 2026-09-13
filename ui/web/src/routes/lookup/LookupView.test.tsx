import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { useState } from 'react'
import { describe, expect, it, vi } from 'vitest'

import { LookupView } from '@/routes/lookup/LookupView'

import { envelope, inventory, item, LOOKUP_TAG, lookupResponse } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

/**
 * The route's half of the screen, which is a URL search parameter and a navigation. Small
 * enough to stand in for here, and holding it in state is what lets a test submit the field and
 * watch the request that follows.
 */
function Lookup({
  inv,
  tag = '',
  canRestore = true,
}: {
  inv: string | null
  tag?: string
  canRestore?: boolean
}) {
  const [current, setCurrent] = useState(tag)
  return <LookupView inv={inv} tag={current} onTagChange={setCurrent} canRestore={canRestore} />
}

/** The `?tag=` a link carries, read out of its href rather than out of an exact string. */
function tagOf(link: HTMLElement): string | null {
  return new URL(link.getAttribute('href') ?? '', 'http://localhost').searchParams.get('tag')
}

describe('LookupView', () => {
  it('does not request anything until a tag is submitted', async () => {
    let requests = 0
    server.use(
      http.get(`${base}/inventories/:inv/lookup/:tag`, () => {
        requests += 1
        return HttpResponse.json(item(1))
      }),
      http.get(`${base}/lookup/:tag`, () => {
        requests += 1
        return HttpResponse.json(lookupResponse([]))
      }),
    )
    await renderWithRouter(<Lookup inv={inventory.id} />)

    // The field first and focused first, always: the camera is an accelerator and this is the
    // interface. An empty tag is not a lookup, and `GET .../lookup/` is a route that does not
    // exist -- so the query is disabled rather than fired and 404ed.
    expect(screen.getByLabelText('Tag')).toHaveFocus()
    expect(screen.getByRole('button', { name: 'Look up' })).toBeDisabled()
    expect(requests).toBe(0)
  })

  it('renders a scoped hit with a link to the item', async () => {
    await renderWithRouter(<Lookup inv={inventory.id} tag={LOOKUP_TAG} />)

    expect(await screen.findByRole('link', { name: 'Item 1' })).toHaveAttribute(
      'href',
      `/inv/${inventory.id}/items/${item(1).id}`,
    )
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('renders a scoped 404 as "no item carries that tag", not as an error banner', async () => {
    await renderWithRouter(<Lookup inv={inventory.id} tag="nothing-holds-this" />)

    expect(
      await screen.findByRole('heading', { name: 'No item in this inventory carries that tag' }),
    ).toBeInTheDocument()
    // A 404 here is the API answering the question, not failing to. A banner would read as
    // "something went wrong" over a request that went exactly right.
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    // And the way on: the same tag, carried through to the cross-inventory search.
    expect(tagOf(screen.getByRole('link', { name: 'search everywhere' }))).toBe(
      'nothing-holds-this',
    )
  })

  it('still bannerises a scoped failure that is not a 404', async () => {
    // 422: the tag carries a character no tag can hold. Only the 404 is "nothing here has it";
    // everything else is a failure and says so, or a malformed tag looks like a missing item.
    server.use(
      http.get(`${base}/inventories/:inv/lookup/:tag`, () =>
        HttpResponse.json(envelope('validation_failed', 'that is not a tag'), { status: 422 }),
      ),
    )
    await renderWithRouter(<Lookup inv={inventory.id} tag={LOOKUP_TAG} />)

    expect(await screen.findByRole('alert')).toHaveTextContent('that is not a tag')
    expect(
      screen.queryByRole('heading', { name: 'No item in this inventory carries that tag' }),
    ).not.toBeInTheDocument()
  })

  it('offers Restore on a scoped hit whose deleted_at is set', async () => {
    let deleted = true
    let restored = 0
    server.use(
      http.get(`${base}/inventories/:inv/lookup/:tag`, () =>
        HttpResponse.json(
          item(1, {
            tags: [LOOKUP_TAG],
            deleted_at: deleted ? '2026-02-01T10:00:00Z' : null,
          }),
        ),
      ),
      http.post(`${base}/inventories/:inv/items/:id/restore`, ({ params }) => {
        restored += 1
        deleted = false
        return HttpResponse.json(item(1, { id: params.id as string, deleted_at: null }))
      }),
    )
    await renderWithRouter(<Lookup inv={inventory.id} tag={LOOKUP_TAG} />)

    // A lookup finds a trashed item too, with `deleted_at` set, precisely so the restore can be
    // offered from here rather than sending the reader to the trash screen to find it again.
    expect(await screen.findByText('This item is in the trash.')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Restore it' }))

    await vi.waitFor(() => expect(restored).toBe(1))
    // A second POST arriving a tick later would restore a subtree twice; `waitFor` passes the
    // moment the counter first reaches 1, so the bare assertion afterwards is what catches it.
    expect(restored).toBe(1)
    expect(await screen.findByText('Item 1 is back.')).toBeInTheDocument()
    // And the hit itself stops saying it is in the trash: a restore invalidates the lookup key
    // along with the rest of the inventory's contents.
    await vi.waitFor(() =>
      expect(screen.queryByText('This item is in the trash.')).not.toBeInTheDocument(),
    )
  })

  it('shows a viewer where a trashed hit went, and no way to restore it', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/lookup/:tag`, () =>
        HttpResponse.json(item(1, { tags: [LOOKUP_TAG], deleted_at: '2026-02-01T10:00:00Z' })),
      ),
    )
    await renderWithRouter(<Lookup inv={inventory.id} tag={LOOKUP_TAG} canRestore={false} />)

    // Still told where it went -- a viewer may read the trash, and "it is gone" with no
    // explanation is the state that screen exists to prevent.
    expect(await screen.findByText('This item is in the trash.')).toBeInTheDocument()
    // But the control is hidden rather than disabled, which is what makes the 403 unreachable
    // by design rather than merely unlikely.
    expect(screen.queryByRole('button', { name: 'Restore it' })).not.toBeInTheDocument()
  })

  it('renders an empty cross-inventory matches array as "No match"', async () => {
    server.use(http.get(`${base}/lookup/:tag`, () => HttpResponse.json(lookupResponse([]))))
    await renderWithRouter(<Lookup inv={null} tag="nothing-holds-this" />)

    expect(await screen.findByRole('heading', { name: 'No match' })).toBeInTheDocument()
    // Crucially: this was a 200. The two endpoints answer a miss differently and the screen has
    // to as well -- one shared rendering would put a red banner on a successful request.
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('names the inventory each cross-inventory match belongs to', async () => {
    await renderWithRouter(<Lookup inv={null} tag={LOOKUP_TAG} />)

    const matches = await screen.findByRole('list', { name: 'Matches' })
    expect(within(matches).getByRole('link', { name: 'Item 1' })).toHaveAttribute(
      'href',
      `/inv/${inventory.id}/items/${item(1).id}`,
    )
    // Without the inventory's name the row is "Item 1", which is an answer to a question nobody
    // asked: the whole point of searching everywhere is finding out WHERE.
    expect(within(matches).getByText(`in ${inventory.name}`)).toBeInTheDocument()
  })

  it('percent-encodes a hostile tag on the way into the path', async () => {
    const urls: string[] = []
    server.use(
      http.get(`${base}/inventories/:inv/lookup/:tag`, ({ request }) => {
        urls.push(request.url)
        return HttpResponse.json(item(1))
      }),
    )
    await renderWithRouter(<Lookup inv={inventory.id} />)

    await userEvent.type(screen.getByLabelText('Tag'), 'a/b#c%d')
    await userEvent.click(screen.getByRole('button', { name: 'Look up' }))

    await vi.waitFor(() => expect(urls).toHaveLength(1))
    // msw sees what `fetch` actually sent, so this is the browser-side half of the round trip:
    // a `/` that reached the wire raw would make the path `/lookup/a/b...`, which matches no
    // route. The other two hops -- Traefik and the UI proxy -- are the live gate's to observe.
    expect(new URL(urls[0]!).pathname).toBe(
      `/api/v1/inventories/${inventory.id}/lookup/a%2Fb%23c%25d`,
    )
  })

  it('keeps the manual field usable when the camera is unavailable', async () => {
    await renderWithRouter(<Lookup inv={inventory.id} />)
    expect(screen.getByLabelText('Tag')).toHaveFocus()

    await userEvent.click(screen.getByRole('button', { name: 'Scan a code' }))

    // jsdom has no `navigator.mediaDevices` at all, which is exactly what an insecure context
    // and a desktop with no webcam look like from inside the component.
    expect(await screen.findByRole('alert')).toHaveTextContent(/camera is not available/i)
    // The field never went anywhere. It is the interface; the camera is the shortcut.
    await userEvent.type(screen.getByLabelText('Tag'), LOOKUP_TAG)
    expect(screen.getByLabelText('Tag')).toHaveValue(LOOKUP_TAG)
  })
})
