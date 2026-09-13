import { QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider, createMemoryHistory, createRouter } from '@tanstack/react-router'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { routeTree } from '@/router'
import { validateItemsSearch } from '@/routes/items/routes'
import { inventory } from '../../../test/fixtures'
import { manyItems } from '../../../test/handlers'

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

  /**
   * `/items/new` is declared before `/items/$id` because `new` is otherwise a perfectly good
   * value for `$id`: the create screen becomes unreachable and the detail screen 404s on the
   * literal string `new`, which reads as a missing item rather than as a routing mistake.
   */
  it('renders the create screen at /items/new rather than matching it as an id', async () => {
    await mountAt(`/inv/${inventory.id}/items/new`)
    expect(await screen.findByRole('heading', { level: 1, name: /new item/i })).toBeInTheDocument()
  })

  it('renders the detail screen at /items/$id', async () => {
    await mountAt(`/inv/${inventory.id}/items/${manyItems[0]!.id}`)
    expect(await screen.findByRole('heading', { level: 1, name: 'Item 0' })).toBeInTheDocument()
  })

  it('links from a tile to that item, and from the list to the create screen', async () => {
    // A screen nothing navigates to is a screen nobody reaches, and both of these were plain
    // anchors until this route existed -- a full page load in an SPA, and untyped.
    await mountAt(`/inv/${inventory.id}/items?parent=root`)
    const tile = await screen.findByRole('link', { name: 'Item 0' })
    expect(tile).toHaveAttribute('href', `/inv/${inventory.id}/items/${manyItems[0]!.id}`)
    expect(screen.getByRole('link', { name: /new item/i })).toHaveAttribute(
      'href',
      `/inv/${inventory.id}/items/new`,
    )
  })
})
