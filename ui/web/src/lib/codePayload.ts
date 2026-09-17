/**
 * The web's copy of `app/shared/src/commonMain/kotlin/com/taldro/app/scan/CodePayload.kt`: the one place a
 * camera decode or a pasted string becomes a tag or a refusal, with the same rules and the same four
 * sentences, so a printed label behaves the same whichever client read it.
 *
 * The order is: trim; a taldro link `http(s)://<host>/t/<tag>` becomes `<tag>`; anything else — another URL
 * or a bare string such as a product barcode — stands as it is and is then held to the API's tag rules.
 *
 * Rule 2 matches a taldro link by the SHAPE OF ITS TAG and not by its origin: a client has no configured
 * public UI origin (`TALDRO_PUBLIC_UI_URL` is the API's), and a self-hosted instance is reachable through
 * several. `tt-` plus 16 base32 characters is specific enough that no foreign URL collides with it, and a
 * `/t/<anything else>` link is left whole rather than stolen.
 */

/** The API's bound, counted in Unicode scalars (`api/src/items/tags.rs`, `TagHygiene.MAX_LENGTH`). */
export const MAX_LENGTH = 128

/** The one sentence this file adds; the other three name the rule that bit, as the app's do. */
export const UNUSABLE = "This code can't be used as a tag"
export const EMPTY = 'That code was empty'
export const TOO_LONG = 'That code is too long to use as a tag'
export const CONTROL = 'That code has characters a tag cannot hold'

/** What `api/src/items/generate.rs` mints: `tt-` and 16 lowercase base32 characters. */
export const GENERATED_TAG = /^tt-[a-z2-7]{16}$/

const LINK = /^https?:\/\/[^/]+\/t\/([^/?#]*)\/?$/i

/**
 * U+0000…U+001F and U+007F…U+009F — Rust's `char::is_control`, which the API refuses. Written as a
 * code-point test rather than a regex: `no-control-regex` exists to catch a control character typed into a
 * pattern by accident, and here it is the pattern's whole subject.
 */
function hasControl(s: string): boolean {
  for (const ch of s) {
    const c = ch.codePointAt(0) ?? 0
    if (c <= 0x1f || (c >= 0x7f && c <= 0x9f)) return true
  }
  return false
}

/** Unicode scalars, not UTF-16 units: an emoji is one character to the API and must be one here. */
function codePointLength(s: string): number {
  return [...s].length
}

/** The `<tag>` of an `http(s)://<host>/t/<tag>` payload, or null when it is not that shape at all. */
function tagPart(raw: string): string | null {
  return LINK.exec(raw.trim())?.[1] ?? null
}

export function isTaldroLink(raw: string): boolean {
  const part = tagPart(raw)
  return part !== null && GENERATED_TAG.test(part)
}

export function normaliseCodePayload(raw: string): { tag: string } | { refused: string } {
  const trimmed = raw.trim()
  const link = tagPart(trimmed)
  if (link !== null && GENERATED_TAG.test(link)) return { tag: link }
  // A link of ours whose tag part is empty is the one payload with no better sentence: it IS a taldro
  // label, so "that code was empty" would describe the wrong thing — the code is a perfectly good URL, it
  // just carries no tag.
  if (link !== null && link === '') return { refused: UNUSABLE }
  if (trimmed === '') return { refused: EMPTY }
  if (codePointLength(trimmed) > MAX_LENGTH) return { refused: TOO_LONG }
  if (hasControl(trimmed)) return { refused: CONTROL }
  return { tag: trimmed }
}
