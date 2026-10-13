import { Anchor, Group } from '@mantine/core'

/**
 * Where the operator's legal notice and privacy policy live: on the marketing site, not in this
 * app, so they stay readable without an account and are indexed there rather than here (the UI
 * host answers `/robots.txt` with `Disallow: /`).
 *
 * The web UI is English-only (no i18n), so it links the English privacy page rather than
 * `/datenschutz`. The Impressum has one URL in both languages.
 */
export const IMPRESSUM_URL = 'https://taldro.com/impressum'
export const PRIVACY_URL = 'https://taldro.com/privacy'

/**
 * The two links every signed-out screen and the account page carry. A plain `<a>` to another
 * origin, not a router link, opened in a new tab so a half-filled form is not lost.
 */
export function LegalLinks() {
  return (
    <Group component="nav" aria-label="Legal" gap="md" justify="center" mt="md">
      <Anchor href={IMPRESSUM_URL} target="_blank" rel="noopener noreferrer" size="sm" c="dimmed">
        Impressum
      </Anchor>
      <Anchor href={PRIVACY_URL} target="_blank" rel="noopener noreferrer" size="sm" c="dimmed">
        Privacy
      </Anchor>
    </Group>
  )
}
