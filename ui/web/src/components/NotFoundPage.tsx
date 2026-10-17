import { Stack, Text } from '@mantine/core'

import { AuthPanel } from './AuthPanel'
import { FeedbackLink } from './FeedbackLink'
import { ButtonLink } from './links'

/**
 * What a URL that matches no route shows: the root route's `notFoundComponent`, in place of
 * TanStack Router's bare "Not Found".
 *
 * It renders inside `App`, so the providers are there and Mantine is safe (unlike `ErrorPage`,
 * which can render with none). The frame is `AuthPanel`'s -- the mark, one panel, the legal links --
 * because a reader can land here signed in or not, and that frame needs no session. One way on
 * (home, which sends a signed-out reader to sign in) and one way to tell us about a broken link.
 */
export function NotFoundPage() {
  return (
    <AuthPanel title="Page not found">
      <Text>
        There is nothing at this address. The link may be old, or the address may have a typo in it.
      </Text>
      <Stack gap="xs">
        <ButtonLink to="/" fullWidth>
          Go to taldro
        </ButtonLink>
        <FeedbackLink />
      </Stack>
    </AuthPanel>
  )
}
