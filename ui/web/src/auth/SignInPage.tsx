import { useState } from 'react'

import { ErrorBanner } from '@/components/ErrorBanner'
import { FieldError, fieldAria, useFieldErrors } from '@/components/FieldErrors'

import { defaultTokenName, useSignIn } from './useSession'

export function SignInPage({ onSignedIn }: { onSignedIn: () => void }) {
  const signIn = useSignIn()
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [tokenName, setTokenName] = useState(() => defaultTokenName())
  const [remember, setRemember] = useState(true)
  const errors = useFieldErrors(signIn.error)
  // A field error belongs on its input; anything else belongs in the banner.
  const banner = signIn.error !== null && errors.size === 0 ? signIn.error : null

  return (
    <main id="main" className="card">
      <h1>Sign in to taldro</h1>
      <form
        onSubmit={(e) => {
          e.preventDefault()
          signIn.mutate({ email, password, tokenName, remember }, { onSuccess: onSignedIn })
        }}
        noValidate
      >
        <ErrorBanner error={banner} />

        <label htmlFor="email">Email</label>
        <input
          id="email"
          name="email"
          type="email"
          autoComplete="username"
          required
          value={email}
          onChange={(e) => setEmail(e.target.value)}
          {...fieldAria(errors, 'email')}
        />
        <FieldError errors={errors} field="email" />

        <label htmlFor="password">Password</label>
        <input
          id="password"
          name="password"
          type="password"
          autoComplete="current-password"
          required
          value={password}
          onChange={(e) => setPassword(e.target.value)}
          {...fieldAria(errors, 'password')}
        />
        <FieldError errors={errors} field="password" />

        <label htmlFor="tokenName">Name for this device</label>
        <input
          id="tokenName"
          name="token_name"
          type="text"
          maxLength={100}
          value={tokenName}
          onChange={(e) => setTokenName(e.target.value)}
          {...fieldAria(errors, 'token_name')}
        />
        <FieldError errors={errors} field="token_name" />
        <p className="hint">Shown on your Sessions page, so you can sign this browser out later.</p>

        <label className="checkbox">
          <input
            type="checkbox"
            checked={remember}
            onChange={(e) => setRemember(e.target.checked)}
          />
          Stay signed in for 30 days
        </label>

        <button type="submit" disabled={signIn.isPending}>
          {signIn.isPending ? 'Signing in…' : 'Sign in'}
        </button>
      </form>
    </main>
  )
}
