import { useInventory } from '@/api/roles'
import { LookupView } from '@/routes/lookup/LookupView'

/**
 * `/inv/$inv/lookup`: find the item in THIS inventory holding a tag.
 *
 * Thin on purpose. The tag is `?tag=` -- route state, so a lookup is a URL somebody can send --
 * and the route module owns reading and writing it; the inventory comes from the scope every
 * screen under `/inv/$inv` has. Everything else is `LookupView`, which the cross-inventory
 * screen renders too.
 */
export function ScopedLookupPage({
  tag,
  onTagChange,
}: {
  tag: string
  onTagChange: (t: string) => void
}) {
  const { inventory, caps } = useInventory()
  return (
    <LookupView
      inv={inventory.id}
      // For the trail a live hit sits in: its root crumb names the inventory, exactly as the
      // list screen's does (parity row B1). The cross-inventory screen has none to name.
      inventoryName={inventory.name}
      tag={tag}
      onTagChange={onTagChange}
      canWrite={caps.write}
      // `required: false` in the document for fixture reasons; the API always sends it, so a
      // missing one is a gap and the fallback is the API's own default, `false` (API spec
      // section 9): a purged item's number is retired and stays taken. Reading `undefined` as
      // "reuse" would offer a create the API then refuses with a 409.
      reuseNumbers={inventory.reuse_numbers ?? false}
    />
  )
}
