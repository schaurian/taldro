import { Anchor, Group } from '@mantine/core'

import { useLegal } from '@/api/useServerInfo'

/**
 * The link every signed-out screen and the account page carry: THIS server's privacy policy, as
 * its operator configured it (`TALDRO_PRIVACY_URL`, read back through `GET /server`). The hosted
 * instance names taldro.com's; a self-hosted one names its own, or nothing -- taldro.com's policy
 * does not speak for somebody else's server. A plain `<a>` to another origin, not a router link,
 * opened in a new tab so a half-filled form is not lost.
 */
export function LegalLinks() {
  const { privacyUrl } = useLegal()
  if (privacyUrl === null) return null
  return (
    <Group component="nav" aria-label="Legal" gap="md" justify="center" mt="md">
      <Anchor href={privacyUrl} target="_blank" rel="noopener noreferrer" size="sm" c="dimmed">
        Privacy
      </Anchor>
    </Group>
  )
}
