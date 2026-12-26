import { defaultParseSearch } from '@tanstack/react-router'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { useState } from 'react'
import { afterEach, describe, expect, it, vi } from 'vitest'

import { FIND_HINT, FIND_OPTION } from '@/ai/copy'
import {
  LOOKUP_SCOPE_ALL,
  LOOKUP_SCOPE_HERE,
  LOOKUP_SCOPE_LABEL,
  LookupView,
} from '@/routes/lookup/LookupView'

import type { ItemDto, ServerInfo } from '@/api/types'

import {
  envelope,
  inventory,
  item,
  LOOKUP_TAG,
  lookupResponse,
  page,
  serverWithAi,
} from '../../../test/fixtures'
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
  canWrite = true,
  reuseNumbers = false,
}: {
  inv: string | null
  tag?: string
  canWrite?: boolean
  reuseNumbers?: boolean
}) {
  const [current, setCurrent] = useState(tag)
  return (
    <LookupView
      inv={inv}
      {...(inv === null ? {} : { inventoryName: inventory.name })}
      tag={current}
      onTagChange={setCurrent}
      canWrite={canWrite}
      reuseNumbers={reuseNumbers}
    />
  )
}

/** A scoped 404 whose `details` say the string is a number whose item was purged. */
function retired() {
  return http.get(`${base}/inventories/:inv/lookup/:tag`, () =>
    HttpResponse.json(
      envelope('not_found', 'no item holds that tag', {
        resource: 'tag',
        reason: 'retired',
      }),
      { status: 404 },
    ),
  )
}

/** The `?tag=` a link carries, read out of its href rather than out of an exact string. */
function tagOf(link: HTMLElement): string | null {
  return new URL(link.getAttribute('href') ?? '', 'http://localhost').searchParams.get('tag')
}

/**
 * A link's whole search, parsed the way the router parses it -- so a list-valued `?tag=` comes
 * back as the array the destination route's validator will receive, not as its JSON text.
 */
function searchOf(link: HTMLElement): Record<string, unknown> {
  return defaultParseSearch(new URL(link.getAttribute('href') ?? '', 'http://localhost').search)
}

/**
 * The row a hit's photo and text share: the name link's grandparent, which is the `Group` holding
 * the 64px photo box and the text column beside it.
 *
 * Used to assert what is NOT in it. jsdom lays nothing out and measures nothing, so the only part
 * of a clipping fix a unit test can hold onto is the structure that fixed it.
 */
function photoRow(name: HTMLElement): HTMLElement {
  const row = name.parentElement?.parentElement
  if (row === null || row === undefined) throw new Error('the hit row is not where it was')
  return row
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
    expect(screen.getByLabelText('Tag or code')).toHaveFocus()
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

    expect(await screen.findByRole('heading', { name: 'New tag' })).toBeInTheDocument()
    // A 404 here is the API answering the question, not failing to. A banner would read as
    // "something went wrong" over a request that went exactly right.
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    // And the way on: the same tag, carried through to the cross-inventory search.
    expect(tagOf(screen.getByRole('link', { name: 'search all inventories' }))).toBe(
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
    expect(screen.queryByRole('heading', { name: 'New tag' })).not.toBeInTheDocument()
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
    expect(await screen.findByText(/^In the trash since /)).toBeInTheDocument()
    // Every status carries a glyph beside its words (spec section 5). Mutation (L1): drop the
    // `StatusIcon` from the state line -> the query returns null.
    const stateLine = screen.getByTestId('lookup-state')
    expect(stateLine).toHaveTextContent('In the trash')
    expect(stateLine.querySelector('[data-icon="triangle-alert"]')).not.toBeNull()
    await userEvent.click(screen.getByRole('button', { name: 'Restore' }))

    await vi.waitFor(() => expect(restored).toBe(1))
    // A second POST arriving a tick later would restore a subtree twice; `waitFor` passes the
    // moment the counter first reaches 1, so the bare assertion afterwards is what catches it.
    expect(restored).toBe(1)
    expect(await screen.findByText('Item 1 is back.')).toBeInTheDocument()
    // And the hit itself stops saying it is in the trash: a restore invalidates the lookup key
    // along with the rest of the inventory's contents.
    await vi.waitFor(() =>
      expect(screen.queryByText(/^In the trash since /)).not.toBeInTheDocument(),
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

    await userEvent.click(await screen.findByRole('button', { name: 'Restore' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('the database is on fire')
    // And the hit is still there to try again from, rather than replaced by the failure.
    expect(screen.getByRole('button', { name: 'Restore' })).toBeInTheDocument()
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

    await userEvent.click(await screen.findByRole('button', { name: 'Restore' }))

    expect(
      await screen.findByText(/already been restored or removed somewhere else/i),
    ).toBeVisible()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    // The lookup is invalidated with the trash, so the hit stops insisting the item is trashed
    // and the button that would 409 for ever goes with it.
    await vi.waitFor(() =>
      expect(screen.queryByRole('button', { name: 'Restore' })).not.toBeInTheDocument(),
    )
  })

  it('shows a viewer where a trashed hit went, and no way to restore it', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/lookup/:tag`, () =>
        HttpResponse.json(item(1, { tags: [LOOKUP_TAG], deleted_at: '2026-02-01T10:00:00Z' })),
      ),
    )
    await renderWithRouter(<Lookup inv={inventory.id} tag={LOOKUP_TAG} canWrite={false} />)

    // Still told where it went -- a viewer may read the trash, and "it is gone" with no
    // explanation is the state that screen exists to prevent.
    expect(await screen.findByText(/^In the trash since /)).toBeInTheDocument()
    // But the control is hidden rather than disabled, which is what makes the 403 unreachable
    // by design rather than merely unlikely.
    expect(screen.queryByRole('button', { name: 'Restore' })).not.toBeInTheDocument()
    // Same gate on the other write the trashed hit offers: creating a live item on this tag is
    // a POST /items, which is `caps.write` exactly as a restore is.
    expect(
      screen.queryByRole('link', { name: 'Create a new item on this tag' }),
    ).not.toBeInTheDocument()
  })

  /**
   * The owner's rule, on the screen: "I want the option to find the old one or create a new one.
   * If I create a new one the old should not be found anymore with the NFC or QR code or
   * number." So a trashed hit offers both, and the create carries EVERY tag the old item holds:
   * an item can wear an NFC id, a QR payload and a printed number at once, and a create that took
   * only the scanned one would leave the old item findable by the other two.
   */
  it('offers a new item on a trashed hit, carrying every tag it holds, scanned first', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/lookup/:tag`, () =>
        HttpResponse.json(
          item(1, {
            tags: ['nfc-04a1b2', LOOKUP_TAG, '0042'],
            deleted_at: '2026-02-01T10:00:00Z',
          }),
        ),
      ),
    )
    await renderWithRouter(<Lookup inv={inventory.id} tag={LOOKUP_TAG} />)

    // Beside Restore, never instead of it: both halves of the choice are on offer.
    expect(await screen.findByRole('button', { name: 'Restore' })).toBeInTheDocument()
    const create = await screen.findByRole('link', { name: 'Create a new item on this tag' })
    expect(new URL(create.getAttribute('href') ?? '', 'http://localhost').pathname).toBe(
      `/inv/${inventory.id}/items/new`,
    )
    // Read back through the router's own parser, which is what the create route will see.
    expect(searchOf(create)).toEqual({ tag: [LOOKUP_TAG, 'nfc-04a1b2', '0042'] })

    // Both actions belong to the CARD, not to the text column beside the 64px photo. That column
    // is what is left of a phone screen, and this button in it ran past the card: measured in
    // headless Chromium on the `lookup-hit` screenshot screen, a right edge of 364px against a
    // card edge of 304 at a 320px viewport and 344 at 360px. jsdom measures nothing, so this
    // holds the structure instead -- out of the row, where they get the card's full width.
    const row = photoRow(screen.getByRole('link', { name: 'Item 1' }))
    expect(row).toContainElement(screen.getByText(/^In the trash since /))
    expect(row).not.toContainElement(screen.getByRole('button', { name: 'Restore' }))
    expect(row).not.toContainElement(create)
  })

  it('offers a new item on a tag nothing in this inventory carries', async () => {
    await renderWithRouter(<Lookup inv={inventory.id} tag="nothing-holds-this" />)

    const create = await screen.findByRole('link', { name: 'New item on this tag' })
    expect(new URL(create.getAttribute('href') ?? '', 'http://localhost').pathname).toBe(
      `/inv/${inventory.id}/items/new`,
    )
    // One tag, as a plain string: there is no old item whose other tags could come along.
    expect(searchOf(create)).toEqual({ tag: 'nothing-holds-this' })
    // And the older way on is still there: a blank label and a label whose item lives in
    // another inventory look identical from here, so neither answer may swallow the other.
    expect(tagOf(screen.getByRole('link', { name: 'search all inventories' }))).toBe(
      'nothing-holds-this',
    )
  })

  it('offers a viewer no way to create on a miss, only the search', async () => {
    await renderWithRouter(<Lookup inv={inventory.id} tag="nothing-holds-this" canWrite={false} />)

    expect(await screen.findByRole('heading', { name: 'New tag' })).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'New item on this tag' })).not.toBeInTheDocument()
    // Hidden, not disabled -- and the read-only way on is untouched by the gate.
    expect(screen.getByRole('link', { name: 'search all inventories' })).toBeInTheDocument()
  })

  /**
   * Review r1 #8: the way on is Look up's own "All inventories", not the retired /scan page.
   * Mutation: point the link back at `/scan` -> the path assertion fails.
   */
  it('sends a miss on to Look up across all inventories', async () => {
    await renderWithRouter(<Lookup inv={inventory.id} tag="nothing-holds-this" canWrite={false} />)
    const link = await screen.findByRole('link', { name: 'search all inventories' })
    const url = new URL(link.getAttribute('href') ?? '', 'http://localhost')
    expect(url.pathname).toBe(`/inv/${inventory.id}/lookup`)
    expect(url.searchParams.get('all')).toBe('true')
    expect(url.searchParams.get('tag')).toBe('nothing-holds-this')
  })

  it('renders an empty cross-inventory matches array as "No match"', async () => {
    server.use(http.get(`${base}/lookup/:tag`, () => HttpResponse.json(lookupResponse([]))))
    await renderWithRouter(<Lookup inv={null} tag="nothing-holds-this" />)

    expect(await screen.findByRole('heading', { name: 'No match' })).toBeInTheDocument()
    // Crucially: this was a 200. The two endpoints answer a miss differently and the screen has
    // to as well -- one shared rendering would put a red banner on a successful request.
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  /**
   * Two writable inventories make the create a menu. Its entries were hand-built `href`s, and the router
   * JSON-parses `?tag=4006381333931` into a number — which the create screen's validator dropped, so the new
   * item lost the barcode it was made for. A router link quotes a value that would parse as something else.
   */
  it.each(['4006381333931', 'true'])(
    'keeps a tag that looks like JSON (%s) through the inventory menu',
    async (tag) => {
      server.use(
        http.get(`${base}/lookup/:tag`, () => HttpResponse.json(lookupResponse([]))),
        http.get(`${base}/inventories`, () =>
          HttpResponse.json([
            inventory,
            { ...inventory, id: 'i2', name: 'Garage', role: 'editor' },
          ]),
        ),
      )
      await renderWithRouter(<Lookup inv={null} tag={tag} />)

      await userEvent.click(
        await screen.findByRole('button', { name: 'Create item with this tag' }),
      )
      const garage = await screen.findByRole('menuitem', { name: 'Garage' })
      expect(garage).toHaveAttribute('href', expect.stringMatching(/^\/inv\/i2\/items\/new\?/))
      expect(searchOf(garage)).toEqual({ tag })
    },
  )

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

    await userEvent.type(screen.getByLabelText('Tag or code'), 'a/b#c%d')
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

    await userEvent.click(screen.getByRole('button', { name: 'Scan a QR code' }))

    await vi.waitFor(() => expect(urls).toHaveLength(1))
    expect(urls[0]).toBe(`/api/v1/inventories/${inventory.id}/lookup/shelf-b-3`)
    // And the field shows what will be searched for, not what came off the label.
    expect(screen.getByLabelText('Tag or code')).toHaveValue('shelf-b-3')
  })

  /**
   * A printed label carries `<public ui url>/t/<tt-…>` and a camera hands the screen that whole URL. It is
   * the TAG that has to be looked up. Mutation: put `text.trim()` back in place of
   * `normaliseCodePayload` and the lookup goes out for the percent-encoded URL.
   */
  it('looks up the tag a printed label carries, not the url', async () => {
    const urls: string[] = []
    server.use(
      http.get(`${base}/inventories/:inv/lookup/:tag`, ({ request }) => {
        urls.push(new URL(request.url).pathname)
        return HttpResponse.json(item(1))
      }),
    )
    cameraReading('https://ui.taldro.com/t/tt-abcdefghijklmn23')
    await renderWithRouter(<Lookup inv={inventory.id} />)

    await userEvent.click(screen.getByRole('button', { name: 'Scan a QR code' }))

    await vi.waitFor(() => expect(urls).toHaveLength(1))
    expect(urls[0]).toBe(`/api/v1/inventories/${inventory.id}/lookup/tt-abcdefghijklmn23`)
    expect(screen.getByLabelText('Tag or code')).toHaveValue('tt-abcdefghijklmn23')
  })

  /**
   * The same link TYPED or PASTED into the box: before, only the camera ran the normaliser, so a
   * pasted label link was looked up as a URL and matched nothing.
   * Mutation: `onTagChange(typed.trim())` back in `onSubmit` -> the path ends in the encoded URL.
   */
  it('looks up the tag of a pasted label link, not the url', async () => {
    const urls: string[] = []
    server.use(
      http.get(`${base}/inventories/:inv/lookup/:tag`, ({ request }) => {
        urls.push(new URL(request.url).pathname)
        return HttpResponse.json(item(1))
      }),
    )
    await renderWithRouter(<Lookup inv={inventory.id} />)

    await userEvent.type(
      screen.getByLabelText('Tag or code'),
      '  https://ui.taldro.com/t/tt-abcdefghijklmn23 {Enter}',
    )

    await vi.waitFor(() => expect(urls).toHaveLength(1))
    expect(urls[0]).toBe(`/api/v1/inventories/${inventory.id}/lookup/tt-abcdefghijklmn23`)
    expect(screen.getByLabelText('Tag or code')).toHaveValue('tt-abcdefghijklmn23')
  })

  /** The one unusable code: a label of ours whose tag part is missing. It is said, never swallowed. */
  it('refuses a taldro link with no tag after it, and says why', async () => {
    cameraReading('https://ui.taldro.com/t/')
    await renderWithRouter(<Lookup inv={inventory.id} />)

    await userEvent.click(screen.getByRole('button', { name: 'Scan a QR code' }))

    expect(await screen.findByText("This code can't be used as a tag")).toBeInTheDocument()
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

    await userEvent.click(screen.getByRole('button', { name: 'Scan a QR code' }))
    // jsdom has no `navigator.mediaDevices` at all, which is exactly what an insecure context
    // and a desktop with no webcam look like from inside the component.
    expect(await screen.findByRole('alert')).toHaveTextContent(/camera is not available/i)

    // A dialog with no camera and no way out is a trap, and this is the way out.
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())

    // And the screen behind it still does the job the camera was only ever a shortcut for.
    await userEvent.type(screen.getByLabelText('Tag or code'), LOOKUP_TAG)
    await userEvent.click(screen.getByRole('button', { name: 'Look up' }))
    await vi.waitFor(() => expect(looked).toBe(LOOKUP_TAG))
  })
  // --- a retired number: a miss with a history, which is a different answer ---

  it('says a retired number belonged to a deleted item, rather than "no item carries that tag"', async () => {
    server.use(retired())
    await renderWithRouter(<Lookup inv={inventory.id} tag="000-042" />)

    expect(
      await screen.findByRole('heading', {
        name: 'This number belonged to an item that was deleted',
      }),
    ).toBeInTheDocument()
    // The other miss sends the reader to the other inventories, which is wrong here: the
    // cross-inventory lookup does not list a retired number either, so that link is a dead end.
    expect(screen.queryByText(/This tag is not used yet/i)).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: /search all inventories/i })).not.toBeInTheDocument()
    // Still a 404 the API meant, not a failure: no banner.
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('offers no new item on a retired number while the inventory retires them', async () => {
    // Claiming it would be a 409 `number_retired`, so the offer main makes on a plain miss would
    // be a form that fills itself in and is then refused.
    server.use(retired())
    await renderWithRouter(<Lookup inv={inventory.id} tag="000-042" reuseNumbers={false} />)

    await screen.findByRole('heading', { name: /belonged to an item that was deleted/i })
    expect(screen.queryByRole('link', { name: /new item on this/i })).not.toBeInTheDocument()
  })

  it('offers a new item on a retired number where the inventory reuses them', async () => {
    server.use(retired())
    await renderWithRouter(<Lookup inv={inventory.id} tag="000-042" reuseNumbers />)

    const link = await screen.findByRole('link', { name: /new item on this number/i })
    expect(link.getAttribute('href')).toContain(`/inv/${inventory.id}/items/new`)
    // `?number=`, never `?tag=`: the string was this inventory's number, and seeding it as a tag
    // would claim it as a different kind of thing in a different place.
    expect(searchOf(link)).toEqual({ number: '000-042' })
  })

  it('offers no new item on a retired number to a reader who cannot create one', async () => {
    // Hidden rather than disabled, the way every other write control on this screen is.
    server.use(retired())
    await renderWithRouter(
      <Lookup inv={inventory.id} tag="000-042" reuseNumbers canWrite={false} />,
    )

    await screen.findByRole('heading', { name: /belonged to an item that was deleted/i })
    expect(screen.queryByRole('link', { name: /new item on this/i })).not.toBeInTheDocument()
  })

  it('shows the number on a hit, so the label in the reader\u2019s hand can be checked', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/lookup/:tag`, () =>
        HttpResponse.json(item(1, { tags: [LOOKUP_TAG], number: '000-042' })),
      ),
    )
    await renderWithRouter(<Lookup inv={inventory.id} tag={LOOKUP_TAG} />)
    expect(await screen.findByText('\u2116 000-042')).toBeInTheDocument()
  })
})

/**
 * Rows R1, R3, R7, R9-R16 and R18 of `docs/superpowers/specs/web-parity-checklist.md`: the
 * resolve sheet's states, its place block, its strip and its words, on the web's one page.
 */
describe('parity with the ResolveSheet (rows R1-R18)', () => {
  const PARENT = { id: 'p1', name: 'Garage' }

  /** The scoped lookup answers this item; `GET /items/{id}` answers it with a path. */
  function scopedHit(over: Partial<ItemDto> = {}, path: { id: string; name: string }[] = []) {
    const hit = item(1, { tags: [LOOKUP_TAG], ...over })
    server.use(
      http.get(`${base}/inventories/:inv/lookup/:tag`, () => HttpResponse.json(hit)),
      http.get(`${base}/inventories/:inv/items/:id`, () => HttpResponse.json({ ...hit, path })),
    )
    return hit
  }

  it('says the state of a live hit in English (R1)', async () => {
    scopedHit({ deleted_at: null })
    await renderWithRouter(<Lookup inv={inventory.id} tag={LOOKUP_TAG} />)
    expect(await screen.findByText('In this inventory')).toBeInTheDocument()
  })

  it('draws the trail a live hit sits in (R3)', async () => {
    scopedHit({ deleted_at: null, parent_id: PARENT.id }, [PARENT])
    await renderWithRouter(<Lookup inv={inventory.id} tag={LOOKUP_TAG} />)
    const nav = await screen.findByRole('navigation', { name: 'Breadcrumb' })
    expect(within(nav).getByRole('link', { name: 'Garage' })).toBeInTheDocument()
    // And its root crumb names the inventory, exactly as the list screen's does (row B1).
    expect(within(nav).getByRole('link', { name: inventory.name })).toBeInTheDocument()
  })

  it('says a trashed hit’s place is gone (R3)', async () => {
    scopedHit({ deleted_at: '2026-03-01T09:00:00Z' })
    await renderWithRouter(<Lookup inv={inventory.id} tag={LOOKUP_TAG} />)
    expect(await screen.findByText('Where it was is no longer recorded.')).toBeInTheDocument()
    // And no trail at all: `get_item` runs with include_trashed = false, so there is nothing
    // truthful to draw, and the withdrawal of a trashed item's former place is deliberate.
    expect(screen.queryByRole('navigation', { name: 'Breadcrumb' })).not.toBeInTheDocument()
  })

  it('shows what shares the box, the hit ringed (R7)', async () => {
    scopedHit({ deleted_at: null, parent_id: PARENT.id }, [PARENT])
    server.use(
      http.get(`${base}/inventories/:inv/items`, ({ request }) => {
        const url = new URL(request.url)
        const siblings =
          url.searchParams.get('parent') === PARENT.id ? [item(1), item(2), item(3)] : []
        return HttpResponse.json(page(siblings, null, 100))
      }),
    )
    await renderWithRouter(<Lookup inv={inventory.id} tag={LOOKUP_TAG} />)
    expect(await screen.findByText('Also in Garage')).toBeInTheDocument()
    expect(screen.getByText('this one')).toBeInTheDocument()
  })

  it('shows what is inside a box that was looked up (R7)', async () => {
    scopedHit({ deleted_at: null, child_count: 2 })
    server.use(
      http.get(`${base}/inventories/:inv/items`, ({ request }) => {
        const url = new URL(request.url)
        const kids = url.searchParams.get('parent') === item(1).id ? [item(4), item(5)] : []
        return HttpResponse.json(page(kids, null, 100))
      }),
    )
    await renderWithRouter(<Lookup inv={inventory.id} tag={LOOKUP_TAG} />)
    expect(await screen.findByText('Inside this — 2')).toBeInTheDocument()
  })

  it('dates a trashed hit and counts what went with it (R10)', async () => {
    scopedHit({ deleted_at: '2026-03-01T09:00:00Z', child_count: 3 })
    await renderWithRouter(<Lookup inv={inventory.id} tag={LOOKUP_TAG} />)
    expect(await screen.findByText('In the trash')).toBeInTheDocument()
    expect(
      screen.getByText('In the trash since 1 Mar — 3 things inside it went with it'),
    ).toBeInTheDocument()
  })

  it('claims nothing went with an item that had nothing inside (R10)', async () => {
    scopedHit({ deleted_at: '2026-03-01T09:00:00Z', child_count: 0 })
    await renderWithRouter(<Lookup inv={inventory.id} tag={LOOKUP_TAG} />)
    expect(await screen.findByText('In the trash since 1 Mar')).toBeInTheDocument()
  })

  it('names the two trashed actions the way the sheet does (R10)', async () => {
    scopedHit({ deleted_at: '2026-03-01T09:00:00Z' })
    await renderWithRouter(<Lookup inv={inventory.id} tag={LOOKUP_TAG} />)
    expect(await screen.findByRole('button', { name: 'Restore' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Create a new item on this tag' })).toBeInTheDocument()
  })

  it('says how many tags the new item would take (R10)', async () => {
    scopedHit({ deleted_at: '2026-03-01T09:00:00Z', tags: [LOOKUP_TAG, 'nfc-1', '0042'] })
    await renderWithRouter(<Lookup inv={inventory.id} tag={LOOKUP_TAG} />)
    expect(await screen.findByText('The new item takes all 3 of its tags.')).toBeInTheDocument()
  })

  it('counts the inventories a tag was found in (R12)', async () => {
    server.use(
      http.get(`${base}/lookup/:tag`, () =>
        HttpResponse.json(
          lookupResponse([
            { inventory, item: item(1) },
            { inventory: { ...inventory, id: 'i2', name: 'Garage' }, item: item(2) },
            { inventory: { ...inventory, id: 'i3', name: 'Shed' }, item: item(3) },
          ]),
        ),
      ),
    )
    await renderWithRouter(<Lookup inv={null} tag={LOOKUP_TAG} />)
    expect(await screen.findByText('Found in 3 inventories')).toBeInTheDocument()
  })

  it('says a single foreign match plainly (R11)', async () => {
    server.use(
      http.get(`${base}/lookup/:tag`, () =>
        HttpResponse.json(
          lookupResponse([
            { inventory: { ...inventory, id: 'i2', name: 'Garage' }, item: item(2) },
          ]),
        ),
      ),
    )
    await renderWithRouter(<Lookup inv={null} tag={LOOKUP_TAG} />)
    expect(await screen.findByText('In another inventory')).toBeInTheDocument()
  })

  it('calls a fresh tag what the sheet calls it (R13)', async () => {
    await renderWithRouter(<Lookup inv={inventory.id} tag="nothing-holds-this" />)
    expect(await screen.findByText('This tag is not used yet')).toBeInTheDocument()
  })

  it('offers the attach path a fresh tag has on the sheet (R13)', async () => {
    await renderWithRouter(<Lookup inv={inventory.id} tag="nothing-holds-this" />)
    expect(
      await screen.findByRole('button', { name: 'Attach to an existing item…' }),
    ).toBeInTheDocument()
  })

  it('offers a viewer no attach, only the search (R13)', async () => {
    await renderWithRouter(<Lookup inv={inventory.id} tag="nothing-holds-this" canWrite={false} />)
    await screen.findByText('This tag is not used yet')
    expect(
      screen.queryByRole('button', { name: 'Attach to an existing item…' }),
    ).not.toBeInTheDocument()
  })

  it('attaches the tag to the item that is picked, keeping the ones it already has (R13)', async () => {
    const patched: string[][] = []
    server.use(
      http.get(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json(page([item(1, { tags: ['old'] })], null, 100)),
      ),
      http.patch(`${base}/inventories/:inv/items/:id`, async ({ request }) => {
        patched.push(((await request.json()) as { tags: string[] }).tags)
        return HttpResponse.json(item(1, { tags: ['old', 'nothing-holds-this'] }))
      }),
    )
    await renderWithRouter(<Lookup inv={inventory.id} tag="nothing-holds-this" />)
    await userEvent.click(
      await screen.findByRole('button', { name: 'Attach to an existing item…' }),
    )
    await userEvent.click(await screen.findByRole('button', { name: 'Item 1' }))
    await userEvent.click(screen.getByRole('button', { name: 'Attach here — Item 1' }))
    // The whole array, never only the new one: PATCH replaces `tags` outright, so sending one
    // would take every label already on the item off it.
    await waitFor(() => expect(patched).toEqual([['old', 'nothing-holds-this']]))
  })

  it('names the retired state above its explanation (R14)', async () => {
    server.use(retired())
    await renderWithRouter(<Lookup inv={inventory.id} tag="000-042" />)
    expect(await screen.findByText('That number is retired')).toBeInTheDocument()
    expect(screen.getByText('This number belonged to an item that was deleted')).toBeInTheDocument()
  })

  it('offers a retry on a failed look-up (R15)', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/lookup/:tag`, () =>
        HttpResponse.json(envelope('internal', 'boom'), { status: 500 }),
      ),
    )
    await renderWithRouter(<Lookup inv={inventory.id} tag={LOOKUP_TAG} />)
    expect(
      await screen.findByRole('button', { name: 'Retry' }, { timeout: 10_000 }),
    ).toBeInTheDocument()
    expect(screen.getByText('Could not read that tag')).toBeInTheDocument()
  }, 15_000)

  it('tells a viewer what they are (R16)', async () => {
    scopedHit({ deleted_at: null })
    await renderWithRouter(<Lookup inv={inventory.id} tag={LOOKUP_TAG} canWrite={false} />)
    expect(await screen.findByText('Viewer in this inventory')).toBeInTheDocument()
  })

  it('tells an editor nothing of the kind (R16)', async () => {
    scopedHit({ deleted_at: null })
    await renderWithRouter(<Lookup inv={inventory.id} tag={LOOKUP_TAG} canWrite />)
    await screen.findByText('In this inventory')
    expect(screen.queryByText('Viewer in this inventory')).not.toBeInTheDocument()
  })

  it('sends a live hit on to the other inventories too (R9)', async () => {
    scopedHit({ deleted_at: null })
    await renderWithRouter(<Lookup inv={inventory.id} tag={LOOKUP_TAG} />)
    await screen.findByText('In this inventory')
    expect(tagOf(screen.getByRole('link', { name: 'search all inventories' }))).toBe(LOOKUP_TAG)
  })

  it('names the field and the camera button the way the panel does (R18)', async () => {
    await renderWithRouter(<Lookup inv={inventory.id} />)
    expect(screen.getByLabelText('Tag or code')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Scan a QR code' })).toBeInTheDocument()
  })
})

describe('LookupView and AI photo (#342)', () => {
  /** The server's capability document, which is what decides whether the option exists at all. */
  function withServer(info: ServerInfo) {
    server.use(http.get(`${base}/server`, () => HttpResponse.json(info)))
  }

  /**
   * Mutation (MF10): render the option without checking `ai.find` -> this fails, and a server
   * with no provider shows a button whose only possible answer is a 503.
   *
   * Nothing else keeps it true: `useMyAi` is disabled on such a server too, so no request gives
   * it away, and every other lookup test runs against the default `serverInfo()` and would go
   * on passing with an extra button on the screen.
   */
  it('offers no AI photo on a server without it', async () => {
    withServer(serverWithAi({ drafts: true, find: false }))
    await renderWithRouter(<Lookup inv={inventory.id} />)

    await screen.findByLabelText('Tag or code')
    expect(screen.queryByRole('button', { name: FIND_OPTION })).not.toBeInTheDocument()
    expect(screen.queryByText(FIND_HINT)).not.toBeInTheDocument()
  })

  it('offers AI photo beside the tag field when the server has it', async () => {
    withServer(serverWithAi())
    await renderWithRouter(<Lookup inv={inventory.id} />)

    expect(await screen.findByRole('button', { name: FIND_OPTION })).toBeVisible()
    expect(screen.getByText(FIND_HINT)).toBeVisible()
  })

  /**
   * Review r2: Look up is one page whichever way the scope switch is set, so "All inventories"
   * keeps the AI photo, matched against the inventory whose Look up this is.
   * Mutation: gate the panel on `inv !== null` again -> no AI photo under All inventories.
   */
  it('keeps AI photo under All inventories, for the inventory it was opened in', async () => {
    withServer(serverWithAi())
    await renderWithRouter(
      <LookupView
        inv={null}
        tag=""
        onTagChange={() => {}}
        canWrite
        scope={{ inv: inventory.id, all: true, onChange: () => {} }}
      />,
    )
    expect(await screen.findByRole('button', { name: FIND_OPTION })).toBeVisible()
  })

  /**
   * `/scan` is outside every inventory, and a find is scoped to one: there is nothing for the
   * provider to match the photograph against, so the option is not there to press.
   */
  it('offers no AI photo on the cross-inventory screen', async () => {
    withServer(serverWithAi())
    await renderWithRouter(<Lookup inv={null} />)

    await screen.findByLabelText('Tag or code')
    expect(screen.queryByRole('button', { name: FIND_OPTION })).not.toBeInTheDocument()
  })

  /**
   * The surface opens in place, under the tag form, and the opener goes when it does: its own
   * action carries the same name -- it is the control that spends -- and two buttons called
   * "AI photo" on one screen would be one name for two different gestures.
   */
  it('opens the find surface in place, with one control of that name', async () => {
    withServer(serverWithAi())
    await renderWithRouter(<Lookup inv={inventory.id} />)

    await userEvent.click(await screen.findByRole('button', { name: FIND_OPTION }))
    expect(screen.getByTestId('find.surface')).toBeVisible()
    expect(screen.getAllByRole('button', { name: FIND_OPTION })).toHaveLength(1)
    // Nothing has been spent and nothing has been sent: the action is dark until a photograph
    // has been chosen.
    expect(screen.getByRole('button', { name: FIND_OPTION })).toBeDisabled()
  })
})

/** Nightly #196 survivors in LookupView.tsx. */
describe('LookupView, round two', () => {
  // Mutation: `tabIndex={-1}` -> `+1`.
  it('keeps the heading focusable by script only', async () => {
    await renderWithRouter(<Lookup inv={inventory.id} />)
    expect(screen.getByRole('heading', { level: 1 })).toHaveAttribute('tabindex', '-1')
  })

  // Mutations: the switch's `value` (`'here'` -> `''`), its `onChange` (`v === 'all'` -> `true`),
  // its `here` option (`{}` / `''`) and its `style`.
  it('switches between this inventory and all of them', async () => {
    const onChange = vi.fn()
    function Switch() {
      const [all, setAll] = useState(false)
      return (
        <LookupView
          inv={all ? null : inventory.id}
          tag=""
          onTagChange={() => {}}
          scope={{
            inv: inventory.id,
            all,
            onChange: (next) => {
              onChange(next)
              setAll(next)
            },
          }}
        />
      )
    }
    await renderWithRouter(<Switch />)
    const group = screen.getByRole('radiogroup', { name: LOOKUP_SCOPE_LABEL })
    expect(group).toHaveStyle({ alignSelf: 'flex-start' })
    expect(within(group).getByRole('radio', { name: LOOKUP_SCOPE_HERE })).toBeChecked()
    await userEvent.click(within(group).getByRole('radio', { name: LOOKUP_SCOPE_ALL }))
    expect(onChange).toHaveBeenLastCalledWith(true)
    await userEvent.click(screen.getByRole('radio', { name: LOOKUP_SCOPE_HERE }))
    expect(onChange).toHaveBeenLastCalledWith(false)
  })

  // Mutations: `typed.trim()` -> `typed` in the submit and in the button's `disabled`;
  // `spellCheck={false}` -> `true`; the field's `style` -> `{}`.
  it('looks up the typed tag trimmed, and not a box of spaces', async () => {
    const asked: string[] = []
    server.use(
      http.get(`${base}/inventories/:inv/lookup/:tag`, ({ params }) => {
        asked.push(String(params['tag']))
        return HttpResponse.json(item(1))
      }),
    )
    await renderWithRouter(<Lookup inv={inventory.id} />)
    const field = screen.getByLabelText('Tag or code')
    expect(field).toHaveAttribute('spellcheck', 'false')
    expect(field.closest('.mantine-TextInput-root')).toHaveStyle({ flex: '1 1 16rem' })
    await userEvent.type(field, '   ')
    expect(screen.getByRole('button', { name: 'Look up' })).toBeDisabled()
    await userEvent.type(field, `${LOOKUP_TAG}  {Enter}`)
    await waitFor(() => expect(asked).toEqual([LOOKUP_TAG]))
  })

  // Mutations: `canWrite = false` / `reuseNumbers = false` defaults -> `true`: a caller that says
  // nothing would be offered a create it may not make.
  it('offers nothing to create when the caller says nothing about writing', async () => {
    server.use(retired())
    await renderWithRouter(<LookupView inv={inventory.id} tag="000-042" onTagChange={() => {}} />)
    expect(await screen.findByText('That number is retired')).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: /new item/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /new item/i })).not.toBeInTheDocument()
  })

  // Mutation: `scopedError.code === 'not_found'` -> `true` in `retiredMiss`.
  it('reads a failure that is not a 404 as a failure, whatever its details say', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/lookup/:tag`, () =>
        HttpResponse.json(envelope('validation_failed', 'not a tag', { reason: 'retired' }), {
          status: 422,
        }),
      ),
    )
    await renderWithRouter(<Lookup inv={inventory.id} tag="000-042" />)
    expect(await screen.findByRole('alert')).toHaveTextContent('not a tag')
    expect(screen.queryByText('That number is retired')).not.toBeInTheDocument()
  })

  // Mutation: `objectDetail()?.reason` -> `objectDetail().reason`, which threw on a bare 404.
  it('reads a 404 with no details as a fresh tag', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/lookup/:tag`, () =>
        HttpResponse.json(envelope('not_found', 'no item holds that tag'), { status: 404 }),
      ),
    )
    await renderWithRouter(<Lookup inv={inventory.id} tag="fresh" />)
    expect(await screen.findByRole('heading', { name: 'New tag' })).toBeInTheDocument()
  })

  // Mutations: the cross-inventory failure's condition (`inv === null && global.isError`) and its
  // `'failed'`.
  it('says a cross-inventory look-up failed', async () => {
    server.use(
      http.get(`${base}/lookup/:tag`, () =>
        HttpResponse.json(envelope('forbidden', 'no'), { status: 403 }),
      ),
    )
    await renderWithRouter(<Lookup inv={null} tag={LOOKUP_TAG} />)
    expect(await screen.findByText('Could not read that tag')).toBeInTheDocument()
  })
})
