import { Button, Checkbox, Chip, Group, List, Paper, Stack, Text } from '@mantine/core'
import { useRef, useState } from 'react'
import type { ReactNode } from 'react'

import type { ApiError } from '@/api/errors'
import type { AskItem, LeftItem, ProposalView } from '@/api/types'
import { AnchorLink } from '@/components/links'
import { Trash2 } from '@/components/icons'

import {
  ACTION_CANCEL,
  ACTION_CLOSED,
  ACTION_FAILED,
  ACTION_HEADER,
  ACTION_STALE,
  ACTION_UNDO,
  ACTION_UNDOING,
  actionChip,
  actionMore,
  actionPath,
  leftChangedSince,
  leftPlaceGone,
  leftTagTaken,
} from './copy'
import { canConfirm, confirmBody, doItLabel, isDanger, linesOf, stateLine } from './proposalLines'
import type { Line, Picks } from './proposalLines'
import { useCancelProposal, useConfirmProposal, useProposal, useUndoChange } from './useAi'

/** A box's contents are listed up to this many; the rest behind "and k more". */
const SHOWN_CONTENTS = 5

function leftLine(left: LeftItem): string {
  switch (left.reason) {
    case 'changed_since':
      return leftChangedSince(left.item.name)
    case 'tag_taken':
      return leftTagTaken(left.item.name)
    case 'place_gone':
      return leftPlaceGone(left.item.name)
  }
}

function isProposalView(v: unknown): v is ProposalView {
  return typeof v === 'object' && v !== null && 'ops' in v && 'state' in v && 'id' in v
}

/**
 * What an assistant turn proposes to change, under its bubble (#460).
 *
 * **Nothing changes before the tap.** No effect, no mount-time request: the only writes are the
 * three click handlers below. The card is drawn from the `ProposalView` -- fields the SERVER
 * read from the database -- never from the model's prose (spec D11), and the confirm body
 * carries only which stored choice was picked and which ops are skipped.
 *
 * **Outside the question box.** Every button here is `type="button"`, and the card sits in the
 * conversation, so Enter in the question box can never confirm.
 *
 * **One live line.** The outcome -- done, undone, cancelled, or why a tap did not work -- is one
 * polite, atomic paragraph that is always in the tree, so a change to it is announced; it is not
 * a second `status` or `alert` region (the app keeps one of each). Focus moves to it when the
 * buttons it replaces disappear, so a keyboard user is not dropped onto the page's body.
 *
 * The card's state after a tap is the response's view; nothing goes to page storage.
 */
export function ProposalCard({
  inv,
  proposal,
}: {
  inv: string
  proposal: ProposalView
}): ReactNode {
  const [view, setView] = useState(proposal)
  const [picks, setPicks] = useState<Picks>({})
  const [unchecked, setUnchecked] = useState<ReadonlySet<number>>(new Set())
  const [notice, setNotice] = useState<string | null>(null)
  const outcome = useRef<HTMLParagraphElement>(null)
  // When the card was drawn: Undo is offered until `undo_until`, as of then. A reload re-reads it.
  const [now] = useState(() => Date.now())

  const confirming = useConfirmProposal(inv)
  const cancelling = useCancelProposal(inv)
  const undoing = useUndoChange(inv)
  const reread = useProposal(inv, view.id)

  const lines = linesOf(view)
  const proposed = view.state === 'proposed'
  const busy = confirming.isPending || cancelling.isPending || undoing.isPending
  const change = view.change ?? null
  const canUndo =
    change !== null && (change.undone_at ?? null) === null && now < Date.parse(change.undo_until)

  const settle = (next: ProposalView, line: string | null) => {
    setView(next)
    setNotice(line)
    // The buttons that had focus are gone; the line that replaced them takes it.
    queueMicrotask(() => outcome.current?.focus())
  }

  const failed = async (e: ApiError) => {
    if (e.code === 'proposal_stale') {
      const fresh = e.objectDetail()?.['proposal']
      if (isProposalView(fresh)) {
        settle(fresh, ACTION_STALE)
        return
      }
    }
    if (e.code === 'proposal_closed') {
      const r = await reread.refetch()
      settle(r.data ?? view, ACTION_CLOSED)
      return
    }
    setNotice(ACTION_FAILED)
  }

  const doIt = () => {
    setNotice(null)
    confirming.mutate(
      { id: view.id, body: confirmBody(view, picks, unchecked) },
      { onSuccess: (next) => settle(next, null), onError: (e) => void failed(e) },
    )
  }

  const cancel = () => {
    setNotice(null)
    cancelling.mutate(view.id, {
      onSuccess: () => settle({ ...view, state: 'cancelled' }, null),
      onError: (e) => void failed(e),
    })
  }

  const undo = () => {
    if (change === null) return
    setNotice(null)
    undoing.mutate(change.change_id, {
      onSuccess: (r) =>
        settle(
          { ...view, change: { ...change, undone_at: new Date().toISOString(), left: r.left } },
          null,
        ),
      onError: (e) => void failed(e),
    })
  }

  const toggle = (index: number, on: boolean) =>
    setUnchecked((u) => {
      const next = new Set(u)
      if (on) next.delete(index)
      else next.add(index)
      return next
    })

  const pick = (index: number, key: 'itemId' | 'toId', id: string) =>
    setPicks((p) => ({ ...p, [index]: { ...p[index], [key]: id } }))

  const danger = proposed && isDanger(view, unchecked)
  const ended = stateLine(view)
  const left = change !== null && (change.undone_at ?? null) !== null ? change.left : []

  return (
    <Paper
      withBorder
      radius="lg"
      p="sm"
      bg="var(--card)"
      component="section"
      aria-label={ACTION_HEADER}
      data-testid="proposal-card"
    >
      <Stack gap="xs">
        {proposed ? (
          <Text size="sm" fw={600}>
            {ACTION_HEADER}
          </Text>
        ) : null}

        {lines.map((line) => (
          <LineRow
            key={line.index}
            inv={inv}
            line={line}
            items={view.ops.find((op) => op.index === line.index)?.items ?? []}
            proposed={proposed}
            several={view.ops.length > 1}
            checked={!unchecked.has(line.index)}
            onCheck={(on) => toggle(line.index, on)}
            picked={picks[line.index] ?? {}}
            onPick={(key, id) => pick(line.index, key, id)}
          />
        ))}

        {proposed ? (
          <Group gap="sm">
            <Button
              type="button"
              {...(danger ? { color: 'danger', leftSection: <Trash2 /> } : {})}
              data-danger={danger ? 'true' : undefined}
              disabled={busy || !canConfirm(view, picks, unchecked)}
              onClick={doIt}
            >
              {doItLabel(view, unchecked)}
            </Button>
            <Button type="button" variant="default" disabled={busy} onClick={cancel}>
              {ACTION_CANCEL}
            </Button>
          </Group>
        ) : null}

        <Text ref={outcome} tabIndex={-1} aria-live="polite" aria-atomic="true" size="sm">
          {[ended, notice].filter((s) => s !== null).join(' ')}
        </Text>

        {left.length > 0 ? (
          <List size="sm">
            {left.map((l) => (
              <List.Item key={l.item.id}>
                <AnchorLink to="/inv/$inv/items/$id" params={{ inv, id: l.item.id }}>
                  {leftLine(l)}
                </AnchorLink>
              </List.Item>
            ))}
          </List>
        ) : null}

        {canUndo ? (
          <Group>
            <Button type="button" variant="default" disabled={busy} onClick={undo}>
              {undoing.isPending ? ACTION_UNDOING : ACTION_UNDO}
            </Button>
          </Group>
        ) : null}
      </Stack>
    </Paper>
  )
}

function LineRow({
  inv,
  line,
  items,
  proposed,
  several,
  checked,
  onCheck,
  picked,
  onPick,
}: {
  inv: string
  line: Line
  items: AskItem[]
  proposed: boolean
  several: boolean
  checked: boolean
  onCheck: (on: boolean) => void
  picked: { itemId?: string; toId?: string }
  onPick: (key: 'itemId' | 'toId', id: string) => void
}): ReactNode {
  const [all, setAll] = useState(false)
  const blocked = line.blocked !== undefined
  const shown = all ? line.contents : line.contents.slice(0, SHOWN_CONTENTS)
  const more = line.contents.length - shown.length

  return (
    <Stack gap={4} data-blocked={blocked ? 'true' : undefined}>
      {proposed && several && !blocked ? (
        <Checkbox
          label={line.text}
          checked={checked}
          onChange={(e) => onCheck(e.currentTarget.checked)}
        />
      ) : (
        <Text {...(blocked ? { c: 'dimmed' } : {})}>{line.text}</Text>
      )}
      {blocked ? (
        <Text size="sm" c="dimmed">
          {line.blocked}
        </Text>
      ) : null}
      {line.note === undefined ? null : (
        <Text size="sm" c="dimmed">
          {line.note}
        </Text>
      )}

      {proposed && !blocked && line.choices.length > 0 ? (
        <Choices
          label={line.text}
          options={line.choices}
          value={picked.itemId ?? null}
          onPick={(id) => onPick('itemId', id)}
        />
      ) : null}
      {proposed && !blocked && line.toChoices.length > 0 ? (
        <Choices
          label={line.text}
          options={line.toChoices}
          value={picked.toId ?? null}
          onPick={(id) => onPick('toId', id)}
        />
      ) : null}

      {shown.length > 0 ? (
        <List size="sm">
          {shown.map((it) => (
            <List.Item key={it.id}>{it.name}</List.Item>
          ))}
        </List>
      ) : null}
      {more > 0 ? (
        <Group>
          <Button type="button" variant="subtle" size="compact-sm" onClick={() => setAll(true)}>
            {actionMore(more)}
          </Button>
        </Group>
      ) : null}

      {/* Once it is done, the names become the item links the answer already uses. */}
      {!proposed && items.length > 0 ? (
        <Group gap="sm" wrap="wrap">
          {items.map((it) => (
            <AnchorLink key={it.id} to="/inv/$inv/items/$id" params={{ inv, id: it.id }}>
              {it.name}
            </AnchorLink>
          ))}
        </Group>
      ) : null}
    </Stack>
  )
}

/** Up to five chips, each the name and where it is. Picking is local; nothing is sent. */
function Choices({
  label,
  options,
  value,
  onPick,
}: {
  label: string
  options: AskItem[]
  value: string | null
  onPick: (id: string) => void
}): ReactNode {
  return (
    <Group role="radiogroup" aria-label={label} gap="xs" wrap="wrap">
      <Chip.Group multiple={false} value={value} onChange={onPick}>
        {options.map((it) => (
          <Chip key={it.id} value={it.id}>
            {actionChip(it.name, actionPath(it.path))}
          </Chip>
        ))}
      </Chip.Group>
    </Group>
  )
}
