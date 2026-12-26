import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult, UseQueryResult } from '@tanstack/react-query'

import { api, unwrap, unwrapVoid } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type {
  MaintenanceTask,
  MaintenanceUnit,
  ReminderSettings,
  ReminderSettingsWrite,
  ReminderTestResult,
} from '@/api/types'

export function useReminderSettings(): UseQueryResult<ReminderSettings, ApiError> {
  return useQuery<ReminderSettings, ApiError>({
    queryKey: qk.reminders(),
    queryFn: () => unwrap(api.GET('/api/v1/me/reminders')),
  })
}

export function useSaveReminderSettings(): UseMutationResult<
  ReminderSettings,
  ApiError,
  ReminderSettingsWrite
> {
  const qc = useQueryClient()
  return useMutation<ReminderSettings, ApiError, ReminderSettingsWrite>({
    mutationFn: (body) => unwrap(api.PUT('/api/v1/me/reminders', { body })),
    onSuccess: (saved) => qc.setQueryData(qk.reminders(), saved),
  })
}

export function useTestReminders(): UseMutationResult<ReminderTestResult, ApiError, void> {
  return useMutation<ReminderTestResult, ApiError, void>({
    mutationFn: () => unwrap(api.POST('/api/v1/me/reminders/test')),
  })
}

export function useMaintenance(
  inv: string,
  id: string,
): UseQueryResult<MaintenanceTask[], ApiError> {
  return useQuery<MaintenanceTask[], ApiError>({
    queryKey: qk.maintenance(inv, id),
    queryFn: async () =>
      (
        await unwrap(
          api.GET('/api/v1/inventories/{inv}/items/{id}/maintenance', {
            params: { path: { inv, id } },
          }),
        )
      ).tasks,
  })
}

export interface TaskInput {
  title: string
  every: number
  unit: MaintenanceUnit
  next_due: string
}

/** Create, edit, delete and **Done**, each refreshing the item's list. */
export function useMaintenanceWrites(inv: string, id: string) {
  const qc = useQueryClient()
  const refresh = () => qc.invalidateQueries({ queryKey: qk.maintenance(inv, id) })
  const path = { inv, id }
  const create = useMutation<MaintenanceTask, ApiError, TaskInput>({
    mutationFn: (body) =>
      unwrap(
        api.POST('/api/v1/inventories/{inv}/items/{id}/maintenance', {
          params: { path },
          body,
        }),
      ),
    onSuccess: refresh,
  })
  const update = useMutation<MaintenanceTask, ApiError, { task: string; body: TaskInput }>({
    mutationFn: ({ task, body }) =>
      unwrap(
        api.PATCH('/api/v1/inventories/{inv}/items/{id}/maintenance/{task}', {
          params: { path: { ...path, task } },
          body,
        }),
      ),
    onSuccess: refresh,
  })
  const remove = useMutation<void, ApiError, string>({
    mutationFn: (task) =>
      unwrapVoid(
        api.DELETE('/api/v1/inventories/{inv}/items/{id}/maintenance/{task}', {
          params: { path: { ...path, task } },
        }),
      ),
    onSuccess: refresh,
  })
  const done = useMutation<MaintenanceTask, ApiError, string>({
    mutationFn: (task) =>
      unwrap(
        api.POST('/api/v1/inventories/{inv}/items/{id}/maintenance/{task}/done', {
          params: { path: { ...path, task } },
        }),
      ),
    onSuccess: refresh,
  })
  return { create, update, remove, done }
}
