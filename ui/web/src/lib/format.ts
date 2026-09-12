/**
 * Every timestamp in the UI goes through here. `Intl` follows the reader's own locale, so
 * nothing hard-codes a date order; a null or absent value renders as a word rather than as
 * "Invalid Date", which is what `new Date(null)` produces and what three screens would
 * otherwise show for `last_used_at`, `expires_at` and `deleted_at`.
 */
export function formatDateTime(iso: string | null | undefined, fallback = 'never'): string {
  if (iso == null || iso === '') return fallback
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return fallback
  return new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' }).format(d)
}
