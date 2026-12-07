import { Card, SimpleGrid, Stack, Text, Title } from '@mantine/core'
import type { ReactNode } from 'react'

import { roleSentence, useInventory } from '@/api/roles'
import { AnchorLink } from '@/components/links'
import { formatRelative } from '@/lib/format'
import { PRINTERS_HUB_SENTENCE, PRINTERS_TITLE } from '@/routes/printers/printCopy'

export function OverviewPage() {
  const { inventory, caps } = useInventory()
  const inv = inventory.id
  return (
    <Stack gap="lg">
      <Stack gap={4}>
        <Title order={1} tabIndex={-1}>
          {inventory.name}
        </Title>
        {/* `HubScreen.kt::summaryOf` -- "You are the owner · 247 items · last changed 2 days
            ago". The role was the raw wire enum and the date was a full timestamp; neither is
            what somebody glancing at the top of a screen is reading for. */}
        <Text c="dimmed">
          {roleSentence(inventory.role)} · {inventory.item_count}{' '}
          {inventory.item_count === 1 ? 'item' : 'items'} · last changed{' '}
          {formatRelative(inventory.updated_at)}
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
            Everything in here
          </AnchorLink>
          <Text size="sm" c="dimmed">
            Every item, at every level, or one box at a time.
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
            Things you removed. Restore them or clear them out.
          </Text>
        </OverviewTile>
        <OverviewTile>
          <AnchorLink to="/inv/$inv/settings" params={{ inv }} fw={600}>
            Inventory settings
          </AnchorLink>
          <Text size="sm" c="dimmed">
            Rename it, leave it, delete it.
          </Text>
        </OverviewTile>
        {/* Every role, as on the apps' hub: reading printers is a Viewer operation (decided question
            26); the page hides the writes from anyone who is not an owner. */}
        <OverviewTile>
          <AnchorLink to="/inv/$inv/printers" params={{ inv }} fw={600}>
            {PRINTERS_TITLE}
          </AnchorLink>
          <Text size="sm" c="dimmed">
            {PRINTERS_HUB_SENTENCE}
          </Text>
        </OverviewTile>
        <OverviewTile>
          <AnchorLink to="/inv/$inv/members" params={{ inv }} fw={600}>
            People
          </AnchorLink>
          <Text size="sm" c="dimmed">
            Who can see and change this inventory.
          </Text>
        </OverviewTile>
        {caps.admin ? (
          <OverviewTile>
            <AnchorLink to="/inv/$inv/invites" params={{ inv }} fw={600}>
              Invite codes
            </AnchorLink>
            <Text size="sm" c="dimmed">
              Let someone else in.
            </Text>
          </OverviewTile>
        ) : null}
      </SimpleGrid>
    </Stack>
  )
}

function OverviewTile({ children }: { children: ReactNode }) {
  return (
    <Card component="li" withBorder radius="md" padding="md" bg="var(--card)">
      <Stack gap={4}>{children}</Stack>
    </Card>
  )
}
