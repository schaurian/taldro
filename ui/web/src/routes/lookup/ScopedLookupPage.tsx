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
    <LookupView inv={inventory.id} tag={tag} onTagChange={onTagChange} canRestore={caps.write} />
  )
}
