/**
 * Where an item sits in a list that only renders part of itself (`VirtualItems`). A virtual list
 * has 30 `<li>`s in the DOM for 490 things, and without these a screen reader announces "list, 30
 * items" and counts from the first rendered row. `aria-setsize` / `aria-posinset` are allowed on
 * `listitem` for exactly this. `data-index` is what the virtualizer measures a row by.
 */
export interface VirtualPosition {
  index: number
  size: number
  /** The virtual row: the item's own index in Rows, its grid row in Cards. */
  row: number
}

export function positionProps(
  position: VirtualPosition | undefined,
): Record<string, number> | Record<string, never> {
  return position === undefined
    ? {}
    : {
        'aria-setsize': position.size,
        'aria-posinset': position.index + 1,
        'data-index': position.row,
      }
}
