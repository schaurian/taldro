import { QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider, createMemoryHistory, createRouter } from '@tanstack/react-router'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { routeTree } from '@/router'
import { validateItemsSearch } from '@/routes/items/routes'
import { inventory } from '../../../test/fixtures'

/**
 * `?parent=`, `?q=` and `?sort=` are the whole state of the item list, and anyone can hand-edit
 * them. The router JSON-parses search values, so `?sort=1` arrives as the *number* 1 and
 * `?parent=` as the empty string -- neither of which is a level or a sort key.
 */
describe('validateItemsSearch', () => {
  it('keeps the three it knows', () => {
    expect(validateItemsSearch({ parent: 'root', q: 'lamp', sort: 'name' })).toEqual({
      parent: 'root',
      q: 'lamp',
      sort: 'name',
    })
  })

  it.each([
    { parent: '' },
    { parent: 42 },
    { parent: null },
    { q: '' },
    { q: 7 },
    { sort: 'bogus' },
    { sort: 3 },
    { sort: '' },
    {},
  ])('drops %o', (search) => {
    expect(validateItemsSearch(search)).toEqual({})
  })
})

async function mountAt(href: string) {
  const queryClient = makeQueryClient()
  const router = createRouter({
    routeTree,
    defaultPreload: false,
    history: createMemoryHistory({ initialEntries: [href] }),
    context: { queryClient },
  })
  await router.load()
  render(
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} context={{ queryClient }} />
    </QueryClientProvider>,
  )
  return { router }
}

/**
 * The wiring the unit tests cannot see: the real route tree, so that the validator, the search
 * the component actually reads and the navigation it writes are exercised together.
 */
describe('the items route', () => {
  it('renders the level named by the URL, and the shell links to it', async () => {
    await mountAt(`/inv/${inventory.id}/items?parent=root`)
    expect(await screen.findByText('Item 0')).toBeInTheDocument()
    // A screen nothing navigates to is a screen nobody reaches. The header's Items link is the
    // one path into this route that does not involve typing a URL.
    const nav = screen.getByRole('navigation', { name: 'Inventory' })
    expect(within(nav).getByRole('link', { name: 'Items' })).toHaveAttribute(
      'href',
      `/inv/${inventory.id}/items?parent=root`,
    )
  })

  it('puts a typed search term into the URL, replacing rather than stacking history', async () => {
    const { router } = await mountAt(`/inv/${inventory.id}/items?parent=root`)
    await screen.findByText('Item 0')

    await userEvent.type(screen.getByLabelText(/search/i), 'Item 42')

    // `waitFor` from testing-library rather than `vi.waitFor`: the debounce settles on a timer,
    // and only this one wraps the polling in `act`.
    await waitFor(() =>
      expect(router.state.location.search).toMatchObject({ q: 'Item 42', parent: 'root' }),
    )
    expect(await screen.findByText('Item 42')).toBeInTheDocument()
  })

  /**
   * A `validateSearch` can rewrite a key but cannot remove one: a match's search is its parent's
   * raw search merged with the validator's result, so `?sort=bogus` reaches the component
   * whatever the validator said about it. Re-running the validator where the value is used is
   * what keeps a hand-edited URL from reaching the sort switch with a key it has no case for --
   * see the same pattern on `?next=` in `src/routes/auth/routes.tsx`.
   */
  it('renders a sort key the screen does not have as the server order', async () => {
    await mountAt(`/inv/${inventory.id}/items?parent=root&sort=bogus`)
    expect(await screen.findByText('Item 0')).toBeInTheDocument()
    expect(screen.getByLabelText('Sort')).toHaveValue('server')
  })
})
