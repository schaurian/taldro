import { Stack, Text } from '@mantine/core'
import type { ReactNode } from 'react'
import { useEffect, useRef } from 'react'

import { toApiError } from '@/api/errors'
import { AuthPanel } from '@/components/AuthPanel'
import { AnchorLink } from '@/components/links'
import { CircleAlert, inline } from '@/components/icons'

import {
  ASK_AGAIN_VERIFY,
  CONTINUE,
  LINK_MISSING,
  VERIFY_DONE,
  VERIFY_DONE_TITLE,
  VERIFY_TITLE,
  VERIFY_WORKING,
  linkFailure,
} from './copy'
import { useLinkToken } from './linkToken'
import { useVerify } from './useMail'

/**
 * `/verify?token=…` -- the page BOTH the verification mail and the email-change mail open
 * (`api/src/mail/link.rs`: `Kind::Verify` and `Kind::EmailChange` build the same path, because the
 * token itself carries the new address and the page only posts the token).
 *
 * It fires on mount, exactly once. The token is single use, and `main.tsx` renders the app inside
 * `<StrictMode>`, which mounts an effect, cleans it up and mounts it again on the SAME instance --
 * so the ref below survives into the second run and skips it. Without it, development would spend
 * the link on the first run and show `410 token_used` from the second, which is the most
 * confusing failure this feature could produce: a link that worked, reported as broken.
 *
 * Signed in or not makes no difference: the route hangs off the root with the other signed-out
 * screens, the call is anonymous, and `useVerify` drops the cached session so a signed-in tab
 * stops showing the banner. The one link goes to `/`, whose guard sends a signed-out reader to
 * the sign-in form and lets a signed-in one through.
 */
export function VerifyPage({ token: raw }: { token: string | undefined }): ReactNode {
  const token = useLinkToken(raw)
  const verify = useVerify()
  const sent = useRef(false)
  const mutate = verify.mutate

  useEffect(() => {
    if (token === undefined || sent.current) return
    sent.current = true
    mutate(token)
  }, [token, mutate])

  if (token === undefined) {
    return (
      <AuthPanel title={VERIFY_TITLE}>
        <Stack gap="md">
          <Text>{LINK_MISSING}</Text>
          <Text size="sm">
            <AnchorLink to="/" size="sm">
              {CONTINUE}
            </AnchorLink>
          </Text>
        </Stack>
      </AuthPanel>
    )
  }

  if (verify.isError) {
    const e = toApiError(verify.error)
    return (
      <AuthPanel title={VERIFY_TITLE}>
        <Stack gap="md">
          <Text c="danger" role="alert">
            <CircleAlert style={inline} />
            {linkFailure(e)}
          </Text>
          <Text size="sm" c="dimmed">
            {ASK_AGAIN_VERIFY}
          </Text>
          <Text size="sm">
            <AnchorLink to="/" size="sm">
              {CONTINUE}
            </AnchorLink>
          </Text>
        </Stack>
      </AuthPanel>
    )
  }

  if (verify.isSuccess) {
    return (
      <AuthPanel title={VERIFY_DONE_TITLE}>
        <Stack gap="md">
          <Text role="status">{VERIFY_DONE}</Text>
          <Text size="sm">
            <AnchorLink to="/" size="sm">
              {CONTINUE}
            </AnchorLink>
          </Text>
        </Stack>
      </AuthPanel>
    )
  }

  return (
    <AuthPanel title={VERIFY_TITLE}>
      <Text role="status">{VERIFY_WORKING}</Text>
    </AuthPanel>
  )
}
