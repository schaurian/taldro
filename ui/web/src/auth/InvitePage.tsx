import { Button, Stack, Text } from '@mantine/core'
import { useNavigate } from '@tanstack/react-router'

import { toApiError } from '@/api/errors'
import { useSession } from '@/auth/useSession'
import { AuthPanel } from '@/components/AuthPanel'
import { ErrorBanner } from '@/components/ErrorBanner'
import { AnchorLink } from '@/components/links'

import { INVITE_EXPIRED, INVITE_NOT_FOUND } from './inviteCopy'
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
  const navigate = useNavigate()
  const session = useSession()
  const preview = useInvitePreview(code)
  const accept = useAcceptInvite()

  if (preview.isPending || session.isPending) {
    return (
      <AuthPanel>
        <Text>Loading the invite…</Text>
      </AuthPanel>
    )
  }

  if (preview.isError) {
    const e = toApiError(preview.error)
    // Both are final answers about this code, so neither offers a retry — a Retry button here
    // would invite the reader to press it forever.
    const message =
      e.code === 'invite_expired'
        ? INVITE_EXPIRED
        : e.code === 'not_found'
          ? INVITE_NOT_FOUND
          : e.message
    return (
      <AuthPanel title="Invite">
        <Text role="alert">{message}</Text>
        <Text>
          <AnchorLink to="/signin" search={{}}>
            Sign in
          </AnchorLink>
        </Text>
      </AuthPanel>
    )
  }

  const { inventory_name: name, role } = preview.data
  // Still loading (`undefined`) reads as signed out until `/me` has answered.
  const me = session.data ?? null

  return (
    <AuthPanel title={`Join ${name}`}>
      <Text>
        You have been invited to <strong>{name}</strong> as <strong>{role}</strong>.
      </Text>

      {me !== null ? (
        <Stack gap="sm">
          <ErrorBanner error={accept.error} />
          {/* Accepting ends on the inventory itself, replacing the invite in the history: the
              code is spent, so Back must not return to a page whose only button now 410s. The
              button stays busy from the click until the route changes, because a second accept
              of a one-use code is a 410 the reader did nothing to deserve. */}
          <Button
            type="button"
            fullWidth
            disabled={accept.isPending || accept.isSuccess}
            loading={accept.isPending || accept.isSuccess}
            onClick={() =>
              accept.mutate(code, {
                onSuccess: (summary) => {
                  void navigate({ to: '/inv/$inv', params: { inv: summary.id }, replace: true })
                },
              })
            }
          >
            {accept.isPending || accept.isSuccess ? 'Joining…' : 'Join this inventory'}
          </Button>
          <Text size="sm" c="dimmed">
            Signed in as {me.email}. Joining adds this inventory to your account.
          </Text>
        </Stack>
      ) : (
        <Stack gap="sm">
          <Text>You need a taldro account to accept it.</Text>
          <Text>
            <AnchorLink to="/register" search={{ invite: code }}>
              Create an account
            </AnchorLink>
          </Text>
          <Text>
            Already have one?{' '}
            <AnchorLink to="/signin" search={{ next: `/invite/${code}` }}>
              Sign in
            </AnchorLink>{' '}
            and you will come straight back here.
          </Text>
        </Stack>
      )}
    </AuthPanel>
  )
}
