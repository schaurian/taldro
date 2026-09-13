import { LookupView } from '@/routes/lookup/LookupView'

/**
 * `/scan`: find a tag across every inventory the account is a member of.
 *
 * Outside any inventory, so it calls no `useInventory()` and hangs off the app layout rather
 * than off `/inv/$inv` -- a scanned label is not scoped to whichever inventory happened to be on
 * screen, which is the whole reason this endpoint exists beside the scoped one.
 */
export function ScanPage({ tag, onTagChange }: { tag: string; onTagChange: (t: string) => void }) {
  return <LookupView inv={null} tag={tag} onTagChange={onTagChange} />
}
