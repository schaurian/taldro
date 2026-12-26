import { Badge, Card, Checkbox, Group, Stack, Text } from '@mantine/core'
import { memo } from 'react'
import type { Ref } from 'react'

import type { ItemDto } from '@/api/types'
import { ItemNumberLine } from '@/components/ItemNumber'
import { AnchorLink } from '@/components/links'

import { Photo, photoKind } from './Photo'
import { positionProps } from './virtualPosition'
import type { VirtualPosition } from './virtualPosition'

/**
 * One tile in the item grid. A `Card` rendered as the `<li>` of the grid's `<ul>`, so the list
 * semantics the grid carries (`aria-label="Items"`) survive the styling.
 */
export const ItemCard = memo(function ItemCard({
  inv,
  item,
  selected,
  onToggle,
  caption,
  position,
  liRef,
}: {
  inv: string
  item: ItemDto
  /**
   * One dimmed word line pinned to the card's bottom edge ("matched by meaning"). A WORD, never
   * a tint: status is never carried by colour alone (web design spec, section 11).
   */
  caption?: string
  /** Selection mode (spec "Printing"): present only while the list is picking things to print. */
  selected?: boolean
  onToggle?: (id: string) => void
  /** In a virtual list (`VirtualItems`): where this card sits in the whole list. */
  position?: VirtualPosition
  liRef?: Ref<HTMLLIElement>
}) {
  return (
    <Card
      component="li"
      ref={liRef}
      {...positionProps(position)}
      withBorder
      radius="lg"
      padding="sm"
      bg="var(--card)"
      className="taldro-tile"
    >
      {onToggle === undefined ? null : (
        <Checkbox
          checked={selected === true}
          onChange={() => onToggle(item.id)}
          aria-label={`Select ${item.name}`}
          mb="xs"
          className="taldro-above"
        />
      )}
      <Card.Section p="sm" pb={0}>
        <Photo image={item.image ?? null} alt={item.name} size="thumb" kind={photoKind(item)} />
      </Card.Section>
      <Stack gap={4} mt="sm">
        {/* The whole card opens the item, as a row does on the apps; the name is the link. */}
        <AnchorLink
          to="/inv/$inv/items/$id"
          params={{ inv, id: item.id }}
          fw={600}
          lineClamp={2}
          underline="hover"
          c="var(--foreground)"
          className="taldro-stretch"
        >
          {item.name}
        </AnchorLink>
        {/* Under the name, above the counts: somebody matching a number off a printed label
            reads down one column, and tabular figures are what make that column a column. */}
        <ItemNumberLine number={item.number} />
        <Text size="sm" c="dimmed">
          {item.quantity === 1 ? null : <span>{item.quantity}× </span>}
          {item.child_count === 0 ? null : (
            <AnchorLink
              to="/inv/$inv/items"
              params={{ inv }}
              search={{ parent: item.id }}
              size="sm"
              className="taldro-above"
            >
              {item.child_count} inside
            </AnchorLink>
          )}
        </Text>
        {item.tags.length === 0 ? null : (
          <Group component="ul" gap={4} p={0} style={{ listStyle: 'none' }}>
            {item.tags.slice(0, 2).map((t) => (
              <li key={t}>
                <Badge variant="light" color="kraft" radius="sm" size="sm" tt="none">
                  <Text span ff="monospace" fz="xs">
                    {t}
                  </Text>
                </Badge>
              </li>
            ))}
            {item.tags.length > 2 ? (
              <Text component="li" size="xs" c="dimmed">
                +{item.tags.length - 2}
              </Text>
            ) : null}
          </Group>
        )}
      </Stack>
      {caption === undefined ? null : (
        // `mt="auto"` in the card's flex column: the grid stretches every card of a row to the
        // row's height, so every caption of a row lands on the same line.
        <Text c="dimmed" size="xs" mt="auto" pt="xs">
          {caption}
        </Text>
      )}
    </Card>
  )
})
