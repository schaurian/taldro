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

const DIGIT = /\p{Nd}/u

function isDigit(s: string, i: number): boolean {
  return DIGIT.test(s.charAt(i))
}

/**
 * Item numbers in NUMERIC order, which is the order a printed run of labels is in: `000-009`
 * before `000-010`, and `9` before `10` (#366). The same walk as the app's `compareNumbers` in
 * `app/shared/src/commonMain/kotlin/com/taldro/app/ui/text/ItemNumber.kt`, so both halves sort a
 * list identically.
 *
 * Counter numbers are zero-padded, so text order happens to agree with number order for them --
 * which is what made `localeCompare` look right until somebody typed a custom number. A custom
 * number is any text up to `NUMBER_MAX_LENGTH`; "9" and "10" are both legal, and as text "10"
 * sorts first.
 *
 * Each run of digits is compared by value (leading zeros stripped, then by length, then
 * lexically, so a number longer than a double can hold loses no precision), and everything
 * between the runs is compared character by character, case-insensitively. Whatever is left
 * when one side runs out decides: the shorter one is the smaller.
 */
export function compareNumbers(a: string, b: string): number {
  let i = 0
  let j = 0
  while (i < a.length && j < b.length) {
    if (isDigit(a, i) && isDigit(b, j)) {
      const startA = i
      const startB = j
      while (i < a.length && isDigit(a, i)) i++
      while (j < b.length && isDigit(b, j)) j++
      const digitsA = a.slice(startA, i).replace(/^0+/, '')
      const digitsB = b.slice(startB, j).replace(/^0+/, '')
      if (digitsA.length !== digitsB.length) return digitsA.length - digitsB.length
      if (digitsA !== digitsB) return digitsA < digitsB ? -1 : 1
    } else {
      const ca = a.charAt(i).toLowerCase()
      const cb = b.charAt(j).toLowerCase()
      if (ca !== cb) return ca < cb ? -1 : 1
      i++
      j++
    }
  }
  return a.length - i - (b.length - j)
}
