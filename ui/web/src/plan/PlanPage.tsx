import { Paper, Stack, Text, Title } from '@mantine/core'
import type { ReactNode } from 'react'

import { ErrorBanner } from '@/components/ErrorBanner'

import { PLAN_TITLE, PLAN_UNAVAILABLE, planView } from './copy'
import { usePlan } from './usePlan'

/**
 * Settings → Plan: the plan this account is under, what it allows, and its keys.
 *
 * Every line comes from `planView`, which is tested without a DOM; this component decides only
 * where each one goes. A 501 is a server that does not do plans yet, said in words rather than
 * as a failure with a Retry that cannot help.
 */
export function PlanPage(): ReactNode {
  const plan = usePlan()
  const unavailable = plan.error?.code === 'not_implemented'
  const view = plan.data === undefined ? null : planView(plan.data)

  return (
    <Stack gap="lg" maw={640} mx="auto" w="100%">
      <Title order={1} tabIndex={-1}>
        {PLAN_TITLE}
      </Title>
      {unavailable ? (
        <Text c="dimmed">{PLAN_UNAVAILABLE}</Text>
      ) : (
        <ErrorBanner error={plan.error} onRetry={() => void plan.refetch()} />
      )}

      {view === null ? null : (
        <Paper withBorder radius="lg" p="md" bg="var(--taldro-surface)">
          <Stack gap={4}>
            <Text fw={600} fz="lg">
              {view.about}
            </Text>
            {view.aboutNote === null ? null : <Text>{view.aboutNote}</Text>}
            {view.status === null ? null : (
              <Text size="sm" c="dimmed">
                {view.status}
              </Text>
            )}
          </Stack>
        </Paper>
      )}
    </Stack>
  )
}
