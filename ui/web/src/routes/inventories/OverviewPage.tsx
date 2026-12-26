import { Card, Group, SimpleGrid, Stack, Text, Title } from '@mantine/core'
import type { ReactNode } from 'react'

import { roleSentence, useInventory } from '@/api/roles'
import { AnchorLink } from '@/components/links'
import { NavIcon, counted } from '@/components/navIcons'
import type { NavIconName } from '@/components/navIcons'
import { formatRelative } from '@/lib/format'
import { useInvites } from '@/routes/invites/useInvites'
import { useMembers } from '@/routes/members/useMembers'
import { PRINTERS_HUB_SENTENCE, PRINTERS_TITLE } from '@/routes/printers/printCopy'
import { useTrash } from '@/routes/trash/useTrash'

import { InsuranceReportPanel } from './InsuranceReport'

export function OverviewPage() {
  const { inventory, caps } = useInventory()
  const inv = inventory.id
  /**
   * The tiles, in the one order every platform uses (review r1, #18): the things, finding one,
   * the trash, the people and their codes, the printers, the settings. Two columns; an odd count
   * lets the last tile take the whole row instead of leaving it half empty.
   */
  const tiles = caps.admin ? 7 : 6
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
        cols={{ base: 1, xs: 2 }}
        spacing="sm"
        p={0}
        style={{ listStyle: 'none' }}
      >
        <OverviewTile icon="items">
          <TileLink to="/inv/$inv/items" inv={inv} search={{}}>
            Everything in here
          </TileLink>
          <TileSentence>Every item, at every level, or one box at a time.</TileSentence>
        </OverviewTile>
        <OverviewTile icon="lookup">
          <TileLink to="/inv/$inv/lookup" inv={inv} search={{}}>
            Look up
          </TileLink>
          <TileSentence>Find the item carrying a tag, by typing it or scanning it.</TileSentence>
        </OverviewTile>
        <OverviewTile icon="trash">
          <TileLink to="/inv/$inv/trash" inv={inv}>
            <TrashTitle inv={inv} />
          </TileLink>
          <TileSentence>Things you removed. Restore them or clear them out.</TileSentence>
        </OverviewTile>
        <OverviewTile icon="people">
          <TileLink to="/inv/$inv/members" inv={inv}>
            <PeopleTitle inv={inv} />
          </TileLink>
          <TileSentence>Who can see and change this inventory.</TileSentence>
        </OverviewTile>
        {caps.admin ? (
          <OverviewTile icon="invites">
            <TileLink to="/inv/$inv/invites" inv={inv}>
              <InvitesTitle inv={inv} />
            </TileLink>
            <TileSentence>Let someone else in.</TileSentence>
          </OverviewTile>
        ) : null}
        {/* Every role, as on the apps' hub: reading printers is a Viewer operation (decided question
            26); the page hides the writes from anyone who is not an owner. */}
        <OverviewTile icon="printers">
          <TileLink to="/inv/$inv/printers" inv={inv}>
            {PRINTERS_TITLE}
          </TileLink>
          <TileSentence>{PRINTERS_HUB_SENTENCE}</TileSentence>
        </OverviewTile>
        <OverviewTile icon="settings" last={tiles % 2 === 1}>
          <TileLink to="/inv/$inv/settings" inv={inv}>
            Inventory settings
          </TileLink>
          <TileSentence>Rename it, export it, delete it.</TileSentence>
        </OverviewTile>
      </SimpleGrid>

      {/* Not a tile: it opens no screen, it downloads a file -- the PDF or the CSV. */}
      <InsuranceReportPanel inventoryId={inv} />
    </Stack>
  )
}

/**
 * The three counts the apps' hub puts in its titles (`HubScreen.kt::counted`): "Trash (2)",
 * "People (2)", "Invite codes (1)". Each reads its own screen's query, so a restore, a removal or
 * a revoke that invalidates that screen's key recounts here too, and each title is its bare word
 * until the count lands. Invites is mounted only for an admin -- the screen refuses anyone else,
 * and so would the request.
 */
function TrashTitle({ inv }: { inv: string }) {
  return counted('Trash', useTrash(inv).data?.length)
}
function PeopleTitle({ inv }: { inv: string }) {
  return counted('People', useMembers(inv).data?.length)
}
function InvitesTitle({ inv }: { inv: string }) {
  return counted('Invite codes', useInvites(inv).data?.length)
}

type TileTo =
  | '/inv/$inv/items'
  | '/inv/$inv/lookup'
  | '/inv/$inv/trash'
  | '/inv/$inv/members'
  | '/inv/$inv/invites'
  | '/inv/$inv/printers'
  | '/inv/$inv/settings'

/** A tile's name: 600 in the ink, stretched over the whole card (`.taldro-stretch`). */
function TileLink({
  to,
  inv,
  search,
  children,
}: {
  to: TileTo
  inv: string
  search?: Record<string, never>
  children: ReactNode
}) {
  return (
    <AnchorLink
      to={to}
      params={{ inv }}
      {...(search === undefined ? {} : { search })}
      fw={600}
      underline="never"
      c="var(--foreground)"
      className="taldro-stretch"
    >
      {children}
    </AnchorLink>
  )
}

function TileSentence({ children }: { children: ReactNode }) {
  return (
    <Text size="sm" c="dimmed">
      {children}
    </Text>
  )
}

/**
 * One way in, drawn as the apps' hub row (`HubScreen.kt`): a leading icon, the name at 600 in the
 * ink, what it is for under it, and a chevron. The whole card is the target -- the link stretches
 * over it (`.taldro-tile` in `components.css`) -- so the name is no longer a lone underlined teal
 * word in a box, which read as unfinished next to the apps.
 */
function OverviewTile({
  children,
  icon,
  last = false,
}: {
  children: ReactNode
  icon: NavIconName
  last?: boolean
}) {
  return (
    <Card
      component="li"
      style={last ? { gridColumn: '1 / -1' } : undefined}
      withBorder
      radius="lg"
      padding="md"
      bg="var(--card)"
      className="taldro-tile"
    >
      <Group gap="md" wrap="nowrap" h="100%">
        <NavIcon name={icon} size={22} />
        <Stack gap={4} style={{ flex: 1, minWidth: 0 }}>
          {children}
        </Stack>
        <ChevronRight />
      </Group>
    </Card>
  )
}

/** lucide `ChevronRight`: this row opens a screen. Decorative; the link is named by its words. */
function ChevronRight() {
  return (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      width={18}
      height={18}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={2}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
      focusable="false"
      style={{ flex: 'none', color: 'var(--muted-foreground)' }}
    >
      <path d="m9 18 6-6-6-6" />
    </svg>
  )
}
