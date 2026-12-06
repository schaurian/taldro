import { Button, Card, Group, Stack, Text, Title } from '@mantine/core'
import { useState } from 'react'
import type { ReactNode } from 'react'

import type { HeldPlanDto } from '@/api/types'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { useToast } from '@/components/Toasts'
import { CircleAlert, inline } from './icons'

import {
  HELD_HEADING,
  KEY_ALREADY_REMOVED,
  KEY_REMOVED,
  REMOVE_ACTION,
  REMOVE_CONFIRM,
  REMOVE_TITLE,
  heldLine,
  releaseFailureLine,
  removeActionLabel,
  removeBody,
} from './copy'
import { useReleasePlan } from './usePlan'

/**
 * Every key this account holds on this server -- one person may hold several (owner, 2026-09-19)
 * -- each with its own **Remove key…**. The removal is confirmed first, the confirmation says the
 * plan can be pasted back, and the request names the key the reader chose, never "the one
 * shown": that would be the STRONGEST, not necessarily this one.
 */
export function HeldKeys({ held }: { held: HeldPlanDto[] }): ReactNode {
  const release = useReleasePlan()
  const toast = useToast()
  const [target, setTarget] = useState<HeldPlanDto | null>(null)

  const close = () => {
    setTarget(null)
    // A failure outlives the dialog that produced it; without this the next dialog opens already
    // showing the previous attempt's sentence.
    release.reset()
  }

  return (
    <Stack gap="sm">
      <Title order={2} fz="lg">
        {HELD_HEADING}
      </Title>
      <Stack component="ul" gap="sm" p={0} style={{ listStyle: 'none' }} aria-label={HELD_HEADING}>
        {held.map((h) => (
          <Card
            component="li"
            key={h.key_id}
            withBorder
            radius="lg"
            padding="sm"
            bg="var(--card)"
          >
            <Group gap="md" wrap="wrap" justify="space-between" align="center">
              <Text style={{ flex: '1 1 14rem', minWidth: 0 }}>{heldLine(h)}</Text>
              <Button
                type="button"
                variant="default"
                size="compact-md"
                aria-label={removeActionLabel(h)}
                onClick={() => setTarget(h)}
              >
                {REMOVE_ACTION}
              </Button>
            </Group>
          </Card>
        ))}
      </Stack>

      <ConfirmDialog
        open={target !== null}
        title={REMOVE_TITLE}
        body={
          target === null ? null : (
            <Stack gap="sm">
              <Text>{removeBody(target)}</Text>
              {release.isError && release.error.code !== 'not_found' ? (
                <Text size="sm" c="danger" role="alert">
                  <CircleAlert style={inline} />
                  {releaseFailureLine(release.error)}
                </Text>
              ) : null}
            </Stack>
          )
        }
        confirmLabel={REMOVE_CONFIRM}
        destructive
        busy={release.isPending}
        onCancel={close}
        onConfirm={() => {
          if (target === null) return
          release.mutate(target.key_id, {
            onSuccess: () => {
              toast(KEY_REMOVED)
              close()
            },
            onError: (e) => {
              // Released from another device: what the reader wanted is already true.
              if (e.code === 'not_found') {
                toast(KEY_ALREADY_REMOVED)
                close()
              }
            },
          })
        }}
      />
    </Stack>
  )
}
