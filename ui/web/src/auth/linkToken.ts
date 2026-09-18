import { useEffect, useState } from 'react'

/**
 * The `?token=` of a link in a mail: how it is read, and how it stops being in the address bar.
 *
 * The token is a single-use secret. The API takes it in a JSON BODY -- `POST /auth/verify`,
 * `POST /auth/reset` -- so it never reaches a request line, an access log or a proxy's tracing
 * span. The one place it is exposed is the URL the mail opened, where it sits in the address bar,
 * in the history, in whatever gets pasted into a chat when somebody asks for help, and in the
 * `Referer` of any later same-page request. So it is read once and removed.
 */

/**
 * `?token=` is a secret, so anything that is not a non-empty string is nothing. It has to be
 * checked at the point of use as well as in `validateSearch`, for the reason `validateInvite`
 * does: the router JSON-parses search values, so `?token=42` arrives as the NUMBER 42 and would
 * otherwise be handed to a `string` prop and posted.
 */
export function validateToken(search: Record<string, unknown>): { token?: string } {
  return typeof search.token === 'string' && search.token !== '' ? { token: search.token } : {}
}

/**
 * Removes `token`, and only `token`, from the current URL.
 *
 * `history.replaceState` rather than the router's `navigate({ replace: true })` because
 * `@tanstack/history`'s browser history PATCHES `window.history.replaceState` and notifies its
 * subscribers, so the router's location stays in step in a real browser -- while under the memory
 * history a test uses, this changes `window.location` and nothing else, which is exactly the
 * thing the rule is about. `history.state` is passed through unchanged so the router's own
 * `__TSR_index` and `__TSR_key` survive.
 */
export function stripTokenFromUrl(win: Window = window): void {
  const url = new URL(win.location.href)
  if (!url.searchParams.has('token')) return
  url.searchParams.delete('token')
  win.history.replaceState(win.history.state, '', `${url.pathname}${url.search}${url.hash}`)
}

/**
 * The token, captured on the first render and kept, with the URL cleaned once.
 *
 * The capture is the load-bearing half. Stripping the parameter makes the router re-read the
 * location, so the very next render hands the page `undefined`; a page that read the search again
 * would lose the token between mounting and submitting. `useState(raw)` ignores every later
 * value by construction, which is what a one-shot credential wants.
 */
export function useLinkToken(raw: string | undefined): string | undefined {
  const [token] = useState(raw)
  useEffect(() => {
    stripTokenFromUrl()
  }, [])
  return token
}
