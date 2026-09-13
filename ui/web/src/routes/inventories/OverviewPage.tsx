import { Link } from '@tanstack/react-router'

import { useInventory } from '@/api/roles'
import { formatDateTime } from '@/lib/format'

export function OverviewPage() {
  const { inventory, caps } = useInventory()
  const inv = inventory.id
  return (
    <>
      <h1 tabIndex={-1}>{inventory.name}</h1>
      <p className="muted">
        You are {inventory.role} here · {inventory.item_count} items · last changed{' '}
        {formatDateTime(inventory.updated_at)}
      </p>
      <ul>
        {/* Look up joins this list when its route arrives, and not before: `to` is typed against
            the route tree, so a link to a screen that does not exist yet does not compile, and
            one that renders and then 404s is worse than one that is not offered at all.
            Invites is the only admin-only entry here -- the same gate the shell's nav uses, and
            for the same reason on both sides of it: the invites screen refuses a non-owner, and
            Members does not, because every role may read it and it is where "Leave this
            inventory" lives. A viewer without that link is a viewer with no way out. */}
        <li>
          <Link to="/inv/$inv/items" params={{ inv }} search={{ parent: 'root' }}>
            Items
          </Link>
        </li>
        <li>
          <Link to="/inv/$inv/trash" params={{ inv }}>
            Trash
          </Link>
        </li>
        <li>
          <Link to="/inv/$inv/settings" params={{ inv }}>
            Settings
          </Link>
        </li>
        <li>
          <Link to="/inv/$inv/members" params={{ inv }}>
            Members
          </Link>
        </li>
        {caps.admin ? (
          <li>
            <Link to="/inv/$inv/invites" params={{ inv }}>
              Invites
            </Link>
          </li>
        ) : null}
      </ul>
    </>
  )
}
