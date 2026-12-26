import { Button, Stack, Text } from '@mantine/core'
import type { ReactNode } from 'react'

import type { ApiError } from '@/api/errors'
import { CircleAlert, inline } from '@/components/icons'

import { AiDisclosure } from './AiDisclosure'
import { GENERIC_MODEL, failureLine } from './copy'
import type { AiCounter } from './copy'

/**
 * One AI action, on the block it belongs to, with everything it has to say underneath it.
 *
 * What it replaces (spec, *New item*): an outline button sharing a row with a dimmed counter and
 * a dimmed "generic model" string -- three things of equal visual weight, none of them the
 * action, and three strings in the button's own neighbourhood. Here the button is the one filled
 * control inside the form's four panels, the two notes are one quiet line under it, and the
 * failure keeps the place and the politeness it already had.
 *
 * It owns no state and makes no request: the form owns the mutation, because the form is what
 * the answer changes. That split is why the failure line is derived from the `ApiError` here --
 * `failureLine` decides which sentence it is and is unit-tested without a DOM.
 */
export function AiAction({
  label,
  onRun,
  running,
  runningLabel,
  error,
  counter,
  generic,
  disclosureLink,
  testId,
  lineFor = failureLine,
}: {
  label: string
  /** `null` while there is nothing to run on -- no photo has been chosen yet. */
  onRun: (() => void) | null
  running: boolean
  runningLabel: string
  error: ApiError | null
  counter: AiCounter
  generic: boolean
  /** The operator's AI section, for the disclosure line under the action (`AiDisclosure`). */
  disclosureLink: string | null
  testId: string
  /**
   * How THIS surface words a failure. The default is the draft's line, because the draft is
   * what this component was written for; the find passes `findFailureLine`, whose only
   * difference is the sentence it falls through to -- "No draft this time" under a find is a
   * line about the wrong thing.
   */
  lineFor?: (error: ApiError) => string
}): ReactNode {
  // A refusal this screen can make itself: with the count at zero the request could only 403,
  // and the same sentence is what the server's own 403 produces through `failureLine` when the
  // count here is stale because another device spent the last one.
  const disabled = onRun === null || running || counter.exhausted
  const line = error !== null ? lineFor(error) : counter.alert
  const notes = [counter.text, generic ? GENERIC_MODEL : null].filter((s) => s !== null)

  return (
    <Stack gap={6}>
      {/*
        `aria-live` on the action itself rather than a second `<Text role="status">` beside it:
        the label IS the progress, and this app allows one polite region per screen -- the
        picker's "Resizing the photo…" directly above owns `role="status"`, and the resize has
        finished before a draft is ever sent. `role="status"` here would have replaced the
        button's own role, which is the one thing a person tabbing the form needs it to keep.
      */}
      <Button
        type="button"
        variant="filled"
        fullWidth
        size="md"
        data-testid={testId}
        disabled={disabled}
        aria-live="polite"
        onClick={() => onRun?.()}
      >
        {running ? runningLabel : label}
      </Button>
      {notes.length === 0 ? null : (
        <Text size="sm" c="dimmed" data-testid={`${testId}-notes`}>
          {notes.join(' · ')}
        </Text>
      )}
      {line === null ? null : (
        <Text size="sm" c="danger" role="alert">
          <CircleAlert style={inline} />
          {line}
        </Text>
      )}
      <AiDisclosure generic={generic} link={disclosureLink} testId={`${testId}-disclosure`} />
    </Stack>
  )
}
