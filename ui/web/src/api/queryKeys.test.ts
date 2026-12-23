import { QueryClient } from '@tanstack/react-query'
import { describe, expect, it } from 'vitest'

import { forgetInventory, invalidateInventory, lookupKeys, qk } from './queryKeys'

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

/**
 * The nightly Stryker survivors of #196 in this file: the keys `contentKeys` lists that no test
 * seeded, so a misspelt prefix matched nothing and nobody noticed. Every one of them, for INV and
 * for OTHER, so a prefix that is too short shows up as the other inventory losing its copy.
 */
describe('every inventory-scoped key', () => {
  function scoped(inv: string) {
    return [
      qk.search(inv, 'drill'),
      qk.threads(inv),
      qk.thread(inv, 'thread-1'),
      qk.printers(inv),
      qk.printerJobs(inv, 'printer-1'),
      qk.printJob(inv, 'job-1'),
      qk.receiptText(inv, 'receipt-1'),
      qk.receipt(inv, 'receipt-1'),
      qk.lookup(inv, 'TAG1'),
    ]
  }

  function allSeeded(): QueryClient {
    const qc = seeded()
    for (const key of [...scoped(INV), ...scoped(OTHER), qk.lookup(null, 'TAG1')]) {
      qc.setQueryData(key, ['seeded'])
    }
    return qc
  }

  /** Mutations: any of the nine prefixes in `contentKeys` -> `''`. */
  it('is removed with its inventory, and only with its own', async () => {
    const qc = allSeeded()
    await forgetInventory(qc, INV)
    for (const key of scoped(INV)) {
      expect(qc.getQueryData(key), JSON.stringify(key)).toBeUndefined()
    }
    for (const key of scoped(OTHER)) {
      expect(qc.getQueryData(key), JSON.stringify(key)).toEqual(['seeded'])
      // Mutation: `invalidateQueries({ queryKey: qk.inventories() })` -> `({})` -> everything
      // left in the cache is marked stale and refetched.
      expect(qc.getQueryState(key)?.isInvalidated, JSON.stringify(key)).toBe(false)
    }
    // The cross-inventory lookup holds other inventories' items: never removed with one of them.
    expect(qc.getQueryData(qk.lookup(null, 'TAG1'))).toEqual(['seeded'])
  })

  /**
   * Mutations: the `['lookup', '*']` invalidation -> `[]`/`''` -> a cross-inventory hit goes on
   * saying an item restored here is in the trash.
   */
  it('is marked stale by a write in its inventory, the cross-inventory lookup too', async () => {
    const qc = allSeeded()
    await invalidateInventory(qc, INV)
    for (const key of [...scoped(INV), qk.lookup(null, 'TAG1')]) {
      expect(qc.getQueryState(key)?.isInvalidated, JSON.stringify(key)).toBe(true)
    }
    for (const key of scoped(OTHER)) {
      expect(qc.getQueryState(key)?.isInvalidated, JSON.stringify(key)).toBe(false)
    }
  })

  /** Mutations: either array in `lookupKeys` -> `[]`, or either of its strings -> `''`. */
  it('names both lookups a restore or a purge can have made stale', () => {
    expect(lookupKeys(INV)).toEqual([
      ['lookup', INV],
      ['lookup', '*'],
    ])
  })
})
