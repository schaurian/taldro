import { Anchor, Button, Text } from '@mantine/core'
import { useNavigate } from '@tanstack/react-router'

import { AuthPanel } from '@/components/AuthPanel'

import { ENDED_BODY, ENDED_TITLE, REQUEST_INVITE, REQUEST_INVITE_URL, RESTART } from './demoCopy'

/**
 * `/signin?ended=1` on a demo instance: where a demo lands when its 30 minutes are up, from the
 * banner's countdown or from any request that answered 401 (spec D13). The guest is already gone
 * by then; the only way on is a fresh demo, which is the landing.
 */
export function DemoEnded() {
  const navigate = useNavigate()
  return (
    <AuthPanel title={ENDED_TITLE}>
      <Text>{ENDED_BODY}</Text>
      <Button
        type="button"
        fullWidth
        onClick={() => void navigate({ to: '/signin', search: {}, replace: true })}
      >
        {RESTART}
      </Button>
      <Text size="sm" ta="center">
        <Anchor href={REQUEST_INVITE_URL} size="sm" c="dimmed">
          {REQUEST_INVITE}
        </Anchor>
      </Text>
    </AuthPanel>
  )
}
