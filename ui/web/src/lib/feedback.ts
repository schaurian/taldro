/**
 * "Write to us" and "Copy details": everything here is text the reader sends themselves.
 *
 * Nothing in this module talks to a server. A mailto link opens the reader's own mail app with a
 * prefilled draft they can edit or discard, and the details are copied to their clipboard -- so the
 * privacy notice's "no crash reporting" stays true: no data leaves the device unless the reader
 * sends it by hand.
 */

export const FEEDBACK_ADDRESS = 'taldro@schauer.to'
export const FEEDBACK_SUBJECT = 'taldro feedback'

/**
 * The version this bundle was built as. `deploy/Dockerfile.ui` passes the image tag in as
 * `VITE_TALDRO_VERSION`; a local `npm run dev` or test run has none and says `dev`.
 */
export const APP_VERSION: string =
  (import.meta.env['VITE_TALDRO_VERSION'] as string | undefined) || 'dev'

/** The browser, as the reader's own user agent string names it. */
export function webPlatform(): string {
  return `web (${navigator.userAgent})`
}

/**
 * `mailto:` with the subject and a body that already carries what a reply would ask for first.
 * `encodeURIComponent` rather than `URLSearchParams`, which writes a space as `+` -- and a mail app
 * shows a literal `+` there (RFC 6068 wants `%20`).
 */
export function feedbackMailto(
  version: string,
  platform: string,
  address: string = FEEDBACK_ADDRESS,
): string {
  const body = ['', '', '---', `Version: ${version}`, `Platform: ${platform}`].join('\n')
  return `mailto:${address}?subject=${encodeURIComponent(FEEDBACK_SUBJECT)}&body=${encodeURIComponent(body)}`
}

const UUID = /\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b/gi
const EMAIL = /[^\s@"'<>()]+@[^\s@"'<>()]+\.[^\s@"'<>()]+/g
// A quoted run is how a message names a value: `Item "Grandma's ring" not found`, a JSON body, a
// property value. Straight and typographic quotes, single and double; short runs only, so a
// stray apostrophe cannot swallow a whole stack trace.
const QUOTED = /"[^"\n]{0,200}"|'[^'\n]{0,200}'|“[^”\n]{0,200}”|‘[^’\n]{0,200}’/g

/**
 * The parts of an error text that can be the reader's own data, replaced: ids (an inventory or an
 * item), email addresses, and anything in quotes. What is left is the shape of the failure --
 * which is what a bug report needs -- and not what was in the inventory when it happened.
 */
export function scrub(text: string): string {
  return text.replace(UUID, '<id>').replace(EMAIL, '<email>').replace(QUOTED, '"…"')
}

/**
 * The route as a bug report wants it: the path, with ids replaced, and without the search or the
 * hash -- `?q=` is whatever the reader typed into search.
 */
export function scrubRoute(pathname: string): string {
  return scrub(pathname)
}

/** The text "Copy details" puts on the clipboard. */
export function errorDetails(input: {
  version: string
  platform: string
  route: string
  error: unknown
}): string {
  const { message, stack } = describe(input.error)
  return [
    `taldro ${input.version}`,
    `Platform: ${input.platform}`,
    `Route: ${scrubRoute(input.route)}`,
    `Error: ${scrub(message)}`,
    ...(stack === null ? [] : ['', scrub(stack)]),
  ].join('\n')
}

function describe(error: unknown): { message: string; stack: string | null } {
  if (error instanceof Error) {
    return { message: `${error.name}: ${error.message}`, stack: error.stack ?? null }
  }
  return { message: typeof error === 'string' ? error : 'unknown error', stack: null }
}
