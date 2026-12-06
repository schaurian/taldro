import { Alert, Box, Code, Stack, Text } from '@mantine/core'
import type { ReactNode } from 'react'

import { AnchorLink } from '@/components/links'

import { PLAN_LINK } from './copy'
import { TriangleAlert } from './icons'

/**
 * The spec's warning (`docs/design/monochrome.md` §5): a `TriangleAlert` in the foreground, on
 * `--muted` with a 1px `--foreground` edge. No amber -- there is one hue and it means an error.
 */
export function WarningAlert({
  role,
  children,
}: {
  role: 'alert' | 'presentation'
  children: ReactNode
}): ReactNode {
  return (
    <Alert
      role={role}
      variant="light"
      radius="md"
      icon={<TriangleAlert size={20} />}
      styles={{ root: { border: '1px solid var(--foreground)' } }}
      data-warning
    >
      {children}
    </Alert>
  )
}

/**
 * A plan refusal, in `ErrorBanner`'s place: an explanation rather than a failure (spec,
 * *Clients*: "as an explanation and a link to Settings → Plan, not as an error toast").
 *
 * `role="alert"`, like every answer to something the reader just did, and the request id like
 * every banner -- but as a WARNING rather than in the red, because nothing broke: the plan said no, and the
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
    <Box my="sm">
      <WarningAlert role="alert">
        <Stack gap={6}>
          <Text fw={600}>{line}</Text>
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
      </WarningAlert>
    </Box>
  )
}
