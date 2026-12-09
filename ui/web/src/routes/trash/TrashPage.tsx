import { Button, Card, Group, Stack, Text, Title } from '@mantine/core'
import { useState } from 'react'

import { daysWord } from '@/ai/copy'
import { useInventory } from '@/api/roles'
import { useRetention } from '@/api/useServerInfo'
import type { ItemDto, TrashEntry } from '@/api/types'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { DangerZone } from '@/components/DangerZone'
import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import { Photo, photoKind } from '@/components/Photo'
import { useToast } from '@/components/Toasts'
import { formatDate } from '@/lib/format'

import {
  STALE_ROW,
  isStaleRow,
  usePurgeAll,
  usePurgeItem,
  useRestoreItem,
  useTrash,
} from './useTrash'
import { TrashIcon } from '@/routes/items/status'

/** The most entries `GET /trash` returns for one inventory (API spec section 9). */
const TRASH_CAP = 1000

/**
 * "12 things · the server lists at most 1000" (`TrashScreen.kt::countLine`).
 *
 * The cap is named on the LINE and not in a footer nobody reads, because a trash that is bigger
 * than the listing is the one case where what is on screen is not what is in the trash.
 *
 * Before the first answer there is no count to give, and "0 things" would be a claim about a
 * listing nobody has seen. And over an empty trash the count is the count and nothing else: the
 * panel directly beneath already says the trash is empty, and "0 things · the server lists at
 * most 1000" over it is that fact said worse.
 */
/** How long the trash keeps things, in the server's own days; `0` is never; `null` is unknown. */
export function trashRetentionLine(days: number | null): string {
  if (days === null) return 'Trashed items are removed automatically after a while.'
  if (days === 0) return 'Trashed items stay until you empty the trash.'
  return `Trashed items are removed for good after ${daysWord(days)}.`
}

export function trashCountLine(loaded: boolean, n: number): string {
  if (!loaded) return 'Looking in the trash…'
  const things = n === 1 ? '1 thing' : `${n} things`
  return n === 0 ? things : `${things} · the server lists at most ${TRASH_CAP}`
}

/**
 * What went to the trash with this row, in the row's own words (`TrashScreen.kt::subtitle`).
 *
 * `contains` counts the descendants trashed by the same operation; `child_count` counts the LIVE
 * children, which for a container whose whole subtree went with it is 0. Printing that number
 * here would read as "nothing inside", which is exactly wrong (API spec section 9).
 *
 * Null at zero rather than "0 things inside it went with it": a row that took nothing with it
 * has nothing to say about what it took.
 */
function wentWithIt(contains: number): string | null {
  if (contains === 0) return null
  return contains === 1
    ? '1 thing inside it went with it'
    : `${contains} things inside it went with it`
}

/** "4 things inside it went with it · removed 4 Sep", or just the date when it took nothing. */
export function trashRowLine(contains: number, deletedAt: string | null | undefined): string {
  const removed = deletedAt == null ? null : `removed ${formatDate(deletedAt)}`
  return [wentWithIt(contains), removed].filter((p) => p !== null).join(' · ') || 'removed'
}

/**
 * The purge dialog's second sentence. Three cases rather than one string with a pluralised noun,
 * for the reason `trashBody` in `routes/items/DetailPage.tsx` has three: only pluralising the
 * noun produces "1 item filed inside go too", and a subtree of one is told about nothing.
 */
function purgeBody(contains: number): string {
  if (contains === 0) return 'This cannot be undone.'
  if (contains === 1) return '1 item filed inside goes too. This cannot be undone.'
  return `${contains} items filed inside go too. This cannot be undone.`
}

/** The same shape for the whole trash, which is groups rather than items. */
function emptyBody(groups: number): string {
  return groups === 1
    ? 'One group, and everything filed inside it, is removed permanently. This cannot be undone.'
    : `${groups} groups, and everything filed inside them, are removed permanently. This cannot be undone.`
}

/**
 * Where a restore actually put the item.
 *
 * A restore reattaches the subtree to its nearest LIVE ancestor: if the container it was in is
 * still in the trash, the item comes back somewhere else, or at the top level. Saying so is
 * cheaper than being asked where it went -- and the sentence is true either way round, because
 * an item whose container never moved is already in its nearest surviving container.
 */
function restoredMessage(back: ItemDto): string {
  return back.parent_id == null
    ? `${back.name} has been restored to the top level — a restore puts an item in its nearest surviving container, and its own may still be in the trash.`
    : `${back.name} has been restored into its nearest surviving container.`
}

export function TrashPage() {
  const { inventory, caps } = useInventory()
  const inv = inventory.id
  const trash = useTrash(inv)
  const restore = useRestoreItem(inv)
  const purge = usePurgeItem(inv)
  const purgeAll = usePurgeAll(inv)
  const toast = useToast()
  const { trashDays } = useRetention()

  const [purging, setPurging] = useState<TrashEntry | null>(null)
  const [emptying, setEmptying] = useState(false)

  const entries = trash.data ?? []
  // Restore is the only mutation on this screen without a dialog of its own, so its failure is
  // the page's. A purge's failure belongs to the dialog that produced it (`error=` below) --
  // the item screen's shape, and it keeps one failed request from raising two `role="alert"`
  // banners at once. A stale row is not a failure the reader can act on and is not here at
  // all: it raises the `STALE_ROW` toast instead, where the press happened.
  const failed = isStaleRow(restore.error) ? null : restore.error

  return (
    <Stack gap="md">
      <Title order={1} tabIndex={-1}>
        Trash
      </Title>
      {/* The count, directly under the title, the way `TrashScreen.kt` has it. */}
      <Text c="dimmed">{trashCountLine(trash.isSuccess, entries.length)}</Text>
      {/* And the one thing the count cannot say: why five trashed things are two rows, and how
          long they stay -- the server's own number (`GET /server`'s `retention.trash_days`, review
          r1 #10). Only over a list: over an empty trash it explains rows that are not there. */}
      {entries.length === 0 ? null : (
        <Text size="sm" c="dimmed" maw={640}>
          {trashRetentionLine(trashDays)} This list shows only the top of each group: when a
          container went to the trash, everything inside it went too and is listed with it rather
          than separately.
        </Text>
      )}

      <ErrorBanner error={trash.error} onRetry={() => void trash.refetch()} />
      <ErrorBanner error={failed} />

      {trash.isSuccess && entries.length === 0 ? (
        <EmptyState
          title="The trash is empty"
          body="Anything you remove lands here first, with everything that was inside it."
        />
      ) : null}

      <Stack component="ul" gap="sm" p={0} style={{ listStyle: 'none' }} aria-label="Trashed items">
        {entries.map(({ item, contains }) => (
          <Card component="li" key={item.id} withBorder radius="lg" padding="sm" bg="var(--card)">
            <Group gap="md" wrap="wrap" align="center">
              <div style={{ width: 64, flex: '0 0 auto' }}>
                <Photo
                  image={item.image ?? null}
                  alt={item.name}
                  size="thumb"
                  kind={photoKind(item)}
                />
              </div>
              <div style={{ flex: '1 1 12rem', minWidth: 0 }}>
                {/* Not a link. `get_item` is called with `include_trashed = false`, so the detail
                    route answers 404 for everything on this screen -- verified on staging -- and
                    that 404's own way out is a link back here. A row that links to "That item is
                    not here" and straight back is worse than a row that does not link at all;
                    the shell's own comment says as much about the nav. */}
                <Text fw={600}>{item.name}</Text>
                {/* What went with it FIRST, then when: the count is what the reader is deciding
                    about, and `TrashScreen.kt:219` puts it first for that reason. */}
                <Text size="sm" c="dimmed">
                  {trashRowLine(contains, item.deleted_at)}
                </Text>
              </div>
              {caps.write ? (
                <Group gap="xs" wrap="wrap">
                  {/* Disabled for the row being restored, and no other. `restore` is ONE
                      mutation shared by the whole list, so the bare `isPending` takes every
                      Restore on the screen down together for the length of one request: on a
                      trash of any size that reads as the page having frozen, and the reader's
                      next move is to press something else the moment it comes back. `variables`
                      is the id this pending call was started with, which is exactly the question
                      "is this that row". */}
                  <Button
                    type="button"
                    variant="default"
                    size="compact-md"
                    disabled={restore.isPending && restore.variables === item.id}
                    onClick={() =>
                      restore.mutate(item.id, {
                        onSuccess: (back) => toast(restoredMessage(back)),
                        // The row was gone already -- somebody restored or purged it elsewhere.
                        // `useRestoreItem` has refreshed the listing; this says why it changed.
                        onError: (e) => {
                          if (isStaleRow(e)) toast(STALE_ROW)
                        },
                      })
                    }
                  >
                    Restore
                  </Button>
                  {/* The ellipsis is this app's word for "this opens a dialog", as on the item
                      screen's "Move to trash…" -- and it keeps the control's name distinct from
                      the dialog's own confirm button, which is what a reader is asked to press. */}
                  <Button
                    type="button"
                    variant="subtle"
                    color="danger"
                    size="compact-md"
                    leftSection={<TrashIcon />}
                    onClick={() => setPurging({ item, contains })}
                  >
                    Delete forever…
                  </Button>
                </Group>
              ) : null}
            </Group>
          </Card>
        ))}
      </Stack>

      {caps.write && entries.length > 0 ? (
        <DangerZone title="Empty the trash">
          <Text>
            This permanently removes every item in this list and everything filed inside them. It
            cannot be undone.
          </Text>
          <Button
            type="button"
            variant="subtle"
            color="danger"
            leftSection={<TrashIcon />}
            onClick={() => setEmptying(true)}
          >
            Empty the trash…
          </Button>
        </DangerZone>
      ) : null}

      {/* Mounted only while a row is being purged, so `confirmWord` is the row's own name and
          never `undefined` -- which `exactOptionalPropertyTypes` would refuse, and which would
          arm the button of the most destructive control on the screen. */}
      {purging === null ? null : (
        <ConfirmDialog
          open
          title={`Delete ${purging.item.name} forever`}
          body={purgeBody(purging.contains)}
          confirmWord={purging.item.name}
          confirmLabel="Delete forever"
          destructive
          busy={purge.isPending}
          error={isStaleRow(purge.error) ? null : purge.error}
          onCancel={() => {
            setPurging(null)
            // A failed purge's error outlives the dialog, so without this the next row's dialog
            // opens with the previous attempt's banner already on it.
            purge.reset()
          }}
          onConfirm={() => {
            const target = purging
            purge.mutate(target.item.id, {
              onSuccess: () => {
                setPurging(null)
                toast(`${target.item.name} is gone for good.`)
              },
              // The row was already out of the trash. The listing has been refreshed, so close
              // and let the toast say what happened; a real failure keeps the dialog open with
              // its banner, beside the control that produced it.
              onError: (e) => {
                if (isStaleRow(e)) {
                  setPurging(null)
                  toast(STALE_ROW)
                }
              },
            })
          }}
        />
      )}

      <ConfirmDialog
        open={emptying}
        title="Empty the trash"
        body={emptyBody(entries.length)}
        confirmWord="empty"
        confirmLabel="Empty the trash"
        destructive
        busy={purgeAll.isPending}
        error={purgeAll.error}
        onCancel={() => {
          setEmptying(false)
          purgeAll.reset()
        }}
        onConfirm={() =>
          purgeAll.mutate(undefined, {
            onSuccess: () => {
              setEmptying(false)
              toast('The trash has been emptied.')
            },
          })
        }
      />
    </Stack>
  )
}
