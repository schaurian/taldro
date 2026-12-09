/**
 * The inventory a reader was last in, kept in `localStorage["taldro.lastInventory"]`: an id, not
 * server state, and the one preference the app has always kept there (see `ai/prefs.ts`).
 *
 * `/` resumes it; the account screens keep its navigation beside them so they are not a dead end
 * (design review r1, #21); `/scan` sends a reader into its Look up. A private window can throw on
 * `localStorage` access, so both halves swallow that and act as if nothing was remembered.
 */
export const LAST_INVENTORY = 'taldro.lastInventory'

export function lastInventory(): string | null {
  try {
    return window.localStorage.getItem(LAST_INVENTORY)
  } catch {
    return null
  }
}

export function rememberInventory(inv: string): void {
  try {
    window.localStorage.setItem(LAST_INVENTORY, inv)
  } catch {
    // Not remembered; `/` then shows the list, which is the right answer for a reader with none.
  }
}
