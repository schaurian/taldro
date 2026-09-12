import { Link } from '@tanstack/react-router'

import type { PathEntry } from '@/api/types'

/**
 * `path` comes from `GET /items/{id}`, which carries the full ancestor chain root-first. That
 * is what makes a deep link render a complete trail without walking parents one request at a
 * time — and it is the only reason the list screen fetches the level item at all.
 */
export function Breadcrumbs({
  inv,
  path,
  currentName,
}: {
  inv: string
  path: PathEntry[]
  currentName?: string
}) {
  return (
    <nav aria-label="Breadcrumb">
      <ol className="crumbs">
        <li>
          <Link to="/inv/$inv/items" params={{ inv }} search={{ parent: 'root' }}>
            Top level
          </Link>
        </li>
        {path.map((p) => (
          <li key={p.id}>
            <Link to="/inv/$inv/items" params={{ inv }} search={{ parent: p.id }}>
              {p.name}
            </Link>
          </li>
        ))}
        {currentName === undefined ? null : (
          <li aria-current="page">
            <span>{currentName}</span>
          </li>
        )}
      </ol>
    </nav>
  )
}
