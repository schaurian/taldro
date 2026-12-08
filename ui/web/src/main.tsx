import { QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider } from '@tanstack/react-router'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'

// Mantine's sheet first, ours after it. Mantine ships a single flat stylesheet whose selectors
// are all single-class, so anything of ours at equal specificity wins purely on order -- and the
// two sheets of ours that remain (`reset.css`, `components.css`) exist precisely to say the few
// things Mantine has no component for. The feature stylesheets are gone: the layouts they wrote
// by hand are `AppShell`, `Card`, `Group`, `Stack` and `SimpleGrid` now, and a per-feature sheet
// whose load order decided a collision was the thing the old comment here had to warn about.
import '@mantine/core/styles.css'

import '@/styles/reset.css'
import '@/styles/fonts.css'
import '@/styles/components.css'
import '@/styles/labels.css'
import '@/styles/brand.css'

import { makeQueryClient } from '@/api/client'
import { AppErrorBoundary } from '@/components/AppErrorBoundary'
import { router } from '@/router'

const root = document.getElementById('root')
if (root === null) throw new Error('#root is missing from index.html')

// One client for both halves of the app: the provider React reads from, and the router context
// `beforeLoad` guards read from. Two would let a guard populate a cache the shell never sees.
const queryClient = makeQueryClient()

createRoot(root).render(
  <StrictMode>
    {/* Above everything, so a throw in a provider or the router still ends on a page. Each
        route's own failures are the router's `defaultErrorComponent`, which is the same page. */}
    <AppErrorBoundary>
      <QueryClientProvider client={queryClient}>
        <RouterProvider router={router} context={{ queryClient }} />
      </QueryClientProvider>
    </AppErrorBoundary>
  </StrictMode>,
)
