import { Group, Paper, Stack, Switch, Text, Title } from '@mantine/core'
import type { ReactNode } from 'react'

import { useAi } from '@/api/useServerInfo'

import { useSetAiConsent } from './consent'
import {
  AI_CARD_TITLE,
  AI_CONSENT_LABEL,
  AUTO_DRAFT_LABEL,
  GENERIC_MODEL,
  aiCounter,
  privacyCopy,
} from './copy'
import { useAutoDraft } from './prefs'
import { useMyAi } from './useAi'

/**
 * Everything about AI that belongs to the account rather than to an inventory: the switch, what
 * is left of the AI it may use, and what actually leaves this machine when a photo is drafted.
 *
 * It takes no props. The capability, the allowance and the preference are three different
 * sources and the account page has no business knowing any of them; its job is to say where
 * this card sits. On a server with no provider the whole card is `null` -- not a disabled
 * switch, not an explanation of a feature that is not installed -- which is the "AI is
 * invisible when no provider is configured" rule at its most visible surface.
 */
export function AiSettings(): ReactNode {
  const ai = useAi()
  const [autoDraft, setAutoDraft] = useAutoDraft()
  const mine = useMyAi(ai.drafts || ai.ask)
  const setConsent = useSetAiConsent()

  // The card is about AI on this account, and since slice 2 its counter is the allowance a
  // QUESTION spends too. A server that answers questions and drafts nothing still has an
  // allowance to show and a provider to name.
  if (!ai.drafts && !ai.ask) return null

  // Without an inventory: the account's strongest plan, or its taste.
  const counter = aiCounter(mine.data, 'account')

  return (
    <Paper withBorder radius="lg" p="md" bg="var(--taldro-surface)">
      <Stack gap="sm">
        <Group gap="sm" align="center" wrap="wrap">
          <Title order={2} fz="lg">
            {AI_CARD_TITLE}
          </Title>
          {/* Not colour, not an icon: the word, beside the heading it qualifies. `generic` comes
              from the SERVER's capability document and never from a draft body -- one source,
              so this card and the create form can never disagree about it. */}
          {ai.generic ? (
            <Text size="sm" c="dimmed">
              {GENERIC_MODEL}
            </Text>
          ) : null}
        </Group>

        {/* The permission to send anything to the provider (App Store 5.1.2(i)): the same thing
            the dialog asks, given or taken back here. Off is every AI route answering 403, so it
            is drawn only once `GET /me/ai` has said which it is -- never a guessed "off". */}
        {mine.data === undefined ? null : (
          <Switch
            checked={(mine.data.ai_consent_at ?? null) !== null}
            disabled={setConsent.isPending}
            onChange={(e) => setConsent.mutate(e.currentTarget.checked)}
            label={AI_CONSENT_LABEL}
          />
        )}

        {/* The switch is about photographs and only about photographs, so it belongs to
            `drafts` alone -- an ask-only server has nothing for it to turn on. */}
        {ai.drafts ? (
          <Switch
            checked={autoDraft}
            onChange={(e) => setAutoDraft(e.currentTarget.checked)}
            label={AUTO_DRAFT_LABEL}
          />
        ) : null}

        {/* `null` is "no counter" -- an `all` server, or an address the operator exempted -- and
            is not zero. A line reading "0 AI actions left" to somebody with unlimited use
            would be worse than no line. */}
        {counter.text === null ? null : (
          <Text size="sm" c="dimmed">
            {counter.text}
          </Text>
        )}

        <Text size="sm" c="dimmed">
          {privacyCopy(ai.generic)}
        </Text>
      </Stack>
    </Paper>
  )
}
