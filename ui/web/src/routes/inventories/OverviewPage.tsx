import { Card, SimpleGrid, Stack, Text, Title } from '@mantine/core'
import type { ReactNode } from 'react'

import { useInventory } from '@/api/roles'
import { AnchorLink } from '@/components/links'
import { formatDateTime } from '@/lib/format'

export function OverviewPage() {
  const { inventory, caps } = useInventory()
  const inv = inventory.id
  return (
    <Stack gap="lg">
      <Stack gap={4}>
        <Title order={1} tabIndex={-1}>
          {inventory.name}
        </Title>
        <Text c="dimmed">
          You are {inventory.role} here · {inventory.item_count} items · last changed{' '}
          {formatDateTime(inventory.updated_at)}
        </Text>
      </Stack>

      {/* Exactly one `<ul>` on this screen, and every entry inside it, including Look up -- the
          shell's nav has it and this list is the OTHER way in, which is the whole argument this
          screen's own test makes: a screen reachable only from a header nobody reads has one way
          in, not two.
          Invites is the only admin-only entry here -- the same gate the shell's nav uses, and
          for the same reason on both sides of it: the invites screen refuses a non-owner, and
          Members does not, because every role may read it and it is where "Leave this
          inventory" lives. A viewer without that link is a viewer with no way out. */}
      <SimpleGrid
        component="ul"
        cols={{ base: 1, xs: 2, md: 3 }}
        spacing="sm"
        p={0}
        style={{ listStyle: 'none' }}
      >
        <OverviewTile>
          <AnchorLink to="/inv/$inv/items" params={{ inv }} search={{ parent: 'root' }} fw={600}>
            Items
          </AnchorLink>
          <Text size="sm" c="dimmed">
            Everything filed in this inventory, level by level.
          </Text>
        </OverviewTile>
        <OverviewTile>
          <AnchorLink to="/inv/$inv/lookup" params={{ inv }} search={{}} fw={600}>
            Look up
          </AnchorLink>
          <Text size="sm" c="dimmed">
            Find the item carrying a tag, by typing it or scanning it.
          </Text>
        </OverviewTile>
        <OverviewTile>
          <AnchorLink to="/inv/$inv/trash" params={{ inv }} fw={600}>
            Trash
          </AnchorLink>
          <Text size="sm" c="dimmed">
            What was removed, and what can still be restored.
          </Text>
        </OverviewTile>
        <OverviewTile>
          <AnchorLink to="/inv/$inv/settings" params={{ inv }} fw={600}>
            Settings
          </AnchorLink>
          <Text size="sm" c="dimmed">
            Rename it, or delete it for everybody.
          </Text>
        </OverviewTile>
        <OverviewTile>
          <AnchorLink to="/inv/$inv/members" params={{ inv }} fw={600}>
            Members
          </AnchorLink>
          <Text size="sm" c="dimmed">
            Who else is in here, and how to leave.
          </Text>
        </OverviewTile>
        {caps.admin ? (
          <OverviewTile>
            <AnchorLink to="/inv/$inv/invites" params={{ inv }} fw={600}>
              Invites
            </AnchorLink>
            <Text size="sm" c="dimmed">
              Links and QR codes that let somebody join.
            </Text>
          </OverviewTile>
        ) : null}
      </SimpleGrid>
    </Stack>
  )
}

function OverviewTile({ children }: { children: ReactNode }) {
  return (
    <Card component="li" withBorder radius="md" padding="md" bg="var(--taldro-surface)">
      <Stack gap={4}>{children}</Stack>
    </Card>
  )
}
