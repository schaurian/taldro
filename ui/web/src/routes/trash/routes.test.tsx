import { QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider, createMemoryHistory, createRouter } from '@tanstack/react-router'
import { act, render, screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { routeTree } from '@/router'

import { inventory } from '../../../test/fixtures'

/**
 * The wiring the page's own tests cannot see: the REAL route tree, so that the route is actually
 * registered, the shell's link points at it, and `TrashPage` finds the inventory scope and the
 * toast provider the app gives it rather than the ones a test wrapper does.
 */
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
  await act(async () => {
    await Promise.resolve()
  })
  return { router }
}

describe('the trash route', () => {
  it('renders the trash at /inv/$inv/trash, and the shell links to it', async () => {
    await mountAt(`/inv/${inventory.id}/trash`)
    expect(await screen.findByRole('heading', { level: 1, name: 'Trash' })).toBeInTheDocument()
    expect(await screen.findByText('Shelf B')).toBeInTheDocument()
    // A screen nothing navigates to is a screen nobody reaches, and this one is also where the
    // item detail's 404 sends a reader looking for something that was trashed.
    const nav = screen.getByRole('navigation', { name: 'Inventory' })
    expect(within(nav).getByRole('link', { name: 'Trash' })).toHaveAttribute(
      'href',
      `/inv/${inventory.id}/trash`,
    )
  })
})
