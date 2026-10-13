import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'

import { api, unwrap, unwrapVoid } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import { useDemo, useDemoPending } from '@/demo/useDemo'
import type {
  Pairing,
  Printer,
  PrinterPatch,
  PrintersView,
  PrintJob,
  PrintJobs,
  PrintQueued,
  PrintRequest,
} from '@/api/types'

/** `details.reason` of a refusal, or null. */
export function reasonOf(e: ApiError | null | undefined): string | null {
  const reason = e?.objectDetail()?.reason
  return typeof reason === 'string' ? reason : null
}

export function usePrinters(inv: string): UseQueryResult<PrintersView, ApiError> {
  // A demo has no printers and refuses the list (spec D7): never asked there, so the item
  // screens' send-to panel and the New item switch read "no printer" and draw nothing.
  const demo = useDemo() !== null
  const pending = useDemoPending()
  return useQuery<PrintersView, ApiError>({
    queryKey: qk.printers(inv),
    queryFn: () =>
      unwrap(api.GET('/api/v1/inventories/{inv}/printers', { params: { path: { inv } } })),
    staleTime: 30_000,
    enabled: !pending && !demo,
  })
}

/** The printer the New item switch prints on, or null when the inventory has none. */
export function useDefaultPrinter(inv: string): Printer | null {
  const { data } = usePrinters(inv)
  return data?.printers.find((p) => p.is_default) ?? null
}

function useInvalidatePrinters(inv: string): () => Promise<void> {
  const qc = useQueryClient()
  return async () => {
    await Promise.all([
      qc.invalidateQueries({ queryKey: qk.printers(inv) }),
      qc.invalidateQueries({ queryKey: ['printerJobs', inv] }),
    ])
  }
}

export function usePrintItem(
  inv: string,
): UseMutationResult<PrintQueued, ApiError, { id: string; body?: PrintRequest }> {
  const refresh = useInvalidatePrinters(inv)
  return useMutation<PrintQueued, ApiError, { id: string; body?: PrintRequest }>({
    mutationFn: ({ id, body }) =>
      unwrap(
        api.POST('/api/v1/inventories/{inv}/items/{id}/print', {
          params: { path: { inv, id } },
          body: body ?? {},
        }),
      ),
    onSuccess: refresh,
  })
}

/** Polled every 5 s while the job is waiting or being printed (decided question 24). */
export function usePrintJob(inv: string, job: string | null): UseQueryResult<PrintJob, ApiError> {
  return useQuery<PrintJob, ApiError>({
    queryKey: qk.printJob(inv, job ?? ''),
    queryFn: () =>
      unwrap(
        api.GET('/api/v1/inventories/{inv}/print-jobs/{job}', {
          params: { path: { inv, job: job ?? '' } },
        }),
      ),
    enabled: job !== null,
    refetchInterval: (q) =>
      q.state.data?.state === 'waiting' ||
      q.state.data?.state === 'sent' ||
      q.state.data === undefined
        ? 5_000
        : false,
  })
}

export function useCreatePairing(inv: string): UseMutationResult<Pairing, ApiError, void> {
  return useMutation<Pairing, ApiError, void>({
    mutationFn: () =>
      unwrap(
        api.POST('/api/v1/inventories/{inv}/printers/pairings', { params: { path: { inv } } }),
      ),
  })
}

export function useUsePrinter(
  inv: string,
): UseMutationResult<Printer, ApiError, { agent_id: string; queue: string }> {
  const refresh = useInvalidatePrinters(inv)
  return useMutation<Printer, ApiError, { agent_id: string; queue: string }>({
    mutationFn: (body) =>
      unwrap(api.POST('/api/v1/inventories/{inv}/printers', { params: { path: { inv } }, body })),
    onSuccess: refresh,
  })
}

export function useUpdatePrinter(
  inv: string,
): UseMutationResult<Printer, ApiError, { id: string; patch: PrinterPatch }> {
  const refresh = useInvalidatePrinters(inv)
  return useMutation<Printer, ApiError, { id: string; patch: PrinterPatch }>({
    mutationFn: ({ id, patch }) =>
      unwrap(
        api.PATCH('/api/v1/inventories/{inv}/printers/{id}', {
          params: { path: { inv, id } },
          body: patch,
        }),
      ),
    onSuccess: refresh,
  })
}

export function useDeletePrinter(inv: string): UseMutationResult<void, ApiError, string> {
  const refresh = useInvalidatePrinters(inv)
  return useMutation<void, ApiError, string>({
    mutationFn: async (id) => {
      await unwrapVoid(
        api.DELETE('/api/v1/inventories/{inv}/printers/{id}', { params: { path: { inv, id } } }),
      )
    },
    onSuccess: refresh,
  })
}

export function useDeleteAgent(inv: string): UseMutationResult<void, ApiError, string> {
  const refresh = useInvalidatePrinters(inv)
  return useMutation<void, ApiError, string>({
    mutationFn: async (id) => {
      await unwrapVoid(
        api.DELETE('/api/v1/inventories/{inv}/printer-agents/{id}', {
          params: { path: { inv, id } },
        }),
      )
    },
    onSuccess: refresh,
  })
}

export function useTestPrint(inv: string): UseMutationResult<PrintJob, ApiError, string> {
  const refresh = useInvalidatePrinters(inv)
  return useMutation<PrintJob, ApiError, string>({
    mutationFn: (id) =>
      unwrap(
        api.POST('/api/v1/inventories/{inv}/printers/{id}/test', { params: { path: { inv, id } } }),
      ),
    onSuccess: refresh,
  })
}

export function usePrinterJobs(inv: string, id: string): UseQueryResult<PrintJobs, ApiError> {
  return useQuery<PrintJobs, ApiError>({
    queryKey: qk.printerJobs(inv, id),
    queryFn: () =>
      unwrap(
        api.GET('/api/v1/inventories/{inv}/printers/{id}/jobs', { params: { path: { inv, id } } }),
      ),
    refetchInterval: 10_000,
  })
}

export function useCancelJob(inv: string): UseMutationResult<void, ApiError, string> {
  const refresh = useInvalidatePrinters(inv)
  return useMutation<void, ApiError, string>({
    mutationFn: async (job) => {
      await unwrapVoid(
        api.DELETE('/api/v1/inventories/{inv}/print-jobs/{job}', {
          params: { path: { inv, job } },
        }),
      )
    },
    onSuccess: refresh,
  })
}

export function useCancelAll(inv: string): UseMutationResult<void, ApiError, string> {
  const refresh = useInvalidatePrinters(inv)
  return useMutation<void, ApiError, string>({
    mutationFn: async (id) => {
      await unwrapVoid(
        api.DELETE('/api/v1/inventories/{inv}/printers/{id}/jobs', {
          params: { path: { inv, id } },
        }),
      )
    },
    onSuccess: refresh,
  })
}
