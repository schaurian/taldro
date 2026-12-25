import {
  Button,
  Checkbox,
  Group,
  NumberInput,
  Paper,
  Stack,
  Switch,
  Text,
  TextInput,
  Title,
} from '@mantine/core'
import type { ReactNode } from 'react'
import { useState } from 'react'

import type { ReminderSettings, ReminderSettingsWrite, ReminderTestResult } from '@/api/types'
import { ErrorBanner } from '@/components/ErrorBanner'
import { fieldError, useFieldErrors } from '@/components/FieldErrors'
import { useToast } from '@/components/Toasts'
import { DemoLock } from '@/demo/DemoLock'

import { useReminderSettings, useSaveReminderSettings, useTestReminders } from './useReminders'

export const REMINDERS_TITLE = 'Reminders'

interface Form {
  warranty: boolean
  warrantyDays: number | string
  maintenance: boolean
  email: boolean
  ntfyServer: string
  ntfyTopic: string
  webhookUrl: string
}

function formOf(s: ReminderSettings): Form {
  return {
    warranty: s.warranty,
    warrantyDays: s.warranty_days,
    maintenance: s.maintenance,
    email: s.email,
    ntfyServer: s.ntfy_server ?? '',
    ntfyTopic: s.ntfy_topic ?? '',
    webhookUrl: s.webhook_url ?? '',
  }
}

/** Blank is "not set up"; the API also reads blank as null, so the two never disagree. */
function orNull(v: string): string | null {
  return v.trim() === '' ? null : v.trim()
}

export function writeOf(f: Form): ReminderSettingsWrite {
  return {
    warranty: f.warranty,
    warranty_days: typeof f.warrantyDays === 'number' ? f.warrantyDays : Number(f.warrantyDays),
    maintenance: f.maintenance,
    email: f.email,
    ntfy_server: orNull(f.ntfyServer),
    ntfy_topic: orNull(f.ntfyTopic),
    webhook_url: orNull(f.webhookUrl),
  }
}

/** `Email: delivered · ntfy: failed`, in the order the card lists the channels. */
export function testSummary(r: ReminderTestResult): string {
  const parts: string[] = []
  const say = (name: string, d: { delivered: boolean } | null | undefined) => {
    if (d != null) parts.push(`${name}: ${d.delivered ? 'delivered' : 'failed'}`)
  }
  say('Email', r.email)
  say('ntfy', r.ntfy)
  say('Webhook', r.webhook)
  return parts.length === 0 ? 'No channel is set up yet.' : parts.join(' · ')
}

/**
 * The account's reminders: warranty endings and maintenance, and where the daily digest goes.
 * On a server whose operator switched reminders off the card is not drawn at all.
 */
export function RemindersCard(): ReactNode {
  const settings = useReminderSettings()
  const save = useSaveReminderSettings()
  const test = useTestReminders()
  const toast = useToast()
  const [form, setForm] = useState<Form | null>(null)
  const [seeded, setSeeded] = useState<ReminderSettings | undefined>(undefined)
  const errors = useFieldErrors(save.error)

  // Seeded during render from the server's answer, and again whenever a save returns a new one.
  if (settings.data !== undefined && settings.data !== seeded) {
    setSeeded(settings.data)
    setForm(formOf(settings.data))
  }
  const s = settings.data
  if (s === undefined || form === null) {
    return settings.error ? <ErrorBanner error={settings.error} /> : null
  }
  if (s.available_channels.length === 0) return null
  const offered = new Set(s.available_channels)
  const set = (patch: Partial<Form>) => setForm({ ...form, ...patch })

  return (
    <Paper component="section" withBorder radius="lg" p="md" bg="var(--card)">
      <form
        onSubmit={(e) => {
          e.preventDefault()
          save.mutate(writeOf(form), { onSuccess: () => toast('Reminders saved') })
        }}
      >
        <Stack gap="sm">
          <Title order={2} fz="lg">
            {REMINDERS_TITLE}
          </Title>
          <Text size="sm" c="dimmed">
            At most one message a day, from {s.send_hour_utc}:00 UTC, listing everything due in the
            inventories you belong to.
          </Text>
          <Switch
            checked={form.warranty}
            onChange={(e) => set({ warranty: e.currentTarget.checked })}
            label="Before a warranty ends"
          />
          {form.warranty ? (
            <NumberInput
              label="Days before"
              min={1}
              max={365}
              w={160}
              value={form.warrantyDays}
              onChange={(v) => set({ warrantyDays: v })}
              {...fieldError(errors, 'warranty_days')}
            />
          ) : null}
          <Switch
            checked={form.maintenance}
            onChange={(e) => set({ maintenance: e.currentTarget.checked })}
            label="When maintenance is due"
          />

          <Title order={3} fz="md" mt="xs">
            Where they go
          </Title>
          {offered.has('email') ? (
            <Checkbox
              checked={form.email}
              onChange={(e) => set({ email: e.currentTarget.checked })}
              label="Email, to your confirmed address"
              {...fieldError(errors, 'email')}
            />
          ) : null}
          {offered.has('ntfy') ? (
            <Group gap="sm" align="flex-start" wrap="wrap">
              <TextInput
                label="ntfy server"
                placeholder="https://ntfy.sh"
                value={form.ntfyServer}
                onChange={(e) => set({ ntfyServer: e.currentTarget.value })}
                style={{ flex: '1 1 14rem' }}
                {...fieldError(errors, 'ntfy_server')}
              />
              <TextInput
                label="ntfy topic"
                placeholder="taldro-home"
                value={form.ntfyTopic}
                onChange={(e) => set({ ntfyTopic: e.currentTarget.value })}
                style={{ flex: '1 1 10rem' }}
                {...fieldError(errors, 'ntfy_topic')}
              />
            </Group>
          ) : null}
          {offered.has('webhook') ? (
            <TextInput
              label="Webhook URL"
              description="Receives a JSON POST with the day's reminders."
              placeholder="https://example.com/hook"
              value={form.webhookUrl}
              onChange={(e) => set({ webhookUrl: e.currentTarget.value })}
              {...fieldError(errors, 'webhook_url')}
            />
          ) : null}

          {errors.size === 0 ? <ErrorBanner error={save.error} /> : null}
          <ErrorBanner error={test.error} />
          <Group gap="sm">
            <DemoLock>
              <Button type="submit" loading={save.isPending}>
                Save reminders
              </Button>
            </DemoLock>
            <DemoLock>
              <Button
                variant="default"
                loading={test.isPending}
                onClick={() => test.mutate()}
                disabled={save.isPending}
              >
                Send a test
              </Button>
            </DemoLock>
          </Group>
          {test.data === undefined ? null : (
            <Text size="sm" role="status">
              {testSummary(test.data)}
            </Text>
          )}
        </Stack>
      </form>
    </Paper>
  )
}
