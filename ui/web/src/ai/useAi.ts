import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'

import { api, unwrap } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { AiDraft, ImageWrite, MyAi } from '@/api/types'

/**
 * This account's AI allowance: `all` with no counter on a self-hosted server, `taste` with a
 * lifetime remainder on the hosted one, and `taste_remaining: null` for an address the operator
 * exempted -- which is "no counter", never "none left".
 *
 * `enabled` is the server's capability, passed in rather than read here so this hook has one
 * job. `GET /me/ai` answers on a server with no provider too, so calling it would not fail; it
 * would just be a request per navigation for a number nothing draws.
 */
export function useMyAi(enabled: boolean): UseQueryResult<MyAi, ApiError> {
  return useQuery<MyAi, ApiError>({
    queryKey: qk.myAi(),
    queryFn: () => unwrap(api.GET('/api/v1/me/ai')),
    enabled,
  })
}

/**
 * `POST /inventories/{inv}/ai/draft` with the photo the browser already downscaled -- the same
 * `ImageWrite` the item create would have sent, byte for byte. Nothing is re-encoded here: the
 * provider has to see the photograph the person is looking at.
 *
 * Mutations are never retried (`makeQueryClient`), which is right for this one twice over: a
 * replayed draft spends a second allowance, and every failure this can produce is one the
 * person is told about in a line and can retry by hand.
 */
export function useDraftFromPhoto(inv: string): UseMutationResult<AiDraft, ApiError, ImageWrite> {
  const qc = useQueryClient()
  return useMutation<AiDraft, ApiError, ImageWrite>({
    mutationFn: (image) =>
      unwrap(
        api.POST('/api/v1/inventories/{inv}/ai/draft', {
          params: { path: { inv } },
          body: { image },
        }),
      ),
    onError: async (e) => {
      // The one answer that proves `GET /server` is stale: the capability document said drafts
      // exist and the route says no provider is configured. Re-reading it is what makes every
      // AI control disappear on the next paint instead of going on offering a 503.
      const reason = e.code === 'unavailable' ? e.objectDetail()?.['reason'] : undefined
      if (reason === 'ai_disabled') await qc.invalidateQueries({ queryKey: qk.server() })
    },
    // Settled, not success: a draft that failed may still have been charged for, and a counter
    // that is too high beside a button that just failed is the worst of both answers.
    onSettled: async () => qc.invalidateQueries({ queryKey: qk.myAi() }),
  })
}
