import type { QueryClient } from '@tanstack/react-query'
import { redirect } from '@tanstack/react-router'

import { qk } from '@/api/queryKeys'
import type { UserDto } from '@/api/types'
import { fetchSession } from '@/auth/useSession'

/**
 * The single sign-in guard. It uses the router context's QueryClient rather than a hook,
 * because `beforeLoad` runs outside React — and it fetches through the same query key the
 * shell reads, so a guarded navigation costs no extra request.
 *
 * `next` carries the whole href, so a deep link into an item survives the sign-in hop.
 *
 * It lives beside `useSession`, the query it primes, rather than in `router.tsx` where it was
 * declared: every route module needs it, and importing it from `router.tsx` would make each of
 * them import the file that imports them. `router.tsx` re-exports it, so `@/router` remains the
 * import path it always was.
 */
export async function requireSignedIn(qc: QueryClient, href: string): Promise<UserDto> {
  const user = await qc.ensureQueryData<UserDto | null>({
    queryKey: qk.me(),
    queryFn: fetchSession,
  })
  // `redirect()` returns the 307 `Response` the router unwinds a navigation on. Throwing it is
  // TanStack Router's contract for "do not render this route"; an Error wrapper would be caught
  // as a failure and rendered as one, which is why the rule is waived rather than satisfied.
  // eslint-disable-next-line @typescript-eslint/only-throw-error
  if (user === null) throw redirect({ to: '/signin', search: { next: href } })
  return user
}
