import { useMutation, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult } from '@tanstack/react-query'

import { api, unwrap } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { components } from '@/api/schema'

export type ImportSummary = components['schemas']['ImportSummary']

/**
 * `POST /api/v1/inventories/import` with a one-entry archive -- `inventory.json` alone, from
 * `zipManifest` -- as the body. The photographs never travel here (issue #281).
 *
 * The body is bytes in hand, passed as a `Uint8Array`: a `BodyInit` in every browser and in the
 * Node `fetch` the tests run on, where a jsdom `Blob` would arrive as the text `[object Blob]`.
 * Two overrides, and both are load-bearing. `openapi-fetch` JSON-stringifies every body that is
 * not `FormData`, and it sets `Content-Type: application/json` on the same rule; the API answers
 * `415` to either. The document types the body as `string` because that is how
 * openapi-typescript renders `format: binary`, so the bytes go through a cast; the panel's tests
 * read the body the server actually received back as a zip, which is what keeps the cast honest.
 *
 * No `retry`, from `makeQueryClient`'s mutation defaults: an import is not idempotent, and a
 * retried one is a second cooldown refusal at best.
 */
export function useImportInventory(): UseMutationResult<
  ImportSummary,
  ApiError,
  Uint8Array<ArrayBuffer>
> {
  const qc = useQueryClient()
  return useMutation<ImportSummary, ApiError, Uint8Array<ArrayBuffer>>({
    mutationFn: (zip) =>
      unwrap(
        api.POST('/api/v1/inventories/import', {
          body: zip as unknown as string,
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
