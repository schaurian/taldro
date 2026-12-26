import { useMutation, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult } from '@tanstack/react-query'

import { api, unwrap } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { components, operations } from '@/api/schema'

export type CsvImportReport = components['schemas']['CsvImportReport']
export type CsvTarget = components['schemas']['CsvTarget']
export type CsvQuery = NonNullable<operations['import_csv']['parameters']['query']>

export interface CsvRequest {
  text: string
  query: CsvQuery
}

/**
 * `POST /api/v1/inventories/import/csv`, the dry run and the import alike: the query says which.
 * The body is the file's text with `Content-Type: text/csv`; `openapi-fetch` would JSON-stringify
 * it and label it JSON otherwise, which the API answers with 415. No retry: an import is not
 * idempotent.
 */
export function useCsvImport(): UseMutationResult<CsvImportReport, ApiError, CsvRequest> {
  const qc = useQueryClient()
  return useMutation<CsvImportReport, ApiError, CsvRequest>({
    mutationFn: ({ text, query }) =>
      unwrap(
        api.POST('/api/v1/inventories/import/csv', {
          params: { query },
          body: text,
          bodySerializer: (b: unknown) => b as BodyInit,
          headers: { 'Content-Type': 'text/csv' },
        }),
      ),
    onSuccess: async (report) => {
      if (report.inventory == null) return
      qc.setQueryData(qk.inventory(report.inventory.id), report.inventory)
      await qc.invalidateQueries({ queryKey: qk.inventories() })
    },
  })
}
