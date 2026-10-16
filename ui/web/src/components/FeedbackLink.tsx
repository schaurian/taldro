import { Anchor, Text } from '@mantine/core'

import { APP_VERSION, FEEDBACK_ADDRESS, feedbackMailto, webPlatform } from '@/lib/feedback'

/**
 * "Help & feedback" on the account page: a `mailto:` that opens the reader's own mail app with
 * the version and the browser already in the draft. Nothing is sent until they send it, and they
 * see and can edit every word first. The address is printed too, for a browser with no mail app.
 */
export function FeedbackLink() {
  return (
    <Text size="sm" c="dimmed" ta="center" mt="md">
      <Anchor href={feedbackMailto(APP_VERSION, webPlatform())} size="sm">
        Help &amp; feedback
      </Anchor>{' '}
      · opens your mail app, or write to {FEEDBACK_ADDRESS}
    </Text>
  )
}
