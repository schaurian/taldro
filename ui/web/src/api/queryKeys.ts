import type { QueryClient, QueryKey } from '@tanstack/react-query'

export const qk = {
  me: () => ['me'] as const,
  tokens: () => ['tokens'] as const,
  inventories: () => ['inventories'] as const,
  inventory: (inv: string) => ['inventory', inv] as const,
  items: (inv: string, parent: string, q: string) => ['items', inv, parent, q] as const,
  item: (inv: string, id: string) => ['item', inv, id] as const,
  /**
   * Deliberately the same tuple `items(inv, id, '')` produces: the item detail's children strip
   * and the item list at that parent are the same server query, so invalidating one invalidates
   * the other and a move can never leave two views disagreeing.
   */
  children: (inv: string, id: string) => ['items', inv, id, ''] as const,
  trash: (inv: string) => ['trash', inv] as const,
  members: (inv: string) => ['members', inv] as const,
  invites: (inv: string) => ['invites', inv] as const,
  invitePreview: (code: string) => ['invitePreview', code] as const,
  lookup: (inv: string | null, tag: string) => ['lookup', inv ?? '*', tag] as const,
}

/**
 * The keys holding one inventory's contents, as react-query prefixes: `['items', inv]` matches
 * every `qk.items(inv, …)` and `['item', inv]` every `qk.item(inv, …)`, whatever parent, search
 * or item id they name.
 *
 * This list has one owner, because two helpers below walk it -- one invalidating, one removing.
 * A new inventory-scoped key (images, tags, lookups) is added here once, rather than in whichever
 * copy of the list its author happened to be reading.
 */
function contentKeys(inv: string): QueryKey[] {
  const items: QueryKey = ['items', inv]
  const item: QueryKey = ['item', inv]
  // `['lookup', inv]` prefixes every `qk.lookup(inv, tag)`, whatever tag it names. A restore
  // from the lookup screen has to reach it, or the hit that was just brought back goes on
  // saying it is in the trash. The cross-inventory key is `['lookup', '*', tag]` and is not an
  // inventory's to invalidate.
  const lookup: QueryKey = ['lookup', inv]
  return [items, item, lookup, qk.trash(inv), qk.inventory(inv)]
}

/** Who may read the inventory. A membership change touches these; an item write does not. */
function membershipKeys(inv: string): QueryKey[] {
  return [qk.members(inv), qk.invites(inv)]
}

/** Everything a write inside one inventory can have made stale, in one call. */
export async function invalidateInventory(qc: QueryClient, inv: string): Promise<void> {
  await Promise.all([
    ...contentKeys(inv).map((queryKey) => qc.invalidateQueries({ queryKey })),
    qc.invalidateQueries({ queryKey: qk.inventories() }),
  ])
}

/**
 * The inventory is gone, or this account's access to it is -- a delete, or a leave. Every key
 * under it now names something this account cannot read, so they are REMOVED rather than
 * invalidated: invalidating asks the API for it again, and that refetch is a guaranteed 404
 * banner over a screen that is already on its way out. The list of inventories is the one thing
 * that did not disappear and did change, so it is invalidated.
 */
export async function forgetInventory(qc: QueryClient, inv: string): Promise<void> {
  for (const queryKey of [...contentKeys(inv), ...membershipKeys(inv)]) {
    qc.removeQueries({ queryKey })
  }
  await qc.invalidateQueries({ queryKey: qk.inventories() })
}
