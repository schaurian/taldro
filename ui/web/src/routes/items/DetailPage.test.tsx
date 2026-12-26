import type { QueryClient } from '@tanstack/react-query'
import { act, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { afterEach, describe, expect, it, vi } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { qk } from '@/api/queryKeys'
import { InventoryContext, caps } from '@/api/roles'
import type { ImageWrite, ItemDetail, Role } from '@/api/types'
import * as imageWrite from '@/lib/imageWrite'
import { DetailPage } from '@/routes/items/DetailPage'
import { NAME_REQUIRED } from '@/routes/items/status'
import { detail, envelope, imageInfo, inventory, item, page } from '../../../test/fixtures'
import { base, manyItems } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'
import type { VideoFrames } from '../../../test/videoFrames'
import { videoFrames } from '../../../test/videoFrames'

const ITEM = manyItems[0]!

/**
 * The screen needs an inventory scope for `caps` and a router: it renders `Breadcrumbs`, links to
 * what is filed inside it, and navigates away after a trash. `renderWithRouter` supplies the
 * router, the QueryClient and the ToastProvider; the scope goes inside the node it mounts,
 * because context flows down.
 */
function wrapAs(role: Role, node: ReactNode, queryClient?: QueryClient) {
  return renderWithRouter(
    <InventoryContext.Provider value={{ inventory: { ...inventory, role }, caps: caps(role) }}>
      {node}
    </InventoryContext.Provider>,
    queryClient,
  )
}

/** `GET /items/{id}` answers this instead of the default, for the run of one test. */
function getReturns(body: ItemDetail) {
  server.use(http.get(`${base}/inventories/:inv/items/:id`, () => HttpResponse.json(body)))
}

/** The screen is view first, as on the apps: every field is behind Edit. */
async function openEditor() {
  await userEvent.click(await screen.findByRole('button', { name: 'Edit' }))
}

/** The phone keeps Edit on screen and puts every other action behind More (web audit #12). */
async function action(name: string): Promise<HTMLElement> {
  await userEvent.click(await screen.findByRole('button', { name: 'More actions' }))
  return entry(name)
}

/** An entry of the open More menu, by its words: a `Menu.Item` button or its link form. */
async function entry(name: string): Promise<HTMLElement> {
  const label = await screen.findByText(name)
  return label.closest('a, button') as HTMLElement
}

/** A 1280 px screen for one test: `useMediaQuery('(min-width: 48em)')` answers true. */
function asWide(): () => void {
  const phone = window.matchMedia.bind(window)
  window.matchMedia = (query: string) => ({
    ...phone(query),
    matches: query.includes('min-width: 48em'),
  })
  return () => {
    window.matchMedia = phone
  }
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
  /** Set by the scanner test: jsdom's `<video>` reports no frame, and nothing decodes one. */
  let frames: VideoFrames | null = null

  afterEach(() => {
    // The scanner test defines both, and `restoreMocks` does not undo a defineProperty.
    frames?.restore()
    frames = null
    Reflect.deleteProperty(navigator, 'mediaDevices')
    vi.unstubAllGlobals()
  })

  it('sends only the field that changed', async () => {
    const bodies: unknown[] = []
    server.use(patchRecorder(bodies))
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    await openEditor()

    const name = await screen.findByLabelText(/^name$/i)
    await userEvent.clear(name)
    await userEvent.type(name, 'Renamed')
    await userEvent.click(screen.getByRole('button', { name: /^save$/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ name: 'Renamed' })
  })

  /**
   * Web audit 2026-12-25, #3: Edit unmounted the button that had focus and left it on `<body>`.
   * Mutation: drop the `editing` effect that focuses `nameRef` -> focus is on the body.
   */
  it('moves focus to Name when Edit opens the form', async () => {
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    await openEditor()
    expect(await screen.findByRole('textbox', { name: /^name$/i })).toHaveFocus()
  })

  /**
   * An empty name is refused under the field, with focus on it and nothing sent. Mutation: drop
   * the `form.name.trim() === ''` guard in `onSubmit` -> a PATCH goes out and no message shows.
   */
  it('refuses an empty name under the field, focuses it and sends nothing', async () => {
    const bodies: unknown[] = []
    server.use(patchRecorder(bodies))
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    await openEditor()
    const name = await screen.findByRole('textbox', { name: /^name$/i })
    await userEvent.clear(name)
    await userEvent.click(screen.getByRole('button', { name: /^save$/i }))
    expect(await screen.findByText(NAME_REQUIRED)).toBeInTheDocument()
    expect(name).toHaveFocus()
    expect(name).toHaveAttribute('aria-invalid', 'true')
    expect(bodies).toEqual([])
  })

  /**
   * A refusal from the server lands focus on the first field it names, not on Save.
   * Mutation: drop `useFocusFirstInvalid(errors, formRef)` -> focus stays on Save.
   */
  it('focuses the first field a refused save names', async () => {
    server.use(
      http.patch(`${base}/inventories/:inv/items/:id`, () =>
        HttpResponse.json(
          envelope('validation_failed', 'check the fields', [
            { field: 'description', message: 'too long' },
          ]),
          { status: 422 },
        ),
      ),
    )
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    await openEditor()
    await userEvent.type(await screen.findByRole('textbox', { name: /^description$/i }), ' more')
    await userEvent.click(screen.getByRole('button', { name: /^save$/i }))
    await vi.waitFor(() =>
      expect(screen.getByRole('textbox', { name: /^description$/i })).toHaveFocus(),
    )
  })

  /**
   * Web audit #4: a pending Save stays focusable. Mutation: put back `disabled={update.isPending
   * || !dirty} loading={update.isPending}` on a plain `Button` -> it is `disabled` while saving.
   */
  it('keeps Save focusable while the save is in flight', async () => {
    let release: () => void = () => {}
    const held = new Promise<void>((r) => {
      release = r
    })
    server.use(
      http.patch(`${base}/inventories/:inv/items/:id`, async ({ request }) => {
        const body = await request.json()
        await held
        return HttpResponse.json({ ...ITEM, ...(body as object) })
      }),
    )
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    await openEditor()
    await userEvent.type(await screen.findByRole('textbox', { name: /^name$/i }), 'x')
    await userEvent.click(screen.getByRole('button', { name: /^save$/i }))
    const saving = await screen.findByRole('button', { name: /saving/i })
    expect(saving).not.toBeDisabled()
    expect(saving).toHaveAttribute('aria-disabled', 'true')
    expect(saving).toHaveFocus()
    release()
  })

  /** What the fake `BarcodeDetector` below reads off the label, set per test. */
  let SCANNED = 'scanned-1'

  it('appends a scanned code to the tags and sends the whole array on save', async () => {
    SCANNED = 'scanned-1'
    getReturns(detail(0, { tags: ['t1'] }))
    const bodies: unknown[] = []
    server.use(patchRecorder(bodies))
    // A camera that sees one code in its first frame. jsdom has no `mediaDevices`, and its
    // `play()` is a "not implemented" stub returning undefined rather than a promise.
    const track = { stop: vi.fn() }
    Object.defineProperty(navigator, 'mediaDevices', {
      value: { getUserMedia: () => Promise.resolve({ getTracks: () => [track] }) },
      configurable: true,
      writable: true,
    })
    vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue(undefined)
    frames = videoFrames()
    vi.stubGlobal(
      'BarcodeDetector',
      class {
        detect = () => Promise.resolve([{ rawValue: SCANNED }])
      },
    )
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    await openEditor()

    // Stick a QR label on a box and scan it straight into the item: the one-handed flow the
    // tags exist for, and the reason the scanner is beside the tag editor rather than on a
    // screen of its own.
    await userEvent.click(await screen.findByRole('button', { name: 'Scan QR code' }))
    expect(await screen.findByRole('button', { name: 'Remove tag scanned-1' })).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: /^save$/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    // Appended, never substituted, and PATCH replaces `tags` wholesale.
    expect(bodies[0]).toEqual({ tags: ['t1', 'scanned-1'] })
  })

  it('trims what it scanned before adding it as a tag', async () => {
    // A label printer routinely ends a QR payload with a newline, and the API trims on write, so
    // an untrimmed tag is a tag no lookup can ever match. This is the pin: removing `.trim()`
    // from this path left all 355 tests green, because the scan tests decoded clean strings.
    SCANNED = 'shelf-b-3\n'
    getReturns(detail(0, { tags: [] }))
    const bodies: unknown[] = []
    server.use(patchRecorder(bodies))
    const track = { stop: vi.fn() }
    Object.defineProperty(navigator, 'mediaDevices', {
      value: { getUserMedia: () => Promise.resolve({ getTracks: () => [track] }) },
      configurable: true,
      writable: true,
    })
    vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue(undefined)
    frames = videoFrames()
    vi.stubGlobal(
      'BarcodeDetector',
      class {
        detect = () => Promise.resolve([{ rawValue: SCANNED }])
      },
    )
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    await openEditor()

    await userEvent.click(await screen.findByRole('button', { name: 'Scan QR code' }))
    expect(await screen.findByRole('button', { name: 'Remove tag shelf-b-3' })).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: /^save$/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ tags: ['shelf-b-3'] })
  })

  it('sends the whole remaining tag array when one is removed', async () => {
    // PATCH replaces `tags` wholesale (API spec section 9), so removing one tag is the complete
    // remaining array on the wire, never a delta.
    getReturns(detail(0, { tags: ['t1', 't2'] }))
    const bodies: unknown[] = []
    server.use(patchRecorder(bodies))
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    await openEditor()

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
    await openEditor()

    await userEvent.type(await screen.findByLabelText(/^tag$/i), 'abc')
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

    await userEvent.click(await action('Move…'))
    await userEvent.click(await screen.findByRole('button', { name: 'Item 1' }))
    await userEvent.click(screen.getByRole('button', { name: 'Move here — Item 1' }))

    expect(await screen.findByText('That item contains this box')).toBeInTheDocument()
    // The generic banner would repeat the API's own sentence; only one of the two is actionable.
    expect(screen.queryByText('that move makes a cycle')).not.toBeInTheDocument()
  })

  /**
   * Review r1 parity: **Put things in this…** moves ANOTHER, existing thing into this one (the
   * apps' stow, by picking) -- it is not **Add inside**, which makes a new one. The PATCH goes to
   * the picked thing's id with this item as its parent, and Top level is no row: it is a place,
   * not a thing. Mutation: send `{ id: into, into: thing }` (the move the wrong way round) -> the
   * path and body assertions fail. Mutation: `withRoot={true}` -> the Top level assertion fails.
   */
  it('puts an existing thing in this one, which is not Add inside', async () => {
    const calls: { id: string | undefined; body: unknown }[] = []
    server.use(
      http.patch(`${base}/inventories/:inv/items/:id`, async ({ request, params }) => {
        const body = await request.json()
        calls.push({ id: params.id as string | undefined, body })
        return HttpResponse.json({ ...ITEM, ...(body as object) })
      }),
    )
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    await screen.findByRole('toolbar', { name: 'Item actions' })
    const putIn = await action('Put things in this…')
    expect(await entry('Add inside')).toHaveAttribute('href')
    await userEvent.click(putIn)
    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).queryByRole('button', { name: 'Top level' })).not.toBeInTheDocument()
    await userEvent.click(await within(dialog).findByRole('button', { name: 'Item 1' }))
    await userEvent.click(within(dialog).getByRole('button', { name: 'Put in — Item 1' }))

    await vi.waitFor(() => expect(calls).toHaveLength(1))
    expect(calls[0]!.id).not.toBe(ITEM.id)
    expect(calls[0]!.body).toEqual({ parent_id: ITEM.id })
  })

  it('says why a thing that holds this one cannot go inside it', async () => {
    server.use(
      http.patch(`${base}/inventories/:inv/items/:id`, () =>
        HttpResponse.json(envelope('cycle', 'that move makes a cycle'), { status: 409 }),
      ),
    )
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    await userEvent.click(await action('Put things in this…'))
    await userEvent.click(await screen.findByRole('button', { name: 'Item 1' }))
    await userEvent.click(screen.getByRole('button', { name: 'Put in — Item 1' }))
    expect(await screen.findByText(/so it cannot go inside it/)).toBeInTheDocument()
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
    await openEditor()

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
    // The one that matters: a trashed item is the common reason to be here, and the trash is
    // where it is. The link waited on task 8 registering the route it points at.
    expect(screen.getByRole('link', { name: /check the trash/i })).toHaveAttribute(
      'href',
      `/inv/${inventory.id}/trash`,
    )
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
    expect(screen.queryByLabelText(/^tag$/i)).not.toBeInTheDocument()
  })

  it('keeps Save disabled, and sends nothing, while the form matches the server', async () => {
    const bodies: unknown[] = []
    server.use(patchRecorder(bodies))
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    await openEditor()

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

    await userEvent.click(await screen.findByRole('button', { name: 'Take out of box' }))
    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ parent_id: null })
  })

  it('offers no move-to-the-top-level for an item already at the top level', async () => {
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    await screen.findByRole('heading', { level: 1, name: ITEM.name })
    expect(screen.queryByRole('button', { name: 'Take out of box' })).not.toBeInTheDocument()
    expect(screen.getByText('Top level')).toBeInTheDocument()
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

    await userEvent.click(await action('Trash…'))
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

    await userEvent.click(await action('Move…'))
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

      await userEvent.click(await action('Trash…'))
      expect(screen.getByText(sentence)).toBeInTheDocument()
    })
  }

  // --- task 07: the photo, which is the third tri-state field on this form ---

  /** What `toImageWrite` answers once the browser has resized the file. */
  const PHOTO: ImageWrite = { base64: 'QUJD', mime: 'image/jpeg' }

  function pickable(): File {
    return new File([new Uint8Array([9, 9, 9])], 'photo.jpg', { type: 'image/jpeg' })
  }

  it('sends the picked photo, and only the photo, on save', async () => {
    // jsdom has no canvas, so the resizer is stubbed; everything from the picker outwards --
    // the form field, `buildUpdateItem`, the wire body -- is the real path.
    vi.spyOn(imageWrite, 'toImageWrite').mockResolvedValue(PHOTO)
    const bodies: unknown[] = []
    server.use(patchRecorder(bodies))
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    await openEditor()

    await userEvent.upload(await screen.findByLabelText(/add a photo/i), pickable())
    await screen.findByRole('button', { name: /remove the photo/i })
    await userEvent.click(screen.getByRole('button', { name: /^save$/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ image: PHOTO })
  })

  // `image` is the second and last legitimate null in this UI; `parent_id` is the other.
  it('sends image null when the stored photo is removed', async () => {
    getReturns(detail(0, { image: imageInfo() }))
    const bodies: unknown[] = []
    server.use(patchRecorder(bodies))
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    await openEditor()

    await userEvent.click(await screen.findByRole('button', { name: /remove the photo/i }))
    await userEvent.click(screen.getByRole('button', { name: /^save$/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ image: null })
  })

  it('shows a viewer the photo and no way to change it', async () => {
    getReturns(detail(0, { image: imageInfo() }))
    await wrapAs('viewer', <DetailPage id={ITEM.id} />)

    expect(await screen.findByAltText(ITEM.name)).toHaveAttribute('src', imageInfo().url)
    expect(screen.queryByLabelText(/add a photo/i)).not.toBeInTheDocument()
    expect(screen.queryByLabelText(/replace the photo/i)).not.toBeInTheDocument()
  })

  it('drops a picked photo when a new server body re-seeds the form', async () => {
    // The form re-seeds from a genuinely different server body, and `formOf` sets `image` back
    // to undefined -- the server's value wins, which is the right rule for every field here. The
    // picker's preview is its OWN state, though, so without a remount it goes on showing a photo
    // the form no longer carries: Save goes dead with a photo on screen, and once any other edit
    // makes the form dirty again the save succeeds and reports "Saved." for a photo that was
    // never uploaded. A refetch right after a pick is close to certain, because the OS file and
    // camera sheets blur and refocus the window.
    //
    // The second body differs only in `child_count` -- somebody else filed three things inside
    // this item while the photo was being picked -- and deliberately keeps `updated_at`, because
    // the API bumps that when the ITEM is written and not when a child is added. So the re-seed
    // happens on a body whose `updated_at` is unchanged, which is why the picker is keyed on the
    // seed itself rather than on `item.updated_at`.
    vi.spyOn(imageWrite, 'toImageWrite').mockResolvedValue(PHOTO)
    let gets = 0
    server.use(
      http.get(`${base}/inventories/:inv/items/:id`, () => {
        gets += 1
        return HttpResponse.json(gets === 1 ? detail(0) : detail(0, { child_count: 3 }))
      }),
    )
    const qc = makeQueryClient()
    const { container } = await wrapAs('owner', <DetailPage id={ITEM.id} />, qc)
    await openEditor()

    await userEvent.upload(await screen.findByLabelText(/add a photo/i), pickable())
    expect(await screen.findByRole('button', { name: /remove the photo/i })).toBeInTheDocument()

    await act(async () => {
      await qc.invalidateQueries({ queryKey: qk.item(inventory.id, ITEM.id) })
    })

    // The re-seed happened...
    expect(await screen.findByRole('heading', { name: 'Inside — 3 things' })).toBeVisible()
    // ...so the picker holds nothing either: no preview, nothing to remove, and the label back
    // at "Add a photo" because the item still has no stored photo.
    expect(container.querySelector('img.hero')).toBeNull()
    expect(screen.getByLabelText(/add a photo/i)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /remove the photo/i })).not.toBeInTheDocument()
  })

  it('keeps a removal reachable when a re-seed takes it back, and sends it on save', async () => {
    // The other half of the re-seed rule, and the half that loses data rather than a keystroke.
    // The user presses Remove; a concurrent edit re-seeds the form; `formOf` puts `image` back
    // to `undefined`, so the pending removal is gone -- the same thing that happens to a typed
    // name, and the right rule.
    //
    // What must NOT happen is the screen disagreeing with the form about it. The picker derives
    // "a removal is pending" from `form.image`, so the photo comes back the instant the removal
    // does not survive, together with the control that removes it; a flag held inside the picker
    // would instead leave "Add a photo" on screen with no Remove button, over a form that sends
    // no `image` key -- a photo surviving a removal the user watched succeed, with nothing to
    // read and no way to try again. Here the way back is on screen and the second Remove lands.
    let gets = 0
    server.use(
      http.get(`${base}/inventories/:inv/items/:id`, () => {
        gets += 1
        const over = gets === 1 ? { image: imageInfo() } : { image: imageInfo(), child_count: 3 }
        return HttpResponse.json(detail(0, over))
      }),
    )
    const bodies: unknown[] = []
    server.use(patchRecorder(bodies))
    const qc = makeQueryClient()
    const { container } = await wrapAs('owner', <DetailPage id={ITEM.id} />, qc)
    await openEditor()

    await userEvent.click(await screen.findByRole('button', { name: /remove the photo/i }))
    expect(container.querySelector('img.hero')).toBeNull()

    await act(async () => {
      await qc.invalidateQueries({ queryKey: qk.item(inventory.id, ITEM.id) })
    })

    expect(await screen.findByRole('heading', { name: 'Inside — 3 things' })).toBeVisible()
    expect(container.querySelector('img.hero')).toHaveAttribute('src', imageInfo().url)

    await userEvent.click(screen.getByRole('button', { name: /remove the photo/i }))
    await userEvent.click(screen.getByRole('button', { name: /^save$/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ image: null })
  })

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
    expect(screen.getByRole('heading', { name: 'Inside — 2 things' })).toBeInTheDocument()
  })

  // --- the item's number: the fourth field that is tri-state on the wire ---

  it('shows the number beside the name', async () => {
    getReturns(detail(0, { number: '000-042' }))
    await wrapAs('viewer', <DetailPage id={ITEM.id} />)
    expect(await screen.findByText('№ 000-042')).toBeInTheDocument()
  })

  it('shows no number badge at all for an item that has none', async () => {
    // Not `№ —`, not an empty chip: an item created while numbering was off has no number, and
    // a placeholder where a number goes is a number as far as anyone scanning the screen is
    // concerned. `number` is nullable on every `ItemDto`, so this is the common case, not an edge.
    getReturns(detail(0, { number: null }))
    await wrapAs('viewer', <DetailPage id={ITEM.id} />)
    await screen.findByRole('heading', { level: 1, name: ITEM.name })
    expect(screen.queryByText(/№/)).not.toBeInTheDocument()
  })

  it('sends the number it was given, trimmed, and only that', async () => {
    const bodies: unknown[] = []
    server.use(patchRecorder(bodies))
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    await openEditor()

    await userEvent.type(await screen.findByLabelText(/^number$/i), '  shelf-b-3  ')
    await userEvent.click(screen.getByRole('button', { name: /^save$/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ number: 'shelf-b-3' })
  })

  it('sends number null when the box is emptied', async () => {
    // The third and last legitimate null in this UI. `""` is not a number the API would store,
    // and absent would leave the old one on the item -- so an emptied box is a null or nothing.
    getReturns(detail(0, { number: '000-042' }))
    const bodies: unknown[] = []
    server.use(patchRecorder(bodies))
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    await openEditor()

    await userEvent.clear(await screen.findByLabelText(/^number$/i))
    await userEvent.click(screen.getByRole('button', { name: /^save$/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ number: null })
  })

  it('explains number_retired under the number box, and says where the setting is', async () => {
    // The one 409 that is not about a thing the reader can go and look at: the item that held
    // the number is gone, and the number stays taken on purpose. So the message is not "already
    // belongs to another item" with a dead link -- it says what happened and that an owner can
    // change the rule.
    server.use(
      http.patch(`${base}/inventories/:inv/items/:id`, () =>
        HttpResponse.json(
          envelope('number_retired', 'that number is retired', { tag: '000-042' }),
          {
            status: 409,
          },
        ),
      ),
    )
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    await openEditor()

    await userEvent.type(await screen.findByLabelText(/^number$/i), '000-042')
    await userEvent.click(screen.getByRole('button', { name: /^save$/i }))

    const message = await screen.findByText(/belonged to an item that was deleted/i)
    expect(message).toHaveTextContent('000-042')
    // `ui/text/ItemNumber.kt::numberRetiredMessage`, word for word (row I5).
    expect(message).toHaveTextContent(
      "000-042 belonged to an item that was deleted; an owner can change that in the inventory's settings",
    )
    // And not ALSO as a banner repeating the API's own sentence over the top of it.
    expect(screen.queryByText('that number is retired')).not.toBeInTheDocument()
  })

  it('puts a tag_taken about the number under the number box, not under the tags', async () => {
    // Numbers and tags are one namespace and one error code, so `details.tag` is the only thing
    // that says which control the API was answering. Without that check the tag editor -- which
    // has nothing wrong with it -- carries the complaint, and the number box that caused it
    // carries nothing.
    server.use(
      http.patch(`${base}/inventories/:inv/items/:id`, () =>
        HttpResponse.json(
          envelope('tag_taken', 'that is taken', { tag: '000-042', item_id: 'other-id' }),
          { status: 409 },
        ),
      ),
    )
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    await openEditor()

    await userEvent.type(await screen.findByLabelText(/^number$/i), '000-042')
    await userEvent.click(screen.getByRole('button', { name: /^save$/i }))

    const links = await screen.findAllByRole('link', { name: /another item/i })
    expect(links).toHaveLength(1)
    expect(links[0]?.getAttribute('href')).toContain('other-id')
    // `ui/text/ItemNumber.kt::numberTakenMessage`, word for word, with the holder as a link:
    // a reader who sees "a tag can only be on one item" over a NUMBER box is being told about
    // the wrong field.
    expect(screen.getByText(/already belongs to/i)).toHaveTextContent(
      '000-042 already belongs to another item',
    )
  })

  it('refuses to scan the item’s own number into its tags', async () => {
    // A tag list carrying the item's own number is a 422 on `tags` (API spec section 9), and the
    // number is not in `form.tags` for the duplicate check to catch. The label is in the
    // reader's hand; the answer is already known, so it is given here rather than by the server.
    SCANNED = '000-042'
    getReturns(detail(0, { number: '000-042', tags: [] }))
    const track = { stop: vi.fn() }
    Object.defineProperty(navigator, 'mediaDevices', {
      value: { getUserMedia: () => Promise.resolve({ getTracks: () => [track] }) },
      configurable: true,
      writable: true,
    })
    vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue(undefined)
    frames = videoFrames()
    vi.stubGlobal(
      'BarcodeDetector',
      class {
        detect = () => Promise.resolve([{ rawValue: SCANNED }])
      },
    )
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    await openEditor()

    await userEvent.click(await screen.findByRole('button', { name: 'Scan QR code' }))
    expect(await screen.findByText(/is this item's number/i)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Remove tag 000-042' })).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: /^save$/i })).toBeDisabled()
  })
})

/**
 * Rows I1, I4, I5, I9-I14, I16, I17, I20 and I21 of
 * `docs/superpowers/specs/web-parity-checklist.md`. One `it` per rule, on the exact string.
 */
describe('parity with the Android Item screen', () => {
  const PARENT = { id: 'p1', name: 'Garage' }

  /** The detail body this screen is being asked about, plus whatever the row needs on it. */
  async function detailed(over: Partial<ItemDetail>, role: Role = 'owner') {
    getReturns(detail(0, over))
    return wrapAs(role, <DetailPage id={ITEM.id} />)
  }

  it('links the parent as the place it is in (row I1)', async () => {
    await detailed({ parent_id: PARENT.id, path: [PARENT] })
    // Scoped to the locate chip: the trail above it names the same level, and the chip under
    // the trail is the one `ItemScreen.kt` LocateBlock draws.
    const inRow = await screen.findByTestId('item-locate')
    const chip = within(inRow).getByRole('link', { name: 'Garage' })
    expect(chip.getAttribute('href')).toContain(`parent=${PARENT.id}`)
  })

  it('reads Top level at the root (row I1)', async () => {
    await detailed({ parent_id: null, path: [] })
    expect(await screen.findByText('Top level')).toBeInTheDocument()
    // The pin says "where"; a bare "IN" beside nothing was the stray label the apps carried too.
    expect(screen.queryByText('IN')).toBeNull()
  })

  it('says what emptying the number box does, in the app’s words (row I4)', async () => {
    await detailed({})
    await openEditor()
    expect(
      await screen.findByText('Leave it empty to take the number off this item'),
    ).toBeInTheDocument()
  })

  it('heads the contents the way the app does (row I9)', async () => {
    await detailed({ child_count: 7 })
    expect(await screen.findByRole('heading', { name: 'Inside — 7 things' })).toBeInTheDocument()
  })

  it('heads a single child in the singular (row I9)', async () => {
    await detailed({ child_count: 1 })
    expect(await screen.findByRole('heading', { name: 'Inside — 1 thing' })).toBeInTheDocument()
  })

  /**
   * Review r1, P3: "Inside — nothing yet", then "Nothing is in this yet", then "Open inside" into
   * an empty level said one thing three times. The heading says it; Add inside is in the actions.
   * Mutation: restore the "Nothing is in this yet" line -> the `queryByText` finds it.
   */
  it('says an empty box is empty once (row I10)', async () => {
    await detailed({ child_count: 0 })
    expect(await screen.findByRole('heading', { name: 'Inside — nothing yet' })).toBeInTheDocument()
    expect(screen.queryByText('Nothing is in this yet')).toBeNull()
    expect(screen.queryByRole('link', { name: 'Open inside' })).toBeNull()
  })

  it('offers See all only when the grid is holding something back (row I11)', async () => {
    await detailed({ child_count: 7 })
    expect(await screen.findByRole('link', { name: 'See all 7' })).toBeInTheDocument()
  })

  it('offers nothing extra at six children or fewer (row I11)', async () => {
    await detailed({ child_count: 3 })
    await screen.findByRole('heading', { name: 'Inside — 3 things' })
    expect(screen.queryByRole('link', { name: /See all/ })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Browse what is inside' })).not.toBeInTheDocument()
  })

  /**
   * The insurance report for this box, for every role (a viewer reads every field in it).
   * Mutation: drop the `<ReportLinks … boxId={id} />` -> no link is found; pass no `boxId` -> the
   * href has no `box=`.
   */
  it('offers a viewer the insurance report scoped to a box that holds something', async () => {
    await detailed({ child_count: 3 }, 'viewer')
    const pdf = await screen.findByRole('link', { name: 'Insurance report as PDF' })
    expect(pdf.getAttribute('href')).toMatch(
      new RegExp(`/api/v1/inventories/[^/]+/report\\?format=pdf&box=${ITEM.id}$`),
    )
    expect(pdf).toHaveAttribute('target', '_blank')
    expect(
      screen
        .getByRole('link', { name: 'Insurance report as CSV (spreadsheet)' })
        .getAttribute('href'),
    ).toContain(`format=csv&box=${ITEM.id}`)
  })

  it('offers no box report for an empty box', async () => {
    await detailed({ child_count: 0 })
    await screen.findByRole('heading', { name: 'Inside — nothing yet' })
    expect(screen.queryByRole('link', { name: /Insurance report/ })).toBeNull()
  })

  it('shows at most six of the children it has loaded (row I11)', async () => {
    getReturns(detail(0, { child_count: 9 }))
    server.use(
      http.get(`${base}/inventories/:inv/items`, ({ request }) => {
        const url = new URL(request.url)
        const kids =
          url.searchParams.get('parent') === ITEM.id
            ? Array.from({ length: 9 }, (_, i) => item(20 + i))
            : []
        return HttpResponse.json(page(kids, null, 100))
      }),
    )
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    await screen.findByRole('link', { name: 'Item 20' })
    expect(screen.getByRole('link', { name: 'Item 25' })).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Item 26' })).not.toBeInTheDocument()
  })

  it('dates the item (row I14)', async () => {
    await detailed({ created_at: '2026-03-01T09:00:00Z', updated_at: '2026-03-04T11:00:00Z' })
    expect(await screen.findByText(/^Added 1 Mar · changed /)).toBeInTheDocument()
  })

  it('calls taking an item out of a box what the app calls it (row I17)', async () => {
    await detailed({ parent_id: PARENT.id, path: [PARENT] })
    expect(await screen.findByRole('button', { name: 'Take out of box' })).toBeInTheDocument()
  })

  it('names the trash control with the app’s noun (row I16)', async () => {
    await detailed({})
    expect(await action('Trash…')).toBeInTheDocument()
  })

  it('names the tag field and the camera button the way the app does (row I13)', async () => {
    await detailed({})
    await openEditor()
    expect(await screen.findByLabelText('Tag')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Scan QR code' })).toBeInTheDocument()
  })

  it('calls a property row what the app calls it (row I12)', async () => {
    await detailed({})
    await openEditor()
    expect(await screen.findByRole('button', { name: 'Add detail' })).toBeInTheDocument()
  })

  it('says which item contains which on a refused move (row I21)', async () => {
    server.use(
      http.patch(`${base}/inventories/:inv/items/:id`, () =>
        HttpResponse.json(envelope('cycle', 'that move makes a cycle'), { status: 409 }),
      ),
    )
    await detailed({ parent_id: PARENT.id, path: [PARENT] })
    await userEvent.click(await screen.findByRole('button', { name: 'Take out of box' }))
    expect(await screen.findByText('That item contains this box')).toBeInTheDocument()
  })

  it('tells a viewer what they are (row I20)', async () => {
    await detailed({}, 'viewer')
    expect(await screen.findByText('Viewer in Kitchen')).toBeInTheDocument()
  })

  it('tells an editor nothing of the kind (row I20)', async () => {
    await detailed({}, 'owner')
    await screen.findByRole('heading', { level: 1, name: ITEM.name })
    expect(screen.queryByText(/^Viewer in /)).not.toBeInTheDocument()
  })
})

/**
 * Spec "Printing": the two entry points on an item. **Print label** always, **Print labels for contents**
 * only for a box that holds something — a control that would print an empty sheet is a control that lies
 * about what it does.
 */
describe('printing labels', () => {
  it('links Print label to this one item', async () => {
    getReturns(detail(1))
    await wrapAs('owner', <DetailPage id={item(1).id} />)

    const link = await action('Print label')
    expect(link).toHaveAttribute('href', `/inv/${inventory.id}/labels?items=${item(1).id}`)
  })

  it('offers Print labels for contents only when the box holds something', async () => {
    getReturns(detail(1))
    await wrapAs('owner', <DetailPage id={item(1).id} />)
    await action('Print label')
    expect(screen.queryByRole('link', { name: 'Print labels for contents' })).toBeNull()
  })

  it('carries the children ids when it does', async () => {
    const kids = [item(7), item(8)]
    getReturns(detail(1, { child_count: kids.length }))
    server.use(
      http.get(`${base}/inventories/:inv/items`, () => HttpResponse.json(page(kids, null, 50))),
    )
    await wrapAs('owner', <DetailPage id={item(1).id} />)

    const link = await screen.findByRole('link', { name: 'Print labels for contents' })
    expect(link).toHaveAttribute(
      'href',
      `/inv/${inventory.id}/labels?items=${encodeURIComponent(`${kids[0]!.id},${kids[1]!.id}`)}`,
    )
  })
})

/** After **Add** on a duplicate hint (#378): the added line and its relative Undo. */
describe('DetailPage — the added line', () => {
  const DRILL = detail(0, { name: 'Bohrmaschine', quantity: 3 })

  async function arriveAdded(n: number) {
    getReturns(DRILL)
    const { router } = await wrapAs('owner', <DetailPage id={DRILL.id} />)
    await act(() => router.navigate({ to: '/', state: { added: n } }))
    return router
  }

  it('added line undoes with a negative delta', async () => {
    const bodies: unknown[] = []
    server.use(patchRecorder(bodies))
    const router = await arriveAdded(2)
    expect(await screen.findByText('Added to Bohrmaschine')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Undo' }))
    expect(await screen.findByText('Bohrmaschine is back as it was')).toBeInTheDocument()
    expect(bodies).toEqual([{ quantity_delta: -2 }])
    expect(screen.queryByRole('button', { name: 'Undo' })).toBeNull()
    // Back to this entry cannot offer the same Undo twice.
    await vi.waitFor(() => expect(router.state.location.state.added).toBeUndefined())
  })

  it('undo failure says so', async () => {
    server.use(
      http.patch(`${base}/inventories/:inv/items/:id`, () =>
        HttpResponse.json(envelope('validation_failed', 'no'), { status: 422 }),
      ),
    )
    await arriveAdded(2)
    await userEvent.click(await screen.findByRole('button', { name: 'Undo' }))
    expect(
      await screen.findByText('Could not undo. Bohrmaschine keeps the new quantity.'),
    ).toBeInTheDocument()
  })

  it('no line without an add', async () => {
    getReturns(DRILL)
    await wrapAs('owner', <DetailPage id={DRILL.id} />)
    await screen.findByRole('heading', { level: 1, name: 'Bohrmaschine' })
    expect(screen.queryByText('Added to Bohrmaschine')).toBeNull()
  })
})

/**
 * View first, as on the apps (release polish, 2026-12-08): the web item screen was an edit form
 * that was always open, with four buttons wrapping above the name. Now it shows the thing, and
 * changing it is behind Edit; what you DO to it is one bar of actions.
 */
describe('view first', () => {
  /**
   * Mutation (V1): `useState(true)` for `editing` -> the first assertion finds the Name field.
   * Mutation (V2): drop `setEditing(false)` from Save's onSuccess -> the last one still finds it.
   */
  it('shows the item, opens the form behind Edit, and closes it once saved', async () => {
    const bodies: unknown[] = []
    server.use(patchRecorder(bodies))
    getReturns(detail(0, { description: 'Down the stairs' }))
    await wrapAs('owner', <DetailPage id={ITEM.id} />)

    expect(await screen.findByRole('heading', { level: 1 })).toBeInTheDocument()
    expect(screen.getByText('Down the stairs')).toBeInTheDocument()
    expect(screen.queryByRole('textbox', { name: /^name$/i })).toBeNull()

    await openEditor()
    const name = screen.getByRole('textbox', { name: /^name$/i })
    await userEvent.clear(name)
    await userEvent.type(name, 'Renamed')
    await userEvent.click(screen.getByRole('button', { name: /^save$/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    await vi.waitFor(() => expect(screen.queryByRole('textbox', { name: /^name$/i })).toBeNull())
    expect(screen.getByRole('button', { name: 'Edit' })).toBeInTheDocument()
  })

  /** Mutation (V3): drop `setForm(formOf(item))` from Cancel -> the reopened field says "Typed". */
  it('throws the typing away on Cancel and sends nothing', async () => {
    const bodies: unknown[] = []
    server.use(patchRecorder(bodies))
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    await openEditor()
    const name = screen.getByRole('textbox', { name: /^name$/i })
    const before = (name as HTMLInputElement).value
    await userEvent.type(name, ' Typed')
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }))
    expect(screen.queryByRole('textbox', { name: /^name$/i })).toBeNull()

    await openEditor()
    expect(screen.getByRole('textbox', { name: /^name$/i })).toHaveValue(before)
    expect(bodies).toHaveLength(0)
  })

  /**
   * Mutation (V4): drop the Add inside link -> its assertion fails. The bar is the apps' bottom
   * actions: Edit first and filled, the rest secondary, and nothing for a viewer.
   */
  it('puts the actions in one bar, with Add inside opening a new item in this one', async () => {
    const restore = asWide()
    try {
      await wrapAs('owner', <DetailPage id={ITEM.id} />)
      const bar = await screen.findByRole('toolbar', { name: 'Item actions' })
      expect(within(bar).getByRole('button', { name: 'Edit' })).toBeInTheDocument()
      expect(within(bar).getByRole('button', { name: 'Move…' })).toBeInTheDocument()
      expect(within(bar).getByRole('button', { name: 'Trash…' })).toBeInTheDocument()
      expect(within(bar).getByRole('link', { name: 'Print label' })).toBeInTheDocument()
      const add = within(bar).getByRole('link', { name: 'Add inside' })
      expect(add.getAttribute('href')).toContain(`parent=${ITEM.id}`)
    } finally {
      restore()
    }
  })

  /**
   * Web audit 2026-12-25, #12: on a phone the bar is Edit and one More button, so the photograph
   * is no longer four rows of buttons further down. Everything else is in the menu, with the same
   * words. Mutation: render the wide bar at every width -> the bar holds Move… as a button, and
   * the "two buttons" assertion fails.
   */
  it('keeps Edit and one More menu on a phone, with every other action inside it', async () => {
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    const bar = await screen.findByRole('toolbar', { name: 'Item actions' })
    expect(
      within(bar)
        .getAllByRole('button')
        .map((b) => b.textContent),
    ).toEqual(['Edit', 'More'])
    await action('Move…')
    for (const name of ['Put things in this…', 'Trash…']) {
      expect(await entry(name)).toBeInTheDocument()
    }
    expect((await entry('Add inside')).getAttribute('href')).toContain(`parent=${ITEM.id}`)
    expect(await entry('Print label')).toHaveAttribute('href')
  })

  /**
   * Review r1, P2 #12: Move… was the filled primary and Edit an outline beside the name; the
   * decision is Edit as the one primary on every platform, and Trash destructive everywhere.
   * Mutation: give Move… the filled variant again (drop `variant="default"`) -> two filled
   * buttons and the `filled` assertion fails. Mutation: Trash `variant="outline"` -> its variant
   * assertion fails (theme.md section 3: an inline destructive is a ghost in red with the icon).
   */
  it('makes Edit the one filled action and Trash the destructive one', async () => {
    const restore = asWide()
    try {
      await wrapAs('owner', <DetailPage id={ITEM.id} />)
      const bar = await screen.findByRole('toolbar', { name: 'Item actions' })
      const filled = within(bar)
        .getAllByRole('button')
        .filter((b) => b.getAttribute('data-variant') === 'filled')
      expect(filled.map((b) => b.textContent)).toEqual(['Edit'])
      const trash = within(bar).getByRole('button', { name: 'Trash…' })
      expect(trash).toHaveAttribute('data-variant', 'subtle')
      expect(trash).toHaveAttribute('data-destructive', 'true')
      expect(trash.querySelector('svg')).not.toBeNull()
    } finally {
      restore()
    }
  })

  /**
   * The bar is a row under the name, not pinned over a scrolling page: a sticky bar covered the
   * Purchase buttons under it and axe's target-size audit failed them, at 390px and at 1280px.
   * Mutation (W1): move `<ItemActions>` back to the end of the page -> it follows the contents
   * heading and the order assertion fails.
   */
  it('puts the actions under the name, above the contents', async () => {
    await wrapAs('owner', <DetailPage id={ITEM.id} />)
    const bar = await screen.findByRole('toolbar', { name: 'Item actions' })
    const inside = screen.getByRole('heading', { name: /^Inside/ })
    expect(bar.compareDocumentPosition(inside)).toBe(Node.DOCUMENT_POSITION_FOLLOWING)
  })

  /**
   * Review r2, P3: at 1280 px the phone's two-column grid left Edit alone on its row and Trash…
   * floating in a grid cell. From `sm` up the bar is one row -- Edit, the secondaries at their
   * own widths, Trash… pushed to the far end -- and no grid.
   * Mutation: render the phone layout at every width -> the bar holds a grid and Trash has no
   * `margin-left: auto`.
   */
  it('lays the actions out in one row on a wide screen, Trash at the far end', async () => {
    const phone = window.matchMedia.bind(window)
    window.matchMedia = (query: string) => ({
      ...phone(query),
      matches: query.includes('min-width: 48em'),
    })
    try {
      await wrapAs('owner', <DetailPage id={ITEM.id} />)
      const bar = await screen.findByRole('toolbar', { name: 'Item actions' })
      expect(bar.querySelector('.mantine-SimpleGrid-root')).toBeNull()
      expect(bar).toHaveClass('mantine-Group-root')
      const trash = within(bar).getByRole('button', { name: 'Trash…' })
      expect(trash).toHaveStyle({ marginLeft: 'auto' })
      expect(within(bar).getByRole('button', { name: 'Edit' }).parentElement).toBe(bar)
    } finally {
      window.matchMedia = phone
    }
  })

  it('gives a viewer no Edit and no action bar', async () => {
    await wrapAs('viewer', <DetailPage id={ITEM.id} />)
    expect(await screen.findByRole('heading', { level: 1 })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Edit' })).toBeNull()
    expect(screen.queryByRole('toolbar', { name: 'Item actions' })).toBeNull()
  })
})
