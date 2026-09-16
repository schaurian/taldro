import { Button, Group, Modal, NavLink, ScrollArea, Stack, TextInput } from '@mantine/core'
import { useId, useState } from 'react'

import type { ItemDto } from '@/api/types'

import { useDebounced } from '@/lib/useDebounced'
import { useInfiniteItems } from '@/lib/useInfiniteItems'

/**
 * Picks a destination for a move. Deliberately a search over the **flat** listing rather than a
 * tree walk: the target of a move is usually known by name, and the API's flat listing is one
 * request where a tree walk is one per level.
 *
 * `onPick(null)` is **Move to root**, and it is the only control in the entire UI that sends
 * `parent_id: null`.
 */
export function ItemPicker({
  open,
  inv,
  excludeId,
  title,
  onPick,
  onCancel,
}: {
  open: boolean
  inv: string
  excludeId?: string
  title: string
  /**
   * The chosen destination. The ROW comes with the id because the caller may need what is on it
   * and the picker already has it: attaching a tag replaces the whole `tags` array, so the
   * item's existing tags have to travel with the choice or be fetched a second time. `null` for
   * the root row, which is a place rather than an item.
   */
  onPick: (id: string | null, item?: ItemDto) => void
  onCancel: () => void
}) {
  return (
    <Modal
      opened={open}
      onClose={onCancel}
      title={title}
      centered
      radius="lg"
      padding="lg"
      overlayProps={{ backgroundOpacity: 0.6, blur: 2 }}
      // No enter transition, and that is a behaviour decision rather than a taste one. Mantine's
      // `Transition` mounts its children a `requestAnimationFrame` late for any non-zero
      // duration; the native `<dialog>` this replaces opened synchronously, and every caller --
      // and every test -- reaches for the confirm control in the same tick as the click that
      // opened it. A confirmation that is not on screen yet when the reader looks for it is
      // worse than one that does not slide in.
      transitionProps={{ duration: 0 }}
      closeButtonProps={{ 'aria-label': 'Close' }}
    >
      <Stack gap="md">
        {/* Mounted only while open, the way ConfirmDialog's body is. The list below is the whole
            flat listing of the inventory, so a body that mounted with the screen would spend that
            request on every item anybody opens -- a viewer, who can move nothing, included. */}
        {open ? (
          <ItemPickerBody
            inv={inv}
            onPick={onPick}
            {...(excludeId === undefined ? {} : { excludeId })}
          />
        ) : null}
        <Group justify="flex-end">
          <Button type="button" variant="default" onClick={onCancel}>
            Cancel
          </Button>
        </Group>
      </Stack>
    </Modal>
  )
}

function ItemPickerBody({
  inv,
  excludeId,
  onPick,
}: {
  inv: string
  excludeId?: string
  onPick: (id: string | null, item?: ItemDto) => void
}) {
  const uid = useId()
  const [typed, setTyped] = useState('')
  const q = useDebounced(typed)
  const list = useInfiniteItems(inv, undefined, q)

  // The item itself can never be its own parent. Descendants are refused by the API with a 409
  // `cycle`, which the caller renders — filtering them here would need the whole subtree.
  const candidates = list.items.filter((i) => i.id !== excludeId)

  return (
    <>
      <TextInput
        id={`${uid}-search`}
        label="Search for the destination"
        type="search"
        value={typed}
        onChange={(e) => setTyped(e.target.value)}
      />
      <ScrollArea.Autosize mah={320} type="auto">
        <Stack component="ul" gap={2} p={0} style={{ listStyle: 'none' }}>
          <li>
            <NavLink
              component="button"
              type="button"
              label="Top level (no parent)"
              onClick={() => onPick(null)}
            />
          </li>
          {candidates.map((i) => (
            <li key={i.id}>
              <NavLink
                component="button"
                type="button"
                label={i.name}
                onClick={() => onPick(i.id, i)}
              />
            </li>
          ))}
        </Stack>
      </ScrollArea.Autosize>
      {list.hasNextPage ? (
        <Button type="button" variant="default" onClick={list.fetchNextPage}>
          Load more
        </Button>
      ) : null}
    </>
  )
}
