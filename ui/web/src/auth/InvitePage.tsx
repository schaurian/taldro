import { Link } from '@tanstack/react-router'

import { toApiError } from '@/api/errors'
import { useSession } from '@/auth/useSession'
import { ErrorBanner } from '@/components/ErrorBanner'

import { useAcceptInvite, useInvitePreview } from './useInvite'

/**
 * Three states, chosen by the boot query rather than by a router guard, because this is the one
 * route that must render for a signed-out stranger AND for a signed-in member.
 *
 * The code is carried across the auth hop in the URL, never in memory: a sign-in is a full
 * navigation and anything held in a component is gone by the time it returns. `?invite=` for the
 * register branch (the field prefills), `?next=` for the sign-in branch (which lands back here).
 */
export function InvitePage({ code }: { code: string }) {
  const session = useSession()
  const preview = useInvitePreview(code)
  const accept = useAcceptInvite()

  if (preview.isPending || session.isPending) {
    return (
      <main id="main" className="card">
        <p>Loading the invite…</p>
      </main>
    )
  }

  if (preview.isError) {
    const e = toApiError(preview.error)
    // Both are final answers about this code, so neither offers a retry — a Retry button here
    // would invite the reader to press it forever.
    const message =
      e.code === 'invite_expired'
        ? 'This invite is no longer valid. It expired, or it has been used as many times as it allows.'
        : e.code === 'not_found'
          ? 'There is no invite with that code. Check the link, or ask for a new one.'
          : e.message
    return (
      <main id="main" className="card">
        <h1>Invite</h1>
        <p role="alert">{message}</p>
        <p>
          <Link to="/signin" search={{}}>
            Sign in
          </Link>
        </p>
      </main>
    )
  }

  const { inventory_name: name, role } = preview.data
  const signedIn = session.data !== null && session.data !== undefined

  return (
    <main id="main" className="card">
      <h1>Join {name}</h1>
      <p>
        You have been invited to <strong>{name}</strong> as <strong>{role}</strong>.
      </p>

      {signedIn ? (
        <>
          <ErrorBanner error={accept.error} />
          {accept.isSuccess ? (
            <p role="status">
              You are now a member of <strong>{accept.data.name}</strong>.
            </p>
          ) : (
            // No redirect yet: `/inv/$inv` arrives in task 4, which replaces this with a
            // `navigate({ to: '/inv/$inv', params: { inv: summary.id } })` in `onSuccess` and
            // extends InvitePage.test.tsx to assert it. Until then the success line is the
            // whole feedback, and it names the inventory the API says was joined.
            <button
              type="button"
              className="primary"
              disabled={accept.isPending}
              onClick={() => accept.mutate(code)}
            >
              {accept.isPending ? 'Joining…' : 'Join this inventory'}
            </button>
          )}
          <p className="hint">
            Signed in as {session.data?.email}. Joining adds this inventory to your account.
          </p>
        </>
      ) : (
        <>
          <p>You need a taldro account to accept it.</p>
          <p>
            <Link to="/register" search={{ invite: code }}>
              Create an account
            </Link>
          </p>
          <p>
            Already have one?{' '}
            <Link to="/signin" search={{ next: `/invite/${code}` }}>
              Sign in
            </Link>{' '}
            and you will come straight back here.
          </p>
        </>
      )}
    </main>
  )
}
