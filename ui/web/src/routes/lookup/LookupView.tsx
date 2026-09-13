import { Link } from '@tanstack/react-router'
import { useState } from 'react'

import { toApiError } from '@/api/errors'
import type { ItemDto } from '@/api/types'
import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import { Photo } from '@/components/Photo'
import { QrScanner } from '@/components/QrScanner'
import { useToast } from '@/components/Toasts'
import { useRestoreItem } from '@/routes/trash/useTrash'

import { useGlobalLookup, useScopedLookup } from './useLookup'

/**
 * One component for both lookups. `inv === null` is the cross-inventory search.
 *
 * The manual field comes first and is focused first, always. The camera is an accelerator, not
 * the interface: it is unavailable on a desktop without a webcam, refused in an insecure
 * context, and useless for an NFC tag whose id somebody read off a label.
 */
export function LookupView({
  inv,
  tag,
  onTagChange,
  canRestore = false,
}: {
  inv: string | null
  tag: string
  onTagChange: (t: string) => void
  /**
   * May the reader restore a hit that is in the trash? `caps.write`, handed down rather than
   * read here, because this component also renders `/scan`, which is outside every inventory
   * and where `useInventory()` would throw. Default false: the cross-inventory screen has no
   * inventory to have caps in, and a control that is not offered is a 403 that cannot happen.
   */
  canRestore?: boolean
}) {
  const [typed, setTyped] = useState(tag)
  const [scanning, setScanning] = useState(false)
  const scoped = useScopedLookup(inv ?? '', inv === null ? '' : tag)
  const global = useGlobalLookup(inv === null ? tag : '')
  const restore = useRestoreItem(inv ?? '')
  const toast = useToast()

  const scopedMiss = scoped.isError && toApiError(scoped.error).code === 'not_found'

  return (
    <>
      <h1 tabIndex={-1}>{inv === null ? 'Find a tag anywhere' : 'Find a tag'}</h1>

      <form
        className="lookupForm"
        onSubmit={(e) => {
          e.preventDefault()
          onTagChange(typed.trim())
        }}
      >
        <label htmlFor="tag">Tag</label>
        <input
          id="tag"
          type="text"
          autoFocus
          autoComplete="off"
          autoCapitalize="off"
          spellCheck={false}
          value={typed}
          onChange={(e) => setTyped(e.target.value)}
        />
        <button type="submit" disabled={typed.trim() === ''}>
          Look up
        </button>
        <button type="button" onClick={() => setScanning(true)}>
          Scan a code
        </button>
        <p className="hint">
          Type or paste a tag, or scan a QR code. Tags are case-sensitive and stored exactly as they
          were written.
        </p>
      </form>

      <QrScanner
        open={scanning}
        onClose={() => setScanning(false)}
        onRead={(text) => {
          // Trimmed, like every other tag path here: the submit handler above, `TagInput.add`, and
          // `DetailPage`'s own `onRead`. Label printers routinely end a QR payload with a newline,
          // and the API trims on write — so an untrimmed lookup can never match what was stored,
          // and the one flow this screen exists for would answer "no item carries that tag".
          const scanned = text.trim()
          setScanning(false)
          setTyped(scanned)
          onTagChange(scanned)
        }}
      />

      {/* A scoped miss is a 404 and is not an error to bannerise. */}
      <ErrorBanner error={scopedMiss ? null : (scoped.error ?? global.error)} />

      {inv !== null && scopedMiss ? (
        <EmptyState
          title="No item in this inventory carries that tag"
          body={
            <>
              It may be in another inventory —{' '}
              <Link to="/scan" search={{ tag }}>
                search everywhere
              </Link>
              .
            </>
          }
        />
      ) : null}

      {inv !== null && scoped.isSuccess ? (
        <Hit
          inv={inv}
          item={scoped.data}
          canRestore={canRestore}
          onRestore={() =>
            restore.mutate(scoped.data.id, {
              onSuccess: (back) => toast(`${back.name} is back.`),
            })
          }
        />
      ) : null}

      {/* The cross-inventory endpoint answers 200 with an empty array for a miss. Treating
          that as an error would put a red banner on a perfectly successful request. */}
      {inv === null && global.isSuccess && global.data.matches.length === 0 ? (
        <EmptyState title="No match" body="No item in any of your inventories carries that tag." />
      ) : null}

      {inv === null && global.isSuccess && global.data.matches.length > 0 ? (
        <ul className="lookupRows" aria-label="Matches">
          {global.data.matches.map((m) => (
            <li key={`${m.inventory.id}:${m.item.id}`}>
              <Photo image={m.item.image ?? null} alt={m.item.name} size="thumb" />
              <div>
                <Link to="/inv/$inv/items/$id" params={{ inv: m.inventory.id, id: m.item.id }}>
                  {m.item.name}
                </Link>
                <p className="muted">
                  in {m.inventory.name}
                  {m.item.deleted_at == null ? null : ' · in the trash'}
                </p>
              </div>
            </li>
          ))}
        </ul>
      ) : null}
    </>
  )
}

/**
 * The scoped answer is one item, never a list, so this is a single row rather than a list of
 * one -- a `ul` with one `li` announces "list, 1 item" to say nothing a reader needed.
 */
function Hit({
  inv,
  item,
  canRestore,
  onRestore,
}: {
  inv: string
  item: ItemDto
  canRestore: boolean
  onRestore: () => void
}) {
  return (
    <div className="lookupHit">
      <Photo image={item.image ?? null} alt={item.name} size="thumb" />
      <div>
        <Link to="/inv/$inv/items/$id" params={{ inv, id: item.id }}>
          {item.name}
        </Link>
        {/* Lookups return trashed items too, with deleted_at set, precisely so a restore can
            be offered right here (API spec section 9). */}
        {item.deleted_at == null ? null : (
          <>
            {/* Said to every role: a viewer who cannot restore it still has to be told where
                it went, which is the same reason the trash screen is readable by all. The
                button is what `caps.write` gates -- hidden rather than disabled, which is what
                makes the 403 unreachable rather than merely unlikely. */}
            <p className="muted">This item is in the trash.</p>
            {canRestore ? (
              <button type="button" onClick={onRestore}>
                Restore it
              </button>
            ) : null}
          </>
        )}
      </div>
    </div>
  )
}
