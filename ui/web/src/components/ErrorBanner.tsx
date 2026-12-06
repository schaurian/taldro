import { Alert, Button, Code, Group, Stack, Text } from '@mantine/core'

import { toApiError } from '@/api/errors'
import { offersPlanLink, planRefusalLine } from '@/plan/copy'
import type { PlanContext } from '@/plan/copy'
import { PlanNotice } from '@/plan/PlanNotice'

import { StatusIcon } from './StatusIcon'

/**
 * The form-level and page-level error surface. `request_id` is always shown: it is the only
 * string that ties a visible failure to `x-request-id` in the pod log.
 *
 * `role="alert"` is passed explicitly rather than left to Mantine. Mantine's `Alert` is a styled
 * box and nothing more -- it sets no role of its own -- and fifteen tests find this component by
 * `getByRole('alert')`, which is also how a screen reader finds it.
 */
export function ErrorBanner({
  error,
  onRetry,
  className,
  planContext = null,
}: {
  error: unknown
  onRetry?: () => void
  className?: string
  /**
   * Which screen a `plan_seats_used` came from (#186): the body cannot say, and a joiner, a
   * registrant and an owner promoting somebody need different sentences.
   */
  planContext?: PlanContext
}) {
  if (error === null || error === undefined) return null
  const e = toApiError(error)
  // A plan refusal (#186) is the plan's sentence, where the action was, with the way to the plan
  // when the reader's own plan is the lever. One place, so every form that shows its failure
  // here -- and every one added later -- speaks the same words.
  const plan = planRefusalLine(e, planContext)
  if (plan !== null) {
    return <PlanNotice line={plan} link={offersPlanLink(e)} requestId={e.requestId} />
  }
  const retryable = onRetry !== undefined
  return (
    <Alert
      role="alert"
      color="danger"
      variant="light"
      radius="md"
      my="sm"
      // Every status carries a glyph as well as words and a colour (monochrome spec, section 5).
      icon={<StatusIcon name="circle-alert" size="1.25em" />}
      {...(className === undefined ? {} : { className })}
    >
      <Stack gap={6}>
        <Text fw={550}>{e.message}</Text>
        {e.code === 'unavailable' && e.retryAfter !== null ? (
          <Text size="sm">Try again in {e.retryAfter}s.</Text>
        ) : null}
        {retryable ? (
          <Group>
            <Button type="button" size="compact-md" variant="default" onClick={onRetry}>
              Retry
            </Button>
          </Group>
        ) : null}
        {e.requestId !== null ? (
          <Code fz="xs" c="dimmed" bg="transparent" p={0}>
            {e.requestId}
          </Code>
        ) : null}
      </Stack>
    </Alert>
  )
}
