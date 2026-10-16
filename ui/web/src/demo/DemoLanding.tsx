import { Anchor, Button, SegmentedControl, Stack, Text } from '@mantine/core'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult } from '@tanstack/react-query'
import { useNavigate } from '@tanstack/react-router'
import { useState } from 'react'

import { api, unwrap } from '@/api/client'
import { ApiError, demoMessage } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { DemoLang, DemoSessionResponse } from '@/api/types'
import { AuthPanel } from '@/components/AuthPanel'
import { ErrorBanner } from '@/components/ErrorBanner'

import {
  LANDING_AI_NOTE,
  LANDING_BODY,
  LANDING_BODY_AI,
  LANDING_NOTE,
  LANDING_TITLE,
  LANGUAGE_LABEL,
  LANG_DE,
  LANG_EN,
  REQUEST_INVITE,
  REQUEST_INVITE_URL,
  START,
  START_BUSY,
} from './demoCopy'
import { useDemo } from './useDemo'

/** What the browser receives: the proxy lifted `token` out and sealed it into the cookie. */
type Started = Omit<DemoSessionResponse, 'token'>

/** German when the browser asks for German first; the inventory is the only German thing. */
function defaultLang(): DemoLang {
  return navigator.language.toLowerCase().startsWith('de') ? 'de' : 'en'
}

/**
 * `POST /demo/session?remember=0`, the way `useSignIn` posts login: the same client, the same
 * unwrap, and `remember=0` because a demo is a tab-lifetime cookie (spec D13) -- the proxy reads
 * and strips it, so the API document does not declare it.
 */
function useStartDemo(): UseMutationResult<Started, ApiError, DemoLang> {
  const qc = useQueryClient()
  return useMutation<Started, ApiError, DemoLang>({
    mutationFn: (lang) =>
      unwrap(
        api.POST('/api/v1/demo/session', {
          body: { lang },
          querySerializer: () => 'remember=0',
        }),
      ),
    onSuccess: async (data) => {
      qc.setQueryData(qk.me(), data.user)
      await qc.invalidateQueries({ queryKey: qk.inventories() })
    },
  })
}

/**
 * The refusal as the landing says it: the demo's own sentence for a full day, a busy demo and a
 * network that started too many, and the error unchanged otherwise. `retryAfter` is dropped from
 * the copy because a `demo_full` carries seconds to the next Berlin midnight, and "Try again in
 * 41234s" says less than "come back tomorrow".
 */
function landingError(e: ApiError | null): ApiError | null {
  if (e === null) return null
  const line = demoMessage(e, true)
  if (line === null) return e
  return new ApiError({
    status: e.status,
    code: e.code,
    message: line,
    detail: e.detail,
    requestId: e.requestId,
    retryAfter: null,
  })
}

/**
 * The demo's front door (spec D13): `/signin`, `/register` and `/invite` render this on a demo
 * instance. Everything the visitor must know -- it is deleted, and it is no place for personal
 * data -- is on screen before the one button that creates anything.
 */
export function DemoLanding() {
  const demo = useDemo()
  const start = useStartDemo()
  const navigate = useNavigate()
  const [lang, setLang] = useState<DemoLang>(defaultLang)
  // "Try the AI" only where there is one: a demo without AI (ai_actions 0) must not invite it.
  const withAi = demo !== null && demo.ai_actions > 0

  return (
    <AuthPanel title={LANDING_TITLE}>
      <Text>{withAi ? LANDING_BODY_AI : LANDING_BODY}</Text>
      <Stack gap={6}>
        <Text size="sm" fw={550} id="demo-lang-label">
          {LANGUAGE_LABEL}
        </Text>
        <SegmentedControl
          aria-labelledby="demo-lang-label"
          fullWidth
          value={lang}
          onChange={(v) => setLang(v === 'de' ? 'de' : 'en')}
          data={[
            { value: 'en', label: LANG_EN },
            { value: 'de', label: LANG_DE },
          ]}
        />
      </Stack>
      <Text size="sm">{LANDING_NOTE}</Text>
      {withAi ? <Text size="sm">{LANDING_AI_NOTE}</Text> : null}
      <ErrorBanner error={landingError(start.error)} />
      <Button
        type="button"
        fullWidth
        disabled={start.isPending}
        loading={start.isPending}
        onClick={() =>
          start.mutate(lang, {
            onSuccess: (data) => {
              void navigate({ to: '/inv/$inv', params: { inv: data.inventory.id }, replace: true })
            },
          })
        }
      >
        {start.isPending ? START_BUSY : START}
      </Button>
      <Text size="sm" ta="center">
        <Anchor href={REQUEST_INVITE_URL} size="sm" c="dimmed">
          {REQUEST_INVITE}
        </Anchor>
      </Text>
    </AuthPanel>
  )
}
