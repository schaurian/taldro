import {
  Badge,
  Button,
  Group,
  Paper,
  PasswordInput,
  Stack,
  Text,
  TextInput,
  Title,
} from '@mantine/core'
import type { ReactNode } from 'react'
import { useState } from 'react'

import { toApiError } from '@/api/errors'
import { useMailEnabled } from '@/api/useServerInfo'
import {
  CHANGE_EMAIL,
  CHANGE_EMAIL_BUSY,
  CHANGE_EMAIL_WHY,
  EMAIL_CONFIRMED,
  EMAIL_FIXED,
  EMAIL_PASSWORD_LABEL,
  EMAIL_TAKEN,
  EMAIL_TITLE,
  EMAIL_UNCONFIRMED,
  NEW_EMAIL_LABEL,
  RESEND,
  RESEND_BUSY,
  RESEND_DONE,
  WRONG_PASSWORD,
  changeEmailSent,
  mailFailure,
} from '@/auth/copy'
import { useChangeEmail, useResendVerification } from '@/auth/useMail'
import { useSession } from '@/auth/useSession'
import { ErrorBanner } from '@/components/ErrorBanner'
import { codeError, fieldError, useFieldErrors } from '@/components/FieldErrors'
import { CircleAlert, CircleCheck, TriangleAlert, inline } from '@/components/icons'

/**
 * Everything about the account's address that is not the address itself.
 *
 * It does NOT print the address: `AccountPage` already prints it under the title -- parity row A1
 * of the web-parity checklist ratifies that against Android's "Email at title" -- and a second
 * copy would make `getByText(user.email)` ambiguous for the tests that exist today. The card's
 * first line is the state.
 *
 * On a server with no mail there is no state badge, no Resend and no form: every account counts as
 * verified there, and the address cannot be changed at all, so the card says why and offers
 * nothing.
 *
 * The password field is labelled "Confirm with your password" and not "Current password" or "Your
 * password". Both are already labels on this page -- the password card, and the delete dialog --
 * and a third copy of either would make the accessible name of all of them ambiguous.
 */
export function EmailCard(): ReactNode {
  const session = useSession()
  const mail = useMailEnabled()
  const resend = useResendVerification()
  const change = useChangeEmail()
  const [newEmail, setNewEmail] = useState('')
  const [password, setPassword] = useState('')
  const [sentTo, setSentTo] = useState<string | null>(null)

  const me = session.data
  const verified = me == null || me.email_verified_at !== null

  const fieldErrors = useFieldErrors(change.error)
  const err = change.error === null ? null : toApiError(change.error)
  /**
   * A wrong password is a **401 invalid_credentials**, which this app treats everywhere else as
   * signed out -- so here it would mean mistyping your own password logs you out. The same
   * exception the password card makes, for the same reason.
   */
  const wrongPassword = err?.code === 'invalid_credentials'
  const taken = err?.code === 'email_taken'
  const ours = err === null || taken ? null : mailFailure(err)
  // No `err !== null` in front: with no error the banner is `err`, which is null anyway.
  const banner = !wrongPassword && !taken && ours === null && fieldErrors.size === 0 ? err : null

  const resendErr = resend.error === null ? null : toApiError(resend.error)
  const resendRefusal = resendErr === null ? null : (mailFailure(resendErr) ?? resendErr.message)

  if (!mail) {
    return (
      <Paper withBorder radius="lg" p="md" bg="var(--card)">
        <Stack gap="sm">
          <Title order={2} fz="lg">
            {EMAIL_TITLE}
          </Title>
          <Text size="sm" c="dimmed">
            {EMAIL_FIXED}
          </Text>
        </Stack>
      </Paper>
    )
  }

  return (
    <Paper withBorder radius="lg" p="md" bg="var(--card)">
      <Stack gap="sm">
        <Title order={2} fz="lg">
          {EMAIL_TITLE}
        </Title>

        <Group gap="sm" align="center" wrap="wrap">
          {/* A word and an icon as well as the colour (theme spec §5: green confirmed, amber
              not yet). `tt="none"` keeps it readable rather than shouted. */}
          <Badge
            size="sm"
            variant="light"
            color={verified ? 'ok' : 'pending'}
            radius="sm"
            tt="none"
            leftSection={verified ? <CircleCheck size={12} /> : <TriangleAlert size={12} />}
          >
            {verified ? EMAIL_CONFIRMED : EMAIL_UNCONFIRMED}
          </Badge>
          {verified ? null : (
            <Button
              type="button"
              size="compact-md"
              variant="default"
              disabled={resend.isPending}
              loading={resend.isPending}
              onClick={() => resend.mutate()}
            >
              {resend.isPending ? RESEND_BUSY : RESEND}
            </Button>
          )}
        </Group>

        {resend.isSuccess ? (
          <Text size="sm" role="status">
            <CircleCheck style={inline} />
            {RESEND_DONE}
          </Text>
        ) : null}
        {resendRefusal === null ? null : (
          <Text size="sm" c="danger" role="status">
            <CircleAlert style={inline} />
            {resendRefusal}
          </Text>
        )}

        <form
          noValidate
          onSubmit={(e) => {
            e.preventDefault()
            const to = newEmail
            change.mutate(
              { newEmail: to, currentPassword: password },
              {
                onSuccess: () => {
                  // Never leave a typed password sitting in the DOM after a successful request.
                  setPassword('')
                  setNewEmail('')
                  setSentTo(to)
                },
              },
            )
          }}
        >
          <Stack gap="sm">
            <ErrorBanner error={banner} />
            {ours === null ? null : (
              <Text size="sm" c="danger" role="alert">
                <CircleAlert style={inline} />
                {ours}
              </Text>
            )}

            <div>
              <TextInput
                id="newEmail"
                label={NEW_EMAIL_LABEL}
                type="email"
                autoComplete="email"
                required
                value={newEmail}
                onChange={(e) => setNewEmail(e.target.value)}
                {...(taken ? codeError(true, EMAIL_TAKEN) : fieldError(fieldErrors, 'new_email'))}
              />
            </div>

            <div>
              <PasswordInput
                id="emailPassword"
                label={EMAIL_PASSWORD_LABEL}
                autoComplete="current-password"
                // See `SignInPage`: never the word "password" alone in a control's own name.
                visibilityToggleButtonProps={{ 'aria-label': 'Reveal what is typed' }}
                required
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                {...(wrongPassword
                  ? codeError(true, WRONG_PASSWORD)
                  : fieldError(fieldErrors, 'current_password'))}
              />
              <Text size="sm" c="dimmed" mt={4}>
                {CHANGE_EMAIL_WHY}
              </Text>
            </div>

            <Group>
              {/* The app's `emailDirty`: both boxes filled, because the API needs the password
                  with every change and one without the other sends nothing. */}
              <Button
                type="submit"
                disabled={newEmail.trim() === '' || password === '' || change.isPending}
                loading={change.isPending}
              >
                {change.isPending ? CHANGE_EMAIL_BUSY : CHANGE_EMAIL}
              </Button>
            </Group>

            {/* What the 202 actually means: a link is on its way, and the account still signs in
                with the old address until somebody opens it. */}
            {sentTo === null ? null : (
              <Text size="sm" role="status">
                {changeEmailSent(sentTo)}
              </Text>
            )}
          </Stack>
        </form>
      </Stack>
    </Paper>
  )
}
