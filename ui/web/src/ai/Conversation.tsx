import { Box, Group, Paper, Stack, Text } from '@mantine/core'
import type { ReactNode } from 'react'

import { AnchorLink } from '@/components/links'

import {
  ANSWER_ITEMS_LABEL,
  ASK_EMPTY,
  ASK_THINKING,
  GENERIC_MODEL,
  TURN_TALDRO,
  TURN_YOU,
} from './copy'
import { ProposalCard } from './ProposalCard'
import type { Turn } from './turns'

/**
 * The transcript.
 *
 * **One live region, and it is a `log`.** This app has exactly one `role="status"
 * aria-live="polite"` region -- the toasts -- and `role="alert"` for errors, and the design
 * spec's rule is "never more than one of each, so announcements do not interleave". `log` is the
 * ARIA role for a transcript that grows at the end; it is neither of the two, so
 * `getByRole('status')` and `getByRole('alert')` go on finding exactly what they found before
 * this slice. `aria-live` is written out because not every screen reader honours `log`'s
 * implicit polite value.
 *
 * **The pending line is a turn inside this log**, not a region of its own: it is announced by the
 * region that is already here and is replaced in place by the answer it becomes.
 *
 * **The only links are `turn.items`.** The server has already dropped every id the model invented
 * and every id outside this inventory, so an id in `items` is one the caller may open -- and it
 * is the same list whether the turn was answered a moment ago or read back from a thread, because
 * the API hydrates a stored turn's ids at read time. An id that appears anywhere ELSE -- in the
 * answer's own prose -- is characters and stays characters. A "helpful" regex over the body would
 * link ids the server deliberately did not cite and would turn the chat into an oracle for the
 * existence of other people's things.
 *
 * **A proposal is drawn under its answer** (#460), as a `ProposalCard` keyed by the proposal's id.
 * The card is the one part of the transcript that holds state and makes requests -- and only when
 * somebody presses one of its buttons. It lives here, in the log, and never inside the question
 * box's reach, so Enter there can never confirm.
 *
 * Apart from the card, this component holds no state, makes no request and reads no hook.
 * Everything it knows it was handed.
 */
export function Conversation({
  inv,
  turns,
  pending,
  generic,
}: {
  inv: string
  turns: Turn[]
  pending: boolean
  generic: boolean
}): ReactNode {
  return (
    <Stack
      role="log"
      aria-live="polite"
      aria-label="Conversation"
      gap="md"
      component="div"
      mih={120}
    >
      {turns.length === 0 && !pending ? <Text c="dimmed">{ASK_EMPTY}</Text> : null}

      {turns.map((turn) => (
        <Stack key={turn.id} gap={4}>
          <Group gap="xs" align="baseline">
            <Text size="sm" fw={600}>
              {turn.role === 'you' ? TURN_YOU : TURN_TALDRO}
            </Text>
            {/* Not colour, not an icon: the word, beside the thing it qualifies. `generic` comes
                from the SERVER's capability document and never from a body, so this and the
                account card can never disagree about it. */}
            {turn.role === 'taldro' && generic ? (
              <Text size="xs" c="dimmed">
                {GENERIC_MODEL}
              </Text>
            ) : null}
          </Group>

          {turn.role === 'you' ? (
            <Paper withBorder radius="md" p="sm" bg="var(--taldro-surface-variant)">
              <Text style={{ whiteSpace: 'pre-wrap' }}>{turn.body}</Text>
            </Paper>
          ) : (
            // Characters, not markup. No markdown renderer -- that would be a dependency and an
            // HTML surface for a sentence -- and no `dangerouslySetInnerHTML` anywhere in this
            // app. `pre-wrap` keeps the line breaks the model wrote, in CSS rather than by
            // parsing anything.
            <Text style={{ whiteSpace: 'pre-wrap' }}>{turn.body}</Text>
          )}

          {turn.items.length > 0 ? (
            <Group
              role="group"
              aria-label={ANSWER_ITEMS_LABEL}
              gap="sm"
              wrap="wrap"
              mt={4}
              component="div"
            >
              {turn.items.map((it) => (
                <AnchorLink key={it.id} to="/inv/$inv/items/$id" params={{ inv, id: it.id }}>
                  {it.name}
                </AnchorLink>
              ))}
            </Group>
          ) : null}

          {turn.role === 'taldro' && turn.proposal !== undefined ? (
            <ProposalCard key={turn.proposal.id} inv={inv} proposal={turn.proposal} />
          ) : null}
        </Stack>
      ))}

      {pending ? (
        <Box>
          <Text size="sm" fw={600}>
            {TURN_TALDRO}
          </Text>
          <Text c="dimmed">{ASK_THINKING}</Text>
        </Box>
      ) : null}
    </Stack>
  )
}
