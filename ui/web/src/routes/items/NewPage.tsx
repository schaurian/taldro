import { Button, Group, Paper, Stack, Textarea, TextInput, Title } from '@mantine/core'
import { useNavigate } from '@tanstack/react-router'
import { useState } from 'react'

import { toApiError } from '@/api/errors'
import { buildCreateItem } from '@/api/patch'
import type { ItemForm } from '@/api/patch'
import { PhotoDraft } from '@/ai/PhotoDraft'
import { aiCounter } from '@/ai/copy'
import { acceptTag, applyDraft, draftedMark, edited } from '@/ai/draftState'
import type { DraftState } from '@/ai/draftState'
import { useAutoDraft } from '@/ai/prefs'
import { useDraftFromPhoto, useMyAi } from '@/ai/useAi'
import { useInventory } from '@/api/roles'
import type { ImageWrite } from '@/api/types'
import { useAi } from '@/api/useServerInfo'
import { ErrorBanner } from '@/components/ErrorBanner'
import { fieldError, useFieldErrors } from '@/components/FieldErrors'
import { ImagePicker } from '@/components/ImagePicker'
import { ItemNumberField } from '@/components/ItemNumber'
import { PropertiesEditor } from '@/components/PropertiesEditor'
import { TagInput } from '@/components/TagInput'
import { useToast } from '@/components/Toasts'
import { counterNumber } from '@/lib/itemNumber'

import { useCreateItem } from './useItem'

const EMPTY: ItemForm = {
  name: '',
  description: '',
  quantity: 1,
  tags: [],
  properties: {},
  parentId: null,
  image: undefined,
  number: '',
}

export function NewPage({
  parent,
  tags,
  number,
}: {
  parent?: string
  /**
   * The tags the new item should start with, from `?tag=` -- what the lookup screen sends: the
   * scanned label when nothing here carries it, or every tag a trashed item holds. Pre-filled
   * rather than submitted silently: each lands in the tag editor as a removable badge, so they
   * are visible before Create, and a label that is not being reused can be taken off.
   */
  tags?: readonly string[]
  /**
   * The number the new item should start with, from `?number=` -- what the lookup screen sends
   * when a RETIRED number may be claimed again. Separate from `tags` and not one of them: a
   * number is not a tag, and putting a retired number into the tag editor would claim it as a
   * tag rather than as the item's number.
   */
  number?: string
}) {
  const { inventory, caps } = useInventory()
  const inv = inventory.id
  const create = useCreateItem(inv)
  const navigate = useNavigate()
  const toast = useToast()
  /**
   * The form, plus the two things a draft adds to it. One state object rather than three,
   * because `applyDraft` and `edited` each decide one from the others -- see `ai/draftState.ts`.
   */
  const [state, setState] = useState<DraftState>({
    form: {
      ...EMPTY,
      parentId: parent === undefined || parent === 'root' ? null : parent,
      tags: tags === undefined ? [] : [...tags],
      number: number ?? '',
    },
    marks: new Set<string>(),
    suggested: [],
  })
  const { form, marks, suggested } = state
  /**
   * Every write to the form goes through here, and that is the point: "editing a field clears
   * its mark" is then one rule in one place rather than a line each control's handler has to
   * remember.
   */
  const update = (next: ItemForm) => setState((s) => edited(s, next))

  const ai = useAi()
  const [autoDraft] = useAutoDraft()
  // With the inventory: a draft is charged to the plan covering THIS inventory (#186), which may
  // be somebody else's, so that is the plan whose count stands beside the button.
  const mine = useMyAi(ai.drafts, inv)
  const draft = useDraftFromPhoto(inv)
  /**
   * Hidden rather than disabled for a viewer, which is this app's rule for every capability:
   * a viewer cannot create an item at all, so there is nothing here for a Draft button to do.
   */
  const canDraft = ai.drafts && caps.write
  const counter = aiCounter(mine.data, 'inventory')

  const runDraft = (image: ImageWrite) => {
    // A previous failure's line belongs to a previous attempt. Clearing it here is what makes
    // the retry read as a retry rather than as a second failure that arrived instantly.
    draft.reset()
    draft.mutate(image, { onSuccess: (d) => setState((s) => applyDraft(s, d)) })
  }
  const errors = useFieldErrors(create.error)

  /**
   * What an empty box will do, which is the whole question this field raises and the one the API
   * answers differently per inventory.
   *
   * `numbering` is `required: false` in the document for fixture reasons and the API always
   * sends it, so a missing one is a gap rather than a state -- and the fallback is the API's own
   * default, `auto` (API spec section 9). Reading `undefined` as "off" would promise no number
   * on an inventory that numbers every item it is given.
   *
   * Nothing is said once something has been typed: neither line is true of a box with a number
   * in it, and "gets the next number automatically" under a number somebody just wrote would be
   * a straightforward lie.
   */
  const numbering = inventory.numbering ?? 'auto'
  /**
   * `SheetCopy.kt::numberHint` — the number itself, not a promise about one. It is more useful
   * said this way (the reader can compare it against the labels already on the shelf) and it is
   * one short line, which is what the phone's narrow box needed. Null at the counter's end,
   * where there is no number to name and the box says so in words instead.
   */
  const nextRendered = counterNumber(inventory.next_number ?? 0)
  const numberHint =
    form.number.trim() !== ''
      ? undefined
      : numbering === 'off'
        ? 'No number unless you give one'
        : nextRendered === null
          ? 'Every number is used'
          : `Next: ${nextRendered}`

  /**
   * The three numbering refusals, each in the app's own words and on the FIELD that caused it
   * (row C7). Branching on `code`, never on `status`: one 409 covers `tag_taken`, `cycle`,
   * `last_owner` and the rest, and `numbers_exhausted` is one too.
   *
   * `tag_taken` is the one that needs telling apart: numbers and tags share a namespace and
   * therefore a code, so `details.tag` is all that says which control the API was answering.
   * A refusal naming exactly what the number box holds is the number's; anything else is the
   * tag editor's. The same discrimination `DetailPage` makes, for the same reason.
   */
  const err = create.error === null ? null : toApiError(create.error)
  const refused = err === null ? null : err.objectDetail()
  const refusedTag = typeof refused?.tag === 'string' ? refused.tag : null
  const holder = typeof refused?.item_id === 'string' ? refused.item_id : null
  const aboutNumber = refusedTag !== null && refusedTag === form.number.trim()
  const numberTaken =
    err?.code === 'tag_taken' && aboutNumber && refusedTag !== null && holder !== null
      ? { tag: refusedTag, itemId: holder, inv }
      : null
  const tagConflict =
    err?.code === 'tag_taken' && !aboutNumber && refusedTag !== null && holder !== null
      ? { tag: refusedTag, itemId: holder, inv }
      : null
  const numberRetired = err?.code === 'number_retired' ? (refusedTag ?? form.number.trim()) : null
  const exhausted = err?.code === 'numbers_exhausted'
  const banner =
    errors.size === 0 &&
    numberTaken === null &&
    tagConflict === null &&
    numberRetired === null &&
    !exhausted
      ? create.error
      : null

  return (
    <Stack gap="md" maw={640} mx="auto" w="100%">
      <Title order={1} tabIndex={-1}>
        {/* `browse.create` names the level it belongs to (`BrowseScreen.kt:681`): the create
            opened from inside something adds it there, and the title is what says so. `root`
            IS the top level, so it keeps the plain noun. */}
        {parent === undefined || parent === 'root' ? 'New item' : 'New item here'}
      </Title>
      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          create.mutate(buildCreateItem(form), {
            onSuccess: (made) => {
              toast(`${made.name} created.`)
              void navigate({
                to: '/inv/$inv/items/$id',
                params: { inv, id: made.id },
                replace: true,
              })
            },
          })
        }}
      >
        <Stack gap="md">
          <ErrorBanner error={banner} />

          <Paper withBorder radius="lg" p="md" bg="var(--taldro-surface)">
            <Stack gap="md">
              <div>
                <TextInput
                  id="name"
                  label="Name"
                  type="text"
                  required
                  maxLength={200}
                  autoFocus
                  value={form.name}
                  onChange={(e) => update({ ...form, name: e.target.value })}
                  {...fieldError(errors, 'name')}
                  {...draftedMark(marks, 'name')}
                />
              </div>

              <div>
                <Textarea
                  id="description"
                  label="Description"
                  rows={3}
                  maxLength={10000}
                  value={form.description}
                  onChange={(e) => update({ ...form, description: e.target.value })}
                  {...fieldError(errors, 'description')}
                  {...draftedMark(marks, 'description')}
                />
              </div>

              <div>
                {/* `TextInput type="number"`, not Mantine's `NumberInput`: `NumberInput` is a
                    text box with `inputMode="numeric"` and its own parser, so the value comes
                    back as a formatted string and the browser's own numeric keypad, min/max and
                    step handling go with it. This is one field where the native control wins. */}
                <TextInput
                  id="quantity"
                  label="Quantity"
                  type="number"
                  min={0}
                  max={1000000}
                  w={160}
                  value={form.quantity}
                  onChange={(e) => update({ ...form, quantity: Number(e.target.value) })}
                  {...fieldError(errors, 'quantity')}
                />
              </div>

              <ItemNumberField
                value={form.number}
                onChange={(n) => update({ ...form, number: n })}
                errors={errors}
                conflict={numberTaken}
                retired={numberRetired}
                exhausted={exhausted}
                {...(numberHint === undefined ? {} : { description: numberHint })}
              />
            </Stack>
          </Paper>

          <ImagePicker
            current={null}
            value={form.image}
            onPicked={(w) => {
              update({ ...form, image: w })
              // The automatic draft, and its three conditions: the server has AI, this reader
              // may write, and this browser has not been told to stop. `counter.exhausted` is a
              // refusal this screen can make itself -- the request could only 403.
              if (canDraft && autoDraft && !counter.exhausted) runDraft(w)
            }}
            onRemoved={() => update({ ...form, image: undefined })}
            disabled={create.isPending}
          />
          {canDraft ? (
            <PhotoDraft
              onDraft={
                form.image === undefined || form.image === null
                  ? null
                  : () => runDraft(form.image as ImageWrite)
              }
              drafting={draft.isPending}
              error={draft.error}
              counter={counter}
              generic={ai.generic}
            />
          ) : null}
          <TagInput
            tags={form.tags}
            onChange={(next) => update({ ...form, tags: next })}
            errors={errors}
            conflict={tagConflict}
            suggested={suggested}
            onAccept={(t) => setState((s) => acceptTag(s, t))}
          />
          <PropertiesEditor
            properties={form.properties}
            onChange={(properties) => update({ ...form, properties })}
            errors={errors}
            drafted={marks}
          />

          <Group>
            <Button
              type="submit"
              disabled={create.isPending || form.name.trim() === ''}
              loading={create.isPending}
            >
              {create.isPending ? 'Creating…' : 'Create item'}
            </Button>
          </Group>
        </Stack>
      </form>
    </Stack>
  )
}
