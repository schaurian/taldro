import { createContext, useContext } from 'react'

import type { InventorySummary, Role } from './types'

/** API spec section 6: owner > editor > viewer, strictly ordered. */
export const RANK: Record<Role, number> = { viewer: 0, editor: 1, owner: 2 }

export function atLeast(role: Role, min: Role): boolean {
  return RANK[role] >= RANK[min]
}

export interface Caps {
  /** Read the inventory, its members, items, images, trash and lookups. Every member. */
  read: boolean
  /** Create, update, move, trash, restore and purge items; set tags; set images. Editor and up. */
  write: boolean
  /**
   * Rename and delete the inventory, change member roles, remove members, create and revoke
   * invites. Owner only. Note that *leaving* is not admin — any member may leave, subject to
   * the last_owner 409.
   */
  admin: boolean
}

export function caps(role: Role): Caps {
  return {
    read: true,
    write: atLeast(role, 'editor'),
    admin: atLeast(role, 'owner'),
  }
}

export const InventoryContext = createContext<{
  inventory: InventorySummary
  caps: Caps
} | null>(null)

/** Throws outside an `/inv/$inv` route, which is a programming error, not a runtime state. */
export function useInventory(): { inventory: InventorySummary; caps: Caps } {
  const v = useContext(InventoryContext)
  if (v === null) throw new Error('useInventory outside an inventory route')
  return v
}
