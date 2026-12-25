import { Checkbox, PasswordInput, Stack, Text, TextInput } from '@mantine/core'
import { useRef, useState } from 'react'

import { toApiError } from '@/api/errors'
import { useMailEnabled } from '@/api/useServerInfo'
import { AuthPanel } from '@/components/AuthPanel'
import { ErrorBanner } from '@/components/ErrorBanner'
import { fieldError, useFieldErrors, useFocusFirstInvalid } from '@/components/FieldErrors'
import { AnchorLink } from '@/components/links'
import { PendingButton } from '@/components/PendingButton'

import {
  ACCOUNT_DELETED,
  CREATE_ACCOUNT_LINK,
  FORGOT_LINK,
  NEW_HERE,
  SIGN_IN_WRONG,
} from './copy'
import { defaultTokenName, useSignIn } from './useSession'

export function SignInPage({
  onSignedIn,
  deleted = false,
}: {
  onSignedIn: () => void
  /** Arrived from Delete account: say the account is gone. */
  deleted?: boolean
}) {
  const signIn = useSignIn()
  const mail = useMailEnabled()
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [tokenName, setTokenName] = useState(() => defaultTokenName())
  const [remember, setRemember] = useState(true)
  const errors = useFieldErrors(signIn.error)
  // A field error belongs on its input; anything else belongs in the banner.
  const banner = signIn.error !== null && errors.size === 0 ? signIn.error : null
  const formRef = useRef<HTMLFormElement>(null)
  useFocusFirstInvalid(errors, formRef)
  /** The app's sentence for a wrong password, not the server's lower-case one (audit #9). */
  const wrong = banner !== null && toApiError(banner).code === 'invalid_credentials'

  return (
    <AuthPanel title="Sign in to taldro">
      <form
        ref={formRef}
        onSubmit={(e) => {
          e.preventDefault()
          signIn.mutate({ email, password, tokenName, remember }, { onSuccess: onSignedIn })
        }}
        noValidate
      >
        <Stack gap="md">
          {deleted && <Text role="status">{ACCOUNT_DELETED}</Text>}
          <ErrorBanner
            error={banner}
            focusOnShow
            {...(wrong ? { message: SIGN_IN_WRONG } : {})}
          />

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

          <div>
            {/* `PasswordInput`, which adds the eye toggle: this app is used one-handed in bad
                light, and a mistyped password there is the most likely reason a sign-in fails.
                Still a real `<input type="password">` underneath. */}
            <PasswordInput
              id="password"
              name="password"
              label="Password"
              autoComplete="current-password"
              // Mantine's toggle ships with NO accessible name at all, so one is supplied here.
              // Deliberately not the word "password": `getByLabelText(/password/i)` is how the
              // suite (and a screen-reader user scanning by name) finds the FIELD, and a button
              // called "Show password" sitting inside it makes that name ambiguous.
              visibilityToggleButtonProps={{ 'aria-label': 'Reveal what is typed' }}
              required
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              {...fieldError(errors, 'password')}
            />
          </div>

          {/* Hidden, not disabled, and absent rather than explained: a server with no SMTP host
              cannot honour this at all, and `useMailEnabled` answers false while the capability
              query is still in flight, so the link cannot appear and then vanish. Its PLACE is
              kept either way (#336, as the app's `ForgotLinkPlace` in #333): the answer lands
              after the first paint, and a link that pushed the fields and the button below it
              down moved them out from under a click already on its way. The placeholder is the
              same words in the same line, invisible and out of the accessibility tree, so it
              has the link's height and nothing to click. */}
          <Text size="sm" data-testid="forgot-place">
            {mail ? (
              <AnchorLink to="/forgot" size="sm">
                {FORGOT_LINK}
              </AnchorLink>
            ) : (
              <Text component="span" size="sm" aria-hidden style={{ visibility: 'hidden' }}>
                {FORGOT_LINK}
              </Text>
            )}
          </Text>

          <div>
            <TextInput
              id="tokenName"
              name="token_name"
              label="Name for this device"
              type="text"
              maxLength={100}
              value={tokenName}
              onChange={(e) => setTokenName(e.target.value)}
              {...fieldError(errors, 'token_name')}
            />
            <Text size="sm" c="dimmed" mt={4}>
              Shown under Devices, so you can sign this browser out later.
            </Text>
          </div>

          <Checkbox
            label="Stay signed in for 30 days"
            checked={remember}
            onChange={(e) => setRemember(e.target.checked)}
          />

          <PendingButton type="submit" pending={signIn.isPending} fullWidth>
            {signIn.isPending ? 'Signing in…' : 'Sign in'}
          </PendingButton>

          {/* Below the button, so it never moves the fields. Always shown: register itself says
              whether a code is needed, and the first account of an empty server needs none. */}
          <Text size="sm" ta="center">
            {NEW_HERE}{' '}
            <AnchorLink to="/register" size="sm">
              {CREATE_ACCOUNT_LINK}
            </AnchorLink>
          </Text>
        </Stack>
      </form>
    </AuthPanel>
  )
}
