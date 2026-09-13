import { Button, Checkbox, PasswordInput, Stack, Text, TextInput } from '@mantine/core'
import { useState } from 'react'

import { toApiError } from '@/api/errors'
import type { RegisterResponseNoToken } from '@/api/types'
import { AuthPanel } from '@/components/AuthPanel'
import { ErrorBanner } from '@/components/ErrorBanner'
import { codeError, fieldError, useFieldErrors } from '@/components/FieldErrors'
import { AnchorLink } from '@/components/links'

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
  const banner = err !== null && !emailTaken && !inviteBad && fieldErrors.size === 0 ? err : null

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
              value={inviteCode}
              onChange={(e) => setInviteCode(e.target.value)}
              {...(inviteBad
                ? codeError(true, err.message)
                : fieldError(fieldErrors, 'invite_code'))}
            />
            <Text size="sm" c="dimmed" mt={4}>
              Required, unless you are the very first person on this taldro instance.
            </Text>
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
