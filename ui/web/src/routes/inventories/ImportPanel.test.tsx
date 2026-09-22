import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, delay, http } from 'msw'
import { describe, expect, it, vi } from 'vitest'

import { ImportPanel } from '@/routes/inventories/ImportPanel'
import * as copy from '@/routes/inventories/importCopy'
import { envelope, inventory } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

const MADE = { ...inventory, id: 'inv-new', name: 'Home' }

/**
 * Four bytes with a zip's magic number, as a file the test's own `fetch` can actually read.
 *
 * Node's `File`, reached through a specifier TypeScript cannot resolve to a literal, because
 * `ui/web` has no node types and is not getting a dependency for one test helper.
 *
 * Why not `new File(...)`: `File` in this environment is jsdom's and the `Request` that
 * `openapi-fetch` builds is Node's. Node decides what a body IS by brand-checking it against its
 * own `Blob`, which a jsdom `File` fails however many of `Blob`'s methods it is given -- so the
 * body falls through to `String(file)` and the handler receives the thirteen characters
 * `[object File]` rather than four. Every browser sends the file. Building it in the realm the
 * request is built in is what makes the length assertion below measure this app, not jsdom.
 */
async function zip(name = 'home-2026-09-18.zip'): Promise<File> {
  const nodeBuffer = 'node:buffer'
  const { File: NodeFile } = (await import(/* @vite-ignore */ nodeBuffer)) as unknown as {
    File: typeof File
  }
  return new NodeFile([new Uint8Array([0x50, 0x4b, 0x03, 0x04])], name, {
    type: 'application/zip',
  })
}

/** Pick the file, press the button. Every test here starts this way. */
async function importIt() {
  await userEvent.upload(screen.getByLabelText(copy.PICK), await zip())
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
  it('sends the file as a zip body and opens the inventory it made', async () => {
    let seen: { type: string | null; length: number } | null = null
    server.use(
      http.post(`${base}/inventories/import`, async ({ request }) => {
        seen = {
          type: request.headers.get('content-type'),
          length: (await request.arrayBuffer()).byteLength,
        }
        return HttpResponse.json(
          { inventory: MADE, items: 12, photos: 3, trashed: 1 },
          { status: 201 },
        )
      }),
    )
    const { router } = await renderWithRouter(<ImportPanel />)
    await importIt()

    await waitFor(() => expect(seen).not.toBeNull())
    // The body is the file itself, not a JSON document with the file inside it.
    expect(seen!.type).toBe('application/zip')
    expect(seen!.length).toBe(4)
    await waitFor(() => expect(router.state.location.pathname).toBe('/inv/inv-new'))
    expect(await screen.findByText('Imported Home: 12 items, 3 photos.')).toBeInTheDocument()
  })

  it('says what is happening while the request is in flight and disables the button', async () => {
    server.use(
      http.post(`${base}/inventories/import`, async () => {
        await delay('infinite')
        return HttpResponse.json({ inventory: MADE, items: 1, photos: 0, trashed: 0 })
      }),
    )
    await renderWithRouter(<ImportPanel />)
    await importIt()

    expect(await screen.findByText(copy.WORKING)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: copy.BUSY })).toBeDisabled()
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
    // The all-or-nothing promise rides on every failure, because it is the question a person has
    // after one: "is half of it in there now?"
    expect(alert).toHaveTextContent(copy.NOTHING_KEPT)
    expect(router.state.location.pathname).toBe('/')
  })

  /**
   * The plan's own refusal is the one failure here a person can act on, and the action is on
   * another screen -- so it carries the way there, exactly as every other plan refusal in this app
   * does (#186 finding 6; it was the only one without it). The sentence does not move: the
   * import's own words, its numbers, and the all-or-nothing promise.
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
    fails(422, 'validation_failed', [{ field: 'images/018f.jpg', message: 'cannot be read' }])
    await renderWithRouter(<ImportPanel />)
    await importIt()

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('That export file is damaged: images/018f.jpg: cannot be read')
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
    // A refusal is the moment a person retries -- a slot that was busy a second ago is free now.
    // A panel that disabled itself, or forgot the file, would make them find it again.
    fails(503, 'unavailable', {})
    await renderWithRouter(<ImportPanel />)
    await importIt()
    await screen.findByRole('alert')

    expect(screen.getByRole('button', { name: copy.ACTION })).toBeEnabled()
    expect(screen.getByText('home-2026-09-18.zip')).toBeInTheDocument()
    expect(screen.queryByText(copy.WORKING)).not.toBeInTheDocument()
  })

  it('does nothing at all until a file is chosen', async () => {
    const posted = vi.fn()
    server.use(
      http.post(`${base}/inventories/import`, () => {
        posted()
        return HttpResponse.json({ inventory: MADE, items: 0, photos: 0, trashed: 0 })
      }),
    )
    await renderWithRouter(<ImportPanel />)
    expect(screen.getByRole('button', { name: copy.ACTION })).toBeDisabled()
    expect(screen.getByText(copy.CANCELLED)).toBeInTheDocument()
    expect(posted).not.toHaveBeenCalled()
  })
})
