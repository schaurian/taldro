import { Button, Group, Modal, NavLink, ScrollArea, Stack, TextInput } from '@mantine/core'
import { useId, useState } from 'react'

import type { ItemDto } from '@/api/types'

import { useDebounced } from '@/lib/useDebounced'
import { useInfiniteItems } from '@/lib/useInfiniteItems'

/** What a row hands back: the destination, its name for the primary's label, and the row itself. */
interface Picked {
  /** `null` is the top level, and it is the only thing in the UI that sends `parent_id: null`. */
  id: string | null
  name: string
  item?: ItemDto
}

/**
 * Picks a destination for a move. Deliberately a search over the **flat** listing rather than a
 * tree walk: the target of a move is usually known by name, and the API's flat listing is one
 * request where a tree walk is one per level. `BrowseScreen.kt`'s pick mode walks levels; a
 * modal search is the mouse's version of that walk, recorded as `intentional` in
 * `docs/superpowers/specs/web-parity-checklist.md` row B12.
 *
 * SELECT, then confirm (rows B13, M3). Clicking a row used to move the item there and then --
 * the most destructive-by-accident control on the screen, armed by a single click on a list that
 * scrolls. `BrowsePickBar` is the shape this copies: **Cancel** first, the primary **Move here —
 * <name>** last and dead until a target is chosen.
 */
export function ItemPicker({
  open,
  inv,
  excludeId,
  title,
  confirmLabel = 'Move here',
  searchLabel = 'Search for the destination',
  withRoot = true,
  onPick,
  onCancel,
}: {
  open: boolean
  inv: string
  excludeId?: string
  title: string
  /**
   * What the primary says, before the chosen name is appended to it.
   * `BrowseScreen.kt:741` — **Move here** for a move, **Attach here** for a tag; **Put it here**
   * for the place of an item that does not exist yet (#374, `routes/items/placeCopy.ts`).
   */
  confirmLabel?: 'Move here' | 'Attach here' | 'Put it here' | 'Put in'
  /** The search field's label: a destination for a move, the thing itself for **Put things in this**. */
  searchLabel?: string
  /**
   * Whether **Top level** is a row. It is a place, not a thing, so **Put things in this** -- which
   * picks a THING to move in -- leaves it out.
   */
  withRoot?: boolean
  /**
   * The chosen destination. The ROW comes with the id because the caller may need what is on it
   * and the picker already has it: attaching a tag replaces the whole `tags` array, so the
   * item's existing tags have to travel with the choice or be fetched a second time. `null` for
   * the root row, which is a place rather than an item.
   */
  onPick: (id: string | null, item?: ItemDto) => void
  onCancel: () => void
}) {
  const [picked, setPicked] = useState<Picked | null>(null)
  const close = () => {
    // A choice does not outlive the dialog that was made in: without this the next open comes up
    // with the previous target already armed and its name on the primary.
    setPicked(null)
    onCancel()
  }
  return (
    <Modal
      opened={open}
      onClose={close}
      title={title}
      centered
      radius="lg"
      padding="lg"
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
            picked={picked}
            onSelect={setPicked}
            searchLabel={searchLabel}
            withRoot={withRoot}
            {...(excludeId === undefined ? {} : { excludeId })}
          />
        ) : null}
        {/* Cancel FIRST, the primary last: `BrowsePickBar` puts the row that throws the pick away
            nearer the reader than the one that commits it, on every pick in the app. */}
        <Group justify="flex-end">
          <Button type="button" variant="default" onClick={close}>
            Cancel
          </Button>
          <Button
            type="button"
            disabled={picked === null}
            onClick={() => {
              if (picked === null) return
              const chosen = picked
              setPicked(null)
              onPick(chosen.id, chosen.item)
            }}
          >
            {picked === null ? confirmLabel : `${confirmLabel} — ${picked.name}`}
          </Button>
        </Group>
      </Stack>
    </Modal>
  )
}

function ItemPickerBody({
  inv,
  excludeId,
  picked,
  onSelect,
  searchLabel,
  withRoot,
}: {
  inv: string
  excludeId?: string
  picked: Picked | null
  onSelect: (p: Picked) => void
  searchLabel: string
  withRoot: boolean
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
        label={searchLabel}
        type="search"
        value={typed}
        onChange={(e) => setTyped(e.target.value)}
      />
      <ScrollArea.Autosize mah={320} type="auto">
        <Stack component="ul" gap={2} p={0} style={{ listStyle: 'none' }}>
          {withRoot ? (
            <li>
              {/* `BrowseScreen.kt:636` — "Top level", and the tick is the selected state rather
                than part of the name, so the row reads the same whichever it is in. */}
              <NavLink
                component="button"
                type="button"
                label="Top level"
                active={picked !== null && picked.id === null}
                onClick={() => onSelect({ id: null, name: 'Top level' })}
              />
            </li>
          ) : null}
          {candidates.map((i) => (
            <li key={i.id}>
              <NavLink
                component="button"
                type="button"
                label={i.name}
                active={picked?.id === i.id}
                onClick={() => onSelect({ id: i.id, name: i.name, item: i })}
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
