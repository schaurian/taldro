import { Link } from '@tanstack/react-router'
import { useState } from 'react'

import { toApiError } from '@/api/errors'
import type { RegisterResponseNoToken } from '@/api/types'
import { ErrorBanner } from '@/components/ErrorBanner'
import { FieldError, fieldAria, useFieldErrors } from '@/components/FieldErrors'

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
    <main id="main" className="card">
      <h1>Create your taldro account</h1>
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
        <ErrorBanner error={banner} />

        <label htmlFor="email">Email</label>
        <input
          id="email"
          type="email"
          autoComplete="username"
          required
          value={email}
          onChange={(e) => setEmail(e.target.value)}
          {...(emailTaken
            ? { 'aria-invalid': 'true' as const, 'aria-describedby': 'err-email-taken' }
            : fieldAria(fieldErrors, 'email'))}
        />
        {emailTaken ? (
          <p className="fieldError" id="err-email-taken">
            {err.message}{' '}
            <Link to="/signin" search={{}}>
              Sign in
            </Link>{' '}
            instead.
          </p>
        ) : (
          <FieldError errors={fieldErrors} field="email" />
        )}

        <label htmlFor="password">Password</label>
        <input
          id="password"
          type="password"
          autoComplete="new-password"
          required
          minLength={8}
          maxLength={128}
          value={password}
          onChange={(e) => setPassword(e.target.value)}
          {...fieldAria(fieldErrors, 'password')}
        />
        <FieldError errors={fieldErrors} field="password" />
        <p className="hint">8 to 128 characters.</p>

        <label htmlFor="displayName">Display name</label>
        <input
          id="displayName"
          type="text"
          autoComplete="name"
          required
          maxLength={100}
          value={displayName}
          onChange={(e) => setDisplayName(e.target.value)}
          {...fieldAria(fieldErrors, 'display_name')}
        />
        <FieldError errors={fieldErrors} field="display_name" />

        <label htmlFor="inviteCode">Invite code</label>
        <input
          id="inviteCode"
          type="text"
          value={inviteCode}
          onChange={(e) => setInviteCode(e.target.value)}
          {...(inviteBad
            ? { 'aria-invalid': 'true' as const, 'aria-describedby': 'err-invite' }
            : fieldAria(fieldErrors, 'invite_code'))}
        />
        {inviteBad ? (
          <p className="fieldError" id="err-invite">
            {err.message}
          </p>
        ) : (
          <FieldError errors={fieldErrors} field="invite_code" />
        )}
        <p className="hint">
          Required, unless you are the very first person on this taldro instance.
        </p>

        <label htmlFor="tokenName">Name for this device</label>
        <input
          id="tokenName"
          type="text"
          maxLength={100}
          value={tokenName}
          onChange={(e) => setTokenName(e.target.value)}
          {...fieldAria(fieldErrors, 'token_name')}
        />
        <FieldError errors={fieldErrors} field="token_name" />

        <label className="checkbox">
          <input
            type="checkbox"
            checked={remember}
            onChange={(e) => setRemember(e.target.checked)}
          />
          Stay signed in for 30 days
        </label>

        <button type="submit" disabled={register.isPending}>
          {register.isPending ? 'Creating…' : 'Create account'}
        </button>
      </form>
      <p>
        Already have an account?{' '}
        <Link to="/signin" search={{}}>
          Sign in
        </Link>
        .
      </p>
    </main>
  )
}
