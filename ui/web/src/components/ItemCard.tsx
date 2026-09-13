import { Link } from '@tanstack/react-router'

import type { ItemDto } from '@/api/types'

import { Photo } from './Photo'

/**
 * One tile in the item grid. `itemCard`, not `card`: `.card` is the shared auth/settings panel
 * in `components.css` (26rem wide, centred) and a tile is not that.
 */
export function ItemCard({ inv, item }: { inv: string; item: ItemDto }) {
  return (
    <li className="itemCard">
      <Photo image={item.image ?? null} alt={item.name} size="thumb" />
      <Link to="/inv/$inv/items/$id" params={{ inv, id: item.id }}>
        {item.name}
      </Link>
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
