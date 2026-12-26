import { Box, Checkbox, Group, Stack, Text } from '@mantine/core'
import { memo } from 'react'
import type { Ref } from 'react'

import type { ItemDto } from '@/api/types'
import { ItemNumberLine } from '@/components/ItemNumber'
import { AnchorLink } from '@/components/links'

import { Photo, photoKind } from './Photo'
import { positionProps } from './virtualPosition'
import type { VirtualPosition } from './virtualPosition'

/**
 * One row of the item list in **Rows** (`ItemRow.kt`): a small photograph, the name, the number,
 * the count and what is inside, on one line across the page. The apps offer Rows and Cards on the
 * item list (`HomeLayout`, `BrowseView`); this is the web's half of that switch (design review r2,
 * P1-5). It takes exactly what `ItemCard` takes, so the list can draw either one from the same
 * page of items, selection mode included.
 */
export const ItemRow = memo(function ItemRow({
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
  caption?: string
  selected?: boolean
  onToggle?: (id: string) => void
  /** In a virtual list (`VirtualItems`): where this row sits in the whole list, for `aria-posinset`. */
  position?: VirtualPosition
  liRef?: Ref<HTMLLIElement>
}) {
  return (
    <Box
      component="li"
      ref={liRef}
      {...positionProps(position)}
      className="taldro-tile"
      py="xs"
      style={{ borderBottom: '1px solid var(--border)' }}
      data-layout="row"
    >
      <Group gap="sm" wrap="nowrap" align="center">
        {onToggle === undefined ? null : (
          <Checkbox
            checked={selected === true}
            onChange={() => onToggle(item.id)}
            aria-label={`Select ${item.name}`}
            className="taldro-above"
          />
        )}
        <Box w={56} h={56} style={{ flex: 'none', overflow: 'hidden', borderRadius: 8 }}>
          <Photo image={item.image ?? null} alt={item.name} size="thumb" kind={photoKind(item)} />
        </Box>
        <Stack gap={2} style={{ minWidth: 0, flex: 1 }}>
          <AnchorLink
            to="/inv/$inv/items/$id"
            params={{ inv, id: item.id }}
            fw={600}
            lineClamp={1}
            underline="hover"
            c="var(--foreground)"
            className="taldro-stretch"
          >
            {item.name}
          </AnchorLink>
          <ItemNumberLine number={item.number} />
          {item.quantity === 1 && item.child_count === 0 && caption === undefined ? null : (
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
              {caption === undefined ? null : <span> {caption}</span>}
            </Text>
          )}
        </Stack>
      </Group>
    </Box>
  )
})
