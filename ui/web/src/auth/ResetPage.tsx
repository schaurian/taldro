import { Button, PasswordInput, Stack, Text } from '@mantine/core'
import type { ReactNode } from 'react'
import { useState } from 'react'

import { toApiError } from '@/api/errors'
import { AuthPanel } from '@/components/AuthPanel'
import { ErrorBanner } from '@/components/ErrorBanner'
import { codeError, fieldError, useFieldErrors } from '@/components/FieldErrors'
import { AnchorLink } from '@/components/links'
import { CircleAlert, inline } from '@/components/icons'

import {
  ASK_AGAIN_RESET,
  LINK_MISSING,
  NEW_PASSWORD_LABEL,
  PASSWORD_MISMATCH,
  PASSWORD_RULE,
  REPEAT_PASSWORD_LABEL,
  RESET_DONE,
  RESET_SUBMIT,
  RESET_SUBMIT_BUSY,
  RESET_TITLE,
  SIGN_IN,
  linkFailure,
} from './copy'
import { useLinkToken } from './linkToken'
import { useReset } from './useMail'
import { useSignOut } from './useSession'

/**
 * `/reset?token=…`, the page the reset mail opens.
 *
 * Three things are load-bearing here and none of them is the form:
 *
 * 1. The token is captured on the first render and taken out of the URL (`useLinkToken`), so a
 *    single-use secret is not left in the address bar, the history or a paste.
 * 2. A successful reset revokes EVERY token of the account, so this browser's sealed cookie -- if
 *    it had one -- now names a bearer the API has forgotten. `useSignOut` is the only thing that
 *    clears that cookie, and `ui/server`'s logout handler clears it whatever the API answers, so
 *    the 401 a signed-out browser gets back is the expected answer rather than a failure. It is
 *    called unconditionally: a `GET /me` probe to decide would cost the same request and answer
 *    401 too.
 * 3. The two 410s are different instructions, so `linkFailure` tells them apart rather than
 *    printing whichever words the API chose.
 */
export function ResetPage({ token: raw }: { token: string | undefined }): ReactNode {
  const token = useLinkToken(raw)
  const reset = useReset()
  const signOut = useSignOut()
  const [next, setNext] = useState('')
  const [confirm, setConfirm] = useState('')
  const [mismatch, setMismatch] = useState(false)
  // The success screen is owned by this page rather than read off `reset.isSuccess`, because the
  // sign-out that follows a successful reset calls `queryClient.clear()`, which empties the
  // mutation cache with everything else -- and a success state read from the mutation would blink
  // back to the form underneath the reader.
  const [done, setDone] = useState(false)

  const errors = useFieldErrors(reset.error)
  const err = reset.error === null ? null : toApiError(reset.error)
  const ours = err === null || errors.size > 0 ? null : linkFailure(err)
  // `linkFailure` always answers, so the banner is only for a failure with field errors on it --
  // which is none. It stays wired so a future code with no sentence still shows its request id.
  const banner = err !== null && ours === null && errors.size === 0 ? err : null
  const expired = err?.code === 'gone' || err?.code === 'not_found'

  if (token === undefined) {
    return (
      <AuthPanel title={RESET_TITLE}>
        <Stack gap="md">
          <Text>{LINK_MISSING}</Text>
          <Text size="sm">
            <AnchorLink to="/forgot" size="sm">
              {ASK_AGAIN_RESET}
            </AnchorLink>
          </Text>
        </Stack>
      </AuthPanel>
    )
  }

  if (done) {
    return (
      <AuthPanel title={RESET_TITLE}>
        <Stack gap="md">
          <Text role="status">{RESET_DONE}</Text>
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
    <AuthPanel title={RESET_TITLE}>
      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          if (next !== confirm) {
            // Local only: the API has no confirmation field, so a mismatch must not produce a
            // request at all. Same rule and same sentence as the account page.
            setMismatch(true)
            return
          }
          setMismatch(false)
          reset.mutate(
            { token, newPassword: next },
            {
              onSuccess: () => {
                setNext('')
                setConfirm('')
                setDone(true)
                // See the note above: the cookie, if there is one, is now stale. `onSettled` is
                // not needed -- nothing here waits for the answer.
                signOut.mutate()
              },
            },
          )
        }}
      >
        <Stack gap="md">
          <ErrorBanner error={banner} />
          {ours === null ? null : (
            <Stack gap={4}>
              <Text size="sm" c="danger" role="alert">
                <CircleAlert style={inline} />
                {ours}
              </Text>
              {expired ? (
                <Text size="sm">
                  <AnchorLink to="/forgot" size="sm">
                    {ASK_AGAIN_RESET}
                  </AnchorLink>
                </Text>
              ) : null}
            </Stack>
          )}

          <div>
            <PasswordInput
              id="newPassword"
              label={NEW_PASSWORD_LABEL}
              autoComplete="new-password"
              // See `SignInPage`: never the word "password" in a control's own name, so the two
              // fields on this screen keep unambiguous ones.
              visibilityToggleButtonProps={{ 'aria-label': 'Reveal what is typed' }}
              required
              minLength={8}
              maxLength={128}
              value={next}
              onChange={(e) => setNext(e.target.value)}
              {...fieldError(errors, 'new_password')}
            />
            <Text size="sm" c="dimmed" mt={4}>
              {PASSWORD_RULE}
            </Text>
          </div>

          <div>
            <PasswordInput
              id="confirmPassword"
              label={REPEAT_PASSWORD_LABEL}
              autoComplete="new-password"
              visibilityToggleButtonProps={{ 'aria-label': 'Reveal what is typed' }}
              required
              value={confirm}
              onChange={(e) => setConfirm(e.target.value)}
              {...codeError(mismatch, PASSWORD_MISMATCH)}
            />
          </div>

          <Button type="submit" disabled={reset.isPending} loading={reset.isPending} fullWidth>
            {reset.isPending ? RESET_SUBMIT_BUSY : RESET_SUBMIT}
          </Button>
        </Stack>
      </form>
    </AuthPanel>
  )
}
