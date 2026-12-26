import {
  Button,
  Group,
  Paper,
  SimpleGrid,
  Stack,
  Text,
  Textarea,
  TextInput,
  Title,
  UnstyledButton,
} from '@mantine/core'
import { useMediaQuery } from '@mantine/hooks'
import { useNavigate } from '@tanstack/react-router'
import { useEffect, useId, useRef, useState } from 'react'

import { toApiError } from '@/api/errors'
import { buildUpdateItem, formOf } from '@/api/patch'
import type { ItemForm } from '@/api/patch'
import { useInventory } from '@/api/roles'
import type { ItemDetail } from '@/api/types'
import { Breadcrumbs } from '@/components/Breadcrumbs'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import {
  codeError,
  fieldError,
  useFieldErrors,
  useFocusFirstInvalid,
} from '@/components/FieldErrors'
import { ImagePicker } from '@/components/ImagePicker'
import { ItemCard } from '@/components/ItemCard'
import { ItemNumberBadge, ItemNumberField, NUMBER_CLEAR_HELP } from '@/components/ItemNumber'
import { ItemPicker } from '@/components/ItemPicker'
import { Photo } from '@/components/Photo'
import { PropertiesEditor } from '@/components/PropertiesEditor'
import { QrScanner } from '@/components/QrScanner'
import { TagInput } from '@/components/TagInput'
import { useToast } from '@/components/Toasts'
import { AnchorLink, ButtonLink } from '@/components/links'
import { PendingButton } from '@/components/PendingButton'
import { normaliseCodePayload } from '@/lib/codePayload'
import { formatDate, formatRelative } from '@/lib/format'
import { useInfiniteItems } from '@/lib/useInfiniteItems'
import { useAi } from '@/api/useServerInfo'
import { PrintNote } from '@/routes/printers/PrintNote'
import { RECEIPT_ENTRY_ITEM } from '@/routes/receipts/receiptCopy'
import { DemoLock } from '@/demo/DemoLock'
import {
  BOX_REPORT_SENTENCE,
  REPORT_TITLE,
  ReportLinks,
} from '@/routes/inventories/InsuranceReport'
import { RemindersSection } from '@/reminders/RemindersSection'

import { AddedLine } from './DuplicateHints'
import { PurchaseSection } from './PurchaseSection'
import { useItemQuery, usePutInto, useTrashItem, useUpdateItem } from './useItem'
import { ErrorText, NAME_REQUIRED, PencilIcon, PinIcon, TrashIcon } from './status'

/**
 * The trash dialog's second sentence. Three cases rather than one string with a pluralised noun:
 * the browser wire gate read "1 item filed inside go with it" off the real dialog, because only
 * the noun was pluralised and not the verb -- and an item with nothing inside was being told
 * "0 items filed inside go with it", which is a sentence about nothing.
 */
function trashBody(childCount: number): string {
  if (childCount === 0) return 'You can restore it from the trash.'
  if (childCount === 1) {
    return '1 item filed inside goes with it. You can restore both from the trash.'
  }
  return `${childCount} items filed inside go with it. You can restore them from the trash.`
}

/**
 * `ItemScreen.kt:669-671` — the heading over what is filed inside, which is hoisted above the
 * description precisely so the reader sees it. Three sentences rather than "Contents (7)":
 * a parenthesised count is a label, and this is a fact about the thing on the screen.
 */
export function insideHeading(childCount: number): string {
  if (childCount === 0) return 'Inside — nothing yet'
  if (childCount === 1) return 'Inside — 1 thing'
  return `Inside — ${childCount} things`
}

/** Above this many children the grid is holding something back and says so (`showsSeeAll`). */
const CHILD_CARDS = 6

export function DetailPage({ id }: { id: string }) {
  const { inventory, caps } = useInventory()
  const inv = inventory.id
  const detail = useItemQuery(inv, id)
  const update = useUpdateItem(inv, id)
  const trash = useTrashItem(inv)
  const toast = useToast()
  const navigate = useNavigate()
  const ai = useAi()

  const [form, setForm] = useState<ItemForm | null>(null)
  const [seeded, setSeeded] = useState<ItemDetail | null>(null)
  /** How many times the form has been seeded. The `ImagePicker`'s key; see below. */
  const [seeds, setSeeds] = useState(0)
  const [picking, setPicking] = useState(false)
  const [putting, setPutting] = useState(false)
  const putInto = usePutInto(inv)
  const [confirming, setConfirming] = useState(false)
  const [scanning, setScanning] = useState(false)
  /** View first, as on the apps: the form is behind Edit, not always open. */
  const [editing, setEditing] = useState(false)
  /**
   * Focus follows Edit into the form (web audit 2026-12-25, #3). `data-autofocus` only works
   * inside a Mantine dialog, and this form is not one: pressing Edit unmounted the button that
   * had focus and left it on `<body>`, so the next Tab started at the top of the page.
   */
  const nameRef = useRef<HTMLInputElement>(null)
  const formRef = useRef<HTMLFormElement>(null)
  useEffect(() => {
    if (editing) nameRef.current?.focus()
  }, [editing])
  /** An empty name, refused here before any request: the API would refuse it anyway. */
  const [nameMissing, setNameMissing] = useState(false)
  const children = useInfiniteItems(inv, id, '')

  /**
   * Re-seed whenever the server body changes, so a save (which invalidates and refetches) leaves
   * the form holding what the server now has rather than what was typed against the old body.
   *
   * Adjusted during render against the body already seeded from, rather than in an effect: React
   * re-runs the body before committing anything, so the form never paints against the old item,
   * and `react-hooks/set-state-in-effect` is right that the effect version is a wasted commit.
   * Same shape, and the same reason, as the search box in `ListPage.tsx`.
   *
   * The comparison is by reference and that is deliberate. React Query's structural sharing
   * hands back the SAME object when a refetch produced a deeply equal body, so a background
   * refresh that changed nothing does not throw away what the user has typed; one that did
   * change something is a different object and does.
   *
   * `seeds` counts the seedings, and is the `ImagePicker`'s key. Every other field on this form
   * shows its form value directly, so a re-seed is visible in the input the moment it happens.
   * The picker shows `form.image` too -- which is why it takes it as `value`, and why whether a
   * removal is pending is derived there rather than held -- but the PREVIEW of a freshly picked
   * photo is a data URL the form does not carry, and that one piece of state a re-seed cannot
   * reach. Without the key the picker goes on showing a photo `form.image` no longer carries,
   * and the next save reports "Saved." for a photo that was never uploaded. Keying on the count
   * rather than on `item.updated_at` because the form re-seeds on ANY difference in the body,
   * and a child added elsewhere changes `child_count` without touching `updated_at`.
   */
  if (detail.isSuccess && detail.data !== seeded) {
    setSeeded(detail.data)
    setForm(formOf(detail.data))
    setSeeds((n) => n + 1)
  }

  const errors = useFieldErrors(update.error)
  useFocusFirstInvalid(errors, formRef)

  if (detail.isError && toApiError(detail.error).code === 'not_found') {
    return (
      <EmptyState
        title="That item is not here"
        body="It is in the trash, it was deleted for good, or it belongs to an inventory you are no longer in."
        action={
          // The second link is the point of this state: a trashed item 404s on this route, so
          // the screen has to say where it went. It could only be written once task 8 had
          // registered `/inv/$inv/trash` -- a `Link`'s `to` is typed against the registered
          // tree, so one to a route that does not exist would not compile, and a plain anchor
          // to it would have been a 404 on top of a 404.
          <Group gap="md" mt="sm">
            <AnchorLink to="/inv/$inv/items" params={{ inv }} search={{ parent: 'root' }}>
              Back to the items
            </AnchorLink>
            <AnchorLink to="/inv/$inv/trash" params={{ inv }}>
              Check the trash
            </AnchorLink>
          </Group>
        }
      />
    )
  }
  if (detail.isError) {
    // Everything that is not a 404 -- a 403 from a membership that was just revoked, a 500, a
    // dropped connection -- is a state the reader can act on. Without this branch they all fell
    // through to the loading paragraph below and sat there forever, with no message and no way
    // to try again. Same shape as the list screen's banner.
    //
    // `refetch` returns a promise nothing here awaits -- the banner is driven by the query's own
    // state -- so it is discarded explicitly. (`useInfiniteItems` wraps its own `refetch` the
    // same way, which is why the list screen's `onRetry={list.refetch}` reads shorter.)
    return <ErrorBanner error={detail.error} onRetry={() => void detail.refetch()} />
  }
  if (!detail.isSuccess || form === null) {
    return <Text>Loading…</Text>
  }

  const item = detail.data
  const dirty = Object.keys(buildUpdateItem(item, form)).length > 0

  /**
   * Which control a refused string belongs to.
   *
   * The number box and the tag editor write into ONE namespace and get back ONE code for a
   * collision (`tag_taken`, and `number_retired` for the deleted-item case), so the only thing
   * that says which of the two the API was answering is `details.tag`. A refusal naming exactly
   * what the number box is being changed to is the number's; anything else is the tag editor's.
   * Getting this wrong is not cosmetic -- it puts "already belongs to another item" under a tag
   * list that has nothing wrong with it, and leaves the offending number with no message at all.
   */
  const err = update.error === null ? null : toApiError(update.error)
  const refused = err === null ? null : err.objectDetail()
  const refusedTag = typeof refused?.tag === 'string' ? refused.tag : null
  const holder = typeof refused?.item_id === 'string' ? refused.item_id : null
  const pendingNumber = form.number.trim()
  const aboutNumber =
    refusedTag !== null && refusedTag === pendingNumber && refusedTag !== (item.number ?? '')

  const numberTaken =
    err?.code === 'tag_taken' && aboutNumber && refusedTag !== null && holder !== null
      ? { tag: refusedTag, itemId: holder, inv }
      : null
  const conflict =
    err?.code === 'tag_taken' && !aboutNumber && refusedTag !== null && holder !== null
      ? { tag: refusedTag, itemId: holder, inv }
      : null
  const numberRetired = err?.code === 'number_retired' && aboutNumber ? refusedTag : null
  const cycle = err?.code === 'cycle'
  const banner =
    err !== null &&
    errors.size === 0 &&
    conflict === null &&
    numberTaken === null &&
    numberRetired === null &&
    !cycle
      ? err
      : null

  const startEditing = () => {
    update.reset()
    setNameMissing(false)
    setEditing(true)
  }
  const stopEditing = () => {
    // Back to what the server has: Cancel means the typing is thrown away, not kept for later.
    setForm(formOf(item))
    setSeeds((n) => n + 1)
    update.reset()
    setEditing(false)
  }
  const hasFacts = item.tags.length > 0 || Object.keys(item.properties).length > 0

  return (
    <Stack gap="md" w="100%">
      <Breadcrumbs inv={inv} path={item.path} currentName={item.name} rootName={inventory.name} />

      {/* The locate chip FIRST, under the trail, as on the apps (`ItemScreen.kt` LocateBlock):
          "where is this" is the question the screen exists to answer. At the root it reads "Top
          level" in words -- a blank line where the location goes is the defect this replaces.
          The parent is the one control that opens that level. Take out of box sits beside it
          because it changes the answer. */}
      <Group gap="xs" align="center" wrap="wrap">
        <Group
          gap={6}
          align="center"
          wrap="nowrap"
          px="sm"
          mih={34}
          maw="100%"
          data-testid="item-locate"
          style={{
            background: 'var(--primary-container)',
            color: 'var(--on-primary-container)',
            borderRadius: 'var(--mantine-radius-md)',
          }}
        >
          <PinIcon />
          {item.parent_id == null ? (
            <Text fw={600} truncate>
              Top level
            </Text>
          ) : (
            <AnchorLink
              to="/inv/$inv/items"
              params={{ inv }}
              search={{ parent: item.parent_id }}
              fw={600}
              c="var(--on-primary-container)"
              underline="always"
              truncate
            >
              {item.path.at(-1)?.name ?? 'another item'}
            </AnchorLink>
          )}
        </Group>
        {caps.write && item.parent_id != null ? (
          <Button
            type="button"
            variant="subtle"
            size="compact-md"
            onClick={() =>
              // The one control in the whole UI that sends parent_id: null.
              update.mutate(
                { parent_id: null },
                { onSuccess: () => toast('Moved to the top level.') },
              )
            }
          >
            Take out of box
          </Button>
        ) : null}
      </Group>

      {/* The number sits with the name because it IS the name, for anyone reading a label off a
          box rather than looking at the thing. Edit is the one door into changing anything on the
          item itself -- view first, as on the apps, rather than a form that is always open. */}
      <Stack gap={6}>
        <Title order={1} tabIndex={-1} style={{ overflowWrap: 'anywhere' }}>
          {item.name}
        </Title>
        {item.number != null || item.quantity !== 1 ? (
          <Group gap="sm" align="center">
            <ItemNumberBadge number={item.number} />
            {item.quantity !== 1 ? (
              <Text c="dimmed" data-testid="item-quantity">
                {item.quantity}×
              </Text>
            ) : null}
          </Group>
        ) : null}
      </Stack>
      {caps.write && !editing ? (
        <ItemActions
          inv={inv}
          id={id}
          onEdit={startEditing}
          onMove={() => setPicking(true)}
          onPutThingsIn={() => {
            putInto.reset()
            setPutting(true)
          }}
          onTrash={() => setConfirming(true)}
        />
      ) : null}
      {/* After a save with Print label on: what became of the label (#420). */}
      <PrintNote inv={inv} item={id} />
      {/* After **Add** on a duplicate hint (#378): what was added, and its Undo. */}
      <AddedLine inv={inv} id={id} name={item.name} />
      <ErrorBanner error={banner} />
      {cycle ? <ErrorText role="alert">That item contains this box</ErrorText> : null}
      {putInto.error === null ? null : (
        <ErrorText role="alert">
          {toApiError(putInto.error).code === 'cycle'
            ? `That holds ${item.name}, so it cannot go inside it.`
            : 'Could not put that in here. Try again.'}
        </ErrorText>
      )}

      {editing ? (
        <form
          ref={formRef}
          noValidate
          aria-label={`Edit ${item.name}`}
          onSubmit={(e) => {
            e.preventDefault()
            if (form.name.trim() === '') {
              setNameMissing(true)
              nameRef.current?.focus()
              return
            }
            // Save is disabled while `buildUpdateItem` is empty (see `dirty`), and a disabled
            // default button also cancels HTML's implicit submission -- so a submit only ever
            // carries a non-empty body. The screen has one answer to "nothing changed", the
            // disabled button, rather than a guard here that nothing could reach. A refused save
            // keeps the form open with its errors; only a saved one closes it.
            update.mutate(buildUpdateItem(item, form), {
              onSuccess: () => {
                setEditing(false)
                toast('Saved.')
              },
            })
          }}
        >
          <Stack gap="md">
            <Paper withBorder radius="lg" p="md" bg="var(--card)">
              <Stack gap="md">
                <TextInput
                  id="name"
                  label="Name"
                  type="text"
                  required
                  maxLength={200}
                  ref={nameRef}
                  value={form.name}
                  onChange={(e) => {
                    setNameMissing(false)
                    setForm({ ...form, name: e.target.value })
                  }}
                  {...(nameMissing ? codeError(true, NAME_REQUIRED) : fieldError(errors, 'name'))}
                />
                <Textarea
                  id="description"
                  label="Description"
                  rows={4}
                  maxLength={10000}
                  value={form.description}
                  onChange={(e) => setForm({ ...form, description: e.target.value })}
                  {...fieldError(errors, 'description')}
                />
                <TextInput
                  id="quantity"
                  label="Quantity"
                  type="number"
                  min={0}
                  max={1000000}
                  w={160}
                  value={form.quantity}
                  onChange={(e) => setForm({ ...form, quantity: Number(e.target.value) })}
                  {...fieldError(errors, 'quantity')}
                />
                {/* Beside the other facts about the item and saved by the same Save, rather than
                    as a control of its own on the badge: the number is a field like the name, and
                    a second write path would need its own pending state, its own failure surface
                    and its own answer to "what happens to the edit in the box below". */}
                <ItemNumberField
                  value={form.number}
                  onChange={(number) => setForm({ ...form, number })}
                  errors={errors}
                  readOnly={false}
                  conflict={numberTaken}
                  retired={numberRetired}
                  description={NUMBER_CLEAR_HELP}
                />
              </Stack>
            </Paper>
            <ImagePicker
              key={seeds}
              alt={item.name}
              current={item.image ?? null}
              value={form.image}
              onPicked={(w) => setForm({ ...form, image: w })}
              onRemoved={() => setForm({ ...form, image: null })}
              disabled={update.isPending}
            />
            <TagInput
              tags={form.tags}
              onChange={(tags) => setForm({ ...form, tags })}
              errors={errors}
              conflict={conflict}
              onScan={() => setScanning(true)}
            />
            <PropertiesEditor
              properties={form.properties}
              onChange={(properties) => setForm({ ...form, properties })}
              errors={errors}
            />
            <Group gap="sm">
              <PendingButton type="submit" disabled={!dirty} pending={update.isPending}>
                {update.isPending ? 'Saving…' : 'Save'}
              </PendingButton>
              <Button type="button" variant="default" onClick={stopEditing}>
                Cancel
              </Button>
            </Group>
          </Stack>
        </form>
      ) : (
        <>
          {item.image != null ? (
            <Photo image={item.image} alt={item.name} size="full" />
          ) : caps.write ? (
            // The apps' dashed "Add a photo": an empty frame that says what goes in it.
            <UnstyledButton
              type="button"
              onClick={startEditing}
              p="lg"
              style={{
                border: '1px dashed var(--border)',
                borderRadius: 'var(--mantine-radius-lg)',
                textAlign: 'center',
              }}
            >
              <Text fw={600} c="var(--mantine-color-anchor)">
                Add a photo
              </Text>
            </UnstyledButton>
          ) : null}
          {item.description.trim() === '' ? null : (
            <Text style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>
              {item.description}
            </Text>
          )}
          {hasFacts || !caps.write ? (
            <ReadOnlyFacts tags={item.tags} properties={item.properties} hideEmpty={caps.write} />
          ) : null}
          {/* `ItemScreen.kt:1037`: a reader who cannot change anything is told why, rather
              than left to infer it from controls that are not there. */}
          {caps.write ? null : <Text c="dimmed">Viewer in {inventory.name}</Text>}
        </>
      )}

      {/* What was bought, and its receipt (#377). Free: no AI anywhere in it -- except the AI
          receipt reader, which belongs with the receipt it reads. */}
      <PurchaseSection
        inv={inv}
        item={item}
        canWrite={caps.write}
        months={inventory.default_warranty_months ?? 24}
        receiptAi={
          caps.write && ai.receipts === true ? (
            <DemoLock>
              <ButtonLink
                to="/inv/$inv/receipts/new"
                params={{ inv }}
                search={{ item: id }}
                variant="default"
              >
                {RECEIPT_ENTRY_ITEM}
              </ButtonLink>
            </DemoLock>
          ) : null
        }
      />

      {/* Warranty and maintenance reminders (spec 2026-12-25-reminders). */}
      <RemindersSection
        inv={inv}
        id={id}
        warrantyUntil={item.purchase?.warranty_until ?? null}
        canWrite={caps.write}
      />

      <Paper component="section" withBorder radius="lg" p="md" bg="var(--card)">
        <Stack gap="sm" align="flex-start">
          <Title order={2} fz="lg">
            {insideHeading(item.child_count)}
          </Title>
          {/* Nothing under an empty heading: it already says "nothing yet", and **Add inside**
              is in the actions above. The old "Nothing is in this yet" + "Open inside" (into an
              empty level) said the same thing three times (review r1, P3). */}
          {item.child_count === 0 ? null : (
            <>
              {/* Six cards, and a way through only when there is a seventh. The old list was
                  every loaded child as a bare link plus an unconditional "Browse what is
                  inside", so an item with two children offered a door to a room the reader
                  could already see all of (`ItemScreen.kt:95`). */}
              <SimpleGrid
                component="ul"
                cols={{ base: 2, sm: 3 }}
                spacing="sm"
                p={0}
                m={0}
                w="100%"
                style={{ listStyle: 'none' }}
              >
                {children.items.slice(0, CHILD_CARDS).map((c) => (
                  <ItemCard key={c.id} inv={inv} item={c} />
                ))}
              </SimpleGrid>
              {item.child_count > CHILD_CARDS ? (
                <AnchorLink to="/inv/$inv/items" params={{ inv }} search={{ parent: id }}>
                  See all {item.child_count}
                </AnchorLink>
              ) : null}
              {/* A label for everything in this box. Composed only when it holds something — a control
                  that would print an empty sheet is a control that lies about what it does — and only
                  for an editor, because minting a tag is a write. It prints the children this screen has
                  LOADED, which is what the sheet can name. */}
              {caps.write && children.items.length > 0 ? (
                <DemoLock>
                  <ButtonLink
                    to="/inv/$inv/labels"
                    params={{ inv }}
                    search={{ items: children.items.map((c) => c.id).join(',') }}
                    variant="default"
                    size="compact-md"
                  >
                    Print labels for contents
                  </ButtonLink>
                </DemoLock>
              ) : null}
              {/* The insurance report scoped to this box: every role, as on the overview. */}
              <Stack gap={4} mt="xs">
                <Text fw={600}>{REPORT_TITLE}</Text>
                <Text size="sm" c="dimmed">
                  {BOX_REPORT_SENTENCE}
                </Text>
                <ReportLinks inventoryId={inv} boxId={id} />
              </Stack>
            </>
          )}
        </Stack>
      </Paper>

      {/* `ItemScreen.kt:947`. `created_at` and `updated_at` are on every `ItemDto` and were
          rendered nowhere, so the screen could not answer "is this the one I put in last week". */}
      <Text size="sm" c="dimmed">
        Added {formatDate(item.created_at)} · changed {formatRelative(item.updated_at)}
      </Text>

      {/* Beside the tag editor rather than on its own screen: sticking a QR label on a box and
          scanning it straight into the item is the one-handed flow the tags exist for. The
          scanned text is appended, never substituted -- an item may carry up to 100 tags -- and
          a duplicate is dropped for the reason `TagInput`'s own Add drops one, which is that the
          API answers 422 for two equal tags on one item. */}
      <QrScanner
        open={scanning}
        onClose={() => setScanning(false)}
        onRead={(text) => {
          setScanning(false)
          // The app's one normaliser (`lib/codePayload.ts`): a printed label becomes its tag, anything
          // else stands as it is, and a payload that cannot be a tag is refused with the sentence that
          // names the rule instead of being silently dropped.
          const read = normaliseCodePayload(text)
          if ('refused' in read) {
            toast(read.refused)
            return
          }
          const t = read.tag
          // Say so. A code the item already carries used to close the dialog and do nothing --
          // identical in every signal to a failed decode, with Save still disabled, so the
          // reader's next move is to scan the same label again.
          if (form.tags.includes(t)) {
            toast(`${t} is already on this item.`)
            return
          }
          // The item's own number as one of its own tags is a 422 on `tags` (API spec section
          // 9), and the number is not in `form.tags` for the check above to catch. Refused
          // locally for the same reason a duplicate is: the label is in the reader's hand and
          // the answer is already known.
          if (t === form.number.trim()) {
            toast(`${t} is this item's number.`)
            return
          }
          setForm({ ...form, tags: [...form.tags, t] })
        }}
      />

      <ItemPicker
        open={picking}
        inv={inv}
        excludeId={id}
        title={`Move ${item.name} into…`}
        onCancel={() => setPicking(false)}
        onPick={(target) => {
          setPicking(false)
          update.mutate({ parent_id: target }, { onSuccess: () => toast('Moved.') })
        }}
      />

      <ItemPicker
        open={putting}
        inv={inv}
        excludeId={id}
        title={`Put things in ${item.name}`}
        confirmLabel="Put in"
        searchLabel="Search for the thing to put in"
        withRoot={false}
        onCancel={() => setPutting(false)}
        onPick={(thing, picked) => {
          setPutting(false)
          if (thing === null) return
          putInto.mutate(
            { id: thing, into: id },
            { onSuccess: () => toast(`Put ${picked?.name ?? 'it'} in ${item.name}.`) },
          )
        }}
      />

      <ConfirmDialog
        open={confirming}
        title={`Move ${item.name} to the trash`}
        body={trashBody(item.child_count)}
        confirmWord={item.name}
        confirmLabel="Move to trash"
        destructive
        busy={trash.isPending}
        error={trash.error}
        onCancel={() => {
          setConfirming(false)
          // A failed delete's error outlives the dialog, so without this the next one opens with
          // the previous attempt's banner already on it. Task 4's SettingsPage has the same bug.
          trash.reset()
        }}
        onConfirm={() =>
          trash.mutate(id, {
            onSuccess: () => {
              setConfirming(false)
              toast(`${item.name} is in the trash.`)
              void navigate({ to: '/inv/$inv/items', params: { inv }, search: { parent: 'root' } })
            },
          })
        }
      />
    </Stack>
  )
}

/**
 * What you DO to the thing, the same on every platform (review r1, P2 #12): **Edit** is the one
 * filled button, and under it an even grid of secondaries -- Move…, Add inside, Put things in
 * this…, Print label and Trash…, the last in the destructive red with its icon. **Add inside**
 * creates a NEW item in this one; **Put things in this…** moves things that already exist into it
 * (the apps' stow) -- two actions, with the same words on every platform (review r1 parity). On a phone the
 * secondaries sit behind one More menu; from `sm` up they are one row. Editors only -- a viewer
 * has none of these. The ellipses are the screen's word for "this opens a dialog".
 *
 * A block under the name rather than the apps' sticky bottom bar, on purpose: a bar pinned over a
 * scrolling page covers whatever control scrolls under it, and axe's target-size audit failed the
 * Purchase buttons it sat on, at 390px and at 1280px. An app screen is a fixed frame with the bar
 * outside the list; a web page is not.
 */
function ItemActions({
  inv,
  id,
  onEdit,
  onMove,
  onPutThingsIn,
  onTrash,
}: {
  inv: string
  id: string
  onEdit: () => void
  onMove: () => void
  onPutThingsIn: () => void
  onTrash: () => void
}) {
  // From `sm` up the bar is ONE row: Edit, the secondaries at their own widths, and Trash… at the
  // far end, where a destructive action belongs. The phone's even two-column grid, stretched to
  // 880 px, left Edit alone on a row and Trash… floating in a cell (design review r2).
  const wide =
    useMediaQuery('(min-width: 48em)', false, { getInitialValueInEffect: false }) === true
  const [more, setMore] = useState(false)
  const panelId = useId()
  // In the phone's More panel every button fills its cell and may wrap its label onto a second
  // line: a Mantine label never wraps and clips, so at 390 px "Put things in this…" read "Put
  // things in t" (final verification 2026-12-11).
  const fit = wide
    ? {}
    : ({
        fullWidth: true,
        h: 'auto',
        mih: 'var(--button-height)',
        py: 6,
        styles: { label: { whiteSpace: 'normal', textAlign: 'center' } },
      } as const)
  const secondaries = (
    <>
      <Button type="button" variant="default" onClick={onMove} {...fit}>
        Move…
      </Button>
      <ButtonLink
        to="/inv/$inv/items/new"
        params={{ inv }}
        search={{ parent: id }}
        variant="default"
        {...fit}
      >
        Add inside
      </ButtonLink>
      <Button type="button" variant="default" onClick={onPutThingsIn} {...fit}>
        Put things in this…
      </Button>
      {/* Spec "Printing": a 25 mm QR label for this one thing. Demo plan Task 13: the demo
            prints nothing, so the print action is greyed out. */}
      <DemoLock>
        <ButtonLink
          to="/inv/$inv/labels"
          params={{ inv }}
          search={{ items: id }}
          variant="default"
          {...fit}
        >
          Print label
        </ButtonLink>
      </DemoLock>
    </>
  )
  // Destructive everywhere, and never only a colour: theme.md section 3's inline destructive, a
  // ghost with red words AND the trash icon.
  const trash = (
    <Button
      type="button"
      variant="subtle"
      color="danger"
      leftSection={<TrashIcon />}
      onClick={onTrash}
      data-destructive="true"
      {...fit}
      {...(wide ? { ml: 'auto' } : {})}
    >
      Trash…
    </Button>
  )
  if (wide) {
    return (
      <Group role="toolbar" aria-label="Item actions" gap="xs" wrap="wrap">
        <Button type="button" variant="filled" leftSection={<PencilIcon />} onClick={onEdit}>
          Edit
        </Button>
        {secondaries}
        {trash}
      </Group>
    )
  }
  /**
   * The phone: Edit, and everything else behind one More button (web audit 2026-12-25, #12). The
   * two-column grid of six buttons was four rows -- about 290 px -- between the name and the
   * photograph, which pushed the photograph below the fold on a 390 x 844 screen. More is a
   * disclosure (`aria-expanded` + the panel it controls) holding the same buttons as the wide bar,
   * not a Mantine `Menu`: that renders a `role="presentation"` focus target inside `role="menu"`,
   * which axe fails as aria-required-children (critical) in a11y.mjs.
   */
  return (
    <Stack gap="xs">
      <Group role="toolbar" aria-label="Item actions" gap="xs" wrap="nowrap">
        <Button
          type="button"
          variant="filled"
          leftSection={<PencilIcon />}
          onClick={onEdit}
          style={{ flex: 1 }}
        >
          Edit
        </Button>
        <Button
          type="button"
          variant="default"
          aria-label="More actions"
          aria-expanded={more}
          aria-controls={panelId}
          onClick={() => setMore((m) => !m)}
        >
          More
        </Button>
      </Group>
      {more ? (
        <SimpleGrid id={panelId} cols={2} spacing="xs" verticalSpacing="xs">
          {secondaries}
          {trash}
        </SimpleGrid>
      ) : null}
    </Stack>
  )
}

/**
 * Tags and properties, read only. A viewer is told "None." for an empty one -- they cannot add
 * one, and a missing heading would read as a screen that failed to load. An editor's view leaves
 * an empty one out: Edit is where they are added, and two "None." rows are noise.
 */
function ReadOnlyFacts({
  tags,
  properties,
  hideEmpty,
}: {
  tags: string[]
  properties: Record<string, string>
  hideEmpty: boolean
}) {
  const noProps = Object.keys(properties).length === 0
  return (
    <Paper withBorder radius="lg" p="md" bg="var(--card)">
      <Stack gap="sm">
        {hideEmpty && tags.length === 0 ? null : (
          <>
            <Title order={2} fz="lg">
              Tags
            </Title>
            {tags.length === 0 ? <Text c="dimmed">None.</Text> : <Text>{tags.join(', ')}</Text>}
          </>
        )}
        {hideEmpty && noProps ? null : (
          <Title order={2} fz="lg">
            Properties
          </Title>
        )}
        {hideEmpty && noProps ? null : noProps ? (
          <Text c="dimmed">None.</Text>
        ) : (
          <dl style={{ margin: 0 }}>
            {Object.entries(properties).map(([k, v]) => (
              <div key={k}>
                <Text component="dt" fw={600} size="sm">
                  {k}
                </Text>
                <Text component="dd" ml={0} mb="xs">
                  {v}
                </Text>
              </div>
            ))}
          </dl>
        )}
      </Stack>
    </Paper>
  )
}
