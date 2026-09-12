import { QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider } from '@tanstack/react-router'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'

// Before `@/router`, deliberately. Vite emits bundled CSS in module-evaluation order, and the
// router pulls in every route module -- so a feature stylesheet that a route module imports
// would land AHEAD of these and lose to them at equal specificity. Importing the shared sheets
// first makes "shared, then feature" the order whatever a feature does. The three concatenate to
// exactly what `reset.css` and `tokens.css` alone did before `components.css` was split out.
import '@/styles/reset.css'
import '@/styles/components.css'
import '@/styles/tokens.css'

import { makeQueryClient } from '@/api/client'
import { router } from '@/router'

const root = document.getElementById('root')
if (root === null) throw new Error('#root is missing from index.html')

// One client for both halves of the app: the provider React reads from, and the router context
// `beforeLoad` guards read from. Two would let a guard populate a cache the shell never sees.
const queryClient = makeQueryClient()

createRoot(root).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} context={{ queryClient }} />
    </QueryClientProvider>
  </StrictMode>,
)
