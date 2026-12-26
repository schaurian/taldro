import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { afterEach, describe, expect, it, vi } from 'vitest'

import {
  DRAFTED,
  DRAFT_ACTION,
  PHOTO_NOTE_AUTO_DRAFT,
  PHOTO_NOTE_ON_CREATE,
  SECTION_DETAILS,
  SECTION_PHOTO,
  SECTION_WHAT,
  SECTION_WHERE,
  draftedClear,
} from '@/ai/copy'
import { dropPhoto, handPhoto, peekPhoto } from '@/ai/photoHandoff'
import { InventoryContext, caps } from '@/api/roles'
import type { ImageWrite, InventorySummary } from '@/api/types'
import * as imageWrite from '@/lib/imageWrite'
import { NewPage } from '@/routes/items/NewPage'
import { PLACEMENT_DEBOUNCE_MS } from '@/routes/items/place'
import { PLACE_CHANGE, PLACE_TOP } from '@/routes/items/placeCopy'
import { NAME_REQUIRED } from '@/routes/items/status'
import {
  PURCHASE_ADD,
  PURCHASE_PRICE,
  PURCHASE_TITLE,
  RECEIPT_ENTRY,
} from '@/routes/receipts/receiptCopy'
import {
  aiDraft,
  envelope,
  inventory,
  item,
  LOOKUP_TAG,
  myAi,
  placementAnswer,
  placementBox,
  serverWithAi,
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

  /**
   * Web audit 2026-12-25, #7: Create item sat disabled until a name existed, with no reason given,
   * and Enter in the Name field did nothing. It is pressable now, and a blank name is refused
   * under the field, with focus on it and nothing sent. Mutation: drop the
   * `form.name.trim() === ''` guard in `onSubmit` -> a POST goes out. Mutation: put back
   * `form.name.trim() === ''` in `disabled` -> the button is disabled.
   */
  it('will not submit a blank name, and says why under the field', async () => {
    const posts: unknown[] = []
    server.use(
      http.post(`${base}/inventories/:inv/items`, async ({ request }) => {
        posts.push(await request.json())
        return HttpResponse.json(MADE, { status: 201 })
      }),
    )
    await mount(<NewPage />)
    const create = screen.getByRole('button', { name: /create item/i })
    expect(create).toBeEnabled()
    const name = screen.getByLabelText(/^name$/i)
    await userEvent.type(name, '   {Enter}')
    expect(await screen.findByText(NAME_REQUIRED)).toBeInTheDocument()
    expect(name).toHaveFocus()
    expect(name).toHaveAttribute('aria-invalid', 'true')
    await userEvent.click(create)
    expect(name).toHaveFocus()
    expect(posts).toEqual([])
    // Typing takes the refusal away.
    await userEvent.type(name, 'Drill')
    expect(screen.queryByText(NAME_REQUIRED)).not.toBeInTheDocument()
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
    expect(screen.queryByText(/AI action/i)).not.toBeInTheDocument()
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
    expect(await screen.findByRole('alert')).toHaveTextContent('Your AI actions are used up.')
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
   * Mutation: drop `onSettled` from `useDraftFromPhoto` -> the "2 AI actions left"
   * assertion times out on "3 AI actions left" still being shown.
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
    expect(await screen.findByText('3 AI actions left')).toBeInTheDocument()
    await pickPhoto()
    expect(await screen.findByText('2 AI actions left')).toBeInTheDocument()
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
   * The line under the photo tells the truth about where the photo goes. With the automatic draft
   * on, picking it sends it to the AI provider before anything is saved, and the button is
   * **Create item**, not Save -- `ImagePicker`'s default said neither.
   * Mutation: pass `PHOTO_NOTE_ON_CREATE` unconditionally (drop the `draftsOnPick ?` branch) ->
   * the first `findByText` fails.
   */
  it('says the photo goes to the AI on pick when the automatic draft is on', async () => {
    withAi()
    await mount(<NewPage />)

    expect(await screen.findByText(PHOTO_NOTE_AUTO_DRAFT)).toBeInTheDocument()
    expect(screen.queryByText(/nothing is uploaded until you press save/i)).not.toBeInTheDocument()
  })

  /**
   * Switch off: nothing leaves the form on pick, so the line says only what Create item does.
   * Mutation: drop the `note=` prop from NewPage's `ImagePicker` -> the default "Nothing is
   * uploaded until you press Save." renders and the `findByText` fails.
   */
  it('says only that Create item saves when the automatic draft is off', async () => {
    withAi()
    window.localStorage.setItem('taldro.autoDraft', 'off')
    await mount(<NewPage />)
    await screen.findByRole('button', { name: DRAFT_ACTION })

    expect(screen.getByText(PHOTO_NOTE_ON_CREATE)).toBeInTheDocument()
    expect(screen.queryByText(PHOTO_NOTE_AUTO_DRAFT)).not.toBeInTheDocument()
    expect(screen.queryByText(/nothing is uploaded until you press save/i)).not.toBeInTheDocument()
    window.localStorage.clear()
  })

  /**
   * No AI on the server: same line, and no mention of AI.
   * Mutation: `draftsOnPick = autoDraft` (drop `canDraft`) -> the AI line renders here and the
   * `queryByText(PHOTO_NOTE_AUTO_DRAFT)` assertion fails.
   */
  it('never mentions the AI under the photo on a server with no AI', async () => {
    await mount(<NewPage />)
    expect(await screen.findByText(PHOTO_NOTE_ON_CREATE)).toBeInTheDocument()
    expect(screen.queryByText(PHOTO_NOTE_AUTO_DRAFT)).not.toBeInTheDocument()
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

/** Nightly #196 survivors in NewPage.tsx. */
describe('NewPage, round two', () => {
  const PHOTO: ImageWrite = { base64: 'QUJD', mime: 'image/jpeg' }

  function withAi(over: Parameters<typeof serverWithAi>[0] = {}) {
    server.use(http.get(`${base}/server`, () => HttpResponse.json(serverWithAi(over))))
  }

  function refuse(code: string, details?: unknown) {
    server.use(
      http.post(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json(envelope(code, 'the api says no', details), { status: 409 }),
      ),
    )
  }

  async function create(name = 'Bolt') {
    await userEvent.type(screen.getByLabelText(/^name$/i), name)
    await userEvent.click(screen.getByRole('button', { name: 'Create item' }))
  }

  // Mutations on `aboutNumber`, `numberTaken` and the banner's `numberTaken === null`: the
  // number's refusal also lands under the tags, or as a banner, or not at all.
  it('puts a refused number under the number box only', async () => {
    refuse('tag_taken', { tag: '000-009', item_id: 'other' })
    await mount(<NewPage />)
    await userEvent.type(screen.getByLabelText(/^number$/i), '000-009')
    await create()
    const alerts = await screen.findAllByRole('alert')
    expect(alerts.map((a) => a.textContent)).toEqual(['000-009 already belongs to another item'])
    expect(within(alerts[0]!).getByRole('link')).toHaveAttribute(
      'href',
      `/inv/${inventory.id}/items/other`,
    )
    expect(screen.queryByText('the api says no')).not.toBeInTheDocument()
  })

  // Mutations on `tagConflict` and the banner's `tagConflict === null`.
  it('puts a refused tag under the tags only', async () => {
    refuse('tag_taken', { tag: 'shelf-b-3', item_id: 'other' })
    await mount(<NewPage tags={['shelf-b-3']} />)
    await create()
    const alerts = await screen.findAllByRole('alert')
    expect(alerts.map((a) => a.textContent)).toEqual([
      'shelf-b-3 already belongs to another item. A tag can only be on one item per inventory.',
    ])
    expect(screen.queryByText('the api says no')).not.toBeInTheDocument()
  })

  // Mutations: `holder !== null` -> `true` in either conflict -> a refusal with no holder to link
  // to is drawn as a conflict (linking nowhere) instead of the banner.
  it('falls back to the banner when the refusal names no holder', async () => {
    refuse('tag_taken', { tag: '000-009' })
    await mount(<NewPage />)
    await userEvent.type(screen.getByLabelText(/^number$/i), '000-009')
    await create()
    expect(await screen.findByText('the api says no')).toBeInTheDocument()
    expect(screen.queryByText(/already belongs to/)).not.toBeInTheDocument()
  })

  // Mutations: `refusedTag ?? form.number.trim()` -> `&&`, or `.trim()` dropped; the banner's
  // `numberRetired === null` -> `true`.
  it('names the typed number, trimmed, when a retired refusal names none', async () => {
    refuse('number_retired')
    await mount(<NewPage />)
    await userEvent.type(screen.getByLabelText(/^number$/i), ' 000-007 ')
    await create()
    expect(await screen.findByText(/belonged to an item that was deleted/)).toHaveTextContent(
      /^000-007 belonged to an item that was deleted/,
    )
    expect(screen.queryByText('the api says no')).not.toBeInTheDocument()
  })

  // Mutation: `form.number.trim() !== ''` -> `form.number !== ''` -> a box of spaces loses the hint.
  it('keeps the next-number hint over a box of spaces', async () => {
    await mount(<NewPage />)
    await userEvent.type(screen.getByLabelText(/^number$/i), '  ')
    expect(screen.getByText('Next: 000-042')).toBeInTheDocument()
  })

  // Mutation: `tabIndex={-1}` -> `+1` -> the heading joins the tab order.
  it('keeps the heading focusable by script only', async () => {
    await mount(<NewPage />)
    expect(await screen.findByRole('heading', { level: 1 })).toHaveAttribute('tabindex', '-1')
  })

  // Mutations: the receipt link's condition -> `true`, its `params` -> `{}`, its `search` and the
  // condition inside it.
  it('links to the receipt intake from here, carrying the box it was opened in', async () => {
    withAi({ receipts: true })
    await mount(<NewPage parent={PARENT} />)
    expect(await screen.findByRole('link', { name: RECEIPT_ENTRY })).toHaveAttribute(
      'href',
      `/inv/${inventory.id}/receipts/new?parent=${PARENT}`,
    )
  })

  it.each([['root' as const], [undefined]])(
    'links to the receipt intake with no box for parent %s',
    async (parent) => {
      withAi({ receipts: true })
      await mount(<NewPage {...(parent === undefined ? {} : { parent })} />)
      expect(await screen.findByRole('link', { name: RECEIPT_ENTRY })).toHaveAttribute(
        'href',
        `/inv/${inventory.id}/receipts/new`,
      )
    },
  )

  it('offers no receipt intake on a server without it', async () => {
    withAi({ receipts: false })
    await mount(<NewPage />)
    await screen.findByLabelText(/^name$/i)
    expect(screen.queryByRole('link', { name: RECEIPT_ENTRY })).not.toBeInTheDocument()
  })

  // Mutations: the description's `onChange` -> `() => undefined`; its `fieldError` -> `''`.
  it('sends the description typed, and binds its 422 to it', async () => {
    const bodies: unknown[] = []
    server.use(postRecorder(bodies))
    await mount(<NewPage />)
    await userEvent.type(screen.getByLabelText(/^description$/i), 'Blue case')
    await create('Drill')
    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toEqual({ name: 'Drill', description: 'Blue case' })
  })

  it.each([
    ['description', /^description$/i],
    ['quantity', /^quantity$/i],
  ])('binds a 422 on %s to its own input', async (field, label) => {
    server.use(
      http.post(`${base}/inventories/:inv/items`, () =>
        HttpResponse.json(
          envelope('validation_failed', 'invalid', [{ field, message: 'is wrong here' }]),
          { status: 422 },
        ),
      ),
    )
    await mount(<NewPage />)
    await create()
    await screen.findByText('is wrong here')
    expect(screen.getByLabelText(label)).toHaveAttribute('aria-invalid', 'true')
  })

  // Mutations: `clearDrafted`'s field test -> `true`, its description branch -> `{}` or a
  // different string; the description chip's `onClear` -> `() => undefined`.
  it('dismissing the drafted description clears that field and no other', async () => {
    withAi()
    await mount(<NewPage />)
    vi.spyOn(imageWrite, 'toImageWrite').mockResolvedValue(PHOTO)
    await userEvent.upload(
      screen.getByLabelText(/add a photo/i),
      new File([new Uint8Array([9, 9, 9])], 'photo.jpg', { type: 'image/jpeg' }),
    )
    await screen.findByDisplayValue('Cordless drill')
    await userEvent.click(screen.getByRole('button', { name: draftedClear('Description') }))
    expect(screen.getByLabelText(/^description$/i)).toHaveValue('')
    expect(screen.getByLabelText(/^name$/i)).toHaveValue('Cordless drill')
    expect(
      screen.queryByRole('button', { name: draftedClear('Description') }),
    ).not.toBeInTheDocument()
  })

  // Mutation: `onRun` given for a form with no photo -> the action is offered on nothing.
  it('offers the draft only once there is a photo', async () => {
    withAi()
    await mount(<NewPage />)
    expect(await screen.findByRole('button', { name: DRAFT_ACTION })).toBeDisabled()
  })

  // Mutations: `if (handed === undefined) return fresh` -> `false`; the mount effect's
  // `dropPhoto()` -> `() => undefined` or its deps changed.
  it('opens blank with no draft handed, and lets go of a photo left behind', async () => {
    handPhoto(inventory.id, PHOTO)
    await mount(<NewPage />)
    expect(screen.getByLabelText(/^name$/i)).toHaveValue('')
    expect(screen.queryByRole('button', { name: /remove the photo/i })).not.toBeInTheDocument()
    expect(peekPhoto(inventory.id)).toBeNull()
  })

  // Mutation: `'Creating…'` -> `''`.
  it('says it is creating while the request is out', async () => {
    server.use(
      http.post(`${base}/inventories/:inv/items`, async () => {
        await new Promise(() => {})
        return HttpResponse.json({})
      }),
    )
    await mount(<NewPage />)
    await create()
    // Pending is `aria-disabled`, not native `disabled`: PendingButton (#238) keeps focus on it.
    expect(await screen.findByRole('button', { name: 'Creating…' })).toHaveAttribute(
      'aria-disabled',
      'true',
    )
  })

  // Mutations: the Purchase button's `onClick` -> `() => undefined`; `purchase === null` ->
  // `true`; a handed purchase ignored (`handedPurchase !== undefined`); `purchaseWrite` always
  // `undefined`; the `{ purchase }` spread -> `{}`; `purchaseWrite === null` -> `false` on the
  // button.
  it('opens the purchase section on request', async () => {
    await mount(<NewPage />)
    expect(screen.queryByRole('heading', { name: PURCHASE_TITLE })).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: PURCHASE_ADD }))
    expect(screen.getByRole('heading', { name: PURCHASE_TITLE })).toBeInTheDocument()
  })

  it('opens with a handed purchase and sends it', async () => {
    const bodies: unknown[] = []
    server.use(postRecorder(bodies))
    await mount(
      <NewPage
        purchase={{
          price_minor: 1299,
          currency: 'EUR',
          purchased_on: null,
          shop: 'Bauhaus',
          warranty_until: null,
          warranty_source: null,
          receipt_id: null,
        }}
      />,
    )
    expect(screen.getByRole('heading', { name: PURCHASE_TITLE })).toBeInTheDocument()
    await create('Drill')
    await vi.waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toMatchObject({
      name: 'Drill',
      purchase: { price_minor: 1299, currency: 'EUR', shop: 'Bauhaus' },
    })
  })

  it('will not create with a price it cannot read', async () => {
    await mount(<NewPage />)
    await userEvent.type(screen.getByLabelText(/^name$/i), 'Drill')
    await userEvent.click(screen.getByRole('button', { name: PURCHASE_ADD }))
    await userEvent.type(screen.getByLabelText(PURCHASE_PRICE), 'twelve')
    expect(screen.getByRole('button', { name: 'Create item' })).toBeDisabled()
  })

  // Mutations: the picker's `setPicking(false)` after a pick -> `true`; `onCancel` emptied.
  it('closes the place picker on a pick and on Cancel', async () => {
    await mount(<NewPage />)
    const change = () =>
      within(screen.getByTestId('new.place')).getByRole('button', { name: PLACE_CHANGE })
    await userEvent.click(change())
    let dialog = await screen.findByRole('dialog')
    await userEvent.click(within(dialog).getByRole('button', { name: /^cancel$/i }))
    await vi.waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    await userEvent.click(change())
    dialog = await screen.findByRole('dialog')
    await userEvent.click(within(dialog).getByText(PLACE_TOP))
    await userEvent.click(within(dialog).getByRole('button', { name: /^put it here/i }))
    await vi.waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
  })
})
