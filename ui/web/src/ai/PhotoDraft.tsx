import { Button, Group, Stack, Text } from '@mantine/core'
import type { ReactNode } from 'react'

import type { ApiError } from '@/api/errors'

import { DRAFTING, DRAFT_ACTION, GENERIC_MODEL, failureLine } from './copy'
import type { AiCounter } from './copy'

/**
 * Everything the create form says about drafting, under the photo picker: the action, what is
 * left of the AI that pays for it, whether the model is a generic one, what is happening now and
 * what went wrong.
 *
 * It owns no state and makes no request. The form owns the mutation, because the form is what
 * the answer changes; this component is what the person reads. That split is also why the
 * failure line is derived from the `ApiError` here rather than passed in as a string -- one
 * function, `failureLine`, decides which of the three sentences it is, and it is unit-tested
 * without a DOM.
 */
export function PhotoDraft({
  onDraft,
  drafting,
  error,
  counter,
  generic,
}: {
  /** `null` while no photo has been chosen: there is nothing to draft from. */
  onDraft: (() => void) | null
  drafting: boolean
  error: ApiError | null
  /** What stands where the taste counter stood: `aiCounter(myAi, 'inventory')`. */
  counter: AiCounter
  generic: boolean
}): ReactNode {
  // "Exhausted" is a refusal this screen can make itself -- the request could only 403 -- and
  // the same sentence is what the server's own 403 produces, through `failureLine`, when the
  // count here is stale because another device spent the last one.
  const exhausted = counter.exhausted
  const line = error !== null ? failureLine(error) : counter.alert

  return (
    <Stack gap="xs" align="flex-start">
      <Group gap="sm" align="center" wrap="wrap">
        <Button
          type="button"
          variant="default"
          disabled={onDraft === null || drafting || exhausted}
          onClick={() => onDraft?.()}
        >
          {DRAFT_ACTION}
        </Button>
        {generic ? (
          <Text size="sm" c="dimmed">
            {GENERIC_MODEL}
          </Text>
        ) : null}
        {counter.text === null ? null : (
          <Text size="sm" c="dimmed">
            {counter.text}
          </Text>
        )}
      </Group>

      {/* `role="status"`, the same slot and the same politeness as the picker's "Resizing the
          photo…" directly above it. The two are never live at once -- the resize has finished
          before the draft is sent -- so the app's one-polite-region rule holds. */}
      {drafting ? (
        <Text size="sm" role="status">
          {DRAFTING}
        </Text>
      ) : null}

      {line === null ? null : (
        <Text size="sm" c="danger" role="alert">
          {line}
        </Text>
      )}
    </Stack>
  )
}
