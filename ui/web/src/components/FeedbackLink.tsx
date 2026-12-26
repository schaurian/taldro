import { Anchor, Text } from '@mantine/core'

import { useLegal } from '@/api/useServerInfo'
import { APP_VERSION, FEEDBACK_ADDRESS, feedbackMailto, webPlatform } from '@/lib/feedback'

/**
 * "Help & feedback" on the account page: a `mailto:` that opens the reader's own mail app with
 * the version and the browser already in the draft. Nothing is sent until they send it, and they
 * see and can edit every word first. The address is printed too, for a browser with no mail app.
 *
 * It goes to this server's operator when they named an address (`TALDRO_SUPPORT_EMAIL`), and to
 * the taldro project otherwise, which is who can fix the software.
 */
export function FeedbackLink() {
  const address = useLegal().supportEmail ?? FEEDBACK_ADDRESS
  return (
    <Text size="sm" c="dimmed" ta="center" mt="md">
      <Anchor href={feedbackMailto(APP_VERSION, webPlatform(), address)} size="sm">
        Help &amp; feedback
      </Anchor>{' '}
      · opens your mail app, or write to {address}
    </Text>
  )
}
