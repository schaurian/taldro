import {
  Button,
  Group,
  NativeSelect,
  NumberInput,
  Paper,
  Stack,
  Text,
  TextInput,
  Title,
} from '@mantine/core'
import type { ReactNode } from 'react'
import { useState } from 'react'

import type { MaintenanceTask, MaintenanceUnit } from '@/api/types'
import { ErrorBanner } from '@/components/ErrorBanner'
import { fieldError, useFieldErrors } from '@/components/FieldErrors'
import { DemoLock } from '@/demo/DemoLock'

import { addDays, dayLabel, dueLabel, intervalLabel, todayIso, warrantyLine } from './copy'
import { useMaintenance, useMaintenanceWrites, useReminderSettings } from './useReminders'
import type { TaskInput } from './useReminders'

const UNITS: { value: MaintenanceUnit; label: string }[] = [
  { value: 'day', label: 'days' },
  { value: 'week', label: 'weeks' },
  { value: 'month', label: 'months' },
  { value: 'year', label: 'years' },
]

/** The first due date a new task suggests: one interval from today, months by the calendar. */
export function suggestedDue(today: string, every: number, unit: MaintenanceUnit): string {
  if (unit === 'day') return addDays(today, every)
  if (unit === 'week') return addDays(today, every * 7)
  const d = new Date(`${today}T00:00:00Z`)
  const months = unit === 'year' ? every * 12 : every
  const day = d.getUTCDate()
  d.setUTCDate(1)
  d.setUTCMonth(d.getUTCMonth() + months)
  const last = new Date(Date.UTC(d.getUTCFullYear(), d.getUTCMonth() + 1, 0)).getUTCDate()
  d.setUTCDate(Math.min(day, last))
  return d.toISOString().slice(0, 10)
}

interface Draft {
  title: string
  every: number | string
  unit: MaintenanceUnit
  nextDue: string
}

function TaskForm({
  initial,
  followFrom,
  pending,
  error,
  submit,
  cancel,
  label,
}: {
  initial: Draft
  /**
   * For a new task, today: "Next due" follows the interval (today + interval) until the user
   * sets the date themselves. Absent when editing, where the stored date is the task's schedule.
   */
  followFrom?: string
  pending: boolean
  error: unknown
  submit: (t: TaskInput) => void
  cancel: () => void
  label: string
}) {
  const [d, setD] = useState<Draft>(initial)
  const [dueSetByHand, setDueSetByHand] = useState(followFrom === undefined)
  const changeInterval = (every: number | string, unit: MaintenanceUnit) => {
    const n = typeof every === 'number' ? every : Number(every)
    const follow = !dueSetByHand && followFrom !== undefined && Number.isInteger(n) && n >= 1
    setD({ ...d, every, unit, nextDue: follow ? suggestedDue(followFrom, n, unit) : d.nextDue })
  }
  const errors = useFieldErrors(error)
  return (
    <form
      aria-label={label}
      onSubmit={(e) => {
        e.preventDefault()
        submit({
          title: d.title,
          every: typeof d.every === 'number' ? d.every : Number(d.every),
          unit: d.unit,
          next_due: d.nextDue,
        })
      }}
    >
      <Stack gap="xs">
        <TextInput
          label="Task"
          placeholder="Replace filter"
          value={d.title}
          onChange={(e) => setD({ ...d, title: e.currentTarget.value })}
          {...fieldError(errors, 'title')}
        />
        <Group gap="sm" align="flex-start" wrap="wrap">
          <NumberInput
            label="Every"
            min={1}
            max={1000}
            w={110}
            value={d.every}
            onChange={(v) => changeInterval(v, d.unit)}
            {...fieldError(errors, 'every')}
          />
          <NativeSelect
            label="Unit"
            data={UNITS}
            value={d.unit}
            onChange={(e) => changeInterval(d.every, e.currentTarget.value as MaintenanceUnit)}
          />
          <TextInput
            type="date"
            label="Next due"
            value={d.nextDue}
            onChange={(e) => {
              setDueSetByHand(true)
              setD({ ...d, nextDue: e.currentTarget.value })
            }}
            {...fieldError(errors, 'next_due')}
          />
        </Group>
        {errors.size === 0 ? <ErrorBanner error={error} /> : null}
        <Group gap="sm">
          <Button type="submit" loading={pending}>
            Save task
          </Button>
          <Button variant="default" onClick={cancel}>
            Cancel
          </Button>
        </Group>
      </Stack>
    </form>
  )
}

function TaskRow({
  task,
  today,
  canWrite,
  onDone,
  onEdit,
  onDelete,
  busy,
}: {
  task: MaintenanceTask
  today: string
  canWrite: boolean
  onDone: () => void
  onEdit: () => void
  onDelete: () => void
  busy: boolean
}) {
  const overdue = task.next_due <= today
  return (
    <Group justify="space-between" align="center" wrap="wrap" gap="xs">
      <Stack gap={0}>
        <Text fw={550}>{task.title}</Text>
        <Text size="sm" c={overdue ? 'danger' : 'dimmed'}>
          {intervalLabel(task.every, task.unit)} · {dueLabel(task.next_due, today)}
          {task.last_done == null ? '' : ` · last done ${dayLabel(task.last_done)}`}
        </Text>
      </Stack>
      {canWrite ? (
        <Group gap="xs">
          <DemoLock>
            <Button size="xs" onClick={onDone} loading={busy} aria-label={`Done: ${task.title}`}>
              Done
            </Button>
          </DemoLock>
          <Button size="xs" variant="default" onClick={onEdit} aria-label={`Edit ${task.title}`}>
            Edit
          </Button>
          <DemoLock>
            <Button
              size="xs"
              variant="subtle"
              color="danger"
              onClick={onDelete}
              aria-label={`Delete ${task.title}`}
            >
              Delete
            </Button>
          </DemoLock>
        </Group>
      ) : null}
    </Group>
  )
}

/**
 * The item's Reminders card: when its warranty reminder goes (or why it will not), and its
 * maintenance tasks with **Done**, which moves the next due date on by the interval.
 */
export function RemindersSection({
  inv,
  id,
  warrantyUntil,
  canWrite,
  today = todayIso(),
}: {
  inv: string
  id: string
  warrantyUntil: string | null | undefined
  canWrite: boolean
  today?: string
}): ReactNode {
  const settings = useReminderSettings()
  const tasks = useMaintenance(inv, id)
  const writes = useMaintenanceWrites(inv, id)
  const [editing, setEditing] = useState<string | null>(null)
  const warranty = warrantyLine(warrantyUntil, settings.data, today)
  const list = tasks.data ?? []
  // A reader with nothing to see and nothing to add is shown no empty card.
  if (!canWrite && warranty === null && list.length === 0) return null

  const blank: Draft = {
    title: '',
    every: 6,
    unit: 'month',
    nextDue: suggestedDue(today, 6, 'month'),
  }
  return (
    <Paper component="section" withBorder radius="lg" p="md" bg="var(--card)">
      <Stack gap="sm">
        <Title order={2} fz="lg">
          Reminders
        </Title>
        {warranty === null ? null : (
          <Text size="sm" data-testid="warranty-reminder">
            {warranty}
          </Text>
        )}
        <ErrorBanner error={tasks.error} />
        <ErrorBanner error={writes.done.error ?? writes.remove.error} />
        {list.map((t) =>
          editing === t.id ? (
            <TaskForm
              key={t.id}
              label={`Edit ${t.title}`}
              initial={{ title: t.title, every: t.every, unit: t.unit, nextDue: t.next_due }}
              pending={writes.update.isPending}
              error={writes.update.error}
              submit={(body) =>
                writes.update.mutate({ task: t.id, body }, { onSuccess: () => setEditing(null) })
              }
              cancel={() => setEditing(null)}
            />
          ) : (
            <TaskRow
              key={t.id}
              task={t}
              today={today}
              canWrite={canWrite}
              busy={writes.done.isPending && writes.done.variables === t.id}
              onDone={() => writes.done.mutate(t.id)}
              onEdit={() => setEditing(t.id)}
              onDelete={() => writes.remove.mutate(t.id)}
            />
          ),
        )}
        {list.length === 0 && tasks.isSuccess ? (
          <Text size="sm" c="dimmed">
            No maintenance tasks.
          </Text>
        ) : null}
        {canWrite && editing === 'new' ? (
          <TaskForm
            label="New maintenance task"
            initial={blank}
            followFrom={today}
            pending={writes.create.isPending}
            error={writes.create.error}
            submit={(body) => writes.create.mutate(body, { onSuccess: () => setEditing(null) })}
            cancel={() => setEditing(null)}
          />
        ) : null}
        {canWrite && editing === null ? (
          <Group>
            <DemoLock>
              <Button variant="default" size="sm" onClick={() => setEditing('new')}>
                Add maintenance
              </Button>
            </DemoLock>
          </Group>
        ) : null}
      </Stack>
    </Paper>
  )
}
