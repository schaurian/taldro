import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { useState } from 'react'
import { afterEach, describe, expect, it, vi } from 'vitest'

import { LookupView } from '@/routes/lookup/LookupView'

import { envelope, inventory, item, LOOKUP_TAG, lookupResponse } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'
import type { VideoFrames } from '../../../test/videoFrames'
import { videoFrames } from '../../../test/videoFrames'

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

  it('reports a restore that fails, rather than looking like nothing happened', async () => {
    // This screen used to swallow it whole: `restore.error` was rendered by nothing and the
    // mutation passed no `onError`, so a 500 produced no alert, no toast and no change on
    // screen -- and the only move left was to press the button again and get another 500.
    server.use(
      http.get(`${base}/inventories/:inv/lookup/:tag`, () =>
        HttpResponse.json(item(1, { tags: [LOOKUP_TAG], deleted_at: '2026-02-01T10:00:00Z' })),
      ),
      http.post(`${base}/inventories/:inv/items/:id/restore`, () =>
        HttpResponse.json(envelope('internal', 'the database is on fire'), { status: 500 }),
      ),
    )
    await renderWithRouter(<Lookup inv={inventory.id} tag={LOOKUP_TAG} />)

    await userEvent.click(await screen.findByRole('button', { name: 'Restore it' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('the database is on fire')
    // And the hit is still there to try again from, rather than replaced by the failure.
    expect(screen.getByRole('button', { name: 'Restore it' })).toBeInTheDocument()
  })

  it('treats a 409 not_trashed on a restore as a stale hit, not as an error banner', async () => {
    // Somebody else restored or purged it. The hit is about to stop saying "in the trash", so
    // the failure is not one the reader can act on -- it is an explanation, and it goes to the
    // toast where the press happened. Same split as the trash screen.
    let deleted = true
    server.use(
      http.get(`${base}/inventories/:inv/lookup/:tag`, () =>
        HttpResponse.json(
          item(1, { tags: [LOOKUP_TAG], deleted_at: deleted ? '2026-02-01T10:00:00Z' : null }),
        ),
      ),
      http.post(`${base}/inventories/:inv/items/:id/restore`, () => {
        deleted = false
        return HttpResponse.json(envelope('not_trashed', 'that item is not in the trash'), {
          status: 409,
        })
      }),
    )
    await renderWithRouter(<Lookup inv={inventory.id} tag={LOOKUP_TAG} />)

    await userEvent.click(await screen.findByRole('button', { name: 'Restore it' }))

    expect(
      await screen.findByText(/already been restored or removed somewhere else/i),
    ).toBeVisible()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    // The lookup is invalidated with the trash, so the hit stops insisting the item is trashed
    // and the button that would 409 for ever goes with it.
    await vi.waitFor(() =>
      expect(screen.queryByRole('button', { name: 'Restore it' })).not.toBeInTheDocument(),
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

  /**
   * A camera that reads exactly one code and a `<video>` that says a frame arrived. Both are
   * needed: jsdom's video reports `HAVE_NOTHING` for ever, and `lib/qr.ts` declines to decode
   * such a frame -- so without `videoFrames()` a "successful scan" test never decodes anything
   * and passes for the wrong reason.
   */
  let frames: VideoFrames | null = null
  afterEach(() => {
    frames?.restore()
    frames = null
    Reflect.deleteProperty(navigator, 'mediaDevices')
    vi.unstubAllGlobals()
  })

  function cameraReading(code: string) {
    Object.defineProperty(navigator, 'mediaDevices', {
      value: { getUserMedia: () => Promise.resolve({ getTracks: () => [{ stop: () => {} }] }) },
      configurable: true,
      writable: true,
    })
    vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue(undefined)
    frames = videoFrames()
    vi.stubGlobal(
      'BarcodeDetector',
      class {
        detect = () => Promise.resolve([{ rawValue: code }])
      },
    )
  }

  it('trims what it scanned before looking it up', async () => {
    // A label printer routinely ends a QR payload with a newline, and the API trims on write --
    // so an untrimmed lookup can never match what was stored, and the one flow this screen
    // exists for answers "no item carries that tag". This is the pin: removing `.trim()` from
    // the scan path left all 355 tests green, because no test drove a SUCCESSFUL scan.
    const urls: string[] = []
    server.use(
      http.get(`${base}/inventories/:inv/lookup/:tag`, ({ request }) => {
        urls.push(new URL(request.url).pathname)
        return HttpResponse.json(item(1))
      }),
    )
    cameraReading('shelf-b-3\n')
    await renderWithRouter(<Lookup inv={inventory.id} />)

    await userEvent.click(screen.getByRole('button', { name: 'Scan a code' }))

    await vi.waitFor(() => expect(urls).toHaveLength(1))
    expect(urls[0]).toBe(`/api/v1/inventories/${inventory.id}/lookup/shelf-b-3`)
    // And the field shows what will be searched for, not what came off the label.
    expect(screen.getByLabelText('Tag')).toHaveValue('shelf-b-3')
  })

  it('takes a reader from an unavailable camera back to the field and a lookup', async () => {
    /**
     * What this used to assert -- that the field could be typed into with the scanner still on
     * screen -- was not true in any browser, under the native `<dialog>` this screen used to use
     * OR under the Mantine `Modal` it uses now, and it passed only because jsdom has no layout.
     * Mantine adds neither `inert` nor `aria-hidden` to the page behind it, so the DOM looks
     * innocent; what it does add is a FIXED overlay over the whole viewport, which in a browser
     * takes the click (and dismisses the dialog with it) instead of the field, and a focus trap
     * that jsdom DOES honour -- eight Tab presses from inside the dialog cycle between Cancel
     * and Close and never reach the field at all.
     *
     * So the honest version of "the field is still the way through" is one dismissal long, and
     * that is what the error message itself tells the reader to do: type the tag instead.
     */
    let looked: string | null = null
    server.use(
      http.get(`${base}/inventories/:inv/lookup/:tag`, ({ params }) => {
        looked = params.tag as string
        return HttpResponse.json(item(1))
      }),
    )
    await renderWithRouter(<Lookup inv={inventory.id} />)

    await userEvent.click(screen.getByRole('button', { name: 'Scan a code' }))
    // jsdom has no `navigator.mediaDevices` at all, which is exactly what an insecure context
    // and a desktop with no webcam look like from inside the component.
    expect(await screen.findByRole('alert')).toHaveTextContent(/camera is not available/i)

    // A dialog with no camera and no way out is a trap, and this is the way out.
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())

    // And the screen behind it still does the job the camera was only ever a shortcut for.
    await userEvent.type(screen.getByLabelText('Tag'), LOOKUP_TAG)
    await userEvent.click(screen.getByRole('button', { name: 'Look up' }))
    await vi.waitFor(() => expect(looked).toBe(LOOKUP_TAG))
  })
})
