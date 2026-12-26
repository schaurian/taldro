import {
  Button,
  Card,
  Group,
  Menu,
  Paper,
  SegmentedControl,
  Stack,
  Text,
  TextInput,
  Title,
} from '@mantine/core'
import { useNavigate } from '@tanstack/react-router'
import { useState } from 'react'

import { aiCounter, FIND_HINT, FIND_OPTION } from '@/ai/copy'
import { Box64, CandidateRow, FindByPhoto } from '@/ai/FindByPhoto'
import { useMyAi } from '@/ai/useAi'
import { toApiError } from '@/api/errors'
import type { ItemDto } from '@/api/types'
import { useAi } from '@/api/useServerInfo'
import { Breadcrumbs } from '@/components/Breadcrumbs'
import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import { ItemNumberLine } from '@/components/ItemNumber'
import { ItemPicker } from '@/components/ItemPicker'
import { AnchorLink, ButtonLink, MenuItemLink } from '@/components/links'
import { Photo, photoKind } from '@/components/Photo'
import { QrScanner } from '@/components/QrScanner'
import { StatusIcon } from '@/components/StatusIcon'
import { useToast } from '@/components/Toasts'
import { normaliseCodePayload } from '@/lib/codePayload'
import { formatDate } from '@/lib/format'
import { useInfiniteItems } from '@/lib/useInfiniteItems'
import { useInventories } from '@/routes/inventories/useInventories'
import { useAttachTag, useItemQuery } from '@/routes/items/useItem'
import { STALE_ROW, isStaleRow, useRestoreItem } from '@/routes/trash/useTrash'

import { lookupStateIcon, lookupStateLabel, notRecordedCopy, stripHeading } from './state'
import type { LookupState } from './state'
import { useGlobalLookup, useScopedLookup } from './useLookup'

/** One name for the screen, on every platform (design review r1, #7). */
export const LOOKUP_TITLE = 'Look up'
export const LOOKUP_SCOPE_LABEL = 'Where to look'
export const LOOKUP_SCOPE_HERE = 'This inventory'
export const LOOKUP_SCOPE_ALL = 'All inventories'

/**
 * One component for both lookups. `inv === null` is the cross-inventory search.
 *
 * The manual field comes first and is focused first, always. The camera is an accelerator, not
 * the interface: it is unavailable on a desktop without a webcam, refused in an insecure
 * context, and useless for an NFC tag whose id somebody read off a label.
 *
 * It composes in the order `ResolveSheet.kt:135-208` composes: the state line, then where the
 * thing is, then the thing, then what is around it, then the actions.
 */
export function LookupView({
  inv,
  inventoryName,
  tag,
  onTagChange,
  canWrite = false,
  reuseNumbers = false,
  scope,
}: {
  inv: string | null
  /** The inventory's name, for the root crumb of a hit's trail (row B1). */
  inventoryName?: string
  tag: string
  onTagChange: (t: string) => void
  /**
   * May the reader change this inventory -- restore a hit that is in the trash, or start a new
   * item on the tag? `caps.write`, handed down rather than read here, because this component
   * also renders `/scan`, which is outside every inventory and where `useInventory()` would
   * throw. Default false: the cross-inventory screen has no inventory to have caps in, and a
   * control that is not offered is a 403 that cannot happen.
   */
  canWrite?: boolean
  /**
   * The inventory's `reuse_numbers`. Handed down from the summary the scoped screen already
   * holds, for the same reason the caps are. It decides one thing here: whether a RETIRED number
   * can be put on a new item, or whether offering that would be a button that 409s.
   */
  reuseNumbers?: boolean
  /**
   * The "This inventory / All inventories" switch, inside an inventory (design review r1, #8).
   * Absent only on the bare `/scan` fallback, which has no inventory to switch back to.
   */
  scope?: { inv: string; all: boolean; onChange: (all: boolean) => void }
}) {
  const [typed, setTyped] = useState(tag)
  const [scanning, setScanning] = useState(false)
  /**
   * **AI photo** (#342): closed until it is asked for, because it is a camera and a provider
   * call and neither belongs on a screen somebody opened to type a tag into.
   */
  const [finding, setFinding] = useState(false)
  const ai = useAi()
  const navigate = useNavigate()
  // The inventory a photo is matched against: this one, or -- under "All inventories" -- the one
  // whose Look up this is, so the AI photo is on the screen whichever way the switch is set
  // (design review r2: the two Look up pages differed by the scope switch and the AI photo).
  const findInv = inv ?? scope?.inv ?? null
  const mine = useMyAi(ai.find && findInv !== null)
  const counter = aiCounter(mine.data)
  const scoped = useScopedLookup(inv ?? '', inv === null ? '' : tag)
  const global = useGlobalLookup(inv === null ? tag : '')
  const restore = useRestoreItem(inv ?? '')
  const toast = useToast()

  const scopedError = scoped.isError ? toApiError(scoped.error) : null
  const scopedMiss = scopedError?.code === 'not_found'
  /**
   * A miss with a reason. The API distinguishes "nothing here has ever held this" from "an item
   * held it as its NUMBER and was deleted", and only the second is a fact about the inventory's
   * own history: the string stays taken, so the reader who cannot find the box is not in the
   * wrong inventory -- the box is gone. `details.reason === 'retired'`, API spec section 9.
   */
  const retiredMiss =
    scopedError !== null &&
    scopedError.code === 'not_found' &&
    scopedError.objectDetail()?.reason === 'retired'
  /**
   * A failed restore, which used to be reported NOWHERE: `restore.error` was rendered by nothing
   * and `restore.mutate` passed no `onError`, so a 500 produced no alert, no toast and no change
   * on screen at all -- and the only move left was to press the button again and get another
   * 500. Same split as the trash screen: a stale row is not a failure the reader can act on and
   * goes to the toast where the press happened; everything else is a banner.
   */
  const restoreFailed = isStaleRow(restore.error) ? null : restore.error

  /**
   * The state line (`resolve.variant`, parity row R1). One of the seven sentences the app says,
   * or null before there is a state to describe. The app renders it above every answer, which is
   * what turns a card into an answer to the question that was asked.
   */
  const state: LookupState | null =
    inv !== null && scoped.isSuccess
      ? scoped.data.deleted_at == null
        ? 'here'
        : 'trashed'
      : inv !== null && retiredMiss
        ? 'retired'
        : inv !== null && scopedMiss
          ? 'unknown'
          : inv !== null && scopedError !== null
            ? 'failed'
            : inv === null && global.isSuccess && global.data.matches.length === 1
              ? 'elsewhere'
              : inv === null && global.isSuccess && global.data.matches.length > 1
                ? { several: global.data.matches.length }
                : inv === null && global.isError
                  ? 'failed'
                  : null

  return (
    // The shell's one content column sets the width (`CONTENT_WIDTH`), here as on every screen.
    <Stack gap="md" w="100%">
      <Title order={1} tabIndex={-1}>
        {LOOKUP_TITLE}
      </Title>

      {scope === undefined ? null : (
        <SegmentedControl
          aria-label={LOOKUP_SCOPE_LABEL}
          value={scope.all ? 'all' : 'here'}
          onChange={(v) => scope.onChange(v === 'all')}
          data={[
            { value: 'here', label: LOOKUP_SCOPE_HERE },
            { value: 'all', label: LOOKUP_SCOPE_ALL },
          ]}
          style={{ alignSelf: 'flex-start' }}
        />
      )}

      <Paper withBorder radius="lg" p="md" bg="var(--card)">
        <form
          onSubmit={(e) => {
            e.preventDefault()
            // The same normaliser as the camera's: a label's link typed or pasted into the box
            // (`<public ui url>/t/<tt-…>`) is looked up by its tag, not as a URL that matches
            // nothing. Anything else stands as typed, trimmed.
            const read = normaliseCodePayload(typed)
            if ('refused' in read) {
              toast(read.refused)
              return
            }
            setTyped(read.tag)
            onTagChange(read.tag)
          }}
        >
          <Stack gap="sm">
            <Group align="flex-end" gap="sm" wrap="wrap">
              <TextInput
                id="tag"
                // `LookupPanel.kt:144`: the box takes a tag OR a number, and a label naming only
                // one of the two is why somebody with a printed number in their hand walks away.
                label="Tag or code"
                type="text"
                autoFocus
                autoComplete="off"
                autoCapitalize="off"
                spellCheck={false}
                value={typed}
                onChange={(e) => setTyped(e.target.value)}
                style={{ flex: '1 1 16rem', minWidth: 0 }}
              />
              <Button type="submit" disabled={typed.trim() === ''}>
                Look up
              </Button>
              <Button type="button" variant="default" onClick={() => setScanning(true)}>
                Scan a QR code
              </Button>
            </Group>
            <Text size="sm" c="dimmed">
              Type or paste a tag or number, or scan a QR code. Capital letters count.
            </Text>
          </Stack>
        </form>
      </Paper>

      {/* The second way in, under the one that is always right: a photograph of the thing
          itself, matched against this inventory by the provider (#342). `inv === null` -- the
          cross-inventory `/scan` screen -- never renders it: a find is scoped to one inventory
          and that screen has none. The `ai.find` guard is what makes the option disappear on a
          server with no provider, where its only possible answer would be a 503. */}
      {findInv !== null && ai.find ? (
        <Paper withBorder radius="lg" p="md" bg="var(--card)">
          <Stack gap="sm">
            {/* The opener is replaced by the surface rather than standing beside it: the
                surface's own action carries the same name -- it is the control that spends --
                and two buttons called "AI photo" on one screen is one name for two gestures. */}
            {finding ? null : (
              <Group>
                <Button type="button" variant="default" onClick={() => setFinding(true)}>
                  {FIND_OPTION}
                </Button>
              </Group>
            )}
            <Text size="sm" c="dimmed">
              {FIND_HINT}
            </Text>
            {finding ? (
              <FindByPhoto
                inv={findInv}
                canWrite={canWrite}
                generic={ai.generic}
                counter={counter}
                onCreate={(draft) => {
                  // The draft travels in the router's STATE and never in the search string: it
                  // is prose, and a URL carrying it would be unreadable, would be in the
                  // history and would be in every log the browser keeps (Decided question 4).
                  // The photograph travels in memory; see `ai/photoHandoff.ts`.
                  void navigate({
                    to: '/inv/$inv/items/new',
                    params: { inv: findInv },
                    state: { draft },
                  })
                }}
              />
            ) : null}
          </Stack>
        </Paper>
      ) : null}

      <QrScanner
        open={scanning}
        onClose={() => setScanning(false)}
        onRead={(text) => {
          // One normaliser, the app's (`lib/codePayload.ts`): a printed label carries
          // `<public ui url>/t/<tt-…>`, and it is the TAG that has to be looked up, not the URL. Every
          // other payload — a product barcode, another URL — is trimmed and stands as it is, and one
          // that cannot be a tag at all is refused with the sentence that names the rule.
          const read = normaliseCodePayload(text)
          setScanning(false)
          if ('refused' in read) {
            toast(read.refused)
            return
          }
          setTyped(read.tag)
          onTagChange(read.tag)
        }}
      />

      {/* A scoped miss is a 404 and is not an error to bannerise. `onRetry` on both, because
          `Resolution.Failed`'s one action on the sheet is **Retry** (row R15) and a banner with
          no way forward is the state this screen was leaving the reader in. */}
      <ErrorBanner
        error={scopedMiss ? null : (scoped.error ?? global.error)}
        onRetry={() => {
          if (inv === null) void global.refetch()
          else void scoped.refetch()
        }}
      />
      <ErrorBanner error={restoreFailed} />

      {state === null ? null : (
        <Text fw={600} data-testid="lookup-state">
          <StatusIcon
            name={lookupStateIcon(state)}
            {...(state === 'failed' ? { tone: 'destructive' as const } : {})}
          />
          {lookupStateLabel(state)}
        </Text>
      )}

      {/* `ResolveSheet.kt:151-157`: a reader who can change nothing is told so, rather than left
          to work it out from the controls that are not there (row R16). */}
      {inv !== null && !canWrite && (scoped.isSuccess || scopedMiss) ? (
        <Text c="dimmed">Viewer in this inventory</Text>
      ) : null}

      {/* Two misses, and they are not the same answer. "Nobody here has this" sends the reader
          to the other inventories and offers a fresh start on the label; "this number belonged
          to something that was deleted" is the end of the search -- /scan would be a dead end
          too, because the cross-inventory lookup does not list a retired number either. */}
      {inv !== null && retiredMiss ? (
        <EmptyState
          title="This number belonged to an item that was deleted"
          body={
            <>
              Numbers of deleted items stay taken in this inventory, so nothing carries it now. An
              owner can change that in the inventory&rsquo;s settings.
            </>
          }
          action={
            // Offered only where it can succeed. Claiming a retired number is a 409
            // `number_retired` while the inventory retires them, so without `reuse_numbers` this
            // is a form that fills itself in and is then refused. `?number=`, not `?tag=`: the
            // string was this inventory's NUMBER, and seeding it as a tag would claim it as a
            // different kind of thing in a different place.
            canWrite && reuseNumbers ? (
              <ButtonLink to="/inv/$inv/items/new" params={{ inv }} search={{ number: tag }}>
                New item on this number
              </ButtonLink>
            ) : null
          }
        />
      ) : inv !== null && scopedMiss ? (
        <FreshTag inv={inv} tag={tag} canWrite={canWrite} />
      ) : null}

      {inv !== null && scoped.isSuccess ? (
        <Hit
          inv={inv}
          {...(inventoryName === undefined ? {} : { inventoryName })}
          tag={tag}
          item={scoped.data}
          canWrite={canWrite}
          onRestore={() =>
            restore.mutate(scoped.data.id, {
              onSuccess: (back) => toast(`${back.name} is back.`),
              // Somebody else already restored or purged it. `useRestoreItem` has invalidated
              // this lookup along with the trash, so the hit is on its way to saying the item is
              // live; this says why it changed under the reader.
              onError: (e) => {
                if (isStaleRow(e)) toast(STALE_ROW)
              },
            })
          }
        />
      ) : null}

      {/* The cross-inventory endpoint answers 200 with an empty array for a miss. Treating
          that as an error would put a red banner on a perfectly successful request. */}
      {inv === null && global.isSuccess && global.data.matches.length === 0 ? (
        <EmptyState
          title="No match"
          body="No item in any of your inventories carries that tag."
          action={<CreateElsewhere tag={tag} />}
        />
      ) : null}

      {inv === null && global.isSuccess && global.data.matches.length > 0 ? (
        <Stack component="ul" gap="sm" p={0} style={{ listStyle: 'none' }} aria-label="Matches">
          {/* The same row a find's candidate is drawn with (`ai/FindByPhoto.tsx`): one row for
              "an item you could mean", wherever the screen found it. */}
          {global.data.matches.map((m) => (
            <CandidateRow
              key={`${m.inventory.id}:${m.item.id}`}
              inv={m.inventory.id}
              id={m.item.id}
              name={m.item.name}
              number={m.item.number}
              image={m.item.image ?? null}
              where={`in ${m.inventory.name}${m.item.deleted_at == null ? '' : ' · in the trash'}`}
            />
          ))}
        </Stack>
      ) : null}
    </Stack>
  )
}

/**
 * The cross-inventory miss's one way forward: start an item on this tag, in an inventory the reader may
 * write in (spec "Printing"). One writable inventory is a button; several are a menu; none is nothing at
 * all — the same rule the scoped miss uses, which is that a control that is not offered is a 403 that
 * cannot happen.
 */
function CreateElsewhere({ tag }: { tag: string }) {
  const inventories = useInventories()
  const writable = (inventories.data ?? []).filter((i) => i.role !== 'viewer')
  if (writable.length === 0) return null
  const only = writable[0]
  if (writable.length === 1 && only !== undefined) {
    return (
      <ButtonLink to="/inv/$inv/items/new" params={{ inv: only.id }} search={{ tag }}>
        Create item with this tag
      </ButtonLink>
    )
  }
  return (
    <Menu position="bottom" withinPortal>
      <Menu.Target>
        <Button type="button">Create item with this tag</Button>
      </Menu.Target>
      <Menu.Dropdown>
        {writable.map((i) => (
          <MenuItemLink key={i.id} to="/inv/$inv/items/new" params={{ inv: i.id }} search={{ tag }}>
            {i.name}
          </MenuItemLink>
        ))}
      </Menu.Dropdown>
    </Menu>
  )
}

/**
 * A tag nothing in this inventory carries (`Resolution.Unknown`, row R13).
 *
 * Two ways forward, as the sheet has two: start a new item on the label, or put the label on an
 * item that already exists. The second is the one this screen was missing — sticking a fresh
 * NFC sticker on the box you already have in the app is the flow the tags exist for, and without
 * it the reader had to find the item by name and type the tag in by hand.
 */
function FreshTag({ inv, tag, canWrite }: { inv: string; tag: string; canWrite: boolean }) {
  const [picking, setPicking] = useState(false)
  const attach = useAttachTag(inv)
  const toast = useToast()

  return (
    <>
      <EmptyState
        // `ResolveSheet.kt:333`. The STATE line above already says "This tag is not used yet";
        // the panel's own heading is the app's two-word one, so the sentence is not said twice.
        title="New tag"
        body={
          <>
            It may be in another inventory —{' '}
            <AnchorLink
              to="/inv/$inv/lookup"
              params={{ inv: inv ?? '' }}
              search={{ tag, all: true }}
            >
              search all inventories
            </AnchorLink>
            .
          </>
        }
        // Or the label is simply blank: a fresh tag in the reader's hand, and this is the one
        // screen that already knows which. `caps.write`, hidden rather than disabled, for the
        // reason Restore is.
        action={
          canWrite ? (
            <Group gap="sm" justify="center" wrap="wrap">
              <ButtonLink to="/inv/$inv/items/new" params={{ inv }} search={{ tag }}>
                New item on this tag
              </ButtonLink>
              <Button type="button" variant="default" onClick={() => setPicking(true)}>
                Attach to an existing item…
              </Button>
            </Group>
          ) : null
        }
      />
      <ErrorBanner error={attach.error} />
      <ItemPicker
        open={picking}
        inv={inv}
        title={`Put ${tag} on…`}
        confirmLabel="Attach here"
        onCancel={() => setPicking(false)}
        onPick={(id, row) => {
          setPicking(false)
          // The root row is "no parent", which is a place rather than a thing a tag can go on.
          if (id === null || row === undefined) return
          // A PATCH replaces the whole array, so the tags the item already holds go back with
          // the new one. A tag it already carries is not sent twice: two equal tags in one body
          // is a 422 (API spec section 9).
          const tags = row.tags.includes(tag) ? row.tags : [...row.tags, tag]
          attach.mutate({ id, tags }, { onSuccess: (on) => toast(`${tag} is on ${on.name}.`) })
        }}
      />
    </>
  )
}

/**
 * The scoped answer is one item, never a list, so this is a single row rather than a list of
 * one -- a `ul` with one `li` announces "list, 1 item" to say nothing a reader needed.
 *
 * Same chrome as a cross-inventory row on purpose: the two screens show the same thing and
 * should not look like two different answers.
 */
function Hit({
  inv,
  inventoryName,
  tag,
  item,
  canWrite,
  onRestore,
}: {
  inv: string
  inventoryName?: string
  /** The tag that was looked up: first among the tags a new item would start with. */
  tag: string
  item: ItemDto
  canWrite: boolean
  onRestore: () => void
}) {
  const trashed = item.deleted_at != null
  /**
   * The place block (row R3). `GET /lookup/{tag}` answers an `ItemDto`, which carries no
   * ancestor path, so the trail costs one more request — the same one the item screen makes,
   * against the same key, so opening the item afterwards is free.
   *
   * Not asked for a trashed hit at all: `get_item` runs with `include_trashed = false`, so it
   * would 404, and a trashed item's former location is withdrawn on purpose anyway.
   */
  const detail = useItemQuery(inv, trashed ? '' : item.id)
  const parentName = detail.isSuccess ? (detail.data.path.at(-1)?.name ?? null) : null
  return (
    <Stack gap="sm">
      {trashed ? (
        <Text c="dimmed">{notRecordedCopy(true)}</Text>
      ) : detail.isSuccess ? (
        // Nothing at all while it is in flight: a trail that paints "Top level" and then
        // corrects itself is worse than a trail that arrives a moment late.
        <Breadcrumbs
          inv={inv}
          path={detail.data.path}
          currentName={detail.data.name}
          {...(inventoryName === undefined ? {} : { rootName: inventoryName })}
        />
      ) : null}

      <Card withBorder radius="lg" padding="sm" bg="var(--card)">
        <Stack gap="sm">
          <Group gap="md" wrap="nowrap" align="center">
            <Box64>
              <Photo
                image={item.image ?? null}
                alt={item.name}
                size="thumb"
                kind={photoKind(item)}
              />
            </Box64>
            <Stack gap={4} align="flex-start" style={{ flex: '1 1 12rem', minWidth: 0 }}>
              <AnchorLink to="/inv/$inv/items/$id" params={{ inv, id: item.id }} fw={600}>
                {item.name}
              </AnchorLink>
              {/* The string that was typed may have been the number, and an answer carrying the
                  number is a match the reader can check against the label in their hand. */}
              <ItemNumberLine number={item.number} />
              {/* Lookups return trashed items too, with deleted_at set, precisely so a restore can
                  be offered right here (API spec section 9). Said to every role: a viewer who
                  cannot restore it still has to be told where it went, which is the same reason
                  the trash screen is readable by all. `ResolveSheet.kt::TrashedLine` -- the date
                  and what went with it, because "This item is in the trash." answers neither
                  "since when" nor "what else did I lose". */}
              {trashed ? (
                <Text size="sm" c="dimmed">
                  In the trash since {formatDate(item.deleted_at)}
                  {item.child_count > 0
                    ? ` — ${item.child_count} things inside it went with it`
                    : ''}
                </Text>
              ) : null}
            </Stack>
          </Group>

          {/* The actions are `caps.write` -- hidden rather than disabled, which is what makes the
              403 unreachable rather than merely unlikely. Their own row, under the photo and the
              text rather than in the text column beside a 64px photo: that column is what is left
              of a phone screen, and a button in it ran past the card's edge and lost the end of
              its label. Here they get the card's full width and wrap onto a second line when even
              that is not enough. */}
          {trashed && canWrite ? (
            <Stack gap="xs">
              <Group gap="xs" wrap="wrap">
                <Button type="button" variant="default" size="compact-md" onClick={onRestore}>
                  Restore
                </Button>
                {/* The other half of the owner's rule: the old one may stay gone. The new item
                    starts with EVERY tag the trashed one holds, the scanned one first -- "not
                    found any more with the NFC or QR code or number" is all of them, not just the
                    one in the reader's hand -- and the create screen lets any label that is not
                    being reused be taken off before saving. Binding them is a plain POST: the API
                    lets the trashed holder yield each tag and keeps that item in the trash
                    without them (`api/src/items/tags.rs::replace_tags`). */}
                <ButtonLink
                  to="/inv/$inv/items/new"
                  params={{ inv }}
                  search={{ tag: [tag, ...item.tags.filter((t) => t !== tag)] }}
                  variant="default"
                  size="compact-md"
                >
                  Create a new item on this tag
                </ButtonLink>
              </Group>
              {item.tags.length > 1 ? (
                <Text size="sm" c="dimmed">
                  The new item takes all {item.tags.length} of its tags.
                </Text>
              ) : null}
            </Stack>
          ) : null}

          {/* `ResolveSheet.kt:822-841`: a hit HERE can also be elsewhere, and the scoped lookup
              never said so. The same link the miss carries, for the same reason (row R9). */}
          {trashed ? null : (
            <Text size="sm" c="dimmed">
              It may also be in another inventory —{' '}
              <AnchorLink
                to="/inv/$inv/lookup"
                params={{ inv: inv ?? '' }}
                search={{ tag, all: true }}
                size="sm"
              >
                search all inventories
              </AnchorLink>
              .
            </Text>
          )}
        </Stack>
      </Card>

      {trashed ? null : <PlaceStrip inv={inv} item={item} parentName={parentName} />}
    </Stack>
  )
}

/** How many tiles the strip carries. `SheetStrip.MAX_TILES` on the app side. */
const STRIP_TILES = 8

/**
 * 4.1, item 5 — THE PLACE STRIP. A scanned box shows what is inside it; anything else shows what
 * shares its box, with the thing that was looked up FIRST, ringed and captioned "this one".
 *
 * This is what turns the answer from a record of an item into a picture of a place: the reader
 * recognises the shelf faster than they parse "Kitchen › Garage › Shelf B › Bin 4".
 */
function PlaceStrip({
  inv,
  item,
  parentName,
}: {
  inv: string
  item: ItemDto
  /** Read off the hit's own `path`, one component up, rather than fetched a second time here. */
  parentName: string | null
}) {
  const box = item.child_count > 0
  const around = useInfiniteItems(inv, box ? item.id : (item.parent_id ?? 'root'), '')

  const others = around.items.filter((i) => i.id !== item.id)
  // A heading over nothing is worse than no heading at all, so an empty strip is no strip.
  if (others.length === 0) return null
  const tiles = box ? others.slice(0, STRIP_TILES) : [item, ...others.slice(0, STRIP_TILES - 1)]

  return (
    <Stack gap="xs">
      <Text size="sm" fw={600} c="dimmed">
        {stripHeading(item.child_count, parentName)}
      </Text>
      <Group
        component="ul"
        gap="sm"
        p={0}
        align="flex-start"
        style={{ listStyle: 'none' }}
        aria-label="Around it"
      >
        {tiles.map((t) => {
          const isSelf = t.id === item.id
          return (
            <Stack
              component="li"
              key={t.id}
              gap={2}
              w={72}
              style={
                // Offset, so the ring sits clear of the photo and the words rather than on them.
                isSelf
                  ? { outline: '2px solid var(--foreground)', outlineOffset: 3, borderRadius: 8 }
                  : undefined
              }
            >
              <Photo image={t.image ?? null} alt={t.name} size="thumb" />
              <Text size="xs" lineClamp={2} aria-hidden>
                {t.name}
              </Text>
              {isSelf ? (
                <Text size="xs" c="dimmed">
                  this one
                </Text>
              ) : null}
            </Stack>
          )
        })}
      </Group>
    </Stack>
  )
}
