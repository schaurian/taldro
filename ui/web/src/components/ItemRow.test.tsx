import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'

import type { ItemDto } from '@/api/types'
import { ItemRow } from '@/components/ItemRow'

import { imageInfo, inventory, item } from '../../test/fixtures'
import { renderWithRouter } from '../../test/renderWithRouter'

const inv = inventory.id

async function row(it: ItemDto, props: Partial<Parameters<typeof ItemRow>[0]> = {}) {
  await renderWithRouter(
    <ul>
      <ItemRow inv={inv} item={it} {...props} />
    </ul>,
  )
  return screen.getByRole('listitem')
}

/**
 * One row of the Rows layout. Killed survivors of the nightly Stryker run (#77) on ItemRow.tsx;
 * each test names the mutations it stands behind.
 */
describe('ItemRow', () => {
  /**
   * The name links to the item. Mutation: the link's `params` -> `{}` (ItemRow.tsx:52) -> the
   * href loses the inventory and the id.
   */
  it('links the name to the item', async () => {
    const it1 = item(1)
    const li = await row(it1)
    expect(within(li).getByRole('link', { name: 'Item 1' })).toHaveAttribute(
      'href',
      `/inv/${inv}/items/${it1.id}`,
    )
  })

  /**
   * One of a thing with nothing inside and no caption has no second line at all.
   * Mutations: the line's condition -> `false` (:62) draws an empty line.
   */
  it('draws no count line for one plain thing', async () => {
    const li = await row(item(1))
    expect(li.querySelector('p')).toBeNull()
    expect(within(li).queryByText(/×/)).not.toBeInTheDocument()
  })

  /**
   * A count other than one is said, and alone it is the whole line.
   * Mutations (:62, :64): `quantity === 1` -> `!==`/`true`/`false`, `&&` -> `||` -> the count is
   * dropped or drawn for one.
   */
  it('says how many there are when it is not one', async () => {
    const li = await row(item(1, { quantity: 3 }))
    expect(within(li).getByText(/3×/)).toBeInTheDocument()
    expect(within(li).queryByText(/inside/)).not.toBeInTheDocument()
    // Without a caption the line is the count and nothing after it: no empty caption span.
    // Mutation: `caption === undefined` -> `false` (:76) -> a `<span> </span>` follows the count.
    expect(li.querySelector('p')!.textContent).toBe('3× ')
    expect(li.querySelector('p')!.querySelectorAll('span')).toHaveLength(1)
  })

  /**
   * What is inside is a link to the list filtered to this parent.
   * Mutations (:62, :65, :68, :69): `child_count === 0` -> `!==`/`true`/`false`, the link's
   * `params` or `search` -> `{}`.
   */
  it('links to what is inside a container', async () => {
    const it1 = item(1, { child_count: 2 })
    const li = await row(it1)
    expect(within(li).getByRole('link', { name: '2 inside' })).toHaveAttribute(
      'href',
      `/inv/${inv}/items?parent=${it1.id}`,
    )
    expect(within(li).queryByText(/×/)).not.toBeInTheDocument()
  })

  /**
   * A caption alone is a line of its own.
   * Mutations (:62, :76): `caption === undefined` -> `!==`/`true`/`false`, the outer `&&` -> `||`.
   */
  it('shows a caption, and only when there is one', async () => {
    const li = await row(item(1), { caption: 'matched by meaning' })
    expect(within(li).getByText('matched by meaning')).toBeInTheDocument()
    expect(within(li).queryByText(/×|inside/)).not.toBeInTheDocument()
  })

  /** Mutation: `item.image ?? null` -> `item.image && null` (:47) -> the photograph is gone. */
  it('shows the photograph when there is one', async () => {
    const it1 = item(1, { image: imageInfo() })
    const li = await row(it1)
    expect(within(li).getByRole('img', { name: 'Item 1' })).toHaveAttribute(
      'src',
      it1.image?.thumb_url,
    )
  })

  /**
   * Selection mode: the box reflects `selected` and toggles this item.
   * Mutations (:40): `selected === true` -> `true`/`false`/`!==`, `true` -> `false`.
   */
  it('checks the box only for a selected row, and toggles this item', async () => {
    const onToggle = vi.fn()
    const it1 = item(1)
    const li = await row(it1, { onToggle, selected: true })
    expect(within(li).getByRole('checkbox', { name: 'Select Item 1' })).toBeChecked()

    const it2 = item(2)
    await renderWithRouter(
      <ul>
        <ItemRow inv={inv} item={it2} onToggle={onToggle} />
        <ItemRow inv={inv} item={item(3)} onToggle={onToggle} selected={false} />
      </ul>,
    )
    expect(screen.getByRole('checkbox', { name: 'Select Item 2' })).not.toBeChecked()
    expect(screen.getByRole('checkbox', { name: 'Select Item 3' })).not.toBeChecked()
    await userEvent.click(screen.getByRole('checkbox', { name: 'Select Item 2' }))
    expect(onToggle).toHaveBeenCalledWith(it2.id)
  })
})
