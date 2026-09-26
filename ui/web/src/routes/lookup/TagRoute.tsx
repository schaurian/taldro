import { useNavigate } from '@tanstack/react-router'
import { useEffect } from 'react'

import { LookupView } from '@/routes/lookup/LookupView'
import { useGlobalLookup } from '@/routes/lookup/useLookup'

/**
 * `/t/<tag>` — the address a printed label carries (spec "Printing").
 *
 * A cross-inventory lookup, because the label answers "where is this" and the answer is not confined to
 * whichever inventory was last on screen. Exactly one match opens the item straight away: the reader pointed
 * a camera at a label and the thing they want is the item, not a list of one. A trashed one opens its
 * inventory's lookup of the tag instead, which is the screen that offers the restore.
 *
 * `replace: true` on that navigation, so Back from the item leaves the app rather than bouncing through the
 * resolver — which would immediately send them forward again.
 */
export function TagRoute({ tag }: { tag: string }) {
  const navigate = useNavigate()
  const global = useGlobalLookup(tag)
  const only = global.isSuccess && global.data.matches.length === 1 ? global.data.matches[0] : null

  useEffect(() => {
    if (only === null || only === undefined) return
    // A trashed item has no item screen — `GET …/items/{id}` does not return one, so the jump landed on
    // "That item is not here". Its inventory's lookup of the same tag is where the trash is said and the
    // restore is offered.
    if (only.item.deleted_at != null) {
      void navigate({
        to: '/inv/$inv/lookup',
        params: { inv: only.inventory.id },
        search: { tag },
        replace: true,
      })
      return
    }
    void navigate({
      to: '/inv/$inv/items/$id',
      params: { inv: only.inventory.id, id: only.item.id },
      replace: true,
    })
  }, [navigate, only, tag])

  return (
    <LookupView
      inv={null}
      tag={tag}
      onTagChange={(t) => {
        // A retyped tag leaves the label's address: `/t/<tag>` is what a QR carries, and rewriting it
        // under the reader would make Back walk through every string they tried.
        void navigate({ to: '/scan', search: t === '' ? {} : { tag: t }, replace: true })
      }}
    />
  )
}
