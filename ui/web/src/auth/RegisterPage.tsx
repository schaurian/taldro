import { Button, Checkbox, PasswordInput, Stack, Text, TextInput } from '@mantine/core'
import { useState } from 'react'

import { toApiError } from '@/api/errors'
import type { RegisterResponseNoToken } from '@/api/types'
import { useRegistrationMode } from '@/api/useServerInfo'
import { AuthPanel } from '@/components/AuthPanel'
import { ErrorBanner } from '@/components/ErrorBanner'
import { codeError, fieldError, useFieldErrors } from '@/components/FieldErrors'
import { AnchorLink } from '@/components/links'
import { CircleAlert, inline } from '@/components/icons'

import {
  EMAIL_DISPOSABLE,
  INVITE_OPTIONAL,
  INVITE_REQUIRED,
  REGISTRATION_CLOSED,
  SIGNUPS_PAUSED,
  tooManyAttempts,
} from './copy'
import { useRegister } from './useInvite'
import { defaultTokenName } from './useSession'

export function RegisterPage({
  initialInviteCode,
  onRegistered,
}: {
  initialInviteCode?: string
  onRegistered: (r: RegisterResponseNoToken) => void
}) {
  const register = useRegister()
  const registration = useRegistrationMode()
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [displayName, setDisplayName] = useState('')
  const [inviteCode, setInviteCode] = useState(initialInviteCode ?? '')
  const [tokenName, setTokenName] = useState(() => defaultTokenName())
  const [remember, setRemember] = useState(true)

  const fieldErrors = useFieldErrors(register.error)
  const err = register.error === null ? null : toApiError(register.error)
  // Two 4xx codes belong on a specific field rather than in the banner; the rest go to the
  // banner because they are about the request, not about one input.
  const emailTaken = err?.code === 'email_taken'
  const inviteBad = err?.code === 'invite_expired' || err?.code === 'not_found'
  /**
   * `403 forbidden` with `details.reason = "registration_closed"`: this instance is invite-only
   * and no code was given. It belongs on the code field, beside the box that needs filling in,
   * rather than in a banner about the request.
   */
  const closed =
    err?.code === 'forbidden' && err.objectDetail()?.['reason'] === 'registration_closed'
  /** An open server's blocklist (403 `email_disposable`): about the address, so on its field. */
  const disposable =
    err?.code === 'forbidden' && err.objectDetail()?.['reason'] === 'email_disposable'
  /** The per-IP limit. About this browser, so it is safe to spell out, and it has to be. */
  const limited =
    err?.code === 'rate_limited'
      ? tooManyAttempts(err)
      : // An open server's daily cap (503 `signups_paused_today`): not a fault, and it passes.
        err?.code === 'unavailable' && err.objectDetail()?.['reason'] === 'signups_paused_today'
        ? SIGNUPS_PAUSED
        : null
  // No `err !== null` in front: with no error the banner is `err`, which is null anyway.
  const banner =
    !emailTaken &&
    !inviteBad &&
    !closed &&
    !disposable &&
    limited === null &&
    fieldErrors.size === 0
      ? err
      : null
  /**
   * `invite` marks the field required and says why; `open` says it is optional; `null` -- the
   * server has not answered yet -- says nothing at all, because both defaults are wrong on some
   * server and a hint that appears a beat late is better than one that is untrue.
   */
  const inviteHint =
    registration === 'invite' ? INVITE_REQUIRED : registration === 'open' ? INVITE_OPTIONAL : null

  return (
    <AuthPanel title="Create your taldro account">
      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          register.mutate(
            { email, password, displayName, inviteCode, tokenName, remember },
            { onSuccess: onRegistered },
          )
        }}
      >
        <Stack gap="md">
          <ErrorBanner error={banner} />
          {limited === null ? null : (
            <Text size="sm" c="danger" role="alert">
              <CircleAlert style={inline} />
              {limited}
            </Text>
          )}

          <div>
            <TextInput
              id="email"
              label="Email"
              type="email"
              autoComplete="username"
              required
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              {...(emailTaken
                ? codeError(
                    true,
                    <>
                      {err.message}{' '}
                      <AnchorLink to="/signin" search={{}} size="sm">
                        Sign in
                      </AnchorLink>{' '}
                      instead.
                    </>,
                  )
                : disposable
                  ? codeError(true, EMAIL_DISPOSABLE)
                  : fieldError(fieldErrors, 'email'))}
            />
          </div>

          <div>
            <PasswordInput
              id="password"
              label="Password"
              autoComplete="new-password"
              // See `SignInPage`: not the word "password", so the field keeps a unique name.
              visibilityToggleButtonProps={{ 'aria-label': 'Reveal what is typed' }}
              required
              minLength={8}
              maxLength={128}
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              {...fieldError(fieldErrors, 'password')}
            />
            <Text size="sm" c="dimmed" mt={4}>
              8 to 128 characters.
            </Text>
          </div>

          <div>
            <TextInput
              id="displayName"
              label="Display name"
              type="text"
              autoComplete="name"
              required
              maxLength={100}
              value={displayName}
              onChange={(e) => setDisplayName(e.target.value)}
              {...fieldError(fieldErrors, 'display_name')}
            />
          </div>

          <div>
            <TextInput
              id="inviteCode"
              label="Invite code"
              type="text"
              // `required` is an ARIA and visual mark only: the form is `noValidate`, which it has
              // to be here, because the API lets the very FIRST account of an empty instance in
              // without a code even in invite mode (`register`'s own description says so).
              required={registration === 'invite'}
              value={inviteCode}
              onChange={(e) => setInviteCode(e.target.value)}
              {...(closed
                ? codeError(true, REGISTRATION_CLOSED)
                : inviteBad
                  ? codeError(true, err.message)
                  : fieldError(fieldErrors, 'invite_code'))}
            />
            {inviteHint === null ? null : (
              <Text size="sm" c="dimmed" mt={4}>
                {inviteHint}
              </Text>
            )}
          </div>

          <div>
            <TextInput
              id="tokenName"
              label="Name for this device"
              type="text"
              maxLength={100}
              value={tokenName}
              onChange={(e) => setTokenName(e.target.value)}
              {...fieldError(fieldErrors, 'token_name')}
            />
          </div>

          <Checkbox
            label="Stay signed in for 30 days"
            checked={remember}
            onChange={(e) => setRemember(e.target.checked)}
          />

          <Button
            type="submit"
            disabled={register.isPending}
            loading={register.isPending}
            fullWidth
          >
            {register.isPending ? 'Creating…' : 'Create account'}
          </Button>

          <Text size="sm">
            Already have an account?{' '}
            <AnchorLink to="/signin" search={{}} size="sm">
              Sign in
            </AnchorLink>
            .
          </Text>
        </Stack>
      </form>
    </AuthPanel>
  )
}
