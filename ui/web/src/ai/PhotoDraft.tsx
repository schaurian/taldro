import { Button, Group, Stack, Text } from '@mantine/core'
import type { ReactNode } from 'react'

import type { ApiError } from '@/api/errors'

import {
  ALLOWANCE_USED,
  DRAFTING,
  DRAFT_ACTION,
  GENERIC_MODEL,
  aiActionsLeft,
  failureLine,
} from './copy'

/**
 * Everything the create form says about drafting, under the photo picker: the action, how many
 * free drafts are left, whether the model is a generic one, what is happening now and what went
 * wrong.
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
  remaining,
  generic,
}: {
  /** `null` while no photo has been chosen: there is nothing to draft from. */
  onDraft: (() => void) | null
  drafting: boolean
  error: ApiError | null
  /** `MyAi.taste_remaining`: `null` is "no counter", never "none left". */
  remaining: number | null
  generic: boolean
}): ReactNode {
  // Zero is a refusal this screen can make itself. The request could only come back 403
  // `ai_allowance_used`, so making it would spend a round trip to be told what is already known
  // -- and the same sentence is what the server's own 403 produces, through `failureLine`, when
  // the count here is stale because another device spent the last one.
  const exhausted = remaining === 0
  const line = error !== null ? failureLine(error) : exhausted ? ALLOWANCE_USED : null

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
        {remaining === null ? null : (
          <Text size="sm" c="dimmed">
            {aiActionsLeft(remaining)}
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
