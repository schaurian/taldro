import { Link } from '@tanstack/react-router'

import { useInventory } from '@/api/roles'
import { formatDateTime } from '@/lib/format'

export function OverviewPage() {
  const { inventory } = useInventory()
  const inv = inventory.id
  return (
    <>
      <h1 tabIndex={-1}>{inventory.name}</h1>
      <p className="muted">
        You are {inventory.role} here · {inventory.item_count} items · last changed{' '}
        {formatDateTime(inventory.updated_at)}
      </p>
      <ul>
        {/* Trash, Look up, Members and Invites join this list as their routes arrive; the
            admin-only pair goes behind `caps.admin` from `useInventory()`. */}
        <li>
          <Link to="/inv/$inv/items" params={{ inv }} search={{ parent: 'root' }}>
            Items
          </Link>
        </li>
        <li>
          <Link to="/inv/$inv/settings" params={{ inv }}>
            Settings
          </Link>
        </li>
      </ul>
    </>
  )
}
