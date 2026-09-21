import { Paper, Stack, Text, Title } from '@mantine/core'
import type { ReactNode } from 'react'

import { AnchorLink } from '@/components/links'

import { PLAN_CARD_LINK, PLAN_CARD_TITLE, planView } from './copy'
import { usePlan } from './usePlan'

/**
 * The account page's Plan card: the About line, its second line when there is one, and the way
 * to the plan page. The web has no About screen (parity row S12), so this is where it says who
 * the plan is licensed to.
 *
 * `null` until the plan has been read: the account page is about the account, and a card that
 * cannot say anything true says nothing. The plan page itself says why.
 */
export function PlanCard(): ReactNode {
  const plan = usePlan()
  if (plan.data === undefined) return null
  const view = planView(plan.data)
  return (
    <Paper withBorder radius="lg" p="md" bg="var(--taldro-surface)">
      <Stack gap="xs">
        <Title order={2} fz="lg">
          {PLAN_CARD_TITLE}
        </Title>
        <Text fw={600}>{view.about}</Text>
        {view.aboutNote === null ? null : <Text size="sm">{view.aboutNote}</Text>}
        <Text size="sm">
          <AnchorLink to="/account/plan" size="sm">
            {PLAN_CARD_LINK}
          </AnchorLink>
        </Text>
      </Stack>
    </Paper>
  )
}
