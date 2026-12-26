import type { AnyRoute } from '@tanstack/react-router'
import { createRoute, useParams } from '@tanstack/react-router'

import { lazyPage } from '@/lib/lazyPage'

/** Its own chunk (web audit #13). */
const AskPage = lazyPage(() => import('@/ai/AskPage').then((m) => m.AskPage))

/**
 * `/inv/$inv/ask` and `/inv/$inv/ask/$threadId`.
 *
 * Two routes rather than one screen with a panel, because a conversation that is a URL is one
 * somebody can bookmark, send to their other device and press Back out of -- which is the whole
 * reason threads are kept on the server. Asking on the first navigates to the second with the
 * thread the answer named.
 *
 * `/ask` is declared before `/ask/$threadId` for the same reason `/items/new` comes before
 * `/items/$id`: a literal sibling must never be a candidate value for the parameter beside it.
 */
// No explicit return type, deliberately, and every other factory in `routes/` is the same: an
// annotation of `readonly AnyRoute[]` erases the inferred tuple, and `addChildren` then infers
// `AnyRoute` for the WHOLE tree -- which turns `useParams`, `useSearch` and `useLoaderData` into
// `any` in files this feature never touched.
export function askRoutes<TParent extends AnyRoute>(parent: TParent) {
  const askRoute = createRoute({
    getParentRoute: () => parent,
    path: '/ask',
    component: function Ask() {
      const { inv } = useParams({ strict: false })
      if (inv === undefined) throw new Error('ask rendered without an inventory')
      return <AskPage inv={inv} threadId={null} />
    },
  })

  const askThreadRoute = createRoute({
    getParentRoute: () => parent,
    path: '/ask/$threadId',
    component: function AskThread() {
      const { inv, threadId } = useParams({ strict: false })
      if (inv === undefined) throw new Error('ask rendered without an inventory')
      if (threadId === undefined) throw new Error('ask/$threadId rendered without a thread')
      return <AskPage inv={inv} threadId={threadId} />
    },
  })

  return [askRoute, askThreadRoute] as const
}
