import { Anchor, Group } from '@mantine/core'

/**
 * Where the privacy policy lives: on the marketing site, not in this app, so it stays readable
 * without an account and is indexed there rather than here (the UI host answers `/robots.txt`
 * with `Disallow: /`).
 *
 * The web UI is English-only (no i18n), so it links the English privacy page rather than
 * `/datenschutz`.
 */
export const PRIVACY_URL = 'https://taldro.com/privacy'

/**
 * The link every signed-out screen and the account page carry. A plain `<a>` to another
 * origin, not a router link, opened in a new tab so a half-filled form is not lost.
 */
export function LegalLinks() {
  return (
    <Group component="nav" aria-label="Legal" gap="md" justify="center" mt="md">
      <Anchor href={PRIVACY_URL} target="_blank" rel="noopener noreferrer" size="sm" c="dimmed">
        Privacy
      </Anchor>
    </Group>
  )
}
