import { useEffect, useId, useRef, useState } from 'react'

import { useDebounced } from '@/lib/useDebounced'
import { useInfiniteItems } from '@/lib/useInfiniteItems'

/**
 * Picks a destination for a move. Deliberately a search over the **flat** listing rather than a
 * tree walk: the target of a move is usually known by name, and the API's flat listing is one
 * request where a tree walk is one per level.
 *
 * `onPick(null)` is **Move to root**, and it is the only control in the entire UI that sends
 * `parent_id: null`.
 */
export function ItemPicker({
  open,
  inv,
  excludeId,
  title,
  onPick,
  onCancel,
}: {
  open: boolean
  inv: string
  excludeId?: string
  title: string
  onPick: (id: string | null) => void
  onCancel: () => void
}) {
  const ref = useRef<HTMLDialogElement>(null)
  const uid = useId()

  useEffect(() => {
    const el = ref.current
    if (el === null) return
    if (open && !el.open) el.showModal()
    if (!open && el.open) el.close()
  }, [open])

  useEffect(() => {
    const el = ref.current
    if (el === null) return
    const handler = (e: Event) => {
      e.preventDefault()
      onCancel()
    }
    el.addEventListener('cancel', handler)
    return () => el.removeEventListener('cancel', handler)
  }, [onCancel])

  return (
    <dialog ref={ref} aria-labelledby={`${uid}-title`}>
      <h2 id={`${uid}-title`}>{title}</h2>
      {/* Mounted only while open, the way ConfirmDialog's body is. The list below is the whole
          flat listing of the inventory, so a body that mounted with the screen would spend that
          request on every item anybody opens -- a viewer, who can move nothing, included. */}
      {open ? (
        <ItemPickerBody
          inv={inv}
          onPick={onPick}
          {...(excludeId === undefined ? {} : { excludeId })}
        />
      ) : null}
      <div className="dialogActions">
        <button type="button" onClick={onCancel}>
          Cancel
        </button>
      </div>
    </dialog>
  )
}

function ItemPickerBody({
  inv,
  excludeId,
  onPick,
}: {
  inv: string
  excludeId?: string
  onPick: (id: string | null) => void
}) {
  const uid = useId()
  const [typed, setTyped] = useState('')
  const q = useDebounced(typed)
  const list = useInfiniteItems(inv, undefined, q)

  // The item itself can never be its own parent. Descendants are refused by the API with a 409
  // `cycle`, which the caller renders — filtering them here would need the whole subtree.
  const candidates = list.items.filter((i) => i.id !== excludeId)

  return (
    <>
      <label htmlFor={`${uid}-search`}>Search for the destination</label>
      <input
        id={`${uid}-search`}
        type="search"
        value={typed}
        onChange={(e) => setTyped(e.target.value)}
      />
      <ul className="pickerList">
        <li>
          <button type="button" onClick={() => onPick(null)}>
            Top level (no parent)
          </button>
        </li>
        {candidates.map((i) => (
          <li key={i.id}>
            <button type="button" onClick={() => onPick(i.id)}>
              {i.name}
            </button>
          </li>
        ))}
      </ul>
      {list.hasNextPage ? (
        <button type="button" onClick={list.fetchNextPage}>
          Load more
        </button>
      ) : null}
    </>
  )
}
