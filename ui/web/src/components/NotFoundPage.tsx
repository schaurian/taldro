import { Group, Stack, Text, Title } from '@mantine/core'

import { AuthPanel } from './AuthPanel'
import { FeedbackLink } from './FeedbackLink'
import { ButtonLink } from './links'

const BODY =
  'There is nothing at this address. The link may be old, or the address may have a typo in it.'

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
      <Text>{BODY}</Text>
      <Stack gap="xs">
        <ButtonLink to="/" fullWidth>
          Go to taldro
        </ButtonLink>
        <FeedbackLink />
      </Stack>
    </AuthPanel>
  )
}

/**
 * The same page for a URL that matched part of the signed-in tree -- `/account/plan`,
 * `/inv/<id>/nonsense` -- and therefore renders in that layout's `<Outlet />`, inside the shell.
 *
 * In fuzzy `notFoundMode` TanStack renders the not-found at the deepest matched route that has
 * children, using THAT route's `notFoundComponent`; the root's is not consulted, so without this
 * on `appRoute` and `inventoryRoute` the reader got the router's bare "Not Found" inside the nav.
 * A page body rather than `AuthPanel`: the shell already carries the mark and the navigation, and
 * a second full-height frame inside it would read as two apps.
 */
export function ShellNotFoundPage() {
  return (
    <Stack gap="md">
      <Title order={1} tabIndex={-1}>
        Page not found
      </Title>
      <Text>{BODY}</Text>
      <Group>
        <ButtonLink to="/">Go to taldro</ButtonLink>
      </Group>
      <FeedbackLink />
    </Stack>
  )
}
