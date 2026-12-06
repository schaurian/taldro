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
} from '@mantine/core'
import { useNavigate } from '@tanstack/react-router'
import { useState } from 'react'

import { toApiError } from '@/api/errors'
import { buildUpdateItem, formOf } from '@/api/patch'
import type { ItemForm } from '@/api/patch'
import { useInventory } from '@/api/roles'
import type { ItemDetail } from '@/api/types'
import { Breadcrumbs } from '@/components/Breadcrumbs'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { DangerZone } from '@/components/DangerZone'
import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import { fieldError, useFieldErrors } from '@/components/FieldErrors'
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
import { normaliseCodePayload } from '@/lib/codePayload'
import { formatDate, formatRelative } from '@/lib/format'
import { useInfiniteItems } from '@/lib/useInfiniteItems'
import { useAi } from '@/api/useServerInfo'
import { PrintNote } from '@/routes/printers/PrintNote'
import { RECEIPT_ENTRY_ITEM } from '@/routes/receipts/receiptCopy'
import { DemoLock } from '@/demo/DemoLock'

import { AddedLine } from './DuplicateHints'
import { PurchaseSection } from './PurchaseSection'
import { useItemQuery, useTrashItem, useUpdateItem } from './useItem'
import { ErrorText, TrashIcon } from './status'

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
  const [confirming, setConfirming] = useState(false)
  const [scanning, setScanning] = useState(false)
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

  if (detail.isError && toApiError(detail.error).code === 'not_found') {
    return (
      <EmptyState
        title="That item is not here"
        body="It is in the trash, or it was purged, or it belongs to an inventory you are no longer in."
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

  return (
    <Stack gap="md" maw={720} mx="auto" w="100%">
      <Breadcrumbs inv={inv} path={item.path} currentName={item.name} rootName={inventory.name} />

      {/* The locate block FIRST, under the trail: `ItemScreen.kt:280-343` puts "IN", the
          ancestors and then the immediate parent as the one control that opens that level,
          because "where is this" is the question the screen exists to answer. At the root it
          reads "Top level" in words -- a blank line where the location goes is the defect this
          replaces. `Move…` and `Take out of box` belong with it rather than three screens down
          in a card of their own: they are what you do to the answer. */}
      <Group gap="xs" align="center" wrap="wrap">
        <Text size="sm" c="dimmed">
          IN
        </Text>
        {item.parent_id == null ? (
          <Text fw={600}>Top level</Text>
        ) : (
          <AnchorLink
            to="/inv/$inv/items"
            params={{ inv }}
            search={{ parent: item.parent_id }}
            fw={600}
          >
            {item.path.at(-1)?.name ?? 'another item'}
          </AnchorLink>
        )}
        {caps.write ? (
          <>
            <Button type="button" variant="default" onClick={() => setPicking(true)}>
              Move…
            </Button>
            {item.parent_id == null ? null : (
              <Button
                type="button"
                variant="default"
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
            )}
            {/* Spec "Printing": a 25 mm QR label for this one thing. Beside Move… because it belongs
                to the same question — where is this, and what says so on the box. */}
            {/* Demo plan Task 13: the demo prints nothing, so the print action is greyed out. */}
            <DemoLock>
              <ButtonLink
                to="/inv/$inv/labels"
                params={{ inv }}
                search={{ items: id }}
                variant="default"
              >
                Print label
              </ButtonLink>
            </DemoLock>
            {/* Receipts (#377): this item's receipt, read with AI; its line attaches here. */}
            {ai.receipts === true ? (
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
            ) : null}
          </>
        ) : null}
      </Group>

      {/* The number sits with the name because it IS the name, for anyone reading a label off a
          box rather than looking at the thing. */}
      <Group gap="sm" align="center" wrap="wrap">
        <Title order={1} tabIndex={-1}>
          {item.name}
        </Title>
        <ItemNumberBadge number={item.number} />
      </Group>
      {/* After a save with Print label on: what became of the label (#420). */}
      <PrintNote inv={inv} item={id} />
      {/* After **Add** on a duplicate hint (#378): what was added, and its Undo. */}
      <AddedLine inv={inv} id={id} name={item.name} />
      <ErrorBanner error={banner} />
      {cycle ? (
        <ErrorText role="alert">That item contains this box</ErrorText>
      ) : null}

      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          // Save is disabled while `buildUpdateItem` is empty (see `dirty`), and a disabled
          // default button also cancels HTML's implicit submission -- so a submit only ever
          // carries a non-empty body. The screen has one answer to "nothing changed", the
          // disabled button, rather than a guard here that nothing could reach.
          update.mutate(buildUpdateItem(item, form), { onSuccess: () => toast('Saved.') })
        }}
      >
        <Stack gap="md">
          <Paper withBorder radius="lg" p="md" bg="var(--card)">
            <Stack gap="md">
              <div>
                <TextInput
                  id="name"
                  label="Name"
                  type="text"
                  required
                  maxLength={200}
                  readOnly={!caps.write}
                  value={form.name}
                  onChange={(e) => setForm({ ...form, name: e.target.value })}
                  {...fieldError(errors, 'name')}
                />
              </div>

              <div>
                <Textarea
                  id="description"
                  label="Description"
                  rows={4}
                  maxLength={10000}
                  readOnly={!caps.write}
                  value={form.description}
                  onChange={(e) => setForm({ ...form, description: e.target.value })}
                  {...fieldError(errors, 'description')}
                />
              </div>

              <div>
                <TextInput
                  id="quantity"
                  label="Quantity"
                  type="number"
                  min={0}
                  max={1000000}
                  w={160}
                  readOnly={!caps.write}
                  value={form.quantity}
                  onChange={(e) => setForm({ ...form, quantity: Number(e.target.value) })}
                  {...fieldError(errors, 'quantity')}
                />
              </div>

              {/* Beside the other facts about the item and saved by the same Save, rather than
                  as a control of its own on the badge: the number is a field like the name, and
                  a second write path would need its own pending state, its own failure surface
                  and its own answer to "what happens to the edit in the box below". */}
              <ItemNumberField
                value={form.number}
                onChange={(number) => setForm({ ...form, number })}
                errors={errors}
                readOnly={!caps.write}
                conflict={numberTaken}
                retired={numberRetired}
                {...(caps.write ? { description: NUMBER_CLEAR_HELP } : {})}
              />
            </Stack>
          </Paper>

          {caps.write ? (
            <>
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
              <Group>
                <Button
                  type="submit"
                  disabled={update.isPending || !dirty}
                  loading={update.isPending}
                >
                  {update.isPending ? 'Saving…' : 'Save'}
                </Button>
              </Group>
            </>
          ) : (
            <>
              <Photo image={item.image ?? null} alt={item.name} size="full" />
              <ReadOnlyFacts tags={item.tags} properties={item.properties} />
              {/* `ItemScreen.kt:1037`: a reader who cannot change anything is told why, rather
                  than left to infer it from controls that are not there. */}
              <Text c="dimmed">Viewer in {inventory.name}</Text>
            </>
          )}
        </Stack>
      </form>

      {/* What was bought, and its receipt (#377). Free: no AI anywhere in it. */}
      <PurchaseSection
        inv={inv}
        item={item}
        canWrite={caps.write}
        months={inventory.default_warranty_months ?? 24}
      />

      <Paper component="section" withBorder radius="lg" p="md" bg="var(--card)">
        <Stack gap="sm" align="flex-start">
          <Title order={2} fz="lg">
            {insideHeading(item.child_count)}
          </Title>
          {item.child_count === 0 ? (
            <>
              <Text c="dimmed">Nothing is in this yet</Text>
              <AnchorLink to="/inv/$inv/items" params={{ inv }} search={{ parent: id }}>
                Open inside
              </AnchorLink>
            </>
          ) : (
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
            </>
          )}
        </Stack>
      </Paper>

      {/* `ItemScreen.kt:947`. `created_at` and `updated_at` are on every `ItemDto` and were
          rendered nowhere, so the screen could not answer "is this the one I put in last week". */}
      <Text size="sm" c="dimmed">
        Added {formatDate(item.created_at)} · changed {formatRelative(item.updated_at)}
      </Text>

      {caps.write ? (
        <DangerZone title="Trash">
          <Text>
            Everything filed inside this goes to the trash with it. You can restore it later.
          </Text>
          {/* The ellipsis is the screen's word for "this opens a dialog", as on Move… above --
              and it keeps this control's name distinct from the dialog's own confirm button. */}
          <Button
            type="button"
            variant="subtle"
            color="danger"
            leftSection={<TrashIcon />}
            onClick={() => setConfirming(true)}
          >
            Trash…
          </Button>
        </DangerZone>
      ) : null}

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

function ReadOnlyFacts({
  tags,
  properties,
}: {
  tags: string[]
  properties: Record<string, string>
}) {
  return (
    <Paper withBorder radius="lg" p="md" bg="var(--card)">
      <Stack gap="sm">
        <Title order={2} fz="lg">
          Tags
        </Title>
        {tags.length === 0 ? <Text c="dimmed">None.</Text> : <Text>{tags.join(', ')}</Text>}
        <Title order={2} fz="lg">
          Properties
        </Title>
        {Object.keys(properties).length === 0 ? (
          <Text c="dimmed">None.</Text>
        ) : (
          <dl>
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
