import { useQuery } from '@tanstack/react-query'
import type { UseQueryResult } from '@tanstack/react-query'

import { api, unwrap } from '@/api/client'
import type { ApiError } from '@/api/errors'
import { qk } from '@/api/queryKeys'
import type { AiInfo, Registration, ServerInfo } from '@/api/types'

/**
 * `GET /api/v1/server`: the three things a client may know before it has an account -- the
 * version, whether registration needs an invite code, and whether this server sends mail at all.
 *
 * Anonymous, identical for every reader and changed only by a redeploy, so it is cached for the
 * session rather than refetched per screen. One retry, because a capability document that failed
 * once is worth one more try and a failure is not a dead end -- it just means "no mail", which is
 * what `useMailEnabled` answers below.
 */
export function useServerInfo(): UseQueryResult<ServerInfo, ApiError> {
  return useQuery<ServerInfo, ApiError>({
    queryKey: qk.server(),
    queryFn: () => unwrap(api.GET('/api/v1/server')),
    staleTime: Infinity,
    gcTime: Infinity,
    retry: 1,
  })
}

/**
 * Whether this server sends mail. The single gate on "Forgot password?", "Resend", "Change
 * email" and the verification banner.
 *
 * `=== true`, deliberately, so that BOTH loading and failure read as false. Every screen that
 * shows one of those controls paints before this query answers, and a control that appears and
 * then disappears is worse than one that appears a beat late -- the spec's rule is that the
 * clients hide those actions when the server says so, and "has not said yet" is not "said yes".
 */
export function useMailEnabled(): boolean {
  return useServerInfo().data?.email === true
}

/**
 * `open`, `invite`, or `null` for "not known yet".
 *
 * `null` is a third state rather than a default, and both defaults are wrong: `open` would print
 * "leave this empty unless somebody sent you a code" on an invite-only instance, and `invite`
 * would tell the very first person on an empty instance -- who the API lets in without a code on
 * purpose -- that they need one nobody can issue. The register page renders no hint at all while
 * this is null.
 */
export function useRegistrationMode(): Registration | null {
  return useServerInfo().data?.registration ?? null
}

/**
 * How long this server keeps the trash and untouched Ask conversations, in days (`GET /server`'s
 * `retention`). `null` when the server is older than the field or has not answered yet: the copy
 * then says "after a while" rather than a number it does not have. `0` means never removed.
 */
export function useRetention(): { trashDays: number | null; askDays: number | null } {
  const r = useServerInfo().data?.retention
  return { trashDays: r?.trash_days ?? null, askDays: r?.ask_thread_days ?? null }
}

// --- the operator's own links ---

/** Where this instance's privacy policy and help live (`GET /server`'s `legal`). */
export interface Legal {
  privacyUrl: string | null
  aiPrivacyUrl: string | null
  supportEmail: string | null
}

/**
 * The privacy policy, its AI section and the help address THIS server's operator named. `null`
 * means none: the screen draws no link rather than taldro.com's, whose policy does not speak for
 * a self-hosted server (the hosted instance names taldro.com through its own configuration).
 * Loading and failure are none too, the same rule as `useMailEnabled`: the web UI and the API
 * ship together, so there is no older server to fall back for.
 */
export function useLegal(): Legal {
  const legal = useServerInfo().data?.legal
  return {
    privacyUrl: legal?.privacy_url ?? null,
    aiPrivacyUrl: legal?.ai_privacy_url ?? null,
    supportEmail: legal?.support_email ?? null,
  }
}

// --- AI slice 1 ---

/**
 * What every screen believes about AI until the server has said otherwise, and what it goes on
 * believing if the server cannot be asked at all.
 *
 * Frozen because it is handed out by reference: a caller that mutated it would turn AI on for
 * every other caller in the same tab.
 */
export const NO_AI: AiInfo = Object.freeze({
  drafts: false,
  find: false,
  ask: false,
  smart_search: false,
  generic: false,
  actions: false,
})

/**
 * The one place the app decides whether AI exists.
 *
 * Loading is `NO_AI` and so is an error, and both are deliberate -- the same rule, and the same
 * reason, as `useMailEnabled` above: the first paint of every screen happens before this query
 * answers, and an optimistic default would flash a Draft button onto a self-hosted server that
 * has no provider configured. Wrong in the invisible direction is recoverable; wrong in the
 * visible one is a control whose request can only 503.
 */
export function useAi(): AiInfo {
  return useServerInfo().data?.ai ?? NO_AI
}
