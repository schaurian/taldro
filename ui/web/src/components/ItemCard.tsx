import { Link } from '@tanstack/react-router'

import type { ItemDto } from '@/api/types'

/**
 * One tile in the item grid. `itemCard`, not `card`: `.card` is the shared auth/settings panel
 * in `components.css` (26rem wide, centred) and a tile is not that.
 */
export function ItemCard({ inv, item }: { inv: string; item: ItemDto }) {
  return (
    <li className="itemCard">
      {/* Task 7 replaces this block with <Photo>. Until then the box is reserved so the grid
          does not shift when photos arrive. */}
      <div className="thumb" aria-hidden="true" />
      {/* A plain anchor, like the "New item" control on the list screen: `/items/$id` is
          registered by task 6, and `Link`'s `to` is typed against the registered tree, so a
          `Link` to it fails `npm run typecheck` today. Task 6 turns both into typed `Link`s. */}
      <a href={`/inv/${inv}/items/${item.id}`}>{item.name}</a>
      <p className="muted">
        {item.quantity === 1 ? null : <span>{item.quantity}× </span>}
        {item.child_count === 0 ? null : (
          <Link to="/inv/$inv/items" params={{ inv }} search={{ parent: item.id }}>
            {item.child_count} inside
          </Link>
        )}
      </p>
      {item.tags.length === 0 ? null : (
        <ul className="tagList">
          {item.tags.slice(0, 2).map((t) => (
            <li key={t}>
              <code>{t}</code>
            </li>
          ))}
          {item.tags.length > 2 ? <li className="muted">+{item.tags.length - 2}</li> : null}
        </ul>
      )}
    </li>
  )
}
