import type { ErrorComponentProps } from '@tanstack/react-router'

import { toApiError } from '@/api/errors'

/**
 * What the page shows before the router has anything to show.
 *
 * `rootRoute`'s component is `App`, and `App` is what holds `MantineProvider` — so until the
 * first match resolves, NOTHING is mounted: no providers, no theme, no styles. That is not a
 * theoretical window. Every signed-in entry point runs an async `beforeLoad` (`requireSignedIn`,
 * which fetches `/api/v1/me`) and `/` runs a loader after it, so the whole first paint waits on
 * the network. With no pending UI and no error UI the failure modes were both *silent*:
 *
 *   - `/me` slow or never answering -> `#root` stays empty for as long as it takes, and for ever
 *     if it never answers,
 *   - `/me` answering anything that is neither 200 nor a 401 -> react-query retries twice, the
 *     guard rethrows, and `#root` stays empty,
 *
 * and in both cases `document.readyState` is `complete`, there are zero `<style>` elements,
 * there is no `data-mantine-color-scheme`, and no error is logged, thrown or rejected. A blank
 * white page that reports nothing at all is the worst possible answer to "the API is unwell",
 * and it is indistinguishable at a glance from a broken build — which is exactly how it was
 * first misread.
 *
 * Neither component may use Mantine. They can render with `MantineProvider` ABOVE them (a child
 * route pending under a resolved root) or with nothing above them at all (the first match still
 * pending), and a Mantine component in the second case throws "MantineProvider was not found in
 * component tree" — turning a slow API into a genuinely broken page. Plain elements and the two
 * classes in `reset.css`, which come from the build's own stylesheet and need no provider.
 *
 * Neither is a live region either, and that is deliberate rather than an omission. API design
 * spec section 11 allows EXACTLY ONE `role="status" aria-live="polite"` region in this app, and
 * `Toasts` owns it; a second one interleaves its announcements with the first. The argument is
 * the same one `inventoriesRoute` makes for its `role="presentation"` alert: a live region
 * announces a CHANGE to a region already on the page, and both of these arrive WITH the page —
 * there is nothing to announce, because there was nothing there before. The first `router.load()`
 * happens before any of this is on screen.
 */
export function BootPending() {
  return (
    <div className="boot">
      <p className="bootMsg">Loading taldro…</p>
    </div>
  )
}

/**
 * The other half: a first match that REJECTED. `requireSignedIn` turns a 401 into a redirect, so
 * anything arriving here is the API being unreachable, timing out or erroring — none of which
 * the reader can fix, and all of which a reload can answer once it is over.
 */
export function BootError({ error }: ErrorComponentProps) {
  // `toApiError` never throws and always yields a message, including for a bare network failure.
  const { message } = toApiError(error)
  return (
    <div className="boot">
      <p className="bootMsg">taldro could not start.</p>
      <p className="bootDetail">{message}</p>
      {/* A plain reload, not `router.invalidate()`: whatever failed happened before any provider
          mounted, so the cheapest correct recovery is the one that rebuilds all of it. */}
      <button type="button" onClick={() => window.location.reload()}>
        Try again
      </button>
    </div>
  )
}
