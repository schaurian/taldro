import { Button, Stack, Text, TextInput } from '@mantine/core'
import type { ReactNode } from 'react'
import { useState } from 'react'

import { toApiError } from '@/api/errors'
import { useMailEnabled } from '@/api/useServerInfo'
import { AuthPanel } from '@/components/AuthPanel'
import { ErrorBanner } from '@/components/ErrorBanner'
import { fieldError, useFieldErrors } from '@/components/FieldErrors'
import { AnchorLink } from '@/components/links'
import { CircleAlert, inline } from '@/components/icons'

import {
  FORGOT_BODY,
  FORGOT_MAIL_OFF,
  FORGOT_SUBMIT,
  FORGOT_SUBMIT_BUSY,
  FORGOT_TITLE,
  MAIL_ON_ITS_WAY,
  SIGN_IN,
  mailFailure,
  tooManyAttempts,
} from './copy'
import { useForgot } from './useMail'

/**
 * `/forgot`. One field, one button, and one sentence that is the same for every address.
 *
 * The sentence is the feature. `POST /auth/forgot` answers 202 for a known address, an unknown
 * one, an unverified one and a string that is not an address, and the per-address cooldown
 * answers 202 as well -- so a page that said "we sent you a mail" for one of those and something
 * else for another would say out loud what the API went to some trouble not to. There is exactly
 * one success state and it makes no claim.
 *
 * The 429 is the one refusal that is safe to spell out, because it is the per-IP limit and is
 * about this browser rather than about the address.
 */
export function ForgotPage(): ReactNode {
  const mail = useMailEnabled()
  const forgot = useForgot()
  const [email, setEmail] = useState('')
  const errors = useFieldErrors(forgot.error)
  const err = forgot.error === null ? null : toApiError(forgot.error)
  const limited = err?.code === 'rate_limited' ? tooManyAttempts(err) : null
  const ours = err === null ? null : (limited ?? mailFailure(err))
  // No `err !== null` in front: with no error the banner is `err`, which is null anyway.
  const banner = ours === null && errors.size === 0 ? err : null

  if (!mail) {
    // Not a disabled form, and not a form that 503s on submit: the reason, and the way out.
    return (
      <AuthPanel title={FORGOT_TITLE}>
        <Stack gap="md">
          <Text>{FORGOT_MAIL_OFF}</Text>
          <Text size="sm">
            <AnchorLink to="/signin" search={{}} size="sm">
              {SIGN_IN}
            </AnchorLink>
          </Text>
        </Stack>
      </AuthPanel>
    )
  }

  if (forgot.isSuccess) {
    return (
      <AuthPanel title={FORGOT_TITLE}>
        <Stack gap="md">
          {/* A polite region: this replaces the form on a page that is already mounted, so a
              reader who is not watching would otherwise get no answer at all. The app's other
              polite region is the toast stack, and neither is ever speaking with the other. */}
          <Text role="status">{MAIL_ON_ITS_WAY}</Text>
          <Text size="sm">
            <AnchorLink to="/signin" search={{}} size="sm">
              {SIGN_IN}
            </AnchorLink>
          </Text>
        </Stack>
      </AuthPanel>
    )
  }

  return (
    <AuthPanel title={FORGOT_TITLE}>
      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          forgot.mutate(email)
        }}
      >
        <Stack gap="md">
          <Text size="sm" c="dimmed">
            {FORGOT_BODY}
          </Text>

          <ErrorBanner error={banner} />
          {ours === null ? null : (
            <Text size="sm" c="danger" role="alert">
              <CircleAlert style={inline} />
              {ours}
            </Text>
          )}

          <div>
            <TextInput
              id="email"
              name="email"
              label="Email"
              type="email"
              autoComplete="username"
              required
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              {...fieldError(errors, 'email')}
            />
          </div>

          <Button type="submit" disabled={forgot.isPending} loading={forgot.isPending} fullWidth>
            {forgot.isPending ? FORGOT_SUBMIT_BUSY : FORGOT_SUBMIT}
          </Button>

          <Text size="sm">
            <AnchorLink to="/signin" search={{}} size="sm">
              {SIGN_IN}
            </AnchorLink>
          </Text>
        </Stack>
      </form>
    </AuthPanel>
  )
}
