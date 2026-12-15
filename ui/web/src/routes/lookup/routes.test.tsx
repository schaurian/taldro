import { act, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it, onTestFinished, vi } from 'vitest'

import { DRAFTED, FIND_CREATE, FIND_NONE_TITLE, FIND_OPTION } from '@/ai/copy'
import { dropPhoto } from '@/ai/photoHandoff'
import type { ItemDto } from '@/api/types'
import * as imageWrite from '@/lib/imageWrite'
import { validateTagSearch } from '@/routes/lookup/routes'

import {
  aiDraft,
  envelope,
  findAnswer,
  inventory,
  item,
  LOOKUP_TAG,
  serverWithAi,
} from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { mountAt } from '../../../test/mountAt'
import { server } from '../../../test/server'

/**
 * `?tag=` is the whole state of both lookup screens, and anyone can hand-edit it. The router
 * JSON-parses each search value, so a hand-typed `?tag=123` arrives as the NUMBER 123 and
 * `?tag=` as the empty string -- neither of which is a tag.
 */
describe('validateTagSearch', () => {
  it('keeps a tag', () => {
    expect(validateTagSearch({ tag: 'shelf-b-3' })).toEqual({ tag: 'shelf-b-3' })
  })

  it.each([{ tag: '' }, { tag: 123 }, { tag: true }, { tag: null }, {}])('drops %o', (search) => {
    expect(validateTagSearch(search)).toEqual({})
  })
})

describe('the lookup routes', () => {
  it('renders the scoped lookup at /inv/$inv/lookup, and the shell links to it', async () => {
    await mountAt(`/inv/${inventory.id}/lookup`)

    expect(await screen.findByRole('heading', { level: 1, name: 'Look up' })).toBeInTheDocument()
    // A screen nothing navigates to is a screen nobody reaches.
    const nav = screen.getByRole('navigation', { name: 'Inventory' })
    expect(within(nav).getByRole('link', { name: 'Look up' })).toHaveAttribute(
      'href',
      `/inv/${inventory.id}/lookup`,
    )
  })

  it('answers a tag carried in the URL, so a lookup is a link somebody can send', async () => {
    await mountAt(`/inv/${inventory.id}/lookup?tag=${LOOKUP_TAG}`)

    expect(await screen.findByRole('link', { name: 'Item 1' })).toBeInTheDocument()
  })

  it('writes the tag into the URL when one is looked up', async () => {
    const { router } = await mountAt(`/inv/${inventory.id}/lookup`)

    await userEvent.type(screen.getByLabelText('Tag or code'), LOOKUP_TAG)
    await userEvent.click(screen.getByRole('button', { name: 'Look up' }))

    await vi.waitFor(() => expect(router.state.location.search).toEqual({ tag: LOOKUP_TAG }))
    expect(await screen.findByRole('link', { name: 'Item 1' })).toBeInTheDocument()
  })

  /**
   * The owner's rule, end to end: "When I delete something it should be gone. I want the option
   * to find the old one or create a new one. If I create a new one the old should not be found
   * any more with the NFC or QR code or number."
   *
   * So this walks the whole way through the REAL route tree -- trashed hit, the create link, the
   * pre-filled tags, the POST, and Back to the lookup -- because every hop is somewhere a tag can
   * be dropped or a stale answer shown, and each one alone looks fine. The API's half is merged
   * (#106, `api/src/items/tags.rs::replace_tags`): the POST succeeds and the trashed holder
   * silently yields each tag the body names, which is what the handlers below imitate.
   */
  it('re-tags: after a new item takes the tags, the lookup never shows the old one', async () => {
    // An NFC id, a QR payload and a printed number, all on the item in the trash.
    const OLD_TAGS = ['nfc-04a1b2', LOOKUP_TAG, '0042']
    const trashed = item(1, {
      name: 'Old box',
      tags: OLD_TAGS,
      deleted_at: '2026-02-01T10:00:00Z',
    })
    const made = item(42, { name: 'New drill' })
    // Who holds each tag right now. A POST moves exactly the tags its body names, as the API does.
    const holders = new Map<string, ItemDto>(OLD_TAGS.map((t) => [t, trashed] as const))
    // Once the create has happened, every lookup answer is held until `release()`. That is the
    // window the reader actually sees on Back -- after the screen is up, before the refetch
    // lands -- and the one in which a cached body from before the create would be on screen.
    let created = false
    let release: () => void = () => undefined
    const answered = new Promise<void>((resolve) => {
      release = resolve
    })
    onTestFinished(() => release())
    const bodies: unknown[] = []
    server.use(
      http.get(`${base}/inventories/:inv/lookup/:tag`, async ({ params }) => {
        if (created) await answered
        const held = holders.get(params.tag as string)
        return held === undefined
          ? HttpResponse.json(envelope('not_found', 'no item holds that tag'), { status: 404 })
          : HttpResponse.json(held)
      }),
      http.post(`${base}/inventories/:inv/items`, async ({ request }) => {
        const body = (await request.json()) as { tags?: string[] }
        bodies.push(body)
        const now = { ...made, tags: body.tags ?? [] }
        for (const t of now.tags) holders.set(t, now)
        created = true
        return HttpResponse.json(now, { status: 201 })
      }),
      http.get(`${base}/inventories/:inv/items/:id`, () =>
        HttpResponse.json({ ...made, path: [] }),
      ),
    )
    const { router } = await mountAt(`/inv/${inventory.id}/lookup?tag=${LOOKUP_TAG}`)

    expect(await screen.findByText(/^In the trash since /)).toBeInTheDocument()
    await userEvent.click(screen.getByRole('link', { name: 'Create a new item on this tag' }))

    // The create screen opens holding every label the old item wore, the scanned one first.
    expect(await screen.findByRole('heading', { level: 1, name: /new item/i })).toBeInTheDocument()
    expect(router.state.location.search).toEqual({ tag: [LOOKUP_TAG, 'nfc-04a1b2', '0042'] })
    for (const t of OLD_TAGS) {
      expect(screen.getByRole('button', { name: `Remove tag ${t}` })).toBeInTheDocument()
    }

    await userEvent.type(screen.getByLabelText(/^name$/i), 'New drill')
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ name: 'New drill', tags: [LOOKUP_TAG, 'nfc-04a1b2', '0042'] })
    await vi.waitFor(() =>
      expect(router.state.location.pathname).toBe(`/inv/${inventory.id}/items/${made.id}`),
    )

    // Back, to the lookup the reader came from, with its answer still on the way. Nothing may say
    // the tag is on the item in the trash: the body cached before the create is exactly that
    // answer, and the owner's rule is that the tag does not give it any more.
    // The microtask flush is `mountAt`'s, for the same reason: the router starts the transition a
    // history change triggers one tick later, and that update belongs inside this act window.
    await act(async () => {
      router.history.back()
      await Promise.resolve()
    })
    expect(await screen.findByRole('heading', { level: 1, name: 'Look up' })).toBeInTheDocument()
    expect(router.state.location.search).toEqual({ tag: LOOKUP_TAG })
    expect(screen.queryByText(/^In the trash since /)).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Restore' })).not.toBeInTheDocument()
    expect(
      screen.queryByRole('link', { name: 'Create a new item on this tag' }),
    ).not.toBeInTheDocument()

    // And when the answer lands, the tag reaches the NEW item.
    release()
    expect(await screen.findByRole('link', { name: 'New drill' })).toBeInTheDocument()
    expect(screen.queryByText(/^In the trash since /)).not.toBeInTheDocument()
  })

  it('shows a viewer a trashed hit, and neither of the writes beside it', async () => {
    // Where the gate is set, not where it is read: `ScopedLookupPage` hands `caps.write` down
    // from the inventory the route resolved. `LookupView`'s own tests pass that boolean in by
    // hand, so a page handing down the wrong cap -- `caps.read`, which every member has --
    // passed every one of them.
    const viewer = { ...inventory, role: 'viewer' as const }
    server.use(
      http.get(`${base}/inventories`, () => HttpResponse.json([viewer])),
      http.get(`${base}/inventories/:inv`, () => HttpResponse.json(viewer)),
      http.get(`${base}/inventories/:inv/lookup/:tag`, () =>
        HttpResponse.json(item(1, { tags: [LOOKUP_TAG], deleted_at: '2026-02-01T10:00:00Z' })),
      ),
    )
    await mountAt(`/inv/${inventory.id}/lookup?tag=${LOOKUP_TAG}`)

    expect(await screen.findByText(/^In the trash since /)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Restore' })).not.toBeInTheDocument()
    expect(
      screen.queryByRole('link', { name: 'Create a new item on this tag' }),
    ).not.toBeInTheDocument()
  })

  it('renders the cross-inventory search at /scan for a reader with no inventory to land in', async () => {
    server.use(http.get(`${base}/inventories`, () => HttpResponse.json([])))
    await mountAt(`/scan?tag=${LOOKUP_TAG}`)

    expect(await screen.findByRole('heading', { level: 1, name: 'Look up' })).toBeInTheDocument()
    // Outside an inventory: no inventory nav at all, and the screen still works.
    expect(screen.queryByRole('navigation', { name: 'Inventory' })).not.toBeInTheDocument()
    expect(await screen.findByRole('list', { name: 'Matches' })).toBeInTheDocument()
  })

  /**
   * Review r2: with nothing remembered, /scan was a second Look up page without the scope switch
   * and the AI photo. It now lands in the reader's first inventory's Look up, the one page.
   * Mutation: restore `if (last === null) return` before the list is read -> the location stays
   * `/scan`.
   */
  it('sends /scan to the first inventory when none is remembered', async () => {
    window.localStorage.removeItem('taldro.lastInventory')
    const { router } = await mountAt(`/scan?tag=${LOOKUP_TAG}`)
    await vi.waitFor(() =>
      expect(router.state.location.pathname).toBe(`/inv/${inventory.id}/lookup`),
    )
    expect(router.state.location.search).toEqual({ tag: LOOKUP_TAG, all: true })
    expect(await screen.findByRole('radio', { name: 'All inventories' })).toBeChecked()
  })

  /**
   * Review r1, #8: Look up and Scan were one job on two screens. Look up has the switch, and
   * "All inventories" is the cross-inventory search, still beside this inventory's navigation.
   * Mutation: render `ScopedLookupPage`'s scoped view whatever `all` says -> no "Matches" list.
   */
  it('searches every inventory from Look up when All inventories is chosen', async () => {
    const { router } = await mountAt(`/inv/${inventory.id}/lookup?tag=${LOOKUP_TAG}`)

    await userEvent.click(await screen.findByRole('radio', { name: 'All inventories' }))

    await vi.waitFor(() =>
      expect(router.state.location.search).toEqual({ tag: LOOKUP_TAG, all: true }),
    )
    const matches = await screen.findByRole('list', { name: 'Matches' })
    expect(within(matches).getByText(`in ${inventory.name}`)).toBeInTheDocument()
    expect(screen.getByRole('navigation', { name: 'Inventory' })).toBeInTheDocument()
  })

  /**
   * An old `/scan` link lands in Look up's "All inventories" of the last inventory, with its tag.
   * Mutation: delete `scanRoute`'s `beforeLoad` -> the location stays `/scan`.
   */
  it('sends /scan to Look up, all inventories, in the last inventory', async () => {
    window.localStorage.setItem('taldro.lastInventory', inventory.id)
    try {
      const { router } = await mountAt(`/scan?tag=${LOOKUP_TAG}`)
      await vi.waitFor(() =>
        expect(router.state.location.pathname).toBe(`/inv/${inventory.id}/lookup`),
      )
      expect(router.state.location.search).toEqual({ tag: LOOKUP_TAG, all: true })
    } finally {
      window.localStorage.removeItem('taldro.lastInventory')
    }
  })
})

describe('find by photo, from Look up to the create form (#342)', () => {
  /**
   * The hand-off, end to end on the REAL route tree: a photograph on Look up, an answer, and
   * **Create it from this photo** landing on `/items/new` with the draft already in the form.
   *
   * This is the test that holds the wiring together -- the navigation's `state`, the create
   * route reading it, and `NewPage` applying it -- none of which a component test can see. And
   * it counts the AI calls across the whole flow: ONE, the find, because the draft came back
   * with the answer (MF9). The create form is mounted with the automatic draft switch in its
   * default state and a photo attached, which is exactly the shape that would spend a second
   * action if the form drafted on arrival.
   */
  it('carries the draft to the create form and spends one AI action in all', async () => {
    let finds = 0
    let drafts = 0
    server.use(
      http.get(`${base}/server`, () => HttpResponse.json(serverWithAi({ drafts: true }))),
      http.post(`${base}/inventories/:inv/ai/find`, () => {
        finds += 1
        return HttpResponse.json(
          findAnswer({ candidates: [], draft: { name: 'Espressomaschine' } }),
        )
      }),
      http.post(`${base}/inventories/:inv/ai/draft`, () => {
        drafts += 1
        return HttpResponse.json(aiDraft)
      }),
    )
    vi.spyOn(imageWrite, 'toImageWrite').mockResolvedValue({ base64: 'QUJD', mime: 'image/jpeg' })
    onTestFinished(() => {
      dropPhoto()
    })

    const { router } = await mountAt(`/inv/${inventory.id}/lookup`)

    await userEvent.click(await screen.findByRole('button', { name: FIND_OPTION }))
    await userEvent.upload(
      screen.getByLabelText(/add a photo/i),
      new File([new Uint8Array([9, 9, 9])], 'photo.jpg', { type: 'image/jpeg' }),
    )
    await userEvent.click(screen.getByRole('button', { name: FIND_OPTION }))
    expect(await screen.findByText(FIND_NONE_TITLE)).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: FIND_CREATE }))

    expect(await screen.findByRole('heading', { level: 1, name: 'New item' })).toBeInTheDocument()
    expect(router.state.location.pathname).toBe(`/inv/${inventory.id}/items/new`)
    expect(await screen.findByLabelText(/^name$/i)).toHaveValue('Espressomaschine')
    expect(screen.getAllByText(DRAFTED).length).toBeGreaterThan(0)
    expect(screen.getByRole('button', { name: /remove the photo/i })).toBeInTheDocument()

    expect(finds).toBe(1)
    expect(drafts).toBe(0)
    // The draft is prose and travels in the router's state; the URL stays a URL somebody could
    // read out, and the photograph is in neither.
    expect(router.state.location.search).toEqual({})
    expect(JSON.stringify(router.state.location.state)).not.toContain('QUJD')
  })
})
