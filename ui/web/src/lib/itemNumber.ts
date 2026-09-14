/**
 * The item number, as the API renders it and as the UI has to read it back.
 *
 * An item holds at most one number, and a number lives in the same per-inventory namespace as
 * the tags (API spec section 9): a string is held once, whichever kind holds it. That is why a
 * refused number and a refused tag arrive as the same `tag_taken` code, and why the only thing
 * that says which control the API was answering is `details.tag`.
 */

/** The longest custom number the API accepts: trimmed, 1 to 64 characters. */
export const NUMBER_MAX_LENGTH = 64

/** One past the last number the counter can hand out. `next_number` may be set to it. */
export const COUNTER_EXHAUSTED = 1_000_000

/**
 * The counter's own rendering, `{:03}-{:03}` of `n / 1000` and `n % 1000`: 0 is `000-000` and
 * 999 999 is `999-999`.
 *
 * `null` at 1 000 000 and above, which is not a number but the counter's end — rendering it as
 * `1000-000` would name a number no inventory can hold. The settings screen says so in words
 * instead. Negative is `null` for the same reason: there is no number below `000-000`.
 */
export function counterNumber(n: number): string | null {
  if (!Number.isFinite(n)) return null
  const whole = Math.trunc(n)
  if (whole < 0 || whole >= COUNTER_EXHAUSTED) return null
  return `${String(Math.floor(whole / 1000)).padStart(3, '0')}-${String(whole % 1000).padStart(3, '0')}`
}
