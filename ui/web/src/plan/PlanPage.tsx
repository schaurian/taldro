import { Paper, Progress, Stack, Text, Title } from '@mantine/core'
import type { ReactNode } from 'react'

import { ErrorBanner } from '@/components/ErrorBanner'

import {
  AI_HEADING,
  INSTANCE_NOTE,
  ITEMS_BAR_LABEL,
  ITEMS_HEADING,
  KEY_HINT_FREE,
  KEY_HINT_RENEWAL,
  PLAN_TITLE,
  PLAN_UNAVAILABLE,
  SEATS_HEADING,
  planView,
} from './copy'
import { HeldKeys } from './HeldKeys'
import { KeyForm } from './KeyForm'
import { WarningAlert } from './PlanNotice'
import { usePlan } from './usePlan'

/**
 * One section of the plan page: a region named by its heading, its line, and the dimmed
 * sentence under it. A `<section>` with an accessible name is a landmark a screen reader can
 * jump to, which is how a page of four short blocks stays navigable.
 */
function Section({
  title,
  line,
  note,
  children,
}: {
  title: string
  line: string
  note: string | null
  children?: ReactNode
}) {
  return (
    <Paper
      component="section"
      aria-label={title}
      withBorder
      radius="lg"
      p="md"
      bg="var(--card)"
    >
      <Stack gap={6}>
        <Title order={2} fz="lg">
          {title}
        </Title>
        <Text>{line}</Text>
        {children}
        {note === null ? null : (
          <Text size="sm" c="dimmed">
            {note}
          </Text>
        )}
      </Stack>
    </Paper>
  )
}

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
        <>
          <Paper withBorder radius="lg" p="md" bg="var(--card)">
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

          {view.seats === null ? null : (
            <Section title={SEATS_HEADING} line={view.seats} note={view.seatsNote} />
          )}

          <Section title={ITEMS_HEADING} line={view.items} note={null}>
            {view.itemsPercent === null ? null : (
              // The spec's progress bar (§6): 6px, radius 3, a foreground fill on the chart track.
              // One ink whether or not the plan is nearly full -- the warning below says so in words.
              <Progress.Root size={6} radius={3} bg="var(--divider)">
                <Progress.Section value={view.itemsPercent} aria-label={ITEMS_BAR_LABEL} />
              </Progress.Root>
            )}
            {/* A standing statement about the plan, present from the first paint: not a live
                error, so not `role="alert"`. The words and the warning triangle carry it. */}
            {view.itemsWarning === null ? null : (
              <WarningAlert role="presentation">
                <Text fw={600}>{view.itemsWarning}</Text>
              </WarningAlert>
            )}
          </Section>

          {view.ai === null ? null : (
            <Section title={AI_HEADING} line={view.ai} note={view.aiNote} />
          )}

          {plan.data === undefined || plan.data.held.length === 0 ? null : (
            <Paper withBorder radius="lg" p="md" bg="var(--card)">
              <HeldKeys held={plan.data.held} />
            </Paper>
          )}

          {plan.data?.redeemable === true ? (
            <Paper withBorder radius="lg" p="md" bg="var(--card)">
              <KeyForm hint={plan.data.held.length === 0 ? KEY_HINT_FREE : KEY_HINT_RENEWAL} />
            </Paper>
          ) : (
            <Text c="dimmed">{INSTANCE_NOTE}</Text>
          )}
        </>
      )}
    </Stack>
  )
}
