import { Alert, Code, Stack, Text } from '@mantine/core'
import type { ReactNode } from 'react'

import { AnchorLink } from '@/components/links'

import { PLAN_LINK } from './copy'

/**
 * A plan refusal, in `ErrorBanner`'s place: an explanation rather than a failure (spec,
 * *Clients*: "as an explanation and a link to Settings → Plan, not as an error toast").
 *
 * `role="alert"`, like every answer to something the reader just did, and the request id like
 * every banner -- but in the `pending` colour, because nothing broke: the plan said no, and the
 * sentence says why and what makes room. The link appears only where the reader's OWN plan is the
 * lever; a seat on somebody else's plan is not theirs to change.
 */
export function PlanNotice({
  line,
  link,
  requestId,
}: {
  line: string
  link: boolean
  requestId: string | null
}): ReactNode {
  return (
    <Alert role="alert" color="pending" variant="light" radius="md" my="sm">
      <Stack gap={6}>
        <Text fw={550}>{line}</Text>
        {link ? (
          <Text size="sm">
            <AnchorLink to="/account/plan" size="sm">
              {PLAN_LINK}
            </AnchorLink>
          </Text>
        ) : null}
        {requestId === null ? null : (
          <Code fz="xs" c="dimmed" bg="transparent" p={0}>
            {requestId}
          </Code>
        )}
      </Stack>
    </Alert>
  )
}
