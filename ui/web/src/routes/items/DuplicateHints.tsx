import { ActionIcon, Anchor, Button, Group, Stack, Text } from '@mantine/core'
import { useNavigate, useRouterState } from '@tanstack/react-router'
import { useState } from 'react'

import type { DuplicateMatch } from '@/api/types'

import {
  DUP_DISMISS,
  DUP_OPEN,
  DUP_UNDO,
  dupAdd,
  dupAddFailed,
  dupAdded,
  dupLead,
  dupUndoFailed,
  dupUndone,
  dupWhere,
} from './duplicateCopy'
import { addCount } from './duplicateState'
import { useAddToQuantity } from './useItem'
import { ErrorText } from './status'

/**
 * The quiet line under the Name field (#378): *You may already have this: Bohrmaschine, in
 * Garage › Regal A*, with **Open**, **Add n to it** when that is the sensible outcome, and ✕.
 *
 * Quiet on purpose: dimmed text, no alert colour and no `role="alert"`. A hint interrupts nobody;
 * the person who is adding a second drill on purpose types on. Quiet is not silent, though: the
 * hint arrives while somebody is typing, so it is inside a POLITE live region that is on the page
 * before the hint is -- a region that appears together with its text is not announced by most
 * screen readers, which is why the empty wrapper is rendered too.
 *
 * **Add** raises the existing row's quantity by the form's quantity -- a RELATIVE delta, never an
 * absolute value -- creates nothing, and replaces this form with that item's screen, which shows
 * the added line with **Undo** (Decided question 11). The draft's photo is not attached.
 */
export function DuplicateHints({
  inv,
  matches,
  quantity,
  onDismiss,
}: {
  inv: string
  matches: readonly DuplicateMatch[]
  quantity: number
  onDismiss: (id: string) => void
}) {
  const add = useAddToQuantity(inv)
  const navigate = useNavigate()
  const [failed, setFailed] = useState<string | null>(null)
  return (
    <div aria-live="polite" data-testid="new.duplicatesLive">
      {matches.length === 0 ? null : (
        <Stack gap={6} data-testid="new.duplicates">
          {matches.map((m) => {
            const n = addCount(m, quantity)
            return (
              <Stack key={m.id} gap={2}>
                <Group gap="xs" wrap="nowrap" align="center">
                  {m.image == null ? null : (
                    <img
                      src={m.image.thumb_url}
                      alt={m.name}
                      width={32}
                      height={32}
                      loading="lazy"
                      decoding="async"
                      style={{ objectFit: 'cover', borderRadius: 4, flex: 'none' }}
                    />
                  )}
                  <Text size="sm" c="dimmed" style={{ flex: '1 1 auto', minWidth: 0 }}>
                    <Text span fw={600} inherit>
                      {dupLead(m.signal)}
                    </Text>{' '}
                    <span>{dupWhere(m.name, m.path)}</span>
                  </Text>
                  {/* `flex: none` on the actions: in a `nowrap` row the words shrink, never **Add**'s
                  label (a 1280 px capture showed "Add 1 to i" before this). */}
                  <Anchor
                    size="sm"
                    href={`/inv/${inv}/items/${m.id}`}
                    target="_blank"
                    rel="noopener"
                    style={{ flex: 'none' }}
                  >
                    {DUP_OPEN}
                  </Anchor>
                  {n === null ? null : (
                    <Button
                      type="button"
                      size="compact-sm"
                      variant="default"
                      style={{ flex: 'none' }}
                      loading={add.isPending && add.variables.id === m.id}
                      disabled={add.isPending}
                      onClick={() => {
                        setFailed(null)
                        add.mutate(
                          { id: m.id, delta: n },
                          {
                            onSuccess: () =>
                              void navigate({
                                to: '/inv/$inv/items/$id',
                                params: { inv, id: m.id },
                                replace: true,
                                state: { added: n },
                              }),
                            onError: () => setFailed(m.id),
                          },
                        )
                      }}
                    >
                      {dupAdd(n)}
                    </Button>
                  )}
                  <ActionIcon
                    type="button"
                    variant="subtle"
                    color="gray"
                    aria-label={DUP_DISMISS}
                    onClick={() => onDismiss(m.id)}
                  >
                    ×
                  </ActionIcon>
                </Group>
                {failed === m.id ? (
                  <ErrorText>{dupAddFailed(m.name)}</ErrorText>
                ) : null}
              </Stack>
            )
          })}
        </Stack>
      )}
    </div>
  )
}

/**
 * The item's screen after **Add** (Decided question 11): *Added to Bohrmaschine* with **Undo**,
 * read from the router's `state.added`, so it is there only on the navigation **Add** made.
 *
 * **Undo** is relative too, `quantity_delta: -added`: whatever somebody else added meanwhile
 * stays. A successful Undo also takes `added` out of this history entry, so Back to it cannot
 * offer the same Undo twice. The outcome is held per item id: this component outlives a
 * navigation from one item to another, and the line belongs to one of them.
 */
export function AddedLine({ inv, id, name }: { inv: string; id: string; name: string }) {
  const added = useRouterState({ select: (s) => s.location.state.added })
  const undo = useAddToQuantity(inv)
  const navigate = useNavigate()
  const [outcome, setOutcome] = useState<{ id: string; ok: boolean } | null>(null)
  if (outcome !== null && outcome.id === id) {
    return (
      outcome.ok ? (
        <Text size="sm" c="dimmed" data-testid="item.added">
          {dupUndone(name)}
        </Text>
      ) : (
        <ErrorText data-testid="item.added">{dupUndoFailed(name)}</ErrorText>
      )
    )
  }
  if (added === undefined || added <= 0) return null
  return (
    <Group gap="xs" align="center" data-testid="item.added">
      <Text size="sm" c="dimmed">
        {dupAdded(name)}
      </Text>
      <Button
        type="button"
        size="compact-sm"
        variant="default"
        loading={undo.isPending}
        onClick={() =>
          undo.mutate(
            { id, delta: -added },
            {
              onSuccess: () => {
                setOutcome({ id, ok: true })
                void navigate({
                  to: '.',
                  replace: true,
                  state: (s) => {
                    const next = { ...s }
                    delete next.added
                    return next
                  },
                })
              },
              onError: () => setOutcome({ id, ok: false }),
            },
          )
        }
      >
        {DUP_UNDO}
      </Button>
    </Group>
  )
}
