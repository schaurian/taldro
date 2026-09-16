import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'

import { ItemPicker } from '@/components/ItemPicker'

import { inventory } from '../../test/fixtures'
import { renderWithRouter } from '../../test/renderWithRouter'

/**
 * Rows B12, B13, M2 and M3 of `docs/superpowers/specs/web-parity-checklist.md`.
 *
 * `renderWithRouter` rather than `render`: the picker's list comes from `useInfiniteItems`, which
 * needs a QueryClient, and the helper supplies one along with the app's providers.
 */
function picker(onPick = vi.fn(), onCancel = vi.fn()) {
  return {
    onPick,
    onCancel,
    mounted: renderWithRouter(
      <ItemPicker
        open
        inv={inventory.id}
        title="Move Bolt into…"
        onPick={onPick}
        onCancel={onCancel}
      />,
    ),
  }
}

describe('ItemPicker (rows B12, B13, M2, M3)', () => {
  it('calls the root what the app calls it', async () => {
    const { mounted } = picker()
    await mounted
    expect(await screen.findByRole('button', { name: 'Top level' })).toBeInTheDocument()
    // Not "Top level (no parent)": the parenthesis explains the wire, not the place.
    expect(screen.queryByRole('button', { name: /no parent/ })).not.toBeInTheDocument()
  })

  it('does not move on a click: the primary is a second, deliberate press', async () => {
    // This is the whole of rows B13 and M3. A single click on a scrolling list used to move the
    // item there and then -- the most destructive-by-accident control on the screen.
    const { onPick, mounted } = picker()
    await mounted
    await userEvent.click(await screen.findByRole('button', { name: 'Item 0' }))
    expect(onPick).not.toHaveBeenCalled()

    await userEvent.click(screen.getByRole('button', { name: 'Move here — Item 0' }))
    await waitFor(() => expect(onPick).toHaveBeenCalledTimes(1))
    expect(onPick.mock.calls[0]?.[0]).toBe('33333333-3333-7333-8333-000000000000')
  })

  it('keeps the primary dead until something is selected', async () => {
    const { mounted } = picker()
    await mounted
    await screen.findByRole('button', { name: 'Item 0' })
    expect(screen.getByRole('button', { name: 'Move here' })).toBeDisabled()
  })

  it('puts Cancel before the primary, as the pick bar does', async () => {
    // `BrowsePickBar` puts the row that throws the pick away nearer the reader than the one that
    // commits it, on every pick in the app.
    const { mounted } = picker()
    await mounted
    await screen.findByRole('button', { name: 'Item 0' })
    const names = screen.getAllByRole('button').map((b) => b.textContent ?? '')
    expect(names.indexOf('Cancel')).toBeGreaterThan(-1)
    expect(names.indexOf('Cancel')).toBeLessThan(names.findIndex((n) => n.startsWith('Move here')))
  })

  it('hands the chosen row back with its id, so a caller can read what is on it', async () => {
    // Attaching a tag replaces the whole `tags` array, so the item's existing tags have to
    // travel with the choice or be fetched a second time.
    const { onPick, mounted } = picker()
    await mounted
    await userEvent.click(await screen.findByRole('button', { name: 'Item 0' }))
    await userEvent.click(screen.getByRole('button', { name: 'Move here — Item 0' }))
    await waitFor(() => expect(onPick).toHaveBeenCalled())
    expect(onPick.mock.calls[0]?.[1]).toMatchObject({ name: 'Item 0', tags: [] })
  })

  it('offers the top level as a choice that has to be confirmed too', async () => {
    const { onPick, mounted } = picker()
    await mounted
    await userEvent.click(await screen.findByRole('button', { name: 'Top level' }))
    expect(onPick).not.toHaveBeenCalled()
    await userEvent.click(screen.getByRole('button', { name: 'Move here — Top level' }))
    await waitFor(() => expect(onPick).toHaveBeenCalledTimes(1))
    // `null` is the top level, and this is the only control in the UI that sends it.
    expect(onPick.mock.calls[0]?.[0]).toBeNull()
  })

  it('throws a choice away with the dialog it was made in', async () => {
    const { onCancel, mounted } = picker()
    await mounted
    await userEvent.click(await screen.findByRole('button', { name: 'Item 0' }))
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }))
    expect(onCancel).toHaveBeenCalled()
    // The next open must not come up with the previous target already armed.
    expect(screen.getByRole('button', { name: 'Move here' })).toBeDisabled()
  })
})
