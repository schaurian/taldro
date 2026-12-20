import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { describe, expect, it } from 'vitest'

import { InventorySwitcher } from '@/components/InventorySwitcher'

import { inventory } from '../../test/fixtures'
import { base } from '../../test/handlers'
import { renderWithRouter } from '../../test/renderWithRouter'
import { server } from '../../test/server'

const garage = { ...inventory, id: '22222222-2222-7222-8222-000000000009', name: 'Garage' }

/** Survivors of the nightly Stryker run (#77) on InventorySwitcher.tsx. */
describe('InventorySwitcher', () => {
  /**
   * Picking another inventory goes to it.
   * Mutations: the `onChange` body -> `{}` (InventorySwitcher.tsx:30), the navigation's `params`
   * -> `{}` or its `inv` -> `''` (:32) -> the reader stays where they were.
   */
  it('goes to the inventory picked', async () => {
    server.use(http.get(`${base}/inventories`, () => HttpResponse.json([inventory, garage])))
    const { router } = await renderWithRouter(<InventorySwitcher current={inventory.id} />)
    const select = await screen.findByRole('combobox', { name: 'Inventory' })
    expect(select).toHaveValue(inventory.id)
    await userEvent.selectOptions(select, 'Garage')
    await waitFor(() => expect(router.state.location.pathname).toBe(`/inv/${garage.id}`))
  })

  /**
   * No inventories, no select: an empty picker names nothing.
   * Mutation: `list.data.length === 0` -> `false` (InventorySwitcher.tsx:23) -> an empty select.
   */
  it('draws nothing when there are no inventories', async () => {
    let asked = false
    server.use(
      http.get(`${base}/inventories`, () => {
        asked = true
        return HttpResponse.json([])
      }),
    )
    await renderWithRouter(<InventorySwitcher current={inventory.id} />)
    await waitFor(() => expect(asked).toBe(true))
    // One more turn for the answer to land in the query cache and re-render.
    await new Promise((r) => setTimeout(r, 50))
    expect(screen.queryByRole('combobox')).not.toBeInTheDocument()
  })
})
