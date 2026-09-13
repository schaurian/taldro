import { Paper, Stack, Text, Title } from '@mantine/core'
import type { ReactNode } from 'react'

/**
 * The "there is nothing here" panel. A dashed outline rather than a filled card: an empty state
 * is an absence, and a solid surface makes it read as a thing that is present.
 */
export function EmptyState({
  title,
  body,
  action,
}: {
  title: string
  body?: ReactNode
  action?: ReactNode
}) {
  return (
    <Paper
      withBorder
      radius="lg"
      p="xl"
      my="md"
      bg="transparent"
      style={{ borderStyle: 'dashed', borderColor: 'var(--taldro-outline)' }}
    >
      <Stack align="center" gap="xs" ta="center">
        <Title order={2} fz="lg">
          {title}
        </Title>
        {body === undefined ? null : (
          <Text c="dimmed" maw={460}>
            {body}
          </Text>
        )}
        {action}
      </Stack>
    </Paper>
  )
}
