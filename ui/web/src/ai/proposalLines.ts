import type { AskItem, ConfirmRequest, OpView, Pick, ProposalView } from '@/api/types'

import {
  ACTION_CANCELLED,
  ACTION_EXPIRED,
  ACTION_TOP,
  ACTION_UNDONE,
  ACTION_UNDONE_EXCEPT,
  ACTION_WHERE_TO,
  BLOCKED_BELOW_ZERO,
  BLOCKED_NOT_FOUND,
  BLOCKED_OUT_OF_RANGE,
  actionAdd,
  actionAddTag,
  actionDoIt,
  actionDone,
  actionMove,
  actionMoveContents,
  actionPath,
  actionRemoveTag,
  actionRename,
  actionSet,
  actionTake,
  actionTrash,
  actionTrashBox,
  actionWhere,
  actionWhich,
  actionYields,
  blockedCycle,
  blockedPlaceGone,
  blockedTagTaken,
} from './copy'

/**
 * The proposal card's lines, as pure functions of a `ProposalView` -- no React, no request.
 *
 * Everything here reads the STRUCTURED fields the server read from the database (spec D11): the
 * names, paths, quantities and counts of the op. The model's prose is never an input, so a
 * hostile item name can make the model write anything in the bubble above, but the card still
 * says what the button really does.
 */

/** The choices made on the card, by op index. Local until Do it; nothing is sent on a pick. */
export type Picks = Record<number, { itemId?: string; toId?: string }>

export interface Line {
  index: number
  text: string
  /** Why this op cannot be done now. A blocked op has no check box and is always skipped. */
  blocked?: string
  /** A side effect worth reading before the tap (a tag that moves off a trashed item). */
  note?: string
  /** A trash: the button turns red when it is selected. */
  danger: boolean
  /** One of these is meant; Do it waits for a pick. */
  choices: AskItem[]
  /** The destination is one of these; Do it waits for a pick. */
  toChoices: AskItem[]
  /** A move of contents: the things that move, as read at ask. */
  contents: AskItem[]
}

/** Above this many items written, the button takes the danger style even without a trash. */
const DANGER_ITEMS = 10

function names(items: readonly AskItem[]): string {
  return items.map((i) => i.name).join(', ')
}

/** The `{path}` of an op's items: one path, or each distinct one, in order. */
function paths(items: readonly AskItem[]): string {
  return [...new Set(items.map((i) => actionPath(i.path)))].join('; ')
}

function destination(op: OpView): string {
  if (op.to_choices.length > 0) return ACTION_WHERE_TO
  if (op.to_top) return ACTION_TOP
  return op.to?.name ?? ACTION_TOP
}

function textOf(op: OpView): string {
  const to = destination(op)
  if (op.choices.length > 0) return actionWhich(op, to)
  const item = names(op.items)
  const path = paths(op.items)
  const amount = op.amount ?? 0
  const now = op.now_quantity ?? null
  switch (op.op) {
    case 'move':
      return op.to_choices.length > 0 ? actionWhere(item, path) : actionMove(item, path, to)
    case 'move_contents':
      return actionMoveContents(op.contents_count, item, path, to)
    case 'set_quantity':
      return actionSet(item, path, amount, now)
    case 'change_quantity':
      return amount < 0 ? actionTake(-amount, item, now) : actionAdd(amount, item, now)
    case 'add_tag':
      return actionAddTag(op.value, item)
    case 'remove_tag':
      return actionRemoveTag(op.value, item)
    case 'rename':
      return actionRename(item, op.value)
    case 'trash':
      return op.contents_count > 0
        ? actionTrashBox(item, path, op.contents_count)
        : actionTrash(item, path)
  }
}

function blockedText(op: OpView): string | undefined {
  switch (op.blocked ?? null) {
    case null:
      return undefined
    case 'not_found':
      return BLOCKED_NOT_FOUND
    case 'place_gone':
      return blockedPlaceGone(op.to?.name ?? ACTION_TOP)
    case 'cycle':
      return blockedCycle(op.to?.name ?? ACTION_TOP, names(op.items))
    case 'tag_taken':
      return blockedTagTaken(op.value, op.blocked_by?.name ?? '')
    case 'would_go_below_zero':
      return BLOCKED_BELOW_ZERO
    case 'out_of_range':
      return BLOCKED_OUT_OF_RANGE
  }
}

/** One line per op, Decided question 12 word for word. */
export function linesOf(view: ProposalView): Line[] {
  return view.ops.map((op) => {
    const blocked = blockedText(op)
    const yields = op.yields_from ?? null
    return {
      index: op.index,
      text: textOf(op),
      ...(blocked === undefined ? {} : { blocked }),
      ...(yields === null ? {} : { note: actionYields(op.value, yields.name) }),
      danger: op.op === 'trash',
      choices: op.choices,
      toChoices: op.to_choices,
      contents: op.contents,
    }
  })
}

function isBlocked(op: OpView): boolean {
  return (op.blocked ?? null) !== null
}

/** The ops Do it would send: not unchecked and not blocked. */
function selected(view: ProposalView, unchecked: ReadonlySet<number>): OpView[] {
  return view.ops.filter((op) => !unchecked.has(op.index) && !isBlocked(op))
}

/** Items one op writes: its items (or the one picked), a box's contents, a trash 1 + inside. */
function written(op: OpView): number {
  if (op.op === 'move_contents') return op.contents_count
  const n = op.choices.length > 0 ? 1 : op.items.length
  return op.op === 'trash' ? n + op.contents_count : n
}

function count(view: ProposalView, unchecked: ReadonlySet<number>): number {
  return selected(view, unchecked).reduce((sum, op) => sum + written(op), 0)
}

/** At least one op selected, and every selected op with choices has its pick. */
export function canConfirm(
  view: ProposalView,
  picks: Picks,
  unchecked: ReadonlySet<number>,
): boolean {
  if (view.state !== 'proposed') return false
  const ops = selected(view, unchecked)
  if (ops.length === 0) return false
  return ops.every((op) => {
    const pick = picks[op.index]
    if (op.choices.length > 0 && pick?.itemId === undefined) return false
    if (op.to_choices.length > 0 && pick?.toId === undefined) return false
    return true
  })
}

/**
 * The confirm body: which stored choice was picked on each selected op, and every op that is not
 * sent -- the unchecked ones AND every blocked one (Decided question 9: a non-skipped blocked op
 * makes the whole confirm stale). Nothing else; the server reads every value from its own copy.
 */
export function confirmBody(
  view: ProposalView,
  picks: Picks,
  unchecked: ReadonlySet<number>,
): ConfirmRequest {
  const out: Pick[] = []
  for (const op of selected(view, unchecked)) {
    const pick = picks[op.index]
    if (pick === undefined) continue
    const itemId = op.choices.length > 0 ? pick.itemId : undefined
    const toId = op.to_choices.length > 0 ? pick.toId : undefined
    if (itemId === undefined && toId === undefined) continue
    out.push({
      index: op.index,
      ...(itemId === undefined ? {} : { item_id: itemId }),
      ...(toId === undefined ? {} : { to_id: toId }),
    })
  }
  const skip = view.ops
    .filter((op) => unchecked.has(op.index) || isBlocked(op))
    .map((op) => op.index)
    .sort((a, b) => a - b)
  return { picks: out, skip }
}

export function doItLabel(view: ProposalView, unchecked: ReadonlySet<number>): string {
  const ops = selected(view, unchecked)
  const every =
    ops.length > 0 && ops.every((op) => op.op === 'move' || op.op === 'move_contents')
      ? 'move'
      : ops.length > 0 && ops.every((op) => op.op === 'trash')
        ? 'trash'
        : null
  return actionDoIt(Math.max(count(view, unchecked), 1), every)
}

/** Any selected trash, or more than ten items written. */
export function isDanger(view: ProposalView, unchecked: ReadonlySet<number>): boolean {
  return (
    selected(view, unchecked).some((op) => op.op === 'trash') ||
    count(view, unchecked) > DANGER_ITEMS
  )
}

/** What the card says instead of its buttons once the proposal is over; `null` while proposed. */
export function stateLine(view: ProposalView): string | null {
  switch (view.state) {
    case 'proposed':
      return null
    case 'cancelled':
      return ACTION_CANCELLED
    case 'expired':
      return ACTION_EXPIRED
    case 'confirmed': {
      const change = view.change ?? null
      if (change === null) return actionDone(0)
      if ((change.undone_at ?? null) === null) return actionDone(change.count)
      return change.left.length > 0 ? ACTION_UNDONE_EXCEPT : ACTION_UNDONE
    }
  }
}
