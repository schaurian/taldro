import { Button, Group, Paper, Stack, Textarea, TextInput, Title } from '@mantine/core'
import { useNavigate } from '@tanstack/react-router'
import { useEffect, useRef, useState } from 'react'
import type { ReactNode } from 'react'

import { toApiError } from '@/api/errors'
import { buildCreateItem } from '@/api/patch'
import type { ItemForm } from '@/api/patch'
import { AiAction } from '@/ai/AiAction'
import { AiDisclosure } from '@/ai/AiDisclosure'
import {
  DRAFTING,
  DRAFT_ACTION,
  PHOTO_NOTE_AUTO_DRAFT,
  PHOTO_NOTE_ON_CREATE,
  SECTION_DETAILS,
  SECTION_PHOTO,
  SECTION_WHAT,
  SECTION_WHERE,
  aiCounter,
} from '@/ai/copy'
import { draftedChip } from '@/ai/DraftedChip'
import { acceptTag, applyDraft, cleared, edited } from '@/ai/draftState'
import type { DraftState } from '@/ai/draftState'
import { dropPhoto, peekPhoto } from '@/ai/photoHandoff'
import { useAutoDraft } from '@/ai/prefs'
import { useAiConsent } from '@/ai/consent'
import { useDraftFromPhoto, useMyAi } from '@/ai/useAi'
import { useInventory } from '@/api/roles'
import type { AiDraft, ImageWrite, PurchaseWrite } from '@/api/types'
import { useAi, useLegal } from '@/api/useServerInfo'
import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import {
  codeError,
  fieldError,
  useFieldErrors,
  useFocusFirstInvalid,
} from '@/components/FieldErrors'
import { ImagePicker } from '@/components/ImagePicker'
import { photoAlt } from '@/components/photoAlt'
import { ItemPicker } from '@/components/ItemPicker'
import { ItemNumberField } from '@/components/ItemNumber'
import { PropertiesEditor } from '@/components/PropertiesEditor'
import { TagInput } from '@/components/TagInput'
import { useToast } from '@/components/Toasts'
import { ButtonLink } from '@/components/links'
import { PendingButton } from '@/components/PendingButton'
import { PURCHASE_ADD, PURCHASE_TITLE, RECEIPT_ENTRY } from '@/routes/receipts/receiptCopy'
import { counterNumber } from '@/lib/itemNumber'
import { PrintSwitch } from '@/routes/printers/PrintSwitch'
import { refusal } from '@/routes/printers/printCopy'
import { setNote } from '@/routes/printers/printNotes'
import { usePrintOnSave } from '@/routes/printers/printPrefs'
import { reasonOf, useDefaultPrinter, usePrintItem } from '@/routes/printers/usePrinters'
import { DemoLock } from '@/demo/DemoLock'

import { DuplicateHints } from './DuplicateHints'
import { PurchaseFields } from './PurchaseSection'
import { draftOf, isEmpty, writeOf } from './purchaseForm'
import type { PurchaseDraft } from './purchaseForm'
import { duplicateProbe, probeKey, visibleMatches } from './duplicateState'
import { applySuggestion, choose, initialPlace, placementBody } from './place'
import { PLACE_PICK_CONFIRM, PLACE_PICK_TITLE } from './placeCopy'
import { PlaceField } from './PlaceField'
import { useDuplicates } from './useDuplicates'
import { usePlacement } from './usePlacement'
import { useCreateItem } from './useItem'
import { NAME_REQUIRED } from './status'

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

/**
 * One block of the form: a panel, and the `h2` that names it.
 *
 * `Paper component="section"` and `fz="lg"` are the item screen's own section treatment
 * (`DetailPage.tsx`), reused rather than re-invented, so New item and the screen it lands on
 * read as one product. The heading is an `h2` under the page's single `h1` -- the outline is
 * the structure, and the type scale stays quiet, which is a section's whole job.
 *
 * Nothing bordered goes INSIDE one of these: `ImagePicker`, `TagInput` and `PropertiesEditor`
 * are each asked for their unframed form here, because a second border at the same radius
 * inside this one reads as a second widget rather than as a section (spec, *New item*).
 */
function Section({ title, children }: { title: string; children: ReactNode }) {
  return (
    <Paper component="section" withBorder radius="lg" p="md" bg="var(--card)">
      <Stack gap="md">
        <Title order={2} fz="lg">
          {title}
        </Title>
        {children}
      </Stack>
    </Paper>
  )
}

type NewPageProps = {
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
  /**
   * A draft handed over by **Create it from this photo** on the Look up screen (#342), read out
   * of the router's `state` by this route and passed down like every other seed this form takes.
   *
   * It is applied ONCE, on arrival, and no AI call is made for it: the provider already looked
   * at that photograph and the draft came back with the answer (MF9). The photograph itself
   * arrives separately, in memory -- `ai/photoHandoff.ts` says why.
   */
  draft?: AiDraft
  /**
   * Whether this form asks if the item is already here (#378). Default on; bulk intake's review
   * passes `false`, because its rows carry the server's own answer -- one hint source per row.
   */
  duplicates?: boolean
  /**
   * **Add by hand** from a receipt that could not be read (#377): the Purchase section opens,
   * with whatever is known filled in.
   */
  purchase?: PurchaseWrite
}

/**
 * The create screen, or — for a viewer — the same early "no" `LabelsPage` gives. A viewer who reaches the URL
 * would otherwise get a working form whose Create answers 403 after everything has been typed.
 */
export function NewPage(props: NewPageProps) {
  const { caps } = useInventory()
  if (!caps.write) {
    return (
      <EmptyState
        title="Viewer in this inventory"
        body="Only an editor can add things here. Ask an owner to make you an editor."
      />
    )
  }
  return <NewItemForm {...props} />
}

function NewItemForm({
  parent,
  tags,
  number,
  draft: handed,
  duplicates = true,
  purchase: handedPurchase,
}: NewPageProps) {
  const { inventory, caps } = useInventory()
  /** The Purchase section (#377): `null` is collapsed, and a collapsed one sends nothing. */
  const [purchase, setPurchase] = useState<PurchaseDraft | null>(() =>
    handedPurchase === undefined ? null : draftOf(handedPurchase),
  )
  const purchaseWrite = purchase === null || isEmpty(purchase) ? undefined : writeOf(purchase)
  const inv = inventory.id
  const create = useCreateItem(inv)
  const navigate = useNavigate()
  const toast = useToast()
  const [printOn] = usePrintOnSave()
  const defaultPrinter = useDefaultPrinter(inv)
  const printItem = usePrintItem(inv)
  /**
   * The form, plus the two things a draft adds to it. One state object rather than three,
   * because `applyDraft` and `edited` each decide one from the others -- see `ai/draftState.ts`.
   */
  const [state, setState] = useState<DraftState>(() => {
    const fresh: DraftState = {
      form: {
        // No `parentId` here: the save sends `place.parentId` (below), so the form's own is
        // never read on this screen.
        ...EMPTY,
        tags: tags === undefined ? [] : [...tags],
        number: number ?? '',
      },
      marks: new Set<string>(),
      suggested: [],
    }
    /**
     * The hand-off, applied while this form's state is being built rather than in an effect
     * afterwards: an effect that called `setState` would paint the empty form first and then
     * the filled one, and React's own lint says so (`react-hooks/set-state-in-effect`).
     *
     * `applyDraft` is the same function `useDraftFromPhoto`'s `onSuccess` calls, so the marks,
     * the property rules and the tag suggestions are identical -- there is exactly ONE way a
     * draft reaches this form. Nothing here calls an AI route: the provider already looked at
     * that photograph and the draft came back with the answer (MF9). The automatic draft fires
     * from the picker's `onPicked` and the manual one from the AI action, and neither runs on
     * a mount.
     */
    if (handed === undefined) return fresh
    const photo = peekPhoto(inv)
    const drafted = applyDraft(fresh, handed)
    return photo === null ? drafted : { ...drafted, form: { ...drafted.form, image: photo } }
  })
  const { form, marks, suggested } = state
  /**
   * Every write to the form goes through here, and that is the point: "editing a field clears
   * its mark" is then one rule in one place rather than a line each control's handler has to
   * remember.
   */
  const update = (next: ItemForm) => setState((s) => edited(s, next))

  /**
   * A drafted chip was dismissed: the VALUE goes and the MARK goes, in one gesture.
   *
   * Both halves, always, and they are written next to each other on purpose. A dismiss that took
   * the mark off and left the model's words in the box would be the worst of the two: the person
   * believes they rejected the draft, the form still holds it, and **Create item** saves a name
   * nobody wrote. `NewPage.test.tsx::dismissing a drafted chip clears the field it filled` is
   * the test that fails when either half goes missing.
   *
   * One `setState`, not `update` followed by a second write: `cleared` is what takes the mark
   * off here, rather than `edited` dropping it as a side effect of the value having changed.
   * Two halves, each one provable on its own -- leave the value in and the value assertion
   * fails while the chip still disappears; make `cleared` a no-op and the chip stays.
   *
   * Spelled out per field rather than through a computed key, because a computed key over a
   * union of field names widens the spread's type and buys nothing: there are two chips on this
   * form and both of them empty to `''`.
   */
  const clearDrafted = (field: 'name' | 'description') => {
    setState((s) => {
      const form = field === 'name' ? { ...s.form, name: '' } : { ...s.form, description: '' }
      return cleared({ ...s, form }, field)
    })
  }

  /**
   * The photograph has been read into this form's state; nothing goes on holding it. One
   * effect, no state, so the next visit to this screen is a blank form rather than a repeat of
   * somebody's last find.
   */
  useEffect(() => dropPhoto(), [])

  const ai = useAi()
  const { aiPrivacyUrl } = useLegal()
  const [autoDraft] = useAutoDraft()
  const mine = useMyAi(ai.drafts)
  const draft = useDraftFromPhoto(inv)
  const nameRef = useRef<HTMLInputElement>(null)
  const formRef = useRef<HTMLFormElement>(null)
  /**
   * The consent asked on a photo pick closes onto a picker button the preview has replaced, so
   * focus would land on `<body>` (web audit 2026-12-25, #4). Name is the next thing to fill in,
   * whatever the answer was -- and on Allow it is the field the draft is about to fill.
   */
  const consent = useAiConsent({ returnFocusTo: () => nameRef.current })
  /**
   * Create item stays pressable with no name, and says why it refuses (web audit #7): a button
   * that sat disabled with no reason given, and an Enter in the Name field that did nothing, read
   * as a broken form.
   */
  const [nameMissing, setNameMissing] = useState(false)
  /**
   * Hidden rather than disabled for a viewer, which is this app's rule for every capability:
   * a viewer cannot create an item at all, so there is nothing here for a Draft button to do.
   */
  const canDraft = ai.drafts && caps.write
  const counter = aiCounter(mine.data)
  /** Whether picking a photo sends it to the AI by itself -- `onPicked` below fires on exactly this. */
  const draftsOnPick = canDraft && autoDraft && !counter.exhausted

  /**
   * Where the item goes (#374). `chosen` holds what the form opened with or the person picked;
   * `place` is DERIVED from it and the latest answer rather than written by an effect -- a
   * suggestion that arrives is shown on the next render, and React's own lint forbids the
   * effect (`react-hooks/set-state-in-effect`). A pinned `chosen` is returned unchanged by
   * `applySuggestion`, and the query is off for it, so a given or picked place cannot move.
   */
  const [chosen, setChosen] = useState(() => initialPlace(parent))
  const [picking, setPicking] = useState(false)
  const placement = usePlacement(inv, placementBody(form), !chosen.pinned && caps.write)
  const place = applySuggestion(chosen, placement.data)

  /** Already here? (#378). Dismissal is per form, in memory (ruling 1). */
  const probe = duplicateProbe(form)
  const hint = useDuplicates(inv, probe, duplicates && caps.write)
  const [dismissed, setDismissed] = useState<ReadonlySet<string>>(() => new Set())
  const dupRows = probe === null ? [] : visibleMatches(hint, probeKey(probe), dismissed)

  /**
   * `auto` is the switch's draft. The permission is asked before EITHER sends anything (App Store
   * 5.1.2(i)); on Not now the automatic one does nothing, and is not asked again on this form.
   */
  const runDraft = async (image: ImageWrite, auto = false) => {
    if (!(await consent.ask('draft', { auto }))) return
    // A previous failure's line belongs to a previous attempt. Clearing it here is what makes
    // the retry read as a retry rather than as a second failure that arrived instantly.
    draft.reset()
    draft.mutate(image, { onSuccess: (d) => setState((s) => applyDraft(s, d)) })
  }
  const errors = useFieldErrors(create.error)
  useFocusFirstInvalid(errors, formRef)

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
    <Stack gap="md" w="100%">
      <Title order={1} tabIndex={-1}>
        {/* `browse.create` names the level it belongs to (`BrowseScreen.kt:681`): the create
            opened from inside something adds it there, and the title is what says so. `root`
            IS the top level, so it keeps the plain noun. */}
        {parent === undefined || parent === 'root' ? 'New item' : 'New item here'}
      </Title>
      <form
        ref={formRef}
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          if (purchaseWrite === null) return
          if (form.name.trim() === '') {
            setNameMissing(true)
            nameRef.current?.focus()
            return
          }
          create.mutate(
            {
              ...buildCreateItem({ ...form, parentId: place.parentId }),
              ...(purchaseWrite === undefined ? {} : { purchase: purchaseWrite }),
            },
            {
              onSuccess: (made) => {
                toast(`${made.name} created.`)
                // A second request: the save never depends on the printer (spec *Printing*), and a
                // refusal is not the save's failure. `mutateAsync` rather than `mutate`'s callbacks:
                // the form unmounts on the navigation below, and react-query drops a `mutate`
                // callback whose observer is gone -- the note on the item would never be set.
                if (printOn && defaultPrinter !== null) {
                  printItem
                    .mutateAsync({ id: made.id })
                    .then((r) =>
                      setNote(made.id, {
                        job: r.job.id,
                        printer: r.job.printer_name,
                        printerId: r.job.printer_id,
                        sentAt: Date.now(),
                      }),
                    )
                    .catch((e: unknown) => {
                      toast(refusal(reasonOf(toApiError(e))), 'error')
                    })
                }
                void navigate({
                  to: '/inv/$inv/items/$id',
                  params: { inv, id: made.id },
                  replace: true,
                })
              },
            },
          )
        }}
      >
        <Stack gap="md">
          {consent.dialog}
          <ErrorBanner error={banner} />

          {/* The photo first, and for two reasons that are the same reason: it is the one thing
              the person already has in their hand, and it is what the AI action runs on. */}
          <Section title={SECTION_PHOTO}>
            <ImagePicker
              alt={photoAlt(form.name)}
              framed={false}
              current={null}
              value={form.image}
              note={draftsOnPick ? PHOTO_NOTE_AUTO_DRAFT : PHOTO_NOTE_ON_CREATE}
              onPicked={(w) => {
                update({ ...form, image: w })
                // The automatic draft, and its three conditions: the server has AI, this reader
                // may write, and this browser has not been told to stop. `counter.exhausted` is
                // a refusal this screen can make itself -- the request could only 403.
                if (draftsOnPick) void runDraft(w, true)
              }}
              onRemoved={() => update({ ...form, image: undefined })}
              disabled={create.isPending}
            />
          </Section>

          <Section title={SECTION_WHAT}>
            <TextInput
              id="name"
              label="Name"
              type="text"
              required
              maxLength={200}
              autoFocus
              ref={nameRef}
              value={form.name}
              onChange={(e) => {
                setNameMissing(false)
                update({ ...form, name: e.target.value })
              }}
              {...(nameMissing ? codeError(true, NAME_REQUIRED) : fieldError(errors, 'name'))}
              {...draftedChip(marks, 'name', 'Name', () => clearDrafted('name'))}
            />
            <DuplicateHints
              inv={inv}
              matches={dupRows}
              quantity={form.quantity}
              onDismiss={(id) => setDismissed((d) => new Set(d).add(id))}
            />
            {/* The AI draft fills Name and Description, so it sits between the two rather than
                under the photo, where it and its disclosure stood between the photograph and the
                Name field (web audit #6: Name was ~1100 px down on a phone). */}
            {canDraft ? (
              <AiAction
                label={DRAFT_ACTION}
                onRun={
                  form.image === undefined || form.image === null
                    ? null
                    : () => void runDraft(form.image as ImageWrite)
                }
                running={draft.isPending}
                runningLabel={DRAFTING}
                error={draft.error}
                counter={counter}
                generic={ai.generic}
                disclosureLink={aiPrivacyUrl}
                testId="new.aiAction"
              />
            ) : null}

            <Textarea
              id="description"
              label="Description"
              rows={3}
              maxLength={10000}
              value={form.description}
              onChange={(e) => update({ ...form, description: e.target.value })}
              {...fieldError(errors, 'description')}
              {...draftedChip(marks, 'description', 'Description', () =>
                clearDrafted('description'),
              )}
            />
          </Section>

          <Section title={SECTION_WHERE}>
            {place.fixed ? null : (
              <PlaceField
                place={place}
                onChange={() => setPicking(true)}
                disabled={create.isPending}
              />
            )}

            {/* `TextInput type="number"`, not Mantine's `NumberInput`: `NumberInput` is a text
                box with `inputMode="numeric"` and its own parser, so the value comes back as a
                formatted string and the browser's own numeric keypad, min/max and step handling
                go with it. This is one field where the native control wins. */}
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

            <ItemNumberField
              value={form.number}
              onChange={(n) => update({ ...form, number: n })}
              errors={errors}
              conflict={numberTaken}
              retired={numberRetired}
              exhausted={exhausted}
              {...(numberHint === undefined ? {} : { description: numberHint })}
            />
          </Section>

          {/* Last, because somebody may never open it -- and both halves of it are the same
              kind of thing: a detail about the object that is not its name. */}
          <Section title={SECTION_DETAILS}>
            <TagInput
              framed={false}
              tags={form.tags}
              onChange={(next) => update({ ...form, tags: next })}
              errors={errors}
              conflict={tagConflict}
              suggested={suggested}
              onAccept={(t) => setState((s) => acceptTag(s, t))}
            />
            <PropertiesEditor
              framed={false}
              properties={form.properties}
              onChange={(properties) => update({ ...form, properties })}
              errors={errors}
              drafted={marks}
            />
            {/* What was bought (#377), inside Details: collapsed, a form with nothing typed
                here sends nothing. */}
            {purchase === null ? (
              <Group>
                <Button variant="default" onClick={() => setPurchase(draftOf(null))}>
                  {PURCHASE_ADD}
                </Button>
              </Group>
            ) : (
              <Stack gap="sm">
                <Title order={3} fz="md">
                  {PURCHASE_TITLE}
                </Title>
                <PurchaseFields
                  draft={purchase}
                  onChange={setPurchase}
                  months={inventory.default_warranty_months ?? 24}
                  errors={errors}
                  disabled={create.isPending}
                />
              </Stack>
            )}
          </Section>

          <PrintSwitch inv={inv} disabled={create.isPending} />

          <Group>
            <PendingButton
              type="submit"
              disabled={purchaseWrite === null}
              pending={create.isPending}
            >
              {create.isPending ? 'Creating…' : 'Create item'}
            </PendingButton>
          </Group>
        </Stack>
      </form>
      {/* Receipts (#377): the other way to add things, from what was bought. Under the form, not
          above it: `useAi()` answers after the first paint, and a row that arrived above the form
          pushed every field down -- most of the screen's layout shift on a phone (web audit
          2026-12-25, #6). Here it moves nothing. */}
      {ai.receipts === true && caps.write ? (
        <Group>
          <DemoLock>
            <ButtonLink
              to="/inv/$inv/receipts/new"
              params={{ inv }}
              search={parent === undefined || parent === 'root' ? {} : { parent }}
              variant="default"
            >
              {RECEIPT_ENTRY}
            </ButtonLink>
          </DemoLock>
          <AiDisclosure generic={ai.generic} link={aiPrivacyUrl} testId="new.receiptDisclosure" />
        </Group>
      ) : null}
      <ItemPicker
        open={picking}
        inv={inv}
        title={PLACE_PICK_TITLE}
        confirmLabel={PLACE_PICK_CONFIRM}
        onPick={(id, picked) => {
          setChosen((c) => choose(c, id, picked?.name ?? null))
          setPicking(false)
        }}
        onCancel={() => setPicking(false)}
      />
    </Stack>
  )
}
