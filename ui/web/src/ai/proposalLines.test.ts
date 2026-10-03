import { describe, expect, it } from 'vitest'

import {
  canConfirm,
  confirmBody,
  doItLabel,
  isDanger,
  linesOf,
  stateLine,
} from '@/ai/proposalLines'
import type { OpView } from '@/api/types'

import {
  ATTIC_ID,
  CHANGE_ID,
  askItem,
  attic,
  drill,
  opView,
  proposalView,
} from '../../test/fixtures'

const none = new Set<number>()
const batteries = askItem(
  'b0000000-0000-7000-8000-000000000000',
  'AA batteries',
  'Kitchen',
  'Drawer',
)
const tent = askItem('c0000000-0000-7000-8000-000000000000', 'Tent', 'Attic')
const box = askItem('d0000000-0000-7000-8000-000000000000', 'Box 3', 'Basement')
const router = askItem('e0000000-0000-7000-8000-000000000000', 'Old router', 'Office')
const bag = askItem('f0000000-0000-7000-8000-000000000000', 'Sleeping bag', 'Attic')
const drill2 = askItem('a2000000-0000-7000-8000-000000000000', 'Cordless drill', 'Basement')
const things = Array.from({ length: 14 }, (_, i) =>
  askItem(
    `a${i.toString().padStart(7, '0')}-0000-7000-8000-000000000001`,
    `Thing ${i + 1}`,
    'Box 3',
  ),
)

function line(over: Partial<OpView>): string {
  const [l] = linesOf(proposalView({ ops: [opView(over)] }))
  return l?.text ?? ''
}

describe('the op lines', () => {
  /** Decided question 12, word for word. Mutation: swap `→` for `->` in `actionMove` -> red. */
  it('says every op from the structured fields', () => {
    expect(line({})).toBe('Move Cordless drill (Garage › Shelf A) → Attic')
    expect(line({ to: null, to_top: true })).toBe(
      'Move Cordless drill (Garage › Shelf A) → the top level',
    )
    expect(line({ items: [attic], to: drill })).toBe('Move Attic (top level) → Cordless drill')
    expect(line({ op: 'move_contents', items: [box], contents: things, contents_count: 14 })).toBe(
      'Move the 14 things in Box 3 (Basement) → Attic',
    )
    expect(
      line({ op: 'move_contents', items: [box], contents: things.slice(0, 1), contents_count: 1 }),
    ).toBe('Move the 1 thing in Box 3 (Basement) → Attic')
    expect(
      line({ op: 'set_quantity', items: [batteries], to: null, amount: 12, now_quantity: 20 }),
    ).toBe('Set AA batteries (Kitchen › Drawer) to 12 (now 20)')
    expect(
      line({ op: 'change_quantity', items: [batteries], to: null, amount: -2, now_quantity: 20 }),
    ).toBe('Take 2 from AA batteries (now 20 → 18)')
    expect(
      line({ op: 'change_quantity', items: [batteries], to: null, amount: 4, now_quantity: 20 }),
    ).toBe('Add 4 to AA batteries (now 20 → 24)')
    expect(line({ op: 'add_tag', items: [tent], to: null, value: 'camping' })).toBe(
      'Add tag camping to Tent',
    )
    expect(line({ op: 'remove_tag', items: [tent], to: null, value: 'camping' })).toBe(
      'Remove tag camping from Tent',
    )
    expect(line({ op: 'rename', to: null, value: 'Bosch cordless drill' })).toBe(
      'Rename Cordless drill → Bosch cordless drill',
    )
    expect(line({ op: 'trash', items: [router], to: null })).toBe('Trash Old router (Office)')
    expect(line({ op: 'trash', items: [box], to: null, contents_count: 14 })).toBe(
      'Trash Box 3 (Basement) and the 14 things in it',
    )
    expect(line({ op: 'trash', items: [box], to: null, contents_count: 1 })).toBe(
      'Trash Box 3 (Basement) and the 1 thing in it',
    )
  })

  it('carries a box move’s contents for the card to list', () => {
    const [l] = linesOf(
      proposalView({
        ops: [opView({ op: 'move_contents', items: [box], contents: things, contents_count: 14 })],
      }),
    )
    expect(l?.contents).toHaveLength(14)
  })

  /** An op still to be picked names no item: "which one?", and the chips carry the names. */
  it('asks which one for every op with choices', () => {
    const c = { items: [], choices: [drill, drill2] }
    expect(line(c)).toBe('Move which one? → Attic')
    expect(line({ ...c, op: 'move_contents' })).toBe('Move the things in which one? → Attic')
    expect(line({ ...c, op: 'set_quantity', amount: 12 })).toBe('Set which one to 12?')
    expect(line({ ...c, op: 'change_quantity', amount: -2 })).toBe('Take 2 from which one?')
    expect(line({ ...c, op: 'change_quantity', amount: 4 })).toBe('Add 4 to which one?')
    expect(line({ ...c, op: 'add_tag', value: 'camping' })).toBe('Add tag camping to which one?')
    expect(line({ ...c, op: 'remove_tag', value: 'camping' })).toBe(
      'Remove tag camping from which one?',
    )
    expect(line({ ...c, op: 'rename', value: 'Bosch' })).toBe('Rename which one → Bosch?')
    expect(line({ ...c, op: 'trash' })).toBe('Trash which one?')
    expect(line({ to: null, to_choices: [attic, box] })).toBe(
      'Move Cordless drill (Garage › Shelf A) → where?',
    )
  })

  it('says why a blocked op cannot be done', () => {
    const blocked = (over: Partial<OpView>) =>
      linesOf(proposalView({ ops: [opView(over)] }))[0]?.blocked
    expect(blocked({ blocked: 'not_found' })).toBe('No longer here — it is in the trash or gone.')
    expect(blocked({ blocked: 'place_gone' })).toBe('Attic is no longer here.')
    expect(blocked({ blocked: 'cycle', items: [box], to: tent })).toBe('Tent is now inside Box 3.')
    expect(
      blocked({
        op: 'add_tag',
        items: [tent],
        to: null,
        value: 'camping',
        blocked: 'tag_taken',
        blocked_by: bag,
      }),
    ).toBe("'camping' is on Sleeping bag.")
    expect(blocked({ blocked: 'would_go_below_zero' })).toBe('That would go below zero.')
    expect(blocked({ blocked: 'out_of_range' })).toBe('That would be more than 1,000,000.')
    expect(blocked({})).toBeUndefined()
  })

  it('notes a tag that moves off a trashed item', () => {
    const [l] = linesOf(
      proposalView({
        ops: [
          opView({ op: 'add_tag', items: [tent], to: null, value: 'camping', yields_from: bag }),
        ],
      }),
    )
    expect(l?.note).toBe("'camping' moves from Sleeping bag, which is in the trash.")
  })
})

describe('the confirm body', () => {
  /**
   * MW3. A blocked op is always in `skip`: sent, it would make the whole confirm stale.
   * Mutation: leave blocked indices out of `skip` in `confirmBody` -> `skip` reads `[]`.
   */
  it('a blocked op is skipped', () => {
    const view = proposalView({
      ops: [opView(), opView({ index: 1, op: 'rename', value: 'x', blocked: 'not_found' })],
    })
    expect(confirmBody(view, {}, none)).toEqual({ picks: [], skip: [1] })
    expect(confirmBody(view, {}, new Set([0]))).toEqual({ picks: [], skip: [0, 1] })
  })

  it('sends the picks and nothing else', () => {
    const view = proposalView({
      ops: [opView({ items: [], choices: [drill, drill2], to: null, to_choices: [attic, box] })],
    })
    expect(confirmBody(view, { 0: { itemId: drill.id, toId: ATTIC_ID } }, none)).toEqual({
      picks: [{ index: 0, item_id: drill.id, to_id: ATTIC_ID }],
      skip: [],
    })
  })
})

describe('Do it', () => {
  it('names what it does', () => {
    expect(doItLabel(proposalView(), none)).toBe('Do it')
    const contents = opView({
      op: 'move_contents',
      items: [box],
      contents: things,
      contents_count: 14,
    })
    expect(doItLabel(proposalView({ ops: [contents] }), none)).toBe('Move 14 things')
    const trash = [
      opView({ op: 'trash', items: [router], to: null }),
      opView({ index: 1, op: 'trash', items: [tent], to: null }),
    ]
    expect(doItLabel(proposalView({ ops: trash }), none)).toBe('Trash 2 things')
    const mixed = [
      opView(),
      opView({ index: 1, op: 'rename', value: 'x', items: [tent] }),
      opView({ index: 2, op: 'add_tag', value: 'y', items: [bag] }),
    ]
    expect(doItLabel(proposalView({ ops: mixed }), none)).toBe('Do 3 changes')
    // An unchecked op is not counted.
    expect(doItLabel(proposalView({ ops: mixed }), new Set([1, 2]))).toBe('Do it')
  })

  it('takes the danger style for a trash and for more than ten items', () => {
    expect(isDanger(proposalView(), none)).toBe(false)
    expect(isDanger(proposalView({ ops: [opView({ op: 'trash', to: null })] }), none)).toBe(true)
    const eleven = opView({ items: things.slice(0, 11) })
    const ten = opView({ items: things.slice(0, 10) })
    expect(isDanger(proposalView({ ops: [eleven] }), none)).toBe(true)
    expect(isDanger(proposalView({ ops: [ten] }), none)).toBe(false)
  })

  /** The pure half of MW2. */
  it('waits for every choice', () => {
    const view = proposalView({ ops: [opView({ items: [], choices: [drill, drill2] })] })
    expect(canConfirm(view, {}, none)).toBe(false)
    expect(canConfirm(view, { 0: { itemId: drill.id } }, none)).toBe(true)
    const where = proposalView({ ops: [opView({ to: null, to_choices: [attic, box] })] })
    expect(canConfirm(where, {}, none)).toBe(false)
    expect(canConfirm(where, { 0: { toId: ATTIC_ID } }, none)).toBe(true)
    // Nothing selected is nothing to do.
    expect(canConfirm(proposalView(), {}, new Set([0]))).toBe(false)
    expect(canConfirm(proposalView({ state: 'cancelled' }), {}, none)).toBe(false)
  })
})

describe('the state line', () => {
  it('says how the proposal ended', () => {
    const change = { change_id: CHANGE_ID, count: 3, undo_until: '2099-01-01T00:00:00Z', left: [] }
    expect(stateLine(proposalView())).toBeNull()
    expect(stateLine(proposalView({ state: 'cancelled' }))).toBe('Cancelled')
    expect(stateLine(proposalView({ state: 'expired' }))).toBe('Expired — ask again')
    expect(stateLine(proposalView({ state: 'confirmed', change }))).toBe('Done — 3 changes.')
    expect(stateLine(proposalView({ state: 'confirmed', change: { ...change, count: 1 } }))).toBe(
      'Done — 1 change.',
    )
    const undone = { ...change, undone_at: '2026-10-03T10:00:00Z' }
    expect(stateLine(proposalView({ state: 'confirmed', change: undone }))).toBe('Undone.')
    expect(
      stateLine(
        proposalView({
          state: 'confirmed',
          change: { ...undone, left: [{ item: drill, reason: 'changed_since' }] },
        }),
      ),
    ).toBe('Undone, except:')
  })
})
