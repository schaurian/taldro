import { QueryClient } from '@tanstack/react-query'
import { describe, expect, it } from 'vitest'

import { forgetInventory, invalidateInventory, qk } from './queryKeys'

/**
 * `forgetInventory` is the one owner of "which keys belong to one inventory". Two hooks call it
 * -- `useDeleteInventory` and `useLeaveInventory` -- and both lose access to exactly the same
 * keys, for different reasons. Pinning it here rather than in each of those screens is the point
 * of it being one function: a key added to the list is asserted once.
 *
 * The keys are seeded through `qk`, including a child list and a second inventory, because the
 * list is written as react-query prefixes and a prefix that is one segment too long silently
 * matches nothing while a prefix one too short takes the other inventory down with it.
 */
const INV = '11111111-1111-7111-8111-111111111111'
const OTHER = '99999999-9999-7999-8999-999999999999'

function seeded(): QueryClient {
  const qc = new QueryClient()
  qc.setQueryData(qk.items(INV, '', ''), ['root list'])
  qc.setQueryData(qk.items(INV, 'item-1', 'screwdriver'), ['a search'])
  qc.setQueryData(qk.children(INV, 'item-1'), ['a child'])
  qc.setQueryData(qk.item(INV, 'item-1'), { id: 'item-1' })
  qc.setQueryData(qk.trash(INV), ['a deleted item'])
  qc.setQueryData(qk.members(INV), ['a member'])
  qc.setQueryData(qk.invites(INV), ['an invite'])
  qc.setQueryData(qk.inventory(INV), { id: INV })
  qc.setQueryData(qk.inventories(), [{ id: INV }, { id: OTHER }])
  qc.setQueryData(qk.items(OTHER, '', ''), ['the other list'])
  qc.setQueryData(qk.inventory(OTHER), { id: OTHER })
  return qc
}

describe('forgetInventory', () => {
  it('removes every key under the inventory, whatever parent, search or item id it names', async () => {
    const qc = seeded()

    await forgetInventory(qc, INV)

    for (const key of [
      qk.items(INV, '', ''),
      qk.items(INV, 'item-1', 'screwdriver'),
      qk.children(INV, 'item-1'),
      qk.item(INV, 'item-1'),
      qk.trash(INV),
      qk.members(INV),
      qk.invites(INV),
      qk.inventory(INV),
    ]) {
      expect(qc.getQueryData(key)).toBeUndefined()
    }
  })

  it('keeps the inventories list and the other inventories, and only marks the list stale', async () => {
    // Removing the list would empty the switcher until a refetch lands. It is the one thing that
    // did not disappear and did change, so it is invalidated: still readable, fetched again next.
    const qc = seeded()

    await forgetInventory(qc, INV)

    expect(qc.getQueryData(qk.inventories())).toEqual([{ id: INV }, { id: OTHER }])
    expect(qc.getQueryState(qk.inventories())?.isInvalidated).toBe(true)
    expect(qc.getQueryData(qk.items(OTHER, '', ''))).toEqual(['the other list'])
    expect(qc.getQueryData(qk.inventory(OTHER))).toEqual({ id: OTHER })
  })

  /**
   * What pays for AI in an inventory this account has left is a question the API now answers
   * 404 to, so it goes with the inventory. The account-wide answer did not change and stays.
   * Mutation: list `['myAi']` instead of `['myAi', inv]` in `contentKeys` -> the account-wide
   * assertion reads `undefined`.
   */
  it('forgets what pays for AI in the inventory, and keeps the account-wide answer', async () => {
    const qc = seeded()
    qc.setQueryData(qk.myAi(INV), { access: 'taste' })
    qc.setQueryData(qk.myAi(OTHER), { access: 'taste' })
    qc.setQueryData(qk.myAi(), { access: 'taste' })

    await forgetInventory(qc, INV)

    expect(qc.getQueryData(qk.myAi(INV))).toBeUndefined()
    expect(qc.getQueryData(qk.myAi(OTHER))).toEqual({ access: 'taste' })
    expect(qc.getQueryData(qk.myAi())).toEqual({ access: 'taste' })
  })
})

describe('invalidateInventory', () => {
  it('marks the inventory contents stale without removing them', async () => {
    // The opposite half of the same list: after a write the data is still readable, so it stays
    // on screen while the refetch runs rather than blanking.
    const qc = seeded()

    await invalidateInventory(qc, INV)

    expect(qc.getQueryData(qk.item(INV, 'item-1'))).toEqual({ id: 'item-1' })
    expect(qc.getQueryState(qk.item(INV, 'item-1'))?.isInvalidated).toBe(true)
    expect(qc.getQueryState(qk.items(INV, '', ''))?.isInvalidated).toBe(true)
    expect(qc.getQueryState(qk.trash(INV))?.isInvalidated).toBe(true)
    expect(qc.getQueryState(qk.inventory(INV))?.isInvalidated).toBe(true)
  })

  it('leaves the membership keys alone, which an item write cannot have changed', async () => {
    const qc = seeded()

    await invalidateInventory(qc, INV)

    expect(qc.getQueryState(qk.members(INV))?.isInvalidated).toBe(false)
    expect(qc.getQueryState(qk.invites(INV))?.isInvalidated).toBe(false)
    expect(qc.getQueryState(qk.inventory(OTHER))?.isInvalidated).toBe(false)
  })
})
