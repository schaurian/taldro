import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'

import { api, unwrap, unwrapVoid } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { PlanDto } from '@/api/types'

/**
 * `GET /me/plan`: the plan this account is under -- the server's own in instance mode, else the
 * strongest key it holds, else Free -- and every key it holds. Never the key itself.
 *
 * A 501 is asked once: between the API's contract PR and the PR that answers the route, it says
 * so every time, and `isRetryable` already refuses `not_implemented`.
 */
export function usePlan(): UseQueryResult<PlanDto, ApiError> {
  return useQuery<PlanDto, ApiError>({
    queryKey: qk.plan(),
    queryFn: () => unwrap(api.GET('/api/v1/me/plan')),
  })
}

/**
 * `POST /me/plan/redeem { key }`. The key travels in this request's BODY and nowhere else.
 *
 * A mutation keeps what it was called with as its `variables` for as long as it is in the
 * mutation cache -- five minutes after its last observer by default. `gcTime: 0` makes that the
 * next tick, and the form lets go of it (`reset()`) the moment it succeeds, so the key does not
 * outlive the request in memory any more than it has to. What is kept is the ANSWER, which names
 * the key by `key_id`.
 *
 * Never retried (`makeQueryClient` retries no mutation): each attempt is a database write on the
 * server and counts against the per-address redemption limit.
 */
export function useRedeemPlan(): UseMutationResult<PlanDto, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<PlanDto, ApiError, string>({
    mutationFn: (key) => unwrap(api.POST('/api/v1/me/plan/redeem', { body: { key } })),
    gcTime: 0,
    onSuccess: async (plan) => {
      qc.setQueryData(qk.plan(), plan)
      // A new plan changes what pays for AI everywhere: the account card and every inventory.
      await qc.invalidateQueries({ queryKey: qk.myAi() })
    },
  })
}

/**
 * `DELETE /me/plan?key_id=`. ALWAYS names the key: without `key_id` the API releases "the one
 * `GET /me/plan` shows", its strongest, and a person who holds two keys and pressed Remove beside
 * one of them must never lose the other.
 */
export function useReleasePlan(): UseMutationResult<void, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, string>({
    mutationFn: (keyId) =>
      unwrapVoid(api.DELETE('/api/v1/me/plan', { params: { query: { key_id: keyId } } })),
    // Settled, not success: a 404 means the key was already released elsewhere, and the list on
    // screen is stale either way.
    onSettled: async () => {
      await Promise.all([
        qc.invalidateQueries({ queryKey: qk.plan() }),
        qc.invalidateQueries({ queryKey: qk.myAi() }),
      ])
    },
  })
}
