import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'
import { useRef } from 'react'

import { api, unwrap, unwrapVoid } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { invalidateInventory, qk } from '@/api/queryKeys'
import type {
  AiDraft,
  AskAnswer,
  AskRequest,
  ConfirmRequest,
  FindAnswer,
  ImageWrite,
  MyAi,
  ProposalView,
  ReceiptAnswer,
  ReceiptRequest,
  SearchResults,
  Thread,
  Threads,
  UndoResult,
} from '@/api/types'

/**
 * This account's AI allowance: `all` with no counter on a self-hosted server, `taste` with a
 * lifetime remainder on the hosted one, and -- since plans (#186) -- a plan's allowance, its seat
 * and its status. With `inv`, the answer is what pays for AI in THAT inventory, which is what a
 * screen inside an inventory must show: an AI action is charged to the plan covering it.
 *
 * `enabled` is the server's capability, passed in rather than read here so this hook has one
 * job. `GET /me/ai` answers on a server with no provider too, so calling it would not fail; it
 * would just be a request per navigation for a number nothing draws.
 */
export function useMyAi(enabled: boolean, inv?: string): UseQueryResult<MyAi, ApiError> {
  return useQuery<MyAi, ApiError>({
    queryKey: qk.myAi(inv),
    queryFn: () =>
      unwrap(
        inv === undefined
          ? api.GET('/api/v1/me/ai')
          : api.GET('/api/v1/me/ai', { params: { query: { inventory: inv } } }),
      ),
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

/**
 * `POST /inventories/{inv}/ai/find`: one photograph, matched against this inventory. One find,
 * when the person asks for one.
 *
 * A MUTATION and never a query, and that is about money: a query retries on failure, refetches
 * on window focus and replays from cache on remount, and each of those is one AI action nobody
 * pressed a button for. `gcTime: 0` so the answer -- which carries a draft made from somebody's
 * photograph -- does not sit in the cache after the surface that asked for it has gone.
 *
 * `retry: false` is already `makeQueryClient`'s rule for every mutation; it is spelled out here
 * because this is the one hook where a retry would be a second charge rather than a second
 * request, and a default that moved must not move this.
 */
export function useFindByPhoto(inv: string): UseMutationResult<FindAnswer, ApiError, ImageWrite> {
  const qc = useQueryClient()
  return useMutation<FindAnswer, ApiError, ImageWrite>({
    gcTime: 0,
    retry: false,
    mutationFn: (image) =>
      unwrap(
        api.POST('/api/v1/inventories/{inv}/ai/find', {
          params: { path: { inv } },
          body: { image },
        }),
      ),
    onError: async (e) => {
      // Exactly `useDraftFromPhoto`'s rule: the one answer that proves `GET /server` is stale,
      // which is what makes every AI control disappear on the next paint instead of going on
      // offering a 503.
      const reason = e.code === 'unavailable' ? e.objectDetail()?.['reason'] : undefined
      if (reason === 'ai_disabled') await qc.invalidateQueries({ queryKey: qk.server() })
    },
    // Settled, not success: a find that failed may still have been charged for, and a counter
    // that is too high beside an action that just failed is the worst of both answers.
    onSettled: async () => qc.invalidateQueries({ queryKey: qk.myAi() }),
  })
}

// --- AI slice 2: ask taldro, and the search by meaning under it ---

/**
 * `GET /inventories/{inv}/search`: word matches and, where this server computes embeddings,
 * matches by meaning beneath them.
 *
 * NOT an AI call. No provider is dialled, nothing leaves the server and nobody is billed -- which
 * is why `enabled` is `ai.smart_search` and not `ai.ask`, and why this hook lives beside the AI
 * calls only because the section it feeds is labelled by meaning.
 *
 * `enabled` carries BOTH the capability and "there is a term", passed in rather than read here so
 * the hook has one job. `limit` is fixed at 20: the contract's default, the spec's "top 20", and
 * a number a person scrolls rather than pages.
 */
export function useSmartSearch(
  inv: string,
  q: string,
  enabled: boolean,
): UseQueryResult<SearchResults, ApiError> {
  return useQuery<SearchResults, ApiError>({
    queryKey: qk.search(inv, q),
    queryFn: () =>
      unwrap(
        api.GET('/api/v1/inventories/{inv}/search', {
          params: { path: { inv }, query: { q, limit: 20 } },
        }),
      ),
    enabled,
  })
}

/** This person's conversations about this inventory, newest use first (the API orders them). */
export function useThreads(inv: string, enabled: boolean): UseQueryResult<Threads, ApiError> {
  return useQuery<Threads, ApiError>({
    queryKey: qk.threads(inv),
    queryFn: () =>
      unwrap(api.GET('/api/v1/inventories/{inv}/ai/threads', { params: { path: { inv } } })),
    enabled,
  })
}

/**
 * One conversation. `null` is "there is no open conversation" -- a fresh page -- and is not a
 * request for one, so the hook is disabled rather than being handed an empty id.
 */
export function useThread(inv: string, threadId: string | null): UseQueryResult<Thread, ApiError> {
  return useQuery<Thread, ApiError>({
    queryKey: qk.thread(inv, threadId ?? ''),
    queryFn: () =>
      unwrap(
        api.GET('/api/v1/inventories/{inv}/ai/threads/{id}', {
          params: { path: { inv, id: threadId ?? '' } },
        }),
      ),
    enabled: threadId !== null,
  })
}

/**
 * `POST /inventories/{inv}/ai/ask`. One question is ONE AI action against the same ledger and the
 * same lifetime allowance a draft spends, however many provider calls the API makes for it.
 *
 * Mutations are never retried (`makeQueryClient`), which is right twice over: a replayed question
 * spends a second action, and every failure this can produce is one the person is told about in
 * a line and can send again by hand -- with the question still in the box.
 */
export function useAskTaldro(inv: string): UseMutationResult<AskAnswer, ApiError, AskRequest> {
  const qc = useQueryClient()
  return useMutation<AskAnswer, ApiError, AskRequest>({
    mutationFn: (body) =>
      unwrap(api.POST('/api/v1/inventories/{inv}/ai/ask', { params: { path: { inv } }, body })),
    onError: async (e) => {
      // Exactly `useDraftFromPhoto`'s rule: the one answer that proves `GET /server` is stale.
      const reason = e.code === 'unavailable' ? e.objectDetail()?.['reason'] : undefined
      if (reason === 'ai_disabled') await qc.invalidateQueries({ queryKey: qk.server() })
    },
    onSettled: async () => {
      // Settled, not success: a question that failed may still have been charged for. The thread
      // list is re-read too -- a first question creates a conversation and every question moves
      // one to the top of the list.
      await Promise.all([
        qc.invalidateQueries({ queryKey: qk.myAi() }),
        qc.invalidateQueries({ queryKey: qk.threads(inv) }),
      ])
    },
  })
}

/** `DELETE /inventories/{inv}/ai/threads/{id}`: one conversation, gone from the server. */
export function useDeleteThread(inv: string): UseMutationResult<void, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, string>({
    mutationFn: (id) =>
      unwrapVoid(
        api.DELETE('/api/v1/inventories/{inv}/ai/threads/{id}', { params: { path: { inv, id } } }),
      ),
    onSuccess: async (_v, id) => {
      // Removed, not invalidated: the conversation is gone, and a refetch of it is a guaranteed
      // 404 banner over a screen that is already on its way out. This is `forgetInventory`'s rule
      // applied to one row.
      qc.removeQueries({ queryKey: qk.thread(inv, id) })
      await qc.invalidateQueries({ queryKey: qk.threads(inv) })
    },
  })
}

/** `DELETE /inventories/{inv}/ai/threads`: every conversation this person has here. */
export function useDeleteThreads(inv: string): UseMutationResult<void, ApiError, void> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, void>({
    mutationFn: () =>
      unwrapVoid(api.DELETE('/api/v1/inventories/{inv}/ai/threads', { params: { path: { inv } } })),
    onSuccess: async () => {
      qc.removeQueries({ queryKey: ['askThread', inv] })
      await qc.invalidateQueries({ queryKey: qk.threads(inv) })
    },
  })
}

// --- Receipt intake (#377) ---

/**
 * `POST /inventories/{inv}/ai/receipt`: one document read, ONE AI action whatever its length.
 * Nothing is written on the server but the ledger row; the review that comes back lives in the
 * page's memory.
 *
 * A mutation, never retried and with `gcTime: 0`, for `useFindByPhoto`'s reasons: a retry is a
 * second charge, and the answer carries what was printed on somebody's receipt. `abort` is
 * **Back** while the provider is reading -- up to a minute -- and the page says what that costs.
 */
export function useReadReceipt(inv: string): {
  read: UseMutationResult<ReceiptAnswer, ApiError, ReceiptRequest>
  abort: () => void
} {
  const qc = useQueryClient()
  const controller = useRef<AbortController | null>(null)
  const read = useMutation<ReceiptAnswer, ApiError, ReceiptRequest>({
    gcTime: 0,
    retry: false,
    mutationFn: (body) => {
      controller.current = new AbortController()
      return unwrap(
        api.POST('/api/v1/inventories/{inv}/ai/receipt', {
          params: { path: { inv } },
          body,
          signal: controller.current.signal,
        }),
      )
    },
    onError: async (e) => {
      const reason = e.code === 'unavailable' ? e.objectDetail()?.['reason'] : undefined
      if (reason === 'ai_disabled') await qc.invalidateQueries({ queryKey: qk.server() })
    },
    // Settled, not success: a read that failed or was stopped may still have been charged.
    onSettled: async () => qc.invalidateQueries({ queryKey: qk.myAi() }),
  })
  return {
    read,
    abort: () => {
      controller.current?.abort()
      controller.current = null
    },
  }
}

// --- Ask actions (#460): acting on a proposal. None of these spends an AI action (spec D7). ---

/**
 * One proposal, read back from the server -- under the conversation's own key prefix, so the
 * inventory's invalidation re-reads it and `forgetInventory` drops it with the threads.
 *
 * `enabled: false` by default: the card is drawn from the answer or the thread that carried the
 * proposal, and reads it again only when a confirm said it is closed (`refetch`).
 */
export function useProposal(
  inv: string,
  id: string,
  enabled = false,
): UseQueryResult<ProposalView, ApiError> {
  return useQuery<ProposalView, ApiError>({
    queryKey: ['askThread', inv, 'proposal', id],
    queryFn: () =>
      unwrap(
        api.GET('/api/v1/inventories/{inv}/ai/proposals/{id}', { params: { path: { inv, id } } }),
      ),
    enabled,
  })
}

/** `POST …/ai/proposals/{id}/confirm`: Do it. Answers the proposal's new view. */
export function useConfirmProposal(
  inv: string,
): UseMutationResult<ProposalView, ApiError, { id: string; body: ConfirmRequest }> {
  const qc = useQueryClient()
  return useMutation<ProposalView, ApiError, { id: string; body: ConfirmRequest }>({
    retry: false,
    mutationFn: ({ id, body }) =>
      unwrap(
        api.POST('/api/v1/inventories/{inv}/ai/proposals/{id}/confirm', {
          params: { path: { inv, id } },
          body,
        }),
      ),
    // A write: every list, item and lookup here may be stale, and the conversation (inventory
    // content too) carries the proposal's new state.
    onSuccess: async () => invalidateInventory(qc, inv),
  })
}

/** `POST …/ai/proposals/{id}/cancel`: nothing is written; the thread records the cancel. */
export function useCancelProposal(inv: string): UseMutationResult<void, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, string>({
    retry: false,
    mutationFn: (id) =>
      unwrapVoid(
        api.POST('/api/v1/inventories/{inv}/ai/proposals/{id}/cancel', {
          params: { path: { inv, id } },
        }),
      ),
    onSuccess: async () => qc.invalidateQueries({ queryKey: ['askThread', inv] }),
  })
}

/** `POST …/ai/changes/{change}/undo`: puts back what is still as the confirm left it. */
export function useUndoChange(inv: string): UseMutationResult<UndoResult, ApiError, string> {
  const qc = useQueryClient()
  return useMutation<UndoResult, ApiError, string>({
    retry: false,
    mutationFn: (change) =>
      unwrap(
        api.POST('/api/v1/inventories/{inv}/ai/changes/{change}/undo', {
          params: { path: { inv, change } },
        }),
      ),
    // A write: every list, item and lookup here may be stale, and the conversation (inventory
    // content too) carries the proposal's new state.
    onSuccess: async () => invalidateInventory(qc, inv),
  })
}
