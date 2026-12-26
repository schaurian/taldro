import { Anchor, Stack, Text } from '@mantine/core'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import type { UseMutationResult } from '@tanstack/react-query'
import { useCallback, useRef, useState } from 'react'
import type { ReactNode } from 'react'

import { api, unwrap, unwrapVoid } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import { useAi, useLegal } from '@/api/useServerInfo'
import { ConfirmDialog } from '@/components/ConfirmDialog'

import {
  AI_CONSENT_ALLOW,
  AI_CONSENT_NOT_NOW,
  AI_CONSENT_TITLE,
  PRIVACY_POLICY,
  consentWhat,
  consentWho,
} from './copy'
import type { AiConsentFor } from './copy'

/**
 * `PUT` (allow) or `DELETE` (take back) `/me/ai-consent`, then every `GET /me/ai` is read again:
 * `ai_consent_at` is on all of them, with or without an inventory.
 */
export function useSetAiConsent(): UseMutationResult<void, ApiError, boolean> {
  const qc = useQueryClient()
  return useMutation<void, ApiError, boolean>({
    retry: false,
    mutationFn: (allow) =>
      unwrapVoid(allow ? api.PUT('/api/v1/me/ai-consent') : api.DELETE('/api/v1/me/ai-consent')),
    onSettled: async () => qc.invalidateQueries({ queryKey: qk.myAi() }),
  })
}

interface Pending {
  what: AiConsentFor
  auto: boolean
  resolve: (allowed: boolean) => void
}

export interface AiConsentGate {
  /**
   * Resolves `true` when the AI action may go ahead: the account has allowed AI, or the person
   * just pressed **Allow**. Otherwise the dialog is shown and it resolves `false` on **Not now**,
   * and the caller sends NOTHING. `auto` is the automatic draft: once declined on this screen it
   * is not asked about again for every photo -- it simply does nothing.
   */
  ask: (what: AiConsentFor, opts?: { auto?: boolean }) => Promise<boolean>
  /** The dialog. The screen renders it once, anywhere. */
  dialog: ReactNode
}

/**
 * The permission to send a photo, a question or a receipt to the AI provider, asked the first
 * time any AI feature is used (App Store 5.1.2(i)). The SERVER is what enforces it -- every AI
 * route answers `403 ai_consent_required` without it -- so this is the asking, not the rule.
 *
 * Read from `GET /me/ai` (the account-wide one): consent belongs to the account, not to an
 * inventory. A read that fails does not block: the request goes, and the server decides.
 */
export function useAiConsent(opts?: {
  /** Where focus lands when the dialog closes, if its opener is gone (see `ConfirmDialog`). */
  returnFocusTo?: () => HTMLElement | null
}): AiConsentGate {
  const qc = useQueryClient()
  const ai = useAi()
  const { privacyUrl } = useLegal()
  const set = useSetAiConsent()
  const [pending, setPending] = useState<Pending | null>(null)
  const declinedAuto = useRef(false)

  const ask = useCallback(
    async (what: AiConsentFor, opts?: { auto?: boolean }): Promise<boolean> => {
      const auto = opts?.auto ?? false
      let granted: boolean
      try {
        const mine = await qc.ensureQueryData({
          queryKey: qk.myAi(),
          queryFn: () => unwrap(api.GET('/api/v1/me/ai')),
        })
        granted = (mine.ai_consent_at ?? null) !== null
      } catch {
        return true
      }
      if (granted) return true
      if (auto && declinedAuto.current) return false
      return new Promise<boolean>((resolve) => setPending({ what, auto, resolve }))
    },
    [qc],
  )

  const notNow = () => {
    if (pending === null) return
    if (pending.auto) declinedAuto.current = true
    pending.resolve(false)
    set.reset()
    setPending(null)
  }
  const allow = () => {
    if (pending === null) return
    set.mutate(true, {
      onSuccess: () => {
        pending.resolve(true)
        setPending(null)
      },
    })
  }

  const dialog = (
    <ConfirmDialog
      open={pending !== null}
      title={AI_CONSENT_TITLE}
      body={
        <Stack gap="sm">
          <Text>{pending === null ? null : consentWhat(pending.what, ai.generic)}</Text>
          <Text size="sm">{consentWho(ai.generic)}</Text>
          {privacyUrl === null ? null : (
            <Anchor href={privacyUrl} target="_blank" rel="noopener noreferrer" size="sm">
              {PRIVACY_POLICY}
            </Anchor>
          )}
        </Stack>
      }
      confirmLabel={AI_CONSENT_ALLOW}
      cancelLabel={AI_CONSENT_NOT_NOW}
      busy={set.isPending}
      error={set.error}
      onConfirm={allow}
      onCancel={notNow}
      {...(opts?.returnFocusTo === undefined ? {} : { returnFocusTo: opts.returnFocusTo })}
    />
  )
  return { ask, dialog }
}
