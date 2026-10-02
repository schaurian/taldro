import { useQuery } from '@tanstack/react-query'

import { api, unwrap } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { DuplicateAnswer, DuplicateProbe } from '@/api/types'
import { useDebounced } from '@/lib/useDebounced'

import { DUPLICATE_DEBOUNCE_MS, probeKey } from './duplicateState'
import type { DuplicateHint } from './duplicateState'

const NOTHING: DuplicateProbe = { name: '' }

/**
 * `POST /inventories/{inv}/duplicates` (#378) with one probe.
 *
 * The words (name, description, properties) are debounced, the tags are not: a scanned or typed
 * tag is a whole thing at once, and the strongest signal there is. The body is the settled words
 * plus the live tags, and the answer comes back tagged with `probeKey` of exactly that body, so
 * the page can refuse one that answers words it no longer holds.
 *
 * No `placeholderData` (Decided question 10), no retry, no error surface: a failure -- an older
 * server's 404, the contract's 501 -- is simply no hint. Not an AI call: nothing here spends.
 */
export function useDuplicates(
  inv: string,
  probe: DuplicateProbe | null,
  enabled: boolean,
): DuplicateHint | undefined {
  const words =
    probe === null
      ? null
      : JSON.stringify([probe.name, probe.description ?? '', probe.properties ?? {}])
  const settled = useDebounced(words, DUPLICATE_DEBOUNCE_MS)
  let body: DuplicateProbe | null = null
  if (probe !== null && settled !== null) {
    const [name, description, properties] = JSON.parse(settled) as [
      string,
      string,
      Record<string, string>,
    ]
    body = { name, description, properties, tags: probe.tags ?? [] }
  }
  const asked = body ?? NOTHING
  const query = useQuery<DuplicateAnswer, ApiError>({
    queryKey: qk.duplicates(inv, asked),
    queryFn: () =>
      unwrap(
        api.POST('/api/v1/inventories/{inv}/duplicates', {
          params: { path: { inv } },
          body: { probes: [asked] },
        }),
      ),
    enabled: enabled && body !== null,
    retry: false,
    staleTime: 60_000,
  })
  if (!enabled || body === null || query.isError || query.data === undefined) return undefined
  return { for: probeKey(body), matches: query.data.results[0]?.matches ?? [] }
}
