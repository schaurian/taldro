import { MutationCache, QueryCache, QueryClient } from '@tanstack/react-query'
import createClient from 'openapi-fetch'

import { ApiError, fromResponse, isRetryable, toApiError } from './errors'
import { qk } from './queryKeys'
import type { paths } from './schema'
import type { ServerInfo } from './types'

/**
 * Same-origin, always. The UI container proxies /api/v1/** and injects the bearer from the
 * sealed cookie, so nothing here ever touches a token and no base URL is ever configurable.
 *
 * The base carries no path because api/openapi.json already spells `/api/v1` into every path
 * key, so the generated `paths` type has the prefix and a base of `/api/v1` would send every
 * request to `/api/v1/api/v1/...`. Paths are written exactly as the document declares them.
 *
 * It is `location.origin` rather than the empty string for two reasons: openapi-fetch builds a
 * `Request` before it fetches, and a relative URL has no base to resolve against there; and
 * writing the origin out makes "same origin" something the code states rather than something a
 * deployment could quietly change.
 */
export const api = createClient<paths>({
  baseUrl: window.location.origin,
  // Resolved per call rather than captured: openapi-fetch destructures `globalThis.fetch` when
  // the client is created, and in a test run that happens while the module graph is still being
  // imported — before msw has replaced it. One indirection, and the client always uses whatever
  // `fetch` the page actually has.
  fetch: (request) => fetch(request),
})

type FetchLike = { data?: unknown; error?: unknown; response: Response }

/** Awaits a call, returns `data` on 2xx, throws an ApiError otherwise. */
export async function unwrap<T extends FetchLike>(p: Promise<T>): Promise<NonNullable<T['data']>> {
  let r: T
  try {
    r = await p
  } catch (e) {
    throw toApiError(e)
  }
  if (!r.response.ok) throw fromResponse(r.error ?? r.data, r.response)
  return r.data as NonNullable<T['data']>
}

/** The same for a 204-returning call. */
export async function unwrapVoid(p: Promise<FetchLike>): Promise<void> {
  let r: FetchLike
  try {
    r = await p
  } catch (e) {
    throw toApiError(e)
  }
  if (!r.response.ok) throw fromResponse(r.error ?? r.data, r.response)
}

/**
 * Where a lost session goes. Ordinarily the sign-in page, keeping where the reader was as
 * `?next=`. On a demo instance (the cached `GET /server` has a `demo`) a lost session is a demo
 * whose 30 minutes are up -- the guest is deleted and there is nothing to sign back in to -- so it
 * goes to the ended screen instead (spec D13).
 */
export function signInHref(
  qc: QueryClient,
  { pathname, search, hash }: Pick<Location, 'pathname' | 'search' | 'hash'> = window.location,
): string {
  if (qc.getQueryData<ServerInfo>(qk.server())?.demo != null) return '/signin?ended=1'
  return `/signin?next=${encodeURIComponent(pathname + search + hash)}`
}

/** A full load of `signInHref`. */
function goToSignIn(qc: QueryClient): void {
  window.location.assign(signInHref(qc))
}

/**
 * `onSessionLost` runs when a signed-in reader's session ends under them: any query or mutation
 * answering 401 `unauthorized` -- the API's session expired (30 days after sign-in), was revoked
 * from another device, or the proxy's cookie aged out. Without it the guard keeps the cached
 * `/me` and every screen just shows errors until a reload. Only while `/me` holds a user: the
 * signed-out pages meet 401s by design and must not bounce.
 */
export function makeQueryClient(
  onSessionLost: (qc: QueryClient) => void = goToSignIn,
): QueryClient {
  const lost = (error: unknown): void => {
    if (toApiError(error).code !== 'unauthorized') return
    if (qc.getQueryData(qk.me()) == null) return
    qc.setQueryData(qk.me(), null)
    onSessionLost(qc)
  }
  const qc: QueryClient = new QueryClient({
    queryCache: new QueryCache({ onError: lost }),
    mutationCache: new MutationCache({ onError: lost }),
    defaultOptions: {
      queries: {
        // Item and inventory bodies are the source of truth for the next PATCH, so they are
        // never served stale to a form. Screens that want caching invalidate explicitly.
        staleTime: 0,
        refetchOnWindowFocus: false,
        retry: (attempt, error) => attempt < 2 && isRetryable(toApiError(error)),
        retryDelay: (attempt, error) => {
          const e = toApiError(error)
          // The API's 503 always carries Retry-After: 1 (API spec section 11). Honour it
          // rather than guessing, so a busy server is not hammered by a backoff of our own.
          if (e.retryAfter !== null) return e.retryAfter * 1000
          return Math.min(1000 * 2 ** attempt, 8000)
        },
      },
      mutations: {
        // Never. Every mutation here is non-idempotent: a replayed POST /items creates two
        // items, and a replayed DELETE deletes the wrong thing after a restore.
        retry: false,
      },
    },
  })
  return qc
}

export { ApiError }
