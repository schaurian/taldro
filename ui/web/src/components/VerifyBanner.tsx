import { Alert, Group, Stack, Text } from '@mantine/core'
import type { ReactNode } from 'react'

import { toApiError } from '@/api/errors'
import { useMailEnabled } from '@/api/useServerInfo'
import { RESEND, RESEND_BUSY, RESEND_DONE, mailFailure, verifyBanner } from '@/auth/copy'
import { useResendVerification } from '@/auth/useMail'
import { useSession } from '@/auth/useSession'

import { PendingButton } from './PendingButton'
import { StatusIcon } from './StatusIcon'

/**
 * "Verify your email — we sent a link to k@example.com", on every signed-in page while the address
 * is unconfirmed, with **Resend** beside it.
 *
 * Two gates, and both are needed. `email_verified_at === null` is the account's state; `mail` is
 * the server's -- on a server with no SMTP host every account counts as verified by construction,
 * and a banner there would be a nag nobody could ever clear. Strict `=== null`, not `== null`: an
 * ABSENT field reads as verified, because the API always sends it (`api/src/auth/dto.rs`) and a
 * permanent nag caused by a missing key is worse than a banner that occasionally does not appear.
 *
 * `role="presentation"` overrides Mantine's default `alert`, for the reason the `?gone=` notice in
 * `routes/inventories/routes.tsx` does: this arrives WITH the page rather than changing one that
 * is already on screen, so there is nothing to announce -- and an `alert` would be a second
 * `getByRole('alert')` match on every screen that also has an error banner. What reads it is the
 * shell's focus move into `<main>`, where this is the first thing.
 */
export function VerifyBanner(): ReactNode {
  const session = useSession()
  const mail = useMailEnabled()
  const resend = useResendVerification()

  const me = session.data
  if (!mail || me == null || me.email_verified_at !== null) return null

  const err = resend.error === null ? null : toApiError(resend.error)
  const refusal = err === null ? null : (mailFailure(err) ?? err.message)

  return (
    // A warning (theme spec, section 5): amber, the triangle and weight 600 on the warning
    // container with a 1px warning edge (`.statusWarning`).
    <Alert
      role="presentation"
      color="pending"
      variant="light"
      radius="md"
      mb="md"
      // One line plus its button on a phone rather than three rows (web audit 2026-12-25, #10):
      // the banner sits above every signed-in screen, and at 390 px it took ~160 px of the 844.
      py="xs"
      className="statusWarning"
      icon={<StatusIcon name="triangle-alert" size="1.25em" />}
    >
      <Stack gap={6}>
        <Group gap="sm" wrap="wrap" align="center">
          <Text fw={600} size="sm">
            {verifyBanner(me.email)}
          </Text>
          <PendingButton
            type="button"
            size="compact-sm"
            variant="default"
            pending={resend.isPending}
            onClick={() => resend.mutate()}
          >
            {resend.isPending ? RESEND_BUSY : RESEND}
          </PendingButton>
        </Group>
        {/* Polite, because both of these replace nothing and appear on a page already mounted, in
            the corner the reader has just pressed a button in. */}
        {resend.isSuccess ? (
          <Text size="sm" role="status">
            {RESEND_DONE}
          </Text>
        ) : null}
        {/* The ink rather than the red: the red text on `--muted` is about 4.1:1, under 4.5. The
            red is the glyph, a non-text mark that needs 3:1. */}
        {refusal === null ? null : (
          <Text size="sm" role="status">
            <StatusIcon name="circle-alert" tone="destructive" />
            {refusal}
          </Text>
        )}
      </Stack>
    </Alert>
  )
}
