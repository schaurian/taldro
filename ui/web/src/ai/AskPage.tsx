import { Button, Group, Stack, Text, Textarea, Title } from '@mantine/core'
import { useNavigate } from '@tanstack/react-router'
import { useRef, useState } from 'react'
import type { ReactNode } from 'react'

import { useAi } from '@/api/useServerInfo'
import { AnchorLink } from '@/components/links'
import { CircleAlert, inline } from '@/plan/icons'

import { AiDisclosure } from './AiDisclosure'
import { Conversation } from './Conversation'
import { ThreadList } from './ThreadList'
import {
  ASK_LABEL,
  ASK_HEADING,
  ASK_PLACEHOLDER,
  ASK_SEND,
  ASK_SENDING,
  NEW_CONVERSATION,
  aiCounter,
  askFailureLine,
} from './copy'
import { questionTurn, turnOfAnswer, turnsOfThread } from './turns'
import type { Turn } from './turns'
import { useAiConsent } from './consent'
import { useAskTaldro, useMyAi, useThread } from './useAi'

/**
 * "Ask taldro": a typed question about one inventory, answered from the things in it.
 *
 * **Typing only.** There is no microphone and no spoken answer on the web in this release, and
 * no string on this screen mentions either. The browser's speech recognition sends audio to a
 * third-party service in one browser and does not exist in another, under a privacy sentence
 * that tells the person nothing leaves their machine; Android gets voice because it can genuinely
 * keep the audio on the device, and this client makes no promise it cannot keep.
 *
 * **Nothing of a conversation is written to page storage.** A thread is server state. It lives in
 * the URL and in react-query's in-memory cache, and nowhere else.
 *
 * **Viewer is enough.** Asking where something is, is reading, so there is no `caps` gate here --
 * `ai.ask` is the only guard, exactly as `AiSettings` guards on `ai.drafts`.
 */
export function AskPage({ inv, threadId }: { inv: string; threadId: string | null }): ReactNode {
  const ai = useAi()
  const navigate = useNavigate()
  const box = useRef<HTMLTextAreaElement>(null)

  const [typed, setTyped] = useState('')
  const [turns, setTurns] = useState<Turn[]>([])
  const [seq, setSeq] = useState(0)
  // Which conversation the turns on screen belong to. It is set BOTH when one is read back and
  // when one is created by an answer, which is what stops the fetch that follows the navigation
  // from replacing the turns already on screen.
  const [shown, setShown] = useState<string | null>(null)

  const stored = useThread(inv, threadId)
  // With the inventory: a question is charged to the plan covering THIS inventory (#186).
  const mine = useMyAi(ai.ask, inv)
  const asking = useAskTaldro(inv)
  const consent = useAiConsent()

  // Adjusting state while rendering, the way `ListPage` already syncs its search box with the
  // URL: cheaper than an effect and impossible to observe half-applied.
  if (stored.data !== undefined && stored.data.id !== shown) {
    setShown(stored.data.id)
    setTurns(turnsOfThread(stored.data))
  }

  if (!ai.ask) return null

  const question = typed.trim()

  const send = async () => {
    if (question === '' || asking.isPending) return
    // The permission first (App Store 5.1.2(i)): on Not now the question stays in the box, unsent.
    if (!(await consent.ask('ask'))) return
    const n = seq + 1
    setSeq(n)
    setTurns((t) => [...t, questionTurn(n, question)])
    asking.mutate(threadId === null ? { question } : { question, thread_id: threadId }, {
      onSuccess: (answer) => {
        setTurns((t) => [...t, turnOfAnswer(n, answer)])
        setTyped('')
        // This conversation is already on screen, so the fetch the navigation triggers must not
        // overwrite it.
        setShown(answer.thread_id)
        if (threadId === null) {
          void navigate({
            to: '/inv/$inv/ask/$threadId',
            params: { inv, threadId: answer.thread_id },
            replace: true,
          })
        }
      },
      // The question is NOT cleared on failure: the words stay in the box so trying again is
      // one click and not one retyping.
      onSettled: () => box.current?.focus(),
    })
  }

  const counter = aiCounter(mine.data, 'inventory')

  return (
    <Stack gap="md">
      {consent.dialog}
      <Group justify="space-between" align="center" wrap="wrap">
        <Title order={1} tabIndex={-1}>
          {ASK_HEADING}
        </Title>
        {threadId === null ? null : (
          <AnchorLink to="/inv/$inv/ask" params={{ inv }}>
            {NEW_CONVERSATION}
          </AnchorLink>
        )}
      </Group>

      <Conversation inv={inv} turns={turns} pending={asking.isPending} generic={ai.generic} />

      <Textarea
        ref={box}
        label={ASK_LABEL}
        placeholder={ASK_PLACEHOLDER}
        value={typed}
        onChange={(e) => setTyped(e.currentTarget.value)}
        onKeyDown={(e) => {
          // Enter sends, Shift+Enter is a new line: the convention of every chat anybody has
          // used, and the textarea is still a textarea for the paragraph somebody pastes in.
          if (e.key === 'Enter' && !e.shiftKey) {
            e.preventDefault()
            void send()
          }
        }}
        autosize
        minRows={2}
        maxRows={8}
        autoFocus
      />

      {asking.isError ? (
        <Text c="danger" role="alert">
          <CircleAlert style={inline} />
          {askFailureLine(asking.error)}
        </Text>
      ) : null}

      <Group gap="md" align="center" wrap="wrap">
        <Button
          type="button"
          onClick={() => void send()}
          disabled={question === '' || asking.isPending}
        >
          {asking.isPending ? ASK_SENDING : ASK_SEND}
        </Button>
        {/* What stands where the taste counter stood: the covering plan's count, the date more
            arrive when it is spent, or the taste. `null` is "no counter", never "none left". */}
        {counter.text === null ? null : (
          <Text size="sm" c="dimmed">
            {counter.text}
          </Text>
        )}
      </Group>
      <AiDisclosure generic={ai.generic} testId="ask.disclosure" />

      <ThreadList inv={inv} openId={threadId} />
    </Stack>
  )
}
