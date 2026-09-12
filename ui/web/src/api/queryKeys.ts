import type { QueryClient } from '@tanstack/react-query'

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

/** Everything a write inside one inventory can have made stale, in one call. */
export async function invalidateInventory(qc: QueryClient, inv: string): Promise<void> {
  await Promise.all([
    qc.invalidateQueries({ queryKey: ['items', inv] }),
    qc.invalidateQueries({ queryKey: ['item', inv] }),
    qc.invalidateQueries({ queryKey: qk.trash(inv) }),
    qc.invalidateQueries({ queryKey: qk.inventory(inv) }),
    qc.invalidateQueries({ queryKey: qk.inventories() }),
  ])
}
