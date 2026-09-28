import { cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, delay, http } from 'msw'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { bytesToBase64 } from '@/lib/base64'
import { readEntries, readEntry, writeZip } from '@/lib/zip'
import { ImportPanel } from '@/routes/inventories/ImportPanel'
import * as copy from '@/routes/inventories/importCopy'
import { readPending, writePending } from '@/routes/inventories/pendingPhotos'
import type { PendingPhotos } from '@/routes/inventories/pendingPhotos'
import { retryTiming } from '@/routes/inventories/photoLoop'
import {
  A,
  B,
  C,
  D,
  EXPORTED_AT,
  SOURCE_INVENTORY,
  manifestBytes,
  manifestObject,
  nodeFile,
  plainExport,
  pngBytes,
} from '../../../test/exportFixture'
import { envelope, inventory, item, user } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

const NEW_INV = '44444444-4444-7444-8444-444444444444'
const MADE = { ...inventory, id: NEW_INV, name: 'Home', item_count: 3 }
const IDS = { [A]: 'item-a', [B]: 'item-b', [C]: 'item-c', [D]: 'item-d' }
const IMAGE = {
  url: '/x',
  thumb_url: '/x?size=thumb',
  mime: 'image/png',
  width: 1,
  height: 1,
  size: 69,
  updated_at: '2026-09-21T10:00:00Z',
}
const SUMMARY =
  'Imported Home: 3 items, 2 of 2 photos. 1 photo belongs to an item in the trash and was not brought across.'
const RECORD: PendingPhotos = {
  user: user.id,
  inventory: NEW_INV,
  source: { inventory: SOURCE_INVENTORY, exportedAt: EXPORTED_AT },
  ids: { [A]: 'item-a', [D]: 'item-d' },
}

/**
 * The server the panel talks to, with the inventory the import makes already in it: its three live
 * items (the fixture's A, B and D -- C arrives in the trash) and which of them have a photograph.
 * `patch` may answer a PATCH itself; `undefined` lets it land.
 */
function fakeServer(
  opts: {
    has?: string[]
    patch?: (id: string, attempt: number) => Response | undefined
    importAnswer?: () => Response
  } = {},
) {
  const images = new Set(opts.has ?? [])
  const tries = new Map<string, number>()
  const patched: string[] = []
  const bodies: unknown[] = []
  const listed: number[] = []
  let sent: ArrayBuffer | null = null
  server.use(
    http.get(`${base}/inventories`, () => HttpResponse.json([inventory, MADE])),
    http.post(`${base}/inventories/import`, async ({ request }) => {
      sent = await request.arrayBuffer()
      return (
        opts.importAnswer?.() ??
        HttpResponse.json(
          { inventory: MADE, items: 3, photos: 0, trashed: 1, ids: IDS },
          { status: 201 },
        )
      )
    }),
    http.get(`${base}/inventories/${NEW_INV}/items`, () => {
      listed.push(1)
      return HttpResponse.json({
        items: ['item-a', 'item-b', 'item-d'].map((id, n) =>
          item(n, { id, image: images.has(id) ? IMAGE : null }),
        ),
        next_cursor: null,
      })
    }),
    http.patch(`${base}/inventories/${NEW_INV}/items/:id`, async ({ params, request }) => {
      const id = String(params['id'])
      const n = (tries.get(id) ?? 0) + 1
      tries.set(id, n)
      patched.push(id)
      bodies.push(await request.json())
      const answer = opts.patch?.(id, n)
      if (answer !== undefined) return answer
      images.add(id)
      return HttpResponse.json(item(0, { id, image: IMAGE }))
    }),
  )
  return { patched, bodies, images, listed, sent: () => sent }
}

async function choose(bytes: Uint8Array<ArrayBuffer> = plainExport()) {
  await userEvent.upload(
    await screen.findByLabelText(copy.PICK),
    await nodeFile(bytes, 'home-2026-09-21.zip'),
  )
}

async function importIt(bytes: Uint8Array<ArrayBuffer> = plainExport()) {
  await choose(bytes)
  await userEvent.click(screen.getByRole('button', { name: copy.ACTION }))
}

function fails(status: number, code: string, details: unknown) {
  server.use(
    http.post(`${base}/inventories/import`, () =>
      HttpResponse.json(envelope(code, 'whatever the API would have said', details), { status }),
    ),
  )
}

describe('ImportPanel', () => {
  beforeEach(() => {
    window.localStorage.clear()
    retryTiming.baseMs = 0
  })
  afterEach(() => {
    retryTiming.baseMs = 1000
  })

  /** MUST-RUN (W1). The whole point of issue #281: no request carries a photograph. */
  it('sends inventory.json alone, then each photograph to the item the id map names', async () => {
    const api = fakeServer()
    await renderWithRouter(<ImportPanel />)
    await importIt()

    expect(await screen.findByText(SUMMARY)).toBeInTheDocument()
    const request = await nodeFile(new Uint8Array(api.sent()!), 'sent.zip')
    const entries = await readEntries(request)
    const names = entries.map((e) => e.name)
    expect(names).toEqual(['inventory.json'])
    expect(await readEntry(request, entries[0]!, 1 << 25)).toEqual(manifestBytes())
    expect(api.patched).toEqual(['item-a', 'item-d'])
    const photo = { image: { base64: bytesToBase64(pngBytes()), mime: 'image/png' } }
    expect(api.bodies).toEqual([photo, photo])
    expect(readPending(user.id)).toBeNull()
  })

  it('opens what it made from the summary', async () => {
    fakeServer()
    const { router } = await renderWithRouter(<ImportPanel />)
    await importIt()
    await userEvent.click(await screen.findByRole('button', { name: copy.openInventory('Home') }))
    await waitFor(() => expect(router.state.location.pathname).toBe(`/inv/${NEW_INV}`))
  })

  it('an import without photographs opens what it made at once, as it always did', async () => {
    fakeServer({
      importAnswer: () =>
        HttpResponse.json(
          { inventory: MADE, items: 3, photos: 0, trashed: 1, ids: IDS },
          { status: 201 },
        ),
    })
    const doc = manifestObject()
    for (const i of doc['items'] as { image: string | null }[]) i.image = null
    const bare = await writeZip([
      {
        name: 'inventory.json',
        bytes: new Uint8Array(new TextEncoder().encode(JSON.stringify(doc))),
        deflate: true,
      },
    ])
    const { router } = await renderWithRouter(<ImportPanel />)
    await importIt(bare)
    await waitFor(() => expect(router.state.location.pathname).toBe(`/inv/${NEW_INV}`))
    expect(await screen.findByText('Imported Home: 3 items.')).toBeInTheDocument()
  })

  it('says what is happening while the request is in flight and disables the button', async () => {
    fakeServer({
      importAnswer: () => {
        throw new Error('unreachable')
      },
    })
    let arrived = false
    server.use(
      http.post(`${base}/inventories/import`, async () => {
        arrived = true
        await delay('infinite')
        return HttpResponse.json({})
      }),
    )
    await renderWithRouter(<ImportPanel />)
    await importIt()
    // Wait for the request itself, not just the "building" line: the panel zips the manifest
    // before it posts, so the line is up before anything is in flight. A test that ended there
    // left its zip running past its own cleanup, and the POST then landed in the NEXT test's
    // server, which answered it and left a pending-photos record behind -- that test then found
    // "Continue" where it expected "Import" (3 runs in 10 under vitest 4's timing).
    await waitFor(() => expect(arrived).toBe(true))
    expect(screen.getByText(copy.WORKING)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: copy.BUSY })).toBeDisabled()
  })

  it('a dropped connection pauses the run, and Continue sends only what did not arrive', async () => {
    let healed = false
    const api = fakeServer({
      patch: (id) => (id === 'item-d' && !healed ? HttpResponse.error() : undefined),
    })
    await renderWithRouter(<ImportPanel />)
    await importIt()

    expect(await screen.findByText(copy.paused(1, 2))).toBeInTheDocument()
    expect(api.patched).toEqual(['item-a', 'item-d', 'item-d', 'item-d'])
    healed = true
    await userEvent.click(screen.getByRole('button', { name: copy.CONTINUE }))

    expect(await screen.findByText(SUMMARY)).toBeInTheDocument()
    expect(api.patched.filter((id) => id === 'item-a')).toHaveLength(1)
    expect([...api.images].sort()).toEqual(['item-a', 'item-d'])
  })

  /** MUST-RUN (W4). A closed tab is a pause, and the next visit is offered the rest. */
  it('a pause keeps the record, so the next visit can continue', async () => {
    fakeServer({ patch: (id) => (id === 'item-d' ? HttpResponse.error() : undefined) })
    const first = await renderWithRouter(<ImportPanel />)
    await importIt()
    await screen.findByText(copy.paused(1, 2))
    first.unmount()
    cleanup()

    await renderWithRouter(<ImportPanel />)
    expect(await screen.findByText(copy.pending('Home'))).toBeInTheDocument()
    expect(readPending(user.id)).toEqual(RECORD)
  })

  it('Continue after a reload needs the same file and skips what already arrived', async () => {
    writePending(RECORD)
    const api = fakeServer({ has: ['item-a'] })
    await renderWithRouter(<ImportPanel />)
    expect(await screen.findByText(copy.pending('Home'))).toBeInTheDocument()
    expect(screen.getByRole('button', { name: copy.CONTINUE })).toBeDisabled()

    await choose()
    await userEvent.click(screen.getByRole('button', { name: copy.CONTINUE }))

    expect(await screen.findByText(SUMMARY)).toBeInTheDocument()
    expect(api.patched).toEqual(['item-d'])
    expect(api.sent()).toBeNull()
    expect(readPending(user.id)).toBeNull()
  })

  it('a different file is refused for a resume, and nothing is sent', async () => {
    writePending({ ...RECORD, source: { ...RECORD.source, exportedAt: '2026-01-01T00:00:00Z' } })
    const api = fakeServer()
    await renderWithRouter(<ImportPanel />)
    await choose()
    await userEvent.click(await screen.findByRole('button', { name: copy.CONTINUE }))

    expect(await screen.findByRole('alert')).toHaveTextContent(copy.wrongFile('Home'))
    expect(api.patched).toEqual([])
    expect(api.listed).toEqual([])
  })

  it("another person's unfinished import is not offered", async () => {
    writePending({ ...RECORD, user: 'someone-else' })
    fakeServer()
    await renderWithRouter(<ImportPanel />)
    expect(await screen.findByRole('button', { name: copy.ACTION })).toBeInTheDocument()
    expect(screen.queryByText(copy.pending('Home'))).not.toBeInTheDocument()
  })

  it('a record whose inventory is gone from the list is not offered', async () => {
    writePending(RECORD)
    fakeServer()
    server.use(http.get(`${base}/inventories`, () => HttpResponse.json([inventory])))
    await renderWithRouter(<ImportPanel />)
    expect(await screen.findByRole('button', { name: copy.ACTION })).toBeInTheDocument()
    expect(screen.queryByText(copy.pending('Home'))).not.toBeInTheDocument()
  })

  it('a 403 stops the run, says so, and forgets it', async () => {
    const api = fakeServer({
      patch: () => HttpResponse.json(envelope('forbidden', 'editor required'), { status: 403 }),
    })
    await renderWithRouter(<ImportPanel />)
    await importIt()

    expect(await screen.findByRole('alert')).toHaveTextContent(copy.stoppedNoAccess('Home'))
    expect(api.patched).toEqual(['item-a'])
    expect(readPending(user.id)).toBeNull()
  })

  it('a file that is not an export is refused before any request', async () => {
    const posted = vi.fn()
    server.use(
      http.post(`${base}/inventories/import`, () => {
        posted()
        return HttpResponse.json({})
      }),
    )
    await renderWithRouter(<ImportPanel />)
    await importIt(new Uint8Array([0x50, 0x4b, 0x03, 0x04]))

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent(copy.NOT_A_ZIP)
    expect(alert).toHaveTextContent(copy.NOTHING_KEPT)
    expect(posted).not.toHaveBeenCalled()
  })

  /** Every failure the API can send, as the sentence a person reads. The table is the test. */
  it.each([
    [413, 'payload_too_large', {}, copy.TOO_LARGE],
    [415, 'unsupported_media_type', {}, copy.NOT_A_ZIP],
    [
      422,
      'validation_failed',
      [{ field: 'format', message: 'is not a taldro export' }],
      copy.NOT_AN_EXPORT,
    ],
    [422, 'validation_failed', [{ field: 'version', message: 'says 2' }], copy.TOO_NEW],
    [503, 'unavailable', {}, copy.SERVER_BUSY],
    [403, 'forbidden', { reason: 'plan_item_limit' }, copy.TOO_MANY_ITEMS],
    [500, 'internal', {}, copy.FAILED],
  ])('renders %i %s as its own sentence', async (status, code, details, sentence) => {
    fails(status, code, details)
    const { router } = await renderWithRouter(<ImportPanel />)
    await importIt()

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent(sentence)
    expect(alert).toHaveTextContent(copy.NOTHING_KEPT)
    expect(router.state.location.pathname).toBe('/')
  })

  /**
   * The plan's own refusal is the one failure here a person can act on, and the action is on
   * another screen -- so it carries the way there, exactly as every other plan refusal in this app
   * does (#186 finding 6, #357). The sentence does not move: the import's own words, its numbers,
   * and the all-or-nothing promise.
   * Mutation: render the plain `Alert` for a plan refusal too (drop the `PlanNotice` branch from
   * `ImportPanel`) -> `getByRole('link', …)` throws.
   */
  it('offers the way to the plan when the plan refused the import', async () => {
    fails(403, 'forbidden', {
      reason: 'plan_items_exceeded',
      limit: 2000,
      used: 1204,
      adding: 1500,
    })
    await renderWithRouter(<ImportPanel />)
    await importIt()

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent(
      'This archive holds 1 500 items, and your plan allows 2 000 with 1 204 already in use.',
    )
    expect(alert).toHaveTextContent(copy.NOTHING_KEPT)
    expect(within(alert).getByRole('link', { name: 'See your plan' })).toHaveAttribute(
      'href',
      '/account/plan',
    )
  })

  /**
   * This server's cap on one import is not a plan and no plan changes it, so there is nothing at
   * `/account/plan` to do about it: that refusal stays the panel's own alert.
   * Mutation: link whenever the code is `forbidden` -> the link is found and this fails.
   */
  it('offers no way to the plan for this server’s own import cap', async () => {
    fails(403, 'forbidden', { reason: 'plan_item_limit', limit: 25000, items: 40000 })
    await renderWithRouter(<ImportPanel />)
    await importIt()

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent(copy.TOO_MANY_ITEMS)
    expect(within(alert).queryByRole('link')).toBeNull()
  })

  it('renders a 422 that names an entry as a damaged-file sentence with the entry in it', async () => {
    fails(422, 'validation_failed', [{ field: 'items[3].name', message: 'is empty' }])
    await renderWithRouter(<ImportPanel />)
    await importIt()
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'That export file is damaged: items[3].name: is empty',
    )
  })

  it('counts a 429 down in seconds', async () => {
    fails(429, 'rate_limited', { retry_after_seconds: 42 })
    await renderWithRouter(<ImportPanel />)
    await importIt()
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'You can import once a minute. Try again in 42 seconds.',
    )
  })

  it('leaves the form usable after a failure, with the file still chosen', async () => {
    fails(503, 'unavailable', {})
    await renderWithRouter(<ImportPanel />)
    await importIt()
    await screen.findByRole('alert')
    expect(screen.getByRole('button', { name: copy.ACTION })).toBeEnabled()
    expect(screen.getByText('home-2026-09-21.zip')).toBeInTheDocument()
    expect(screen.queryByText(copy.WORKING)).not.toBeInTheDocument()
  })

  it('does nothing at all until a file is chosen', async () => {
    const posted = vi.fn()
    server.use(
      http.post(`${base}/inventories/import`, () => {
        posted()
        return HttpResponse.json({})
      }),
    )
    await renderWithRouter(<ImportPanel />)
    expect(await screen.findByRole('button', { name: copy.ACTION })).toBeDisabled()
    expect(screen.getByText(copy.CANCELLED)).toBeInTheDocument()
    expect(posted).not.toHaveBeenCalled()
  })
})
