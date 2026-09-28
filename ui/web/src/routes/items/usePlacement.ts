import { keepPreviousData, useQuery } from '@tanstack/react-query'
import type { UseQueryResult } from '@tanstack/react-query'

import { api, unwrap } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { PlacementAnswer, PlacementRequest } from '@/api/types'
import { useDebounced } from '@/lib/useDebounced'

import { PLACEMENT_DEBOUNCE_MS } from './place'

/**
 * `POST /inventories/{inv}/placement` (#374), once the words have settled.
 *
 * Debounced on the body as JSON, not on the object: a fresh object every render would restart
 * the timer every render and never settle. `keepPreviousData`, so the row does not fall back to
 * Top level for the moment between two answers while somebody types. No retry and no error
 * surface: a failure -- an older server's 404, the contract's 501 -- is simply no suggestion.
 * Not an AI call: nothing here spends, and no counter moves.
 */
export function usePlacement(
  inv: string,
  body: PlacementRequest | null,
  enabled: boolean,
): UseQueryResult<PlacementAnswer, ApiError> {
  const words = body === null ? null : JSON.stringify(body)
  const settled = useDebounced(words, PLACEMENT_DEBOUNCE_MS)
  return useQuery<PlacementAnswer, ApiError>({
    queryKey: qk.placement(inv, settled ?? ''),
    queryFn: () =>
      unwrap(
        api.POST('/api/v1/inventories/{inv}/placement', {
          params: { path: { inv } },
          body: JSON.parse(settled as string) as PlacementRequest,
        }),
      ),
    enabled: enabled && settled !== null,
    placeholderData: keepPreviousData,
    retry: false,
    staleTime: 60_000,
  })
}
