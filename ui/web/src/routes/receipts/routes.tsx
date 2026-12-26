import type { AnyRoute } from '@tanstack/react-router'
import { createRoute } from '@tanstack/react-router'

import { DemoGate } from '@/demo/DemoLock'

import { lazyPage } from '@/lib/lazyPage'

/** Its own chunk (web audit #13): the receipt reader is opened from a few places, rarely. */
const ReceiptPage = lazyPage(() => import('./ReceiptPage').then((m) => m.ReceiptPage))

/**
 * `?item=` is the item the receipt is for (D5: its line attaches to it); `?parent=` is where new
 * items go. Both ids, both optional, anything else dropped -- the same shape as the item routes'
 * validators, for the same reason: a match's search is its parent's raw search merged in.
 */
export function validateReceiptSearch(search: Record<string, unknown>): {
  item?: string
  parent?: string
} {
  return {
    ...(typeof search.item === 'string' && search.item !== '' ? { item: search.item } : {}),
    ...(typeof search.parent === 'string' && search.parent !== '' && search.parent !== 'root'
      ? { parent: search.parent }
      : {}),
  }
}

/** `/inv/$inv/receipts/new` (#377). No explicit return type: see `routes/ask/routes.tsx`. */
export function receiptRoutes<TParent extends AnyRoute>(parent: TParent) {
  const receiptNewRoute = createRoute({
    getParentRoute: () => parent,
    path: '/receipts/new',
    validateSearch: validateReceiptSearch,
    component: function NewReceipt() {
      const { item, parent: at } = validateReceiptSearch(receiptNewRoute.useSearch())
      // A demo reads no receipts (spec D7): the AI read and the stored document both refuse.
      return (
        <DemoGate>
          <ReceiptPage
            {...(item === undefined ? {} : { item })}
            {...(at === undefined ? {} : { parent: at })}
          />
        </DemoGate>
      )
    },
  })
  return [receiptNewRoute] as const
}
