import { Paper, Stack, Title } from '@mantine/core'
import type { ReactNode } from 'react'

/**
 * The outlined panel every irreversible control sits in: delete an inventory, empty the trash,
 * leave, delete the account, trash an item.
 *
 * It is a component rather than the `.dangerZone` class it replaces because five screens wrote
 * that class and four stylesheets had a copy of the rule. The heading level is fixed at 2: every
 * caller puts it under the screen's `<h1>`, and the ones that did not were the reason the old
 * markup drifted.
 */
export function DangerZone({ title, children }: { title: string; children: ReactNode }) {
  return (
    <Paper
      component="section"
      withBorder
      radius="lg"
      p="md"
      mt="md"
      bg="transparent"
      style={{ borderColor: 'var(--mantine-color-danger-filled)' }}
    >
      <Stack gap="sm" align="flex-start">
        <Title order={2} fz="lg" c="danger">
          {title}
        </Title>
        {children}
      </Stack>
    </Paper>
  )
}
