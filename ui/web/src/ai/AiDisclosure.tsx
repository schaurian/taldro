import { Anchor, Text } from '@mantine/core'
import type { ReactNode } from 'react'

import { useLegal } from '@/api/useServerInfo'

import { AI_DISCLOSURE_LINK, aiDisclosure } from './copy'

/**
 * Who does the AI, in one quiet line beside the control that sends to it (review #5). `generic`
 * is the server's `AiInfo.generic`: on an operator's own endpoint the line neither names nor links
 * Anthropic, because taldro.com's policy does not speak for that server. Android and iOS draw the
 * same line (`AiDisclosure.kt`).
 */
export function AiDisclosure({
  generic,
  testId = 'ai-disclosure',
}: {
  generic: boolean
  testId?: string
}): ReactNode {
  const { aiPrivacyUrl } = useLegal()
  return (
    <Text size="sm" c="dimmed" data-testid={testId}>
      {aiDisclosure(generic)}
      {generic || aiPrivacyUrl === null ? null : (
        <>
          {' '}
          <Anchor href={aiPrivacyUrl} target="_blank" rel="noopener noreferrer" size="sm">
            {AI_DISCLOSURE_LINK}
          </Anchor>
        </>
      )}
    </Text>
  )
}
