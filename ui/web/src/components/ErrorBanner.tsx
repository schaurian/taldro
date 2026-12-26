import { Alert, Button, Code, Group, Stack, Text } from '@mantine/core'
import { useEffect, useRef } from 'react'

import { toApiError } from '@/api/errors'

import { StatusIcon } from './StatusIcon'

/**
 * The form-level and page-level error surface. `request_id` is shown for a server failure (5xx),
 * where it is the only string that ties what the reader sees to `x-request-id` in the pod log. A
 * 4xx is an answer about what was sent -- a wrong password, a taken name -- and a uuid under "That
 * email and password do not match" is noise the reader cannot act on (web audit 2026-12-25, #9).
 *
 * `role="alert"` is passed explicitly rather than left to Mantine. Mantine's `Alert` is a styled
 * box and nothing more -- it sets no role of its own -- and fifteen tests find this component by
 * `getByRole('alert')`, which is also how a screen reader finds it.
 */
export function ErrorBanner({
  error,
  onRetry,
  className,
  message,
  focusOnShow = false,
}: {
  error: unknown
  onRetry?: () => void
  className?: string
  /** The screen's own words for this failure, in place of the server's sentence. */
  message?: string
  /**
   * Move focus to the banner when it appears: for a form whose submit button kept focus through
   * the request, so the failure is where the keyboard and the screen reader now are.
   */
  focusOnShow?: boolean
}) {
  const box = useRef<HTMLDivElement>(null)
  useEffect(() => {
    if (focusOnShow && error !== null && error !== undefined) box.current?.focus()
  }, [focusOnShow, error])
  if (error === null || error === undefined) return null
  const e = toApiError(error)
  const retryable = onRetry !== undefined
  return (
    <Alert
      ref={box}
      {...(focusOnShow ? { tabIndex: -1 } : {})}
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
        <Text fw={550}>{message ?? e.message}</Text>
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
        {e.requestId !== null && e.status >= 500 ? (
          <Code fz="xs" c="dimmed" bg="transparent" p={0}>
            {e.requestId}
          </Code>
        ) : null}
      </Stack>
    </Alert>
  )
}
