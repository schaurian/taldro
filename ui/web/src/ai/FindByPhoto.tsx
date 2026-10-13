import { Button, Card, Group, Stack, Text, Title } from '@mantine/core'
import type { ReactNode } from 'react'
import { useState } from 'react'

import type { AiDraft, FindCandidate, ImageInfo, ImageWrite, PathEntry } from '@/api/types'
import { EmptyState } from '@/components/EmptyState'
import { ImagePicker } from '@/components/ImagePicker'
import { ItemNumberLine } from '@/components/ItemNumber'
import { AnchorLink } from '@/components/links'
import { Photo } from '@/components/Photo'
import { FIND_PHOTO_ALT } from '@/components/photoAlt'
import { offersPlanLink, planRefusalLine } from '@/plan/copy'
import { PlanNotice } from '@/plan/PlanNotice'

import { AiAction } from './AiAction'
import {
  FIND_AGAIN,
  FIND_CREATE,
  FIND_LIST_LABEL,
  FIND_NOT_IT,
  FIND_OPTION,
  FIND_TITLE,
  FIND_WORKING,
  findFailureLine,
} from './copy'
import type { AiCounter } from './copy'
import { findState } from './findState'
import { handPhoto } from './photoHandoff'
import { useAiConsent } from './consent'
import { useFindByPhoto } from './useAi'

/**
 * The 64px square a row's photo sits in. `Photo` writes width=256 height=256, and a 256px square
 * beside two lines of text is a row as tall as a phone screen. A plain `div` rather than a
 * Mantine `Box`, because there is nothing here for a style prop to do.
 *
 * Exported because the lookup screen's own hit row uses it too: one square, one size, one place
 * to change it.
 */
export function Box64({ children }: { children: ReactNode }) {
  return <div style={{ width: 64, flex: '0 0 auto' }}>{children}</div>
}

/**
 * One result row: the photo, the name as a link, the number, and one quiet line saying where it
 * is. The row the lookup screen already drew for a cross-inventory match, extracted so that a
 * candidate and a match are the SAME row rather than two rows that look alike today.
 *
 * The `score` is deliberately not here. It ranks within one answer and means nothing between
 * two (the contract says so), so a percentage beside a name would be a number nobody can act on
 * and a promise the next answer breaks.
 */
export function CandidateRow({
  inv,
  id,
  name,
  number,
  image,
  where,
}: {
  inv: string
  id: string
  name: string
  number: string | null | undefined
  image: ImageInfo | null
  /** Where the thing is: an ancestor trail, or the inventory a cross-inventory match is in. */
  where: ReactNode
}) {
  return (
    <Card component="li" withBorder radius="md" padding="sm" bg="var(--taldro-surface)">
      <Group gap="md" wrap="nowrap" align="center">
        <Box64>
          <Photo image={image} alt={name} size="thumb" />
        </Box64>
        <Stack gap={2} style={{ flex: '1 1 12rem', minWidth: 0 }}>
          <AnchorLink to="/inv/$inv/items/$id" params={{ inv, id }} fw={600}>
            {name}
          </AnchorLink>
          <ItemNumberLine number={number} />
          {where === null ? null : (
            <Text size="sm" c="dimmed">
              {where}
            </Text>
          )}
        </Stack>
      </Group>
    </Card>
  )
}

/** The ancestor trail as one line: "in Garage › Shelf B". Nothing at the top level. */
function trail(path: readonly PathEntry[]): ReactNode {
  if (path.length === 0) return null
  return `in ${path.map((p) => p.name).join(' › ')}`
}

/**
 * **AI photo**: a photograph of the thing in your hand, matched against this inventory.
 *
 * It owns the photo, the call and which of the three answers is on screen; the page owns the
 * navigation, because the page is what knows where the create form is. `onCreate` is handed the
 * draft that came back WITH the answer and makes no request of its own -- one provider call per
 * find, already paid for (MF9).
 */
export function FindByPhoto({
  inv,
  canWrite,
  generic,
  counter,
  onCreate,
}: {
  inv: string
  canWrite: boolean
  generic: boolean
  counter: AiCounter
  /** Given the draft that came back; the page navigates. Never makes a request. */
  onCreate: (draft: AiDraft) => void
}): ReactNode {
  const [photo, setPhoto] = useState<ImageWrite | null>(null)
  const [showOthers, setShowOthers] = useState(false)
  const find = useFindByPhoto(inv)
  const consent = useAiConsent()
  const answer = find.data
  const state = answer === undefined ? null : findState(answer)
  /**
   * A plan's refusal is an explanation, not a failure: the plan's own sentence and the way to
   * the plan, where the action is (#186, and `ErrorBanner`'s rule). Everything else -- the
   * provider, a timeout, an offline browser, and the `501` this route answers until PR F2
   * lands -- is one line in the action's own slot.
   */
  const plan = find.error === null ? null : planRefusalLine(find.error, 'ai')

  const run = async () => {
    if (photo === null) return
    // The permission first (App Store 5.1.2(i)): on Not now the photo stays here and goes nowhere.
    if (!(await consent.ask('find'))) return
    // A previous failure's line belongs to a previous attempt, and so does a previous answer.
    find.reset()
    setShowOthers(false)
    find.mutate(photo)
  }

  return (
    <Stack gap="sm" data-testid="find.surface">
      {consent.dialog}
      <ImagePicker
        alt={FIND_PHOTO_ALT}
        framed={false}
        current={null}
        value={photo}
        note={null}
        onPicked={(w) => {
          setPhoto(w)
          find.reset()
          setShowOthers(false)
        }}
        onRemoved={() => {
          setPhoto(null)
          find.reset()
        }}
        disabled={find.isPending}
      />

      <AiAction
        label={FIND_OPTION}
        onRun={photo === null ? null : () => void run()}
        running={find.isPending}
        runningLabel={FIND_WORKING}
        // The plan's refusal is drawn below, in the plan's own words; handing it here too
        // would say it twice in two voices.
        error={plan === null ? find.error : null}
        counter={counter}
        generic={generic}
        testId="find.aiAction"
        lineFor={findFailureLine}
      />
      {plan === null ? null : (
        <PlanNotice
          line={plan}
          link={find.error !== null && offersPlanLink(find.error)}
          requestId={find.error?.requestId ?? null}
        />
      )}

      {state === null || answer === undefined ? null : (
        <Stack gap="sm" data-testid="find.answer">
          <Title order={2} fz="lg">
            {FIND_TITLE}
          </Title>

          {state.kind === 'sure' ? (
            <>
              <Title order={3} fz="md">
                {state.heading}
              </Title>
              <Stack component="ul" gap="sm" p={0} style={{ listStyle: 'none' }}>
                <Candidate inv={inv} candidate={state.best} />
              </Stack>
              {state.others.length === 0 ? null : (
                <>
                  <Group>
                    <Button
                      type="button"
                      variant="subtle"
                      size="compact-md"
                      aria-expanded={showOthers}
                      onClick={() => setShowOthers((o) => !o)}
                    >
                      {FIND_NOT_IT}
                    </Button>
                  </Group>
                  {/* Rendered only when it is open, rather than collapsed with `Collapse`: a
                      panel that is merely 0px high is still read out, still tabbable and still
                      found by every test that looks for a name -- which is the opposite of
                      "one answer, and the rest out of the way". */}
                  {showOthers ? (
                    <Stack
                      component="ul"
                      gap="sm"
                      p={0}
                      style={{ listStyle: 'none' }}
                      aria-label={FIND_LIST_LABEL}
                    >
                      {state.others.map((c) => (
                        <Candidate key={c.id} inv={inv} candidate={c} />
                      ))}
                    </Stack>
                  ) : null}
                </>
              )}
            </>
          ) : state.kind === 'maybe' ? (
            <>
              <Title order={3} fz="md">
                {state.heading}
              </Title>
              {state.note === null ? null : (
                <Text size="sm" c="dimmed">
                  {state.note}
                </Text>
              )}
              <Stack
                component="ul"
                gap="sm"
                p={0}
                style={{ listStyle: 'none' }}
                aria-label={FIND_LIST_LABEL}
              >
                {state.candidates.map((c) => (
                  <Candidate key={c.id} inv={inv} candidate={c} />
                ))}
              </Stack>
            </>
          ) : (
            <EmptyState title={state.heading} body={state.body} />
          )}

          {/* The way forward, in EVERY state (Decided question 4). An item this inventory does
              not hold still scores near the nearest thing it does, so "could be one of these"
              is often the honest way of saying "none of these" -- and the person looking at
              three rows that are not it needs the way forward on that screen. */}
          <Group gap="sm" wrap="wrap">
            {canWrite ? (
              <Button
                type="button"
                data-testid="find.create"
                onClick={() => {
                  // The photograph goes over in memory and the draft in the router's state;
                  // neither is asked for a second time. See `photoHandoff.ts`.
                  if (photo !== null) handPhoto(inv, photo)
                  onCreate(answer.draft)
                }}
              >
                {FIND_CREATE}
              </Button>
            ) : null}
            <Button type="button" variant="default" onClick={() => find.reset()}>
              {FIND_AGAIN}
            </Button>
          </Group>
        </Stack>
      )}

      {/* A failure gets the same way back as an answer: the action's line says what happened,
          and this is the button that clears it so the next photograph reads as a fresh try. */}
      {find.isError ? (
        <Group>
          <Button type="button" variant="default" onClick={() => find.reset()}>
            {FIND_AGAIN}
          </Button>
        </Group>
      ) : null}
    </Stack>
  )
}

function Candidate({ inv, candidate }: { inv: string; candidate: FindCandidate }) {
  return (
    <CandidateRow
      inv={inv}
      id={candidate.id}
      name={candidate.name}
      number={candidate.number}
      image={candidate.image ?? null}
      where={trail(candidate.path)}
    />
  )
}
