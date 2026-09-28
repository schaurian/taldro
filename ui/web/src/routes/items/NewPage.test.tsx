import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { afterEach, describe, expect, it, vi } from 'vitest'

import {
  DRAFTED,
  DRAFT_ACTION,
  SECTION_DETAILS,
  SECTION_PHOTO,
  SECTION_WHAT,
  SECTION_WHERE,
  draftedClear,
} from '@/ai/copy'
import { dropPhoto, handPhoto } from '@/ai/photoHandoff'
import { InventoryContext, caps } from '@/api/roles'
import type { ImageWrite, InventorySummary } from '@/api/types'
import * as imageWrite from '@/lib/imageWrite'
import { actionsLeft, noActionsLeft } from '@/plan/copy'
import { NewPage } from '@/routes/items/NewPage'
import { PLACEMENT_DEBOUNCE_MS } from '@/routes/items/place'
import { PLACE_CHANGE, PLACE_TOP } from '@/routes/items/placeCopy'
import {
  aiDraft,
  allowance,
  envelope,
  inventory,
  item,
  LOOKUP_TAG,
  myAi,
  placementAnswer,
  placementBox,
  serverWithAi,
  soon,
} from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

const MADE = item(999)
const PARENT = '33333333-3333-7333-8333-000000000042'

function mount(node: ReactNode, inv: InventorySummary = inventory) {
  return renderWithRouter(
    <InventoryContext.Provider value={{ inventory: inv, caps: caps(inv.role) }}>
      {node}
    </InventoryContext.Provider>,
  )
}

/** Records every POST body and answers the way `create_item` does: 201 with the new item. */
function postRecorder(bodies: unknown[]) {
  return http.post(`${base}/inventories/:inv/items`, async ({ request }) => {
    const body = await request.json()
    bodies.push(body)
    return HttpResponse.json({ ...MADE, ...(body as object) }, { status: 201 })
  })
}

afterEach(() => {
  dropPhoto()
})

describe('NewPage', () => {
  it('gives a viewer the empty state rather than a form that 403s', async () => {
    const bodies: unknown[] = []
    server.use(postRecorder(bodies))
    await mount(<NewPage tags={['shelf-b-3']} />, { ...inventory, role: 'viewer' })

    expect(await screen.findByText('Viewer in this inventory')).toBeInTheDocument()
    expect(screen.queryByLabelText(/^name$/i)).toBeNull()
    expect(screen.queryByRole('button', { name: /create item/i })).toBeNull()
    expect(bodies).toEqual([])
  })

  it('creates with only a name when nothing else was touched', async () => {
    // Absent means the API's documented default for every one of these, so sending
    // `description: ""`, `quantity: 1`, `[]` and `{}` would be noise on every create.
    const bodies: unknown[] = []
    server.use(postRecorder(bodies))
    await mount(<NewPage />)

    await userEvent.type(screen.getByLabelText(/^name$/i), 'Drill')
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ name: 'Drill' })
  })

  it('sends parent_id when the create screen was opened inside something', async () => {
    const bodies: unknown[] = []
    server.use(postRecorder(bodies))
    await mount(<NewPage parent={PARENT} />)

    await userEvent.type(screen.getByLabelText(/^name$/i), 'Drill')
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ name: 'Drill', parent_id: PARENT })
  })

  it('sends no parent_id at all for ?parent=root', async () => {
    // `root` is the list screen's word for "no parent"; on POST that is an absent key, never a
    // null and never the literal string.
    const bodies: unknown[] = []
    server.use(postRecorder(bodies))
    await mount(<NewPage parent="root" />)

    await userEvent.type(screen.getByLabelText(/^name$/i), 'Drill')
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ name: 'Drill' })
    expect(JSON.stringify(bodies[0])).not.toContain('parent_id')
  })

  /**
   * What the lookup screen sends (`?tag=`): the scanned label when nothing here carries it, or
   * every tag a trashed item holds -- its NFC id, QR payload and printed number. Pre-filled
   * rather than sent invisibly: each lands in the tag editor as a removable badge, so the reader
   * sees which labels they are about to bind.
   */
  const OLD_TAGS = [LOOKUP_TAG, 'nfc-04a1b2', '0042']

  it('starts with every tag the lookup screen sent, and creates the item holding them', async () => {
    const bodies: unknown[] = []
    server.use(postRecorder(bodies))
    await mount(<NewPage tags={OLD_TAGS} />)

    for (const t of OLD_TAGS) {
      expect(screen.getByRole('button', { name: `Remove tag ${t}` })).toBeInTheDocument()
    }
    await userEvent.type(screen.getByLabelText(/^name$/i), 'Drill')
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    // The whole point: the POST carries all of them. A trashed holder yields each server-side,
    // so this one request is what makes every label of the old item reach the new one.
    expect(bodies[0]).toEqual({ name: 'Drill', tags: OLD_TAGS })
  })

  it('posts only the carried tags left after one is taken off', async () => {
    // The printed number was on the old box, not on the new one: a label that is not being
    // reused comes off before Create, and the old item keeps it in the trash.
    const bodies: unknown[] = []
    server.use(postRecorder(bodies))
    await mount(<NewPage tags={OLD_TAGS} />)

    await userEvent.click(screen.getByRole('button', { name: 'Remove tag 0042' }))
    await userEvent.type(screen.getByLabelText(/^name$/i), 'Drill')
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ name: 'Drill', tags: [LOOKUP_TAG, 'nfc-04a1b2'] })
  })

  it('sends what was typed, and nothing that was not', async () => {
    const bodies: unknown[] = []
    server.use(postRecorder(bodies))
    await mount(<NewPage />)

    await userEvent.type(screen.getByLabelText(/^name$/i), 'Drill')
    await userEvent.type(screen.getByLabelText(/^tag$/i), 'shed-1')
    await userEvent.click(screen.getByRole('button', { name: /^add$/i }))
    await userEvent.type(screen.getByLabelText(/new property name/i), 'colour')
    await userEvent.type(screen.getByLabelText(/new property value/i), 'blue')
    await userEvent.click(screen.getByRole('button', { name: 'Add detail' }))
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({
      name: 'Drill',
      tags: ['shed-1'],
      properties: { colour: 'blue' },
    })
  })

  it('lands on the new item and replaces the create screen in the history', async () => {
    // `replace`, so Back from the item that was just made goes where the user came from rather
    // than to an empty create form that would make a second item if it were submitted again.
    const { router } = await mount(<NewPage />)
    const before = router.history.length

    await userEvent.type(screen.getByLabelText(/^name$/i), 'Drill')
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))

    await vi.waitFor(() =>
      expect(router.state.location.pathname).toBe(`/inv/${inventory.id}/items/${MADE.id}`),
    )
    expect(router.history.length).toBe(before)
  })

  it('will not submit a blank name', async () => {
    await mount(<NewPage />)
    expect(screen.getByRole('button', { name: /create item/i })).toBeDisabled()
    await userEvent.type(screen.getByLabelText(/^name$/i), '   ')
    expect(screen.getByRole('button', { name: /create item/i })).toBeDisabled()
  })

  // --- task 07: the photo, where removing a not-yet-chosen one is absent, never null ---

  /** What `toImageWrite` answers once the browser has resized the file. */
  const PHOTO: ImageWrite = { base64: 'QUJD', mime: 'image/jpeg' }

  function pickable(): File {
    return new File([new Uint8Array([9, 9, 9])], 'photo.jpg', { type: 'image/jpeg' })
  }

  it('creates with the photo the browser resized', async () => {
    vi.spyOn(imageWrite, 'toImageWrite').mockResolvedValue(PHOTO)
    const bodies: unknown[] = []
    server.use(postRecorder(bodies))
    await mount(<NewPage />)

    await userEvent.type(screen.getByLabelText(/^name$/i), 'Drill')
    await userEvent.upload(screen.getByLabelText(/add a photo/i), pickable())
    await screen.findByRole('button', { name: /remove the photo/i })
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ name: 'Drill', image: PHOTO })
  })

  it('sends no image key at all when a picked photo is removed before Create', async () => {
    // `buildCreateItem` has nothing to remove, so absent says what is meant and `null` would be
    // a key the API reads as "no image" -- harmless but wrong. The edit form sends the null.
    vi.spyOn(imageWrite, 'toImageWrite').mockResolvedValue(PHOTO)
    const bodies: unknown[] = []
    server.use(postRecorder(bodies))
    await mount(<NewPage />)

    await userEvent.type(screen.getByLabelText(/^name$/i), 'Drill')
    await userEvent.upload(screen.getByLabelText(/add a photo/i), pickable())
    await userEvent.click(await screen.findByRole('button', { name: /remove the photo/i }))
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ name: 'Drill' })
    expect(JSON.stringify(bodies[0])).not.toContain('image')
  })

  it('binds a validation_failed on name to the input rather than to a banner', async () => {
    server.use(
      http.post(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json(
          envelope('validation_failed', 'check the fields', [
            { field: 'name', message: 'must be 1 to 200 characters' },
          ]),
          { status: 422 },
        ),
      ),
    )
    await mount(<NewPage />)

    await userEvent.type(screen.getByLabelText(/^name$/i), 'Drill')
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))

    expect(await screen.findByText(/1 to 200/)).toBeInTheDocument()
    expect(screen.getByLabelText(/^name$/i)).toHaveAttribute('aria-invalid', 'true')
    expect(screen.queryByText('check the fields')).not.toBeInTheDocument()
  })

  // --- the number, which an empty box answers differently per inventory ---

  it('says an empty box gets the next number where the inventory numbers automatically', async () => {
    await mount(<NewPage />)
    expect(screen.getByText('Next: 000-042')).toBeInTheDocument()
    expect(screen.queryByText('No number unless you give one')).not.toBeInTheDocument()

    // And says nothing once a number is in the box: neither sentence is true of a filled field,
    // and "gets the next number automatically" under a number somebody just typed is a lie.
    await userEvent.type(screen.getByLabelText(/^number$/i), '000-042')
    expect(screen.queryByText('Next: 000-042')).not.toBeInTheDocument()
  })

  it('says no number will be given where the inventory numbers nothing', async () => {
    await mount(<NewPage />, { ...inventory, numbering: 'off' })
    expect(screen.getByText('No number unless you give one')).toBeInTheDocument()
    expect(screen.queryByText('Next: 000-042')).not.toBeInTheDocument()
  })

  it('treats an inventory that has said nothing about numbering as numbering automatically', async () => {
    // `numbering` is `required: false` in the document for fixture reasons and the API always
    // sends it, so an absent one is a gap, not a state -- and a gap falls back to the API's own
    // default, `auto`. Reading `undefined` as "off" would promise no number over an API that is
    // numbering every item it is given.
    const silent: InventorySummary = { ...inventory }
    delete silent.numbering
    await mount(<NewPage />, silent)
    expect(screen.getByText('Next: 000-042')).toBeInTheDocument()
  })

  it('sends no number key at all when the box is blank', async () => {
    // Absent is what asks the counter for the next one; `number: null` would be "no number",
    // which is the opposite of what a blank box means in an auto-numbering inventory.
    const bodies: unknown[] = []
    server.use(postRecorder(bodies))
    await mount(<NewPage />)

    await userEvent.type(screen.getByLabelText(/^name$/i), 'Drill')
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ name: 'Drill' })
    expect(JSON.stringify(bodies[0])).not.toContain('number')
  })

  it('creates with the number it was given, trimmed', async () => {
    const bodies: unknown[] = []
    server.use(postRecorder(bodies))
    await mount(<NewPage />)

    await userEvent.type(screen.getByLabelText(/^name$/i), 'Drill')
    await userEvent.type(screen.getByLabelText(/^number$/i), '  000-042  ')
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ name: 'Drill', number: '000-042' })
  })

  it('caps the number at the 64 characters the API accepts', async () => {
    await mount(<NewPage />)
    expect(screen.getByLabelText(/^number$/i)).toHaveAttribute('maxlength', '64')
  })

  it('starts from the number the lookup screen handed it', async () => {
    // `/items/new?number=000-042`, which is how a retired number that the inventory now reuses
    // gets onto a new item without anybody retyping the label.
    const bodies: unknown[] = []
    server.use(postRecorder(bodies))
    await mount(<NewPage number="000-042" />)

    expect(screen.getByLabelText(/^number$/i)).toHaveValue('000-042')
    await userEvent.type(screen.getByLabelText(/^name$/i), 'Drill')
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ name: 'Drill', number: '000-042' })
  })

  // --- AI slice 1: draft an item from its photo ---

  function withAi(over: Parameters<typeof serverWithAi>[0] = {}) {
    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverWithAi(over))))
  }

  /** Picks a photo, with `toImageWrite` stubbed, and waits for the picker to show it. */
  async function pickPhoto(): Promise<void> {
    vi.spyOn(imageWrite, 'toImageWrite').mockResolvedValue(PHOTO)
    await userEvent.upload(screen.getByLabelText(/add a photo/i), pickable())
    await screen.findByRole('button', { name: /remove the photo/i })
  }

  /**
   * The rule, on the screen that has the most to gain from breaking it: a server with no
   * provider gets no button, no progress line, no counter -- and, because there is no automatic
   * draft either, no request.
   * Mutation: render `<AiAction>` without the `canDraft` guard -> the `queryByRole` fails.
   */
  it('shows nothing about AI, and asks nothing, on a server with no AI', async () => {
    let drafts = 0
    server.use(
      http.post(`${base}/inventories/:inv/ai/draft`, () => {
        drafts += 1
        return HttpResponse.json(aiDraft)
      }),
    )
    await mount(<NewPage />)
    await pickPhoto()

    expect(screen.queryByRole('button', { name: DRAFT_ACTION })).not.toBeInTheDocument()
    expect(screen.queryByText('Drafting from the photo…')).not.toBeInTheDocument()
    expect(screen.queryByText(/free AI action/i)).not.toBeInTheDocument()
    expect(drafts).toBe(0)
  })

  /**
   * A viewer cannot create an item at all, so a viewer is never offered an AI action on the
   * form. Role gating hides; it never disables.
   * Mutation: drop the `caps.write` early return in `NewPage` and `caps.write` from the draft guard
   * -> the `queryByRole` fails.
   */
  it('never offers the action to a viewer', async () => {
    withAi()
    await renderWithRouter(
      <InventoryContext.Provider value={{ inventory, caps: caps('viewer') }}>
        <NewPage />
      </InventoryContext.Provider>,
    )
    // A viewer gets the screen's own empty state, and so no form and no draft action on it.
    await screen.findByText('Viewer in this inventory')
    expect(screen.queryByRole('button', { name: DRAFT_ACTION })).not.toBeInTheDocument()
  })

  /**
   * The automatic draft: a photo picked for a new item, the switch on (its default), and the
   * form fills. Every drafted field says so, in its own accessible description -- not in a
   * colour, not in a tooltip.
   * Mutation: in `NewPage`, call `applyDraft` but keep `marks` empty -> the
   * `toHaveAccessibleDescription('drafted')` assertion on the name fails.
   */
  it('drafts from the photo by itself and marks every field it filled', async () => {
    withAi()
    await mount(<NewPage />)
    await pickPhoto()

    expect(await screen.findByDisplayValue('Cordless drill')).toBeInTheDocument()
    expect(screen.getByLabelText(/^name$/i)).toHaveAccessibleDescription(/^drafted\b/)
    expect(screen.getByLabelText(/^description$/i)).toHaveAccessibleDescription(/^drafted\b/)
    expect(screen.getByLabelText('Value of brand')).toHaveAccessibleDescription('drafted')
    expect(screen.getByLabelText('Value of serial')).toHaveAccessibleDescription('drafted')
    // Never a location, never a quantity, never a number.
    expect(screen.getByLabelText(/^quantity$/i)).toHaveValue(1)
    expect(screen.getByLabelText(/^number$/i)).toHaveValue('')
  })

  /**
   * Editing clears the mark of the field that was edited and of no other. This is what makes
   * "drafted" mean "nobody has read this yet".
   * Mutation: stop calling `edited` in `update` -> the first assertion fails.
   */
  it('clears the mark of a field as soon as it is edited', async () => {
    withAi()
    await mount(<NewPage />)
    await pickPhoto()
    await screen.findByDisplayValue('Cordless drill')

    await userEvent.type(screen.getByLabelText(/^name$/i), '!')
    expect(screen.getByLabelText(/^name$/i)).toHaveAccessibleDescription('')
    expect(screen.getByLabelText(/^description$/i)).toHaveAccessibleDescription(/^drafted\b/)
  })

  /**
   * Saving is the confirmation, and nothing is saved unsaid: what the POST carries is exactly
   * what was on screen, the accepted tag included and the unaccepted ones absent.
   * Mutation: apply `draft.tags` to the form in `applyDraft` -> the `tags` assertion fails
   * because 'tool' rides along unasked.
   */
  it('offers the suggested tags and sends only the one that was accepted', async () => {
    withAi()
    const bodies: unknown[] = []
    server.use(postRecorder(bodies))
    await mount(<NewPage />)
    await pickPhoto()
    await screen.findByDisplayValue('Cordless drill')

    expect(screen.getByRole('button', { name: 'Add tag tool' })).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Add tag power' }))
    expect(screen.getByRole('button', { name: 'Remove tag power' })).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))

    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    const body = bodies[0] as { tags?: string[]; properties?: Record<string, string> }
    expect(body.tags).toEqual(['power'])
    expect(body.properties).toEqual({
      brand: 'Bosch',
      colour: 'blue',
      material: 'plastic',
      model: 'GSB 18',
      size: '18V',
      serial: 'SN-4711',
    })
  })

  /**
   * The form stays usable and the photo is kept. That is the whole failure contract: the person
   * types the item in and presses Create, and the photograph they took is still attached.
   * Mutation: clear `form.image` in the mutation's `onError` -> the `image` assertion fails.
   */
  it('keeps the photo and the form when the draft fails', async () => {
    withAi()
    const bodies: unknown[] = []
    server.use(
      postRecorder(bodies),
      http.post(`${base}/inventories/:inv/ai/draft`, () =>
        HttpResponse.json(envelope('bad_gateway', 'upstream', { reason: 'ai_provider' }), {
          status: 502,
        }),
      ),
    )
    await mount(<NewPage />)
    await pickPhoto()

    expect(await screen.findByRole('alert')).toHaveTextContent('No draft this time')
    expect(screen.getByRole('button', { name: /remove the photo/i })).toBeInTheDocument()

    await userEvent.type(screen.getByLabelText(/^name$/i), 'Drill')
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))
    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ name: 'Drill', image: PHOTO })
  })

  /**
   * The two refusals somebody can act on, each from the server, each in its own sentence.
   * Mutation: render `DRAFT_FAILED` for every error -> the first assertion fails.
   */
  it('says what to do about an exhausted allowance and an unconfirmed address', async () => {
    withAi()
    server.use(
      http.post(`${base}/inventories/:inv/ai/draft`, () =>
        HttpResponse.json(envelope('forbidden', 'no', { reason: 'ai_allowance_used' }), {
          status: 403,
        }),
      ),
    )
    const first = await mount(<NewPage />)
    await pickPhoto()
    expect(await screen.findByRole('alert')).toHaveTextContent('Your free AI actions are used up.')
    first.unmount()

    server.use(
      http.post(`${base}/inventories/:inv/ai/draft`, () =>
        HttpResponse.json(envelope('forbidden', 'no', { reason: 'email_unverified' }), {
          status: 403,
        }),
      ),
    )
    await mount(<NewPage />)
    await pickPhoto()
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Confirm your email address to use AI.',
    )
  })

  /**
   * The counter is beside the action and falls after the draft, because the mutation re-reads
   * it. This is the one assertion that proves the refetch reaches the screen.
   * Mutation: drop `onSettled` from `useDraftFromPhoto` -> the "2 free AI actions left"
   * assertion times out on "3 free AI actions left" still being shown.
   */
  it('counts the free drafts down beside the action', async () => {
    withAi()
    let left = 3
    server.use(
      http.get(`${base}/me/ai`, () =>
        HttpResponse.json(myAi({ access: 'taste', taste_remaining: left })),
      ),
      http.post(`${base}/inventories/:inv/ai/draft`, () => {
        left -= 1
        return HttpResponse.json(aiDraft)
      }),
    )
    await mount(<NewPage />)
    expect(await screen.findByText('3 free AI actions left')).toBeInTheDocument()
    await pickPhoto()
    expect(await screen.findByText('2 free AI actions left')).toBeInTheDocument()
  })

  /**
   * The switch off means the photo drafts nothing by itself, and the button is still there --
   * which is the whole point of having both. Pressing it drafts once.
   * Mutation: ignore `autoDraft` and always fire -> the `drafts` assertion after the upload
   * reads 1, not 0.
   */
  it('drafts nothing by itself when the switch is off, and once when asked', async () => {
    withAi()
    window.localStorage.setItem('taldro.autoDraft', 'off')
    let drafts = 0
    server.use(
      http.post(`${base}/inventories/:inv/ai/draft`, () => {
        drafts += 1
        return HttpResponse.json(aiDraft)
      }),
    )
    await mount(<NewPage />)
    await pickPhoto()
    await screen.findByRole('button', { name: DRAFT_ACTION })
    expect(drafts).toBe(0)
    expect(screen.getByLabelText(/^name$/i)).toHaveValue('')

    await userEvent.click(screen.getByRole('button', { name: DRAFT_ACTION }))
    expect(await screen.findByDisplayValue('Cordless drill')).toBeInTheDocument()
    expect(drafts).toBe(1)
    window.localStorage.clear()
  })

  /**
   * **MUST-RUN mutation MC1.** The item limit is answered where the create is, as an
   * explanation with the way to the plan, in the plan's words -- never the API's message and
   * never a toast (spec, *Clients*). Every form in the app reaches it through `ErrorBanner`,
   * which is why this one test is the must-run.
   * Mutation: in `ErrorBanner`, `const plan: string | null = null` instead of
   * `planRefusalLine(e, planContext)` -> the banner prints "the plan’s item limit is reached"
   * and the first `toHaveTextContent` fails. Nothing else on this screen words a 403: the create
   * form passes every non-field failure straight to `ErrorBanner`.
   */
  it('explains the item limit where the create is, with a way to the plan', async () => {
    server.use(
      http.post(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json(
          envelope('forbidden', 'the plan’s item limit is reached', {
            reason: 'plan_items_exceeded',
            limit: 2000,
            used: 2000,
          }),
          { status: 403 },
        ),
      ),
    )
    await mount(<NewPage />)
    await userEvent.type(screen.getByLabelText(/^name$/i), 'Drill')
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))

    const notice = await screen.findByRole('alert')
    expect(notice).toHaveTextContent(
      'No room for more items: the plan covering this inventory allows 2 000, and all of them are in use. Deleting items and emptying the trash makes room.',
    )
    expect(within(notice).getByRole('link', { name: 'See your plan' })).toHaveAttribute(
      'href',
      '/account/plan',
    )
    expect(notice).not.toHaveTextContent('the plan’s item limit is reached')
  })

  /**
   * A draft is charged to the plan covering THIS inventory, which may be somebody else's; the
   * count beside **AI draft from photo** is that plan's, not the account's taste -- the ask page's
   * MC3, on the create form.
   * Mutation: `useMyAi(ai.drafts)` in `NewPage` (no `inv`) -> the bare `/me/ai` answers the
   * taste, "25 free AI actions left" is drawn, and `findByText(actionsLeft(7, resets))` times out.
   */
  it('counts what the plan covering this inventory has left beside the draft', async () => {
    withAi()
    const resets = soon(20)
    server.use(
      http.get(`${base}/me/ai`, ({ request }) =>
        new URL(request.url).searchParams.get('inventory') === inventory.id
          ? HttpResponse.json(
              myAi({
                access: 'taste',
                taste_remaining: null,
                plan: 'teams',
                plan_status: 'active',
                allowance: allowance({ remaining: 7, resets_at: resets }),
              }),
            )
          : HttpResponse.json(myAi({ access: 'taste', taste_remaining: 25 })),
      ),
    )
    await mount(<NewPage />)
    expect(await screen.findByText(actionsLeft(7, resets))).toBeInTheDocument()
    expect(screen.queryByText('25 free AI actions left')).not.toBeInTheDocument()
  })

  /**
   * Spent is a pause, not an error: the line stands where the counter stood, the automatic
   * draft does not fire, and the button is not offered -- the request could only 403.
   * Mutation: `if (canDraft && autoDraft)` without `!counter.exhausted` -> `drafts` reads 1.
   */
  it('drafts nothing and says until when once the plan’s actions are spent', async () => {
    withAi()
    const resets = soon(20)
    let drafts = 0
    server.use(
      http.get(`${base}/me/ai`, () =>
        HttpResponse.json(
          myAi({
            access: 'taste',
            taste_remaining: null,
            plan: 'teams',
            plan_status: 'active',
            allowance: allowance({ remaining: 0, resets_at: resets }),
          }),
        ),
      ),
      http.post(`${base}/inventories/:inv/ai/draft`, () => {
        drafts += 1
        return HttpResponse.json(aiDraft)
      }),
    )
    await mount(<NewPage />)
    expect(await screen.findByText(noActionsLeft(resets))).toBeInTheDocument()
    await pickPhoto()
    expect(screen.getByRole('button', { name: DRAFT_ACTION })).toBeDisabled()
    expect(drafts).toBe(0)
  })

  /**
   * The other half of **Create it from this photo** (#342): the form has to APPLY what it was
   * handed, marks and all, and it must not draft again on arrival even though a photo is
   * present and the automatic switch is on.
   *
   * Mutation: apply the handed draft without `applyDraft` -- set `name` and `description`
   * straight onto the form -- and the `DRAFTED` assertion fails while the values still arrive.
   * A second mutation, dropping the effect entirely, fails the name assertion.
   */
  it('opens prefilled from a find, and drafts nothing on arrival', async () => {
    withAi()
    let drafts = 0
    server.use(
      http.post(`${base}/inventories/:inv/ai/draft`, () => {
        drafts += 1
        return HttpResponse.json(aiDraft)
      }),
    )
    handPhoto(inventory.id, PHOTO)
    await mount(
      <NewPage
        draft={{
          ...aiDraft,
          name: 'Espressomaschine',
          description: 'A black espresso machine.',
          properties: { colour: 'black' },
        }}
      />,
    )

    expect(await screen.findByLabelText(/^name$/i)).toHaveValue('Espressomaschine')
    expect(screen.getByLabelText(/^description$/i)).toHaveValue('A black espresso machine.')
    // The marks came with it, so every drafted value is a chip that is its own undo -- the same
    // form a draft made here produces, because it is the same `applyDraft`.
    expect(screen.getAllByText(DRAFTED).length).toBeGreaterThan(0)
    expect(screen.getByRole('button', { name: draftedClear('Name') })).toBeInTheDocument()
    // The photograph came with it too, in memory (`ai/photoHandoff.ts`), so the item that is
    // created from this form carries the picture the find was made from.
    expect(screen.getByRole('button', { name: /remove the photo/i })).toBeInTheDocument()
    // And nothing was asked of the provider a second time: the draft was already paid for.
    expect(drafts).toBe(0)
  })

  /**
   * Once. A second apply -- a re-render, a `setState` elsewhere, StrictMode's double
   * invocation -- would put the model's words back over whatever the person has since typed.
   */
  it('applies a handed draft once, and never over an edit', async () => {
    withAi()
    await mount(<NewPage draft={{ ...aiDraft, name: 'Espressomaschine' }} />)

    const name = await screen.findByLabelText(/^name$/i)
    expect(name).toHaveValue('Espressomaschine')
    await userEvent.clear(name)
    await userEvent.type(name, 'Siebtraeger')
    expect(screen.getByLabelText(/^name$/i)).toHaveValue('Siebtraeger')
    // The mark went with the edit, which is `edited`'s rule and the reason the value stays.
    expect(screen.queryByRole('button', { name: draftedClear('Name') })).not.toBeInTheDocument()
  })

  /**
   * **MUST-RUN mutation MD1.** The rule the chip exists for, end to end on the real form.
   *
   * A chip that took the MARK off and left the model's words in the field would be the worst of
   * both: the person believes they rejected the draft, the form still holds it, and a press of
   * **Create item** saves a name nobody wrote. Slice 1 could not have this defect because there
   * was no undo at all; this PR adds one, so this is the test that comes with it.
   * Mutation (MD1): in `clearDrafted`, `const form = s.form` -> the `toHaveValue('')` assertion
   * fails on 'Cordless drill' while the `queryByRole` one still passes.
   *
   * Why nothing else keeps that assertion true: the chip's visibility is driven by `marks`,
   * which `cleared` still updates, so "the chip is gone" stays green on its own -- which is
   * exactly why the value is asserted first and separately. The handler still type-checks with
   * one statement, no other test reads a field's value after a dismiss, and nothing is submitted
   * here, so no request-body assertion covers it either.
   */
  it('dismissing a drafted chip clears the field it filled', async () => {
    withAi()
    await mount(<NewPage />)
    await pickPhoto()

    expect(await screen.findByDisplayValue('Cordless drill')).toBeInTheDocument()
    expect(screen.getAllByText(DRAFTED).length).toBeGreaterThan(0)

    await userEvent.click(screen.getByRole('button', { name: draftedClear('Name') }))

    expect(screen.getByLabelText(/^name$/i)).toHaveValue('')
    expect(screen.queryByRole('button', { name: draftedClear('Name') })).not.toBeInTheDocument()
    // The description was drafted too and is untouched: one chip clears one field.
    expect(screen.getByLabelText(/^description$/i)).toHaveValue(aiDraft.description)
    expect(screen.getByRole('button', { name: draftedClear('Description') })).toBeInTheDocument()
  })

  /**
   * Each dismiss is named after its own field, so a form holding four of them is four choices a
   * screen reader can tell apart rather than four controls all called "Clear".
   * Mutation: give the chip a constant `aria-label` -> both names below fail.
   */
  it('names each drafted field’s dismiss after that field', async () => {
    withAi()
    await mount(<NewPage />)
    await pickPhoto()
    await screen.findByDisplayValue('Cordless drill')

    expect(screen.getByRole('button', { name: 'Clear the drafted Name' })).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: 'Clear the drafted Description' }),
    ).toBeInTheDocument()
  })

  const settle = () => new Promise((r) => setTimeout(r, PLACEMENT_DEBOUNCE_MS + 400))

  /**
   * The owner's ruling: the place is pre-filled, and saving without touching it files the item
   * there. Mutation (MW3): submit `form.parentId` instead of `place.parentId` -> no `parent_id`.
   */
  it('files the item where its likes live when nothing was touched', async () => {
    const bodies: unknown[] = []
    server.use(
      postRecorder(bodies),
      http.post(`${base}/inventories/:inv/placement`, () => HttpResponse.json(placementAnswer())),
    )
    await mount(<NewPage />)
    await userEvent.type(screen.getByLabelText(/^name$/i), 'HDMI cable')
    await screen.findByText('Video cables', undefined, { timeout: 3000 })
    expect(screen.getByTestId('new.placeReason')).toHaveTextContent(
      '7 of the 8 things most like this are in it',
    )
    expect(screen.getByTestId('new.place')).toHaveTextContent('Garage')
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))
    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toMatchObject({ name: 'HDMI cable', parent_id: placementBox().id })
  })

  /**
   * Until the API half lands the route answers 501 (the contract), and an older server 404s:
   * both are "no suggestion". The row still draws Top level, says no reason, and the item is
   * created at the top level -- the form as it was before #374.
   */
  it('reads a refusal as no suggestion and keeps Top level', async () => {
    const bodies: unknown[] = []
    let asked = 0
    server.use(
      postRecorder(bodies),
      http.post(`${base}/inventories/:inv/placement`, () => {
        asked += 1
        return HttpResponse.json(envelope('not_implemented', 'not implemented'), { status: 501 })
      }),
    )
    await mount(<NewPage />)
    await userEvent.type(screen.getByLabelText(/^name$/i), 'HDMI cable')
    await vi.waitFor(() => expect(asked).toBe(1), { timeout: 3000 })
    await settle()
    expect(asked).toBe(1)
    expect(within(screen.getByTestId('new.place')).getByText(PLACE_TOP)).toBeInTheDocument()
    expect(screen.queryByTestId('new.placeReason')).toBeNull()
    expect(screen.queryByRole('alert')).toBeNull()
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))
    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).not.toHaveProperty('parent_id')
  })

  /** The wiring of MW1: opened inside a box, the form draws no row and asks nothing. */
  it('asks nothing when opened inside a box, and keeps that box', async () => {
    const bodies: unknown[] = []
    let asked = 0
    server.use(
      postRecorder(bodies),
      http.post(`${base}/inventories/:inv/placement`, () => {
        asked += 1
        return HttpResponse.json(placementAnswer())
      }),
    )
    await mount(<NewPage parent={PARENT} />)
    expect(screen.queryByTestId('new.place')).toBeNull()
    await userEvent.type(screen.getByLabelText(/^name$/i), 'HDMI cable')
    await settle()
    expect(asked).toBe(0)
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))
    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toMatchObject({ parent_id: PARENT })
  })

  /** The wiring of MW2: after a pick, more typing asks nothing and moves nothing. */
  it('a place picked in the form stays picked', async () => {
    const bodies: unknown[] = []
    let asked = 0
    server.use(
      postRecorder(bodies),
      http.post(`${base}/inventories/:inv/placement`, () => {
        asked += 1
        return HttpResponse.json(placementAnswer())
      }),
    )
    await mount(<NewPage />)
    await userEvent.type(screen.getByLabelText(/^name$/i), 'HDMI')
    await screen.findByText('Video cables', undefined, { timeout: 3000 })
    await userEvent.click(
      within(screen.getByTestId('new.place')).getByRole('button', { name: PLACE_CHANGE }),
    )
    const dialog = await screen.findByRole('dialog')
    await userEvent.click(within(dialog).getByText(PLACE_TOP))
    await userEvent.click(within(dialog).getByRole('button', { name: /^put it here/i }))
    await userEvent.type(screen.getByLabelText(/^name$/i), ' cable')
    await settle()
    expect(asked).toBe(1)
    expect(within(screen.getByTestId('new.place')).getByText(PLACE_TOP)).toBeInTheDocument()
    expect(screen.queryByTestId('new.placeReason')).toBeNull()
    await userEvent.click(screen.getByRole('button', { name: /create item/i }))
    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).not.toHaveProperty('parent_id')
  })
})

describe('the shape of the form', () => {
  /**
   * The form's four sections, so one that disappears in a refactor is a red test rather than a
   * screenshot somebody has to notice. `level: 2` as well as the name: the page has one `h1`
   * (the item being created) and these sit under it, which is the outline a screen reader reads
   * the form by.
   * Mutation: render a section's title as `<Text fw={650}>` instead of `<Title order={2}>` ->
   * `getByRole('heading', …)` fails on that section.
   */
  it('groups the form into four named sections', async () => {
    await mount(<NewPage />)
    await screen.findByLabelText(/^name$/i)
    for (const heading of [SECTION_PHOTO, SECTION_WHAT, SECTION_WHERE, SECTION_DETAILS]) {
      expect(screen.getByRole('heading', { name: heading, level: 2 })).toBeInTheDocument()
    }
  })

  /**
   * And they are read in this order -- the photo first, because it is what the person has in
   * their hand and what the AI action runs on, and the details last. Android's draft screen
   * mirrors this order (PR N3), so it is asserted rather than described.
   * Mutation: move the photo section below "What it is" -> the array comparison fails.
   */
  it('reads them in the order the spec sets', async () => {
    await mount(<NewPage />)
    await screen.findByLabelText(/^name$/i)
    expect(screen.getAllByRole('heading', { level: 2 }).map((h) => h.textContent)).toEqual([
      SECTION_PHOTO,
      SECTION_WHAT,
      SECTION_WHERE,
      SECTION_DETAILS,
    ])
  })

  /**
   * One border per section and none inside one. The photo, tag and property editors each draw
   * their own bordered `Fieldset` by default, and this form asks all three for the unframed
   * form: a second border at the same radius inside a section reads as a second widget.
   * Mutation: drop `framed={false}` from any of the three -> the count is no longer 4.
   */
  it('draws one panel per section and no panel inside one', async () => {
    const { container } = await mount(<NewPage />)
    await screen.findByLabelText(/^name$/i)
    expect(container.querySelectorAll('fieldset')).toHaveLength(0)
    expect(container.querySelectorAll('form section')).toHaveLength(4)
  })
})

/** Rows C2, C5 and C7 of `docs/superpowers/specs/web-parity-checklist.md`. */
describe('parity with the Android create panel', () => {
  it('names the number the next item will get (row C2)', async () => {
    await mount(<NewPage />)
    expect(await screen.findByText('Next: 000-042')).toBeInTheDocument()
  })

  it('says so when the counter is spent (row C2)', async () => {
    // 1 000 000 is not a number but the counter's end: `counterNumber` answers null rather than
    // naming `1000-000`, which no inventory can hold.
    await mount(<NewPage />, { ...inventory, next_number: 1_000_000 })
    expect(await screen.findByText('Every number is used')).toBeInTheDocument()
  })

  it('says where the item is being added (row C5)', async () => {
    await mount(<NewPage parent={PARENT} />)
    expect(await screen.findByRole('heading', { name: 'New item here' })).toBeInTheDocument()
  })

  it('keeps the plain noun at the top level (row C5)', async () => {
    await mount(<NewPage parent="root" />)
    expect(await screen.findByRole('heading', { name: 'New item' })).toBeInTheDocument()
  })

  it('puts the app’s sentence on an exhausted counter (row C7)', async () => {
    server.use(
      http.post(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json(envelope('numbers_exhausted', 'exhausted'), { status: 409 }),
      ),
    )
    await mount(<NewPage />)
    await userEvent.type(screen.getByLabelText(/^name$/i), 'Bolt')
    await userEvent.click(screen.getByRole('button', { name: 'Create item' }))
    expect(
      await screen.findByText(
        "Every number up to 999-999 is used — give this item a number, or an owner can switch numbering off in the inventory's settings",
      ),
    ).toBeInTheDocument()
    // And not ALSO as a banner repeating the API's own word over the top of it.
    expect(screen.queryByText('exhausted')).not.toBeInTheDocument()
  })

  it('puts the app’s sentence on a retired number (row C7)', async () => {
    server.use(
      http.post(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json(envelope('number_retired', 'retired', { tag: '000-007' }), {
          status: 409,
        }),
      ),
    )
    await mount(<NewPage />)
    await userEvent.type(screen.getByLabelText(/^name$/i), 'Bolt')
    await userEvent.type(screen.getByLabelText(/^number$/i), '000-007')
    await userEvent.click(screen.getByRole('button', { name: 'Create item' }))
    // `toHaveTextContent`, not a whole-string match: the number is a `<Text span>` of its own so
    // that it renders in the monospace stack, which breaks the sentence across two nodes.
    expect(await screen.findByText(/belonged to an item that was deleted/)).toHaveTextContent(
      "000-007 belonged to an item that was deleted; an owner can change that in the inventory's settings",
    )
  })

  it('puts a refused NUMBER under the number box, not under the tags (row C7)', async () => {
    // Numbers and tags are one namespace and one code, so `details.tag` is all that says which
    // control the API was answering.
    server.use(
      http.post(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json(envelope('tag_taken', 'taken', { tag: '000-009', item_id: 'other' }), {
          status: 409,
        }),
      ),
    )
    await mount(<NewPage />)
    await userEvent.type(screen.getByLabelText(/^name$/i), 'Bolt')
    await userEvent.type(screen.getByLabelText(/^number$/i), '000-009')
    await userEvent.click(screen.getByRole('button', { name: 'Create item' }))
    expect(await screen.findByText(/already belongs to/)).toHaveTextContent(
      '000-009 already belongs to another item',
    )
  })
})
