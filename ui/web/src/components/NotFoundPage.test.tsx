import { QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider, createMemoryHistory, createRouter } from '@tanstack/react-router'
import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'

import { makeQueryClient } from '@/api/client'
import { FEEDBACK_ADDRESS } from '@/lib/feedback'
import { routeTree } from '@/router'

import { inventory } from '../../test/fixtures'
import { mountAt as mountSignedIn } from '../../test/mountAt'

/** The real route tree, as `router.navigation.test.tsx` mounts it: the page is wired in there. */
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
}

describe('a URL that matches no route', () => {
  // Mutation: drop `notFoundComponent: NotFoundPage` from `rootRoute` (routes/registry.ts) -> red:
  // TanStack Router's bare "Not Found" renders and none of the three assertions find their element.
  it.each(['/this-route-does-not-exist', '/signin/extra'])(
    '%s shows the not-found page with a way home and the feedback mail',
    async (href) => {
      await mountAt(href)

      expect(await screen.findByRole('heading', { name: 'Page not found' })).toBeInTheDocument()
      expect(screen.getByRole('link', { name: 'Go to taldro' })).toHaveAttribute('href', '/')
      const mail = screen.getByRole('link', { name: 'Help & feedback' })
      expect(mail.getAttribute('href')).toMatch(
        new RegExp(`^mailto:${FEEDBACK_ADDRESS}\\?subject=`),
      )
      expect(screen.queryByText('Not Found')).not.toBeInTheDocument()
    },
  )
})

describe('a URL that matches part of the signed-in tree', () => {
  // Fuzzy notFoundMode renders the not-found at the deepest matched layout and uses ITS
  // notFoundComponent, never the root's. Mutation: drop `notFoundComponent: ShellNotFoundPage`
  // from `appRoute` (routes/inventories/routes.tsx) -> `/account/plan` red; from `inventoryRoute`
  // -> `/inv/<id>/nonsense` red: the router's bare "Not Found" renders and no heading is found.
  it.each(['/account/plan', `/inv/${inventory.id}/nonsense`])(
    '%s shows the not-found page inside the shell, signed in',
    async (href) => {
      await mountSignedIn(href)

      expect(
        await screen.findByRole('heading', { level: 1, name: 'Page not found' }),
      ).toBeInTheDocument()
      expect(screen.getByRole('link', { name: 'Go to taldro' })).toHaveAttribute('href', '/')
      expect(screen.getByRole('link', { name: 'Help & feedback' })).toBeInTheDocument()
      expect(screen.queryByText('Not Found')).not.toBeInTheDocument()
      // Inside the signed-in shell, not instead of it.
      expect(screen.getAllByRole('navigation', { name: 'Account' }).length).toBeGreaterThan(0)
    },
  )
})
