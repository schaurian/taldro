import { Button, Card, Group, Paper, Stack, Text, TextInput, Title } from '@mantine/core'
import type { ReactNode } from 'react'
import { useState } from 'react'

import { toApiError } from '@/api/errors'
import type { ItemDto } from '@/api/types'
import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import { ItemNumberLine } from '@/components/ItemNumber'
import { AnchorLink, ButtonLink } from '@/components/links'
import { Photo } from '@/components/Photo'
import { QrScanner } from '@/components/QrScanner'
import { useToast } from '@/components/Toasts'
import { STALE_ROW, isStaleRow, useRestoreItem } from '@/routes/trash/useTrash'

import { useGlobalLookup, useScopedLookup } from './useLookup'

/**
 * One component for both lookups. `inv === null` is the cross-inventory search.
 *
 * The manual field comes first and is focused first, always. The camera is an accelerator, not
 * the interface: it is unavailable on a desktop without a webcam, refused in an insecure
 * context, and useless for an NFC tag whose id somebody read off a label.
 */
export function LookupView({
  inv,
  tag,
  onTagChange,
  canWrite = false,
  reuseNumbers = false,
}: {
  inv: string | null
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
}) {
  const [typed, setTyped] = useState(tag)
  const [scanning, setScanning] = useState(false)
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

  return (
    <Stack gap="md" maw={720} mx="auto" w="100%">
      <Title order={1} tabIndex={-1}>
        {inv === null ? 'Find a tag anywhere' : 'Find a tag'}
      </Title>

      <Paper withBorder radius="lg" p="md" bg="var(--taldro-surface)">
        <form
          onSubmit={(e) => {
            e.preventDefault()
            onTagChange(typed.trim())
          }}
        >
          <Stack gap="sm">
            <Group align="flex-end" gap="sm" wrap="wrap">
              <TextInput
                id="tag"
                label="Tag"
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
                Scan a code
              </Button>
            </Group>
            <Text size="sm" c="dimmed">
              Type or paste a tag, or scan a QR code. Tags are case-sensitive and stored exactly as
              they were written.
            </Text>
          </Stack>
        </form>
      </Paper>

      <QrScanner
        open={scanning}
        onClose={() => setScanning(false)}
        onRead={(text) => {
          // Trimmed, like every other tag path here: the submit handler above, `TagInput.add`, and
          // `DetailPage`'s own `onRead`. Label printers routinely end a QR payload with a newline,
          // and the API trims on write — so an untrimmed lookup can never match what was stored,
          // and the one flow this screen exists for would answer "no item carries that tag".
          const scanned = text.trim()
          setScanning(false)
          setTyped(scanned)
          onTagChange(scanned)
        }}
      />

      {/* A scoped miss is a 404 and is not an error to bannerise. */}
      <ErrorBanner error={scopedMiss ? null : (scoped.error ?? global.error)} />
      <ErrorBanner error={restoreFailed} />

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
        <EmptyState
          title="No item in this inventory carries that tag"
          body={
            <>
              It may be in another inventory —{' '}
              <AnchorLink to="/scan" search={{ tag }}>
                search everywhere
              </AnchorLink>
              .
            </>
          }
          // Or the label is simply blank: a fresh tag in the reader's hand, and this is the one
          // screen that already knows which. `caps.write`, hidden rather than disabled, for the
          // reason Restore is.
          action={
            canWrite ? (
              <ButtonLink to="/inv/$inv/items/new" params={{ inv }} search={{ tag }}>
                New item on this tag
              </ButtonLink>
            ) : null
          }
        />
      ) : null}

      {inv !== null && scoped.isSuccess ? (
        <Hit
          inv={inv}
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
        <EmptyState title="No match" body="No item in any of your inventories carries that tag." />
      ) : null}

      {inv === null && global.isSuccess && global.data.matches.length > 0 ? (
        <Stack component="ul" gap="sm" p={0} style={{ listStyle: 'none' }} aria-label="Matches">
          {global.data.matches.map((m) => (
            <Card
              component="li"
              key={`${m.inventory.id}:${m.item.id}`}
              withBorder
              radius="md"
              padding="sm"
              bg="var(--taldro-surface)"
            >
              <Group gap="md" wrap="nowrap" align="center">
                <Box64>
                  <Photo image={m.item.image ?? null} alt={m.item.name} size="thumb" />
                </Box64>
                <Stack gap={2} style={{ flex: '1 1 12rem', minWidth: 0 }}>
                  <AnchorLink
                    to="/inv/$inv/items/$id"
                    params={{ inv: m.inventory.id, id: m.item.id }}
                    fw={600}
                  >
                    {m.item.name}
                  </AnchorLink>
                  <ItemNumberLine number={m.item.number} />
                  <Text size="sm" c="dimmed">
                    in {m.inventory.name}
                    {m.item.deleted_at == null ? null : ' · in the trash'}
                  </Text>
                </Stack>
              </Group>
            </Card>
          ))}
        </Stack>
      ) : null}
    </Stack>
  )
}

/**
 * The 64px square a row's photo sits in. `Photo` writes width=256 height=256, and a 256px square
 * beside two lines of text is a row as tall as a phone screen. A plain `div` rather than a
 * Mantine `Box`, because there is nothing here for a style prop to do.
 */
function Box64({ children }: { children: ReactNode }) {
  return <div style={{ width: 64, flex: '0 0 auto' }}>{children}</div>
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
  tag,
  item,
  canWrite,
  onRestore,
}: {
  inv: string
  /** The tag that was looked up: first among the tags a new item would start with. */
  tag: string
  item: ItemDto
  canWrite: boolean
  onRestore: () => void
}) {
  const trashed = item.deleted_at != null
  return (
    <Card withBorder radius="md" padding="sm" bg="var(--taldro-surface)">
      <Stack gap="sm">
        <Group gap="md" wrap="nowrap" align="center">
          <Box64>
            <Photo image={item.image ?? null} alt={item.name} size="thumb" />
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
                the trash screen is readable by all. */}
            {trashed ? (
              <Text size="sm" c="dimmed">
                This item is in the trash.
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
          <Group gap="xs" wrap="wrap">
            <Button type="button" variant="default" size="compact-md" onClick={onRestore}>
              Restore it
            </Button>
            {/* The other half of the owner's rule: the old one may stay gone. The new item
                starts with EVERY tag the trashed one holds, the scanned one first -- "not found
                any more with the NFC or QR code or number" is all of them, not just the one in
                the reader's hand -- and the create screen lets any label that is not being
                reused be taken off before saving. Binding them is a plain POST: the API lets the
                trashed holder yield each tag and keeps that item in the trash without them
                (`api/src/items/tags.rs::replace_tags`). */}
            <ButtonLink
              to="/inv/$inv/items/new"
              params={{ inv }}
              search={{ tag: [tag, ...item.tags.filter((t) => t !== tag)] }}
              variant="default"
              size="compact-md"
            >
              New item on this tag
            </ButtonLink>
          </Group>
        ) : null}
      </Stack>
    </Card>
  )
}
