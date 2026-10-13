/**
 * Whole minutes left of a demo that ends at `expiresAt`, rounded UP: with 26 min 10 s left the
 * banner says 27, and it reaches 0 only when the guest is gone (plan Decided question 8).
 */
export function minutesLeft(expiresAt: string, now: number): number {
  return Math.ceil((Date.parse(expiresAt) - now) / 60000)
}
