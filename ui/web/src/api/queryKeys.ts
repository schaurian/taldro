import type { QueryClient, QueryKey } from '@tanstack/react-query'

import type { DuplicateProbe } from './types'

export const qk = {
  me: () => ['me'] as const,
  /**
   * The server's public settings. Anonymous, and the same for every reader, so it is cached for
   * the session rather than refetched per screen -- see `api/useServerInfo.ts`.
   */
  server: () => ['server'] as const,
  /**
   * This account's AI allowance: the account's strongest plan or its taste -- or, with an
   * inventory, what pays for AI in THAT inventory (`GET /me/ai?inventory=`). Every variant sits
   * under the `['myAi']` prefix, so one invalidation after an AI action re-reads them all.
   */
  myAi: (inv?: string) => (inv === undefined ? (['myAi'] as const) : (['myAi', inv] as const)),
  /** `GET /me/plan`: the plan this account is under, and every key it holds. */
  plan: () => ['plan'] as const,
  /** One inventory's hits for one term. Inventory-scoped, so it is in `contentKeys` below. */
  search: (inv: string, q: string) => ['search', inv, q] as const,
  /**
   * Where a new item with these words would go (#374). `words` is the request body as JSON: the
   * answer is about words nobody has saved, so it is inventory-scoped and never invalidated -- it
   * goes stale with the words, not with the data.
   */
  placement: (inv: string, words: string) => ['placement', inv, words] as const,
  /**
   * What this inventory already holds that a new item with this probe would duplicate (#378).
   * Like `placement`: about words nobody has saved, so it goes stale with the words, never with
   * the data, and is not in `contentKeys`.
   */
  duplicates: (inv: string, probe: DuplicateProbe) => ['duplicates', inv, probe] as const,
  /** This person's conversations about one inventory. */
  threads: (inv: string) => ['askThreads', inv] as const,
  /** One conversation, with its turns. */
  thread: (inv: string, id: string) => ['askThread', inv, id] as const,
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
  /** An inventory's printers and agents (#420). */
  printers: (inv: string) => ['printers', inv] as const,
  /** One printer's waiting and recent jobs. */
  printerJobs: (inv: string, id: string) => ['printerJobs', inv, id] as const,
  /** One job, for the note after a save. */
  printJob: (inv: string, job: string) => ['printJob', inv, job] as const,
  lookup: (inv: string | null, tag: string) => ['lookup', inv ?? '*', tag] as const,
  /**
   * A stored receipt's TEXT document (#377), for the `<pre>` on the item. Images are a plain
   * `<img src>` and PDFs download, so text is the one kind read through the cache.
   */
  receiptText: (inv: string, id: string) => ['receiptText', inv, id] as const,
  /** A stored receipt's metadata: its kind decides how **Receipt** opens it. */
  receipt: (inv: string, id: string) => ['receipt', inv, id] as const,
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
  // saying it is in the trash. The cross-inventory key `['lookup', '*']` is invalidated by
  // `invalidateInventory` rather than listed here -- see `lookupKeys` for why it must not be
  // something `forgetInventory` removes.
  const lookup: QueryKey = ['lookup', inv]
  // A write changes what a search returns, so `search` needs the invalidation outright. The two
  // thread keys are here for the REMOVAL half: `forgetInventory` walks this same list, and a
  // conversation left in the cache would name an inventory the API now answers 404 for. The
  // invalidation they also get is one refetch of a small list, and only while the ask screen is
  // mounted -- react-query refetches active queries and no others.
  const search: QueryKey = ['search', inv]
  const askThreads: QueryKey = ['askThreads', inv]
  const askThread: QueryKey = ['askThread', inv]
  // What pays for AI in this inventory. An item write does not change it, and the invalidation
  // it also gets is one refetch while an AI surface is mounted; it is here for the REMOVAL half,
  // like the thread keys: after a leave or a delete the API answers 404 for it.
  const myAiHere: QueryKey = ['myAi', inv]
  return [
    items,
    item,
    lookup,
    search,
    askThreads,
    askThread,
    myAiHere,
    // Label printers: here for the REMOVAL half -- after a leave or a delete the API answers 404 for them.
    ['printers', inv],
    ['printerJobs', inv],
    ['printJob', inv],
    // A stored receipt's text (#377): an editor's, removed with the inventory like the rest.
    ['receiptText', inv],
    ['receipt', inv],
    qk.trash(inv),
    qk.inventory(inv),
  ]
}

/**
 * The lookup results a write inside `inv` can have made stale: this inventory's, and the
 * cross-inventory one.
 *
 * Exported because two mutations need them outside a success. `useRestoreItem` and
 * `usePurgeItem` answer 409 `not_trashed` for a row somebody else already dealt with, and the
 * lookup screen is where that stale body is most likely to be looked at -- it renders "This item
 * is in the trash." with a Restore button straight off it, and without this the hit goes on
 * saying so about a live item while the button 409s for ever.
 *
 * The global key is here rather than in `contentKeys` deliberately. `contentKeys` is also what
 * `forgetInventory` REMOVES, and the cross-inventory result holds items from every membership:
 * losing one inventory is a reason to refetch it, never to drop it.
 */
export function lookupKeys(inv: string): QueryKey[] {
  return [
    ['lookup', inv],
    ['lookup', '*'],
  ]
}

/** Who may read the inventory. A membership change touches these; an item write does not. */
function membershipKeys(inv: string): QueryKey[] {
  return [qk.members(inv), qk.invites(inv)]
}

/** Everything a write inside one inventory can have made stale, in one call. */
export async function invalidateInventory(qc: QueryClient, inv: string): Promise<void> {
  await Promise.all([
    ...contentKeys(inv).map((queryKey) => qc.invalidateQueries({ queryKey })),
    // `['lookup', '*']`, the cross-inventory results: a restore or a purge in THIS inventory
    // changes whether an item it holds reads as trashed there too.
    qc.invalidateQueries({ queryKey: ['lookup', '*'] }),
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
