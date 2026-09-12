import { QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider } from '@tanstack/react-router'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'

import { makeQueryClient } from '@/api/client'
import { router } from '@/router'

import '@/styles/reset.css'
import '@/styles/tokens.css'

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
