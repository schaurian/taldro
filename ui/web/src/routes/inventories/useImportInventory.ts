import { useMutation, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult } from '@tanstack/react-query'

import { api, unwrap } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { components } from '@/api/schema'

export type ImportSummary = components['schemas']['ImportSummary']

/**
 * `POST /api/v1/inventories/import` with the chosen file AS the body.
 *
 * Two overrides, and both are load-bearing. `openapi-fetch` JSON-stringifies every body that is
 * not `FormData`, which turns a `File` into `{}` -- four bytes of nothing that the API answers
 * `415` to -- and it sets `Content-Type: application/json` on the same rule, which the API also
 * refuses with `415`. The document types the body as `string` because that is how
 * openapi-typescript renders `format: binary`, so the `File` goes through a cast; the cast is
 * the only lie here and the two tests on this hook are what keep it honest (the body's byte
 * length and the content type are both asserted on the request the server actually received).
 *
 * No `retry`, from `makeQueryClient`'s mutation defaults: an import is not idempotent and a
 * retried 100 MiB upload is a second cooldown refusal at best.
 */
export function useImportInventory(): UseMutationResult<ImportSummary, ApiError, File> {
  const qc = useQueryClient()
  return useMutation<ImportSummary, ApiError, File>({
    mutationFn: (file) =>
      unwrap(
        api.POST('/api/v1/inventories/import', {
          body: file as unknown as string,
          bodySerializer: (b: unknown) => b as BodyInit,
          headers: { 'Content-Type': 'application/zip' },
        }),
      ),
    onSuccess: async (made) => {
      // The new inventory is already in hand, so the screen it opens does not have to fetch it
      // back before it can paint a name.
      qc.setQueryData(qk.inventory(made.inventory.id), made.inventory)
      await qc.invalidateQueries({ queryKey: qk.inventories() })
    },
  })
}
