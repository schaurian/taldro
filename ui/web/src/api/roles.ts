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

/**
 * A role as three words, never the value on the wire.
 *
 * The mirror of `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/MembersScreen.kt::roleWord`
 * (web parity checklist rows H1, S14, P3). `role` is a lowercase enum on the wire — `owner`,
 * `editor`, `viewer` — and three web screens printed it verbatim, so the same person read
 * "owner" on the inventory card and "You are the owner" one click away. One vocabulary, one
 * function, and the enum stops at this file.
 */
export function roleWord(role: Role): string {
  switch (role) {
    case 'owner':
      return 'Owner'
    case 'editor':
      return 'Can edit'
    case 'viewer':
      return 'Can view'
  }
}

/**
 * What the signed-in reader may do here, as a sentence (`SettingsScreen.kt:323-329`,
 * `HubScreen.kt:198-208`). The screens that address the reader use this; the screens that label
 * somebody else's role use [roleWord].
 */
export function roleSentence(role: Role): string {
  switch (role) {
    case 'owner':
      return 'You are the owner'
    case 'editor':
      return 'You can edit'
    case 'viewer':
      return 'You can view'
  }
}

/**
 * What an invite hands out, mid-sentence (`MembersScreen.kt:336-346`): "can edit · 2 of 5 uses ·
 * expires in 6 days". Lower case because it is a clause, not a label — and `owner` has no verb
 * on the app side either.
 */
export function inviteRoleWord(role: Role): string {
  switch (role) {
    case 'owner':
      return 'owner'
    case 'editor':
      return 'can edit'
    case 'viewer':
      return 'can view'
  }
}

/**
 * An inventory's one-line summary: "Owner · 247 items", "Can edit · 1 item".
 *
 * The mirror of `InventoriesScreen.kt::inventoryLine`, and the reason it lives here rather than
 * on either screen: Home renders it under the inventory's name (row H1) and the inventory list
 * renders it on every card (row S14), and the two used to disagree — one said `owner` and neither
 * got the singular right, so an inventory holding one thing read "1 items".
 */
export function inventoryLine(inventory: InventorySummary): string {
  const things = inventory.item_count === 1 ? '1 item' : `${inventory.item_count} items`
  return `${roleWord(inventory.role)} · ${things}`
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
