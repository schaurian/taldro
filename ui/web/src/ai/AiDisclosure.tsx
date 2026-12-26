import { Anchor, Text } from '@mantine/core'
import type { ReactNode } from 'react'

import { AI_DISCLOSURE_LINK, aiDisclosure } from './copy'

/**
 * Who does the AI, in one quiet line beside the control that sends to it (review #5). `generic`
 * is the server's `AiInfo.generic`: on an operator's own endpoint the line neither names nor links
 * Anthropic, because taldro.com's policy does not speak for that server. Android and iOS draw the
 * same line (`AiDisclosure.kt`).
 */
export function AiDisclosure({
  generic,
  link,
  testId = 'ai-disclosure',
}: {
  generic: boolean
  /**
   * The operator's AI section (`useLegal().aiPrivacyUrl`); `null` draws no link -- never
   * taldro.com's, which speaks for taldro.com's servers only.
   */
  link: string | null
  testId?: string
}): ReactNode {
  return (
    <Text size="sm" c="dimmed" data-testid={testId}>
      {aiDisclosure(generic)}
      {generic || link === null ? null : (
        <>
          {' '}
          <Anchor href={link} target="_blank" rel="noopener noreferrer" size="sm">
            {AI_DISCLOSURE_LINK}
          </Anchor>
        </>
      )}
    </Text>
  )
}
