/**
 * The one thing the web remembers about an import between visits: which photographs are still
 * owed, and to whom (decided questions 5 and 6).
 *
 * Ids and the file's fingerprint only -- the same kind of pointer as the last-inventory id this
 * app already keeps -- and never a token, a name or a count, which are server state and would go
 * stale here (CLAUDE.md). One slot: a new import by anyone replaces it, and it is read back only
 * for the person who wrote it.
 */
const KEY = 'taldro.importPhotos.v1'

export interface PendingPhotos {
  /** Who started the import. Nobody else is ever offered this record. */
  user: string
  /** The inventory the import made. */
  inventory: string
  /** What the file said about itself, so a resume refuses a different file. */
  source: { inventory: string; exportedAt: string }
  /** Archive item id -> the item it became, for every live item whose photograph is owed. */
  ids: Record<string, string>
}

export function readPending(user: string): PendingPhotos | null {
  let raw: string | null
  try {
    raw = window.localStorage.getItem(KEY)
  } catch {
    return null
  }
  if (raw === null) return null
  let record: unknown
  try {
    record = JSON.parse(raw)
  } catch {
    return null
  }
  return isPending(record) && record.user === user ? record : null
}

/** False when the browser refused: the run still works, only a later visit cannot continue it. */
export function writePending(record: PendingPhotos): boolean {
  try {
    window.localStorage.setItem(KEY, JSON.stringify(record))
    return true
  } catch {
    return false
  }
}

/** Only the owner's own record: clearing for whoever is signed in must not wipe someone else's. */
export function clearPending(user: string): void {
  if (readPending(user) === null) return
  try {
    window.localStorage.removeItem(KEY)
  } catch {
    // Nothing to clear in a browser that refuses storage.
  }
}

function isPending(v: unknown): v is PendingPhotos {
  if (typeof v !== 'object' || v === null) return false
  const r = v as Record<string, unknown>
  const source = r['source']
  const ids = r['ids']
  if (typeof source !== 'object' || source === null) return false
  const s = source as Record<string, unknown>
  return (
    typeof r['user'] === 'string' &&
    typeof r['inventory'] === 'string' &&
    typeof s['inventory'] === 'string' &&
    typeof s['exportedAt'] === 'string' &&
    typeof ids === 'object' &&
    ids !== null &&
    !Array.isArray(ids) &&
    Object.values(ids).every((id) => typeof id === 'string')
  )
}
