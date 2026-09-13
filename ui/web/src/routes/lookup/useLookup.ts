import { useQuery } from '@tanstack/react-query'
import type { UseQueryResult } from '@tanstack/react-query'

import { api, unwrap } from '@/api/client'
import { isRetryable } from '@/api/errors'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { ItemDto, LookupResponse } from '@/api/types'

/**
 * Scoped: 200 with the item, or **404** when nothing in this inventory carries the tag.
 * Trashed items are returned too, with `deleted_at` set, so a restore can be offered.
 */
export function useScopedLookup(inv: string, tag: string): UseQueryResult<ItemDto, ApiError> {
  return useQuery<ItemDto, ApiError>({
    queryKey: qk.lookup(inv, tag),
    // openapi-fetch percent-encodes a path parameter, so a tag containing `/`, `#` or `%`
    // leaves the browser as `%2F`, `%23`, `%25` — and the proxy forwards path_and_query()
    // byte-for-byte without re-parsing. Traefik's own normalisation is what the gate observes.
    queryFn: () =>
      unwrap(api.GET('/api/v1/inventories/{inv}/lookup/{tag}', { params: { path: { inv, tag } } })),
    enabled: tag !== '',
    // A 404 is a real answer about this tag: nothing in this inventory carries it. Retrying
    // says nothing new and delays the "no match" message by several seconds. `isRetryable` is
    // the same predicate the client default uses and already excludes `not_found`; naming the
    // code as well is what keeps this from being silently widened into retrying a 422.
    retry: (attempt, e) => attempt < 2 && e.code !== 'not_found' && isRetryable(e),
  })
}

/**
 * Cross-inventory: **always 200**, with a possibly empty `matches` array. An empty list is
 * "no match", not an error — the shapes differ between the two endpoints and the UI must too.
 */
export function useGlobalLookup(tag: string): UseQueryResult<LookupResponse, ApiError> {
  return useQuery<LookupResponse, ApiError>({
    queryKey: qk.lookup(null, tag),
    queryFn: () => unwrap(api.GET('/api/v1/lookup/{tag}', { params: { path: { tag } } })),
    enabled: tag !== '',
  })
}
